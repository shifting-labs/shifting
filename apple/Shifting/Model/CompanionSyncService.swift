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
import os
import ShiftingRemote
import ShiftingSync

protocol CompanionCloud: Sendable {
  func accountScope() async throws -> String
  /// The silent push for one paired Mac's outbox, where its answers, receipts and status arrive.
  func ensureChangeSubscription(accountScope: String, macID: UUID) async throws
  func ensureAlertSubscription(accountScope: String) async throws
  func document(for key: String, macID: UUID, accountScope: String) async throws -> CloudDocument?
  /// Several of one Mac's documents in one request, by key; a missing one is absent.
  func documents(for keys: [String], macID: UUID, accountScope: String) async throws -> [String: CloudDocument]
  func putDocument(_ document: CloudDocument, accountScope: String) async throws
  func removeDocument(_ key: String, macID: UUID, accountScope: String, matchingPayload: Data?) async throws
  func contentBytes(accountScope: String) async -> Int64?
  /// How long iCloud asked this device to wait, nil when it didn't.
  func retryAfterSeconds() async -> Double?
  func cleanExpiredDocuments(accountScope: String) async throws
  func presence(macID: UUID, accountScope: String) async throws -> MacPresence?
  /// How many devices use the account now, this one included, for this device's share of iCloud requests.
  func share(devices: Int) async
  func documentHints(of kind: CloudDocument.Kind, limit: Int, accountScope: String) async throws -> [CloudDocumentChange]
}

extension CompanionCloud {
  func retryAfterSeconds() async -> Double? {
    nil
  }

  /// Test transports send no alerts.
  func ensureAlertSubscription(accountScope _: String) async throws {}

  /// Test transports keep no request budget.
  func share(devices _: Int) async {}

  /// Test transports have no presence marks; status then shows its own publication time.
  func presence(macID _: UUID, accountScope _: String) async throws -> MacPresence? {
    nil
  }

  func documents(for keys: [String], macID: UUID, accountScope: String) async throws -> [String: CloudDocument] {
    var documents: [String: CloudDocument] = [:]
    for key in keys {
      documents[key] = try await document(for: key, macID: macID, accountScope: accountScope)
    }
    return documents
  }
}

extension CloudKitConnection: CompanionCloud {
  func ensureChangeSubscription(accountScope: String, macID: UUID) async throws {
    try await ensureChangeSubscription(accountScope: accountScope, client: .outbox(macID))
  }

  func ensureAlertSubscription(accountScope: String) async throws {
    try await ensureChangeSubscription(accountScope: accountScope, client: .phoneAlerts)
  }
}

enum CompanionRefreshResult: Equatable {
  case newData, noData, deferred, failed
}

struct PendingPairing: Codable, Identifiable {
  let macID: UUID
  let macName: String
  let macPublicKey: Data
  let claim: PairingClaim
  var submitted: Bool
  var id: UUID {
    (try? PairingClaimPayload.decode(claim.payload).invitationID) ?? macID
  }

  var expiresAt: Date {
    Date(milliseconds: (try? PairingClaimPayload.decode(claim.payload).expiresAt) ?? 0)
  }

  var fingerprint: String {
    guard let payload = try? PairingClaimPayload.decode(claim.payload) else { return "" }
    let hex = SHA256.hash(data: payload.phonePublicKey).prefix(8).map { String(format: "%02x", $0) }
    return stride(from: 0, to: hex.count, by: 2).map { hex[$0 ..< min($0 + 2, hex.count)].joined() }.joined(separator: " ")
  }
}

struct PairedMac: Codable, Identifiable {
  var grant: PairingGrant
  var lastPublishedAt: Int64?
  var lastDigest: Data?
  var sources: SourceProgress?
  /// Set when its source came last in a status by the server, as in flow 2: iCloud is behind it until the Mac writes there again.
  var sourceFromStatus: Bool?
  /// Set while the Mac's grant is missing from iCloud, as when the Mac dropped this iPhone or its iCloud data was reset.
  var unconfirmedSince: Date?
  var id: UUID {
    grant.macID
  }
}

@MainActor
@Observable
final class CompanionSyncService {
  let isEnabled: Bool
  let reads: CompanionReadService
  let outbox: RemoteOutbox
  /// The same-Wi-Fi link while the app is open; iCloud stays the record and the fallback.
  let link: CompanionLink
  let server: CompanionServer
  /// The Remote server each paired Mac names, from its own signed note in iCloud.
  private(set) var serverAddresses: [UUID: ServerAddress] = [:]
  /// How this account's phones read and write, as the newest choice any phone made: this one, or another, through a Mac's note.
  /// Nil until someone chose, which reads as each phone reading for itself.
  private(set) var flow: AccountFlow?
  /// The choice each Mac was told this run, so a Mac whose note still shows an older one hears the newest once, not every refresh.
  private var toldFlow: [UUID: Int64] = [:]
  /// This iPhone asked once whether to use the server, and Not now kept iCloud; that isn't a choice for the account.
  private(set) var flowAsked = false
  /// Set when this iPhone chose iCloud because the server was down, so it says when the server is back; and whether that line was
  /// put away until the server goes down and comes back again.
  private(set) var fellBack = false
  private(set) var availableClosed = false
  private(set) var pending: [PendingPairing] = []
  private(set) var paired: [PairedMac] = []
  var isRefreshing: Bool {
    refreshingGeneration != nil
  }

  private(set) var isPairing = false
  private(set) var isDiscoveringMacs = false
  private(set) var pairingMacs: [PairingMac] = []
  /// Why the last look for Macs failed, such as no iCloud account, for the pair screen to show instead of "no code".
  private(set) var pairingDiscoveryFailure: String?
  private(set) var message: String?
  /// When every Mac and receipt last refreshed completely.
  private(set) var lastSyncedAt: Date?
  /// This iPhone is on Wi-Fi, where a Mac's link can be found.
  var isOnWiFi: Bool {
    network.isOnWiFi
  }

  /// This iPhone has no network path; sends wait as Not sent.
  var isOffline: Bool {
    network.isOffline
  }

  @ObservationIgnored private let network = NetworkPath()
  /// Set for a Mac whose protocol differs from this iPhone's; nothing else is exchanged with it until one side updates.
  private(set) var versionNotes: [UUID: String] = [:]
  private var macProtocols: [UUID: Int] = [:]

  /// "Explore with sample data": the sample Macs' snapshots in the store and their reads here, until `exitSample`.
  func enterSample(store: AppStore, now: Date = .now) {
    #if DEBUG
      if let board = SampleData.fixtureBoard {
        return enterSample(store: store, now: now, board: board)
      }
    #endif
    enterSample(store: store, now: now, snapshots: SampleData.snapshots(now: now), reads: SampleData.reads(now: now))
  }

  #if DEBUG
    /// A design board in place of the usual sample.
    func enterSample(store: AppStore, now: Date = .now, board: SampleHome.Board) {
      enterSample(store: store, now: now, snapshots: SampleData.snapshots(now: now, board: board), reads: SampleData.reads(now: now, board: board))
    }
  #endif

  private func enterSample(store: AppStore, now: Date, snapshots: [MacSnapshot], reads sample: [(ReadAddress, ReadData)]) {
    store.enterPreview(now: now, snapshots: snapshots)
    for (address, data) in sample + SampleData.pullRequestReads(now: now) + SampleData.homePullRequestReads(now: now) + SampleData.workItemReads(now: now) {
      // Never stale and never expired: the sample doesn't refresh.
      reads.adopt(ReadViewState(data: data, generatedAt: .distantFuture), query: address.query, macID: address.macID)
    }
    // The sample sends no list: its repositories are the ones kept, until `exitSample`.
    kept.merge(Dictionary(grouping: SampleData.repositories, by: \.macID).mapValues { repositories in
      KeptList(generatedAt: 0, workspaces: repositories.map {
        ReadWorkspace(id: $0.id, name: $0.name, repository: $0.name, watched: true, hostingAccountID: nil, hostingRepositoryID: nil, provider: $0.provider,
                      serverHost: $0.serverHost, lastMetadataSyncAt: nil)
      })
    }) { _, sample in sample }
  }

  func exitSample(store: AppStore) {
    store.exitPreview()
    kept = kept.filter { id, _ in paired.contains { $0.id == id } }
    reads.clear(macID: SampleData.studio)
    reads.clear(macID: SampleData.travel)
  }

  /// The Mac runs an older Shifting than this phone needs.
  func macNeedsUpdate(_ macID: UUID) -> Bool {
    (macProtocols[macID] ?? CompanionProtocol.version) < CompanionProtocol.version
  }

  private(set) var contentBytes: Int64?
  /// This iPhone's GitHub, GitLab and Jira sign-ins, used to read pull requests and tickets without a Mac.
  let hosting: HostingAccounts
  /// How the last "Use my Mac's sign-in" went, by provider (GITHUB, GITLAB or JIRA), for that provider's Settings page.
  private(set) var signInNotes: [String: String] = [:]
  /// One-time keys for sign-in hand-overs still on their way, by request. Never saved: after a restart the user asks again,
  /// and once a key is gone nothing the Mac sealed for it can be opened.
  @ObservationIgnored private var signInKeys: [UUID: (key: P256.KeyAgreement.PrivateKey, provider: String, grant: PairingGrant)] = [:]
  /// Whether each hand-over saved a sign-in, until its asker reads it.
  @ObservationIgnored private var signInOutcomes: [UUID: Bool] = [:]
  @ObservationIgnored private let renewals = SignInRenewals()
  /// When each grant's deletion checkpoint was last fetched; reads within a minute of it reuse it.
  @ObservationIgnored private var sourcesCheckedAt: [UUID: Date] = [:]
  /// Looks for the receipts of requests saved in iCloud; see `lookForReceipts()`.
  @ObservationIgnored private var receiptLooks: Task<Void, Never>?
  /// Tests answer for the Mac; the app asks it through iCloud.
  @ObservationIgnored private let askForSignIn: (@MainActor @Sendable (UUID, HostingAccount.Provider) async -> Bool)?
  private(set) var snapshots: [UUID: MacSnapshot] = [:]
  private(set) var accountVerified = false
  private(set) var navigationID = UUID()
  private var savedScope: String?
  private var generation = UUID()
  /// Refreshes that failed one after another; a passing iCloud problem shows only once it lasts this many.
  private var failedInARow = 0
  private var refreshingGeneration: UUID?
  /// This iPhone's identity as saved at launch, which names its saved reads before the keys are unlocked.
  private var savedPhoneID: UUID?
  /// When each Mac last got this phone's session mark.
  private var marked: [UUID: Date] = [:]
  /// Whether the last receipt to arrive came with a push rather than a timed look: then a send's looks are fewer.
  private(set) var pushesTrusted = false
  /// The Mac a tapped or arriving alert names; the next refresh reads it before the others.
  var urgentMacID: UUID?
  @ObservationIgnored private let defaults: UserDefaults
  @ObservationIgnored private let makeCloud: @Sendable () -> any CompanionCloud
  @ObservationIgnored private let identity: @Sendable () async throws -> DeviceIdentity
  @ObservationIgnored private let sealing: @Sendable () async throws -> [SealingKeyPair]
  @ObservationIgnored private let publicIdentity: @Sendable () async throws -> DevicePublicIdentity?
  /// When this iPhone synced, looked for its Macs and checked their sources; tests move it by hand.
  @ObservationIgnored private let clock: @MainActor () -> Date
  @ObservationIgnored private let cache: CompanionSnapshotCache
  @ObservationIgnored private let failures: SyncFailures
  @ObservationIgnored private var cacheRestored = false
  /// Each Mac's repositories as its newest list named them, kept when that read is cleared or expires, so their pages still read
  /// their hosts while a new list is on its way. Saved for paired Macs; forgetting the Mac or its refusing the list removes them,
  /// and a repository the Mac deletes leaves it.
  @ObservationIgnored private var kept: [UUID: KeptList] = [:]

  private struct KeptList: Codable {
    let generatedAt: Int64
    var workspaces: [ReadWorkspace]
  }

  // Page cursors and loaded file diffs for pull requests read from GitHub or GitLab; memory only.
  @ObservationIgnored private var hostedCursors: [String: String] = [:]
  @ObservationIgnored private var hostedPatches: [String: (at: Date, patches: [String: String?])] = [:]
  @ObservationIgnored private var lastSweepAt = Date.distantPast
  @ObservationIgnored private var cloud: (any CompanionCloud)?

  /// `viewsDirectory` holds the Mac's saved reads, used only when `cacheDirectory` is given.
  init(isEnabled: Bool = CloudConnectionService.buildEnablesCloudKit, defaults: UserDefaults = .standard, cacheDirectory: URL? = CompanionSnapshotCache.defaultDirectory,
       viewsDirectory: URL? = CompanionReadService.defaultDirectory, outboxFile: URL? = RemoteOutbox.defaultFile, failureLog: URL? = SyncFailures.defaultFile,
       makeCloud: @escaping @Sendable () -> any CompanionCloud = { CloudKitConnection(retryDefaults: .standard) },
       identity: @escaping @Sendable () async throws -> DeviceIdentity = { try DeviceIdentityStore(role: .phone).loadOrCreate() },
       publicIdentity: @escaping @Sendable () async throws -> DevicePublicIdentity? = { try DeviceIdentityStore(role: .phone).loadPublicIdentity() },
       sealing: @escaping @Sendable () async throws -> [SealingKeyPair] = { try DeviceIdentityStore(role: .phone).sealingKeys() },
       hosting: HostingAccounts? = nil, askForSignIn: (@MainActor @Sendable (UUID, HostingAccount.Provider) async -> Bool)? = nil,
       serverSocket: @escaping @Sendable (URL, String?) -> any ServerSocket = { WebSocketTaskSocket(url: $0, pin: $1) },
       clock: @escaping @MainActor () -> Date = { .now })
  {
    self.isEnabled = isEnabled
    link = CompanionLink(clock: clock)
    server = CompanionServer(socket: serverSocket, clock: clock)
    self.clock = clock
    self.hosting = hosting ?? HostingAccounts(defaults: defaults)
    self.askForSignIn = askForSignIn
    reads = CompanionReadService(cacheDirectory: cacheDirectory == nil ? nil : viewsDirectory)
    outbox = RemoteOutbox(isEnabled: isEnabled, file: outboxFile)
    failures = SyncFailures(file: failureLog)
    self.defaults = defaults
    cache = CompanionSnapshotCache(directory: cacheDirectory)
    self.makeCloud = makeCloud
    self.identity = identity
    self.publicIdentity = publicIdentity
    self.sealing = sealing
    if let data = defaults.data(forKey: "companionPairings"), data.count <= 128 * 1024,
       let saved = try? JSONDecoder().decode(SavedPairings.self, from: data), saved.isValid
    {
      savedScope = saved.scope
      pending = saved.pending
      paired = saved.paired
    }
    if let data = defaults.data(forKey: "keptRepositories"), let saved = try? JSONDecoder().decode([UUID: KeptList].self, from: data) {
      kept = saved.filter { id, _ in paired.contains { $0.id == id } }
    }
    // Each Mac's last server, so the app reaches it as soon as the account checks out, not after iCloud's answer about the Mac.
    if let data = defaults.data(forKey: "macServers"), let saved = try? JSONDecoder().decode([UUID: ServerAddress].self, from: data) {
      serverAddresses = saved.filter { id, address in address.macID == id && address.expiresAt > Self.now && paired.contains { $0.id == id } }
    }
    flow = defaults.data(forKey: "accountFlow").flatMap { try? JSONDecoder().decode(AccountFlow.self, from: $0) }
    flowAsked = defaults.bool(forKey: "flowAsked")
    fellBack = defaults.bool(forKey: "flowFellBack")
    availableClosed = defaults.bool(forKey: "serverAvailableClosed")
  }

