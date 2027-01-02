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
import os

/// Reads pull requests with the GraphQL API, and changed files with REST, which carries each file's patch.
struct GitHubClient: HostingClient {
  let account: HostingAccount
  let token: String
  var session: URLSession = HostingHTTP.session
  /// The repositories the user watches, on any host.
  var watched: [ReadWorkspace] = []

  private var graphQLURL: URL {
    // GitHub Enterprise serves GraphQL beside its REST root, not under it.
    URL(string: account.serverHost == "github.com" ? "https://api.github.com/graphql" : "https://\(account.serverHost)/api/graphql")!
  }

  /// The newest 30 can miss your own pull requests and the ones asking for your review in a busy repository, so the first page
  /// also asks GitHub's search for those. The three requests run at once. Who asked for a review is costly to read, so only the
  /// rows asking for yours carry it.
  func pullRequests(repository: String, after: String?) async throws -> HostingPullRequestPage {
    let (owner, name) = try Self.split(repository)
    let query = """
    query($owner: String!, $name: String!, $after: String) {
      viewer { login }
      repository(owner: $owner, name: $name) {
        pullRequests(first: 30, after: $after, states: [OPEN, CLOSED, MERGED], orderBy: {field: UPDATED_AT, direction: DESC}) {
          pageInfo { hasNextPage endCursor }
          nodes { \(Self.lightRow) }
        }
      }
    }
    """
    async let newest: ListData = graphQL(query, ["owner": owner, "name": name, "after": after])
    async let mine: SearchData? = after == nil ? search("repo:\(owner)/\(name) is:pr author:@me sort:updated-desc", row: Self.lightRow) : nil
    async let asked: SearchData? = after == nil ? search("repo:\(owner)/\(name) is:pr is:open review-requested:@me sort:updated-desc", row: Self.row) : nil
    let data = try await newest
    guard let connection = data.repository?.pullRequests else { throw HostingClientError.notFound }
    let viewer = data.viewer.login
    var rows = connection.nodes.compactMap { $0?.pullRequest(viewer: viewer) }
    // A failed search only leaves its rows out. A row asking for your review replaces the same one from the newest page, which
    // lacks who asked.
    for (found, asking) in await [(mine, false), (asked, true)] {
      for row in found?.search.nodes.compactMap({ $0?.pullRequest(viewer: viewer, asked: asking) }) ?? [] {
        if let index = rows.firstIndex(where: { $0.number == row.number }) {
          if asking {
            rows[index] = row
          }
        } else {
          rows.append(row)
        }
      }
    }
    return HostingPullRequestPage(viewer: viewer, pullRequests: rows, next: connection.pageInfo.hasNextPage ? connection.pageInfo.endCursor : nil)
  }

  /// GitHub's search does the filtering: `is:pr is:open author:@me repo:… words sort:updated-desc`, 25 rows a page. Rows asking
  /// for your review carry who asked.
  func searchPullRequests(_ search: HostingPullRequestSearch, after: String?) async throws -> HostingSearchPage {
    let query = """
    query($terms: String!, $after: String) {
      viewer { login }
      search(query: $terms, type: ISSUE, first: 25, after: $after) {
        pageInfo { hasNextPage endCursor }
        nodes { ... on PullRequest { repository { nameWithOwner } \(search.involvement != .reviewRequested ? Self.lightRow : search.withRequester ? Self.row : Self.reviewRow) } }
      }
    }
    """
    let data: SearchPage = try await graphQL(query, ["terms": Self.terms(search), "after": after])
    let viewer = data.viewer.login
    let found = data.search.nodes.compactMap { node -> HostingFoundPullRequest? in
      guard let node, let repository = node.repository?.nameWithOwner,
            let pullRequest = node.pullRequest(viewer: viewer, asked: search.involvement == .reviewRequested) else { return nil }
      return HostingFoundPullRequest(repository: repository, pullRequest: pullRequest)
    }
    return HostingSearchPage(viewer: viewer, pullRequests: found, next: data.search.pageInfo.hasNextPage ? data.search.pageInfo.endCursor : nil)
  }

  func searchIssues(_ search: HostingIssueSearch, after: String?) async throws -> HostingIssuePage {
    let query = """
    query($terms: String!, $after: String) {
      search(query: $terms, type: ISSUE, first: 25, after: $after) {
        pageInfo { hasNextPage endCursor }
        nodes { ... on Issue { \(Self.issueRow) } }
      }
    }
    """
    let data: IssueData.Search = try await graphQL(query, ["terms": Self.terms(search), "after": after])
    return HostingIssuePage(issues: data.search.nodes.compactMap { $0?.issue },
                            next: data.search.pageInfo.hasNextPage ? data.search.pageInfo.endCursor : nil)
  }

  func issue(repository: String, number: Int) async throws -> HostingIssueDetail {
    let (owner, name) = try Self.split(repository)
    let query = """
    query($owner: String!, $name: String!, $number: Int!) {
      repository(owner: $owner, name: $name) {
        issue(number: $number) {
          \(Self.issueRow) body url thread: comments(last: 30) { nodes { author { login } createdAt body } }
          assignees(first: 20) { nodes { login } } milestone { title } closedByPullRequestsReferences(first: 10) { nodes { \(Self.linked) } }
        }
      }
    }
    """
    let data: IssueData.Detail = try await graphQL(query, ["owner": owner, "name": name, "number": number])
    guard let node = data.repository?.issue, let issue = node.issue else { throw HostingClientError.notFound }
    // A deleted account shows as GitHub's placeholder user.
    return HostingIssueDetail(issue: issue, body: node.body ?? "", url: node.url,
                              comments: (node.thread?.nodes ?? []).compactMap { $0.map { HostingIssueComment(author: $0.author?.login ?? "ghost", at: $0.createdAt, body: $0.body) } },
                              assignees: (node.assignees?.nodes ?? []).compactMap { $0?.login }, milestone: node.milestone?.title,
                              linked: links(node.closedByPullRequestsReferences, on: repository))
  }

  /// A pull request or issue for a chat's card, whichever the number is, with its review threads when a link names one's comment.
  func item(repository: String, number: Int, threads: Bool) async throws -> HostingItem {
    let (owner, name) = try Self.split(repository)
    let reviewThreads = """
    reviewThreads(first: 100) { nodes { id isResolved isOutdated path line originalLine originalStartLine diffSide viewerCanResolve viewerCanUnresolve
      opening: comments(first: 1) { nodes { diffHunk } } comments(first: 50) { nodes { id url body createdAt author { __typename login } } } } }
    """
    let query = """
    query($owner: String!, $name: String!, $number: Int!) {
      repository(owner: $owner, name: $name) {
        issueOrPullRequest(number: $number) {
          __typename
          ... on Issue { title issueState: state updatedAt author { login } }
          ... on PullRequest {
            \(Self.lightRow) additions deletions mergedBy { login } \(threads ? reviewThreads : "")
            reviews(last: 50, states: [APPROVED, CHANGES_REQUESTED]) { nodes { state submittedAt authorCanPushToRepository author { login } } }
            headRefName
            news: timelineItems(last: 60, itemTypes: [PULL_REQUEST_COMMIT, CLOSED_EVENT, READY_FOR_REVIEW_EVENT]) { nodes {
              __typename
              ... on PullRequestCommit { commit { committedDate author { user { login } } } }
              ... on ClosedEvent { createdAt actor { login } }
              ... on ReadyForReviewEvent { createdAt actor { login } }
            } }
            checkSuites: commits(last: 1) { nodes { commit { statusCheckRollup { contexts(first: 100) { nodes {
              __typename
              ... on CheckRun { name conclusion completedAt }
              ... on StatusContext { context state createdAt }
            } } } } } }
          }
        }
      }
    }
    """
    let data: ItemData = try await graphQL(query, ["owner": owner, "name": name, "number": number])
    guard let item = data.repository?.issueOrPullRequest?.item else { throw HostingClientError.notFound }
    return item
  }

