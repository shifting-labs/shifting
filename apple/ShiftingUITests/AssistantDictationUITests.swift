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

/// Dictation in each field: as before in an empty one, sliding away, and staying until the countdown sends. Their timers are held
/// until the test ends them, so the test has time to act while words count down, and sees what comes after without waiting it out.
final class AssistantDictationUITests: AssistantTestCase {
  /// In a field with nothing typed, dictation is as before: Don't send drops it, Edit puts it in the field, and its own Send, Answer or
  /// Start sends it once, before its countdown would.
  @MainActor
  func testDictationInAnEmptyFieldIsAsBefore() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for field in talkFields {
      for step in ["Don’t send", "Edit", field.now] {
        let app = openField(field, more: XCUIApplication.heldTimers)
        holdToTalk(app, field)
        XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 10), "\(field.name) \(step)")
        XCTAssertTrue(app.buttons["sendTyped"].waitForNonExistence(timeout: 5), "\(field.name) \(step)")
        app.buttons.matching(NSPredicate(format: "label == %@ AND identifier != %@", step, "sendTyped")).firstMatch.tapWhenStill()
        // Its outcome, if any, before the countdown's time is past.
        if step == field.now {
          _ = waits(10) { !sent(app).isEmpty }
        } else if step == "Edit" {
          _ = fieldWords(app, field).waitForValue("What needs me", timeout: 5)
        }
        // Past where the countdown would have ended.
        app.afterTimers()
        let words = step == "Edit" ? fieldWords(app, field).value as? String ?? "" : "-"
        results["\(field.name), \(step)"] = "\(words) · sent [\(sent(app))]"
        app.terminate()
      }
    }
    var expected: [String: String] = [:]
    for field in talkFields {
      expected["\(field.name), Don’t send"] = "- · sent []"
      expected["\(field.name), Edit"] = "What needs me · sent []"
      expected["\(field.name), \(field.now)"] = "- · sent [What needs me]"
    }
    XCTAssertEqual(results, expected)
  }

  /// Sliding away leaves typed words as they are, in every field.
  @MainActor
  func testSlidingAwayLeavesTypedWords() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for field in talkFields {
      let app = openField(field, more: XCUIApplication.heldTimers)
      enterWords(app, field, "Typed words")
      holdToTalk(app, field, slide: CGVector(dx: 0, dy: -260))
      app.afterTimers()
      // Read once the field is back from the recording's panel.
      _ = fieldWords(app, field).waitForValue("Typed words", timeout: 5)
      results[field.name] = "\(fieldWords(app, field).value as? String ?? "") · sent [\(sent(app))]"
      app.terminate()
    }
    XCTAssertEqual(results, Dictionary(uniqueKeysWithValues: talkFields.map { ($0.name, "Typed words · sent []") }))
  }

  /// Staying sends once, when the countdown ends, also while Home's tabs change, another field's keyboard opens and closes, and the
  /// chat list opens over the page.
  @MainActor
  func testStayingSendsDictationOnce() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for (name, change) in [("Home", "nothing"), ("Home", "tabs"), ("Chat", "keyboard"), ("Home", "chat list"), ("Chat", "nothing"), ("Task page", "nothing")] {
      let field = talkFields.first { $0.name == name } ?? taskPage
      // The other field is a question's own words, which only a chat's card takes: there it's opened first, and its keyboard closed.
      let app = openField(change == "keyboard" ? talkFields.first { $0.name == "Own words" } ?? field : field, more: XCUIApplication.heldTimers)
      if change == "keyboard" {
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
        app.hideKeyboard()
      }
      holdToTalk(app, field)
      XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 5), "\(name), \(change)")
      switch change {
      case "tabs":
        for tab in ["Today", "Finished", "Decide"] {
          app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", tab)).firstMatch.tapWhenStill()
        }
      case "keyboard":
        // The box hides while another field is typed in. Talking in the chat's message keeps the chat's end in view, which on a small
        // screen leaves the question's field above the page, where XCTest can't scroll to it: the page is dragged down to it first,
        // once it has stopped moving there.
        taskWords(app).waitUntilStill()
        for _ in 0 ..< 4 where !taskWords(app).isHittable {
          drag(app, from: 0.3, to: 0.6)
          taskWords(app).settles()
        }
        taskWords(app).tapWhenStill()
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
        app.hideKeyboard()
      case "chat list":
        openChats(app)
      default: break
      }
      // The countdown ends only now, after every change.
      app.endTimers()
      _ = waits(10) { !sent(app).isEmpty }
      app.afterTimers()
      results["\(name), \(change)"] = "[\(sent(app))]\(app.staticTexts["Recording discarded"].exists ? " and discarded" : "")"
      app.terminate()
    }
    XCTAssertEqual(results, results.mapValues { _ in "[What needs me]" })
    XCTAssertEqual(results.count, 6)
  }
}
