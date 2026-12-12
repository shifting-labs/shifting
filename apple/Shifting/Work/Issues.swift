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
import ShiftingSync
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
/// Work items: the Macs' own items from every repository, by source, and this iPhone's GitHub or GitLab issue lists under the host's tab.
struct IssueList: View {
  enum Section: Hashable { case all, local, host, jira }
  enum Involvement: Hashable { case assigned, created, mentioned }

  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
  @Environment(Overlays.self) private var overlays
  @Environment(\.isShownTab) private var shown
  @State private var list = Section.all
  @State private var involvement = Involvement.assigned
  @State private var closed = false
  @State private var query = ""
  @State private var search = IssueSearch()
  /// Inside a repository's page: that repository's own items, a `WatchedRepository.scopedID`.
  private let repository: String?

  init(repository: String? = nil) {
    self.repository = repository
  }

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let words = query.trimmingCharacters(in: .whitespacesAndNewlines)
    let items = rows(feed: feed, words: words)
    let macs = feed.macs.map(\.id).filter { store.selectedMacID == nil || $0 == store.selectedMacID }
    let gap = hosted ? sync.hostListGap(searched: searched, macs: macs, store: store) : sync.macListGap(addresses)
    VStack(spacing: 0) {
      if repository == nil {
        SlateHeader(title: String(localized: "Work items"), subtitle: store.selectedMacID.map { feed.mac($0).name } ?? feed.allComputers) {
          SlateBackButton()
        } trailing: {
          Color.clear.frame(width: 44, height: 44)
        }
        SlateSearchField(text: $query, label: "Search work items")
          .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 4)
        UnderlineTabs(tabs: [(Section.all, "All"), (.local, "Local"), (.host, hostName), (.jira, "Jira")], chosen: $list)
      }
      // Buttons rather than menus: a tap switches at once. The host's tab keeps this iPhone's own lists of its issues.
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 8) {
          if hosted {
            ForEach([(Involvement.assigned, String(localized: "Assigned")), (.created, String(localized: "Created")), (.mentioned, String(localized: "Mentioned"))],
                    id: \.0)
            { value, label in
              FilterButton(label: label, picked: involvement == value, chevron: false) { involvement = value }
                .accessibilityAddTraits(involvement == value ? .isSelected : [])
            }
          }
          FilterButton(label: String(localized: "Open"), picked: !closed, chevron: false) { closed = false }
            .accessibilityAddTraits(closed ? [] : .isSelected)
          FilterButton(label: String(localized: "Closed"), picked: closed, chevron: false) { closed = true }
            .accessibilityAddTraits(closed ? .isSelected : [])
        }
        .padding(.horizontal, 16).padding(.vertical, 8)
      }
      .overlay(alignment: .bottom) { SlateDivider() }
      ScrollView {
        LazyVStack(spacing: 0) {
          ServerNotice(readAt: hosted ? search.answeredAt : nil, inset: 16)
          if !hosted, let message = gap?.message {
            SlateNotice(icon: "triangle-alert", text: message, action: String(localized: "Retry")) {
              sync.retrySignIns()
              Task { await reload() }
            }
            .padding(16)
          }
          if items.isEmpty, hosted && search.loading || gap == .loading {
            ListLoadingRows()
          } else if items.isEmpty, gap == nil, !hosted || search.failure == nil {
            SlateEmpty(icon: words.isEmpty ? (hosted ? "circle-dot" : "notebook-pen") : "search", title: emptyText(words)) {}.padding(16)
          }
          ForEach(items, id: \.scopedID) { item in
            Button { open(item) } label: {
              IssueRow(item: item, mac: feed.mac(item.macID)).overlay(alignment: .bottom) { SlateDivider() }
            }
            .buttonStyle(.plain)
            // The faces aren't read aloud, so the row says how many it draws.
            .accessibilityIdentifier("issueRow.faces\(IssueRow.faces(item))")
          }
          if hosted {
            HostSearchFooter(search: search, gap: gap) {
              sync.retrySignIns()
              await reload()
            }
          }
        }
        .padding(.bottom, 24)
      }
      .scrollDismissesKeyboard(.interactively)
      .refreshable { await reload() }
    }
    .overlay(alignment: .bottomTrailing) {
      // New work goes to the repository's Mac on its page, else to the chosen Mac or the first.
      let place = repository.flatMap { scoped in store.repositories.first { $0.scopedID == scoped } }
      if let mac = place?.macID ?? store.selectedMacID ?? feed.macs.first?.id {
        SlateIconButton(icon: "plus", label: String(localized: "New work item")) {
          overlays.sheet { NewWorkSheet(macID: mac, workspaceID: place?.id) }
        }
        .slateBar()
        .padding(.trailing, 12).padding(.bottom, 28)
      }
    }
    .background(Slate.background)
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

  /// The host's tab comes from its search; the other tabs and sample data from the Macs' work items.
  private var hosted: Bool {
    !store.isPreview && list == .host
  }

  /// GitLab when every repository here is on GitLab, else GitHub.
  private var hostName: LocalizedStringKey {
    !store.repositories.isEmpty && store.repositories.allSatisfy { $0.provider == "GITLAB" } ? "GitLab" : "GitHub"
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
          && Self.shows(list, item.source) && (repository == nil || repository == "\(item.macID.uuidString)/\(item.workspaceID ?? "")")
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

  /// Every repository this iPhone can read, on the chosen Mac.
  private var searched: [WatchedRepository] {
    store.repositories.filter { store.canRead($0) && (store.selectedMacID == nil || $0.macID == store.selectedMacID) }
  }

  private var filter: IssueFilter {
    IssueFilter(involvement: involvement == .created ? .created : involvement == .mentioned ? .mentioned : .assigned, closed: closed,
                text: query.trimmingCharacters(in: .whitespacesAndNewlines), repositories: searched.map(\.scopedID))
  }

  private func load(force: Bool = false) async {
    // With the server down the list keeps what it last read; asking would only empty it.
    guard !sync.serverDown else { return }
    await search.load(filter, sources: sync.hostSources(for: searched, store: store), force: force)
  }

  private func reload() async {
    if hosted {
      await load(force: true)
    }
    for address in addresses {
      await sync.load(address.query, macID: address.macID, store: store, forceRefresh: true)
    }
  }

  private func emptyText(_ words: String) -> String {
    if !words.isEmpty {
      return String(localized: "No matches")
    }
    if hosted {
      if closed {
        return String(localized: "No closed issues")
      }
      return switch involvement {
      case .assigned: String(localized: "No open issues assigned to you")
      case .created: String(localized: "No open issues you created")
      case .mentioned: String(localized: "No open issues mention you")
      }
    }
    return closed ? String(localized: "No closed work items") : String(localized: "No open work items")
  }

  /// Which of the Macs' items a tab lists: all of them, or one source; the host's tab lists its search instead.
  nonisolated static func shows(_ list: Section, _ source: ReadWorkItem.Source) -> Bool {
    switch list {
    case .all: true
    case .local: source == .local
    case .host: source == .github || source == .gitlab
    case .jira: source == .jira
    }
  }

  private var addresses: [ReadAddress] {
    Self.trackedReads(store)
  }

  /// Each repository's issues and work items, which its Mac reads.
  static func trackedReads(_ store: AppStore) -> [ReadAddress] {
    store.isPreview ? [] : store.repositories.map { ReadAddress(macID: $0.macID, query: .workItems(workspaceID: $0.id)) }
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
    await load(HostSearchKey(filter, sources: sources), requests: requests, force: force)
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
  var sourceIcon: (name: String, host: String) {
    switch source {
    case .github: ("circle-dot", "GitHub")
    case .gitlab: ("circle-dot", "GitLab")
    case .jira: ("ticket", "Jira")
    case .local: ("file-text", String(localized: "Work item"))
    }
  }
}

/// A dense issue row: its state and source, repository and reference, age, title, labels, author, comments, linked pull
/// requests, a task it started and the Mac.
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
    // Work that spans repositories says how many, beside its ticket or issue.
    let reference = item.repositories > 1 ? "\(item.ref ?? item.repository) · \(String(localized: "\(item.repositories) repositories"))"
      : "\(item.repository) \(item.ref ?? String(localized: "Work item"))"
    ItemRow(owner: hosted ? item.repository : nil, reference: reference,
            time: item.updatedAt.map { Feed.shortAge($0) }, title: item.title, labels: item.labels)
    {
      StateBadge(issue: icon.name, closed: item.isClosed, small: true)
    } facts: {
      if let author = item.author {
        HStack(spacing: 4) {
          if hosted {
            Avatar(repository: item.repository, login: author, size: 16)
          }
          Text(author)
        }
      }
      if let comments = item.comments, comments > 0 {
        RowFact(icon: "message-square", text: String(comments))
      }
      if let linked = item.linkedPullRequests, linked > 0 {
        RowFact(icon: "git-pull-request", text: String(linked))
      }
      if item.pullRequests > 0 {
        RowFact(icon: "git-pull-request", text: "\(item.pullRequestsMerged)/\(item.pullRequests)")
      }
      if !item.taskIDs.isEmpty {
        RowFact(icon: "square-terminal", text: String(localized: "Task"))
      }
      if item.asksToClose {
        SlateBadge(text: String(localized: "Ready to close"), icon: "circle-check", tint: Slate.successText)
      }
      MacGlyph(mac: mac)
    }
    .contentShape(Rectangle())
    .accessibilityElement(children: .ignore)
    .accessibilityLabel("\(item.isClosed ? String(localized: "Closed") : String(localized: "Open")) \(icon.host) \(item.ref ?? ""): \(item.title)")
    .accessibilityValue([item.linkedPullRequests.flatMap { $0 == 0 ? nil : $0 == 1 ? String(localized: "1 linked pull request")
                           : String(localized: "\($0) linked pull requests")
      }, item.pullRequests == 0 ? nil : String(localized: "\(item.pullRequestsMerged) of \(item.pullRequests) linked pull requests merged"),
      item.asksToClose ? String(localized: "Ready to close") : nil, mac.name].compactMap(\.self).joined(separator: ", "))
  }
}

