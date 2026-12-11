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
import CryptoKit
import Foundation
import Observation
import ShiftingSync

struct ReadAddress: Hashable {
  let macID: UUID
  let query: ReadQuery
}

struct ReadViewState {
  var sourceGrant: PairingGrant?
  var data: ReadData?
  var generatedAt: Date?
  var isWaiting = false
  var isUnavailable = false
  var message: String?
  var isCached = false
  /// Answered by this iPhone from GitHub or GitLab rather than by a Mac.
  var isHosted = false
  var isStale: Bool {
    isCached || generatedAt.map { Date.now.timeIntervalSince($0) > 60 } ?? true
  }

  func isFreshForAction(on macID: UUID, grant: PairingGrant, now: Date) -> Bool {
    guard !isCached, !isUnavailable, let generatedAt else { return false }
    return (-30 ..< 60).contains(now.timeIntervalSince(generatedAt))
      && grant.macID == macID && grant.status == .active && grant.expiresAt > Int64(now.timeIntervalSince1970 * 1000)
  }
}

extension PairingGrant {
  /// Authority follows the grant, account, and device keys across lease renewals.
  func hasSameAuthority(as other: PairingGrant) -> Bool {
    status == .active && other.status == .active && grantID == other.grantID && accountScope == other.accountScope
      && macID == other.macID && macPublicKey == other.macPublicKey && phoneID == other.phoneID && phonePublicKey == other.phonePublicKey
  }
}

/// Where a read's current request is: when it was made, when iCloud had it, and when its Mac's answer came, by this iPhone's clock.
struct ReadProgress: Equatable {
  let askedAt: Date
  var inICloudAt: Date?
  var answeredAt: Date?
}

/// Reads are short-lived interests, separate from the durable action outbox.
@MainActor
@Observable
final class CompanionReadService {
  private(set) var states: [ReadAddress: ReadViewState] = [:]
  /// Each read's request on its way, so a page can say which step its wait is at.
  private(set) var progress: [ReadAddress: ReadProgress] = [:]
  /// Watched reads whose Mac has answered again on its own, which says it answers them as they change.
  private(set) var watched: Set<ReadAddress> = []
  /// The iCloud account's scope: its reads go through iCloud too.
  private var scope: String?
  /// Each paired task host's own scope: a host has no iCloud, so its reads go by its server alone.
  private var hostScopes: Set<String> = []
  private var sources: [UUID: SourceRevision] = [:]
  private var generation = UUID()
  @ObservationIgnored private var pending: [ReadAddress: PendingRead] = [:]
  @ObservationIgnored private var active: Set<ReadAddress> = []
  @ObservationIgnored private var busy: Set<ReadAddress> = []
  @ObservationIgnored private var touched: [ReadAddress: Date] = [:]
  @ObservationIgnored private let clock: @Sendable () -> Date
  @ObservationIgnored private let cache: CompanionSnapshotCache
  /// Each repository's first pull request page as this iPhone last read it from GitHub or GitLab, beside the Mac's signed views.
  @ObservationIgnored private let lists: CompanionSnapshotCache
  @ObservationIgnored private var expiryTask: Task<Void, Never>?
  /// When the scheduled sweep runs, in Unix milliseconds.
  @ObservationIgnored private var nextExpiry: Int64?

  static var defaultDirectory: URL? {
    FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first?
      .appending(path: "CompanionViews", directoryHint: .isDirectory)
  }

  /// What a read that failed says.
  nonisolated static let notRefreshed = "This view could not be refreshed. Showing the last received data, if available."

  init(cacheDirectory: URL? = CompanionReadService.defaultDirectory, clock: @escaping @Sendable () -> Date = { .now }) {
    self.clock = clock
    cache = CompanionSnapshotCache(directory: cacheDirectory)
    lists = CompanionSnapshotCache(directory: cacheDirectory?.appendingPathExtension("lists"))
  }

