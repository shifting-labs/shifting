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
import ShiftingSync
import Testing

private let now: Int64 = 2_000_000_000_000

/// A Mac and a task host raise alerts the same way: a standing decision or reminder alerts once while it stays, and once more only
/// after it left and came back; a new result alerts once against the last status that went out.
@Test func eachStatusRaisesOnlyItsNewAlerts() throws {
  let task = UUID().uuidString.lowercased()
  let id = UUID().uuidString.lowercased()
  let decision = try SnapshotProjection.Attention(id: id, kind: .decision, workspaceID: "workspace", taskID: task,
                                                  turnID: UUID().uuidString, decisionID: id, title: "Allow a command", occurredAt: now - 1000,
                                                  revision: 0, status: .pending, expiresAt: now + 299_000 + 7 * 86_400_000, deadline: now + 299_000, ask: .approval)
  let reminder = try SnapshotProjection.Reminder(id: UUID().uuidString, title: "Post standup notes", at: now, ringsAt: now - 1000)
  let finished = UUID().uuidString.lowercased()
  let result = try SnapshotProjection.Attention(id: finished, kind: .result, workspaceID: "workspace", taskID: finished,
                                                title: "Done", occurredAt: now - 5000, revision: now - 5000, status: .available, expiresAt: now + 86_400_000)
  let waiting = try SnapshotProjection(tasks: [], truncated: false, attention: [decision], reminders: [reminder])
  let done = try SnapshotProjection(tasks: [], truncated: false, attention: [decision, result], reminders: [reminder])
  let cleared = try SnapshotProjection(tasks: [], truncated: false, attention: [result])

  let first = PhoneAlerts.Raiser().raising(waiting, now: now)
  #expect(Set(first.alerts.map(\.kind)) == [.decision, .reminder])
  let again = first.next.raising(done, now: now)
  #expect(again.alerts.map(\.id) == ["result-\(result.id)"])
  #expect(again.next.raising(done, now: now).alerts.isEmpty)
  // Once they left, a decision or reminder that comes back alerts again.
  let back = again.next.raising(cleared, now: now).next.raising(waiting, now: now)
  #expect(Set(back.alerts.map(\.kind)) == [.decision, .reminder])
  // A status that never went out changes nothing: the same alerts are raised next time.
  #expect(first.next.raising(done, now: now).alerts == again.alerts)
}
