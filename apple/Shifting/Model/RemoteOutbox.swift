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
import Observation
import ShiftingSync

struct OutboxEntry: Codable, Identifiable, Sendable {
  /// Where the request went: `link` is the same-Wi-Fi link, whose answer came with it.
  enum Delivery: String, Codable, Sendable { case localUnsent, unconfirmed, cloudSubmitted, link }
  enum State: Equatable { case localUnsent, deliveryUnconfirmed, cloudSubmitted, accepted, working, completed, rejected, uncertain, expiredUnsent, outcomeUnknown }

  let signedRequest: SignedPayload
  let macPublicKey: Data
  let phonePublicKey: Data
  let request: RemoteRequest
  let grantID: UUID
  var delivery: Delivery
  var signedReceipt: SignedPayload?
  var receipt: RequestReceipt?
  /// When Cancel took it back: hidden, but kept a short while so a receipt from a Mac that already had it still lands.
  var withdrawnAt: Date?
  /// The Mac's server took it too, for a Mac that wasn't connected: it waits there and in iCloud, and the Mac takes it once.
  var onServer = false
  var id: UUID {
    request.requestID
  }

  init(signedRequest: SignedPayload, macPublicKey: Data, phonePublicKey: Data,
       delivery: Delivery = .localUnsent, signedReceipt: SignedPayload? = nil, withdrawnAt: Date? = nil) throws
  {
    let authorization = try RemoteRequestAuthorization.decode(signedRequest.payload)
    let request = try RemoteRequest.decode(authorization.request)
    let mac = try DevicePublicIdentity(id: request.destinationMacID, publicKey: macPublicKey)
    _ = try DevicePublicIdentity(id: request.phoneID, publicKey: phonePublicKey)
    try signedRequest.verify(publicKey: phonePublicKey, purpose: .remoteRequest)
    self.signedRequest = signedRequest
    self.macPublicKey = macPublicKey
    self.phonePublicKey = phonePublicKey
    self.request = request
    grantID = authorization.grantID
    self.delivery = delivery
    self.signedReceipt = signedReceipt
    if let signedReceipt {
      try signedReceipt.verify(publicKey: macPublicKey, purpose: .remoteReceipt)
      let receipt = try RequestReceipt.decode(signedReceipt.payload)
      try receipt.check(request: signedRequest, mac: mac, accountScope: request.accountScope)
      self.receipt = receipt
    }
    self.withdrawnAt = withdrawnAt
  }

  /// A final receipt can no longer change, so it needs no further cloud reads. An Assistant message's completed
  /// receipt is not final: the Mac protects it again when the reply starts an action.
  var isFinal: Bool {
    guard let receipt, receipt.status.isTerminal, !receipt.protectedOutcome else { return false }
    if case .assistantMessage = request.operation {
      return receipt.status == .rejected
    }
    return true
  }

  func state(now: Date = .now) -> State {
    if let receipt {
      switch receipt.status {
      case .accepted: return .accepted
      case .working: return .working
      case .completed: return .completed
      case .rejected: return .rejected
      case .uncertain: return .uncertain
      }
    }
    if request.expiresAt <= now {
      return delivery == .localUnsent ? .expiredUnsent : .outcomeUnknown
    }
    switch delivery {
    case .localUnsent: return .localUnsent
    case .unconfirmed, .link: return .deliveryUnconfirmed
    case .cloudSubmitted: return .cloudSubmitted
    }
  }

  /// Going or gone through iCloud: saved there, or on its way while its Mac isn't on the link. A link answer comes with its receipt.
  func throughICloud(linked: Bool) -> Bool {
    delivery == .cloudSubmitted || delivery != .link && receipt == nil && !linked
  }

  /// From this phone's send to its Mac taking it, or finishing it when `done`.
  func took(done: Bool = false) -> TimeInterval? {
    receipt.map { max(0, TimeInterval(done ? $0.updatedAt : $0.acceptedAt) / 1000 - request.createdAt.timeIntervalSince1970) }
  }

  /// "0.3 s", "11 s", "2 min".
  static func took(_ seconds: TimeInterval) -> String {
    if seconds < 9.95 {
      return String(localized: "\(seconds.formatted(.number.precision(.fractionLength(1)))) s")
    }
    return seconds < 60 ? String(localized: "\(Int(seconds.rounded())) s") : String(localized: "\(Int(seconds / 60)) min")
  }

