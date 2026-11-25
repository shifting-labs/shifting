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

struct ReadTaskDetail: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let workspaceID: String
  let taskID: String
  let title: String
  let repository: String
  let agent: String
  let state: String
  let taskVersion: Int64
  let interactive: Bool
  let followUpAvailability: TaskFollowUpAvailability
  let updatedAt: Int64
  let originalRequest: ReadTaskOriginalRequest?
  let currentTurn: ReadTaskCurrentTurn?
  var latestResult: ReadTaskLatestResult?
  let queuedInputs: [ReadTaskQueuedInput]
  let queueTruncated: Bool
  let subagents: [ReadTaskSubagent]
  let subagentsTruncated: Bool
  let decisions: [ReadTaskDecision]
  let decisionsUnavailable: Bool
  let truncated: Bool

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.id(workspaceID)
    try taskUUID(taskID)
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(repository, 1600)
    try ReadBounds.text(agent, 64)
    try ReadBounds.text(state, 32)
    guard taskVersion >= 0 else { throw PairingError.invalidData }
    if followUpAvailability == .available {
      guard interactive, state == "OPEN", currentTurn == nil, queuedInputs.isEmpty, !queueTruncated else { throw PairingError.invalidData }
    }
    try ReadBounds.time(updatedAt)
    if let originalRequest {
      try taskUUID(originalRequest.turnID)
      try ReadBounds.text(originalRequest.text, 16 * 1024)
      guard !originalRequest.truncated || truncated else { throw PairingError.invalidData }
      if let label = originalRequest.label {
        try ReadBounds.text(label.action, 100)
        try ReadBounds.text(label.topic, 512)
      }
    }
    try currentTurn?.validate()
    if let currentTurn {
      guard state == "OPEN", !currentTurn.planTruncated || truncated, !currentTurn.subagentsTruncated || truncated, currentTurn.request?.truncated != true || truncated else { throw PairingError.invalidData }
    }
    try latestResult?.validate()
    try ReadBounds.count(queuedInputs, 32)
    try ReadBounds.count(subagents, 32)
    try ReadBounds.count(decisions, 16)
    try ReadBounds.unique(queuedInputs.map(\.id))
    try ReadBounds.unique(subagents.map(\.id))
    try ReadBounds.unique(decisions.map(\.decisionID))
    try queuedInputs.forEach { try $0.validate() }
    try subagents.forEach { try $0.validate() }
    for decision in decisions {
      try decision.validate()
      guard decision.taskID == taskID, decision.turnID == currentTurn?.turnID, decision.sourceDeadline > generatedAt else { throw PairingError.invalidData }
    }
  }
}

enum TaskFollowUpAvailability: String, Decodable, Sendable {
  case available, nonInteractive, terminal, running, queued, automation, worktreeBusy

  var explanation: String {
    switch self {
    case .available: "Send another message using this task's existing working copy and settings."
    case .nonInteractive: "This task is managed by another workflow and cannot accept a follow-up here."
    case .terminal: "This task has been finalized. Start a new task for further work."
    case .running: "A turn is still running. Use guidance for the current turn."
    case .queued: "This task has queued input. Check its queue on the Mac before sending another message."
    case .automation: "Task automation is still running. Wait for it to finish before sending another message."
    case .worktreeBusy: "The working copy is busy or needs attention on the Mac."
    }
  }
}

struct ReadTaskCurrentTurn: Decodable, Equatable, Sendable {
  let turnID: String
  let state: String
  let createdAt: Int64
  let startedAt: Int64?
  let elapsedMilliseconds: Int64
  let cancellationRequested: Bool
  let request: ReadTaskCurrentRequest?
  let plan: [ReadTaskPlanStep]?
  let planTruncated: Bool
  let subagents: [ReadTaskCurrentSubagent]?
  let subagentsTruncated: Bool
  /// Its newest steps, newest first, as titles only; a Mac from before steps sends none.
  var activity: [ReadTaskActivityStep]?
  /// How many steps the turn has taken, of which `activity` is the newest.
  var activityCount: Int?