  func profile(login: String) async throws -> HostingProfile {
    let request = URLRequest(url: account.apiBase.appending(path: "users/\(login)"))
    let (data, _) = try await HostingHTTP.send(request, token: token, session: session)
    return try HostingHTTP.decode(HostingProfile.self, from: data)
  }

  static func terms(_ search: HostingIssueSearch) -> String {
    let who = switch search.involvement {
    case .assigned: ["assignee:@me"]
    case .created: ["author:@me"]
    case .mentioned: ["mentions:@me"]
    }
    let words = search.text.trimmingCharacters(in: .whitespacesAndNewlines)
    return (["is:issue", search.closed ? "is:closed" : "is:open"] + who + search.repositories.map { "repo:\($0)" } + (words.isEmpty ? [] : [words])
      + ["sort:updated-desc"]).joined(separator: " ")
  }

  private static let issueRow = """
  number title state updatedAt author { login } repository { nameWithOwner } labels(first: 5) { nodes { name } } comments { totalCount }
  linked: closedByPullRequestsReferences { totalCount }
  """

  static func terms(_ search: HostingPullRequestSearch) -> String {
    var terms = ["is:pr", search.closed ? "is:closed" : "is:open"]
    switch search.involvement {
    case .any: break
    case .authored: terms.append("author:@me")
    case .reviewRequested: terms.append("review-requested:@me")
    }
    terms += search.repositories.map { "repo:\($0)" }
    let words = search.text.trimmingCharacters(in: .whitespacesAndNewlines)
    if !words.isEmpty {
      terms.append(words)
    }
    return (terms + ["sort:updated-desc"]).joined(separator: " ")
  }

  private func search(_ terms: String, row: String) async -> SearchData? {
    let query = "query($terms: String!) { search(query: $terms, type: ISSUE, first: 20) { nodes { ... on PullRequest { \(row) } } } }"
    return try? await graphQL(query, ["terms": terms])
  }

  func pullRequest(repository: String, number: Int) async throws -> HostingPullRequestDetail {
    let (owner, name) = try Self.split(repository)
    let query = """
    query($owner: String!, $name: String!, $number: Int!) {
      viewer { login }
      repository(owner: $owner, name: $name) {
        viewerPermission
        pullRequest(number: $number) {
          \(Self.row)
          body headRefName baseRefName additions deletions url isMergeQueueEnabled isInMergeQueue mergeStateStatus createdAt authorAssociation
          autoMergeRequest { enabledAt }
          mergedAt mergedBy { login } mergeCommit { abbreviatedOid } viewerCanDeleteHeadRef headRef { id }
          commitCount: commits(first: 1) { totalCount }
          allLabels: labels(first: 20) { nodes { name } }
          latestReviews(first: 50) { nodes { state author { login } } }
          assignees(first: 20) { nodes { login } } milestone { title } closingIssuesReferences(first: 10) { nodes { \(Self.linked) } }
          checkSuites: commits(last: 1) { nodes { commit { statusCheckRollup { contexts(first: 100) { nodes {
            __typename
            ... on CheckRun { name status conclusion startedAt completedAt databaseId detailsUrl }
            ... on StatusContext { context state createdAt }
          } } } } } }
        }
      }
    }
    """
    let data: DetailData = try await graphQL(query, ["owner": owner, "name": name, "number": number])
    guard let found = data.repository, let node = found.pullRequest, let pullRequest = node.row.pullRequest(viewer: data.viewer.login)
    else { throw HostingClientError.notFound }
    let checks = (node.checkSuites.nodes.first??.commit.statusCheckRollup?.contexts.nodes ?? []).compactMap { $0?.check }
    let facts = HostingPullRequestFacts(commits: node.commitCount?.totalCount, additions: node.additions, deletions: node.deletions,
                                        approvals: node.latestReviews.map { $0.nodes.count { $0?.state == "APPROVED" } },
                                        labels: node.labels?.nodes.compactMap { $0?.name } ?? [], url: node.url,
                                        merge: node.isMergeQueueEnabled == true ? .queue : .now,
                                        mergePending: node.isInMergeQueue == true || node.autoMergeRequest != nil,
                                        mergeState: node.mergeStateStatus?.lowercased(), reviewDecision: node.reviewDecision,
                                        mergedBy: node.mergedBy?.login, mergeCommit: node.mergeCommit?.abbreviatedOid, mergedAt: node.mergedAt,
                                        canDeleteBranch: node.viewerCanDeleteHeadRef == true && node.headRef != nil,
                                        reviewers: node.latestReviews?.nodes.compactMap { $0.flatMap { review in review.author.map { HostingReviewer(login: $0.login, state: review.state) } } },
                                        assignees: node.assignees?.nodes.compactMap { $0?.login }, milestone: node.milestone?.title,
                                        linked: node.closingIssuesReferences.map { links($0, on: repository) }, openedAt: node.createdAt,
                                        association: node.authorAssociation)
    return HostingPullRequestDetail(viewer: data.viewer.login, pullRequest: pullRequest, body: node.body, headRef: node.headRefName,
                                    baseRef: node.baseRefName, checks: checks,
                                    viewerCanWrite: ["ADMIN", "MAINTAIN", "WRITE"].contains(found.viewerPermission ?? ""), facts: facts)
  }

  func timeline(repository: String, number: Int, after: String?) async throws -> HostingTimelinePage {
    let (owner, name) = try Self.split(repository)
    let query = """
    query($owner: String!, $name: String!, $number: Int!, $after: String) {
      repository(owner: $owner, name: $name) {
        pullRequest(number: $number) {
          reviewThreads(first: 100) { nodes { id isResolved isOutdated path line originalLine originalStartLine diffSide viewerCanResolve viewerCanUnresolve
            opening: comments(first: 1) { nodes { diffHunk } }
            comments(first: 50) { nodes { id body createdAt \(Self.author) } } } }
          timelineItems(first: 30, after: $after, itemTypes: [ISSUE_COMMENT, PULL_REQUEST_REVIEW, REVIEW_REQUESTED_EVENT, MERGED_EVENT, CLOSED_EVENT, REOPENED_EVENT]) {
            pageInfo { hasNextPage endCursor }
            nodes {
              __typename
              ... on IssueComment { id url \(Self.author) authorAssociation createdAt body \(Self.reactions) }
              ... on PullRequestReview { id \(Self.author) authorAssociation submittedAt createdAt state body \(Self.reactions)
                comments(first: 30) { nodes { id path line originalLine outdated body author { login } \(Self.reactions) } } }
              ... on ReviewRequestedEvent { id actor { login } createdAt requestedReviewer { ... on User { login } ... on Team { slug } } }
              ... on MergedEvent { id actor { login } createdAt }
              ... on ClosedEvent { id actor { login } createdAt }
              ... on ReopenedEvent { id actor { login } createdAt }
            }
          }
        }
      }
    }
    """
    let data: TimelineData = try await graphQL(query, ["owner": owner, "name": name, "number": number, "after": after])
    guard let node = data.repository?.pullRequest else { throw HostingClientError.notFound }
    let threads = node.reviewThreads.nodes.compactMap(\.self)
    // Each line comment finds its thread, for whether it is resolved and the lines it is on.
    let byComment = Dictionary(threads.flatMap { thread in thread.comments.nodes.compactMap { $0?.id }.map { ($0, thread) } }) { first, _ in first }
    return HostingTimelinePage(events: node.timelineItems.nodes.compactMap { $0?.events(threads: byComment) }.flatMap(\.self),
                               next: node.timelineItems.pageInfo.hasNextPage ? node.timelineItems.pageInfo.endCursor : nil,
                               threads: threads.compactMap(\.thread))
  }

