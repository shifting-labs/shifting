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
      XCTAssertTrue(app.buttons["tab-assistant"].waitForExistence(timeout: 10))
      XCTAssertTrue(app.buttons["tab-work"].exists && app.buttons["tab-settings"].exists)
      XCTAssertTrue(app.staticTexts["Decision"].waitForExistence(timeout: 5))
      capture("Assistant home · \(suffix)")

      app.buttons["Chats"].firstMatch.tap()
      XCTAssertTrue(app.buttons["New chat"].waitForExistence(timeout: 5))
      capture("Chats · \(suffix)")
      app.buttons["Webhook retries, Studio Mac"].tap()
      XCTAssertTrue(app.staticTexts["Webhook retries"].waitForExistence(timeout: 5))
      XCTAssertFalse(app.buttons["tab-assistant"].exists, "A conversation hides the tab bar")
      capture("Conversation · \(suffix)")
      app.buttons["Assistant"].firstMatch.tap()
      XCTAssertTrue(app.buttons["tab-assistant"].waitForExistence(timeout: 5))
      app.terminate()
    }
  }

  @MainActor
  func testComposerKeepsEachMacsDraft() {
    continueAfterFailure = false
    let app = launch(["--ui-sample"])
    let field = app.textViews["Message the Assistant"].exists ? app.textViews["Message the Assistant"] : app.textFields["Message the Assistant"]
    XCTAssertTrue(field.waitForExistence(timeout: 10))
    let pill = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Send to ")).firstMatch
    let first = pill.label.replacingOccurrences(of: "Send to ", with: "")
    let other = first == "Studio Mac" ? "Travel Mac" : "Studio Mac"
    // The menu draws over the page, whose cards also start with Mac names: its option is the last match.
    func pick(_ name: String) {
      let options = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name))
      options.element(boundBy: options.count - 1).tap()
    }
    field.tap()
    field.typeText("Keep this draft")
    pill.tap()
    pick(other)
    XCTAssertTrue(app.buttons["Send to \(other)"].waitForExistence(timeout: 5))
    XCTAssertNotEqual(field.value as? String, "Keep this draft")
    app.buttons["Send to \(other)"].tap()
    pick(first)
    XCTAssertTrue(app.buttons["Send to \(first)"].waitForExistence(timeout: 5))
    XCTAssertEqual(field.value as? String, "Keep this draft")
  }

  @MainActor
  func testTappingTheTalkButtonExplainsHolding() {
    let app = launch(["--ui-sample"])
    let talk = app.buttons["Hold to talk"].firstMatch
    XCTAssertTrue(talk.waitForExistence(timeout: 10))
    talk.tap()
    XCTAssertTrue(app.staticTexts["Hold to talk"].waitForExistence(timeout: 3))
  }

  /// The "@" shortcuts are folded behind the @ button; a pick fills the composer with a command, then a repository, and the
  /// button beside Hold to talk sends it, for a keyboard without a send key.
  @MainActor
  func testShortcutThenRepositoryThenSendButton() {
    let app = launch(["--ui-sample"])
    let at = app.buttons["Shortcuts"]
    XCTAssertTrue(at.waitForExistence(timeout: 10))
    let contribute = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "@contribute")).firstMatch
    XCTAssertFalse(contribute.exists)
    let send = app.buttons.matching(identifier: "sendTyped").firstMatch
    XCTAssertFalse(send.exists)
    // The button opens and closes the panel.
    at.tap()
    XCTAssertTrue(contribute.waitForExistence(timeout: 3))
    capture("Shortcuts open")
    at.tap()
    XCTAssertFalse(contribute.waitForExistence(timeout: 1))
    at.tap()
    contribute.tap()
    let repository = app.buttons["sample/app"]
    XCTAssertTrue(repository.waitForExistence(timeout: 5))
    repository.tap()
    let field = app.textViews["Message the Assistant"].exists ? app.textViews["Message the Assistant"] : app.textFields["Message the Assistant"]
    XCTAssertEqual(field.value as? String, "@contribute sample/app ")
    send.tap()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
  }

  /// After @review and a repository, the composer lists pull requests to review, as the Mac does; one puts its title and number
  /// in the message.
  @MainActor
  func testReviewSuggestsPullRequestsAndFillsTheLink() {
    let app = launch(["--ui-sample"])
    let at = app.buttons["Shortcuts"]
    XCTAssertTrue(at.waitForExistence(timeout: 10))
    at.tap()
    let review = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "@review")).firstMatch
    XCTAssertTrue(review.waitForExistence(timeout: 3))
    review.tap()
    let repository = app.buttons["sample/app"]
    XCTAssertTrue(repository.waitForExistence(timeout: 5))
    repository.tap()
    XCTAssertTrue(app.staticTexts["Open pull requests from others"].waitForExistence(timeout: 5))
    let item = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", " · ")).firstMatch
    XCTAssertTrue(item.waitForExistence(timeout: 5))
    capture("Review suggestions")
    item.tap()
    let field = app.textViews["Message the Assistant"].exists ? app.textViews["Message the Assistant"] : app.textFields["Message the Assistant"]
    // The pull request reads as its title and number, as on the Mac.
    let text = field.value as? String ?? ""
    XCTAssertTrue(text.hasPrefix("@review sample/app ") && text.range(of: #" #\d+ $"#, options: .regularExpression) != nil, text)
  }

  /// A result's Continue offers the Assistant's next steps, recommended first; a tap sends that text.
  @MainActor
  func testContinueOffersTheAssistantsNextSteps() {
    let app = launch(["--ui-sample"])
    XCTAssertTrue(app.staticTexts["The date picker test now uses a frozen clock; committed, not pushed."].waitForExistence(timeout: 15))
    let continues = app.buttons.matching(NSPredicate(format: "label == %@", "Continue this work"))
    let recommended = app.buttons["Update the PR description with the final numbers"]
    for index in 0 ..< continues.count {
      continues.element(boundBy: index).tap()
      if recommended.waitForExistence(timeout: 3) {
        break
      }
      app.buttons["Cancel"].firstMatch.tap()
    }
    XCTAssertTrue(recommended.exists && app.buttons["Push the branch"].exists && app.buttons["Leave it as is"].exists)
    XCTAssertEqual(recommended.value as? String, "Recommended")
    capture("Continue with next steps")
    // It goes the way typed text does; sample data sends nothing and says so.
    recommended.tap()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
  }

  /// Home, a chat and a task start their composers at three lines and grow them with the text, up to half the screen.
  @MainActor
  func testComposersStartAtThreeLinesAndGrowToHalfTheScreen() {
    let long = "Look at the failing integration-tests check on #147. It times out on the fifth retry because the backoff adds up to "
      + "31 seconds and the provider gives up at 30. Cap the total delay at 25 seconds, keep the idempotency key on every attempt, "
      + "log the final failure reason with the delivery ID, and add a test for a 410 Gone response."
    for (screen, label) in [(nil, "Message the Assistant"), ("chat", "Message"), ("task", "Guide this task")] as [(String?, String)] {
      let app = launch(["--ui-sample"] + (screen.map { ["--ui-screen", $0] } ?? []))
      let field = app.textViews[label].exists ? app.textViews[label] : app.textFields[label]
      XCTAssertTrue(field.waitForExistence(timeout: 10), label)
      // Three lines of 17-point text.
      XCTAssertGreaterThanOrEqual(field.frame.height, 60, label)
      let empty = field.frame.height
      field.tap()
      field.typeText(long)
      // The task field's name is its placeholder, gone once there is text.
      let typed = app.descendants(matching: .any).matching(NSPredicate(format: "hasKeyboardFocus == true")).firstMatch
      XCTAssertGreaterThan(typed.frame.height, empty + 22, label)
      XCTAssertLessThanOrEqual(typed.frame.height, app.frame.height * 0.5 - 70 + 12, label)
      capture("Long composer · \(screen ?? "home")")
      app.terminate()
    }
  }

  /// A Today to-do's Start task opens New task with the to-do written in, rather than only switching to Work.
  @MainActor
  func testTodayToDoStartsANewTaskWithItsText() {
    let app = launch(["--ui-sample"])
    let today = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Today, ")).firstMatch
    XCTAssertTrue(today.waitForExistence(timeout: 10))
    today.tap()
    // The row's own button, not its checkbox: its label carries the kind.
    let todo = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@ AND label CONTAINS %@", "Write release notes for 2.9", "To-do")).firstMatch
    for _ in 0 ..< 4 where !todo.isHittable {
      app.swipeUp()
    }
    todo.tap()
    let start = app.buttons["Start task"]
    XCTAssertTrue(start.waitForExistence(timeout: 3))
    start.tap()
    XCTAssertTrue(app.staticTexts["New task"].waitForExistence(timeout: 5))
    let prompt = app.textViews["Prompt"].exists ? app.textViews["Prompt"] : app.textFields["Prompt"]
    XCTAssertEqual(prompt.value as? String, "Write release notes for 2.9")
  }

  @MainActor
  func testConnectedTodayAndConversationFromSignedRecords() {
    continueAfterFailure = false
    let app = launch(["--assistant-ui-fixture", "loaded"])
    let today = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Today, ")).firstMatch
    XCTAssertTrue(today.waitForExistence(timeout: 10))
    today.tap()
    XCTAssertTrue(app.staticTexts["Prepare search improvements"].waitForExistence(timeout: 5))
    XCTAssertFalse(app.staticTexts["Decision"].exists)
    capture("Connected home")
    app.buttons["Chats"].firstMatch.tap()
    app.buttons["Example conversation, Fixture Mac"].tap()
    XCTAssertTrue(app.staticTexts["What should I work on next?"].waitForExistence(timeout: 10))
    XCTAssertTrue(app.staticTexts["Prepare a focused search task."].exists)
    capture("Connected conversation")
  }

  @MainActor
  func testSendingFromHomeOpensTheNewConversationsReply() {
    continueAfterFailure = false
    let app = launch(["--assistant-ui-fixture", "reply"])
    let field = app.textViews["Message the Assistant"].exists ? app.textViews["Message the Assistant"] : app.textFields["Message the Assistant"]
    XCTAssertTrue(field.waitForExistence(timeout: 10))
    field.tap()
    field.typeText("Fixture reply check.\n")
    XCTAssertTrue(app.staticTexts["This fixture reply belongs to your new conversation."].waitForExistence(timeout: 20))
    capture("Reply in new conversation")
  }

  @MainActor
  func testConnectedEmptyHomeShowsNoEmptySections() {
    let app = launch(["--assistant-ui-fixture", "empty"])
    XCTAssertTrue(app.buttons["Chats"].firstMatch.waitForExistence(timeout: 10))
    _ = XCTWaiter.wait(for: [XCTestExpectation(description: "The fixture's empty Mac data arrives")], timeout: 3)
    for title in ["Decision", "Today", "Running", "Results", "My work"] {
      XCTAssertFalse(app.staticTexts[title].exists, title)
    }
    capture("Connected empty home")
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
