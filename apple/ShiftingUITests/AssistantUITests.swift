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

/// Home and its composer: drafts, shortcuts, the Send key, connected Macs, pull request cards, and the Ask in a card.
final class AssistantUITests: AssistantTestCase {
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
      XCTAssertTrue(app.areas.waitForNonExistence(timeout: 5), "A conversation hides the areas")
      capture("Conversation · \(suffix)")
      app.buttons["Back to Home"].firstMatch.tap()
      XCTAssertTrue(app.areas.waitForExistence(timeout: 5))
      app.terminate()
    }
  }

  /// A card says which Mac it came from, even with only one Mac paired.
  @MainActor
  func testACardNamesItsMacWithOneMacPaired() {
    continueAfterFailure = false
    let app = launch(["--ui-sample", "--ui-home", "busy"])
    XCTAssertTrue(decideTab(app).waitForExistence(timeout: 10))
    let mac = app.staticTexts.matching(identifier: "card-mac").firstMatch
    XCTAssertTrue(mac.waitForExistence(timeout: 5))
    XCTAssertEqual(mac.label, "Studio Mac")
    app.terminate()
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
    field.typeWhenFocused("Keep this draft")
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

  /// Holding a card's Ask listens, and on release its words wait in the card's composer, unsent, even with Review before sending,
  /// which the pill has no panel for.
  @MainActor
  func testHoldingACardsAskPutsItsWordsInTheComposer() {
    let app = launch(["--ui-sample", "--ui-voice", "ready", "-talkDelay", "<integer>0</integer>"])
    let ask = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Ask about")).firstMatch
    XCTAssertTrue(ask.waitForExistence(timeout: 10))
    ask.press(forDuration: talkHold)
    XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "value == %@", "What needs me")).firstMatch.waitForExistence(timeout: 10))
    XCTAssertTrue(app.buttons["Leave"].exists)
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
        // Each send stays on its way until its timer is ended.
        let app = openForSendKey(name, ["--assistant-ui-sends", sends] + XCUIApplication.heldTimers)
        func box() -> XCUIElement {
          ["Guide", "Continue", "Own words"].contains(name) ? taskWords(app) : homeField(app)
        }
        func shows() -> String {
          guard box().exists else { return "closed" }
          let value = box().value as? String ?? ""
          return empty.contains(value) ? "empty" : value.replacingOccurrences(of: "\n", with: "⏎")
        }
        XCTAssertTrue(box().waitForExistence(timeout: 10), key)
        box().typeWhenFocused(words)
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), key)
        app.keyboards.buttons["Send"].firstMatch.tap()
        _ = waits(1) { false }
        let first = name == "Own words" ? "closed" : shows()
        if app.keyboards.buttons["Send"].exists {
          app.keyboards.buttons["Send"].firstMatch.tap()
        }
        let early = sent(app)
        // It goes, or fails and its words are back; then a moment more for anything after that.
        app.endTimers()
        _ = waits(10) { sends == "slow" ? !sent(app).isEmpty : name == "Own words" || shows() == words }
        app.afterTimers()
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
    field.typeWhenFocused("@")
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
    field.typeWhenFocused("Fixture reply check.\n")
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
    XCTAssertTrue(waits(10) { last()?.frame.maxY ?? .infinity <= field.frame.minY }, "the card's last row ends above the composer")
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
}
