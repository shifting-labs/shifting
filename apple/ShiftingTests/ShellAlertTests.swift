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
import SwiftUI
import Testing

@MainActor
struct ShellAlertTests {
  /// A tapped alert lands on its Home card: a decision's or a delivered result's; a stopped task's on Home itself.
  @Test func tappedAlertsOpenTheirCard() {
    let shell = Shell()
    shell.area = .work
    shell.drawerOpen = true
    shell.open(alert: "Q-1")
    #expect(shell.area == .assistant && !shell.drawerOpen && shell.jump == "decision:q-1")
    shell.open(alert: "result-turn-1")
    #expect(shell.jump == "result:turn-1")
    shell.open(alert: "stopped-task-1-1700000000000")
    #expect(shell.area == .assistant && shell.jump == nil)
  }

  /// A page opens on top of the tab showing, so Back returns there; from Settings it opens in Work. A finding's View in Changes opens
  /// its pull request's Files with its exact place, when its Mac sent one; what this iPhone can't place says why instead of nothing.
  /// Every Home link opens by its own Mac's repository list, and what isn't on it in the browser.
  @Test func pagesOpenOnTopOfTheTabShowing() async throws {
    try linksFollowTheirMacsList()
    try linksOutsideAreOnlyTheirOwnPage()
    try await outsideLinksLeaveTheAppOnce()
    let shell = Shell()
    let route = TaskRoute(macID: UUID(), taskID: "task-1")
    shell.show(route)
    #expect(shell.area == .assistant && shell.assistantPath.count == 1 && shell.workPath.isEmpty)
    shell.area = .settings
    shell.show(route)
    #expect(shell.area == .work && shell.workPath.count == 1)
    shell.show(route)
    #expect(shell.workPath.count == 2 && shell.assistantPath.count == 1)

    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "changes-\(UUID())")), recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false), overlays = Overlays(), memory = HomeMemory(), home = Shell()
    sync.enterSample(store: store, board: .review)
    let actions = HomeActions(store: store, sync: sync, overlays: overlays, shell: home, memory: memory)
    let mac = MacBadge(id: SampleData.studio, name: "Studio Mac", icon: "monitor", colorIndex: 0, online: true, needsUpdate: false, lastContact: .now)
    func subject(_ workspace: String?, _ number: Int?, kind: HomeSubject.Kind = .pullRequest) -> HomeSubject {
      HomeSubject(kind: kind, state: .open, ref: "owner/repo#41", title: nil, author: "riley", workspaceID: workspace, number: number, taskID: nil,
                  workItemID: nil, ticket: nil)
    }
    func finding(_ anchor: HomeFinding.Anchor?) -> HomeFinding {
      HomeFinding(id: "finding", label: "F-1", severity: "high", title: "Backoff", body: "Cap it.", place: nil, anchor: anchor, suggestion: nil,
                  revision: 1, version: 1, resolved: false, postable: true, messages: [], replying: false)
    }
    let place = HomeFinding.Anchor(path: "plugin/storage/commit.py", side: "RIGHT", line: 212, head: String(repeating: "a", count: 40))
    let pull = try #require(store.pullRequests.first { $0.number == 142 })
    // Without a place, as on no line or from an older Mac, Files alone.
    for anchor in [place, nil] {
      home.assistantPath = NavigationPath()
      actions.viewInChanges(finding(anchor), of: subject("app", 142), mac: mac)
      #expect(home.assistantPath == NavigationPath([PullRequestTabRoute(pullRequest: pull, tab: .files, finding: anchor)]))
    }
    // Someone else's pull request that no list here has read.
    home.assistantPath = NavigationPath()
    actions.viewInChanges(finding(place), of: subject("app", 4100), mac: mac)
    #expect(home.assistantPath.count == 1 && overlays.toast == nil)
    home.assistantPath = NavigationPath()
    // The list isn't here yet; or no list could ever help, as its Mac says it has no repository for it and sent no page.
    for (subject, reason) in [(subject("elsewhere", 4100), "Waiting for this Mac's repository list."), (subject(nil, 142), "Its Mac couldn’t show this item."),
                              (subject("app", nil), "Its Mac couldn’t show this item."),
                              (subject("elsewhere", 41, kind: .issue), "Waiting for this Mac's repository list.")]
    {
      for open in [{ actions.viewInChanges(finding(place), of: subject, mac: mac) }, { actions.open(subject, mac: mac) }] {
        open()
        let toast = try #require(overlays.toast)
        #expect(toast.text == reason && home.assistantPath.isEmpty)
        overlays.hide(toast: toast.id)
      }
    }
    // A swipe's lift is still never a tap.
    memory.swipeMoved = true
    for subject in [subject("app", 142), subject(nil, 142)] {
      actions.viewInChanges(finding(place), of: subject, mac: mac)
    }
    #expect(overlays.toast == nil && home.assistantPath.isEmpty)
  }

  private func subject(_ workspace: String?, _ ref: String = "other/repo#41", kind: HomeSubject.Kind = .pullRequest, url: String? = nil,
                       workItem: String? = nil, task: String? = nil, ticket: HomeSubject.Ticket? = nil) -> HomeSubject
  {
    HomeSubject(kind: kind, state: .open, ref: ref, title: nil, author: "riley", workspaceID: workspace, number: ref.split(separator: "#").last.flatMap { Int($0) },
                taskID: task, workItemID: workItem, ticket: ticket, url: url)
  }

  private func sample(_ board: SampleHome.Board = .links) throws -> (AppStore, CompanionSyncService) {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "links-\(UUID())")), recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, board: board)
    return (store, sync)
  }

  /// The repositories its own Mac lists open in the app. Without the list, read, failed or expired, one it isn't known to have waits for
  /// it; with it, one it leaves out never opens through a row kept from before, another Mac, or a repository of the same name.
  private func linksFollowTheirMacsList() throws {
    let (store, sync) = try sample()
    let feed = Feed(store: store, sync: sync)
    let (studio, travel) = (SampleData.studio, SampleData.travel)
    let page = "https://github.example.com/other/repo/pull/41"
    let web = try HomeLink.web(#require(URL(string: page)))
    let waiting = HomeLink.waiting("Waiting for this Mac's repository list.")
    func catalog(_ ids: [String], host: String = "github.com") -> ReadData {
      .catalog(ReadCatalog(version: 1, generatedAt: 1, workspaces: ids.map {
        ReadWorkspace(id: $0, name: $0, repository: "sample/\($0)", watched: true, hostingAccountID: 7, hostingRepositoryID: 2, provider: "GITHUB", serverHost: host,
                      lastMetadataSyncAt: nil)
      }, circles: [], truncated: false, mac: ReadMacFacts(model: nil, version: "1")))
    }
    func list(_ state: ReadViewState, _ mac: UUID) {
      sync.reads.adopt(state, query: .catalog, macID: mac)
    }
    let missing = "Its Mac couldn’t show this item."
    // A chat's card, and an issue's linked pull request in its Details sheet, which closes only for a page.
    let (shell, overlays) = (Shell(), Overlays())
    func tap(_ workspace: String, on mac: UUID, says reason: String?) {
      for inSheet in [false, true] {
        shell.assistantPath = NavigationPath()
        overlays.dismiss()
        if inSheet {
          overlays.sheet { EmptyView() }
        }
        feed.open(pullRequest: 4100, title: "Linked", workspaceID: workspace, on: mac, shell: shell, overlays: overlays)
        #expect(overlays.toast?.text == reason && shell.assistantPath.count == (reason == nil ? 1 : 0), "\(workspace)")
        #expect((overlays.current != nil) == (inSheet && reason != nil), "\(workspace)")
        // Its timer would go on into other tests.
        if let toast = overlays.toast {
          overlays.hide(toast: toast.id)
        }
      }
    }
    let failed = "This view could not be refreshed. Showing the last received data, if available."
    for state in [ReadViewState(), ReadViewState(isWaiting: true), ReadViewState(message: failed), ReadViewState(isUnavailable: true),
                  ReadViewState(data: catalog(["app", "late"]), generatedAt: .now.addingTimeInterval(-25 * 3600))]
    {
      list(state, studio)
      #expect(feed.link(subject("late"), on: studio) == waiting)
      #expect(feed.link(subject("late", url: page), on: studio) == waiting)
      #expect(feed.link(subject("late", "other/repo#61", kind: .issue), on: studio) == waiting)
      // One shown from the list before still opens in the app, and waiting could never place what its Mac has no workspace for.
      guard case let .pullRequest(pull) = feed.link(subject("app"), on: studio) else { throw CocoaError(.coderReadCorrupt) }
      #expect(pull.macID == studio && pull.workspaceID == "app" && pull.repository == "sample/app")
      #expect(feed.link(subject(nil, url: page), on: studio) == web)
      #expect(feed.link(subject(nil), on: studio) == .unavailable)
      tap("late", on: studio, says: "Waiting for this Mac's repository list.")
      tap("app", on: studio, says: nil)
    }
    // The last list read is the list, even once a newer read fails. It decides over the store, which still shows `docs` and `engine`.
    for state in [ReadViewState(data: catalog(["app", "new"], host: "github.example.com"), generatedAt: .now),
                  ReadViewState(data: catalog(["app", "new"], host: "github.example.com"), generatedAt: .now, message: failed, isCached: true)]
    {
      list(state, studio)
      guard case let .pullRequest(pull) = feed.link(subject("new"), on: studio) else { throw CocoaError(.coderReadCorrupt) }
      // The store doesn't show `new` yet, so its row is made from the list, with its host and account.
      #expect(!store.repositories.contains { $0.id == "new" })
      #expect(pull.macID == studio && pull.id == "41" && pull.repository == "sample/new" && pull.serverHost == "github.example.com" && pull.hostingAccountID == "7")
      #expect(feed.link(subject("new", "sample/new#61", kind: .issue), on: studio)
        == .issue(HostIssueRoute(macID: studio, workspaceID: "new", repository: "sample/new", number: 61)))
      tap("new", on: studio, says: nil)
      for gone in ["docs", "engine"] {
        tap(gone, on: studio, says: missing)
        #expect(feed.link(subject(gone, url: page), on: studio) == web)
        // An older Mac sends no page.
        #expect(feed.link(subject(gone), on: studio) == .unavailable)
        #expect(feed.link(subject(gone, "sample/\(gone)#61", kind: .issue), on: studio) == .unavailable)
      }
    }
    // `mobile` is only Travel's: each Mac's links follow its own list, whatever the name. Studio's page for it opens in the app as a
    // repository no Mac lists, as the sample is signed in to GitHub.com.
    list(ReadViewState(data: catalog(["engine", "mobile"]), generatedAt: .now), travel)
    #expect(feed.link(subject("mobile", "sample/mobile#57"), on: studio) == .unavailable)
    guard case let .pullRequest(outside) = feed.link(subject(nil, "sample/mobile#57", url: "https://github.com/sample/mobile/pull/57"), on: studio)
    else { throw CocoaError(.coderReadCorrupt) }
    #expect(outside.macID == studio && outside.workspaceID == "phone|GITHUB|github.com|sample/mobile")
    // Only this iPhone names its own repositories, so a card from a Mac that does opens nothing.
    tap(outside.workspaceID, on: studio, says: missing)
    guard case let .pullRequest(theirs) = feed.link(subject("mobile", "sample/mobile#57"), on: travel) else { throw CocoaError(.coderReadCorrupt) }
    #expect(theirs.macID == travel)
    tap("mobile", on: studio, says: missing)
    tap("mobile", on: travel, says: nil)
    // What its Mac reads itself needs only its ids, and a chip that would only load forever doesn't open.
    #expect(feed.link(subject("gone", kind: .issue, workItem: "item"), on: studio) == .workItem(IssueRoute(macID: studio, workspaceID: "gone", id: "item")))
    #expect(feed.link(subject(nil, kind: .task, task: "task"), on: studio) == .task(TaskRoute(macID: studio, taskID: "task")))
    #expect(feed.link(subject(nil, kind: .jira, ticket: .init(cloudID: "cloud", issueID: "1")), on: studio) == .sheet)
    #expect(feed.link(subject("app", kind: .note, workItem: "item"), on: studio) == .sheet)
    for (empty, opens) in [(subject(nil, kind: .task), false), (subject("app", kind: .jira), false), (subject("app", kind: .note), false), (subject("app"), true),
                           (subject("docs"), false), (subject("docs", url: page), true)]
    {
      #expect(feed.link(empty, on: studio).opens == opens, "\(empty)")
    }
    list(ReadViewState(), studio)
    #expect(!feed.link(subject("late"), on: studio).opens)
    // The id a subject names is the list's own, in whatever form, as both arrive from the Mac.
    for id in ["workspace", "7C9E6679-7425-40DE-944B-E07FC1F90AE7"] {
      let home = HomeReadContractTests.relayHome.replacingOccurrences(of: #""workspaceID":"workspace""#, with: #""workspaceID":"\#(id)""#)
      let sent = #"""
      {"version":1,"generatedAt":1,"truncated":false,"circles":[],"mac":{"model":null,"version":"0.6.0"},"workspaces":[{"id":"\#(id)","name":"Repository",
      "repository":"owner/repo","watched":true,"hostingAccountID":8,"hostingRepositoryID":70,"provider":"GITHUB","serverHost":"github.com",
      "lastMetadataSyncAt":null,"hostingLogin":"riley"}]}
      """#
      try list(ReadViewState(data: ReadData.decode(Data(sent.utf8), query: .catalog), generatedAt: .now), studio)
      guard case let .assistantHome(read) = try ReadData.decode(Data(home.utf8), query: .assistantHome),
            case let .pullRequest(pull) = try feed.link(#require(read.picks.first).subject, on: studio) else { throw CocoaError(.coderReadCorrupt) }
      #expect(pull.workspaceID == id && pull.repository == "owner/repo" && pull.hostingAccountID == "8")
    }
  }

  /// A pull request or issue no Mac lists opens in the app when this iPhone has its own sign-in for that exact host: from Home, with
  /// the page its Mac sent, and from a link in a chat, a description or a comment. Any other host, port or path stays a link, and so
  /// gets no token.
  @Test func repositoriesNoMacListsOpenWithThisPhonesSignIn() throws {
    let suite = "phone-repositories-\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    try defaults.set(JSONEncoder().encode([HostingAccount(provider: .github, serverHost: "github.com", login: "riley"),
                                           HostingAccount(provider: .gitlab, serverHost: "gitlab.example.com:8443", login: "riley")]), forKey: "hostingAccounts")
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false, defaults: defaults, cacheDirectory: nil,
                                    hosting: HostingAccounts(defaults: defaults, tokens: MemoryHostingTokens(), session: HostingStub.session))
    let feed = Feed(store: store, sync: sync)
    let mac = SampleData.studio
    let (github, gitlab) = ("phone|GITHUB|github.com|other/repo", "phone|GITLAB|gitlab.example.com:8443|group/team/app")
    guard case let .pullRequest(pull) = feed.link(subject(nil, url: "https://github.com/other/repo/pull/41"), on: mac),
          case let .pullRequest(merge) = feed.link(subject(nil, "group/team/app#9", url: "https://gitlab.example.com:8443/group/team/app/-/merge_requests/9"), on: mac)
    else { throw CocoaError(.coderReadCorrupt) }
    #expect(pull.macID == mac && pull.workspaceID == github && pull.number == 41 && pull.repository == "other/repo" && pull.provider == "GITHUB"
      && pull.serverHost == "github.com" && pull.hostingAccountID == "0" && !pull.isWatched)
    #expect(merge.workspaceID == gitlab && merge.provider == "GITLAB" && merge.serverHost == "gitlab.example.com:8443")
    #expect(feed.link(subject(nil, "other/repo#61", kind: .issue, url: "https://github.com/other/repo/issues/61"), on: mac)
      == .issue(HostIssueRoute(macID: mac, workspaceID: github, repository: "other/repo", number: 61)))
    // No sign-in for that host or port, or a page under another path than its repository's, stays the page its Mac sent.
    for (ref, page) in [("other/repo#41", "https://github.example.com/other/repo/pull/41"), ("group/team/app#9", "https://gitlab.example.com/group/team/app/-/merge_requests/9"),
                        ("group/team/app#9", "https://gitlab.example.com:8443/git/group/team/app/-/merge_requests/9")]
    {
      let url = try #require(URL(string: page))
      #expect(feed.link(subject(nil, ref, url: page), on: mac) == .web(url), "\(page)")
    }
    // Only this iPhone names a repository no Mac lists; a Mac's subject that does is no workspace of its.
    #expect(feed.link(subject(github), on: mac) == .unavailable)
    for id in [github, gitlab] {
      #expect(PhoneRepository(workspaceID: id)?.workspaceID == id)
    }
    for id in ["phone|GITHUB|GitHub.com|other/repo", "phone|GITHUB|github.com|other/repo/more", "phone|GITHUB|github.com|other/..", "phone|GITLAB|gitlab.com|group/-/app",
               "phone|BITBUCKET|bitbucket.org|other/repo", "phone|GITHUB|github.com/x|other/repo", "workspace", "7C9E6679-7425-40DE-944B-E07FC1F90AE7"]
    {
      #expect(PhoneRepository(workspaceID: id) == nil, "\(id)")
    }

    func chat(_ text: String) throws -> String? {
      switch try feed.page(for: #require(URL(string: text)), on: mac) {
      case let (.pullRequest(pull), tab)?: "pull \(pull.workspaceID) \(pull.number)\(tab.map { " \($0)" } ?? "")"
      case let (.issue(route), _)?: "issue \(route.workspaceID) \(route.repository) \(route.number)"
      case nil: nil
      default: "other"
      }
    }
    #expect(try chat("https://github.com/other/repo/pull/41") == "pull \(github) 41")
    #expect(try chat("https://github.com/other/repo/issues/61") == "issue \(github) other/repo 61")
    #expect(try chat("https://gitlab.example.com:8443/group/team/app/-/merge_requests/9") == "pull \(gitlab) 9")
    #expect(try chat("https://gitlab.example.com:8443/group/team/app/-/issues/3") == "issue \(gitlab) group/team/app 3")
    // A tab, a comment, a trailing slash or a query still opens the item, on Files or Checks when the link names them.
    for page in ["https://github.com/other/repo/pull/41/commits", "https://github.com/other/repo/pull/41#issuecomment-3", "https://github.com/other/repo/pull/41/",
                 "https://github.com/other/repo/pull/41?tab=files", "http://github.com/other/repo/pull/41"]
    {
      #expect(try chat(page) == "pull \(github) 41", "\(page)")
    }
    #expect(try chat("https://github.com/other/repo/pull/41/files") == "pull \(github) 41 files")
    #expect(try chat("https://github.com/other/repo/pull/41/checks") == "pull \(github) 41 checks")
    #expect(try chat("https://github.com/other/repo/issues/61#issuecomment-3") == "issue \(github) other/repo 61")
    #expect(try chat("https://gitlab.example.com:8443/group/team/app/-/merge_requests/9/diffs") == "pull \(gitlab) 9 files")
    for other in [
      // Another host, or the same host on another port.
      "https://github.example.com/other/repo/pull/41", "https://www.github.com/other/repo/pull/41", "https://github.com:8443/other/repo/pull/41",
      "https://gitlab.example.com/group/team/app/-/merge_requests/9", "https://gitlab.example.com:9443/group/team/app/-/merge_requests/9",
      // A path before the repository.
      "https://github.com/enterprise/other/repo/pull/41",
      // A sign-in in the link, or not a pull request or issue.
      "https://riley@github.com/other/repo/pull/41", "https://github.com/other/repo/pull/041", "https://github.com/other/repo/pull/0",
      "https://github.com/other/repo/commit/41", "https://github.com/other/repo", "https://github.com/other/../repo/pull/41", "https://github.com/other/re%2Fpo/pull/41",
      "https://github.com/other/repo/merge_requests/41", "https://gitlab.example.com:8443/group/team/app/merge_requests/9",
      "https://gitlab.example.com:8443/group/-/app/-/issues/3",
    ] {
      #expect(try chat(other) == nil, "\(other)")
    }
    // Without a Mac to read it on, the link leaves the app.
    #expect(try feed.page(for: #require(URL(string: "https://github.com/other/repo/pull/41")), on: nil) == nil)
  }

  /// The browser gets only the subject's own page, from its Mac: GitHub, a company's GitHub or GitLab, and nothing else.
  private func linksOutsideAreOnlyTheirOwnPage() throws {
    let issue = HomeSubject.Kind.issue
    for (url, ref, kind) in [("https://github.com/other/repo/pull/41", "other/repo#41", HomeSubject.Kind.pullRequest),
                             ("https://github.com/Other/Repo/pull/41", "other/repo#41", .pullRequest),
                             ("https://github.example.com:8443/other/repo/pull/41", "other/repo#41", .pullRequest),
                             ("https://gitlab.example.com/git/group/team/app/-/merge_requests/9", "group/team/app#9", .pullRequest),
                             ("https://github.com/other/repo/issues/61", "other/repo#61", issue), ("https://gitlab.com/group/app/-/issues/3", "group/app#3", issue)]
    {
      #expect(subject(nil, ref, kind: kind, url: url).page?.absoluteString == url)
    }
    for url in ["", "other/repo#41", "http://github.com/other/repo/pull/41", "javascript:alert(1)", "https:///other/repo/pull/41", "https://sam@github.com/other/repo/pull/41",
                "https://sam:secret@github.com/other/repo/pull/41", "https://github.com/other/repo/pull/41?next=https://example.com",
                "https://github.com/other/repo/pull/41#top", "https://github.com/other/repo/pull/42", "https://github.com/other/repo/pull/141",
                "https://github.com/another/repo/pull/41", "https://github.com/other/repo/issues/41", "https://github.com/search/other/repo/pull",
                "https://github.com/login/return_to/../../other/repo/pull/41", "https://github.com/other/repo/pull/41/files", "https://github.com/other/repo/pull/41\n",
                "https://github.com/ other/repo/pull/41", "https://github.com/\(String(repeating: "a/", count: 600))other/repo/pull/41"]
    {
      #expect(subject(nil, url: url).page == nil, "\(url)")
    }
    #expect(subject(nil, "other/repo", url: "https://github.com/other/repo/pull/41").page == nil)
    #expect(subject(nil, "#41", url: "https://github.com//pull/41").page == nil)
    #expect(subject(nil, "STOR-88", kind: .jira, url: "https://github.com/other/repo/pull/41").page == nil)
  }

  /// A tap on a link outside leaves the app with that exact page and shows nothing here, as a pick's Merge does when it can't merge,
  /// even with a swipe on; a swipe's lift opens nothing.
  private func outsideLinksLeaveTheAppOnce() async throws {
    let (store, sync) = try sample()
    let shell = Shell(), overlays = Overlays(), memory = HomeMemory()
    let actions = HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory)
    let feed = Feed(store: store, sync: sync)
    var opened: [String] = []
    shell.openOutside = { opened.append($0.absoluteString) }
    let home = try #require(feed.home(memory: memory).picks.last)
    let (pick, page) = (home.value, "https://github.example.com/other/repo/pull/77")
    #expect(pick.primary.opens && pick.subject.workspaceID == nil && pick.links == [pick.subject])
    actions.open(pick.subject, mac: home.mac)
    #expect(opened == [page] && shell.assistantPath.isEmpty && overlays.toast == nil)
    memory.swipeMoved = true
    actions.open(pick.subject, mac: home.mac)
    #expect(opened == [page])
    let merge = HomeHold(key: home.id, mac: home.mac.id, subject: .pick(pick), option: "merge", control: "bprimary", present: "Merging", past: "Merged", icon: "git-merge",
                         hue: .purple, text: nil, findings: nil, startedAt: .now)
    memory.frozen = true
    memory.holds = [merge]
    actions.release(merge.key, startedAt: merge.startedAt)
    for _ in 0 ..< 100 where opened.count < 2 {
      try await Task.sleep(for: .milliseconds(10))
    }
    #expect(opened == [page, page] && shell.assistantPath.isEmpty)
  }

  /// A link to a pull request or issue names its host, repository and number, and the tab it is on, in whichever form it was pasted.
  @Test func itemLinksNameTheirRepositoryNumberAndTab() throws {
    func link(_ text: String, _ provider: HostingAccount.Provider = .github) throws -> String? {
      try ItemLink(#require(URL(string: text)), provider: provider)
        .map { "\($0.host) \($0.repository) \($0.pullRequest ? "pull" : "issue") \($0.number)\($0.tab.map { " \($0)" } ?? "")" }
    }
    #expect(try link("https://github.com/example/project/pull/12") == "github.com example/project pull 12")
    #expect(try link("https://www.github.com/example/project/pull/12/files") == "www.github.com example/project pull 12 files")
    #expect(try link("https://github.com/example/project/pull/12/files/4e1c9a2..a41f0c2") == "github.com example/project pull 12 files")
    #expect(try link("https://github.com/example/project/pull/12/checks?check_run_id=1") == "github.com example/project pull 12 checks")
    #expect(try link("http://GitHub.com/example/project/pull/12/") == "github.com example/project pull 12")
    for page in ["https://github.com/example/project/pull/12/commits", "https://github.com/example/project/pull/12#issuecomment-3",
                 "https://github.com/example/project/pull/12?tab=files", "https://github.com/example/project/pull/12/commits/4e1c9a2"]
    {
      #expect(try link(page) == "github.com example/project pull 12", "\(page)")
    }
    #expect(try link("https://github.com/example/project/issues/7#issuecomment-3") == "github.com example/project issue 7")
    #expect(try link("https://github.com/example/project/issues/7/") == "github.com example/project issue 7")
    #expect(try link("https://gitlab.example.com:8443/group/sub/project/-/merge_requests/7/diffs", .gitlab) == "gitlab.example.com:8443 group/sub/project pull 7 files")
    #expect(try link("https://gitlab.example.com/group/project/-/merge_requests/7/pipelines", .gitlab) == "gitlab.example.com group/project pull 7 checks")
    #expect(try link("https://gitlab.example.com/group/project/-/issues/3#note_9", .gitlab) == "gitlab.example.com group/project issue 3")
    for other in ["https://github.com/example/project/commit/abc1234", "https://github.com/example/project/pull/0", "https://github.com/example/project/pull/012",
                  "https://github.com/example/project/pull/12x", "https://github.com/example/project/pulls", "https://github.com/example/project/issues/new",
                  "https://github.com/enterprise/example/project/pull/12", "https://riley@github.com/example/project/pull/12", "ftp://github.com/example/project/pull/12",
                  "mailto:someone@example.com", "/example/project/pull/12", "https://github.com/example/project/-/merge_requests/7"]
    {
      #expect(try link(other) == nil, "\(other)")
    }
    for other in ["https://gitlab.example.com/group/project/merge_requests/7", "https://gitlab.example.com/group/-/project/-/issues/3",
                  "https://gitlab.example.com/-/merge_requests/7", "https://gitlab.example.com/group/project/pull/7"]
    {
      #expect(try link(other, .gitlab) == nil, "\(other)")
    }
  }

  /// A tapped link opens in the repository a Mac lists under its host and name, whoever reads it: a pull request on the tab it names,
  /// an issue on its page. One no Mac lists opens only for a Mac to read it on.
  @Test func tappedLinksOpenInTheRepositoryAMacLists() throws {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "tapped-\(UUID())")), recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store)
    let feed = Feed(store: store, sync: sync)
    func tap(_ text: String, on mac: UUID? = nil) throws -> String? {
      switch try feed.page(for: #require(URL(string: text)), on: mac) {
      case let (.pullRequest(pull), tab)?: "pull \(pull.macID == SampleData.studio ? "studio" : "travel") \(pull.workspaceID) \(pull.number)\(tab.map { " \($0)" } ?? "")"
      case let (.issue(route), _)?: "issue \(route.macID == SampleData.studio ? "studio" : "travel") \(route.workspaceID) \(route.repository) \(route.number)"
      case nil: nil
      default: "other"
      }
    }
    #expect(try tap("https://github.com/sample/app/pull/142") == "pull studio app 142")
    #expect(try tap("https://www.github.com/sample/app/pull/142/files") == "pull studio app 142 files")
    #expect(try tap("https://github.com/sample/app/pull/9999#issuecomment-1") == "pull studio app 9999")
    #expect(try tap("https://github.com/Sample/App/issues/7#issuecomment-1") == "issue studio app sample/app 7")
    #expect(try tap("https://gitlab.com/sample/mobile/-/merge_requests/5/diffs") == "pull travel mobile 5 files")
    #expect(try tap("https://github.com/sample/mobile/pull/5") == nil)
    #expect(try tap("https://github.com/other/tools/pull/78") == nil)
    #expect(try tap("https://github.com/other/tools/pull/78/files", on: SampleData.studio) == "pull studio phone|GITHUB|github.com|other/tools 78 files")
    #expect(try tap("https://github.com/other/tools/issues/79/", on: SampleData.studio) == "issue studio phone|GITHUB|github.com|other/tools other/tools 79")
    #expect(try tap("https://github.example.com/other/tools/pull/78", on: SampleData.studio) == nil)
  }
}