/// An issue's page parts: who opened it and when, or when a Mac's own item last changed, with the Mac it came through.
private struct IssueAuthor: View {
  let repository: String
  let author: String?
  /// "2d" after the author; with none, the whole line, such as "Updated 3 days ago".
  let time: String
  let mac: MacBadge

  var body: some View {
    HStack(spacing: 12) {
      if let author {
        Avatar(repository: repository, login: author, size: 40)
      }
      VStack(alignment: .leading, spacing: 4) {
        Group {
          if let author {
            Text(author).font(SlateText.ui.font).foregroundColor(Slate.foreground) + Text(verbatim: " · \(time)")
          } else {
            Text(time)
          }
        }
        .slateText(.muted).foregroundStyle(Slate.mutedForeground)
        CaptionLine(icon: mac.icon, text: mac.name)
      }
    }
  }
}

/// A caption with a small icon, which stays beside its first line when the words wrap.
private struct CaptionLine: View {
  let icon: String
  let text: String
  @ScaledMetric(relativeTo: .caption) private var line: CGFloat = 16

  var body: some View {
    HStack(alignment: .top, spacing: 4) {
      DesignIcon(icon, size: 12).frame(minHeight: line)
      Text(text)
    }
    .slateCaption()
  }
}

/// A card headed by its name, such as Description, holding Markdown; long text folds as the pull request's description does.
private struct IssueText: View {
  let heading: LocalizedStringKey
  let text: String
  let repository: String
  var folds = false

