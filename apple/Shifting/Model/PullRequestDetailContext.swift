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

struct ReadPullRequestTaskLink: Decodable, Equatable, Sendable {
  let workspaceID: String
  let hostingAccountID: Int64
  let hostingRepositoryID: Int64
  let number: Int
  let taskID: String
  let title: String
  let state: String

  func validate(detail: ReadPullRequestDetail) throws {
    guard workspaceID == detail.workspaceID, hostingAccountID == detail.hostingAccountID,
          hostingRepositoryID == detail.hostingRepositoryID, number == detail.number,
          UUID(uuidString: taskID) != nil, ["OPEN", "COMPLETED", "FAILED"].contains(state) else { throw PairingError.invalidData }
    try ReadBounds.text(title, 2000)
  }
}

struct ReadPullRequestReviewLink: Decodable, Hashable, Sendable {
  let workspaceID: String
  let hostingAccountID: Int64
  let hostingRepositoryID: Int64
  let number: Int
  let reviewID: String
  let taskID: String
  let state: String
  let observedHead: String?
  let updatedAt: Int64

  func validate(detail: ReadPullRequestDetail) throws {
    guard workspaceID == detail.workspaceID, hostingAccountID == detail.hostingAccountID,
          hostingRepositoryID == detail.hostingRepositoryID, number == detail.number,
          UUID(uuidString: taskID) != nil, state == "OPEN" else { throw PairingError.invalidData }
    try ReadBounds.id(reviewID)
    try ReadBounds.head(observedHead)
    try ReadBounds.time(updatedAt)
  }

  func matches(_ read: ReadPRReview) -> Bool {
    read.workspaceID == workspaceID && read.hostingAccountID == hostingAccountID
      && read.hostingRepositoryID == hostingRepositoryID && read.number == number
      && read.review?.id == reviewID && read.review?.taskID == taskID
  }
}

extension ReadPullRequestDetail {
  func matches(_ request: PullRequestSummary) -> Bool {
    shows(request) && String(hostingAccountID) == request.hostingAccountID
  }

  /// Whether the request's page shows it. One opened while its Mac's repository list is read again, as after something is deleted
  /// there, has no account yet, which only this read can give; acting on it still needs `matches`.
  func shows(_ request: PullRequestSummary) -> Bool {
    id.map(String.init) == request.id && workspaceID == request.workspaceID && number == request.number
      && ["", String(hostingAccountID)].contains(request.hostingAccountID)
      && provider == request.provider && serverHost.caseInsensitiveCompare(request.serverHost) == .orderedSame
  }
}

/// A confirmation keeps its displayed head and pairing even if a background read changes the screen.
struct PullRequestActionContext {
  let macID: UUID
  let target: PullRequestTarget
  let inspectionOrigin: RequestInspectionOrigin
  private let hostingRepositoryID: Int64
  private let draft: Bool
  private let grant: PairingGrant
  private let requiresWrite: Bool
  /// Deleting a merged pull request's branch acts on a merged one; everything else needs it open.
  private let merged: Bool

  init(read: ReadViewState, request: PullRequestSummary, grant: PairingGrant, requiresWrite: Bool, merged: Bool = false, now: Date = .now) throws {
    guard !read.isCached, !read.isUnavailable, let generatedAt = read.generatedAt,
          (-30 ..< 60).contains(now.timeIntervalSince(generatedAt)),
          case let .pullRequest(detail) = read.data, detail.matches(request), let pullRequestID = detail.id,
          detail.state.uppercased() == (merged ? "MERGED" : "OPEN"), !detail.stale, let head = detail.expectedHead,
          (-30 ..< 300).contains(now.timeIntervalSince1970 - Double(detail.validatedAt) / 1000),
          request.macID == grant.macID, grant.status == .active, grant.expiresAt > Int64(now.timeIntervalSince1970 * 1000)
    else { throw PairingError.invalidData }
    if requiresWrite {
      guard detail.viewerCanWrite == true, let checked = detail.permissionsValidatedAt,
            (-30 ..< 300).contains(now.timeIntervalSince1970 - Double(checked) / 1000) else { throw PairingError.invalidData }
    }
    macID = request.macID
    target = PullRequestTarget(workspaceID: detail.workspaceID, hostingAccountID: String(detail.hostingAccountID), number: Int64(detail.number), expectedHead: head)
    hostingRepositoryID = detail.hostingRepositoryID
    inspectionOrigin = .pullRequest(hostingRepositoryID: detail.hostingRepositoryID, pullRequestID: pullRequestID)
    draft = detail.draft
    self.grant = grant
    self.requiresWrite = requiresWrite
    self.merged = merged
  }

  func matches(read: ReadViewState, request: PullRequestSummary, grant current: PairingGrant?, now: Date = .now) -> Bool {
    guard let current, let latest = try? Self(read: read, request: request, grant: current, requiresWrite: requiresWrite, merged: merged, now: now) else { return false }
    return latest.macID == macID && latest.target == target && latest.hostingRepositoryID == hostingRepositoryID && latest.draft == draft
      && current.grantID == grant.grantID && current.macPublicKey == grant.macPublicKey
      && current.phoneID == grant.phoneID && current.phonePublicKey == grant.phonePublicKey && current.accountScope == grant.accountScope
  }
}
