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
import ByteQuaySync
import SwiftUI

/// One issue or work item on its Mac.
struct IssueRoute: Hashable {
  let macID: UUID
  let workspaceID: String
  let id: String
}

/// A GitHub or GitLab issue in one of a Mac's repositories, read on this iPhone.
struct HostIssueRoute: Hashable {
  let macID: UUID
  let workspaceID: String
  let repository: String
  let number: Int
}

/// Issues as GitHub's app lists them: assigned to you, created by you or mentioning you, searched on GitHub and GitLab a page
/// at a time; and Tracked, the Macs' own work items from GitHub, GitLab, Jira and the Mac itself. Open or Closed.
struct IssueList: View {
  enum Section: Hashable { case assigned, created, mentioned, tracked }

  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
  @Environment(\.isShownTab) private var shown
  @State private var list = Section.assigned
  @State private var closed = false
  @State private var query = ""
  @State private var search = IssueSearch()

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let words = query.trimmingCharacters(in: .whitespacesAndNewlines)
    let items = rows(feed: feed, words: words)
    let macs = feed.macs.map(\.id).filter { store.selectedMacID == nil || $0 == store.selectedMacID }
    let gap = hosted ? sync.hostListGap(searched: searched, macs: macs, store: store) : sync.macListGap(addresses)
    VStack(spacing: 0) {
      NavHeader(title: "Issues", subtitle: store.selectedMacID.map { feed.mac($0).name } ?? String(localized: "All Macs")) { BackButton() } trailing: { EmptyView() }
      HStack(spacing: 8) {
        DesignIcon("search", size: 17)
        TextField("Search", text: $query).bqFont(17, 22).foregroundStyle(BQ.fg).submitLabel(.search)
          .accessibilityLabel("Search issues")
      }
      .foregroundStyle(BQ.fg2).padding(.horizontal, 12).frame(minHeight: 40)
      .background(BQ.pill, in: RoundedRectangle(cornerRadius: 12))
      .padding(.horizontal, 16).padding(.top, 2)
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 8) {
          ForEach([(Section.assigned, "Assigned"), (.created, "Created"), (.mentioned, "Mentioned"), (.tracked, "Tracked")], id: \.0) { value, label in
            chip(LocalizedStringKey(label), on: list == value) { list = value }
          }
        }
        .padding(.horizontal, 16)
      }
      .padding(.top, 10)
      HStack(spacing: 8) {
        chip("Open", on: !closed) { closed = false }
        chip("Closed", on: closed) { closed = true }
        Spacer()
      }
      .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 10)
      .overlay(alignment: .bottom) { Rectangle().fill(BQ.sep).frame(height: 0.5) }
      ScrollView {
        LazyVStack(spacing: 0) {
          if let message = (hosted ? search.failure : nil) ?? gap?.message {
            NoticeRow(icon: "triangle-alert", text: message, action: String(localized: "Retry")) {
              sync.retrySignIns()
              Task { await reload() }
            }
            .padding(.horizontal, 16).padding(.top, 8)
          }
          if items.isEmpty, hosted && search.loading || gap == .loading {
            LoadingCards().padding(.horizontal, 16).padding(.top, 8)
          } else if items.isEmpty, gap == nil {
            Text(emptyText(words)).bqFont(17, 22).foregroundStyle(BQ.fg2).padding(.top, 80)
          }
          ForEach(items, id: \.scopedID) { item in
            Button { open(item) } label: {
              IssueRow(item: item, mac: feed.mac(item.macID)).rowSeparator(inset: 0)
            }
            .buttonStyle(.plain)
            // The faces aren't read aloud, so the row says how many it draws.
            .accessibilityIdentifier("issueRow.faces\(IssueRow.faces(item))")
          }
          if hosted, search.hasMore || search.loadingMore {
            Spinner(size: 18).foregroundStyle(BQ.fg2).frame(maxWidth: .infinity, minHeight: 64)
              .task(id: search.rows.count) { await search.loadMore() }
          }
        }
        .padding(.top, 8).padding(.bottom, 24)
      }
      .scrollDismissesKeyboard(.interactively)
      .refreshable { await reload() }
    }
    .background(BQ.page)
    .toolbar(.hidden, for: .navigationBar)
    // The Macs' work items are Tracked, and they link a host issue to the tasks started from it; their repository lists say
    // which repositories to search.
    .modifier(ReadPolling(addresses: addresses + feed.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
    .task(id: hosted && shown ? filter : nil) {
      guard hosted, shown else { return }
      if !query.isEmpty {
        do { try await Task.sleep(for: .milliseconds(350)) } catch { return }
      }
      await load()
    }
  }

  /// Assigned, Created and Mentioned come from the host's search; Tracked and sample data from the Macs' work items.
  private var hosted: Bool {
    !store.isPreview && list != .tracked
  }

  private func rows(feed: Feed, words: String) -> [WorkItemSummary] {
    if hosted {
      return search.rows.map { row in
        var row = row
        row.taskIDs = store.trackedItem(row)?.taskIDs ?? []
        return row
      }
    }
    return store.workItems
      .filter { item in
        feed.macs.contains { $0.id == item.macID } && (store.selectedMacID == nil || item.macID == store.selectedMacID) && item.isClosed == closed
          && (words.isEmpty || "\(item.title) \(item.repository) \(item.ref ?? "") \(item.author ?? "")".localizedCaseInsensitiveContains(words))
      }
      .sorted { ($0.updatedAt ?? .distantPast) > ($1.updatedAt ?? .distantPast) }
  }

  private func open(_ item: WorkItemSummary) {
    guard let workspace = item.workspaceID else { return }
    if hosted, let number = item.number {
      shell.workPath.append(HostIssueRoute(macID: item.macID, workspaceID: workspace, repository: item.repository, number: number))
    } else {
      shell.workPath.append(IssueRoute(macID: item.macID, workspaceID: workspace, id: item.id))
    }
  }

  /// Every visible repository this iPhone can read, on the chosen Mac.
  private var searched: [WatchedRepository] {
    store.repositories.filter { $0.isVisible && store.canRead($0) && (store.selectedMacID == nil || $0.macID == store.selectedMacID) }
  }

  private var filter: IssueFilter {
    IssueFilter(involvement: list == .created ? .created : list == .mentioned ? .mentioned : .assigned, closed: closed,
                text: query.trimmingCharacters(in: .whitespacesAndNewlines), repositories: searched.map(\.scopedID))
  }

  private func load(force: Bool = false) async {
    await search.load(filter, sources: sync.hostSources(for: searched), force: force)
  }

  private func reload() async {
    if hosted {
      await load(force: true)
    }
    for address in addresses {
      await sync.load(address.query, macID: address.macID, store: store, forceRefresh: true)
    }
  }

  private func emptyText(_ words: String) -> LocalizedStringKey {
    if !words.isEmpty {
      return "No matches"
    }
    if closed {
      return "No closed issues"
    }
    return switch hosted ? list : .tracked {
    case .assigned: "No open issues assigned to you"
    case .created: "No open issues you created"
    case .mentioned: "No open issues mention you"
    case .tracked: "No open issues"
    }
  }

  private var addresses: [ReadAddress] {
    Self.trackedReads(store)
  }

  /// Each visible repository's issues and work items, which its Mac reads.
  static func trackedReads(_ store: AppStore) -> [ReadAddress] {
    store.isPreview ? [] : store.repositories.filter(\.isVisible).map { ReadAddress(macID: $0.macID, query: .workItems(workspaceID: $0.id)) }
  }

  private func chip(_ title: LocalizedStringKey, on: Bool, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Text(title).bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(on ? BQ.inverse : BQ.fg)
        .padding(.horizontal, 14).frame(minHeight: 36).background(on ? BQ.fg : BQ.pill, in: Capsule())
    }
    .buttonStyle(.plain)
    .accessibilityAddTraits(on ? .isSelected : [])
  }
}

