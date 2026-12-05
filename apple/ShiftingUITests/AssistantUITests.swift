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

final class AssistantUITests: XCTestCase {
  private let darkLarge = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]

  @MainActor
  func testSampleHomeDrawerAndChatInLightAndDarkLargeText() {
    continueAfterFailure = false
    for dark in [false, true] {
      let app = launch(["--ui-sample", "--ui-design-capture"] + (dark ? darkLarge : []))
      let suffix = dark ? "Dark · Large text" : "Light"
      XCTAssertTrue(app.areas.waitForExistence(timeout: 10))
      XCTAssertTrue(decideTab(app).waitForExistence(timeout: 5))
      capture("Assistant home · \(suffix)")

      app.buttons["Chats"].firstMatch.tap()
      XCTAssertTrue(app.buttons["New chat"].waitForExistence(timeout: 5))
      capture("Chats · \(suffix)")
      app.buttons["Webhook retries, Studio Mac"].tap()
      XCTAssertTrue(app.staticTexts["Webhook retries"].waitForExistence(timeout: 5))
      XCTAssertFalse(app.areas.exists, "A conversation hides the areas")
      capture("Conversation · \(suffix)")
      app.buttons["Back to Home"].firstMatch.tap()
      XCTAssertTrue(app.areas.waitForExistence(timeout: 5))
      app.terminate()
    }
  }

  @MainActor
  func testComposerKeepsEachMacsDraft() {
    continueAfterFailure = false
    let app = launch(["--ui-sample"])
    let field = homeField(app)
    XCTAssertTrue(field.waitForExistence(timeout: 10))
    XCTAssertEqual(field.placeholderValue, "Ask Studio Mac")
    // "+" offers New task, the "@" shortcuts and, with two Macs, Choose Mac.
    func choose(_ name: String) {
      app.buttons["New task, attach, choose Mac"].tap()
      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Choose Mac")).firstMatch.tapWhenStill()
      // The sheet's row says how the Mac is reached; the header's Mac button is only its name.
      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@ AND (label CONTAINS %@ OR label CONTAINS %@)", name, "Wi-Fi link", "iCloud")).firstMatch.tapWhenStill()
    }
    field.tap()
    field.typeText("Keep this draft")
    choose("Travel Mac")
    XCTAssertTrue(homeField(app).waitForExistence(timeout: 5))
    XCTAssertNotEqual(homeField(app).value as? String, "Keep this draft")
    XCTAssertEqual(homeField(app).placeholderValue, "Ask Travel Mac")
    choose("Studio Mac")
    XCTAssertEqual(homeField(app).value as? String, "Keep this draft")
  }

  @MainActor
  func testTappingTheTalkButtonExplainsHolding() {
    let app = launch(["--ui-sample", "--ui-screen", "work"])
    app.buttons["New task"].tapWhenStill()
    let talk = app.buttons["Hold to talk"].firstMatch
    XCTAssertTrue(talk.waitForExistence(timeout: 10))
    talk.tap()
    XCTAssertTrue(app.staticTexts["Hold to talk"].waitForExistence(timeout: 3))
  }

  /// With a stand-in for the microphone, holding the message talks. Letting go before the microphone is on says to hold, a
  /// failure under the finger leaves nothing for lifting it to tap, and a tap still types.
  @MainActor
  func testHoldingTheMessageTalksAndNeverTaps() {
    for voice in ["ready", "slow", "fails"] {
      // Review before sending, so the words wait however busy the machine is.
      let app = launch(["--ui-sample", "--ui-voice", voice, "-talkDelay", "<integer>0</integer>"])
      let field = homeField(app)
      XCTAssertTrue(field.waitForExistence(timeout: 10))
      field.press(forDuration: 1.5)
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
      wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate(format: "hasKeyboardFocus == true"), object: field)], timeout: 5)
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
    finger.press(forDuration: 1.2, thenDragTo: finger.withOffset(CGVector(dx: 3, dy: 0)), withVelocity: .slow, thenHoldForDuration: 0.4)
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
      // Long enough to choose first on a busy machine.
      let app = launch(["--ui-sample", "--ui-task", "waitQuestion", "--ui-link", "asleep", "--ui-voice", "ready", "-talkDelay", "<integer>12</integer>"])
      let context = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Context")).firstMatch
      XCTAssertTrue(context.waitForExistence(timeout: 10), name)
      context.tapWhenStill()
      app.buttons["Answer in your own words"].firstMatch.tapWhenStill()
      let talk = app.buttons["holdToTalk"].firstMatch
      XCTAssertTrue(talk.waitForExistence(timeout: 5), name)
      talk.press(forDuration: 1.2)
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
      XCTAssertFalse(sent.waitForExistence(timeout: 14), name)
      XCTAssertTrue(answered.exists, name)
      app.terminate()
    }
  }

  /// An option chosen while own words wait to send is the only answer saved, as a real request, and the words go nowhere.
  @MainActor
  func testAnOptionIsTheOnlyAnswerWhileOwnWordsWait() throws {
    continueAfterFailure = false
    let field = try XCTUnwrap(talkFields.first { $0.name == "Own words" })
    let app = openField(field, delay: 12)
    holdToTalk(app, field)
    XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 10))
    // The recommended option reads ", recommended" after its words.
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Only the 4 recent tables")).firstMatch.tapWhenStill()
    XCTAssertTrue(waits(10) { !sent(app).isEmpty })
    // Past the end of the countdown.
    _ = waits(18) { false }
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

  /// The keyboard's Send key sends once and empties the field at once, wherever it sends, and pressed again it sends nothing more. Words
  /// that fail to send are back exactly, without the key's new line. Home's and a chat's field is empty once they went, also when the
  /// user comes back to it.
  @MainActor
  func testTheSendKeySendsOnceAndEmptiesTheField() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    var expected: [String: String] = [:]
    let words = "Typed words"
    let empty = ["", "Guide this task", "Continue this work", "Your answer", "Ask Fixture Mac", "Follow up", "Message the task"]
    for name in ["Guide", "Continue", "Chat", "Task page", "Home", "Own words"] {
      for sends in ["slow", "fails"] {
        let key = "\(name), \(sends)"
        let app = openForSendKey(name, ["--assistant-ui-sends", sends])
        func box() -> XCUIElement {
          ["Guide", "Continue", "Own words"].contains(name) ? taskWords(app) : homeField(app)
        }
        func shows() -> String {
          guard box().exists else { return "closed" }
          let value = box().value as? String ?? ""
          return empty.contains(value) ? "empty" : value.replacingOccurrences(of: "\n", with: "⏎")
        }
        XCTAssertTrue(box().waitForExistence(timeout: 10), key)
        // Guide's field focuses itself as it opens, and a tap in that moment can close it.
        if name != "Guide" {
          box().tap()
        }
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), key)
        box().typeText(words)
        app.keyboards.buttons["Send"].firstMatch.tap()
        _ = waits(1) { false }
        let first = name == "Own words" ? "closed" : shows()
        if app.keyboards.buttons["Send"].exists {
          app.keyboards.buttons["Send"].firstMatch.tap()
        }
        let early = sent(app)
        _ = waits(16) { false }
        if name == "Own words", sends == "fails" {
          openOwnWords(app, key)
        }
        var after = name == "Own words" && sends == "slow" ? "closed" : shows()
        if name == "Home", sends == "slow" {
          app.buttons["Back to Home"].firstMatch.tap()
          XCTAssertTrue(app.buttons["Chats"].firstMatch.waitForExistence(timeout: 5), key)
          after += ", Home \(shows())"
        }
        results[key] = "\(first), sent [\(early)] · then \(after), sent [\(sent(app))]"
        let gone = ["Guide", "Continue", "Own words"].contains(name) ? "closed" : name == "Home" ? "empty, Home empty" : "empty"
        expected[key] = "\(name == "Own words" ? "closed" : "empty"), sent [] · then \(sends == "slow" ? "\(gone), sent [\(words)]" : "\(words), sent []")"
        app.terminate()
      }
    }
    XCTAssertEqual(results, expected)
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
      XCTAssertTrue(homeField(app).exists, "\(label): the chat's message isn't the one talking")
      app.buttons["Cancel"].firstMatch.tap()
      open.tapWhenStill()
      XCTAssertTrue(talk.waitForExistence(timeout: 5), label)
      XCTAssertFalse(words.exists, label)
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
      let app = openTaskField(scenario, label, delay: 10)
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
      _ = waits(16) { false }
      let alone = sent(app)
      let send = app.buttons["sendTyped"].firstMatch
      if send.exists {
        showTaskButtons(app, label)
        send.doubleTap()
      }
      _ = waits(10) { !sent(app).isEmpty }
      _ = waits(14) { false }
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
        let app = openTaskField(scenario, label, delay: 12, more: ["--assistant-ui-sends", sends])
        type("Typed words", app, label)
        // With the keyboard up, the chat's message covers Hold to talk.
        app.hideKeyboard()
        showTaskButtons(app, label)
        let send = app.buttons["sendTyped"].firstMatch
        send.doubleTap()
        XCTAssertTrue(waits(3) { !send.exists }, "\(label) \(sends): the typed words left the field")
        XCTAssertTrue(app.buttons["holdToTalk"].firstMatch.exists, "\(label) \(sends): the field is still open")
        holdInTaskField(app, label)
        XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 3), "\(label) \(sends): heard before the send is over")
        XCTAssertEqual(sent(app), "", "\(label) \(sends): heard before the send is over")
        // Past the send, and past where the countdown would have ended and its own send too.
        _ = waits(28) { false }
        let open = app.buttons["holdToTalk"].exists
        results["\(label), \(sends)"] = "\(sent(app)) · \(open ? taskWords(app).value as? String ?? "" : "closed")"
        app.terminate()
      }
    }
    XCTAssertEqual(results, ["Guide, slow": "Typed words · closed", "Guide, fails": " · Typed words",
                             "Continue this work, slow": "Typed words · closed", "Continue this work, fails": " · Typed words"])
  }

  /// A message sent from Guide or Continue keeps its field open while it's on its way, also when the keyboard closes over the field,
  /// which is empty by then. One that fails is there again, word for word.
  @MainActor
  func testAFieldStaysOpenUntilItsFailedMessageIsBack() {
    XCTAssertEqual(sentThenKeyboardClosed("fails"), expected { "open, sent [] · then \($0), sent []" })
  }

  /// Once its message went, the field closes, and one request was saved.
  @MainActor
  func testAFieldClosesOnceItsMessageWent() {
    XCTAssertEqual(sentThenKeyboardClosed("slow"), expected { "open, sent [] · then closed, sent [\($0)]" })
  }

  /// Cancel closes a field while its message is on its way. That goes or fails as it would have, and the field stays closed.
  @MainActor
  func testCancelClosesAFieldWhileItsMessageIsOnItsWay() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for (scenario, label) in taskFields {
      for sends in ["slow", "fails"] {
        let app = openTaskField(scenario, label, delay: 12, more: ["--assistant-ui-sends", sends])
        type("Typed words", app, label)
        sendFromField(app, label)
        app.buttons["Cancel"].firstMatch.tap()
        XCTAssertTrue(app.buttons["holdToTalk"].firstMatch.waitForNonExistence(timeout: 2), "\(label) \(sends)")
        let early = sent(app)
        _ = waits(14) { false }
        results["\(label), \(sends)"] = "sent [\(early)] · then \(app.buttons["holdToTalk"].exists ? "open" : "closed"), sent [\(sent(app))]"
        app.terminate()
      }
    }
    var expected: [String: String] = [:]
    for (_, label) in taskFields {
      expected["\(label), slow"] = "sent [] · then closed, sent [Typed words]"
      expected["\(label), fails"] = "sent [] · then closed, sent []"
    }
    XCTAssertEqual(results, expected)
  }

  /// How a message leaves Guide or Continue, and its words. The keyboard is closed as it goes, and but for one dictated message it
  /// opens and closes again before that is sent.
  private let sendWays = [("typed", "Typed words"), ("dictated", "What needs me"), ("dictated, then typing", "What needs me"), ("both", "Typed words What needs me")]

  /// How Guide and Continue each are while a message is on its way and the keyboard closed, and once that's over.
  @MainActor
  private func sentThenKeyboardClosed(_ sends: String) -> [String: String] {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for (scenario, label) in taskFields {
      for (way, words) in sendWays {
        let name = "\(label), \(way)"
        // Long enough for XCTest, which looks about once a second, to see the countdown.
        let app = openTaskField(scenario, label, delay: 3, more: ["--assistant-ui-sends", sends])
        if way.hasPrefix("dictated") {
          holdInTaskField(app, label)
          XCTAssertTrue(app.staticTexts[words].waitForExistence(timeout: 10), name)
          XCTAssertTrue(waits(5) { !app.staticTexts[words].exists && taskWords(app).exists }, "\(name): its countdown ended")
        } else {
          type("Typed words", app, label)
          if way == "both" {
            holdInTaskField(app, label)
            XCTAssertTrue(waits(5) { taskWords(app).exists && taskWords(app).value as? String == words }, "\(name): joined")
          }
          sendFromField(app, label)
        }
        if way != "dictated" {
          XCTAssertTrue(waits(3) { taskWords(app).value as? String != words }, "\(name): its words left the field")
          taskWords(app).tap()
          XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 3), name)
          app.hideKeyboard()
        }
        // Still on its way: not saved, and its words aren't back.
        let open = app.buttons["holdToTalk"].exists
        let back = open && taskWords(app).value as? String == words
        let during = "\(open ? "open" : "closed")\(back ? " with its words" : ""), sent [\(sent(app))]"
        _ = waits(14) { false }
        let after = app.buttons["holdToTalk"].exists ? taskWords(app).value as? String ?? "" : "closed"
        results[name] = "\(during) · then \(after), sent [\(sent(app))]"
        app.terminate()
      }
    }
    return results
  }

  /// What every way of sending comes to, for its words.
  private func expected(_ outcome: (String) -> String) -> [String: String] {
    var all: [String: String] = [:]
    for (_, label) in taskFields {
      for (way, words) in sendWays {
        all["\(label), \(way)"] = outcome(words)
      }
    }
    return all
  }

  /// One of Continue's suggestions tapped twice while its send is slow goes once. Chosen again after that send went, it goes again;
  /// after it failed, its text is in the field, so it goes again only once that's empty.
  @MainActor
  func testASuggestionTappedTwiceGoesOnce() {
    continueAfterFailure = false
    var app = openTaskField("continue", "Continue this work", delay: 12, more: ["--assistant-ui-sends", "slow"])
    let suggestion = app.buttons["Add tests"].firstMatch
    XCTAssertTrue(suggestion.waitForExistence(timeout: 5))
    showTaskButtons(app, "Continue this work")
    let middle = suggestion.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    middle.tap()
    middle.tap()
    XCTAssertTrue(suggestion.exists)
    XCTAssertEqual(sent(app), "", "both taps before the first was sent")
    XCTAssertTrue(waits(20) { !sent(app).isEmpty })
    _ = waits(12) { false }
    XCTAssertEqual(sent(app), "Add tests")
    app.buttons["Continue this work"].firstMatch.tapWhenStill()
    XCTAssertTrue(suggestion.waitForExistence(timeout: 5))
    suggestion.tap()
    XCTAssertTrue(waits(20) { sent(app) == "Add tests | Add tests" }, sent(app))
    app.terminate()

    app = openTaskField("continue", "Continue this work", delay: 12, more: ["--assistant-ui-sends", "fails"])
    let again = app.buttons["Add tests"].firstMatch
    XCTAssertTrue(again.waitForExistence(timeout: 5))
    // It's in the field once it failed, and the field is empty while it's on its way.
    again.tap()
    XCTAssertTrue(waits(20) { taskWords(app).value as? String == "Add tests" }, "the first failed")
    XCTAssertFalse(again.isEnabled)
    tapMiddle(again)
    _ = waits(5) { false }
    XCTAssertEqual(taskWords(app).value as? String, "Add tests", "a tap while it's off changes nothing")
    emptyField(app)
    XCTAssertTrue(waits(5) { again.isEnabled }, "emptied")
    again.tap()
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
    taskWords(app).tap()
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
        let app = openTaskField("continue", "Continue this work", delay: 3, more: ["--assistant-ui-sends", sends])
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
        _ = waits(14) { false }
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
      app.buttons["sendTyped"].firstMatch.tap()
      _ = waits(10) { !sent(app).isEmpty }
      _ = waits(4) { false }
      results[name] = "\(state) · \(kept), sent [\(early)] · then sent [\(sent(app))]"
      expected[name] = "off · \(words), sent [] · then sent [\(words)]"
      app.terminate()
    }
    XCTAssertEqual(results, expected)
  }

  /// Going back from Guide or Continue while its words count down drops them.
  @MainActor
  func testGoingBackDropsWhatATaskFieldHeard() {
    XCTAssertEqual(heardThenLeft { app in app.buttons["Back to Home"].firstMatch.tap() }, ["Guide": "", "Continue this work": ""])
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
      var app = openTaskField(scenario, label, delay: 12)
      holdInTaskField(app, label)
      app.buttons["Don’t send"].firstMatch.tapWhenStill()
      XCTAssertTrue(waits(5) { taskWords(app).exists && !app.staticTexts["What needs me"].exists && !app.buttons["sendTyped"].exists }, label)
      XCTAssertEqual(sent(app), "", label)
      holdInTaskField(app, label)
      XCTAssertTrue(waits(20, every: 0.05) { app.staticTexts["Sending in 1"].exists }, label)
      let now = app.buttons.matching(NSPredicate(format: "label == %@ AND identifier != %@", "Send", "sendTyped")).firstMatch
      if now.exists {
        now.tap()
      }
      _ = waits(4) { false }
      XCTAssertEqual(sent(app), "What needs me", label)
      app.terminate()

      app = openTaskField(scenario, label, delay: 12)
      holdInTaskField(app, label)
      app.buttons["Edit"].firstMatch.tapWhenStill()
      XCTAssertTrue(waits(5) { taskWords(app).value as? String == "What needs me" }, label)
      XCTAssertEqual(sent(app), "", label)
      app.terminate()

      app = openTaskField(scenario, label, delay: 12, voice: "silent")
      type("Typed words", app, label)
      holdInTaskField(app, label)
      XCTAssertTrue(app.staticTexts["Transcribing"].waitForExistence(timeout: 3), label)
      XCTAssertFalse(app.buttons["sendTyped"].exists, "\(label): Send while transcribing")
      XCTAssertTrue(app.buttons["sendTyped"].waitForExistence(timeout: 10), label)
      XCTAssertEqual(taskWords(app).value as? String, "Typed words", label)
      XCTAssertEqual(sent(app), "", label)
      app.terminate()
    }
  }

  /// What Guide and Continue each sent after `leave`, with words counting down, past where their countdowns would have ended.
  @MainActor
  private func heardThenLeft(_ leave: (XCUIApplication) -> Void) -> [String: String] {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for (scenario, label) in taskFields {
      let app = openTaskField(scenario, label, delay: 8)
      holdInTaskField(app, label)
      XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 10), label)
      leave(app)
      _ = waits(14) { false }
      results[label] = sent(app)
      app.terminate()
    }
    return results
  }

  /// In every field, dictated words go after typed ones. They wait, past any countdown, and one tap on the field's own button sends
  /// them all as one real saved request.
  @MainActor
  func testDictatedWordsJoinTypedOnes() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for field in talkFields {
      let app = openField(field)
      enterWords(app, field, "Typed words")
      holdToTalk(app, field)
      _ = waits(5) { fieldWords(app, field).exists && fieldWords(app, field).value as? String != "Typed words" }
      let joined = fieldWords(app, field).exists ? fieldWords(app, field).value as? String ?? "" : "no field"
      _ = waits(8) { false }
      let waiting = sent(app)
      let kept = fieldWords(app, field).exists ? fieldWords(app, field).value as? String ?? "" : "no field"
      showFieldButtons(app, field)
      let button = app.buttons[field.send].firstMatch
      if button.waitForExistence(timeout: 3) {
        button.tap()
      }
      _ = waits(10) { !sent(app).isEmpty }
      _ = waits(6) { false }
      results[field.name] = "\(joined) · \(kept) · waiting [\(waiting)] · sent [\(sent(app))]"
      app.terminate()
    }
    let expected = "Typed words What needs me · Typed words What needs me · waiting [] · sent [Typed words What needs me]"
    XCTAssertEqual(results, Dictionary(uniqueKeysWithValues: talkFields.map { ($0.name, expected) }))
  }

  /// In each field that takes commands, one typed, or still being typed with its suggestions open, keeps every letter, with the dictated
  /// words after it. Nothing is chosen or sent until the person sends it, once, exactly as it reads. The fixture keeps the request, so
  /// no task or review starts.
  @MainActor
  func testDictatedWordsFollowATypedCommand() throws {
    continueAfterFailure = false
    let cases = ["Home", "Chat"].flatMap { name in ["@repo-app", "@repo-", "/contribute", "@dev", "@reviewer"].map { (name, $0) } } + [("New task", "/contribute")]
    var results: [String: String] = [:]
    for (name, command) in cases {
      let field = try XCTUnwrap(talkFields.first { $0.name == name })
      let app = openField(field)
      fieldWords(app, field).tap()
      fieldWords(app, field).typeText(command)
      holdToTalk(app, field)
      let all = "\(command) What needs me"
      _ = waits(5) { fieldWords(app, field).value as? String == all }
      // Past any countdown.
      _ = waits(7) { false }
      let kept = fieldWords(app, field).value as? String ?? ""
      let waiting = sent(app)
      if command == "@repo-" {
        capture("Joined command · \(name)")
      }
      let button = app.buttons[field.send].firstMatch
      XCTAssertTrue(button.waitForExistence(timeout: 3), "\(name) \(command)")
      button.tap()
      _ = waits(10) { !sent(app).isEmpty }
      _ = waits(5) { false }
      results["\(name), \(command)"] = kept == all && waiting.isEmpty && sent(app) == all ? "as it reads, once" : "[\(kept)] waiting [\(waiting)] sent [\(sent(app))]"
      app.terminate()
    }
    XCTAssertEqual(results, results.mapValues { _ in "as it reads, once" })
    XCTAssertEqual(results.count, cases.count)
  }

  /// On Home and in a chat, dictated words join up to the longest message a Mac takes. One more letter, and what was typed stays
  /// exactly as it was, with a line saying why. Guiding a running reply, which isn't a message, they still join. Nothing is sent.
  @MainActor
  func testDictatedWordsJoinUpToAMacsLongestMessage() throws {
    continueAfterFailure = false
    // A space and "What needs me" are 14 of its 16384 units.
    let room = 16384 - 14
    var results: [String: String] = [:]
    for name in ["Home", "Chat", "Guiding"] {
      let field = try XCTUnwrap(talkFields.first { $0.name == (name == "Home" ? "Home" : "Chat") })
      for extra in name == "Guiding" ? [1] : [-1, 0, 1] {
        let app = openField(field, more: ["--ui-typed", "\(room + extra)"] + (name == "Guiding" ? ["--assistant-ui-replying"] : []))
        XCTAssertTrue(waits(10) { (fieldWords(app, field).value as? String)?.count == room + extra }, "\(name) \(extra): the letters are there")
        // Send is named for what it does, once the chat's read says whether a reply runs.
        XCTAssertTrue(waits(20) { app.buttons["sendTyped"].firstMatch.label == (name == "Guiding" ? "Guide this reply" : "Send") }, name)
        holdToTalk(app, field)
        let long = app.staticTexts["This dictation is too long. Try a shorter message."].waitForExistence(timeout: 4)
        _ = waits(7) { false }
        let words = fieldWords(app, field).value as? String ?? ""
        let letters = words.prefix { $0 == "a" }.count
        results["\(name) \(extra)"] = "\(letters)+\(words.dropFirst(letters)) · \(long ? "too long" : "fits") · sent [\(sent(app))]"
        app.terminate()
      }
    }
    var expected: [String: String] = [:]
    for name in ["Home", "Chat"] {
      for extra in [-1, 0] {
        expected["\(name) \(extra)"] = "\(room + extra)+ What needs me · fits · sent []"
      }
      expected["\(name) 1"] = "\(room + 1)+ · too long · sent []"
    }
    expected["Guiding 1"] = "\(room + 1)+ What needs me · fits · sent []"
    XCTAssertEqual(results, expected)
  }

  /// In a field with nothing typed, dictation is as before: Don't send drops it, Edit puts it in the field, and its own Send, Answer or
  /// Start sends it once, before its countdown would.
  @MainActor
  func testDictationInAnEmptyFieldIsAsBefore() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for field in talkFields {
      for step in ["Don’t send", "Edit", field.now] {
        let app = openField(field, delay: 8)
        holdToTalk(app, field)
        XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 10), "\(field.name) \(step)")
        XCTAssertFalse(app.buttons["sendTyped"].exists, "\(field.name) \(step)")
        app.buttons.matching(NSPredicate(format: "label == %@ AND identifier != %@", step, "sendTyped")).firstMatch.tapWhenStill()
        _ = waits(12) { false }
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
      let app = openField(field)
      enterWords(app, field, "Typed words")
      holdToTalk(app, field, slide: CGVector(dx: 0, dy: -260))
      _ = waits(6) { false }
      results[field.name] = "\(fieldWords(app, field).value as? String ?? "") · sent [\(sent(app))]"
      app.terminate()
    }
    XCTAssertEqual(results, Dictionary(uniqueKeysWithValues: talkFields.map { ($0.name, "Typed words · sent []") }))
  }

  /// Start, whose words are its issue's title, on sample data, which sends nothing: sliding away leaves them, dictated ones join them,
  /// nothing goes after any countdown, and it needs its own tap.
  @MainActor
  func testDictatedWordsJoinTheTitleInStart() {
    continueAfterFailure = false
    let app = launch(["--ui-sample", "--ui-voice", "ready", "-talkDelay", "<integer>3</integer>"])
    app.showArea("work")
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Issues")).firstMatch.tapWhenStill()
    let issue = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Show an estimated delivery date")).firstMatch
    XCTAssertTrue(issue.waitForExistence(timeout: 5))
    issue.tap()
    app.buttons["Start task"].firstMatch.tapWhenStill()
    let start = app.buttons["Start on Studio Mac"]
    XCTAssertTrue(start.waitForExistence(timeout: 5))
    let prompt = app.textViews["Prompt"].exists ? app.textViews["Prompt"] : app.textFields["Prompt"]
    let title = prompt.value as? String ?? ""
    XCTAssertTrue(title.hasPrefix("Show an estimated delivery date"))
    // What the sheet says it starts.
    let shown = app.staticTexts.matching(NSPredicate(format: "label ENDSWITH %@", " · Show an estimated delivery date in the cart")).firstMatch
    let item = shown.label
    let finger = app.buttons["holdToTalk"].firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    finger.press(forDuration: 1.2, thenDragTo: finger.withOffset(CGVector(dx: 0, dy: -260)), withVelocity: .slow, thenHoldForDuration: 0.4)
    _ = waits(5) { false }
    XCTAssertEqual(prompt.value as? String, title, "slid away")
    finger.press(forDuration: 1.2, thenDragTo: finger.withOffset(CGVector(dx: 3, dy: 0)), withVelocity: .slow, thenHoldForDuration: 0.4)
    XCTAssertTrue(waits(5) { prompt.value as? String == "\(title) What needs me" }, prompt.value as? String ?? "")
    XCTAssertFalse(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 7), "Started by itself")
    XCTAssertEqual(prompt.value as? String, "\(title) What needs me")
    XCTAssertEqual(shown.label, item)
    start.tap()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
    XCTAssertFalse(start.exists)
  }

  /// New task, Guide and own words with typed and dictated words together, in light, dark and at the largest text.
  @MainActor
  func testJoinedWordsScreenshots() {
    for (style, arguments) in [("light", []), ("dark", ["--ui-dark", "--assistant-ui-dark", "-AppleInterfaceStyle", "Dark"]),
                               ("largest text", ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])] as [(String, [String])]
    {
      for field in talkFields where ["New task", "Guide", "Own words"].contains(field.name) {
        let app = openField(field, more: arguments)
        enterWords(app, field, "Typed words")
        holdToTalk(app, field)
        _ = waits(5) { (fieldWords(app, field).value as? String)?.hasSuffix("What needs me") == true }
        _ = waits(1) { false }
        capture("Joined · \(field.name) · \(style)")
        XCTAssertEqual(fieldWords(app, field).value as? String, "Typed words What needs me", "\(field.name) \(style)")
        app.terminate()
      }
    }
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
        let app = openField(newTask, delay: 10, voice: voice)
        holdToTalk(app, newTask)
        XCTAssertTrue(app.staticTexts[sign].waitForExistence(timeout: 5), "\(way), \(sign)")
        switch way {
        // Below the fixture's badge, whose top 92 points the backdrop doesn't reach, and above the sheet.
        case "outside": app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.2)).tap()
        case "swipe":
          let title = app.staticTexts["New task"].firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
          title.press(forDuration: 0.05, thenDragTo: title.withOffset(CGVector(dx: 0, dy: 300)))
        default:
          app.buttons["sample/other"].firstMatch.tap()
          if way == "repository and back" {
            app.buttons["sample/app"].firstMatch.tap()
          }
        }
        if ["outside", "swipe"].contains(way) {
          XCTAssertTrue(app.buttons[newTask.send].waitForNonExistence(timeout: 5), "\(way), \(sign): still open")
        }
        _ = waits(18) { false }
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
        let app = launch(["--ui-sample", "--ui-voice", voice, "-talkDelay", "<integer>12</integer>"])
        let name = "\(place), \(sign)"
        XCTAssertTrue(homeField(app).waitForExistence(timeout: 15), name)
        var finger = homeField(app).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        switch place {
        case "New task":
          app.buttons["New task, attach, choose Mac"].tap()
          app.buttons["New task"].firstMatch.tapWhenStill()
        case "Start":
          app.showArea("work")
          app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Issues")).firstMatch.tapWhenStill()
          app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Show an estimated delivery date")).firstMatch.tapWhenStill()
          app.buttons["Start task"].firstMatch.tapWhenStill()
          XCTAssertTrue(app.buttons["Start on Studio Mac"].waitForExistence(timeout: 5), name)
          // Its words start as the issue's title; only an empty field counts down.
          let prompt = app.textViews["Prompt"].exists ? app.textViews["Prompt"] : app.textFields["Prompt"]
          // From its end, as a tap in the middle leaves the caret before the title and the deletes take nothing.
          prompt.coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.25)).tap()
          prompt.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: (prompt.value as? String)?.count ?? 0))
        default: break
        }
        if place != "Home" {
          let talk = app.buttons["holdToTalk"].firstMatch
          XCTAssertTrue(talk.waitForExistence(timeout: 5), name)
          finger = talk.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        }
        finger.press(forDuration: 1.2, thenDragTo: finger.withOffset(CGVector(dx: 3, dy: 0)), withVelocity: .slow, thenHoldForDuration: 0.4)
        XCTAssertTrue(app.staticTexts[sign].waitForExistence(timeout: 5), name)
        switch place {
        case "New task":
          app.buttons.matching(NSPredicate(format: "label == %@", "Travel Mac")).allElementsBoundByIndex.last { $0.isHittable }?.tap()
        case "Home":
          app.buttons["New task, attach, choose Mac"].tap()
          app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Choose Mac")).firstMatch.tapWhenStill()
          app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@ AND (label CONTAINS %@ OR label CONTAINS %@)", "Travel Mac", "Wi-Fi link", "iCloud")).firstMatch
            .tapWhenStill()
        default: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.08)).tap()
        }
        let tried = app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 22)
        var words = ""
        if place == "Home" {
          XCTAssertEqual(homeField(app).placeholderValue, "Ask Travel Mac", name)
          words = homeField(app).value as? String == "What needs me" ? ", in the other Mac's draft" : ""
        } else if place == "New task" {
          XCTAssertTrue(tried || app.buttons["Start on Travel Mac"].exists, name)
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
    fieldWords(app, newTask).tap()
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
    let before = app.buttons["holdToTalk"].firstMatch.frame.minY
    holdToTalk(app, newTask)
    XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 5))
    XCTAssertNotEqual(app.buttons["holdToTalk"].firstMatch.frame.minY, before, "the button didn't move")
    XCTAssertFalse(app.staticTexts["Recording discarded"].exists)
  }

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
          let app = openField(field, delay: 9, voice: voice)
          holdToTalk(app, field)
          XCTAssertTrue(app.staticTexts[sign].waitForExistence(timeout: 5), "\(name), \(way), \(sign)")
          switch way {
          case "page":
            app.buttons["Chats"].firstMatch.tap()
            app.buttons["Example conversation, Fixture Mac"].firstMatch.tapWhenStill()
          case "back": app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Back to")).firstMatch.tap()
          default:
            XCUIDevice.shared.press(.home)
            XCTAssertTrue(waits(5) { app.state != .runningForeground })
            app.activate()
          }
          let said = app.staticTexts["Recording discarded"]
          let once = said.waitForExistence(timeout: 6) && said.waitForNonExistence(timeout: 6)
          let again = said.waitForExistence(timeout: 12)
          results["\(name), \(way), \(sign)"] = "\(once && !again ? "said once" : "not said once") · sent [\(sent(app))]"
          app.terminate()
        }
      }
    }
    XCTAssertEqual(results, results.mapValues { _ in "said once · sent []" })
    XCTAssertEqual(results.count, 26)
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
      let app = openField(change == "keyboard" ? talkFields.first { $0.name == "Own words" } ?? field : field, delay: 14)
      if change == "keyboard" {
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
        app.hideKeyboard()
      }
      holdToTalk(app, field)
      XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 5), "\(name), \(change)")
      switch change {
      case "tabs":
        for tab in ["Today", "Finished", "Decide"] {
          app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", tab)).firstMatch.tap()
        }
      case "keyboard":
        // The box hides while another field is typed in.
        taskWords(app).tap()
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
        app.hideKeyboard()
      case "chat list":
        app.buttons["Chats"].firstMatch.tap()
        XCTAssertTrue(app.buttons["New chat"].waitForExistence(timeout: 5))
      default: break
      }
      _ = waits(20) { !sent(app).isEmpty }
      _ = waits(5) { false }
      results["\(name), \(change)"] = "[\(sent(app))]\(app.staticTexts["Recording discarded"].exists ? " and discarded" : "")"
      app.terminate()
    }
    XCTAssertEqual(results, results.mapValues { _ in "[What needs me]" })
    XCTAssertEqual(results.count, 6)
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
    app.buttons.matching(NSPredicate(format: "label == %@ AND identifier != %@", "Send", "sendTyped")).firstMatch.tap()
    XCTAssertTrue(waits(10) { sent(app) == "What needs me" }, sent(app))
  }

  /// A task's page, whose message box isn't one of the fields dictated words join.
  private let taskPage = TalkField(name: "Task page", scenario: "guide", send: "sendTyped")

  /// A field that talks, in the fixture's `scenario`: its button's label, and its panel's.
  private struct TalkField {
    let name: String
    let scenario: String
    let send: String
    var now = "Send"
  }

  private let talkFields = [
    TalkField(name: "New task", scenario: "fields", send: "Start on Fixture Mac", now: "Start"),
    TalkField(name: "Own words", scenario: "question", send: "sendTyped", now: "Answer"),
    TalkField(name: "Home", scenario: "fields", send: "sendTyped"),
    TalkField(name: "Chat", scenario: "fields", send: "sendTyped"),
    TalkField(name: "Guide", scenario: "guide", send: "sendTyped"),
    TalkField(name: "Continue", scenario: "continue", send: "sendTyped"),
  ]

  @MainActor
  private func openField(_ field: TalkField, delay: Int = 4, voice: String = "ready", more: [String] = []) -> XCUIApplication {
    if field.name == "Task page" {
      let app = openTaskField(field.scenario, nil, delay: delay, voice: voice, more: more)
      // The chat's only task: the whole card is its button on Slate, else only its chevron, "Open task".
      app.buttons.matching(NSPredicate(format: "label CONTAINS %@ OR label == %@", "Improve repository cache", "Open task")).firstMatch.tapWhenStill()
      XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Back to")).firstMatch.waitForExistence(timeout: 10))
      XCTAssertTrue(homeField(app).waitForExistence(timeout: 10))
      return app
    }
    if field.name == "Own words" {
      // In its conversation, as Home's cards don't take own words.
      let app = openTaskField(field.scenario, nil, delay: delay, voice: voice, more: more)
      let context = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Context")).firstMatch
      XCTAssertTrue(context.waitForExistence(timeout: 20), field.name)
      context.tapWhenStill()
      // At the largest text the opened Context leaves it under the page's top bar, which reaches about 60 points below its Back
      // button and would take the tap: the page is dragged down first.
      let answer = app.buttons["Answer in your own words"].firstMatch
      let back = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Back to")).firstMatch
      if answer.waitForExistence(timeout: 3), back.exists, answer.frame.midY < back.frame.maxY + 60 {
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        start.press(forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: 250)), withVelocity: .slow, thenHoldForDuration: 0.3)
      }
      answer.tapWhenStill()
      XCTAssertTrue(fieldWords(app, field).waitForExistence(timeout: 10), field.name)
      return app
    }
    if field.scenario != "fields" {
      return openTaskField(field.scenario, field.name == "Guide" ? "Guide" : "Continue this work", delay: delay, voice: voice, more: more)
    }
    let app = launch(["--assistant-ui-fixture", field.scenario, "--ui-voice", voice, "-talkDelay", "<integer>\(delay)</integer>"] + more)
    XCTAssertTrue(app.buttons["Chats"].firstMatch.waitForExistence(timeout: 15), field.name)
    switch field.name {
    case "New task":
      app.buttons["New task, attach, choose Mac"].firstMatch.tapWhenStill()
      app.buttons["New task"].firstMatch.tapWhenStill()
      // Its repository is read from the Mac first.
      XCTAssertTrue(app.buttons["sample/app"].firstMatch.waitForExistence(timeout: 20), field.name)
    case "Chat":
      app.buttons["Chats"].firstMatch.tap()
      app.buttons["Example conversation, Fixture Mac"].firstMatch.tapWhenStill()
      XCTAssertTrue(app.staticTexts["What should I work on next?"].waitForExistence(timeout: 20), field.name)
    default: break
    }
    XCTAssertTrue(fieldWords(app, field).waitForExistence(timeout: 10), field.name)
    return app
  }

  /// Types into a talk field. Guide's field focuses itself as it opens, and a tap in that first moment can close it (main's own race):
  /// there the keyboard is waited for and the words go where the focus is. Every other field is tapped first.
  @MainActor
  private func enterWords(_ app: XCUIApplication, _ field: TalkField, _ words: String) {
    if field.name == "Guide" {
      XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), field.name)
    } else {
      fieldWords(app, field).tap()
    }
    fieldWords(app, field).typeText(words)
  }

  @MainActor
  private func fieldWords(_ app: XCUIApplication, _ field: TalkField) -> XCUIElement {
    switch field.name {
    case "New task": app.textViews["Prompt"].exists ? app.textViews["Prompt"] : app.textFields["Prompt"]
    case "Home", "Chat", "Task page": homeField(app)
    default: taskWords(app)
    }
  }

  /// Scrolls the buttons of a field in a chat's card out from under the chat's message.
  @MainActor
  private func showFieldButtons(_ app: XCUIApplication, _ field: TalkField) {
    if field.scenario != "fields", field.name != "Task page" {
      showTaskButtons(app, field.name)
    }
  }

  /// Holds to talk in `field`. A message box is held itself, which takes its keyboard closed.
  @MainActor
  private func holdToTalk(_ app: XCUIApplication, _ field: TalkField, slide: CGVector = CGVector(dx: 3, dy: 0)) {
    let finger: XCUICoordinate
    if ["Home", "Chat", "Task page"].contains(field.name) {
      if app.keyboards.firstMatch.exists {
        app.hideKeyboard()
      }
      finger = homeField(app).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    } else {
      showFieldButtons(app, field)
      let talk = app.buttons["holdToTalk"].firstMatch
      XCTAssertTrue(talk.waitForExistence(timeout: 5), field.name)
      // At the largest text New task's button sits under the keyboard, where a press types: its sheet is scrolled up to it.
      let keyboard = app.keyboards.firstMatch
      for _ in 0 ..< 3 where keyboard.exists && talk.frame.maxY > keyboard.frame.minY {
        let above = fieldWords(app, field).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0)).withOffset(CGVector(dx: 0, dy: -20))
        above.press(forDuration: 0.05, thenDragTo: above.withOffset(CGVector(dx: 0, dy: -200)), withVelocity: .slow, thenHoldForDuration: 0.3)
      }
      finger = talk.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    }
    finger.press(forDuration: 1.2, thenDragTo: finger.withOffset(slide), withVelocity: .slow, thenHoldForDuration: 0.4)
  }

  private let taskFields = [("guide", "Guide"), ("continue", "Continue this work")]

  /// Guide or Continue, open in the conversation of a paired phone.
  @MainActor
  private func openTaskField(_ scenario: String, _ label: String?, delay: Int, voice: String = "ready", more: [String] = []) -> XCUIApplication {
    let app = launch(["--assistant-ui-fixture", scenario, "--ui-voice", voice, "-talkDelay", "<integer>\(delay)</integer>"] + more)
    XCTAssertTrue(app.buttons["Chats"].firstMatch.waitForExistence(timeout: 15), scenario)
    app.buttons["Chats"].firstMatch.tap()
    let chat = app.buttons["Example conversation, Fixture Mac"].firstMatch
    XCTAssertTrue(chat.waitForExistence(timeout: 15), scenario)
    chat.tapWhenStill()
    guard let label else {
      // A waiting task's question has no Guide: its card's Context, which opens its own words, says the chat is there.
      let ready = scenario == "question" ? app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Context")).firstMatch : app.buttons["Guide"].firstMatch
      XCTAssertTrue(ready.waitForExistence(timeout: 20), scenario)
      return app
    }
    let open = app.buttons[label].firstMatch
    XCTAssertTrue(open.waitForExistence(timeout: 20), label)
    open.tapWhenStill()
    return app
  }

  @MainActor
  private func type(_ words: String, _ app: XCUIApplication, _ label: String) {
    let field = taskWords(app)
    XCTAssertTrue(field.waitForExistence(timeout: 5), label)
    field.tap()
    field.typeText(words)
  }

  /// Guide's or Continue's own words, not the chat's message below them.
  @MainActor
  private func taskWords(_ app: XCUIApplication) -> XCUIElement {
    let own = NSPredicate(format: "label != %@", "Message, or press and hold to talk")
    let view = app.textViews.matching(own).firstMatch
    return view.exists ? view : app.textFields.matching(own).firstMatch
  }

  /// Empties Guide's or Continue's field, from its end.
  @MainActor
  private func emptyField(_ app: XCUIApplication) {
    taskWords(app).coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.25)).tap()
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
    let count = (taskWords(app).value as? String ?? "").count
    taskWords(app).typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: count))
  }

  /// XCTest's own tap fails on a button that's off.
  @MainActor
  private func tapMiddle(_ element: XCUIElement) {
    element.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
  }

  /// The paired phone's `name` field, not yet typed in. Own words' Mac is asleep, so its question stays.
  @MainActor
  private func openForSendKey(_ name: String, _ more: [String]) -> XCUIApplication {
    switch name {
    case "Guide": return openTaskField("guide", "Guide", delay: 12, more: more)
    case "Continue": return openTaskField("continue", "Continue this work", delay: 12, more: more)
    default: break
    }
    let scenario = name == "Own words" ? "question" : name == "Task page" ? "continue" : "guide"
    let app = launch(["--assistant-ui-fixture", scenario] + more + (name == "Own words" ? ["--assistant-ui-asleep"] : []))
    XCTAssertTrue(app.buttons["Chats"].firstMatch.waitForExistence(timeout: 15), name)
    if name == "Home" {
      return app
    }
    app.buttons["Chats"].firstMatch.tap()
    app.buttons["Example conversation, Fixture Mac"].firstMatch.tapWhenStill()
    if name == "Task page" {
      // The chat's only task: the whole card is its button on Slate, else only its chevron, "Open task".
      app.buttons.matching(NSPredicate(format: "label CONTAINS %@ OR label == %@", "Improve repository cache", "Open task")).firstMatch.tapWhenStill()
      XCTAssertTrue(app.staticTexts["The stored result is ready for review."].firstMatch.waitForExistence(timeout: 10), name)
    } else if name == "Own words" {
      openOwnWords(app, name)
    }
    return app
  }

  /// Opens own words in its question's Context.
  @MainActor
  private func openOwnWords(_ app: XCUIApplication, _ label: String) {
    let open = app.buttons["Answer in your own words"].firstMatch
    let context = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Context")).firstMatch
    XCTAssertTrue(context.waitForExistence(timeout: 20), label)
    if !open.exists {
      context.tapWhenStill()
    }
    open.tapWhenStill()
    XCTAssertTrue(app.buttons["holdToTalk"].firstMatch.waitForExistence(timeout: 5), label)
  }

  /// Closes the keyboard, which the chat's message would keep over Guide's or Continue's buttons, and taps the field's Send.
  @MainActor
  private func sendFromField(_ app: XCUIApplication, _ label: String) {
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), label)
    app.hideKeyboard()
    showTaskButtons(app, label)
    app.buttons["sendTyped"].firstMatch.tap()
  }

  /// Holds Guide's or Continue's Hold to talk, as a finger that moves a little does.
  @MainActor
  private func holdInTaskField(_ app: XCUIApplication, _ label: String) {
    showTaskButtons(app, label)
    let finger = app.buttons["holdToTalk"].firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    finger.press(forDuration: 1.2, thenDragTo: finger.withOffset(CGVector(dx: 3, dy: 0)), withVelocity: .slow, thenHoldForDuration: 0.4)
  }

  /// Scrolls Guide's or Continue's buttons out from under the chat's message, where XCTest calls them hittable but a tap or a hold
  /// reaches the message.
  @MainActor
  private func showTaskButtons(_ app: XCUIApplication, _ label: String) {
    let talk = app.buttons["holdToTalk"].firstMatch
    XCTAssertTrue(talk.waitForExistence(timeout: 5), label)
    let message = homeField(app)
    let page = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.35))
    for _ in 0 ..< 4 where talk.frame.maxY > message.frame.minY - 16 {
      page.press(forDuration: 0.05, thenDragTo: page.withOffset(CGVector(dx: 0, dy: -100)), withVelocity: .slow, thenHoldForDuration: 0.3)
    }
    XCTAssertLessThan(talk.frame.maxY, message.frame.minY, label)
  }

  /// The words of each request the phone saved to send, the oldest first.
  @MainActor
  private func sent(_ app: XCUIApplication) -> String {
    app.descendants(matching: .any)["assistantUIFixture"].firstMatch.value as? String ?? ""
  }

  @MainActor
  private func waits(_ seconds: TimeInterval, every interval: TimeInterval = 0.5, until done: () -> Bool) -> Bool {
    let end = Date.now.addingTimeInterval(seconds)
    while !done() {
      guard Date.now < end else { return false }
      _ = XCTWaiter.wait(for: [XCTestExpectation(description: "A moment passes")], timeout: interval)
    }
    return true
  }

  /// "+" opens the shortcuts; /contribute fills the composer and lists the Mac's repositories, a pick puts in its tag, and the
  /// send button appears beside the text, for a keyboard without a send key.
  @MainActor
  func testShortcutThenRepositoryThenSendButton() {
    let app = launch(["--ui-sample"])
    let plus = app.buttons["New task, attach, choose Mac"]
    XCTAssertTrue(plus.waitForExistence(timeout: 10))
    let contribute = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "/contribute")).firstMatch
    XCTAssertFalse(contribute.exists)
    let send = app.buttons.matching(identifier: "sendTyped").firstMatch
    XCTAssertFalse(send.exists)
    plus.tap()
    app.buttons["Attach an issue or pull request"].tapWhenStill()
    XCTAssertTrue(contribute.waitForExistence(timeout: 3))
    capture("Shortcuts open")
    contribute.tap()
    let repository = app.buttons["sample/app"]
    XCTAssertTrue(repository.waitForExistence(timeout: 5))
    repository.tap()
    XCTAssertEqual(homeField(app).value as? String, "/contribute @repo-app ")
    send.tap()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
  }

  /// Typed, "@" offers @repo- and then the Mac's repositories; after the tag, "/" offers /contribute and then its focus.
  @MainActor
  func testTypedRepositoryThenContributeThenFocus() {
    let app = launch(["--ui-sample"])
    let field = homeField(app)
    XCTAssertTrue(field.waitForExistence(timeout: 10))
    field.tap()
    field.typeText("@")
    let tag = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "@repo-")).firstMatch
    XCTAssertTrue(tag.waitForExistence(timeout: 3))
    tag.tap()
    let repository = app.buttons["sample/app"]
    XCTAssertTrue(repository.waitForExistence(timeout: 5))
    repository.tap()
    XCTAssertEqual(homeField(app).value as? String, "@repo-app ")
    homeField(app).typeText("/")
    let contribute = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "/contribute")).firstMatch
    XCTAssertTrue(contribute.waitForExistence(timeout: 3))
    contribute.tap()
    XCTAssertEqual(homeField(app).value as? String, "@repo-app /contribute ")
    let bug = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "bug")).firstMatch
    XCTAssertTrue(bug.waitForExistence(timeout: 3))
    capture("Contribution focus")
    bug.tap()
    XCTAssertEqual(homeField(app).value as? String, "@repo-app /contribute bug ")
  }

  /// After @backport and a repository, the composer lists its merged pull requests, as the Mac does; one puts its title and
  /// number in the message.
  @MainActor
  func testBackportSuggestsMergedPullRequestsAndFillsTheLink() {
    let app = launch(["--ui-sample"])
    let plus = app.buttons["New task, attach, choose Mac"]
    XCTAssertTrue(plus.waitForExistence(timeout: 10))
    plus.tap()
    app.buttons["Attach an issue or pull request"].tapWhenStill()
    let backport = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "@backport")).firstMatch
    XCTAssertTrue(backport.waitForExistence(timeout: 3))
    backport.tap()
    let repository = app.buttons["sample/app"]
    XCTAssertTrue(repository.waitForExistence(timeout: 5))
    repository.tap()
    XCTAssertTrue(app.staticTexts["Merged pull requests"].waitForExistence(timeout: 5))
    let item = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", " · ")).firstMatch
    XCTAssertTrue(item.waitForExistence(timeout: 5))
    capture("Backport suggestions")
    item.tap()
    let field = homeField(app)
    // The pull request reads as its title and number, as on the Mac.
    let text = field.value as? String ?? ""
    XCTAssertTrue(text.hasPrefix("@backport sample/app ") && text.range(of: #" #\d+ $"#, options: .regularExpression) != nil, text)
  }

  /// Every composer is Home's: one line at rest and while typing, growing with the text up to twelve lines.
  @MainActor
  func testComposersRestAtOneLineAndGrow() {
    let long = "Look at the failing integration-tests check on #147. It times out on the fifth retry because the backoff adds up to "
      + "31 seconds and the provider gives up at 30. Cap the total delay at 25 seconds, keep the idempotency key on every attempt, "
      + "log the final failure reason with the delivery ID, and add a test for a 410 Gone response."
    for (screen, prompt) in [(nil, "Ask Studio Mac"), ("chat", "Ask Studio Mac"), ("task", "Running · type to steer")] as [(String?, String)] {
      let app = launch(["--ui-sample"] + (screen.map { ["--ui-screen", $0] } ?? []))
      let label = "Message, or press and hold to talk"
      XCTAssertTrue(app.descendants(matching: .any)[label].waitForExistence(timeout: 10), prompt)
      // One composer answers, even with other areas kept alive behind this one.
      XCTAssertEqual(app.textFields.matching(identifier: label).count + app.textViews.matching(identifier: label).count, 1, prompt)
      let field = homeField(app)
      XCTAssertEqual(field.placeholderValue, prompt)
      // One line of 17-point text, as the design draws it.
      XCTAssertLessThan(field.frame.height, 50, prompt)
      let empty = field.frame.height
      field.tap()
      let typed = app.descendants(matching: .any).matching(NSPredicate(format: "hasKeyboardFocus == true")).firstMatch
      XCTAssertTrue(typed.waitForExistence(timeout: 5), prompt)
      XCTAssertLessThan(typed.frame.height, 50, prompt)
      typed.typeText("Short")
      XCTAssertLessThan(typed.frame.height, 50, prompt)
      typed.typeText(" " + long)
      XCTAssertGreaterThan(typed.frame.height, empty + 22, prompt)
      XCTAssertLessThanOrEqual(typed.frame.height, 12 * 22 + 24, prompt)
      capture("Long composer · \(screen ?? "home")")
      app.terminate()
    }
  }

  @MainActor
  func testConnectedHomeAndConversationFromSignedRecords() {
    continueAfterFailure = false
    let app = launch(["--assistant-ui-fixture", "loaded"])
    XCTAssertTrue(decideTab(app).waitForExistence(timeout: 10))
    // Home's read goes to iCloud and is looked for again seconds later, as a real Mac's answer takes that long.
    XCTAssertTrue(app.staticTexts["Run the schema migration on the staging catalog?"].waitForExistence(timeout: 10))
    capture("Connected home")
    app.buttons["Chats"].firstMatch.tap()
    app.buttons["Example conversation, Fixture Mac"].tap()
    XCTAssertTrue(app.staticTexts["What should I work on next?"].waitForExistence(timeout: 10))
    XCTAssertTrue(app.staticTexts["Prepare a focused search task."].exists)
    capture("Connected conversation")
  }

  /// A chat's pull request card opens its page when its Mac lists the repository; otherwise it says why it can't.
  @MainActor
  func testAPullRequestCardOpensOrSaysWhy() {
    continueAfterFailure = false
    for (arguments, reason) in [(["--assistant-ui-no-catalog"], "Waiting for this Mac's repository list."), ([], "Its Mac couldn’t show this item.")] {
      let app = launch(["--assistant-ui-fixture", "loaded"] + arguments)
      XCTAssertTrue(decideTab(app).waitForExistence(timeout: 10))
      XCTAssertTrue(app.staticTexts["Run the schema migration on the staging catalog?"].waitForExistence(timeout: 10))
      app.buttons["Chats"].firstMatch.tap()
      app.buttons["Example conversation, Fixture Mac"].tap()
      let card = app.buttons["Pull request #43, Retry the upload"]
      XCTAssertTrue(card.waitForExistence(timeout: 10))
      // The other card names its repository once the list is here.
      let listed = app.buttons["Pull request sample/app#42, Cache manifest lists"]
      if arguments.isEmpty {
        XCTAssertTrue(listed.waitForExistence(timeout: 30))
      }
      card.tap()
      XCTAssertTrue(app.staticTexts[reason].waitForExistence(timeout: 5), reason)
      XCTAssertTrue(card.exists)
      capture(reason)
      if arguments.isEmpty {
        listed.tap()
        XCTAssertTrue(app.staticTexts["sample/app #42"].waitForExistence(timeout: 5))
      }
      app.terminate()
    }
  }

  @MainActor
  func testSendingFromHomeOpensTheNewConversationsReply() {
    continueAfterFailure = false
    let app = launch(["--assistant-ui-fixture", "reply"])
    let field = homeField(app)
    XCTAssertTrue(field.waitForExistence(timeout: 10))
    field.tap()
    field.typeText("Fixture reply check.\n")
    // The chat says the Mac is replying, under the one message, until the reply's words are there.
    let replying = app.staticTexts["Assistant is replying…"]
    XCTAssertTrue(replying.waitForExistence(timeout: 15))
    // By label: the fixture's badge holds the sent words as its value, which an identifier match also counts.
    XCTAssertEqual(app.staticTexts.matching(NSPredicate(format: "label == %@", "Fixture reply check.")).count, 1)
    capture("Replying in new conversation")
    XCTAssertTrue(app.staticTexts["This fixture reply belongs to your new conversation."].waitForExistence(timeout: 45))
    XCTAssertFalse(replying.exists)
    capture("Reply in new conversation")
  }

  @MainActor
  func testConnectedEmptyHomeShowsNoEmptySections() {
    let app = launch(["--assistant-ui-fixture", "empty"])
    XCTAssertTrue(app.buttons["Chats"].firstMatch.waitForExistence(timeout: 10))
    _ = XCTWaiter.wait(for: [XCTestExpectation(description: "The fixture's empty Mac data arrives")], timeout: 3)
    // One Mac and nothing from it yet: its name and Connected, no headers and no zeros.
    XCTAssertTrue(app.staticTexts["Connected"].waitForExistence(timeout: 5))
    XCTAssertFalse(decideTab(app).exists)
    XCTAssertFalse(app.staticTexts["Tasks"].exists)
    capture("Connected empty home")
  }

  /// A tap away from an empty in-card ask closes it; a task row opened near the composer scrolls until all of its card shows; the
  /// Mac button's page goes Back to Home.
  @MainActor
  func testHomeAskClosesOutsideTaskOpensWholeAndMacGoesBackHome() throws {
    continueAfterFailure = false
    let app = launch(["--ui-sample"])
    XCTAssertTrue(decideTab(app).waitForExistence(timeout: 10))

    let ask = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Ask about")).firstMatch
    XCTAssertTrue(ask.waitForExistence(timeout: 5))
    ask.tap()
    let leave = app.buttons["Leave"].firstMatch
    XCTAssertTrue(leave.waitForExistence(timeout: 3))
    // The page's margin beside the card, not a button.
    app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: 6, dy: leave.frame.midY)).tap()
    XCTAssertTrue(leave.waitForNonExistence(timeout: 3))

    let field = homeField(app)
    XCTAssertTrue(field.waitForExistence(timeout: 5))
    // At the page's end the last row sits just above the composer, where its card would open out of sight. The page's own row, not
    // the running list's under the header.
    for _ in 0 ..< 4 {
      drag(app, from: 0.65, to: 0.4)
    }
    let rows = app.scrollViews.firstMatch.buttons.matching(NSPredicate(format: "label ENDSWITH %@", ", running")).allElementsBoundByIndex
    let row = try XCTUnwrap(rows.max { $0.frame.minY < $1.frame.minY })
    XCTAssertLessThan(row.frame.maxY, field.frame.minY)
    XCTAssertGreaterThan(row.frame.maxY, field.frame.minY - 120)
    row.tap()
    // The card's last row: the lowest View conversation, below Up front's.
    let last = { app.buttons.matching(NSPredicate(format: "label == %@", "View conversation")).allElementsBoundByIndex.max { $0.frame.minY < $1.frame.minY } }
    XCTAssertTrue(app.buttons["Close"].firstMatch.waitForExistence(timeout: 5))
    // The opened card's last row starts under the composer, and the page scrolls it up.
    _ = waits(1.5) { last()?.frame.maxY ?? .infinity <= field.frame.minY }
    XCTAssertLessThanOrEqual(last()?.frame.maxY ?? .infinity, field.frame.minY)
    capture("Task opened whole")

    // The header scrolls with the page.
    for _ in 0 ..< 5 {
      drag(app, from: 0.3, to: 0.65)
    }
    let mac = app.buttons.matching(NSPredicate(format: "label == %@", "Studio Mac")).allElementsBoundByIndex.first { $0.isHittable }
    XCTAssertNotNil(mac)
    mac?.tap()
    XCTAssertTrue(app.staticTexts["Payments"].waitForExistence(timeout: 5))
    app.buttons["Back"].firstMatch.tap()
    XCTAssertTrue(decideTab(app).waitForExistence(timeout: 5))
    XCTAssertFalse(app.staticTexts["Payments"].exists)
  }

  /// A slow drag in the page's margin, held at its end: a card's Ask field takes a drag that starts on it.
  @MainActor
  private func drag(_ app: XCUIApplication, from: CGFloat, to: CGFloat) {
    let point = { (y: CGFloat) in app.coordinate(withNormalizedOffset: CGVector(dx: 0, dy: y)).withOffset(CGVector(dx: 8, dy: 0)) }
    point(from).press(forDuration: 0.05, thenDragTo: point(to), withVelocity: .slow, thenHoldForDuration: 0.3)
  }

  /// Up front's Decide tab, whose label carries its count.
  @MainActor
  private func decideTab(_ app: XCUIApplication) -> XCUIElement {
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Decide")).firstMatch
  }

  @MainActor
  private func homeField(_ app: XCUIApplication) -> XCUIElement {
    let label = "Message, or press and hold to talk"
    return app.textViews[label].exists ? app.textViews[label] : app.textFields[label]
  }

  @MainActor
  private func launch(_ arguments: [String]) -> XCUIApplication {
    let app = XCUIApplication()
    app.launchArguments = arguments
    app.launch()
    return app
  }

  @MainActor
  private func capture(_ name: String) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
