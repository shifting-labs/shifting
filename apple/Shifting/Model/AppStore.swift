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

@MainActor
@Observable
final class AppStore {
  private(set) var isPreview = false
  var selectedMacID: UUID?
  /// The alert a tapped notification names; the shell opens it and clears it.
  var openAlert: String?
  private(set) var macs: [CompanionMac] = []
  private(set) var tasks: [TaskSummary] = []
  private(set) var workItems: [WorkItemSummary] = []
  private(set) var pullRequests: [PullRequestSummary] = []
  private(set) var circles: [CircleSummary] = []
  /// Each Mac's current decisions and results, from its latest snapshot.
  private(set) var attentionNow: [UUID: [SnapshotProjection.Attention]] = [:]
  /// Results this phone dismissed; the Mac keeps them.
  private(set) var dismissedResults: Set<String> = []

  func dismissResult(_ key: String) {
    dismissedResults.insert(key)
    if !isPreview {
      defaults.set(Array(dismissedResults), forKey: "dismissedResults")
    }
  }

  func undismissResult(_ key: String) {
    dismissedResults.remove(key)
    if !isPreview {
      defaults.set(Array(dismissedResults), forKey: "dismissedResults")
    }
  }

  /// Answers this phone sent that failed and the user cleared from Home, by request: their cards read as unanswered again.
  private(set) var clearedAnswers: Set<UUID> = []
  /// The same ones as saved, the last cleared at the end, so the limit drops the ones cleared longest ago.
  @ObservationIgnored private var clearedInOrder: [UUID] = [] {
    didSet { clearedAnswers = Set(clearedInOrder) }
  }

  static let maximumClearedAnswers = 500

  /// Clearing one again makes it the last.
  func clearAnswer(_ id: UUID) {
    clearedInOrder = Array((clearedInOrder.filter { $0 != id } + [id]).suffix(Self.maximumClearedAnswers))
    if !isPreview {
      defaults.set(clearedInOrder.map(\.uuidString), forKey: "clearedAnswers")
    }
  }

  /// Each Mac's model and Shifting version from its latest catalog.
  private(set) var macFacts: [UUID: ReadMacFacts] = [:]
  /// When each Mac made the catalog its lists here come from; nil once they are cleared.
  @ObservationIgnored private var catalogTimes: [UUID: Int64] = [:]
  private(set) var repositories: [WatchedRepository] = [] {
    didSet {
      let names = Set(repositories.filter { !$0.isOnGitHubCom }.map { $0.name.lowercased() })
      // Every avatar reads this; an unchanged set must not redraw them.
      if names != offGitHub {
        offGitHub = names
      }
    }
  }

  /// Watched repositories hosted anywhere but GitHub.com, by lowercased name; kept with `repositories` so rows don't scan them.
  private var offGitHub: Set<String> = []

  /// Whether a repository's owner and people have GitHub.com avatars; one this iPhone doesn't watch is taken to be on GitHub.com.
  func isOnGitHubCom(_ repository: String) -> Bool {
    !offGitHub.contains(repository.lowercased())
  }

  /// The user's login for a card, and a repository of that account, which tells an `Avatar` its host. A card takes its own
  /// repository's account on its own Mac; one in no watched repository takes that Mac's GitHub.com account, whose face the Mac shows,
  /// else its only account. Nil when none is known, or when it would be a guess between several.
  func viewer(macID: UUID, workspaceID: String?) -> (login: String, repository: String)? {
    guard !isPreview else { return ("alex", "") }
    let watched = repositories.filter { $0.macID == macID }
    var match = watched.first { $0.id == workspaceID }
    if match == nil {
      let accounts = Dictionary(watched.compactMap { repository in repository.accountID.map { ($0, repository) } }) { first, _ in first }.values
      let gitHubCom = accounts.filter(\.isOnGitHubCom)
      let choices = gitHubCom.isEmpty ? Array(accounts) : gitHubCom
      match = choices.count == 1 ? choices.first : nil
    }
    return match.flatMap { repository in repository.hostingLogin.map { ($0, repository.name) } }
  }

