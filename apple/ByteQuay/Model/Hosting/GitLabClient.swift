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

/// Reads merge requests with the REST API, which pages by number and names the next page in a header.
struct GitLabClient: HostingClient {
  let account: HostingAccount
  let token: String
  var session: URLSession = .shared

  func pullRequests(repository: String, after: String?) async throws -> HostingPullRequestPage {
    let (data, response) = try await get(repository, "merge_requests", page: after, ["state": "all", "order_by": "updated_at", "sort": "desc"])
    let rows = try HostingHTTP.decode([Request].self, from: data)
    return HostingPullRequestPage(viewer: account.login, pullRequests: rows.compactMap { $0.pullRequest(viewer: account.login) }, next: Self.next(response))
  }

  /// One project's merge requests, filtered by GitLab: state, author or reviewer, and words; 25 a page. GitLab searches one
  /// project at a time, so a list asks once per project.
  func searchPullRequests(_ search: HostingPullRequestSearch, after: String?) async throws -> HostingSearchPage {
    guard search.repositories.count == 1, let repository = search.repositories.first else { throw HostingClientError.invalidResponse }
    var query = ["state": search.closed ? "all" : "opened", "order_by": "updated_at", "sort": "desc"]
    switch search.involvement {
    case .any: break
    case .authored: query["author_username"] = account.login
    case .reviewRequested: query["reviewer_username"] = account.login
    }
    let words = search.text.trimmingCharacters(in: .whitespacesAndNewlines)
    if !words.isEmpty {
      query["search"] = words
    }
    let (data, response) = try await get(repository, "merge_requests", page: after, query, perPage: 25)
    // GitLab's closed state leaves out merged ones, so closed asks for all and drops the open.
    let rows = try HostingHTTP.decode([Request].self, from: data).compactMap { $0.pullRequest(viewer: account.login) }.filter { !search.closed || $0.state != .open }
    return HostingSearchPage(viewer: account.login, pullRequests: rows.map { HostingFoundPullRequest(repository: repository, pullRequest: $0) }, next: Self.next(response))
  }

  /// One project's issues, filtered by GitLab; GitLab can't filter by mention, so that list is empty here.
  func searchIssues(_ search: HostingIssueSearch, after: String?) async throws -> HostingIssuePage {
    guard search.repositories.count == 1, let repository = search.repositories.first else { throw HostingClientError.invalidResponse }
    var query = ["state": search.closed ? "closed" : "opened", "order_by": "updated_at", "sort": "desc"]
    switch search.involvement {
    case .assigned: query["assignee_username"] = account.login
    case .created: query["author_username"] = account.login
    case .mentioned: return HostingIssuePage(issues: [], next: nil)
    case .any: break
    }
    let words = search.text.trimmingCharacters(in: .whitespacesAndNewlines)
    if !words.isEmpty {
      query["search"] = words
    }
    let (data, response) = try await get(repository, "issues", page: after, query, perPage: 25)
    return try HostingIssuePage(issues: HostingHTTP.decode([Issue].self, from: data).map { $0.issue(repository) }, next: Self.next(response))
  }

  func issue(repository: String, number: Int) async throws -> HostingIssueDetail {
    async let found = get(repository, "issues/\(number)")
    // The newest 30 notes, shown oldest first; system notes (labels, assignments) aren't comments.
    async let notes = get(repository, "issues/\(number)/notes", ["sort": "desc", "order_by": "created_at"])
    let issue = try await HostingHTTP.decode(Issue.self, from: found.0)
    let comments = try await HostingHTTP.decode([Note].self, from: notes.0).filter { !$0.system }.reversed()
    return HostingIssueDetail(issue: issue.issue(repository), body: issue.description ?? "", url: issue.webURL,
                              comments: comments.map { HostingIssueComment(author: $0.author?.username ?? "ghost", at: $0.createdAt, body: $0.body) },
                              assignees: (issue.assignees ?? []).map(\.username), milestone: issue.milestone?.title)
  }