  /// The one switch every read and change looks at: through the account's Cloud host, once someone chose the server and this phone
  /// has the host.
  var usesServer: Bool {
    flow?.server == true && paired.contains { $0.grant.isHost }
  }

  /// Someone tapped: this phone follows at once, and each of its Macs on a server hears it by whatever path reaches it now, iCloud too
  /// when the server is down.
  func chooseFlow(server: Bool, store: AppStore) async {
    // Later than the choice before, even within its millisecond or when that one's phone has a clock ahead of this one's.
    adoptFlow(AccountFlow(server: server, chosenAt: max(Self.now, (flow?.chosenAt ?? 0) + 1)))
    await tellMacs(store: store)
  }

  /// This iPhone reaches the Cloud host now, by the Wi-Fi link or the server.
  var reachesHost: Bool {
    cloudHost.map { link.linkedMacs.contains($0) || server.reachableMacs.contains($0) } ?? false
  }

  /// Server mode while the server is down: pages keep what they showed, and changes wait for it or for iCloud.
  var serverDown: Bool {
    usesServer && !reachesHost
  }

  /// Whether this iPhone could read without the server: a Mac paired over iCloud, and a GitHub sign-in here.
  var canUseICloud: Bool {
    paired.contains { !$0.grant.isHost && activeGrant($0.id) != nil } && hosting.accounts.contains { $0.provider == .github }
  }

  /// Asked once, the first time this iPhone has a Cloud host and no choice for the account reached it.
  var asksFlow: Bool {
    flow == nil && !flowAsked && cloudHost != nil
  }

  /// Not now: this iPhone stops asking and keeps iCloud, without choosing for the account, so another phone's choice still wins.
  func keepICloudForNow() {
    flowAsked = true
    defaults.set(true, forKey: "flowAsked")
  }

  /// After this iPhone chose iCloud with the server down, once the server is back; nothing switches by itself.
  var serverAvailable: Bool {
    fellBack && flow?.server == false && reachesHost && !availableClosed
  }

  /// Use iCloud, from the line that says the server can't be reached: the whole account reads for itself again.
  func useICloud(store: AppStore) async {
    fellBack = true
    availableClosed = false
    defaults.set(true, forKey: "flowFellBack")
    defaults.set(false, forKey: "serverAvailableClosed")
    await chooseFlow(server: false, store: store)
  }

  /// Switch to server, from the line that says it's back, or Use server when asked.
  func useServer(store: AppStore) async {
    fellBack = false
    flowAsked = true
    defaults.set(false, forKey: "flowFellBack")
    defaults.set(true, forKey: "flowAsked")
    await chooseFlow(server: true, store: store)
  }

  func closeServerAvailable() {
    availableClosed = true
    defaults.set(true, forKey: "serverAvailableClosed")
  }

  private func adoptFlow(_ chosen: AccountFlow?) {
    guard let newest = AccountFlow.newest(flow, chosen), newest != flow else { return }
    flow = newest
    defaults.set(try? JSONEncoder().encode(newest), forKey: "accountFlow")
  }

  /// A Mac on a server whose note shows an older choice, or none, is told the newest; a Mac without a server has only one way.
  private func tellMacs(store: AppStore) async {
    guard let flow else { return }
    for entry in paired where !entry.grant.isHost && (serverAddresses[entry.id]?.flow?.chosenAt ?? 0) < flow.chosenAt
      && serverAddresses[entry.id] != nil && toldFlow[entry.id] != flow.chosenAt
    {
      toldFlow[entry.id] = flow.chosenAt
      // Not sent, as when the Mac runs another companion version: a later refresh tries again.
      if await send(.chooseFlow(flow), macID: entry.id, store: store, quiet: true) == nil {
        toldFlow[entry.id] = nil
      }
    }
  }

  var hasLinks: Bool {
    !pending.isEmpty || !paired.isEmpty
  }

  /// Macs this phone reaches directly now, by the Wi-Fi link or their server. Requests and reads go that way, and each Mac sends
  /// its status as it changes.
  var directMacs: Set<UUID> {
    link.linkedMacs.union(server.reachableMacs)
  }

  /// When a Mac last left this phone's direct reach. It was there until then, though it marks nothing in iCloud while a phone
  /// reaches it directly.
  func leftDirectAt(_ macID: UUID) -> Date? {
    [link.leftAt[macID], server.leftAt[macID]].compactMap(\.self).max()
  }

  /// Every active paired Mac is reached directly, which brings its status and receipts as they change, so iCloud has less to add.
  var allMacsDirect: Bool {
    let active = paired.filter { $0.grant.status == .active }.map(\.id)
    return !active.isEmpty && directMacs.isSuperset(of: active)
  }

  /// iCloud is refreshed less often, and its pushes wait, only while every Mac is reached directly and nothing failed: a shown
  /// failure is checked again within the minute, as without the link.
  var refreshesLessOften: Bool {
    allMacsDirect && message == nil
  }

  func discoverPairingMacs(store: AppStore) async {
    guard isEnabled, !store.isPreview, !isDiscoveringMacs, !isPairing else { return }
    isDiscoveringMacs = true
    defer { isDiscoveringMacs = false }
    let current = generation
    do {
      let cloud = connection()
      let scope = try await cloud.accountScope()
      try checkGeneration(current)
      adopt(scope: scope, store: store)
      let macs = try await PhonePairing.macs(via: cloud, accountScope: scope)
      try checkGeneration(current)
      pairingMacs = macs
      pairingDiscoveryFailure = nil
      message = nil
    } catch is CancellationError {
      return
    } catch {
      if generation == current {
        message = Self.safeMessage(error)
        pairingDiscoveryFailure = message
      }
    }
  }

  /// The Mac with an active grant not among `grants`. A grant, not a Mac: pairing a Mac again gives it a new grant under the same
  /// Mac ID.
  func newlyPaired(since grants: Set<UUID>) -> PairedMac? {
    paired.first { !grants.contains($0.grant.grantID) && $0.grant.status == .active }
  }

  /// Returns true once the nonsecret claim is retained, even if cloud submission is uncertain. With `approvalLooks`, a sent claim's
  /// grant is looked for that often until the Mac approves or the code expires, still pairing, so the pair screen goes from
  /// Pairing… straight to the paired Mac.
  func pair(code: String, macID: UUID, phoneName: String, store: AppStore, approvalLooks: Duration? = nil) async -> Bool {
    guard isEnabled, !store.isPreview, !isPairing else { return false }
    guard pending.count < 8, paired.count < 32 else {
      message = "Remove an old pairing before adding another Mac."
      return false
    }
    isPairing = true
    defer { isPairing = false }
    cancelRefresh()
    let current = generation
    do {
      let cloud = connection()
      let scope = try await cloud.accountScope()
      try checkGeneration(current)
      adopt(scope: scope, store: store)
      let phone = try await identity()
      try checkGeneration(current)
      let invitation = try await PhonePairing.invitation(code: code, macID: macID, phone: phone, phoneName: phoneName,
                                                         via: cloud, accountScope: scope)
      try checkGeneration(current)
      if pending.contains(where: { $0.id == invitation.invitationID }) {
        message = "This invitation already has a pending request. Refresh its status or retry the same request."
        return true
      }
      let claim = try PairingClaim.create(invitation: invitation, phone: phone, name: phoneName, now: Self.now)
      let entry = PendingPairing(macID: invitation.macID, macName: invitation.macName, macPublicKey: invitation.macPublicKey, claim: claim, submitted: false)
      pending.append(entry)
      persist()
      await submit(entry, scope: scope, generation: current)
      if let approvalLooks, pending.first(where: { $0.id == entry.id })?.submitted == true {
        try await awaitGrant(entry, phone: phone.publicIdentity, scope: scope, cloud: cloud, generation: current, store: store, every: approvalLooks)
      }
      return true
    } catch is CancellationError {
      return false
    } catch {
      if generation == current {
        message = Self.safeMessage(error)
      }
      return false
    }
  }

  func retry(_ entry: PendingPairing, store: AppStore) async {
    guard isEnabled, !store.isPreview, !isPairing else { return }
    isPairing = true
    defer { isPairing = false }
    cancelRefresh()
    let current = generation
    do {
      let scope = try await connection().accountScope()
      try checkGeneration(current)
      adopt(scope: scope, store: store)
      let claim = try PairingClaimPayload.decode(entry.claim.payload)
      guard claim.accountScope == scope, entry.expiresAt > .now, pending.contains(where: { $0.id == entry.id }) else { throw PairingError.expired }
      await submit(entry, scope: scope, generation: current)
    } catch {
      if generation == current {
        message = Self.safeMessage(error)
      }
    }
  }

  /// `asked` marks a refresh the user asked for. A background one that fails stays silent while Mac data is on screen and the next
  /// one tries again; one the user asked for, a failure with nothing to show, or an expired iCloud sign-in reports it.
  /// A push's refresh: now, or once the one running ends, since that one may have read the Mac before the change.
  @discardableResult
  func refreshAfterCurrent(store: AppStore) async -> CompanionRefreshResult {
    while isRefreshing {
      do { try await Task.sleep(for: .milliseconds(100)) } catch { return .deferred }
    }
    let before = receiptRevisions
    let result = await refresh(store: store, receiveOnly: true)
    // A receipt came with a push: pushes are arriving, so a send's looks can be fewer.
    if !receiptRevisions.subtracting(before).isEmpty {
      pushesTrusted = true
    }
    return result
  }

  /// Every receipt revision this phone holds, to tell which refresh or look brought a new one.
  private var receiptRevisions: Set<String> {
    Set(outbox.visibleEntries.compactMap { entry in entry.receipt.map { "\(entry.id)-\($0.revision)" } })
  }

  /// Tells each paired Mac this phone doesn't reach directly that the app is open, at most every 2 minutes, so it looks at its inbox
  /// more often and saves fresh status at once; a Mac on the link or its server knows already. A mark that fails is tried again on
  /// the next call.
  func markSession(now: Date = .now) async {
    guard isEnabled else { return }
    // A task host has no iCloud; its server tells it the app is open.
    let active = paired.filter { $0.grant.status == .active && !$0.grant.isHost }
    let cloud = connection()
    await cloud.share(devices: 1 + active.count)
    for entry in active where !directMacs.contains(entry.id) && now.timeIntervalSince(marked[entry.id] ?? .distantPast) >= SessionMark.renewal - 10 {
      do {
        let mark = try SessionMark.document(phoneID: entry.grant.phoneID, macID: entry.id, macCount: active.count, now: now)
        try await CloudBudget.$priority.withValue(.marks) { try await cloud.putDocument(mark, accountScope: entry.grant.accountScope) }
        marked[entry.id] = now
      } catch {}
    }
  }

  /// The app left: each Mac it marked hears so. A mark whose removal fails ends on its own within 5 minutes.
  func endSession() async {
    let ending = marked
    marked = [:]
    // Nothing marked: no iCloud, which a preview or unsigned build can't open.
    guard !ending.isEmpty else { return }
    let cloud = connection()
    for entry in paired where ending[entry.id] != nil {
      try? await CloudBudget.$priority.withValue(.marks) {
        try await cloud.removeDocument(CloudDocument.key(.sessionMark, id: entry.grant.phoneID), macID: entry.id,
                                       accountScope: entry.grant.accountScope, matchingPayload: nil)
      }
    }
  }

  func refresh(store: AppStore, receiveOnly: Bool = false, asked: Bool = false) async -> CompanionRefreshResult {
    guard isEnabled, !store.isPreview, hasLinks else { return .noData }
    guard !isRefreshing, !isPairing else { return .deferred }
    let current = generation
    refreshingGeneration = current
    defer {
      if refreshingGeneration == current {
        refreshingGeneration = nil
      }
    }
    let oldSnapshots = snapshots
    let oldGrants = paired.map(\.grant)
    let oldReceipts = outbox.visibleEntries.compactMap(\.signedReceipt)
    var complete = true
    do {
      let phone: DevicePublicIdentity
      if receiveOnly {
        guard let saved = try await publicIdentity() else { return .deferred }
        phone = saved
      } else {
        phone = try await identity().publicIdentity
      }
      try checkGeneration(current)
      savedPhoneID = phone.id
      let cloud = connection()
      let scope = try await cloud.accountScope()
      try checkGeneration(current)
      adopt(scope: scope, store: store)
      dropPairings(notBoundTo: phone)
      restoreCache(scope: scope, phone: phone)
      message = nil
      for entry in pending {
        do {
          try await adoptGrant(entry, phone: phone, scope: scope, cloud: cloud, generation: current, store: store)
        } catch {
          try checkGeneration(current)
          complete = false
          message = Self.safeMessage(error)
        }
      }
      var checks: [UUID: PresenceCheck] = [:]
      // The Mac a tapped or arriving alert names goes first.
      let urgent = urgentMacID
      urgentMacID = nil
      // A task host has nothing in iCloud: its status, receipts and answers come by its server.
      for entry in paired.sorted(by: { $0.id == urgent && $1.id != urgent }) where entry.grant.status == .active && !entry.grant.isHost {
        // The Mac's documents come in one request beside its presence mark. Until a mark this run says this iPhone can read the
        // Mac, the mark comes first, since an older iPhone can't decode a newer Mac's documents; after that the documents are
        // read as they arrive and the mark follows.
        let keys = Self.documentKeys(entry)
        let askedAt = clock()
        // Nil when it isn't read or the read fails, which says nothing of the Mac; that iCloud has no mark is an answer.
        async let presence: PresenceCheck? = {
          guard !receiveOnly else { return nil }
          do { return try await PresenceCheck(at: askedAt, mark: cloud.presence(macID: entry.id, accountScope: scope)) } catch { return nil }
        }()
        async let documents: Result<[String: CloudDocument], any Error> = {
          do { return try await .success(cloud.documents(for: keys, macID: entry.id, accountScope: scope)) } catch { return .failure(error) }
        }()
        let known = macProtocols[entry.id] != nil && versionNotes[entry.id] == nil
        if !known, let check = await presence {
          try checkGeneration(current)
          checks[entry.id] = adopt(check, from: entry)
        }
        if let note = versionNotes[entry.id] {
          message = note
          continue
        }
        do {
          try await refresh(entry, documents: documents.get(), phone: phone, scope: scope, generation: current, store: store)
        } catch {
          try checkGeneration(current)
          let linked = directMacs.contains(entry.id)
          if error as? PairingError == .expired || error as? PairingError == .revoked {
            removeSnapshot(entry.id)
          } else {
            complete = false
          }
          if paired.first(where: { $0.id == entry.id })?.unconfirmedSince != nil {
            message = "\(entry.grant.macName) isn't confirming this iPhone. If its iPhone access settings don't list this iPhone, forget that Mac here and pair again."
            noteFailure(error, during: "refresh", linked: linked, shown: true)
          } else if asked || snapshots[entry.id] == nil && !linked && lasting(error) {
            // A record that didn't check out is iCloud trailing or racing the link, not a pairing problem. A directly reached Mac's
            // reads and requests go that way, so iCloud trailing it is nothing the user needs to hear about.
            message = switch error as? PairingError {
            case .invalidData: "What iCloud has for \(entry.grant.macName) didn't check out. Shifting reads it again on the next refresh."
            case .revoked: entry.grant.macName + Self.removedPhone
            default: Self.safeMessage(error)
            }
            noteFailure(error, during: "refresh", linked: linked, shown: true)
          } else {
            noteFailure(error, during: "refresh", linked: linked, shown: false)
          }
        }
        // Per Mac, so a revoked Mac leaves before another Mac's read finishes; the store assigns only what changed.
        showMacs(store: store)
        if known, let check = await presence {
          try checkGeneration(current)
          checks[entry.id] = adopt(check, from: entry)
        }
      }
      if !receiveOnly {
        // After the Macs, so what changed shows first; polling still works if notification registration is unavailable.
        // Each on its own, so a failed one never leaves this iPhone without alerts.
        await CloudBudget.$priority.withValue(.background) {
          for entry in paired where entry.grant.status == .active && !entry.grant.isHost {
            try? await cloud.ensureChangeSubscription(accountScope: scope, macID: entry.id)
          }
          try? await cloud.ensureAlertSubscription(accountScope: scope)
        }
        try checkGeneration(current)
      }
      let receiptsComplete = await outbox.refresh(via: cloud)
      try checkGeneration(current)
      await adoptSignIns()
      try checkGeneration(current)
      // Every device sweeps, so expired copies leave even when no Mac comes back. A pass is a few queries, once a day and at launch.
      if !receiveOnly, Date.now.timeIntervalSince(lastSweepAt) >= 86400 {
        let swept = await (try? CloudBudget.$priority.withValue(.background) { try await cloud.cleanExpiredDocuments(accountScope: scope) }) != nil
        try checkGeneration(current)
        if swept {
          lastSweepAt = .now
        }
      }
      let measuredBytes = await cloud.contentBytes(accountScope: scope)
      try checkGeneration(current)
      contentBytes = measuredBytes
      if !receiveOnly {
        // A Mac whose read failed keeps its last check.
        let active = Set(paired.filter { $0.grant.status == .active }.map(\.id))
        store.presence = store.presence.filter { active.contains($0.key) }.merging(checks) { $1 }
      }
      expireSnapshots()
      showMacs(store: store)
      store.activateRecent(scope: scope)
      persist()
      guard complete, receiptsComplete else {
        failedInARow += 1
        return .failed
      }
      failedInARow = 0
      lastSyncedAt = clock()
      if oldSnapshots != snapshots || oldGrants != paired.map(\.grant) || oldReceipts != outbox.visibleEntries.compactMap(\.signedReceipt) {
        return .newData
      }
      return .noData
    } catch {
      if Task.isCancelled || generation != current {
        if generation == current {
          expireSnapshots()
          showMacs(store: store)
        }
        return .deferred
      }
      if generation == current {
        if let error = error as? CloudKitConnectionError, [.accountChanged, .notSignedIn, .restricted].contains(error) {
          dropConnectedData(store: store)
          message = Self.safeMessage(error)
          noteFailure(error, during: "refresh", linked: false, shown: true)
          failedInARow += 1
          return .failed
        }
        expireSnapshots()
        showMacs(store: store)
        if let savedScope, accountVerified {
          store.activateRecent(scope: savedScope)
        }
        // An expired sign-in renews only in Settings, so retrying never clears it. With every Mac reached directly, its data comes
        // that way, so a refresh no one asked for fails quietly even before a snapshot.
        let shown = asked || error as? CloudKitConnectionError == .signInNeeded || snapshots.isEmpty && !allMacsDirect && lasting(error)
        if shown {
          message = if error as? CloudKitConnectionError == .temporarilyUnavailable, let seconds = await connection().retryAfterSeconds() {
            Self.waitMessage(seconds)
          } else {
            Self.safeMessage(error)
          }
        }
        noteFailure(error, during: "refresh", linked: allMacsDirect, shown: shown)
      }
      failedInARow += 1
      return .failed
    }
  }

