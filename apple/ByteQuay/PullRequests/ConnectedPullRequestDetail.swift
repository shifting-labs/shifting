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
  @State private var action: HostingWriteAction?
  @State private var review = false
  @State private var confirmation: PullRequestActionContext?
  @State private var actionMessage: String?
  @State private var resultMessage: String?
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
          Button("\(action.rawValue.capitalized) on \(request.serverHost)", role: action == .close ? .destructive : nil) {
            write(action, confirmation: confirmation)
          }
        }
      } message: {
        Text("\(request.repository) #\(request.number)\nVersion \(confirmation.map { String($0.target.expectedHead.prefix(7)) } ?? "unavailable")")
      }
      .confirmationDialog("Start a private review?", isPresented: $review, titleVisibility: .visible) {
        if let confirmation {
          Button("Start on \(store.macName(request.macID))") { send(.startReview(target: confirmation.target, commits: []), confirmation: confirmation) }
        }
      } message: { Text("\(request.repository) #\(request.number)\nViewed version: \(confirmation?.target.expectedHead ?? "Unavailable")") }
  }

  private var screen: some View {
    VStack(spacing: 0) {
      CompanionDetailHeader(title: "#\(request.number)", subtitle: request.repository) { moreActions }
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          header
          if state.isWaiting || state.isUnavailable || state.isStale || state.message != nil || (state.data != nil && detail == nil) {
            freshness
          }
          if let detail {
            PullRequestDetailTabs(selection: $tab)
            detailContent(detail)
          }
          HStack(alignment: .top) {
            if let date = state.generatedAt {
              Text("Updated \(date.formatted(.relative(presentation: .numeric)))")
                .designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
            }
            Spacer(minLength: 8)
            PullRequestRefreshControl(addresses: addresses).designFont(13, relativeTo: .footnote).frame(minHeight: 44)
          }
          if let message = sync.message {
            Text(message).font(.footnote).foregroundStyle(CompanionStyle.secondaryText)
          }
        }
        .padding(.horizontal, 16).padding(.top, 14).padding(.bottom, 16)
      }
    }
    .background(CompanionStyle.background)
    .foregroundStyle(CompanionStyle.primaryText)
    .toolbar(.hidden, for: .navigationBar)
    .toolbar(.hidden, for: .tabBar)
    .safeAreaInset(edge: .bottom, spacing: 0) { actionBar }
    .modifier(ReadPolling(addresses: polls ? addresses : []))
    .onAppear { visible = true }
    .onDisappear { visible = false }
  }

  private var freshness: some View {
    VStack(alignment: .leading, spacing: 8) {
      ReadStatusView(state: state)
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
      Text("Actions need a fresh read of this pull request, and merge and close need write permission on it. Use Refresh to read it again.").font(.footnote).foregroundStyle(.secondary)
    }
  }

  private var header: some View {
    VStack(alignment: .leading, spacing: 0) {
      HStack(spacing: 8) {
        let state = detail.flatMap { PullRequestState(rawValue: $0.state.lowercased()) } ?? request.state
        PullRequestStateBadge(state: state)
        if detail?.draft == true {
          StatusLabel(title: "Draft", symbol: "pencil", color: .secondary)
        }
      }
      Text(detail?.title ?? request.title).designFont(22, weight: .bold, relativeTo: .title2)
        .lineSpacing(2).padding(.top, 8)
      if let detail {
        Text("\(detail.author.isEmpty ? "Unknown author" : detail.author) · into \(detail.baseRef ?? "Unknown base") from \(detail.headRef ?? "Unknown branch")")
          .designFont(14, relativeTo: .subheadline).foregroundStyle(CompanionStyle.secondaryText).lineSpacing(2).padding(.top, 4)
      }
      HStack(spacing: 6) {
        DesignIcon("monitor", size: 15)
        Text("Via \(store.macName(request.macID)) · \(request.repository) · \(accountLabel)")
      }
      .designFont(13.5, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
      .fixedSize(horizontal: false, vertical: true).padding(.top, 8)
    }
  }

  private var accountLabel: String {
    store.repositories.first { $0.id == request.workspaceID && $0.macID == request.macID }?.accountLabel ?? request.serverHost
  }

  private func relatedWork(_ detail: ReadPullRequestDetail) -> some View {
    PullRequestCard {
      HStack(spacing: 7) { DesignIcon("search-check", size: 17); Text("Private review") }
        .designFont(15, weight: .semibold, relativeTo: .subheadline)
      Text("Private, on \(store.macName(request.macID)). It doesn’t approve the PR — Approve is a separate hosting action.")
        .designFont(14, relativeTo: .subheadline).foregroundStyle(CompanionStyle.secondaryText)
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
      if let resultMessage {
        Label(resultMessage, systemImage: "checkmark.circle")
          .font(.footnote).foregroundStyle(CompanionStyle.secondaryText)
          .fixedSize(horizontal: false, vertical: true)
      }
      if queued {
        Text("Saved on this iPhone. Follow Request status for the Mac's acknowledgement.")
          .font(.caption).foregroundStyle(.secondary)
      }
      if let detail {
        actionLayout {
          Button { confirmation = actionContext(); review = true } label: {
            HStack(spacing: 7) { DesignIcon("search-check", size: 17); Text("Review") }
              .frame(maxWidth: .infinity)
          }
          .buttonStyle(PullRequestActionButtonStyle())
          .disabled(actionContext() == nil || sending)
          .accessibilityLabel("Start private review")
          if detail.state.uppercased() == "OPEN", !request.isMine {
            Button { prepare(.approve) } label: {
              HStack(spacing: 7) { DesignIcon("check", size: 18); Text("Approve") }
                .frame(maxWidth: .infinity)
            }
            .buttonStyle(PullRequestActionButtonStyle(prominent: true))
            .disabled(actionContext() == nil || sending)
            .accessibilityLabel("Approve pull request")
          }
        }
      } else {
        NavigationLink("Request status") { RequestOutboxView(macID: request.macID) }.frame(minHeight: 44)
      }
      if queued {
        NavigationLink("Request status") { RequestOutboxView(macID: request.macID) }
          .font(.footnote).frame(minHeight: 44)
      }
    }
    .padding(8)
    .background(CompanionStyle.surface.opacity(0.90), in: RoundedRectangle(cornerRadius: 32))
    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 32))
    .overlay { RoundedRectangle(cornerRadius: 32).strokeBorder(CompanionStyle.border, lineWidth: 0.5) }
    .shadow(color: .black.opacity(0.12), radius: 12, y: 6)
    .padding(.horizontal, 12).padding(.bottom, 4)
  }

  private var actionLayout: AnyLayout {
    textSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
  }

  private var moreActions: some View {
    Menu {
      if let detail {
        Button("Ask Assistant about this PR", systemImage: "sparkles") {
          if let attachable {
            assistantAttachment = attachable
            store.selectedMacID = request.macID
            showAssistant = true
          }
        }.disabled(attachable == nil)
        if detail.state.uppercased() == "OPEN" {
          Button("Merge pull request", systemImage: "arrow.triangle.merge") { prepare(.merge) }
            .disabled(detail.draft || actionContext(requiresWrite: true) == nil || sending)
          Button("Close pull request", systemImage: "xmark.circle", role: .destructive) { prepare(.close) }
            .disabled(actionContext(requiresWrite: true) == nil || sending)
        }
      }
      Button("Request status", systemImage: "tray") { showRequests = true }
    } label: {
      Image(systemName: "ellipsis").frame(width: 44, height: 44)
    }
    .buttonStyle(.plain)
    .accessibilityLabel("More pull request actions")
  }

  /// The confirmation shows the version read just now, not the one on screen when the button was tapped.
  private func prepare(_ next: HostingWriteAction) {
    sending = true
    Task {
      defer { sending = false }
      actionMessage = nil
      resultMessage = nil
      await sync.load(query, macID: request.macID, store: store, forceRefresh: true)
      guard let current = actionContext(requiresWrite: next != .approve) else {
        actionMessage = state.message ?? "This pull request couldn't be read again, or its version or permission changed. Review the current details before trying again."
        return
      }
      confirmation = current
      action = next
    }
  }

  private func write(_ action: HostingWriteAction, confirmation: PullRequestActionContext) {
    sending = true
    Task {
      defer { sending = false }
      guard confirmation.matches(read: state, request: request, grant: sync.activeGrant(request.macID)) else {
        actionMessage = "The PR version, permission, or pairing changed. Review the current details before trying again."
        return
      }
      actionMessage = nil
      switch await sync.write(action, context: confirmation, store: store) {
      case let .success(result): resultMessage = result.title
      case let .failure(.refused(reason)): actionMessage = reason
      case .failure(.unknown):
        actionMessage = "The result is unknown, so this pull request was read again. Check its state above before trying again."
      }
    }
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

extension HostingWriteResult {
  var title: String {
    switch self {
    case .approved: "Approved."
    case .merged: "Merged."
    case .mergeQueued: "Added to the merge queue. It merges when the queue reaches it."
    case .autoMergeEnabled: "Automatic merge is on. It merges once the host's requirements pass."
    case .closed: "Closed."
    }
  }
}

struct PullRequestStateBadge: View {
  let state: PullRequestState

  var body: some View {
    HStack(spacing: 5) { DesignIcon(state.designIcon, size: 14); Text(state.title) }
      .designFont(13.5, weight: .semibold, relativeTo: .footnote)
      .foregroundStyle(state.color).padding(.horizontal, 10).frame(minHeight: 26)
      .background(state == .open ? CompanionStyle.successBackground : state.color.opacity(0.12), in: Capsule())
  }
}

struct PullRequestActionButtonStyle: ButtonStyle {
  @Environment(\.isEnabled) private var isEnabled
  var prominent = false

  func makeBody(configuration: Configuration) -> some View {
    configuration.label
      .designFont(16, weight: .semibold, relativeTo: .subheadline)
      .foregroundStyle(prominent ? .white : CompanionStyle.primaryText)
      .padding(.horizontal, 12).frame(minHeight: 48)
      .background(prominent ? CompanionStyle.success : CompanionStyle.surface, in: Capsule())
      .overlay { Capsule().strokeBorder(prominent ? .clear : CompanionStyle.border, lineWidth: 1) }
      .opacity(!isEnabled ? 0.45 : configuration.isPressed ? 0.7 : 1)
  }
}

struct PullRequestDetailTabs: View {
  @Environment(\.dynamicTypeSize) private var textSize
  @Binding var selection: PullRequestDetailTab

  var body: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      if textSize.isAccessibilitySize {
        buttons
      } else {
        buttons.containerRelativeFrame(.horizontal)
      }
    }
    .background(CompanionStyle.field, in: RoundedRectangle(cornerRadius: 10))
    .accessibilityIdentifier("prDetailTabs")
  }

  private var buttons: some View {
    HStack(spacing: 0) {
      ForEach(PullRequestDetailTab.allCases) { item in
        Button { selection = item } label: {
          Text(item.rawValue)
            .designFont(13.5, weight: selection == item ? .semibold : .medium, relativeTo: .footnote)
            .fixedSize(horizontal: textSize.isAccessibilitySize, vertical: true)
            .padding(.horizontal, textSize.isAccessibilitySize ? 12 : 0)
            .frame(minHeight: 34).frame(maxWidth: .infinity)
            .background(selection == item ? CompanionStyle.surface : .clear, in: RoundedRectangle(cornerRadius: 8))
            .shadow(color: .black.opacity(selection == item ? 0.16 : 0), radius: 1.5, y: 1)
            .foregroundStyle(selection == item ? CompanionStyle.primaryText : CompanionStyle.secondaryText)
            .padding(.vertical, 5).contentShape(Rectangle()).padding(.vertical, -5)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selection == item ? .isSelected : [])
        .accessibilityIdentifier("prTab\(item.rawValue)")
      }
    }
    .padding(2)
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
