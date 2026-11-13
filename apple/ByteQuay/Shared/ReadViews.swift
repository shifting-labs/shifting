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
        Label(state.isHosted ? "Loading…" : "Waiting for Mac…", systemImage: "arrow.triangle.2.circlepath")
      }
      if state.isUnavailable {
        Label(state.isHosted ? "Not available to this iPhone's account" : "Details unavailable from this Mac", systemImage: "exclamationmark.circle")
      }
      if let date = state.generatedAt {
        Text("\(state.isStale ? "Cached · " : "")Updated \(date.formatted(.relative(presentation: .numeric)))")
      }
      if let message = state.message {
        Text(message)
      }
      if case let .catalog(catalog) = state.data, catalog.truncated {
        Text("Repository or Circle information is incomplete. Circle filters use only the Circles received from this Mac.")
      }
      if case let .pullRequests(page) = state.data, page.truncated {
        Text("Some pull requests or details were omitted from this page.")
      }
      if case let .workItems(items) = state.data, items.truncated || items.workItems.contains(where: \.truncated) {
        Text("Some work items or their details were omitted or shortened on iPhone.")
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
