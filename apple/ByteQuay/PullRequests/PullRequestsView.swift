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
  @State private var workspaceID = ""
  @State private var page = 1
  @State private var section = PRSection.recent
  @State private var circle = CircleFilter.none
  @State private var search = ""
  @State private var repository = ""
  @State private var state: PullRequestState?
  @State private var refreshing = false
  @State private var isVisible = false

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
        VStack(alignment: .leading, spacing: 16) {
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
          sections
          filters
          if section == .recent {
            HStack(alignment: .top) {
              Text("PRs you open on this iPhone. Your history stays here.")
                .font(.footnote).foregroundStyle(.secondary)
              Spacer(minLength: 8)
              NavigationLink("Manage") { RecentHistoryView() }
                .font(.footnote)
            }
          }
          if requests.isEmpty {
            ContentUnavailableView(section == .recent ? "No recent pull requests" : "No matching pull requests",
                                   systemImage: "arrow.triangle.pull",
                                   description: Text(section == .recent ? "Open a PR from another list to find it here later." : "Try another filter or Mac."))
          }
          if section == .recent {
            ForEach(recentDays, id: \.self) { day in
              Text(dayTitle(day)).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
              ForEach(requests.filter { request in
                store.recentVisitDate(for: request).map { Calendar.current.isDate($0, inSameDayAs: day) } == true
              }, id: \.scopedID) { request in
                requestLink(request)
              }
            }
          } else {
            ForEach(requests, id: \.scopedID) { requestLink($0) }
          }
        }
        .padding(16)
      }
    }
    .background(CompanionStyle.background)
    .navigationTitle("Pull requests")
    .searchable(text: $search, prompt: "Title, repository, or #")
    .toolbar { ToolbarItem(placement: .topBarTrailing) { MacScopePicker() } }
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

  private func requestLink(_ request: PullRequestSummary) -> some View {
    NavigationLink {
      PullRequestDetailView(request: request)
        .onAppear { store.rememberOpenedPullRequest(request) }
    } label: {
      VStack(alignment: .leading, spacing: 5) {
        PullRequestRow(request: request)
        if section == .recent, let viewed = store.recentVisitDate(for: request) {
          Text("Viewed \(viewed.formatted(date: .omitted, time: .shortened))")
            .font(.caption).foregroundStyle(.secondary).padding(.horizontal, 8)
        }
      }
    }
    .buttonStyle(.plain)
  }

  private var sections: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 8) {
        sectionButton("Recent", value: .recent)
        sectionButton("Review requested", value: .reviewRequested)
        sectionButton("Yours", value: .yours)
        sectionButton("Watched", value: .watched)
      }
    }
  }

  private func sectionButton(_ title: LocalizedStringKey, value: PRSection) -> some View {
    Button { section = value } label: {
      Text(title)
        .font(.subheadline.weight(.semibold))
        .padding(.horizontal, 14)
        .frame(minHeight: 44)
        .background(section == value ? CompanionStyle.accent.opacity(0.12) : CompanionStyle.surface, in: Capsule())
        .foregroundStyle(section == value ? CompanionStyle.accent : .secondary)
    }
    .buttonStyle(.plain)
    .accessibilityAddTraits(section == value ? .isSelected : [])
  }

  private var filters: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 16) {
        Menu {
          Picker("Circle", selection: $circle) {
            Text("Everyone").tag(CircleFilter.none)
            Text("All circles").tag(CircleFilter.all)
            ForEach(store.circles.filter { store.selectedMacID == nil || $0.macID == store.selectedMacID }, id: \.scopedID) { item in
              Text("\(item.name) · \(store.macName(item.macID))").tag(CircleFilter.circle(item.scopedID))
            }
          }
        } label: { Label(circleTitle, systemImage: "person.2") }
        Menu {
          Picker("Repository", selection: $repository) {
            Text("All repositories").tag("")
            ForEach(Array(Set(store.pullRequests.filter {
              store.selectedMacID == nil || $0.macID == store.selectedMacID
            }.map(\.repository))).sorted(), id: \.self) { Text($0).tag($0) }
          }
        } label: { Label(repository.isEmpty ? "Repository" : repository, systemImage: "shippingbox") }
        Menu {
          Picker("State", selection: $state) {
            Text("All states").tag(nil as PullRequestState?)
            Text("Open").tag(Optional(PullRequestState.open))
            Text("Merged").tag(Optional(PullRequestState.merged))
            Text("Closed").tag(Optional(PullRequestState.closed))
          }
        } label: { Label(state?.title ?? "State", systemImage: "line.3.horizontal.decrease") }
      }
      .font(.subheadline)
      .frame(minHeight: 44)
    }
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
  let request: PullRequestSummary

  var body: some View {
    Surface {
      HStack(alignment: .top, spacing: 10) {
        Image(systemName: request.state.symbol).foregroundStyle(request.state.color)
        Text(request.title).font(.headline).foregroundStyle(.primary)
      }
      Text("\(request.repository) #\(request.number) · \(request.isMine ? "you" : request.author)")
        .font(.caption).foregroundStyle(.secondary)
      ViewThatFits(in: .horizontal) {
        HStack {
          StatusLabel(title: request.state.title, symbol: request.state.symbol, color: request.state.color)
          Text(request.checksSummary).font(.caption).foregroundStyle(.secondary)
        }
        VStack(alignment: .leading, spacing: 8) {
          StatusLabel(title: request.state.title, symbol: request.state.symbol, color: request.state.color)
          Text(request.checksSummary).font(.caption).foregroundStyle(.secondary)
        }
      }
      OriginLabel(macID: request.macID)
    }
    .accessibilityElement(children: .combine)
  }
}

