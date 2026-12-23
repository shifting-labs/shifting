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

/// What every direct path to a phone shares, whichever carries its frames: the checks a request, a read or a receipt passes,
/// and the little the Mac remembers between turns. The Mac's helper owns one and drives it from its turn; a carrier only
/// drains frames and sends them.
public struct LinkCore: Sendable {
  /// Receipts already sent over a direct path, so a receipt goes again only when it changes.
  private var sentReceipts: [UUID: Data] = [:]
  /// When the phone made each request in flight, for the timing line its first receipt logs.
  private var requestMadeAt: [UUID: Date] = [:]
  /// Phones heard from since the last answer to Electron, which keeps when each phone last reached this Mac.
  private var reached: Set<UUID> = []
  /// The status a linked phone last got, which can be newer than iCloud's while Electron spaces out iCloud saves.
  public var linkedProjection: Data?
  /// The reads phones watch, by phone and query.
  private var watching: [WatchKey: HelperWatch] = [:]
  private struct WatchKey: Hashable {
    let phone: UUID
    let query: ReadQuery
  }

  public static let watchLifetime: Int64 = 120_000

  public init() {}

  /// Requests and reads a carrier drained, checked against the active grants; anything else is dropped.
  public mutating func inbox(_ drained: (requests: [SignedPayload], interests: [SignedPayload], more: Bool), state: HelperState,
                             identity: DeviceIdentity, scope: String) -> (requests: [SignedPayload], reads: [HelperReadRequest], more: Bool)
  {
    let requests = drained.requests.filter { signed in
      guard let request = try? verifyRequest(signed, state: state, identity: identity, scope: scope) else { return false }
      noteMade(request)
      return true
    }
    let reads = drained.interests.compactMap { signed in
      (try? verifyInterest(signed, state: state, identity: identity, scope: scope)).map { HelperReadRequest(request: signed, query: $0.query) }
    }
    return (requests, reads, drained.more)
  }

  /// Watches and unwatches a carrier drained: each watch checks out as a read does, and lasts two minutes unless renewed.
  public mutating func watch(_ changes: [LinkMessage], state: HelperState, identity: DeviceIdentity, scope: String) {
    for change in changes {
      let signed: SignedPayload, on: Bool
      switch change {
      case let .watch(watched): (signed, on) = (watched, true)
      case let .unwatch(unwatched): (signed, on) = (unwatched, false)
      default: continue
      }
      guard let interest = try? verifyInterest(signed, state: state, identity: identity, scope: scope) else { continue }
      watching[WatchKey(phone: interest.phoneID, query: interest.query)] = on ? HelperWatch(request: signed, query: interest.query, phoneID: interest.phoneID, until: min(interest.expiresAt, Self.milliseconds() + Self.watchLifetime)) : nil
    }
  }

  /// The watches still running.
  public mutating func watches() -> [HelperWatch] {
    let now = Self.milliseconds()
    watching = watching.filter { $0.value.until > now }
    return Array(watching.values)
  }

  /// Sends each receipt that changed since it last went out; `answeredAfter` gets how long after the phone made the request its
  /// first receipt went.
  public mutating func sendReceipts(_ receipts: [RequestReceipt], state: HelperState, identity: DeviceIdentity, scope: String,
                                    send: (LinkMessage, UUID) throws -> Bool, answeredAfter: (Int) -> Void) throws
  {
    for receipt in receipts {
      try Self.checkReceipt(receipt, state: state, identity: identity, scope: scope)
      let payload = try receipt.encoded()
      if sentReceipts[receipt.requestID] != payload,
         try send(.receipt(identity.sign(payload: payload, purpose: .remoteReceipt)), receipt.phoneID)
      {
        sentReceipts[receipt.requestID] = payload
        if let milliseconds = answered(receipt.requestID) {
          answeredAfter(milliseconds)
        }
      }
    }
    if sentReceipts.count > 128 {
      let current = Set(receipts.map(\.requestID))
      sentReceipts = sentReceipts.filter { current.contains($0.key) }
    }
  }

  /// Answers a read the phone asked for; the interest when a carrier took the answer.
  public mutating func sendReadResult(_ result: HelperReadResult, state: HelperState, identity: DeviceIdentity, scope: String,
                                      publishedSource: SourceRevision?, send: (LinkMessage, UUID) throws -> Bool) throws -> ReadInterest?
  {
    guard result.source == publishedSource else { throw HelperError.invalidRequest }
    let interest = try verifyInterest(result.request, state: state, identity: identity, scope: scope)
    let projection = try Self.projection(result, interest: interest)
    return try send(.projection(identity.sign(payload: projection.encoded(), purpose: .readProjection)), interest.phoneID) ? interest : nil
  }

