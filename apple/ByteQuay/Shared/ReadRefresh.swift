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
import SwiftUI

struct ReadRefresh: ViewModifier {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.scenePhase) private var phase
  @State private var visible = false
  @State private var refreshing = false
  @State private var refreshTask: Task<Void, Never>?
  @State private var generation = UUID()
  let addresses: [ReadAddress]

  func body(content: Content) -> some View {
    content
      .refreshable { await refresh() }
      .toolbar {
        if !store.isPreview {
          ToolbarItem(placement: .topBarTrailing) {
            Button("Refresh", systemImage: "arrow.clockwise") { Task { await refresh() } }
              .disabled(refreshing || phase != .active)
              .accessibilityHint("Requests the latest information from the owning Mac. Use this to retry a failed update.")
          }
        }
      }
      .onAppear { visible = true }
      .onDisappear { visible = false; cancel() }
      .onChange(of: addresses) { _, _ in cancel() }
      .onChange(of: phase) { _, _ in cancel() }
  }

  private func refresh() async {
    guard visible, phase == .active, !store.isPreview, !refreshing else { return }
    let requested = addresses
    let current = generation
    refreshing = true
    defer { refreshing = false; refreshTask = nil }
    let task = Task {
      await sync.refresh(store: store, receiveOnly: true)
      for address in requested {
        // Navigation or a scope change must not re-open a released interest after the await.
        guard !Task.isCancelled, visible, phase == .active, generation == current, sync.accountVerified else { return }
        await sync.load(address.query, macID: address.macID, store: store, forceRefresh: true)
      }
    }
    refreshTask = task
    await withTaskCancellationHandler { await task.value } onCancel: { task.cancel() }
  }

  private func cancel() {
    generation = UUID()
    refreshTask?.cancel()
  }
}
