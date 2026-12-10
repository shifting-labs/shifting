/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
#if canImport(CryptoKit)
  import CryptoKit
#else
  import Crypto
#endif
import Foundation

/// A faster lane beside iCloud while the phone and its Mac share a Wi-Fi network: TLS 1.3 carrying the same signed requests,
/// reads and answers that iCloud carries. It adds no authority. The TLS certificate is the Mac's own and unpinned; the Mac signs
/// its hash with the pairing key in the welcome, and the phone signs it in the hello, so a relay in between is refused by both.
public enum LinkProtocol {
  public static let version = 1
  public static let serviceType = "_shifting._tcp"
  public static let maximumFrameBytes = 4 * 1024 * 1024
  /// Before the hello is verified a peer is unknown, so its frames stay small.
  public static let maximumHandshakeFrameBytes = 16 * 1024

  /// The TXT record's only value, so a phone tells its own Macs apart without the service naming a Mac or a person.
  public static func macTag(_ macID: UUID) -> String {
    SHA256.hash(data: Data("Shifting.link.v1\n\(macID.uuidString.lowercased())".utf8)).prefix(8).map { String(format: "%02x", $0) }.joined()
  }

  public static func nonce() throws -> Data {
    try PairingValidation.randomSecret()
  }

  public static func certificateHash(_ der: Data) -> Data {
    Data(SHA256.hash(data: der))
  }
}

public enum LinkError: Error, Equatable {
  case frameTooLarge, invalidFrame, staleNonce, wrongCertificate
}

public enum LinkMessage: Equatable, Sendable {
  /// Mac → phone, first: the nonce the hello signs.
  case challenge(Data)
  /// Phone → Mac: a signed `LinkHello`.
  case hello(SignedPayload)
  /// Mac → phone: a signed `LinkWelcome`; only then does the phone send anything else.
  case welcome(SignedPayload)
  /// Phone → Mac: a request exactly as its iCloud copy signs it.
  case request(SignedPayload)
  /// Phone → Mac: a signed `ReadInterest`.
  case interest(SignedPayload)
  /// Mac → phone: a signed `RequestReceipt`.
  case receipt(SignedPayload)
  /// Mac → phone: a signed `ReadProjection`.
  case projection(SignedPayload)
  /// Mac → phone: its signed `MacSnapshot`.
  case snapshot(SignedPayload)
  /// Phone → Mac: answer this signed `ReadInterest` again whenever its answer changes, for two minutes; the phone renews it.
  case watch(SignedPayload)
  /// Phone → Mac: stop answering this signed `ReadInterest` again.
  case unwatch(SignedPayload)
  /// Mac → phone, pushed through Apple by a Remote server: a signed `MacAlert`.
  case alert(SignedPayload)
  /// Phone → Mac, through a Remote server: the signed `AlertKinds` it wants pushed.
  case alertKinds(SignedPayload)
  /// Phone → Mac, through a Remote server: a signed `ActivityFollow`, the Live Activity it started for one of the Mac's tasks.
  case activityFollow(SignedPayload)
  /// Computer → computer, through a Remote server: a signed `BackendCall` piece for the other's backend.
  case call(SignedPayload)
  /// Computer → computer, through a Remote server: a signed `BackendAnswer` piece, its backend's answer to a call.
  case answer(SignedPayload)
  /// A newer peer's frame, skipped so both sides can add frames without breaking the other.
  case unknown

  private struct Wire: Codable {
    let type: String
    var nonce: Data?
    var signed: SignedPayload?
  }

  public func encoded() throws -> Data {
    let wire = switch self {
    case let .challenge(nonce): Wire(type: "challenge", nonce: nonce)
    case let .hello(signed): Wire(type: "hello", signed: signed)
    case let .welcome(signed): Wire(type: "welcome", signed: signed)
    case let .request(signed): Wire(type: "request", signed: signed)
    case let .interest(signed): Wire(type: "interest", signed: signed)
    case let .receipt(signed): Wire(type: "receipt", signed: signed)
    case let .projection(signed): Wire(type: "projection", signed: signed)
    case let .snapshot(signed): Wire(type: "snapshot", signed: signed)
    case let .watch(signed): Wire(type: "watch", signed: signed)
    case let .unwatch(signed): Wire(type: "unwatch", signed: signed)
    case let .alert(signed): Wire(type: "alert", signed: signed)
    case let .alertKinds(signed): Wire(type: "alertKinds", signed: signed)
    case let .activityFollow(signed): Wire(type: "activityFollow", signed: signed)
    case let .call(signed): Wire(type: "call", signed: signed)
    case let .answer(signed): Wire(type: "answer", signed: signed)
    case .unknown: throw LinkError.invalidFrame
    }
    return try PairingCodec.encode(wire)
  }

