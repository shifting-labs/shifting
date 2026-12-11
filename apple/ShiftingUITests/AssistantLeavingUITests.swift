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

/// Leaving a field while it talks drops what it heard; words to review wait through the background.
final class AssistantLeavingUITests: AssistantTestCase {
  private enum Departure { case page, back, background }

  /// Each field really leaves through its own navigation and app lifecycle. TalkTests covers how the shared controller
  /// handles either phase at every departure, including late transcripts and repeated foreground notifications.
  @MainActor
  func testLeavingDropsDictationInEveryField() throws {
    continueAfterFailure = false
    let transcribing: [(String, Departure)] = [
      ("Home", .page), ("Chat", .back), ("Task page", .background), ("Own words", .back),
      ("Guide", .back), ("Continue", .background), ("New task", .background),
    ]
    let countingDown: [(String, Departure)] = [
      ("Home", .page), ("Home", .background), ("Chat", .background), ("Task page", .back), ("Own words", .background),
      ("Guide", .back), ("Guide", .background), ("Continue", .back), ("Continue", .background), ("New task", .background),
    ]
    for (voice, sign, departures) in [("late", "Transcribing", transcribing), ("ready", "What needs me", countingDown)] {
      for (name, departure) in departures {
        let scenario = "\(name), \(departure), \(sign)"
        let field = try XCTUnwrap((talkFields + [taskPage]).first { $0.name == name }, scenario)
        let app = openField(field, voice: voice, more: XCUIApplication.heldTimers)
        defer { app.terminate() }
        holdToTalk(app, field)
        XCTAssertTrue(app.staticTexts[sign].waitForExistence(timeout: 5), scenario)
        switch departure {
        case .page:
          // The discard toast appears as the chat opens.
          openChats(app)
          app.buttons["Example conversation, Fixture Mac"].firstMatch.tapWhenStill()
        case .back: app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Back to")).firstMatch.tapWhenStill()
        case .background:
          XCUIDevice.shared.press(.home)
          XCTAssertTrue(waits(5) { app.state != .runningForeground }, scenario)
          app.activate()
        }
        let discarded = app.staticTexts["Recording discarded"]
        XCTAssertTrue(discarded.waitForExistence(timeout: 6), scenario)
        if name == "Home", departure == .background {
          // Once the notification is gone, even the pending countdown must not show it again.
          XCTAssertTrue(discarded.waitForNonExistence(timeout: 6), scenario)
          app.endTimers()
          XCTAssertFalse(discarded.waitForExistence(timeout: 2), scenario)
        } else {
          app.endTimers()
          XCTAssertTrue(discarded.waitForNonExistence(timeout: 6), scenario)
        }
        let receipt = app.descendants(matching: .any)["assistantUIFixture"].firstMatch
        XCTAssertTrue(receipt.exists, scenario)
        XCTAssertEqual(receipt.value as? String ?? "", "", scenario)
      }
    }
  }

  /// Words to review first wait through the background, and go only when the person sends them.
  @MainActor
  func testWordsToReviewWaitThroughTheBackground() throws {
    continueAfterFailure = false
    let home = try XCTUnwrap(talkFields.first { $0.name == "Home" })
    let app = openField(home, delay: 0)
    holdToTalk(app, home)
    XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 5))
    XCUIDevice.shared.press(.home)
    XCTAssertTrue(waits(5) { app.state != .runningForeground })
    app.activate()
    XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 5))
    _ = waits(4) { false }
    XCTAssertFalse(app.staticTexts["Recording discarded"].exists)
    XCTAssertEqual(sent(app), "")
    app.buttons.matching(NSPredicate(format: "label == %@ AND identifier != %@", "Send", "sendTyped")).firstMatch.tapWhenStill()
    XCTAssertTrue(waits(10) { sent(app) == "What needs me" }, sent(app))
  }
}
