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

private let taskID = "11111111-1111-4111-8111-111111111111"
private let sourceID = "22222222-2222-4222-8222-222222222222"
private let now: Int64 = 1_800_000_000_000

private func attention(kind: SnapshotProjection.Attention.Kind = .result, id: String = sourceID,
                       title: String = "Task result", deadline: Int64? = nil) throws -> SnapshotProjection.Attention
{
  try .init(id: id, kind: kind, workspaceID: "workspace", taskID: taskID, turnID: id,
            decisionID: kind == .decision ? id : nil, title: title, occurredAt: now, revision: 0,
            status: kind == .decision ? .pending : .available,
            expiresAt: kind == .decision ? now + 300_000 + 7 * 86_400_000 : now + 30 * 86_400_000,
            deadline: kind == .decision ? (deadline ?? now + 300_000) : nil, ask: kind == .decision ? .approval : nil)
}

@Test func attentionKeepsKindNamespacesAndExactDecisionDeadline() throws {
  let result = try attention()
  let decision = try attention(kind: .decision)
  let projection = try SnapshotProjection(tasks: [], truncated: false, attention: [result, decision])
  #expect(projection.attention.count == 2)
  #expect(throws: PairingError.invalidData) { try attention(kind: .decision, deadline: now + 900_000) }
  #expect(throws: PairingError.invalidData) { try SnapshotProjection(tasks: [], truncated: false, attention: [decision, decision]) }
  #expect(throws: PairingError.invalidData) { try attention(title: String(repeating: "🧭", count: 65)) }
  // Only a pending decision says what it asks for.
  #expect(throws: PairingError.invalidData) {
    try SnapshotProjection.Attention(id: sourceID, kind: .result, workspaceID: "workspace", taskID: taskID, turnID: sourceID, title: "Task result",
                                     occurredAt: now, revision: 0, status: .available, expiresAt: now + 86_400_000, ask: .question)
  }
  #expect(throws: PairingError.invalidData) {
    try SnapshotProjection.Attention(id: sourceID, kind: .decision, workspaceID: "workspace", taskID: taskID, turnID: sourceID, decisionID: sourceID,
                                     title: "Task", occurredAt: now, revision: 0, status: .pending, expiresAt: now + 300_000 + 7 * 86_400_000,
                                     deadline: now + 300_000)
  }
}

@Test func attentionEnforcesIndependentCountAndEscapedByteBounds() throws {
  let entries = try (0 ..< 201).map { _ in try attention(id: UUID().uuidString) }
  #expect(throws: PairingError.invalidData) { try SnapshotProjection(tasks: [], truncated: false, attention: entries) }
  let escaped = try (0 ..< 100).map { _ in try attention(id: UUID().uuidString, title: String(repeating: "\u{0001}", count: 256)) }
  #expect(throws: PairingError.invalidData) { try SnapshotProjection(tasks: [], truncated: false, attention: escaped) }
}

@Test func attentionRejectsUnsignedSourceTimeClaimsInsideSignedSnapshot() throws {
  let projection = try SnapshotProjection(tasks: [], truncated: false, attention: [attention()])
  #expect(throws: PairingError.invalidData) {
    try MacSnapshot(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: UUID(), accountScope: String(repeating: "a", count: 64), macName: "Mac",
                    publishedAt: now - 60000, expiresAt: now + 30 * 86_400_000, snapshot: projection)
  }
}

@Test func attentionSourceTimeValidationDoesNotOverflowAtTheIntegerBoundary() throws {
  let projection = try SnapshotProjection(tasks: [], truncated: false, attention: [attention()])
  let snapshot = try MacSnapshot(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: UUID(), accountScope: String(repeating: "a", count: 64), macName: "Mac",
                                 publishedAt: Int64.max - 1, expiresAt: Int64.max, snapshot: projection)
  #expect(snapshot.publishedAt == Int64.max - 1)
}

@Test func onlyAPendingQuestionCarriesItsQuestionAndItRoundTrips() throws {
  let question = try SnapshotProjection.Attention.Question(id: "33333333-3333-4333-8333-333333333333", text: "Which color?", options: ["Red", "Blue"])
  func decision(_ ask: SnapshotProjection.Attention.Ask) throws -> SnapshotProjection.Attention {
    try .init(id: sourceID, kind: .decision, workspaceID: "workspace", taskID: taskID, turnID: sourceID, decisionID: sourceID, title: "Question",
              occurredAt: now, revision: 0, status: .pending, expiresAt: now + 300_000 + 7 * 86_400_000, deadline: now + 300_000, ask: ask, question: question)
  }
  let asked = try decision(.question)
  #expect(try JSONDecoder().decode(SnapshotProjection.Attention.self, from: JSONEncoder().encode(asked)) == asked)
  #expect(throws: PairingError.invalidData) { try decision(.approval) }
  #expect(try JSONDecoder().decode(SnapshotProjection.Attention.self, from: JSONEncoder().encode(attention())).question == nil)
  for options in [["Red", "Red"], Array(repeating: "x", count: 17).enumerated().map { "\($1)\($0)" }, [" "], [String(repeating: "a", count: 257)]] {
    #expect(throws: PairingError.invalidData) { try SnapshotProjection.Attention.Question(id: question.id, text: "Which?", options: options) }
  }
  #expect(throws: PairingError.invalidData) { try SnapshotProjection.Attention.Question(id: "not an id", text: "Which?", options: []) }
  #expect(throws: PairingError.invalidData) { try SnapshotProjection.Attention.Question(id: question.id, text: String(repeating: "a", count: 2049), options: []) }
}

@Test func onlyAResultCarriesWhenHomeClearedItAndItRoundTrips() throws {
  func result(clearedAt: Int64?) throws -> SnapshotProjection.Attention {
    try .init(id: sourceID, kind: .result, workspaceID: "workspace", taskID: taskID, turnID: sourceID, title: "Task result", occurredAt: now, revision: 0,
              status: .available, expiresAt: now + 86_400_000, clearedAt: clearedAt)
  }
  let cleared = try result(clearedAt: now + 60000)
  #expect(try JSONDecoder().decode(SnapshotProjection.Attention.self, from: JSONEncoder().encode(cleared)) == cleared)
  #expect(try JSONDecoder().decode(SnapshotProjection.Attention.self, from: JSONEncoder().encode(attention())).clearedAt == nil)
  #expect(throws: PairingError.invalidData) { try result(clearedAt: now - 1) }
  #expect(throws: PairingError.invalidData) {
    try SnapshotProjection.Attention(id: sourceID, kind: .decision, workspaceID: "workspace", taskID: taskID, turnID: sourceID, decisionID: sourceID,
                                     title: "Task", occurredAt: now, revision: 0, status: .pending, expiresAt: now + 300_000 + 7 * 86_400_000,
                                     deadline: now + 300_000, ask: .approval, clearedAt: now + 60000)
  }
}
