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
import Observation
import ShiftingSync

@MainActor
@Observable
final class CloudConnectionService {
  enum State {
    case unchecked
    case checking
    case verified(ConnectionCheck)
    case failed(CloudKitConnectionError)
  }

  private(set) var state = State.unchecked
  let isEnabled: Bool
  private let probeID: UUID
  private var generation = UUID()
  @ObservationIgnored private let performCheck: @Sendable (UUID) async throws -> ConnectionCheck

  init(
    isEnabled: Bool = CloudConnectionService.buildEnablesCloudKit,
    probeID: UUID? = nil,
    defaults: UserDefaults = .standard,
    performCheck: @escaping @Sendable (UUID) async throws -> ConnectionCheck = { id in
      try await CloudKitConnection().checkConnection(probeID: id)
    }
  ) {
    self.isEnabled = isEnabled
    self.performCheck = performCheck
    if let probeID {
      self.probeID = probeID
    } else if let saved = defaults.string(forKey: "cloudConnectionProbeID"), let id = UUID(uuidString: saved) {
      self.probeID = id
    } else {
      let id = UUID()
      self.probeID = id
      defaults.set(id.uuidString, forKey: "cloudConnectionProbeID")
    }
  }

  var isChecking: Bool {
    if case .checking = state {
      return true
    }
    return false
  }

  func check() async {
    guard !isChecking else { return }
    guard isEnabled else {
      state = .failed(.notConfigured)
      return
    }
    let currentGeneration = generation
    state = .checking
    do {
      let result = try await performCheck(probeID)
      guard generation == currentGeneration else { return }
      state = .verified(result)
    } catch is CancellationError {
      if generation == currentGeneration {
        state = .unchecked
      }
    } catch {
      guard generation == currentGeneration else { return }
      state = .failed(error as? CloudKitConnectionError ?? .connectionFailed)
    }
  }

  func accountChanged() {
    generation = UUID()
    state = .unchecked
  }

  static var buildEnablesCloudKit: Bool {
    if let flag = Bundle.main.object(forInfoDictionaryKey: "ShiftingCloudKitEnabled") as? NSNumber {
      return flag.boolValue
    }
    return (Bundle.main.object(forInfoDictionaryKey: "ShiftingCloudKitEnabled") as? String)?.uppercased() == "YES"
  }
}