/// An issue list's filter, which also names its rows in memory.
struct IssueFilter: Hashable {
  var involvement: HostingIssueSearch.Involvement
  var closed: Bool
  var text: String
  /// The watched repositories searched, by scoped ID.
  var repositories: [String]
}

typealias IssueSearch = PagedSearch<HostingIssuePage, WorkItemSummary>

extension PagedSearch where Page == HostingIssuePage, Row == WorkItemSummary {
  convenience init() {
    self.init(key: \.scopedID) { $0.updatedAt ?? .distantPast }
  }

  func load(_ filter: IssueFilter, sources: [HostSource], force: Bool = false) async {
    let requests = sources.map { source in
      let client = source.client
      let search = HostingIssueSearch(repositories: source.repositories.map(\.workspace.repository), involvement: filter.involvement,
                                      closed: filter.closed, text: filter.text)
      return Request(fetch: { try await client.searchIssues(search, after: $0) }, next: \.next) { page in
        page.issues.compactMap { WorkItemSummary(issue: $0, repositories: source.repositories, macID: source.macID) }
      }
    }
    await load(AnyHashable(filter), requests: requests, force: force)
  }
}

extension WorkItemSummary {
  /// A host issue as a row, in the watched repository it belongs to; its ID keeps it apart from the Mac's own work items.
  init?(issue: HostingIssue, repositories: [HostedPullRequests.Repository], macID: UUID) {
    guard let repository = repositories.first(where: { $0.workspace.repository.caseInsensitiveCompare(issue.repository) == .orderedSame }) else { return nil }
    self.init(id: "issue:\(issue.repository)#\(issue.number)", macID: macID, title: issue.title, repository: issue.repository, summary: "", sourceLabel: "ISSUE",
              statusLabel: issue.closed ? "DONE" : "OPEN", source: repository.workspace.provider == "GITLAB" ? .gitlab : .github, ref: "#\(issue.number)",
              author: issue.author, labels: issue.labels, comments: issue.comments, workspaceID: repository.workspace.id, updatedAt: issue.updatedAt,
              linkedPullRequests: issue.linkedPullRequests)
  }

