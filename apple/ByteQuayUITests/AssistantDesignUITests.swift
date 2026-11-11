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

final class AssistantDesignUITests: XCTestCase {
  @MainActor
  func testDenseResultsKeepChatsReachableAndExpandOnRequest() {
    continueAfterFailure = false
    for largeText in [false, true] {
      let app = XCUIApplication()
      app.launchArguments = ["--assistant-ui-fixture", "dense", "--ui-design-capture"]
      if largeText {
        app.launchArguments += ["--assistant-ui-dark", "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark"]
      }
      app.launch()
      let toggle = app.buttons["assistantResultsToggle"]
      XCTAssertTrue(toggle.waitForExistence(timeout: 10))
      XCTAssertEqual(toggle.label, "Show all 17 results")
      XCTAssertTrue(app.staticTexts["Cache question"].exists)
      XCTAssertTrue(app.staticTexts["Search task running"].exists)
      XCTAssertTrue(app.staticTexts["Completed result 1"].exists)
      XCTAssertTrue(app.staticTexts["Completed result 2"].exists)
      XCTAssertFalse(app.staticTexts["Completed result 3"].exists)
      capture("Dense Assistant home \(largeText ? "dark large" : "light")")
      let chat = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "assistantChat-")).firstMatch
      app.revealAssistantElement(chat)
      XCTAssertTrue(chat.isHittable)
      capture("Dense Assistant chats \(largeText ? "dark large" : "light")")
      chat.tap()
      XCTAssertTrue(app.buttons["assistantConversationOptions"].waitForExistence(timeout: 10))
      XCTAssertEqual(app.staticTexts["screenTitle"].label, "Example conversation")
      XCTAssertTrue(app.staticTexts["Fixture Mac"].firstMatch.exists)
      app.buttons["designBack"].tap()
      app.revealAssistantElement(toggle)
      toggle.tap()
      for index in 1 ... 17 {
        XCTAssertTrue(app.staticTexts["Completed result \(index)"].exists)
      }
      app.revealAssistantElement(toggle)
      XCTAssertEqual(toggle.label, "Show fewer results")
      capture("Expanded Assistant results \(largeText ? "dark large" : "light")")
      toggle.tap()
      XCTAssertEqual(toggle.label, "Show all 17 results")
      XCTAssertFalse(app.staticTexts["Completed result 3"].exists)
      app.revealAssistantElement(chat)
      XCTAssertTrue(chat.isHittable)
      app.terminate()
    }
  }

  @MainActor
  func testChatListOpensOriginalConversationAndComposer() {
    continueAfterFailure = false
    for largeText in [false, true] {
      let app = XCUIApplication()
      app.launchArguments = ["--assistant-ui-fixture", "loaded", "--ui-design-capture"]
      if largeText {
        app.launchArguments += ["--assistant-ui-dark", "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark"]
      }
      app.launch()
      XCTAssertTrue(app.staticTexts["screenTitle"].waitForExistence(timeout: 10))
      XCTAssertEqual(app.staticTexts["screenTitle"].label, "Assistant")
      capture("Assistant home \(largeText ? "dark large" : "light")")
      let chat = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "assistantChat-")).firstMatch
      app.revealAssistantElement(chat)
      XCTAssertTrue(chat.isHittable)
      capture("Assistant chats \(largeText ? "dark large" : "light")")
      chat.tap()
      XCTAssertTrue(app.buttons["assistantConversationOptions"].waitForExistence(timeout: 10))
      XCTAssertEqual(app.staticTexts["screenTitle"].label, "Example conversation")
      if largeText {
        app.buttons["assistantWriteMessage"].tap()
      }
      let draft = app.descendants(matching: .any).matching(identifier: "assistantDraft").firstMatch
      XCTAssertTrue(draft.waitForExistence(timeout: 5))
      draft.tap()
      draft.typeText("Keep this draft with its original conversation.")
      XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
      XCTAssertTrue(app.buttons["Send message"].isHittable)
      capture("Assistant keyboard \(largeText ? "dark large" : "light")")
      app.terminate()
    }
  }

  @MainActor
  private func capture(_ name: String) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}

@MainActor
extension XCUIApplication {
  func revealAssistantElement(_ element: XCUIElement) {
    for _ in 0 ..< 18 {
      let scroll = scrollViews.firstMatch
      guard scroll.exists else { break }
      let navigation = navigationBars.firstMatch
      let top = max(scroll.frame.minY, navigation.exists ? navigation.frame.maxY : 0) + 12
      var bottom = min(scroll.frame.maxY, frame.maxY - 40)
      for obstruction in [buttons["assistantDestination"], buttons["assistantWriteMessage"],
                          descendants(matching: .any).matching(identifier: "assistantDraft").firstMatch,
                          buttons["tab-assistant"], keyboards.firstMatch] where obstruction.exists
      {
        bottom = min(bottom, obstruction.frame.minY - 12)
      }
      let height = max(80, bottom - top)
      let visible = CGRect(x: scroll.frame.minX, y: top, width: scroll.frame.width, height: height)
      if element.exists {
        let target = element.frame
        let fullyVisible = target.height < height - 24
          ? target.minY >= top + 12 && target.maxY <= bottom - 12
          : target.midY >= top + 12 && target.midY <= bottom - 12
        if fullyVisible, element.isHittable {
          return
        }
      }
      let offset = element.exists ? element.frame.midY - visible.midY : height
      let distance = min(max(abs(offset), 60), height * 0.6)
      let down = offset < 0
      let origin = coordinate(withNormalizedOffset: .zero)
      let start = origin.withOffset(CGVector(dx: visible.midX, dy: down ? top + 12 : bottom - 12))
      let end = origin.withOffset(CGVector(dx: visible.midX, dy: down ? top + 12 + distance : bottom - 12 - distance))
      start.press(forDuration: 0.1, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 0.2)
    }
    XCTAssertTrue(element.exists && element.isHittable, "Expected Assistant content to remain reachable by scrolling.")
  }
}
