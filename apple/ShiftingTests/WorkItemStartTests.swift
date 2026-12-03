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

struct WorkItemStartTests {
  let now = Date(timeIntervalSince1970: 2_000_000_000)
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let grantID = UUID()
  let taskID = "11111111-1111-4111-8111-111111111111"

  @Test func exactSourceRevisionAndOriginalMacAreFrozenBeforeSend() throws {
    let original = try grant()
    let captured = try WorkItemStart(read: read(), address: address(), grant: original, now: now)
    #expect(captured.operation == .startWorkItem(workspaceID: "workspace", workItemID: "item", expectedRevision: 7, source: .issue(issueID: 123, number: 42, updatedAt: 2_000_000_000_001)))
    #expect(captured.macID == mac.id)
    #expect(try captured.matches(read: read(), address: address(), grant: original, now: now))
    #expect(try !captured.matches(read: read(["revision": 8]), address: address(), grant: original, now: now))
    #expect(try !captured.matches(read: read(["source": ["kind": "issue", "issueID": 123, "number": 42, "updatedAt": 2_000_000_000_002]]), address: address(), grant: original, now: now))
    #expect(try !captured.matches(read: read(["source": ["kind": "local"]]), address: address(), grant: original, now: now))
    #expect(try !captured.matches(read: read(), address: ReadAddress(macID: UUID(), query: address().query), grant: original, now: now))
    #expect(try !captured.matches(read: read(), address: ReadAddress(macID: mac.id, query: .workItem(workspaceID: "other", workItemID: "item")), grant: original, now: now))
  }

