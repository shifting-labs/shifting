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
import ByteQuaySync
import Foundation

/// Added only by the explicit action on a verified PR detail, never inferred from history.
struct AssistantPRAttachment: Equatable {
  let macID: UUID
  let accountScope: String
  let repository: String
  let title: String
  let target: PullRequestTarget
  let attachedAt: Date

  init(macID: UUID, accountScope: String, detail: ReadPullRequestDetail, workspace: ReadWorkspace, now: Date = .now) throws {
    guard detail.workspaceID == workspace.id, workspace.hostingAccountID == detail.hostingAccountID,
          workspace.hostingRepositoryID == detail.hostingRepositoryID, workspace.provider == detail.provider,
          workspace.serverHost.caseInsensitiveCompare(detail.serverHost) == .orderedSame,
          !detail.stale, let head = detail.expectedHead,
          (-30 ... 300).contains(now.timeIntervalSince1970 - Double(detail.validatedAt) / 1000) else { throw PairingError.invalidData }
    self.macID = macID
    self.accountScope = accountScope
    repository = workspace.repository
    title = detail.title
    target = PullRequestTarget(workspaceID: workspace.id, hostingAccountID: String(detail.hostingAccountID), number: Int64(detail.number), expectedHead: head)
    attachedAt = now
  }

  func context(macID: UUID, accountScope: String, now: Date = .now) throws -> AssistantContext {
    guard self.macID == macID else { throw PairingError.wrongDevice }
    guard self.accountScope == accountScope else { throw PairingError.wrongAccount }
    guard (0 ..< 300).contains(now.timeIntervalSince(attachedAt)) else { throw PairingError.expired }
    let reference = "pr:\(repository)#\(target.number)"
    return AssistantContext(visible: [reference], onScreen: reference, observedPullRequests: [target])
  }
}
