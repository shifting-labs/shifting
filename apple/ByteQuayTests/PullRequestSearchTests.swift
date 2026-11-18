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

@MainActor
struct PullRequestSearchTests {
  private static func repository(_ name: String) -> HostedPullRequests.Repository {
    HostedPullRequests.Repository(workspace: ReadWorkspace(id: name, name: name, repository: name, watched: true, hostingAccountID: 2, hostingRepositoryID: 9,
                                                           provider: "GITHUB", serverHost: "github.com", lastMetadataSyncAt: nil, hostingLogin: "example-user"),
                                  accountID: 2, repositoryID: 9)
  }

  @Test func pagesMergeNewestFirstAndAFilterSeenThisMinuteShowsWithoutAsking() async {
    let first = Pages(repository: "example/app", pages: [[(1, 5), (2, 30)], [(3, 60)]])
    let second = Pages(repository: "example/web", pages: [[(4, 20)]])
    let mac = UUID()
    let sources = [HostSource(client: first, macID: mac, repositories: [Self.repository("example/app")]),
                   HostSource(client: second, macID: mac, repositories: [Self.repository("example/web")])]
    let filter = PullRequestFilter(involvement: .authored, closed: false, text: "", repositories: ["a", "b"])
    let search = PullRequestSearch()
    await search.load(filter, sources: sources)
    #expect(search.rows.map(\.number) == [1, 4, 2] && search.hasMore)
    await search.loadMore()
    #expect(search.rows.map(\.number) == [1, 4, 2, 3] && !search.hasMore)
    #expect(await first.asked == [nil, "2"])
    #expect(await second.asked == [nil])

    // Another screen with the same filter shows the rows at once and doesn't ask again within the minute.
    let again = PullRequestSearch()
    await again.load(filter, sources: sources)
    #expect(again.rows.map(\.number) == [1, 4, 2, 3])
    #expect(await first.asked.count == 2)
    await again.load(filter, sources: sources, force: true)
    #expect(await first.asked == [nil, "2", nil])
  }

  /// Host issues list as rows of the watched repository they belong to, kept apart from the Mac's own work items.
  @Test func hostIssuesListAsRowsOfTheirWatchedRepository() async throws {
    let mac = UUID()
    let host = Pages(repository: "Example/App", pages: [[(8, 5)], [(9, 10)]])
    let search = IssueSearch()
    await search.load(IssueFilter(involvement: .assigned, closed: false, text: "", repositories: ["a"]),
                      sources: [HostSource(client: host, macID: mac, repositories: [Self.repository("example/app")])])
    let row = try #require(search.rows.first)
    #expect(search.rows.map(\.number) == [8] && search.hasMore)
    #expect(row.workspaceID == "example/app" && row.macID == mac && row.ref == "#8" && row.source == .github && !row.isClosed)
    let ticket = WorkItemSummary(id: "item", macID: mac, title: "", repository: "", summary: "", sourceLabel: "", statusLabel: "OPEN", source: .jira, ref: "#8",
                                 author: nil, labels: [], comments: nil)
    #expect(ticket.number == nil)
  }
}

/// A host answering page by page; each row is (number, minutes since its update).
private actor Pages: HostingClient {
  let repository: String
  let pages: [[(Int, Double)]]
  private(set) var asked: [String?] = []

  init(repository: String, pages: [[(Int, Double)]]) {
    self.repository = repository
    self.pages = pages
  }

  func searchPullRequests(_: HostingPullRequestSearch, after: String?) -> HostingSearchPage {
    asked.append(after)
    let index = after.flatMap(Int.init).map { $0 - 1 } ?? 0
    let rows = pages[index].map { number, minutes in
      HostingFoundPullRequest(repository: repository, pullRequest: HostingPullRequest(
        number: number, title: "Change \(number)", author: "example-user", state: .open, draft: false, updatedAt: Date(timeIntervalSince1970: 2_000_000_000 - minutes * 60),
        endedAt: nil, headSHA: String(repeating: "c", count: 40), requestedReviewers: [], viewerRequested: false, reviewRequester: nil, checks: nil
      ))
    }
    return HostingSearchPage(viewer: "example-user", pullRequests: rows, next: index + 1 < pages.count ? String(index + 2) : nil)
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

  func files(repository _: String, number _: Int, after _: String?) throws -> HostingFilePage {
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

  func searchIssues(_: HostingIssueSearch, after: String?) -> HostingIssuePage {
    asked.append(after)
    let index = after.flatMap(Int.init).map { $0 - 1 } ?? 0
    let issues = pages[index].map { number, minutes in
      HostingIssue(repository: repository, number: number, title: "Issue \(number)", author: "example-user", closed: false,
                   updatedAt: Date(timeIntervalSince1970: 2_000_000_000 - minutes * 60))
    }
    return HostingIssuePage(issues: issues, next: index + 1 < pages.count ? String(index + 2) : nil)
  }

  func issue(repository _: String, number _: Int) throws -> HostingIssueDetail {
    throw HostingClientError.invalidResponse
  }
}