  /// Also with words dictated after the title Start begins with, which is there once.
  @Test func anEditedPromptRidesWithTheSameFrozenSource() throws {
    let original = try grant()
    let dictated = try #require(Talk.joined("Show delivery dates.", "What needs me"))
    #expect(dictated == "Show delivery dates. What needs me")
    for prompt in ["Only the cart page", dictated] {
      let captured = try WorkItemStart(read: read(), address: address(), grant: original, prompt: prompt, now: now)
      #expect(captured.operation == .startWorkItem(workspaceID: "workspace", workItemID: "item", expectedRevision: 7,
                                                   source: .issue(issueID: 123, number: 42, updatedAt: 2_000_000_000_001), prompt: prompt))
      #expect(try captured.matches(read: read(), address: address(), grant: original, now: now))
      #expect(try !captured.matches(read: read(["revision": 8]), address: address(), grant: original, now: now))
    }
  }

  @Test func replacedRevokedAndOtherAccountGrantsCannotReceiveCapturedAction() throws {
    let original = try grant()
    let captured = try WorkItemStart(read: read(), address: address(), grant: original, now: now)
    for changed in try [grant(id: UUID()), grant(scope: String(repeating: "b", count: 64)), grant(status: .revoked)] {
      #expect(try !captured.matches(read: read(), address: address(), grant: changed, now: now))
    }
    #expect(try !captured.matches(read: read(), address: address(), grant: nil, now: now))
    #expect(try captured.matches(read: read(), address: address(), grant: grant(expiresAt: 2_000_172_800_000), now: now))
  }

  @Test func cachedUnavailableAndStaleDetailsCannotEstablishStartAuthority() throws {
    let grant = try grant()
    var state = try read()
    state.isCached = true
    #expect(throws: (any Error).self) { try WorkItemStart(read: state, address: address(), grant: grant, now: now) }
    state.isCached = false
    state.isUnavailable = true
    #expect(throws: (any Error).self) { try WorkItemStart(read: state, address: address(), grant: grant, now: now) }
    state.isUnavailable = false
    for age: TimeInterval in [-31, 60] {
      state.generatedAt = now.addingTimeInterval(-age)
      #expect(throws: (any Error).self) { try WorkItemStart(read: state, address: address(), grant: grant, now: now) }
    }
  }

  @Test func shortenedDisplayDoesNotAlterFullSourceAuthority() throws {
    let value = try read(["truncated": true, "sourceTruncated": true, "acceptanceCriteria": "Shortened criteria", "sourceBody": "Shortened source"])
    let captured = try WorkItemStart(read: value, address: address(), grant: grant(), now: now)
    #expect(captured.operation == .startWorkItem(workspaceID: "workspace", workItemID: "item", expectedRevision: 7, source: .issue(issueID: 123, number: 42, updatedAt: 2_000_000_000_001)))
    #expect(throws: (any Error).self) { try read(["source": NSNull()]) }
    #expect(throws: (any Error).self) { try read(["source": ["kind": "issue", "issueID": 123, "number": 42]]) }
  }

  @Test func detailCarriesTheSourceAuthorAndLabels() throws {
    guard case let .workItem(detail) = try read(["author": "jules", "labels": ["bug", "crash"]]).data else { Issue.record("Expected work item"); return }
    #expect(detail.author == "jules" && detail.labels == ["bug", "crash"])
    #expect(throws: (any Error).self) { try read(["labels": Array(repeating: "bug", count: 17)]) }
  }

  @Test func onlyAttemptableLocalItemsStartAgainWithoutReopeningPriorTasks() throws {
    let links: [[String: Any]] = [["taskID": taskID, "title": "Previous task", "state": "COMPLETED"]]
    let local = try read(["source": ["kind": "local"], "taskLinks": links])
    guard case let .workItem(detail) = local.data else { Issue.record("Expected work item"); return }
    #expect(detail.startTitle == "Start new task")
    let captured = try WorkItemStart(read: local, address: address(), grant: grant(), now: now)
    #expect(captured.operation == .startWorkItem(workspaceID: "workspace", workItemID: "item", expectedRevision: 7, source: .local))
    for availability in ["terminal", "epic", "existingTask", "sourceAttemptEnded", "sourceUnavailable", "sourceAmbiguous"] {
      #expect(throws: (any Error).self) { try WorkItemStart(read: read(["startAvailability": availability]), address: address(), grant: grant(), now: now) }
    }
    #expect(throws: (any Error).self) { try read(["taskLinks": [["taskID": taskID, "title": "Running task", "state": "OPEN"]]]) }
    #expect(throws: (any Error).self) { try read(["state": "DONE"]) }
    #expect(throws: (any Error).self) { try read(["isEpic": true]) }
  }

  @Test func externalEpicIdentityNeverBecomesALocalWorkItemRoute() throws {
    for id in ["ISSUE:host:123", "JIRA:cloud:123", "unscoped", "LOCAL:"] {
      guard case let .workItem(detail) = try read(["epicID": id]).data else { Issue.record("Expected work item"); return }
      #expect(detail.localEpicID == nil)
    }
    guard case let .workItem(detail) = try read(["epicID": "LOCAL:parent"]).data else { Issue.record("Expected work item"); return }
    #expect(detail.localEpicID == "parent")
  }

  @Test func detailRejectsWrongBindingMalformedLinksAndOversizedText() throws {
    for change: [String: Any] in [
      ["workspaceID": "other"], ["workItemID": "other"], ["revision": -1], ["state": "unknown"], ["startAvailability": "maybe"],
      ["acceptanceCriteria": String(repeating: "🙂", count: 4097)], ["sourceBody": String(repeating: "a", count: 16385)],
      ["taskLinks": [["taskID": "not-a-task", "title": "Task", "state": "OPEN"]]],
      ["pullRequestLinks": [["hostingAccountID": 1, "hostingRepositoryID": 0, "number": 42, "title": "PR"]]],
      ["blockedBy": ["duplicate", "duplicate"]], ["contextLinks": Array(repeating: ["workItemID": "item", "title": "Context"], count: 17)],
    ] {
      #expect(throws: (any Error).self) { try read(change) }
    }
  }

  private func address() -> ReadAddress {
    ReadAddress(macID: mac.id, query: .workItem(workspaceID: "workspace", workItemID: "item"))
  }

  private func grant(scope: String = String(repeating: "a", count: 64), id: UUID? = nil, status: PairingGrantStatus = .active, expiresAt: Int64 = 2_000_086_400_000) throws -> PairingGrant {
    try PairingGrant(grantID: id ?? grantID, claimID: UUID(), macID: mac.id, accountScope: scope, macName: "Test Mac", macPublicKey: mac.publicIdentity.publicKey,
                     phoneID: phone.id, phoneName: "Test iPhone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: 2_000_000_000_000,
                     expiresAt: expiresAt, revision: 1, status: status)
  }

  private func read(_ changes: [String: Any] = [:]) throws -> ReadViewState {
    var value: [String: Any] = ["version": 1, "generatedAt": 2_000_000_000_000, "workspaceID": "workspace", "workItemID": "item", "title": "Improve search", "kind": "DEVELOP",
                                "state": "PLANNED", "priority": "NORMAL", "revision": 7, "updatedAt": 2_000_000_000_000,
                                "acceptanceCriteria": "Search accepts keyboard input", "completionRule": "MERGED_DELIVERY", "isEpic": false,
                                "source": ["kind": "issue", "issueID": 123, "number": 42, "updatedAt": 2_000_000_000_001],
                                "sourceLabel": "Issue #42", "sourceTitle": "Improve search", "sourceBody": "Make the change", "sourceTruncated": false, "author": NSNull(), "labels": [],
                                "startAvailability": "available", "taskLinks": [], "pullRequestLinks": [], "contextLinks": [], "epicID": NSNull(), "blockedBy": [], "truncated": false]
    value.merge(changes) { _, new in new }
    return try ReadViewState(data: ReadData.decode(JSONSerialization.data(withJSONObject: value), query: address().query), generatedAt: now)
  }
}
