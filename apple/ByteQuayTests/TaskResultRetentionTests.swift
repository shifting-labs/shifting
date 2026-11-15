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
import Foundation
import Testing

struct TaskResultRetentionTests {
  @Test func exactDeadlineRemovesOnlyResultText() {
    let id = UUID().uuidString
    let current = ReadTaskCurrentTurn(turnID: UUID().uuidString, state: "RUNNING", createdAt: 1, startedAt: 2, elapsedMilliseconds: 5,
                                      cancellationRequested: false, request: nil, plan: nil, planTruncated: false, subagents: nil, subagentsTruncated: false)
    let queued = ReadTaskQueuedInput(id: UUID().uuidString, state: "QUEUED", createdAt: 1, updatedAt: 1)
    let detail = ReadTaskDetail(version: 1, generatedAt: 10, workspaceID: "workspace", taskID: id, title: "Task", repository: "example/project", agent: "Codex",
                                state: "OPEN", taskVersion: 7, interactive: true, followUpAvailability: .running, updatedAt: 10, originalRequest: nil,
                                currentTurn: current, latestResult: ReadTaskLatestResult(turnID: nil, text: "Old result", readyForDelivery: nil,
                                                                                         updatedAt: 1, expiresAt: 100, truncated: false, checks: nil, lines: nil, commits: nil,
                                                                                         pullRequest: nil, turns: 1, findings: nil),
                                queuedInputs: [queued], queueTruncated: false, subagents: [], subagentsTruncated: false, decisions: [], decisionsUnavailable: false, truncated: false)
    let value = ReadData.task(detail)
    #expect(value.retainingDisplay(at: 99) == value)
    guard case let .task(expired) = value.retainingDisplay(at: 100) else { Issue.record("Task identity was lost"); return }
    #expect(expired.latestResult == nil && expired.taskID == id && expired.taskVersion == 7)
    #expect(expired.currentTurn == current && expired.queuedInputs == [queued])
  }

  @Test func resultListKeepsIdentityAndOnlyFreshBodies() {
    let old = ReadTaskResult(taskID: UUID().uuidString, title: "Finished task", state: "COMPLETED", turnID: nil, text: "Expired result",
                             updatedAt: 1, expiresAt: 100, cardExpiresAt: 300, readyForDelivery: nil, truncated: false)
    let active = ReadTaskResult(taskID: UUID().uuidString, title: "Active task", state: "OPEN", turnID: nil, text: "Latest result",
                                updatedAt: 1, expiresAt: 200, cardExpiresAt: nil, readyForDelivery: true, truncated: false)
    let page = ReadData.taskResults(ReadTaskResults(version: 1, generatedAt: 10, workspaceID: "workspace", results: [old, active], truncated: false))
    guard case let .taskResults(expired) = page.retainingDisplay(at: 100) else { Issue.record("Results lost"); return }
    #expect(expired.results[0].text == nil && expired.results[0].taskID == old.taskID && expired.results[0].state == "COMPLETED")
    #expect(expired.results[1] == active && ReadData.taskResults(expired).nextDisplayExpiry == 200)
  }
}
