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

/// Continue's suggestions: off while the field has words or a message is on its way, and each goes once.
final class AssistantSuggestionUITests: AssistantTestCase {
  /// One of Continue's suggestions tapped twice while its send is slow goes once. Chosen again after that send went, it goes again;
  /// after it failed, its text is in the field, so it goes again only once that's empty.
  @MainActor
  func testASuggestionTappedTwiceGoesOnce() {
    continueAfterFailure = false
    var app = openTaskField("continue", "Continue this work", delay: 12, more: ["--assistant-ui-sends", "slow"] + XCUIApplication.heldTimers)
    let suggestion = app.buttons["Add tests"].firstMatch
    XCTAssertTrue(suggestion.waitForExistence(timeout: 5))
    showTaskButtons(app, "Continue this work")
    let middle = suggestion.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    middle.tap()
    middle.tap()
    XCTAssertTrue(suggestion.waitForExistence(timeout: 5))
    XCTAssertEqual(sent(app), "", "both taps before the first was sent")
    app.endTimers()
    XCTAssertTrue(waits(10) { !sent(app).isEmpty })
    app.afterTimers()
    XCTAssertEqual(sent(app), "Add tests")
    app.buttons["Continue this work"].firstMatch.tapWhenStill()
    XCTAssertTrue(suggestion.waitForExistence(timeout: 5))
    suggestion.tapWhenStill()
    XCTAssertTrue(waits(20) { sent(app) == "Add tests | Add tests" }, sent(app))
    app.terminate()

    // On real time: a second try is caught on its way after the first failed.
    app = openTaskField("continue", "Continue this work", delay: 12, more: ["--assistant-ui-sends", "fails"])
    let again = app.buttons["Add tests"].firstMatch
    XCTAssertTrue(again.waitForExistence(timeout: 5))
    // It's in the field once it failed, and the field is empty while it's on its way.
    again.tapWhenStill()
    XCTAssertTrue(waits(20) { taskWords(app).value as? String == "Add tests" }, "the first failed")
    XCTAssertTrue(waits(5) { !again.isEnabled })
    tapMiddle(again)
    _ = waits(5) { false }
    XCTAssertEqual(taskWords(app).value as? String, "Add tests", "a tap while it's off changes nothing")
    emptyField(app)
    XCTAssertTrue(waits(5) { again.isEnabled }, "emptied")
    again.tapWhenStill()
    XCTAssertTrue(waits(5) { taskWords(app).value as? String != "Add tests" && !again.isEnabled }, "a second try starts")
    XCTAssertTrue(waits(20) { taskWords(app).value as? String == "Add tests" }, "and fails too")
    XCTAssertEqual(sent(app), "")
  }

  /// Continue's suggestions are off while its field has words, which a tap on one would clear, and then a tap changes nothing. They're
  /// on again once it's empty or has only spaces, and never move.
  @MainActor
  func testSuggestionsAreOffWhileTheFieldHasWords() {
    continueAfterFailure = false
    let app = openTaskField("continue", "Continue this work", delay: 12)
    let suggestions = ["Add tests", "Update the docs"].map { app.buttons[$0].firstMatch }
    XCTAssertTrue(suggestions[0].waitForExistence(timeout: 5))
    XCTAssertEqual(suggestions.map(\.isEnabled), [true, true], "empty")
    taskWords(app).tapWhenStill()
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
    _ = waits(1.5) { false }
    let frames = suggestions.map(\.frame)
    taskWords(app).typeText("Typed words")
    _ = waits(1.5) { false }
    XCTAssertEqual(suggestions.map(\.isEnabled), [false, false], "typed")
    for (before, now) in zip(frames, suggestions.map(\.frame)) {
      XCTAssertEqual(before.minY, now.minY, accuracy: 0.5)
      XCTAssertEqual(before.height, now.height, accuracy: 0.5)
      XCTAssertEqual(before.width, now.width, accuracy: 0.5)
    }
    for suggestion in suggestions {
      tapMiddle(suggestion)
      _ = waits(2) { false }
      XCTAssertEqual(taskWords(app).value as? String, "Typed words", suggestion.label)
    }
    XCTAssertEqual(sent(app), "")
    emptyField(app)
    XCTAssertTrue(waits(5) { suggestions.allSatisfy(\.isEnabled) }, "emptied")
    taskWords(app).typeText("  ")
    _ = waits(1) { false }
    XCTAssertEqual(suggestions.map(\.isEnabled), [true, true], "only spaces")
    tapMiddle(suggestions[0])
    XCTAssertTrue(waits(10) { !sent(app).isEmpty })
    _ = waits(3) { false }
    XCTAssertEqual(sent(app), "Add tests")
  }

