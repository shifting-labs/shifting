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

struct GitLabClientTests {
  private static let request = """
  {"iid": 7, "title": "Tidy the parser", "draft": false, "state": "opened", "updated_at": "2033-05-18T03:33:20.123Z", "closed_at": null, "merged_at": null,
   "sha": "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", "author": {"username": "author-user"}, "reviewers": [{"username": "Example-User"}],
   "description": "Summary", "source_branch": "tidy", "target_branch": "main", "head_pipeline": {"id": 99, "status": "running"}, "user": {"can_merge": true},
   "user_notes_count": 3, "assignees": [{"username": "author-user"}], "milestone": {"title": "Next"}}
  """

  @Test func listsMergeRequestsOfANestedGroupProject() async throws {
    let token = HostingStub.route { _ in
      StubResponse(json: "[\(Self.request), {\"iid\": 6, \"title\": \"Old\", \"state\": \"merged\", \"updated_at\": \"2033-05-17T03:33:20Z\", \"merged_at\": \"2033-05-17T03:33:20Z\", \"source_branch\": \"a\", \"target_branch\": \"main\"}]",
                   headers: ["X-Next-Page": "2"])
    }
    defer { HostingStub.forget(token) }
    let page = try await client(token).pullRequests(repository: "group/sub/project", after: nil)
    #expect(HostingStub.requests(token).map(\.url) == [
      "https://gitlab.example.com/api/v4/projects/group%2Fsub%2Fproject/merge_requests?order_by=updated_at&sort=desc&state=all&per_page=30&page=1",
    ])
    #expect(page.next == "2" && page.viewer == "example-user")
    let first = try #require(page.pullRequests.first)
    #expect(first.number == 7 && first.state == .open && first.viewerRequested && first.reviewRequester == nil && first.checks == .pending)
    #expect(first.comments == 3 && first.checkCounts == nil && page.pullRequests.last?.comments == nil)
    #expect(page.pullRequests.last?.state == .merged && page.pullRequests.last?.author == "ghost")
  }

  @Test func detailReadsPipelineJobsAndMergePermission() async throws {
    let token = HostingStub.route { request in
      request.url.contains("/pipelines/99/jobs") ? StubResponse(json: """
      [{"name": "test", "status": "failed", "started_at": "2033-05-18T03:00:00.5Z", "finished_at": "2033-05-18T03:05:00Z"},
       {"name": "deploy", "status": "manual", "started_at": null, "finished_at": null}]
      """) : StubResponse(json: Self.request)
    }
    defer { HostingStub.forget(token) }
    let detail = try await client(token).pullRequest(repository: "group/project", number: 7)
    #expect(HostingStub.requests(token).map(\.url) == [
      "https://gitlab.example.com/api/v4/projects/group%2Fproject/merge_requests/7?per_page=30&page=1",
      "https://gitlab.example.com/api/v4/projects/group%2Fproject/pipelines/99/jobs?per_page=100&page=1",
    ])
    #expect(detail.viewerCanWrite && detail.body == "Summary" && detail.headRef == "tidy" && detail.baseRef == "main")
    #expect(detail.checks.map(\.conclusion) == ["failure", nil] && detail.checks.last?.status == "queued")
    #expect(detail.facts.assignees == ["author-user"] && detail.facts.milestone == "Next" && detail.facts.reviewers == nil)
  }

  @Test func discussionsBecomeCommentsActivityAndResolvedThreads() async throws {
    let token = HostingStub.route { _ in
      StubResponse(json: """
      [{"id": "d1", "notes": [{"id": 1, "type": null, "body": "Looks close", "author": {"username": "author-user"}, "created_at": "2033-05-18T03:00:00Z", "system": false},
                               {"id": 2, "type": null, "body": "Thanks", "author": {"username": "example-user"}, "created_at": "2033-05-18T03:01:00Z", "system": false}]},
       {"id": "d2", "notes": [{"id": 3, "type": null, "body": "approved this merge request", "author": {"username": "example-user"}, "created_at": "2033-05-18T03:02:00Z", "system": true}]},
       {"id": "d3", "notes": [{"id": 4, "type": "DiffNote", "body": "Rename this", "author": {"username": "example-user"}, "created_at": "2033-05-18T03:03:00Z", "system": false,
                               "resolved": true, "position": {"new_path": "src/parser.c", "old_path": "src/parser.c", "new_line": 12, "old_line": null}}]},
       {"id": "d4", "notes": []}]
      """)
    }
    defer { HostingStub.forget(token) }
    let page = try await client(token).timeline(repository: "group/project", number: 7, after: "1")
    #expect(page.next == nil)
    #expect(page.events.map(\.event) == ["commented", "activity", "review_comment"])
    #expect(page.events.first?.body == "Looks close\n\nexample-user: Thanks")
    let thread = HostingThread(path: "src/parser.c", line: 12, resolved: true, outdated: false,
                               comments: [HostingComment(actor: "example-user", body: "Rename this", at: Date(timeIntervalSince1970: 1_999_998_180))], side: "RIGHT")
    #expect(page.events.last?.thread == thread)
    // The diff's threads, with every reply.
    #expect(page.threads == [thread])
  }

  @Test func diffsCountChangedLinesAndNameDeletedFilesByTheirOldPath() async throws {
    let token = HostingStub.route { _ in
      StubResponse(json: """
      [{"new_path": "src/parser.c", "old_path": "src/parser.c", "new_file": false, "renamed_file": false, "deleted_file": false, "diff": "@@ -1,2 +1,2 @@\\n-old\\n+new\\n+more\\n same"},
       {"new_path": "gone.txt", "old_path": "gone.txt", "new_file": false, "renamed_file": false, "deleted_file": true, "diff": ""}]
      """)
    }
    defer { HostingStub.forget(token) }
    let page = try await client(token).files(repository: "group/project", number: 7, after: nil)
    #expect(page.files.map(\.status) == ["modified", "removed"])
    #expect(page.files.first?.additions == 2 && page.files.first?.deletions == 1 && page.files.last?.patch == nil)
  }

  @Test func commitsAreReturnedOldestFirst() async throws {
    let token = HostingStub.route { _ in
      StubResponse(json: """
      [{"id": "\(String(repeating: "b", count: 40))", "title": "Fix the parser", "author_name": "Sam", "authored_date": "2033-05-18T03:33:20.000Z"},
       {"id": "\(String(repeating: "a", count: 40))", "title": "Add the parser", "author_name": "Alex", "authored_date": "2033-05-17T03:33:20.000Z"}]
      """)
    }
    defer { HostingStub.forget(token) }
    let commits = try await client(token).commits(repository: "group/project", number: 7)
    #expect(HostingStub.requests(token).map(\.url) == ["https://gitlab.example.com/api/v4/projects/group%2Fproject/merge_requests/7/commits?per_page=100&page=1"])
    #expect(commits.map(\.title) == ["Add the parser", "Fix the parser"] && commits.first?.author == "Alex")
  }

  @Test func rejectsUnsafeProjectPathsBeforeSending() async throws {
    for repository in ["project", "group/../project", "group//project", "group/pro ject"] {
      await #expect(throws: HostingClientError.invalidResponse) { try await client("unused").pullRequests(repository: repository, after: nil) }
    }
  }

  private func client(_ token: String) -> GitLabClient {
    GitLabClient(account: HostingAccount(provider: .gitlab, serverHost: "gitlab.example.com", login: "example-user"), token: token, session: HostingStub.session)
  }
}