  /// This iPhone's GitHub and GitLab sign-ins, by `HostingAccount.id`. Pull requests are read only for repositories one of them
  /// covers; a host the user never signed in to here is simply not shown. Nil until the app sets it, as in tests.
  var phoneAccounts: Set<String>?

  /// Whether this iPhone reads the repository's pull requests: sample data always, otherwise with one of its own sign-ins.
  func canRead(_ repository: WatchedRepository) -> Bool {
    isPreview || phoneAccounts.map { accounts in repository.accountID.map(accounts.contains) ?? false } ?? true
  }

  private(set) var drafts: [UUID: String] = [:]
  private var recent = RecentHistory()
  private var sourceFences: [UUID: SourceRevision] = [:]
  private var recentCards: [PullRequestSummary] = []
  private var recentScope: String?
  @ObservationIgnored private let recentCache: RecentCardsCache
  @ObservationIgnored private var recentExpiryTask: Task<Void, Never>?
  private var previewRecent = RecentHistory()
  private var previewRecentDays = 30
  private var savedRecentDays: Int
  @ObservationIgnored private let defaults: UserDefaults

  private static var legacyAttentionFile: URL? {
    FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first?.appending(path: "CompanionAttention/inbox.json")
  }

  init(defaults: UserDefaults = .standard, recentFile: URL? = RecentCardsCache.defaultFile, legacyAttentionFile: URL? = AppStore.legacyAttentionFile) {
    // Older builds kept a second copy of snapshot titles here. Retire that cache even on an offline upgrade.
    if let legacyAttentionFile, (try? legacyAttentionFile.resourceValues(forKeys: [.isRegularFileKey]))?.isRegularFile == true {
      try? FileManager.default.removeItem(at: legacyAttentionFile)
    }
    self.defaults = defaults
    recentCache = RecentCardsCache(file: recentFile)
    dismissedResults = Set((defaults.stringArray(forKey: "dismissedResults") ?? []).suffix(500))
    clearedInOrder = Array((defaults.stringArray(forKey: "clearedAnswers") ?? []).compactMap(UUID.init).suffix(Self.maximumClearedAnswers))
    clearedAnswers = Set(clearedInOrder)
    let days = defaults.integer(forKey: "recentDays")
    savedRecentDays = Self.recentDayChoices.contains(days) ? days : 30
    if let data = defaults.data(forKey: "recentVisits") {
      if data.count <= 256_000, let history = try? JSONDecoder().decode(RecentHistory.self, from: data) {
        recent = history
        recent.prune(now: .now, days: savedRecentDays)
        persistRecent()
      } else {
        defaults.removeObject(forKey: "recentVisits")
      }
    }
  }

  /// How long Recent keeps a pull request, as Settings offers it; 30 days unless chosen.
  static let recentDayChoices = [7, 30, 90]

  var recentDays: Int {
    get { isPreview ? previewRecentDays : savedRecentDays }
    set {
      guard Self.recentDayChoices.contains(newValue) else { return }
      if isPreview {
        previewRecentDays = newValue
      } else {
        savedRecentDays = newValue
        defaults.set(newValue, forKey: "recentDays")
      }
      cleanupRecent()
    }
  }

  var visibleWorkItems: [WorkItemSummary] {
    workItems.filter { selectedMacID == nil || $0.macID == selectedMacID }
  }

  func workItems(in workspaceID: String) -> [WorkItemSummary] {
    visibleWorkItems.filter { isPreview || $0.workspaceID == workspaceID }
  }

  func macName(_ id: UUID) -> String {
    macs.first { $0.id == id }?.name ?? String(localized: "Unavailable Mac")
  }

