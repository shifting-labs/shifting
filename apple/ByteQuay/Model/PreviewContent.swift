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

struct PreviewContent {
  let workItems: [WorkItemSummary]
  let pullRequests: [PullRequestSummary]
  let circles: [CircleSummary]
  let repositories: [WatchedRepository]

  init(now: Date) {
    let studio = SampleData.studio
    let travel = SampleData.travel
    workItems = [
      WorkItemSummary(
        id: "item-search", macID: studio, title: "Make search results easier to scan", repository: "sample/app",
        summary: "Group search results by repository and keep the selected row visible when navigating with the keyboard.",
        sourceLabel: "GitHub issue #58", statusLabel: "Ready to start", source: .github, ref: "#58", author: "jules", labels: ["feature"], comments: 2
      ),
      WorkItemSummary(
        id: "item-cache", macID: travel, title: "Document the cache refresh behavior", repository: "sample/app",
        summary: "Explain when data is refreshed and how people can request a fresh copy while working offline.",
        sourceLabel: "Private work item", statusLabel: "Open", source: .local, ref: nil, author: nil, labels: [], comments: nil
      ),
    ]
    repositories = [
      WatchedRepository(id: "app", macID: studio, name: "sample/app", accountLabel: "GitHub · alex", isVisible: true),
      WatchedRepository(id: "engine", macID: studio, name: "sample/engine", accountLabel: "GitHub · alex", isVisible: true),
      WatchedRepository(id: "app", macID: travel, name: "sample/app", accountLabel: "GitHub · alex", isVisible: true),
    ]
    circles = [
      CircleSummary(id: "product", macID: studio, name: "Product", hostingAccountID: "github-alex", provider: "GITHUB", serverHost: "github.com",
                    accountLabel: "GitHub · alex", members: ["sam", "jules"], repositoryNames: ["sample/app"]),
      CircleSummary(id: "platform", macID: studio, name: "Platform", hostingAccountID: "github-alex", provider: "GITHUB", serverHost: "github.com",
                    accountLabel: "GitHub · alex", members: ["riley"], repositoryNames: ["sample/engine"]),
      CircleSummary(id: "collaborators", macID: travel, name: "Collaborators", hostingAccountID: "github-alex", provider: "GITHUB", serverHost: "github.com",
                    accountLabel: "GitHub · alex", members: ["sam", "riley"], repositoryNames: []),
    ]
    func pr(
      _ id: String, _ number: Int, _ title: String, _ author: String,
      macID: UUID = studio, workspaceID: String = "app", requester: String? = nil,
      mine: Bool = false, state: PullRequestState = .open, age: TimeInterval
    ) -> PullRequestSummary {
      PullRequestSummary(
        id: id, macID: macID, workspaceID: workspaceID, repository: "sample/\(workspaceID)",
        hostingAccountID: "github-alex", provider: "GITHUB", serverHost: "github.com", number: number, title: title, author: author,
        reviewRequester: requester, requestedReviewers: requester == nil ? [] : ["alex"], reviewRequested: requester != nil, isMine: mine, isWatched: true, state: state,
        summary: "Keeps the interaction predictable and adds focused coverage for the updated behavior.",
        checksSummary: "3 checks passed", headSHA: String(repeating: "a", count: 40),
        updatedAt: now.addingTimeInterval(-age)
      )
    }
    pullRequests = [
      pr("pr-pagination", 142, "Keep filters while loading the next page", "sam", requester: "jules", age: 180),
      pr("pr-cache", 87, "Cache repository metadata between refreshes", "riley", workspaceID: "engine", requester: "riley", age: 900),
      pr("pr-search", 139, "Add keyboard shortcuts to search", "alex", macID: travel, mine: true, age: 7200),
      pr("pr-empty", 135, "Clarify the empty search state", "jules", state: .merged, age: 86400),
      pr("pr-retry", 82, "Simplify retry handling", "alex", workspaceID: "engine", mine: true, state: .closed, age: 90000),
    ]
  }
}
