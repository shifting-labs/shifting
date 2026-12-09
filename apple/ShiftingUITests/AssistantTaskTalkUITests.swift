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

/// Talking in Guide and Continue: their own buttons, typed and dictated words together, and leaving while words count down.
final class AssistantTaskTalkUITests: AssistantTestCase {
  /// Cancel in Guide and in Continue takes back the words waiting to send to a task, so none are there when it opens again.
  @MainActor
  func testCancelTakesBackWordsForATask() {
    continueAfterFailure = false
    for (screen, chat, label) in [("chat", nil, "Guide"), ("drawer", "Flaky date picker, Travel Mac", "Continue this work")] as [(String, String?, String)] {
      let app = launch(["--ui-sample", "--ui-screen", screen, "--ui-voice", "ready", "-talkDelay", "<integer>0</integer>"])
      if let chat {
        app.buttons[chat].firstMatch.tapWhenStill()
      }
      let open = app.buttons[label].firstMatch
      XCTAssertTrue(open.waitForExistence(timeout: 10), label)
      open.tapWhenStill()
      let talk = app.buttons["holdToTalk"].firstMatch
      holdInTaskField(app, label)
      let words = app.staticTexts["What needs me"]
      XCTAssertTrue(words.waitForExistence(timeout: 10), label)
      XCTAssertTrue(homeField(app).waitForExistence(timeout: 5), "\(label): the chat's message isn't the one talking")
      app.buttons["Cancel"].firstMatch.tapWhenStill()
      open.tapWhenStill()
      XCTAssertTrue(talk.waitForExistence(timeout: 5), label)
      XCTAssertTrue(words.waitForNonExistence(timeout: 5), label)
      app.terminate()
    }
  }