  private enum CodingKeys: String, CodingKey { case signedRequest, macPublicKey, phonePublicKey, delivery, signedReceipt, withdrawnAt, onServer }
  init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    try self.init(signedRequest: v.decode(SignedPayload.self, forKey: .signedRequest), macPublicKey: v.decode(Data.self, forKey: .macPublicKey),
                  phonePublicKey: v.decode(Data.self, forKey: .phonePublicKey), delivery: v.decode(Delivery.self, forKey: .delivery), signedReceipt: v.decodeIfPresent(SignedPayload.self, forKey: .signedReceipt),
                  withdrawnAt: v.decodeIfPresent(Date.self, forKey: .withdrawnAt))
    onServer = try v.decodeIfPresent(Bool.self, forKey: .onServer) ?? false
  }
}

enum OutboxError: Error, LocalizedError {
  case storageUnavailable, full, unavailable, expired, invalidReceipt
  var errorDescription: String? {
    switch self {
    case .storageUnavailable: "Pending requests could not be saved or read on this iPhone. Nothing new was sent."
    case .full: "The pending request storage is full. Resolve existing requests before adding another."
    case .unavailable: "Reconnect this Mac and verify its pairing before sending a request."
    case .expired: "This request's delivery deadline has passed. Check its outcome before starting another."
    case .invalidReceipt: "The Mac's response could not be matched to this request. Its previous status has been kept."
    }
  }
}

@MainActor
@Observable
final class RemoteOutbox {
  static let maximumCount = 64
  static let maximumBytes = 8 * 1024 * 1024
  static var defaultFile: URL? {
    FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first?
      .appending(path: "CompanionOutbox", directoryHint: .isDirectory).appending(path: "requests.json")
  }

  private var entries: [OutboxEntry] = [] {
    didSet { showVisible() }
  }

  /// The iCloud account's scope: its requests go through iCloud too.
  private var activeScope: String? {
    didSet {
      if activeScope != oldValue {
        showVisible()
      }
    }
  }

  /// Each paired task host's own scope: a host has no iCloud, so its requests go by its server alone.
  private var hostScopes: Set<String> = [] {
    didSet {
      if hostScopes != oldValue {
        showVisible()
      }
    }
  }

  /// A request this phone sends now: its iCloud account's, or a paired host's.
  private func isActive(_ scope: String) -> Bool {
    activeScope != nil && (scope == activeScope || hostScopes.contains(scope))
  }

  /// Newest first; a withdrawn request shows again only if its Mac answered it after all. Worked out once per change, since every
  /// Home card and pull request finding looks its answer up here.
  private(set) var visibleEntries: [OutboxEntry] = []
  private var generation = UUID()
  private var busy: Set<UUID> = []
  /// Receipts that came by the link or the server while their request was busy, adopted once it isn't.
  private var held: [UUID: SignedPayload] = [:]
  private var storageReadable = true
  private var reloadOnActivation = true
  private(set) var message: String?
  @ObservationIgnored private let file: URL?
  let isEnabled: Bool

  init(isEnabled: Bool = CloudConnectionService.buildEnablesCloudKit, file: URL? = RemoteOutbox.defaultFile) {
    self.isEnabled = isEnabled
    self.file = file
    loadStorage()
  }

  private func loadStorage() {
    guard let file, FileManager.default.fileExists(atPath: file.path) else { return }
    do {
      let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? Self.maximumBytes + 1
      guard size <= Self.maximumBytes else { throw OutboxError.storageUnavailable }
      let saved = try JSONDecoder().decode(Stored.self, from: Data(contentsOf: file))
      let readable = saved.entries.compactMap(\.entry)
      guard saved.version == 1, saved.entries.count <= Self.maximumCount, Set(readable.map(\.id)).count == readable.count else { throw OutboxError.storageUnavailable }
      entries = readable
      storageReadable = true
      // Read at launch, the requests needn't be read and checked again when the account checks out.
      reloadOnActivation = false
      message = nil
      // An entry an older app saved in a format this one no longer reads is dropped, so it can't stop every later send; the
      // file is saved again without it.
      if readable.count < saved.entries.count {
        try? save(readable)
      }
    } catch {
      storageReadable = false
      message = OutboxError.storageUnavailable.localizedDescription
    }
  }

  private func showVisible() {
    visibleEntries = entries.filter { isActive($0.request.accountScope) && ($0.withdrawnAt == nil || $0.receipt != nil) }
      .sorted { $0.request.createdAt > $1.request.createdAt }
  }