  func filteredPullRequests(
    section: PRSection,
    circle: CircleFilter = .none,
    search: String = "",
    now: Date = .now,
    from requests: [PullRequestSummary]? = nil
  ) -> [PullRequestSummary] {
    let history = isPreview ? previewRecent : recent
    let selectedCircles = circles.filter {
      switch circle {
      case .none: false
      case .all: true
      case let .circle(id): $0.scopedID == id
      }
    }
    let query = search.trimmingCharacters(in: .whitespacesAndNewlines)
    let unread = Set(repositories.filter { !canRead($0) }.map(\.scopedID))
    let candidates = requests ?? pullRequests
    // Looked up once per pull request, not in every sort comparison.
    let visited: [String: Date] = section == .recent
      ? Dictionary(candidates.compactMap { pr in history.lastVisit(to: pr, now: now, days: recentDays).map { (pr.scopedID, $0) } }) { first, _ in first }
      : [:]
    let watched = Set(repositories.map(\.scopedID))
    return candidates.filter { pr in
      guard isPreview || pr.isRetained(at: now), !unread.contains("\(pr.macID.uuidString)/\(pr.workspaceID)"), selectedMacID == nil || pr.macID == selectedMacID, circle == .none || selectedCircles.contains(where: { $0.matches(pr) }),
            query.isEmpty || "\(pr.title) \(pr.repository) \(pr.author) #\(pr.number)"
              .localizedCaseInsensitiveContains(query) else { return false }
      switch section {
      case .recent: return visited[pr.scopedID] != nil
      case .reviewRequested: return pr.reviewRequested && pr.state == .open
      case .yours: return pr.isMine
      case .all: return pr.isWatched && watched.contains("\(pr.macID.uuidString)/\(pr.workspaceID)")
      }
    }.sorted {
      if section == .recent {
        return visited[$0.scopedID, default: .distantPast] > visited[$1.scopedID, default: .distantPast]
      }
      return $0.updatedAt > $1.updatedAt
    }
  }

  /// The head this iPhone last showed for a pull request; the review picker marks later commits New. Stays on this iPhone.
  func seenHead(_ pullRequest: PullRequestSummary) -> String? {
    guard !isPreview else { return nil }
    return (defaults.dictionary(forKey: "seenHeads") as? [String: String])?[pullRequest.scopedID]
  }

  func markSeen(_ pullRequest: PullRequestSummary, head: String) {
    guard !isPreview else { return }
    var heads = (defaults.dictionary(forKey: "seenHeads") as? [String: String]) ?? [:]
    // ponytail: a plain cap; the oldest-first order isn't kept, so a full map drops an arbitrary entry.
    if heads[pullRequest.scopedID] == nil, heads.count >= 500, let any = heads.keys.first {
      heads.removeValue(forKey: any)
    }
    heads[pullRequest.scopedID] = head
    defaults.set(heads, forKey: "seenHeads")
  }

  /// Records an open pull request in Recent, with what this iPhone did there.
  func visit(_ pullRequest: PullRequestSummary, action: RecentAction? = nil, now: Date = .now) {
    guard isPreview || pullRequest.isRetained(at: now), pullRequests.contains(where: { $0.scopedID == pullRequest.scopedID }) else { return }
    if isPreview {
      previewRecent.record(pullRequest, now: now, days: recentDays, action: action)
    } else {
      recent.record(pullRequest, now: now, days: recentDays, action: action)
      recentCards.removeAll { $0.scopedID == pullRequest.scopedID }
      recentCards.insert(pullRequest.recentCard, at: 0)
      persistRecent(now: now)
    }
  }

  func recentVisitDate(for pullRequest: PullRequestSummary, now: Date = .now) -> Date? {
    (isPreview ? previewRecent : recent).lastVisit(to: pullRequest, now: now, days: recentDays)
  }

  func recentVisit(for pullRequest: PullRequestSummary, now: Date = .now) -> RecentVisit? {
    (isPreview ? previewRecent : recent).visit(to: pullRequest, now: now, days: recentDays)
  }

  func cleanupRecent(now: Date = .now) {
    if isPreview {
      previewRecent.prune(now: now, days: recentDays)
    } else {
      recent.prune(now: now, days: recentDays)
      persistRecent(now: now)
    }
  }