  /// A GitHub or GitLab issue's number.
  var number: Int? {
    guard source == .github || source == .gitlab, let ref, ref.hasPrefix("#") else { return nil }
    return Int(ref.dropFirst())
  }
}

extension AppStore {
  /// The Mac's own work item for a host issue, when the Mac tracks it.
  func trackedItem(_ issue: WorkItemSummary) -> WorkItemSummary? {
    guard let number = issue.number else { return nil }
    return trackedItem(macID: issue.macID, workspaceID: issue.workspaceID, number: number)
  }

  func trackedItem(macID: UUID, workspaceID: String?, number: Int) -> WorkItemSummary? {
    workItems.first { $0.macID == macID && $0.workspaceID == workspaceID && $0.number == number }
  }
}

extension WorkItemSummary {
  /// The source's glyph: an issue on GitHub or GitLab, a Jira ticket, or the Mac's own work item.
  var sourceIcon: (name: String, color: Color, host: String) {
    switch source {
    case .github: ("circle-dot", isClosed ? BQ.merged : BQ.ok, "GitHub")
    case .gitlab: ("circle-dot", isClosed ? BQ.merged : BQ.ok, "GitLab")
    case .jira: ("ticket", isClosed ? BQ.merged : BQ.info, "Jira")
    case .local: ("file-text", BQ.fg2, String(localized: "Work item"))
    }
  }
}

/// A dense issue row: source, repository and reference, age, title, author, comments, labels, a linked task and the Mac.
struct IssueRow: View {
  let item: WorkItemSummary
  let mac: MacBadge

  /// The faces a hosted issue's row draws: its repository owner's, and its author's when it has one.
  static func faces(_ item: WorkItemSummary) -> Int {
    item.source == .github || item.source == .gitlab ? (item.author == nil ? 1 : 2) : 0
  }

  var body: some View {
    let icon = item.sourceIcon
    // As on pull request rows: the owner's face beside the repository, the author's beside their name.
    let hosted = Self.faces(item) > 0
    HStack(alignment: .top, spacing: 12) {
      DesignIcon(icon.name, size: 20).foregroundStyle(icon.color).frame(width: 22).padding(.top, 1)
      VStack(alignment: .leading, spacing: 2) {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
          HStack(spacing: 5) {
            if hosted {
              Avatar(repository: item.repository, size: 14).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 2 }
            }
            Text(verbatim: "\(item.repository) \(item.ref ?? String(localized: "Work item"))").lineLimit(1)
          }
          .frame(maxWidth: .infinity, alignment: .leading)
          if let updated = item.updatedAt {
            Text(Feed.shortAge(updated))
          }
        }
        .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
        Text(MarkdownView.title(item.title)).bqTitle().foregroundStyle(BQ.fg)
        FlowRow(spacing: 10, lineSpacing: 4) {
          if let author = item.author {
            HStack(spacing: 6) {
              if hosted {
                Avatar(repository: item.repository, login: author, size: 18)
              }
              Text(author)
            }
          }
          if let comments = item.comments, comments > 0 {
            HStack(spacing: 4) {
              DesignIcon("message-square", size: 14)
              Text(String(comments))
            }
          }
          if let linked = item.linkedPullRequests, linked > 0 {
            HStack(spacing: 4) {
              DesignIcon("git-pull-request", size: 14)
              Text(String(linked))
            }
          }
          ForEach(item.labels, id: \.self) { label in
            Text(label).bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg).padding(.horizontal, 8).padding(.vertical, 1)
              .overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
          }
          if !item.taskIDs.isEmpty {
            HStack(spacing: 4) {
              DesignIcon("square-terminal", size: 13)
              Text("Task")
            }
            .bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.info)
            .padding(.horizontal, 8).padding(.vertical, 1).background(BQ.infoTint, in: Capsule())
          }
          DesignIcon(mac.icon, size: 14).foregroundStyle(mac.color)
        }
        .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2).padding(.top, 3)
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 12)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(BQ.page)
    .contentShape(Rectangle())
    .accessibilityElement(children: .ignore)
    .accessibilityLabel("\(item.isClosed ? String(localized: "Closed") : String(localized: "Open")) \(icon.host) \(item.ref ?? ""): \(item.title)")
    .accessibilityValue([item.linkedPullRequests.flatMap { $0 == 0 ? nil : $0 == 1 ? String(localized: "1 linked pull request")
        : String(localized: "\($0) linked pull requests")
    }, mac.name].compactMap(\.self).joined(separator: ", "))
  }
}

