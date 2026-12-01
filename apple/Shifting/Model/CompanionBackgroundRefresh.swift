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
  private let refresh: @MainActor (ContinuousClock.Instant) async -> CompanionRefreshResult
  private let timeout: Duration
  private let spacing: Duration
  private let isOpen: @MainActor () -> Bool
  private var operation: Task<Void, Never>?
  private var deadline: Task<Void, Never>?
  /// A change's wait for its refresh, nil once that starts.
  private var wait: Task<Void, Never>?
  private var followUp: Task<Void, Never>?
  private var refreshedAt: ContinuousClock.Instant?
  private var completion: ((UIBackgroundFetchResult) -> Void)?
  private var requestID: UUID?
  private var receivedWhileRunning = false

  /// `refresh` is told when its push's time runs out, counted from the push's arrival.
  init(timeout: Duration = .seconds(20), spacing: Duration = .seconds(5),
       isOpen: @escaping @MainActor () -> Bool = { UIApplication.shared.applicationState == .active },
       refresh: @escaping @MainActor (_ end: ContinuousClock.Instant) async -> CompanionRefreshResult)
  {
    self.timeout = timeout
    self.spacing = spacing
    self.isOpen = isOpen
    self.refresh = refresh
  }

  /// `isChange` marks a push that says only that something in iCloud changed: while the app is open, each answer the Mac saves
  /// brings one. Its refresh starts at least `spacing` after the last one ended, and changes that come meanwhile share it. An
  /// alert, an unlock or an account change refreshes at once, for a waiting change too.
  func receive(isChange: Bool = false, completion: @escaping (UIBackgroundFetchResult) -> Void) {
    if !isChange, wait != nil {
      cancel()
    }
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
    let end = ContinuousClock.now + timeout
    let remaining = isChange ? refreshedAt.map { ContinuousClock.now.duration(to: $0 + spacing) } ?? .zero : .zero
    let wait = remaining > .zero ? Task { _ = try? await Task.sleep(for: remaining) } : nil
    self.wait = wait
    operation = Task { [weak self] in
      await wait?.value
      guard let self, requestID == id else { return }
      self.wait = nil
      receivedWhileRunning = false
      let result = await refresh(end)
      finish(id, result: result)
    }
    deadline = Task { [weak self] in
      do { try await Task.sleep(until: end) } catch { return }
      self?.finish(id, result: .deferred)
    }
  }

  func didRefresh(_ result: CompanionRefreshResult) {
    if result == .newData || result == .noData {
      needsRefresh = false
    }
  }

  func cancel() {
    followUp?.cancel()
    receivedWhileRunning = false
    guard let requestID else { return }
    finish(requestID, result: .deferred)
  }

  /// The app left the screen. Opening it again refreshes everything, and a follow-up iOS held back until then would get in its way.
  func leave() {
    followUp?.cancel()
  }

  private func finish(_ id: UUID, result: CompanionRefreshResult) {
    guard requestID == id else { return }
    requestID = nil
    operation?.cancel()
    deadline?.cancel()
    operation = nil
    deadline = nil
    if let wait {
      wait.cancel()
      self.wait = nil
    } else {
      refreshedAt = .now
    }
    didRefresh(result)
    if receivedWhileRunning {
      needsRefresh = true
      followUpWhileOpen()
    }
    let callback = completion
    completion = nil
    switch result {
    case .newData: callback?(.newData)
    case .noData, .deferred: callback?(.noData)
    case .failed: callback?(.failed)
    }
  }

  /// What came while a refresh ran may be too late for it. Closed, the app leaves that to its next refresh, since iOS may suspend
  /// it in the middle of one no push waits for.
  private func followUpWhileOpen() {
    followUp?.cancel()
    guard isOpen() else { return }
    followUp = Task { [weak self, spacing] in
      do { try await Task.sleep(for: spacing) } catch { return }
      guard let self, !Task.isCancelled, requestID == nil, needsRefresh else { return }
      receive { _ in }
    }
  }
}
