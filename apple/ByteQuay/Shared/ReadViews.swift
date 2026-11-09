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

struct ReadStatusView: View {
  let state: ReadViewState
  var body: some View {
    VStack(alignment: .leading, spacing: 4) {
      if state.isWaiting {
        Label("Waiting for Mac…", systemImage: "arrow.triangle.2.circlepath")
      }
      if state.isUnavailable {
        Label("Details unavailable from this Mac", systemImage: "exclamationmark.circle")
      }
      if let date = state.generatedAt {
        Text("\(state.isStale ? "Cached · " : "")Updated \(date.formatted(.relative(presentation: .numeric)))")
      }
      if let message = state.message {
        Text(message)
      }
    }.font(.caption).foregroundStyle(.secondary)
  }
}

struct ReadPolling: ViewModifier {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.scenePhase) private var phase
  let addresses: [ReadAddress]
  private var current: [ReadAddress] {
    store.isPreview || phase != .active || !sync.accountVerified ? [] : addresses
  }

  func body(content: Content) -> some View {
    content.task(id: current) {
      let requested = current
      guard !requested.isEmpty else { return }
      while !Task.isCancelled {
        for address in requested where !Task.isCancelled {
          await sync.load(address.query, macID: address.macID, store: store)
        }
        do { try await Task.sleep(for: .seconds(20)) } catch { break }
      }
      for address in requested {
        await sync.release(address.query, macID: address.macID)
      }
    }
  }
}

struct RequestOutboxView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  var macID: UUID?
  var body: some View {
    List {
      Section {
        Text("Delivery to iCloud does not mean your Mac has accepted the request. Dispatched means the Mac handled the command; follow the task or Assistant for its result.")
          .font(.footnote).foregroundStyle(.secondary)
      }
      ForEach(sync.outbox.visibleEntries.filter { macID == nil || $0.request.destinationMacID == macID }) { entry in
        Section {
          Text(entry.title).font(.headline)
          Text(store.macName(entry.request.destinationMacID)).font(.caption).foregroundStyle(.secondary)
          Text(entry.statusTitle).font(.subheadline.weight(.semibold))
          if let receipt = entry.receipt {
            Text(receipt.message).font(.subheadline)
            if receipt.protectedOutcome {
              Label("Work is still running or needs reconciliation on the Mac.", systemImage: "clock")
            }
          }
          Text(entry.request.createdAt.formatted()).font(.caption).foregroundStyle(.secondary)
          if entry.receipt == nil, entry.request.expiresAt > .now {
            Button("Retry the same request") { Task { await sync.retryRequest(entry.id) } }
          }
          if entry.delivery == .localUnsent, entry.receipt == nil {
            Button("Discard unsent request", role: .destructive) { try? sync.outbox.discardUnsent(entry.id) }
          }
        }
      }
      if let message = sync.outbox.message {
        Text(message).foregroundStyle(.secondary)
      }
    }.navigationTitle("Requests")
  }
}

extension OutboxEntry {
  var title: String {
    switch request.operation {
    case .assistantMessage: "Assistant message"
    case .startTask: "Start task"
    case .startWorkItem: "Start work item task"
    case .continueTask: "Task follow-up"
    case .startReview: "Start private review"
    case let .writePullRequest(action, _): "\(action.rawValue.capitalized) pull request"
    case .stop: "Stop turn"
    case .steer: "Steer turn"
    case .replyToDecision: "Decision response"
    }
  }

  var statusTitle: String {
    switch state() {
    case .localUnsent: "Saved on this iPhone"
    case .deliveryUnconfirmed: "Delivery unconfirmed"
    case .cloudSubmitted: "In iCloud · Waiting for Mac"
    case .accepted: "Accepted by Mac"
    case .completed: "Dispatched by Mac"
    case .rejected: "Rejected by Mac"
    case .uncertain: "Outcome needs checking"
    case .expiredUnsent: "Expired before sending"
    case .outcomeUnknown: "Delivery expired · Outcome unknown"
    }
  }
}