  /// While a message is on its way, typed, dictated or itself a suggestion, the suggestions are off and no other goes. If it fails, its
  /// words are back and they stay off, and a tap on one still changes nothing.
  @MainActor
  func testNoSuggestionGoesWhileAMessageIsOnItsWay() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    var expected: [String: String] = [:]
    for (way, words) in [("typed", "Typed words"), ("dictated", "What needs me"), ("suggestion", "Add tests")] {
      for sends in ["slow", "fails"] {
        let name = "\(way), \(sends)"
        // A dictated message is caught on its way once its countdown ended by itself, so it runs on real time.
        let app = openTaskField("continue", "Continue this work", delay: 3, more: ["--assistant-ui-sends", sends] + (way == "dictated" ? [] : XCUIApplication.heldTimers))
        let other = app.buttons["Update the docs"].firstMatch
        XCTAssertTrue(other.waitForExistence(timeout: 5), name)
        switch way {
        case "typed":
          type(words, app, name)
          sendFromField(app, name)
        case "dictated":
          holdInTaskField(app, name)
          XCTAssertTrue(app.staticTexts[words].waitForExistence(timeout: 10), name)
          XCTAssertTrue(waits(5) { !app.staticTexts[words].exists && other.exists }, "\(name): its countdown ended")
        default:
          tapMiddle(app.buttons[words].firstMatch)
        }
        XCTAssertTrue(waits(3) { taskWords(app).value as? String != words }, "\(name): on its way")
        let during = other.isEnabled ? "on" : "off"
        tapMiddle(other)
        if way == "dictated" {
          _ = waits(14) { false }
        } else {
          app.endTimers()
          _ = waits(10) { !app.buttons["holdToTalk"].exists || (try? taskWords(app).snapshot())?.value as? String == words }
          app.afterTimers()
        }
        var after = "closed"
        if app.buttons["holdToTalk"].exists {
          after = "\(taskWords(app).value as? String ?? ""), \(other.isEnabled ? "on" : "off")"
          tapMiddle(other)
          _ = waits(3) { false }
          after += ", still \(taskWords(app).value as? String ?? "")"
        }
        results[name] = "\(during) · then \(after), sent [\(sent(app))]"
        expected[name] = "off · then \(sends == "slow" ? "closed, sent [\(words)]" : "\(words), off, still \(words), sent []")"
        app.terminate()
      }
    }
    XCTAssertEqual(results, expected)
  }

  /// With dictated words in Continue's field, joined to typed ones or put there by Edit, its suggestions are off and a tap on one
  /// changes nothing, whatever the Voice delay. Send then sends the words once.
  @MainActor
  func testSuggestionsAreOffWithDictatedWords() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    var expected: [String: String] = [:]
    for (delay, typed) in [(12, true), (0, true), (12, false), (0, false)] {
      let name = "delay \(delay), \(typed ? "joined" : "Edit")"
      let words = typed ? "Typed words What needs me" : "What needs me"
      let app = openTaskField("continue", "Continue this work", delay: delay)
      if typed {
        type("Typed words", app, name)
      }
      holdInTaskField(app, name)
      if !typed {
        app.buttons["Edit"].firstMatch.tapWhenStill()
      }
      XCTAssertTrue(waits(5) { taskWords(app).exists && taskWords(app).value as? String == words }, name)
      let suggestion = app.buttons["Add tests"].firstMatch
      XCTAssertTrue(suggestion.waitForExistence(timeout: 3), name)
      let state = suggestion.isEnabled ? "on" : "off"
      tapMiddle(suggestion)
      _ = waits(3) { false }
      let kept = taskWords(app).value as? String ?? "closed"
      let early = sent(app)
      if app.keyboards.firstMatch.exists {
        app.hideKeyboard()
      }
      showTaskButtons(app, name)
      app.buttons["sendTyped"].firstMatch.tapWhenStill()
      _ = waits(10) { !sent(app).isEmpty }
      _ = waits(4) { false }
      results[name] = "\(state) · \(kept), sent [\(early)] · then sent [\(sent(app))]"
      expected[name] = "off · \(words), sent [] · then sent [\(words)]"
      app.terminate()
    }
    XCTAssertEqual(results, expected)
  }
}