  /// With words typed in Guide or Continue, what is said there joins them, so a real saved request has both, once: nothing goes by
  /// itself, and Send, the only way left, sends one message.
  @MainActor
  func testTypedAndDictatedWordsNeverBothGo() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for (scenario, label) in taskFields {
      let app = openTaskField(scenario, label, delay: 10, more: XCUIApplication.heldTimers)
      type("Typed words", app, label)
      holdInTaskField(app, label)
      let discarded = app.staticTexts["Recording discarded"]
      _ = waits(5) { taskWords(app).exists && taskWords(app).value as? String == "Typed words What needs me" || discarded.exists }
      guard !discarded.exists else {
        results[label] = "Recording discarded"
        app.terminate()
        continue
      }
      // Past where a countdown would have ended.
      app.afterTimers()
      let alone = sent(app)
      let send = app.buttons["sendTyped"].firstMatch
      if send.exists {
        showTaskButtons(app, label)
        send.doubleTap()
      }
      _ = waits(10) { !sent(app).isEmpty }
      app.afterTimers()
      results[label] = "by itself [\(alone)] · then [\(sent(app))]"
      app.terminate()
    }
    let expected = "by itself [] · then [Typed words What needs me]"
    XCTAssertEqual(results, ["Guide": expected, "Continue this work": expected])
  }

  /// Once typed words are on their way from Guide or Continue, what is said meanwhile doesn't go by itself: not after they went and
  /// the field closed, nor after they failed, when they come back. Send tapped twice sends once.
  @MainActor
  func testASendEndsWhatWasSaidMeanwhile() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for (scenario, label) in taskFields {
      for sends in ["slow", "fails"] {
        // Its send is held until what was said meanwhile has been looked at, however long that takes.
        let held = UUID().uuidString
        let app = openTaskField(scenario, label, delay: 12, more: ["--assistant-ui-sends", sends, "--assistant-ui-release", held] + XCUIApplication.heldTimers)
        type("Typed words", app, label)
        // With the keyboard up, the chat's message covers Hold to talk.
        app.hideKeyboard()
        showTaskButtons(app, label)
        let send = app.buttons["sendTyped"].firstMatch
        send.doubleTap()
        XCTAssertTrue(waits(3) { !send.exists }, "\(label) \(sends): the typed words left the field")
        XCTAssertTrue(app.buttons["holdToTalk"].firstMatch.waitForExistence(timeout: 5), "\(label) \(sends): the field is still open")
        holdInTaskField(app, label)
        XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 10), "\(label) \(sends): heard before the send is over")
        XCTAssertEqual(sent(app), "", "\(label) \(sends): heard before the send is over")
        letGo(held)
        // Past the send, then past where the countdown would have ended and its own send too.
        _ = waits(10) { !app.buttons["holdToTalk"].exists || (try? taskWords(app).snapshot())?.value as? String == "Typed words" }
        app.afterTimers()
        let open = app.buttons["holdToTalk"].exists
        results["\(label), \(sends)"] = "\(sent(app)) · \(open ? taskWords(app).value as? String ?? "" : "closed")"
        app.terminate()
      }
    }
    XCTAssertEqual(results, ["Guide, slow": "Typed words · closed", "Guide, fails": " · Typed words",
                             "Continue this work, slow": "Typed words · closed", "Continue this work, fails": " · Typed words"])
  }

  /// Going back from Guide or Continue while its words count down drops them.
  @MainActor
  func testGoingBackDropsWhatATaskFieldHeard() {
    XCTAssertEqual(heardThenLeft { app in app.buttons["Back to Home"].firstMatch.tapWhenStill() }, ["Guide": "", "Continue this work": ""])
  }

  /// Leaving the app while Guide's or Continue's words count down drops them, also once it's open again.
  @MainActor
  func testLeavingTheAppDropsWhatATaskFieldHeard() {
    XCTAssertEqual(heardThenLeft { app in
      XCUIDevice.shared.press(.home)
      XCTAssertTrue(waits(5) { app.state != .runningForeground })
      app.activate()
    }, ["Guide": "", "Continue this work": ""])
  }

  /// While Guide or Continue talks, its own buttons work: Don't send drops the words said, its Send, as the countdown is about to end,
  /// sends them once, and Edit takes them. Nothing is offered beside Transcribing, and typed words are back after it.
  @MainActor
  func testATaskFieldsOwnButtonsWorkWhileItTalks() {
    continueAfterFailure = false
    for (scenario, label) in taskFields {
      // The countdown waits for the test, so its Send can be tapped while it counts however slow the machine.
      var app = openTaskField(scenario, label, delay: 12, more: XCUIApplication.heldTimers)
      holdInTaskField(app, label)
      app.buttons["Don’t send"].firstMatch.tapWhenStill()
      XCTAssertTrue(waits(5) { taskWords(app).exists && !app.staticTexts["What needs me"].exists && !app.buttons["sendTyped"].exists }, label)
      XCTAssertEqual(sent(app), "", label)
      holdInTaskField(app, label)
      let counting = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Sending in")).firstMatch
      XCTAssertTrue(counting.waitForExistence(timeout: 20), label)
      app.buttons.matching(NSPredicate(format: "label == %@ AND identifier != %@", "Send", "sendTyped")).firstMatch.tapWhenStill()
      XCTAssertTrue(waits(5) { sent(app) == "What needs me" }, label)
      // With its countdown over too, it went once.
      app.afterTimers()
      XCTAssertEqual(sent(app), "What needs me", label)
      app.terminate()

      // Its countdown waits for Edit, however long the look before the tap takes.
      app = openTaskField(scenario, label, delay: 12, more: XCUIApplication.heldTimers)
      holdInTaskField(app, label)
      app.buttons["Edit"].firstMatch.tapWhenStill()
      XCTAssertTrue(waits(5) { taskWords(app).value as? String == "What needs me" }, label)
      XCTAssertEqual(sent(app), "", label)
      app.terminate()

      app = openTaskField(scenario, label, delay: 12, voice: "silent")
      type("Typed words", app, label)
      holdInTaskField(app, label)
      XCTAssertTrue(app.staticTexts["Transcribing"].waitForExistence(timeout: 3), label)
      XCTAssertTrue(app.buttons["sendTyped"].waitForNonExistence(timeout: 5), "\(label): Send while transcribing")
      XCTAssertTrue(app.buttons["sendTyped"].waitForExistence(timeout: 10), label)
      XCTAssertTrue(taskWords(app).waitForValue("Typed words", timeout: 5), label)
      XCTAssertEqual(sent(app), "", label)
      app.terminate()
    }
  }
}
