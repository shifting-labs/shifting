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

final class WorkPresentationUITests: XCTestCase {
  @MainActor
  func testWorkItemsAndInboxRemainReachableFromWork() {
    continueAfterFailure = false
    let app = XCUIApplication()
    app.launchArguments = ["--ui-design-capture"]
    app.launch()
    XCTAssertTrue(app.buttons["enterPreview"].waitForExistence(timeout: 10))
    app.buttons["enterPreview"].tap()
    app.buttons["tab-work"].tap()
    app.buttons["workItems"].tap()
    let item = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Make search results easier to scan")).firstMatch
    XCTAssertTrue(item.waitForExistence(timeout: 5))
    capture("Work items · Light")
    item.tap()
    XCTAssertEqual(app.staticTexts["screenTitle"].label, "Work item")
    capture("Work item detail · Light")
    app.buttons["Start task"].tap()
    XCTAssertTrue(app.navigationBars["Start task"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["Studio Mac"].exists)
    app.buttons["Done"].tap()
    app.buttons["designBack"].tap()
    app.buttons["workOptions"].tap()
    app.buttons["Inbox"].tap()
    XCTAssertTrue(app.staticTexts["No unread items"].waitForExistence(timeout: 5))
    XCTAssertEqual(app.staticTexts["screenTitle"].label, "Inbox")
    XCTAssertTrue(app.buttons["inboxUnread"].isSelected)
    app.buttons["inboxAll"].tap()
    XCTAssertTrue(app.staticTexts["No inbox items"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.buttons["inboxAll"].isSelected)
    XCTAssertFalse(app.buttons["inboxUnread"].isSelected)
    app.buttons["inboxUnread"].tap()
    XCTAssertTrue(app.staticTexts["No unread items"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.buttons["inboxUnread"].isSelected)
    XCTAssertFalse(app.buttons["inboxAll"].isSelected)
    capture("Inbox · Light")
    app.terminate()
  }

  @MainActor
  func testTaskSectionsAndComposerInLightAndDarkLargeText() {
    continueAfterFailure = false
    for largeText in [false, true] {
      let app = XCUIApplication()
      app.launchArguments = ["--ui-design-capture"]
      if largeText {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
      }
      app.launch()
      XCTAssertTrue(app.buttons["enterPreview"].waitForExistence(timeout: 10))
      app.buttons["enterPreview"].tap()
      app.buttons["tab-work"].tap()
      XCTAssertTrue(app.buttons["workTasks"].waitForExistence(timeout: 5))
      capture(largeText ? "Work · Dark · Accessibility XXXL" : "Work · Light")
      app.buttons["workOptions"].tap()
      app.buttons["Completed"].tap()
      let completed = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Add keyboard shortcuts to search")).firstMatch
      reveal(completed, in: app)
      XCTAssertTrue(completed.isHittable)
      capture(largeText ? "Work results · Dark · Accessibility XXXL" : "Work results · Light")
      app.buttons["workOptions"].tap()
      app.buttons["Active"].tap()
      let task = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Fix pagination on the activity feed")).firstMatch
      reveal(task, in: app)
      task.tap()
      XCTAssertTrue(app.staticTexts["screenTitle"].waitForExistence(timeout: 5))
      XCTAssertEqual(app.staticTexts["screenTitle"].label, "Task")
      capture(largeText ? "Task detail · Dark · Accessibility XXXL" : "Task detail · Light")
      let editor = app.descendants(matching: .any).matching(identifier: "previewTaskFollowUp").firstMatch
      reveal(editor, in: app)
      editor.tap()
      editor.typeText("Keep the selected filter visible.")
      XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
      capture(largeText ? "Task composer keyboard · Dark · Accessibility XXXL" : "Task composer keyboard · Light")
      app.buttons["Done"].tap()
      let keyboardDismissed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: app.keyboards.firstMatch)
      XCTAssertEqual(XCTWaiter.wait(for: [keyboardDismissed], timeout: 5), .completed)
      let preview = app.buttons["Preview follow-up"]
      reveal(preview, in: app)
      preview.tap()
      XCTAssertTrue(app.navigationBars["Continue task"].waitForExistence(timeout: 5))
      reveal(app.staticTexts["Preview only"], in: app)
      XCTAssertTrue(app.staticTexts["Preview only"].exists)
      capture(largeText ? "Task request preview · Dark · Accessibility XXXL" : "Task request preview · Light")
      app.terminate()
    }
  }

  @MainActor
  private func reveal(_ element: XCUIElement, in app: XCUIApplication) {
    for _ in 0 ..< 16 {
      if element.exists, element.isHittable {
        return
      }
      app.swipeUp()
    }
    XCTAssertTrue(element.exists && element.isHittable)
  }

  @MainActor
  private func capture(_ name: String) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