/// An issue: title, state and source, author, description and labels, a task it started, and Start task.
struct IssueScreen: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  let route: IssueRoute

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let mac = feed.mac(route.macID)
    let summary = store.workItems.first { $0.macID == route.macID && $0.id == route.id }
    let state = sync.reads.state(query, macID: route.macID)
    let detail: ReadWorkItemDetail? = if case let .workItem(value) = state.data {
      value
    } else {
      nil
    }
    VStack(spacing: 0) {
      NavHeader(title: detail?.title ?? summary?.title ?? "", subtitle: [summary?.repository, summary?.ref].compactMap(\.self).joined(separator: " ")) { BackButton() } trailing: {
        EmptyView()
      }
      ScrollView {
        VStack(alignment: .leading, spacing: 14) {
          if let detail {
            content(detail, summary: summary, mac: mac)
          } else if let message = state.message, !state.isWaiting {
            Text(message).bqFont(17, 22).foregroundStyle(BQ.fg2).frame(maxWidth: .infinity).padding(.top, 80)
          } else {
            LoadingCards()
          }
        }
        .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 130)
      }
    }
    .background(BQ.page)
    .toolbar(.hidden, for: .navigationBar)
    .overlay(alignment: .bottom) {
      if let detail, detail.startAvailability == .available {
        Button { overlays.sheet { StartTaskSheet(start: .workItem(route), title: detail.title, repository: summary?.repository ?? "", mac: mac) } } label: {
          Label { Text("Start task") } icon: { DesignIcon("play", size: 17) }
            .bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(.white)
            .frame(maxWidth: .infinity, minHeight: 48).background(BQ.brand, in: Capsule())
        }
        .buttonStyle(.plain)
        .padding(.horizontal, 16).padding(.bottom, 28)
        .frame(maxHeight: .infinity, alignment: .bottom)
        .ignoresSafeArea(.container, edges: .bottom)
      }
    }
    .modifier(ReadPolling(addresses: store.isPreview ? [] : [ReadAddress(macID: route.macID, query: query)]))
  }

  private var query: ReadQuery {
    .workItem(workspaceID: route.workspaceID, workItemID: route.id)
  }

  @ViewBuilder private func content(_ detail: ReadWorkItemDetail, summary: WorkItemSummary?, mac: MacBadge) -> some View {
    let closed = ["DONE", "DROPPED"].contains(detail.state)
    Text(MarkdownView.title(detail.title)).bqFont(20, 26, relativeTo: .title3).foregroundStyle(BQ.fg)
    FlowRow(spacing: 8, lineSpacing: 8) {
      HStack(spacing: 6) {
        DesignIcon(summary?.sourceIcon.name ?? "circle-dot", size: 15)
        Text(closed ? "Closed" : "Open")
      }
      .bqFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(closed ? BQ.merged : BQ.ok)
      .padding(.horizontal, 12).frame(minHeight: 30).background(closed ? BQ.mergedTint : BQ.okTint, in: Capsule())
      Text([summary?.sourceIcon.host, [summary?.repository, summary?.ref].compactMap(\.self).joined(separator: " ")].compactMap(\.self).joined(separator: " · "))
        .bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2).frame(minHeight: 30)
    }
    HStack(spacing: 10) {
      // A local item made on the Mac has no author: no name and no face, rather than whoever on GitHub is called "Unknown".
      if let author = detail.author {
        Avatar(repository: summary?.repository ?? "", login: author, size: 36)
      }
      VStack(alignment: .leading, spacing: 0) {
        if let author = detail.author {
          (Text(author).fontWeight(.bold) + Text(" · \(Feed.shortAge(Date(milliseconds: detail.updatedAt)))").foregroundColor(BQ.fg2))
            .bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg)
        } else {
          Text("Updated \(Feed.ago(Date(milliseconds: detail.updatedAt)))").bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg2)
        }
        MacLabel(mac: mac).bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
      }
    }
    Text("Description").bqFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(BQ.fg).padding(.top, 4)
    // As on the Mac: the issue or ticket's own words, or a local item's context; context added to a sourced item follows them.
    let body = detail.sourceBody.trimmingCharacters(in: .whitespacesAndNewlines)
    let context = detail.acceptanceCriteria.trimmingCharacters(in: .whitespacesAndNewlines)
    if body.isEmpty, context.isEmpty {
      Text("No description.").bqFont(17, 24).foregroundStyle(BQ.fg)
    } else {
      // A pasted CI log can run thousands of points; past 320 it folds, as the PR page's description does.
      ReadMore(folded: 320, below: true) {
        MarkdownView(text: body.isEmpty ? context : body, size: 16, repository: summary?.repository).foregroundStyle(BQ.fg).textSelection(.enabled)
      }
    }
    if !body.isEmpty, !context.isEmpty, context != body {
      Text("Local context and acceptance criteria").bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg).padding(.top, 4)
      MarkdownView(text: context, size: 16, repository: summary?.repository).foregroundStyle(BQ.fg).textSelection(.enabled)
    }
    if !detail.labels.isEmpty {
      FlowRow(spacing: 6, lineSpacing: 6) {
        ForEach(detail.labels, id: \.self) { label in
          Text(label).bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.fg)
            .padding(.horizontal, 10).padding(.vertical, 3).overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
        }
      }
    }
    ForEach(detail.taskLinks, id: \.taskID) { link in
      Button {
        if let task = store.tasks.first(where: { $0.macID == route.macID && $0.id == link.taskID }) {
          shell.open(task: task)
        }
      } label: {
        HStack(spacing: 12) {
          DesignIcon("square-terminal", size: 18).foregroundStyle(BQ.info)
          VStack(alignment: .leading, spacing: 1) {
            Text(link.title).bqFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(BQ.fg)
            Text("\(mac.name) · \(link.state.capitalized)").bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
          }
          .frame(maxWidth: .infinity, alignment: .leading)
          DesignIcon("chevron-right", size: 17).foregroundStyle(BQ.fg3)
        }
        .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 52)
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
    }
    HStack(spacing: 6) {
      DesignIcon("monitor", size: 13)
      Text("Comment on the Mac")
    }
    .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
  }
}

