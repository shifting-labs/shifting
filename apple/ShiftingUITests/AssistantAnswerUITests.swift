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

/// Answering a question: holding the message, own words by voice, options, and answers that are late or not saved.
final class AssistantAnswerUITests: AssistantTestCase {
  /// With a stand-in for the microphone, holding the message talks. Letting go before the microphone is on says to hold, a
  /// failure under the finger leaves nothing for lifting it to tap, and a tap still types.
  @MainActor
  func testHoldingTheMessageTalksAndNeverTaps() {
    for voice in ["ready", "slow", "fails"] {
      // Review before sending, so the words wait however busy the machine is.
      let app = launch(["--ui-sample", "--ui-voice", voice, "-talkDelay", "<integer>0</integer>"])
      let field = homeField(app)
      XCTAssertTrue(field.waitForExistence(timeout: 10))
      // The slow voice opens 4 seconds in, so its hold lets go first.
      field.press(forDuration: voice == "slow" ? 1.5 : talkHold)
      switch voice {
      case "ready":
        XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 10))
        app.buttons["Don’t send"].tap()
      case "slow":
        XCTAssertTrue(app.staticTexts["Hold to talk"].waitForExistence(timeout: 3))
      default:
        break
      }
      XCTAssertTrue(field.waitForExistence(timeout: 5), voice)
      let typing = XCTNSPredicateExpectation(predicate: NSPredicate(format: "hasKeyboardFocus == true"), object: field)
      typing.isInverted = true
      wait(for: [typing], timeout: 1)
      field.tap()
      wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate(format: "hasKeyboardFocus == true"), object: field)], timeout: 5 * waitScale)
      app.terminate()
    }
  }

  /// Answering a question in your own words by voice: letting go ends the recording, though the keyboard closes and moves the
  /// button from under a finger that itself moves a little. Cancel takes back the words waiting to send.
  @MainActor
  func testAnsweringInYourOwnWordsByVoice() {
    continueAfterFailure = false
    let app = launch(["--ui-sample", "--ui-task", "waitQuestion", "--ui-voice", "ready", "-talkDelay", "<integer>0</integer>"])
    let context = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Context")).firstMatch
    XCTAssertTrue(context.waitForExistence(timeout: 10))
    context.tapWhenStill()
    let open = app.buttons["Answer in your own words"].firstMatch
    open.tapWhenStill()
    let talk = app.buttons["holdToTalk"].firstMatch
    XCTAssertTrue(talk.waitForExistence(timeout: 5))
    let finger = talk.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    finger.press(forDuration: talkHold, thenDragTo: finger.withOffset(CGVector(dx: 3, dy: 0)), withVelocity: .slow, thenHoldForDuration: 0.4)
    let words = app.staticTexts["What needs me"]
    XCTAssertTrue(words.waitForExistence(timeout: 10))
    XCTAssertTrue(talk.exists)
    app.buttons["Cancel"].firstMatch.tap()
    XCTAssertTrue(open.waitForExistence(timeout: 5))
    XCTAssertFalse(words.exists)
  }

  /// Words dictated in your own words never follow an option as a second answer, and don't send once Context has closed over them and
  /// their Cancel. The Mac sleeps, so the card stays and says what was answered; sample data saves no request.
  @MainActor
  func testDictatedWordsNeverFollowAnotherAnswer() {
    continueAfterFailure = false
    for option in [true, false] {
      let name = option ? "option" : "context"
      let app = launch(["--ui-sample", "--ui-task", "waitQuestion", "--ui-link", "asleep", "--ui-voice", "ready", "-talkDelay", "<integer>12</integer>"]
        + XCUIApplication.heldTimers)
      let context = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Context")).firstMatch
      XCTAssertTrue(context.waitForExistence(timeout: 10), name)
      context.tapWhenStill()
      app.buttons["Answer in your own words"].firstMatch.tapWhenStill()
      let talk = app.buttons["holdToTalk"].firstMatch
      XCTAssertTrue(talk.waitForExistence(timeout: 5), name)
      // Own words focus themselves as they open, and the keyboard coming up moves the button: a press while it moves is a scroll.
      XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), name)
      talk.waitUntilStill()
      talk.press(forDuration: talkHold)
      XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 10), name)
      let answered = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", option ? "Answered: cap at 16" : "Cap at 16")).firstMatch
      if option {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Cap at 16")).firstMatch.tapWhenStill()
      } else {
        context.tapWhenStill()
        XCTAssertTrue(app.staticTexts["Recording discarded"].waitForExistence(timeout: 3), name)
      }
      XCTAssertTrue(answered.waitForExistence(timeout: 5), name)
      // Past the end of the countdown.
      let sent = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "What needs me")).firstMatch
      app.endTimers()
      XCTAssertFalse(sent.waitForExistence(timeout: 2), name)
      XCTAssertTrue(answered.exists, name)
      app.terminate()
    }
  }

  /// An option chosen while own words wait to send is the only answer saved, as a real request, and the words go nowhere.
  @MainActor
  func testAnOptionIsTheOnlyAnswerWhileOwnWordsWait() throws {
    continueAfterFailure = false
    let field = try XCTUnwrap(talkFields.first { $0.name == "Own words" })
    let app = openField(field, more: XCUIApplication.heldTimers)
    holdToTalk(app, field)
    XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 10))
    // The recommended option reads ", recommended" after its words.
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Only the 4 recent tables")).firstMatch.tapWhenStill()
    XCTAssertTrue(waits(10) { !sent(app).isEmpty })
    // Past the end of the countdown.
    app.afterTimers()
    XCTAssertEqual(sent(app), "choice.0")
  }

  /// An answer still on its way once its Mac's day has passed says so on Home, and its Cancel there takes the answer back.
  @MainActor
  func testALateAnswersCancelOnHomeTakesItBack() throws {
    continueAfterFailure = false
    let field = try XCTUnwrap(talkFields.first { $0.name == "Own words" })
    let app = openField(field, more: ["--assistant-ui-late"])
    // The recommended option reads ", recommended" after its words.
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Only the 4 recent tables")).firstMatch.tapWhenStill()
    XCTAssertTrue(waits(10) { sent(app) == "choice.0" })
    app.buttons["Back to Home"].firstMatch.tapWhenStill()
    // In its first minute an answer on its way is in the header's Sending; after that its card says it's still on its way.
    XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Sending")).firstMatch.waitForExistence(timeout: 5))
    // A late answer's card, with its Cancel, is under Decide.
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Decide")).firstMatch.tapWhenStill()
    let late = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "Still on its way: Only the 4 recent tables")).firstMatch
    XCTAssertTrue(late.waitForExistence(timeout: 75))
    app.buttons["Cancel"].firstMatch.tapWhenStill()
    XCTAssertTrue(waits(10) { sent(app).isEmpty })
    XCTAssertTrue(waits(10) { !late.exists })
  }

  /// Own words whose answer couldn't be saved are still their question's, exactly as they were, typed or dictated, whether its card
  /// stayed, as with its Mac asleep, or went while they were sent. Saved ones aren't back once they're cancelled.
  @MainActor
  func testOwnWordsComeBackWhenTheirAnswerIsntSaved() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for (name, words, more) in [("typed", " Own answer ", ["--assistant-ui-asleep", "--assistant-ui-sends", "fails"]),
                                ("dictated", "What needs me", ["--assistant-ui-asleep", "--assistant-ui-sends", "fails"]),
                                ("saved, then cancelled", "Own answer", ["--assistant-ui-asleep", "--assistant-ui-sends", "slow"]),
                                ("online", "Own answer", ["--assistant-ui-sends", "fails"])]
    {
      let app = launch(["--assistant-ui-fixture", "question", "--ui-voice", "ready", "-talkDelay", "<integer>3</integer>"] + more)
      XCTAssertTrue(app.buttons["Chats"].firstMatch.waitForExistence(timeout: 15), name)
      app.buttons["Chats"].firstMatch.tap()
      app.buttons["Example conversation, Fixture Mac"].firstMatch.tapWhenStill()
      openOwnWords(app, name)
      if name == "dictated" {
        holdInTaskField(app, name)
      } else {
        type(words, app, name)
        sendFromField(app, name)
      }
      // Its card shows that it waits, or goes, until it's saved or can't be.
      let context = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Context")).firstMatch
      XCTAssertTrue(waits(10) { !context.exists }, name)
      if name == "saved, then cancelled" {
        XCTAssertTrue(waits(20) { sent(app) == "Own answer" }, name)
        app.buttons["Cancel"].firstMatch.tapWhenStill()
      }
      XCTAssertTrue(context.waitForExistence(timeout: 20), "\(name): the card is back")
      let saved = sent(app)
      openOwnWords(app, name)
      results[name] = "\(taskWords(app).value as? String ?? "") · sent [\(saved)]"
      app.terminate()
    }
    XCTAssertEqual(results, ["typed": " Own answer  · sent []", "dictated": "What needs me · sent []", "saved, then cancelled": "Your answer · sent []",
                             "online": "Own answer · sent []"])
  }
}