  /// Reads for the iCloud account and the paired task hosts. Another account starts over; a host paired or forgotten keeps the rest.
  func activate(accountScope: String, hostScopes: Set<String> = []) {
    guard scope != accountScope || self.hostScopes != hostScopes else { expireViews(); return }
    if scope != accountScope {
      suspend()
      scope = accountScope
    }
    self.hostScopes = hostScopes
    cache.retainOnly(scopes: hostScopes.union([accountScope]))
    lists.retainOnly(scopes: hostScopes.union([accountScope]))
    expireViews()
  }

  /// A read this phone makes now: for its iCloud account, or for a paired host.
  private func isActive(_ accountScope: String) -> Bool {
    scope != nil && (accountScope == scope || hostScopes.contains(accountScope))
  }

  private var activeScopes: [String] {
    scope.map { [$0] + hostScopes.sorted() } ?? []
  }

  func suspend() {
    pause()
    scope = nil
    hostScopes = []
    sources = [:]
    states = [:]
  }

  /// Stops every read until `activate(accountScope:)` while what shows stays: iCloud posts its account notice on many a wake when
  /// only the account's status changed. Another account's `activate` clears it, as `suspend` does when there is no account.
  func pause() {
    expiryTask?.cancel()
    expiryTask = nil
    nextExpiry = nil
    generation = UUID()
    pending = [:]
    progress = [:]
    active = []
    busy = []
    touched = [:]
  }

  /// Keeps a read this iPhone answered itself, such as a pull request from GitHub or GitLab, beside the Mac's reads.
  func adopt(_ state: ReadViewState, query: ReadQuery, macID: UUID) {
    states[ReadAddress(macID: macID, query: query)] = state
  }

  func state(_ query: ReadQuery, macID: UUID) -> ReadViewState {
    var value = states[ReadAddress(macID: macID, query: query)] ?? ReadViewState()
    let now = clock()
    value.data = value.generatedAt.map { now.timeIntervalSince($0) < 86400 } == true
      ? value.data?.retainingDisplay(at: Int64(now.timeIntervalSince1970 * 1000)) : nil
    return value
  }

  /// The check before a read failed, so it wasn't asked. A view with nothing to show says so; what shows stays as it is.
  func couldNotAsk(_ query: ReadQuery, macID: UUID) {
    let address = ReadAddress(macID: macID, query: query)
    guard states[address]?.data == nil else { return }
    states[address, default: ReadViewState()].isWaiting = false
    states[address]?.message = Self.notRefreshed
    touched[address] = clock()
  }

  /// This read was asked in iCloud and waits there for its Mac's answer.
  func isInICloud(_ address: ReadAddress) -> Bool {
    states[address]?.isWaiting == true && pending[address]?.submitted == true
  }

  /// A new source generation invalidates old authority and every raw signed read for this Mac.
  func adoptSource(_ source: SourceRevision, macID: UUID) {
    guard sources[macID] != source else { return }
    if sources[macID] != nil {
      clear(macID: macID)
    }
    sources[macID] = source
  }

  func clear(macID: UUID) {
    let addresses = Set(states.keys).union(pending.keys).filter { $0.macID == macID }
    for address in addresses {
      if let record = pending[address], isActive(record.interest.accountScope), let id = try? record.interest.cacheID {
        cache.remove(documentID: id, scope: record.interest.accountScope)
      }
      states.removeValue(forKey: address)
      pending.removeValue(forKey: address)
      progress.removeValue(forKey: address)
      active.remove(address)
      touched.removeValue(forKey: address)
    }
    // Previously cached views for this Mac must not return after revocation or forgetting.
    for scope in activeScopes {
      cache.remove(scope: scope) { data in
        (try? JSONDecoder().decode(StoredRead.self, from: data).interest.destinationMacID) == macID
      }
      lists.remove(scope: scope) { (try? JSONDecoder().decode(SavedList.self, from: $0).macID) == macID }
    }
  }