/// A GitHub or GitLab issue, read with this iPhone's sign-in: title, state, author, description, labels and latest comments,
/// and Start task. An issue its Mac tracks starts that work item, so the task links back to it; any other starts a task with
/// the issue's link.
struct HostIssueScreen: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(\.openURL) private var openURL
  let route: HostIssueRoute
  @State private var detail: HostingIssueDetail?
  @State private var failure: String?

  var body: some View {
    let mac = Feed(store: store, sync: sync).mac(route.macID)
    let tracked = store.trackedItem(macID: route.macID, workspaceID: route.workspaceID, number: route.number)
    VStack(spacing: 0) {
      NavHeader(title: "\(route.repository) #\(route.number)") { BackButton() } trailing: {
        HStack(spacing: 8) {
          if let detail {
            GlassButton(icon: "info", label: "Details") { details(detail) }
          }
          if let detail {
            GlassButton(icon: "ellipsis", label: "More actions") { more(detail) }
          }
        }
      }
      ScrollView {
        VStack(alignment: .leading, spacing: 14) {
          if let detail {
            content(detail, mac: mac, tracked: tracked)
          } else if let failure {
            VStack(spacing: 12) {
              DesignIcon("cloud-off", size: 36).foregroundStyle(BQ.bad)
              Text(failure).bqFont(17, 22, weight: .semibold).multilineTextAlignment(.center)
              Button("Retry") { Task { await load() } }.buttonStyle(BQButtonStyle(fill: false))
            }
            .frame(maxWidth: .infinity).padding(.top, 80).padding(.horizontal, 20)
          } else {
            LoadingCards()
          }
        }
        .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 130)
      }
      .refreshable { await load() }
    }
    .background(BQ.page)
    .toolbar(.hidden, for: .navigationBar)
    .overlay(alignment: .bottom) {
      if let detail {
        HStack(spacing: 8) {
          if startable(tracked) {
            Button { start(detail, tracked: tracked, mac: mac) } label: {
              Label { Text("Start task") } icon: { DesignIcon("play", size: 17) }
                .bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(.white)
                .frame(maxWidth: .infinity, minHeight: 48).background(BQ.brand, in: Capsule())
            }
            .buttonStyle(.plain)
          } else {
            Spacer()
          }
          // As GitHub floats it, so a long thread needn't scroll to its end.
          Button { openComment(detail) } label: {
            DesignIcon("message-square", size: 20).foregroundStyle(BQ.fg).frame(width: 48, height: 48)
              .background(BQ.surface, in: Circle()).overlay { Circle().strokeBorder(BQ.line, lineWidth: 1) }
          }
          .buttonStyle(.plain).accessibilityLabel("New comment")
        }
        .padding(.horizontal, 16).padding(.bottom, 28)
        .frame(maxHeight: .infinity, alignment: .bottom)
        .ignoresSafeArea(.container, edges: .bottom)
      }
    }
    .task { await load() }
    // A tracked issue starts from its work item, which the Mac reads fresh.
    .modifier(ReadPolling(addresses: tracked.map { [ReadAddress(macID: route.macID, query: workItemQuery($0))] } ?? []))
  }

  private func load() async {
    do {
      detail = try await sync.issue(route.number, workspaceID: route.workspaceID, macID: route.macID)
      failure = nil
    } catch {
      guard !Task.isCancelled else { return }
      failure = (error as? HostingClientError ?? .unavailable).localizedDescription
    }
  }

  private func workItemQuery(_ item: WorkItemSummary) -> ReadQuery {
    .workItem(workspaceID: route.workspaceID, workItemID: item.id)
  }

  /// A tracked issue starts once its Mac says it can; any other starts a new task.
  private func startable(_ tracked: WorkItemSummary?) -> Bool {
    guard let tracked else { return true }
    if case let .workItem(item) = sync.reads.state(workItemQuery(tracked), macID: route.macID).data {
      return item.startAvailability == .available
    }
    return false
  }

  private func start(_ detail: HostingIssueDetail, tracked: WorkItemSummary?, mac: MacBadge) {
    let title = detail.issue.title
    if let tracked {
      let item = IssueRoute(macID: route.macID, workspaceID: route.workspaceID, id: tracked.id)
      overlays.sheet { StartTaskSheet(start: .workItem(item), title: title, repository: route.repository, mac: mac) }
    } else {
      let prefill = "\(title).\n\n\(detail.url ?? "\(route.repository)#\(route.number)")"
      overlays.sheet { StartTaskSheet(start: .task(workspaceID: route.workspaceID), title: title, repository: route.repository, mac: mac, prefill: prefill) }
    }
  }

  @ViewBuilder private func content(_ detail: HostingIssueDetail, mac: MacBadge, tracked: WorkItemSummary?) -> some View {
    let issue = detail.issue
    Text(MarkdownView.title(issue.title)).bqFont(20, 26, relativeTo: .title3).foregroundStyle(BQ.fg)
    HStack(spacing: 6) {
      DesignIcon("circle-dot", size: 15)
      Text(issue.closed ? "Closed" : "Open")
    }
    .bqFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(issue.closed ? BQ.merged : BQ.ok)
    .padding(.horizontal, 12).frame(minHeight: 30).background(issue.closed ? BQ.mergedTint : BQ.okTint, in: Capsule())
    HStack(spacing: 8) {
      Avatar(repository: route.repository, login: issue.author, size: 28)
      Text(issue.author).bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg).lineLimit(1)
      Text(verbatim: "· \(Feed.shortAge(issue.updatedAt))").bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      Spacer(minLength: 8)
      MacLabel(mac: mac, size: 15).bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
    }
    if let tracked {
      ForEach(store.tasks.filter { $0.macID == route.macID && tracked.taskIDs.contains($0.id) }, id: \.id) { task in
        Button { shell.open(task: task) } label: {
          HStack(spacing: 12) {
            DesignIcon("square-terminal", size: 18).foregroundStyle(BQ.info)
            Text(task.title).bqFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(BQ.fg).lineLimit(2)
              .frame(maxWidth: .infinity, alignment: .leading)
            DesignIcon("chevron-right", size: 17).foregroundStyle(BQ.fg3)
          }
          .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 52)
          .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
          .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
      }
    }
    Text("Description").bqFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(BQ.fg)
      .frame(maxWidth: .infinity, alignment: .leading).padding(.top, 4).padding(.bottom, 8)
      .overlay(alignment: .bottom) { Rectangle().fill(BQ.sep).frame(height: 0.5) }
    if detail.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
      Text("No description.").bqFont(17, 24).foregroundStyle(BQ.fg)
    } else {
      ReadMore(folded: 320, below: true) {
        MarkdownView(text: detail.body, size: 16, repository: route.repository).foregroundStyle(BQ.fg).textSelection(.enabled)
      }
    }
    if !issue.labels.isEmpty {
      FlowRow(spacing: 6, lineSpacing: 6) {
        ForEach(issue.labels, id: \.self) { label in
          Text(label).bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.fg)
            .padding(.horizontal, 10).padding(.vertical, 3).overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
        }
      }
    }
    if !detail.comments.isEmpty {
      Text("Comments").bqFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(BQ.fg).padding(.top, 8)
      ForEach(detail.comments.indices, id: \.self) { index in
        let comment = detail.comments[index]
        CommentCard(repository: route.repository, author: comment.author, time: comment.at.map { Feed.age($0) } ?? "", text: comment.body) { EmptyView() }
      }
    }
    AddCommentRow(repository: route.repository, login: login) { openComment(detail) }
  }

  /// This iPhone's sign-in for the repository's host, as the Mac's catalog names it.
  private var login: String? {
    guard case let .catalog(catalog) = sync.reads.state(.catalog, macID: route.macID).data else { return store.isPreview ? "alex" : nil }
    return catalog.workspaces.first { $0.id == route.workspaceID }?.hostingLogin
  }

  /// Close for a reason or Reopen, as GitHub's issue menu has them, then Share, Open in browser and Copy link.
  private func more(_ detail: HostingIssueDetail) {
    let gitLab = store.repositories.first { $0.macID == route.macID && $0.id == route.workspaceID }?.provider == "GITLAB"
    let link = detail.url.flatMap(URL.init(string:))
    var actions: [Overlays.Action] = []
    if detail.issue.closed {
      actions.append(.init(title: String(localized: "Reopen issue"), icon: "circle-dot") { setState(nil) })
    } else if gitLab {
      actions.append(.init(title: String(localized: "Close issue"), icon: "circle-check") { setState(.completed) })
    } else {
      actions.append(.init(title: String(localized: "Close as completed"), icon: "circle-check") { setState(.completed) })
      actions.append(.init(title: String(localized: "Close as not planned"), icon: "circle-slash") { setState(.notPlanned) })
    }
    actions.append(.init(title: String(localized: "Share"), icon: "share", disabled: link == nil) { link.map(Overlays.share) })
    actions.append(.init(title: String(localized: "Open in browser"), icon: "external-link", disabled: link == nil) { link.map { openURL($0) } })
    actions.append(.init(title: String(localized: "Copy link"), icon: "link", disabled: link == nil) {
      UIPasteboard.general.url = link
      overlays.show(toast: String(localized: "Link copied"))
    })
    overlays.alert("\(route.repository) #\(route.number)", actions: actions)
  }

  /// Sends the close or reopen once, then reads the issue again.
  private func setState(_ close: HostingIssueClose?) {
    Task {
      switch await sync.setIssue(route.number, close: close, workspaceID: route.workspaceID, macID: route.macID) {
      case let .refused(reason):
        overlays.show(toast: reason)
      case .unknown:
        overlays.show(toast: String(localized: "The result is unknown; this issue was read again"))
      case nil:
        overlays.show(toast: close == nil ? String(localized: "Issue reopened") : String(localized: "Issue closed"))
      }
      await load()
    }
  }

  /// The read-only Details sheet: assignees, labels, milestone and the pull requests that close it.
  private func details(_ detail: HostingIssueDetail) {
    overlays.sheet {
      DetailsSheet(repository: route.repository, reviewers: nil, assignees: detail.assignees, labels: detail.issue.labels, milestone: detail.milestone,
                   linkedTitle: "Linked pull requests", linkedPullRequests: true, linked: detail.linked)
      { item in
        guard let pull = sync.pullRequest(macID: route.macID, workspaceID: route.workspaceID, number: item.number, title: item.title, store: store) else { return }
        overlays.dismiss()
        shell.show(pull)
      }
    }
  }

  /// The Comment sheet for this issue, offering its author and commenters to mention.
  private func openComment(_ detail: HostingIssueDetail) {
    var seen = Set<String>()
    let people = ([detail.issue.author] + detail.comments.map(\.author))
      .filter { $0.caseInsensitiveCompare(login ?? "") != .orderedSame && seen.insert($0.lowercased()).inserted }
    let gitLab = store.repositories.first { $0.macID == route.macID && $0.id == route.workspaceID }?.provider == "GITLAB"
    overlays.sheet {
      CommentSheet(repository: route.repository, reference: "\(route.repository) #\(route.number)",
                   signedIn: String(localized: "\(login ?? String(localized: "you")) on \(gitLab ? "GitLab" : "GitHub")"), people: people)
      { body in
        if store.isPreview {
          overlays.dismiss()
          overlays.show(toast: String(localized: "Sample data · nothing was sent"))
          return false
        }
        if let failure = await sync.comment(body, number: route.number, pullRequest: false, workspaceID: route.workspaceID, macID: route.macID) {
          overlays.show(toast: CommentSheet.failure(failure))
          return false
        }
        await load()
        return true
      }
    }
  }
}

