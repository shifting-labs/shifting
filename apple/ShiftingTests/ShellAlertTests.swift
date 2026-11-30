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
  @Test func pagesOpenOnTopOfTheTabShowing() throws {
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
    let missing = [subject("elsewhere", 4100), subject(nil, 142), subject("app", nil)]
    for open in missing.flatMap({ subject in [{ actions.viewInChanges(finding(place), of: subject, mac: mac) }, { actions.open(subject, mac: mac) }] })
      + [{ actions.open(subject("elsewhere", 41, kind: .issue), mac: mac) }]
    {
      open()
      let toast = try #require(overlays.toast)
      #expect(toast.text == "Waiting for this Mac's repository list." && home.assistantPath.isEmpty)
      overlays.hide(toast: toast.id)
    }
    // A swipe's lift is still never a tap.
    memory.swipeMoved = true
    for subject in [subject("app", 142), subject(nil, 142)] {
      actions.viewInChanges(finding(place), of: subject, mac: mac)
    }
    #expect(overlays.toast == nil && home.assistantPath.isEmpty)
  }

  /// Pull request links open on the phone; issues, commits and other pages stay links.
  @Test func pullRequestLinksNameTheirRepositoryAndNumber() throws {
    func link(_ text: String) throws -> String? {
      try RootView.pullRequestLink(#require(URL(string: text))).map { "\($0.host) \($0.repository) \($0.number)" }
    }
    #expect(try link("https://github.com/example/project/pull/12") == "github.com example/project 12")
    #expect(try link("https://www.github.com/example/project/pull/12/files") == "github.com example/project 12")
    #expect(try link("https://gitlab.example.com/group/sub/project/-/merge_requests/7") == "gitlab.example.com group/sub/project 7")
    for other in ["https://github.com/example/project/issues/12", "https://github.com/example/project/commit/abc1234", "https://github.com/example/project/pull/0",
                  "mailto:someone@example.com"]
    {
      #expect(try link(other) == nil, "\(other)")
    }
  }
}
