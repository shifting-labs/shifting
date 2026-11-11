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

struct PullRequestsView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.scenePhase) private var phase
  @Environment(\.dynamicTypeSize) private var textSize
  @State private var workspaceID = ""
  @State private var page = 1
  @State private var section = PRSection.recent
  @State private var circle = CircleFilter.none
  @State private var search = ""
  @State private var repository = ""
  @State private var includingHiddenRepositoryScopedID: String?
  @State private var state: PullRequestState?
  @State private var refreshing = false
  @State private var isVisible = false
  @FocusState private var searching: Bool
  let showsBackButton: Bool

  init(workspaceID: String = "", section: PRSection = .recent, repository: String = "", circle: CircleFilter = .none, includingHiddenRepositoryScopedID: String? = nil, showsBackButton: Bool = false) {
    _workspaceID = State(initialValue: workspaceID)
    _section = State(initialValue: section)
    _repository = State(initialValue: repository)
    _circle = State(initialValue: circle)
    _includingHiddenRepositoryScopedID = State(initialValue: includingHiddenRepositoryScopedID)
    self.showsBackButton = showsBackButton
  }

  private var requests: [PullRequestSummary] {
    let pageRows = !store.isPreview && section != .recent ? Self.pageRows(read: pageRead, query: listQuery, macID: store.selectedMacID) : nil
    return store.filteredPullRequests(section: section, circle: circle, search: search, includingHiddenRepositoryScopedID: includingHiddenRepositoryScopedID, from: pageRows).filter {
      (workspaceID.isEmpty || $0.workspaceID == workspaceID) && (repository.isEmpty || $0.repository == repository) && (state == nil || $0.state == state)
    }
  }

  var body: some View {
    VStack(spacing: 0) {
      if showsBackButton {
        CompanionDetailHeader(title: "Pull requests") { MacScopePicker(compact: true) }
      } else {
        CompanionRootHeader(title: "Pull requests") { MacScopePicker(compact: true) }
      }
      ScrollView {
        if store.macs.isEmpty {
          UnpairedView().padding(.top, 28)
        } else {
          VStack(alignment: .leading, spacing: 12) {
            VStack(spacing: 0) {
              searchField
              sections.padding(.top, 10)
              filters.padding(.top, 8)
            }
            if !store.isPreview {
              Picker("Load repository", selection: $workspaceID) {
                Text("Choose a repository").tag("")
                ForEach(store.repositories.filter { $0.macID == store.selectedMacID }, id: \.scopedID) { Text($0.name).tag($0.id) }
              }
              if let macID = store.selectedMacID {
                ReadStatusView(state: sync.reads.state(.catalog, macID: macID))
                if !workspaceID.isEmpty, section != .recent {
                  ReadStatusView(state: pageRead)
                  Button(pageRead.message == nil ? "Refresh this page" : "Retry this page", systemImage: "arrow.clockwise") {
                    Task { await refreshPage() }
                  }
                  .disabled(refreshing || pageRead.isWaiting || !sync.accountVerified || phase != .active)
                  .accessibilityIdentifier("refreshPullRequestPage")
                  HStack {
                    Button("Previous") { page -= 1 }.disabled(page <= 1)
                    Spacer()
                    Text("Page \(page)").font(.caption)
                    Spacer()
                    Button("Next") { page += 1 }.disabled(!hasNext)
                  }
                }
              } else {
                Text("Choose a Mac and repository to load its pull requests.").font(.footnote).foregroundStyle(.secondary)
                ForEach(store.macs) { mac in
                  if case let .catalog(catalog) = sync.reads.state(.catalog, macID: mac.id).data, catalog.truncated {
                    VStack(alignment: .leading, spacing: 4) {
                      Text(mac.name).font(.caption.weight(.semibold))
                      ReadStatusView(state: sync.reads.state(.catalog, macID: mac.id))
                    }
                  }
                }
              }
            }
            if section == .recent {
              let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(alignment: .top))
              layout {
                HStack(spacing: 8) {
                  DesignIcon("smartphone", size: 14)
                  Text("On this iPhone · kept \(store.recentDays) days. Browsing on your Macs isn’t included.")
                }
                .designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
                if !textSize.isAccessibilitySize {
                  Spacer(minLength: 8)
                }
                NavigationLink("Manage") { RecentHistoryView() }
                  .designFont(13, relativeTo: .footnote)
                  .foregroundStyle(CompanionStyle.accent)
                  .frame(minWidth: 44, minHeight: 32, alignment: .topTrailing)
              }
            }
            if requests.isEmpty {
              ContentUnavailableView(section == .recent ? "No recent pull requests" : "No matching pull requests",
                                     systemImage: "arrow.triangle.pull",
                                     description: Text(section == .recent ? "Open a PR from another list to find it here later." : "Try another filter or Mac."))
            }
            if section == .recent {
              ForEach(recentDays, id: \.self) { day in
                VStack(alignment: .leading, spacing: 8) {
                  Text(dayTitle(day)).textCase(.uppercase)
                    .designFont(13, weight: .semibold, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
                    .padding(.horizontal, 4).padding(.top, 12).padding(.bottom, 2)
                  requestGroup(requests.filter { request in
                    store.recentVisitDate(for: request).map { Calendar.current.isDate($0, inSameDayAs: day) } == true
                  })
                }
              }
            } else {
              requestGroup(requests)
            }
          }
          .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 16)
        }
      }
      .scrollDismissesKeyboard(.interactively)
    }
    .background(CompanionStyle.background)
    .foregroundStyle(CompanionStyle.primaryText)
    .toolbar(.hidden, for: .navigationBar)
    .onAppear { isVisible = true }
    .onDisappear { isVisible = false }
    .onChange(of: store.selectedMacID) { _, _ in
      circle = .none
      repository = ""
      workspaceID = ""
      includingHiddenRepositoryScopedID = nil
      page = 1
    }
    .onChange(of: workspaceID) { _, id in
      page = 1
      includingHiddenRepositoryScopedID = nil
      repository = store.repositories.first { $0.id == id && $0.macID == store.selectedMacID }?.name ?? ""
    }
    .refreshable { await refreshPage() }
    .modifier(ReadPolling(addresses: readAddresses))
  }

  private var listQuery: ReadQuery {
    .pullRequests(workspaceID: workspaceID, page: page, pageSize: 30)
  }

  private var hasNext: Bool {
    guard case let .pullRequests(value) = pageRead.data else { return false }
    return value.hasNext
  }

  private var pageRead: ReadViewState {
    guard let macID = store.selectedMacID else { return ReadViewState() }
    return sync.reads.state(listQuery, macID: macID)
  }

  private func refreshPage() async {
    guard isVisible, phase == .active, sync.accountVerified, !store.isPreview, section != .recent, !workspaceID.isEmpty, let macID = store.selectedMacID,
          !refreshing, !pageRead.isWaiting else { return }
    let query = listQuery
    refreshing = true
    defer { refreshing = false }
    await sync.release(query, macID: macID)
    guard !Task.isCancelled, isVisible, phase == .active, store.selectedMacID == macID, listQuery == query, section != .recent else { return }
    await sync.load(query, macID: macID, store: store)
  }

  static func pageRows(read: ReadViewState, query: ReadQuery, macID: UUID?) -> [PullRequestSummary] {
    guard let macID, !read.isUnavailable, case let .pullRequests(workspaceID, page, pageSize) = query,
          case let .pullRequests(value) = read.data, value.workspaceID == workspaceID, value.page == page, value.pageSize == pageSize else { return [] }
    return value.summaries(macID: macID)
  }

  private var readAddresses: [ReadAddress] {
    guard let macID = store.selectedMacID else { return [] }
    var values = [ReadAddress(macID: macID, query: .catalog)]
    if !workspaceID.isEmpty, section != .recent {
      values.append(ReadAddress(macID: macID, query: listQuery))
    }
    return values
  }

  private var recentDays: [Date] {
    Array(Set(requests.compactMap { store.recentVisitDate(for: $0) }.map { Calendar.current.startOfDay(for: $0) }))
      .sorted(by: >)
  }

  private func dayTitle(_ day: Date) -> String {
    if Calendar.current.isDateInToday(day) {
      return String(localized: "Today")
    }
    if Calendar.current.isDateInYesterday(day) {
      return String(localized: "Yesterday")
    }
    return day.formatted(date: .abbreviated, time: .omitted)
  }

  private var searchField: some View {
    HStack(spacing: 8) {
      DesignIcon("search", size: 17).foregroundStyle(CompanionStyle.secondaryText)
        .accessibilityHidden(true)
      TextField("Search title, repository or #", text: $search,
                prompt: Text("Search title, repository or #").foregroundStyle(CompanionStyle.secondaryText))
        .textInputAutocapitalization(.never)
        .autocorrectionDisabled()
        .submitLabel(.search)
        .focused($searching)
        .onSubmit { searching = false }
        .accessibilityLabel("Search pull requests")
        .accessibilityIdentifier("pullRequestSearch")
      if !search.isEmpty {
        Button {
          search = ""
        } label: {
          Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
            .frame(minWidth: 44, minHeight: 44)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Clear search")
      }
    }
    .designFont(16, relativeTo: .subheadline)
    .padding(.leading, 12)
    .padding(.trailing, search.isEmpty ? 12 : 0)
    .frame(minHeight: 40)
    .background(CompanionStyle.field, in: RoundedRectangle(cornerRadius: 12))
  }

  private func requestGroup(_ values: [PullRequestSummary]) -> some View {
    VStack(spacing: 0) {
      ForEach(values, id: \.scopedID) { request in
        requestLink(request)
        if request.scopedID != values.last?.scopedID {
          CompanionStyle.separator.frame(height: 1)
        }
      }
    }
    .padding(1)
    .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
    .overlay {
      RoundedRectangle(cornerRadius: 16).strokeBorder(CompanionStyle.border, lineWidth: 1)
    }
  }

  private func requestLink(_ request: PullRequestSummary) -> some View {
    NavigationLink {
      PullRequestDetailView(request: request)
        .onAppear { store.rememberOpenedPullRequest(request) }
    } label: {
      PullRequestRow(request: request, viewedAt: section == .recent ? store.recentVisitDate(for: request) : nil)
    }
    .buttonStyle(.plain)
  }

  private var sections: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 6) {
        sectionButton("Recent", symbol: "history", value: .recent)
        sectionButton("Review requested", symbol: "user-check", value: .reviewRequested)
        sectionButton("Yours", symbol: "user", value: .yours)
        sectionButton("Watched", symbol: "eye", value: .watched)
      }
    }
  }

  private func sectionButton(_ title: LocalizedStringKey, symbol: String, value: PRSection) -> some View {
    let count = store.filteredPullRequests(section: value, circle: circle, includingHiddenRepositoryScopedID: includingHiddenRepositoryScopedID).count
    return Button { section = value } label: {
      HStack(spacing: 6) {
        DesignIcon(symbol, size: 16)
        Text(title)
        Text(String(count)).fontWeight(.regular)
      }
      .designFont(14, weight: .semibold, relativeTo: .subheadline)
      .padding(.leading, 10).padding(.trailing, 12)
      .frame(minHeight: 36)
      .background(section == value ? CompanionStyle.primaryText : CompanionStyle.surface, in: Capsule())
      .overlay { Capsule().strokeBorder(section == value ? .clear : CompanionStyle.border, lineWidth: 1) }
      .foregroundStyle(section == value ? CompanionStyle.background : CompanionStyle.primaryText)
      .padding(.vertical, 4).contentShape(Rectangle()).padding(.vertical, -4)
    }
    .buttonStyle(.plain)
    .accessibilityLabel(Text(title))
    .accessibilityValue(String(count))
    .accessibilityAddTraits(section == value ? .isSelected : [])
  }

  private var filters: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 6) {
        Menu {
          Picker("Circle", selection: $circle) {
            Text("Everyone").tag(CircleFilter.none)
            Text("All circles").tag(CircleFilter.all)
            ForEach(store.circles.filter { store.selectedMacID == nil || $0.macID == store.selectedMacID }, id: \.scopedID) { item in
              Text("\(item.name) · \(store.macName(item.macID))").tag(CircleFilter.circle(item.scopedID))
            }
          }
        } label: { filterLabel(circleTitle, symbol: "users") }
        Menu {
          Picker("Repository", selection: $repository) {
            Text("All repositories").tag("")
            ForEach(Array(Set(store.pullRequests.filter {
              store.selectedMacID == nil || $0.macID == store.selectedMacID
            }.map(\.repository))).sorted(), id: \.self) { Text($0).tag($0) }
          }
        } label: { filterLabel(repository.isEmpty ? "Repository" : repository, symbol: "folder-git-2") }
        Menu {
          Picker("State", selection: $state) {
            Text("All states").tag(nil as PullRequestState?)
            Text("Open").tag(Optional(PullRequestState.open))
            Text("Merged").tag(Optional(PullRequestState.merged))
            Text("Closed").tag(Optional(PullRequestState.closed))
          }
        } label: { filterLabel(state?.title ?? "State", symbol: "git-pull-request") }
      }
      .buttonStyle(.plain)
    }
  }

  private func filterLabel(_ title: String, symbol: String) -> some View {
    HStack(spacing: 5) {
      DesignIcon(symbol, size: 15)
      Text(title)
      DesignIcon("chevron-down", size: 12)
    }
    .designFont(13.5, weight: .medium, relativeTo: .footnote)
    .foregroundStyle(CompanionStyle.primaryText)
    .padding(.leading, 11).padding(.trailing, 10)
    .frame(minHeight: 34)
    .background(CompanionStyle.surface, in: Capsule())
    .overlay { Capsule().strokeBorder(CompanionStyle.border, lineWidth: 1) }
    .padding(.vertical, 5).contentShape(Rectangle()).padding(.vertical, -5)
  }

  private var circleTitle: String {
    switch circle {
    case .none: "Circle"
    case .all: "All circles"
    case let .circle(id): store.circles.first { $0.scopedID == id }?.name ?? "Circle"
    }
  }
}