  /// iCloud also posts this notice when only the account status changes, so what shows stays on screen, quietly, while the
  /// account is checked again; nothing is read or sent until that check passes. adopt(scope:store:) clears everything when the
  /// account really differs, and a check that finds no usable account drops the connected data.
  func accountChanged(store _: AppStore) {
    Self.log.notice("Reads and sends wait for an iCloud account check")
    // A refresh already running fails its next generation check, so it mustn't hold off the account check until its iCloud
    // request returns, which after a stay in the background can take minutes.
    cancelRefresh()
    cloud = nil
    accountVerified = false
    link.stop()
    server.stop()
    reads.pause()
    outbox.suspend()
    dropSignIns { _ in true }
  }

  /// No usable iCloud account: hide connected data until a check finds one again, but keep history and open screens.
  private func dropConnectedData(store: AppStore) {
    accountChanged(store: store)
    reads.suspend()
    hostedCursors.removeAll()
    hostedPatches.removeAll()
    cacheRestored = false
    snapshots = [:]
    contentBytes = nil
    store.clearConnectedData()
  }

  private static let log = Logger(subsystem: "io.github.shifting-labs.shifting.companion", category: "CompanionSync")

  /// Logs a failure, and keeps it in `SyncFailures` for a developer to copy off the phone: only the error's kind and codes, never
  /// scopes, IDs, names or record keys.
  private func noteFailure(_ error: any Error, during: String, linked: Bool, shown: Bool) {
    let ns = error as NSError
    Self.log.error("\(during, privacy: .public) failed: \(ns.domain, privacy: .public) \(ns.code, privacy: .public)")
    failures.note(error, during: during, linked: linked, shown: shown)
  }

  /// The link's lane to a Mac while it has one: a frame and the request ID its answer carries, answered within two seconds, or six
  /// for a read: a pull request's review first reads the pull request from GitHub on the Mac, in about two seconds, and the same
  /// answer through iCloud takes 5 to 20.
  private func lane(_ macID: UUID, wait: Duration = .seconds(2)) -> (@MainActor (LinkMessage, UUID) async -> SignedPayload?)? {
    if link.linkedMacs.contains(macID) {
      return { [link] message, id in await link.exchange(message, to: macID, answer: id, timeout: wait) }
    }
    // Then its server; a Mac the server says is away answers nil at once, and the caller uses iCloud.
    guard server.reachableMacs.contains(macID) else { return nil }
    return { [server] message, id in await server.exchange(message, to: macID, answer: id, timeout: wait) }
  }

  /// Asks each read's Mac, on the link or its server, to answer it again whenever it changes, for two minutes: true when every one
  /// went. A page renews its watch, and its Mac's first answer on its own says the Mac does that.
  func watch(_ addresses: [ReadAddress]) -> Bool {
    addresses.allSatisfy { address in
      reads.watchable(address).map { direct(.watch($0), to: address.macID) } ?? false
    }
  }

  func unwatch(_ addresses: [ReadAddress]) {
    for address in addresses {
      reads.endWatch(address)
      if let signed = reads.watchable(address, lasting: 0) {
        direct(.unwatch(signed), to: address.macID)
      }
    }
  }

  /// A frame by the link, else by the Mac's server; false when neither reaches the Mac now.
  @discardableResult
  private func direct(_ message: LinkMessage, to macID: UUID) -> Bool {
    link.send(message, to: macID) || server.send(message, to: macID)
  }

  /// For a Mac this phone doesn't reach directly now: its server, if this phone is on it, keeps a request until the Mac is back. A task
  /// host's requests go only this way, reachable or not, as every Mac's do in flow 2: the outbox sends them nothing by the live lane.
  private func post(_ macID: UUID) -> (@MainActor (LinkMessage) async -> Bool?)? {
    guard serverOnly(macID) || lane(macID) == nil else { return nil }
    return { @MainActor [server] message in await server.post(message, to: macID) }
  }

  /// While the app is open, looks for each paired Mac on this network; the phone is unlocked then, so its key signs the hello.
  func startLink(store: AppStore) async {
    guard isEnabled, !store.isPreview, accountVerified, paired.contains(where: { $0.grant.status == .active }),
          let phone = try? await identity()
    else {
      link.stop()
      return server.stop()
    }
    // The app left the foreground while the key loaded; the link stays down.
    guard !Task.isCancelled else { return }
    // What a linked Mac sends besides answers: a later receipt, such as a request completing, or a changed snapshot.
    link.onMessage = { [weak self, weak store] macID, message in
      guard let self, let store else { return }
      switch message {
      case let .receipt(signed): outbox.adoptLinkReceipt(signed)
      case let .snapshot(signed): adoptLinkSnapshot(signed, from: macID, store: store)
      // A watched read answered again as it changed.
      case let .projection(signed):
        Task {
          guard let address = await self.reads.adoptWatched(signed) else { return }
          store.apply(self.reads.state(address.query, macID: address.macID), query: address.query, macID: address.macID)
        }
      default: break
      }
    }
    // Until the user says Continue to the Local Network explainer, the app doesn't look, so iOS doesn't ask.
    link.start(grants: paired.map(\.grant), phone: phone, browse: link.isAsked)
    // The servers the Macs name need no asking: they're on the internet, not this network.
    server.onMessage = link.onMessage
    server.onLost = { [weak self, weak store] in
      guard let self, let store else { return }
      Task { _ = await refresh(store: store) }
    }
    // A Mac that removed this iPhone closes its link and says so in iCloud, which a refresh then finds at once rather than at the
    // next look; the wait lets the Mac's own save reach iCloud first.
    link.onLost = { [weak self, weak store] _ in
      Task {
        try? await Task.sleep(for: .seconds(3))
        guard let self, let store else { return }
        _ = await self.refresh(store: store)
      }
    }
    server.onPresence = { [weak self, weak store] presence in
      // The line that says the server is back shows again once it went away and came back.
      if let self, availableClosed, !reachesHost {
        availableClosed = false
        defaults.set(false, forKey: "serverAvailableClosed")
      }
      store?.adoptServer(asleep: presence.compactMapValues { $0.state == .asleep ? Date(milliseconds: $0.since) : nil },
                         connected: presence.compactMapValues { $0.state == .connected ? Date(milliseconds: $0.since) : nil })
    }
    // A task host of the account hands this phone its grant through the server: the host joins this phone's computers.
    server.onHostGrant = { [weak self] grant, address in self?.adoptHost(grant, at: address) }
    guard let keys = try? await sealing(), !Task.isCancelled else { return }
    server.start(serverAddresses, grants: paired.map(\.grant), phone: phone, sealing: keys)
  }

  /// A task host of this phone's account gave it a grant that checked out against the account's list: the host joins this phone's
  /// computers, reached through the server it came by, with no pairing of its own.
  private func adoptHost(_ grant: PairingGrant, at address: ServerAddress) {
    guard isEnabled, let scope = savedScope else { return }
    let held = serverAddresses[grant.macID]
    guard paired.first(where: { $0.id == grant.macID })?.grant != grant || held?.host != address.host || held?.pin != address.pin, paired.contains(where: { $0.id == grant.macID }) || paired.count < 32 else { return }
    paired.removeAll { $0.id == grant.macID }
    paired.append(PairedMac(grant: grant))
    serverAddresses[grant.macID] = address
    reads.activate(accountScope: scope, hostScopes: hostScopes)
    outbox.activate(accountScope: scope, hostScopes: hostScopes)
    persist()
    server.follow(serverAddresses, grants: paired.map(\.grant))
  }

  func cancelRefresh() {
    generation = UUID()
    refreshingGeneration = nil
  }

  func forget(_ macID: UUID, store: AppStore) {
    generation = UUID()
    forgetSignIns(from: macID)
    paired.removeAll { $0.id == macID }
    kept[macID] = nil
    serverAddresses[macID] = nil
    store.removeSavedData(macID: macID)
    removeSnapshot(macID)
    showMacs(store: store)
    persist()
  }

  func load(_ query: ReadQuery, macID: UUID, store: AppStore, forceRefresh: Bool = false, background: Bool = false) async {
    guard !Task.isCancelled, isEnabled, !store.isPreview, accountVerified, let grant = activeGrant(macID) else { return }
    // Jira is read with the sign-in a Mac handed over, so the Mac's own version doesn't matter here.
    if JiraClient.answers(query) {
      await loadJira(query, macID: macID, grant: grant, store: store, forceRefresh: forceRefresh)
      return
    }
    if HostedPullRequests.isHosted(query), usesServer {
      await loadOnHost(query, macID: macID, store: store, forceRefresh: forceRefresh, background: background)
      return
    }
    if let note = versionNotes[macID] {
      var state = reads.state(query, macID: macID)
      state.message = note
      reads.adopt(state, query: query, macID: macID)
      store.apply(reads.state(query, macID: macID), query: query, macID: macID)
      return
    }
    if HostedPullRequests.isHosted(query) {
      await loadHosted(query, macID: macID, grant: grant, store: store, forceRefresh: forceRefresh, renewed: false)
      return
    }
    // A repository no Mac lists is this iPhone's own: no Mac is asked about it.
    guard query.workspaceID.flatMap(PhoneRepository.init(workspaceID:)) == nil else { return }
    await ask(query, macID: macID, grant: grant, store: store, forceRefresh: forceRefresh, background: background)
  }

  /// Asks the computer `macID` for a read; `shown` false leaves the answer out of the store, for a page that shows it as another.
  private func ask(_ query: ReadQuery, macID: UUID, grant: PairingGrant, store: AppStore, forceRefresh: Bool, background: Bool, shown: Bool = true) async {
    let current = generation
    do {
      let phone = try await identity()
      try checkGeneration(current)
      try Task.checkCancellation()
      try await checkSources(grant, store: store, generation: current, reusingRecent: true)
      await reads.load(query, grant: grant, phone: phone, via: connection(), forceRefresh: forceRefresh, background: background, serverOnly: serverOnly(macID),
                       viaLink: lane(macID, wait: .seconds(6)))
      try Task.checkCancellation()
      try checkGeneration(current)
      if query == .catalog {
        keep(reads.state(query, macID: macID), macID: macID)
      }
      if shown {
        store.apply(reads.state(query, macID: macID), query: query, macID: macID)
      }
    } catch {
      // Left, or another account: this read is no longer wanted.
      guard !Task.isCancelled, generation == current else { return }
      showSavedRead(query, macID: macID, store: store)
      reads.couldNotAsk(query, macID: macID)
    }
  }

  /// Asks for these reads again because someone tapped Refresh, after the account check nothing is read without.
  func reload(_ addresses: [ReadAddress], store: AppStore) async {
    if !accountVerified {
      _ = await refresh(store: store, asked: true)
    }
    for address in addresses {
      await load(address.query, macID: address.macID, store: store, forceRefresh: true)
    }
  }

  /// Nothing reads this Mac: the account check failed or the pairing ended, and no refresh that can change that is running or due.
  func readsStopped(macID: UUID) -> Bool {
    activeGrant(macID) == nil && !isRefreshing && (accountVerified || failedInARow > 0)
  }

  /// The task reads behind alerts that arrived, asked for as reads someone waits on and checked every `every` until the Mac
  /// answers or `deadline` passes, so a tap shows the whole card at once. Run after the refresh that read the alerts' Macs.
  func loadAlertReads<C: _Concurrency.Clock<Duration>>(_ alerts: [(macID: UUID, alertID: String)], store: AppStore, until deadline: C.Instant,
                                                       every: Duration = .seconds(2), clock: C = ContinuousClock()) async
  {
    let known = alerts.compactMap { alert in
      snapshots[alert.macID].flatMap { PhoneAlerts.task(alertID: alert.alertID, in: $0.snapshot) }.map { (alert.macID, $0) }
    }
    // Its Mac's Home is asked once, for the card's facts and reasons; the card itself already shows from the Mac's status.
    for macID in Set(known.map(\.0)) {
      await load(.assistantHome, macID: macID, store: store)
    }
    await loadAnswers(known.map { ReadAddress(macID: $0.0, query: .task(workspaceID: $0.1.workspaceID, taskID: $0.1.taskID)) }, store: store,
                      until: deadline, every: every, clock: clock)
  }

  /// Asks for these reads and checks every `every` until each Mac answers or `deadline` passes. `forceRefresh` asks anew even
  /// for a read answered moments ago.
  func loadAnswers<C: _Concurrency.Clock<Duration>>(_ addresses: [ReadAddress], store: AppStore, forceRefresh: Bool = false, until deadline: C.Instant,
                                                    every: Duration = .seconds(2), clock: C = ContinuousClock()) async
  {
    var waiting = addresses
    var force = forceRefresh
    while !Task.isCancelled {
      for address in waiting {
        await load(address.query, macID: address.macID, store: store, forceRefresh: force)
      }
      force = false
      waiting = waiting.filter { reads.state($0.query, macID: $0.macID).isWaiting }
      guard !waiting.isEmpty, clock.now.advanced(by: every) < deadline else { return }
      try? await clock.sleep(for: every)
    }
  }