  func activate(accountScope: String, hostScopes: Set<String> = []) {
    guard accountScope.count == 64, accountScope.allSatisfy({ "0123456789abcdef".contains($0) }) else { suspend(); return }
    // A cold background launch can precede the first unlock and readable protected files.
    if reloadOnActivation || !storageReadable {
      loadStorage()
      reloadOnActivation = false
    }
    if activeScope != accountScope {
      generation = UUID()
    }
    activeScope = accountScope
    self.hostScopes = hostScopes
  }

  func suspend() {
    generation = UUID(); activeScope = nil; hostScopes = []
  }

  @discardableResult
  func enqueue(_ operation: RemoteOperation, grant: PairingGrant, phone: DeviceIdentity, now: Date = .now) throws -> UUID {
    guard isEnabled, isActive(grant.accountScope), grant.status == .active else { throw OutboxError.unavailable }
    let publicPhone = try phone.publicIdentity
    let mac = try DevicePublicIdentity(id: grant.macID, publicKey: grant.macPublicKey)
    try grant.checkReceipt(mac: mac, phone: publicPhone, accountScope: grant.accountScope, now: Self.milliseconds(now))
    let expiry: Date = if case let .replyToDecision(_, _, _, deadline, _) = operation {
      min(now.addingTimeInterval(operation.maximumLifetime), Date(milliseconds: deadline))
    } else {
      now.addingTimeInterval(operation.maximumLifetime)
    }
    let request = try RemoteRequest(requestID: UUID(), phoneID: phone.id, destinationMacID: grant.macID, accountScope: grant.accountScope,
                                    createdAt: now, expiresAt: expiry, operation: operation)
    let signed = try phone.sign(request: request, grantID: grant.grantID)
    let entry = try OutboxEntry(signedRequest: signed, macPublicKey: grant.macPublicKey, phonePublicKey: publicPhone.publicKey)
    var replacement = Self.current(entries, now: now) + [entry]
    while true {
      do {
        try save(replacement, reservingReceipts: true)
        return request.requestID
      } catch OutboxError.full {
        guard let oldest = replacement.filter({ $0.receipt?.status.isTerminal == true && $0.receipt?.protectedOutcome == false })
          .min(by: { ($0.receipt?.updatedAt ?? 0, $0.id.uuidString) < ($1.receipt?.updatedAt ?? 0, $1.id.uuidString) }) else { throw OutboxError.full }
        replacement.removeAll { $0.id == oldest.id }
      }
    }
  }