  private struct Issue: Decodable {
    let iid: Int
    let title: String
    let state: String
    let updatedAt: Date
    let author: User?
    let labels: [String]?
    let userNotesCount: Int?
    let description: String?
    let webURL: String?
    let mergeRequestsCount: Int?
    let assignees: [User]?
    let milestone: Milestone?

    private enum CodingKeys: String, CodingKey {
      case iid, title, state, author, labels, description, assignees, milestone
      case updatedAt = "updated_at", userNotesCount = "user_notes_count", webURL = "web_url", mergeRequestsCount = "merge_requests_count"
    }

    func issue(_ repository: String) -> HostingIssue {
      HostingIssue(repository: repository, number: iid, title: title, author: author?.username ?? "ghost", closed: state != "opened", updatedAt: updatedAt,
                   labels: labels ?? [], comments: userNotesCount, linkedPullRequests: mergeRequestsCount)
    }
  }

  private struct Note: Decodable {
    let body: String
    let author: User?
    let createdAt: Date?
    let system: Bool

    private enum CodingKeys: String, CodingKey {
      case body, author, system
      case createdAt = "created_at"
    }
  }

  func pullRequest(repository: String, number: Int) async throws -> HostingPullRequestDetail {
    let (data, _) = try await get(repository, "merge_requests/\(number)")
    let request = try HostingHTTP.decode(Request.self, from: data)
    guard let pullRequest = request.pullRequest(viewer: account.login) else { throw HostingClientError.invalidResponse }
    var checks: [HostingCheck] = []
    if let pipeline = request.headPipeline?.id {
      let (jobs, _) = try await get(repository, "pipelines/\(pipeline)/jobs", page: nil, [:], perPage: 100)
      checks = try HostingHTTP.decode([Job].self, from: jobs).map(\.check)
    }
    return HostingPullRequestDetail(viewer: account.login, pullRequest: pullRequest, body: request.description ?? "", headRef: request.sourceBranch,
                                    baseRef: request.targetBranch, checks: checks, viewerCanWrite: request.user?.canMerge ?? false,
                                    facts: HostingPullRequestFacts(labels: request.labels ?? [], url: request.webURL, mergePending: request.mergeWhenPipelineSucceeds == true,
                                                                   mergeState: request.detailedMergeStatus, assignees: request.assignees?.map(\.username),
                                                                   milestone: request.milestone?.title))
  }

  func timeline(repository: String, number: Int, after: String?) async throws -> HostingTimelinePage {
    let (data, response) = try await get(repository, "merge_requests/\(number)/discussions", page: after)
    let discussions = try HostingHTTP.decode([Discussion].self, from: data)
    return HostingTimelinePage(events: discussions.compactMap(\.event), next: Self.next(response), threads: discussions.compactMap(\.thread))
  }

  func pullRequestHead(repository: String, number: Int) async throws -> String {
    let (data, _) = try await get(repository, "merge_requests/\(number)")
    guard let head = try HostingHTTP.decode(Request.self, from: data).sha else { throw HostingClientError.invalidResponse }
    return head
  }

  func files(repository: String, number: Int, after: String?) async throws -> HostingFilePage {
    let (data, response) = try await get(repository, "merge_requests/\(number)/diffs", page: after)
    let diffs = try HostingHTTP.decode([Diff].self, from: data)
    return HostingFilePage(files: diffs.map(\.file), next: Self.next(response))
  }

  func commits(repository: String, number: Int) async throws -> [HostingCommit] {
    var commits: [Commit] = []
    var page: String? = "1"
    while let current = page, commits.count < 250 {
      let (data, response) = try await get(repository, "merge_requests/\(number)/commits", page: current, perPage: 100)
      commits += try HostingHTTP.decode([Commit].self, from: data)
      page = Self.next(response)
    }
    // GitLab lists the newest first.
    return commits.prefix(250).reversed().map {
      HostingCommit(sha: $0.id, title: $0.title, author: $0.authorName ?? "ghost", at: $0.authoredDate)
    }
  }

