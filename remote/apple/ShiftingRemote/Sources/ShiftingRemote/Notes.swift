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
import Foundation
import ShiftingSync

public extension SignaturePurpose {
  /// A device's hello to its server, over the server's challenge.
  static let serverHello = SignaturePurpose("serverHello")
  /// A Mac's note that lets one phone use the server.
  static let serverMember = SignaturePurpose("serverMember")
  /// A device's note naming its current sealing key.
  static let sealingKey = SignaturePurpose("sealingKey")
  /// A Mac's note telling its phones the server it's on.
  static let serverAddress = SignaturePurpose("serverAddress")
}

/// What a device signs to prove itself to its server: the server's name and challenge, so a hello can't be replayed elsewhere.
public struct ServerHello: Codable, Equatable, Sendable {
  public let version: Int
  public let server: String
  public let deviceID: UUID
  public let nonce: Data
  public let protocolVersion: Int
  public let features: [String]

  private enum CodingKeys: String, CodingKey {
    case version, server, deviceID, nonce, features
    case protocolVersion = "protocol"
  }

  public init(server: String, deviceID: UUID, nonce: Data, features: [String] = []) {
    version = 1
    self.server = server
    self.deviceID = deviceID
    self.nonce = nonce
    protocolVersion = ServerFrame.protocolVersion
    self.features = features
  }

  public func signed(by identity: DeviceIdentity) throws -> SignedPayload {
    try identity.sign(payload: PairingCodec.encode(self), purpose: .serverHello)
  }

  public static func open(_ signed: SignedPayload, publicKey: Data) throws -> ServerHello {
    let hello = try PairingCodec.decode(Self.self, from: signed.verify(publicKey: publicKey, purpose: .serverHello))
    guard hello.version == 1 else { throw PairingError.unsupportedVersion }
    return hello
  }
}

/// A Mac's note that one phone, by this name and pairing key, may use the server, for at most 30 days. The phone belongs to the
/// Mac's account, and the note is the phone's entry in that account's list.
public struct ServerMember: Codable, Equatable, Sendable {
  public static let maximumLifetime: Int64 = 30 * 86_400_000
  public let version: Int
  public let macID: UUID
  public let phoneID: UUID
  public let phoneName: String
  public let phonePublicKey: Data
  public let issuedAt: Int64
  public let expiresAt: Int64

  public init(macID: UUID, phoneID: UUID, phoneName: String, phonePublicKey: Data, issuedAt: Int64, expiresAt: Int64) {
    version = 1
    self.macID = macID
    self.phoneID = phoneID
    self.phoneName = phoneName
    self.phonePublicKey = phonePublicKey
    self.issuedAt = issuedAt
    self.expiresAt = expiresAt
  }

  public func signed(by mac: DeviceIdentity) throws -> SignedPayload {
    try mac.sign(payload: PairingCodec.encode(self), purpose: .serverMember)
  }

  public static func open(_ signed: SignedPayload, macPublicKey: Data) throws -> ServerMember {
    let member = try PairingCodec.decode(Self.self, from: signed.verify(publicKey: macPublicKey, purpose: .serverMember))
    guard member.version == 1 else { throw PairingError.unsupportedVersion }
    guard member.issuedAt >= 0, member.expiresAt > member.issuedAt, member.expiresAt - member.issuedAt <= maximumLifetime else {
      throw PairingError.invalidData
    }
    return member
  }
}

/// A device's note naming the P-256 key-agreement key others seal envelopes to: renewed weekly and good for 14 days, so envelopes
/// still on their way open after a renewal.
public struct SealingKey: Codable, Equatable, Sendable {
  public static let maximumLifetime: Int64 = 14 * 86_400_000
  public let version: Int
  public let deviceID: UUID
  public let key: Data
  public let issuedAt: Int64
  public let expiresAt: Int64

  public init(deviceID: UUID, key: Data, issuedAt: Int64, expiresAt: Int64) {
    version = 1
    self.deviceID = deviceID
    self.key = key
    self.issuedAt = issuedAt
    self.expiresAt = expiresAt
  }

  public func signed(by identity: DeviceIdentity) throws -> SignedPayload {
    try identity.sign(payload: PairingCodec.encode(self), purpose: .sealingKey)
  }

  public static func open(_ signed: SignedPayload, publicKey: Data) throws -> SealingKey {
    let note = try PairingCodec.decode(Self.self, from: signed.verify(publicKey: publicKey, purpose: .sealingKey))
    guard note.version == 1 else { throw PairingError.unsupportedVersion }
    guard note.issuedAt >= 0, note.expiresAt > note.issuedAt, note.expiresAt - note.issuedAt <= maximumLifetime else {
      throw PairingError.invalidData
    }
    return note
  }
}

/// A Mac's note telling its phones which Remote server it's on: the address, for a private address the server's TLS key hash to
/// pin, so a phone needs no typing, its account's first device, which every entry in the account's list leads back to, and the newest
/// choice of how the account's phones read and write. A Mac shares it once the server has let it in, renews it, and takes it back when
/// it leaves.
public struct ServerAddress: Codable, Equatable, Sendable {
  public static let maximumLifetime: Int64 = 30 * 86_400_000
  public let version: Int
  public let macID: UUID
  public let host: String
  /// The SHA-256 of the server's TLS key in hex, or a fingerprint's first 8 characters of it; none for a public certificate.
  public let pin: String?
  /// Known once the Mac joined; a phone trusts a task host of the account only through it.
  public let root: ServerLink.Root?
  public let flow: AccountFlow?
  public let issuedAt: Int64
  public let expiresAt: Int64

  public init(macID: UUID, host: String, pin: String?, root: ServerLink.Root? = nil, flow: AccountFlow? = nil, issuedAt: Int64, expiresAt: Int64) {
    version = 1
    self.macID = macID
    self.host = host
    self.pin = pin
    self.root = root
    self.flow = flow
    self.issuedAt = issuedAt
    self.expiresAt = expiresAt
  }

  public func signed(by mac: DeviceIdentity) throws -> SignedPayload {
    try mac.sign(payload: PairingCodec.encode(self), purpose: .serverAddress)
  }

  public static func open(_ signed: SignedPayload, macPublicKey: Data) throws -> ServerAddress {
    let note = try PairingCodec.decode(Self.self, from: signed.verify(publicKey: macPublicKey, purpose: .serverAddress))
    guard note.version == 1 else { throw PairingError.unsupportedVersion }
    guard note.issuedAt >= 0, note.expiresAt > note.issuedAt, note.expiresAt - note.issuedAt <= maximumLifetime, note.host.utf8.count <= 253,
          note.host.range(of: #"^[a-z0-9.-]+(:[0-9]{1,5})?$"#, options: .regularExpression) != nil,
          note.pin.map({ $0.range(of: #"^[0-9A-F]{8}([0-9A-F]{56})?$"#, options: .regularExpression) != nil }) ?? true,
          (note.flow?.chosenAt ?? 1) > 0
    else { throw PairingError.invalidData }
    return note
  }
}
