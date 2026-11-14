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
import Foundation
import Network
import Observation

/// Whether this iPhone has any network path, for the header's Offline line.
@MainActor @Observable
final class NetworkPath {
  private(set) var isOffline = false
  @ObservationIgnored private let monitor = NWPathMonitor()

  init() {
    monitor.pathUpdateHandler = { [weak self] path in
      let offline = path.status != .satisfied
      Task { @MainActor in self?.isOffline = offline }
    }
    monitor.start(queue: DispatchQueue(label: "network-path"))
  }

  deinit {
    monitor.cancel()
  }
}
