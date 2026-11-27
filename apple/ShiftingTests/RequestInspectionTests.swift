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
import ShiftingSync
import Foundation
import Testing

struct RequestInspectionTests {
  let f = PRDetailFixture()

  private func entry(_ operation: RemoteOperation, origin: RequestInspectionOrigin? = nil) throws -> OutboxEntry {
    let request = try RemoteRequest(requestID: UUID(), phoneID: f.phone.id, destinationMacID: f.mac.id, accountScope: f.scope,
                                    createdAt: f.now, expiresAt: f.now.addingTimeInterval(300), operation: operation)
    let signed = try f.phone.sign(request: request, grantID: f.grantID)
    let inspection = try origin.map { try RequestInspection(origin: $0, signedRequest: signed, operation: operation) }
    return try OutboxEntry(signedRequest: signed, macPublicKey: f.mac.publicIdentity.publicKey, phonePublicKey: f.phone.publicIdentity.publicKey,
                           delivery: .cloudSubmitted, inspection: inspection)
  }

  @Test func lostPRResultStillInspectsOnlyTheOriginallyViewedRepositoryAndPR() throws {
    let context = try PullRequestActionContext(read: f.read(), request: f.request(), grant: f.grant(), requiresWrite: true, now: f.now)
    let saved = try entry(.startReview(target: context.target, commits: []), origin: context.inspectionOrigin)
    let restored = try JSONDecoder().decode(OutboxEntry.self, from: JSONEncoder().encode(saved))
    #expect(restored.inspection == saved.inspection && restored.signedRequest == saved.signedRequest)
    #expect(restored.receipt == nil)
    #expect(restored.originalPullRequestNumber == 12 && restored.originalInput == nil)
    #expect(restored.inspectionQuery == .pullRequest(workspaceID: "workspace", number: 12))
    var read = try f.read()
    read.sourceGrant = try f.grant()
    #expect(restored.inspectionData(in: read, now: f.now) == read.data)
    read.isCached = true
    #expect(restored.inspectionData(in: read, now: f.now) == read.data)
    read = try f.read(["expectedHead": String(repeating: "d", count: 40), "state": "closed"])
    read.sourceGrant = try f.grant()
    #expect(restored.inspectionData(in: read, now: f.now) == read.data)
    for changes: [String: Any] in [
      ["id": 99], ["id": NSNull()], ["hostingRepositoryID": 99], ["hostingAccountID": 99],
    ] {
      read = try f.read(changes.merging(["linkedTask": NSNull(), "privateReview": NSNull()]) { old, _ in old })
      read.sourceGrant = try f.grant()
      #expect(restored.inspectionData(in: read, now: f.now) == nil)
    }
    #expect(try entry(.startReview(target: context.target, commits: [])).inspectionQuery == nil)
  }

  @Test func inspectionRequiresOriginalMacAccountGrantAndKeys() throws {
    let saved = try entry(.continueTask(workspaceID: "workspace", taskID: f.taskID, expectedTaskVersion: 1, text: "Continue"))
    #expect(try saved.permitsInspection(using: f.grant(), now: f.now))
    #expect(!saved.permitsInspection(using: nil, now: f.now))
    for grant in try [f.grant(id: UUID()), f.grant(scope: String(repeating: "b", count: 64)), f.grant(status: .revoked)] {
      #expect(!saved.permitsInspection(using: grant, now: f.now))
    }
    #expect(try !saved.permitsInspection(using: f.grant(expiresAt: f.milliseconds + 1), now: f.now.addingTimeInterval(1)))
    let other = PRDetailFixture(now: f.now)
    #expect(try !saved.permitsInspection(using: other.grant(), now: f.now))
  }

