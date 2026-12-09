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

public extension CloudDocument {
  /// A pairing record as a pairing frame carries it: the fields iCloud keeps, so either side checks it as it would there.
  func pairingFrame() throws -> Data {
    guard [.pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .pairingGrant].contains(kind) else { throw PairingError.invalidData }
    let data = try PairingCodec.encode(PairingRecord(kind: kind, key: key, macID: macID, expiresAt: Int64((expiresAt.timeIntervalSince1970 * 1000).rounded()),
                                                     payload: payload))
    guard data.count <= ServerFrame.maximumPairingBytes else { throw PairingError.invalidData }
    return data
  }

  /// A pairing record from a pairing frame; nothing but a pairing record reads.
  static func pairing(_ frame: Data) throws -> CloudDocument {
    guard frame.count <= ServerFrame.maximumPairingBytes else { throw PairingError.invalidData }
    let record = try PairingCodec.decode(PairingRecord.self, from: frame, maximumBytes: ServerFrame.maximumPairingBytes)
    guard [.pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .pairingGrant].contains(record.kind) else { throw PairingError.invalidData }
    return try CloudDocument(key: record.key, kind: record.kind, macID: record.macID, expiresAt: Date(timeIntervalSince1970: Double(record.expiresAt) / 1000),
                             payload: record.payload)
  }
}

private struct PairingRecord: Codable {
  let kind: CloudDocument.Kind
  let key: String
  let macID: UUID
  let expiresAt: Int64
  let payload: Data
}

/// A phone's connection to a task host's server for pairing, before the server lets the phone in: it proves the phone's key with a
/// signed hello, names the host, hears the host's offer, and passes pairing records between the two. The server sees them as
/// iCloud would; the six-digit code and every check are the pairing's own.
public actor ServerPairing {
  /// What came from the host: a new offer, as after a wrong code, or a pairing record.
  public enum Arrival: Equatable, Sendable {
    case offer(CloudDocument)
    case record(CloudDocument)
  }

  private let socket: any ServerSocket
  private let server: String
  private let hostID: UUID
  private var arrived: [Arrival] = []
  private var waiter: (id: UUID, continuation: CheckedContinuation<Arrival?, Never>)?
  private var challenge: CheckedContinuation<Data?, Never>?
  private var nonce: Data?
  private var ended = false
  private var pinging: Task<Void, Never>?

  /// `server` is the host's server as its pairing link names it, such as shifting.example.com.
  public init(server: String, hostID: UUID, socket: @Sendable (URL, String?) -> any ServerSocket = { WebSocketTaskSocket(url: $0, pin: $1) }) throws {
    let name = server.split(separator: ":").first.map(String.init) ?? server
    guard let url = URL(string: (name == "localhost" || name == "127.0.0.1" ? "ws://" : "wss://") + server + "/v1/connect") else { throw PairingError.invalidData }
    self.socket = socket(url, nil)
    self.server = server
    self.hostID = hostID
  }

  /// Names the host and returns its offer; nil when the server refused, as when the host's code isn't open.
  public func open(phone: DeviceIdentity, within timeout: TimeInterval = 10) async throws -> CloudDocument? {
    listen()
    let nonce = await withCheckedContinuation { (continuation: CheckedContinuation<Data?, Never>) in
      if let nonce = self.nonce {
        continuation.resume(returning: nonce)
      } else if ended {
        continuation.resume(returning: nil)
      } else {
        challenge = continuation
      }
    }
    guard let nonce else { return nil }
    let hello = try ServerHello(server: server, deviceID: phone.id, nonce: nonce).signed(by: phone)
    try write(.pair(hostID: hostID, publicKey: phone.publicIdentity.publicKey, hello: hello))
    startPinging()
    guard case let .offer(offer)? = await next(within: timeout) else { return nil }
    return offer
  }

  public func send(_ record: CloudDocument) throws {
    guard !ended else { throw PairingError.expired }
    try write(.pairing(deviceID: hostID, document: record.pairingFrame()))
  }

  /// What the host sends next, within `timeout` seconds; nil when nothing came or the connection ended.
  public func next(within timeout: TimeInterval) async -> Arrival? {
    if !arrived.isEmpty {
      return arrived.removeFirst()
    }
    guard !ended else { return nil }
    let id = UUID()
    return await withCheckedContinuation { continuation in
      waiter = (id, continuation)
      Task {
        try? await Task.sleep(for: .seconds(timeout))
        self.timeOut(id)
      }
    }
  }

  public func close() {
    pinging?.cancel()
    ended = true
    socket.close()
    take(nil)
  }

  private func timeOut(_ id: UUID) {
    guard let waiter, waiter.id == id else { return }
    self.waiter = nil
    waiter.continuation.resume(returning: nil)
  }

  private func write(_ frame: ServerFrame) throws {
    let text = try String(decoding: JSONEncoder().encode(frame), as: UTF8.self)
    socket.send(text) { _ in }
  }

  /// Pings, so the server keeps the connection while the host's owner decides.
  private func startPinging() {
    pinging = Task { [socket] in
      while !Task.isCancelled {
        try? await Task.sleep(for: .seconds(ServerLink.pingInterval))
        socket.ping { _ in }
      }
    }
  }

  private nonisolated func listen() {
    socket.receive { [self] result in
      Task { await self.received(result) }
    }
  }

  private func received(_ result: Result<String, any Error>) {
    guard case let .success(text) = result, let frame = try? JSONDecoder().decode(ServerFrame.self, from: Data(text.utf8)) else {
      ended = true
      pinging?.cancel()
      challenge?.resume(returning: nil)
      challenge = nil
      take(nil)
      return
    }
    switch frame {
    case let .challenge(nonce):
      self.nonce = nonce
      challenge?.resume(returning: nonce)
      challenge = nil
    case let .offered(host, document) where host == hostID:
      if let offer = try? CloudDocument.pairing(document), offer.kind == .pairingOffer, offer.macID == hostID {
        take(.offer(offer))
      }
    case let .pairing(host, document) where host == hostID:
      if let record = try? CloudDocument.pairing(document), record.macID == hostID {
        take(.record(record))
      }
    default:
      break
    }
    listen()
  }

  private func take(_ arrival: Arrival?) {
    if let waiter {
      self.waiter = nil
      waiter.continuation.resume(returning: arrival)
    } else if let arrival {
      arrived.append(arrival)
    }
  }
}

