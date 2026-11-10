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
  @State private var state: PullRequestState?
  @State private var refreshing = false
  @State private var isVisible = false
  @FocusState private var searching: Bool

  init(workspaceID: String = "", section: PRSection = .recent) {
    _workspaceID = State(initialValue: workspaceID)
    _section = State(initialValue: section)
  }

  private var requests: [PullRequestSummary] {
    let pageRows = !store.isPreview && section != .recent ? Self.pageRows(read: pageRead, query: listQuery, macID: store.selectedMacID) : nil
    return store.filteredPullRequests(section: section, circle: circle, search: search, from: pageRows).filter {
      (workspaceID.isEmpty || $0.workspaceID == workspaceID) && (repository.isEmpty || $0.repository == repository) && (state == nil || $0.state == state)
    }
  }

  var body: some View {
    ScrollView {
      if store.macs.isEmpty {
        UnpairedView().padding(.top, 28)
      } else {
        VStack(alignment: .leading, spacing: 14) {
          searchField
          sections
          filters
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
              Text("PRs you open on this iPhone. Your history stays here.")
                .font(.footnote).foregroundStyle(.secondary)
              if !textSize.isAccessibilitySize {
                Spacer(minLength: 8)
              }
              NavigationLink("Manage") { RecentHistoryView() }
                .font(.footnote)
                .frame(minWidth: 44, minHeight: 44, alignment: .topTrailing)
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
                Text(dayTitle(day)).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                  .padding(.horizontal, 4)
                requestGroup(requests.filter { request in
                  store.recentVisitDate(for: request).map { Calendar.current.isDate($0, inSameDayAs: day) } == true
                })
              }
            }
          } else {
            requestGroup(requests)
          }
        }
        .padding(16)
      }
    }
    .background(CompanionStyle.background)
    .navigationTitle("Pull requests")
    .toolbarTitleDisplayMode(.inline)
    .scrollDismissesKeyboard(.interactively)
    .toolbar { MacScopeToolbar() }
    .onAppear { isVisible = true }
    .onDisappear { isVisible = false }
    .onChange(of: store.selectedMacID) { _, _ in
      circle = .none
      repository = ""
      workspaceID = ""
      page = 1
    }
    .onChange(of: workspaceID) { _, id in
      page = 1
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
      Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
        .accessibilityHidden(true)
      TextField("Title, repository, or #", text: $search)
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
    .font(.subheadline)
    .padding(.leading, 12)
    .padding(.trailing, search.isEmpty ? 12 : 0)
    .frame(minHeight: 44)
    .background(Color(uiColor: .tertiarySystemFill), in: RoundedRectangle(cornerRadius: 12))
  }

  private func requestGroup(_ values: [PullRequestSummary]) -> some View {
    VStack(spacing: 0) {
      ForEach(values, id: \.scopedID) { request in
        requestLink(request)
        if request.scopedID != values.last?.scopedID {
          Divider().padding(.leading, 44)
        }
      }
    }
    .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
    .overlay {
      RoundedRectangle(cornerRadius: 16).strokeBorder(Color(uiColor: .separator).opacity(0.3))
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
      HStack(spacing: 8) {
        sectionButton("Recent", symbol: "clock.arrow.circlepath", value: .recent)
        sectionButton("Review requested", symbol: "person.crop.circle.badge.checkmark", value: .reviewRequested)
        sectionButton("Yours", symbol: "person", value: .yours)
        sectionButton("Watched", symbol: "eye", value: .watched)
      }
    }
  }

  private func sectionButton(_ title: LocalizedStringKey, symbol: String, value: PRSection) -> some View {
    Button { section = value } label: {
      Label(title, systemImage: symbol)
        .font(.subheadline.weight(.semibold))
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(section == value ? Color(uiColor: .label) : CompanionStyle.surface, in: Capsule())
        .foregroundStyle(section == value ? Color(uiColor: .systemBackground) : .primary)
        .frame(minHeight: 44)
    }
    .buttonStyle(.plain)
    .accessibilityAddTraits(section == value ? .isSelected : [])
  }

  private var filters: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 8) {
        Menu {
          Picker("Circle", selection: $circle) {
            Text("Everyone").tag(CircleFilter.none)
            Text("All circles").tag(CircleFilter.all)
            ForEach(store.circles.filter { store.selectedMacID == nil || $0.macID == store.selectedMacID }, id: \.scopedID) { item in
              Text("\(item.name) · \(store.macName(item.macID))").tag(CircleFilter.circle(item.scopedID))
            }
          }
        } label: { filterLabel(circleTitle, symbol: "person.2") }
        Menu {
          Picker("Repository", selection: $repository) {
            Text("All repositories").tag("")
            ForEach(Array(Set(store.pullRequests.filter {
              store.selectedMacID == nil || $0.macID == store.selectedMacID
            }.map(\.repository))).sorted(), id: \.self) { Text($0).tag($0) }
          }
        } label: { filterLabel(repository.isEmpty ? "Repository" : repository, symbol: "shippingbox") }
        Menu {
          Picker("State", selection: $state) {
            Text("All states").tag(nil as PullRequestState?)
            Text("Open").tag(Optional(PullRequestState.open))
            Text("Merged").tag(Optional(PullRequestState.merged))
            Text("Closed").tag(Optional(PullRequestState.closed))
          }
        } label: { filterLabel(state?.title ?? "State", symbol: "line.3.horizontal.decrease") }
      }
      .buttonStyle(.plain)
    }
  }

  private func filterLabel(_ title: String, symbol: String) -> some View {
    HStack(spacing: 6) {
      Label(title, systemImage: symbol)
      Image(systemName: "chevron.down").font(.caption2.weight(.semibold)).accessibilityHidden(true)
    }
    .font(.caption.weight(.medium))
    .foregroundStyle(.primary)
    .padding(.horizontal, 11)
    .padding(.vertical, 8)
    .background(CompanionStyle.surface, in: Capsule())
    .overlay { Capsule().strokeBorder(Color(uiColor: .separator).opacity(0.45)) }
    .frame(minHeight: 44)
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

  var body: some View {
    HStack(alignment: .top, spacing: 10) {
      Image(systemName: request.state.symbol)
        .font(.subheadline)
        .foregroundStyle(request.state.color)
        .frame(width: 18)
        .padding(.top, 2)
        .accessibilityHidden(true)
      VStack(alignment: .leading, spacing: 5) {
        Text(request.title).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
          .fixedSize(horizontal: false, vertical: true)
        Text("\(request.repository) #\(request.number) · \(request.isMine ? "you" : request.author) · \(request.updatedAt.formatted(.relative(presentation: .numeric)))")
          .font(.caption).foregroundStyle(.secondary)
          .fixedSize(horizontal: false, vertical: true)
        ViewThatFits(in: .horizontal) {
          HStack(spacing: 5) {
            Text(request.state.title).foregroundStyle(request.state.color)
            Text("· \(request.checksSummary)").foregroundStyle(.secondary)
          }
          VStack(alignment: .leading, spacing: 3) {
            Text(request.state.title).foregroundStyle(request.state.color)
            Text(request.checksSummary).foregroundStyle(.secondary)
          }
        }
        .font(.caption)
        if request.reviewRequested {
          Text("Review requested").font(.caption).foregroundStyle(.secondary)
        }
        Label("\(store.macName(request.macID)) · \(accountLabel)", systemImage: "desktopcomputer")
          .font(.caption).foregroundStyle(.secondary)
          .fixedSize(horizontal: false, vertical: true)
        if let viewedAt {
          Text("Viewed \(viewedAt.formatted(date: .omitted, time: .shortened))")
            .font(.caption).foregroundStyle(.secondary)
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      Image(systemName: "chevron.right")
        .font(.caption.weight(.semibold))
        .foregroundStyle(.tertiary)
        .padding(.top, 3)
        .accessibilityHidden(true)
    }
    .padding(.horizontal, 14)
    .padding(.vertical, 13)
    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
    .contentShape(Rectangle())
    .accessibilityElement(children: .combine)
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
    ScrollView {
      VStack(alignment: .leading, spacing: 16) {
        VStack(alignment: .leading, spacing: 8) {
          StatusLabel(title: request.state.title, symbol: request.state.symbol, color: request.state.color)
          Text(request.title).font(.title2.weight(.semibold))
          Text(request.author).font(.subheadline).foregroundStyle(.secondary)
          Label("Via \(store.macName(request.macID)) · \(request.repository)", systemImage: "desktopcomputer")
            .font(.caption).foregroundStyle(.secondary)
        }
        PullRequestDetailTabs(selection: $tab)
        previewSection
      }
      .padding(16)
    }
    .background(CompanionStyle.background)
    .navigationTitle("#\(request.number)")
    .navigationBarTitleDisplayMode(.inline)
    .toolbar {
      ToolbarItem(placement: .principal) {
        VStack(spacing: 2) {
          Text("#\(request.number)").font(.headline)
          Text(request.repository).font(.caption).foregroundStyle(.secondary).lineLimit(1)
        }
        .accessibilityElement(children: .combine)
      }
    }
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
      Surface {
        LabeledContent { Text(request.checksSummary).foregroundStyle(.secondary) } label: {
          Label("Checks", systemImage: "checkmark.circle")
        }
        Divider()
        LabeledContent { Text(String(request.headSHA.prefix(8))).font(.subheadline.monospaced()).foregroundStyle(.secondary) } label: {
          Label("Version", systemImage: "point.topleft.down.curvedto.point.bottomright.up")
        }
      }
      .font(.subheadline)
      Surface {
        Text("Description").font(.caption.weight(.semibold)).textCase(.uppercase).foregroundStyle(.secondary)
        Text(request.summary).textSelection(.enabled)
      }
      Surface {
        Label("Private review", systemImage: "sparkles").font(.subheadline.weight(.semibold))
        Text("A private review does not publish an approval or comment.")
          .font(.footnote).foregroundStyle(.secondary)
        NavigationLink {
          unavailableSection("Review findings", symbol: "text.magnifyingglass")
            .navigationTitle("Review findings").navigationBarTitleDisplayMode(.inline)
        } label: {
          HStack {
            Text("Review findings")
            Spacer()
            Image(systemName: "chevron.right").font(.caption)
          }
          .frame(minHeight: 44)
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
    HStack(spacing: 10) {
      actionLayout {
        Button { action = .review } label: {
          Label("Review", systemImage: "sparkles").frame(maxWidth: .infinity, minHeight: 44)
        }
        .buttonStyle(.bordered)
        .accessibilityLabel("Start private review")
        if request.state == .open, !request.isMine {
          Button { action = .approve } label: {
            Text("Approve").frame(maxWidth: .infinity, minHeight: 44)
          }
          .buttonStyle(.borderedProminent)
          .accessibilityLabel("Approve pull request")
        }
      }
      if request.state == .open {
        Menu {
          Button("Merge pull request", systemImage: "arrow.triangle.merge") { action = .merge }
          Button("Close pull request", systemImage: "xmark.circle", role: .destructive) { action = .close }
        } label: {
          Image(systemName: "ellipsis").frame(minWidth: 44, minHeight: 44)
        }
        .accessibilityLabel("More pull request actions")
      }
    }
    .font(.subheadline.weight(.semibold))
    .padding(.horizontal, 16).padding(.vertical, 10)
    .background(.bar)
    .overlay(alignment: .top) { Divider() }
  }

  private var actionLayout: AnyLayout {
    textSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 10))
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

  var color: Color {
    switch self {
    case .open: .green
    case .merged: .purple
    case .closed: .red
    case .unknown: .secondary
    }
  }
}