  /// A repository's first pull request page as this iPhone last read it, shown when a screen first asks instead of after the host
  /// answers: cached and without heads, so it authorizes nothing, and only for the grant, sign-in and Mac source it was read under.
  func showSavedList(_ query: ReadQuery, grant: PairingGrant, account: String) -> Bool {
    let address = ReadAddress(macID: grant.macID, query: query)
    guard case let .pullRequests(workspaceID, 1, _) = query, states[address] == nil, isActive(grant.accountScope), let source = sources[grant.macID],
          let data = lists.load(documentID: Self.listID(macID: grant.macID, workspaceID: workspaceID, account: account), scope: grant.accountScope),
          let saved = try? JSONDecoder().decode(SavedList.self, from: data), saved.macID == grant.macID, saved.grantID == grant.grantID,
          saved.account == account, saved.source == source, saved.list.workspaceID == workspaceID, saved.list.page == 1,
          (try? saved.list.validate()) != nil else { return false }
    states[address] = ReadViewState(sourceGrant: grant, data: .pullRequests(saved.list), generatedAt: Date(milliseconds: saved.list.generatedAt),
                                    isCached: true, isHosted: true)
    touched[address] = clock()
    return true
  }

  func saveList(_ list: ReadPullRequests, grant: PairingGrant, account: String) {
    guard list.page == 1, isActive(grant.accountScope), let source = sources[grant.macID],
          let data = try? JSONEncoder().encode(SavedList(macID: grant.macID, grantID: grant.grantID, account: account, source: source, list: list.headless))
    else { return }
    lists.save(data, documentID: Self.listID(macID: grant.macID, workspaceID: list.workspaceID, account: account), scope: grant.accountScope)
  }

  /// Signing out of a host, or the host no longer showing a repository, ends its saved pages.
  func removeLists(account: String? = nil, macID: UUID? = nil, workspaceID: String? = nil) {
    for scope in activeScopes {
      lists.remove(scope: scope) { data in
        guard let saved = try? JSONDecoder().decode(SavedList.self, from: data) else { return true }
        return (account.map { $0 == saved.account } ?? true) && (macID.map { $0 == saved.macID } ?? true) && (workspaceID.map { $0 == saved.list.workspaceID } ?? true)
      }
    }
  }

  private struct SavedList: Codable {
    let macID: UUID
    let grantID: UUID
    let account: String
    let source: SourceRevision
    let list: ReadPullRequests
  }

  private static func listID(macID: UUID, workspaceID: String, account: String) -> UUID {
    let digest = Array(SHA256.hash(data: Data("Shifting.pullRequestList.v1\n\(macID.uuidString.lowercased())\n\(workspaceID)\n\(account)".utf8)))
    return digest.withUnsafeBufferPointer { NSUUID(uuidBytes: $0.baseAddress) as UUID }
  }