  @Test func knownSourcesComeFromSignedOperationsAndMissingTaskWorkspaceNeverGuesses() throws {
    let conversation = UUID().uuidString
    #expect(try entry(.assistantMessage(conversationID: conversation, text: "Check the task")).inspectionQuery == .messages(conversationID: conversation.lowercased(), limit: 50))
    #expect(try entry(.continueTask(workspaceID: "workspace", taskID: f.taskID, expectedTaskVersion: 2, text: "Continue")).inspectionQuery
      == .task(workspaceID: "workspace", taskID: f.taskID))
    #expect(try entry(.startWorkItem(workspaceID: "workspace", workItemID: "item", expectedRevision: 2, source: .local)).inspectionQuery
      == .workItem(workspaceID: "workspace", workItemID: "item"))
    #expect(try entry(.startTask(workspaceID: "workspace", prompt: "Start")).inspectionQuery == .taskResults(workspaceID: "workspace"))
    #expect(try entry(.startTask(workspaceID: "workspace", prompt: "Start")).originalInput == "Start")
    let stopped = RemoteOperation.stop(target: .task(taskID: f.taskID, turnID: UUID().uuidString))
    #expect(try entry(stopped).inspectionQuery == nil)
    #expect(try entry(stopped, origin: .taskWorkspace("workspace")).inspectionQuery == .task(workspaceID: "workspace", taskID: f.taskID))
    let answer = RemoteOperation.replyToDecision(decisionID: UUID().uuidString, taskID: f.taskID, turnID: UUID().uuidString,
                                                 sourceDeadline: f.milliseconds + 300_000, answer: .approval(decision: .allowOnce))
    #expect(try entry(answer, origin: .taskWorkspace("workspace")).inspectionQuery == .task(workspaceID: "workspace", taskID: f.taskID))
  }

  /// A finding's action and a review submitted from a pull request's page are saved with that page, as a review started there
  /// is, and open it again from Requests.
  @Test func findingActionsAndReviewsFromAPullRequestPageKeepThatPage() throws {
    let context = try PullRequestActionContext(read: f.read(), request: f.request(), grant: f.grant(), requiresWrite: false, now: f.now)
    let operations: [RemoteOperation] = [
      .findingAction(target: context.target, reviewID: "review", findingID: "finding", action: "ask", revision: 1, version: 1, text: "Is this real?"),
      .submitReview(target: context.target, reviewID: "review", event: "COMMENT", body: nil),
    ]
    for operation in operations {
      let saved = try entry(operation, origin: context.inspectionOrigin)
      var read = try f.read()
      read.sourceGrant = try f.grant()
      #expect(saved.inspectionData(in: read, now: f.now) == read.data)
    }
  }

  @Test func originMustFitItsOperationAndCannotMoveBetweenSignedRequests() throws {
    let context = try PullRequestActionContext(read: f.read(), request: f.request(), grant: f.grant(), requiresWrite: false, now: f.now)
    let saved = try entry(.startReview(target: context.target, commits: []), origin: context.inspectionOrigin)
    let other = try entry(.startReview(target: context.target, commits: []))
    #expect(throws: (any Error).self) {
      try OutboxEntry(signedRequest: other.signedRequest, macPublicKey: other.macPublicKey, phonePublicKey: other.phonePublicKey, inspection: saved.inspection)
    }
    #expect(throws: (any Error).self) { try entry(.startTask(workspaceID: "workspace", prompt: "Start"), origin: context.inspectionOrigin) }
    #expect(throws: (any Error).self) { try entry(.startReview(target: context.target, commits: []), origin: .pullRequest(hostingRepositoryID: -1, pullRequestID: 1)) }
    #expect(throws: (any Error).self) { try entry(.stop(target: .task(taskID: f.taskID, turnID: UUID().uuidString)), origin: .taskWorkspace(String(repeating: "x", count: 257))) }
  }

  @Test func inspectionCanonicalizesUUIDsWithoutChangingTheSignedOperation() throws {
    let id = "ABCDEFAB-CDEF-4ABC-8DEF-ABCDEFABCDEF"
    for operation in [RemoteOperation.assistantMessage(conversationID: id, text: "Check"), .stop(target: .assistantReply(conversationID: id, replyID: "reply")),
                      .steer(target: .assistantReply(conversationID: id, replyID: "reply"), text: "Check")]
    {
      let saved = try entry(operation)
      let hash = RequestReceipt.hash(of: saved.signedRequest)
      #expect(saved.inspectionQuery == .messages(conversationID: id.lowercased(), limit: 50))
      #expect(saved.request.operation == operation && RequestReceipt.hash(of: saved.signedRequest) == hash)
    }
    for operation in [RemoteOperation.stop(target: .task(taskID: id, turnID: "turn")), .steer(target: .task(taskID: id, turnID: "turn"), text: "Check")] {
      let saved = try entry(operation, origin: .taskWorkspace("Workspace"))
      #expect(saved.inspectionQuery == .task(workspaceID: "Workspace", taskID: id.lowercased()))
      #expect(saved.request.operation == operation)
    }
    let continued = RemoteOperation.continueTask(workspaceID: "Workspace", taskID: id, expectedTaskVersion: 1, text: "Continue")
    #expect(try entry(continued).inspectionQuery == .task(workspaceID: "Workspace", taskID: id.lowercased()))
  }

  @Test func unavailableOrOtherPairingReadCannotReturnPreviouslyMatchedContent() throws {
    let context = try PullRequestActionContext(read: f.read(), request: f.request(), grant: f.grant(), requiresWrite: true, now: f.now)
    let saved = try entry(.startReview(target: context.target, commits: []), origin: context.inspectionOrigin)
    var read = try f.read()
    #expect(saved.inspectionData(in: read, now: f.now) == nil)
    read.sourceGrant = try f.grant(id: UUID())
    #expect(saved.inspectionData(in: read, now: f.now) == nil)
    read.sourceGrant = try f.grant()
    read.isUnavailable = true
    #expect(saved.inspectionData(in: read, now: f.now) == nil)
  }
}
