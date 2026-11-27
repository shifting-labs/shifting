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

struct ReadWorkItemDetail: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let workspaceID: String
  let workItemID: String
  let title: String
  let kind: String
  let state: String
  let priority: String
  let revision: Int64
  let updatedAt: Int64
  let acceptanceCriteria: String
  let completionRule: String
  let isEpic: Bool
  let source: WorkItemSource?
  let sourceLabel: String
  let sourceTitle: String
  let sourceBody: String
  let sourceTruncated: Bool
  /// Who opened the source issue, when the Mac has it stored.
  let author: String?
  let labels: [String]
  let startAvailability: WorkItemStartAvailability
  let taskLinks: [ReadWorkItemTask]
  let pullRequestLinks: [ReadWorkItemPullRequest]
  let contextLinks: [ReadWorkItemContext]
  let epicID: String?
  let blockedBy: [String]
  let truncated: Bool

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.id(workspaceID)
    try ReadBounds.id(workItemID)
    try ReadBounds.text(title, 2000)
    guard ["LEARN", "INVESTIGATE", "DEVELOP"].contains(kind), ["PLANNED", "WORKING", "DONE", "DROPPED"].contains(state),
          ["HIGH", "NORMAL", "LOW"].contains(priority), revision >= 0,
          ["MERGED_DELIVERY", "ACCEPTED_RESULT"].contains(completionRule) else { throw PairingError.invalidData }
    try ReadBounds.time(updatedAt)
    try ReadBounds.text(acceptanceCriteria, 16 * 1024)
    try source?.validate()
    try ReadBounds.text(sourceLabel, 256)
    try ReadBounds.text(sourceTitle, 2000)
    try ReadBounds.text(sourceBody, 16 * 1024)
    if let author {
      try ReadBounds.text(author, 256)
    }
    try ReadBounds.count(labels, 16)
    try labels.forEach { try ReadBounds.text($0, 256) }
    try ReadBounds.count(taskLinks, 32)
    try ReadBounds.count(pullRequestLinks, 32)
    try ReadBounds.count(contextLinks, 16)
    try ReadBounds.count(blockedBy, 16)
    try ReadBounds.unique(taskLinks.map(\.taskID))
    try ReadBounds.unique(pullRequestLinks.map(\.id))
    try ReadBounds.unique(contextLinks.map(\.workItemID))
    try ReadBounds.unique(blockedBy)
    try taskLinks.forEach { try $0.validate() }
    try pullRequestLinks.forEach { try $0.validate() }
    try contextLinks.forEach { try ReadBounds.id($0.workItemID); try ReadBounds.text($0.title, 2000) }
    try blockedBy.forEach(ReadBounds.id)
    if let epicID {
      try ReadBounds.id(epicID)
    }
    if startAvailability == .available {
      guard source != nil, !isEpic, ["PLANNED", "WORKING"].contains(state), !taskLinks.contains(where: { $0.state == "OPEN" }) else { throw PairingError.invalidData }
    }
  }

  var startTitle: String {
    source == .local && !taskLinks.isEmpty ? "Start new task" : "Start task"
  }

  var localEpicID: String? {
    guard let epicID, epicID.hasPrefix("LOCAL:"), epicID.count > 6 else { return nil }
    return String(epicID.dropFirst(6))
  }
}

enum WorkItemStartAvailability: String, Decodable, Sendable {
  case available, terminal, epic, existingTask, sourceAttemptEnded, sourceUnavailable, sourceAmbiguous

  var explanation: String {
    switch self {
    case .available: "The Mac uses this item's full context and saved task settings."
    case .terminal: "This work item is done or dropped and cannot start a task."
    case .epic: "Open one of this Epic's work items to start its task."
    case .existingTask: "A linked task is already open. Continue that task instead of starting another."
    case .sourceAttemptEnded: "The source already has a finalized task. Start a replacement from your Mac."
    case .sourceUnavailable: "The source is unavailable or needs attention on your Mac."
    case .sourceAmbiguous: "This item has more than one possible source. Resolve its source on your Mac."
    }
  }
}

struct ReadWorkItemTask: Decodable, Equatable, Sendable {
  let taskID: String
  let title: String
  let state: String

  fileprivate func validate() throws {
    guard UUID(uuidString: taskID) != nil, ["OPEN", "COMPLETED", "FAILED"].contains(state) else { throw PairingError.invalidData }
    try ReadBounds.text(title, 2000)
  }
}

struct ReadWorkItemPullRequest: Decodable, Equatable, Sendable, Identifiable {
  let hostingAccountID: Int64
  let hostingRepositoryID: Int64
  let number: Int
  let title: String
  var id: String {
    "\(hostingAccountID)/\(hostingRepositoryID)/\(number)"
  }

  fileprivate func validate() throws {
    try ReadBounds.positive(hostingAccountID)
    try ReadBounds.positive(hostingRepositoryID)
    try ReadBounds.prNumber(number)
    try ReadBounds.text(title, 2000)
  }
}

struct ReadWorkItemContext: Decodable, Equatable, Sendable {
  let workItemID: String
  let title: String
}
