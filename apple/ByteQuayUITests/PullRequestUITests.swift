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

final class PullRequestUITests: XCTestCase {
  @MainActor
  func testDetailTabsDiffConfirmsAndReviewRangeOnSampleData() {
    continueAfterFailure = false
    for dark in [false, true] {
      let app = XCUIApplication()
      app.launchArguments = ["--ui-sample", "--ui-design-capture", "--ui-screen", "pr-142"]
      if dark {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
      }
      app.launch()
      let suffix = dark ? "Dark · Large text" : "Light"
      XCTAssertTrue(app.staticTexts["Changes"].waitForExistence(timeout: 10))
      capture("PR · \(suffix)")

      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Files")).firstMatch.tap()
      let rates = app.buttons["src/tax/rates.ts, 12 additions, 7 deletions"]
      XCTAssertTrue(rates.waitForExistence(timeout: 5))
      rates.tap()
      XCTAssertTrue(app.staticTexts["@@ -12,9 +12,14 @@"].waitForExistence(timeout: 5))
      capture("Diff · \(suffix)")
      app.buttons["Back"].firstMatch.tap()

      // The host review: Comment and Request changes need words; Approve goes without.
      app.buttons["Review"].tap()
      let submit = app.buttons["Submit"]
      XCTAssertTrue(submit.waitForExistence(timeout: 5))
      XCTAssertTrue(app.staticTexts["Version 4e1c9a2 · 3 commits"].exists)
      app.buttons["Request changes"].tap()
      XCTAssertFalse(submit.isEnabled)
      capture("Review · \(suffix)")
      app.buttons["Approve"].tap()
      XCTAssertTrue(submit.isEnabled)
      submit.tap()
      XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))

      app.buttons["AI review"].tap()
      XCTAssertTrue(app.staticTexts["Request a private review?"].waitForExistence(timeout: 5))
      XCTAssertTrue(app.buttons["Review all 3 commits"].exists)
      let second = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Read tax rates through the cache")).firstMatch
      let third = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Invalidate a region")).firstMatch
      for _ in 0 ..< 4 where !third.isHittable {
        app.swipeUp()
      }
      second.tap()
      third.tap()
      XCTAssertTrue(app.buttons["Review 2 commits"].waitForExistence(timeout: 3))
      capture("Review range · \(suffix)")
      app.buttons["Cancel"].firstMatch.tap()

