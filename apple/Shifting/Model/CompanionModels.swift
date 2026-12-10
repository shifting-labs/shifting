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

struct CompanionMac: Identifiable, Hashable, Sendable {
  let id: UUID
  let name: String
  let accountLabel: String
  let lastContact: Date
}

enum TaskStatus: String, CaseIterable, Sendable {
  /// `open`: idle on its Mac since its last turn, older than its status carries; only Tasks' Open group shows one.
  case running, needsInput, completed, failed, stopped, open
}

struct TaskSummary: Identifiable, Hashable, Sendable {
  let id: String
  let macID: UUID
  let title: String
  let repository: String
  /// The product that runs it, such as Codex or Claude.
  let agent: String
  let status: TaskStatus
  let currentRequest: String
  let latestResult: String?
  let updatedAt: Date
  let elapsedSeconds: Int
  var workspaceID: String?
  /// The pull request the task owns or opened, in the task's workspace repository; a review's is the one it reviews.
  var pullRequestNumber: Int?
  /// What the Mac runs it as: a task, a pull request's review, a backport or a CI fix.
  var kind = TaskKind.task
  /// When its current or last turn started, as the Mac's status says; nil for a task the status doesn't carry.
  var startedAt: Date?
  var scopedID: String {
    "\(macID.uuidString)/\(id)"
  }
}

enum TaskKind: Sendable {
  case task, review, cherryPick, ciFix
}

struct WorkItemSummary: Identifiable, Hashable, Sendable {
  let id: String
  let macID: UUID
  let title: String
  let repository: String
  let summary: String
  let sourceLabel: String
  let statusLabel: String
  /// Where the item came from and what its stored issue or cached ticket says.
  let source: ReadWorkItem.Source
  let ref: String?
  let author: String?
  let labels: [String]
  let comments: Int?
  var workspaceID: String?
  var updatedAt: Date?
  /// Tasks the Mac started from this item.
  var taskIDs: [String] = []
  /// A host issue's open pull requests that close it.
  var linkedPullRequests: Int?
  /// A Mac item's linked pull requests from any repository, how many merged, and how many repositories they're in.
  var pullRequests = 0
  var pullRequestsMerged = 0
  var repositories = 0
  /// Its close rule waits for a tap: the work is done, or closing failed.
  var asksToClose = false
  var scopedID: String {
    "\(macID.uuidString)/\(id)"
  }

  /// Done or dropped on the Mac.
  var isClosed: Bool {
    ["DONE", "DROPPED"].contains(statusLabel)
  }
}

enum PullRequestState: String, Codable, CaseIterable, Sendable {
  case open, merged, closed, unknown
}

struct PullRequestSummary: Codable, Identifiable, Hashable, Sendable {
  let id: String
  let macID: UUID
  let workspaceID: String
  let repository: String
  var hostingAccountID: String
  let provider: String
  let serverHost: String
  let number: Int
  let title: String
  let author: String
  let reviewRequester: String?
  let requestedReviewers: [String]
  let reviewRequested: Bool
  let isMine: Bool
  let isWatched: Bool
  let state: PullRequestState
  let summary: String
  let checksSummary: String
  let headSHA: String
  let updatedAt: Date
  var expiresAt: Date? = nil
  var draft = false
  /// The head commit's checks by outcome, when the host's list reports them.
  var checks: CheckCounts?
  var comments: Int?
  var labels: [String]?
  /// GitHub's REVIEW_REQUIRED, CHANGES_REQUESTED or APPROVED.
  var reviewDecision: String?
  var scopedID: String {
    "\(macID.uuidString)/\(workspaceID)/\(id)"
  }

  func isRetained(at now: Date) -> Bool {
    if state == .closed || state == .merged {
      return expiresAt.map { $0 > now } ?? false
    }
    return expiresAt.map { $0 > now } ?? true
  }
}

struct CircleSummary: Identifiable, Hashable, Sendable {
  let id: String
  let macID: UUID
  let name: String
  let hostingAccountID: String
  let provider: String
  let serverHost: String
  let accountLabel: String
  let members: [String]
  let repositoryNames: Set<String>
  var scopedID: String {
    "\(macID.uuidString)/\(hostingAccountID)/\(provider)/\(serverHost)/\(id)"
  }

  /// "1 person", "3 people".
  var size: String {
    members.count == 1 ? String(localized: "1 person") : String(localized: "\(members.count) people")
  }

