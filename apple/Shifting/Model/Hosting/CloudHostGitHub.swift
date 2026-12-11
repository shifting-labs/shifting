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

/// GitHub.com as the Cloud host reads it with its own sign-in, while the account's phones use the server: the lists and an issue's page
/// that this iPhone reads from GitHub itself otherwise, in the same shapes, so the screens that show them don't change. Nothing else is
/// read this way.
struct CloudHostGitHub: HostingClient {
  /// Asks the host for one read and waits for its answer.
  let ask: @MainActor @Sendable (ReadQuery) async throws -> ReadData

  func searchPullRequests(_ search: HostingPullRequestSearch, after: String?) async throws -> HostingSearchPage {
    let involvement = switch search.involvement {
    case .any: "any"
    case .authored: "authored"
    case .reviewRequested: "reviewRequested"
    }
    guard case let .pullRequestSearch(found) = try await ask(.pullRequestSearch(repositories: search.repositories, involvement: involvement, closed: search.closed,
                                                                                text: search.text, requester: search.withRequester, after: after))
    else { throw HostingClientError.invalidResponse }
    return found.page
  }

  func searchIssues(_ search: HostingIssueSearch, after: String?) async throws -> HostingIssuePage {
    let involvement = switch search.involvement {
    case .assigned: "assigned"
    case .created: "created"
    case .mentioned: "mentioned"
    }
    guard case let .issueSearch(found) = try await ask(.issueSearch(repositories: search.repositories, involvement: involvement, closed: search.closed,
                                                                    text: search.text, after: after))
    else { throw HostingClientError.invalidResponse }
    return found.page
  }

  func issue(repository: String, number: Int) async throws -> HostingIssueDetail {
    guard case let .issue(page) = try await ask(.issue(repository: repository, number: number)) else { throw HostingClientError.invalidResponse }
    return page.detail
  }

  /// The rest go to the host as their own reads: pull request pages, a pull request's commits, a check's job and a link's lines.
  func pullRequests(repository _: String, after _: String?) async throws -> HostingPullRequestPage {
    throw HostingClientError.unavailable
  }

  func pullRequest(repository _: String, number _: Int) async throws -> HostingPullRequestDetail {
    throw HostingClientError.unavailable
  }

  func timeline(repository _: String, number _: Int, after _: String?) async throws -> HostingTimelinePage {
    throw HostingClientError.unavailable
  }

  func files(repository _: String, number _: Int, after _: String?) async throws -> HostingFilePage {
    throw HostingClientError.unavailable
  }

  func commits(repository _: String, number _: Int) async throws -> [HostingCommit] {
    throw HostingClientError.unavailable
  }

  func write(_: HostingWriteAction, repository _: String, number _: Int, head _: String) async throws -> HostingWriteResult {
    throw HostingWriteError.refused(String(localized: "Your Cloud host makes this change."))
  }

  func comment(repository _: String, number _: Int, pullRequest _: Bool, body _: String) async throws {
    throw HostingWriteError.refused(String(localized: "Your Cloud host makes this change."))
  }

  func setIssue(repository _: String, number _: Int, close _: HostingIssueClose?) async throws {
    throw HostingWriteError.refused(String(localized: "Your Cloud host makes this change."))
  }

  func react(subject _: String, content _: String, add _: Bool) async throws {
    throw HostingWriteError.refused(String(localized: "Your Cloud host makes this change."))
  }

  func job(repository _: String, id _: Int64) async throws -> HostingJob {
    throw HostingClientError.unavailable
  }
}

/// Pull requests a Cloud host found, as GitHub's search answered it.
struct ReadPullRequestSearch: Decodable, Equatable, Sendable {
  struct Row: Decodable, Equatable, Sendable {
    let repository: String
    let number: Int
    let title: String
    let author: String
    let state: String
    let draft: Bool
    let updatedAt: Int64
    let endedAt: Int64?
    let headSha: String
    let requestedReviewers: [String]
    let viewerRequested: Bool
    let reviewRequester: String?
    let checks: String?
    let checkCounts: CheckCounts?
    let comments: Int?
    let labels: [String]
    let reviewDecision: String?
  }

  let version: Int
  let generatedAt: Int64
  let viewer: String
  let pullRequests: [Row]
  let next: String?

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.text(viewer, 256)
    try ReadBounds.count(pullRequests, 25)
    for row in pullRequests {
      try ReadBounds.prNumber(row.number)
      try ReadBounds.time(row.updatedAt)
      try ReadBounds.optionalTime(row.endedAt)
      try ReadBounds.text(row.title, 2000)
      try ReadBounds.count(row.requestedReviewers, 20)
      try ReadBounds.count(row.labels, 5)
      guard HostingState(rawValue: row.state) != nil, row.checks.map({ HostingCheckSummary(rawValue: $0) != nil }) ?? true,
            [row.checkCounts?.passed, row.checkCounts?.failed, row.checkCounts?.pending, row.comments].allSatisfy({ ($0 ?? 0) >= 0 }) else { throw PairingError.invalidData }
    }
    try next.map { try ReadBounds.text($0, 200) }
  }

  var page: HostingSearchPage {
    HostingSearchPage(viewer: viewer, pullRequests: pullRequests.compactMap { row in
      HostingState(rawValue: row.state).map {
        HostingFoundPullRequest(repository: row.repository, pullRequest: HostingPullRequest(
          number: row.number, title: row.title, author: row.author, state: $0, draft: row.draft, updatedAt: Date(milliseconds: row.updatedAt),
          endedAt: row.endedAt.map(Date.init(milliseconds:)), headSHA: row.headSha, requestedReviewers: row.requestedReviewers, viewerRequested: row.viewerRequested,
          reviewRequester: row.reviewRequester, checks: row.checks.flatMap(HostingCheckSummary.init(rawValue:)), checkCounts: row.checkCounts,
          comments: row.comments, labels: row.labels, reviewDecision: row.reviewDecision
        ))
      }
    }, next: next)
  }
}

