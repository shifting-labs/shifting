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
  func testChatListOpensOriginalConversationAndComposer() {
    continueAfterFailure = false
    for largeText in [false, true] {
      let app = XCUIApplication()
      app.launchArguments = ["--assistant-ui-fixture", "loaded"]
      if largeText {
        app.launchArguments += ["--assistant-ui-dark", "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark"]
      }
      app.launch()
      XCTAssertTrue(app.staticTexts["assistantUIFixture"].waitForExistence(timeout: 10))
      capture("Assistant home \(largeText ? "dark large" : "light")")
      let chat = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "assistantChat-")).firstMatch
      for _ in 0 ..< 18 where !chat.isHittable {
        app.swipeUp()
      }
      XCTAssertTrue(chat.isHittable)
      capture("Assistant chats \(largeText ? "dark large" : "light")")
      chat.tap()
      XCTAssertTrue(app.navigationBars["Example conversation"].waitForExistence(timeout: 10))
      if largeText {
        app.buttons["assistantWriteMessage"].tap()
      }
      let draft = app.textViews["assistantDraft"]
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
