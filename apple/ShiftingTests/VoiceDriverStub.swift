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
import os
@testable import Shifting

/// A fake microphone and recognizer. What it was asked stays readable while `open` blocks its thread, as the real one can.
actor VoiceDriverStub: VoiceInputDriver {
  typealias Receive = @MainActor @Sendable (VoiceRecognitionEvent) -> Void
  enum Call: Equatable { case prepare, speech, microphone, open, start, finish, cancel }

  struct Setup {
    var supported = true
    var asks = false
    var speechAllowed = true
    var microphoneAllowed = true
    /// `open` throws.
    var fails = false
    /// A permission prompt stays up until `answer`.
    var holdsPrompts = false
    /// `open` blocks until `proceed`.
    var blocks = false
    /// `cancel` blocks, with the microphone as it was, until `close`.
    var blocksClosing = false
  }

  private struct State {
    var setup: Setup
    var calls: [Call] = []
    var isOn = false
    var receive: Receive?
    var prompt: CheckedContinuation<Bool, Never>?
  }

  private nonisolated let state: OSAllocatedUnfairLock<State>
  private nonisolated let gate = DispatchSemaphore(value: 0)
  private nonisolated let closing = DispatchSemaphore(value: 0)

  init(_ change: @Sendable (inout Setup) -> Void = { _ in }) {
    var setup = Setup()
    change(&setup)
    state = OSAllocatedUnfairLock(uncheckedState: State(setup: setup))
  }

  nonisolated var calls: [Call] {
    state.withLock { $0.calls }
  }

  nonisolated var isOn: Bool {
    state.withLock { $0.isOn }
  }

  nonisolated var receive: Receive? {
    state.withLock { $0.receive }
  }

  nonisolated var isPrompting: Bool {
    state.withLock { $0.prompt != nil }
  }

  nonisolated func count(_ call: Call) -> Int {
    calls.count { $0 == call }
  }

  nonisolated func set(_ change: @Sendable (inout Setup) -> Void) {
    state.withLock { change(&$0.setup) }
  }

  /// Answers the prompt that is up, as the person would.
  nonisolated func answer(_ allowed: Bool) {
    let prompt = state.withLock { state in
      defer { state.prompt = nil }
      return state.prompt
    }
    prompt?.resume(returning: allowed)
  }

  nonisolated func proceed() {
    gate.signal()
  }

  nonisolated func close() {
    closing.signal()
  }

  func asksPermission() -> Bool {
    state.withLock { $0.setup.asks }
  }

  func speechPermission() async -> Bool {
    await permission(.speech, \.speechAllowed)
  }

  func microphonePermission() async -> Bool {
    await permission(.microphone, \.microphoneAllowed)
  }

  func prepare(locale _: Locale) -> Bool {
    note(.prepare).supported
  }

  func open(receive: @escaping Receive) throws {
    let setup = note(.open)
    if setup.blocks {
      // A test that never opens it fails rather than hangs.
      _ = gate.wait(timeout: .now() + 10)
    }
    if setup.fails {
      throw NSError(domain: "private-audio-route", code: 1)
    }
    state.withLock { $0.receive = receive }
  }

  func start() {
    note(.start)
    state.withLock { $0.isOn = true }
  }

  func finish() {
    note(.finish)
    state.withLock { $0.isOn = false }
  }

  func cancel() {
    if note(.cancel).blocksClosing {
      _ = closing.wait(timeout: .now() + 10)
    }
    state.withLock { $0.isOn = false }
  }

  @discardableResult
  private func note(_ call: Call) -> Setup {
    state.withLock { state in
      state.calls.append(call)
      return state.setup
    }
  }

  private func permission(_ call: Call, _ allowed: KeyPath<Setup, Bool> & Sendable) async -> Bool {
    let setup = note(call)
    guard setup.holdsPrompts else { return setup[keyPath: allowed] }
    return await withCheckedContinuation { prompt in
      state.withLock { $0.prompt = prompt }
    }
  }
}

/// A clock that moves only when a test moves it.
final class StillClock: _Concurrency.Clock, Sendable {
  struct Instant: InstantProtocol {
    var offset = Duration.zero

    func advanced(by duration: Duration) -> Instant {
      Instant(offset: offset + duration)
    }

    func duration(to other: Instant) -> Duration {
      other.offset - offset
    }

    static func < (left: Instant, right: Instant) -> Bool {
      left.offset < right.offset
    }
  }

  private struct State {
    var now = Instant()
    var sleepers: [UUID: (until: Instant, wake: CheckedContinuation<Void, any Error>)] = [:]
  }

  private let state = OSAllocatedUnfairLock(initialState: State())

  var now: Instant {
    state.withLock { $0.now }
  }

  var minimumResolution: Duration {
    .zero
  }

  /// How many waits are on.
  var waits: Int {
    state.withLock { $0.sleepers.count }
  }

  func sleep(until deadline: Instant, tolerance _: Duration?) async throws {
    let id = UUID()
    try await withTaskCancellationHandler {
      try await withCheckedThrowingContinuation { wake in
        state.withLock { $0.sleepers[id] = (deadline, wake) }
        if Task.isCancelled {
          end(id)
        }
      }
    } onCancel: {
      end(id)
    }
  }

  func advance(by duration: Duration) {
    let due = state.withLock { state in
      state.now = state.now.advanced(by: duration)
      let due = state.sleepers.filter { $0.value.until <= state.now }
      due.keys.forEach { state.sleepers[$0] = nil }
      return due.values.map(\.wake)
    }
    due.forEach { $0.resume() }
  }

  private func end(_ id: UUID) {
    state.withLock { $0.sleepers.removeValue(forKey: id) }?.wake.resume(throwing: CancellationError())
  }
}