  var body: some View {
    SlateCard {
      Text(heading).slateText(.ui).foregroundStyle(Slate.foreground).padding(.horizontal, 16).slateCardHeader()
      Group {
        if text.isEmpty {
          Text("No description.").slateText(.muted).foregroundStyle(Slate.mutedForeground)
        } else if folds {
          // A pasted CI log can run thousands of points; past 320 it folds.
          ReadMore(folded: 320, ground: Slate.card) { Prose(text: text, repository: repository) }
        } else {
          Prose(text: text, repository: repository)
        }
      }
      .padding(16)
    }
  }
}

/// The tasks an issue started, each opening its task.
private struct IssueTasks: View {
  let tasks: [(id: String, title: String, line: String?)]
  let open: (String) -> Void

  var body: some View {
    SlateCard {
      ForEach(Array(tasks.enumerated()), id: \.element.id) { index, task in
        if index > 0 {
          SlateDivider()
        }
        Button { open(task.id) } label: {
          ListRow(icon: "square-terminal", tint: Slate.foreground, tile: true, chevron: true) {
            VStack(alignment: .leading, spacing: 0) {
              Text(task.title).lineLimit(2)
              if let line = task.line {
                Text(line).slateCaption()
              }
            }
            .multilineTextAlignment(.leading)
          }
        }
        .buttonStyle(.plain)
      }
    }
  }
}

