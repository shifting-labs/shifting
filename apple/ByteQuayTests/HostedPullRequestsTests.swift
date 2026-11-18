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
import ByteQuaySync
import Foundation
import Testing

struct HostedPullRequestsTests {
  let now = Date(timeIntervalSince1970: 2_000_000_000)
  let macID = UUID()
  let repository = HostedPullRequests.Repository(
    workspace: ReadWorkspace(id: "workspace", name: "Project", repository: "example/project", watched: true, hostingAccountID: 2, hostingRepositoryID: 9,
                             provider: "GITHUB", serverHost: "github.com", lastMetadataSyncAt: nil, hostingLogin: "example-user"),
    accountID: 2, repositoryID: 9
  )

  func pullRequest(_ number: Int, author: String = "author", state: HostingState = .open, endedAt: Date? = nil, requested: Bool = false) -> HostingPullRequest {
    HostingPullRequest(number: number, title: "Change \(number)", author: author, state: state, draft: false, updatedAt: now.addingTimeInterval(-60),
                       endedAt: endedAt, headSHA: String(repeating: "c", count: 40), requestedReviewers: requested ? ["example-user"] : [],
                       viewerRequested: requested, reviewRequester: requested ? "author" : nil, checks: .failing,
                       checkCounts: number == 1 ? CheckCounts(passed: 11, failed: 0, pending: 1) : nil, comments: number == 1 ? 4 : nil)
  }

  @Test func listKeysByNumberMarksOriginAndDropsLongEndedRows() {
    let page = HostingPullRequestPage(viewer: "example-user", pullRequests: [
      pullRequest(1, requested: true), pullRequest(2, author: "Example-User"), pullRequest(3),
      pullRequest(4, state: .merged, endedAt: now.addingTimeInterval(-86400)),
      pullRequest(5, state: .closed, endedAt: now.addingTimeInterval(-31 * 86400)),
    ], next: "cursor")
    let list = HostedPullRequests.list(page, repository: repository, page: 1, now: now)
    #expect(list.pullRequests.map(\.number) == [1, 2, 3, 4])
    #expect(list.pullRequests.map(\.id) == [1, 2, 3, 4])
    #expect(list.pullRequests.map(\.origin) == ["REVIEW_REQUESTED", "AUTHORED", "OTHER", "OTHER"])
    #expect(list.pullRequests[0].ciStatus == "Checks failing")
    let row = list.summaries(macID: UUID())[0]
    #expect(row.checks == CheckCounts(passed: 11, failed: 0, pending: 1) && row.comments == 4 && row.checkLine == "● 11/12")
    #expect(list.pullRequests[1].checks == nil && list.pullRequests[1].comments == nil)
    #expect(list.pullRequests[3].expiresAt != nil && list.pullRequests[0].expiresAt == nil)
    #expect(list.hasNext && list.workspaceID == "workspace" && list.hostingRepositoryID == 9)
  }

  @Test func detailLinksTheTaskThatOpenedIt() {
    let tasks = [
      TaskSummary(id: "other", macID: UUID(), title: "Elsewhere", repository: "example/project", agent: "Codex", status: .running, currentRequest: "", latestResult: nil,
                  updatedAt: now, elapsedSeconds: 1, workspaceID: "workspace", pullRequestNumber: 12),
      TaskSummary(id: "11111111-1111-4111-8111-111111111111", macID: macID, title: "Opened it", repository: "example/project", agent: "Codex", status: .completed,
                  currentRequest: "", latestResult: nil, updatedAt: now, elapsedSeconds: 1, workspaceID: "workspace", pullRequestNumber: 12),
    ]
    let detail = HostedPullRequests.detail(
      HostingPullRequestDetail(viewer: "example-user", pullRequest: pullRequest(12), body: "Body", headRef: "topic", baseRef: "main", checks: [], viewerCanWrite: true),
      repository: repository, tasks: tasks, macID: macID, now: now
    )
    #expect(detail.id == 12 && detail.linkedTask?.taskID == "11111111-1111-4111-8111-111111111111" && detail.linkedTask?.state == "COMPLETED")
    #expect(detail.viewerCanWrite == true && detail.validatedAt == Int64(now.timeIntervalSince1970 * 1000))
  }