  func matches(_ pullRequest: PullRequestSummary) -> Bool {
    guard macID == pullRequest.macID,
          hostingAccountID == pullRequest.hostingAccountID,
          provider == pullRequest.provider, serverHost.caseInsensitiveCompare(pullRequest.serverHost) == .orderedSame,
          repositoryNames.isEmpty || repositoryNames.contains(where: { $0.caseInsensitiveCompare(pullRequest.repository) == .orderedSame })
    else { return false }
    let people = Set(members.map { $0.lowercased() })
    return people.contains(pullRequest.author.lowercased())
      || (pullRequest.reviewRequested && pullRequest.reviewRequester.map { people.contains($0.lowercased()) } == true)
  }
}

enum PRSection: String, CaseIterable, Identifiable, Sendable {
  case recent, reviewRequested, yours, all
  var id: Self {
    self
  }
}

enum CircleFilter: Hashable, Sendable {
  case none, all, circle(String)
}

struct WatchedRepository: Identifiable, Hashable, Sendable {
  let id: String
  let macID: UUID
  let name: String
  /// GITHUB or GITLAB.
  let provider: String
  let accountLabel: String
  var serverHost = ""
  var hostingLogin: String?
  var scopedID: String {
    "\(macID.uuidString)/\(id)"
  }

  /// One that names no server, such as sample data's, is taken to be on GitHub.com.
  var isOnGitHubCom: Bool {
    provider == "GITHUB" && (serverHost.isEmpty || serverHost.lowercased() == "github.com")
  }

  /// The phone sign-in that reads it, in `HostingAccount.id`'s form.
  var accountID: String? {
    hostingLogin.map { "\(provider)|\(serverHost.lowercased())|\($0.lowercased())" }
  }
}

struct RecentVisit: Codable, Equatable, Sendable {
  let macID: UUID
  let workspaceID: String
  let pullRequestID: String
  let viewedAt: Date
  /// What this iPhone last did there; none means it was only viewed.
  var action: RecentAction?
}

enum RecentAction: String, Codable, Sendable {
  case approved, changesRequested, reviewed, merged, closed

  var label: String {
    switch self {
    case .approved: String(localized: "You approved")
    case .changesRequested: String(localized: "You requested changes")
    case .reviewed: String(localized: "You reviewed")
    case .merged: String(localized: "You merged")
    case .closed: String(localized: "You closed")
    }
  }
}

struct RecentHistory: Codable, Equatable, Sendable {
  static let maximumCount = 500
  private(set) var visits: [RecentVisit] = []
  private var sources: [String: SourceRevision]?

  mutating func retainSources(_ expected: [UUID: SourceRevision]) {
    visits.removeAll { expected[$0.macID] == nil || sources?[$0.macID.uuidString] != expected[$0.macID] }
    sources = Dictionary(uniqueKeysWithValues: expected.map { ($0.key.uuidString, $0.value) })
  }

  func hasConfirmed(_ source: SourceRevision, macID: UUID) -> Bool {
    sources?[macID.uuidString] == source
  }

  mutating func confirmSource(_ source: SourceRevision, macID: UUID) {
    if sources == nil {
      sources = [:]
    }
    sources?[macID.uuidString] = source
  }

  mutating func record(_ pullRequest: PullRequestSummary, now: Date, days: Int, action: RecentAction? = nil) {
    visits.removeAll { $0.macID == pullRequest.macID && $0.workspaceID == pullRequest.workspaceID && $0.pullRequestID == pullRequest.id }
    visits.insert(RecentVisit(macID: pullRequest.macID, workspaceID: pullRequest.workspaceID, pullRequestID: pullRequest.id, viewedAt: now, action: action), at: 0)
    prune(now: now, days: days)
  }

  mutating func remove(macID: UUID) {
    visits.removeAll { $0.macID == macID }
  }

  mutating func remove(macID: UUID, workspaceID: String) {
    visits.removeAll { $0.macID == macID && $0.workspaceID == workspaceID }
  }

  mutating func prune(now: Date, days: Int) {
    let cutoff = now.addingTimeInterval(-Double(days) * 86400)
    visits = Array(visits.filter { $0.viewedAt > cutoff && $0.viewedAt <= now }
      .sorted { $0.viewedAt > $1.viewedAt }.prefix(Self.maximumCount))
  }

  func lastVisit(to pullRequest: PullRequestSummary, now: Date, days: Int) -> Date? {
    visit(to: pullRequest, now: now, days: days)?.viewedAt
  }

  func visit(to pullRequest: PullRequestSummary, now: Date, days: Int) -> RecentVisit? {
    let cutoff = now.addingTimeInterval(-Double(days) * 86400)
    return visits.first {
      $0.macID == pullRequest.macID && $0.workspaceID == pullRequest.workspaceID && $0.pullRequestID == pullRequest.id
        && $0.viewedAt > cutoff && $0.viewedAt <= now
    }
  }
}
