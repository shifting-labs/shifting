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

final class IssuesAndTasksUITests: XCTestCase {
  @MainActor
  func testIssuesStartTaskAndClosedFilter() {
    continueAfterFailure = false
    for dark in [false, true] {
      let app = launch(dark: dark)
      let suffix = dark ? "Dark · Large text" : "Light"
      app.buttons["tab-work"].tap()
      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Issues")).firstMatch.tap()
      let issue = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Show an estimated delivery date")).firstMatch
      XCTAssertTrue(issue.waitForExistence(timeout: 5))
      capture("Issues · \(suffix)")
      app.buttons["Closed"].tap()
      XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Broken anchors")).firstMatch.waitForExistence(timeout: 3))
      app.buttons["Open"].tap()
      issue.tap()
      XCTAssertTrue(app.staticTexts["Description"].waitForExistence(timeout: 5))
      capture("Issue · \(suffix)")
      app.buttons["Start task"].tap()
      XCTAssertTrue(app.buttons["Start on Studio Mac"].waitForExistence(timeout: 5))
      let prompt = app.textViews["Prompt"].exists ? app.textViews["Prompt"] : app.textFields["Prompt"]
      XCTAssertTrue((prompt.value as? String)?.hasPrefix("Show an estimated delivery date") == true)
      capture("Start task · \(suffix)")
      app.buttons["Start on Studio Mac"].tap()
      XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
      app.terminate()
    }
  }

  @MainActor
  func testTasksDetailDismissWithUndoAndNewTask() {
    continueAfterFailure = false
    for dark in [false, true] {
      let app = launch(dark: dark)
      let suffix = dark ? "Dark · Large text" : "Light"
      app.buttons["tab-work"].tap()
      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Tasks")).firstMatch.tap()
      let running = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Retry failed webhook deliveries")).firstMatch
      XCTAssertTrue(app.staticTexts["Upgrade the date library to 4.2"].waitForExistence(timeout: 5))
      capture("Tasks · \(suffix)")
      for _ in 0 ..< 6 where !running.isHittable {
        app.swipeUp()
      }
      running.tap()
      XCTAssertTrue(app.staticTexts["Running the webhook tests"].waitForExistence(timeout: 5))
      let label = "Message, or press and hold to talk"
      let field = app.textViews[label].exists ? app.textViews[label] : app.textFields[label]
      XCTAssertTrue(app.buttons["Stop"].exists && field.placeholderValue == "Guide this task")
      capture("Task · \(suffix)")
      app.buttons["Back"].firstMatch.tap()

      let result = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Ready · 2 turns")).firstMatch
      for _ in 0 ..< 8 where !result.exists || !result.isHittable {
        app.swipeUp()
      }
      result.swipeLeft()
      XCTAssertTrue(app.buttons["Dismiss"].waitForExistence(timeout: 3))
      app.buttons["Dismiss"].tap()
      XCTAssertTrue(app.buttons["Undo"].waitForExistence(timeout: 3))
      app.buttons["Undo"].tap()
      XCTAssertTrue(result.waitForExistence(timeout: 3))

      app.buttons["New task"].firstMatch.tap()
      XCTAssertTrue(app.staticTexts["New task"].waitForExistence(timeout: 5))
      let prompt = app.textViews["Prompt"].exists ? app.textViews["Prompt"] : app.textFields["Prompt"]
      prompt.tap()
      prompt.typeText("Add a dark mode toggle to the account page")
      capture("New task · \(suffix)")
      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Start on")).firstMatch.tap()
      XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
      app.terminate()
    }
  }

  /// A task with a pull request shows its summary under the state; the Pull request switch shows its checks in place, its files
  /// and its conversation, and the card opens the pull request. A task without one shows neither.
  @MainActor
  func testTaskShowsItsPullRequest() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "task-pr"]
    app.launch()
    let card = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "pull request sample/mobile number 61")).firstMatch
    XCTAssertTrue(card.waitForExistence(timeout: 10))
    XCTAssertTrue((card.value as? String ?? "").contains("Blocked"))
    capture("Task with its PR")
    // Several pull requests: chips switch the summary, as the Mac's switcher does.
    let other = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Pull request sample/mobile number 57")).firstMatch
    XCTAssertTrue(other.exists)
    other.tap()
    XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "pull request sample/mobile number 57")).firstMatch.waitForExistence(timeout: 5))
    capture("Task's PR chips")
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Pull request sample/mobile number 61")).firstMatch.tap()
    XCTAssertTrue(card.waitForExistence(timeout: 5))
    app.buttons["Pull request"].tap()
    let failing = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "build")).firstMatch
    XCTAssertTrue(failing.waitForExistence(timeout: 5))
    failing.tap()
    let log = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Log")).firstMatch
    XCTAssertTrue(log.waitForExistence(timeout: 5))
    XCTAssertTrue((log.value as? String ?? "").contains("FAIL"))
    capture("Task's PR checks")
    app.buttons["Files"].tap()
    XCTAssertTrue(app.buttons["ios/Orders/OrderListCache.swift, 120 additions, 0 deletions"].waitForExistence(timeout: 5))
    card.tap()
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Cache the order list")).firstMatch.waitForExistence(timeout: 5))
    app.terminate()

    app.launchArguments = ["--ui-sample", "--ui-screen", "task-result"]
    app.launch()
    XCTAssertTrue(app.staticTexts["Task"].waitForExistence(timeout: 10))
    XCTAssertFalse(app.buttons["Pull request"].exists)
  }

  @MainActor
  private func launch(dark: Bool) -> XCUIApplication {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-design-capture"]
    if dark {
      app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
    }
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
