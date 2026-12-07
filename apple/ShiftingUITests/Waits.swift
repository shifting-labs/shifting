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
import XCTest

/// How much longer every wait here may take: CI's hosted runners are several times slower than a Mac, and apple.yml sets
/// `TEST_RUNNER_SHIFTING_WAIT_SCALE`, which reaches these tests as `SHIFTING_WAIT_SCALE`. A wait still ends as soon as it is met.
private let waitScale = max(1, Double(ProcessInfo.processInfo.environment["SHIFTING_WAIT_SCALE"] ?? "") ?? 1)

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