  /// Flow 2: one GitHub.com read of the Cloud host's, asked anew and waited for, as a list or issue page waits on GitHub in flow 1.
  func askHost(_ query: ReadQuery, store: AppStore) async throws -> ReadData {
    guard let host = cloudHost, lane(host) != nil else { throw HostRead.unreachable }
    await loadAnswers([ReadAddress(macID: host, query: query)], store: store, forceRefresh: true, until: ContinuousClock.now.advanced(by: .seconds(20)),
                      every: .milliseconds(500))
    let state = reads.state(query, macID: host)
    if let data = state.data, !state.isCached, state.message == nil {
      return data
    }
    throw HostRead.failed(state.message ?? String(localized: "Your Cloud host didn't answer. Try again."))
  }

  /// Why a Cloud host's read has nothing to show, in the user's words.
  enum HostRead: Error, LocalizedError {
    case unreachable
    case failed(String)

    var errorDescription: String? {
      switch self {
      case .unreachable: CompanionSyncService.serverUnreachable
      case let .failed(message): message
      }
    }
  }

  /// The account's Cloud host, which answers everything in flow 2.
  var cloudHost: UUID? {
    paired.first { $0.grant.isHost && $0.grant.status == .active }?.id
  }

  nonisolated static var serverUnreachable: String {
    String(localized: "Your server can't be reached.")
  }

  /// Flow 2: the Cloud host answers every pull request read, joined, with no sign-in on this iPhone. A Mac's repository, or this iPhone's
  /// own, goes by its name, and the answer shows under the page's own repository. With the server down, the page keeps what it showed,
  /// marked as not fresh.
  private func loadOnHost(_ query: ReadQuery, macID: UUID, store: AppStore, forceRefresh: Bool, background: Bool) async {
    guard let host = cloudHost, let grant = activeGrant(host), let workspaceID = HostedPullRequests.workspaceID(query) else { return }
    guard lane(host) != nil else {
      var state = reads.state(query, macID: macID)
      state.isWaiting = false
      state.isCached = state.data != nil
      state.message = Self.serverUnreachable
      reads.adopt(state, query: query, macID: macID)
      store.apply(state, query: query, macID: macID)
      return
    }
    guard macID != host else {
      return await ask(query, macID: host, grant: grant, store: store, forceRefresh: forceRefresh, background: background)
    }
    if repository(workspaceID, macID: macID) == nil {
      await load(.catalog, macID: macID, store: store)
    }
    guard let workspace = repository(workspaceID, macID: macID), let named = HostedPullRequests.named(workspace) else {
      var state = reads.state(query, macID: macID)
      state.isWaiting = false
      state.message = repository(workspaceID, macID: macID) == nil ? String(localized: "Waiting for this Mac's repository list.")
        : String(localized: "Your Cloud host reads GitHub.com repositories only.")
      reads.adopt(state, query: query, macID: macID)
      return
    }
    let asked = HostedPullRequests.query(query, workspaceID: named)
    await ask(asked, macID: host, grant: grant, store: store, forceRefresh: forceRefresh, background: background, shown: false)
    guard !Task.isCancelled else { return }
    var state = reads.state(asked, macID: host)
    state.data = state.data.map { HostedPullRequests.relabel($0, as: workspace) }
    reads.adopt(state, query: query, macID: macID)
    store.apply(state, query: query, macID: macID)
  }

  /// Pull requests come from GitHub or GitLab with this iPhone's own sign-in; the Mac's catalog supplies only the binding.
  /// A host's refusal of a sign-in a Mac handed over asks that Mac for it again, then reads once more; `renewed` marks that
  /// second read, so a refusal of the new sign-in stands.
  private func loadHosted(_ query: ReadQuery, macID: UUID, grant: PairingGrant, store: AppStore, forceRefresh: Bool, renewed: Bool) async {
    guard let workspaceID = HostedPullRequests.workspaceID(query) else { return }
    let previous = reads.state(query, macID: macID)
    // Several views on one screen ask for the same read; one answer serves them all for a few seconds.
    if !forceRefresh, previous.isHosted, !previous.isCached, previous.message == nil, let at = previous.generatedAt, Date.now.timeIntervalSince(at) < 15 {
      return
    }
    // Only a repository this iPhone knows nothing of waits for its Mac's list.
    if self.repository(workspaceID, macID: macID) == nil {
      await load(.catalog, macID: macID, store: store)
    }
    guard activeGrant(macID)?.grantID == grant.grantID, !Task.isCancelled else { return }
    let current = generation
    var state = ReadViewState(sourceGrant: grant, data: previous.isHosted ? previous.data : nil, generatedAt: previous.isHosted ? previous.generatedAt : nil, isHosted: true)
    let client: any HostingClient
    let repository: HostedPullRequests.Repository
    let account: HostingAccount
    switch hostedBinding(workspaceID, macID: macID) {
    case let .ready(boundClient, boundRepository, boundAccount):
      (client, repository, account) = (boundClient, boundRepository, boundAccount)
    case let .missing(message, keepsData):
      if !keepsData {
        state.data = nil
      }
      state.message = message
      reads.adopt(state, query: query, macID: macID)
      return
    }
    let cursor = HostedPullRequests.cursorKey(query, macID: macID).flatMap { hostedCursors[$0] }
    let patchKey = HostedPullRequests.patchKey(query, macID: macID)
    let cached = forceRefresh ? nil : patchKey.flatMap { hostedPatches[$0] }.flatMap { Date.now.timeIntervalSince($0.at) < 15 ? $0.patches : nil }
    if state.data == nil {
      var loading = state
      loading.isWaiting = true
      loading.message = nil
      reads.adopt(loading, query: query, macID: macID)
    }
    do {
      let answer = try await HostedPullRequests.read(query, client: client, repository: repository, cursor: cursor, patches: cached,
                                                     tasks: store.tasks, macID: macID, now: .now)
      guard generation == current, activeGrant(macID)?.grantID == grant.grantID, !Task.isCancelled else { return }
      if let key = HostedPullRequests.nextCursorKey(query, macID: macID) {
        if hostedCursors.count >= 128, hostedCursors[key] == nil, let first = hostedCursors.keys.first {
          hostedCursors.removeValue(forKey: first)
        }
        hostedCursors[key] = answer.next
      }
      if let patchKey, !answer.patches.isEmpty {
        let now = Date.now
        hostedPatches = hostedPatches.filter { now.timeIntervalSince($0.value.at) < 15 }
        if hostedPatches.count >= 8, hostedPatches[patchKey] == nil,
           let oldest = hostedPatches.min(by: { $0.value.at < $1.value.at })?.key
        {
          hostedPatches.removeValue(forKey: oldest)
        }
        let patches = (hostedPatches[patchKey]?.patches ?? [:]).merging(answer.patches) { _, new in new }
        hostedPatches[patchKey] = (now, patches)
      }
      state.data = answer.data
      state.generatedAt = .now
      if case let .pullRequests(list) = answer.data {
        reads.saveList(list, grant: grant, account: account.id)
      }
    } catch {
      guard generation == current, activeGrant(macID)?.grantID == grant.grantID, !Task.isCancelled else { return }
      let refused = error as? HostingClientError == .unauthorized
      state.isUnavailable = error as? HostingClientError == .notFound
      if state.isUnavailable, case .pullRequests = query {
        reads.removeLists(macID: macID, workspaceID: workspaceID)
      }
      if error as? HostingClientError == .headChanged {
        if let patchKey {
          hostedPatches.removeValue(forKey: patchKey)
        }
        state.data = nil
        state.generatedAt = nil
      }
      // The previous answer stays visible as stale, so it can't authorize an action until a read succeeds.
      state.isCached = state.data != nil
      state.message = (error as? HostingClientError ?? .unavailable).localizedDescription
      if refused, let handedBy = account.macID {
        let mac = paired.first { $0.id == handedBy }?.grant.macName ?? String(localized: "its Mac")
        if !renewed {
          var asking = state
          asking.message = String(localized: "Getting a new \(account.serverHost) sign-in from \(mac)…")
          reads.adopt(asking, query: query, macID: macID)
          let ask: @MainActor @Sendable () async -> Bool = if let askForSignIn {
            { await askForSignIn(handedBy, account.provider) }
          } else {
            { await self.requestSignIn(from: handedBy, provider: account.provider.rawValue, store: store) }
          }
          if await renewals.renew(handedBy, ask: ask) {
            await loadHosted(query, macID: macID, grant: grant, store: store, forceRefresh: true, renewed: true)
            return
          }
          guard generation == current, activeGrant(macID)?.grantID == grant.grantID, !Task.isCancelled else { return }
        }
        state.message = String(localized: "\(account.serverHost) refused this iPhone's sign-in from \(mac). Open Shifting on \(mac), then retry.")
      } else if refused {
        state.message = String(localized: "\(account.serverHost) refused this iPhone's sign-in for \(account.login). Add the account again in Settings.")
      }
    }
    reads.adopt(state, query: query, macID: macID)
    store.apply(reads.state(query, macID: macID), query: query, macID: macID)
  }

  /// Jira tickets and work types come from Jira with the sign-in a Mac handed over; the sites are those sign-ins' own, so a new
  /// ticket names a connection that Mac has.
  private func loadJira(_ query: ReadQuery, macID: UUID, grant: PairingGrant, store: AppStore, forceRefresh: Bool) async {
    let previous = reads.state(query, macID: macID)
    // New work asks again every few seconds while it drafts; one answer serves for a few seconds.
    if !forceRefresh, previous.isHosted, previous.message == nil, let at = previous.generatedAt, Date.now.timeIntervalSince(at) < 15 {
      return
    }
    let current = generation
    var state = ReadViewState(sourceGrant: grant, data: previous.isHosted ? previous.data : nil, generatedAt: previous.isHosted ? previous.generatedAt : nil, isHosted: true)
    let accounts = hosting.jiraAccounts
    let name = { (id: UUID) in self.paired.first { $0.id == id }?.grant.macName ?? String(localized: "your Mac") }
    let account: JiraAccount? = switch query {
    case let .jiraIssueTypes(connectionID, _, _): accounts.first { $0.macID == macID && $0.connectionID == connectionID }
    case let .jiraTicket(cloudID, _): JiraAccount.reading(cloudID, preferring: macID, in: accounts)
    default: nil
    }
    if case .jiraSites = query {
      let sites = accounts.filter { $0.macID == macID }.flatMap { account in
        account.sites.map { ReadJiraSites.Site(connectionID: account.connectionID, cloudID: $0.cloudID, name: String($0.name.prefix(256))) }
      }
      state.data = .jiraSites(ReadJiraSites(version: 1, generatedAt: Int64(Date.now.timeIntervalSince1970 * 1000), sites: Array(sites.prefix(30))))
      state.generatedAt = .now
      state.message = sites.isEmpty ? String(localized: "Use \(name(macID))'s Jira sign-in in Settings → Jira to pick a site here.") : nil
    } else if let account, let client = hosting.client(for: account) {
      if state.data == nil {
        var loading = state
        loading.isWaiting = true
        reads.adopt(loading, query: query, macID: macID)
      }
      do {
        state.data = switch query {
        case let .jiraTicket(cloudID, issueID): try await .jiraTicket(client.ticket(cloudID: cloudID, issueID: issueID))
        case let .jiraIssueTypes(_, cloudID, project): try await .jiraIssueTypes(client.types(cloudID: cloudID, project: project))
        default: nil
        }
        state.generatedAt = .now
      } catch {
        // The previous answer stays visible as stale.
        state.isCached = state.data != nil
        state.isUnavailable = error as? HostingClientError == .notFound
        state.message = switch error as? HostingClientError {
        case .unauthorized?: String(localized: "Jira refused the sign-in from \(name(account.macID)). Get it again in Settings → Jira.")
        case .notFound?: String(localized: "This Jira account can't see that ticket or project.")
        case let known?: known.localizedDescription
        case nil: HostingClientError.unavailable.localizedDescription
        }
      }
      guard generation == current, activeGrant(macID)?.grantID == grant.grantID, !Task.isCancelled else { return }
    } else {
      state.data = nil
      state.message = String(localized: "Use \(name(macID))'s Jira sign-in in Settings → Jira to read Jira on this iPhone.")
    }
    reads.adopt(state, query: query, macID: macID)
    store.apply(reads.state(query, macID: macID), query: query, macID: macID)
  }

  private enum HostedBinding {
    case ready(any HostingClient, HostedPullRequests.Repository, HostingAccount)
    /// A missing catalog keeps the last answer; a missing account or sign-in does not.
    case missing(String, keepsData: Bool)
  }

  private func hostedBinding(_ workspaceID: String, macID: UUID) -> HostedBinding {
    guard let workspace = repository(workspaceID, macID: macID) else {
      return .missing("Waiting for this Mac's repository list.", keepsData: true)
    }
    guard let accountID = workspace.hostingAccountID, let repositoryID = workspace.hostingRepositoryID else {
      return .missing("This repository has no hosting account on its Mac.", keepsData: false)
    }
    guard let account = hosting.account(provider: workspace.provider, serverHost: workspace.serverHost, login: workspace.hostingLogin),
          let client = hosting.client(for: account)
    else {
      return .missing("Sign in to \(workspace.serverHost)\(workspace.hostingLogin.map { " as \($0)" } ?? "") in Settings → GitHub and GitLab to read pull requests on this iPhone.",
                      keepsData: false)
    }
    return .ready(client, HostedPullRequests.Repository(workspace: workspace, accountID: accountID, repositoryID: repositoryID), account)
  }

  /// The repository a page's workspace ID names: on its Mac's list once that list is here, else on the last one this iPhone kept; or,
  /// for one no Mac lists, the one the ID itself names.
  func repository(_ workspaceID: String, macID: UUID) -> ReadWorkspace? {
    if let phone = PhoneRepository(workspaceID: workspaceID) {
      return phone.workspace
    }
    if case let .catalog(catalog) = reads.state(.catalog, macID: macID).data {
      return catalog.workspaces.first { $0.id == workspaceID }
    }
    return kept[macID]?.workspaces.first { $0.id == workspaceID }
  }

  /// The sign-in that reads a repository's pull requests and issues here; nil without one.
  func account(workspaceID: String, macID: UUID) -> HostingAccount? {
    if case let .ready(_, _, account) = hostedBinding(workspaceID, macID: macID) {
      return account
    }
    return nil
  }

  /// The host a repository waits on a sign-in for here, so its page can open that sign-in rather than retry; nil once it has one.
  func signInNeeded(workspaceID: String, macID: UUID) -> HostingAccount.Provider? {
    guard !usesServer, let workspace = repository(workspaceID, macID: macID), workspace.hostingAccountID != nil, workspace.hostingRepositoryID != nil,
          account(workspaceID: workspaceID, macID: macID) == nil
    else { return nil }
    return HostingAccount.Provider(rawValue: workspace.provider)
  }

  /// A pull request or issue this iPhone reads itself: a link to it on exactly the host of one of its sign-ins, sample data's being
  /// GitHub.com's. Any other page stays a link, and its host never gets a token.
  func phonePage(_ url: URL, store: AppStore) -> (repository: PhoneRepository, link: ItemLink)? {
    (store.isPreview ? [HostingAccount.sample] : hosting.accounts).lazy.compactMap { PhoneRepository.page(url, on: $0) }.first
  }

