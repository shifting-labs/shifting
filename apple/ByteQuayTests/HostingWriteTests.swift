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
@testable import ByteQuay
import Foundation
import Testing

struct HostingWriteTests {
  private static let head = String(repeating: "c", count: 40)

  @Test func gitHubReviewsTheDisplayedHeadAndClosesByState() async {
    let token = HostingStub.route { _ in StubResponse(json: "{}") }
    defer { HostingStub.forget(token) }
    #expect(await outcome { try await github(token).write(.review(.approve, body: ""), repository: "example/project", number: 12, head: Self.head) }
      == .success(.reviewed(.approve)))
    #expect(await outcome { try await github(token).write(.review(.requestChanges, body: "Please add a test"), repository: "example/project", number: 12, head: Self.head) }
      == .success(.reviewed(.requestChanges)))
    #expect(await outcome { try await github(token).write(.close, repository: "example/project", number: 12, head: Self.head) } == .success(.closed))
    let sent = HostingStub.requests(token)
    #expect(sent.map(\.method) == ["POST", "POST", "PATCH"])
    #expect(sent.map(\.url) == ["https://api.github.com/repos/example/project/pulls/12/reviews", "https://api.github.com/repos/example/project/pulls/12/reviews",
                                "https://api.github.com/repos/example/project/pulls/12"])
    #expect(sent[0].json?["commit_id"] as? String == Self.head && sent[0].json?["event"] as? String == "APPROVE")
    #expect(sent[1].json?["event"] as? String == "REQUEST_CHANGES" && sent[1].json?["body"] as? String == "Please add a test")
    #expect(sent[2].json?["state"] as? String == "closed")
  }

  /// Delete branch looks up the head branch, then deletes that ref; a branch already gone sends nothing.
  @Test func gitHubDeletesTheHeadBranchOnlyWhileItExists() async {
    let token = HostingStub.route { request in
      let query = request.json?["query"] as? String ?? ""
      return StubResponse(json: query.contains("deleteRef") ? #"{"data": {"deleteRef": {"clientMutationId": null}}}"#
        : #"{"data": {"repository": {"pullRequest": {"headRef": {"id": "ref-1"}}}}}"#)
    }
    defer { HostingStub.forget(token) }
    #expect(await outcome { try await github(token).write(.deleteBranch, repository: "example/project", number: 12, head: Self.head) } == .success(.branchDeleted))
    let sent = HostingStub.requests(token)
    #expect(sent.count == 2 && (sent[1].json?["variables"] as? [String: Any])?["id"] as? String == "ref-1")
    let gone = HostingStub.route { _ in StubResponse(json: #"{"data": {"repository": {"pullRequest": {"headRef": null}}}}"#) }
    defer { HostingStub.forget(gone) }
    #expect(await outcome { try await github(gone).write(.deleteBranch, repository: "example/project", number: 12, head: Self.head) }
      == .failure(.refused("The branch is already deleted.")))
    #expect(HostingStub.requests(gone).count == 1)
  }

  /// A comment goes on the conversation: an issue comment on GitHub for both, a merge request or issue note on GitLab.
  @Test func commentsPostToTheConversation() async throws {
    let token = HostingStub.route { _ in StubResponse(json: "{}") }
    defer { HostingStub.forget(token) }
    try await github(token).comment(repository: "example/project", number: 12, pullRequest: true, body: "Looks good @riley")
    try await gitlab(token).comment(repository: "group/project", number: 7, pullRequest: true, body: "Thanks")
    try await gitlab(token).comment(repository: "group/project", number: 8, pullRequest: false, body: "Seen too")
    let sent = HostingStub.requests(token)
    #expect(sent.map(\.method) == ["POST", "POST", "POST"])
    #expect(sent[0].url.hasSuffix("/repos/example/project/issues/12/comments") && sent[0].json?["body"] as? String == "Looks good @riley")
    #expect(sent[1].url.hasSuffix("/merge_requests/7/notes") && sent[2].url.hasSuffix("/issues/8/notes"))
  }

  @Test func gitHubReactionsAddAndRemoveOnlyKnownEmoji() async throws {
    let token = HostingStub.route { _ in StubResponse(json: #"{"data": {"addReaction": {"clientMutationId": null}}}"#) }
    defer { HostingStub.forget(token) }
    try await github(token).react(subject: "comment-node", content: "HEART", add: true)
    try await github(token).react(subject: "comment-node", content: "HEART", add: false)
    await #expect(throws: HostingWriteError.self) { try await github(token).react(subject: "comment-node", content: "SKULL", add: true) }
    let sent = HostingStub.requests(token)
    #expect(sent.count == 2 && sent.allSatisfy { $0.url == "https://api.github.com/graphql" })
    #expect((sent[0].json?["query"] as? String)?.contains("addReaction") == true && (sent[1].json?["query"] as? String)?.contains("removeReaction") == true)
    let variables = try #require(sent[0].json?["variables"] as? [String: Any])
    #expect(variables["subject"] as? String == "comment-node" && variables["content"] as? String == "HEART")
  }

  /// Resolve and Unresolve go to GitHub's thread mutations by the thread's id; GitLab threads aren't offered and refuse.
  @Test func reviewThreadsResolveAndUnresolveOnGitHub() async {
    let token = HostingStub.route { _ in StubResponse(json: #"{"data": {"resolveReviewThread": {"thread": {"isResolved": true}}}}"#) }
    defer { HostingStub.forget(token) }
    #expect(await outcome { try await github(token).write(.resolve(thread: "PRRT_1", resolved: true), repository: "example/project", number: 12, head: Self.head) }
      == .success(.resolved(true)))
    #expect(await outcome { try await github(token).write(.resolve(thread: "PRRT_1", resolved: false), repository: "example/project", number: 12, head: Self.head) }
      == .success(.resolved(false)))
    let sent = HostingStub.requests(token)
    #expect(sent.count == 2 && sent.allSatisfy { $0.url == "https://api.github.com/graphql" && ($0.json?["variables"] as? [String: Any])?["thread"] as? String == "PRRT_1" })
    #expect((sent[0].json?["query"] as? String)?.contains("resolveReviewThread") == true && (sent[1].json?["query"] as? String)?.contains("unresolveReviewThread") == true)
    guard case .failure(.refused) = await outcome({ try await gitlab(token).write(.resolve(thread: "1", resolved: true), repository: "group/project", number: 7, head: Self.head) })
    else { Issue.record("GitLab resolved a thread"); return }
    #expect(HostingStub.requests(token).count == 2)
  }

  @Test func gitHubMergeFollowsTheBranchMergeQueue() async throws {
    for (queue, entry, expected) in [("null", "null", HostingWriteResult.merged), (#"{"id": "queue"}"#, "null", .autoMergeEnabled),
                                     (#"{"id": "queue"}"#, #"{"state": "QUEUED"}"#, .mergeQueued)]
    {
      let token = HostingStub.route { request in
        let query = request.json?["query"] as? String ?? ""
        if query.contains("baseRefName") {
          return StubResponse(json: #"{"data": {"repository": {"pullRequest": {"id": "pull-node", "baseRefName": "main"}}}}"#)
        }
        if query.contains("mergeQueue(branch") {
          return StubResponse(json: #"{"data": {"repository": {"mergeQueue": \#(queue)}}}"#)
        }
        if query.contains("enablePullRequestAutoMerge") {
          return StubResponse(json: #"{"data": {"enablePullRequestAutoMerge": {"pullRequest": {"autoMergeRequest": {"enabledAt": "2033-05-18T03:33:20Z"}, "mergeQueueEntry": \#(entry)}}}}"#)
        }
        return StubResponse(json: #"{"merged": true, "sha": "dddddddddddddddddddddddddddddddddddddddd"}"#)
      }
      defer { HostingStub.forget(token) }
      #expect(await outcome { try await github(token).write(.merge, repository: "example/project", number: 12, head: Self.head) } == .success(expected))
      let sent = HostingStub.requests(token)
      if expected == .merged {
        let merge = try #require(sent.last)
        #expect(merge.method == "PUT" && merge.url == "https://api.github.com/repos/example/project/pulls/12/merge")
        #expect(merge.json?["sha"] as? String == Self.head && merge.json?["merge_method"] as? String == "rebase")
      } else {
        let variables = try #require(sent.last?.json?["variables"] as? [String: Any])
        #expect(variables["id"] as? String == "pull-node" && variables["head"] as? String == Self.head)
      }
    }
  }

  @Test func gitHubEnqueuesWhenTheHostRequiresItsMergeQueue() async {
    let token = HostingStub.route { request in
      let query = request.json?["query"] as? String ?? ""
      if query.contains("baseRefName") {
        return StubResponse(json: #"{"data": {"repository": {"pullRequest": {"id": "pull-node", "baseRefName": "main"}}}}"#)
      }
      if query.contains("mergeQueue(branch") {
        return StubResponse(json: #"{"data": {"repository": {"mergeQueue": null}}}"#)
      }
      if query.contains("enqueuePullRequest") {
        return StubResponse(json: #"{"data": {"enqueuePullRequest": {"mergeQueueEntry": {"state": "QUEUED"}}}}"#)
      }
      return StubResponse(status: 405, json: #"{"message": "Changes must be made through the merge queue"}"#)
    }
    defer { HostingStub.forget(token) }
    #expect(await outcome { try await github(token).write(.merge, repository: "example/project", number: 12, head: Self.head) } == .success(.mergeQueued))
  }

  @Test func refusalsCarryTheHostsReasonAndOnlyAnUnsentRequestIsCalledUnsent() async {
    let cases: [(StubResponse, Result<HostingWriteResult, HostingWriteError>)] = [
      // GitHub's actual answer when an author approves their own pull request.
      (StubResponse(status: 422, json: #"{"message": "Unprocessable Entity", "errors": ["Review Can not approve your own pull request"], "status": "422"}"#),
       .failure(.refused("Review Can not approve your own pull request"))),
      (StubResponse(status: 422, json: #"{"message": "Validation Failed", "errors": [{"resource": "PullRequestReview", "code": "custom", "message": "Review is invalid"}]}"#),
       .failure(.refused("Review is invalid"))),
      (StubResponse(status: 401, json: "{}"), .failure(.refused(HostingClientError.unauthorized.localizedDescription))),
      (StubResponse(status: 502, json: "{}"), .failure(.unknown)),
      (StubResponse(failure: .timedOut), .failure(.unknown)),
      (StubResponse(failure: .networkConnectionLost), .failure(.unknown)),
      (StubResponse(failure: .notConnectedToInternet), .failure(.refused("The server could not be reached from this iPhone; nothing was sent."))),
    ]
    for (response, expected) in cases {
      let token = HostingStub.route { _ in response }
      defer { HostingStub.forget(token) }
      #expect(await outcome { try await github(token).write(.review(.approve, body: ""), repository: "example/project", number: 12, head: Self.head) } == expected)
    }
    let token = HostingStub.route { _ in StubResponse(json: #"{"errors": [{"message": "Pull request is in clean status"}]}"#) }
    defer { HostingStub.forget(token) }
    #expect(await outcome { try await github(token).write(.merge, repository: "example/project", number: 12, head: Self.head) }
      == .failure(.refused(HostingClientError.invalidResponse.localizedDescription)))
    #expect(HostingStub.requests(token).allSatisfy { !($0.json?["query"] as? String ?? "").contains("mutation") })
  }

  @Test func gitLabWritesNameTheHeadOnANestedProject() async {
    let token = HostingStub.route { request in
      request.url.hasSuffix("/merge") ? StubResponse(json: #"{"state": "merged"}"#) : StubResponse(json: "{}")
    }
    defer { HostingStub.forget(token) }
    // An approval with words is an approval and a note; Request changes and Delete branch send nothing.
    let actions: [HostingWriteAction] = [.review(.approve, body: "Thanks"), .review(.requestChanges, body: "No"), .merge, .close, .deleteBranch]
    for action in actions {
      _ = await outcome { try await gitlab(token).write(action, repository: "group/sub/project", number: 7, head: Self.head) }
    }
    let base = "https://gitlab.example.com/api/v4/projects/group%2Fsub%2Fproject/merge_requests/7"
    let sent = HostingStub.requests(token)
    #expect(sent.map(\.url) == ["\(base)/approve", "\(base)/notes", "\(base)/merge", base])
    #expect(sent.map(\.method) == ["POST", "POST", "PUT", "PUT"])
    #expect(sent[0].json?["sha"] as? String == Self.head && sent[1].json?["body"] as? String == "Thanks" && sent[2].json?["sha"] as? String == Self.head)
    #expect(sent[3].json?["state_event"] as? String == "close")
  }

  /// Update branch merges the base in by REST or rebases by GraphQL on GitHub, both pinned to the head shown; GitLab only rebases.
  @Test func updateBranchMergesOrRebases() async {
    let token = HostingStub.route { request in
      let query = request.json?["query"] as? String ?? ""
      if query.contains("updatePullRequestBranch") {
        return StubResponse(json: #"{"data": {"updatePullRequestBranch": {"clientMutationId": null}}}"#)
      }
      return StubResponse(json: query.isEmpty ? "{}" : #"{"data": {"repository": {"pullRequest": {"id": "PR_1", "baseRefName": "main"}}}}"#)
    }
    defer { HostingStub.forget(token) }
    #expect(await outcome { try await github(token).write(.updateBranch(rebase: false), repository: "example/project", number: 12, head: Self.head) } == .success(.branchUpdated))
    #expect(await outcome { try await github(token).write(.updateBranch(rebase: true), repository: "example/project", number: 12, head: Self.head) } == .success(.branchUpdated))
    #expect(await outcome { try await gitlab(token).write(.updateBranch(rebase: true), repository: "group/project", number: 7, head: Self.head) } == .success(.branchUpdated))
    #expect(await outcome { try await gitlab(token).write(.updateBranch(rebase: false), repository: "group/project", number: 7, head: Self.head) }
      == .failure(.refused("GitLab updates a branch by rebasing.")))
    let sent = HostingStub.requests(token)
    #expect(sent[0].method == "PUT" && sent[0].url.hasSuffix("/pulls/12/update-branch") && sent[0].json?["expected_head_sha"] as? String == Self.head)
    let mutation = sent[2].json?["variables"] as? [String: Any]
    #expect(mutation?["id"] as? String == "PR_1" && mutation?["head"] as? String == Self.head)
    #expect(sent[3].method == "PUT" && sent[3].url == "https://gitlab.example.com/api/v4/projects/group%2Fproject/merge_requests/7/rebase" && sent.count == 4)
  }

  /// An issue closes for a reason on GitHub, plainly on GitLab, and reopens on both.
  @Test func issuesCloseForAReasonAndReopen() async throws {
    let token = HostingStub.route { _ in StubResponse(json: "{}") }
    defer { HostingStub.forget(token) }
    try await github(token).setIssue(repository: "example/project", number: 8, close: .notPlanned)
    try await github(token).setIssue(repository: "example/project", number: 8, close: nil)
    try await gitlab(token).setIssue(repository: "group/project", number: 9, close: .completed)
    try await gitlab(token).setIssue(repository: "group/project", number: 9, close: nil)
    let sent = HostingStub.requests(token)
    #expect(sent.map(\.method) == ["PATCH", "PATCH", "PUT", "PUT"])
    #expect(sent[0].url == "https://api.github.com/repos/example/project/issues/8" && sent[2].url == "https://gitlab.example.com/api/v4/projects/group%2Fproject/issues/9")
    #expect(sent[0].json?["state"] as? String == "closed" && sent[0].json?["state_reason"] as? String == "not_planned")
    #expect(sent[1].json?["state"] as? String == "open" && sent[1].json?["state_reason"] == nil)
    #expect(sent[2].json?["state_event"] as? String == "close" && sent[3].json?["state_event"] as? String == "reopen")
  }

  /// Re-run sends the check's job again: an Actions job on GitHub, a job retry on GitLab.
  @Test func rerunSendsTheJobAgain() async {
    let token = HostingStub.route { _ in StubResponse(json: "{}") }
    defer { HostingStub.forget(token) }
    #expect(await outcome { try await github(token).write(.rerun(job: 77), repository: "example/project", number: 12, head: Self.head) } == .success(.rerun))
    #expect(await outcome { try await gitlab(token).write(.rerun(job: 88), repository: "group/project", number: 7, head: Self.head) } == .success(.rerun))
    #expect(HostingStub.requests(token).map(\.url) == ["https://api.github.com/repos/example/project/actions/jobs/77/rerun",
                                                       "https://gitlab.example.com/api/v4/projects/group%2Fproject/jobs/88/retry"])
    #expect(HostingStub.requests(token).allSatisfy { $0.method == "POST" })
  }

  /// A job's steps come from GitHub Actions and the end of its log from either host, asked for by range, without color codes,
  /// timestamps or GitLab's section marks.
  @Test func jobsReadStepsAndTheEndOfTheirLog() async throws {
    let token = HostingStub.route { request in
      if request.url.hasSuffix("/logs") || request.url.hasSuffix("/trace") {
        return StubResponse(json: "2033-05-18T03:00:00.1234567Z \u{1B}[32mPASS\u{1B}[0m cache\r\nsection_end:1:test\r\u{1B}[0KDone\n")
      }
      return StubResponse(json: #"{"steps": [{"name": "Run tests", "status": "completed", "conclusion": "failure", "started_at": "2033-05-18T03:00:00Z", "completed_at": "2033-05-18T03:01:00Z"}]}"#)
    }
    defer { HostingStub.forget(token) }
    let job = try await github(token).job(repository: "example/project", id: 77)
    #expect(job.steps.map(\.name) == ["Run tests"] && job.steps.first?.conclusion == "failure")
    #expect(job.log == "PASS cache\nDone")
    let traced = try await gitlab(token).job(repository: "group/project", id: 88)
    #expect(traced.steps.isEmpty && traced.log == "PASS cache\nDone")
    let sent = HostingStub.requests(token)
    #expect(sent.map(\.url) == ["https://api.github.com/repos/example/project/actions/jobs/77", "https://api.github.com/repos/example/project/actions/jobs/77/logs",
                                "https://gitlab.example.com/api/v4/projects/group%2Fproject/jobs/88/trace"])
    #expect(sent[1].range == "bytes=-8192" && sent[2].range == "bytes=-8192")
    // A whole log keeps only its last lines, from a line's start.
    let long = Data((String(repeating: "x", count: 9000) + "\nlast line").utf8)
    #expect(HostingHTTP.tail(long) == "last line")
  }

  @Test func gitLabMergeIsDoneOnlyWhenTheHostSaysMerged() async {
    for (response, expected) in [(StubResponse(json: #"{"state": "merged"}"#), Result<HostingWriteResult, HostingWriteError>.success(.merged)),
                                 (StubResponse(json: #"{"state": "opened"}"#), .failure(.unknown)),
                                 (StubResponse(status: 409, json: #"{"message": "SHA does not match HEAD of source branch"}"#),
                                  .failure(.refused("SHA does not match HEAD of source branch")))]
    {
      let token = HostingStub.route { _ in response }
      defer { HostingStub.forget(token) }
      #expect(await outcome { try await gitlab(token).write(.merge, repository: "group/project", number: 7, head: Self.head) } == expected)
    }
  }

  private func outcome(_ write: () async throws -> HostingWriteResult) async -> Result<HostingWriteResult, HostingWriteError> {
    do { return try await .success(write()) } catch { return .failure(error as? HostingWriteError ?? .unknown) }
  }

  private func github(_ token: String) -> GitHubClient {
    GitHubClient(account: HostingAccount(provider: .github, serverHost: "github.com", login: "example-user"), token: token, session: HostingStub.session)
  }

  private func gitlab(_ token: String) -> GitLabClient {
    GitLabClient(account: HostingAccount(provider: .gitlab, serverHost: "gitlab.example.com", login: "example-user"), token: token, session: HostingStub.session)
  }
}
