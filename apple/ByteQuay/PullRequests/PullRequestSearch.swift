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
import Observation

/// A pull request list as GitHub's own app shows one: the host filters and searches, a page at a time, and the next page loads
/// as the list reaches its end. Each filter's rows stay in memory, so going back to one shows it at once; it asks again after a
/// minute, or on pull to refresh.
@MainActor
@Observable
final class PullRequestSearch {
  struct Filter: Hashable {
    var involvement: HostingPullRequestSearch.Involvement
    var closed: Bool
    var text: String
    /// The watched repositories searched, by scoped ID.
    var repositories: [String]
    var withRequester = false
  }

  private(set) var rows: [PullRequestSummary] = []
  private(set) var loading = false
  private(set) var loadingMore = false
  /// Why nothing could be shown, when every request failed.
  private(set) var failure: String?
  var hasMore: Bool {
    !cursors.isEmpty
  }

  /// The next page of each request that has one, by its index in `sources`.
  private var cursors: [Int: String] = [:]
  @ObservationIgnored private var filter: Filter?
  @ObservationIgnored private var sources: [PullRequestSource] = []
  @ObservationIgnored private var fetchedAt = Date.distantPast
  @ObservationIgnored private var generation = UUID()

  private struct Saved {
    let rows: [PullRequestSummary]
    let cursors: [Int: String]
    let fetchedAt: Date
  }

  /// Every list's latest rows this run, by filter.
  private static var saved: [Filter: Saved] = [:]

  func load(_ filter: Filter, sources: [PullRequestSource], force: Bool = false) async {
    if filter != self.filter {
      self.filter = filter
      generation = UUID()
      let cached = Self.saved[filter]
      rows = cached?.rows ?? []
      cursors = cached?.cursors ?? [:]
      fetchedAt = cached?.fetchedAt ?? .distantPast
      failure = nil
      loadingMore = false
    }
    self.sources = sources
    guard force || Date.now.timeIntervalSince(fetchedAt) > 60 else { return }
    let current = generation
    loading = true
    defer {
      if generation == current {
        loading = false
      }
    }
    let pages = await fetch(sources.indices.map { ($0, nil) }, filter: filter)
    guard generation == current, !Task.isCancelled else { return }
    rows = Self.merge([], pages)
    cursors = Self.next(pages)
    fetchedAt = .now
    failure = rows.isEmpty ? pages.lazy.compactMap(\.failure).first : nil
    save()
  }

  /// The next page of every request that has one; the rows are kept newest update first.
  func loadMore() async {
    guard let filter, !loading, !loadingMore, !cursors.isEmpty else { return }
    let current = generation
    loadingMore = true
    defer {
      if generation == current {
        loadingMore = false
      }
    }
    let pages = await fetch(cursors.map { ($0.key, $0.value) }, filter: filter)
    guard generation == current, !Task.isCancelled else { return }
    rows = Self.merge(rows, pages)
    cursors = Self.next(pages)
    save()
  }

  private struct Page {
    let source: Int
    let rows: [PullRequestSummary]
    let next: String?
    let failure: String?
  }

  private func fetch(_ requests: [(Int, String?)], filter: Filter) async -> [Page] {
    let sources = sources
    let answers = await withTaskGroup(of: (Int, Result<HostingSearchPage, HostingClientError>).self) { group in
      for (index, cursor) in requests where sources.indices.contains(index) {
        let client = sources[index].client
        let search = HostingPullRequestSearch(repositories: sources[index].repositories.map(\.workspace.repository), involvement: filter.involvement,
                                              closed: filter.closed, text: filter.text, withRequester: filter.withRequester)
        group.addTask {
          do {
            return try await (index, .success(client.searchPullRequests(search, after: cursor)))
          } catch {
            return (index, .failure(error as? HostingClientError ?? .unavailable))
          }
        }
      }
      var answers: [(Int, Result<HostingSearchPage, HostingClientError>)] = []
      for await answer in group {
        answers.append(answer)
      }
      return answers
    }
    return answers.map { index, answer in
      switch answer {
      case let .success(page):
        Page(source: index, rows: HostedPullRequests.summaries(page, repositories: sources[index].repositories, macID: sources[index].macID, now: .now),
             next: page.next, failure: nil)
      case let .failure(error):
        Page(source: index, rows: [], next: nil, failure: error.localizedDescription)
      }
    }
  }

  private static func merge(_ rows: [PullRequestSummary], _ pages: [Page]) -> [PullRequestSummary] {
    var seen = Set(rows.map(\.scopedID))
    let added = pages.flatMap(\.rows).filter { seen.insert($0.scopedID).inserted }
    return (rows + added).sorted { $0.updatedAt > $1.updatedAt }
  }

  private static func next(_ pages: [Page]) -> [Int: String] {
    Dictionary(pages.compactMap { page in page.next.map { (page.source, $0) } }) { first, _ in first }
  }

  private func save() {
    guard let filter else { return }
    // ponytail: a handful of lists per run; drop all once there are many.
    if Self.saved.count > 40 {
      Self.saved = [:]
    }
    Self.saved[filter] = Saved(rows: rows, cursors: cursors, fetchedAt: fetchedAt)
  }
}