/// A phone's pairing with a task host over its server: the six-digit code exchange a Mac's pairing runs through iCloud, under the
/// host's own scope, then the claim, then the host's grant once its owner approves.
public enum HostPairing {
  /// What a pairing that went wrong says.
  public enum Failure: Error, Equatable, Sendable {
    /// The code didn't match; the host has a new offer for the next try, as long as tries remain.
    case wrongCode(next: CloudDocument?)
    /// No answer in time, as when the host's owner didn't approve before the code ended.
    case noAnswer
  }

  /// The server and host a pairing link names, as `shifting-host pair` shows it: shifting://pair?server=…&host=…. Nil for any other
  /// link, or a server written in a way a server address can't be.
  public static func target(in url: URL) -> (server: String, hostID: UUID)? {
    guard let parts = URLComponents(url: url, resolvingAgainstBaseURL: false), parts.scheme == "shifting", parts.host == "pair",
          let server = parts.queryItems?.first(where: { $0.name == "server" })?.value, server.utf8.count <= 253,
          server.range(of: #"^[a-z0-9.-]+(:[0-9]{1,5})?$"#, options: .regularExpression) != nil,
          let host = parts.queryItems?.first(where: { $0.name == "host" })?.value.flatMap(UUID.init(uuidString:)) else { return nil }
    return (server, host)
  }

  /// The host's offer, checked as the host's own: signed by it, under the scope made from its ID.
  public static func check(offer: CloudDocument, hostID: UUID, now: Int64) throws -> PairingCodeOffer {
    guard offer.kind == .pairingOffer, offer.macID == hostID, offer.key == CloudDocument.key(.pairingOffer, id: hostID) else { throw PairingError.invalidData }
    let value = try SignedPayload.decode(offer.payload).verifiedPairingCodeOffer(accountScope: PairingAccount.scope(hostID: hostID), now: now)
    guard value.macID == hostID, offer.expiresAt == Date(timeIntervalSince1970: Double(value.expiresAt) / 1000) else { throw PairingError.invalidData }
    return value
  }

  /// The code against `offer`, then the claim, then the grant; `approval` is how long the host's owner may take to approve.
  public static func pair(code: String, offer: CloudDocument, hostID: UUID, phone: DeviceIdentity, phoneName: String, through pairing: ServerPairing,
                          approval: TimeInterval = 300, now: @Sendable () -> Int64) async throws -> PairingGrant
  {
    _ = try check(offer: offer, hostID: hostID, now: now())
    let scope = PairingAccount.scope(hostID: hostID)
    let attempt = try PairingCodeAttempt.prepare(code: code, offer: SignedPayload.decode(offer.payload), phone: phone, phoneName: phoneName,
                                                 accountScope: scope, now: now())
    try await pairing.send(CloudDocument(key: CloudDocument.key(.pairingExchange, id: attempt.offer.offerID), kind: .pairingExchange, macID: hostID,
                                         expiresAt: offer.expiresAt, payload: attempt.exchange.encoded()))
    var next: CloudDocument?
    var invitation: PairingInvitation?
    while invitation == nil {
      switch await pairing.next(within: 30) {
      case let .offer(newer): next = newer
      case let .record(response) where response.kind == .pairingResponse:
        guard response.key == CloudDocument.key(.pairingResponse, id: attempt.offer.offerID), response.expiresAt == offer.expiresAt else {
          throw PairingError.invalidData
        }
        do {
          invitation = try attempt.open(response: SignedPayload.decode(response.payload), now: now())
        } catch PairingError.codeRejected {
          // The host shows a new offer before it says no, so the next try uses it.
          if next == nil, case let .offer(newer)? = await pairing.next(within: 2) {
            next = newer
          }
          throw Failure.wrongCode(next: next)
        }
      case .record: continue
      case nil: throw Failure.noAnswer
      }
    }
    guard let invitation else { throw Failure.noAnswer }
    let claim = try PairingClaim.create(invitation: invitation, phone: phone, name: phoneName, now: now())
    try await pairing.send(CloudDocument(key: CloudDocument.key(.pairingClaim, id: invitation.invitationID), kind: .pairingClaim, macID: hostID,
                                         expiresAt: Date(timeIntervalSince1970: Double(invitation.expiresAt) / 1000), payload: claim.encoded()))
    let mac = try DevicePublicIdentity(id: hostID, publicKey: invitation.macPublicKey)
    let deadline = Date.now.addingTimeInterval(approval)
    while Date.now < deadline {
      guard let arrival = await pairing.next(within: deadline.timeIntervalSinceNow) else { break }
      guard case let .record(record) = arrival, record.kind == .pairingGrant,
            record.key == CloudDocument.key(.pairingGrant, id: invitation.invitationID) else { continue }
      let grant = try SignedPayload.decode(record.payload).verifiedGrant(mac: mac, phone: phone.publicIdentity, accountScope: scope, now: now())
      guard grant.grantID == invitation.invitationID, grant.status == .active, grant.isHost else { throw PairingError.invalidData }
      return grant
    }
    throw Failure.noAnswer
  }
}
