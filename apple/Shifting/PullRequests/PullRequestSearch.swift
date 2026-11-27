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

/// A list as GitHub's own app shows one: the host filters and searches, a page at a time, and the next page loads as the list
/// reaches its end. Several host requests (accounts, batches of repositories, GitLab projects) merge newest update first. Each
/// filter's rows stay in memory, so going back to one shows it at once; it asks again after a minute, or on pull to refresh.
@MainActor
@Observable
final class PagedSearch<Page: Sendable, Row> {
  /// One host request: `fetch` reads a page off the main actor, then `next` and `rows` read it on the main actor.
  struct Request {
    let fetch: @Sendable (_ after: String?) async throws -> Page
    let next: (Page) -> String?
    let rows: (Page) -> [Row]
  }

  private(set) var rows: [Row] = []
  private(set) var loading = false
  private(set) var loadingMore = false
  /// Why nothing could be shown, when every request failed.
  private(set) var failure: String?
  var hasMore: Bool {
    !cursors.isEmpty
  }

  /// Whether the host answered this filter this run, even with nothing.
  var answered: Bool {
    fetchedAt != .distantPast
  }

  /// The next page of each request that has one, by its index in `requests`.
  private var cursors: [Int: String] = [:]
  @ObservationIgnored private let key: (Row) -> String
  @ObservationIgnored private let date: (Row) -> Date
  @ObservationIgnored private var filter: AnyHashable?
  @ObservationIgnored private var requests: [Request] = []
  @ObservationIgnored private var fetchedAt = Date.distantPast
  @ObservationIgnored private var generation = UUID()

  /// `key` names a row once across requests; `date` orders rows, newest first.
  init(key: @escaping (Row) -> String, date: @escaping (Row) -> Date) {
    self.key = key
    self.date = date
  }

  func load(_ filter: AnyHashable, requests: [Request], force: Bool = false) async {
    if filter != self.filter {
      self.filter = filter
      generation = UUID()
      let cached = pagedMemory[filter] as? Saved
      rows = cached?.rows ?? []
      cursors = cached?.cursors ?? [:]
      fetchedAt = cached?.fetchedAt ?? .distantPast
      failure = nil
      loadingMore = false
    }
    self.requests = requests
    guard force || Date.now.timeIntervalSince(fetchedAt) > 60 else { return }
    let current = generation
    loading = true
    defer {
      if generation == current {
        loading = false
      }
    }
    let answers = await fetch(requests.indices.map { ($0, nil) })
    guard generation == current, !Task.isCancelled else { return }
    rows = merge([], answers)
    cursors = Self.next(answers)
    fetchedAt = .now
    failure = rows.isEmpty ? answers.lazy.compactMap(\.failure).first : nil
    save()
  }

  /// The next page of every request that has one.
  func loadMore() async {
    guard filter != nil, !loading, !loadingMore, !cursors.isEmpty else { return }
    let current = generation
    loadingMore = true
    defer {
      if generation == current {
        loadingMore = false
      }
    }
    let answers = await fetch(cursors.map { ($0.key, $0.value) })
    guard generation == current, !Task.isCancelled else { return }
    rows = merge(rows, answers)
    cursors = Self.next(answers)
    save()
  }

  private struct Answer {
    let request: Int
    let rows: [Row]
    let next: String?
    let failure: String?
  }

  private struct Saved {
    let rows: [Row]
    let cursors: [Int: String]
    let fetchedAt: Date
  }

  private func fetch(_ wanted: [(Int, String?)]) async -> [Answer] {
    let requests = requests
    let pages = await withTaskGroup(of: (Int, Result<Page, HostingClientError>).self) { group in
      for (index, cursor) in wanted where requests.indices.contains(index) {
        let fetch = requests[index].fetch
        group.addTask {
          do {
            return try await (index, .success(fetch(cursor)))
          } catch {
            return (index, .failure(error as? HostingClientError ?? .unavailable))
          }
        }
      }
      var pages: [(Int, Result<Page, HostingClientError>)] = []
      for await page in group {
        pages.append(page)
      }
      return pages
    }
    return pages.map { index, result in
      switch result {
      case let .success(page): Answer(request: index, rows: requests[index].rows(page), next: requests[index].next(page), failure: nil)
      case let .failure(error): Answer(request: index, rows: [], next: nil, failure: error.localizedDescription)
      }
    }
  }

  private func merge(_ rows: [Row], _ answers: [Answer]) -> [Row] {
    var seen = Set(rows.map(key))
    let added = answers.flatMap(\.rows).filter { seen.insert(key($0)).inserted }
    return (rows + added).sorted { date($0) > date($1) }
  }

  private static func next(_ answers: [Answer]) -> [Int: String] {
    Dictionary(answers.compactMap { answer in answer.next.map { (answer.request, $0) } }) { first, _ in first }
  }

  private func save() {
    guard let filter else { return }
    // ponytail: a handful of lists per run; drop all once there are many.
    if pagedMemory.count > 40 {
      pagedMemory = [:]
    }
    pagedMemory[filter] = Saved(rows: rows, cursors: cursors, fetchedAt: fetchedAt)
  }
}

/// Why a host list shows no rows without having asked the host: still loading, or a reason to show.
enum HostListGap: Equatable {
  case loading
  case message(String)

  var message: String? {
    if case let .message(text) = self {
      text
    } else {
      nil
    }
  }
}

/// Every paged list's latest rows this run, by filter; a generic type can't hold it itself.
@MainActor private var pagedMemory: [AnyHashable: Any] = [:]

/// A pull request list's filter, which also names its rows in memory.
struct PullRequestFilter: Hashable {
  var involvement: HostingPullRequestSearch.Involvement
  var closed: Bool
  var text: String
  /// The watched repositories searched, by scoped ID.
  var repositories: [String]
  var withRequester = false
}

typealias PullRequestSearch = PagedSearch<HostingSearchPage, PullRequestSummary>

extension PagedSearch where Page == HostingSearchPage, Row == PullRequestSummary {
  convenience init() {
    self.init(key: \.scopedID, date: \.updatedAt)
  }

  func load(_ filter: PullRequestFilter, sources: [HostSource], force: Bool = false) async {
    let requests = sources.map { source in
      let client = source.client
      let search = HostingPullRequestSearch(repositories: source.repositories.map(\.workspace.repository), involvement: filter.involvement,
                                            closed: filter.closed, text: filter.text, withRequester: filter.withRequester)
      return Request(fetch: { try await client.searchPullRequests(search, after: $0) }, next: \.next) { page in
        HostedPullRequests.summaries(page, repositories: source.repositories, macID: source.macID, now: .now)
      }
    }
    await load(AnyHashable(filter), requests: requests, force: force)
  }
}
