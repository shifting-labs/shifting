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
@testable import ShiftingSync
import Testing

private let decisionID = "0b7e9a52-6d4c-4b8e-9a51-2f0c6e1d3a77"
private let taskID = "1b7e9a52-6d4c-4b8e-9a51-2f0c6e1d3a77"
private let turnID = "2b7e9a52-6d4c-4b8e-9a51-2f0c6e1d3a77"
private let occurred: Int64 = 1_000_000

private func approval(verdict: String?, command: String? = "./mvnw test -pl :catalog") throws -> SnapshotProjection {
  let entry = try SnapshotProjection.Attention(id: decisionID, kind: .decision, workspaceID: "app", taskID: taskID, turnID: turnID, decisionID: decisionID,
                                               title: "Decision", occurredAt: occurred, revision: 0, status: .pending,
                                               expiresAt: occurred + 300_000 + 7 * 86_400_000, deadline: occurred + 300_000, ask: .approval,
                                               approval: SnapshotProjection.Attention.Approval(command: command, repository: "owner/repo",
                                                                                               hosts: ["repo.example.org"]),
                                               verdict: verdict)
  let task = try SnapshotProjection.Task(id: taskID, workspaceID: "app", title: "Parallelize manifest reads", repository: "owner/repo", kind: .task,
                                         targetID: taskID, status: .waiting, startedAt: occurred, agent: "Claude")
  return try SnapshotProjection(tasks: [task], truncated: false, attention: [entry])
}

/// The unlocked banner says what the Home card says; the long-press offers its recommended answer with the facts that matter.
@Test func anApprovalsAlertCarriesItsVerdictCommandFactsAndRecommendedAnswer() throws {
  let content = try #require(AlertContent.make(alertID: decisionID.uppercased(), snapshot: approval(verdict: "Claude wants to run the catalog tests before pushing."),
                                               now: occurred + 255_000))
  #expect(content.verdict == "Claude wants to run the catalog tests before pushing.")
  #expect(content.command == "./mvnw test -pl :catalog")
  #expect(content.facts == [AlertContent.Fact(icon: "globe", text: "network: repo.example.org", tone: .warn), AlertContent.Fact(icon: "timer", text: "0:45 left", tone: .risk)])
  #expect(content.option == AlertContent.Option(id: "allowOnce", label: "Allow once"))
  #expect(content.card == "decision:\(decisionID)")
}

/// A command too long for the status, or the words of an email, aren't there to read, so there's nothing to allow: the notification only opens.
@Test func anApprovalThatShowsNoCommandOffersNoAnswer() throws {
  let content = try #require(AlertContent.make(alertID: decisionID, snapshot: approval(verdict: "Send email.", command: nil), now: occurred))
  #expect(content.verdict == "Send email." && content.command == nil && content.option == nil)
}

/// A Mac that doesn't say a verdict yet still gives one from its status; an answered or unknown alert gives none.
@Test func anAlertWithoutAVerdictFallsBackAndAGoneOneHasNone() throws {
  #expect(try AlertContent.make(alertID: decisionID, snapshot: approval(verdict: nil), now: occurred)?.verdict == "Claude wants to run a command.")
  #expect(try AlertContent.make(alertID: "result-\(decisionID)", snapshot: approval(verdict: nil), now: occurred) == nil)
  #expect(try AlertContent.make(alertID: UUID().uuidString, snapshot: approval(verdict: nil), now: occurred) == nil)
}
