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

struct ConnectedPullRequestDetail: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.scenePhase) private var phase
  @Environment(\.dynamicTypeSize) private var textSize
  let request: PullRequestSummary
  // Linked navigation owns overview polling; section queries still belong to this view.
  var polls = true
  var pollsSections = true
  @State private var destination: PullRequestDetailDestination?
  @State private var action: PullRequestAction?
  @State private var review = false
  @State private var confirmation: PullRequestActionContext?
  @State private var actionMessage: String?
  @State private var visible = false
  @State private var sending = false
  @State private var queued = false
  @State private var assistantAttachment: AssistantPRAttachment?
  @State private var showAssistant = false
  @State private var showRequests = false
  @State private var tab: PullRequestDetailTab

  init(request: PullRequestSummary, polls: Bool = true, pollsSections: Bool = true, tab: PullRequestDetailTab = .overview) {
    self.request = request
    self.polls = polls
    self.pollsSections = pollsSections
    _tab = State(initialValue: tab)
  }

  private var query: ReadQuery {
    .pullRequest(workspaceID: request.workspaceID, number: request.number)
  }

  private var state: ReadViewState {
    sync.reads.state(query, macID: request.macID)
  }

  private var detail: ReadPullRequestDetail? {
    if case let .pullRequest(value) = state.data, value.matches(request) {
      return value
    }
    return nil
  }

  private func actionContext(requiresWrite: Bool = false) -> PullRequestActionContext? {
    guard let grant = sync.activeGrant(request.macID) else { return nil }
    return try? PullRequestActionContext(read: state, request: request, grant: grant, requiresWrite: requiresWrite)
  }

  private var addresses: [ReadAddress] {
    guard visible else { return [] }
    return [ReadAddress(macID: request.macID, query: query), ReadAddress(macID: request.macID, query: .catalog)]
  }

  private var attachable: AssistantPRAttachment? {
    let catalog = sync.reads.state(.catalog, macID: request.macID)
    guard !state.isStale, !catalog.isStale, let detail, let grant = sync.activeGrant(request.macID),
          case let .catalog(value) = catalog.data, let workspace = value.workspaces.first(where: { $0.id == request.workspaceID }) else { return nil }
    return try? AssistantPRAttachment(macID: request.macID, accountScope: grant.accountScope, detail: detail, workspace: workspace)
  }

  var body: some View {
    screen
      .navigationDestination(item: $destination) { selected in
        switch selected {
        case let .task(macID, workspaceID, taskID):
          ConnectedTaskDetail(taskID: taskID, macID: macID, workspaceID: workspaceID)
        case let .section(request, head, section, hostingRepositoryID, review):
          PullRequestSectionView(request: request, head: head, section: section, hostingRepositoryID: hostingRepositoryID, reviewLink: review)
        }
      }
      .navigationDestination(isPresented: $showAssistant) {
        if let assistantAttachment {
          AssistantView(attachment: assistantAttachment)
        }
      }
      .navigationDestination(isPresented: $showRequests) {
        RequestOutboxView(macID: request.macID)
      }
      .task(id: phase == .active && visible) {
        guard phase == .active, visible else { return }
        do { try await Task.sleep(for: .seconds(20)); store.visit(request) } catch {}
      }
      .confirmationDialog(action.map { "\($0.rawValue.capitalized) this pull request?" } ?? "Confirm action", isPresented: Binding(get: { action != nil }, set: {
        if !$0 {
          action = nil
        }
      }), titleVisibility: .visible) {
        if let action, let confirmation {
          Button("\(action.rawValue.capitalized) on \(store.macName(request.macID))", role: action == .close ? .destructive : nil) {
            send(.writePullRequest(action: action, target: confirmation.target), confirmation: confirmation)
          }
        }
      } message: {
        Text("\(request.repository) #\(request.number)\nViewed version: \(confirmation?.target.expectedHead ?? "Unavailable")")
      }
      .confirmationDialog("Start a private review?", isPresented: $review, titleVisibility: .visible) {
        if let confirmation {
          Button("Start on \(store.macName(request.macID))") { send(.startReview(target: confirmation.target), confirmation: confirmation) }
        }
      } message: { Text("\(request.repository) #\(request.number)\nViewed version: \(confirmation?.target.expectedHead ?? "Unavailable")") }
  }

  private var screen: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 16) {
        header
        freshness
        if let detail {
          PullRequestDetailTabs(selection: $tab)
          detailContent(detail)
        }
        if let message = sync.message {
          Text(message).font(.footnote).foregroundStyle(.secondary)
        }
      }.padding(16)
    }
    .background(CompanionStyle.background)
    .navigationTitle("#\(request.number)").navigationBarTitleDisplayMode(.inline)
    .toolbar {
      ToolbarItem(placement: .principal) {
        VStack(spacing: 2) {
          Text("#\(request.number)").font(.headline)
          Text(request.repository).font(.caption).foregroundStyle(.secondary).lineLimit(1)
        }
        .accessibilityElement(children: .combine)
      }
    }
    .safeAreaInset(edge: .bottom, spacing: 0) { actionBar }
    .modifier(ReadPolling(addresses: polls ? addresses : []))
    .onAppear { visible = true }
    .onDisappear { visible = false }
  }

  private var freshness: some View {
    VStack(alignment: .leading, spacing: 8) {
      HStack(alignment: .top) {
        ReadStatusView(state: state)
        Spacer(minLength: 8)
        PullRequestRefreshControl(addresses: addresses)
          .font(.caption.weight(.medium))
          .frame(minHeight: 44)
      }
      if state.data != nil, detail == nil {
        Text("Details could not be matched to this pull request. Refresh, or reopen it from the list.").font(.footnote).foregroundStyle(.orange)
      }
    }
  }

  @ViewBuilder
  private func detailContent(_ detail: ReadPullRequestDetail) -> some View {
    switch tab {
    case .overview:
      PullRequestFacts(detail: detail)
      relatedWork(detail)
    case .checks:
      PullRequestChecks(detail: detail)
    case .discussion, .files:
      if let head = detail.expectedHead {
        PullRequestSectionView(request: request, head: head, section: tab == .discussion ? .discussion : .files,
                               hostingRepositoryID: detail.hostingRepositoryID, embedded: true, polls: pollsSections)
          .id(tab)
      } else {
        Text("Refresh to load a verified version before opening this section.")
          .font(.footnote).foregroundStyle(.secondary)
      }
    }
    if detail.draft {
      Text("Mark this PR ready on your Mac before merging.").font(.footnote).foregroundStyle(.secondary)
    }
    if actionContext(requiresWrite: true) == nil {
      Text("Actions need a fresh version from this Mac. Merge and close also need confirmed write permission. Use Refresh to request an update; keep ByteQuay running on the Mac.").font(.footnote).foregroundStyle(.secondary)
    }
  }

  private var header: some View {
    VStack(alignment: .leading, spacing: 8) {
      let state = detail.map { PullRequestState(rawValue: $0.state.lowercased()) ?? .unknown } ?? request.state
      HStack {
        StatusLabel(title: state.title, symbol: state.symbol, color: state.color)
        if detail?.draft == true {
          StatusLabel(title: "Draft", symbol: "pencil", color: .secondary)
        }
      }
      Text(detail?.title ?? request.title).font(.title2.weight(.semibold))
      if let detail {
        Text("\(detail.author.isEmpty ? "Unknown author" : detail.author) · \(detail.headRef ?? "Unknown branch") → \(detail.baseRef ?? "Unknown base")")
          .font(.subheadline).foregroundStyle(.secondary)
      }
      Label("Via \(store.macName(request.macID)) · \(request.repository)", systemImage: "desktopcomputer")
        .font(.caption).foregroundStyle(.secondary)
        .fixedSize(horizontal: false, vertical: true)
    }
  }

  private func relatedWork(_ detail: ReadPullRequestDetail) -> some View {
    Surface {
      Label("Private review", systemImage: "sparkles").font(.subheadline.weight(.semibold))
      Text("Private, on \(store.macName(request.macID)). It doesn’t approve the PR — Approve is a separate hosting action.")
        .font(.footnote).foregroundStyle(.secondary)
      if let head = detail.expectedHead {
        Button {
          destination = .section(request: request, head: head, section: .review, hostingRepositoryID: detail.hostingRepositoryID, review: detail.privateReview)
        } label: {
          HStack {
            Text(detail.privateReview == nil ? "Review findings" : "Open private review")
            Spacer()
            Image(systemName: "chevron.right").font(.caption)
          }
          .frame(minHeight: 44)
        }
        if let link = detail.privateReview {
          Text(link.observedHead == head ? "For the viewed version" : "Observed a different or unknown version")
            .font(.caption).foregroundStyle(.secondary)
        }
      }
      if let task = detail.linkedTask {
        Divider()
        Button {
          destination = .task(macID: request.macID, workspaceID: task.workspaceID, taskID: task.taskID)
        } label: {
          HStack {
            VStack(alignment: .leading, spacing: 4) {
              Label(task.title, systemImage: "checklist")
              Text(task.state.capitalized).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            Image(systemName: "chevron.right").font(.caption)
          }
          .frame(minHeight: 44)
        }
      }
      if !detail.linksComplete {
        Text("Some related work could not be included. Refresh to check again; your Mac has the full view.")
          .font(.caption).foregroundStyle(.secondary)
      }
    }
  }

  private var actionBar: some View {
    VStack(alignment: .leading, spacing: 8) {
      if let actionMessage {
        Label(actionMessage, systemImage: "exclamationmark.circle")
          .font(.footnote).foregroundStyle(.orange)
          .fixedSize(horizontal: false, vertical: true)
      }
      if queued {
        Text("Saved on this iPhone. Follow Request status for the Mac's acknowledgement.")
          .font(.caption).foregroundStyle(.secondary)
      }
      HStack(spacing: 10) {
        if let detail {
          actionLayout {
            Button { confirmation = actionContext(); review = true } label: {
              Label("Review", systemImage: "sparkles").frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(.bordered)
            .disabled(actionContext() == nil || sending)
            .accessibilityLabel("Start private review")
            if detail.state.uppercased() == "OPEN", !request.isMine {
              Button { confirmation = actionContext(); action = .approve } label: {
                Text("Approve").frame(maxWidth: .infinity, minHeight: 44)
              }
              .buttonStyle(.borderedProminent)
              .disabled(actionContext() == nil || sending)
              .accessibilityLabel("Approve pull request")
            }
          }
          Menu {
            Button("Ask Assistant about this PR", systemImage: "sparkles") {
              if let attachable {
                assistantAttachment = attachable
                store.selectedMacID = request.macID
                showAssistant = true
              }
            }.disabled(attachable == nil)
            if detail.state.uppercased() == "OPEN" {
              Button("Merge pull request", systemImage: "arrow.triangle.merge") { confirmation = actionContext(requiresWrite: true); action = .merge }
                .disabled(detail.draft || actionContext(requiresWrite: true) == nil || sending)
              Button("Close pull request", systemImage: "xmark.circle", role: .destructive) { confirmation = actionContext(requiresWrite: true); action = .close }
                .disabled(actionContext(requiresWrite: true) == nil || sending)
            }
            Button("Request status", systemImage: "tray") { showRequests = true }
          } label: {
            Image(systemName: "ellipsis").frame(minWidth: 44, minHeight: 44)
          }
          .accessibilityLabel("More pull request actions")
        } else {
          NavigationLink("Request status") { RequestOutboxView(macID: request.macID) }
            .frame(minHeight: 44)
        }
      }
      .font(.subheadline.weight(.semibold))
      if queued {
        NavigationLink("Request status") { RequestOutboxView(macID: request.macID) }
          .font(.footnote).frame(minHeight: 44)
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 10)
    .background(.bar)
    .overlay(alignment: .top) { Divider() }
  }

  private var actionLayout: AnyLayout {
    textSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 10))
  }

  private func send(_ operation: RemoteOperation, confirmation: PullRequestActionContext) {
    sending = true
    Task {
      defer { sending = false }
      guard confirmation.matches(read: state, request: request, grant: sync.activeGrant(request.macID)) else {
        actionMessage = "The PR version, permission, or pairing changed. Review the current details before trying again."
        return
      }
      actionMessage = nil
      queued = await sync.send(operation, macID: confirmation.macID, store: store, inspectionOrigin: confirmation.inspectionOrigin) != nil
    }
  }
}

