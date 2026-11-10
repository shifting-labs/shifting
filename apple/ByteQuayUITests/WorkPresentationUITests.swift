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
  func testTaskSectionsAndComposerInLightAndDarkLargeText() {
    continueAfterFailure = false
    for largeText in [false, true] {
      let app = XCUIApplication()
      if largeText {
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
      }
      app.launch()
      XCTAssertTrue(app.buttons["enterPreview"].waitForExistence(timeout: 10))
      app.buttons["enterPreview"].tap()
      app.tabBars.buttons["Work"].tap()
      XCTAssertTrue(app.segmentedControls.buttons["Tasks"].waitForExistence(timeout: 5))
      capture(largeText ? "Work · Dark · Accessibility XXXL" : "Work · Light")
      app.segmentedControls.buttons["Completed"].tap()
      let completed = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Add keyboard shortcuts to search")).firstMatch
      reveal(completed, in: app)
      XCTAssertTrue(completed.isHittable)
      capture(largeText ? "Work results · Dark · Accessibility XXXL" : "Work results · Light")
      let active = app.segmentedControls.buttons["Active"]
      for _ in 0 ..< 10 where !active.isHittable {
        app.swipeDown()
      }
      active.tap()
      let task = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Fix pagination on the activity feed")).firstMatch
      reveal(task, in: app)
      task.tap()
      XCTAssertTrue(app.navigationBars["Task"].waitForExistence(timeout: 5))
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