  fileprivate func validate() throws {
    try taskUUID(turnID)
    if let activity {
      try ReadBounds.count(activity, 8)
      guard (activityCount ?? 0) >= activity.count else { throw PairingError.invalidData }
      for step in activity {
        try ReadBounds.text(step.target, 300)
        try ReadBounds.time(step.at)
      }
    }
    guard ["ACCEPTED", "RUNNING"].contains(state), !planTruncated || plan != nil, !subagentsTruncated || subagents != nil else { throw PairingError.invalidData }
    try ReadBounds.time(createdAt)
    try ReadBounds.optionalTime(startedAt)
    try ReadBounds.time(elapsedMilliseconds)
    if let request {
      try ReadBounds.text(request.text, 16 * 1024)
    }
    if let subagents {
      try ReadBounds.count(subagents, 32)
      try ReadBounds.unique(subagents.map(\.id))
      for child in subagents {
        try ReadBounds.id(child.id)
        if let parentID = child.parentID {
          try ReadBounds.id(parentID)
          guard parentID != child.id else { throw PairingError.invalidData }
        }
        try ReadBounds.text(child.label, 2000)
        try ReadBounds.time(child.observedAt)
      }
    }
    if let plan {
      try ReadBounds.count(plan, 32)
      try plan.forEach { try ReadBounds.text($0.text, 2000) }
    }
  }
}

struct ReadTaskCurrentSubagent: Decodable, Equatable, Sendable {
  let id: String
  let parentID: String?
  let label: String
  let state: State
  let observedAt: Int64

  enum State: String, Decodable, Sendable {
    case running = "RUNNING"
    case completed = "COMPLETED"
    case failed = "FAILED"
    case stopped = "STOPPED"
    case unknown = "UNKNOWN"

    var label: String {
      switch self {
      case .running: "Running"
      case .completed: "Completed"
      case .failed: "Failed"
      case .stopped: "Stopped"
      case .unknown: "Status unknown"
      }
    }
  }
}

struct ReadTaskOriginalRequest: Decodable, Equatable, Sendable {
  let turnID: String
  let text: String
  let truncated: Bool
  /// How the Mac names a request it generated, such as a review or a conflict fix; nil for the user's own words.
  let label: Label?

  struct Label: Decodable, Equatable, Sendable {
    let action: String
    let topic: String
  }
}

struct ReadTaskCurrentRequest: Decodable, Equatable, Sendable {
  let kind: Kind
  let text: String
  let truncated: Bool

  enum Kind: String, Decodable, Sendable {
    case turn, steer

    var label: String {
      switch self {
      case .turn: "Turn’s initial request"
      case .steer: "Latest delivered guidance"
      }
    }
  }
}

/// One step of a running turn as the Mac names it: what the agent read, searched, edited or ran, never its output.
struct ReadTaskActivityStep: Decodable, Equatable, Sendable {
  enum Kind: String, Decodable, Sendable {
    case read, list, search, edit, add, delete, rename, run, tool
  }

  enum State: String, Decodable, Sendable {
    case running, done, failed
  }

  let kind: Kind
  let target: String
  let state: State
  let at: Int64

  /// "Reading" while it runs, "Read" once done, as the design's activity rows say it.
  var verb: String {
    let (now, done) = switch kind {
    case .read: (String(localized: "Reading"), String(localized: "Read"))
    case .list: (String(localized: "Listing"), String(localized: "Listed"))
    case .search: (String(localized: "Searching"), String(localized: "Searched"))
    case .edit: (String(localized: "Editing"), String(localized: "Edited"))
    case .add: (String(localized: "Adding"), String(localized: "Added"))
    case .delete: (String(localized: "Deleting"), String(localized: "Deleted"))
    case .rename: (String(localized: "Renaming"), String(localized: "Renamed"))
    case .run: (String(localized: "Running"), String(localized: "Ran"))
    case .tool: (String(localized: "Using"), String(localized: "Used"))
    }
    return state == .running ? now : done
  }

