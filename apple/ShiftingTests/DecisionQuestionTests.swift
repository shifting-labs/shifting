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

struct DecisionQuestionTests {
  private let id = "22222222-2222-4222-8222-222222222222"
  private let turn = "44444444-4444-4444-8444-444444444444"
  private let task = "11111111-1111-4111-8111-111111111111"
  private let now: Int64 = 1_800_000_000_000

  @Test func aStatusQuestionIsAnswerableBeforeTheTaskReadArrives() throws {
    let question = try SnapshotProjection.Attention.Question(id: "33333333-3333-4333-8333-333333333333", text: "Which color?", options: ["Red", "Blue"])
    let entry = try SnapshotProjection.Attention(id: id, kind: .decision, workspaceID: "docs", taskID: task, turnID: turn, decisionID: id, title: "Question",
                                                 occurredAt: now, revision: 0, status: .pending, expiresAt: now + 300_000 + 7 * 86_400_000,
                                                 deadline: now + 300_000, ask: .question, question: question)
    let mac = MacBadge(id: UUID(), name: "Studio Mac", icon: "monitor", colorIndex: 0, online: true, needsUpdate: false, lastContact: .now)
    let decision = Feed.Decision(id: id, mac: mac, task: nil, entry: entry, card: nil, reply: nil)
    #expect(decision.isQuestion && decision.title == "Which color?" && decision.question?.options == ["Red", "Blue"])
    // The status deadline is the card's, so the Mac accepts this answer as the task read's would be.
    #expect(decision.request(answering: .question(answers: [question.id: "Red"])) ==
      .replyToDecision(decisionID: id, taskID: task, turnID: turn, sourceDeadline: now + 300_000, answer: .question(answers: [question.id: "Red"])))
  }

  @Test @MainActor func aStatusApprovalShowsItsCommandAndIsAnswerableBeforeTheTaskReadArrives() throws {
    let approval = try SnapshotProjection.Attention.Approval(command: "npm install", repository: "sample/app", hosts: ["example.com"])
    let entry = try SnapshotProjection.Attention(id: id, kind: .decision, workspaceID: "docs", taskID: task, turnID: turn, decisionID: id, title: "Approval",
                                                 occurredAt: now, revision: 0, status: .pending, expiresAt: now + 300_000 + 7 * 86_400_000,
                                                 deadline: now + 300_000, ask: .approval, approval: approval)
    let mac = MacBadge(id: UUID(), name: "Studio Mac", icon: "monitor", colorIndex: 0, online: true, needsUpdate: false, lastContact: .now)
    let summary = TaskSummary(id: task, macID: mac.id, title: "Task", repository: "sample/app", agent: "Codex", status: .running, currentRequest: "Working",
                              latestResult: nil, updatedAt: .now, elapsedSeconds: 1, workspaceID: "docs")
    let decision = Feed.Decision(id: id, mac: mac, task: summary, entry: entry, card: nil, reply: nil)
    #expect(!decision.isQuestion && decision.title == "Allow Codex to run this command?")
    #expect(decision.approval?.command == "npm install" && decision.approval?.repository == "sample/app" && decision.approval?.hosts == ["example.com"])
    #expect(decision.request(answering: .approval(decision: .allowOnce)) ==
      .replyToDecision(decisionID: id, taskID: task, turnID: turn, sourceDeadline: now + 300_000, answer: .approval(decision: .allowOnce)))
    // Without the relay, the card waits for the task read rather than offering Allow once blind.
    let bare = try SnapshotProjection.Attention(id: id, kind: .decision, workspaceID: "docs", taskID: task, turnID: turn, decisionID: id, title: "Approval",
                                                occurredAt: now, revision: 0, status: .pending, expiresAt: now + 300_000 + 7 * 86_400_000,
                                                deadline: now + 300_000, ask: .approval)
    let blind = Feed.Decision(id: id, mac: mac, task: summary, entry: bare, card: nil, reply: nil)
    #expect(blind.approval == nil && Feed.card(blind).options.map(\.id) == ["open", "deny"] && Feed.card(decision).options.map(\.id) == ["allowOnce", "deny"])
    #expect(throws: PairingError.self) {
      try SnapshotProjection.Attention.Approval(command: String(repeating: "x", count: 2049), repository: nil, hosts: [])
    }
  }
}
