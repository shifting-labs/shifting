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
#if DEBUG
  import Foundation
  import notify

  /// `--ui-clock <name>`, for UI tests: the timers a test would otherwise sit through, dictation's countdown and the fixture's slow
  /// sends, stand still until the test sets the state of the Darwin notification `name`, and from then on end at once; the stand-in
  /// microphone's late words come then too, if not already. A test sees what follows them, or that nothing does, without waiting out
  /// their length, and has all the time it needs to act while they run, however slow the machine.
  enum UITestClock {
    /// Registered at launch (see `Talk`), so ending the timers before one starts still counts.
    private static let token: Int32? = {
      let arguments = ProcessInfo.processInfo.arguments
      guard let index = arguments.firstIndex(of: "--ui-clock"), arguments.indices.contains(index + 1) else { return nil }
      var token: Int32 = 0
      notify_register_check(arguments[index + 1], &token)
      return token
    }()

    static var isOn: Bool {
      token != nil
    }

    /// `duration`, or with `--ui-clock` until the test ends the timers. Cancelled, it throws as `Task.sleep` does.
    static func sleep(for duration: Duration) async throws {
      guard isOn else { return try await Task.sleep(for: duration) }
      try await wait(until: nil)
    }

    /// `duration`, or with `--ui-clock` less once the test ends the timers: for a wait one of the app's own limits measures, which
    /// may not run past it.
    static func sleep(atMost duration: Duration) async throws {
      guard isOn else { return try await Task.sleep(for: duration) }
      try await wait(until: .now + duration)
    }

    private static func wait(until deadline: ContinuousClock.Instant?) async throws {
      var state: UInt64 = 0
      while let token, notify_get_state(token, &state) == NOTIFY_STATUS_OK, state == 0, deadline.map({ ContinuousClock.now < $0 }) ?? true {
        try await Task.sleep(for: .milliseconds(50))
      }
      try Task.checkCancellation()
    }
  }
#endif