  public static func decode(_ data: Data) throws -> LinkMessage {
    guard let wire = try? JSONDecoder().decode(Wire.self, from: data) else { throw LinkError.invalidFrame }
    if wire.type == "challenge" {
      guard let nonce = wire.nonce, nonce.count == 32 else { throw LinkError.invalidFrame }
      return .challenge(nonce)
    }
    let known: [String: (SignedPayload) -> LinkMessage] = ["hello": { .hello($0) }, "welcome": { .welcome($0) }, "request": { .request($0) },
                                                           "interest": { .interest($0) }, "receipt": { .receipt($0) },
                                                           "projection": { .projection($0) }, "snapshot": { .snapshot($0) },
                                                           "watch": { .watch($0) }, "unwatch": { .unwatch($0) }, "alert": { .alert($0) },
                                                           "alertKinds": { .alertKinds($0) }, "activityFollow": { .activityFollow($0) },
                                                           "call": { .call($0) }, "answer": { .answer($0) }]
    guard let make = known[wire.type] else { return .unknown }
    guard let signed = wire.signed else { throw LinkError.invalidFrame }
    return make(signed)
  }
}

/// A four-byte big-endian length, then that many bytes of one `LinkMessage`.
public struct LinkFrames: Sendable {
  public var limit: Int
  private var buffer = Data()

  public init(limit: Int = LinkProtocol.maximumHandshakeFrameBytes) {
    self.limit = limit
  }

  public static func encode(_ message: LinkMessage) throws -> Data {
    let body = try message.encoded()
    guard body.count <= LinkProtocol.maximumFrameBytes else { throw LinkError.frameTooLarge }
    return withUnsafeBytes(of: UInt32(body.count).bigEndian) { Data($0) } + body
  }

  /// Every complete frame received so far; a length past the limit ends the connection before its bytes arrive.
  public mutating func receive(_ data: Data) throws -> [LinkMessage] {
    buffer.append(data)
    var messages: [LinkMessage] = []
    while buffer.count >= 4 {
      let length = buffer.prefix(4).reduce(0) { $0 << 8 | Int($1) }
      guard length > 0, length <= limit else { throw LinkError.frameTooLarge }
      guard buffer.count >= 4 + length else { break }
      try messages.append(LinkMessage.decode(Data(buffer.dropFirst(4).prefix(length))))
      buffer = Data(buffer.dropFirst(4 + length))
    }
    return messages
  }
}

/// What the phone signs: the Mac's nonce, both devices, the grant, and the certificate it sees, plus a nonce the Mac signs back.
public struct LinkHello: Codable, Equatable, Sendable {
  public let version: Int
  public let macID: UUID
  public let phoneID: UUID
  public let grantID: UUID
  public let macNonce: Data
  public let phoneNonce: Data
  public let certificate: Data

  public init(version: Int = LinkProtocol.version, macID: UUID, phoneID: UUID, grantID: UUID, macNonce: Data, phoneNonce: Data,
              certificate: Data) throws
  {
    guard version == LinkProtocol.version else { throw PairingError.unsupportedVersion }
    guard macNonce.count == 32, phoneNonce.count == 32, certificate.count == 32 else { throw PairingError.invalidData }
    self.version = version
    self.macID = macID
    self.phoneID = phoneID
    self.grantID = grantID
    self.macNonce = macNonce
    self.phoneNonce = phoneNonce
    self.certificate = certificate
  }

  private enum CodingKeys: String, CodingKey { case version, macID, phoneID, grantID, macNonce, phoneNonce, certificate }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    try self.init(version: v.decode(Int.self, forKey: .version), macID: v.decode(UUID.self, forKey: .macID), phoneID: v.decode(UUID.self, forKey: .phoneID),
                  grantID: v.decode(UUID.self, forKey: .grantID), macNonce: v.decode(Data.self, forKey: .macNonce),
                  phoneNonce: v.decode(Data.self, forKey: .phoneNonce), certificate: v.decode(Data.self, forKey: .certificate))
  }

  public func signed(by phone: DeviceIdentity) throws -> SignedPayload {
    try phone.sign(payload: PairingCodec.encode(self), purpose: .linkHello)
  }
}

/// What the Mac signs back with its pairing key: the phone's nonce, both devices and its own certificate.
public struct LinkWelcome: Codable, Equatable, Sendable {
  public let version: Int
  public let macID: UUID
  public let phoneID: UUID
  public let phoneNonce: Data
  public let certificate: Data