  var icon: String {
    switch kind {
    case .read: "file-text"
    case .list: "folder-open"
    case .search: "search"
    case .edit, .add, .delete, .rename: "file-pen-line"
    case .run: "square-terminal"
    case .tool: "wrench"
    }
  }

  /// One line for a card: "Reading IndexWriter.java", "Running mvn test"; a file shows by its name.
  var title: String {
    // A tool that said what it did reads as that line, such as "Read Foo.java · lines 1–40".
    if kind == .tool, !target.isEmpty {
      return target
    }
    let name = switch kind {
    case .read, .edit, .add, .delete, .rename: (target as NSString).lastPathComponent
    default: target
    }
    return "\(verb) \(name.isEmpty ? target : name)"
  }
}

struct ReadTaskPlanStep: Decodable, Equatable, Sendable {
  let text: String
  let state: State

  enum State: String, Decodable, Sendable {
    case pending = "PENDING"
    case inProgress = "IN_PROGRESS"
    case completed = "COMPLETED"

    var label: String {
      switch self {
      case .pending: "Pending"
      case .inProgress: "In progress"
      case .completed: "Completed"
      }
    }
  }
}

struct ReadTaskLatestResult: Decodable, Equatable, Sendable {
  let turnID: String?
  let text: String
  let readyForDelivery: Bool?
  let updatedAt: Int64
  let expiresAt: Int64
  let truncated: Bool
  /// The linked pull request's checks; nil when the Mac couldn't read them.
  let checks: Checks?
  /// The task's own changes since it started.
  let lines: Lines?
  let commits: Int?
  /// The pull request the task opened, or the one a review task reviewed.
  let pullRequest: PullRequest?
  /// The turns someone asked for, not the Mac's own follow-up passes.
  let turns: Int
  /// A review task's findings that stand; nil for other tasks.
  let findings: Findings?
  /// The Assistant's one sentence on what the turn delivered or why it stopped, or the question it ended on; nil while the
  /// Assistant is still reading the result, or from a Mac that doesn't send it.
  var summary: String?
  /// Up to three messages the user could send this task next, recommended first; for a question, its answer options.
  var suggestions: [String]?

  struct PullRequest: Decodable, Equatable, Sendable {
    let repository: String
    let number: Int
    let title: String
  }

  struct Findings: Decodable, Equatable, Sendable {
    let total: Int
    let critical: Int
    let high: Int
    let medium: Int
    let low: Int
  }

  struct Checks: Decodable, Equatable, Sendable {
    let passed: Int
    let failed: Int
    let total: Int
  }

  struct Lines: Decodable, Equatable, Sendable {
    let added: Int
    let removed: Int
  }

  fileprivate func validate() throws {
    if let turnID {
      try taskUUID(turnID)
    }
    try ReadBounds.text(text, 16 * 1024)
    try ReadBounds.time(updatedAt)
    try ReadBounds.time(expiresAt)
    if let checks {
      guard checks.passed >= 0, checks.failed >= 0, checks.passed + checks.failed <= checks.total else { throw PairingError.invalidData }
    }
    guard (lines.map { $0.added >= 0 && $0.removed >= 0 } ?? true), (commits.map { $0 >= 0 } ?? true), turns >= 0 else { throw PairingError.invalidData }
    if let pullRequest {
      try ReadBounds.text(pullRequest.repository, 256)
      try ReadBounds.text(pullRequest.title, 512)
      guard !pullRequest.repository.isEmpty, pullRequest.number > 0 else { throw PairingError.invalidData }
    }
    if let findings {
      let rated = [findings.critical, findings.high, findings.medium, findings.low]
      guard rated.allSatisfy({ $0 >= 0 }), rated.reduce(0, +) <= findings.total else { throw PairingError.invalidData }
    }
    if let summary {
      guard !summary.isEmpty else { throw PairingError.invalidData }
      try ReadBounds.text(summary, 512)
    }
    if let suggestions {
      try ReadBounds.count(suggestions, 3)
      try ReadBounds.unique(suggestions)
      for suggestion in suggestions {
        guard !suggestion.isEmpty else { throw PairingError.invalidData }
        try ReadBounds.text(suggestion, 256)
      }
    }
  }
}

