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
  /// The pull requests and tasks it links, from any repository; nil from a Mac that doesn't send them.
  var links: [ReadWorkItemLink]? = nil
  /// When its issue or ticket closes; nil without a close rule.
  var closing: ReadWorkItemClosing? = nil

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
    try ReadBounds.count(links ?? [], 32)
    try links?.forEach { try $0.validate() }
    try closing?.validate()
    if startAvailability == .available {
      guard source != nil, !isEpic, ["PLANNED", "WORKING"].contains(state), !taskLinks.contains(where: { $0.state == "OPEN" }) else { throw PairingError.invalidData }
    }
  }
}

/// A pull request or task a work item links. Its key is what unlinking names: owner/repo#number, or the task's ID.
struct ReadWorkItemLink: Decodable, Hashable, Sendable {
  enum Kind: String, Decodable, Sendable { case pullRequest = "PULL_REQUEST", task = "TASK" }
  enum State: String, Decodable, Sendable { case working = "WORKING", merged = "MERGED", idle = "IDLE", ended = "ENDED", unknown = "UNKNOWN" }

  let kind: Kind
  let key: String
  let title: String
  let state: State
  /// The state in words, such as Merged or Checks running.
  let status: String

  /// Merged, or a task that finished.
  var isDone: Bool {
    state == .merged || state == .ended
  }

  func validate() throws {
    guard !key.isEmpty else { throw PairingError.invalidData }
    try ReadBounds.text(key, 512)
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(status, 256)
  }
}

/// What a work item could link: pull requests and tasks in every repository, for the Link sheet's search.
struct ReadWorkLinkCandidates: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let search: String
  let candidates: [ReadWorkItemLink]
  let truncated: Bool

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.text(search, 200)
    try ReadBounds.count(candidates, 30)
    try candidates.forEach { try $0.validate() }
  }
}

/// Where a work item's close rule stands: what it closes, whether it asks first, and what it waits on.
struct ReadWorkItemClosing: Decodable, Equatable, Sendable {
  enum Mode: String, Decodable, Sendable { case ask = "ASK", auto = "AUTO" }
  enum Stage: String, Decodable, Sendable { case waiting = "WAITING", ready = "READY", closed = "CLOSED", failed = "FAILED" }

  let mode: Mode
  /// The Jira status a ticket moves to; nil moves it to the first done status.
  let status: String?
  let comment: Bool
  /// A ticket's key or an issue's number.
  let source: String
  let stage: Stage
  let detail: String
  /// Not now was chosen, so nothing asks again until the rule changes.
  let dismissed: Bool

  func validate() throws {
    try ReadBounds.text(source, 256)
    try ReadBounds.text(detail, 2000)
    if let status {
      try ReadBounds.text(status, 256)
    }
  }
}

enum WorkItemStartAvailability: String, Decodable, Sendable {
  case available, terminal, epic, existingTask, sourceAttemptEnded, sourceUnavailable, sourceAmbiguous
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