      app.buttons["More actions"].firstMatch.tap()
      XCTAssertTrue(app.buttons["Copy link"].waitForExistence(timeout: 5))
      XCTAssertTrue(app.buttons["Share"].exists && app.buttons["Open in browser"].exists)
      capture("More · \(suffix)")
      app.buttons["Merge"].tap()
      XCTAssertTrue(app.staticTexts["Merge #142?"].waitForExistence(timeout: 5))
      XCTAssertTrue(app.staticTexts["main · rebase"].exists && app.buttons["Merge when ready"].exists)
      capture("Merge · \(suffix)")
      app.terminate()
    }
  }

  /// A review comment's file opens its diff at the comment's line with the thread showing; a resolved thread folds to one line,
  /// and threads on code the diff no longer has sit above it.
  @MainActor
  func testReviewCommentsOpenInTheirFilesDiff() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let path = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "src/tax/rates.ts:16")).firstMatch
    XCTAssertTrue(path.waitForExistence(timeout: 10))
    for _ in 0 ..< 8 where !path.isHittable {
      app.swipeUp()
    }
    path.tap()
    XCTAssertTrue(app.staticTexts["No — admin reads straight from the service."].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["This filtered the active rates twice."].exists)
    capture("Review thread in the diff")
    // Line 14's resolved thread folds to one line until tapped.
    let line = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "if (cached) return cached")).firstMatch
    XCTAssertTrue(line.waitForExistence(timeout: 3))
    line.tap()
    let folded = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Resolved · 2 comments")).firstMatch
    XCTAssertTrue(folded.waitForExistence(timeout: 3))
    XCTAssertFalse(app.staticTexts["Done."].exists)
    folded.tap()
    XCTAssertTrue(app.staticTexts["Done."].waitForExistence(timeout: 3))
  }

  /// A review heads its line comments with what was written on it; a resolved one folds to a line until tapped.
  @MainActor
  func testReviewsGroupTheirLineComments() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let body = app.staticTexts["A couple of small things before this lands."]
    XCTAssertTrue(body.waitForExistence(timeout: 10))
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "requested changes · 1 comment")).firstMatch.exists)
    let folded = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Resolved · src/tax/rates.ts:14")).firstMatch
    for _ in 0 ..< 6 where !folded.isHittable {
      app.swipeUp()
    }
    XCTAssertFalse(app.staticTexts["Done."].exists)
    capture("Review with its comments")
    folded.tap()
    XCTAssertTrue(app.staticTexts["Done."].waitForExistence(timeout: 3))
  }

  /// (i) lists each reviewer's latest review, the assignees, labels, milestone and the issues it closes; the floating Comment opens
  /// the Comment sheet from anywhere on the page.
  @MainActor
  func testDetailsAndFloatingComment() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let details = app.buttons["Details"]
    XCTAssertTrue(details.waitForExistence(timeout: 10))
    details.tap()
    XCTAssertTrue(app.staticTexts["Changes requested"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["Commented"].exists && app.staticTexts["Requested"].exists)
    XCTAssertTrue(app.staticTexts["Spring release"].exists && app.staticTexts["Cart recalculates tax on every update #131"].exists)
    capture("Details")
    app.buttons["Done"].tap()
    app.buttons["New comment"].tap()
    XCTAssertTrue(app.textViews["Comment"].waitForExistence(timeout: 5) || app.textFields["Comment"].exists)
  }

  /// Checks says why it can't merge and counts the checks; a check opens its steps and log, and Re-run sends nothing in sample mode.
  @MainActor
  func testChecksOpenTheirStepsAndLog() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let checks = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Checks")).firstMatch
    XCTAssertTrue(checks.waitForExistence(timeout: 10))
    checks.tap()
    XCTAssertTrue(app.staticTexts["Can’t merge yet · Changes were requested"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["1 running · 11 passed"].exists)
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "typecheck")).firstMatch.tap()
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Tests: 42 passed")).firstMatch.waitForExistence(timeout: 5))
    XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "Run typecheck")).firstMatch.exists)
    capture("Check")
    app.buttons["Re-run"].tap()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
  }

  /// Files marks each file added or modified; the diff steps to the previous and next file in place.
  @MainActor
  func testFilesMarkTheirChangeAndTheDiffStepsBetweenThem() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let files = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Files")).firstMatch
    XCTAssertTrue(files.waitForExistence(timeout: 10))
    files.tap()
    let cache = app.buttons["src/tax/cache.ts, 84 additions, 0 deletions"]
    XCTAssertTrue(cache.waitForExistence(timeout: 5))
    XCTAssertEqual(cache.value as? String, "added")
    XCTAssertEqual(app.buttons["src/tax/rates.ts, 12 additions, 7 deletions"].value as? String, "modified")
    app.buttons["src/tax/rates.ts, 12 additions, 7 deletions"].tap()
    XCTAssertTrue(app.staticTexts["src/tax/rates.ts"].waitForExistence(timeout: 5))
    app.buttons["Next file"].tap()
    XCTAssertTrue(app.staticTexts["src/admin/regions/save.ts"].waitForExistence(timeout: 5))
    app.buttons["Previous file"].tap()
    app.buttons["Previous file"].tap()
    XCTAssertTrue(app.staticTexts["src/tax/cache.ts"].waitForExistence(timeout: 5))
    XCTAssertFalse(app.buttons["Previous file"].isEnabled)
    capture("Diff steps")
  }

  /// A list row carries its labels and where its review stands: yours asked for, approved, or changes requested.
  @MainActor
  func testRowsShowLabelsAndReviewState() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "prs"]
    app.launch()
    let asked = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "number 142:")).firstMatch
    XCTAssertTrue(asked.waitForExistence(timeout: 10))
    XCTAssertTrue((asked.value as? String ?? "").contains("Review requested, performance"))
    capture("Rows")
    app.terminate()
    app.launchArguments = ["--ui-sample", "--ui-screen", "prs-yours"]
    app.launch()
    let approved = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "number 145:")).firstMatch
    XCTAssertTrue(approved.waitForExistence(timeout: 10))
    XCTAssertTrue((approved.value as? String ?? "").hasPrefix("Approved") || (approved.value as? String ?? "").contains(", Approved"))
  }

  /// Changes lists the commits; Update branch merges the base in by default or rebases, and sends nothing in sample mode.
  @MainActor
  func testCommitsAndUpdateBranch() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let commits = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Commits")).firstMatch
    XCTAssertTrue(commits.waitForExistence(timeout: 10))
    commits.tap()
    XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "Read tax rates through the cache")).firstMatch
      .waitForExistence(timeout: 5))
    capture("Commits")
    app.buttons["Done"].tap()
    app.buttons["More actions"].firstMatch.tap()
    app.buttons["Update branch"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["Update branch?"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["Merge main into it"].exists)
    app.buttons["Rebase"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["Rebase onto main"].waitForExistence(timeout: 3))
    capture("Update branch")
    app.buttons["Update branch"].tap()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
  }

  /// A filter on shows "≡ 1", whose menu clears every filter; a member's comment carries its badge.
  @MainActor
  func testFilterCountClearsAndCommentsBadgeMembers() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "prs"]
    app.launch()
    let open = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Open")).firstMatch
    XCTAssertTrue(open.waitForExistence(timeout: 10))
    XCTAssertFalse(app.buttons["1 filter"].exists)
    open.tap()
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Closed")).firstMatch.tapWhenStill()
    let count = app.buttons["1 filter"]
    XCTAssertTrue(count.waitForExistence(timeout: 5))
    count.tap()
    app.buttons["Clear all filters"].tapWhenStill()
    // Cleared: the state chip reads Open again and the count is gone.
    XCTAssertTrue(app.buttons["Open"].waitForExistence(timeout: 3))
    XCTAssertFalse(count.exists)
    app.terminate()

    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-145"]
    app.launch()
    XCTAssertTrue(app.staticTexts["Member"].waitForExistence(timeout: 10))
  }

  /// A big review starts folded to its line; a tap on the line shows what it said and its line comments.
  @MainActor
  func testBigReviewsFoldToTheirLine() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-88"]
    app.launch()
    let review = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "3 comments")).firstMatch
    XCTAssertTrue(review.waitForExistence(timeout: 10))
    for _ in 0 ..< 6 where !review.isHittable {
      app.swipeUp()
    }
    let note = app.staticTexts["Log the idempotency key here."]
    XCTAssertFalse(note.exists)
    review.tap()
    XCTAssertTrue(note.waitForExistence(timeout: 3))
    capture("Big review open")
    review.tap()
    XCTAssertFalse(note.waitForExistence(timeout: 1))
  }

  /// A pull request shows the Developer task that wrote it and its Reviewer; each opens its conversation in a sheet with a switch
  /// between them, the sheet opens the task page, and the task's pull request card goes back instead of opening it again. A pull
  /// request without linked tasks shows neither.
  @MainActor
  func testLinkedTasksOpenTheirConversation() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-147"]
    app.launch()
    let developer = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Developer")).firstMatch
    XCTAssertTrue(developer.waitForExistence(timeout: 10))
    let reviewer = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@ AND label CONTAINS %@", "Reviewer", "3")).firstMatch
    XCTAssertTrue(reviewer.exists)
    capture("Linked tasks")
    developer.tap()
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Retry failed webhook deliveries with exponential backoff and keep the existing"))
      .firstMatch.waitForExistence(timeout: 5))
    capture("Developer sheet")
    app.buttons["Reviewer"].firstMatch.tap()
    XCTAssertTrue(app.staticTexts["Review sample/app #147"].waitForExistence(timeout: 5))
    app.buttons["Open task page"].tap()
    let back = app.buttons["Back to #147"]
    XCTAssertTrue(back.waitForExistence(timeout: 5))
    // The task's pull request card returns to the page it came from.
    app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "pull request sample/app number 147")).firstMatch.tap()
    XCTAssertTrue(developer.waitForExistence(timeout: 5))
    XCTAssertFalse(back.exists)
    app.terminate()

    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    XCTAssertTrue(app.staticTexts["Changes"].waitForExistence(timeout: 10))
    XCTAssertFalse(developer.exists)
  }

  /// A long conversation waits behind Load more; Files reads every page, so its count and list are whole.
  @MainActor
  func testLongPullRequestsLoadEveryPage() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let more = app.buttons["Load more"]
    // Clear of the floating action bar's glass (6 points around its buttons), which takes a tap on its edge.
    let bar = app.buttons["AI review"]
    for _ in 0 ..< 8 where !more.isHittable || more.frame.maxY > bar.frame.minY - 6 {
      app.swipeUp()
    }
    XCTAssertTrue(more.isHittable)
    let requested = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "requested a review")).firstMatch
    XCTAssertFalse(requested.exists)
    more.tap()
    XCTAssertTrue(requested.waitForExistence(timeout: 3))
    XCTAssertFalse(more.exists)

    for _ in 0 ..< 8 {
      app.swipeDown()
    }
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Files")).firstMatch.tap()
    XCTAssertTrue(app.buttons["test/tax/cache.test.ts, 61 additions, 0 deletions"].waitForExistence(timeout: 5))
    capture("Every file")
  }

  /// The end of the timeline opens the Comment sheet; "@" and a name's start offer the conversation's people.
  @MainActor
  func testCommentWithAMentionOnSampleData() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let add = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Add a comment")).firstMatch
    XCTAssertTrue(add.waitForExistence(timeout: 10))
    for _ in 0 ..< 8 where !add.isHittable {
      app.swipeUp()
    }
    add.tap()
    let field = app.textViews["Comment"].exists ? app.textViews["Comment"] : app.textFields["Comment"]
    XCTAssertTrue(field.waitForExistence(timeout: 5))
    field.typeText("Thanks @ri")
    let riley = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "riley")).firstMatch
    XCTAssertTrue(riley.waitForExistence(timeout: 5))
    riley.tap()
    XCTAssertEqual(field.value as? String, "Thanks @riley ")
    // Bold opens and closes around the next words; Preview shows them rendered.
    app.buttons["Bold"].tap()
    field.typeText("for this")
    app.buttons["Bold"].tap()
    XCTAssertEqual(field.value as? String, "Thanks @riley **for this**")
    capture("Comment sheet")
    app.buttons["Preview"].tap()
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "for this")).firstMatch.waitForExistence(timeout: 3))
    XCTAssertFalse(field.exists)
    capture("Comment preview")
    app.buttons["Comment"].tap()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
  }

  @MainActor
  private func capture(_ name: String) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