struct ReadTaskQueuedInput: Decodable, Equatable, Sendable {
  let id: String
  let state: String
  let createdAt: Int64
  let updatedAt: Int64

  fileprivate func validate() throws {
    try taskUUID(id)
    try ReadBounds.text(state, 32)
    try ReadBounds.time(createdAt)
    try ReadBounds.time(updatedAt)
  }
}

struct ReadTaskSubagent: Decodable, Equatable, Sendable {
  let id: String
  let label: String
  let state: String
  let startedAt: Int64?
  let endedAt: Int64?

  fileprivate func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(label, 2000)
    try ReadBounds.text(state, 32)
    try ReadBounds.optionalTime(startedAt)
    try ReadBounds.optionalTime(endedAt)
  }
}

struct ReadTaskDecision: Decodable, Equatable, Sendable {
  let decisionID: String
  let taskID: String
  let turnID: String
  let kind: String
  let title: String
  let detail: String
  let requestedPermissions: [String]
  let scope: ReadTaskScope?
  let sandboxed: Bool
  let command: String?
  let availableDecisions: [String]
  let sourceDeadline: Int64
  let questions: [ReadTaskQuestion]

  fileprivate func validate() throws {
    try taskUUID(decisionID)
    try taskUUID(taskID)
    try taskUUID(turnID)
    guard ["approval", "question"].contains(kind), availableDecisions.allSatisfy({ ["allowOnce", "deny"].contains($0) }) else { throw PairingError.invalidData }
    try ReadBounds.text(title, 64 * 1024)
    try ReadBounds.text(detail, 64 * 1024)
    try ReadBounds.count(requestedPermissions, 32)
    try requestedPermissions.forEach { try ReadBounds.text($0, 64 * 1024) }
    try scope?.validate()
    if let command {
      try ReadBounds.text(command, 64 * 1024)
    }
    try ReadBounds.count(availableDecisions, 2)
    try ReadBounds.unique(availableDecisions)
    try ReadBounds.time(sourceDeadline)
    try ReadBounds.count(questions, 16)
    try ReadBounds.unique(questions.map(\.id))
    try questions.forEach { try $0.validate() }
    guard (kind == "question") == !questions.isEmpty else { throw PairingError.invalidData }
  }
}

struct ReadTaskScope: Decodable, Equatable, Sendable {
  let operation: String
  let hosts: [String]
  let repository: String?

  fileprivate func validate() throws {
    try ReadBounds.text(operation, 256)
    try ReadBounds.count(hosts, 32)
    try hosts.forEach { try ReadBounds.text($0, 64 * 1024) }
    if let repository {
      try ReadBounds.text(repository, 64 * 1024)
    }
  }
}

struct ReadTaskQuestion: Decodable, Equatable, Sendable {
  let id: String
  let text: String
  let header: String
  let multiSelect: Bool
  let required: Bool
  let options: [ReadTaskOption]

  fileprivate func validate() throws {
    try taskUUID(id)
    try ReadBounds.text(text, 64 * 1024)
    try ReadBounds.text(header, 64 * 1024)
    guard !text.isEmpty else { throw PairingError.invalidData }
    try ReadBounds.count(options, 32)
    try options.forEach { try $0.validate() }
  }
}

struct ReadTaskOption: Decodable, Equatable, Sendable {
  let label: String
  let description: String

  fileprivate func validate() throws {
    try ReadBounds.text(label, 64 * 1024)
    try ReadBounds.text(description, 64 * 1024)
    guard !label.isEmpty else { throw PairingError.invalidData }
  }
}

/// A page of a task's turns as its conversation shows them, oldest first; `earlier` says older ones come before.
struct ReadTaskTurns: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let workspaceID: String
  let taskID: String
  let turns: [ReadTaskTurn]
  let earlier: Bool
  let truncated: Bool

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.id(workspaceID)
    try taskUUID(taskID)
    try ReadBounds.count(turns, 5)
    try ReadBounds.unique(turns.map(\.turnID))
    try turns.forEach { try $0.validate() }
  }
}

