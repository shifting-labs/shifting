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
@testable import Shifting
import Foundation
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

  /// A page opens on top of the tab showing, so Back returns there; from Settings it opens in Work.
  @Test func pagesOpenOnTopOfTheTabShowing() {
    let shell = Shell()
    let route = TaskRoute(macID: UUID(), taskID: "task-1")
    shell.show(route)
    #expect(shell.area == .assistant && shell.assistantPath.count == 1 && shell.workPath.isEmpty)
    shell.area = .settings
    shell.show(route)
    #expect(shell.area == .work && shell.workPath.count == 1)
    shell.show(route)
    #expect(shell.workPath.count == 2 && shell.assistantPath.count == 1)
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