  public init(version: Int = LinkProtocol.version, macID: UUID, phoneID: UUID, phoneNonce: Data, certificate: Data) throws {
    guard version == LinkProtocol.version else { throw PairingError.unsupportedVersion }
    guard phoneNonce.count == 32, certificate.count == 32 else { throw PairingError.invalidData }
    self.version = version
    self.macID = macID
    self.phoneID = phoneID
    self.phoneNonce = phoneNonce
    self.certificate = certificate
  }

  private enum CodingKeys: String, CodingKey { case version, macID, phoneID, phoneNonce, certificate }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    try self.init(version: v.decode(Int.self, forKey: .version), macID: v.decode(UUID.self, forKey: .macID), phoneID: v.decode(UUID.self, forKey: .phoneID),
                  phoneNonce: v.decode(Data.self, forKey: .phoneNonce), certificate: v.decode(Data.self, forKey: .certificate))
  }

  public func signed(by mac: DeviceIdentity) throws -> SignedPayload {
    try mac.sign(payload: PairingCodec.encode(self), purpose: .linkWelcome)
  }
}

public extension SignedPayload {
  /// The Mac's check of a hello: signed by the phone of an active, unexpired grant, over the nonce this connection sent and the
  /// certificate this Mac presented.
  func verifiedLinkHello(grants: [PairingGrant], macID: UUID, nonce: Data, certificate: Data, now: Int64) throws -> (LinkHello, PairingGrant) {
    let hello = try PairingCodec.decode(LinkHello.self, from: payload)
    guard hello.macID == macID else { throw PairingError.wrongDevice }
    guard hello.macNonce == nonce else { throw LinkError.staleNonce }
    guard hello.certificate == certificate else { throw LinkError.wrongCertificate }
    guard let grant = grants.first(where: { $0.grantID == hello.grantID && $0.phoneID == hello.phoneID && $0.macID == macID }),
          grant.status == .active, grant.expiresAt > now else { throw PairingError.revoked }
    _ = try verify(publicKey: grant.phonePublicKey, purpose: .linkHello)
    return (hello, grant)
  }

  /// The phone's check of a welcome: signed by its paired Mac over the nonce its hello sent and the certificate it is talking to.
  func verifyLinkWelcome(grant: PairingGrant, phoneNonce: Data, certificate: Data) throws {
    let welcome = try PairingCodec.decode(LinkWelcome.self, from: payload)
    guard welcome.macID == grant.macID, welcome.phoneID == grant.phoneID else { throw PairingError.wrongDevice }
    guard welcome.phoneNonce == phoneNonce else { throw LinkError.staleNonce }
    guard welcome.certificate == certificate else { throw LinkError.wrongCertificate }
    _ = try verify(publicKey: grant.macPublicKey, purpose: .linkWelcome)
  }
}

/// Failed hellos: after three in a row the Mac takes no new link for a minute, and a link that sends three bad frames closes.
public struct LinkGuard: Sendable {
  public static let failures = 3
  public static let pause: TimeInterval = 60
  private var failed = 0
  private var pausedUntil = Date.distantPast

  public init() {}

  public func admits(now: Date = .now) -> Bool {
    now >= pausedUntil
  }

  public mutating func fail(now: Date = .now) {
    failed += 1
    if failed >= Self.failures {
      failed = 0
      pausedUntil = now.addingTimeInterval(Self.pause)
    }
  }

  public mutating func succeed() {
    failed = 0
  }
}

/// Requests, reads and watches that arrived by the link, until the Mac's next turn takes them; a frame sent twice is kept once.
public struct LinkInbox: Sendable {
  public static let capacity = 32
  public private(set) var requests: [SignedPayload] = []
  public private(set) var interests: [SignedPayload] = []
  /// Watches and unwatches, in the order they came.
  public private(set) var watches: [LinkMessage] = []

  public init() {}

  /// False when the same frame is already waiting or the inbox is full; the phone then falls back to iCloud.
  public mutating func add(_ message: LinkMessage) -> Bool {
    switch message {
    case let .request(signed):
      guard !requests.contains(signed), requests.count < Self.capacity else { return false }
      requests.append(signed)
    case let .interest(signed):
      guard !interests.contains(signed), interests.count < Self.capacity else { return false }
      interests.append(signed)
    case .watch, .unwatch:
      guard watches.count < Self.capacity else { return false }
      watches.append(message)
    default: return false
    }
    return true
  }

  /// Oldest first, no more of each than one Mac turn takes; `more` says some still wait for the next turn.
  public mutating func drain(requests requestLimit: Int = 2, interests interestLimit: Int = 4)
    -> (requests: [SignedPayload], interests: [SignedPayload], more: Bool)
  {
    let taken = (Array(requests.prefix(requestLimit)), Array(interests.prefix(interestLimit)))
    requests.removeFirst(taken.0.count)
    interests.removeFirst(taken.1.count)
    return (taken.0, taken.1, !requests.isEmpty || !interests.isEmpty)
  }

