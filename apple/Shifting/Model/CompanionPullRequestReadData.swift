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

protocol ReadPRSection {
  var version: Int { get }
  var generatedAt: Int64 { get }
  var workspaceID: String { get }
  var hostingAccountID: Int64 { get }
  var hostingRepositoryID: Int64 { get }
  var number: Int { get }
  var expectedHead: String { get }
  var validatedAt: Int64? { get }
}

private extension ReadPRSection {
  func validateScope(workspaceID: String, number: Int, expectedHead: String) throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.id(self.workspaceID)
    try ReadBounds.positive(hostingAccountID)
    try ReadBounds.positive(hostingRepositoryID)
    try ReadBounds.prNumber(self.number)
    try ReadBounds.head(self.expectedHead)
    try ReadBounds.optionalTime(validatedAt)
    guard self.workspaceID == workspaceID, self.number == number, self.expectedHead == expectedHead else { throw PairingError.invalidData }
  }
}

func validatePath(_ value: String) throws {
  try ReadBounds.text(value, 2048)
  guard !value.isEmpty, !value.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) else { throw PairingError.invalidData }
}

struct ReadPRDiscussion: Decodable, Equatable, Sendable, ReadPRSection {
  let version: Int
  let generatedAt: Int64
  var workspaceID: String
  var hostingAccountID: Int64
  var hostingRepositoryID: Int64
  let number: Int
  let expectedHead: String
  let validatedAt: Int64?
  let stale: Bool
  let page: Int
  let pageSize: Int
  let events: [ReadPREvent]
  let hasNext: Bool
  let truncated: Bool
  /// Every review thread with all its replies, read with the first page on this iPhone; the files' diffs show them.
  var threads: [ReadPRThread]?

  func validate(workspaceID: String, number: Int, expectedHead: String, page: Int, pageSize: Int) throws {
    try validateScope(workspaceID: workspaceID, number: number, expectedHead: expectedHead)
    guard self.page == page, self.pageSize == pageSize, events.count <= pageSize else { throw PairingError.invalidData }
    try ReadBounds.count(threads ?? [], 100)
    try threads?.forEach { try $0.validate() }
    try ReadBounds.count(events, 50)
    try ReadBounds.unique(events.map(\.id))
    try events.forEach { try $0.validate() }
  }
}

struct ReadPRFiles: Decodable, Equatable, Sendable, ReadPRSection {
  let version: Int
  let generatedAt: Int64
  var workspaceID: String
  var hostingAccountID: Int64
  var hostingRepositoryID: Int64
  let number: Int
  let expectedHead: String
  let validatedAt: Int64?
  let stale: Bool
  let page: Int
  let pageSize: Int
  let files: [ReadPRFile]
  let hasNext: Bool
  let truncated: Bool

  func validate(workspaceID: String, number: Int, expectedHead: String, page: Int, pageSize: Int) throws {
    try validateScope(workspaceID: workspaceID, number: number, expectedHead: expectedHead)
    guard self.page == page, self.pageSize == pageSize, files.count <= pageSize else { throw PairingError.invalidData }
    try ReadBounds.count(files, 50)
    try ReadBounds.unique(files.map(\.path))
    try files.forEach { try $0.validate() }
  }
}

struct ReadPRReview: Decodable, Equatable, Sendable, ReadPRSection {
  let version: Int
  let generatedAt: Int64
  let workspaceID: String
  let hostingAccountID: Int64
  let hostingRepositoryID: Int64
  let number: Int
  let expectedHead: String
  let validatedAt: Int64?
  let stale: Bool
  let page: Int
  let pageSize: Int
  let review: ReadPRReviewSummary?
  let findings: [ReadPRFinding]
  let hasNext: Bool
  let truncated: Bool

  /// The findings the card lists: the open ones, and the ones you posted, which the Mac resolves once sent. One the agent withdrew
  /// or you dismissed stays off it.
  var listed: [ReadPRFinding] {
    findings.filter { $0.state == "OPEN" || ["sending", "posted", "uncertain"].contains($0.draft ?? "") }
  }

  func validate(workspaceID: String, number: Int, expectedHead: String, page: Int, pageSize: Int) throws {
    try validateScope(workspaceID: workspaceID, number: number, expectedHead: expectedHead)
    guard self.page == page, self.pageSize == pageSize, findings.count <= pageSize else { throw PairingError.invalidData }
    try ReadBounds.count(findings, 50)
    try ReadBounds.unique(findings.map(\.id))
    try findings.forEach { try $0.validate() }
    try review?.validate()
    guard review != nil || findings.isEmpty else { throw PairingError.invalidData }
  }
}

struct ReadPRPatch: Decodable, Equatable, Sendable, ReadPRSection {
  let version: Int
  let generatedAt: Int64
  var workspaceID: String
  var hostingAccountID: Int64
  var hostingRepositoryID: Int64
  let number: Int
  let expectedHead: String
  let validatedAt: Int64?
  let stale: Bool
  let path: String
  let patch: String?
  let unavailableReason: String?
  let truncated: Bool

  func validate(workspaceID: String, number: Int, expectedHead: String, path: String) throws {
    try validateScope(workspaceID: workspaceID, number: number, expectedHead: expectedHead)
    try validatePath(self.path)
    guard self.path == path else { throw PairingError.invalidData }
    if let patch {
      try ReadBounds.text(patch, 64 * 1024)
    }
    if let unavailableReason {
      try ReadBounds.text(unavailableReason, 256)
    }
    guard (patch == nil) == (unavailableReason != nil) else { throw PairingError.invalidData }
  }
}

