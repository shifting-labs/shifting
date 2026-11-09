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
  @State private var action: PullRequestAction?
  @State private var review = false
  @State private var confirmedTarget: PullRequestTarget?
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
    if case let .pullRequest(value) = state.data {
      return value
    }
    return nil
  }

  private var target: PullRequestTarget? {
    guard let detail, detail.state.uppercased() == "OPEN", let head = detail.expectedHead, !detail.stale, !state.isStale,
          Date.now.timeIntervalSince1970 * 1000 - Double(detail.validatedAt) <= 300_000,
          detail.hostingAccountID.description == request.hostingAccountID else { return nil }
    return PullRequestTarget(workspaceID: request.workspaceID, hostingAccountID: String(detail.hostingAccountID), number: Int64(request.number), expectedHead: head)
  }

  private var canWrite: Bool {
    guard let detail, detail.viewerCanWrite == true, let checked = detail.permissionsValidatedAt, target != nil else { return false }
    return Date.now.timeIntervalSince1970 * 1000 - Double(checked) <= 300_000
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
        if let detail {
          Surface {
            Text("Overview").font(.headline)
            Text(detail.body.isEmpty ? "No description." : detail.body).textSelection(.enabled)
            if detail.truncated {
              Text("Description shortened for iPhone.").font(.caption).foregroundStyle(.secondary)
            }
          }
          Surface {
            Text("Checks").font(.headline)
            ForEach(Array(detail.checks.enumerated()), id: \.offset) { _, check in
              LabeledContent(check.name, value: check.conclusion ?? check.status ?? "Unknown")
            }
            if !detail.checksComplete {
              Text("The Mac has not cached every check.").font(.caption).foregroundStyle(.secondary)
            }
            Text("Version: \(detail.expectedHead.map { String($0.prefix(12)) } ?? "Not available")").font(.caption.monospaced())
          }
          if let head = detail.expectedHead {
            Surface {
              ForEach(PullRequestSection.allCases) { section in
                NavigationLink(section.rawValue) { PullRequestSectionView(request: request, head: head, section: section) }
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
            Button("Start private review", systemImage: "sparkles") { confirmedTarget = target; review = true }
              .disabled(target == nil || sending)
            Text("Private findings stay in ByteQuay unless you explicitly publish them.").font(.footnote).foregroundStyle(.secondary)
            if detail.state.uppercased() == "OPEN" {
              Button("Approve pull request") { confirmedTarget = target; action = .approve }.disabled(target == nil || request.isMine || sending)
              Button("Merge pull request") { confirmedTarget = target; action = .merge }.disabled(!canWrite || sending)
              Button("Close pull request", role: .destructive) { confirmedTarget = target; action = .close }.disabled(!canWrite || sending)
            }
            if target == nil || !canWrite {
              Text("Actions require the current head. Merge and close also need confirmed write permission from the Mac. Refresh the PR on your Mac if these are unavailable.").font(.footnote).foregroundStyle(.secondary)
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
    .modifier(ReadPolling(addresses: polls ? [ReadAddress(macID: request.macID, query: query), ReadAddress(macID: request.macID, query: .catalog)] : []))
    .navigationDestination(isPresented: $showAssistant) {
      if let assistantAttachment {
        AssistantView(attachment: assistantAttachment)
      }
    }
    .task(id: phase) {
      guard phase == .active else { return }
      do { try await Task.sleep(for: .seconds(20)); store.visit(request) } catch {}
    }
    .confirmationDialog(action.map { "\($0.rawValue.capitalized) this pull request?" } ?? "Confirm action", isPresented: Binding(get: { action != nil }, set: {
      if !$0 {
        action = nil
      }
    }), titleVisibility: .visible) {
      if let action, let target = confirmedTarget {
        Button("\(action.rawValue.capitalized) on \(store.macName(request.macID))", role: action == .close ? .destructive : nil) {
          send(.writePullRequest(action: action, target: target))
        }
      }
    } message: {
      Text("\(request.repository) #\(request.number)\nViewed version: \(confirmedTarget?.expectedHead ?? "Unavailable")")
    }
    .confirmationDialog("Start a private review?", isPresented: $review, titleVisibility: .visible) {
      if let target = confirmedTarget {
        Button("Start on \(store.macName(request.macID))") { send(.startReview(target: target)) }
      }
    } message: { Text("\(request.repository) #\(request.number)\nViewed version: \(confirmedTarget?.expectedHead ?? "Unavailable")") }
  }

  private func send(_ operation: RemoteOperation) {
    sending = true
    Task {
      queued = await sync.send(operation, macID: request.macID, store: store) != nil
      sending = false
    }
  }
}