  /// Every watch and unwatch waiting, oldest first.
  public mutating func drainWatches() -> [LinkMessage] {
    defer { watches = [] }
    return watches
  }
}

/// The Mac's self-signed link certificate: P-256, ECDSA with SHA-256, subject and issuer "Shifting". Nothing checks it against a
/// certificate authority; the signed hello and welcome bind it to the paired devices instead.
public enum LinkCertificate {
  /// `publicKey` is the X9.63 point; `sign` returns a DER ECDSA signature over the bytes it is given.
  public static func der(publicKey: Data, serial: Data, notBefore: Date, notAfter: Date, sign: (Data) throws -> Data) throws -> Data {
    guard publicKey.count == 65, publicKey.first == 4, (1 ... 20).contains(serial.count) else { throw PairingError.invalidData }
    // A positive integer in its shortest form, as strict DER readers require.
    var serial = serial
    serial[serial.startIndex] = serial[serial.startIndex] & 0x7F | 0x40
    let algorithm = sequence(object([0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x04, 0x03, 0x02]))
    let name = sequence(set(sequence(object([0x55, 0x04, 0x03]) + element(0x0C, Data("Shifting".utf8)))))
    let key = sequence(sequence(object([0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x02, 0x01]) + object([0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x03, 0x01, 0x07]))
      + element(0x03, Data([0]) + publicKey))
    let tbs = sequence(element(0xA0, element(0x02, Data([2]))) + element(0x02, serial) + algorithm + name
      + sequence(time(notBefore) + time(notAfter)) + name + key)
    return try sequence(tbs + algorithm + element(0x03, Data([0]) + sign(tbs)))
  }

  private static func element(_ tag: UInt8, _ content: Data) -> Data {
    let count = content.count
    let length: [UInt8] = count < 128 ? [UInt8(count)]
      : count < 256 ? [0x81, UInt8(count)] : [0x82, UInt8(count >> 8), UInt8(count & 0xFF)]
    return Data([tag] + length) + content
  }

  private static func sequence(_ content: Data) -> Data {
    element(0x30, content)
  }

  private static func set(_ content: Data) -> Data {
    element(0x31, content)
  }

  private static func object(_ bytes: [UInt8]) -> Data {
    element(0x06, Data(bytes))
  }

  /// UTCTime through 2049 and GeneralizedTime after, as RFC 5280 requires.
  private static func time(_ date: Date) -> Data {
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "en_US_POSIX")
    formatter.timeZone = TimeZone(identifier: "UTC")
    formatter.dateFormat = "yyyyMMddHHmmss'Z'"
    let text = formatter.string(from: date)
    return text < "2050" ? element(0x17, Data(text.dropFirst(2).utf8)) : element(0x18, Data(text.utf8))
  }
}

/// The phone's side of one link. It answers the Mac's challenge with a signed hello and trusts the link only once the welcome
/// proves its paired Mac on the certificate TLS showed; before that, any other frame ends the link.
public struct LinkClientSession: Sendable {
  public let grant: PairingGrant
  private let phone: DeviceIdentity
  private let certificate: Data
  private let phoneNonce: Data
  private var helloSent = false
  public private(set) var isVerified = false

  public init(grant: PairingGrant, phone: DeviceIdentity, certificate: Data) throws {
    guard phone.id == grant.phoneID, grant.status == .active, certificate.count == 32 else { throw PairingError.wrongDevice }
    self.grant = grant
    self.phone = phone
    self.certificate = certificate
    phoneNonce = try LinkProtocol.nonce()
  }

  /// The reply to send, if any. A frame the Mac's turn carries (a receipt, a projection, a snapshot) returns nil once verified.
  public mutating func receive(_ message: LinkMessage) throws -> LinkMessage? {
    switch message {
    case let .challenge(nonce) where !helloSent:
      helloSent = true
      return try .hello(LinkHello(macID: grant.macID, phoneID: grant.phoneID, grantID: grant.grantID, macNonce: nonce, phoneNonce: phoneNonce,
                                  certificate: certificate).signed(by: phone))
    case let .welcome(signed) where helloSent && !isVerified:
      try signed.verifyLinkWelcome(grant: grant, phoneNonce: phoneNonce, certificate: certificate)
      isVerified = true
      return nil
    case .unknown:
      return nil
    case .receipt, .projection, .snapshot:
      guard isVerified else { throw LinkError.invalidFrame }
      return nil
    default:
      throw LinkError.invalidFrame
    }
  }
}