  /// `viaLink` is the same-Wi-Fi link to the Mac, tried first; its receipt within the link's timeout settles delivery, so the
  /// request never also goes to iCloud. Without one in time the request goes to iCloud as before.
  /// `viaServer` answers as `CompanionServer.post`: nil when nothing left this phone.
  func deliver(_ requestID: UUID, via cloud: any CompanionCloud, grant: PairingGrant, now: Date = .now, serverOnly: Bool = false,
               viaLink: (@MainActor (LinkMessage, UUID) async -> SignedPayload?)? = nil,
               viaServer: (@MainActor (LinkMessage) async -> Bool?)? = nil) async
  {
    guard isEnabled, !busy.contains(requestID), let entry = entries.first(where: { $0.id == requestID }), isActive(entry.request.accountScope),
          entry.withdrawnAt == nil else { return }
    busy.insert(requestID)
    defer { release([requestID]) }
    let current = generation
    do {
      guard grant.grantID == entry.grantID, grant.status == .active, grant.macID == entry.request.destinationMacID,
            grant.macPublicKey == entry.macPublicKey else { throw OutboxError.unavailable }
      try grant.checkReceipt(mac: DevicePublicIdentity(id: grant.macID, publicKey: entry.macPublicKey),
                             phone: DevicePublicIdentity(id: entry.request.phoneID, publicKey: entry.phonePublicKey), accountScope: entry.request.accountScope, now: Self.milliseconds(now))
      if entry.receipt != nil {
        return
      }
      if entry.request.operation.isLiveOnly {
        // Made now or not at all: one try by a live path, never again and never through iCloud, so a sleeping Mac never makes it later.
        guard entry.delivery == .localUnsent, entry.request.expiresAt > now else { return }
        var attempted = entry
        attempted.delivery = .unconfirmed
        try replace(attempted)
        if let viaLink, let signed = await viaLink(.request(entry.signedRequest), entry.id) {
          try check(current)
          attempted.delivery = .link
          try adopt(signed, for: attempted, now: now)
        }
        return
      }
      let viaICloud = entry.request.accountScope == activeScope && !serverOnly
      if viaICloud, entry.delivery != .localUnsent, try await readReceipt(entry, via: cloud, generation: current, now: now) {
        return
      }
      guard entry.request.expiresAt > now else { throw OutboxError.expired }
      var attempted = entry
      attempted.delivery = .unconfirmed
      try replace(attempted)
      guard viaICloud else {
        // A task host has no iCloud, nor a Mac in flow 2, whose server keeps it on disk: the server carries the request, again after a
        // failed try, and its receipt comes back that way.
        guard let viaServer, let taken = await viaServer(.request(entry.signedRequest)) else {
          // Nothing left this phone, so it stays as it was: one never sent can still be discarded.
          try check(current)
          try replace(entry)
          throw OutboxError.unavailable
        }
        guard taken else { throw OutboxError.unavailable }
        try check(current)
        attempted.onServer = true
        try replace(attempted)
        message = nil
        return
      }
      if entry.delivery == .localUnsent, let viaLink, let signed = await viaLink(.request(entry.signedRequest), entry.id) {
        try check(current)
        var linked = attempted
        linked.delivery = .link
        if (try? adopt(signed, for: linked, now: now)) != nil {
          message = nil
          return
        }
      }
      // A Mac that isn't connected gets it from its server when it's back, sooner than from iCloud.
      if entry.delivery == .localUnsent, let viaServer, await viaServer(.request(entry.signedRequest)) == true {
        try check(current)
        attempted.onServer = true
        try replace(attempted)
      }
      let document = try CloudDocument(key: CloudDocument.key(.remoteRequest, id: entry.id), kind: .remoteRequest,
                                       macID: entry.request.destinationMacID, expiresAt: entry.request.expiresAt, payload: entry.signedRequest.encoded())
      // Someone waits on a request, so it never waits for the budget.
      try await CloudBudget.$priority.withValue(.urgent) { try await cloud.putDocument(document, accountScope: entry.request.accountScope) }
      try check(current)
      attempted.delivery = .cloudSubmitted
      try replace(attempted)
      message = nil
    } catch {
      if generation == current {
        message = Self.safeMessage(error)
      }
    }
  }

  @discardableResult
  func refresh(via cloud: any CompanionCloud, now: Date = .now) async -> Bool {
    guard isEnabled, let scope = activeScope else { return false }
    let current = generation
    let kept = Self.current(entries, now: now)
    if kept.count != entries.count {
      try? save(kept)
    }
    let open = entries.filter { $0.request.accountScope == scope && $0.delivery != .localUnsent && !$0.isFinal }
    let waiting = open.filter { !busy.contains($0.id) }
    guard !waiting.isEmpty else { return waiting.count == open.count }
    busy.formUnion(waiting.map(\.id))
    defer { release(waiting.map(\.id)) }
    let keys = waiting.map { CloudDocument.key(.remoteReceipt, id: $0.id) }
    // One request for them all, not one each: an Assistant message's receipt stays open for weeks. A record that can't be read
    // fails the whole request, so then each is read on its own.
    var batch: [String: CloudDocument]?
    do {
      batch = try await Self.receipts(keys, of: waiting, via: cloud, scope: scope)
      try check(current)
    } catch CloudKitConnectionError.invalidCloudData {
      batch = nil
    } catch CloudKitConnectionError.unsupportedVersion {
      batch = nil
    } catch {
      if generation == current {
        message = Self.safeMessage(error)
      }
      return false
    }
    var complete = waiting.count == open.count
    for (entry, key) in zip(waiting, keys) {
      do {
        if let batch {
          if let document = batch[key] {
            try adoptReceipt(document, for: entry, now: now)
          }
        } else {
          _ = try await readReceipt(entry, via: cloud, generation: current, now: now)
        }
      } catch {
        complete = false
        if generation == current {
          message = Self.safeMessage(error)
        }
      }
      if generation != current || Task.isCancelled {
        return false
      }
    }
    return complete
  }

  /// Only a request never attempted in CloudKit can be discarded as unsent.
  func discardUnsent(_ id: UUID) throws {
    guard let entry = entries.first(where: { $0.id == id }), isActive(entry.request.accountScope),
          entry.delivery == .localUnsent, entry.receipt == nil, !busy.contains(id) else { throw OutboxError.unavailable }
    try save(entries.filter { $0.id != id })
  }