/// Start task, alone or with New comment beside it, or New comment alone, floating over the page's end.
private struct IssueBar: View {
  var start: (() -> Void)?
  var comment: (() -> Void)?

  var body: some View {
    HStack(spacing: 8) {
      if let start {
        Button(action: start) {
          HStack(spacing: 8) {
            DesignIcon("play", size: 16)
            Text("Start task")
          }
        }
        .buttonStyle(SlateButtonStyle(wide: true))
      }
      if let comment {
        // As GitHub floats it, so a long thread needn't scroll to its end.
        SlateIconButton(icon: "message-square", label: String(localized: "New comment"), action: comment)
      }
    }
    .slateBar()
    .frame(maxWidth: .infinity, alignment: .trailing)
    .padding(.horizontal, 12).padding(.bottom, 28)
    .frame(maxHeight: .infinity, alignment: .bottom)
    .ignoresSafeArea(.container, edges: .bottom)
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
    let place = [summary?.repository, summary?.ref].compactMap(\.self).joined(separator: " ")
    VStack(spacing: 0) {
      SlateHeader(title: detail?.title ?? summary?.title ?? "", subtitle: place.isEmpty ? nil : place) { SlateBackButton() } trailing: {
        Color.clear.frame(width: 44, height: 44)
      }
      ScrollView {
        VStack(alignment: .leading, spacing: 16) {
          if let detail {
            content(detail, summary: summary, mac: mac)
          } else if let message = state.message, !state.isWaiting {
            SlateEmpty(icon: "cloud-off", title: message) {}.padding(.top, 64)
          } else {
            PageSkeleton()
          }
        }
        .padding(.horizontal, 16).padding(.top, 16).padding(.bottom, 130)
      }
    }
    .background(Slate.background)
    .toolbar(.hidden, for: .navigationBar)
    .overlay(alignment: .bottom) {
      if let detail, detail.startAvailability == .available {
        IssueBar(start: { overlays.sheet { StartTaskSheet(start: .workItem(route), title: detail.title, repository: summary?.repository ?? "", mac: mac) } })
      }
    }
    .modifier(ReadPolling(addresses: store.isPreview ? [] : [ReadAddress(macID: route.macID, query: query)]))
  }

  private var query: ReadQuery {
    .workItem(workspaceID: route.workspaceID, workItemID: route.id)
  }

