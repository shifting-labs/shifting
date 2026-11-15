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

struct ReadPolling: ViewModifier {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.scenePhase) private var phase
  let addresses: [ReadAddress]
  var interval: Duration = .seconds(20)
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
        do { try await Task.sleep(for: interval) } catch { break }
      }
      for address in requested {
        await sync.release(address.query, macID: address.macID)
      }
    }
  }
}