struct PullRequestRow: View {
  @Environment(AppStore.self) private var store
  let request: PullRequestSummary
  var viewedAt: Date?

  private var accountLabel: String {
    store.repositories.first { $0.id == request.workspaceID && $0.macID == request.macID }?.accountLabel ?? request.serverHost
  }

  private var updatedAge: String {
    let formatter = DateComponentsFormatter()
    formatter.allowedUnits = [.day, .hour, .minute, .second]
    formatter.maximumUnitCount = 1
    formatter.unitsStyle = .short
    return formatter.string(from: max(0, Date.now.timeIntervalSince(request.updatedAt))) ?? "0 sec"
  }

  var body: some View {
    HStack(alignment: .top, spacing: 12) {
      DesignIcon(request.state.designIcon, size: 18)
        .foregroundStyle(request.state.color)
        .padding(.top, 3)
        .accessibilityHidden(true)
      VStack(alignment: .leading, spacing: 0) {
        Text(request.title).designFont(16, weight: .semibold, relativeTo: .subheadline)
          .foregroundStyle(CompanionStyle.primaryText).lineSpacing(2)
          .fixedSize(horizontal: false, vertical: true)
        Text("\(request.repository) #\(request.number) · \(request.isMine ? "you" : request.author) · \(updatedAge)")
          .designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
          .fixedSize(horizontal: false, vertical: true).padding(.top, 2)
        if let viewedAt {
          HStack(spacing: 5) {
            DesignIcon("history", size: 13)
            Text("Viewed · \(viewedAt.formatted(date: .omitted, time: .shortened))")
          }
          .designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText).padding(.top, 3)
        }
        ViewThatFits(in: .horizontal) {
          HStack(spacing: 10) { status; checks; reviewStatus }.fixedSize(horizontal: true, vertical: false)
          VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 10) { status; checks }
            reviewStatus
          }
        }
        .designFont(13, relativeTo: .footnote)
        .foregroundStyle(CompanionStyle.secondaryText).padding(.top, 6)
        HStack(alignment: .center, spacing: 5) {
          DesignIcon("monitor", size: 14).foregroundStyle(CompanionStyle.teal)
          Text("\(store.macName(request.macID)) · \(accountLabel)")
        }
        .designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
        .fixedSize(horizontal: false, vertical: true).padding(.top, 4)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      DesignIcon("chevron-right", size: 16)
        .foregroundStyle(CompanionStyle.secondaryText.opacity(0.65))
        .padding(.top, 1).accessibilityHidden(true)
    }
    .padding(.horizontal, 14).padding(.vertical, 12)
    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
    .contentShape(Rectangle())
    .accessibilityElement(children: .combine)
  }

  private var status: some View {
    Text(request.state.title).fontWeight(.semibold).foregroundStyle(request.state.color)
  }

  private var checks: some View {
    HStack(spacing: 4) {
      DesignIcon("circle-dot", size: 13)
      Text(request.checksSummary)
    }
  }

  @ViewBuilder private var reviewStatus: some View {
    if request.reviewRequested {
      Text("Needs review")
    }
  }
}