struct PullRequestDetailView: View {
  @Environment(AppStore.self) private var store
  @Environment(\.scenePhase) private var scenePhase
  let request: PullRequestSummary
  @State private var action: PRPreviewAction?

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
        StatusLabel(title: request.state.title, symbol: request.state.symbol, color: request.state.color)
        Text(request.title).font(.title2.weight(.semibold))
        Text("\(request.repository) #\(request.number) · \(request.author)")
          .font(.subheadline).foregroundStyle(.secondary)
        OriginLabel(macID: request.macID)
        Surface {
          Text("Overview").font(.headline)
          Text(request.summary).textSelection(.enabled)
        }
        Surface {
          Label(request.checksSummary, systemImage: "checkmark.shield").font(.subheadline)
          Divider()
          LabeledContent("Version", value: String(request.headSHA.prefix(8)))
            .font(.subheadline.monospaced())
          Text("Actions must apply to the version you reviewed.")
            .font(.footnote).foregroundStyle(.secondary)
        }
        Surface {
          detailButton("Discussion", symbol: "bubble.left.and.bubble.right")
          Divider()
          detailButton("Changed files", symbol: "doc.on.doc")
          Divider()
          detailButton("Review findings", symbol: "text.magnifyingglass")
        }
        Surface {
          Text("Review and decide").font(.headline)
          Button { action = .review } label: {
            Label("Start private review", systemImage: "sparkles").frame(minHeight: 44)
          }
          Text("A private review does not publish an approval or comment.")
            .font(.footnote).foregroundStyle(.secondary)
          if request.state == .open {
            if !request.isMine {
              Button { action = .approve } label: {
                Label("Approve pull request", systemImage: "checkmark.bubble").frame(minHeight: 44)
              }
            }
            Button { action = .merge } label: {
              Label("Merge pull request", systemImage: "arrow.triangle.merge").frame(minHeight: 44)
            }
            Button(role: .destructive) { action = .close } label: {
              Label("Close pull request", systemImage: "xmark.circle").frame(minHeight: 44)
            }
          }
        }
      }
      .padding(16)
    }
    .background(CompanionStyle.background)
    .navigationTitle("#\(request.number)")
    .navigationBarTitleDisplayMode(.inline)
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

  private func detailButton(_ title: LocalizedStringKey, symbol: String) -> some View {
    NavigationLink {
      ContentUnavailableView("Detail not loaded", systemImage: symbol,
                             description: Text("This preview includes the overview. Connected Macs will provide requested PR detail without syncing task logs."))
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    } label: {
      HStack {
        Label(title, systemImage: symbol)
        Spacer()
        Image(systemName: "chevron.right").font(.caption)
      }
      .frame(minHeight: 44)
    }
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