  /// Keeps a Mac's newest repository list, by when the Mac made it, or drops it once the Mac refuses the list.
  private func keep(_ state: ReadViewState, macID: UUID) {
    if state.isUnavailable {
      guard kept.removeValue(forKey: macID) != nil else { return }
    } else if case let .catalog(catalog) = state.data, catalog.generatedAt > kept[macID]?.generatedAt ?? .min {
      kept[macID] = KeptList(generatedAt: catalog.generatedAt, workspaces: catalog.workspaces)
    } else {
      return
    }
    saveKept()
  }

  private func saveServers() {
    if let data = try? JSONEncoder().encode(serverAddresses.filter { id, _ in paired.contains { $0.id == id } }) {
      defaults.set(data, forKey: "macServers")
    }
  }

  private func saveKept() {
    if let data = try? JSONEncoder().encode(kept.filter { id, _ in paired.contains { $0.id == id } }) {
      defaults.set(data, forKey: "keptRepositories")
    }
  }

  /// Sends approve, merge, or close to GitHub or GitLab with this iPhone's own sign-in, then reads the pull request again,
  /// which is also how an unknown outcome is settled; a write is never retried.
  /// A pull request's commits, oldest first, read from GitHub or GitLab with this iPhone's sign-in, or in flow 2 by the Cloud host, to choose
  /// what a private review covers.
  func commits(workspaceID: String, number: Int, macID: UUID, store: AppStore) async throws -> [HostingCommit] {
    if usesServer {
      guard case let .pullRequestCommits(answer) = try await askHost(.pullRequestCommits(repository: hostName(workspaceID, macID: macID), number: number), store: store)
      else { throw HostingClientError.invalidResponse }
      return answer.list
    }
    guard case let .ready(client, repository, _) = hostedBinding(workspaceID, macID: macID) else { throw HostingClientError.unavailable }
    return try await client.commits(repository: repository.workspace.repository, number: number)
  }

  /// Posts a comment on a pull request or issue, once, by the repository's computer or this iPhone's own sign-in; nil when the host took it.
  func comment(_ body: String, number: Int, pullRequest: Bool, workspaceID: String, macID: UUID, store: AppStore) async -> HostingWriteError? {
    let outcome = if pullRequest {
      await changePullRequest(.comment(body: body), number: number, workspaceID: workspaceID, macID: macID, store: store)
    } else {
      await change(.changeIssue(workspaceID: workspaceID, number: Int64(number), change: .comment(body: body)), workspaceID: workspaceID, macID: macID, store: store)
    }
    if let failure = Self.failure(outcome) {
      return failure
    }
    guard outcome == .direct else { return nil }
    guard case let .ready(client, repository, _) = hostedBinding(workspaceID, macID: macID) else {
      if case let .missing(message, _) = hostedBinding(workspaceID, macID: macID) {
        return .refused(message)
      }
      return .refused(HostingClientError.unavailable.localizedDescription)
    }
    do {
      try await client.comment(repository: repository.workspace.repository, number: number, pullRequest: pullRequest, body: body)
      return nil
    } catch {
      return error as? HostingWriteError ?? .unknown
    }
  }

  /// Replies in a line comment's thread, once, by the repository's computer or this iPhone's own sign-in; nil when the host took it.
  func reply(_ body: String, thread: String, number: Int, workspaceID: String, macID: UUID, store: AppStore) async -> HostingWriteError? {
    let outcome = await changePullRequest(.reply(thread: thread, body: body), number: number, workspaceID: workspaceID, macID: macID, store: store)
    if let failure = Self.failure(outcome) {
      return failure
    }
    guard outcome == .direct else { return nil }
    guard case let .ready(client, repository, _) = hostedBinding(workspaceID, macID: macID) else {
      if case let .missing(message, _) = hostedBinding(workspaceID, macID: macID) {
        return .refused(message)
      }
      return .refused(HostingClientError.unavailable.localizedDescription)
    }
    do {
      try await client.reply(repository: repository.workspace.repository, thread: thread, body: body)
      return nil
    } catch {
      return error as? HostingWriteError ?? .unknown
    }
  }

  /// Marks a changed file viewed, or not, once, by the repository's computer or this iPhone's sign-in; returns why it didn't, if it didn't.
  func setViewed(_ path: String, viewed: Bool, number: Int, workspaceID: String, macID: UUID, store: AppStore) async -> String? {
    switch await changePullRequest(.viewed(path: path, viewed: viewed), number: number, workspaceID: workspaceID, macID: macID, store: store) {
    case .done: return nil
    case let .refused(reason): return reason
    case .noAnswer: return String(localized: "Viewed may not have been saved; pull to refresh.")
    case .direct: break
    }
    guard case let .ready(client, repository, _) = hostedBinding(workspaceID, macID: macID) else {
      return String(localized: "Sign in to this repository's host on this iPhone to mark files viewed.")
    }
    do {
      try await client.setViewed(repository: repository.workspace.repository, number: number, path: path, viewed: viewed)
      return nil
    } catch let HostingWriteError.refused(reason) {
      return reason
    } catch {
      return String(localized: "Viewed may not have been saved; pull to refresh.")
    }
  }

  /// The lines a permalink to code names, up to 4, read from the host with this iPhone's sign-in, or in flow 2 by the Cloud host from
  /// GitHub.com; nil where nothing can.
  func codeLines(_ url: URL, workspaceID: String, macID: UUID, store: AppStore) async -> [String]? {
    let parts = url.pathComponents.filter { $0 != "/" }
    guard parts.count >= 5, let range = PermalinkSnippet.range(url) else { return nil }
    let (repository, path, ref) = ("\(parts[0])/\(parts[1])", parts[4...].joined(separator: "/"), parts[3])
    if usesServer {
      guard url.host() == "github.com",
            case let .codeLines(answer)? = try? await askHost(.codeLines(repository: repository, path: path, ref: ref, first: range.lowerBound, last: range.upperBound),
                                                              store: store),
            !answer.lines.isEmpty
      else { return nil }
      return answer.lines
    }
    guard case let .ready(client, _, account) = hostedBinding(workspaceID, macID: macID), account.serverHost == url.host(),
          let text = try? await client.file(repository: repository, path: path, ref: ref)
    else { return nil }
    return PermalinkSnippet.cut(text, range: range)
  }

  /// Closes an issue for a reason, or reopens it, once, by the repository's computer or this iPhone's own sign-in; nil when the host took it.
  func setIssue(_ number: Int, close: HostingIssueClose?, workspaceID: String, macID: UUID, store: AppStore) async -> HostingWriteError? {
    let outcome = await change(.changeIssue(workspaceID: workspaceID, number: Int64(number), change: .state(close: close?.rawValue)), workspaceID: workspaceID,
                               macID: macID, store: store)
    if let failure = Self.failure(outcome) {
      return failure
    }
    guard outcome == .direct else { return nil }
    guard case let .ready(client, repository, _) = hostedBinding(workspaceID, macID: macID) else {
      if case let .missing(message, _) = hostedBinding(workspaceID, macID: macID) {
        return .refused(message)
      }
      return .refused(HostingClientError.unavailable.localizedDescription)
    }
    do {
      try await client.setIssue(repository: repository.workspace.repository, number: number, close: close)
      return nil
    } catch {
      return error as? HostingWriteError ?? .unknown
    }
  }

  /// A check's job, its steps and the end of its log, read from GitHub or GitLab with this iPhone's sign-in, or in flow 2 by the Cloud host.
  func job(_ id: Int64, number: Int, workspaceID: String, macID: UUID, store: AppStore) async throws -> HostingJob {
    if usesServer {
      guard case let .checkJob(answer) = try await askHost(.checkJob(repository: hostName(workspaceID, macID: macID), number: number, job: id), store: store)
      else { throw HostingClientError.invalidResponse }
      return answer.sheet
    }
    guard case let .ready(client, repository, _) = hostedBinding(workspaceID, macID: macID) else { throw HostingClientError.unavailable }
    return try await client.job(repository: repository.workspace.repository, id: id)
  }

  /// The GitHub.com `owner/name` a repository is read by on the Cloud host.
  private func hostName(_ workspaceID: String, macID: UUID) throws -> String {
    guard let workspace = repository(workspaceID, macID: macID), HostedPullRequests.named(workspace) != nil else { throw HostingClientError.notFound }
    return workspace.repository
  }

  /// An issue's description and latest comments, read from GitHub or GitLab with this iPhone's sign-in, or in flow 2 by the Cloud host.
  func issue(_ number: Int, workspaceID: String, macID: UUID, store: AppStore) async throws -> HostingIssueDetail {
    if usesServer {
      guard case let .issue(page) = try await askHost(.issue(repository: hostName(workspaceID, macID: macID), number: number), store: store) else {
        throw HostingClientError.invalidResponse
      }
      return page.detail
    }
    guard case let .ready(client, repository, _) = hostedBinding(workspaceID, macID: macID) else { throw HostingClientError.unavailable }
    return try await client.issue(repository: repository.workspace.repository, number: number)
  }

  /// A pull request page in one Mac's repository, or in one no Mac lists: the row already listed, else one the page fills in as it
  /// reads the host. Nil when that Mac lists no such repository.
  func pullRequest(macID: UUID, workspaceID: String, number: Int, title: String = "", store: AppStore) -> PullRequestSummary? {
    let repository = repository(workspaceID, macID: macID)
    if var listed = store.pullRequests.first(where: { $0.macID == macID && $0.workspaceID == workspaceID && $0.number == number }) {
      // Recent may have saved it without one.
      if listed.hostingAccountID.isEmpty, let account = repository?.hostingAccountID {
        listed.hostingAccountID = String(account)
      }
      return listed
    }
    guard let repository else { return nil }
    return PullRequestSummary(id: String(number), macID: macID, workspaceID: workspaceID, repository: repository.repository,
                              hostingAccountID: repository.hostingAccountID.map(String.init) ?? "", provider: repository.provider, serverHost: repository.serverHost,
                              number: number, title: title, author: "", reviewRequester: nil, requestedReviewers: [], reviewRequested: false, isMine: false,
                              isWatched: repository.watched, state: .unknown, summary: "", checksSummary: "", headSHA: "", updatedAt: .now)
  }

  /// The host requests a pull request list makes for these repositories, each with this iPhone's sign-in. GitHub searches several
  /// repositories in one request, up to its query length; GitLab one project a request. Repositories without a sign-in here are
  /// left out.
  func hostSources(for watched: [WatchedRepository], store: AppStore) -> [HostSource] {
    var groups: [(key: String, source: HostSource)] = []
    // Flow 2: the Cloud host searches GitHub.com with its own sign-in; each Mac's repositories stay that Mac's rows.
    if usesServer {
      let client = CloudHostGitHub { [weak self, weak store] query in
        guard let self, let store else { throw HostingClientError.unavailable }
        return try await askHost(query, store: store)
      }
      for repository in watched {
        guard let workspace = self.repository(repository.id, macID: repository.macID), HostedPullRequests.named(workspace) != nil else { continue }
        let bound = HostedPullRequests.Repository(workspace: workspace, accountID: workspace.hostingAccountID ?? 0, repositoryID: workspace.hostingRepositoryID ?? 0)
        if let index = groups.firstIndex(where: { $0.key == repository.macID.uuidString }) {
          groups[index].source.repositories.append(bound)
        } else {
          groups.append((repository.macID.uuidString, HostSource(client: client, macID: repository.macID, repositories: [bound])))
        }
      }
      return groups.flatMap { $0.source.split() }
    }
    for repository in watched {
      guard case let .ready(client, bound, account) = hostedBinding(repository.id, macID: repository.macID) else { continue }
      let key = "\(repository.macID.uuidString)|\(account.id)"
      if let index = groups.firstIndex(where: { $0.key == key }) {
        groups[index].source.repositories.append(bound)
      } else {
        groups.append((key, HostSource(client: client, macID: repository.macID, repositories: [bound])))
      }
    }
    return groups.flatMap { $0.source.split() }
  }

  /// Why a host list made no request, which it shows instead of saying there is nothing: the Macs' repository lists still
  /// loading or failed, no repository with a sign-in on this iPhone, or no sign-in that reads the ones searched. Nil when it
  /// searched, or when only its filters left nothing to search.
  func hostListGap(searched: [WatchedRepository], macs: [UUID], store: AppStore) -> HostListGap? {
    if usesServer {
      guard !searched.isEmpty, hostSources(for: searched, store: store).isEmpty else { return nil }
      return .message(String(localized: "Your Cloud host reads GitHub.com repositories only."))
    }
    if !searched.isEmpty {
      guard hostSources(for: searched, store: store).isEmpty else { return nil }
      for repository in searched {
        if case let .missing(reason, _) = hostedBinding(repository.id, macID: repository.macID) {
          return .message(reason)
        }
      }
      return nil
    }
    if let gap = macListGap(macs.map { ReadAddress(macID: $0, query: .catalog) }) {
      return gap
    }
    guard !macs.isEmpty, !store.repositories.contains(where: { macs.contains($0.macID) && store.canRead($0) }) else { return nil }
    return signInGap(store.repositories.filter { macs.contains($0.macID) })
      ?? .message(String(localized: "Sign in to GitHub or GitLab in Settings to read pull requests and issues on this iPhone."))
  }

  /// The first of `repositories` no sign-in on this iPhone reads whose Mac is still paired, as the Mac to ask for its sign-in.
  func signInGap(_ repositories: [WatchedRepository]) -> HostListGap? {
    repositories.lazy.compactMap { repository in
      HostingAccount.Provider(rawValue: repository.provider).flatMap { self.activeGrant(repository.macID) == nil ? nil : .signIn(macID: repository.macID, provider: $0) }
    }.first
  }

  /// Why a list the Macs read has nothing to show yet: a read still on its way, or why one failed; nil once each has answered.
  func macListGap(_ addresses: [ReadAddress]) -> HostListGap? {
    let states = addresses.map { reads.state($0.query, macID: $0.macID) }
    guard states.contains(where: { $0.data == nil }) else { return nil }
    return states.lazy.compactMap { $0.data == nil && !$0.isWaiting ? $0.message : nil }.first.map(HostListGap.message) ?? .loading
  }

  /// Adds or removes a reaction on a pull request comment, by the repository's computer or this iPhone's own sign-in; returns why it didn't, if it
  /// didn't.
  func react(_ subject: String, content: String, add: Bool, number: Int, workspaceID: String, macID: UUID, store: AppStore) async -> String? {
    switch await changePullRequest(.react(subject: subject, content: content, add: add), number: number, workspaceID: workspaceID, macID: macID, store: store) {
    case .done: return nil
    case let .refused(reason): return reason
    case .noAnswer: return String(localized: "The reaction may not have been saved; pull to refresh.")
    case .direct: break
    }
    guard case let .ready(client, _, _) = hostedBinding(workspaceID, macID: macID) else { return String(localized: "Sign in to this repository's host on this iPhone to react.") }
    do {
      try await client.react(subject: subject, content: content, add: add)
      return nil
    } catch let HostingWriteError.refused(reason) {
      return reason
    } catch {
      return String(localized: "The reaction may not have been saved; pull to refresh.")
    }
  }

  /// Reviews, merges and the rest, by the repository's computer or this iPhone's own sign-in, at the head the page showed.
  func write(_ action: HostingWriteAction, context: PullRequestActionContext, store: AppStore) async -> Result<HostingWriteResult, HostingWriteError> {
    let target = context.target
    let result: Result<HostingWriteResult, HostingWriteError> = switch await change(.changePullRequest(target: target, change: action.change), workspaceID: target.workspaceID, macID: context.macID, store: store) {
    case let .done(word): .success(action.result(word))
    case let .refused(reason): .failure(.refused(reason))
    case .noAnswer: .failure(.unknown)
    case .direct: await writeHere(action, target: target, macID: context.macID)
    }
    await load(.pullRequest(workspaceID: target.workspaceID, number: Int(target.number)), macID: context.macID, store: store, forceRefresh: true)
    return result
  }