/// Start task: the issue, its Mac, and the first message, prefilled and editable. A Mac's work item writes its usual, fuller
/// first message when the prefill is left as it is.
private struct StartTaskSheet: View {
  enum Start {
    case workItem(IssueRoute)
    case task(workspaceID: String)
  }

  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  let start: Start
  let title: String
  let repository: String
  let mac: MacBadge
  private let prefill: String
  @State private var prompt: String

  init(start: Start, title: String, repository: String, mac: MacBadge, prefill: String? = nil) {
    self.start = start
    self.title = title
    self.repository = repository
    self.mac = mac
    self.prefill = prefill ?? "\(title)."
    _prompt = State(initialValue: self.prefill)
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      Text("Start task").bqFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(BQ.fg)
      Text("\(repository) · \(title)").bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      HStack {
        MacChip(mac: mac, selected: true) {}
        Spacer()
      }
      PromptField(text: $prompt, target: "start", send: send)
      Button(action: send) {
        Label { Text("Start on \(mac.name)") } icon: { DesignIcon("play", size: 17) }
          .bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(.white)
          .frame(maxWidth: .infinity, minHeight: 52).background(BQ.brand, in: Capsule())
      }
      .buttonStyle(.plain)
      .disabled(prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
    }
  }

  private func send() {
    let text = prompt.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !text.isEmpty, text.utf8.count <= RemoteRequest.maximumTextBytes else { return }
    // A second Return or tap finds nothing to start again.
    prompt = ""
    let operation: RemoteOperation?
    switch start {
    case let .workItem(route):
      // ponytail: the untouched prefill sends no prompt, so the Mac writes the item's usual, fuller first message.
      let edited = text == prefill ? nil : text
      let query = ReadQuery.workItem(workspaceID: route.workspaceID, workItemID: route.id)
      let address = ReadAddress(macID: route.macID, query: query)
      operation = sync.activeGrant(route.macID).flatMap {
        try? WorkItemStart(read: sync.reads.state(query, macID: route.macID), address: address, grant: $0, prompt: edited).operation
      }
    case let .task(workspaceID):
      operation = .startTask(workspaceID: workspaceID, prompt: text)
    }
    overlays.dismiss()
    guard let operation else {
      if store.isPreview {
        overlays.show(toast: String(localized: "Sample data · nothing was sent"))
      } else {
        overlays.show(toast: String(localized: "Refresh the issue, then try again"))
      }
      return
    }
    Task {
      if await CardSender(store: store, sync: sync, overlays: overlays).send(operation, to: mac.id) {
        overlays.show(toast: String(localized: "Sent to \(mac.name)"))
      }
    }
  }
}

/// A Mac to send to, as a radio chip: its glyph and name, outlined in brand when chosen.
struct MacChip: View {
  let mac: MacBadge
  let selected: Bool
  let pick: () -> Void

  var body: some View {
    Button(action: pick) {
      HStack(spacing: 7) {
        DesignIcon(mac.icon, size: 17).foregroundStyle(mac.color)
        Text(mac.name)
        if !mac.online {
          Circle().fill(mac.dot).frame(width: 7, height: 7)
        }
      }
      .bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg)
      .padding(.leading, 10).padding(.trailing, 14).frame(minHeight: 44)
      .background(selected ? BQ.brandTint : .clear, in: Capsule())
      .overlay { Capsule().strokeBorder(selected ? BQ.brand : BQ.line, lineWidth: 1.5) }
    }
    .buttonStyle(.plain)
    .accessibilityAddTraits(selected ? .isSelected : [])
  }
}
