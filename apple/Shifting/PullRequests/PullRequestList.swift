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
import SwiftUI

/// Pull requests: search, the four lists as tabs, filters for state, repository and Circle, and rows between lines.
struct PullRequestList: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(\.isShownTab) private var shown
  @State private var list: PRSection
  @State private var closed = false
  /// A `WatchedRepository.scopedID`.
  @State private var repository: String?
  /// A `CircleSummary.scopedID`.
  @State private var circle: String?
  @State private var query = ""
  @State private var search = PullRequestSearch()

  init(route: PullRequestListRoute) {
    _list = State(initialValue: route.list)
    _repository = State(initialValue: route.repository)
    _circle = State(initialValue: route.circle)
  }

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let rows = rows
    let macs = feed.macs.map(\.id).filter { store.selectedMacID == nil || $0 == store.selectedMacID }
    let gap = hosted ? sync.hostListGap(searched: searched, macs: macs, store: store) : nil
    VStack(spacing: 0) {
      SlateHeader(title: String(localized: "Pull requests"), subtitle: store.selectedMacID.map { feed.mac($0).name } ?? String(localized: "All Macs")) {
        SlateBackButton()
      } trailing: {
        MacFilterButton()
      }
      SlateSearchField(text: $query, label: "Search pull requests")
        .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 4)
      UnderlineTabs(tabs: [(PRSection.reviewRequested, "Review requested"), (.yours, "Yours"), (.all, "All"), (.recent, "Recent")], chosen: $list)
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 8) {
          // As GitHub's "≡ N": how many filters are on, and Clear all.
          if filterCount > 0 {
            FilterButton(label: String(filterCount), icon: "list-filter", on: true, chevron: false) { clearMenu() }
              .accessibilityLabel(filterCount == 1 ? String(localized: "1 filter") : String(localized: "\(filterCount) filters"))
          }
          if list != .recent {
            FilterButton(label: closed ? String(localized: "Closed") : String(localized: "Open"), on: closed) { stateMenu() }
          }
          FilterButton(label: chosenRepository?.name ?? String(localized: "Repository"), on: repository != nil) { repositoryMenu(feed) }
          FilterButton(label: chosenCircle?.name ?? String(localized: "Circle"), icon: "users", on: circle != nil) { circleMenu(feed) }
        }
        .padding(.horizontal, 16).padding(.vertical, 8)
      }
      .overlay(alignment: .bottom) { SlateDivider() }
      ScrollView {
        LazyVStack(spacing: 0) {
          if hosted, let message = search.failure ?? gap?.message {
            SlateNotice(icon: "triangle-alert", text: message, action: String(localized: "Retry")) {
              sync.retrySignIns()
              Task { await load(force: true) }
            }
            .padding(16)
          }
          if rows.isEmpty, hosted, search.loading || gap == .loading {
            ListLoadingRows()
          } else if rows.isEmpty, gap == nil {
            SlateEmpty(icon: filtered ? "search" : "git-pull-request", title: emptyText) {}.padding(16)
          }
          ForEach(rows, id: \.scopedID) { pull in
            Button { shell.workPath.append(pull) } label: {
              PullRequestRow(pullRequest: pull, visit: list == .recent ? store.recentVisit(for: pull) : nil)
                .overlay(alignment: .bottom) { SlateDivider() }
            }
            .buttonStyle(.plain)
          }
          // The next page loads as the list reaches its end, and again whenever rows arrive while this is still on screen.
          if hosted, search.hasMore || search.loadingMore {
            Spinner(size: 16, color: Slate.mutedForeground).frame(maxWidth: .infinity, minHeight: 64)
              .task(id: search.rows.count) { await search.loadMore() }
          }
        }
        .padding(.bottom, 24)
      }
      .scrollDismissesKeyboard(.interactively)
      .refreshable { await load(force: true) }
    }
    .background(Slate.background)
    .environment(\.slate, true)
    .toolbar(.hidden, for: .navigationBar)
    // The Macs' repository lists say which repositories to search; this list may open before any other screen read them.
    .modifier(ReadPolling(addresses: feed.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
    // Asks again when a filter changes, a moment after typing stops, and when the tab shows again after a minute.
    .task(id: hosted && shown ? filter : nil) {
      guard hosted, shown else { return }
      if !query.isEmpty {
        do { try await Task.sleep(for: .milliseconds(350)) } catch { return }
      }
      await load()
    }
  }

  /// Three rows in the shape of the ones on their way.
  /// Review requested, Yours and All come from the host's search; Recent and sample data from this iPhone.
  private var hosted: Bool {
    !store.isPreview && list != .recent
  }

  private var rows: [PullRequestSummary] {
    // Until the host first answers a list this run, the repositories' saved first pages stand in, so it doesn't open on placeholders.
    if hosted, search.answered || !query.isEmpty {
      return search.rows.filter { pull in chosenCircle.map { $0.matches(pull) } ?? true }
    }
    // A repository chosen here lists its pull requests even when it is hidden on this iPhone.
    let pulls = store.filteredPullRequests(section: list, circle: circle.map { .circle($0) } ?? .none, search: query, includingHiddenRepositoryScopedID: repository)
    return pulls.filter { pull in
      (repository == nil || repository == "\(pull.macID.uuidString)/\(pull.workspaceID)")
        && (list == .recent || (closed ? pull.state == .closed || pull.state == .merged : pull.state == .open))
    }
  }

  /// The repositories a search covers: the one chosen, else every visible one this iPhone can read, on the chosen Mac and in the
  /// chosen Circle.
  private var searched: [WatchedRepository] {
    store.repositories.filter { repo in
      (repo.isVisible || repo.scopedID == repository) && store.canRead(repo) && (store.selectedMacID == nil || repo.macID == store.selectedMacID)
        && (repository == nil || repo.scopedID == repository)
        && (chosenCircle.map { $0.repositoryNames.isEmpty || $0.repositoryNames.contains { $0.caseInsensitiveCompare(repo.name) == .orderedSame } } ?? true)
    }
  }

  private var filter: PullRequestFilter {
    PullRequestFilter(involvement: list == .yours ? .authored : list == .reviewRequested ? .reviewRequested : .any, closed: closed,
                      text: query.trimmingCharacters(in: .whitespacesAndNewlines), repositories: searched.map(\.scopedID),
                      // A Circle also matches the review requests its members asked for.
                      withRequester: circle != nil)
  }

  private func load(force: Bool = false) async {
    await search.load(filter, sources: sync.hostSources(for: searched), force: force)
  }

  private var filtered: Bool {
    filterCount > 0
  }

  /// The state, repository, Circle and search words, each counted once when set.
  private var filterCount: Int {
    [closed, repository != nil, circle != nil, !query.trimmingCharacters(in: .whitespaces).isEmpty].count(where: \.self)
  }

  private func clearMenu() {
    overlays.alert(filterCount == 1 ? String(localized: "1 filter") : String(localized: "\(filterCount) filters"), actions: [
      .init(title: String(localized: "Clear all filters"), icon: "x") {
        closed = false
        repository = nil
        circle = nil
        query = ""
      },
    ])
  }

  private var emptyText: String {
    if filtered {
      return String(localized: "No matches")
    }
    return switch list {
    case .reviewRequested: String(localized: "No reviews requested")
    case .yours: String(localized: "No open pull requests")
    case .all: String(localized: "Nothing open")
    case .recent: String(localized: "No recent pull requests")
    }
  }

  private var chosenRepository: WatchedRepository? {
    store.repositories.first { $0.scopedID == repository }
  }

  private var chosenCircle: CircleSummary? {
    store.circles.first { $0.scopedID == circle }
  }

  /// A repository's newest pull requests with yours and those asking for your review, which the Assistant's My work polls.
  static func firstPage(_ repository: WatchedRepository) -> ReadAddress {
    ReadAddress(macID: repository.macID, query: .pullRequests(workspaceID: repository.id, page: 1, pageSize: 30))
  }

  private func stateMenu() {
    overlays.popover(.top, top: 48) {
      MenuList(title: String(localized: "State"), options: [
        .init(id: "open", label: String(localized: "Open"), checked: !closed) { pick { closed = false } },
        .init(id: "closed", label: String(localized: "Closed"), sub: String(localized: "Includes merged"), checked: closed) { pick { closed = true } },
      ])
    }
  }

  private func repositoryMenu(_ feed: Feed) {
    let repositories = store.repositories.filter { repo in store.canRead(repo) && feed.macs.contains { $0.id == repo.macID } }
    overlays.popover(.top, top: 48) {
      MenuList(title: String(localized: "Repository"), options: [
        .init(id: "all", label: String(localized: "All repositories"), checked: repository == nil) { pick { repository = nil } },
      ] + repositories.map { repo in
        .init(id: repo.scopedID, label: repo.name, sub: feed.mac(repo.macID).name, checked: repository == repo.scopedID) { pick { repository = repo.scopedID } }
      }, footer: String(localized: "Edit watched repositories on the Mac"))
    }
  }

  private func circleMenu(_ feed: Feed) {
    let circles = store.circles.filter { circle in feed.macs.contains { $0.id == circle.macID } }
    overlays.popover(.top, top: 48) {
      MenuList(title: String(localized: "Circle"), options: [
        .init(id: "none", label: String(localized: "Everyone"), checked: circle == nil) { pick { circle = nil } },
      ] + circles.map { value in
        .init(id: value.scopedID, label: value.name, sub: String(localized: "\(value.size) · \(feed.mac(value.macID).name)"),
              checked: circle == value.scopedID) { pick { circle = value.scopedID } }
      }, footer: String(localized: "Edit Circles on the Mac"))
    }
  }

  private func pick(_ change: () -> Void) {
    change()
    overlays.dismiss()
  }
}