  func clearRecent() {
    if isPreview {
      previewRecent = RecentHistory()
    } else {
      recent = RecentHistory()
      recentCards = []
      recentCache.clear()
      defaults.removeObject(forKey: "recentVisits")
    }
  }

  func draft(for macID: UUID) -> String {
    drafts[macID] ?? ""
  }

  func setDraft(_ text: String, for macID: UUID) {
    guard macs.contains(where: { $0.id == macID }) else { return }
    drafts[macID] = text
  }

  func enterPreview(now: Date = .now, snapshots: [MacSnapshot]? = nil) {
    guard !isPreview else { return }
    adopt(snapshots ?? SampleData.snapshots(now: now), now: now)
    macFacts = SampleData.facts
    workItems = SampleData.workItems(now: now)
    pullRequests = SampleData.pullRequests(now: now)
    circles = SampleData.circles
    repositories = SampleData.repositories
    selectedMacID = nil
    isPreview = true
    previewRecent = RecentHistory()
    previewRecentDays = 30
    for visit in SampleData.recent(now: now) {
      if let pullRequest = pullRequests.first(where: { $0.number == visit.number }) {
        previewRecent.record(pullRequest, now: visit.at, days: recentDays, action: visit.action)
      }
    }
  }

  func exitPreview() {
    isPreview = false
    selectedMacID = nil
    macs = []
    tasks = []
    attentionNow = [:]
    macFacts = [:]
    catalogTimes = [:]
    workItems = []
    pullRequests = []
    circles = []
    repositories = []
    drafts = [:]
    previewRecent = RecentHistory()
  }

  /// Hides every connected view until the account is checked again. clearHistory also deletes this phone's Recent
  /// history and drafts, for an account that really changed.
  func clearConnectedData(clearHistory: Bool = false) {
    recentExpiryTask?.cancel()
    recentExpiryTask = nil
    recentScope = nil
    recentCards = []
    if clearHistory {
      recent = RecentHistory()
      recentCache.clear()
      defaults.removeObject(forKey: "recentVisits")
    }
    guard !isPreview else { return }
    catalogTimes = [:]
    presence = [:]
    macs = []
    tasks = []
    workItems = []
    pullRequests = []
    circles = []
    repositories = []
    if clearHistory {
      drafts = [:]
    }
    selectedMacID = nil
  }

  /// This iPhone's last answered look for each Mac's presence mark. Status is republished only when it changes, so this shows a
  /// quiet Mac is running.
  var presence: [UUID: PresenceCheck] = [:]
  /// Macs asleep, and since when: their latest status said they were going to sleep, or their server says so sooner. A Mac back
  /// on its server is awake before its next status, unless that status is the newer word.
  private(set) var sleeping: [UUID: Date] = [:]
  @ObservationIgnored private var statusSleeping: [UUID: Date] = [:]
  /// What the Macs' servers say now, for Macs on a server this iPhone is connected to: asleep since, or connected since.
  @ObservationIgnored private var serverAsleep: [UUID: Date] = [:]
  @ObservationIgnored private var serverConnected: [UUID: Date] = [:]
  /// Sample data's Mac states, since its Macs never sleep or go away on their own.
  var previewMacStates: [UUID: MacState] = [:]
  /// Sample data's link, since it has no Macs to reach: Studio Mac on the Wi-Fi link, Travel Mac on iCloud.
  var previewLink = PreviewLink()
  /// Sample data's Remote servers, by Mac: the address and whether this iPhone is connected. None unless a fixture sets one.
  var previewServers: [UUID: (address: String, connected: Bool)] = [:]
  /// Sample data's waits for a Mac's Home through iCloud, by Mac. None unless a fixture sets one.
  var previewWaits: [UUID: HomeWait.Step] = [:]
  /// Sample data's Home lists count as saved hours ago, so Home shows them faded. Only a fixture sets it.
  var previewSavedHome = false