  func write(_ action: HostingWriteAction, repository: String, number: Int, head: String) async throws -> HostingWriteResult {
    guard let request = try? project(repository, "merge_requests/\(number)").url else {
      throw HostingWriteError.refused(HostingClientError.invalidResponse.localizedDescription)
    }
    switch action {
    case let .review(review, body):
      // GitLab's review is an approval and a note; a note that fails after the approval reports the failure, and the reread shows the approval.
      switch review {
      case .requestChanges: throw HostingWriteError.refused(String(localized: "Request changes on GitLab."))
      case .approve: _ = try await send(request.appending(path: "approve"), "POST", ["sha": head])
      case .comment: break
      }
      if !body.isEmpty {
        _ = try await send(request.appending(path: "notes"), "POST", ["body": body])
      }
      return .reviewed(review)
    case .close:
      _ = try await send(request, "PUT", ["state_event": "close"])
      return .closed
    case .merge:
      // The project's own settings choose the merge method; `sha` refuses the merge once the head has moved.
      let data = try await send(request.appending(path: "merge"), "PUT", ["sha": head])
      guard (try? JSONSerialization.jsonObject(with: data) as? [String: Any])?["state"] as? String == "merged" else { throw HostingWriteError.unknown }
      return .merged
    case .deleteBranch:
      // ponytail: GitLab's merge request reports no delete permission, so nothing offers this there yet.
      throw HostingWriteError.refused(String(localized: "Delete this branch on GitLab."))
    case let .rerun(job):
      guard let retry = try? project(repository, "jobs/\(job)/retry").url else {
        throw HostingWriteError.refused(HostingClientError.invalidResponse.localizedDescription)
      }
      _ = try await send(retry, "POST", [:])
      return .rerun
    case .updateBranch(rebase: true):
      _ = try await send(request.appending(path: "rebase"), "PUT", [:])
      return .branchUpdated
    case .updateBranch(rebase: false):
      throw HostingWriteError.refused(String(localized: "GitLab updates a branch by rebasing."))
    case .resolve:
      // ponytail: GitLab threads carry no id here, so nothing offers this there yet.
      throw HostingWriteError.refused(String(localized: "Resolve this thread on GitLab."))
    }
  }

  /// A GitLab job has no steps; only the end of its log.
  func job(repository: String, id: Int64) async throws -> HostingJob {
    guard let url = try project(repository, "jobs/\(id)/trace").url else { throw HostingClientError.invalidResponse }
    // ponytail: GitLab may ignore the range and send the whole trace; logTail keeps its end, so a huge log costs one download.
    return await HostingJob(steps: [], log: HostingHTTP.logTail(url, token: token, session: session))
  }

  func comment(repository: String, number: Int, pullRequest: Bool, body: String) async throws {
    guard let url = try? project(repository, "\(pullRequest ? "merge_requests" : "issues")/\(number)/notes").url else {
      throw HostingWriteError.refused(HostingClientError.invalidResponse.localizedDescription)
    }
    _ = try await send(url, "POST", ["body": body])
  }

  func setIssue(repository: String, number: Int, close: HostingIssueClose?) async throws {
    guard let url = try? project(repository, "issues/\(number)").url else {
      throw HostingWriteError.refused(HostingClientError.invalidResponse.localizedDescription)
    }
    _ = try await send(url, "PUT", ["state_event": close == nil ? "reopen" : "close"])
  }

  // ponytail: GitLab events carry no subject, so nothing offers a reaction there; award emoji would need note ids.
  func react(subject _: String, content _: String, add _: Bool) async throws {
    throw HostingWriteError.refused("Reactions aren't available for GitLab yet.")
  }

  private func send(_ url: URL, _ method: String, _ body: [String: Any]) async throws -> Data {
    var request = URLRequest(url: url)
    request.httpMethod = method
    return try await HostingHTTP.write(request, body: body, token: token, session: session)
  }

