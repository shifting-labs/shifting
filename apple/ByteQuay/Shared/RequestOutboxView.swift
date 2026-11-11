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

struct RequestOutboxView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  var macID: UUID?
  var body: some View {
    List {
      Section {
        Text("Follow each request from this iPhone to its Mac. Task and review acceptance is separate from completion; a queued merge still depends on the hosting service.")
          .font(.footnote).foregroundStyle(.secondary)
      }
      ForEach(sync.outbox.visibleEntries.filter { macID == nil || $0.request.destinationMacID == macID }) { entry in
        let presentation = RequestPresentation(entry: entry)
        Section {
          Text(entry.title).font(.headline)
          Text(store.macName(entry.request.destinationMacID)).font(.caption).foregroundStyle(.secondary)
          Text(presentation.title).font(.subheadline.weight(.semibold))
          Text(presentation.detail).font(.footnote).foregroundStyle(.secondary)
          if let receipt = entry.receipt {
            Text(receipt.message).font(.subheadline)
            Text("Mac update: \(Date(timeIntervalSince1970: Double(receipt.updatedAt) / 1000).formatted())").font(.caption).foregroundStyle(.secondary)
            if receipt.protectedOutcome {
              Label("Work is still running or needs reconciliation on the Mac.", systemImage: "clock")
            }
          }
          if let request = entry.pullRequest(in: store.pullRequests) {
            NavigationLink("Check pull request #\(request.number)") { ConnectedPullRequestDetail(request: request) }
          }
          NavigationLink("Inspect current source") { RequestInspectionView(requestID: entry.id) }
          if entry.reviewedAt() != nil {
            Label("Reviewed on this iPhone · Outcome still unknown", systemImage: "eye").font(.footnote).foregroundStyle(.secondary)
          }
          Text(entry.request.createdAt.formatted()).font(.caption).foregroundStyle(.secondary)
          if entry.receipt == nil, entry.request.expiresAt > .now {
            Button("Retry the same request") { Task { await sync.retryRequest(entry.id, store: store) } }
          }
          if entry.delivery == .localUnsent, entry.receipt == nil {
            Button("Discard unsent request", role: .destructive) { try? sync.outbox.discardUnsent(entry.id) }
          }
        }
      }
      if let message = sync.outbox.message {
        Text(message).foregroundStyle(.secondary)
      }
    }
    .safeAreaInset(edge: .top, spacing: 0) { CompanionDetailHeader(title: "Requests") }
    .toolbar(.hidden, for: .navigationBar)
    .modifier(ReadRefresh(addresses: []))
  }
}