struct PullRequestDetailTabs: View {
  @Binding var selection: PullRequestDetailTab

  var body: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 4) {
        ForEach(PullRequestDetailTab.allCases) { item in
          Button { selection = item } label: {
            Text(item.rawValue)
              .font(.subheadline.weight(selection == item ? .semibold : .regular))
              .padding(.horizontal, 12)
              .frame(minHeight: 44)
              .background(selection == item ? CompanionStyle.surface : .clear, in: RoundedRectangle(cornerRadius: 8))
              .foregroundStyle(selection == item ? .primary : .secondary)
          }
          .buttonStyle(.plain)
          .accessibilityAddTraits(selection == item ? .isSelected : [])
          .accessibilityIdentifier("prTab\(item.rawValue)")
        }
      }
      .padding(3)
    }
    .background(Color(uiColor: .tertiarySystemFill), in: RoundedRectangle(cornerRadius: 11))
    .accessibilityIdentifier("prDetailTabs")
  }
}

enum PullRequestDetailTab: String, CaseIterable, Identifiable {
  case overview = "Overview", checks = "Checks", discussion = "Discussion", files = "Files"
  var id: Self {
    self
  }
}

private enum PullRequestDetailDestination: Hashable {
  case task(macID: UUID, workspaceID: String, taskID: String)
  case section(request: PullRequestSummary, head: String, section: PullRequestSection, hostingRepositoryID: Int64, review: ReadPullRequestReviewLink?)
}
