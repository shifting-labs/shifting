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
  /// Where a field's words count down or are still being heard, leaving its page, by going back, opening another page or another area,
  /// and leaving the app, also when it's soon open again, drop them. Nothing is saved to send, and one line says so where it can be read.
  @MainActor
  func testLeavingDropsDictationInEveryField() {
    continueAfterFailure = false
    // Home's areas button hides while its field talks, as in main, so no one switches area in the middle of dictating there.
    let ways: [(field: String, ways: [String])] = [
      ("Home", ["page", "app"]), ("Chat", ["back", "app"]), ("Task page", ["back", "app"]), ("Own words", ["back", "app"]),
      ("Guide", ["back", "app"]), ("Continue", ["back", "app"]), ("New task", ["app"]),
    ]
    var results: [String: String] = [:]
    for (name, ways) in ways {
      for way in ways {
        for (voice, sign) in [("late", "Transcribing"), ("ready", "What needs me")] {
          let field = talkFields.first { $0.name == name } ?? taskPage
          let app = openField(field, voice: voice, more: XCUIApplication.heldTimers)
          holdToTalk(app, field)
          XCTAssertTrue(app.staticTexts[sign].waitForExistence(timeout: 5), "\(name), \(way), \(sign)")
          switch way {
          case "page":
            // Not openChat: its wait for the chat to show would outlast the 2 s line looked for next.
            openChats(app)
            app.buttons["Example conversation, Fixture Mac"].firstMatch.tapWhenStill()
          case "back": app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Back to")).firstMatch.tapWhenStill()
          default:
            XCUIDevice.shared.press(.home)
            XCTAssertTrue(waits(5) { app.state != .runningForeground })
            app.activate()
          }
          let said = app.staticTexts["Recording discarded"]
          let once = said.waitForExistence(timeout: 6) && said.waitForNonExistence(timeout: 6)
          // Nothing heard, nor its countdown, says it again once their time is past.
          app.endTimers()
          let again = said.waitForExistence(timeout: 2)
          results["\(name), \(way), \(sign)"] = "\(once && !again ? "said once" : "not said once") · sent [\(sent(app))]"
          app.terminate()
        }
      }
    }
    XCTAssertEqual(results, results.mapValues { _ in "said once · sent []" })
    XCTAssertEqual(results.count, 26)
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