  /// Takes back a request its Mac hasn't taken: one still on this phone is dropped; one sent is removed from iCloud, then kept,
  /// hidden, for `withdrawnFor`, so the receipt of a Mac that fetched it just before still lands and shows. Throws when the Mac
  /// already answered, by the link or iCloud.
  func withdraw(_ id: UUID, via cloud: any CompanionCloud, now: Date = .now) async throws {
    // A delivery in flight finishes first: its link exchange may be handing the request over (two seconds at most), or its
    // iCloud save may be landing.
    for _ in 0 ..< 100 where busy.contains(id) {
      try await Task.sleep(for: .milliseconds(100))
    }
    guard let entry = entries.first(where: { $0.id == id }), isActive(entry.request.accountScope), entry.receipt == nil, entry.withdrawnAt == nil,
          !busy.contains(id) else { throw OutboxError.unavailable }
    if entry.delivery == .localUnsent {
      try save(entries.filter { $0.id != id })
      return
    }
    // What a task host's server took can't be taken back: only iCloud keeps a request a Mac hasn't fetched yet.
    guard entry.request.accountScope == activeScope else { throw OutboxError.unavailable }
    busy.insert(id)
    defer { release([id]) }
    let current = generation
    try await cloud.removeDocument(CloudDocument.key(.remoteRequest, id: id), macID: entry.request.destinationMacID, accountScope: entry.request.accountScope,
                                   matchingPayload: nil)
    try check(current)
    if try await readReceipt(entry, via: cloud, generation: current, now: now) {
      throw OutboxError.unavailable
    }
    var withdrawn = entry
    withdrawn.withdrawnAt = now
    try replace(withdrawn)
  }

  /// How long a withdrawn request waits for a late receipt. A Mac publishes one within seconds of fetching a request.
  // ponytail: a Mac that fetched it and slept before admitting it answers after this, unseen here; its Home read still shows
  // what it did.
  static let withdrawnFor: TimeInterval = 120

  static let hardLifetime: TimeInterval = 90 * 86400

  /// How long after its request expired a receipt can still arrive.
  static let receiptWait: TimeInterval = 3 * 86400

  private func readReceipt(_ entry: OutboxEntry, via cloud: any CompanionCloud, generation current: UUID, now: Date) async throws -> Bool {
    let document = try await cloud.document(for: CloudDocument.key(.remoteReceipt, id: entry.id), macID: entry.request.destinationMacID,
                                            accountScope: entry.request.accountScope)
    try check(current)
    guard let document else { return false }
    try adoptReceipt(document, for: entry, now: now)
    return true
  }

  private func adoptReceipt(_ document: CloudDocument, for entry: OutboxEntry, now: Date) throws {
    guard document.kind == .remoteReceipt, document.macID == entry.request.destinationMacID else { throw OutboxError.invalidReceipt }
    try adopt(SignedPayload.decode(document.payload), for: entry, expiresAt: document.expiresAt, now: now)
  }

  /// A receipt the Mac sent over the link or its server after its first answer, such as a request completing, or while the
  /// request's iCloud save was still landing. One for a request busy with iCloud lands once that's done, so the two never race.
  /// The latest receipt for a request this phone made, if one came.
  func receipt(_ id: UUID) -> RequestReceipt? {
    entries.first { $0.id == id }?.receipt
  }

  func adoptLinkReceipt(_ signed: SignedPayload, now: Date = .now) {
    guard isEnabled, let requestID = try? RequestReceipt.decode(signed.payload).requestID else { return }
    guard !busy.contains(requestID) else {
      held[requestID] = signed
      return
    }
    guard let entry = entries.first(where: { $0.id == requestID }), isActive(entry.request.accountScope) else { return }
    try? adopt(signed, for: entry, now: now)
  }

  /// Ends a delivery, a look or a withdrawal; a receipt that came directly meanwhile lands now.
  private func release(_ ids: [UUID]) {
    busy.subtract(ids)
    for id in ids {
      if let signed = held.removeValue(forKey: id) {
        adoptLinkReceipt(signed)
      }
    }
  }

  /// A signed receipt for this entry, from iCloud (whose record carries its expiry) or from the link.
  private func adopt(_ signed: SignedPayload, for entry: OutboxEntry, expiresAt: Date? = nil, now: Date) throws {
    let receipt = try signed.verifiedReceipt(request: entry.signedRequest, mac: DevicePublicIdentity(id: entry.request.destinationMacID, publicKey: entry.macPublicKey),
                                             accountScope: entry.request.accountScope, now: Self.milliseconds(now))
    if let expiresAt {
      guard Int64((expiresAt.timeIntervalSince1970 * 1000).rounded()) == receipt.expiresAt else { throw OutboxError.invalidReceipt }
    }
    if let previous = entry.receipt {
      try receipt.checkSupersedes(previous)
      if receipt == previous {
        return
      }
    }
    var updated = entry
    updated.signedReceipt = signed
    updated.receipt = receipt
    try replace(updated)
  }