  /// `background` marks a read no one is waiting on, such as Home's Today and results, which gives up its slot to one someone is.
  /// `viaLink` is the same-Wi-Fi link to the Mac, tried before iCloud; it returns the Mac's signed answer or nil.
  func load(_ query: ReadQuery, grant: PairingGrant, phone: DeviceIdentity, via cloud: any CompanionCloud, now: Date = .now, forceRefresh: Bool = false,
            background: Bool = false, serverOnly: Bool = false, viaLink: (@MainActor (LinkMessage, UUID) async -> SignedPayload?)? = nil) async
  {
    let address = ReadAddress(macID: grant.macID, query: query)
    guard let source = sources[grant.macID], isActive(grant.accountScope), !busy.contains(address) else { return }
    // The scheduled sweep clears expired views; a read never scans the whole cache.
    active.insert(address)
    busy.insert(address)
    let current = generation
    defer {
      if generation == current {
        busy.remove(address)
      }
    }
    let milliseconds = Int64(now.timeIntervalSince1970 * 1000)
    do {
      let mac = try DevicePublicIdentity(id: grant.macID, publicKey: grant.macPublicKey)
      try grant.checkReceipt(mac: mac, phone: phone.publicIdentity, accountScope: grant.accountScope, now: milliseconds)
      guard grant.status == .active else { throw PairingError.revoked }
      let id = try query.cacheID(accountScope: grant.accountScope, macID: mac.id, phoneID: phone.id)
      if let previous = pending[address], previous.interest.grantID != grant.grantID || previous.interest.phoneID != grant.phoneID {
        states.removeValue(forKey: address)
        pending.removeValue(forKey: address)
      }
      if let original = states[address]?.sourceGrant,
         original.grantID != grant.grantID || original.phoneID != grant.phoneID || original.macPublicKey != grant.macPublicKey || original.phonePublicKey != grant.phonePublicKey
      {
        states.removeValue(forKey: address)
        pending.removeValue(forKey: address)
      }
      if states[address] == nil {
        states[address] = restored(id: id, query: query, grant: grant, mac: mac, now: milliseconds)
      }
      if let generated = states[address]?.generatedAt, now.timeIntervalSince(generated) >= 86400 {
        states[address] = ReadViewState()
        cache.remove(documentID: id, scope: grant.accountScope)
      }
      touched[address] = now
      trimMemory()
      if !forceRefresh, let previous = pending[address], previous.interest.expiresAt > milliseconds, let completed = previous.completedAt, now.timeIntervalSince(completed) < 20 {
        return
      }
      // Each write to `states` redraws every view that reads it; skip the ones that change nothing. A read waiting for a slot
      // waits too, so its view asks again in seconds.
      if states[address]?.isWaiting == false {
        states[address]?.isWaiting = true
      }
      if states[address]?.message != nil {
        states[address]?.message = nil
      }
      if pending[address] == nil || pending[address]?.completedAt != nil || pending[address]!.interest.expiresAt <= milliseconds {
        guard admit(address, background: background, now: milliseconds, via: cloud) else { return }
        let interest = try ReadInterest(grantID: grant.grantID, phoneID: phone.id, destinationMacID: mac.id,
                                        accountScope: grant.accountScope, createdAt: milliseconds, expiresAt: milliseconds + 300_000, query: query)
        pending[address] = try PendingRead(interest: interest, signed: phone.sign(interest: interest), background: background)
        progress[address] = ReadProgress(askedAt: now)
      } else if !background {
        pending[address]?.background = false
      }
      guard var record = pending[address] else { return }
      var linked: SignedPayload?
      // The link first; a read it doesn't answer in time goes to iCloud and stays there. One sent to iCloud before the link was
      // up, as at launch, is offered to the link once, so a linked Mac answers it in moments rather than iCloud in a minute.
      if !record.submitted || !record.linkTried, let viaLink {
        record.linkTried = true
        pending[address] = record
        linked = await viaLink(.interest(record.signed), record.interest.requestID)
        guard generation == current, sources[grant.macID] == source, active.contains(address), pending[address]?.interest.requestID == record.interest.requestID else { return }
      }
      var document: CloudDocument?
      if linked == nil {
        // A task host has no iCloud, nor a Mac in flow 2: a read its server didn't answer in time waits for the view to ask again.
        guard grant.accountScope == scope, !serverOnly else { return }
        if !record.submitted {
          let interest = try CloudDocument(key: CloudDocument.key(.readInterest, id: id), kind: .readInterest, macID: mac.id,
                                           expiresAt: Date(milliseconds: record.interest.expiresAt), payload: record.signed.encoded())
          try await cloud.putDocument(interest, accountScope: grant.accountScope)
          guard generation == current, sources[grant.macID] == source, active.contains(address), pending[address]?.interest.requestID == record.interest.requestID else {
            try? await cloud.removeDocument(interest.key, macID: mac.id, accountScope: grant.accountScope, matchingPayload: interest.payload)
            return
          }
          record.submitted = true
          pending[address] = record
          progress[address]?.inICloudAt = clock()
          // Its answer can't be there yet; the view looks again in seconds.
          return
        }
        document = try await cloud.document(for: CloudDocument.key(.readProjection, id: id), macID: mac.id, accountScope: grant.accountScope)
        guard generation == current, sources[grant.macID] == source, active.contains(address), pending[address]?.interest.requestID == record.interest.requestID else { return }
      }
      guard linked != nil || document != nil else { return }
      // Checked off the main thread, which each answer held for 10–25 ms on the phone. Only the read still waiting for it takes the
      // checked answer, or its failure: the page may have gone, the Mac been forgotten, or a newer read answered meanwhile.
      let checked: Checked?
      do {
        checked = try await Self.check(linked: linked, document: document, interest: record.interest, mac: mac, accountScope: grant.accountScope,
                                       source: source, query: query, now: milliseconds, clock: clock)
      } catch {
        guard generation == current, sources[grant.macID] == source, active.contains(address), pending[address]?.interest.requestID == record.interest.requestID else { return }
        throw error
      }
      guard let checked, generation == current, sources[grant.macID] == source, active.contains(address),
            pending[address]?.interest.requestID == record.interest.requestID else { return }
      let projection = checked.projection
      if projection.status == .failed {
        // A failed refresh neither replaces the last signed success nor renews its action authority.
        states[address, default: ReadViewState()].message = Self.notRefreshed
        states[address]?.isWaiting = false
        let hasCachedData = states[address]?.data != nil
        states[address]?.isCached = hasCachedData
        record.completedAt = now
        pending[address] = record
        return
      }
      guard projection.source == sources[grant.macID] else { throw PairingError.invalidData }
      // Persist an unavailable scope too: an older success must not reappear as usable after the Mac invalidates it.
      if projection.status == .unavailable {
        cache.remove(documentID: id, scope: grant.accountScope)
      }
      cache.save(checked.stored, documentID: id, scope: grant.accountScope)
      states[address] = ReadViewState(sourceGrant: grant, data: checked.value, generatedAt: Date(milliseconds: projection.generatedAt),
                                      isUnavailable: projection.status == .unavailable)
      scheduleExpiry(for: states[address])
      record.completedAt = now
      pending[address] = record
      progress[address]?.answeredAt = clock()
      // Answered by the link while iCloud still holds it: withdrawn there, so the Mac doesn't answer it twice.
      if linked != nil, record.submitted, let bytes = try? record.signed.encoded() {
        try? await cloud.removeDocument(CloudDocument.key(.readInterest, id: id), macID: grant.macID, accountScope: grant.accountScope, matchingPayload: bytes)
      }
    } catch {
      guard generation == current, active.contains(address) else { return }
      states[address]?.isWaiting = false
      guard !Task.isCancelled, !(error is CancellationError) else { return }
      states[address, default: ReadViewState()].message = Self.notRefreshed
      let hasCachedData = states[address]?.data != nil
      states[address]?.isCached = hasCachedData
    }
  }

