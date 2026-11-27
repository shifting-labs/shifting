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

struct TaskFollowUpTests {
  let now = Date(timeIntervalSince1970: 2_000_000_000)
  let taskID = "11111111-1111-4111-8111-111111111111"
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let grantID = UUID()

  @Test func capturedTaskVersionAndTextCannotMoveToAnotherPairing() throws {
    let original = try grant()
    let captured = try TaskFollowUp(read: read(), address: address(), grant: original, now: now)
    #expect(try captured.operation(text: "Add tests", read: read(), address: address(), grant: original, now: now) == .continueTask(workspaceID: "workspace", taskID: taskID, expectedTaskVersion: 7, text: "Add tests"))
    #expect(captured.macID == mac.id)
    #expect(try captured.matches(read: read(), address: address(), grant: original, now: now))
    #expect(try !captured.matches(read: read(), address: address(), grant: grant(scope: String(repeating: "b", count: 64)), now: now))
    #expect(try !captured.matches(read: read(), address: address(), grant: grant(id: UUID()), now: now))
    #expect(try !captured.matches(read: read(), address: address(), grant: grant(status: .revoked), now: now))
    #expect(try !captured.matches(read: read(), address: address(), grant: original, now: now.addingTimeInterval(60)))
    #expect(throws: (any Error).self) { try TaskFollowUp(read: read(), address: ReadAddress(macID: UUID(), query: address().query), grant: original, now: now) }
    #expect(throws: (any Error).self) { try TaskFollowUp(read: read(), address: ReadAddress(macID: mac.id, query: .task(workspaceID: "other", taskID: taskID)), grant: original, now: now) }
  }

  @Test func cachedExpiredAndOversizedInputCannotEstablishFollowUp() throws {
    let grant = try grant()
    var cached = try read()
    cached.isCached = true
    #expect(throws: (any Error).self) { try TaskFollowUp(read: cached, address: address(), grant: grant, now: now) }
    cached = try read()
    cached.generatedAt = now.addingTimeInterval(-60)
    #expect(throws: (any Error).self) { try TaskFollowUp(read: cached, address: address(), grant: grant, now: now) }
    cached.generatedAt = now.addingTimeInterval(31)
    #expect(throws: (any Error).self) { try TaskFollowUp(read: cached, address: address(), grant: grant, now: now) }
    for text in [" ", String(repeating: "🙂", count: 8193)] {
      #expect(throws: (any Error).self) { try TaskFollowUp(read: read(), address: address(), grant: grant, now: now).operation(text: text, read: read(), address: address(), grant: grant, now: now) }
    }
  }

  @Test func composingKeepsOriginalVersionUntilCurrentStateIsExplicitlyAdopted() throws {
    let grant = try grant()
    var context = try TaskFollowUp(read: read(), address: address(), grant: grant, now: now)
    var text = "Add a test"
    let refreshed = try read(version: 10)
    context.observe(read: refreshed, address: address(), grant: grant)
    text += " for the edge case"
    #expect(context.taskVersion == 7 && context.requiresReview)
    #expect(throws: (any Error).self) { try context.operation(text: text, read: refreshed, address: address(), grant: grant, now: now) }
    context = try TaskFollowUp(read: refreshed, address: address(), grant: grant, now: now)
    let sent = try context.operation(text: text, read: refreshed, address: address(), grant: grant, now: now)
    #expect(sent == .continueTask(workspaceID: "workspace", taskID: taskID, expectedTaskVersion: 10, text: "Add a test for the edge case"))
    text = "Another edit"
    #expect(sent == .continueTask(workspaceID: "workspace", taskID: taskID, expectedTaskVersion: 10, text: "Add a test for the edge case"))
  }

  @Test func eligibilityAndOriginChangesStayLatchedEvenWhenOldStateReturns() throws {
    let original = try grant()
    var context = try TaskFollowUp(read: read(), address: address(), grant: original, now: now)
    try context.observe(read: read(availability: "worktreeBusy"), address: address(), grant: original)
    try context.observe(read: read(), address: address(), grant: original)
    #expect(context.requiresReview)
    #expect(throws: (any Error).self) { try context.operation(text: "Draft stays editable", read: read(), address: address(), grant: original, now: now) }
    for changed in try [grant(id: UUID()), grant(scope: String(repeating: "b", count: 64)), grant(status: .revoked)] {
      context = try TaskFollowUp(read: read(), address: address(), grant: original, now: now)
      try context.observe(read: read(), address: address(), grant: changed)
      try context.observe(read: read(), address: address(), grant: original)
      #expect(context.requiresReview && context.taskVersion == 7 && context.macID == mac.id)
    }
    context = try TaskFollowUp(read: read(), address: address(), grant: original, now: now)
    try context.observe(read: read(), address: ReadAddress(macID: UUID(), query: address().query), grant: original)
    #expect(context.requiresReview && context.macID == mac.id)
  }

