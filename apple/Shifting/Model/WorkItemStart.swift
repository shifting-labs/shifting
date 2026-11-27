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

/// Capture the named item and its independently changing source before the first asynchronous send.
/// A `prompt` is the user's own first message; nil lets the Mac write the item's usual one.
struct WorkItemStart {
  let macID: UUID
  let operation: RemoteOperation
  private let grant: PairingGrant
  private let prompt: String?

  init(read: ReadViewState, address: ReadAddress, grant: PairingGrant, prompt: String? = nil, now: Date = .now) throws {
    guard !read.isCached, !read.isUnavailable, let generatedAt = read.generatedAt,
          (-30 ..< 60).contains(now.timeIntervalSince(generatedAt)),
          case let .workItem(workspaceID, workItemID) = address.query,
          case let .workItem(detail) = read.data, detail.workspaceID == workspaceID, detail.workItemID == workItemID,
          detail.startAvailability == .available, let source = detail.source,
          address.macID == grant.macID, grant.status == .active,
          grant.expiresAt > Int64(now.timeIntervalSince1970 * 1000)
    else { throw PairingError.invalidData }
    try detail.validate()
    macID = address.macID
    operation = .startWorkItem(workspaceID: workspaceID, workItemID: workItemID, expectedRevision: detail.revision, source: source, prompt: prompt)
    self.grant = grant
    self.prompt = prompt
  }

  func matches(read: ReadViewState, address: ReadAddress, grant current: PairingGrant?, now: Date = .now) -> Bool {
    guard let current, let latest = try? Self(read: read, address: address, grant: current, prompt: prompt, now: now) else { return false }
    return latest.macID == macID && latest.operation == operation
      && current.grantID == grant.grantID && current.macPublicKey == grant.macPublicKey
      && current.phoneID == grant.phoneID && current.phonePublicKey == grant.phonePublicKey && current.accountScope == grant.accountScope
  }
}
