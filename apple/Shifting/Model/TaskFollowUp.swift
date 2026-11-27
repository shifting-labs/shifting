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

/// The draft keeps the state the person began composing against until explicitly replaced.
struct TaskFollowUp {
  let macID: UUID
  let workspaceID: String
  let taskID: String
  let taskVersion: Int64
  private(set) var requiresReview = false
  private let grant: PairingGrant

  init(read: ReadViewState, address: ReadAddress, grant: PairingGrant, now: Date = .now) throws {
    guard !read.isCached, !read.isUnavailable, let generatedAt = read.generatedAt,
          (-30 ..< 60).contains(now.timeIntervalSince(generatedAt)),
          case let .task(workspaceID, taskID) = address.query,
          case let .task(detail) = read.data, detail.workspaceID == workspaceID, detail.taskID == taskID,
          detail.followUpAvailability == .available, detail.interactive, detail.state == "OPEN",
          detail.currentTurn == nil, detail.queuedInputs.isEmpty, !detail.queueTruncated,
          address.macID == grant.macID, grant.status == .active,
          grant.expiresAt > Int64(now.timeIntervalSince1970 * 1000)
    else { throw PairingError.invalidData }
    try detail.validate()
    macID = address.macID
    self.workspaceID = workspaceID
    self.taskID = taskID
    taskVersion = detail.taskVersion
    self.grant = grant
  }

  mutating func observe(read: ReadViewState, address: ReadAddress, grant: PairingGrant?) {
    requiresReview = needsReview(read: read, address: address, grant: grant)
  }

  func needsReview(read: ReadViewState, address: ReadAddress, grant: PairingGrant?) -> Bool {
    requiresReview || !sameContext(read: read, address: address, grant: grant)
  }

  func matches(read: ReadViewState, address: ReadAddress, grant current: PairingGrant?, now: Date = .now) -> Bool {
    guard let current, (try? Self(read: read, address: address, grant: current, now: now)) != nil else { return false }
    return sameContext(read: read, address: address, grant: current)
  }

  private func sameContext(read: ReadViewState, address: ReadAddress, grant current: PairingGrant?) -> Bool {
    guard !read.isUnavailable, let current, current.status == .active,
          address.macID == macID, address.query == .task(workspaceID: workspaceID, taskID: taskID),
          case let .task(detail) = read.data, detail.workspaceID == workspaceID, detail.taskID == taskID,
          detail.taskVersion == taskVersion, detail.followUpAvailability == .available else { return false }
    return current.macID == macID
      && current.grantID == grant.grantID && current.macPublicKey == grant.macPublicKey
      && current.phoneID == grant.phoneID && current.phonePublicKey == grant.phonePublicKey && current.accountScope == grant.accountScope
  }

  func operation(text: String, read: ReadViewState, address: ReadAddress, grant: PairingGrant?, now: Date = .now) throws -> RemoteOperation {
    guard !requiresReview, matches(read: read, address: address, grant: grant, now: now),
          !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, text.utf8.count <= RemoteRequest.maximumTextBytes
    else { throw PairingError.invalidData }
    return .continueTask(workspaceID: workspaceID, taskID: taskID, expectedTaskVersion: taskVersion, text: text)
  }
}