/// One turn: what was asked, its step rows, the final message as Markdown, and the files it changed.
struct ReadTaskTurn: Decodable, Equatable, Sendable, Identifiable {
  enum State: String, Decodable, Sendable {
    case running, completed, failed, stopped
  }

  struct Request: Decodable, Equatable, Sendable {
    let text: String
    let label: ReadTaskOriginalRequest.Label?
  }

  struct File: Decodable, Hashable, Sendable {
    let path: String
    let added: Int
    let removed: Int
  }

  let turnID: String
  let state: State
  let startedAt: Int64
  let endedAt: Int64?
  let request: Request?
  /// Its newest steps, oldest first; `stepCount` counts them all.
  let steps: [ReadTaskStepRow]
  let stepCount: Int
  let answer: String?
  let files: [File]
  let fileCount: Int
  let truncated: Bool
  /// Someone stopped it, on the Mac or the phone, rather than the Mac ending it.
  let stoppedByYou: Bool

  var id: String {
    turnID
  }

  fileprivate func validate() throws {
    try taskUUID(turnID)
    try ReadBounds.time(startedAt)
    try ReadBounds.optionalTime(endedAt)
    if let request {
      try ReadBounds.text(request.text, 8192)
      if let label = request.label {
        try ReadBounds.text(label.action, 100)
        try ReadBounds.text(label.topic, 512)
      }
    }
    try ReadBounds.count(steps, 20)
    try ReadBounds.unique(steps.map(\.id))
    try steps.forEach { try $0.validate() }
    try ReadBounds.text(answer ?? "", 16 * 1024)
    try ReadBounds.count(files, 20)
    for file in files {
      try ReadBounds.text(file.path, 1024)
      guard file.added >= 0, file.removed >= 0 else { throw PairingError.invalidData }
    }
    guard stepCount >= steps.count, fileCount >= files.count else { throw PairingError.invalidData }
  }
}

/// A step as one row: what the agent ran, edited, read or searched, never its output.
struct ReadTaskStepRow: Decodable, Equatable, Sendable, Identifiable {
  enum Kind: String, Decodable, Sendable {
    case run, edit, create, delete, rename, read, list, search, fetch, subagent, tool, retry
  }

  enum State: String, Decodable, Sendable {
    case running, done, failed, rejected, waiting
  }

  /// The sequence of its first event in the task's log, which a details read names.
  let id: Int64
  let kind: Kind
  /// A tool step's own name.
  let tool: String?
  let target: String
  let state: State
  let at: Int64
  let durationMs: Int64?
  let added: Int?
  let removed: Int?

  fileprivate func validate() throws {
    guard id > 0, (added ?? 0) >= 0, (removed ?? 0) >= 0 else { throw PairingError.invalidData }
    try ReadBounds.text(tool ?? "", 64)
    try ReadBounds.text(target, 300)
    try ReadBounds.time(at)
    try ReadBounds.optionalTime(durationMs)
  }
}

/// One step's details, bounded as the phone shows them before its cut: a command's output tail, an edit's first diff lines, the
/// lines read, or the first matches.
struct ReadTaskStep: Decodable, Equatable, Sendable {
  struct Line: Decodable, Equatable, Sendable {
    enum Kind: String, Decodable, Sendable {
      case out, err, add, del, ctx, hunk
    }

    let kind: Kind
    /// Its line in the file, for lines read and diff lines.
    let number: Int?
    let text: String
  }