struct PullRequestDetailView: View {
  @Environment(AppStore.self) private var store
  @Environment(\.scenePhase) private var scenePhase
  @Environment(\.dynamicTypeSize) private var textSize
  let request: PullRequestSummary
  @State private var action: PRPreviewAction?
  @State private var tab = PullRequestDetailTab.overview

  var body: some View {
    if store.isPreview {
      previewBody
    } else {
      ConnectedPullRequestDetail(request: request)
    }
  }

  private var previewBody: some View {
    VStack(spacing: 0) {
      CompanionDetailHeader(title: "#\(request.number)", subtitle: request.repository) { previewMoreActions }
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          VStack(alignment: .leading, spacing: 0) {
            PullRequestStateBadge(state: request.state)
            Text(request.title).designFont(22, weight: .bold, relativeTo: .title2).lineSpacing(2).padding(.top, 8)
            Text(request.author).designFont(14, relativeTo: .subheadline)
              .foregroundStyle(CompanionStyle.secondaryText).padding(.top, 4)
            HStack(spacing: 6) {
              DesignIcon("monitor", size: 15)
              Text("Via \(store.macName(request.macID)) · \(request.repository)")
            }
            .designFont(13.5, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText).padding(.top, 8)
          }
          PullRequestDetailTabs(selection: $tab)
          previewSection
        }
        .padding(.horizontal, 16).padding(.top, 14).padding(.bottom, 16)
      }
    }
    .background(CompanionStyle.background)
    .foregroundStyle(CompanionStyle.primaryText)
    .toolbar(.hidden, for: .navigationBar)
    .toolbar(.hidden, for: .tabBar)
    .safeAreaInset(edge: .bottom, spacing: 0) { previewActions }
    .task(id: scenePhase) {
      guard scenePhase == .active else { return }
      do {
        try await Task.sleep(for: .seconds(20))
        store.visit(request)
      } catch is CancellationError {
        // A fleeting navigation does not count as a read.
      } catch {}
    }
    .sheet(item: $action) { action in
      PreviewActionSheet(title: action.title, macName: store.macName(request.macID),
                         detail: "\(request.repository) #\(request.number)\n\(request.title)\nViewed version: \(request.headSHA)")
    }
  }

  @ViewBuilder
  private var previewSection: some View {
    switch tab {
    case .overview:
      VStack(spacing: 0) {
        PullRequestFactRow(title: "Checks", icon: "circle-dot", value: request.checksSummary)
        CompanionStyle.separator.frame(height: 1)
        PullRequestFactRow(title: "Version", icon: "git-commit-horizontal", value: String(request.headSHA.prefix(8)))
      }
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(CompanionStyle.border, lineWidth: 1) }
      PullRequestCard {
        Text("Description").designFont(13, weight: .semibold, relativeTo: .footnote).textCase(.uppercase).foregroundStyle(CompanionStyle.secondaryText)
        Text(request.summary).designFont(15, relativeTo: .subheadline).lineSpacing(3).textSelection(.enabled)
      }
      PullRequestCard {
        HStack(spacing: 7) { DesignIcon("search-check", size: 17); Text("Private review") }
          .designFont(15, weight: .semibold, relativeTo: .subheadline)
        Text("A private review does not publish an approval or comment.")
          .designFont(14, relativeTo: .subheadline).foregroundStyle(CompanionStyle.secondaryText)
        NavigationLink {
          unavailableSection("Review findings", symbol: "text.magnifyingglass")
            .navigationTitle("Review findings").navigationBarTitleDisplayMode(.inline)
            .toolbar(.visible, for: .navigationBar)
        } label: {
          HStack {
            Text("Review findings")
            Spacer()
            DesignIcon("chevron-right", size: 16)
          }.frame(minHeight: 44)
        }
      }
      Text("Actions must apply to the version you reviewed.").font(.footnote).foregroundStyle(.secondary)
    case .checks:
      Surface {
        Label(request.checksSummary, systemImage: "checkmark.shield").font(.subheadline)
        Text("This preview includes the checks summary. Connect a Mac to load individual checks.").font(.footnote).foregroundStyle(.secondary)
      }
    case .discussion:
      unavailableSection("Discussion", symbol: "bubble.left.and.bubble.right")
    case .files:
      unavailableSection("Changed files", symbol: "doc.on.doc")
    }
  }

  private func unavailableSection(_ title: LocalizedStringKey, symbol: String) -> some View {
    ContentUnavailableView(title, systemImage: symbol,
                           description: Text("Detail not loaded in this preview. Connected Macs provide requested PR detail without syncing task logs."))
  }

  private var previewActions: some View {
    actionLayout {
      Button { action = .review } label: {
        HStack(spacing: 7) { DesignIcon("search-check", size: 17); Text("Review") }.frame(maxWidth: .infinity)
      }
      .buttonStyle(PullRequestActionButtonStyle())
      .accessibilityLabel("Start private review")
      if request.state == .open, !request.isMine {
        Button { action = .approve } label: {
          HStack(spacing: 7) { DesignIcon("check", size: 18); Text("Approve") }.frame(maxWidth: .infinity)
        }
        .buttonStyle(PullRequestActionButtonStyle(prominent: true))
        .accessibilityLabel("Approve pull request")
      }
    }
    .padding(8)
    .background(CompanionStyle.surface.opacity(0.90), in: RoundedRectangle(cornerRadius: 32))
    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 32))
    .overlay { RoundedRectangle(cornerRadius: 32).strokeBorder(CompanionStyle.border, lineWidth: 0.5) }
    .shadow(color: .black.opacity(0.12), radius: 12, y: 6)
    .padding(.horizontal, 12).padding(.bottom, 4)
  }

  @ViewBuilder private var previewMoreActions: some View {
    if request.state == .open {
      Menu {
        Button("Merge pull request", systemImage: "arrow.triangle.merge") { action = .merge }
        Button("Close pull request", systemImage: "xmark.circle", role: .destructive) { action = .close }
      } label: {
        Image(systemName: "ellipsis").frame(width: 44, height: 44)
      }
      .buttonStyle(.plain)
      .accessibilityLabel("More pull request actions")
    }
  }

  private var actionLayout: AnyLayout {
    textSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
  }
}

private enum PRPreviewAction: String, Identifiable {
  case review, approve, merge, close
  var id: String {
    rawValue
  }

  var title: String {
    switch self {
    case .review: "Start private review"
    case .approve: "Approve pull request"
    case .merge: "Merge pull request"
    case .close: "Close pull request"
    }
  }
}

extension PullRequestState {
  var title: String {
    switch self {
    case .open: "Open"
    case .merged: "Merged"
    case .closed: "Closed"
    case .unknown: "Unknown"
    }
  }

  var symbol: String {
    switch self {
    case .open: "arrow.triangle.pull"
    case .merged: "arrow.triangle.merge"
    case .closed: "xmark.circle"
    case .unknown: "questionmark.circle"
    }
  }

  var designIcon: String {
    switch self {
    case .open: "git-pull-request"
    case .merged: "git-merge"
    case .closed: "git-pull-request-closed"
    case .unknown: "circle-help"
    }
  }

  var color: Color {
    switch self {
    case .open: CompanionStyle.successText
    case .merged: .purple
    case .closed: .red
    case .unknown: .secondary
    }
  }
}