  private func writeHere(_ action: HostingWriteAction, target: PullRequestTarget, macID: UUID) async -> Result<HostingWriteResult, HostingWriteError> {
    let result: Result<HostingWriteResult, HostingWriteError>
    switch hostedBinding(target.workspaceID, macID: macID) {
    case let .ready(client, repository, _) where String(repository.accountID) == target.hostingAccountID:
      do {
        result = try await .success(client.write(action, repository: repository.workspace.repository, number: Int(target.number), head: target.expectedHead))
      } catch {
        result = .failure(error as? HostingWriteError ?? .unknown)
      }
    case .ready:
      result = .failure(.refused("This repository's hosting account changed on its Mac. Review the current details before trying again."))
    case let .missing(message, _):
      result = .failure(.refused(message))
    }
    return result
  }

  /// What became of a GitHub change asked of the repository's computer.
  enum ChangeOutcome: Equatable {
    /// Made; the receipt's word for what happened, such as `merged` or `mergeQueued`.
    case done(String)
    case refused(String)
    /// The computer took it and didn't say what came of it. It isn't made again here, as it may have run.
    case noAnswer
    /// Nothing reaches the Mac now, or the repository isn't on GitHub.com, so this iPhone makes the change itself.
    case direct
  }

  /// Asks the repository's computer to make a GitHub change now, by the Wi-Fi link or the server, and waits for what came of it. A change
  /// never waits in iCloud, so a sleeping Mac never makes it hours later: one nothing reaches now, or one on another version, leaves it to
  /// this iPhone. A task host's repository changes only on its host, as every repository's does in flow 2.
  func change(_ operation: RemoteOperation, workspaceID: String, macID: UUID, store: AppStore) async -> ChangeOutcome {
    var operation = operation
    var macID = macID
    if usesServer, !isHost(macID) {
      guard let host = cloudHost, let workspace = repository(workspaceID, macID: macID), let named = HostedPullRequests.named(workspace) else {
        return .refused(String(localized: "Your Cloud host changes GitHub.com repositories only."))
      }
      guard let onHost = onHost(operation, workspaceID: named, host: host) else { return .refused(String(localized: "Refresh this pull request, then try again.")) }
      (operation, macID) = (onHost, host)
    } else {
      // ponytail: GitLab repositories change from this iPhone until the Mac can rerun a GitLab job and reopen a GitLab issue.
      // A repository no Mac lists is this iPhone's own, so only this iPhone changes it.
      guard PhoneRepository(workspaceID: workspaceID) == nil, let workspace = repository(workspaceID, macID: macID), workspace.provider == "GITHUB",
            workspace.serverHost.isEmpty || workspace.serverHost.lowercased() == "github.com"
      else { return usesServer ? .refused(String(localized: "Your Cloud host changes GitHub.com repositories only.")) : .direct }
    }
    let host = isHost(macID)
    guard isEnabled, !store.isPreview, let grant = activeGrant(macID), host || versionNotes[macID] == nil, let live = lane(macID, wait: .seconds(10)) else {
      return host ? .refused(String(localized: "Your server can't be reached. Try again when it's back.")) : .direct
    }
    let current = generation
    do {
      let phone = try await identity()
      try checkGeneration(current)
      try await checkSources(grant, store: store, generation: current)
      let id = try outbox.enqueue(operation, grant: grant, phone: phone)
      await outbox.deliver(id, via: connection(), grant: grant, viaLink: live)
      guard outbox.receipt(id) != nil else { return .noAnswer }
      // The first receipt says the computer took it; a later one, by the same path, says what GitHub did.
      for _ in 0 ..< 120 {
        if let receipt = outbox.receipt(id), receipt.status.isTerminal {
          return switch receipt.status {
          case .completed: .done(receipt.result?.id ?? "")
          case .rejected: .refused(receipt.message)
          default: .noAnswer
          }
        }
        try await Task.sleep(for: .milliseconds(250))
      }
      return .noAnswer
    } catch {
      return .refused(Self.sendFailure(error, mac: grant.macName, choice: nil))
    }
  }

  /// A change on a pull request at the head this iPhone last read; one it hasn't read with a head goes from this iPhone, or, on a task
  /// host and in flow 2, waits for a refresh.
  private func changePullRequest(_ change: PullRequestChange, number: Int, workspaceID: String, macID: UUID, store: AppStore) async -> ChangeOutcome {
    guard case let .pullRequest(detail) = reads.state(.pullRequest(workspaceID: workspaceID, number: number), macID: macID).data, let head = detail.expectedHead else {
      return serverOnly(macID) ? .refused(String(localized: "Refresh this pull request, then try again.")) : .direct
    }
    let target = PullRequestTarget(workspaceID: workspaceID, hostingAccountID: String(detail.hostingAccountID), number: Int64(number), expectedHead: head)
    return await self.change(.changePullRequest(target: target, change: change), workspaceID: workspaceID, macID: macID, store: store)
  }

  /// A change for the Cloud host on a repository it reads by `named`: a pull request's names the host's own account, from the host's last
  /// answer about it; nil before there is one.
  private func onHost(_ operation: RemoteOperation, workspaceID named: String, host: UUID) -> RemoteOperation? {
    switch operation {
    case let .changePullRequest(target, change):
      guard case let .pullRequest(detail) = reads.state(.pullRequest(workspaceID: named, number: Int(target.number)), macID: host).data else { return nil }
      return .changePullRequest(target: PullRequestTarget(workspaceID: named, hostingAccountID: String(detail.hostingAccountID), number: target.number,
                                                          expectedHead: target.expectedHead), change: change)
    case let .changeIssue(_, number, change): return .changeIssue(workspaceID: named, number: number, change: change)
    default: return operation
    }
  }

  /// Why a change on the computer didn't happen; nil when it happened or goes from this iPhone.
  private static func failure(_ outcome: ChangeOutcome) -> HostingWriteError? {
    switch outcome {
    case .done, .direct: nil
    case let .refused(reason): .refused(reason)
    case .noAnswer: .unknown
    }
  }

  func release(_ query: ReadQuery, macID: UUID) async {
    guard isEnabled, let cloud else { return }
    await reads.release(query, macID: macID, via: cloud)
  }

  func activeGrant(_ macID: UUID) -> PairingGrant? {
    guard accountVerified, let grant = paired.first(where: { $0.id == macID })?.grant,
          grant.status == .active, holds(grant), grant.expiresAt > Self.now else { return nil }
    return grant
  }

  /// A grant this phone acts on: one under its iCloud account, or a task host's, which carries the host's own scope.
  private func holds(_ grant: PairingGrant) -> Bool {
    grant.accountScope == savedScope || grant.isHost
  }

  /// A task host of the account, which reaches this phone through its server alone.
  func isHost(_ macID: UUID) -> Bool {
    paired.first { $0.id == macID }?.grant.isHost == true
  }

  /// A computer this phone reaches only by the server: a task host, and every Mac in flow 2. Its status names its own source, and
  /// nothing for it goes to iCloud.
  func serverOnly(_ macID: UUID) -> Bool {
    isHost(macID) || usesServer
  }

  /// Each paired task host's own scope, which its requests, reads and status carry.
  private var hostScopes: Set<String> {
    Set(paired.map(\.grant).filter(\.isHost).map(\.accountScope))
  }

  /// Success means the exact request was saved locally; its receipt supplies execution status.
  /// `quiet` keeps a failure out of the shared message, for requests the app sends on its own. `choice` names what the user
  /// chose, for the notice when it can't go out.
  func send(_ operation: RemoteOperation, macID: UUID, store: AppStore, quiet: Bool = false,
            choice: String? = nil) async -> UUID?
  {
    guard isEnabled, !store.isPreview, let grant = activeGrant(macID) else { return nil }
    // A repository no Mac lists is this iPhone's own: nothing about it goes to a Mac.
    guard !operation.workspaceIDs.contains(where: { PhoneRepository(workspaceID: $0) != nil }) else { return nil }
    if let note = versionNotes[macID] {
      if !quiet {
        message = note
      }
      return nil
    }
    let current = generation
    do {
      let phone = try await identity()
      try checkGeneration(current)
      try await checkSources(grant, store: store, generation: current)
      let id = try outbox.enqueue(operation, grant: grant, phone: phone)
      Task {
        await outbox.deliver(id, via: connection(), grant: grant, serverOnly: serverOnly(macID), viaLink: lane(macID), viaServer: post(macID))
        lookForReceipts()
      }
      return id
    } catch {
      let shown = generation == current && !quiet
      if shown {
        message = Self.sendFailure(error, mac: grant.macName, choice: choice)
      }
      noteFailure(error, during: "send", linked: lane(macID) != nil, shown: shown)
      return nil
    }
  }

  /// Gaps between the looks for a receipt after a send to iCloud: often while the Mac most likely answers, then less often, about two
  /// minutes in all.
  /// While pushes bring receipts: looks at 3, 8 and 15 seconds, in case one is late.
  static let trustedReceiptLookGaps: [Duration] = [.seconds(3), .seconds(5), .seconds(7)]
  static let receiptLookGaps: [Duration] = [.seconds(1), .seconds(1), .seconds(1), .seconds(2), .seconds(3), .seconds(5), .seconds(8),
                                            .seconds(30), .seconds(30), .seconds(30)]

  /// A request saved in iCloud gets its receipts from there. A push says when one is saved, but iOS may hold pushes back, so while one
  /// is still open the phone also looks, each look one read of every open receipt. A later send starts the looks over.
  func lookForReceipts(gaps: [Duration]? = nil) {
    guard outbox.visibleEntries.contains(where: { $0.delivery == .cloudSubmitted && !$0.isFinal }) else { return }
    let gaps = gaps ?? (pushesTrusted ? Self.trustedReceiptLookGaps : Self.receiptLookGaps)
    receiptLooks?.cancel()
    let current = generation
    receiptLooks = Task { [weak self] in
      for gap in gaps {
        do { try await Task.sleep(for: gap) } catch { return }
        guard let self, generation == current, outbox.visibleEntries.contains(where: { $0.delivery == .cloudSubmitted && !$0.isFinal }) else { return }
        let before = receiptRevisions
        await outbox.refresh(via: connection())
        // A look found a receipt before any push said so: pushes aren't arriving, so looks are many again.
        if !receiptRevisions.subtracting(before).isEmpty {
          pushesTrusted = false
        }
      }
    }
  }

  /// Why a request couldn't go out, in a send's words: what only Settings or time fixes says so; anything else says the Mac didn't
  /// get it, never a refresh's or a pairing's words for a record that didn't check out.
  private static func sendFailure(_ error: any Error, mac: String, choice: String?) -> String {
    if let cloud = error as? CloudKitConnectionError, [.notSignedIn, .signInNeeded, .storageFull, .temporarilyUnavailable].contains(cloud) {
      return safeMessage(cloud)
    }
    if let pairing = error as? PairingError, pairing != .invalidData {
      return safeMessage(pairing)
    }
    if error as? CloudKitConnectionError == .connectionFailed {
      return "\(mac) didn’t get \(choice.map { "“\($0)”" } ?? "your request"). It isn’t on the Wi-Fi link, and iCloud couldn’t be reached. "
        + (choice == nil ? tryAgain : choiceKept)
    }
    return notSent(mac, choice: choice)
  }

  /// The Mac's source checkpoint before a read or a request. A linked Mac answers under the checkpoint last verified and refuses a
  /// read or request about a source deleted since, so while it is linked, iCloud being slow, busy or out of reach holds nothing
  /// up, and a checkpoint fetched in the last minute stands.
  private func checkSources(_ grant: PairingGrant, store: AppStore, generation current: UUID, reusingRecent: Bool = false) async throws {
    // A task host's status sets its source, as a Mac's does in flow 2; nothing is asked of it before one came.
    if serverOnly(grant.macID) {
      guard paired.first(where: { $0.id == grant.macID })?.sources != nil else { throw PairingError.invalidData }
      return
    }
    let linked = lane(grant.macID) != nil
    do {
      try await synchronizeSources(grant: grant, store: store, generation: current, reusingRecent: reusingRecent || linked)
    } catch let error as CloudKitConnectionError where linked && paired.first(where: { $0.id == grant.macID })?.sources?.needsRebuild(at: Self.now) == false {
      noteFailure(error, during: "checkpoint", linked: true, shown: false)
    }
  }

  /// A request that couldn't go out, in the user's words: what didn't reach which Mac.
  nonisolated static func notSent(_ macName: String, choice: String?) -> String {
    choice.map { "\(macName) didn’t get “\($0)”. \(choiceKept)" } ?? "\(macName) didn’t get your request. \(tryAgain)"
  }

  nonisolated static let choiceKept = "Your choice is kept."
  nonisolated static let tryAgain = "Try sending it again."

  /// Takes back an answer its Mac hasn't picked up yet; false when it can't.
  func withdraw(_ id: UUID) async -> Bool {
    do {
      try await outbox.withdraw(id, via: connection())
      return true
    } catch {
      return false
    }
  }

  /// Asks the Mac for its GitHub and GitLab sign-ins, sealed to a one-time key only this phone holds, and waits up to two
  /// minutes for them; a push usually brings the answer sooner.
  func useSignIn(from macID: UUID, provider: HostingAccount.Provider, store: AppStore) async {
    _ = await requestSignIn(from: macID, provider: provider.rawValue, store: store)
  }

  /// Asks the Mac for its Jira accounts the same way, in place of the ones it handed over before.
  func useJiraSignIn(from macID: UUID, store: AppStore) async {
    _ = await requestSignIn(from: macID, provider: "JIRA", store: store)
  }

  /// A Retry after a refused sign-in may ask its Mac again at once.
  func retrySignIns() {
    renewals.forgetFailures()
  }

  /// Deletes the GitHub, GitLab and Jira sign-ins `macID` handed over, and those still on their way, once this iPhone forgets that Mac
  /// or the Mac removes this iPhone: a Mac that lets a lost iPhone go takes back what it shared with it.
  private func forgetSignIns(from macID: UUID) {
    hosting.accounts.filter { $0.macID == macID }.forEach { reads.removeLists(account: $0.id) }
    hosting.remove(from: macID)
    dropSignIns { $0.grant.macID == macID }
  }

  /// Forgets the hand-overs `matching` picks, with their providers' notes: nothing sealed for them can be opened any more.
  private func dropSignIns(_ matching: (_ asked: (key: P256.KeyAgreement.PrivateKey, provider: String, grant: PairingGrant)) -> Bool) {
    for (id, asked) in signInKeys where matching(asked) {
      signInNotes[asked.provider] = nil
      signInKeys[id] = nil
    }
  }

  /// Returns whether a sign-in arrived and was saved. Only `provider`'s sign-in leaves the Mac: GITHUB, GITLAB or JIRA.
  private func requestSignIn(from macID: UUID, provider: String, store: AppStore) async -> Bool {
    let key = P256.KeyAgreement.PrivateKey()
    let operation = RemoteOperation.shareSignIn(publicKey: key.publicKey.derRepresentation.base64EncodedString(), provider: provider)
    guard let grant = activeGrant(macID), let id = await send(operation, macID: macID, store: store, quiet: true),
          activeGrant(macID)?.grantID == grant.grantID
    else {
      signInNotes[provider] = String(localized: "The request couldn't be sent. Check that this iPhone is still paired with the Mac.")
      return false
    }
    signInKeys[id] = (key, provider, grant)
    signInNotes[provider] = String(localized: "Asking your Mac…")
    // A linked Mac's answer comes over the link at once, so the outbox is checked twice a second; iCloud is asked only every 10 s,
    // as each look there is a request.
    for tick in 1 ... 240 where signInKeys[id] != nil {
      do { try await Task.sleep(for: .milliseconds(500)) } catch { break }
      if tick.isMultiple(of: 20) {
        _ = await refresh(store: store, receiveOnly: true)
      } else {
        await adoptSignIns()
      }
    }
    if signInKeys.removeValue(forKey: id) != nil {
      signInNotes[provider] = String(localized: "Your Mac didn't answer. Check that Shifting is open on it, then try again.")
    }
    return signInOutcomes.removeValue(forKey: id) ?? false
  }