  @Test func freshnessAndLeaseRenewalKeepTheSameComposingContext() throws {
    let original = try grant()
    var context = try TaskFollowUp(read: read(), address: address(), grant: original, now: now)
    var refreshed = try read()
    let renewed = try grant(expiresAt: 2_000_172_800_000)
    context.observe(read: refreshed, address: address(), grant: renewed)
    #expect(!context.requiresReview)
    #expect(!context.matches(read: refreshed, address: address(), grant: renewed, now: now.addingTimeInterval(120)))
    refreshed.generatedAt = now.addingTimeInterval(120)
    context.observe(read: refreshed, address: address(), grant: renewed)
    #expect(!context.requiresReview)
    #expect(try context.operation(text: "A longer draft", read: refreshed, address: address(), grant: renewed, now: now.addingTimeInterval(120)) ==
      .continueTask(workspaceID: "workspace", taskID: taskID, expectedTaskVersion: 7, text: "A longer draft"))
  }

  @Test(arguments: ["nonInteractive", "terminal", "running", "queued", "automation", "worktreeBusy"])
  func unavailableTasksCannotSubmit(availability: String) throws {
    #expect(throws: (any Error).self) {
      try TaskFollowUp(read: read(availability: availability), address: address(), grant: grant(), now: now)
    }
  }

  @Test func availabilityCannotContradictTerminalStateOrMalformedVersion() throws {
    #expect(throws: (any Error).self) { try read(state: "COMPLETED") }
    #expect(throws: (any Error).self) { try read(version: -1) }
    #expect(throws: (any Error).self) { try read(availability: "readyMaybe") }
  }

  @Test func olderResultsExcludeOnlyTheSameMacAndWorkspaceSnapshot() {
    let result = ReadTaskResult(taskID: taskID, title: "Task", state: "OPEN", turnID: nil, text: "Earlier result", updatedAt: 1, expiresAt: 86_400_000, cardExpiresAt: nil, readyForDelivery: nil, truncated: false)
    let results = ReadTaskResults(version: 1, generatedAt: 2, workspaceID: "workspace", results: [result], truncated: false)
    let task = TaskSummary(id: taskID, macID: mac.id, title: "Task", repository: "sample/app", agent: "Codex", status: .running, currentRequest: "Working", latestResult: nil, updatedAt: now, elapsedSeconds: 1, workspaceID: "workspace")
    #expect(results.excludingSnapshotTasks([task], macID: mac.id).isEmpty)
    #expect(results.excludingSnapshotTasks([task], macID: UUID()) == [result])
    var otherWorkspace = task
    otherWorkspace.workspaceID = "other"
    #expect(results.excludingSnapshotTasks([otherWorkspace], macID: mac.id) == [result])
    #expect(results.excludingSnapshotTasks([], macID: mac.id) == [result])
  }

  private func address() -> ReadAddress {
    ReadAddress(macID: mac.id, query: .task(workspaceID: "workspace", taskID: taskID))
  }

  private func grant(scope: String = String(repeating: "a", count: 64), id: UUID? = nil, status: PairingGrantStatus = .active, expiresAt: Int64 = 2_000_086_400_000) throws -> PairingGrant {
    try PairingGrant(grantID: id ?? grantID, claimID: UUID(), macID: mac.id, accountScope: scope, macName: "Test Mac", macPublicKey: mac.publicIdentity.publicKey,
                     phoneID: phone.id, phoneName: "Test iPhone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: 2_000_000_000_000,
                     expiresAt: expiresAt, revision: 1, status: status)
  }

  private func read(version: Int64 = 7, state: String = "OPEN", availability: String = "available") throws -> ReadViewState {
    let value: [String: Any] = ["version": 1, "generatedAt": 2_000_000_000_000, "workspaceID": "workspace", "taskID": taskID, "title": "Task", "repository": "sample/app", "agent": "Codex",
                                "state": state, "taskVersion": version, "interactive": true, "followUpAvailability": availability, "updatedAt": 2_000_000_000_000,
                                "currentTurn": NSNull(), "latestResult": NSNull(), "queuedInputs": [], "queueTruncated": false, "subagents": [], "subagentsTruncated": false,
                                "decisions": [], "decisionsUnavailable": false, "truncated": false]
    let data = try ReadData.decode(JSONSerialization.data(withJSONObject: value), query: address().query)
    return ReadViewState(data: data, generatedAt: now)
  }
}