  func pullRequestHead(repository: String, number: Int) async throws -> String {
    let (owner, name) = try Self.split(repository)
    let data: HeadLookup = try await graphQL("""
    query($owner: String!, $name: String!, $number: Int!) { repository(owner: $owner, name: $name) { pullRequest(number: $number) { headRefOid } } }
    """, ["owner": owner, "name": name, "number": number])
    guard let head = data.repository?.pullRequest?.headRefOid else { throw HostingClientError.notFound }
    return head
  }

  func files(repository: String, number: Int, after: String?) async throws -> HostingFilePage {
    _ = try Self.split(repository)
    let page = after.flatMap(Int.init) ?? 1
    guard page >= 1 else { throw HostingClientError.invalidResponse }
    var components = URLComponents(url: account.apiBase.appending(path: "repos/\(repository)/pulls/\(number)/files"), resolvingAgainstBaseURL: false)!
    components.queryItems = [URLQueryItem(name: "per_page", value: "30"), URLQueryItem(name: "page", value: String(page))]
    // Only GraphQL knows which files this sign-in marked viewed; a failed read leaves them unmarked.
    // ponytail: the first 100 files carry it; a longer pull request shows the rest unmarked.
    async let viewed = viewedFiles(repository: repository, number: number)
    let (data, response) = try await HostingHTTP.send(URLRequest(url: components.url!), token: token, session: session)
    let files = try HostingHTTP.decode([RESTFile].self, from: data)
    let more = response.value(forHTTPHeaderField: "Link")?.contains(#"rel="next""#) ?? false
    let marks = await viewed
    return HostingFilePage(files: files.map {
      HostingFile(path: $0.filename, status: $0.status, additions: $0.additions, deletions: $0.deletions, patch: $0.patch, viewed: marks?[$0.filename])
    }, next: more ? String(page + 1) : nil)
  }

  func commits(repository: String, number: Int) async throws -> [HostingCommit] {
    _ = try Self.split(repository)
    var commits: [HostingCommit] = []
    // GitHub lists at most 250 commits of a pull request, oldest first, in pages of up to 100.
    for page in 1 ... 3 {
      var components = URLComponents(url: account.apiBase.appending(path: "repos/\(repository)/pulls/\(number)/commits"), resolvingAgainstBaseURL: false)!
      components.queryItems = [URLQueryItem(name: "per_page", value: "100"), URLQueryItem(name: "page", value: String(page))]
      let (data, response) = try await HostingHTTP.send(URLRequest(url: components.url!), token: token, session: session)
      commits += try HostingHTTP.decode([RESTCommit].self, from: data).map {
        HostingCommit(sha: $0.sha, title: String($0.commit.message.prefix { $0 != "\n" }), author: $0.author?.login ?? $0.commit.author?.name ?? "ghost",
                      at: $0.commit.author?.date)
      }
      guard response.value(forHTTPHeaderField: "Link")?.contains(#"rel="next""#) == true else { break }
    }
    return Array(commits.prefix(250))
  }

  func write(_ action: HostingWriteAction, repository: String, number: Int, head: String) async throws -> HostingWriteResult {
    guard let parts = try? Self.split(repository) else { throw HostingWriteError.refused(HostingClientError.invalidResponse.localizedDescription) }
    let (owner, name) = parts
    let pull = account.apiBase.appending(path: "repos/\(owner)/\(name)/pulls/\(number)")
    switch action {
    case let .review(review, body):
      let event = switch review {
      case .comment: "COMMENT"
      case .approve: "APPROVE"
      case .requestChanges: "REQUEST_CHANGES"
      }
      _ = try await send(pull.appending(path: "reviews"), "POST", ["commit_id": head, "event": event, "body": body])
      return .reviewed(review)
    case .close:
      _ = try await send(pull, "PATCH", ["state": "closed"])
      return .closed
    case .merge:
      return try await merge(owner: owner, name: name, number: number, head: head, url: pull.appending(path: "merge"))
    case .deleteBranch:
      return try await deleteBranch(owner: owner, name: name, number: number)
    case let .rerun(job):
      _ = try await send(account.apiBase.appending(path: "repos/\(owner)/\(name)/actions/jobs/\(job)/rerun"), "POST", [:])
      return .rerun
    case let .resolve(thread, resolved):
      let field = resolved ? "resolveReviewThread" : "unresolveReviewThread"
      _ = try await mutate("mutation($thread: ID!) { \(field)(input: { threadId: $thread }) { thread { isResolved } } }", ["thread": thread])
      return .resolved(resolved)
    case .updateBranch(rebase: false):
      _ = try await send(pull.appending(path: "update-branch"), "PUT", ["expected_head_sha": head])
      return .branchUpdated
    case .updateBranch(rebase: true):
      // Only GraphQL rebases; it names the pull request by its node id.
      let target: MergeTarget
      do {
        target = try await graphQL("""
        query($owner: String!, $name: String!, $number: Int!) { repository(owner: $owner, name: $name) { pullRequest(number: $number) { id baseRefName } } }
        """, ["owner": owner, "name": name, "number": number])
      } catch {
        throw HostingWriteError.refused((error as? HostingClientError ?? .unavailable).localizedDescription)
      }
      guard let id = target.repository?.pullRequest?.id else { throw HostingWriteError.refused(HostingClientError.notFound.localizedDescription) }
      _ = try await mutate("""
      mutation($id: ID!, $head: GitObjectID!) { updatePullRequestBranch(input: { pullRequestId: $id, expectedHeadOid: $head, updateMethod: REBASE }) { clientMutationId } }
      """, ["id": id, "head": head])
      return .branchUpdated
    }
  }

  /// An Actions job's steps and the end of its log; GitHub keeps logs for a limited time.
  func job(repository: String, id: Int64) async throws -> HostingJob {
    let (owner, name) = try Self.split(repository)
    let url = account.apiBase.appending(path: "repos/\(owner)/\(name)/actions/jobs/\(id)")
    let (data, _) = try await HostingHTTP.send(URLRequest(url: url), token: token, session: session)
    let job = try HostingHTTP.decode(ActionsJob.self, from: data)
    let log = await HostingHTTP.logTail(url.appending(path: "logs"), token: token, session: session)
    return HostingJob(steps: (job.steps ?? []).map {
      HostingCheck(name: $0.name, status: $0.status, conclusion: $0.conclusion, startedAt: $0.startedAt, completedAt: $0.completedAt)
    }, log: log)
  }

  private struct ActionsJob: Decodable {
    struct Step: Decodable {
      let name: String
      let status: String
      let conclusion: String?
      let startedAt: Date?
      let completedAt: Date?
      private enum CodingKeys: String, CodingKey { case name, status, conclusion, startedAt = "started_at", completedAt = "completed_at" }
    }

    let steps: [Step]?
  }

  /// Deletes the pull request's head branch, in a fork too, as GitHub's Delete branch does.
  private func deleteBranch(owner: String, name: String, number: Int) async throws -> HostingWriteResult {
    let head: HeadLookup
    do {
      head = try await graphQL("""
      query($owner: String!, $name: String!, $number: Int!) { repository(owner: $owner, name: $name) { pullRequest(number: $number) { headRef { id } } } }
      """, ["owner": owner, "name": name, "number": number])
    } catch {
      // Nothing was sent yet.
      throw HostingWriteError.refused((error as? HostingClientError ?? .unavailable).localizedDescription)
    }
    guard let id = head.repository?.pullRequest?.headRef?.id else { throw HostingWriteError.refused(String(localized: "The branch is already deleted.")) }
    _ = try await mutate("mutation($id: ID!) { deleteRef(input: { refId: $id }) { clientMutationId } }", ["id": id])
    return .branchDeleted
  }

  /// As on the Mac: a branch with a merge queue gets auto-merge, which joins the queue once its requirements pass;
  /// any other branch gets a rebase merge pinned to the displayed head.
  private func merge(owner: String, name: String, number: Int, head: String, url: URL) async throws -> HostingWriteResult {
    let id: String
    let queued: Bool
    do {
      let target: MergeTarget = try await graphQL("""
      query($owner: String!, $name: String!, $number: Int!) { repository(owner: $owner, name: $name) { pullRequest(number: $number) { id baseRefName } } }
      """, ["owner": owner, "name": name, "number": number])
      guard let pullRequest = target.repository?.pullRequest else { throw HostingClientError.notFound }
      let queue: QueueLookup = try await graphQL("""
      query($owner: String!, $name: String!, $branch: String!) { repository(owner: $owner, name: $name) { mergeQueue(branch: $branch) { id } } }
      """, ["owner": owner, "name": name, "branch": pullRequest.baseRefName])
      (id, queued) = (pullRequest.id, queue.repository?.mergeQueue != nil)
    } catch {
      // Nothing was sent yet.
      throw HostingWriteError.refused((error as? HostingClientError ?? .unavailable).localizedDescription)
    }
    if queued {
      let data = try await mutate("""
      mutation($id: ID!, $head: GitObjectID!) { enablePullRequestAutoMerge(input: { pullRequestId: $id, expectedHeadOid: $head, mergeMethod: REBASE }) {
        pullRequest { autoMergeRequest { enabledAt } mergeQueueEntry { state } } } }
      """, ["id": id, "head": head])
      let pullRequest = (data["enablePullRequestAutoMerge"] as? [String: Any])?["pullRequest"] as? [String: Any]
      if pullRequest?["mergeQueueEntry"] is [String: Any] {
        return .mergeQueued
      }
      guard pullRequest?["autoMergeRequest"] is [String: Any] else { throw HostingWriteError.unknown }
      return .autoMergeEnabled
    }
    do {
      let data = try await send(url, "PUT", ["merge_method": "rebase", "sha": head])
      guard (try? JSONSerialization.jsonObject(with: data) as? [String: Any])?["merged"] as? Bool == true else { throw HostingWriteError.unknown }
      return .merged
    } catch let HostingWriteError.refused(message) where message.lowercased().contains("merge queue") {
      // The branch gained a merge queue after the lookup.
      let data = try await mutate("""
      mutation($id: ID!, $head: GitObjectID!) { enqueuePullRequest(input: { pullRequestId: $id, expectedHeadOid: $head }) { mergeQueueEntry { state } } }
      """, ["id": id, "head": head])
      guard (data["enqueuePullRequest"] as? [String: Any])?["mergeQueueEntry"] is [String: Any] else { throw HostingWriteError.unknown }
      return .mergeQueued
    }
  }

  /// A pull request's conversation comments are issue comments on GitHub.
  func comment(repository: String, number: Int, pullRequest _: Bool, body: String) async throws {
    guard let parts = try? Self.split(repository) else { throw HostingWriteError.refused(HostingClientError.invalidResponse.localizedDescription) }
    _ = try await send(account.apiBase.appending(path: "repos/\(parts.0)/\(parts.1)/issues/\(number)/comments"), "POST", ["body": body])
  }

  func setIssue(repository: String, number: Int, close: HostingIssueClose?) async throws {
    guard let parts = try? Self.split(repository) else { throw HostingWriteError.refused(HostingClientError.invalidResponse.localizedDescription) }
    _ = try await send(account.apiBase.appending(path: "repos/\(parts.0)/\(parts.1)/issues/\(number)"), "PATCH",
                       close.map { ["state": "closed", "state_reason": $0.rawValue] } ?? ["state": "open"])
  }

  func react(subject: String, content: String, add: Bool) async throws {
    guard Self.reactionNames.contains(content) else { throw HostingWriteError.refused("Unknown reaction.") }
    let field = add ? "addReaction" : "removeReaction"
    _ = try await mutate("mutation($subject: ID!, $content: ReactionContent!) { \(field)(input: { subjectId: $subject, content: $content }) { clientMutationId } }",
                         ["subject": subject, "content": content])
  }

  func reply(repository _: String, thread: String, body: String) async throws {
    _ = try await reply(thread: thread, body: body)
  }

  /// Replies in a review thread, and says where the new comment is.
  func reply(thread: String, body: String) async throws -> String? {
    let done = try await mutate("mutation($thread: ID!, $body: String!) { addPullRequestReviewThreadReply(input: { pullRequestReviewThreadId: $thread, body: $body }) { comment { id url } } }",
                                ["thread": thread, "body": body])
    return ((done["addPullRequestReviewThreadReply"] as? [String: Any])?["comment"] as? [String: Any])?["url"] as? String
  }

  /// The contents API answers with the file in base64; one over 1 MB comes back empty.
  func file(repository: String, path: String, ref: String) async throws -> String {
    let (owner, name) = try Self.split(repository)
    var components = URLComponents(url: account.apiBase.appending(path: "repos/\(owner)/\(name)/contents/\(path)"), resolvingAgainstBaseURL: false)!
    components.queryItems = [URLQueryItem(name: "ref", value: ref)]
    let (data, _) = try await HostingHTTP.send(URLRequest(url: components.url!), token: token, session: session)
    let file = try HostingHTTP.decode(Contents.self, from: data)
    guard let bytes = Data(base64Encoded: file.content ?? "", options: .ignoreUnknownCharacters), let text = String(data: bytes, encoding: .utf8) else {
      throw HostingClientError.invalidResponse
    }
    return text
  }

  private struct Contents: Decodable { let content: String? }

  private struct ViewedData: Decodable {
    struct File: Decodable { let path: String; let viewerViewedState: String }
    struct PullRequest: Decodable { let id: String; let files: Connection<File>? }
    struct Repository: Decodable { let pullRequest: PullRequest? }
    let repository: Repository?
  }

  /// Each pull request's viewed marks, read once for all its pages of files: GraphQL has no unchanged answers to reuse.
  private static let viewed = OSAllocatedUnfairLock(initialState: [String: (at: Date, marks: [String: Bool])]())

  private func viewedKey(_ repository: String, _ number: Int) -> String {
    "\(token.hashValue):\(repository)#\(number)"
  }

  /// Each of the first 100 changed files and whether this sign-in marked it viewed; nil when GitHub didn't answer. One read
  /// serves the next 30 seconds of pages.
  private func viewedFiles(repository: String, number: Int) async -> [String: Bool]? {
    let key = viewedKey(repository, number)
    if let kept = Self.viewed.withLock({ $0[key] }), Date.now.timeIntervalSince(kept.at) < 30 {
      return kept.marks
    }
    guard let (owner, name) = try? Self.split(repository),
          let data: ViewedData = try? await graphQL("""
          query($owner: String!, $name: String!, $number: Int!) {
            repository(owner: $owner, name: $name) { pullRequest(number: $number) { id files(first: 100) { nodes { path viewerViewedState } } } }
          }
          """, ["owner": owner, "name": name, "number": number])
    else { return nil }
    let marks = Dictionary((data.repository?.pullRequest?.files?.nodes ?? []).compactMap { $0.map { ($0.path, $0.viewerViewedState == "VIEWED") } }) { first, _ in first }
    Self.viewed.withLock { $0[key] = (.now, marks) }
    return marks
  }

  func setViewed(repository: String, number: Int, path: String, viewed: Bool) async throws {
    let id: String
    do {
      let (owner, name) = try Self.split(repository)
      let target: ViewedData = try await graphQL("""
      query($owner: String!, $name: String!, $number: Int!) { repository(owner: $owner, name: $name) { pullRequest(number: $number) { id } } }
      """, ["owner": owner, "name": name, "number": number])
      guard let found = target.repository?.pullRequest?.id else { throw HostingClientError.notFound }
      id = found
    } catch {
      // Nothing was sent yet.
      throw HostingWriteError.refused((error as? HostingClientError ?? .unavailable).localizedDescription)
    }
    Self.viewed.withLock { _ = $0.removeValue(forKey: viewedKey(repository, number)) }
    let field = viewed ? "markFileAsViewed" : "unmarkFileAsViewed"
    _ = try await mutate("mutation($id: ID!, $path: String!) { \(field)(input: { pullRequestId: $id, path: $path }) { clientMutationId } }", ["id": id, "path": path])
  }

  static let reactionNames = ["THUMBS_UP", "THUMBS_DOWN", "LAUGH", "HOORAY", "CONFUSED", "HEART", "ROCKET", "EYES"]
  private static let author = "author { __typename login ... on Bot { avatarUrl(size: 120) } }"
  private static let reactions = "reactionGroups { content viewerHasReacted reactors { totalCount } }"

  private func send(_ url: URL, _ method: String, _ body: [String: Any]) async throws -> Data {
    var request = URLRequest(url: url)
    request.httpMethod = method
    return try await HostingHTTP.write(request, body: body, token: token, session: session)
  }

  /// A GraphQL error answer means the mutation did not apply.
  private func mutate(_ query: String, _ variables: [String: Any]) async throws -> [String: Any] {
    let data = try await send(graphQLURL, "POST", ["query": query, "variables": variables])
    guard let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { throw HostingWriteError.unknown }
    if let errors = object["errors"] as? [[String: Any]], !errors.isEmpty {
      throw HostingWriteError.refused((errors.first?["message"] as? String).map { String($0.prefix(500)) } ?? "The server refused this action.")
    }
    guard let value = object["data"] as? [String: Any] else { throw HostingWriteError.unknown }
    return value
  }

  // MARK: - GraphQL

  /// A row with who is asked to review and who asked, for a pull request's own page and rows asking for your review.
  private static let row = reviewRow + """

  requests: timelineItems(itemTypes: [REVIEW_REQUESTED_EVENT], last: 20) { nodes { ... on ReviewRequestedEvent { actor { login } requestedReviewer { ... on User { login } } } } }
  """

  /// A row with who is asked to review; who asked costs a timeline read per row.
  private static let reviewRow = lightRow + """

  reviewRequests(first: 20) { nodes { requestedReviewer { __typename ... on User { login } ... on Team { slug } } } }
  """

  /// A list row: state, author, comments and checks.
  private static let lightRow = """
  number title isDraft state updatedAt closedAt mergedAt headRefOid reviewDecision
  author { login }
  totalCommentsCount
  labels(first: 5) { nodes { name } }
  rollup: commits(last: 1) { nodes { commit { statusCheckRollup { state contexts(first: 1) {
    checkRunCountsByState { state count } statusContextCountsByState { state count }
  } } } } }
  """

  private static let linked = "number title state repository { nameWithOwner visibility }"

  /// The items linked to one in `repository`. GitHub also names those in private repositories this sign-in can read; they stay out
  /// unless the user watches the repository or the page is in it. One GitHub does not call public counts as private.
  private func links(_ found: Connection<Linked>?, on repository: String) -> [HostingLink] {
    (found?.nodes ?? []).compactMap(\.self).compactMap { item in
      guard let home = item.repository else { return nil }
      let isHome = { (name: String) in name.caseInsensitiveCompare(home.nameWithOwner) == .orderedSame }
      guard home.visibility == "PUBLIC" || isHome(repository)
        || watched.contains(where: { isHome($0.repository) && $0.provider == account.provider.rawValue && $0.serverHost.lowercased() == account.serverHost })
      else { return nil }
      // Merged counts as closed.
      return HostingLink(number: item.number, title: item.title, closed: item.state != "OPEN", repository: isHome(repository) ? nil : home.nameWithOwner)
    }
  }

  private func graphQL<T: Decodable>(_ query: String, _ variables: [String: Any?]) async throws -> T {
    var request = URLRequest(url: graphQLURL)
    request.httpMethod = "POST"
    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    request.httpBody = try JSONSerialization.data(withJSONObject: ["query": query, "variables": variables.mapValues { $0 ?? NSNull() }])
    let (data, _) = try await HostingHTTP.send(request, token: token, session: session)
    let envelope = try HostingHTTP.decode(GraphQLEnvelope<T>.self, from: data)
    if let errors = envelope.errors, !errors.isEmpty {
      if errors.contains(where: { $0.type == "NOT_FOUND" }) {
        throw HostingClientError.notFound
      }
      throw errors.contains(where: { $0.type == "RATE_LIMITED" }) ? HostingClientError.rateLimited : HostingClientError.invalidResponse
    }
    guard let value = envelope.data else { throw HostingClientError.invalidResponse }
    return value
  }

  private static func split(_ repository: String) throws -> (String, String) {
    let parts = repository.split(separator: "/", omittingEmptySubsequences: false)
    guard parts.count == 2, parts.allSatisfy({ !$0.isEmpty && $0.allSatisfy { $0.isLetter || $0.isNumber || "-_.".contains($0) } })
    else { throw HostingClientError.invalidResponse }
    return (String(parts[0]), String(parts[1]))
  }

  private struct GraphQLEnvelope<T: Decodable>: Decodable {
    struct Failure: Decodable { let type: String? }
    let data: T?
    let errors: [Failure]?
  }

  private struct Login: Decodable { let login: String }
  private struct Connection<Node: Decodable>: Decodable { let nodes: [Node?] }
  private struct Milestone: Decodable { let title: String }
  /// An issue or pull request another one names.
  private struct Linked: Decodable {
    struct Repository: Decodable { let nameWithOwner: String; let visibility: String? }
    let number: Int
    let title: String
    let state: String
    let repository: Repository?
  }

  private struct PageInfo: Decodable { let hasNextPage: Bool; let endCursor: String? }
  private struct Paged<Node: Decodable>: Decodable { let pageInfo: PageInfo; let nodes: [Node?] }

  private struct Reviewer: Decodable {
    let login: String?
    let slug: String?
  }

  private struct Row: Decodable {
    struct Request: Decodable { let requestedReviewer: Reviewer? }
    struct Asked: Decodable { let actor: Login?; let requestedReviewer: Reviewer? }
    struct Rollup: Decodable {
      struct Commit: Decodable {
        struct Status: Decodable {
          struct Count: Decodable { let state: String; let count: Int }
          struct Contexts: Decodable { let checkRunCountsByState: [Count]?; let statusContextCountsByState: [Count]? }
          let state: String
          let contexts: Contexts?
        }

        let statusCheckRollup: Status?
      }

      let commit: Commit
    }

    let number: Int
    let title: String
    let isDraft: Bool
    let state: String
    let updatedAt: Date
    let closedAt: Date?
    let mergedAt: Date?
    let headRefOid: String
    let author: Login?
    struct Repository: Decodable { let nameWithOwner: String }

    /// A search row names its repository.
    let repository: Repository?
    /// Only rows asking for the viewer's review carry these.
    let reviewRequests: Connection<Request>?
    let requests: Connection<Asked>?
    let rollup: Connection<Rollup>
    let totalCommentsCount: Int?
    struct Name: Decodable { let name: String }
    let labels: Connection<Name>?
    let reviewDecision: String?

    /// `asked` marks a row GitHub's search found asking for the viewer's review, directly or through a team.
    func pullRequest(viewer: String, asked: Bool = false) -> HostingPullRequest? {
      guard let state = HostingState(rawValue: state.lowercased()) else { return nil }
      let reviewers = (reviewRequests?.nodes ?? []).compactMap { $0?.requestedReviewer?.login ?? $0?.requestedReviewer?.slug }
      let viewerRequested = asked || (reviewRequests?.nodes ?? []).contains { $0?.requestedReviewer?.login?.caseInsensitiveCompare(viewer) == .orderedSame }
      let requester = (requests?.nodes ?? []).compactMap(\.self).last { $0.requestedReviewer?.login?.caseInsensitiveCompare(viewer) == .orderedSame }?.actor?.login
      let checks: HostingCheckSummary? = switch rollup.nodes.first??.commit.statusCheckRollup?.state {
      case "SUCCESS": .passing
      case "FAILURE", "ERROR": .failing
      case "PENDING", "EXPECTED": .pending
      default: nil
      }
      // A deleted account shows as GitHub's placeholder user.
      return HostingPullRequest(number: number, title: title, author: author?.login ?? "ghost", state: state, draft: isDraft, updatedAt: updatedAt,
                                endedAt: mergedAt ?? closedAt, headSHA: headRefOid, requestedReviewers: reviewers, viewerRequested: viewerRequested,
                                reviewRequester: viewerRequested ? requester : nil, checks: checks,
                                checkCounts: rollup.nodes.first??.commit.statusCheckRollup?.contexts.map(Self.counts), comments: totalCommentsCount,
                                labels: (labels?.nodes ?? []).compactMap { $0?.name }, reviewDecision: reviewDecision)
    }

    /// Check runs and commit statuses together; anything not yet passed or failed is still pending.
    static func counts(_ contexts: Rollup.Commit.Status.Contexts) -> CheckCounts {
      let passed: Set = ["SUCCESS", "NEUTRAL", "SKIPPED"]
      let failed: Set = ["FAILURE", "ERROR", "TIMED_OUT", "CANCELLED", "ACTION_REQUIRED", "STARTUP_FAILURE", "STALE"]
      let all = (contexts.checkRunCountsByState ?? []) + (contexts.statusContextCountsByState ?? [])
      let sum = { (states: Set<String>) in all.filter { states.contains($0.state) }.reduce(0) { $0 + $1.count } }
      let total = all.reduce(0) { $0 + $1.count }
      return CheckCounts(passed: sum(passed), failed: sum(failed), pending: total - sum(passed) - sum(failed))
    }
  }

  private struct ListData: Decodable {
    struct Repository: Decodable { let pullRequests: Paged<Row> }
    let viewer: Login
    let repository: Repository?
  }

  private struct SearchData: Decodable {
    struct Search: Decodable { let nodes: [Row?] }
    let search: Search
  }

  private enum IssueData {
    struct Row: Decodable {
      struct Total: Decodable { let totalCount: Int }
      struct Name: Decodable { let name: String }
      struct Comment: Decodable { let author: Login?; let createdAt: Date?; let body: String }
      struct Repository: Decodable { let nameWithOwner: String }
      let number: Int
      let title: String
      let state: String
      let updatedAt: Date
      let author: Login?
      let repository: Repository?
      let labels: Connection<Name>?
      let comments: Total?
      let linked: Total?
      let body: String?
      let url: String?
      let thread: Connection<Comment>?
      let assignees: Connection<Login>?
      let milestone: Milestone?
      let closedByPullRequestsReferences: Connection<Linked>?

      var issue: HostingIssue? {
        guard let repository else { return nil }
        return HostingIssue(repository: repository.nameWithOwner, number: number, title: title, author: author?.login ?? "ghost", closed: state != "OPEN",
                            updatedAt: updatedAt, labels: (labels?.nodes ?? []).compactMap { $0?.name }, comments: comments?.totalCount,
                            linkedPullRequests: linked?.totalCount)
      }
    }

    struct Search: Decodable { let search: Paged<Row> }
    struct Detail: Decodable {
      struct Repository: Decodable { let issue: Row? }
      let repository: Repository?
    }
  }

  private struct SearchPage: Decodable {
    let viewer: Login
    let search: Paged<Row>
  }

  private struct DetailData: Decodable {
    struct Context: Decodable {
      let __typename: String
      let name: String?
      let status: String?
      let conclusion: String?
      let startedAt: Date?
      let completedAt: Date?
      let context: String?
      let state: String?
      let createdAt: Date?
      let databaseId: Int64?
      let detailsUrl: String?

      var check: HostingCheck? {
        switch __typename {
        case "CheckRun": name.map {
            // An Actions job's check run shares the job's id; other apps' runs have no job here.
            HostingCheck(name: $0, status: status?.lowercased() ?? "queued", conclusion: conclusion?.lowercased(), startedAt: startedAt, completedAt: completedAt,
                         job: detailsUrl?.contains("/actions/runs/") == true ? databaseId : nil)
          }
        case "StatusContext": context.map {
            HostingCheck(name: $0, status: state == "PENDING" ? "in_progress" : "completed", conclusion: state == "PENDING" ? nil : state?.lowercased(),
                         startedAt: createdAt, completedAt: nil)
          }
        default: nil
        }
      }
    }

    struct Suites: Decodable {
      struct Commit: Decodable { struct Rollup: Decodable { let contexts: Connection<Context> }; let statusCheckRollup: Rollup? }
      struct Node: Decodable { let commit: Commit }
      let nodes: [Node?]
    }

    struct PullRequest: Decodable {
      struct Total: Decodable { let totalCount: Int }
      struct Name: Decodable { let name: String }
      struct Review: Decodable { let state: String; let author: Login? }
      struct AutoMerge: Decodable { let enabledAt: Date? }
      struct Login: Decodable { let login: String }
      struct Commit: Decodable { let abbreviatedOid: String }
      struct Ref: Decodable { let id: String }
      let row: Row
      let body: String
      let headRefName: String
      let baseRefName: String
      let checkSuites: Suites
      let additions: Int?
      let deletions: Int?
      let url: String?
      let isMergeQueueEnabled: Bool?
      let isInMergeQueue: Bool?
      let autoMergeRequest: AutoMerge?
      let commitCount: Total?
      let labels: Connection<Name>?
      let latestReviews: Connection<Review>?
      let mergedAt: Date?
      let mergedBy: Login?
      let mergeCommit: Commit?
      let viewerCanDeleteHeadRef: Bool?
      let headRef: Ref?
      let assignees: Connection<Login>?
      let milestone: Milestone?
      let closingIssuesReferences: Connection<Linked>?
      let mergeStateStatus: String?
      let reviewDecision: String?
      let createdAt: Date?
      let authorAssociation: String?

      private enum Keys: String, CodingKey {
        case body, headRefName, baseRefName, checkSuites, additions, deletions, url, isMergeQueueEnabled, isInMergeQueue, autoMergeRequest, commitCount, latestReviews
        case labels = "allLabels"
        case mergedAt, mergedBy, mergeCommit, viewerCanDeleteHeadRef, headRef, assignees, milestone, closingIssuesReferences, mergeStateStatus, reviewDecision
        case createdAt, authorAssociation
      }

      init(from decoder: any Decoder) throws {
        row = try Row(from: decoder)
        let values = try decoder.container(keyedBy: Keys.self)
        body = try values.decode(String.self, forKey: .body)
        headRefName = try values.decode(String.self, forKey: .headRefName)
        baseRefName = try values.decode(String.self, forKey: .baseRefName)
        checkSuites = try values.decode(Suites.self, forKey: .checkSuites)
        additions = try values.decodeIfPresent(Int.self, forKey: .additions)
        deletions = try values.decodeIfPresent(Int.self, forKey: .deletions)
        url = try values.decodeIfPresent(String.self, forKey: .url)
        isMergeQueueEnabled = try values.decodeIfPresent(Bool.self, forKey: .isMergeQueueEnabled)
        isInMergeQueue = try values.decodeIfPresent(Bool.self, forKey: .isInMergeQueue)
        autoMergeRequest = try values.decodeIfPresent(AutoMerge.self, forKey: .autoMergeRequest)
        commitCount = try values.decodeIfPresent(Total.self, forKey: .commitCount)
        labels = try values.decodeIfPresent(Connection<Name>.self, forKey: .labels)
        latestReviews = try values.decodeIfPresent(Connection<Review>.self, forKey: .latestReviews)
        mergedAt = try values.decodeIfPresent(Date.self, forKey: .mergedAt)
        mergedBy = try values.decodeIfPresent(Login.self, forKey: .mergedBy)
        mergeCommit = try values.decodeIfPresent(Commit.self, forKey: .mergeCommit)
        viewerCanDeleteHeadRef = try values.decodeIfPresent(Bool.self, forKey: .viewerCanDeleteHeadRef)
        headRef = try values.decodeIfPresent(Ref.self, forKey: .headRef)
        assignees = try values.decodeIfPresent(Connection<Login>.self, forKey: .assignees)
        milestone = try values.decodeIfPresent(Milestone.self, forKey: .milestone)
        closingIssuesReferences = try values.decodeIfPresent(Connection<Linked>.self, forKey: .closingIssuesReferences)
        mergeStateStatus = try values.decodeIfPresent(String.self, forKey: .mergeStateStatus)
        reviewDecision = try values.decodeIfPresent(String.self, forKey: .reviewDecision)
        createdAt = try values.decodeIfPresent(Date.self, forKey: .createdAt)
        authorAssociation = try values.decodeIfPresent(String.self, forKey: .authorAssociation)
      }
    }

    struct Repository: Decodable { let viewerPermission: String?; let pullRequest: PullRequest? }
    let viewer: Login
    let repository: Repository?
  }

  private struct MergeTarget: Decodable {
    struct PullRequest: Decodable { let id: String; let baseRefName: String }
    struct Repository: Decodable { let pullRequest: PullRequest? }
    let repository: Repository?
  }

  private struct HeadLookup: Decodable {
    struct Ref: Decodable { let id: String }
    struct PullRequest: Decodable { let headRef: Ref?; let headRefOid: String? }
    struct Repository: Decodable { let pullRequest: PullRequest? }
    let repository: Repository?
  }

  private struct QueueLookup: Decodable {
    struct Queue: Decodable { let id: String }
    struct Repository: Decodable { let mergeQueue: Queue? }
    let repository: Repository?
  }

  private struct ItemData: Decodable {
    struct Node: Decodable {
      struct Review: Decodable { let state: String; let submittedAt: Date?; let authorCanPushToRepository: Bool; let author: Login? }
      struct News: Decodable {
        struct Commit: Decodable {
          struct Author: Decodable { let user: Login? }
          let committedDate: Date?
          let author: Author?
        }

        let __typename: String
        let commit: Commit?
        let createdAt: Date?
        let actor: Login?

        /// What happened, and when; a commit has its writer's name on GitHub only where that's known.
        var verdict: HostingVerdict? {
          switch __typename {
          case "PullRequestCommit": commit?.committedDate.map { HostingVerdict(kind: .pushed, actor: commit?.author?.user?.login ?? "", at: $0) }
          case "ClosedEvent": createdAt.map { HostingVerdict(kind: .closed, actor: actor?.login ?? "ghost", at: $0) }
          case "ReadyForReviewEvent": createdAt.map { HostingVerdict(kind: .ready, actor: actor?.login ?? "ghost", at: $0) }
          default: nil
          }
        }
      }

      struct Checked: Decodable {
        struct Commit: Decodable {
          struct Rollup: Decodable { let contexts: Connection<Check> }
          let statusCheckRollup: Rollup?
        }

        struct Check: Decodable {
          let name: String?
          let conclusion: String?
          let completedAt: Date?
          let context: String?
          let state: String?
          let createdAt: Date?

          var failed: Bool {
            ["FAILURE", "TIMED_OUT", "STARTUP_FAILURE", "ACTION_REQUIRED", "ERROR"].contains(conclusion ?? state ?? "")
          }
        }

        let commit: Commit
      }

      private enum Key: CodingKey { case issueState, title, updatedAt, author, additions, deletions, reviewThreads, reviews, mergedBy, headRefName, news, checkSuites }

      let item: HostingItem?

      init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: Key.self)
        if let state = try values.decodeIfPresent(String.self, forKey: .issueState) {
          item = try HostingItem(title: values.decode(String.self, forKey: .title), author: values.decodeIfPresent(Login.self, forKey: .author)?.login ?? "ghost",
                                 state: state == "OPEN" ? .open : .closed, updatedAt: values.decode(Date.self, forKey: .updatedAt), isIssue: true)
          return
        }
        let threads = try values.decodeIfPresent(Connection<TimelineData.Thread>.self, forKey: .reviewThreads)
        let additions = try values.decodeIfPresent(Int.self, forKey: .additions)
        let deletions = try values.decodeIfPresent(Int.self, forKey: .deletions)
        let merger = try values.decodeIfPresent(Login.self, forKey: .mergedBy)?.login
        let reviews = try (values.decodeIfPresent(Connection<Review>.self, forKey: .reviews)?.nodes ?? []).compactMap(\.self).compactMap { review in
          review.submittedAt.map {
            HostingVerdict(kind: review.state == "APPROVED" ? .approved : .changesRequested, actor: review.author?.login ?? "ghost", at: $0, counts: review.state != "APPROVED" || review.authorCanPushToRepository)
          }
        }
        let branch = try values.decodeIfPresent(String.self, forKey: .headRefName)
        let news = try (values.decodeIfPresent(Connection<News>.self, forKey: .news)?.nodes ?? []).compactMap { $0?.verdict }
        let checks = try (values.decodeIfPresent(Connection<Checked>.self, forKey: .checkSuites)?.nodes.first??.commit.statusCheckRollup?.contexts.nodes ?? []).compactMap(\.self)
        item = try Row(from: decoder).pullRequest(viewer: "").map { pull in
          let merged = pull.state == .merged ? pull.endedAt.map { HostingVerdict(kind: .merged, actor: merger ?? "ghost", at: $0) } : nil
          // GitHub closes what it merges.
          let happened = news.filter { $0.kind != .closed || pull.state != .merged }
          let failing = checks.filter(\.failed)
          return HostingItem(title: pull.title, author: pull.author, state: pull.state, updatedAt: pull.updatedAt, draft: pull.draft, additions: additions, deletions: deletions,
                             checks: pull.checkCounts, reviewDecision: pull.reviewDecision, threads: (threads?.nodes ?? []).compactMap { $0?.thread }, verdicts: reviews + (merged.map { [$0] } ?? []) + happened,
                             branch: branch, failing: failing.compactMap { $0.name ?? $0.context }, checkedAt: (failing.isEmpty ? checks : failing).compactMap { $0.completedAt ?? $0.createdAt }.max())
        }
      }
    }

    struct Repository: Decodable { let issueOrPullRequest: Node? }
    let repository: Repository?
  }

