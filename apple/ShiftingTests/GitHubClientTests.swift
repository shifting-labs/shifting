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
@testable import Shifting
import Testing

struct GitHubClientTests {
  private static let row = """
  {"number": 12, "title": "Make a small improvement", "isDraft": false, "state": "OPEN", "updatedAt": "2033-05-18T03:33:20Z",
   "closedAt": null, "mergedAt": null, "headRefOid": "cccccccccccccccccccccccccccccccccccccccc", "author": {"login": "author-user"},
   "reviewRequests": {"nodes": [{"requestedReviewer": {"__typename": "User", "login": "Example-User"}}, {"requestedReviewer": {"__typename": "Team", "slug": "reviewers"}}]},
   "requests": {"nodes": [{"actor": {"login": "first-asker"}, "requestedReviewer": {"login": "example-user"}},
                          {"actor": {"login": "other-asker"}, "requestedReviewer": {"login": "someone-else"}},
                          {"actor": {"login": "latest-asker"}, "requestedReviewer": {"login": "example-user"}}]},
   "totalCommentsCount": 4, "labels": {"nodes": [{"name": "bug"}, null]}, "reviewDecision": "CHANGES_REQUESTED",
   "rollup": {"nodes": [{"commit": {"statusCheckRollup": {"state": "FAILURE", "contexts": {
     "checkRunCountsByState": [{"state": "SUCCESS", "count": 9}, {"state": "SKIPPED", "count": 1}, {"state": "TIMED_OUT", "count": 1}, {"state": "IN_PROGRESS", "count": 2}],
     "statusContextCountsByState": [{"state": "SUCCESS", "count": 1}, {"state": "ERROR", "count": 1}, {"state": "EXPECTED", "count": 1}]}}}}]}}
  """

  @Test func listsAWatchedRepositoryFlaggingThisPhonesReviewRequests() async throws {
    let token = HostingStub.route { _ in
      StubResponse(json: """
      {"data": {"viewer": {"login": "example-user"}, "repository": {"pullRequests": {"pageInfo": {"hasNextPage": true, "endCursor": "cursor-2"},
        "nodes": [\(Self.row), {"number": 13, "title": "Merged change", "isDraft": true, "state": "MERGED", "updatedAt": "2033-05-17T03:33:20Z",
          "closedAt": "2033-05-17T03:33:20Z", "mergedAt": "2033-05-17T03:33:20Z", "headRefOid": "dddddddddddddddddddddddddddddddddddddddd", "author": null,
          "reviewRequests": {"nodes": []}, "requests": {"nodes": []}, "rollup": {"nodes": []}}]}}}}
      """)
    }
    defer { HostingStub.forget(token) }
    let page = try await client(token).pullRequests(repository: "example/project", after: nil)
    let sent = try #require(HostingStub.requests(token).first { ($0.json?["variables"] as? [String: Any])?["owner"] != nil })
    #expect(sent.url == "https://api.github.com/graphql" && sent.method == "POST")
    let variables = try #require(sent.json?["variables"] as? [String: Any])
    #expect(variables["owner"] as? String == "example" && variables["name"] as? String == "project" && variables["after"] is NSNull)
    #expect(page.viewer == "example-user" && page.next == "cursor-2")
    let first = try #require(page.pullRequests.first)
    #expect(first.number == 12 && first.state == .open && first.checks == .failing && first.author == "author-user")
    #expect(first.checkCounts == CheckCounts(passed: 11, failed: 2, pending: 3) && first.comments == 4)
    #expect(first.requestedReviewers == ["Example-User", "reviewers"])
    #expect(first.viewerRequested && first.reviewRequester == "latest-asker")
    #expect(first.labels == ["bug"] && first.reviewDecision == "CHANGES_REQUESTED")
    let merged = try #require(page.pullRequests.last)
    #expect(merged.state == .merged && merged.draft && merged.author == "ghost" && merged.endedAt != nil && !merged.viewerRequested && merged.reviewRequester == nil)
    #expect(merged.checkCounts == nil && merged.comments == nil && merged.labels.isEmpty && merged.reviewDecision == nil)
    let query = try #require(sent.json?["query"] as? String)
    #expect(query.contains("checkRunCountsByState") && query.contains("totalCommentsCount"))
  }