  /// Where the Macs' servers say they are now.
  func adoptServer(asleep: [UUID: Date], connected: [UUID: Date]) {
    serverAsleep = asleep
    serverConnected = connected
    assign(\.sleeping, mergedSleeping())
  }

  private func mergedSleeping() -> [UUID: Date] {
    var merged = statusSleeping
    for (mac, since) in serverConnected where merged[mac].map({ $0 < since }) == true {
      merged[mac] = nil
    }
    for (mac, since) in serverAsleep where merged[mac].map({ $0 < since }) ?? true {
      merged[mac] = since
    }
    return merged
  }

  func replaceConnectedSnapshots(_ snapshots: [MacSnapshot], now: Date = .now) {
    guard !isPreview else { return }
    let millis = Int64(now.timeIntervalSince1970 * 1000)
    adopt(snapshots.filter { $0.expiresAt > millis }, now: now)
  }

  /// Macs, tasks and attention from current snapshots, the Macs' or the sample's. Each refresh calls this, so only what changed
  /// is assigned: an equal assignment still redraws every view that reads it.
  private func adopt(_ current: [MacSnapshot], now: Date) {
    let millis = Int64(now.timeIntervalSince1970 * 1000)
    assign(\.attentionNow, Dictionary(uniqueKeysWithValues: current.map { ($0.macID, $0.snapshot.attention) }))
    statusSleeping = Dictionary(current.compactMap { snapshot in snapshot.sleepingSince.map { (snapshot.macID, Date(timeIntervalSince1970: TimeInterval($0) / 1000)) } }) { first, _ in first }
    assign(\.sleeping, mergedSleeping())
    assign(\.macs, current.map {
      CompanionMac(id: $0.macID, name: $0.macName, accountLabel: "iCloud",
                   lastContact: max(Date(milliseconds: $0.publishedAt), presence[$0.macID]?.mark?.seenAt ?? .distantPast))
    }.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending })
    let kinds: [SnapshotProjection.Task.Kind: TaskKind] = [.task: .task, .review: .review, .cherryPick: .cherryPick, .ciFix: .ciFix]
    assign(\.tasks, current.flatMap { snapshot in
      snapshot.snapshot.tasks.filter { $0.expiresAt.map { $0 > millis } ?? true }.map { task in
        let status: TaskStatus = switch task.status {
        case .running: .running
        case .waiting, .blocked: .needsInput
        case .completed: .completed
        case .failed: .failed
        case .stopped: .stopped
        }
        return TaskSummary(id: task.id, macID: snapshot.macID, title: task.title, repository: task.repository, agent: task.agent,
                           status: status, currentRequest: "\(task.kind.rawValue.replacingOccurrences(of: "_", with: " ").capitalized) · \(task.status.rawValue.capitalized)",
                           latestResult: nil, updatedAt: Date(milliseconds: snapshot.publishedAt),
                           elapsedSeconds: Int(max(0, ((status == .running || status == .needsInput ? millis : snapshot.publishedAt) - task.startedAt) / 1000)),
                           workspaceID: task.workspaceID, pullRequestNumber: task.pullRequestNumber,
                           kind: kinds[task.kind] ?? .task, startedAt: Date(milliseconds: task.startedAt))
      }
    })
    let macIDs = Set(macs.map(\.id))
    prune(\.repositories) { !macIDs.contains($0.macID) }
    prune(\.circles) { !macIDs.contains($0.macID) }
    assign(\.macFacts, macFacts.filter { macIDs.contains($0.key) })
    catalogTimes = catalogTimes.filter { macIDs.contains($0.key) }
    prune(\.pullRequests) { !macIDs.contains($0.macID) }
    prune(\.workItems) { !macIDs.contains($0.macID) }
    if let selectedMacID, !macs.contains(where: { $0.id == selectedMacID }) {
      self.selectedMacID = nil
    }
  }

  private func assign<Value: Equatable>(_ keyPath: ReferenceWritableKeyPath<AppStore, Value>, _ value: Value) {
    if self[keyPath: keyPath] != value {
      self[keyPath: keyPath] = value
    }
  }

  private func prune<Element>(_ keyPath: ReferenceWritableKeyPath<AppStore, [Element]>, where drop: (Element) -> Bool) {
    if self[keyPath: keyPath].contains(where: drop) {
      self[keyPath: keyPath].removeAll(where: drop)
    }
  }

  /// Shows a read this iPhone already holds, unless what shows comes from it or a newer one: a catalog by when its Mac made it, and
  /// issues only where none show.
  func fill(_ state: ReadViewState, query: ReadQuery, macID: UUID) {
    switch state.data {
    case let .catalog(value):
      if let shown = catalogTimes[macID], shown >= value.generatedAt {
        return
      }
    case let .workItems(value):
      if value.workItems.isEmpty || workItems.contains(where: { $0.macID == macID && $0.workspaceID == value.workspaceID }) {
        return
      }
    default: break
    }
    apply(state, query: query, macID: macID)
  }

  func apply(_ state: ReadViewState, query: ReadQuery, macID: UUID) {
    guard !isPreview, macs.contains(where: { $0.id == macID }) else { return }
    if state.isUnavailable {
      switch query {
      case .catalog:
        catalogTimes[macID] = nil
        macFacts[macID] = nil
        repositories.removeAll { $0.macID == macID }
        circles.removeAll { $0.macID == macID }
        pullRequests.removeAll { $0.macID == macID }
        recentCards.removeAll { $0.macID == macID }
      case let .pullRequests(workspaceID, _, _):
        pullRequests.removeAll { $0.macID == macID && $0.workspaceID == workspaceID }
        recentCards.removeAll { $0.macID == macID && $0.workspaceID == workspaceID }
      case let .pullRequest(workspaceID, number):
        pullRequests.removeAll { $0.macID == macID && $0.workspaceID == workspaceID && $0.number == number }
        recentCards.removeAll { $0.macID == macID && $0.workspaceID == workspaceID && $0.number == number }
      case let .workItems(workspaceID): workItems.removeAll { $0.macID == macID && $0.workspaceID == workspaceID }
      default: break
      }
      persistRecent()
      return
    }
    switch state.data {
    case let .catalog(value):
      catalogTimes[macID] = value.generatedAt
      macFacts[macID] = value.mac
      repositories.removeAll { $0.macID == macID }
      repositories += value.workspaces.map { WatchedRepository(id: $0.id, macID: macID, name: $0.repository, provider: $0.provider,
                                                               accountLabel: "\($0.serverHost) · \($0.hostingAccountID.map(String.init) ?? "Unlinked")",
                                                               serverHost: $0.serverHost, hostingLogin: $0.hostingLogin) }
      circles.removeAll { $0.macID == macID }
      circles += value.circles.map { CircleSummary(id: $0.id, macID: macID, name: $0.name, hostingAccountID: String($0.hostingAccountID),
                                                   provider: $0.provider, serverHost: $0.serverHost, accountLabel: $0.serverHost,
                                                   members: $0.memberLogins, repositoryNames: Set($0.repositories)) }
      let ids = Set(value.workspaces.map(\.id))
      pullRequests.removeAll { $0.macID == macID && !ids.contains($0.workspaceID) }
    case let .pullRequests(value):
      // One pass over the kept rows per page, not one per arriving row: a page of 30 against 500 kept rows built 15,000 ids.
      var arriving = Set<String>()
      // A row listed twice keeps its last copy, as appending each in turn did.
      let rows = value.summaries(macID: macID).reversed().filter { arriving.insert($0.scopedID).inserted }.reversed()
      var kept = pullRequests
      kept.removeAll { $0.macID == macID && (value.page == 1 && $0.workspaceID == value.workspaceID || arriving.contains($0.scopedID)) }
      pullRequests = kept + rows
      let visited = pullRequests.filter { recent.lastVisit(to: $0, now: .now, days: recentDays) != nil }
      if !visited.isEmpty {
        let ids = Set(visited.map(\.scopedID))
        recentCards = recentCards.filter { !ids.contains($0.scopedID) } + visited.map(\.recentCard)
      }
      persistRecent()
      if pullRequests.count > 500 {
        pullRequests = Array(pullRequests.sorted { $0.updatedAt > $1.updatedAt }.prefix(500))
      }
    case let .workItems(value):
      workItems.removeAll { $0.macID == macID && $0.workspaceID == value.workspaceID }
      let name = repositories.first { $0.macID == macID && $0.id == value.workspaceID }?.name ?? value.workspaceID
      workItems += value.workItems.map { WorkItemSummary(id: $0.id, macID: macID, title: $0.title, repository: name,
                                                         summary: "\($0.taskIDs.count) linked tasks", sourceLabel: $0.kind, statusLabel: $0.state, source: $0.source,
                                                         ref: $0.ref, author: $0.author, labels: $0.labels, comments: $0.comments, workspaceID: value.workspaceID,
                                                         updatedAt: Date(milliseconds: $0.updatedAt), taskIDs: $0.taskIDs, pullRequests: $0.pullRequests ?? 0,
                                                         pullRequestsMerged: $0.pullRequestsMerged ?? 0, repositories: $0.repositories ?? 0,
                                                         asksToClose: ["READY", "FAILED"].contains($0.closeStage ?? "")) }
    default: break
    }
  }

  /// A Mac's repositories as owner/name, for the composer's "@" commands.
  func repositoryNames(macID: UUID) -> [String] {
    var seen = Set<String>()
    return repositories.filter { $0.macID == macID }.map(\.name).filter { seen.insert($0.lowercased()).inserted }
  }

  func rememberOpenedPullRequest(_ request: PullRequestSummary) {
    guard !isPreview, macs.contains(where: { $0.id == request.macID }) else { return }
    pullRequests.removeAll { $0.scopedID == request.scopedID }
    pullRequests.insert(request, at: 0)
    pullRequests = Array(pullRequests.prefix(500))
  }

  func removeSavedData(macID: UUID) {
    guard !isPreview else { return }
    recent.remove(macID: macID)
    recentCards.removeAll { $0.macID == macID }
    drafts.removeValue(forKey: macID)
    persistRecent()
  }

  /// Tasks deleted on their Macs since this app opened, by their row's id on Home, in lower case.
  private(set) var deletedTasks: Set<String> = []

  func removeDeletedSource(_ source: SourceDeletion) {
    guard !isPreview else { return }
    let deleted = source.kind == .task ? [source.sourceID] : source.kind == .workspace
      ? tasks.filter { $0.macID == source.macID && $0.workspaceID == source.sourceID }.map(\.id) : []
    deletedTasks.formUnion(deleted.map { HomeModel.Row.id(mac: source.macID, taskID: $0).lowercased() })
    switch source.kind {
    case .task:
      tasks.removeAll { $0.macID == source.macID && UUID(uuidString: $0.id) == UUID(uuidString: source.sourceID) }
    case .workspace:
      tasks.removeAll { $0.macID == source.macID && $0.workspaceID == source.sourceID }
      workItems.removeAll { $0.macID == source.macID && $0.workspaceID == source.sourceID }
      repositories.removeAll { $0.macID == source.macID && $0.id == source.sourceID }
      pullRequests.removeAll { $0.macID == source.macID && $0.workspaceID == source.sourceID }
      recentCards.removeAll { $0.macID == source.macID && $0.workspaceID == source.sourceID }
      recent.remove(macID: source.macID, workspaceID: source.sourceID)
      persistRecent()
    case .conversation: break
    }
  }

  /// Every read confirms the source; only a new one is saved.
  func confirmSource(_ source: SourceRevision, macID: UUID) {
    guard sourceFences[macID] != source || !recent.hasConfirmed(source, macID: macID) else { return }
    sourceFences[macID] = source
    recent.confirmSource(source, macID: macID)
    persistRecent()
  }

  func rebuildDisplayCache(macID: UUID) {
    guard !isPreview else { return }
    catalogTimes[macID] = nil
    recent.remove(macID: macID)
    recentCards.removeAll { $0.macID == macID }
    tasks.removeAll { $0.macID == macID }
    workItems.removeAll { $0.macID == macID }
    pullRequests.removeAll { $0.macID == macID }
    circles.removeAll { $0.macID == macID }
    repositories.removeAll { $0.macID == macID }
    persistRecent()
  }

  func retainSources(_ sources: [UUID: SourceRevision]) {
    guard !isPreview else { return }
    sourceFences = sources
    recent.retainSources(sources)
  }

  func activateRecent(scope: String, now: Date = .now) {
    guard !isPreview else { return }
    if recentScope != scope {
      recentCards = recentCache.load(scope: scope, sources: sourceFences, now: now)
      recentScope = scope
    }
    recent.prune(now: now, days: recentDays)
    let available = Set(macs.map(\.id))
    recentCards.removeAll { !available.contains($0.macID) || !$0.isRetained(at: now) || recent.lastVisit(to: $0, now: now, days: recentDays) == nil }
    let existing = Set(pullRequests.map(\.scopedID))
    pullRequests += recentCards.filter { !existing.contains($0.scopedID) }
    persistRecent(now: now)
  }

  private func persistRecent(now: Date = .now) {
    recentExpiryTask?.cancel()
    recentExpiryTask = nil
    // Removing nothing still tells every observer the array changed.
    if !isPreview, pullRequests.contains(where: { !$0.isRetained(at: now) }) {
      pullRequests.removeAll { !$0.isRetained(at: now) }
    }
    let dropped: (PullRequestSummary) -> Bool = { !$0.isRetained(at: now) || self.recent.lastVisit(to: $0, now: now, days: self.savedRecentDays) == nil }
    if recentCards.contains(where: dropped) {
      recentCards.removeAll(where: dropped)
    }
    if let recentScope {
      recentCache.save(recentCards, scope: recentScope, sources: sourceFences, now: now)
    }
    if let data = try? JSONEncoder().encode(recent) {
      defaults.set(data, forKey: "recentVisits")
    }
    if let deadline = (recentCards + (isPreview ? [] : pullRequests)).compactMap(\.expiresAt).min() {
      recentExpiryTask = Task { [weak self] in
        do { try await Task.sleep(for: .seconds(max(0.001, deadline.timeIntervalSince(now)))) } catch { return }
        self?.persistRecent()
      }
    }
  }
}