  let version: Int
  let generatedAt: Int64
  let workspaceID: String
  let taskID: String
  let turnID: String
  let step: Int64
  let kind: ReadTaskStepRow.Kind
  let state: ReadTaskStepRow.State
  /// The command, path, query or address.
  let head: String
  let lines: [Line]
  let numbered: Bool
  /// Lines before the first shown, and after the last.
  let earlier: Int
  let later: Int
  let exitCode: Int?
  let durationMs: Int64?
  let added: Int?
  let removed: Int?
  /// When the user refused it.
  let deniedAt: Int64?
  /// A subagent's own steps, its newest; `rowCount` counts them all.
  let rows: [ReadTaskStepRow]
  let rowCount: Int
  /// A retry's attempt, of `attempts` when the Mac knows how many, and when the next starts.
  let attempt: Int?
  let attempts: Int?
  let nextAt: Int64?

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.id(workspaceID)
    try taskUUID(taskID)
    try taskUUID(turnID)
    try ReadBounds.text(head, 4096)
    try ReadBounds.count(lines, 40)
    for line in lines {
      try ReadBounds.text(line.text, 800)
      guard (line.number ?? 0) >= 0 else { throw PairingError.invalidData }
    }
    guard step > 0, earlier >= 0, later >= 0, (added ?? 0) >= 0, (removed ?? 0) >= 0 else { throw PairingError.invalidData }
    try ReadBounds.optionalTime(durationMs)
    try ReadBounds.optionalTime(deniedAt)
    try ReadBounds.count(rows, 20)
    try ReadBounds.unique(rows.map(\.id))
    try rows.forEach { try $0.validate() }
    guard rowCount >= rows.count, (attempt ?? 1) > 0, (attempts ?? 1) > 0 else { throw PairingError.invalidData }
    try ReadBounds.optionalTime(nextAt)
  }
}

/// One file's diff over a turn, as View changes shows it: its first diff lines, numbered in the file.
struct ReadTaskTurnFile: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let workspaceID: String
  let taskID: String
  let turnID: String
  let path: String
  let added: Int
  let removed: Int
  let lines: [ReadTaskStep.Line]
  /// Diff lines after the last shown.
  let later: Int

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.id(workspaceID)
    try taskUUID(taskID)
    try taskUUID(turnID)
    try ReadBounds.text(path, 1024)
    try ReadBounds.count(lines, 400)
    for line in lines {
      try ReadBounds.text(line.text, 800)
      guard (line.number ?? 0) >= 0 else { throw PairingError.invalidData }
    }
    guard added >= 0, removed >= 0, later >= 0 else { throw PairingError.invalidData }
  }
}

/// A page of a Mac's open tasks that its snapshot leaves out, newest first: Tasks' Open group, or what a search found.
struct ReadOpenTasks: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let page: Int
  let pageSize: Int
  let search: String?
  let tasks: [ReadOpenTask]
  /// How many match on every page.
  let total: Int
  let hasNext: Bool
  let truncated: Bool

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    guard (1 ... 10000).contains(page), (1 ... 50).contains(pageSize), total >= tasks.count, hasNext == (total > page * pageSize) else { throw PairingError.invalidData }
    if let search {
      try ReadBounds.text(search, 200)
    }
    try ReadBounds.count(tasks, pageSize)
    try ReadBounds.unique(tasks.map(\.taskID))
    try tasks.forEach { try $0.validate() }
  }
}

/// An open task as its row shows it: what it last did and when, and where it lives, so the row opens its page.
struct ReadOpenTask: Decodable, Equatable, Sendable {
  let workspaceID: String
  let taskID: String
  let title: String
  let repository: String
  let agent: String
  /// Such as "Stopped after 2 of 3 steps" or "Draft PR owner/repo#58".
  let line: String
  let at: Int64

  fileprivate func validate() throws {
    try ReadBounds.id(workspaceID)
    try taskUUID(taskID)
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(repository, 1600)
    try ReadBounds.text(agent, 64)
    try ReadBounds.text(line, 300)
    try ReadBounds.time(at)
  }

  /// The task as its page opens it: idle on its Mac, which its own read then fills in.
  func summary(macID: UUID) -> TaskSummary {
    TaskSummary(id: taskID, macID: macID, title: title, repository: repository, agent: agent, status: .open, currentRequest: "", latestResult: nil,
                updatedAt: Date(milliseconds: at), elapsedSeconds: 0, workspaceID: workspaceID)
  }
}

private func taskUUID(_ value: String) throws {
  guard UUID(uuidString: value) != nil else { throw PairingError.invalidData }
}