  private struct TimelineData: Decodable {
    struct Thread: Decodable {
      struct Comment: Decodable { let id: String; let url: String?; let body: String?; let createdAt: Date?; let author: Item.Author? }
      struct Opening: Decodable { let diffHunk: String? }
      let id: String?
      let isResolved: Bool
      let viewerCanResolve: Bool?
      let viewerCanUnresolve: Bool?
      let isOutdated: Bool?
      let path: String?
      let line: Int?
      let originalLine: Int?
      let originalStartLine: Int?
      let diffSide: String?
      /// The first comment's diff hunk: the diff from its hunk's header down to the line the thread is on.
      let opening: Connection<Opening>?
      let comments: Connection<Comment>

      var hunk: String? {
        opening?.nodes.first??.diffHunk
      }

      /// Whether this sign-in may resolve it, or unresolve it once resolved.
      var canResolve: Bool {
        (isResolved ? viewerCanUnresolve : viewerCanResolve) == true
      }

      /// A thread with all its replies; an outdated one keeps no line.
      var thread: HostingThread? {
        guard let path else { return nil }
        return HostingThread(path: path, line: line, resolved: isResolved, outdated: isOutdated ?? false,
                             comments: comments.nodes.compactMap(\.self).map {
                               HostingComment(actor: $0.author?.login ?? "ghost", body: $0.body ?? "", at: $0.createdAt, bot: $0.author?.isBot == true, picture: $0.author?.avatarUrl, url: $0.url)
                             },
                             side: diffSide, hunk: hunk, id: id, canResolve: canResolve, originalLine: originalLine,
                             originalStartLine: originalStartLine)
      }
    }

