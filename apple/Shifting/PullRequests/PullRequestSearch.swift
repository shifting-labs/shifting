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
  private(set) var pageVersion = 0
  private var inFlight: Set<Int> = []
  var retrying: Bool {
    pending.contains { $0.failure != nil && inFlight.contains($0.request) }
  }

  var failure: String? {
    pending.lazy.compactMap(\.failure).first
  }

  var hasMore: Bool {
    pending.contains { $0.failure == nil }
  }

  /// Whether the host answered this filter this run, even with nothing.
  var answered: Bool {
    fetchedAt != .distantPast
  }

  /// When the rows shown were read.
  var answeredAt: Date? {
    answered ? fetchedAt : nil
  }

  /// A nil cursor is a first page that can still be retried after a host failure.
  private struct PendingPage: Sendable {
    let request: Int
    let cursor: String?
    var failure: String?
  }

  private var pending: [PendingPage] = []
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
      pending = cached?.pending ?? []
      fetchedAt = cached?.fetchedAt ?? .distantPast
      loading = false
      inFlight = []
      pageVersion += 1
    }
    self.requests = requests
    guard force || Date.now.timeIntervalSince(fetchedAt) > 60 else { return }
    // A refresh supersedes an older fetch even if the filter stayed the same.
    generation = UUID()
    let current = generation
    loading = true
    inFlight = []
    defer {
      if generation == current {
        loading = false
        pageVersion += 1
      }
    }
    await fetch(requests.indices.map { PendingPage(request: $0, cursor: nil) }, replacing: true)
  }

  /// A failed source waits for the person's retry. Its successful peers keep their next cursors.
  func loadMore(retry: Bool = false) async {
    guard !loading else { return }
    let pages = pending.filter { ($0.failure != nil) == retry && !inFlight.contains($0.request) }
    guard !pages.isEmpty else { return }
    let current = generation
    let indices = pages.map(\.request)
    inFlight.formUnion(indices)
    await fetch(pages, replacing: false)
    guard generation == current else { return }
    inFlight.subtract(indices)
    if !retry, !Task.isCancelled {
      pageVersion += 1
    }
  }

  private struct Saved {
    let rows: [Row]
    let pending: [PendingPage]
    let fetchedAt: Date
  }

  private func fetch(_ pages: [PendingPage], replacing: Bool) async {
    let requests = requests
    let current = generation
    let fetching = Set(pages.map(\.request))
    var remaining: [PendingPage] = []
    var additions: [Row] = []
    await withTaskGroup(of: (PendingPage, Result<Page, HostingClientError>).self) { group in
      for page in pages where requests.indices.contains(page.request) {
        let fetch = requests[page.request].fetch
        group.addTask {
          do { return try await (page, .success(fetch(page.cursor))) }
          catch { return (page, .failure(error as? HostingClientError ?? .unavailable)) }
        }
      }
      for await (page, result) in group {
        switch result {
        case let .success(value):
          let request = requests[page.request]
          additions += request.rows(value)
          if let next = request.next(value), next != page.cursor {
            remaining.append(PendingPage(request: page.request, cursor: next))
          }
        case let .failure(error):
          remaining.append(PendingPage(request: page.request, cursor: page.cursor, failure: error.localizedDescription))
        }
      }
    }
    guard current == generation, !Task.isCancelled else { return }
    // A retry and a healthy page can finish in either order. Merge into the rows and cursors present now.
    let existing = replacing ? [] : rows
    var seen = Set(existing.map(key))
    rows = (existing + additions.filter { seen.insert(key($0)).inserted }).sorted { date($0) > date($1) }
    pending = (replacing ? [] : pending.filter { !fetching.contains($0.request) }) + remaining
    if replacing {
      fetchedAt = .now
    }
    save()
  }

  private func save() {
    guard let filter else { return }
    // ponytail: a handful of lists per run; drop all once there are many.
    if pagedMemory.count > 40 {
      pagedMemory = [:]
    }
    pagedMemory[filter] = Saved(rows: rows, pending: pending, fetchedAt: fetchedAt)
  }
}

/// Why a host list shows no rows without having asked the host: still loading, or a reason to show.
enum HostListGap: Equatable {
  case loading
  case message(String)
  /// No sign-in on this iPhone reads the Macs' repositories; this Mac can hand over its own.
  case signIn(macID: UUID, provider: HostingAccount.Provider)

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

/// Page cursors belong to an ordered batch of repositories on a particular host account.
struct HostSearchKey: Hashable {
  private struct Repository: Hashable {
    let macID: UUID
    let accountID: Int64
    let workspaceID: String
    let repositoryID: Int64
    let path: String
    let host: String
    let provider: String
    let login: String?
  }

  private let filter: AnyHashable
  private let batches: [[Repository]]

  init(_ filter: AnyHashable, sources: [HostSource]) {
    self.filter = filter
    batches = sources.map { source in
      source.repositories.map {
        Repository(macID: source.macID, accountID: $0.accountID, workspaceID: $0.workspace.id, repositoryID: $0.repositoryID,
                   path: $0.workspace.repository, host: $0.workspace.serverHost, provider: $0.workspace.provider, login: $0.workspace.hostingLogin)
      }
    }
  }
}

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
    await load(HostSearchKey(filter, sources: sources), requests: requests, force: force)
  }
}