  /// An answer as checked: its verified projection, its data and the entry the cache keeps. A failed refresh carries neither.
  private struct Checked: Sendable {
    let projection: ReadProjection
    let value: ReadData?
    let stored: Data
  }

  /// The Mac's answer to `interest`, from the link or iCloud, checked as it always was and in the same order: decoded, matched to
  /// this attempt, its signature, grant and expiry verified, its source and iCloud record checked, then its data decoded. Runs off
  /// the main thread and stops when its task is cancelled. Nil when there is no answer yet, or it answers an earlier attempt.
  @concurrent private nonisolated static func check(linked: SignedPayload?, document: CloudDocument?, interest: ReadInterest, mac: DevicePublicIdentity,
                                                    accountScope: String, source: SourceRevision, query: ReadQuery, now: Int64,
                                                    clock: @Sendable () -> Date) async throws -> Checked?
  {
    try Task.checkCancellation()
    guard let signed = try linked ?? document.map({ try SignedPayload.decode($0.payload) }) else { return nil }
    let decoded = try ReadProjection.decode(signed.payload)
    // A prior response may still occupy this deterministic cache key while the Mac handles this attempt.
    guard decoded.requestID == interest.requestID else { return nil }
    let projection = try signed.verifiedReadProjection(interest: interest, mac: mac, accountScope: accountScope, now: max(now, Int64(clock().timeIntervalSince1970 * 1000)))
    guard projection.source == source else { throw PairingError.invalidData }
    if let document {
      guard document.kind == .readProjection, document.macID == mac.id, document.expiresAt == Date(milliseconds: projection.expiresAt) else { throw PairingError.invalidData }
    }
    guard projection.status != .failed else { return Checked(projection: projection, value: nil, stored: Data()) }
    try Task.checkCancellation()
    let value = try projection.data.map { try ReadData.decode($0, query: query) }
    return try Checked(projection: projection, value: value, stored: JSONEncoder().encode(StoredRead(interest: interest, projection: signed)))
  }