    struct ReviewComment: Decodable {
      let id: String; let path: String; let line: Int?; let originalLine: Int?; let outdated: Bool; let body: String; let author: Login?; let reactionGroups: [Group]?
    }

    struct Group: Decodable {
      struct Total: Decodable { let totalCount: Int }
      let content: String; let viewerHasReacted: Bool; let reactors: Total

      static func reactions(_ groups: [Self]?) -> [HostingReaction] {
        (groups ?? []).filter { $0.reactors.totalCount > 0 }.map { HostingReaction(content: $0.content, count: $0.reactors.totalCount, mine: $0.viewerHasReacted) }
      }
    }

    struct Item: Decodable {
      let __typename: String
      struct Author: Decodable {
        let __typename: String?
        let login: String
        let avatarUrl: String?

        var isBot: Bool {
          __typename == "Bot"
        }
      }

      let id: String?
      let author: Author?
      let actor: Login?
      let createdAt: Date?
      let submittedAt: Date?
      let body: String?
      let state: String?
      let comments: Connection<ReviewComment>?
      let requestedReviewer: Reviewer?
      let reactionGroups: [Group]?
      let authorAssociation: String?
      /// A comment's own page address.
      let url: String?

      func events(threads: [String: Thread]) -> [HostingEvent] {
        guard let id else { return [] }
        switch __typename {
        case "IssueComment":
          return [HostingEvent(id: id, event: "commented", actor: author?.login, at: createdAt, body: body ?? "", thread: nil, subject: id,
                               reactions: Group.reactions(reactionGroups), association: authorAssociation, bot: author?.isBot == true,
                               picture: author?.avatarUrl, url: url)]
        case "PullRequestReview":
          let review = HostingEvent(id: id, event: state?.lowercased() ?? "reviewed", actor: author?.login, at: submittedAt ?? createdAt, body: body ?? "", thread: nil,
                                    subject: id, reactions: Group.reactions(reactionGroups), review: id, association: authorAssociation, bot: author?.isBot == true,
                                    picture: author?.avatarUrl)
          // Each thread is one entry under the comment that opened it, with every reply in it, as GitHub's conversation shows it; a
          // reply sent with a later review stays in its thread.
          let lines = (comments?.nodes ?? []).compactMap(\.self).compactMap { comment -> HostingEvent? in
            let thread = threads[comment.id]
            if let first = thread?.comments.nodes.first??.id, first != comment.id {
              return nil
            }
            let replies = thread?.comments.nodes.compactMap(\.self).map {
              HostingComment(actor: $0.author?.login ?? "ghost", body: $0.body ?? "", at: $0.createdAt, bot: $0.author?.isBot == true, picture: $0.author?.avatarUrl)
            }
            return HostingEvent(id: comment.id, event: "review_comment", actor: comment.author?.login, at: submittedAt ?? createdAt, body: "",
                                thread: HostingThread(path: comment.path, line: comment.line, resolved: thread?.isResolved ?? false, outdated: comment.outdated,
                                                      comments: replies ?? [HostingComment(actor: comment.author?.login ?? "ghost", body: comment.body)],
                                                      hunk: thread?.hunk, id: thread?.id, canResolve: thread?.canResolve ?? false, originalLine: comment.originalLine),
                                subject: comment.id, reactions: Group.reactions(comment.reactionGroups), review: id)
          }
          // The review heads its line comments, as GitHub's "X reviewed · N comments" does.
          return [review] + lines
        case "ReviewRequestedEvent":
          // The body is who was asked: a person's login or a team's slug.
          let who = requestedReviewer?.login ?? requestedReviewer?.slug
          return [HostingEvent(id: id, event: "review_requested", actor: actor?.login, at: createdAt, body: who ?? "", thread: nil)]
        case "MergedEvent": return [HostingEvent(id: id, event: "merged", actor: actor?.login, at: createdAt, body: "", thread: nil)]
        case "ClosedEvent": return [HostingEvent(id: id, event: "closed", actor: actor?.login, at: createdAt, body: "", thread: nil)]
        case "ReopenedEvent": return [HostingEvent(id: id, event: "reopened", actor: actor?.login, at: createdAt, body: "", thread: nil)]
        default: return []
        }
      }
    }

    struct PullRequest: Decodable { let reviewThreads: Connection<Thread>; let timelineItems: Paged<Item> }
    struct Repository: Decodable { let pullRequest: PullRequest? }
    let repository: Repository?
  }

  private struct RESTCommit: Decodable {
    struct Commit: Decodable {
      struct Author: Decodable { let name: String?; let date: Date? }
      let message: String
      let author: Author?
    }

    struct Login: Decodable { let login: String }
    let sha: String
    let commit: Commit
    let author: Login?
  }

  private struct RESTFile: Decodable {
    let filename: String
    let status: String
    let additions: Int
    let deletions: Int
    let patch: String?
  }
}
