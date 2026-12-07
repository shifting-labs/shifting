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
import notify
import XCTest

/// How much longer every wait here may take: CI's hosted runners are several times slower than a Mac, and apple.yml sets
/// `TEST_RUNNER_SHIFTING_WAIT_SCALE`, which reaches these tests as `SHIFTING_WAIT_SCALE`. A wait still ends as soon as it is met.
let waitScale = max(1, Double(ProcessInfo.processInfo.environment["SHIFTING_WAIT_SCALE"] ?? "") ?? 1)

/// How long a test holds to talk. On a busy machine the microphone can take seconds to come on under the finger, so the hold
/// stretches as the waits do; a finger that lifts first only hears "Hold to talk".
let talkHold = 1.2 * waitScale

/// Whether `done` comes true within `seconds`, scaled as every wait here; it looks every `interval`.
@MainActor
func waits(_ seconds: TimeInterval, every interval: TimeInterval = 0.5, until done: () -> Bool) -> Bool {
  let end = Date.now.addingTimeInterval(seconds * waitScale)
  while !done() {
    guard Date.now < end else { return false }
    _ = XCTWaiter.wait(for: [XCTestExpectation(description: "A moment passes")], timeout: interval)
  }
  return true
}

/// XCTest's own waits first look a second in, so each costs a second even for an element that is already there. These shadow them
/// in this module: they look at once, then every 0.2 seconds, up to the same timeout. They are nonisolated as XCTest's are, so
/// nonisolated helpers can call them; UI tests run on the main thread.
extension XCUIElement {
  nonisolated func waitForExistence(timeout: TimeInterval) -> Bool {
    MainActor.assumeIsolated { look("Waiting \(timeout)s for \(description) to exist", timeout) { self.exists } }
  }

  nonisolated func waitForNonExistence(timeout: TimeInterval) -> Bool {
    MainActor.assumeIsolated { look("Waiting \(timeout)s for \(description) to not exist", timeout) { !self.exists } }
  }

  /// Types `words` here once this field has the keyboard's focus, which `typeText` needs. A field that took the focus itself as it
  /// opened, as Guide and own words do, isn't tapped: while its page moves for the keyboard a tap can land beside it, and a tap
  /// beside a field ends editing. Any other field is tapped once it stops moving.
  @MainActor
  func typeWhenFocused(_ words: String) {
    waitUntilStill()
    if !hasKeyboardFocus {
      tap()
    }
    XCTAssertTrue(look("Waiting for \(description) to have the keyboard's focus", 5) { hasKeyboardFocus }, "\(description) has the keyboard's focus")
    typeText(words)
  }

  /// Whether this field comes to read `words` within `timeout`: a field can be there a moment before the words it keeps are.
  @MainActor
  func waitForValue(_ words: String, timeout: TimeInterval) -> Bool {
    look("Waiting \(timeout)s for \(description) to read \(words)", timeout) { exists && value as? String == words }
  }

  /// Whether its value comes to start with `prefix` within `timeout`.
  @MainActor
  func waitForValue(startingWith prefix: String, timeout: TimeInterval) -> Bool {
    look("Waiting \(timeout)s for \(description) to read \(prefix)…", timeout) { exists && (value as? String)?.hasPrefix(prefix) == true }
  }

  @MainActor
  private var hasKeyboardFocus: Bool {
    exists && value(forKey: "hasKeyboardFocus") as? Bool == true
  }

  @MainActor
  private func look(_ name: String, _ timeout: TimeInterval, until done: () -> Bool) -> Bool {
    XCTContext.runActivity(named: name) { _ in
      let end = Date.now.addingTimeInterval(timeout * waitScale)
      while !done() {
        guard Date.now < end else { return false }
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "A moment passes")], timeout: 0.2)
      }
      return true
    }
  }
}

/// Lets go what a launch holds for the Darwin notification `name`: the messages on their way with `--assistant-ui-release <name>`,
/// or the timers of `XCUIApplication.heldTimers`.
func letGo(_ name: String) {
  var token: Int32 = 0
  notify_register_check(name, &token)
  notify_set_state(token, 1)
  notify_cancel(token)
}

/// Timers held for a test: launched with `XCUIApplication.heldTimers`, the app's dictation countdown and its fixture's slow sends wait
/// for `endTimers()` instead of their time, and its stand-in microphone's late words come by then at the latest (`--ui-clock` in the
/// app). A test then has as long as it needs to act while they run, and checks what follows them without sitting through their length.
extension XCUIApplication {
  /// Launch arguments that hold this launch's timers; a new name each time, so one launch's ending isn't another's.
  static var heldTimers: [String] {
    ["--ui-clock", UUID().uuidString]
  }

  /// Ends every timer this launch holds, now and from then on, as if their time had passed.
  func endTimers() {
    guard let index = launchArguments.firstIndex(of: "--ui-clock"), launchArguments.indices.contains(index + 1) else {
      return XCTFail("Launched without held timers")
    }
    letGo(launchArguments[index + 1])
  }

  /// Ends the timers, then gives what they bring a moment to show: a send, or the proof that none comes.
  @MainActor
  func afterTimers() {
    endTimers()
    _ = XCTWaiter.wait(for: [XCTestExpectation(description: "What the timers bring shows")], timeout: 2 * waitScale)
  }
}