extension ReadPullRequests {
  func summaries(macID: UUID) -> [PullRequestSummary] {
    pullRequests.map { row in
      PullRequestSummary(id: String(row.id), macID: macID, workspaceID: workspaceID, repository: row.repository,
                         hostingAccountID: String(hostingAccountID), provider: provider, serverHost: serverHost,
                         number: row.number, title: row.title, author: row.author, reviewRequester: row.reviewRequester,
                         requestedReviewers: row.requestedReviewers, reviewRequested: row.origin == "REVIEW_REQUESTED", isMine: row.origin == "AUTHORED", isWatched: true,
                         state: PullRequestState(rawValue: row.state.lowercased()) ?? .unknown, summary: "Open to load the current description and checks.",
                         checksSummary: row.ciStatus ?? "Checks not loaded", headSHA: row.expectedHead ?? "", updatedAt: Date(milliseconds: row.updatedAt),
                         expiresAt: row.expiresAt.map { Date(milliseconds: $0) }, draft: row.draft, checks: row.checks, comments: row.comments,
                         labels: row.labels, reviewDecision: row.reviewDecision)
    }
  }
}

#if DEBUG
  extension AppStore {
    /// A Home frame's task, as the Mac that runs it would report it: the frames' sample Macs report none, so its page couldn't find it.
    func showFixtureTask(_ task: TaskSummary) {
      tasks.append(task)
    }
  }
#endif