  private func replace(_ entry: OutboxEntry) throws {
    guard let index = entries.firstIndex(where: { $0.id == entry.id }) else { throw OutboxError.unavailable }
    var updated = entries
    updated[index] = entry
    try save(updated)
  }

  private struct Saved: Codable { let version: Int; let entries: [OutboxEntry] }

  /// The saved file read entry by entry; one that no longer reads is nil.
  private struct Stored: Decodable {
    struct Readable: Decodable {
      let entry: OutboxEntry?

      init(from decoder: any Decoder) throws {
        entry = try? OutboxEntry(from: decoder)
      }
    }

    let version: Int
    let entries: [Readable]
  }

  private func save(_ updated: [OutboxEntry], reservingReceipts: Bool = false) throws {
    guard storageReadable, let file else { throw OutboxError.storageUnavailable }
    guard updated.count <= Self.maximumCount else { throw OutboxError.full }
    let encoder = JSONEncoder()
    encoder.outputFormatting = [.withoutEscapingSlashes]
    let data = try encoder.encode(Saved(version: 1, entries: updated))
    // Admission reserves enough space to retain a maximum-sized receipt for every accepted local request.
    let reserve = reservingReceipts ? try updated.reduce(0) { total, entry in
      try total + max(0, 18 * 1024 - (entry.signedReceipt?.encoded().count ?? 0))
    } : 0
    guard data.count + reserve <= Self.maximumBytes else { throw OutboxError.full }
    do {
      var folder = file.deletingLastPathComponent()
      try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
      var excluded = URLResourceValues()
      excluded.isExcludedFromBackup = true
      try folder.setResourceValues(excluded)
      try data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
      entries = updated
    } catch { throw OutboxError.storageUnavailable }
  }

  /// A settled entry leaves 30 days after it settles. One with no receipt leaves `receiptWait` after its request expired, when no
  /// receipt can still come: the Mac never starts an expired request, and iCloud keeps a receipt 3 days. Until then it shows as
  /// its outcome unknown. Even one whose outcome stays protected leaves after `hardLifetime`, about when the Mac drops it.
  /// Each receipt comes from its own Mac's outbox: one request per Mac a request waits on.
  private static func receipts(_ keys: [String], of waiting: [OutboxEntry], via cloud: any CompanionCloud,
                               scope: String) async throws -> [String: CloudDocument]
  {
    var found: [String: CloudDocument] = [:]
    for (mac, pairs) in Dictionary(grouping: zip(keys, waiting), by: { $0.1.request.destinationMacID }) {
      try await found.merge(cloud.documents(for: pairs.map(\.0), macID: mac, accountScope: scope)) { $1 }
    }
    return found
  }

  private static func current(_ entries: [OutboxEntry], now: Date) -> [OutboxEntry] {
    entries.filter { entry in
      guard now.timeIntervalSince(entry.request.createdAt) < hardLifetime else { return false }
      if let withdrawnAt = entry.withdrawnAt, entry.receipt == nil {
        return now.timeIntervalSince(withdrawnAt) < withdrawnFor
      }
      guard let receipt = entry.receipt else {
        return entry.request.expiresAt.timeIntervalSince1970 + receiptWait > now.timeIntervalSince1970
      }
      guard receipt.status.isTerminal, !receipt.protectedOutcome else { return true }
      return max(entry.request.expiresAt.timeIntervalSince1970, Double(receipt.updatedAt) / 1000) + 30 * 86400 > now.timeIntervalSince1970
    }
  }

  private func check(_ current: UUID) throws {
    try Task.checkCancellation()
    guard generation == current else { throw CloudKitConnectionError.accountChanged }
  }

  private static func milliseconds(_ date: Date) -> Int64 {
    Int64((date.timeIntervalSince1970 * 1000).rounded())
  }

  private static func safeMessage(_ error: any Error) -> String {
    if let error = error as? OutboxError {
      return error.localizedDescription
    }
    if let error = error as? CloudKitConnectionError {
      return error.localizedDescription
    }
    return "The request's outcome could not be verified. Its original identity has been kept for reconciliation."
  }
}