  /// The signed read a page's watch carries: the one last asked, while it has `lasting` milliseconds left.
  func watchable(_ address: ReadAddress, lasting: Int64 = 60000, now: Date = .now) -> SignedPayload? {
    guard let record = pending[address], record.interest.expiresAt > Int64(now.timeIntervalSince1970 * 1000) + lasting else { return nil }
    return record.signed
  }

  func endWatch(_ address: ReadAddress) {
    if watched.contains(address) {
      watched.remove(address)
    }
  }

  /// An answer the Mac sent on its own for a watched read, as the read changed, checked as any answer to the read still asked; the
  /// page shows it when it's newer than what it shows. Nil when no read waits for it.
  func adoptWatched(_ signed: SignedPayload, now: Date = .now) async -> ReadAddress? {
    guard let requestID = try? ReadProjection.decode(signed.payload).requestID,
          let (address, record) = pending.first(where: { $0.value.interest.requestID == requestID }).map({ ($0.key, $0.value) }),
          let grant = states[address]?.sourceGrant, let source = sources[address.macID], isActive(grant.accountScope),
          let mac = try? DevicePublicIdentity(id: grant.macID, publicKey: grant.macPublicKey),
          let id = try? address.query.cacheID(accountScope: grant.accountScope, macID: mac.id, phoneID: record.interest.phoneID) else { return nil }
    let current = generation
    let checked = try? await Self.check(linked: signed, document: nil, interest: record.interest, mac: mac, accountScope: grant.accountScope,
                                        source: source, query: address.query, now: Int64(now.timeIntervalSince1970 * 1000), clock: clock)
    guard let checked, generation == current, sources[address.macID] == source, active.contains(address),
          pending[address]?.interest.requestID == requestID, checked.projection.status != .failed else { return nil }
    if !watched.contains(address) {
      watched.insert(address)
    }
    let projection = checked.projection
    guard Date(milliseconds: projection.generatedAt) > states[address]?.generatedAt ?? .distantPast else { return address }
    if projection.status == .unavailable {
      cache.remove(documentID: id, scope: grant.accountScope)
    }
    cache.save(checked.stored, documentID: id, scope: grant.accountScope)
    states[address] = ReadViewState(sourceGrant: grant, data: checked.value, generatedAt: Date(milliseconds: projection.generatedAt),
                                    isUnavailable: projection.status == .unavailable)
    scheduleExpiry(for: states[address])
    return address
  }

  func release(_ query: ReadQuery, macID: UUID, via cloud: any CompanionCloud) async {
    let address = ReadAddress(macID: macID, query: query)
    active.remove(address)
    progress.removeValue(forKey: address)
    if states[address]?.isWaiting == true {
      states[address]?.isWaiting = false
    }
    guard let record = pending.removeValue(forKey: address), record.interest.accountScope == scope, let id = try? record.interest.cacheID,
          let bytes = try? record.signed.encoded() else { return }
    // Views release as they disappear, from a task that is already cancelled, and CloudKit refuses work from a cancelled task.
    let key = CloudDocument.key(.readInterest, id: id)
    let scope = record.interest.accountScope
    let mac = record.interest.destinationMacID
    await Task { try? await cloud.removeDocument(key, macID: mac, accountScope: scope, matchingPayload: bytes) }.value
  }

