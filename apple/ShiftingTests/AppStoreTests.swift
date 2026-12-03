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
@testable import Shifting
import ShiftingSync
import Testing

@MainActor
struct AppStoreTests {
  @Test func onlyRepositoriesThisIPhoneSignedInToAreRead() throws {
    let suite = "ShiftingAccounts.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults)
    let mac = UUID()
    let github = WatchedRepository(id: "app", macID: mac, name: "example/app", provider: "GITHUB", accountLabel: "", isVisible: true,
                                   serverHost: "GitHub.com", hostingLogin: "Example-User")
    let gitlab = WatchedRepository(id: "mobile", macID: mac, name: "example/mobile", provider: "GITLAB", accountLabel: "", isVisible: true,
                                   serverHost: "gitlab.com", hostingLogin: "example-user")
    let unlinked = WatchedRepository(id: "docs", macID: mac, name: "example/docs", provider: "GITHUB", accountLabel: "", isVisible: true)
    #expect([github, gitlab, unlinked].allSatisfy(store.canRead))
    store.phoneAccounts = [HostingAccount(provider: .github, serverHost: "github.com", login: "example-user").id]
    #expect(store.canRead(github) && !store.canRead(gitlab) && !store.canRead(unlinked))
  }

  /// A card shows the account its own repository uses on its own Mac. In no watched repository, it takes that Mac's GitHub.com
  /// account, else its only one, and never guesses between several.
  @Test func aCardShowsItsOwnAccountAndNeverGuessesOne() throws {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "viewer-\(UUID())")), recentFile: nil, attentionFile: nil)
    let now = Date.now
    let at = SampleData.ms(now)
    func add(_ workspaces: [(id: String, login: String?, host: String)]) throws -> UUID {
      let mac = UUID()
      macs.append(mac)
      try store.replaceConnectedSnapshots(macs.map {
        try MacSnapshot(source: SourceRevision(epoch: UUID(), revision: 0), macID: $0, accountScope: String(repeating: "a", count: 64), macName: "Test Mac",
                        publishedAt: at, expiresAt: at + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))
      }, now: now)
      let catalog = ReadCatalog(version: 1, generatedAt: at, workspaces: workspaces.map {
        ReadWorkspace(id: $0.id, name: $0.id, repository: "owner/\($0.id)", watched: true, hostingAccountID: 1, hostingRepositoryID: 1,
                      provider: $0.host == "gitlab.com" ? "GITLAB" : "GITHUB", serverHost: $0.host, lastMetadataSyncAt: nil, hostingLogin: $0.login)
      }, circles: [], truncated: false, mac: ReadMacFacts(model: nil, version: "1.0.0"))
      store.apply(ReadViewState(data: .catalog(catalog)), query: .catalog, macID: mac)
      return mac
    }
    func viewer(_ mac: UUID, _ workspaceID: String?) -> [String]? {
      store.viewer(macID: mac, workspaceID: workspaceID).map { [$0.login, $0.repository] }
    }
    var macs: [UUID] = []
    let several = try add([("app", "alex", "github.com"), ("library", "alex-work", "github.com"), ("mobile", "alex-lab", "gitlab.com"), ("docs", nil, "github.com")])
    // The same workspace id on another Mac; one account under two spellings, beside another host's.
    let one = try add([("app", "riley", "github.com"), ("library", "Riley", "GitHub.com"), ("mobile", "riley-lab", "gitlab.com")])
    let elsewhere = try add([("mobile", "jules", "gitlab.com")])
    let enterprise = try add([("app", "sam", "github.example.com"), ("mobile", "sam-lab", "gitlab.com")])

    #expect(viewer(several, "app") == ["alex", "owner/app"] && viewer(several, "library") == ["alex-work", "owner/library"])
    #expect(viewer(one, "app") == ["riley", "owner/app"])
    #expect(viewer(several, "mobile") == ["alex-lab", "owner/mobile"])
    #expect(viewer(several, "docs") == nil)
    #expect(viewer(several, nil) == nil && viewer(several, "unwatched") == nil)
    #expect(viewer(one, nil)?.first?.lowercased() == "riley" && viewer(one, "unwatched")?.first?.lowercased() == "riley")
    #expect(viewer(elsewhere, nil) == ["jules", "owner/mobile"])
    #expect(viewer(enterprise, nil) == nil && viewer(enterprise, "app") == ["sam", "owner/app"])
    #expect(viewer(UUID(), "app") == nil)
    // Only GitHub.com has faces to load.
    #expect(store.isOnGitHubCom("owner/library") && !store.isOnGitHubCom("owner/mobile"))
    store.enterPreview()
    #expect(viewer(several, nil)?.first == "alex")
  }

  /// A failed answer cleared from Home stays cleared after the app starts again.
  @Test func aClearedAnswerStaysClearedAcrossLaunches() throws {
    let suite = "ShiftingCleared.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let answer = UUID()
    AppStore(defaults: defaults).clearAnswer(answer)
    #expect(AppStore(defaults: defaults).clearedAnswers == [answer])
    try theClearedAnswersKeptAreTheLastCleared()
  }

  /// The last 500 cleared are kept over any number of launches, in the same saved form. Clearing one again keeps it longer. A value
  /// that isn't a list of ids counts as none.
  private func theClearedAnswersKeptAreTheLastCleared() throws {
    for count in [499, 500, 501, 564] {
      let suite = "ShiftingCleared.\(UUID())"
      let defaults = try #require(UserDefaults(suiteName: suite))
      defer { defaults.removePersistentDomain(forName: suite) }
      let answers = (0 ..< count).map { _ in UUID() }
      let store = AppStore(defaults: defaults)
      answers.forEach(store.clearAnswer)
      #expect(store.clearedAnswers == Set(answers.suffix(500)), "\(count)")
      for _ in 0 ..< 3 {
        #expect(AppStore(defaults: defaults).clearedAnswers == Set(answers.suffix(500)), "\(count)")
      }
      #expect(defaults.stringArray(forKey: "clearedAnswers") == answers.suffix(500).map(\.uuidString))
      // The one cleared longest ago, cleared again, outlives the next.
      let (oldest, next) = (answers.suffix(500)[0 + max(0, count - 500)], answers.suffix(500)[1 + max(0, count - 500)])
      let later = AppStore(defaults: defaults)
      later.clearAnswer(oldest)
      later.clearAnswer(oldest)
      let more = (0 ..< 500 - min(count, 500) + 1).map { _ in UUID() }
      more.forEach(later.clearAnswer)
      let kept = AppStore(defaults: defaults).clearedAnswers
      #expect(kept.contains(oldest) && !kept.contains(next) && kept.isSuperset(of: more) && kept.count == 500, "\(count)")
    }
    let suite = "ShiftingCleared.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let saved = UUID()
    for (value, loaded) in [("not a list", []), (42, []), (["not an id", saved.uuidString], [saved])] as [(Any, Set<UUID>)] {
      defaults.set(value, forKey: "clearedAnswers")
      #expect(AppStore(defaults: defaults).clearedAnswers == loaded)
    }
  }

  @Test func quietMacShowsItsPresenceAndRunningTasksCountFromNow() throws {
    let suite = "ShiftingPresence.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults)
    let mac = UUID()
    let now = Date(timeIntervalSince1970: 2_000_000_000)
    let published = Int64(now.timeIntervalSince1970 * 1000) - 3_600_000
    let task = try SnapshotProjection.Task(id: "task", workspaceID: "workspace", title: "Long task", repository: "example/app", kind: .task,
                                           targetID: "target", status: .running, startedAt: published - 600_000, pullRequestNumber: 42, agent: "Codex")
    let snapshot = try MacSnapshot(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: mac,
                                   accountScope: String(repeating: "a", count: 64), macName: "Test Mac", publishedAt: published,
                                   expiresAt: published + 86_400_000, snapshot: SnapshotProjection(tasks: [task], truncated: false))
    store.presence = [mac: PresenceCheck(at: now, mark: MacPresence(seenAt: now.addingTimeInterval(-120), protocolVersion: CompanionProtocol.version))]
    store.replaceConnectedSnapshots([snapshot], now: now)
    #expect(store.macs.first?.lastContact == now.addingTimeInterval(-120))
    // A Mac that said it was going to sleep needs no look: it's gone once its last mark is old enough.
    let asleep = try MacSnapshot(source: snapshot.source, macID: mac, accountScope: snapshot.accountScope, macName: "Test Mac", publishedAt: published,
                                 expiresAt: snapshot.expiresAt, snapshot: snapshot.snapshot, sleepingSince: published)
    let sync = CompanionSyncService(isEnabled: false, defaults: defaults, cacheDirectory: nil, outboxFile: nil, failureLog: nil)
    for (snapshot, online) in [(snapshot, true), (asleep, false)] {
      store.presence = [:]
      store.replaceConnectedSnapshots([snapshot], now: now)
      #expect(Feed(store: store, sync: sync, now: now).macs.map(\.online) == [online])
    }
    store.presence = [mac: PresenceCheck(at: now, mark: MacPresence(seenAt: now.addingTimeInterval(-120), protocolVersion: CompanionProtocol.version))]
    store.replaceConnectedSnapshots([snapshot], now: now)
    #expect(store.tasks.first?.elapsedSeconds == 4200)
    #expect(store.tasks.first?.pullRequestNumber == 42)
  }

  /// A pull request page merges in one pass over the kept rows: an arriving row replaces its old copy and comes last, a row the
  /// page lists twice keeps its last copy, and page 1 drops the repository's rows the Mac no longer lists. Merging row by row rebuilt
  /// every kept row's id for each arriving row, so a page cost the list's length squared; one as long as the store keeps now
  /// merges in a small part of a second.
  @Test func aPullRequestPageMergesInOnePass() throws {
    let suite = "ShiftingPullMerge.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults)
    let mac = UUID()
    let now = Date(timeIntervalSince1970: 2_000_000_000)
    let at = Int64(now.timeIntervalSince1970 * 1000)
    let snapshot = try MacSnapshot(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: mac,
                                   accountScope: String(repeating: "a", count: 64), macName: "Test Mac", publishedAt: at,
                                   expiresAt: at + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))
    store.replaceConnectedSnapshots([snapshot], now: now)
    func page(_ number: Int, _ ids: [Int64], title: String = "Change") {
      let rows = ids.map { ReadPullRequest(id: $0, number: Int($0), repository: "owner/repo", title: "\(title) \($0)", author: "riley", state: "open", draft: false,
                                           updatedAt: at, expiresAt: nil, origin: "REVIEW_REQUESTED", requestedReviewers: [], reviewRequester: nil,
                                           ciStatus: nil, expectedHead: nil, truncated: false, comments: 0) }
      let list = ReadPullRequests(version: 1, generatedAt: at, workspaceID: "workspace", hostingAccountID: 1, hostingRepositoryID: 2, provider: "GITHUB",
                                  serverHost: "github.com", lastMetadataSyncAt: nil, page: number, pageSize: ids.count, pullRequests: rows, hasNext: false,
                                  truncated: false)
      store.apply(ReadViewState(data: .pullRequests(list), generatedAt: now), query: .pullRequests(workspaceID: "workspace", page: number, pageSize: ids.count),
                  macID: mac)
    }
    page(1, [1, 2, 3])
    page(2, [4, 2, 5, 2], title: "Again")
    #expect(store.pullRequests.map(\.number) == [1, 3, 4, 5, 2])
    #expect(store.pullRequests.last?.title == "Again 2")
    page(1, [3])
    #expect(store.pullRequests.map(\.number) == [3])

    let kept = Array(Int64(10000) ..< 10400)
    page(1, kept)
    let started = ContinuousClock.now
    page(2, Array(Int64(20000) ..< 22000))
    #expect(ContinuousClock.now - started < .seconds(1), "a 2,000-row page against 400 kept rows")
    #expect(store.pullRequests.count == 500)
  }

  @Test func selectedRepositoryKeepsWorkItemsOnTheirOriginMac() throws {
    let suite = "ShiftingWorkScope.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults)
    let macs = [UUID(), UUID()]
    let now = Date.now
    let milliseconds = Int64(now.timeIntervalSince1970 * 1000)
    try store.replaceConnectedSnapshots(macs.map {
      try MacSnapshot(source: SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0), macID: $0, accountScope: String(repeating: "a", count: 64), macName: "Test Mac", publishedAt: milliseconds,
                      expiresAt: milliseconds + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))
    }, now: now)
    for macID in macs {
      for workspaceID in ["app", "library"] {
        let item = ReadWorkItem(id: "item", title: "Work", kind: "DEVELOP", state: "PLANNED", priority: "NORMAL", revision: 1, updatedAt: milliseconds, taskIDs: [], truncated: false,
                                source: .github, ref: "#160", author: "jules", labels: ["feature"], comments: 3)
        let value = ReadWorkItems(version: 1, generatedAt: milliseconds, workspaceID: workspaceID, workItems: [item], truncated: false)
        store.apply(ReadViewState(data: .workItems(value), generatedAt: now), query: .workItems(workspaceID: workspaceID), macID: macID)
      }
    }
    store.selectedMacID = macs[0]
    #expect(store.workItems(in: "app").count == 1)
    #expect(store.workItems(in: "app").first?.macID == macs[0])
    #expect(store.workItems(in: "app").first?.workspaceID == "app")
    #expect(store.workItems(in: "app").first.map { [$0.ref, $0.author] } == ["#160", "jules"] && store.workItems(in: "app").first?.labels == ["feature"])
    #expect(store.workItems(in: "").isEmpty)
    store.selectedMacID = macs[1]
    #expect(store.workItems(in: "library").first?.macID == macs[1])
  }

  @Test func draftsStayWithTheirMacWithoutSilentlyTruncatingInput() throws {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "ShiftingDraftTests.\(UUID())")))
    store.enterPreview()
    let first = store.macs[0].id
    let second = store.macs[1].id
    store.setDraft(String(repeating: "界", count: 12000), for: first)
    store.setDraft("Another Mac", for: second)
    #expect(store.draft(for: first) == String(repeating: "界", count: 12000))
    #expect(!store.draft(for: first).contains("�"))
    #expect(store.draft(for: second) == "Another Mac")
    store.selectedMacID = second
    #expect(store.draft(for: first) != store.draft(for: second))
    store.exitPreview()
    #expect(store.drafts.isEmpty)
  }

  @Test func circlesKeepPeopleRepositoryAccountAndMacTogether() {
    func circle(_ id: String, _ members: [String], _ repositories: Set<String>) -> CircleSummary {
      CircleSummary(id: id, macID: SampleData.studio, name: id, hostingAccountID: "github-alex", provider: "GITHUB", serverHost: "github.com",
                    accountLabel: "GitHub · alex", members: members, repositoryNames: repositories)
    }
    let product = circle("product", ["sam", "jules"], ["sample/app"])
    let platform = circle("platform", ["riley"], ["sample/engine"])
    let candidate = makePR(author: "SAM", workspaceID: "app")
    #expect(product.matches(candidate))
    #expect(!platform.matches(candidate))
    #expect(product.matches(makePR(author: "someone", requester: "JuLeS")))
    #expect(!product.matches(makePR(author: "someone", requester: "jules", reviewRequested: false)))
    #expect(!product.matches(makePR(account: "another-account")))
    #expect(!product.matches(makePR(provider: "GITLAB")))
    #expect(!product.matches(makePR(serverHost: "github.example.com")))
    #expect(!product.matches(makePR(author: "someone", reviewers: ["sam", "jules"])))
    #expect(product.matches(makePR(author: "someone", requester: "jules", reviewers: ["another-person", "alex"])))
    #expect(!product.matches(makePR(macID: SampleData.travel)))

    let wrongCombination = makePR(author: "sam", workspaceID: "engine")
    #expect(![product, platform].contains { $0.matches(wrongCombination) })
    let unrestricted = CircleSummary(
      id: "unrestricted", macID: candidate.macID, name: "People", hostingAccountID: candidate.hostingAccountID, provider: candidate.provider, serverHost: candidate.serverHost,
      accountLabel: "GitHub", members: ["sam"], repositoryNames: []
    )
    #expect(unrestricted.matches(wrongCombination))
    #expect(unrestricted.size == "1 person" && product.size == "2 people")
  }

  @Test func recentHistoryKeepsMacIdentityDeduplicatesAndExpires() {
    let now = Date(timeIntervalSince1970: 2_000_000_000)
    let first = makePR()
    let otherMac = makePR(macID: UUID())
    let otherWorkspace = makePR(workspaceID: "another-workspace")
    var history = RecentHistory()
    history.record(first, now: now.addingTimeInterval(-3600), days: 14)
    history.record(otherMac, now: now, days: 14)
    history.record(first, now: now, days: 14)
    history.record(otherWorkspace, now: now, days: 14)
    #expect(history.visits.count == 3)
    #expect(history.lastVisit(to: first, now: now, days: 14) == now)
    history.prune(now: now.addingTimeInterval(14 * 86400), days: 14)
    #expect(history.visits.isEmpty)
  }

  @Test func recentHistoryHasBoundedCountAndRejectsFutureVisits() {
    let now = Date(timeIntervalSince1970: 2_000_000_000)
    var history = RecentHistory()
    for index in 0 ... RecentHistory.maximumCount {
      history.record(makePR(id: "pr-\(index)"), now: now.addingTimeInterval(Double(index)), days: 14)
    }
    #expect(history.visits.count == RecentHistory.maximumCount)
    history.prune(now: now, days: 14)
    #expect(history.visits.isEmpty)
  }

  /// Recent keeps a pull request for one of the times Settings offers, 30 days unless chosen, so one of them is always ticked.
  @Test func recentHistoryKeepsForATimeSettingsOffers() throws {
    let suite = "ShiftingRecentDays.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults)
    #expect(store.recentDays == 30)
    store.recentDays = 14
    #expect(store.recentDays == 30)
    store.recentDays = 7
    #expect(AppStore(defaults: defaults).recentDays == 7)
  }

  @Test func previewIsOptInAndNeverPersistsSampleHistoryOrDrafts() throws {
    let suite = "ShiftingTests.\(UUID().uuidString)"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    defaults.set(30, forKey: "recentDays")
    let store = AppStore(defaults: defaults)
    #expect(!store.isPreview)
    #expect(store.macs.isEmpty && store.tasks.isEmpty && store.workItems.isEmpty && store.pullRequests.isEmpty)

    store.enterPreview()
    let origin = try #require(store.macs.first)
    let other = store.macs[1]
    let task = try #require(store.tasks.first)
    store.setDraft("Continue on this Mac", for: origin.id)
    store.selectedMacID = other.id
    #expect(store.draft(for: origin.id) == "Continue on this Mac")
    #expect(store.draft(for: other.id).isEmpty)
    #expect(task.macID == origin.id)
    #expect(store.visibleTasks.allSatisfy { $0.macID == other.id })
    #expect(store.visibleWorkItems.count == 2)
    #expect(store.visibleWorkItems.allSatisfy { $0.macID == other.id })
    store.recentDays = 7
    store.clearRecent()
    store.visit(store.pullRequests[0])
    #expect(defaults.integer(forKey: "recentDays") == 30)
    #expect(defaults.data(forKey: "recentVisits") == nil)

    store.exitPreview()
    #expect(!store.isPreview && store.macs.isEmpty && store.tasks.isEmpty && store.workItems.isEmpty)
    #expect(store.drafts.isEmpty && store.pullRequests.isEmpty)
    #expect(store.selectedMacID == nil && store.recentDays == 30)
    #expect(AppStore(defaults: defaults).macs.isEmpty)
  }

  @Test func launchRemovesExpiredPersistedHistory() throws {
    let suite = "ShiftingTests.\(UUID().uuidString)"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    var history = RecentHistory()
    history.record(makePR(), now: Date.now.addingTimeInterval(-31 * 86400), days: 30)
    try defaults.set(JSONEncoder().encode(history), forKey: "recentVisits")
    _ = AppStore(defaults: defaults)
    let persisted = try #require(defaults.data(forKey: "recentVisits"))
    #expect(try JSONDecoder().decode(RecentHistory.self, from: persisted).visits.isEmpty)

    defaults.set(Data(repeating: 0, count: 256_001), forKey: "recentVisits")
    _ = AppStore(defaults: defaults)
    #expect(defaults.data(forKey: "recentVisits") == nil)
  }

  @Test func filtersComposeWithoutRedirectingOrHidingRecentClosedPRs() throws {
    let suite = "ShiftingTests.\(UUID().uuidString)"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults)
    store.enterPreview()
    #expect(Set(store.filteredPullRequests(section: .recent).map(\.state)) == [.open, .merged, .closed])
    #expect(store.filteredPullRequests(section: .recent, circle: .all).count == 1)
    let paymentsID = store.circles[0].scopedID
    #expect(store.filteredPullRequests(section: .recent, circle: .circle(paymentsID), search: "pagination").isEmpty)
    #expect(store.filteredPullRequests(section: .recent, circle: .circle(paymentsID), search: "#142").count == 1)
    #expect(store.filteredPullRequests(section: .reviewRequested).count == 2)
    // alex's open pull requests: #145, #91, #147 and #61, plus the merged #139 and closed #133.
    #expect(store.filteredPullRequests(section: .yours).count == 6)

    let studio = store.macs[0].id
    store.setRepositoryVisible(false, id: "app", macID: studio)
    #expect(!store.filteredPullRequests(section: .all).contains { $0.workspaceID == "app" && $0.macID == studio })
    #expect(store.filteredPullRequests(section: .recent).count == 4)
    #expect(store.repositories.first { $0.id == "engine" && $0.macID != studio }?.isVisible == true)
    store.selectedMacID = studio
    #expect(store.filteredPullRequests(section: .recent).count == 3)
  }

  /// Work home counts the Macs' open work items, so it reads them itself rather than waiting for the Issues page to.
  @Test func workHomeReadsTheWorkItemsItCounts() throws {
    let suite = "ShiftingWorkHome.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let mac = UUID()
    let now = Date.now
    let milliseconds = Int64(now.timeIntervalSince1970 * 1000)
    try store.replaceConnectedSnapshots([
      MacSnapshot(source: SourceRevision(epoch: mac, revision: 0), macID: mac, accountScope: String(repeating: "a", count: 64), macName: "Test Mac",
                  publishedAt: milliseconds, expiresAt: milliseconds + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false)),
    ], now: now)
    let workspaces = ["app", "library"].map {
      ReadWorkspace(id: $0, name: $0, repository: "sample/\($0)", watched: true, hostingAccountID: 1, hostingRepositoryID: 2,
                    provider: "GITHUB", serverHost: "github.com", lastMetadataSyncAt: milliseconds)
    }
    let catalog = ReadCatalog(version: 1, generatedAt: milliseconds, workspaces: workspaces, circles: [], truncated: false, mac: ReadMacFacts(model: "Mac Studio", version: "0.6.0"))
    store.apply(ReadViewState(data: .catalog(catalog), generatedAt: now), query: .catalog, macID: mac)
    store.setRepositoryVisible(false, id: "library", macID: mac)
    let reads = WorkHome.countReads(store)
    #expect(reads.contains(ReadAddress(macID: mac, query: .workItems(workspaceID: "app"))))
    #expect(!reads.contains(ReadAddress(macID: mac, query: .workItems(workspaceID: "library"))))
  }

  @Test func explicitRepositoryBrowseIncludesOnlyItsHiddenScopeWithoutChangingVisibility() throws {
    let suite = "ShiftingRepositoryBrowse.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let macs = [UUID(), UUID()]
    let now = Date.now
    let milliseconds = Int64(now.timeIntervalSince1970 * 1000)
    try store.replaceConnectedSnapshots(macs.map {
      try MacSnapshot(source: SourceRevision(epoch: $0, revision: 0), macID: $0, accountScope: String(repeating: "a", count: 64), macName: "Test Mac", publishedAt: milliseconds,
                      expiresAt: milliseconds + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))
    }, now: now)
    let workspaces = ["app", "library"].map {
      ReadWorkspace(id: $0, name: $0, repository: "sample/\($0)", watched: true, hostingAccountID: 1, hostingRepositoryID: 2,
                    provider: "GITHUB", serverHost: "github.com", lastMetadataSyncAt: milliseconds)
    }
    let circle = ReadCircle(id: "team", hostingAccountID: 1, provider: "GITHUB", serverHost: "github.com", name: "Team", repositories: ["sample/app"], memberLogins: ["sam"])
    let catalog = ReadCatalog(version: 1, generatedAt: milliseconds, workspaces: workspaces, circles: [circle], truncated: false, mac: ReadMacFacts(model: "Mac Studio", version: "0.6.0"))
    for macID in macs {
      store.apply(ReadViewState(data: .catalog(catalog), generatedAt: now), query: .catalog, macID: macID)
      for workspace in workspaces {
        store.setRepositoryVisible(false, id: workspace.id, macID: macID)
      }
    }
    #expect(store.macFacts[macs[0]] == ReadMacFacts(model: "Mac Studio", version: "0.6.0"))
    let repository = try #require(store.repositories.first { $0.macID == macs[0] && $0.id == "app" })
    let ownCircle = try #require(store.circles.first { $0.macID == macs[0] })
    let otherCircle = try #require(store.circles.first { $0.macID == macs[1] })
    let request = makePR(macID: macs[0], account: "1")
    var expired = makePR(id: "expired", macID: macs[0], account: "1")
    expired.expiresAt = now
    let rows = [request, expired, makePR(macID: macs[1], account: "1"), makePR(macID: macs[0], workspaceID: "library", account: "1")]
    let savedVisibility = defaults.stringArray(forKey: "hiddenRepositories")

    #expect(store.filteredPullRequests(section: .all, now: now, from: rows).isEmpty)
    #expect(store.filteredPullRequests(section: .all, includingHiddenRepositoryScopedID: repository.scopedID, now: now, from: rows).map(\.scopedID) == [request.scopedID])
    #expect(store.filteredPullRequests(section: .all, circle: .circle(ownCircle.scopedID), search: "#1", includingHiddenRepositoryScopedID: repository.scopedID, now: now, from: rows).map(\.scopedID) == [request.scopedID])
    #expect(store.filteredPullRequests(section: .all, circle: .circle(otherCircle.scopedID), includingHiddenRepositoryScopedID: repository.scopedID, now: now, from: rows).isEmpty)
    #expect(store.filteredPullRequests(section: .all, search: "missing", includingHiddenRepositoryScopedID: repository.scopedID, now: now, from: rows).isEmpty)
    store.selectedMacID = macs[1]
    #expect(store.filteredPullRequests(section: .all, includingHiddenRepositoryScopedID: repository.scopedID, now: now, from: rows).isEmpty)
    #expect(store.filteredPullRequests(section: .all, now: now, from: rows).isEmpty)
    #expect(store.repositories.allSatisfy { !$0.isVisible })
    #expect(defaults.stringArray(forKey: "hiddenRepositories") == savedVisibility)
  }

  private func makePR(
    id: String = "pr", macID: UUID = SampleData.studio,
    author: String = "sam", workspaceID: String = "app", requester: String? = nil,
    reviewRequested: Bool = true, account: String = "github-alex", provider: String = "GITHUB", serverHost: String = "github.com", reviewers: [String] = []
  ) -> PullRequestSummary {
    PullRequestSummary(
      id: id, macID: macID, workspaceID: workspaceID, repository: "sample/\(workspaceID)",
      hostingAccountID: account, provider: provider, serverHost: serverHost, number: 1, title: "Improve search", author: author,
      reviewRequester: requester, requestedReviewers: reviewers, reviewRequested: reviewRequested, isMine: false, isWatched: true,
      state: .open, summary: "Summary", checksSummary: "Passed", headSHA: String(repeating: "a", count: 40), updatedAt: .now
    )
  }
}
