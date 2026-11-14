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
@testable import ByteQuay
import Testing

@MainActor
struct ShellAlertTests {
  @Test func tappedAlertsOpenTheirQuestionOrTheirSection() {
    let shell = Shell()
    shell.area = .work
    shell.drawerOpen = true
    shell.open(alert: "Q-1")
    #expect(shell.area == .assistant && !shell.drawerOpen && shell.jump == "decision-q-1")
    shell.open(alert: "result-turn-1")
    #expect(shell.jump == "section-results")
    shell.open(alert: "stopped-task-1-1700000000000")
    #expect(shell.jump == "section-running")
  }
}
