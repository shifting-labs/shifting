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
  @MainActor
  func testNewConversationsReceiveCanonicalMacReplies() {
    continueAfterFailure = false
    let app = launch("reply")
    chooseDestination(in: app)
    for attempt in 0 ..< 2 {
      if attempt > 0 {
        app.buttons["assistantConversationOptions"].tap()
        app.buttons["New conversation"].firstMatch.tap()
      }
      let editor = editor(in: app)
      XCTAssertTrue(editor.waitForExistence(timeout: 5))
      editor.tap()
      editor.typeText("Fixture reply check.")
      app.buttons["Send message"].tap()
      assertKeyboardDismissed(in: app)
      let reply = app.staticTexts["This fixture reply belongs to your new conversation."]
      XCTAssertTrue(reply.waitForExistence(timeout: 35))
      reveal(reply, in: app)
      assertPlaybackIsReachable(in: app)
      capture("New conversation reply \(attempt + 1)")
    }
  }

  @MainActor
  func testSendingFromAccessibilityComposerRevealsReply() {
    continueAfterFailure = false
    let app = launch("reply", appearance: ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark"])
    chooseDestination(in: app)
    app.buttons["assistantWriteMessage"].tap()
    let destination = app.staticTexts["assistantComposerDestination"]
    XCTAssertTrue(destination.waitForExistence(timeout: 5))
    XCTAssertEqual(destination.label, "Sends to Fixture Mac")
    XCTAssertFalse(app.buttons["assistantDestination"].isHittable, "The sheet must keep its captured Mac; its label and Send action must share that destination.")
    let editor = editor(in: app)
    XCTAssertTrue(editor.waitForExistence(timeout: 5))
    editor.tap()
    editor.typeText("Fixture reply check.")
    app.buttons["Send message"].tap()
    assertKeyboardDismissed(in: app)
    let dismissed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: app.navigationBars["Message"])
    XCTAssertEqual(XCTWaiter.wait(for: [dismissed], timeout: 5), .completed)
    XCTAssertTrue(app.buttons["assistantWriteMessage"].isHittable)
    let reply = app.staticTexts["This fixture reply belongs to your new conversation."]
    XCTAssertTrue(reply.waitForExistence(timeout: 35))
    reveal(reply, in: app)
    assertPlaybackIsReachable(in: app)
    capture("Sent reply · Dark · Accessibility XXXL")
  }

  @MainActor
  func testConnectedCardsKeepOriginWhileOpeningTaskAndWorkItem() {
    let app = launch("loaded")
    let task = app.buttons["Open Task: Improve repository cache"]
    reveal(task, in: app)
    capture("Assistant Today · Light")
    task.tap()
    XCTAssertTrue(app.staticTexts["Reduce repeated lookups while retaining fresh repository state."].waitForExistence(timeout: 10))
    XCTAssertTrue(app.staticTexts["Fixture Mac"].firstMatch.exists)
    capture("Assistant linked task")
    goBack(in: app)
    openToday(in: app)
    let item = app.buttons["Open Work item: Improve search"]
    reveal(item, in: app)
    item.tap()
    XCTAssertTrue(app.staticTexts["Keyboard selection remains visible while navigating search results."].waitForExistence(timeout: 10))
    XCTAssertTrue(app.staticTexts["Fixture Mac"].firstMatch.exists)
    capture("Assistant linked work item")
  }

  @MainActor
  func testConnectedProposalsAndActionResults() {
    let app = launch("loaded")
    openChat(in: app)
    reveal(app.staticTexts["Task proposal"], in: app)
    XCTAssertTrue(app.staticTexts["Improve keyboard navigation in search results and verify selection remains visible."].exists)
    capture("Assistant proposal")
    reveal(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Mac reported done")).firstMatch, in: app)
    XCTAssertTrue(app.staticTexts["Action result"].firstMatch.exists)
    capture("Assistant action result")
    reveal(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Refused")).firstMatch, in: app)
    capture("Assistant refused result")
    XCTAssertTrue(app.staticTexts["assistantUIFixture"].exists)
  }

  @MainActor
  func testConnectedLoadingEmptyAndFailureStates() {
    var app = launch("loading")
    XCTAssertTrue(app.staticTexts["Waiting for Mac…"].waitForExistence(timeout: 10))
    XCTAssertFalse(app.staticTexts["No attention cards in this Mac's latest update."].exists)
    capture("Assistant waiting for Mac")
    app.terminate()
    app = launch("empty")
    XCTAssertTrue(app.staticTexts["No attention cards in this Mac's latest update."].waitForExistence(timeout: 10))
    openToday(in: app)
    reveal(app.staticTexts["No planned items in this Mac's agenda."], in: app)
    capture("Assistant empty Today")
    app.terminate()
    app = launch("failure")
    XCTAssertTrue(app.staticTexts["Could not load Today"].waitForExistence(timeout: 10))
    XCTAssertTrue(app.buttons["assistantRefresh"].firstMatch.exists)
    XCTAssertFalse(app.staticTexts["No attention cards in this Mac's latest update."].exists)
    capture("Assistant refresh failure")
  }

  @MainActor
  func testConnectedStaleAndOfflineKeepReceivedCards() {
    for scenario in ["stale", "offline"] {
      let app = launch(scenario)
      let cached = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Cached · Updated")).firstMatch
      XCTAssertTrue(cached.waitForExistence(timeout: 10))
      XCTAssertTrue(app.staticTexts["This view could not be refreshed. Showing the last received data, if available."].exists)
      reveal(app.staticTexts["Cache question"], in: app)
      capture("Assistant cached cards · \(scenario)")
      app.terminate()
    }
  }

  @MainActor
  func testConnectedCardsInDarkModeWithLargeText() {
    let app = launch("loaded", appearance: ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark"])
    reveal(app.staticTexts["Cache question"], in: app)
    capture("Assistant attention · Dark · Accessibility XXXL")
    let task = app.buttons["Open Task: Improve repository cache"]
    reveal(task, in: app)
    XCTAssertTrue(task.isHittable)
    capture("Assistant reference · Dark · Accessibility XXXL")
    openToday(in: app)
    reveal(app.staticTexts["Prepare search improvements"], in: app)
    capture("Assistant Today · Dark · Accessibility XXXL")
  }

  @MainActor
  func testConnectedConversationInDarkModeWithLargeText() {
    let app = launch("loaded", appearance: ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark"])
    openChat(in: app)
    reveal(app.staticTexts["Task proposal"], in: app)
    capture("Assistant proposal · Dark · Accessibility XXXL")
    reveal(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Mac reported done")).firstMatch, in: app)
    capture("Assistant result · Dark · Accessibility XXXL")
    app.buttons["assistantWriteMessage"].tap()
    XCTAssertTrue(editor(in: app).waitForExistence(timeout: 5))
    capture("Assistant composer · Dark · Accessibility XXXL")
    app.buttons["Done"].tap()
    XCTAssertTrue(app.buttons["assistantWriteMessage"].waitForExistence(timeout: 5))
  }

  @MainActor
  private func editor(in app: XCUIApplication) -> XCUIElement {
    app.descendants(matching: .any).matching(identifier: "assistantDraft").firstMatch
  }

  @MainActor
  private func chooseDestination(in app: XCUIApplication) {
    app.buttons["assistantDestination"].tap()
    app.buttons["Fixture Mac"].firstMatch.tap()
  }

  @MainActor
  private func openChat(in app: XCUIApplication) {
    let chat = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "assistantChat-")).firstMatch
    reveal(chat, in: app)
    chat.tap()
    XCTAssertTrue(app.buttons["assistantConversationOptions"].waitForExistence(timeout: 5))
  }

  @MainActor
  private func openToday(in app: XCUIApplication) {
    let options = app.buttons["Assistant options"]
    reveal(options, in: app)
    options.tap()
    app.buttons["Today · Fixture Mac"].firstMatch.tap()
  }

  @MainActor
  private func goBack(in app: XCUIApplication) {
    if app.buttons["designBack"].exists {
      app.buttons["designBack"].tap()
    } else {
      app.navigationBars.buttons.element(boundBy: 0).tap()
    }
  }

  @MainActor
  private func launch(_ scenario: String, appearance: [String] = []) -> XCUIApplication {
    let app = XCUIApplication()
    app.launchArguments = ["--assistant-ui-fixture", scenario] + appearance + (appearance.contains("Dark") ? ["--assistant-ui-dark"] : [])
    app.launch()
    XCTAssertTrue(app.staticTexts["assistantUIFixture"].waitForExistence(timeout: 10))
    return app
  }

  @MainActor
  private func reveal(_ element: XCUIElement, in app: XCUIApplication) {
    app.revealAssistantElement(element)
  }

  @MainActor
  private func assertPlaybackIsReachable(in app: XCUIApplication) {
    let playback = app.buttons["assistantPlayback-fixture-reply"]
    XCTAssertTrue(playback.waitForExistence(timeout: 5))
    reveal(playback, in: app)
    XCTAssertTrue(playback.isHittable)
    XCTAssertEqual(playback.label, "Play reply")
  }

  @MainActor
  private func assertKeyboardDismissed(in app: XCUIApplication) {
    let dismissed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: app.keyboards.firstMatch)
    XCTAssertEqual(XCTWaiter.wait(for: [dismissed], timeout: 5), .completed)
  }

  @MainActor
  private func capture(_ name: String) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