  /// A read's saved answer, put in memory before iCloud is reached: checked as every saved answer is, against the source this
  /// iPhone last verified, and cached, so it authorizes nothing until a current answer replaces it. False when none is usable.
  func showSaved(_ query: ReadQuery, grant: PairingGrant, phoneID: UUID, now: Date = .now) -> Bool {
    let address = ReadAddress(macID: grant.macID, query: query)
    guard states[address] == nil, isActive(grant.accountScope), sources[grant.macID] != nil,
          let id = try? query.cacheID(accountScope: grant.accountScope, macID: grant.macID, phoneID: phoneID),
          let mac = try? DevicePublicIdentity(id: grant.macID, publicKey: grant.macPublicKey) else { return false }
    let state = restored(id: id, query: query, grant: grant, mac: mac, now: Int64(now.timeIntervalSince1970 * 1000))
    guard state.data != nil else { return false }
    states[address] = state
    touched[address] = now
    return true
  }

  private func restored(id: UUID, query: ReadQuery, grant: PairingGrant, mac: DevicePublicIdentity, now: Int64) -> ReadViewState {
    do {
      guard let data = cache.load(documentID: id, scope: grant.accountScope) else { return ReadViewState() }
      let saved = try JSONDecoder().decode(StoredRead.self, from: data)
      guard sources[grant.macID] != nil, saved.interest.grantID == grant.grantID, saved.interest.phoneID == grant.phoneID, saved.interest.query == query else { throw PairingError.wrongDevice }
      try saved.projection.verify(publicKey: mac.publicKey, purpose: .readProjection)
      let projection = try ReadProjection.decode(saved.projection.payload)
      try projection.check(interest: saved.interest, mac: mac, accountScope: grant.accountScope)
      guard projection.generatedAt <= now + 30000, projection.generatedAt > now - 86_400_000 else { throw PairingError.expired }
      guard projection.source == sources[grant.macID] else { throw PairingError.invalidData }
      let value = try projection.data.map { try ReadData.decode($0, query: query) }
      if let deadline = try projection.displayExpiresAt, deadline <= now {
        // A redacted value can remain in memory, but the original signed body cannot remain on disk.
        cache.remove(documentID: id, scope: grant.accountScope)
      }
      return ReadViewState(sourceGrant: grant, data: value?.retainingDisplay(at: now),
                           generatedAt: Date(milliseconds: projection.generatedAt),
                           isUnavailable: projection.status == .unavailable, isCached: true)
    } catch {
      cache.remove(documentID: id, scope: grant.accountScope)
      return ReadViewState()
    }
  }

  /// A new answer only moves the next sweep earlier.
  private func scheduleExpiry(for state: ReadViewState?) {
    guard let generated = state?.generatedAt, state?.data != nil else { return }
    let deadline = min(Int64(generated.timeIntervalSince1970 * 1000) + 86_400_000, state?.data?.nextDisplayExpiry ?? .max)
    guard nextExpiry.map({ deadline < $0 }) ?? true else { return }
    schedule(deadline, now: Int64(clock().timeIntervalSince1970 * 1000))
  }

  private func schedule(_ deadline: Int64, now: Int64) {
    expiryTask?.cancel()
    nextExpiry = deadline
    let delay = max(0.001, Double(deadline - now) / 1000)
    expiryTask = Task { [weak self] in
      do { try await Task.sleep(for: .seconds(delay)) } catch { return }
      self?.expireViews()
    }
  }

