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

/// A saved Tomorrow that failed, on sample data: its button depends on what happened to it, and does what it says. With
/// `SHIFTING_HOME_CAPTURE` set to a folder, each state is saved there in light and dark.
final class FailedAnswerUITests: XCTestCase {
  private let pick = "Retry storage reads with jittered backoff"

  /// Refused, with no newer Home from its Mac: Dismiss clears the failure and the pick is there to use. Nothing offers Retry.
  @MainActor
  func testARefusedTomorrowShowsDismissWhichShowsThePick() {
    for dark in [true, false] {
      let app = launch("refused", dark: dark)
      XCTAssertTrue(element(app, "“Tomorrow” didn’t go through").waitForExistence(timeout: 20))
      XCTAssertTrue(element(app, "That pick is no longer on today's list").waitForExistence(timeout: 5))
      XCTAssertTrue(app.buttons["Retry"].waitForNonExistence(timeout: 5))
      XCTAssertTrue(waits(5) { app.buttons.matching(identifier: "Dismiss").count == 1 })
      let dismiss = app.buttons["Dismiss"]
      checkTarget(dismiss, in: app)
      checkHeadline(app, beside: dismiss)
      // Another pick has the head while this one's failure shows.
      XCTAssertTrue(element(app, "1 of 3").waitForExistence(timeout: 5))
      shot("refused-\(dark ? "dark" : "light")")
      dismiss.tapWhenStill()
      XCTAssertTrue(element(app, "“Tomorrow” didn’t go through").waitForNonExistence(timeout: 5))
      XCTAssertTrue(element(app, "1 of 4").waitForExistence(timeout: 5))
      XCTAssertTrue(element(app, pick).waitForExistence(timeout: 5))
      XCTAssertTrue(app.buttons["Tomorrow"].waitForExistence(timeout: 5))
      app.terminate()
    }
  }

  /// Refused, but its Mac's newer Home still offers it: Retry holds with Undo, which puts the failure back, and then sends it.
  @MainActor
  func testARetryThatCanWorkHoldsThenGoes() {
    for dark in [true, false] {
      // The hold waits for the test to end it, so Undo can be tapped however slow the machine.
      let app = launch("refusedAgain", dark: dark, more: XCUIApplication.heldTimers)
      let retry = app.buttons["Retry"]
      XCTAssertTrue(retry.waitForExistence(timeout: 20))
      XCTAssertTrue(element(app, "This card has changed").waitForExistence(timeout: 5))
      checkTarget(retry, in: app)
      checkTarget(app.buttons["Dismiss"], in: app)
      checkHeadline(app, beside: retry)
      shot("refused-again-\(dark ? "dark" : "light")")
      guard dark else {
        app.terminate()
        continue
      }
      retry.tapWhenStill()
      let undo = app.buttons["Undo Tomorrow"]
      XCTAssertTrue(undo.waitForExistence(timeout: 3))
      XCTAssertTrue(element(app, "Setting aside").waitForExistence(timeout: 5))
      XCTAssertTrue(retry.waitForNonExistence(timeout: 5))
      undo.tapWhenStill()
      XCTAssertTrue(retry.waitForExistence(timeout: 5))
      retry.tapWhenStill()
      XCTAssertTrue(undo.waitForExistence(timeout: 3))
      // Sent once the hold ends, its line says what it did, and the failure is gone.
      app.endTimers()
      XCTAssertTrue(undo.waitForNonExistence(timeout: 12))
      XCTAssertTrue(element(app, "just now").waitForExistence(timeout: 5))
      XCTAssertTrue(element(app, "“Tomorrow” didn’t go through").waitForNonExistence(timeout: 5))
      XCTAssertTrue(retry.waitForNonExistence(timeout: 5))
      app.terminate()
    }
  }

  /// Its Mac never answered: Retry stays, with a ✕ that clears the failure.
  @MainActor
  func testAMacThatDidNotAnswerKeepsRetry() {
    for dark in [true, false] {
      let app = launch("unanswered", dark: dark)
      XCTAssertTrue(element(app, "“Tomorrow” not sent").waitForExistence(timeout: 20))
      XCTAssertTrue(element(app, "didn’t answer").waitForExistence(timeout: 5))
      XCTAssertTrue(app.buttons["Retry"].waitForExistence(timeout: 5))
      checkTarget(app.buttons["Dismiss"], in: app)
      shot("unanswered-\(dark ? "dark" : "light")")
      app.buttons["Dismiss"].tapWhenStill()
      XCTAssertTrue(element(app, "“Tomorrow” not sent").waitForNonExistence(timeout: 5))
      XCTAssertTrue(element(app, pick).waitForExistence(timeout: 5))
      app.terminate()
    }
  }

  /// At the largest text size every button stays whole under the text, which keeps the card's width so its words don't break, and
  /// nothing is wider than the screen.
  @MainActor
  func testTheFailedCardFitsAtTheLargestTextSize() {
    for frame in ["refused", "unanswered"] {
      let app = launch(frame, dark: true, more: ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])
      let dismiss = app.buttons["Dismiss"]
      XCTAssertTrue(dismiss.waitForExistence(timeout: 20))
      checkTarget(dismiss, in: app)
      XCTAssertGreaterThanOrEqual(dismiss.frame.minY, app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "“Tomorrow”")).firstMatch.frame.maxY, frame)
      XCTAssertLessThanOrEqual(app.scrollViews.firstMatch.frame.width, app.frame.width + 1, frame)
      shot("\(frame)-largest")
      app.terminate()
    }
  }

  /// The headline takes the lines it needs beside its buttons rather than being cut short. A line cut short fills its column, which
  /// ends 12 points before the first button, so one that fits on one line ends before that.
  @MainActor
  private func checkHeadline(_ app: XCUIApplication, beside button: XCUIElement) {
    let headline = app.staticTexts["“Tomorrow” didn’t go through"].frame
    if headline.height < 30 {
      XCTAssertLessThan(headline.maxX, button.frame.minX - 12.5)
    }
  }

  /// At least 44 points each way, and wholly on the screen. A button on a half point reads one 3x pixel short.
  @MainActor
  private func checkTarget(_ button: XCUIElement, in app: XCUIApplication) {
    button.waitUntilStill()
    XCTAssertGreaterThanOrEqual(button.frame.width, 43.6, button.label)
    XCTAssertGreaterThanOrEqual(button.frame.height, 43.6, button.label)
    XCTAssertGreaterThanOrEqual(button.frame.minX, 0, button.label)
    XCTAssertLessThanOrEqual(button.frame.maxX, app.frame.width, button.label)
  }

  @MainActor
  private func element(_ app: XCUIApplication, _ text: String) -> XCUIElement {
    app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
  }

  @MainActor
  private func launch(_ frame: String, dark: Bool, more: [String] = []) -> XCUIApplication {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-home", frame, "--ui-design-capture", "-AppleICUForce24HourTime", "YES"] + (dark ? ["-AppleInterfaceStyle", "Dark", "--ui-dark"] : []) + more
    app.launch()
    return app
  }

  @MainActor
  private func shot(_ name: String) {
    guard let folder = ProcessInfo.processInfo.environment["SHIFTING_HOME_CAPTURE"] else { return }
    try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: folder).appendingPathComponent("\(name).png"))
  }
}
