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

/// New task and Start: closing them or switching Mac or repository while they talk, a hold that closes the keyboard, and Start's title.
final class AssistantNewTaskUITests: AssistantTestCase {
  /// Start, whose words are its issue's title, on sample data, which sends nothing: sliding away leaves them, dictated ones join them,
  /// nothing goes after any countdown, and it needs its own tap.
  @MainActor
  func testDictatedWordsJoinTheTitleInStart() {
    continueAfterFailure = false
    let app = launch(["--ui-sample", "--ui-voice", "ready", "-talkDelay", "<integer>3</integer>"] + XCUIApplication.heldTimers)
    app.showArea("work")
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Issues")).firstMatch.tapWhenStill()
    let issue = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Show an estimated delivery date")).firstMatch
    XCTAssertTrue(issue.waitForExistence(timeout: 5))
    issue.tapWhenStill()
    app.buttons["Start task"].firstMatch.tapWhenStill()
    let start = app.buttons["Start on Studio Mac"]
    XCTAssertTrue(start.waitForExistence(timeout: 5))
    let prompt = app.textInput("Prompt")
    XCTAssertTrue(prompt.waitForValue(startingWith: "Show an estimated delivery date", timeout: 5), prompt.value as? String ?? "")
    let title = prompt.value as? String ?? ""
    // What the sheet says it starts.
    let shown = app.staticTexts.matching(NSPredicate(format: "label ENDSWITH %@", " · Show an estimated delivery date in the cart")).firstMatch
    XCTAssertTrue(shown.waitForExistence(timeout: 5))
    let item = shown.label
    let talk = app.buttons["holdToTalk"].firstMatch
    talk.waitUntilStill()
    let finger = talk.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    finger.press(forDuration: talkHold, thenDragTo: finger.withOffset(CGVector(dx: 0, dy: -260)), withVelocity: .slow, thenHoldForDuration: 0.4)
    app.afterTimers()
    XCTAssertTrue(prompt.waitForValue(title, timeout: 5), "slid away: \(prompt.value as? String ?? "")")
    finger.press(forDuration: talkHold, thenDragTo: finger.withOffset(CGVector(dx: 3, dy: 0)), withVelocity: .slow, thenHoldForDuration: 0.4)
    XCTAssertTrue(waits(5) { prompt.value as? String == "\(title) What needs me" }, prompt.value as? String ?? "")
    // Its timers ended already, so a countdown would have gone at once.
    XCTAssertFalse(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 2), "Started by itself")
    XCTAssertTrue(prompt.waitForValue("\(title) What needs me", timeout: 5), prompt.value as? String ?? "")
    XCTAssertEqual(shown.label, item)
    start.tapWhenStill()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
    XCTAssertTrue(start.waitForNonExistence(timeout: 5))
  }

  /// Closing New task, by a tap outside or a swipe down, or choosing another repository there, also when the first is chosen again,
  /// drops what it heard, while it hears its words and as they count down. No task starts: nothing is saved to send.
  @MainActor
  func testLeavingNewTaskStartsNothing() {
    continueAfterFailure = false
    let newTask = talkFields[0]
    var results: [String: String] = [:]
    for way in ["outside", "swipe", "repository", "repository and back"] {
      for (voice, sign) in [("late", "Transcribing"), ("ready", "What needs me")] {
        let app = openField(newTask, voice: voice, more: XCUIApplication.heldTimers)
        holdToTalk(app, newTask)
        XCTAssertTrue(app.staticTexts[sign].waitForExistence(timeout: 5), "\(way), \(sign)")
        switch way {
        // Below the fixture's badge, whose top 92 points the backdrop doesn't reach, and above the sheet.
        case "outside": app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.2)).tap()
        case "swipe":
          let title = app.staticTexts["New task"].firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
          title.press(forDuration: 0.05, thenDragTo: title.withOffset(CGVector(dx: 0, dy: 300)))
        default:
          app.buttons["sample/other"].firstMatch.tapWhenStill()
          if way == "repository and back" {
            app.buttons["sample/app"].firstMatch.tapWhenStill()
          }
        }
        if ["outside", "swipe"].contains(way) {
          XCTAssertTrue(app.buttons[newTask.send].waitForNonExistence(timeout: 5), "\(way), \(sign): still open")
        }
        app.afterTimers()
        results["\(way), \(sign)"] = sent(app)
        app.terminate()
      }
    }
    XCTAssertEqual(results, results.mapValues { _ in "" })
    XCTAssertEqual(results.count, 8)
  }

  /// Switching Mac in New task and on Home, and closing Start, drop what was heard, while it hears its words and as they count down.
  /// Sample data sends nothing, and says so for each try.
  @MainActor
  func testSwitchingMacOrClosingStartTriesNothing() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for place in ["New task", "Home", "Start"] {
      for (voice, sign) in [("late", "Transcribing"), ("ready", "What needs me")] {
        // Its lines stay until the next, as a slow look can outlast one.
        let app = launch(["--ui-sample", "--ui-voice", voice, "-talkDelay", "<integer>12</integer>", "--ui-toasts-stay"] + XCUIApplication.heldTimers)
        let name = "\(place), \(sign)"
        XCTAssertTrue(homeField(app).waitForExistence(timeout: 15), name)
        var finger = homeField(app).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        switch place {
        case "New task":
          app.buttons["New task, attach, choose Mac"].tapWhenStill()
          app.buttons["New task"].firstMatch.tapWhenStill()
        case "Start":
          app.showArea("work")
          app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Issues")).firstMatch.tapWhenStill()
          app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Show an estimated delivery date")).firstMatch.tapWhenStill()
          app.buttons["Start task"].firstMatch.tapWhenStill()
          XCTAssertTrue(app.buttons["Start on Studio Mac"].waitForExistence(timeout: 5), name)
          // Its words start as the issue's title; only an empty field counts down.
          let prompt = app.textInput("Prompt")
          _ = prompt.waitForValue(startingWith: "Show an estimated delivery date", timeout: 5)
          // From its end, as a tap in the middle leaves the caret before the title and the deletes take nothing.
          prompt.coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.25)).tap()
          prompt.typeWhenFocused(String(repeating: XCUIKeyboardKey.delete.rawValue, count: (prompt.value as? String)?.count ?? 0))
        default: break
        }
        if place != "Home" {
          let talk = app.buttons["holdToTalk"].firstMatch
          XCTAssertTrue(talk.waitForExistence(timeout: 5), name)
          talk.waitUntilStill()
          finger = talk.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        }
        finger.press(forDuration: talkHold, thenDragTo: finger.withOffset(CGVector(dx: 3, dy: 0)), withVelocity: .slow, thenHoldForDuration: 0.4)
        XCTAssertTrue(app.staticTexts[sign].waitForExistence(timeout: 5), name)
        switch place {
        case "New task":
          let travel = lastHittable(app.buttons.matching(NSPredicate(format: "label == %@", "Travel Mac")))
          XCTAssertNotNil(travel, name)
          travel?.tapWhenStill()
        case "Home":
          app.buttons["New task, attach, choose Mac"].tapWhenStill()
          app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Choose Mac")).firstMatch.tapWhenStill()
          app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@ AND (label CONTAINS %@ OR label CONTAINS %@)", "Travel Mac", "Wi-Fi link", "iCloud")).firstMatch
            .tapWhenStill()
        default: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.08)).tap()
        }
        app.endTimers()
        let tried = app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 2)
        var words = ""
        if place == "Home" {
          XCTAssertTrue(waits(5) { homeField(app).placeholderValue == "Ask Travel Mac" }, name)
          words = homeField(app).value as? String == "What needs me" ? ", in the other Mac's draft" : ""
        } else if place == "New task" {
          XCTAssertTrue(tried || app.buttons["Start on Travel Mac"].waitForExistence(timeout: 5), name)
        }
        results[name] = (tried ? "tried" : "nothing") + words
        app.terminate()
      }
    }
    XCTAssertEqual(results, results.mapValues { _ in "nothing" })
    XCTAssertEqual(results.count, 6)
  }

  /// A hold from New task's typing, which closes the keyboard and moves its button from under the finger, isn't a close.
  @MainActor
  func testAHoldThatClosesTheKeyboardIsKept() {
    let newTask = talkFields[0]
    let app = openField(newTask, delay: 10)
    fieldWords(app, newTask).tapWhenStill()
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
    app.buttons["holdToTalk"].firstMatch.waitUntilStill()
    let before = app.buttons["holdToTalk"].firstMatch.frame.minY
    holdToTalk(app, newTask)
    XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 5))
    XCTAssertTrue(waits(5) { app.buttons["holdToTalk"].firstMatch.frame.minY != before }, "the button didn't move")
    XCTAssertTrue(app.staticTexts["Recording discarded"].waitForNonExistence(timeout: 5))
  }
}