/// A dense pull request row: state, repository and number, age, title, author, checks, comments and Mac; in Recent, what you did.
struct PullRequestRow: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let pullRequest: PullRequestSummary
  var visit: RecentVisit?

  var body: some View {
    let state = pullRequest.stateIcon
    let mac = Feed(store: store, sync: sync).mac(pullRequest.macID)
    let review = Self.review(pullRequest)
    let labels = pullRequest.labels ?? []
    // New since this iPhone last opened it, as GitHub's unread dot.
    let unread = store.recentVisitDate(for: pullRequest).map { pullRequest.updatedAt > $0 } ?? false
    ItemRow(owner: pullRequest.repository, reference: "\(pullRequest.repository) #\(pullRequest.number)", unread: unread, time: time,
            title: pullRequest.title, labels: Array(labels.prefix(3)))
    {
      StateBadge(pull: pullRequest, small: true)
    } facts: {
      HStack(spacing: 4) {
        Avatar(repository: pullRequest.repository, login: pullRequest.author, size: 16)
        Text(pullRequest.author)
      }
      if let review {
        // "Review requested" is a request, not a status, so it stays neutral.
        RowFact(icon: review.icon, text: review.text, tint: review.tone == .brand ? Slate.mutedForeground : review.tone.slate)
      }
      if let checks = pullRequest.checkBadge {
        RowFact(icon: checks.icon, text: checks.text, tint: checks.tone.slate)
      }
      if let comments = pullRequest.comments, comments > 0 {
        RowFact(icon: "message-square", text: String(comments))
      }
      MacGlyph(mac: mac)
      if let visit {
        RowFact(icon: "history", text: visit.action?.label ?? String(localized: "Viewed"), tint: Slate.foreground).foregroundStyle(Slate.foreground)
      }
    }
    .contentShape(Rectangle())
    .accessibilityElement(children: .ignore)
    .accessibilityLabel("\(state.label) pull request \(pullRequest.repository) number \(pullRequest.number): \(pullRequest.title), by \(pullRequest.author)")
    .accessibilityValue([unread ? String(localized: "New activity") : nil, review?.text, labels.isEmpty ? nil : labels.joined(separator: ", "),
                         pullRequest.checkBadge?.text.map { String(localized: "checks \($0)") }, mac.name, visit.map { $0.action?.label ?? String(localized: "Viewed") }]
        .compactMap(\.self).joined(separator: ", "))
  }

  private var time: String {
    visit.map { Feed.visited($0.viewedAt) } ?? Feed.age(pullRequest.updatedAt)
  }

  /// Your review asked for while open, else where its reviews stand.
  static func review(_ pullRequest: PullRequestSummary) -> (icon: String, text: String, tone: Tone)? {
    if pullRequest.reviewRequested, pullRequest.state == .open {
      return ("eye", String(localized: "Review requested"), .brand)
    }
    return switch pullRequest.reviewDecision {
    case "APPROVED": ("circle-check", String(localized: "Approved"), .ok)
    case "CHANGES_REQUESTED": ("circle-x", String(localized: "Changes requested"), .bad)
    default: nil
    }
  }
}