  private func project(_ repository: String, _ path: String) throws -> URLComponents {
    // Nested group paths are one URL-encoded segment.
    let segments = repository.split(separator: "/", omittingEmptySubsequences: false)
    guard segments.count >= 2, segments.allSatisfy({ !$0.isEmpty && $0 != "." && $0 != ".." && $0.allSatisfy { $0.isLetter || $0.isNumber || "-_.".contains($0) } }),
          let project = repository.addingPercentEncoding(withAllowedCharacters: .alphanumerics.union(CharacterSet(charactersIn: "-_."))),
          let components = URLComponents(string: "\(account.apiBase.absoluteString)/projects/\(project)/\(path)")
    else { throw HostingClientError.invalidResponse }
    return components
  }

  private func get(_ repository: String, _ path: String, page: String? = nil, _ query: [String: String] = [:], perPage: Int = 30) async throws -> (Data, HTTPURLResponse) {
    guard page.map({ Int($0).map { $0 >= 1 } ?? false }) ?? true else { throw HostingClientError.invalidResponse }
    var components = try project(repository, path)
    components.queryItems = query.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) }
      + [URLQueryItem(name: "per_page", value: String(perPage)), URLQueryItem(name: "page", value: page ?? "1")]
    guard let url = components.url else { throw HostingClientError.invalidResponse }
    return try await HostingHTTP.send(URLRequest(url: url), token: token, session: session)
  }

  private static func next(_ response: HTTPURLResponse) -> String? {
    response.value(forHTTPHeaderField: "X-Next-Page").flatMap { $0.isEmpty ? nil : $0 }
  }

  private struct User: Decodable { let username: String }
  private struct Milestone: Decodable { let title: String }

  private struct Request: Decodable {
    struct Pipeline: Decodable { let id: Int?; let status: String? }
    struct Viewer: Decodable {
      let canMerge: Bool?
      private enum CodingKeys: String, CodingKey { case canMerge = "can_merge" }
    }

    let iid: Int
    let title: String
    let draft: Bool?
    let state: String
    let updatedAt: Date
    let closedAt: Date?
    let mergedAt: Date?
    let sha: String?
    let author: User?
    let reviewers: [User]?
    let description: String?
    let sourceBranch: String
    let targetBranch: String
    let headPipeline: Pipeline?
    let user: Viewer?
    let userNotesCount: Int?
    let labels: [String]?
    let webURL: String?
    let mergeWhenPipelineSucceeds: Bool?
    let assignees: [User]?
    let milestone: Milestone?
    let detailedMergeStatus: String?

    private enum CodingKeys: String, CodingKey {
      case iid, title, draft, state, sha, author, reviewers, description, user, assignees, milestone, detailedMergeStatus = "detailed_merge_status"
      case updatedAt = "updated_at", closedAt = "closed_at", mergedAt = "merged_at"
      case sourceBranch = "source_branch", targetBranch = "target_branch", headPipeline = "head_pipeline", userNotesCount = "user_notes_count"
      case labels, webURL = "web_url", mergeWhenPipelineSucceeds = "merge_when_pipeline_succeeds"
    }

    func pullRequest(viewer: String) -> HostingPullRequest? {
      let state: HostingState? = switch self.state {
      case "opened": .open
      case "merged": .merged
      case "closed", "locked": .closed
      default: nil
      }
      guard let state else { return nil }
      let reviewers = (reviewers ?? []).map(\.username)
      let checks: HostingCheckSummary? = switch headPipeline?.status {
      case "success": .passing
      case "failed", "canceled": .failing
      case "created", "waiting_for_resource", "preparing", "pending", "running", "scheduled", "manual": .pending
      default: nil
      }
      // GitLab does not report who asked for a review, so Circles match these by author only.
      return HostingPullRequest(number: iid, title: title, author: author?.username ?? "ghost", state: state, draft: draft ?? false, updatedAt: updatedAt,
                                endedAt: mergedAt ?? closedAt, headSHA: sha ?? "", requestedReviewers: reviewers,
                                viewerRequested: reviewers.contains { $0.caseInsensitiveCompare(viewer) == .orderedSame }, reviewRequester: nil, checks: checks,
                                comments: userNotesCount, labels: labels ?? [])
    }
  }

  private struct Job: Decodable {
    let id: Int64?
    let name: String
    let status: String
    let startedAt: Date?
    let finishedAt: Date?

    private enum CodingKeys: String, CodingKey { case id, name, status, startedAt = "started_at", finishedAt = "finished_at" }

    var check: HostingCheck {
      var check = state
      check.job = id
      return check
    }

    private var state: HostingCheck {
      switch status {
      case "success": HostingCheck(name: name, status: "completed", conclusion: "success", startedAt: startedAt, completedAt: finishedAt)
      case "failed": HostingCheck(name: name, status: "completed", conclusion: "failure", startedAt: startedAt, completedAt: finishedAt)
      case "canceled": HostingCheck(name: name, status: "completed", conclusion: "cancelled", startedAt: startedAt, completedAt: finishedAt)
      case "skipped": HostingCheck(name: name, status: "completed", conclusion: "skipped", startedAt: startedAt, completedAt: finishedAt)
      case "running": HostingCheck(name: name, status: "in_progress", conclusion: nil, startedAt: startedAt, completedAt: nil)
      default: HostingCheck(name: name, status: "queued", conclusion: nil, startedAt: startedAt, completedAt: nil)
      }
    }
  }

  private struct Discussion: Decodable {
    struct Position: Decodable {
      let newPath: String?
      let oldPath: String?
      let newLine: Int?
      let oldLine: Int?
      private enum CodingKeys: String, CodingKey { case newPath = "new_path", oldPath = "old_path", newLine = "new_line", oldLine = "old_line" }
    }

    struct Note: Decodable {
      let id: Int
      let type: String?
      let body: String
      let author: User?
      let createdAt: Date?
      let system: Bool
      let resolved: Bool?
      let position: Position?
      private enum CodingKeys: String, CodingKey { case id, type, body, author, system, resolved, position, createdAt = "created_at" }
    }

    let id: String
    let notes: [Note]

    /// A diff note with every reply; one on a new line is on the RIGHT, one only on an old line on the LEFT.
    var thread: HostingThread? {
      guard let first = notes.first, first.type == "DiffNote", let position = first.position, let path = position.newPath ?? position.oldPath else { return nil }
      return HostingThread(path: path, line: position.newLine ?? position.oldLine, resolved: first.resolved ?? false, outdated: false,
                           comments: notes.map { HostingComment(actor: $0.author?.username ?? "ghost", body: $0.body, at: $0.createdAt) },
                           side: position.newLine == nil ? "LEFT" : "RIGHT")
    }

    var event: HostingEvent? {
      guard let first = notes.first else { return nil }
      if let thread {
        return HostingEvent(id: id, event: "review_comment", actor: first.author?.username, at: first.createdAt, body: "", thread: thread)
      }
      // System notes are GitLab's activity lines, such as approvals, merges, and review requests.
      let replies = notes.dropFirst().map { "\($0.author?.username ?? "ghost"): \($0.body)" }
      return HostingEvent(id: id, event: first.system ? "activity" : "commented", actor: first.author?.username, at: first.createdAt,
                          body: ([first.body] + replies).joined(separator: "\n\n"), thread: nil)
    }
  }

  private struct Commit: Decodable {
    let id: String
    let title: String
    let authorName: String?
    let authoredDate: Date?
    private enum CodingKeys: String, CodingKey { case id, title, authorName = "author_name", authoredDate = "authored_date" }
  }

  private struct Diff: Decodable {
    let newPath: String
    let oldPath: String
    let newFile: Bool
    let renamedFile: Bool
    let deletedFile: Bool
    let diff: String
    private enum CodingKeys: String, CodingKey {
      case diff, newPath = "new_path", oldPath = "old_path", newFile = "new_file", renamedFile = "renamed_file", deletedFile = "deleted_file"
    }

    var file: HostingFile {
      let lines = diff.split(separator: "\n", omittingEmptySubsequences: false)
      let status = newFile ? "added" : deletedFile ? "removed" : renamedFile ? "renamed" : "modified"
      return HostingFile(path: deletedFile ? oldPath : newPath, status: status, additions: lines.count { $0.hasPrefix("+") },
                         deletions: lines.count { $0.hasPrefix("-") }, patch: diff.isEmpty ? nil : diff)
    }
  }
}
