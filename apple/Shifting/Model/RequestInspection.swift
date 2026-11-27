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
import ShiftingSync
import Foundation

/// Only identifiers absent from the signed operation are retained locally.
enum RequestInspectionOrigin: Codable, Equatable, Sendable {
  case pullRequest(hostingRepositoryID: Int64, pullRequestID: Int64)
  case taskWorkspace(String)

  func validate(for operation: RemoteOperation) throws {
    switch (self, operation) {
    // Every request sent from a pull request's page: a review started, a finding acted on, a review submitted.
    case let (.pullRequest(repository, request), .startReview), let (.pullRequest(repository, request), .findingAction),
         let (.pullRequest(repository, request), .submitReview):
      guard repository > 0, request > 0 else { throw PairingError.invalidData }
    case let (.taskWorkspace(workspace), .stop(.task)), let (.taskWorkspace(workspace), .steer(.task, _)),
         let (.taskWorkspace(workspace), .replyToDecision):
      try ReadBounds.id(workspace)
    default: throw PairingError.invalidData
    }
  }
}

struct RequestInspection: Codable, Equatable, Sendable {
  let wireHash: String
  let origin: RequestInspectionOrigin

  init(origin: RequestInspectionOrigin, signedRequest: SignedPayload, operation: RemoteOperation) throws {
    try origin.validate(for: operation)
    wireHash = RequestReceipt.hash(of: signedRequest)
    self.origin = origin
  }

  func validate(signedRequest: SignedPayload, operation: RemoteOperation) throws {
    guard wireHash == RequestReceipt.hash(of: signedRequest) else { throw PairingError.invalidData }
    try origin.validate(for: operation)
  }
}

struct RequestReview: Codable, Equatable, Sendable {
  let wireHash: String
  let receiptRevision: Int64?
  let reviewedAt: Int64

  init(entry: OutboxEntry, now: Date) throws {
    guard entry.canReview(now: now) else { throw OutboxError.requestChanged }
    wireHash = RequestReceipt.hash(of: entry.signedRequest)
    receiptRevision = entry.receipt?.revision
    reviewedAt = Int64((now.timeIntervalSince1970 * 1000).rounded())
    try validate(entry: entry)
  }

  func validate(entry: OutboxEntry) throws {
    try ReadBounds.time(reviewedAt)
    guard wireHash == RequestReceipt.hash(of: entry.signedRequest), receiptRevision.map({ $0 >= 1 }) ?? true,
          Double(reviewedAt) / 1000 >= entry.request.createdAt.timeIntervalSince1970 else { throw PairingError.invalidData }
  }
}

extension OutboxEntry {
  func canReview(now: Date = .now) -> Bool {
    [.uncertain, .outcomeUnknown].contains(state(now: now))
  }

  func reviewedAt(now: Date = .now) -> Date? {
    guard canReview(now: now), let review, review.wireHash == RequestReceipt.hash(of: signedRequest),
          review.receiptRevision == receipt?.revision else { return nil }
    return Date(milliseconds: review.reviewedAt)
  }

  func permitsInspection(using grant: PairingGrant?, now: Date = .now) -> Bool {
    guard let grant, grant.status == .active, grant.expiresAt > Int64(now.timeIntervalSince1970 * 1000),
          grant.grantID == grantID, grant.macID == request.destinationMacID, grant.phoneID == request.phoneID,
          grant.accountScope == request.accountScope, grant.macPublicKey == macPublicKey, grant.phonePublicKey == phonePublicKey else { return false }
    return true
  }

  var inspectionQuery: ReadQuery? {
    let query: ReadQuery? = switch request.operation {
    case let .assistantMessage(id, _, _): .messages(conversationID: id, limit: 50)
    case let .startTask(workspace, _):
      if let result = receipt?.result, result.kind == .task, result.workspaceID == workspace, UUID(uuidString: result.id) != nil {
        .task(workspaceID: workspace, taskID: result.id)
      } else {
        .taskResults(workspaceID: workspace)
      }
    case let .startWorkItem(workspace, item, _, _, _): .workItem(workspaceID: workspace, workItemID: item)
    case let .continueTask(workspace, task, _, _): .task(workspaceID: workspace, taskID: task)
    case let .startReview(target, _):
      if case .pullRequest = inspection?.origin {
        .pullRequest(workspaceID: target.workspaceID, number: Int(target.number))
      } else {
        nil
      }
    case let .stop(target), let .steer(target, _):
      switch target {
      case let .assistantReply(conversation, _): .messages(conversationID: conversation, limit: 50)
      case let .task(task, _): taskInspection(task)
      }
    case let .replyToDecision(_, task, _, _, _): taskInspection(task)
    case let .findingAction(target, _, _, _, _, _, _), let .submitReview(target, _, _, _):
      .pullRequest(workspaceID: target.workspaceID, number: Int(target.number))
    case .homeAction: .assistantHome
    case .shareSignIn: nil
    case let .openTask(workspace, task), let .queueTask(workspace, task, _, _), let .sendQueuedNow(workspace, task, _, _), let .removeQueued(workspace, task, _):
      .task(workspaceID: workspace, taskID: task)
    }
    guard let query, (try? query.validate()) != nil else { return nil }
    // The Mac emits canonical lowercase UUIDs; the signed command may use either spelling.
    switch query {
    case let .messages(id, limit):
      guard let uuid = UUID(uuidString: id) else { return nil }
      return .messages(conversationID: uuid.uuidString.lowercased(), limit: limit)
    case let .task(workspace, id):
      guard let uuid = UUID(uuidString: id) else { return nil }
      return .task(workspaceID: workspace, taskID: uuid.uuidString.lowercased())
    default: return query
    }
  }

  private func taskInspection(_ task: String) -> ReadQuery? {
    guard case let .taskWorkspace(workspace) = inspection?.origin else { return nil }
    return .task(workspaceID: workspace, taskID: task)
  }

  /// Display may be stale, but it must still belong to the original pairing and exact source.
  func inspectionData(in read: ReadViewState, now: Date = .now) -> ReadData? {
    guard !read.isUnavailable, permitsInspection(using: read.sourceGrant, now: now), let query = inspectionQuery, let data = read.data else { return nil }
    switch (query, data) {
    case let (.messages(id, _), .messages(value)) where value.conversation.id == id: return data
    case let (.task(workspace, task), .task(value)) where value.workspaceID == workspace && value.taskID == task: return data
    case let (.taskResults(workspace), .taskResults(value)) where value.workspaceID == workspace: return data
    case let (.workItem(workspace, item), .workItem(value)) where value.workspaceID == workspace && value.workItemID == item: return data
    case let (.pullRequest(workspace, number), .pullRequest(value)):
      let target: PullRequestTarget? = switch request.operation {
      case let .startReview(target, _), let .findingAction(target, _, _, _, _, _, _), let .submitReview(target, _, _, _): target
      default: nil
      }
      guard case let .pullRequest(repository, id) = inspection?.origin, let target,
            value.workspaceID == workspace, value.number == number, value.hostingRepositoryID == repository, value.id == id else { return nil }
      return String(value.hostingAccountID) == target.hostingAccountID ? data : nil
    default: return nil
    }
  }
}