  @ViewBuilder private func content(_ detail: ReadWorkItemDetail, summary: WorkItemSummary?, mac: MacBadge) -> some View {
    let closed = ["DONE", "DROPPED"].contains(detail.state)
    let repository = summary?.repository ?? ""
    Text(MarkdownView.slate(MarkdownView.title(detail.title), .h3)).slateText(.h3).foregroundStyle(Slate.foreground)
    FlowRow(spacing: 8, lineSpacing: 8) {
      StateBadge(issue: summary?.sourceIcon.name ?? "circle-dot", closed: closed)
      Text([summary?.sourceIcon.host, [summary?.repository, summary?.ref].compactMap(\.self).joined(separator: " ")].compactMap(\.self).joined(separator: " · "))
        .slateText(.muted).foregroundStyle(Slate.mutedForeground).frame(minHeight: 32)
    }
    // A local item made on the Mac has no author: no name and no face, rather than whoever on GitHub is called "Unknown".
    IssueAuthor(repository: repository, author: detail.author,
                time: detail.author == nil ? String(localized: "Updated \(Feed.ago(Date(milliseconds: detail.updatedAt)))") : Feed.shortAge(Date(milliseconds: detail.updatedAt)),
                mac: mac)
    // As on the Mac: the issue or ticket's own words, or a local item's context; context added to a sourced item follows them.
    let body = detail.sourceBody.trimmingCharacters(in: .whitespacesAndNewlines)
    let context = detail.acceptanceCriteria.trimmingCharacters(in: .whitespacesAndNewlines)
    IssueText(heading: "Description", text: body.isEmpty ? context : body, repository: repository, folds: true)
    if !body.isEmpty, !context.isEmpty, context != body {
      IssueText(heading: "Local context and acceptance criteria", text: context, repository: repository)
    }
    if !detail.labels.isEmpty {
      SlateCard { LabelsRow(labels: detail.labels) }
    }
    // A Mac that sends what the item links also takes Link, Unlink and the close rule; the task list below is an older Mac's.
    if let links = detail.links {
      LinkedWorkPanel(route: route, detail: detail, links: links, mac: mac)
      switch detail.source {
      case .issue, .jira:
        ClosePanel(route: route, detail: detail, source: detail.closing?.source ?? summary?.ref ?? detail.sourceLabel, jira: summary?.source == .jira)
      default:
        EmptyView()
      }
    } else if !detail.taskLinks.isEmpty {
      IssueTasks(tasks: detail.taskLinks.map { ($0.taskID, $0.title, "\(mac.name) · \($0.state.capitalized)") }) { id in
        if let task = store.tasks.first(where: { $0.macID == route.macID && $0.id == id }) {
          shell.open(task: task)
        }
      }
    }
    CaptionLine(icon: "monitor", text: String(localized: "Comment on the Mac"))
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
  let route: HostIssueRoute
  @State private var detail: HostingIssueDetail?
  @State private var failure: String?

  var body: some View {
    let mac = Feed(store: store, sync: sync).mac(route.macID)
    let tracked = store.trackedItem(macID: route.macID, workspaceID: route.workspaceID, number: route.number)
    VStack(spacing: 0) {
      SlateHeader(title: "\(route.repository) #\(route.number)") { SlateBackButton() } trailing: {
        HStack(spacing: 0) {
          if let detail {
            SlateIconButton(icon: "info", label: String(localized: "Details")) { details(detail) }
            SlateIconButton(icon: "ellipsis", label: String(localized: "More actions")) { more(detail) }
          }
        }
      }
      ScrollView {
        VStack(alignment: .leading, spacing: 16) {
          if let detail {
            content(detail, mac: mac, tracked: tracked)
          } else if let failure {
            SlateEmpty(icon: "cloud-off", title: failure) {
              Button("Retry") { Task { await load() } }.buttonStyle(SlateButtonStyle(kind: .outline))
            }
            .padding(.top, 64)
          } else {
            PageSkeleton()
          }
        }
        .padding(.horizontal, 16).padding(.top, 16).padding(.bottom, 130)
      }
      .refreshable { await load() }
    }
    .background(Slate.background)
    .toolbar(.hidden, for: .navigationBar)
    .overlay(alignment: .bottom) {
      if let detail {
        // Only its Mac starts a task; a repository no Mac lists is this iPhone's own.
        IssueBar(start: PhoneRepository(workspaceID: route.workspaceID) == nil && startable(tracked) ? { start(detail, tracked: tracked, mac: mac) } : nil,
                 comment: { openComment(detail) })
      }
    }
    .task { await load() }
    // A tracked issue starts from its work item, which the Mac reads fresh.
    .modifier(ReadPolling(addresses: tracked.map { [ReadAddress(macID: route.macID, query: workItemQuery($0))] } ?? []))
  }

  private func load() async {
    do {
      detail = try await sync.issue(route.number, workspaceID: route.workspaceID, macID: route.macID, store: store)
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
    Text(MarkdownView.slate(MarkdownView.title(issue.title), .h3)).slateText(.h3).foregroundStyle(Slate.foreground)
    StateBadge(issue: "circle-dot", closed: issue.closed)
    IssueAuthor(repository: route.repository, author: issue.author, time: Feed.shortAge(issue.updatedAt), mac: mac)
    if let tracked {
      let tasks = store.tasks.filter { $0.macID == route.macID && tracked.taskIDs.contains($0.id) }
      if !tasks.isEmpty {
        IssueTasks(tasks: tasks.map { ($0.id, $0.title, nil) }) { id in
          if let task = tasks.first(where: { $0.id == id }) {
            shell.open(task: task)
          }
        }
      }
    }
    IssueText(heading: "Description", text: detail.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "" : detail.body,
              repository: route.repository, folds: true)
    if !issue.labels.isEmpty {
      SlateCard { LabelsRow(labels: issue.labels) }
    }
    if !detail.comments.isEmpty {
      Text("Comments").slateText(.h4).foregroundStyle(Slate.foreground).accessibilityAddTraits(.isHeader).padding(.top, 8)
      ForEach(detail.comments.indices, id: \.self) { index in
        let comment = detail.comments[index]
        SlateCard {
          HStack(spacing: 8) {
            Avatar(repository: route.repository, login: comment.author, size: 32)
            (Text(comment.author).font(SlateText.ui.font).foregroundColor(Slate.foreground) + Text(verbatim: comment.at.map { " · \(Feed.age($0))" } ?? ""))
              .slateText(.muted).foregroundStyle(Slate.mutedForeground).lineLimit(1)
              .frame(maxWidth: .infinity, alignment: .leading)
          }
          .padding(.horizontal, 16).padding(.vertical, 8)
          .slateCardHeader()
          Prose(text: comment.body, repository: route.repository).padding(16)
        }
      }
    }
    AddCommentRow(repository: route.repository, login: login) { openComment(detail) }
  }

  /// This iPhone's sign-in that reads the repository.
  private var login: String? {
    sync.account(workspaceID: route.workspaceID, macID: route.macID)?.login
  }

  private var gitLab: Bool {
    sync.repository(route.workspaceID, macID: route.macID)?.provider == "GITLAB"
  }

  /// Close for a reason or Reopen, as GitHub's issue menu has them, then Share, Open in browser and Copy link.
  private func more(_ detail: HostingIssueDetail) {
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
    actions.append(.init(title: String(localized: "Open in browser"), icon: "external-link", disabled: link == nil) {
      if let link {
        shell.openOutside(link)
      }
    })
    actions.append(.init(title: String(localized: "Copy link"), icon: "link", disabled: link == nil) {
      UIPasteboard.general.url = link
      overlays.show(toast: String(localized: "Link copied"))
    })
    overlays.alert("\(route.repository) #\(route.number)", actions: actions)
  }

  /// Sends the close or reopen once, then reads the issue again.
  private func setState(_ close: HostingIssueClose?) {
    Task {
      switch await sync.setIssue(route.number, close: close, workspaceID: route.workspaceID, macID: route.macID, store: store) {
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
        // A repository no Mac lists is this iPhone's own, and so are its pull requests.
        if PhoneRepository(workspaceID: route.workspaceID) != nil,
           let pull = sync.pullRequest(macID: route.macID, workspaceID: route.workspaceID, number: item.number, title: item.title, store: store)
        {
          overlays.dismiss()
          shell.open(pullRequest: pull)
          return
        }
        Feed(store: store, sync: sync).open(pullRequest: item.number, title: item.title, workspaceID: route.workspaceID, on: route.macID, shell: shell,
                                            overlays: overlays)
      }
    }
  }

  /// The Comment sheet for this issue, offering its author and commenters to mention.
  private func openComment(_ detail: HostingIssueDetail) {
    var seen = Set<String>()
    let people = ([detail.issue.author] + detail.comments.map(\.author))
      .filter { $0.caseInsensitiveCompare(login ?? "") != .orderedSame && seen.insert($0.lowercased()).inserted }
    overlays.sheet {
      CommentSheet(repository: route.repository, reference: "\(route.repository) #\(route.number)",
                   signedIn: String(localized: "\(login ?? String(localized: "you")) on \(gitLab ? "GitLab" : "GitHub")"), people: people)
      { body in
        if store.isPreview {
          overlays.dismiss()
          overlays.show(toast: String(localized: "Sample data · nothing was sent"))
          return false
        }
        if let failure = await sync.comment(body, number: route.number, pullRequest: false, workspaceID: route.workspaceID, macID: route.macID, store: store) {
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
      SheetTitle(text: String(localized: "Start task"))
      Text("\(repository) · \(title)").slateText(.muted).foregroundStyle(Slate.mutedForeground).padding(.top, -4)
      HStack {
        MacChip(mac: mac, selected: true) {}
        Spacer()
      }
      PromptField(text: $prompt, target: "start", send: send)
      Button(action: send) {
        Label { Text("Start on \(mac.name)") } icon: { DesignIcon("play", size: 16) }
      }
      .buttonStyle(SlateButtonStyle(wide: true))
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

/// A Mac to send to, as a toggled button: its glyph and name, filled when chosen, with a dot when it's away.
struct MacChip: View {
  let mac: MacBadge
  let selected: Bool
  let pick: () -> Void

  var body: some View {
    Button(action: pick) {
      HStack(spacing: 8) {
        if mac.isHost {
          CloudMark(size: 16)
        } else {
          DesignIcon(mac.icon, size: 16)
        }
        Text(mac.name)
        if !mac.online {
          Circle().fill(mac.needsUpdate ? Slate.warningText : Slate.mutedForeground).frame(width: 8, height: 8)
        }
      }
    }
    .buttonStyle(SlateButtonStyle(kind: selected ? .secondary : .outline))
    .accessibilityAddTraits(selected ? .isSelected : [])
  }
}