  private func adoptSignIns() async {
    for (id, asked) in signInKeys {
      let macID = asked.grant.macID
      let canSave = { self.activeGrant(macID)?.grantID == asked.grant.grantID }
      guard signInKeys[id] != nil, canSave(), let entry = outbox.visibleEntries.first(where: { $0.id == id }), let receipt = entry.receipt, receipt.status.isTerminal else { continue }
      signInKeys[id] = nil
      if asked.provider == "JIRA" {
        guard receipt.status == .completed, let sealed = receipt.result?.sealed,
              let signIns = try? JiraSignIn.open(sealed, key: asked.key, requestID: entry.request.requestID)
        else {
          signInNotes[asked.provider] = receipt.message
          continue
        }
        do {
          try hosting.setJira(signIns, from: macID)
          signInOutcomes[id] = true
          signInNotes[asked.provider] = String(localized: "Signed in to Jira as \(Set(signIns.map(\.name)).sorted().formatted()).")
        } catch {
          signInNotes[asked.provider] = error.localizedDescription
        }
        continue
      }
      guard receipt.status == .completed, let sealed = receipt.result?.sealed,
            let signIns = try? SignIn.open(sealed, key: asked.key, requestID: entry.request.requestID)
      else {
        signInNotes[asked.provider] = receipt.message
        continue
      }
      var added: [String] = [], failed: [String] = []
      // Only the host the user chose is kept, whatever else arrives.
      for signIn in signIns where signIn.provider == asked.provider && canSave() {
        do {
          guard let provider = HostingAccount.Provider(rawValue: signIn.provider) else { throw HostingAccountError.invalidServer }
          let account = try await hosting.add(provider: provider, serverHost: signIn.serverHost, token: signIn.token, from: macID, canSave: canSave)
          added.append("\(account.login) on \(account.serverHost)")
        } catch {
          failed.append(signIn.serverHost)
        }
      }
      guard canSave() else { continue }
      signInOutcomes[id] = !added.isEmpty
      signInNotes[asked.provider] = [added.isEmpty ? nil : String(localized: "Signed in as \(added.formatted())."),
                                     failed.isEmpty ? nil : String(localized: "This iPhone couldn't reach \(failed.formatted()).")]
        .compactMap(\.self).joined(separator: " ")
    }
  }

  func retryRequest(_ id: UUID, store: AppStore) async {
    guard let entry = outbox.visibleEntries.first(where: { $0.id == id }), let grant = activeGrant(entry.request.destinationMacID) else { return }
    do {
      try await checkSources(grant, store: store, generation: generation)
      await outbox.deliver(id, via: connection(), grant: grant, serverOnly: serverOnly(entry.request.destinationMacID), viaLink: lane(entry.request.destinationMacID),
                           viaServer: post(entry.request.destinationMacID))
    } catch {
      message = Self.sendFailure(error, mac: grant.macName, choice: nil)
      noteFailure(error, during: "retry", linked: lane(grant.macID) != nil, shown: true)
    }
  }

  /// The Mac's grant for a claim this iPhone sent, taken once the Mac has approved it; false while iCloud has none.
  @discardableResult
  private func adoptGrant(_ entry: PendingPairing, phone: DevicePublicIdentity, scope: String, cloud: any CompanionCloud, generation current: UUID,
                          store: AppStore) async throws -> Bool
  {
    let claim = try PairingClaimPayload.decode(entry.claim.payload)
    guard claim.accountScope == scope, claim.phoneID == phone.id, claim.phonePublicKey == phone.publicKey else { throw PairingError.wrongDevice }
    let document = try await cloud.document(for: CloudDocument.key(.pairingGrant, id: entry.id), macID: entry.macID, accountScope: scope)
    try checkGeneration(current)
    guard let document else { return false }
    let mac = try DevicePublicIdentity(id: entry.macID, publicKey: entry.macPublicKey)
    let grant = try verifiedGrant(document, mac: mac, phone: phone, scope: scope, grantID: entry.id)
    try grant.checkAcknowledgement(claim: claim)
    paired.removeAll { $0.id == mac.id }
    paired.append(PairedMac(grant: grant))
    pending.removeAll { $0.id == entry.id }
    if grant.status == .revoked {
      removeSnapshot(mac.id)
      forgetSignIns(from: mac.id)
      showMacs(store: store)
      message = grant.macName + Self.removedPhone
    }
    persist()
    return true
  }

  /// The Mac's grant, read every `every` until it comes or the claim expires. The Mac sends it as soon as its user approves, but
  /// this iPhone gets no push for a Mac it isn't paired with yet. A read that fails is tried again at the next look.
  private func awaitGrant(_ entry: PendingPairing, phone: DevicePublicIdentity, scope: String, cloud: any CompanionCloud, generation current: UUID,
                          store: AppStore, every: Duration) async throws
  {
    while clock() < entry.expiresAt {
      do {
        if try await adoptGrant(entry, phone: phone, scope: scope, cloud: cloud, generation: current, store: store) {
          return
        }
      } catch {
        try checkGeneration(current)
      }
      try await Task.sleep(for: every)
    }
    message = Self.safeMessage(PairingError.expired)
  }

  private func submit(_ entry: PendingPairing, scope: String, generation current: UUID) async {
    do {
      let document = try CloudDocument(key: CloudDocument.key(.pairingClaim, id: entry.id), kind: .pairingClaim,
                                       macID: entry.macID, expiresAt: entry.expiresAt, payload: entry.claim.encoded())
      try await connection().putDocument(document, accountScope: scope)
      try checkGeneration(current)
      if let index = pending.firstIndex(where: { $0.id == entry.id }) {
        pending[index].submitted = true
      }
      message = "Request delivered to iCloud. Approve this iPhone in Shifting on your Mac."
      persist()
    } catch {
      if generation == current {
        message = Self.safeMessage(error)
      }
    }
  }

  /// Notes the protocol a Mac's presence mark names and whether this iPhone can read it; no mark changes neither.
  private func adopt(_ check: PresenceCheck, from entry: PairedMac) -> PresenceCheck {
    if let mark = check.mark {
      versionNotes[entry.id] = Self.versionNote(mark.protocolVersion, macName: entry.grant.macName)
      macProtocols[entry.id] = mark.protocolVersion
    }
    return check
  }

  /// What a refresh reads from a Mac: its grant to this iPhone, its source checkpoint, its snapshot and the server it names.
  private static func documentKeys(_ entry: PairedMac) -> [String] {
    [CloudDocument.key(.pairingGrant, id: entry.grant.grantID), CloudDocument.key(.sourceCheckpoint, id: entry.id), CloudDocument.key(.macSnapshot, id: entry.id),
     CloudDocument.key(.remoteServer, id: entry.id)]
  }

  /// Verifies a Mac's `documents`, as `documentKeys` names them, in order: the grant, the source checkpoint, then the snapshot.
  private func refresh(_ entry: PairedMac, documents: [String: CloudDocument], phone: DevicePublicIdentity, scope: String, generation current: UUID,
                       store: AppStore) async throws
  {
    try checkGeneration(current)
    let mac = try DevicePublicIdentity(id: entry.id, publicKey: entry.grant.macPublicKey)
    guard let document = documents[CloudDocument.key(.pairingGrant, id: entry.grant.grantID)] else {
      if let index = paired.firstIndex(where: { $0.id == entry.id }), paired[index].unconfirmedSince == nil {
        paired[index].unconfirmedSince = .now
      }
      removeSnapshot(entry.id)
      throw PairingError.expired
    }
    let grant = try verifiedGrant(document, mac: mac, phone: phone, scope: scope, grantID: entry.grant.grantID)
    if let index = paired.firstIndex(where: { $0.id == entry.id }) {
      paired[index].unconfirmedSince = nil
    }
    guard grant.revision >= entry.grant.revision, entry.grant.status != .revoked || grant.status == .revoked else { throw PairingError.invalidData }
    guard let grantIndex = paired.firstIndex(where: { $0.id == entry.id }) else { return }
    paired[grantIndex].grant = grant
    if grant.status == .revoked {
      removeSnapshot(entry.id)
      forgetSignIns(from: entry.id)
      throw PairingError.revoked
    }
    let address = documents[CloudDocument.key(.remoteServer, id: entry.id)].flatMap { Self.serverAddress($0, mac: mac) }
    if serverAddresses[entry.id] != address {
      serverAddresses[entry.id] = address
      saveServers()
      server.follow(serverAddresses, grants: paired.map(\.grant))
    }
    // Another phone's choice reaches this one through the Mac it told; one this phone made later goes back to that Mac.
    adoptFlow(address?.flow)
    if address != nil, (address?.flow?.chosenAt ?? 0) < (flow?.chosenAt ?? 0) {
      Task { await tellMacs(store: store) }
    }
    // In flow 2 a Mac's status and sources come by the server, as a Cloud host's do; iCloud keeps only its grant and server note.
    guard !usesServer else { return }
    try await synchronizeSources(grant: grant, store: store, generation: current, prefetched: documents)
    guard paired.first(where: { $0.id == entry.id })?.sourceFromStatus != true else { return }
    guard let snapshotDocument = documents[CloudDocument.key(.macSnapshot, id: entry.id)] else {
      removeSnapshot(entry.id)
      return
    }
    guard snapshotDocument.kind == .macSnapshot, snapshotDocument.macID == mac.id, snapshotDocument.expiresAt > .now else { throw PairingError.invalidData }
    try adoptSnapshot(SignedPayload.decode(snapshotDocument.payload), from: entry.id, mac: mac, scope: scope, store: store,
                      expiresAt: snapshotDocument.expiresAt)
  }

  /// The server a Mac names, only from its own key and before the note expires.
  private static func serverAddress(_ document: CloudDocument, mac: DevicePublicIdentity) -> ServerAddress? {
    guard document.kind == .remoteServer, document.macID == mac.id, document.expiresAt > .now, let signed = try? SignedPayload.decode(document.payload),
          let address = try? ServerAddress.open(signed, macPublicKey: mac.publicKey), address.macID == mac.id, address.expiresAt > now
    else { return nil }
    return address
  }

  /// A Mac's signed snapshot, from iCloud (whose record carries its expiry) or pushed over the link: from this Mac's key for this
  /// account and source, and never older than the last one taken. A task host has no checkpoint in iCloud, so its own status names
  /// its source; a new source drops what this phone kept under the old one, since the host can't say what was deleted.
  private func adoptSnapshot(_ signed: SignedPayload, from macID: UUID, mac: DevicePublicIdentity, scope: String, store: AppStore,
                             expiresAt: Date? = nil) throws
  {
    let snapshot = try signed.verifiedSnapshot(mac: mac, accountScope: scope, now: Self.now)
    guard let entry = paired.first(where: { $0.id == macID }), serverOnly(macID) || snapshot.source == entry.sources?.source,
          expiresAt.map({ $0 == Date(milliseconds: snapshot.expiresAt) }) != false else { throw PairingError.invalidData }
    let digest = Data(SHA256.hash(data: signed.payload))
    if let previous = entry.lastPublishedAt {
      guard snapshot.publishedAt > previous || snapshot.publishedAt == previous && entry.lastDigest == digest else { throw PairingError.invalidData }
    }
    guard let index = paired.firstIndex(where: { $0.id == macID }) else { return }
    if serverOnly(macID) {
      if let held = entry.sources?.source, held != snapshot.source {
        guard held.epoch != snapshot.source.epoch || held.revision < snapshot.source.revision else { throw PairingError.invalidData }
        snapshots.removeValue(forKey: macID)
        cache.remove(documentID: macID, scope: scope)
        store.rebuildDisplayCache(macID: macID)
      }
      paired[index].sources = SourceProgress(source: snapshot.source, publishedAt: snapshot.publishedAt, digest: digest, verifiedAt: Self.now)
      paired[index].sourceFromStatus = true
      reads.adoptSource(snapshot.source, macID: macID)
      store.confirmSource(snapshot.source, macID: macID)
    }
    paired[index].lastPublishedAt = snapshot.publishedAt
    paired[index].lastDigest = digest
    snapshots[macID] = snapshot
    persist()
    try cache.save(signed.encoded(), documentID: macID, scope: scope)
  }

  /// A snapshot a linked Mac pushed, such as a decision it just raised: shown at once, without waiting for iCloud or a poll.
  func adoptLinkSnapshot(_ signed: SignedPayload, from macID: UUID, store: AppStore) {
    guard isEnabled, !store.isPreview, accountVerified, let grant = activeGrant(macID), versionNotes[macID] == nil,
          let mac = try? DevicePublicIdentity(id: macID, publicKey: grant.macPublicKey),
          (try? adoptSnapshot(signed, from: macID, mac: mac, scope: grant.accountScope, store: store)) != nil else { return }
    showMacs(store: store)
  }

  /// `reusingRecent` lets a read, or a request a linked Mac takes, rely on a checkpoint fetched in the last minute: each refresh and
  /// every other request still fetches it, so a deletion shows on the phone within about a minute while those skip a round trip.
  private func synchronizeSources(grant: PairingGrant, store: AppStore, generation current: UUID, reusingRecent: Bool = false,
                                  prefetched: [String: CloudDocument]? = nil) async throws
  {
    guard let entry = paired.first(where: { $0.id == grant.macID }), entry.grant.grantID == grant.grantID else { throw PairingError.revoked }
    if reusingRecent, let checked = sourcesCheckedAt[grant.grantID], clock().timeIntervalSince(checked) < 60, entry.sources?.needsRebuild(at: Self.now) == false {
      return
    }
    if entry.sources?.needsRebuild(at: Self.now) != false {
      reads.clear(macID: grant.macID)
      snapshots.removeValue(forKey: grant.macID)
      cache.remove(documentID: grant.macID, scope: grant.accountScope)
      store.rebuildDisplayCache(macID: grant.macID)
    }
    let fromStatus = entry.sourceFromStatus == true
    let update = try await SourceUpdate.fetch(grant: grant, previous: fromStatus ? nil : entry.sources, via: connection(), now: Self.now, prefetched: prefetched)
    try checkGeneration(current)
    // Back from flow 2: the server's status stays until the Mac writes to iCloud again, as it does once it hears. Then the phone starts
    // over from iCloud, which lacks what was deleted in between.
    if fromStatus, let held = entry.sources, update.progress.publishedAt < held.publishedAt {
      return
    }
    // The same pairing, still active; a rename or a lease renewal may have re-issued its grant at a higher revision meanwhile.
    guard let index = paired.firstIndex(where: { $0.id == grant.macID }), paired[index].grant.grantID == grant.grantID,
          paired[index].grant.status == .active else { throw PairingError.revoked }
    // A concurrently completed newer checkpoint wins; this read may never roll the source back.
    if let latest = paired[index].sources, latest != entry.sources {
      guard latest.source == update.progress.source, latest.publishedAt <= update.progress.publishedAt,
            latest.publishedAt != update.progress.publishedAt || latest.digest == update.progress.digest else { throw PairingError.invalidData }
    }
    if update.rebuild {
      snapshots.removeValue(forKey: grant.macID)
      store.rebuildDisplayCache(macID: grant.macID)
    } else if !update.deletions.isEmpty {
      snapshots[grant.macID] = try snapshots[grant.macID]?.removing(update.deletions)
      for marker in update.deletions {
        store.removeDeletedSource(marker)
        // Saved with the new checkpoint below.
        if marker.kind == .workspace {
          kept[grant.macID]?.workspaces.removeAll { $0.id == marker.sourceID }
        }
      }
    }
    if update.rebuild || paired[index].sources?.source != update.progress.source {
      cache.remove(documentID: grant.macID, scope: grant.accountScope)
    }
    reads.adoptSource(update.progress.source, macID: grant.macID)
    store.confirmSource(update.progress.source, macID: grant.macID)
    // Every read re-verifies the checkpoint. Saving each one would redraw every view that reads `paired`; the verification time
    // only has to stay inside the retention window, so an otherwise unchanged checkpoint is saved at most hourly.
    let saved = paired[index].sources
    if saved?.source != update.progress.source || saved?.publishedAt != update.progress.publishedAt || saved?.digest != update.progress.digest
      || update.progress.verifiedAt - (saved?.verifiedAt ?? 0) >= 3_600_000 || fromStatus
    {
      paired[index].sources = update.progress
      paired[index].sourceFromStatus = nil
      persist()
    }
    sourcesCheckedAt[grant.grantID] = clock()
  }