  /// A new account starts with no receipts sent.
  public mutating func forgetReceipts() {
    sentReceipts.removeAll()
  }

  public mutating func verifyRequest(_ signed: SignedPayload, state: HelperState, identity: DeviceIdentity, scope: String) throws -> RemoteRequest {
    let authorization = try RemoteRequestAuthorization.decode(signed.payload)
    guard let grant = state.grants.first(where: { $0.grantID == authorization.grantID && $0.status == .active }) else {
      throw PairingError.revoked
    }
    let request = try signed.verifiedRequest(grant: grant, accountScope: scope, destinationMacID: identity.id, now: .now)
    reached.insert(grant.phoneID)
    return request
  }

  public mutating func verifyInterest(_ signed: SignedPayload, state: HelperState, identity: DeviceIdentity, scope: String) throws -> ReadInterest {
    guard state.enabled else { throw PairingError.revoked }
    let interest = try ReadInterest.decode(signed.payload)
    guard let grant = state.grants.first(where: { $0.grantID == interest.grantID && $0.status == .active }) else { throw PairingError.revoked }
    let verified = try signed.verifiedReadInterest(grant: grant, accountScope: scope, destinationMacID: identity.id, now: Self.milliseconds())
    reached.insert(grant.phoneID)
    return verified
  }

  public static func checkReceipt(_ receipt: RequestReceipt, state: HelperState, identity: DeviceIdentity, scope: String) throws {
    guard receipt.macID == identity.id, receipt.accountScope == scope,
          state.grants.contains(where: { $0.status == .active && $0.grantID == receipt.grantID && $0.phoneID == receipt.phoneID })
    else { throw HelperError.invalidRequest }
    try receipt.checkCurrent(now: milliseconds())
  }

  public static func projection(_ result: HelperReadResult, interest: ReadInterest) throws -> ReadProjection {
    let message: String? = switch result.status {
    case .ok: nil
    case .unavailable: "This view is unavailable in its current Mac and repository scope."
    case .failed: "This view could not be refreshed. The last received data may still be available."
    }
    return try ReadProjection(source: result.source, interest: interest, generatedAt: milliseconds(), status: result.status, data: result.data, message: message)
  }

  /// Signs this Mac's status, newer than any it signed before. The replay watermark is saved before the status goes out, so an
  /// interrupted write can only leave a gap.
  public static func signStatus(_ projection: SnapshotProjection, source: SourceRevision, name: String, identity: DeviceIdentity, scope: String,
                                sleeping: Bool, now: Int64) throws -> (signed: SignedPayload, expiresAt: Int64)
  {
    let defaults = UserDefaults.standard
    let key = "publishedAt.\(scope).\(identity.id.uuidString)"
    // As a number: Linux's Foundation keeps it as one and doesn't hand it back as an Int64.
    let previous = (defaults.object(forKey: key) as? NSNumber)?.int64Value ?? 0
    guard previous < Int64.max, previous <= now + 30000 else { throw PairingError.notYetValid }
    let publishedAt = max(now, previous + 1)
    let expiry = publishedAt + 30 * 86400 * 1000
    let snapshot = try MacSnapshot(source: source, macID: identity.id, accountScope: scope, macName: name,
                                   publishedAt: publishedAt, expiresAt: expiry, snapshot: projection, sleepingSince: sleeping ? publishedAt : nil)
    let signed = try identity.sign(payload: snapshot.encoded(), purpose: .macSnapshot)
    defaults.set(publishedAt, forKey: key)
    guard defaults.synchronize() else { throw HelperError.invalidRequest }
    return (signed, expiry)
  }

  /// Remembers when the phone made a request, for the timing line its first receipt logs.
  public mutating func noteMade(_ request: RemoteRequest) {
    requestMadeAt[request.requestID] = requestMadeAt[request.requestID] ?? request.createdAt
  }

  /// How long after the phone made a request its first receipt went out, by any path; nil once logged.
  public mutating func answered(_ requestID: UUID) -> Int? {
    guard let made = requestMadeAt.removeValue(forKey: requestID) else { return nil }
    if requestMadeAt.count > 128 {
      requestMadeAt.removeAll()
    }
    return Int(Date.now.timeIntervalSince(made) * 1000)
  }

  public mutating func noteReached(_ phoneID: UUID) {
    reached.insert(phoneID)
  }

  /// The phones heard from since the last call.
  public mutating func takeReached() -> [UUID] {
    defer { reached.removeAll() }
    return Array(reached)
  }

  private static func milliseconds() -> Int64 {
    Int64(Date.now.timeIntervalSince1970 * 1000)
  }
}