struct ReadPREvent: Decodable, Equatable, Sendable {
  let id: Int64
  let event: String
  let actor: String?
  let at: Int64?
  let body: String
  let thread: ReadPRThread?
  let truncated: Bool
  /// Read from the host on this iPhone only: what a reaction attaches to, and the reactions so far.
  var subject: String?
  var reactions: [HostingReaction]?
  /// Read from the host on this iPhone only: the review it belongs to, its own id on a review.
  var review: String?
  /// Read from the host on this iPhone only: GitHub's word for the author's place in the repository.
  var association: String?
  /// Read from the host on this iPhone only: written by an app's account.
  var bot: Bool?
  /// Read from the host on this iPhone only: the comment's own page, for Copy link and Open on GitHub.
  var url: String?

  fileprivate func validate() throws {
    try ReadBounds.positive(id)
    try ReadBounds.text(event, 100)
    if let actor {
      try ReadBounds.text(actor, 256)
    }
    try ReadBounds.optionalTime(at)
    try ReadBounds.text(body, 4096)
    try thread?.validate()
    if let subject {
      try ReadBounds.text(subject, 256)
    }
    if let association {
      try ReadBounds.text(association, 32)
    }
    if let url {
      try ReadBounds.text(url, 2048)
    }
    guard (reactions?.count ?? 0) <= 8 else { throw PairingError.invalidData }
  }
}

struct ReadPRThread: Decodable, Equatable, Sendable {
  let path: String
  let line: Int?
  let side: String?
  let resolved: Bool
  let outdated: Bool
  let comments: [ReadPRComment]
  let truncated: Bool
  /// The diff from its hunk's header down to the line it is on, read from GitHub on this iPhone.
  var hunk: String?
  /// GitHub's id for it, and whether this iPhone's sign-in may resolve it, or unresolve it once resolved.
  var id: String?
  var canResolve: Bool?
  /// The line it was written on, which names an outdated one's place once `line` is gone.
  var originalLine: Int?
  /// The first of its lines when it covers several, as written.
  var originalStartLine: Int?

  fileprivate func validate() throws {
    try validatePath(path)
    for line in [line, originalLine, originalStartLine].compactMap(\.self) {
      try ReadBounds.prNumber(line)
    }
    if let hunk {
      try ReadBounds.text(hunk, 64 * 1024)
    }
    if let id {
      try ReadBounds.text(id, 256)
    }
    if let side {
      guard ["LEFT", "RIGHT"].contains(side) else { throw PairingError.invalidData }
    }
    try ReadBounds.count(comments, 50)
    try comments.forEach { try $0.validate() }
  }
}

struct ReadPRComment: Decodable, Equatable, Sendable {
  let id: Int64?
  let actor: String
  let at: Int64?
  let body: String
  let truncated: Bool
  /// Read from GitHub on this iPhone only: written by an app's account.
  var bot: Bool?

  fileprivate func validate() throws {
    try ReadBounds.optionalPositive(id)
    try ReadBounds.text(actor, 256)
    try ReadBounds.optionalTime(at)
    try ReadBounds.text(body, 2048)
  }
}

struct ReadPRFile: Decodable, Equatable, Sendable {
  let path: String
  let status: String
  let additions: Int
  let deletions: Int
  let patchAvailable: Bool
  /// Read from GitHub on this iPhone only: whether this sign-in marked it viewed.
  var viewed: Bool?

  fileprivate func validate() throws {
    try validatePath(path)
    try ReadBounds.text(status, 32)
    guard additions >= 0, deletions >= 0 else { throw PairingError.invalidData }
  }
}

struct ReadPRReviewSummary: Decodable, Equatable, Sendable {
  let id: String
  let state: String
  let taskID: String
  let updatedAt: Int64
  let observedHead: String?
  let active: Bool
  let runState: String?

  fileprivate func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(state, 32)
    try ReadBounds.id(taskID)
    guard UUID(uuidString: taskID) != nil else { throw PairingError.invalidData }
    try ReadBounds.time(updatedAt)
    try ReadBounds.head(observedHead)
    if let runState {
      try ReadBounds.text(runState, 32)
    }
  }
}

/// A question you asked about a finding, or the reviewer's answer.
struct ReadPRFindingMessage: Decodable, Equatable, Sendable {
  let mine: Bool
  let text: String
  let at: Int64
}

struct ReadPRFinding: Decodable, Equatable, Sendable {
  let id: String
  let title: String
  let body: String
  let severity: String?
  let state: String
  let validatedHead: String
  let outdated: Bool
  let path: String?
  let side: String?
  let startLine: Int?
  let endLine: Int?
  let truncated: Bool
  /// The first line of code it is about; an older Mac sends none.
  var code: String?
  /// What an ask answers and a dismissal guards, where it stands in your review draft (`included`, `sending`, `posted` or
  /// `uncertain`), and your questions with the reviewer's answers; an older Mac sends none.
  var revision: Int64?
  var version: Int64?
  var draft: String?
  var messages: [ReadPRFindingMessage]?
  var replying: Bool?

  fileprivate func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(body, 8192)
    if let code {
      try ReadBounds.text(code, 512)
    }
    if let draft {
      try ReadBounds.text(draft, 16)
    }
    try ReadBounds.count(messages ?? [], 6)
    try messages?.forEach { try ReadBounds.text($0.text, 4000) }
    if let severity {
      try ReadBounds.text(severity, 32)
    }
    try ReadBounds.text(state, 32)
    try ReadBounds.head(validatedHead)
    if let path {
      try validatePath(path)
      guard let side, ["LEFT", "RIGHT"].contains(side), let startLine, let endLine, startLine > 0, endLine >= startLine else { throw PairingError.invalidData }
    } else {
      guard side == nil, startLine == nil, endLine == nil else { throw PairingError.invalidData }
    }
  }
}