  private func verifiedGrant(_ document: CloudDocument, mac: DevicePublicIdentity, phone: DevicePublicIdentity,
                             scope: String, grantID: UUID) throws -> PairingGrant
  {
    guard document.kind == .pairingGrant, document.macID == mac.id, document.expiresAt > .now else { throw PairingError.expired }
    let value = try SignedPayload.decode(document.payload).verifiedGrant(mac: mac, phone: phone, accountScope: scope, now: Self.now)
    guard document.expiresAt == Date(milliseconds: value.expiresAt) else { throw PairingError.invalidData }
    guard value.grantID == grantID else { throw PairingError.wrongDevice }
    return value
  }

  /// Settings › Notifications: saves which kinds alert, then saves the subscription again so only those fire.
  /// A failure leaves the next launch to correct it, since the subscription is checked against these kinds.
  func setAlertKinds(_ kinds: Set<PhoneAlerts.Kind>) async {
    PhoneAlerts.setEnabledKinds(kinds)
    server.tellAlertKinds()
    guard let savedScope, let cloud = connection() as? CloudKitConnection else { return }
    try? await cloud.refreshAlertSubscription(accountScope: savedScope)
  }

  private func connection() -> any CompanionCloud {
    if let cloud {
      return cloud
    }
    let value = makeCloud()
    cloud = value
    return value
  }

  private func adopt(scope: String, store: AppStore) {
    if let savedScope, savedScope != scope {
      pending = []
      paired = []
      flow = nil
      toldFlow = [:]
      defaults.removeObject(forKey: "accountFlow")
      (flowAsked, fellBack, availableClosed) = (false, false, false)
      for key in ["flowAsked", "flowFellBack", "serverAvailableClosed"] {
        defaults.removeObject(forKey: key)
      }
      snapshots = [:]
      dropSignIns { _ in true }
      hostedCursors.removeAll()
      hostedPatches.removeAll()
      pairingMacs = []
      cache.removeAll()
      cacheRestored = false
      navigationID = UUID()
      store.clearConnectedData(clearHistory: true)
    }
    savedScope = scope
    store.retainSources(Dictionary(uniqueKeysWithValues: paired.compactMap { entry in entry.sources.map { (entry.id, $0.source) } }))
    reads.activate(accountScope: scope, hostScopes: hostScopes)
    outbox.activate(accountScope: scope, hostScopes: hostScopes)
    accountVerified = true
    persist()
  }

  private func checkGeneration(_ current: UUID) throws {
    try Task.checkCancellation()
    guard generation == current else { throw CloudKitConnectionError.accountChanged }
  }

  private func expireSnapshots() {
    for (id, snapshot) in snapshots where snapshot.expiresAt <= Self.now {
      removeSnapshot(id)
    }
  }

  private func removeSnapshot(_ macID: UUID) {
    reads.clear(macID: macID)
    let prefix = "\(macID.uuidString)/"
    hostedPatches = hostedPatches.filter { !$0.key.hasPrefix(prefix) }
    hostedCursors = hostedCursors.filter { !$0.key.hasPrefix(prefix) }
    if snapshots.removeValue(forKey: macID) != nil {
      navigationID = UUID()
    }
    if let scope = paired.first(where: { $0.id == macID })?.grant.accountScope ?? savedScope {
      cache.remove(documentID: macID, scope: scope)
    }
  }

  /// At launch, the Macs this phone last verified under the saved account, so the first screen shows them while iCloud is
  /// asked again; the first refresh checks the account and clears them if it changed.
  func showSaved(store: AppStore, phone: DevicePublicIdentity?) {
    guard isEnabled, !store.isPreview, let savedScope, let phone else { return }
    // Saved reads check against the sources restored here; the first refresh keeps them for the same account, else clears all.
    reads.activate(accountScope: savedScope, hostScopes: hostScopes)
    savedPhoneID = phone.id
    restoreCache(scope: savedScope, phone: phone)
    showMacs(store: store)
  }

  /// Shows the Macs' latest status, then each one's repositories and Circles from the catalog already here: it may have come before
  /// its Mac, its lists left with the Mac, or its load ended before it reached them. Nothing is read for it.
  private func showMacs(store: AppStore) {
    let statuses = Array(snapshots.values)
    store.replaceConnectedSnapshots(statuses)
    // Only this app may take an alert iOS already shows off the phone, so every status it shows also clears what that status settles.
    Task { await PhoneAlerts.clearHandled(statuses: statuses) }
    for mac in store.macs {
      showSavedRead(.catalog, macID: mac.id, store: store)
    }
  }

  /// A read's saved answer, or the one already in memory, shown when a screen first asks for it instead of after iCloud and the Mac
  /// answer: it authorizes nothing and never replaces a newer one; the Mac's own grant must still be active, and a new source
  /// generation still clears it.
  func showSavedRead(_ query: ReadQuery, macID: UUID, store: AppStore) {
    guard isEnabled, !store.isPreview, let savedPhoneID, versionNotes[macID] == nil,
          let grant = paired.first(where: { $0.id == macID })?.grant, grant.status == .active, holds(grant),
          grant.expiresAt > Self.now else { return }
    if let workspaceID = HostedPullRequests.workspaceID(query) {
      // Of the host's reads only a repository's first page is saved, under the sign-in that read it.
      guard case let .ready(_, _, account) = hostedBinding(workspaceID, macID: macID), reads.showSavedList(query, grant: grant, account: account.id) else { return }
      store.apply(reads.state(query, macID: macID), query: query, macID: macID)
      return
    }
    let state = reads.showSaved(query, grant: grant, phoneID: savedPhoneID) ? reads.state(query, macID: macID) : heldRead(query, grant: grant)
    if let state {
      if query == .catalog {
        keep(state, macID: macID)
      }
      store.fill(state, query: query, macID: macID)
    }
  }

  /// A Mac's answer already in memory, only under the pairing that read it; its source is the Mac's latest, or it would be cleared.
  private func heldRead(_ query: ReadQuery, grant: PairingGrant) -> ReadViewState? {
    let state = reads.state(query, macID: grant.macID)
    guard state.data != nil, let source = state.sourceGrant, source.grantID == grant.grantID, source.phoneID == grant.phoneID,
          source.macPublicKey == grant.macPublicKey, source.phonePublicKey == grant.phonePublicKey else { return nil }
    return state
  }

  /// Signing out of a host also ends the pull request pages saved under that sign-in.
  func signOut(_ account: HostingAccount) {
    hosting.remove(account)
    reads.removeLists(account: account.id)
  }

  private func restoreCache(scope: String, phone: DevicePublicIdentity) {
    guard !cacheRestored else { return }
    cacheRestored = true
    for entry in paired {
      let scope = entry.grant.isHost ? entry.grant.accountScope : scope
      do {
        let mac = try DevicePublicIdentity(id: entry.id, publicKey: entry.grant.macPublicKey)
        try entry.grant.checkReceipt(mac: mac, phone: phone, accountScope: scope, now: Self.now)
        guard entry.grant.status == .active, let sources = entry.sources, !sources.needsRebuild(at: Self.now), let data = cache.load(documentID: entry.id, scope: scope) else { continue }
        let signed = try SignedPayload.decode(data)
        let snapshot = try signed.verifiedSnapshot(mac: mac, accountScope: scope, now: Self.now)
        guard snapshot.source == sources.source, snapshot.publishedAt == entry.lastPublishedAt, Data(SHA256.hash(data: signed.payload)) == entry.lastDigest else { throw PairingError.invalidData }
        reads.adoptSource(sources.source, macID: entry.id)
        snapshots[entry.id] = snapshot
      } catch { cache.remove(documentID: entry.id, scope: scope) }
    }
  }

  private struct SavedPairings: Codable {
    let scope: String?
    let pending: [PendingPairing]
    let paired: [PairedMac]
    var isValid: Bool {
      guard let scope, scope.count == 64, scope.allSatisfy({ "0123456789abcdef".contains($0) }),
            pending.count <= 8, paired.count <= 32,
            Set(pending.map(\.id)).count == pending.count, Set(paired.map(\.id)).count == paired.count else { return false }
      return pending.allSatisfy { entry in
        guard let value = try? PairingClaimPayload.decode(entry.claim.payload), value.accountScope == scope,
              value.macID == entry.macID, (try? DevicePublicIdentity(id: entry.macID, publicKey: entry.macPublicKey)) != nil else { return false }
        return entry.macName.utf8.count <= 120
      } && paired.allSatisfy { ($0.sources?.isValid ?? true) && ($0.grant.accountScope == scope || $0.grant.isHost) && ($0.lastPublishedAt == nil && $0.lastDigest == nil || $0.lastPublishedAt != nil && $0.lastDigest?.count == 32) }
    }
  }

  /// A restored backup brings back saved pairings but not this device's Keychain key, so no Mac would accept them.
  private func dropPairings(notBoundTo phone: DevicePublicIdentity) {
    let keptPending = pending.filter { entry in
      (try? PairingClaimPayload.decode(entry.claim.payload)).map { $0.phoneID == phone.id && $0.phonePublicKey == phone.publicKey } ?? false
    }
    let keptPaired = paired.filter { $0.grant.phoneID == phone.id && $0.grant.phonePublicKey == phone.publicKey }
    guard keptPending.count != pending.count || keptPaired.count != paired.count else { return }
    for entry in paired where !keptPaired.contains(where: { $0.id == entry.id }) {
      removeSnapshot(entry.id)
    }
    pending = keptPending
    paired = keptPaired
    persist()
  }

  private func persist() {
    if let data = try? JSONEncoder().encode(SavedPairings(scope: savedScope, pending: pending, paired: paired)), data.count <= 128 * 1024 {
      defaults.set(data, forKey: "companionPairings")
    }
    saveKept()
    saveServers()
    // The notification service opens pushed alerts and checks a Mac's status with these keys; with none, its notifications stay as
    // the push sent them.
    let active = paired.filter { $0.grant.status == .active }
    if isEnabled, let scope = savedScope, !active.isEmpty {
      try? AlertKeys(accountScope: scope, phoneID: active[0].grant.phoneID, macs: active.map { AlertKeys.Mac(id: $0.id, publicKey: $0.grant.macPublicKey) }).save()
    } else if isEnabled {
      AlertKeys.remove()
    }
  }

  private static var now: Int64 {
    Int64(Date.now.timeIntervalSince1970 * 1000)
  }

  static func versionNote(_ version: Int, macName: String) -> String? {
    if version > CompanionProtocol.version {
      return "Update Shifting on this iPhone to keep using \(macName)."
    }
    if version < CompanionProtocol.version {
      return macName + olderMac
    }
    return nil
  }

  /// How a note about a Mac that removed this iPhone ends, after its name, which titles its notice.
  nonisolated static let removedPhone = " removed this iPhone. Create a pairing code on it to pair again."

  /// How a note about a Mac too old for this iPhone ends; its notice is titled "Update Shifting on" that Mac.
  nonisolated static let olderMac = " runs an older version that can’t read requests from this iPhone."

  /// A refresh nobody asked for shows a passing problem, such as iCloud being out of reach, busy or asking to wait, or a record
  /// iCloud hasn't caught up on, only once refreshes have failed a few times in a row; what only the user can fix shows at once.
  private func lasting(_ error: any Error) -> Bool {
    let passing: [CloudKitConnectionError] = [.connectionFailed, .temporarilyUnavailable, .busy, .uncertainOutcome, .invalidCloudData]
    let transient = (error as? CloudKitConnectionError).map { passing.contains($0) } ?? (error as? PairingError).map { $0 == .invalidData } ?? true
    return !transient || failedInARow >= 2
  }

  /// iCloud asked this iPhone to wait: for how long, since every request fails at once until then.
  nonisolated static func waitMessage(_ seconds: Double) -> String {
    let minutes = max(1, Int((seconds / 60).rounded(.up)))
    return "iCloud asked Shifting to wait, after too many requests. It tries again on its own in about \(minutes) min."
  }

  private static func safeMessage(_ error: any Error) -> String {
    if let error = error as? PairingError {
      return error.localizedDescription
    }
    if let error = error as? CloudKitConnectionError {
      return error.localizedDescription
    }
    return "The connection could not be refreshed. Try again when your Mac and iCloud are available."
  }
}

/// The last 100 sync failures, kept in Caches for a developer to copy off the phone, since a phone's own log needs root to collect:
/// when, during what, the error's kind and iCloud's own code, whether the Mac was on the Wi-Fi link and whether a notice showed.
/// Never IDs, names, scopes or record keys.
struct SyncFailures {
  static let defaultFile = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?.appending(path: "sync-failures.log")
  let file: URL?

  func note(_ error: any Error, during: String, linked: Bool, shown: Bool, now: Date = .now) {
    guard let file else { return }
    // Only this app's own errors print their case; anything else, its domain and code, since its description may hold names.
    let kind = error is CloudKitConnectionError || error is PairingError || error is OutboxError ? "\(error)" : "\((error as NSError).domain) \((error as NSError).code)"
    let code = error is CloudKitConnectionError ? CloudKitConnection.lastFailureCode.map { "\($0)" } ?? "-" : "-"
    let line = "\(now.ISO8601Format()) \(during) \(kind) cloudkit=\(code) linked=\(linked) shown=\(shown)"
    let kept = ((try? String(contentsOf: file, encoding: .utf8)) ?? "").split(separator: "\n").suffix(99).map(String.init)
    try? (kept + [line]).joined(separator: "\n").appending("\n").write(to: file, atomically: true, encoding: .utf8)
  }
}

extension HostingWriteAction {
  /// The same action as a computer makes it.
  var change: PullRequestChange {
    switch self {
    case let .review(.comment, body): .review(event: "COMMENT", body: body)
    case let .review(.approve, body): .review(event: "APPROVE", body: body)
    case let .review(.requestChanges, body): .review(event: "REQUEST_CHANGES", body: body)
    case .merge: .merge
    case .close: .close
    case .deleteBranch: .deleteBranch
    case let .rerun(job): .rerun(job: job)
    case let .updateBranch(rebase): .updateBranch(rebase: rebase)
    case let .resolve(thread, resolved): .resolve(thread: thread, resolved: resolved)
    }
  }

  /// What the computer's receipt says came of it; a merge says whether it merged, queued or waits for auto-merge.
  func result(_ word: String) -> HostingWriteResult {
    switch self {
    case let .review(review, _): .reviewed(review)
    case .merge: word == "mergeQueued" ? .mergeQueued : word == "autoMergeEnabled" ? .autoMergeEnabled : .merged
    case .close: .closed
    case .deleteBranch: .branchDeleted
    case .rerun: .rerun
    case .updateBranch: .branchUpdated
    case let .resolve(_, resolved): .resolved(resolved)
    }
  }
}
