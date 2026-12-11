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
      app.showArea("work")
      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Work items")).firstMatch.tapWhenStill()
      let issue = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Show an estimated delivery date")).firstMatch
      XCTAssertTrue(issue.waitForExistence(timeout: 5))
      capture("Issues · \(suffix)")
      app.buttons["Closed"].tapWhenStill()
      XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Broken anchors")).firstMatch.waitForExistence(timeout: 3))
      app.buttons["Open"].tapWhenStill()
      issue.tapWhenStill()
      XCTAssertTrue(app.staticTexts["Description"].waitForExistence(timeout: 5))
      capture("Issue · \(suffix)")
      app.buttons["Start task"].tapWhenStill()
      XCTAssertTrue(app.buttons["Start on Studio Mac"].waitForExistence(timeout: 5))
      let prompt = app.textInput("Prompt")
      XCTAssertTrue(prompt.waitForValue(startingWith: "Show an estimated delivery date", timeout: 5), prompt.value as? String ?? "")
      capture("Start task · \(suffix)")
      app.buttons["Start on Studio Mac"].tapWhenStill()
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
      app.showArea("work")
      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Tasks")).firstMatch.tapWhenStill()
      let running = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Retry failed webhook deliveries")).firstMatch
      XCTAssertTrue(app.staticTexts["Upgrade the date library to 4.2"].waitForExistence(timeout: 5))
      capture("Tasks · \(suffix)")
      for _ in 0 ..< 6 where !running.isHittable {
        app.swipeUp()
        running.settles()
      }
      // A swipe leaves the list coasting; a tap before it stops lands beside the row.
      running.tapWhenStill()
      // The task opens as its conversation: your request as a bubble, the running turn's steps, and the composer to steer.
      XCTAssertTrue(app.staticTexts["Retry failed webhook deliveries up to five times with exponential backoff. Keep the existing idempotency key."]
        .waitForExistence(timeout: 5))
      let label = "Message, or press and hold to talk"
      let field = app.textInput(label)
      XCTAssertTrue(app.buttons["Stop"].waitForExistence(timeout: 5) && waits(5) { field.placeholderValue == "Running · type to steer" })
      capture("Task · \(suffix)")
      app.buttons["Back to Work"].firstMatch.tapWhenStill()
      // Until the task page has gone, a swipe can reach it rather than the list.
      _ = app.buttons["Back to Work"].firstMatch.waitForNonExistence(timeout: 5)

      // Open: the Macs' older open tasks, five at first and the rest a tap away; search narrows every group.
      let more = app.buttons["Show 20 more · 6 left"]
      for _ in 0 ..< 8 where !more.exists || !more.isHittable {
        app.swipeUp()
        more.settles()
      }
      more.tapWhenStill()
      // The rows come in where it was; a swipe before they do scrolls past them.
      _ = more.waitForNonExistence(timeout: 5)
      let oldest = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Split the webhook worker into its own module")).firstMatch
      for _ in 0 ..< 6 where !oldest.exists {
        app.swipeUp()
      }
      XCTAssertTrue(oldest.waitForExistence(timeout: 5))
      XCTAssertTrue(more.waitForNonExistence(timeout: 5))
      let search = app.textFields["Search tasks"]
      search.typeWhenFocused("parquet")
      let parquet = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Add Parquet stats to the storage reader")).firstMatch
      XCTAssertTrue(parquet.waitForExistence(timeout: 3))
      XCTAssertTrue(running.waitForNonExistence(timeout: 5))
      capture("Tasks search · \(suffix)")
      parquet.tapWhenStill()
      XCTAssertTrue(app.buttons["Back to Work"].firstMatch.waitForExistence(timeout: 5))
      app.buttons["Back to Work"].firstMatch.tapWhenStill()

      app.buttons["New task"].firstMatch.tapWhenStill()
      XCTAssertTrue(app.staticTexts["New task"].waitForExistence(timeout: 5))
      let prompt = app.textInput("Prompt")
      prompt.typeWhenFocused("Add a dark mode toggle to the account page")
      capture("New task · \(suffix)")
      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Start on")).firstMatch.tapWhenStill()
      XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
      app.terminate()
    }
  }

  /// A task's pull request sits in its header's status line, with its checks, and opens the pull request's page.
  @MainActor
  func testTaskHeaderOpensItsPullRequest() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "task-pr"]
    app.launch()
    let chip = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Pull request sample/mobile#61, 7 of 8 checks pass")).firstMatch
    XCTAssertTrue(chip.waitForExistence(timeout: 10))
    capture("Task with its PR")
    chip.tapWhenStill()
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Cache the order list")).firstMatch.waitForExistence(timeout: 5))
  }

  /// Work items from every repository by source, a repository's own, and an item's linked work and close rule with Link.
  @MainActor
  func testWorkItemsShowLinkedWorkAndWhenTheyClose() {
    continueAfterFailure = false
    for dark in [false, true] {
      let app = launch(dark: dark)
      let suffix = dark ? "Dark · Large text" : "Light"
      app.showArea("work")
      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Work items")).firstMatch.tapWhenStill()
      let ready = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Show an estimated delivery date")).firstMatch
      XCTAssertTrue(ready.waitForExistence(timeout: 5))
      XCTAssertTrue((ready.value as? String ?? "").contains("Ready to close"), ready.value as? String ?? "")
      capture("Work items · \(suffix)")
      let ticket = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Localize the order confirmation email")).firstMatch
      for _ in 0 ..< 6 where !ticket.exists || !ticket.isHittable {
        app.swipeUp()
        ticket.settles()
      }
      ticket.tapWhenStill()
      XCTAssertTrue(app.staticTexts["Linked work"].waitForExistence(timeout: 5))
      XCTAssertTrue(app.staticTexts["2 of 4 done"].exists)
      capture("Work item · \(suffix)")
      // The panels sit below the fold, under the floating Start task bar at the largest text.
      for _ in 0 ..< (dark ? 6 : 2) {
        app.swipeUp()
      }
      XCTAssertTrue(app.staticTexts["When to close SHOP-219"].waitForExistence(timeout: 5))
      XCTAssertTrue(app.staticTexts["Waiting on sample/email-templates#18 and 1 task"].waitForExistence(timeout: 5))
      capture("When to close · \(suffix)")
      let link = app.buttons["Link a pull request or task"]
      for _ in 0 ..< 8 where !link.isHittable {
        app.swipeDown()
        link.settles()
      }
      link.tapWhenStill()
      XCTAssertTrue(app.staticTexts["Spanish and German refund templates"].waitForExistence(timeout: 5))
      capture("Link work · \(suffix)")
      app.terminate()
    }
  }

  /// New work item: describe it, the Mac drafts it, and a Jira ticket picks its site, project and work type before Create.
  @MainActor
  func testNewWorkItemDraftsWithTheMacAndPicksWhereATicketGoes() {
    continueAfterFailure = false
    let app = launch(dark: false)
    app.showArea("work")
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Work items")).firstMatch.tapWhenStill()
    app.buttons["New work item"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["New work item"].waitForExistence(timeout: 5))
    app.buttons["Jira ticket"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["New Jira ticket"].waitForExistence(timeout: 5))
    let prompt = app.textInput("Prompt")
    prompt.tapWhenStill()
    prompt.typeText("Spanish copy for the refund emails")
    capture("New work item · Light")
    app.buttons["Draft it"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["Spanish copy for refund emails"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["Asks you before it closes"].exists)
    capture("New Jira ticket draft · Light")
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Site")).firstMatch.tapWhenStill()
    app.buttons["sample.atlassian.net"].tapWhenStill()
    let project = app.textFields["Jira project"]
    project.tapWhenStill()
    project.typeText("shop")
    let type = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Work type")).firstMatch
    XCTAssertTrue(type.waitForExistence(timeout: 5))
    for _ in 0 ..< 10 where !type.isEnabled {
      type.settles()
    }
    type.tapWhenStill()
    app.buttons["Task"].tapWhenStill()
    XCTAssertTrue(app.buttons["Create SHOP ticket"].waitForExistence(timeout: 5))
    capture("New Jira ticket · Light")
    app.buttons["Create SHOP ticket"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
  }

  /// As on pull request rows, a hosted issue's row shows its repository owner's face and its author's.
  @MainActor
  func testAnIssueRowShowsTheRepositoryAndAuthorFaces() {
    let app = launch(dark: false)
    app.showArea("work")
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Work items")).firstMatch.tapWhenStill()
    let issue = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Show an estimated delivery date")).firstMatch
    XCTAssertTrue(issue.waitForExistence(timeout: 5))
    XCTAssertEqual(issue.identifier, "issueRow.faces2")
  }

  /// A local work item has no issue behind it; its description is the context written for it on the Mac.
  @MainActor
  func testALocalWorkItemShowsItsContextAsItsDescription() {
    let app = launch(dark: false)
    app.showArea("work")
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Work items")).firstMatch.tapWhenStill()
    let item = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Remove the legacy admin export")).firstMatch
    XCTAssertTrue(item.waitForExistence(timeout: 5))
    item.tapWhenStill()
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "unused since 2.6")).firstMatch.waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["No description."].waitForNonExistence(timeout: 5))
    // Made on the Mac, it has no author to name or show.
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Updated ")).firstMatch.waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Unknown")).firstMatch.waitForNonExistence(timeout: 5))
  }

  @MainActor
  private func launch(dark: Bool) -> XCUIApplication {
    let app = XCUIApplication.scaled()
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
