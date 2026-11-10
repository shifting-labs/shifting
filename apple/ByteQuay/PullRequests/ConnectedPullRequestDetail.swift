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
  let request: PullRequestSummary
  var polls = true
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
    ScrollView {
      VStack(alignment: .leading, spacing: 16) {
        Text(detail?.title ?? request.title).font(.title2.weight(.semibold))
        Text("\(request.repository) #\(request.number)").foregroundStyle(.secondary)
        OriginLabel(macID: request.macID)
        ReadStatusView(state: state)
        PullRequestRefreshControl(addresses: addresses)
        if state.data != nil, detail == nil {
          Text("Details could not be matched to this pull request. Refresh, or reopen it from the list.").font(.footnote).foregroundStyle(.orange)
        }
        if let actionMessage {
          Text(actionMessage).font(.footnote).foregroundStyle(.orange)
        }
        if let detail {
          PullRequestFacts(detail: detail)
          if detail.linkedTask != nil || detail.privateReview != nil || !detail.linksComplete {
            Surface {
              Text("Related work").font(.headline)
              if let task = detail.linkedTask {
                Button {
                  destination = .task(macID: request.macID, workspaceID: task.workspaceID, taskID: task.taskID)
                } label: {
                  VStack(alignment: .leading, spacing: 4) {
                    Label(task.title, systemImage: "checklist")
                    Text(task.state.capitalized).font(.caption).foregroundStyle(.secondary)
                  }
                }
              }
              if let link = detail.privateReview, let head = detail.expectedHead {
                Button {
                  destination = .section(request: request, head: head, section: .review, hostingRepositoryID: detail.hostingRepositoryID, review: link)
                } label: {
                  VStack(alignment: .leading, spacing: 4) {
                    Label("Open private review", systemImage: "text.magnifyingglass")
                    Text(link.observedHead == head ? "For the viewed version" : "Observed a different or unknown version")
                      .font(.caption).foregroundStyle(.secondary)
                  }
                }
              }
              if !detail.linksComplete {
                Text("Some related work could not be included. Refresh to check again; your Mac has the full view.")
                  .font(.caption).foregroundStyle(.secondary)
              }
            }
          }
          if let head = detail.expectedHead {
            Surface {
              ForEach(PullRequestSection.allCases) { section in
                Button(section.rawValue) {
                  destination = .section(request: request, head: head, section: section, hostingRepositoryID: detail.hostingRepositoryID, review: nil)
                }
              }
            }
          }
          Surface {
            Button("Ask Assistant about this PR", systemImage: "sparkles") {
              if let attachable {
                assistantAttachment = attachable
                store.selectedMacID = request.macID
                showAssistant = true
              }
            }.disabled(attachable == nil)
            Button("Start private review", systemImage: "sparkles") { confirmation = actionContext(); review = true }
              .disabled(actionContext() == nil || sending)
            Text("Private findings stay in ByteQuay unless you explicitly publish them.").font(.footnote).foregroundStyle(.secondary)
            if detail.state.uppercased() == "OPEN" {
              Button("Approve pull request") { confirmation = actionContext(); action = .approve }.disabled(actionContext() == nil || request.isMine || sending)
              Button("Merge pull request") { confirmation = actionContext(requiresWrite: true); action = .merge }.disabled(detail.draft || actionContext(requiresWrite: true) == nil || sending)
              Button("Close pull request", role: .destructive) { confirmation = actionContext(requiresWrite: true); action = .close }.disabled(actionContext(requiresWrite: true) == nil || sending)
              if detail.draft {
                Text("Mark this PR ready on your Mac before merging.").font(.footnote).foregroundStyle(.secondary)
              }
            }
            if actionContext(requiresWrite: true) == nil {
              Text("Actions need a fresh version from this Mac. Merge and close also need confirmed write permission. Use Refresh to request an update; keep ByteQuay running on the Mac.").font(.footnote).foregroundStyle(.secondary)
            }
          }
        }
        NavigationLink("Request status") { RequestOutboxView(macID: request.macID) }
        if queued {
          Text("Saved on this iPhone. Follow Request status for the Mac's acknowledgement.").font(.footnote)
        }
        if let message = sync.message {
          Text(message).font(.footnote).foregroundStyle(.secondary)
        }
      }.padding(16)
    }
    .background(CompanionStyle.background)
    .navigationTitle("#\(request.number)").navigationBarTitleDisplayMode(.inline)
    .modifier(ReadPolling(addresses: polls ? addresses : []))
    .onAppear { visible = true }
    .onDisappear { visible = false }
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

private enum PullRequestDetailDestination: Hashable {
  case task(macID: UUID, workspaceID: String, taskID: String)
  case section(request: PullRequestSummary, head: String, section: PullRequestSection, hostingRepositoryID: Int64, review: ReadPullRequestReviewLink?)
}
