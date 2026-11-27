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
  func testTasksDetailOpenPagesSearchAndNewTask() {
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
      // The task opens as its conversation: your request as a bubble, the running turn's steps, and the composer to steer.
      XCTAssertTrue(app.staticTexts["Retry failed webhook deliveries up to five times with exponential backoff. Keep the existing idempotency key."]
        .waitForExistence(timeout: 5))
      let label = "Message, or press and hold to talk"
      let field = app.textViews[label].exists ? app.textViews[label] : app.textFields[label]
      XCTAssertTrue(app.buttons["Stop"].exists && field.placeholderValue == "Running · type to steer")
      capture("Task · \(suffix)")
      app.buttons["Back to Work"].firstMatch.tap()

      // Open: the Macs' older open tasks, five at first and the rest a tap away; search narrows every group.
      let more = app.buttons["Show 20 more · 6 left"]
      for _ in 0 ..< 8 where !more.exists || !more.isHittable {
        app.swipeUp()
      }
      more.tap()
      let oldest = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Split the webhook worker into its own module")).firstMatch
      for _ in 0 ..< 6 where !oldest.exists {
        app.swipeUp()
      }
      XCTAssertTrue(oldest.exists)
      XCTAssertFalse(more.exists)
      let search = app.textFields["Search tasks"]
      search.tap()
      search.typeText("parquet")
      let parquet = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Add Parquet stats to the storage reader")).firstMatch
      XCTAssertTrue(parquet.waitForExistence(timeout: 3))
      XCTAssertFalse(running.exists)
      capture("Tasks search · \(suffix)")
      parquet.tap()
      XCTAssertTrue(app.buttons["Back to Work"].firstMatch.waitForExistence(timeout: 5))
      app.buttons["Back to Work"].firstMatch.tap()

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

  /// A task's pull request sits in its header's status line, with its checks, and opens the pull request's page.
  @MainActor
  func testTaskHeaderOpensItsPullRequest() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "task-pr"]
    app.launch()
    let chip = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Pull request sample/mobile#61, 7 of 8 checks pass")).firstMatch
    XCTAssertTrue(chip.waitForExistence(timeout: 10))
    capture("Task with its PR")
    chip.tap()
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Cache the order list")).firstMatch.waitForExistence(timeout: 5))
  }

  /// As on pull request rows, a hosted issue's row shows its repository owner's face and its author's.
  @MainActor
  func testAnIssueRowShowsTheRepositoryAndAuthorFaces() {
    let app = launch(dark: false)
    app.buttons["tab-work"].tap()
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Issues")).firstMatch.tap()
    let issue = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Show an estimated delivery date")).firstMatch
    XCTAssertTrue(issue.waitForExistence(timeout: 5))
    XCTAssertEqual(issue.identifier, "issueRow.faces2")
  }

  /// A local work item has no issue behind it; its description is the context written for it on the Mac.
  @MainActor
  func testALocalWorkItemShowsItsContextAsItsDescription() {
    let app = launch(dark: false)
    app.buttons["tab-work"].tap()
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Issues")).firstMatch.tap()
    let item = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Remove the legacy admin export")).firstMatch
    XCTAssertTrue(item.waitForExistence(timeout: 5))
    item.tap()
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "unused since 2.6")).firstMatch.waitForExistence(timeout: 5))
    XCTAssertFalse(app.staticTexts["No description."].exists)
    // Made on the Mac, it has no author to name or show.
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Updated ")).firstMatch.exists)
    XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Unknown")).firstMatch.exists)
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
