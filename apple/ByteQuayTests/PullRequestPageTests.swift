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

@MainActor
struct PullRequestPageTests {
  @Test func receivedPageExcludesAccumulatedRowsWithoutRemovingRecentHistory() throws {
    let suite = "PullRequestPages.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults, recentFile: nil)
    let macID = UUID()
    let now = Date.now
    let milliseconds = Int64(now.timeIntervalSince1970 * 1000)
    let snapshot = try MacSnapshot(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: macID, accountScope: String(repeating: "a", count: 64), macName: "Fixture Mac",
                                   publishedAt: milliseconds, expiresAt: milliseconds + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))
    store.replaceConnectedSnapshots([snapshot])
    store.selectedMacID = macID
    let first = read(page: 1, ids: [11])
    let second = read(page: 2, ids: [22])
    store.apply(first, query: query(1), macID: macID)
    let visited = try #require(store.pullRequests.first)
    store.visit(visited)
    store.apply(second, query: query(2), macID: macID)
    let accumulated = store.filteredPullRequests(section: .reviewRequested)
    #expect(Set(accumulated.map(\.id)) == ["11", "22"])
    #expect(PullRequestsView.pageRows(read: second, query: query(2), macID: macID).map(\.id) == ["22"])
    #expect(PullRequestsView.pageRows(read: first, query: query(1), macID: macID).map(\.id) == ["11"])
    #expect(store.filteredPullRequests(section: .recent).map(\.scopedID) == [visited.scopedID])
    #expect(store.pullRequests.count == 2)
  }

  @Test func missingEmptyOrDifferentQueryNeverFallsBackToPreviousPage() {
    let macID = UUID()
    for state in [ReadViewState(), ReadViewState(isWaiting: true), read(page: 2, ids: [])] {
      #expect(PullRequestsView.pageRows(read: state, query: query(2), macID: macID).isEmpty)
    }
    let received = read(page: 2, ids: [22])
    for query: ReadQuery in [query(1), .pullRequests(workspaceID: "other", page: 2, pageSize: 30),
                             .pullRequests(workspaceID: "app", page: 2, pageSize: 10), .catalog]
    {
      #expect(PullRequestsView.pageRows(read: received, query: query, macID: macID).isEmpty)
    }
    #expect(PullRequestsView.pageRows(read: received, query: query(2), macID: nil).isEmpty)
  }

  @Test func failedRefreshKeepsOnlyTheCachedCurrentPageWhileUnavailableClearsIt() {
    let macID = UUID()
    var cached = read(page: 2, ids: [22])
    cached.isCached = true
    cached.message = "This view could not be refreshed."
    #expect(cached.isStale)
    #expect(PullRequestsView.pageRows(read: cached, query: query(2), macID: macID).map(\.id) == ["22"])
    cached.isUnavailable = true
    #expect(PullRequestsView.pageRows(read: cached, query: query(2), macID: macID).isEmpty)
  }

  @Test func pageUsesProjectionScopeAndSharedSectionFilters() throws {
    let suite = "PullRequestScope.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults, recentFile: nil)
    let macID = UUID()
    let rows = PullRequestsView.pageRows(read: read(page: 2, ids: [22]), query: query(2), macID: macID)
    let value = try #require(rows.first)
    #expect(value.macID == macID && value.workspaceID == "app" && value.hostingAccountID == "1")
    #expect(value.provider == "GITHUB" && value.serverHost == "github.com")
    store.selectedMacID = macID
    #expect(store.filteredPullRequests(section: .reviewRequested, search: "#22", from: rows).count == 1)
    #expect(store.filteredPullRequests(section: .yours, from: rows).isEmpty)
    #expect(store.filteredPullRequests(section: .reviewRequested, search: "#11", from: rows).isEmpty)
    store.selectedMacID = UUID()
    #expect(store.filteredPullRequests(section: .reviewRequested, from: rows).isEmpty)
  }

  @Test func olderPageRemainsVisibleAfterAccumulatedStoreReachesItsLimit() throws {
    let suite = "PullRequestPageLimit.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults, recentFile: nil)
    let macID = UUID(), now = Date.now
    let milliseconds = Int64(now.timeIntervalSince1970 * 1000)
    let snapshot = try MacSnapshot(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: macID, accountScope: String(repeating: "a", count: 64), macName: "Fixture Mac",
                                   publishedAt: milliseconds, expiresAt: milliseconds + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))
    store.replaceConnectedSnapshots([snapshot])
    store.selectedMacID = macID
    for page in 1 ... 17 {
      let ids = Array(Int64((page - 1) * 30 + 1) ... Int64(page * 30))
      store.apply(read(page: page, ids: ids), query: query(page), macID: macID)
    }
    let current = read(page: 18, ids: [600], updatedAt: milliseconds - 86_400_000)
    store.apply(current, query: query(18), macID: macID)
    #expect(store.pullRequests.count == 500)
    #expect(!store.pullRequests.contains { $0.id == "600" })
    let visible = PullRequestsView.pageRows(read: current, query: query(18), macID: macID)
    #expect(store.filteredPullRequests(section: .reviewRequested, from: visible).map(\.id) == ["600"])
    #expect(store.pullRequests.count == 500)
    let opened = try #require(visible.first)
    store.rememberOpenedPullRequest(opened)
    store.visit(opened)
    #expect(store.filteredPullRequests(section: .recent).map(\.id) == ["600"])
    #expect(store.pullRequests.count == 500)
  }

  private func query(_ page: Int) -> ReadQuery {
    .pullRequests(workspaceID: "app", page: page, pageSize: 30)
  }

  private func read(page: Int, ids: [Int64], updatedAt: Int64? = nil) -> ReadViewState {
    let now = Date.now
    let milliseconds = Int64(now.timeIntervalSince1970 * 1000)
    let rows = ids.map { id in
      ReadPullRequest(id: id, number: Int(id), repository: "sample/app", title: "Pull request \(id)", author: "alex", state: "OPEN",
                      draft: false, updatedAt: updatedAt ?? milliseconds, expiresAt: nil, origin: "REVIEW_REQUESTED", requestedReviewers: [], reviewRequester: nil,
                      ciStatus: nil, expectedHead: nil, truncated: false)
    }
    let value = ReadPullRequests(version: 1, generatedAt: milliseconds, workspaceID: "app", hostingAccountID: 1, hostingRepositoryID: 2,
                                 provider: "GITHUB", serverHost: "github.com", lastMetadataSyncAt: milliseconds, page: page, pageSize: 30,
                                 pullRequests: rows, hasNext: !rows.isEmpty, truncated: false)
    return ReadViewState(data: .pullRequests(value), generatedAt: now)
  }
}