  private func expireViews() {
    expiryTask?.cancel()
    expiryTask = nil
    nextExpiry = nil
    guard scope != nil else { return }
    let now = Int64(clock().timeIntervalSince1970 * 1000)
    var next: Int64?
    for scope in activeScopes {
      cache.remove(scope: scope) { data in
        guard let saved = try? JSONDecoder().decode(StoredRead.self, from: data),
              let projection = try? ReadProjection.decode(saved.projection.payload) else { return true }
        let (cacheDeadline, overflow) = projection.generatedAt.addingReportingOverflow(86_400_000)
        guard !overflow else { return true }
        let deadline = min(cacheDeadline, (try? projection.displayExpiresAt) ?? Int64.max)
        if deadline <= now {
          return true
        }
        next = min(next ?? deadline, deadline)
        return false
      }
      // A saved pull request page older than a day no longer shows, so it leaves the disk too.
      lists.remove(scope: scope) { data in
        (try? JSONDecoder().decode(SavedList.self, from: data)).map { $0.list.generatedAt <= now - 86_400_000 } ?? true
      }
    }
    for address in Array(states.keys) {
      guard var state = states[address], state.data != nil, let generated = state.generatedAt else { continue }
      let cacheDeadline = Int64(generated.timeIntervalSince1970 * 1000) + 86_400_000
      if cacheDeadline <= now {
        state.data = nil
        states[address] = state
        continue
      }
      next = min(next ?? cacheDeadline, cacheDeadline)
      let retained = state.data?.retainingDisplay(at: now)
      if retained != state.data {
        state.data = retained
        states[address] = state
      }
      if let deadline = retained?.nextDisplayExpiry {
        next = min(next ?? deadline, deadline)
      }
    }
    if let next {
      schedule(next, now: now)
    }
  }

  /// Only a read still waiting in iCloud for its Mac's answer holds a slot: at most 8 for a Mac and 32 in all. A read someone is
  /// waiting on takes the slot of the least recently touched background read; that read's view asks again in seconds.
  private func admit(_ address: ReadAddress, background: Bool, now: Int64, via cloud: any CompanionCloud) -> Bool {
    let waiting = pending.filter { $0.value.completedAt == nil && $0.value.interest.expiresAt > now }
    let mine = waiting.filter { $0.key.macID == address.macID }
    guard let full = mine.count >= 8 ? mine : waiting.count >= 32 ? waiting : nil else { return true }
    guard !background, let (victim, record) = full.filter(\.value.background)
      .min(by: { touched[$0.key, default: .distantPast] < touched[$1.key, default: .distantPast] }) else { return false }
    pending.removeValue(forKey: victim)
    progress.removeValue(forKey: victim)
    if record.interest.accountScope == scope, let id = try? record.interest.cacheID, let bytes = try? record.signed.encoded() {
      let key = CloudDocument.key(.readInterest, id: id)
      let scope = record.interest.accountScope
      let mac = record.interest.destinationMacID
      Task { try? await cloud.removeDocument(key, macID: mac, accountScope: scope, matchingPayload: bytes) }
    }
    return true
  }

  private func trimMemory() {
    for address in touched.keys.sorted(by: { touched[$0, default: .distantPast] < touched[$1, default: .distantPast] }) where states.count > 32 && !active.contains(address) {
      states.removeValue(forKey: address)
      pending.removeValue(forKey: address)
      touched.removeValue(forKey: address)
    }
  }

  private struct PendingRead {
    let interest: ReadInterest
    let signed: SignedPayload
    var submitted = false
    var linkTried = false
    var completedAt: Date?
    var background = false
  }

  private struct StoredRead: Codable {
    let interest: ReadInterest
    let projection: SignedPayload
  }
}

private extension ReadPullRequests {
  /// Without heads, so a saved page can't stand in for a current read in an action.
  var headless: Self {
    var copy = self
    copy.pullRequests = pullRequests.map { row in
      ReadPullRequest(id: row.id, number: row.number, repository: row.repository, title: row.title, author: row.author, state: row.state, draft: row.draft,
                      updatedAt: row.updatedAt, expiresAt: row.expiresAt, origin: row.origin, requestedReviewers: row.requestedReviewers,
                      reviewRequester: row.reviewRequester, ciStatus: row.ciStatus, expectedHead: nil, truncated: row.truncated, checks: row.checks,
                      comments: row.comments, labels: row.labels, reviewDecision: row.reviewDecision)
    }
    return copy
  }
}