  /// A busy repository's newest 30 can miss your own pull requests and the ones asking for your review; the first page asks
  /// GitHub's search for both, and a later page doesn't.
  @Test func theFirstPageAddsYourPullRequestsAndThoseAskingForYourReview() async throws {
    let light: @Sendable (Int, String) -> String = { number, author in
      """
      {"number": \(number), "title": "Change \(number)", "isDraft": false, "state": "OPEN", "updatedAt": "2033-05-17T03:33:20Z", "closedAt": null, "mergedAt": null,
       "headRefOid": "dddddddddddddddddddddddddddddddddddddddd", "author": {"login": "\(author)"}, "totalCommentsCount": 1, "rollup": {"nodes": []}}
      """
    }
    let token = HostingStub.route { request in
      let terms = (request.json?["variables"] as? [String: Any])?["terms"] as? String ?? ""
      if terms.contains("author:@me") {
        return StubResponse(json: #"{"data": {"search": {"nodes": [\#(light(5, "example-user")), \#(light(12, "example-user"))]}}}"#)
      }
      if terms.contains("review-requested:@me") {
        return StubResponse(json: #"{"data": {"search": {"nodes": [\#(light(7, "author-user").dropLast()), "reviewRequests": {"nodes": [{"requestedReviewer": {"__typename": "Team", "slug": "reviewers"}}]}, "requests": {"nodes": []}}]}}}"#)
      }
      return StubResponse(json: #"{"data": {"viewer": {"login": "example-user"}, "repository": {"pullRequests": {"pageInfo": {"hasNextPage": true, "endCursor": "cursor-2"}, "nodes": [\#(light(12, "example-user")), \#(light(30, "author-user"))]}}}}"#)
    }
    defer { HostingStub.forget(token) }
    let page = try await client(token).pullRequests(repository: "example/project", after: nil)
    #expect(page.pullRequests.map(\.number) == [12, 30, 5, 7] && page.next == "cursor-2")
    // A team request counts: the search found it asking for this account's review.
    #expect(page.pullRequests.filter(\.viewerRequested).map(\.number) == [7])
    let terms = HostingStub.requests(token).compactMap { ($0.json?["variables"] as? [String: Any])?["terms"] as? String }.sorted()
    #expect(terms == ["repo:example/project is:pr author:@me sort:updated-desc", "repo:example/project is:pr is:open review-requested:@me sort:updated-desc"])
    _ = try await client(token).pullRequests(repository: "example/project", after: "cursor-2")
    #expect(HostingStub.requests(token).count == 4)
  }

  /// GitHub does the filtering, as its own app does; the phone asks for one page and names where the next starts.
  @Test func searchAsksGitHubForOnePageOfTheFilteredList() async throws {
    let token = HostingStub.route { _ in
      StubResponse(json: #"{"data": {"viewer": {"login": "example-user"}, "search": {"pageInfo": {"hasNextPage": true, "endCursor": "page-2"}, "nodes": [\#(Self.row.dropLast()), "repository": {"nameWithOwner": "example/project"}}]}}}"#)
    }
    defer { HostingStub.forget(token) }
    let search = HostingPullRequestSearch(repositories: ["example/project", "example/other"], involvement: .reviewRequested, closed: true, text: " flaky test ")
    let page = try await client(token).searchPullRequests(search, after: "page-1")
    let variables = try #require(HostingStub.requests(token).first?.json?["variables"] as? [String: Any])
    #expect(variables["terms"] as? String == "is:pr is:closed review-requested:@me repo:example/project repo:example/other flaky test sort:updated-desc")
    #expect(variables["after"] as? String == "page-1")
    #expect(page.next == "page-2" && page.pullRequests.map(\.repository) == ["example/project"])
    #expect(page.pullRequests.first?.pullRequest.viewerRequested == true)
    #expect(GitHubClient.terms(HostingPullRequestSearch(repositories: ["a/b"])) == "is:pr is:open repo:a/b sort:updated-desc")
  }

  /// Issues come from GitHub's search like pull requests, a page of the chosen list at a time; one issue reads with its latest
  /// comments.
  @Test func searchesIssuesAndReadsOneWithItsLatestComments() async throws {
    let issue = """
    {"number": 8, "title": "Show an estimated date", "state": "CLOSED", "updatedAt": "2033-05-18T03:33:20Z", "author": {"login": "author-user"},
     "repository": {"nameWithOwner": "example/project"}, "labels": {"nodes": [{"name": "bug"}]}, "comments": {"totalCount": 2}, "linked": {"totalCount": 1}
    """
    let token = HostingStub.route { request in
      if (request.json?["variables"] as? [String: Any])?["terms"] != nil {
        return StubResponse(json: #"{"data": {"search": {"pageInfo": {"hasNextPage": true, "endCursor": "page-2"}, "nodes": [\#(issue)}]}}}"#)
      }
      return StubResponse(json: #"{"data": {"repository": {"issue": \#(issue), "body": "Steps", "url": "https://github.com/example/project/issues/8", "thread": {"nodes": [{"author": null, "createdAt": "2033-05-18T03:00:00Z", "body": "Seen too"}]}, "assignees": {"nodes": [{"login": "author-user"}]}, "milestone": {"title": "Next"}, "closedByPullRequestsReferences": {"nodes": [{"number": 9, "title": "Add the date", "state": "MERGED"}]}}}}}"#)
    }
    defer { HostingStub.forget(token) }
    let search = HostingIssueSearch(repositories: ["example/project"], involvement: .mentioned, closed: true, text: " date ")
    let page = try await client(token).searchIssues(search, after: nil)
    let variables = try #require(HostingStub.requests(token).first?.json?["variables"] as? [String: Any])
    #expect(variables["terms"] as? String == "is:issue is:closed mentions:@me repo:example/project date sort:updated-desc")
    let found = try #require(page.issues.first)
    #expect(page.next == "page-2" && found.repository == "example/project" && found.number == 8 && found.closed && found.author == "author-user")
    #expect(found.labels == ["bug"] && found.comments == 2 && found.linkedPullRequests == 1)
    #expect(GitHubClient.terms(HostingIssueSearch(repositories: ["a/b"])) == "is:issue is:open assignee:@me repo:a/b sort:updated-desc")
    let detail = try await client(token).issue(repository: "example/project", number: 8)
    #expect(detail.issue == found && detail.body == "Steps" && detail.url == "https://github.com/example/project/issues/8")
    #expect(detail.comments.map(\.author) == ["ghost"] && detail.comments.first?.body == "Seen too")
    #expect(detail.assignees == ["author-user"] && detail.milestone == "Next" && detail.linked == [HostingLink(number: 9, title: "Add the date", closed: true)])
  }

  @Test func readsWhatAChatLinksWhicheverKindItIsWithEachCommentsOwnAddress() async throws {
    let token = HostingStub.route { request in
      let number = (request.json?["variables"] as? [String: Any])?["number"] as? Int
      let row = String(Self.row.trimmingCharacters(in: .whitespacesAndNewlines).dropLast())
      let item = switch number {
      case 12: """
        \(row), "__typename": "PullRequest", "additions": 5, "deletions": 2, "reviews": {"nodes": [
          {"state": "CHANGES_REQUESTED", "submittedAt": "2033-05-17T03:33:20Z", "authorCanPushToRepository": true, "author": {"login": "sam-example"}},
          {"state": "APPROVED", "submittedAt": "2033-05-18T03:33:20Z", "authorCanPushToRepository": false, "author": null}]},
          "reviewThreads": {"nodes": [{"id": "T1", "isResolved": false, "isOutdated": false,
          "path": "src/a.ts", "line": 3, "originalLine": 3, "originalStartLine": null, "diffSide": "RIGHT", "opening": {"nodes": [{"diffHunk": "@@ -1 +1 @@"}]}, "comments": {"nodes": [
            {"id": "C1", "url": "https://github.com/example/project/pull/12#discussion_r99", "body": "Cap it?", "createdAt": "2033-05-17T03:33:20Z", "author": {"__typename": "User", "login": "sam-example"}}]}}]}}
        """
      case 13: #"{"__typename": "Issue", "title": "Slow start", "issueState": "CLOSED", "updatedAt": "2033-05-17T03:33:20Z", "author": null}"#
      default: "null"
      }
      return StubResponse(json: #"{"data": {"repository": {"issueOrPullRequest": \#(item)}}}"#)
    }
    defer { HostingStub.forget(token) }
    let pull = try await client(token).item(repository: "example/project", number: 12, threads: true)
    #expect(!pull.isIssue && pull.state == .open && pull.author == "author-user" && pull.additions == 5 && pull.deletions == 2 && pull.checks?.passed == 11)
    #expect(pull.threads.first?.hunk == "@@ -1 +1 @@" && pull.threads.first?.comments.first?.url?.hasSuffix("#discussion_r99") == true)
    let day = Date(timeIntervalSince1970: 2_000_000_000 - 24 * 3600)
    #expect(pull.verdicts == [.init(kind: .changesRequested, actor: "sam-example", at: day), .init(kind: .approved, actor: "ghost", at: day.addingTimeInterval(24 * 3600), counts: false)])
    let issue = try await client(token).item(repository: "example/project", number: 13, threads: false)
    #expect(issue.isIssue && issue.state == .closed && issue.author == "ghost" && issue.title == "Slow start")
    await #expect(throws: HostingClientError.notFound) { try await client(token).item(repository: "example/project", number: 14, threads: false) }
  }

  @Test func readsDetailChecksAndWritePermissionFromAnEnterpriseServer() async throws {
    let row = Self.row.dropLast()
    let token = HostingStub.route { _ in
      StubResponse(json: """
      {"data": {"viewer": {"login": "example-user"}, "repository": {"viewerPermission": "WRITE", "pullRequest": \(row),
        "body": "Summary", "headRefName": "feature", "baseRefName": "main", "additions": 163, "deletions": 8,
        "url": "https://github.example.com/example/project/pull/12", "isMergeQueueEnabled": true, "isInMergeQueue": false, "autoMergeRequest": null,
        "mergeStateStatus": "BLOCKED",
        "commitCount": {"totalCount": 3}, "allLabels": {"nodes": [{"name": "performance"}]},
        "mergedBy": {"login": "maintainer"}, "mergeCommit": {"abbreviatedOid": "0f9a8e7"},
        "viewerCanDeleteHeadRef": true, "headRef": {"id": "ref-1"},
        "latestReviews": {"nodes": [{"state": "APPROVED", "author": {"login": "a"}}, {"state": "CHANGES_REQUESTED", "author": {"login": "b"}}, {"state": "APPROVED", "author": null}]},
        "assignees": {"nodes": [{"login": "maintainer"}]}, "milestone": null, "closingIssuesReferences": {"nodes": [{"number": 4, "title": "Slow cart", "state": "OPEN"}]},
        "checkSuites": {"nodes": [{"commit": {"statusCheckRollup": {"contexts": {"nodes": [
          {"__typename": "CheckRun", "name": "build", "status": "COMPLETED", "conclusion": "FAILURE", "startedAt": "2033-05-18T03:00:00Z", "completedAt": "2033-05-18T03:10:00Z",
           "databaseId": 77, "detailsUrl": "https://github.example.com/example/project/actions/runs/5/job/77"},
          {"__typename": "StatusContext", "context": "ci/legacy", "state": "PENDING", "createdAt": "2033-05-18T03:00:00Z"}]}}}}]}}}}}
      """)
    }
    defer { HostingStub.forget(token) }
    let detail = try await client(token, host: "github.example.com").pullRequest(repository: "example/project", number: 12)
    #expect(HostingStub.requests(token).map(\.url) == ["https://github.example.com/api/graphql"])
    #expect(detail.viewerCanWrite && detail.body == "Summary" && detail.headRef == "feature" && detail.baseRef == "main")
    #expect(detail.checks.map(\.name) == ["build", "ci/legacy"])
    #expect(detail.checks.first?.conclusion == "failure" && detail.checks.last?.status == "in_progress" && detail.checks.last?.conclusion == nil)
    #expect(detail.checks.map(\.job) == [77, nil])
    #expect(detail.facts == HostingPullRequestFacts(commits: 3, additions: 163, deletions: 8, approvals: 2, labels: ["performance"],
                                                    url: "https://github.example.com/example/project/pull/12", merge: .queue, mergePending: false,
                                                    mergeState: "blocked", reviewDecision: "CHANGES_REQUESTED",
                                                    mergedBy: "maintainer", mergeCommit: "0f9a8e7",
                                                    canDeleteBranch: true,
                                                    reviewers: [HostingReviewer(login: "a", state: "APPROVED"), HostingReviewer(login: "b", state: "CHANGES_REQUESTED")],
                                                    assignees: ["maintainer"], linked: [HostingLink(number: 4, title: "Slow cart", closed: false)]))
  }

  @Test func timelineMarksResolvedThreadsAndKeepsReviewOrder() async throws {
    let token = HostingStub.route { _ in
      StubResponse(json: """
      {"data": {"repository": {"pullRequest": {
        "reviewThreads": {"nodes": [{"id": "PRRT_1", "isResolved": true, "isOutdated": false, "path": "src/App.swift", "line": 10, "diffSide": "RIGHT",
                                     "viewerCanResolve": false, "viewerCanUnresolve": true,
                                     "opening": {"nodes": [{"diffHunk": "@@ -9,2 +9,2 @@\\n keep\\n+let name = 1"}]},
                                     "comments": {"nodes": [{"id": "comment-1", "body": "Rename this", "createdAt": "2033-05-18T03:05:00Z", "author": {"login": "example-user"}},
                                                            {"id": "comment-9", "body": "Renamed", "createdAt": null, "author": {"__typename": "Bot", "login": "helper-bot"}}]}},
                                    {"isResolved": false, "isOutdated": true, "path": "src/App.swift", "line": null, "originalLine": 7, "diffSide": "LEFT", "comments": {"nodes": [{"id": "comment-2"}]}}]},
        "timelineItems": {"pageInfo": {"hasNextPage": false, "endCursor": null}, "nodes": [
          {"__typename": "IssueComment", "id": "issue-1", "url": "https://github.com/owner/repo/pull/41#issuecomment-7", "author": {"login": "author-user"},
           "createdAt": "2033-05-18T03:00:00Z", "body": "Ready for review",
           "reactionGroups": [{"content": "THUMBS_UP", "viewerHasReacted": true, "reactors": {"totalCount": 2}}, {"content": "EYES", "viewerHasReacted": false, "reactors": {"totalCount": 0}}]},
          {"__typename": "PullRequestReview", "id": "review-1", "author": {"login": "example-user"}, "submittedAt": "2033-05-18T03:05:00Z", "createdAt": "2033-05-18T03:04:00Z",
           "state": "CHANGES_REQUESTED", "body": "Two notes", "comments": {"nodes": [
             {"id": "comment-1", "path": "src/App.swift", "line": 10, "outdated": false, "body": "Rename this", "author": {"login": "example-user"}},
             {"id": "comment-2", "path": "src/App.swift", "line": null, "originalLine": 7, "outdated": true, "body": "Old line", "author": {"login": "example-user"}}]}},
          {"__typename": "PullRequestReview", "id": "review-2", "author": {"login": "example-user"}, "submittedAt": null, "createdAt": "2033-05-18T03:06:00Z",
           "state": "COMMENTED", "body": "", "comments": {"nodes": [{"id": "comment-3", "path": "README.md", "line": 2, "outdated": false, "body": "Typo", "author": null}]}},
          {"__typename": "ReviewRequestedEvent", "id": "request-1", "actor": {"login": "author-user"}, "createdAt": "2033-05-18T03:30:00Z", "requestedReviewer": {"slug": "reviewers"}},
          {"__typename": "MergedEvent", "id": "merged-1", "actor": {"login": "author-user"}, "createdAt": "2033-05-18T04:00:00Z"},
          {"__typename": "PullRequestReview", "id": "review-3", "author": {"__typename": "Bot", "login": "helper-bot"}, "submittedAt": "2033-05-18T04:10:00Z",
           "state": "COMMENTED", "body": "", "comments": {"nodes": [{"id": "comment-9", "path": "src/App.swift", "line": 10, "outdated": false, "body": "Renamed", "author": null}]}}]}}}}}
      """)
    }
    defer { HostingStub.forget(token) }
    let page = try await client(token).timeline(repository: "example/project", number: 12, after: nil)
    #expect(page.next == nil)
    // A review heads its line comments, even with nothing written on it.
    #expect(page.events.map(\.event) == ["commented", "changes_requested", "review_comment", "review_comment", "commented", "review_comment", "review_requested", "merged",
                                         "commented"])
    #expect(page.events.map(\.review) == [nil, "review-1", "review-1", "review-1", "review-2", "review-2", nil, nil, "review-3"])
    // A reply sent with a later review stays in its thread, under the comment that opened it; an app's account reads as a bot.
    #expect(page.events[2].thread?.comments.map(\.body) == ["Rename this", "Renamed"] && page.events.last?.bot == true && page.events[0].bot == false)
    #expect(page.events[6].body == "reviewers")
    #expect(page.events[2].thread?.resolved == true && page.events[3].thread?.resolved == false && page.events[3].thread?.outdated == true)
    #expect(page.events[5].thread?.comments.first?.actor == "ghost")
    // Every thread with all its replies, for the files' diffs; an outdated one keeps no line.
    #expect(page.threads.map(\.line) == [10, nil] && page.threads.map(\.side) == ["RIGHT", "LEFT"] && page.threads.map(\.outdated) == [false, true])
    #expect(page.threads.first?.comments.map(\.actor) == ["example-user", "helper-bot"] && page.threads.first?.comments.last?.body == "Renamed")
    // A reply an app wrote is marked, so the page can keep its report compact.
    #expect(page.threads.first?.comments.map(\.bot) == [false, true])
    #expect(page.events[0].subject == "issue-1" && page.events[0].reactions == [HostingReaction(content: "THUMBS_UP", count: 2, mine: true)])
    // A comment keeps its own page, for Copy link and Open on GitHub.
    #expect(page.events[0].url == "https://github.com/owner/repo/pull/41#issuecomment-7" && page.events[1].url == nil)
    #expect(page.events[2].subject == "comment-1" && page.events[2].reactions.isEmpty)
    // A line comment carries the lines its thread is on; a thread read without them has none.
    #expect(page.events[2].thread?.hunk == "@@ -9,2 +9,2 @@\n keep\n+let name = 1" && page.events[3].thread?.hunk == nil)
    // It carries the thread's id and whether this sign-in may change it: a resolved one by Unresolve; a thread read without them can't.
    #expect(page.events[2].thread?.id == "PRRT_1" && page.events[2].thread?.canResolve == true)
    #expect(page.events[3].thread?.id == nil && page.events[3].thread?.canResolve == false)
    // An outdated one still names the line it was written on, for its header.
    #expect(page.events[3].thread?.originalLine == 7 && page.threads.map(\.originalLine) == [nil, 7])
  }

  /// One person asking several reviewers at once reads as one line naming them, as on GitHub; a later request stays its own.
  @Test @MainActor func backToBackReviewRequestsReadAsOneLine() {
    func asked(_ id: Int64, _ actor: String, _ minute: Int64, _ who: String) -> ReadPREvent {
      ReadPREvent(id: id, event: "review_requested", actor: actor, at: minute * 60000, body: who, thread: nil, truncated: false)
    }
    let rows = PullRequestTimeline.grouped([asked(1, "alex", 0, "sam"), asked(2, "alex", 1, "kim"), asked(3, "alex", 2, "sam"), asked(4, "riley", 3, "jo"),
                                            asked(5, "riley", 30, "lee"), asked(6, "riley", 31, "")])
    #expect(rows.map(\.event.id) == [1, 4, 5] && rows.map(\.reviewers) == [["sam", "kim", "sam"], ["jo"], ["lee"]])
    #expect(PullRequestTimeline.requested(rows[0].reviewers) == "requested a review from kim and sam")
    #expect(PullRequestTimeline.requested([]) == "requested a review")
    #expect(PullRequestTimeline.requested(["d", "c", "b", "a", "e"]) == "requested a review from a, b, c, and 2 other reviewers")
  }

  @Test func filesUseRESTPagesAndKeepMissingPatchesMissing() async throws {
    let token = HostingStub.route { request in
      // GraphQL alone says which files this sign-in marked viewed.
      request.url.hasSuffix("graphql") ? StubResponse(json: """
      {"data": {"repository": {"pullRequest": {"id": "PR_1", "files": {"nodes": [{"path": "src/App.swift", "viewerViewedState": "VIEWED"},
        {"path": "assets/logo.png", "viewerViewedState": "UNVIEWED"}]}}}}}
      """) : StubResponse(json: """
      [{"filename": "src/App.swift", "status": "modified", "additions": 3, "deletions": 1, "patch": "@@ -1 +1 @@\\n-old\\n+new"},
       {"filename": "assets/logo.png", "status": "added", "additions": 0, "deletions": 0}]
      """, headers: ["Link": #"<https://api.github.com/repos/example/project/pulls/12/files?page=3>; rel="next""#])
    }
    defer { HostingStub.forget(token) }
    let page = try await client(token).files(repository: "example/project", number: 12, after: "2")
    #expect(Set(HostingStub.requests(token).map(\.url)) == ["https://api.github.com/repos/example/project/pulls/12/files?per_page=30&page=2", "https://api.github.com/graphql"])
    #expect(page.next == "3" && page.files.count == 2)
    #expect(page.files.first?.patch?.contains("+new") == true && page.files.last?.patch == nil)
    #expect(page.files.map(\.viewed) == [true, false])
  }

  /// A read sends back the ETag of the answer it kept, and an unchanged answer (304) reuses that one, with its next page; a
  /// permalink's file reads the same way.
  @Test func unchangedAnswersAreReusedByTheirETag() async throws {
    let token = HostingStub.route { request in
      if request.url.hasSuffix("graphql") {
        return StubResponse(json: #"{"data": {"repository": null}}"#)
      }
      if request.ifNoneMatch == "\"v1\"" {
        return StubResponse(status: 304, json: "")
      }
      if request.url.contains("/contents/") {
        return StubResponse(json: #"{"content": "b25lCnR3bwo="}"#, headers: ["ETag": "\"v1\""])
      }
      return StubResponse(json: #"[{"filename": "a.swift", "status": "modified", "additions": 1, "deletions": 0, "patch": "@@ -1 +1 @@\n+x"}]"#,
                          headers: ["ETag": "\"v1\"", "Link": #"<https://api.github.com/repos/example/project/pulls/12/files?page=2>; rel="next""#])
    }
    defer { HostingStub.forget(token) }
    let first = try await client(token).files(repository: "example/project", number: 12, after: nil)
    let second = try await client(token).files(repository: "example/project", number: 12, after: nil)
    #expect(second.files == first.files && second.next == "2" && first.files.count == 1)
    let sha = String(repeating: "a", count: 40)
    let text = try await client(token).file(repository: "example/project", path: "src/a.swift", ref: sha)
    #expect(try await client(token).file(repository: "example/project", path: "src/a.swift", ref: sha) == text && text == "one\ntwo\n")
    // Each address sent its tag back the second time; the viewed marks were read once for both pages.
    let reads = HostingStub.requests(token)
    #expect(reads.filter { !$0.url.hasSuffix("graphql") }.map(\.ifNoneMatch) == [nil, "\"v1\"", nil, "\"v1\""])
    #expect(reads.count { $0.url.hasSuffix("graphql") } == 1)
  }

  @Test func commitsReadEveryPageOldestFirst() async throws {
    let token = HostingStub.route { request in
      request.url.hasSuffix("page=1")
        ? StubResponse(json: """
        [{"sha": "\(String(repeating: "a", count: 40))", "commit": {"message": "Add the parser\\n\\nDetails", "author": {"name": "Alex", "date": "2033-05-18T03:33:20Z"}}, "author": {"login": "alex"}}]
        """, headers: ["Link": #"<https://api.github.com/repos/example/project/pulls/12/commits?page=2>; rel="next""#])
        : StubResponse(json: """
        [{"sha": "\(String(repeating: "b", count: 40))", "commit": {"message": "Fix the parser", "author": {"name": "Sam", "date": null}}, "author": null}]
        """)
    }
    defer { HostingStub.forget(token) }
    let commits = try await client(token).commits(repository: "example/project", number: 12)
    #expect(HostingStub.requests(token).map(\.url) == ["https://api.github.com/repos/example/project/pulls/12/commits?per_page=100&page=1",
                                                       "https://api.github.com/repos/example/project/pulls/12/commits?per_page=100&page=2"])
    #expect(commits.map(\.title) == ["Add the parser", "Fix the parser"] && commits.map(\.author) == ["alex", "Sam"])
    #expect(commits.first?.at != nil && commits.last?.at == nil)
  }

  @Test func reportsSignInLimitsAndMissingPullRequestsDistinctly() async throws {
    let cases: [(StubResponse, HostingClientError)] = [
      (StubResponse(status: 401, json: "{}"), .unauthorized),
      (StubResponse(status: 403, json: "{}", headers: ["X-RateLimit-Remaining": "0"]), .rateLimited),
      (StubResponse(json: #"{"data": null, "errors": [{"type": "NOT_FOUND"}]}"#), .notFound),
      (StubResponse(json: #"{"data": {"viewer": {"login": "example-user"}, "repository": null}}"#), .notFound),
      (StubResponse(json: "not json"), .invalidResponse),
    ]
    for (response, expected) in cases {
      let token = HostingStub.route { _ in response }
      defer { HostingStub.forget(token) }
      await #expect(throws: expected) { try await client(token).pullRequests(repository: "example/project", after: nil) }
    }
    await #expect(throws: HostingClientError.invalidResponse) { try await client("unused").pullRequests(repository: "example/../project", after: nil) }
  }

  private func client(_ token: String, host: String = "github.com") -> GitHubClient {
    GitHubClient(account: HostingAccount(provider: .github, serverHost: host, login: "example-user"), token: token, session: HostingStub.session)
  }
}