struct ReadFoundIssue: Decodable, Equatable, Sendable {
  let repository: String
  let number: Int
  let title: String
  let author: String
  let closed: Bool
  let updatedAt: Int64
  let labels: [String]
  let comments: Int?
  let linkedPullRequests: Int?

  func validate() throws {
    try ReadBounds.prNumber(number)
    try ReadBounds.time(updatedAt)
    try ReadBounds.text(title, 2000)
    try ReadBounds.count(labels, 5)
    guard (comments ?? 0) >= 0, (linkedPullRequests ?? 0) >= 0 else { throw PairingError.invalidData }
  }

  var issue: HostingIssue {
    HostingIssue(repository: repository, number: number, title: title, author: author, closed: closed, updatedAt: Date(milliseconds: updatedAt), labels: labels,
                 comments: comments, linkedPullRequests: linkedPullRequests)
  }
}

/// Issues a Cloud host found.
struct ReadIssueSearch: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let issues: [ReadFoundIssue]
  let next: String?

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.count(issues, 25)
    try issues.forEach { try $0.validate() }
    try next.map { try ReadBounds.text($0, 200) }
  }

  var page: HostingIssuePage {
    HostingIssuePage(issues: issues.map(\.issue), next: next)
  }
}

/// An issue's page as a Cloud host read it.
struct ReadIssue: Decodable, Equatable, Sendable {
  struct Comment: Decodable, Equatable, Sendable {
    let author: String
    let at: Int64?
    let body: String
  }

  let version: Int
  let generatedAt: Int64
  let repository: String
  let number: Int
  let issue: ReadFoundIssue
  let body: String
  let url: String?
  let comments: [Comment]
  let assignees: [String]
  let milestone: String?
  let linked: [HostingLink]

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try issue.validate()
    try ReadBounds.text(body, 16 * 1024)
    try ReadBounds.count(comments, 30)
    try comments.forEach { try ReadBounds.text($0.body, 2048) }
    try ReadBounds.count(assignees, 20)
    try ReadBounds.count(linked, 10)
    guard issue.number == number, url.map({ $0.hasPrefix("https://") && $0.count <= 2048 }) ?? true else { throw PairingError.invalidData }
  }

  var detail: HostingIssueDetail {
    HostingIssueDetail(issue: issue.issue, body: body, url: url, comments: comments.map { HostingIssueComment(author: $0.author, at: $0.at.map(Date.init(milliseconds:)), body: $0.body) },
                       assignees: assignees, milestone: milestone, linked: linked)
  }
}

/// A pull request's commits as a Cloud host read them, oldest first.
struct ReadPullRequestCommits: Decodable, Equatable, Sendable {
  struct Commit: Decodable, Equatable, Sendable {
    let sha: String
    let title: String
    let author: String
    let at: Int64?
  }

  let version: Int
  let generatedAt: Int64
  let repository: String
  let number: Int
  let commits: [Commit]

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.prNumber(number)
    try ReadBounds.count(commits, 250)
    for commit in commits {
      try ReadBounds.text(commit.sha, 64)
      try ReadBounds.text(commit.title, 256)
      try ReadBounds.text(commit.author, 256)
      try ReadBounds.optionalTime(commit.at)
    }
  }

  var list: [HostingCommit] {
    commits.map { HostingCommit(sha: $0.sha, title: $0.title, author: $0.author, at: $0.at.map(Date.init(milliseconds:))) }
  }
}

/// A check's job as a Cloud host read it: its steps and the end of its log as GitHub wrote it.
struct ReadCheckJob: Decodable, Equatable, Sendable {
  struct Step: Decodable, Equatable, Sendable {
    let name: String
    let status: String
    let conclusion: String?
    let startedAt: Int64?
    let completedAt: Int64?
  }

  let version: Int
  let generatedAt: Int64
  let repository: String
  let number: Int
  let job: Int64
  let steps: [Step]
  let log: String

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.prNumber(number)
    try ReadBounds.count(steps, 100)
    try ReadBounds.text(log, 8192)
    for step in steps {
      try ReadBounds.text(step.name, 200)
      try ReadBounds.optionalTime(step.startedAt)
      try ReadBounds.optionalTime(step.completedAt)
    }
    guard job > 0 else { throw PairingError.invalidData }
  }

  /// As this iPhone's own read shows it, the log's noise taken out.
  var sheet: HostingJob {
    HostingJob(steps: steps.map {
      HostingCheck(name: $0.name, status: $0.status, conclusion: $0.conclusion, startedAt: $0.startedAt.map(Date.init(milliseconds:)),
                   completedAt: $0.completedAt.map(Date.init(milliseconds:)))
    }, log: HostingHTTP.tail(Data(log.utf8)))
  }
}

/// The lines a link to code names, as a Cloud host read them: at most 4, none when the file has no such lines.
struct ReadCodeLines: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let repository: String
  let path: String
  let ref: String
  let first: Int
  let lines: [String]

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.count(lines, 4)
    try lines.forEach { try ReadBounds.text($0, 2048) }
  }
}
