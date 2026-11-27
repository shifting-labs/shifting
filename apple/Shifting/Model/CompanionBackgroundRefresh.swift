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
import UIKit

/// APNs completion is bounded independently of a CloudKit request's cancellation latency.
@MainActor
final class CompanionBackgroundRefresh {
  private(set) var needsRefresh = false
  private let refresh: @MainActor () async -> CompanionRefreshResult
  private let timeout: Duration
  private var operation: Task<Void, Never>?
  private var deadline: Task<Void, Never>?
  private var completion: ((UIBackgroundFetchResult) -> Void)?
  private var requestID: UUID?
  private var receivedWhileRunning = false

  init(timeout: Duration = .seconds(20), refresh: @escaping @MainActor () async -> CompanionRefreshResult) {
    self.timeout = timeout
    self.refresh = refresh
  }

  func receive(completion: @escaping (UIBackgroundFetchResult) -> Void) {
    needsRefresh = true
    guard requestID == nil else {
      receivedWhileRunning = true
      completion(.noData)
      return
    }
    let id = UUID()
    receivedWhileRunning = false
    requestID = id
    self.completion = completion
    operation = Task { [weak self] in
      guard let self else { return }
      let result = await refresh()
      finish(id, result: result)
    }
    deadline = Task { [weak self, timeout] in
      do { try await Task.sleep(for: timeout) } catch { return }
      self?.finish(id, result: .deferred)
    }
  }

  func didRefresh(_ result: CompanionRefreshResult) {
    if result == .newData || result == .noData {
      needsRefresh = false
    }
  }

  func cancel() {
    guard let requestID else { return }
    finish(requestID, result: .deferred)
  }

  private func finish(_ id: UUID, result: CompanionRefreshResult) {
    guard requestID == id else { return }
    requestID = nil
    operation?.cancel()
    deadline?.cancel()
    operation = nil
    deadline = nil
    didRefresh(result)
    if receivedWhileRunning {
      needsRefresh = true
    }
    let callback = completion
    completion = nil
    switch result {
    case .newData: callback?(.newData)
    case .noData, .deferred: callback?(.noData)
    case .failed: callback?(.failed)
    }
  }
}