extension PullRequestSummary {
  var stateIcon: (name: String, label: String) {
    switch state {
    case .merged: ("git-merge", String(localized: "Merged"))
    case .closed: ("git-pull-request-closed", String(localized: "Closed"))
    default: draft ? ("git-pull-request-draft", String(localized: "Draft")) : ("git-pull-request", String(localized: "Open"))
    }
  }

  /// "11/12" with failing, running or passed; without counts, only the host's overall state.
  var checkBadge: (icon: String, tone: Tone, text: String?)? {
    if let checks, checks.total > 0 {
      let text = "\(checks.passed)/\(checks.total)"
      return checks.failed > 0 ? ("circle-x", .bad, text) : checks.pending > 0 ? ("circle-dot", .warn, text) : ("circle-check", .ok, text)
    }
    return switch checksSummary {
    case "Checks passing": ("circle-check", .ok, nil)
    case "Checks failing": ("circle-x", .bad, nil)
    case "Checks running": ("circle-dot", .warn, nil)
    default: nil
    }
  }

  /// "✓ 12/12", "● 11/12", "✕ 1 failing", as My work lists it.
  var checkLine: String? {
    guard let checks, checks.total > 0 else { return nil }
    if checks.failed > 0 {
      return String(localized: "✕ \(checks.failed) failing")
    }
    return checks.pending > 0 ? "● \(checks.passed)/\(checks.total)" : "✓ \(checks.passed)/\(checks.total)"
  }
}