  @Test func patchReadsFilePagesOnlyUntilThePathAppears() async throws {
    let client = PagedFiles(pages: [
      HostingFilePage(files: [HostingFile(path: "a.swift", status: "modified", additions: 1, deletions: 0, patch: "@@ a")], next: "2"),
      HostingFilePage(files: [HostingFile(path: "b.png", status: "added", additions: 0, deletions: 0, patch: nil),
                              HostingFile(path: "c.swift", status: "added", additions: 2, deletions: 0, patch: "@@ c")], next: "3"),
      HostingFilePage(files: [HostingFile(path: "d.swift", status: "added", additions: 2, deletions: 0, patch: "@@ d")], next: nil),
    ])
    func read(_ path: String, known: [String: String?]? = nil) async throws -> HostedPullRequests.Answer {
      try await HostedPullRequests.read(.pullRequestPatch(workspaceID: "workspace", number: 12, expectedHead: String(repeating: "c", count: 40), path: path),
                                        client: client, repository: repository, cursor: nil, patches: known, tasks: [], macID: macID, now: now)
    }
    let found = try await read("c.swift")
    guard case let .pullRequestPatch(patch) = found.data else { Issue.record("Expected a patch"); return }
    #expect(patch.patch == "@@ c")
    #expect(await client.reads == [nil, "2"])
    let binary = try await read("b.png", known: found.patches)
    guard case let .pullRequestPatch(omitted) = binary.data else { Issue.record("Expected a patch"); return }
    #expect(omitted.patch == nil && omitted.unavailableReason?.contains("leaves this file's diff out") == true)
    #expect(await client.reads == [nil, "2"])
    let missing = try await read("gone.swift")
    guard case let .pullRequestPatch(absent) = missing.data else { Issue.record("Expected a patch"); return }
    #expect(absent.unavailableReason?.contains("not in the pull request") == true)
  }

  @Test func filesAndPatchesDoNotUseAnotherHeadsLiveDiff() async throws {
    let oldHead = String(repeating: "c", count: 40)
    let newHead = String(repeating: "d", count: 40)
    let page = HostingFilePage(files: [HostingFile(path: "a.swift", status: "modified", additions: 1, deletions: 0, patch: "@@ changed")], next: nil)
    let client = PagedFiles(pages: [page], heads: [oldHead, newHead])
    let files = ReadQuery.pullRequestFiles(workspaceID: "workspace", number: 12, expectedHead: oldHead, page: 1, pageSize: 30)
    await #expect(throws: HostingClientError.headChanged) {
      try await HostedPullRequests.read(files, client: client, repository: repository, cursor: nil, patches: nil, tasks: [], macID: macID, now: now)
    }
    let stalePatch = ReadQuery.pullRequestPatch(workspaceID: "workspace", number: 12, expectedHead: oldHead, path: "a.swift")
    await #expect(throws: HostingClientError.headChanged) {
      try await HostedPullRequests.read(stalePatch, client: client, repository: repository, cursor: nil, patches: ["a.swift": "@@ old"], tasks: [], macID: macID, now: now)
    }
    #expect(await client.reads == [nil])
    let currentPatch = ReadQuery.pullRequestPatch(workspaceID: "workspace", number: 12, expectedHead: newHead, path: "a.swift")
    #expect(HostedPullRequests.patchKey(files, macID: macID) == HostedPullRequests.patchKey(stalePatch, macID: macID))
    #expect(HostedPullRequests.patchKey(files, macID: macID) != HostedPullRequests.patchKey(currentPatch, macID: macID))
  }
}

private actor PagedFiles: HostingClient {
  let pages: [HostingFilePage]
  let heads: [String]
  private var headReads = 0
  private(set) var reads: [String?] = []

  init(pages: [HostingFilePage], heads: [String] = [String(repeating: "c", count: 40)]) {
    self.pages = pages
    self.heads = heads
  }

  func pullRequestHead(repository _: String, number _: Int) -> String {
    defer { headReads += 1 }
    return heads[min(headReads, heads.count - 1)]
  }

  func files(repository _: String, number _: Int, after: String?) -> HostingFilePage {
    reads.append(after)
    return pages[(after.flatMap(Int.init) ?? 1) - 1]
  }

  func pullRequests(repository _: String, after _: String?) throws -> HostingPullRequestPage {
    throw HostingClientError.invalidResponse
  }

  func pullRequest(repository _: String, number _: Int) throws -> HostingPullRequestDetail {
    throw HostingClientError.invalidResponse
  }

  func timeline(repository _: String, number _: Int, after _: String?) throws -> HostingTimelinePage {
    throw HostingClientError.invalidResponse
  }

  func job(repository _: String, id _: Int64) throws -> HostingJob {
    throw HostingClientError.unavailable
  }

  func commits(repository _: String, number _: Int) throws -> [HostingCommit] {
    throw HostingClientError.invalidResponse
  }

  func write(_: HostingWriteAction, repository _: String, number _: Int, head _: String) throws -> HostingWriteResult {
    throw HostingWriteError.unknown
  }

  func react(subject _: String, content _: String, add _: Bool) throws {
    throw HostingWriteError.unknown
  }

  func comment(repository _: String, number _: Int, pullRequest _: Bool, body _: String) throws {
    throw HostingWriteError.unknown
  }

  func setIssue(repository _: String, number _: Int, close _: HostingIssueClose?) throws {
    throw HostingWriteError.unknown
  }

  func searchIssues(_: HostingIssueSearch, after _: String?) throws -> HostingIssuePage {
    throw HostingClientError.invalidResponse
  }

  func issue(repository _: String, number _: Int) throws -> HostingIssueDetail {
    throw HostingClientError.invalidResponse
  }

  func searchPullRequests(_: HostingPullRequestSearch, after _: String?) throws -> HostingSearchPage {
    throw HostingClientError.invalidResponse
  }
}
