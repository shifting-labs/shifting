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
      let app = XCUIApplication.scaled()
      app.launchArguments = ["--ui-sample", "--ui-design-capture", "--ui-screen", "pr-142"]
      if dark {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
      }
      app.launch()
      let suffix = dark ? "Dark · Large text" : "Light"
      XCTAssertTrue(app.staticTexts["Description"].waitForExistence(timeout: 10))
      capture("PR · \(suffix)")

      // Files opens a file's diff in place.
      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Files")).firstMatch.tapWhenStill()
      let rates = app.buttons["src/tax/rates.ts, 12 additions, 7 deletions"]
      XCTAssertTrue(rates.waitForExistence(timeout: 5))
      rates.tapWhenStill()
      XCTAssertTrue(app.staticTexts["@@ -12,9 +12,14 @@"].waitForExistence(timeout: 5))
      capture("Diff · \(suffix)")
      rates.tapWhenStill()

      // The host review starts on Comment; Request changes needs words; Approve goes without; the findings in your review go with it.
      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Review")).firstMatch.tapWhenStill()
      let submit = app.buttons["Submit review · 1 comment"]
      XCTAssertTrue(submit.waitForExistence(timeout: 5))
      XCTAssertTrue(app.buttons["Comment"].isSelected)
      XCTAssertFalse(app.buttons["Approve"].isSelected)
      XCTAssertTrue(app.staticTexts["1 comment in this review"].waitForExistence(timeout: 5))
      app.buttons["Request changes"].tapWhenStill()
      XCTAssertTrue(waits(5) { !submit.isEnabled })
      capture("Review · \(suffix)")
      app.buttons["Approve"].tapWhenStill()
      XCTAssertTrue(waits(5) { submit.isEnabled })
      submit.tapWhenStill()
      XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))

      // Review stands beside the field; ··· offers AI review.
      app.buttons["More actions"].firstMatch.tapWhenStill()
      app.buttons["AI review"].tapWhenStill()
      XCTAssertTrue(app.staticTexts["Request a private review?"].waitForExistence(timeout: 5))
      XCTAssertTrue(app.buttons["Review all 3 commits"].waitForExistence(timeout: 5))
      let second = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Read tax rates through the cache")).firstMatch
      let third = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Invalidate a region")).firstMatch
      third.waitUntilStill()
      for _ in 0 ..< 4 where !third.isHittable {
        app.swipeUp()
        third.settles()
      }
      second.tapWhenStill()
      third.tapWhenStill()
      XCTAssertTrue(app.buttons["Review 2 commits"].waitForExistence(timeout: 3))
      capture("Review range · \(suffix)")
      app.buttons["Cancel"].firstMatch.tapWhenStill()

      app.buttons["More actions"].firstMatch.tapWhenStill()
      XCTAssertTrue(app.buttons["Copy link"].waitForExistence(timeout: 5))
      XCTAssertTrue(app.buttons["Share"].waitForExistence(timeout: 5) && app.buttons["Open in browser"].waitForExistence(timeout: 5))
      capture("More · \(suffix)")
      app.buttons["Merge"].tapWhenStill()
      XCTAssertTrue(app.staticTexts["Merge #142?"].waitForExistence(timeout: 5))
      XCTAssertTrue(app.staticTexts["main · rebase"].waitForExistence(timeout: 5) && app.buttons["Merge when ready"].waitForExistence(timeout: 5))
      capture("Merge · \(suffix)")
      app.terminate()
    }
  }

  /// A review comment's file opens its diff at the comment's line with the thread showing; a resolved thread folds to one line,
  /// and threads on code the diff no longer has sit above it.
  @MainActor
  func testReviewCommentsOpenInTheirFilesDiff() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    showWholeTimeline(app)
    let path = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "src/tax/rates.ts, line 16")).firstMatch
    XCTAssertTrue(path.waitForExistence(timeout: 10))
    path.waitUntilStill()
    for _ in 0 ..< 8 where !path.isHittable {
      app.swipeUp()
      path.settles()
    }
    path.tapWhenStill()
    XCTAssertTrue(app.staticTexts["No — admin reads straight from the service."].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["This filtered the active rates twice."].waitForExistence(timeout: 5))
    capture("Review thread in the diff")
    // Line 14's resolved thread folds to one line until tapped.
    let line = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "if (cached) return cached")).firstMatch
    XCTAssertTrue(line.waitForExistence(timeout: 3))
    line.tapWhenStill()
    let folded = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Resolved · 2 comments")).firstMatch
    XCTAssertTrue(folded.waitForExistence(timeout: 3))
    XCTAssertTrue(app.staticTexts["Done."].waitForNonExistence(timeout: 5))
    folded.tapWhenStill()
    XCTAssertTrue(app.staticTexts["Done."].waitForExistence(timeout: 3))
  }

  /// A review's verdict is a line with what was written on it, and each of its line comments is its own section after it; a
  /// resolved one folds to a line until tapped.
  @MainActor
  func testReviewsGroupTheirLineComments() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    showWholeTimeline(app)
    let body = app.staticTexts["A couple of small things before this lands."]
    XCTAssertTrue(body.waitForExistence(timeout: 10))
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "jules requested changes")).firstMatch.waitForExistence(timeout: 5))
    let folded = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Resolved · Conversation on src/tax/rates.ts, line 14")).firstMatch
    folded.waitUntilStill()
    // Under the comment bar it still counts as hittable, but the bar takes the tap.
    for _ in 0 ..< 6 where !folded.isHittable || folded.frame.maxY > app.windows.firstMatch.frame.maxY - 110 {
      app.swipeUp()
      folded.settles()
    }
    XCTAssertTrue(app.staticTexts["Done."].waitForNonExistence(timeout: 5))
    capture("Review with its comments")
    folded.tapWhenStill()
    XCTAssertTrue(app.staticTexts["Done."].waitForExistence(timeout: 3))
    XCTAssertTrue(app.buttons["Fold"].waitForExistence(timeout: 5) && app.buttons["Unresolve"].waitForExistence(timeout: 5))
  }

  /// More than 8 entries keep the first and the latest 6 behind "Load N more items"; a thread with more than 3 comments shows the
  /// first and the latest behind "N more replies", and folds them again.
  @MainActor
  func testLongConversationsFoldTheirMiddle() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let more = app.buttons["3 more replies"]
    XCTAssertTrue(more.waitForExistence(timeout: 10))
    for _ in 0 ..< 8 where !more.isHittable {
      app.swipeUp()
      more.settles()
    }
    let middle = app.staticTexts["Follow the timeout. 2 s is what the cart allows."]
    XCTAssertTrue(middle.waitForNonExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["Capped at 3 tries in 4e1c9a2."].waitForExistence(timeout: 5))
    more.tapWhenStill()
    XCTAssertTrue(middle.waitForExistence(timeout: 3))
    capture("Replies open")
    app.buttons["Fold replies"].tapWhenStill()
    XCTAssertTrue(middle.waitForNonExistence(timeout: 1))
    let review = app.staticTexts["A couple of small things before this lands."]
    XCTAssertTrue(review.waitForNonExistence(timeout: 5))
    showWholeTimeline(app)
    XCTAssertTrue(review.waitForExistence(timeout: 3))
  }

  /// A finding opens whole on a tap; its actions go to the Mac, so sample data sends nothing, and a posted one shows Posted.
  @MainActor
  func testFindingsActThroughTheMac() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let post = app.buttons["Post now"].firstMatch
    XCTAssertTrue(post.waitForExistence(timeout: 10))
    for _ in 0 ..< 6 where !post.isHittable || post.frame.maxY > app.windows.firstMatch.frame.maxY - 110 {
      app.swipeUp()
      post.settles()
    }
    XCTAssertTrue(app.buttons["In your review"].waitForExistence(timeout: 5) && app.staticTexts["Posted"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["No. The cart already retries the whole update, so a miss just reads the rates again."].waitForExistence(timeout: 5))
    capture("Findings")
    post.tapWhenStill()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
  }

  /// In a finding's Ask, dictated words go after typed ones and wait for its own button, and sliding away leaves what was typed.
  /// Sample data, which sends nothing.
  @MainActor
  func testDictatedWordsJoinTypedOnesInAFindingsAsk() {
    continueAfterFailure = false
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142", "--ui-voice", "ready", "-talkDelay", "<integer>3</integer>"]
    app.launch()
    let label = "Ask the agent about this finding, press and hold to talk"
    func field() -> XCUIElement {
      app.textInput(label)
    }
    XCTAssertTrue(app.buttons["Post now"].firstMatch.waitForExistence(timeout: 10))
    for _ in 0 ..< 8 where !field().exists || field().frame.maxY > app.windows.firstMatch.frame.maxY - 160 {
      app.swipeUp(velocity: .slow)
    }
    field().typeWhenFocused("Typed words")
    let ask = app.buttons["Ask"].firstMatch
    XCTAssertTrue(ask.waitForExistence(timeout: 5))
    // A hold talks only with the keyboard closed.
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "High, Cached rates never expire")).firstMatch.tapWhenStill()
    XCTAssertTrue(app.keyboards.firstMatch.waitForNonExistence(timeout: 5))
    for (slide, expected) in [(CGVector(dx: 0, dy: -260), "Typed words"), (CGVector(dx: 3, dy: 0), "Typed words What needs me")] {
      field().waitUntilStill()
      let finger = field().coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
      finger.holdToTalk(in: app, slide: slide)
      // Past any countdown.
      _ = XCTWaiter.wait(for: [XCTestExpectation(description: "A moment passes")], timeout: 6 * waitScale)
      XCTAssertTrue(field().waitForValue(expected, timeout: 5), field().value as? String ?? "")
      XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForNonExistence(timeout: 5), expected)
    }
    // A hold leaves the finding's field typed in again, and the page hides its bar while one is.
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "High, Cached rates never expire")).firstMatch.tapWhenStill()
    XCTAssertTrue(app.keyboards.firstMatch.waitForNonExistence(timeout: 5))
    // XCTest calls a button behind the page's bar hittable, but a tap there reaches the bar.
    let bar = app.buttons["Add a comment, or press and hold to talk"].firstMatch
    XCTAssertTrue(bar.waitForExistence(timeout: 3))
    bar.waitUntilStill()
    for _ in 0 ..< 4 where ask.frame.maxY > bar.frame.minY - 16 {
      app.swipeUp(velocity: .slow)
    }
    ask.waitUntilStill()
    XCTAssertLessThan(ask.frame.maxY, bar.frame.minY - 16)
    ask.tapWhenStill()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
  }

  /// The design draws the cards' headers and small buttons 30 to 36 points tall; each still takes a tap across 44 × 44.
  @MainActor
  func testCardControlsKeepA44PointTapArea() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let place = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "View in code:")).firstMatch
    XCTAssertTrue(place.waitForExistence(timeout: 10))
    showWholeTimeline(app)
    let header = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Conversation on")).firstMatch
    let controls = [place, app.buttons["Fold finding"], app.buttons["Dismiss finding"], header, app.buttons["Fold"], app.buttons["Resolve conversation"],
                    app.buttons["Reply, or press and hold to talk"], app.buttons["Fold comment"]]
    for control in controls.map(\.firstMatch) {
      XCTAssertTrue(control.waitForExistence(timeout: 5), control.description)
      // A frame comes back from pixel positions, so a 44-point side can read a hair under 44 where it starts between pixels.
      XCTAssertGreaterThanOrEqual(control.frame.width, 44 - 0.001, control.label)
      XCTAssertGreaterThanOrEqual(control.frame.height, 44 - 0.001, control.label)
    }
  }

  /// Taps the timeline's "Load N more items", which shows the entries it folds.
  @MainActor
  private func showWholeTimeline(_ app: XCUIApplication) {
    let gap = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@ AND label ENDSWITH %@", "Load", "more items")).firstMatch
    XCTAssertTrue(gap.waitForExistence(timeout: 10))
    gap.waitUntilStill()
    for _ in 0 ..< 8 where !gap.isHittable || gap.frame.maxY > app.windows.firstMatch.frame.maxY - 110 {
      app.swipeUp()
      gap.settles()
    }
    gap.tapWhenStill()
    XCTAssertTrue(gap.waitForNonExistence(timeout: 1))
  }

  /// (i) lists each reviewer's latest review, the assignees, labels, milestone and the issues it closes; the floating comment field
  /// opens the composer from anywhere on the page.
  @MainActor
  func testDetailsAndFloatingComment() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let details = app.buttons["Details"]
    XCTAssertTrue(details.waitForExistence(timeout: 10))
    details.tapWhenStill()
    XCTAssertTrue(app.staticTexts["Changes requested"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["Commented"].waitForExistence(timeout: 5) && app.staticTexts["Requested"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["Spring release"].waitForExistence(timeout: 5) && app.staticTexts["Cart recalculates tax on every update #131"].waitForExistence(timeout: 5))
    capture("Details")
    app.buttons["Done"].tapWhenStill()
    app.buttons["Add a comment, or press and hold to talk"].tapWhenStill()
    XCTAssertTrue(app.textInput("Add a comment").waitForExistence(timeout: 5))
  }

  /// Checks says why it can't merge and counts the checks; a check opens its steps and log, and Re-run sends nothing in sample mode.
  @MainActor
  func testChecksOpenTheirStepsAndLog() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let checks = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Checks")).firstMatch
    XCTAssertTrue(checks.waitForExistence(timeout: 10))
    checks.tapWhenStill()
    XCTAssertTrue(app.staticTexts["Can’t merge yet · Changes were requested"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["1 running · 11 passed"].waitForExistence(timeout: 5))
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "typecheck")).firstMatch.tapWhenStill()
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Tests: 42 passed")).firstMatch.waitForExistence(timeout: 5))
    XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "Run typecheck")).firstMatch.waitForExistence(timeout: 5))
    capture("Check")
    app.buttons["Re-run"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
  }

  /// Files marks each file added or modified; the diff steps to the previous and next file in place.
  @MainActor
  func testFilesMarkTheirChangeAndTheDiffStepsBetweenThem() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let files = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Files")).firstMatch
    XCTAssertTrue(files.waitForExistence(timeout: 10))
    files.tapWhenStill()
    let cache = app.buttons["src/tax/cache.ts, 84 additions, 0 deletions"]
    XCTAssertTrue(cache.waitForExistence(timeout: 5))
    XCTAssertTrue(cache.waitForValue("added", timeout: 5), cache.value as? String ?? "")
    let rates = app.buttons["src/tax/rates.ts, 12 additions, 7 deletions"]
    XCTAssertTrue(rates.waitForValue("modified", timeout: 5), rates.value as? String ?? "")
    // ··· opens the file's page, which steps to the files beside it.
    app.buttons["open:src/tax/rates.ts"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["src/tax/rates.ts"].waitForExistence(timeout: 5))
    app.buttons["Next file"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["src/admin/regions/save.ts"].waitForExistence(timeout: 5))
    app.buttons["Previous file"].tapWhenStill()
    app.buttons["Previous file"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["src/tax/cache.ts"].waitForExistence(timeout: 5))
    XCTAssertTrue(waits(5) { !app.buttons["Previous file"].isEnabled })
    capture("Diff steps")
  }

  /// A list row carries its labels and where its review stands: yours asked for, approved, or changes requested.
  @MainActor
  func testRowsShowLabelsAndReviewState() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "prs"]
    app.launch()
    let asked = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "number 142:")).firstMatch
    XCTAssertTrue(asked.waitForExistence(timeout: 10))
    XCTAssertTrue(waits(5) { (asked.value as? String ?? "").contains("Review requested, performance") }, asked.value as? String ?? "")
    capture("Rows")
    app.terminate()
    app.launchArguments = ["--ui-sample", "--ui-screen", "prs-yours"]
    app.launch()
    let approved = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "number 145:")).firstMatch
    XCTAssertTrue(approved.waitForExistence(timeout: 10))
    XCTAssertTrue(waits(5) { (approved.value as? String ?? "").hasPrefix("Approved") || (approved.value as? String ?? "").contains(", Approved") }, approved.value as? String ?? "")
  }

  /// Changes lists the commits; Update branch merges the base in by default or rebases, and sends nothing in sample mode.
  @MainActor
  func testCommitsAndUpdateBranch() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let commits = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Commits")).firstMatch
    XCTAssertTrue(commits.waitForExistence(timeout: 10))
    // The branches wrap instead of sliding, so at 375 points the row can sit under the comment bar, which still counts as hittable.
    let bar = app.buttons["Add a comment, or press and hold to talk"]
    for _ in 0 ..< 4 where commits.frame.maxY > bar.frame.minY - 8 {
      let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7))
      start.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)), withVelocity: .slow, thenHoldForDuration: 0.3)
    }
    commits.tapWhenStill()
    XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "Read tax rates through the cache")).firstMatch
      .waitForExistence(timeout: 5))
    capture("Commits")
    app.buttons["Done"].tapWhenStill()
    app.buttons["More actions"].firstMatch.tapWhenStill()
    app.buttons["Update branch"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["Update branch?"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["Merge main into it"].waitForExistence(timeout: 5))
    app.buttons["Rebase"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["Rebase onto main"].waitForExistence(timeout: 3))
    capture("Update branch")
    app.buttons["Update branch"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))
  }

  /// A filter on shows "≡ 1", whose menu clears every filter; a member's comment carries its badge.
  @MainActor
  func testFilterCountClearsAndCommentsBadgeMembers() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "prs"]
    app.launch()
    let open = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Open")).firstMatch
    XCTAssertTrue(open.waitForExistence(timeout: 10))
    XCTAssertTrue(app.buttons["1 filter"].waitForNonExistence(timeout: 5))
    open.tapWhenStill()
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Closed")).firstMatch.tapWhenStill()
    let count = app.buttons["1 filter"]
    XCTAssertTrue(count.waitForExistence(timeout: 5))
    count.tapWhenStill()
    app.buttons["Clear all filters"].tapWhenStill()
    // Cleared: the state chip reads Open again and the count is gone.
    XCTAssertTrue(app.buttons["Open"].waitForExistence(timeout: 3))
    XCTAssertTrue(count.waitForNonExistence(timeout: 5))
    app.terminate()

    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-145"]
    app.launch()
    XCTAssertTrue(app.staticTexts["Member"].waitForExistence(timeout: 10))
  }

  /// A pull request shows the Developer task that wrote it and its Reviewer; each opens its conversation in a sheet with a switch
  /// between them, the sheet opens the task page, and the task's pull request card goes back instead of opening it again. A pull
  /// request without linked tasks shows neither.
  @MainActor
  func testLinkedTasksOpenTheirConversation() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-147"]
    app.launch()
    let developer = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Developer")).firstMatch
    XCTAssertTrue(developer.waitForExistence(timeout: 10))
    let reviewer = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@ AND label CONTAINS %@", "Reviewer", "3")).firstMatch
    XCTAssertTrue(reviewer.waitForExistence(timeout: 5))
    capture("Linked tasks")
    developer.tapWhenStill()
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Retry failed webhook deliveries with exponential backoff and keep the existing"))
      .firstMatch.waitForExistence(timeout: 5))
    capture("Developer sheet")
    app.buttons["Reviewer"].firstMatch.tapWhenStill()
    XCTAssertTrue(app.staticTexts["Review sample/app #147"].waitForExistence(timeout: 5))
    app.buttons["Open task page"].tapWhenStill()
    let back = app.buttons["Back to #147"]
    XCTAssertTrue(back.waitForExistence(timeout: 5))
    // The task's pull request card returns to the page it came from.
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Pull request sample/app#147")).firstMatch.tapWhenStill()
    XCTAssertTrue(developer.waitForExistence(timeout: 5))
    XCTAssertTrue(back.waitForNonExistence(timeout: 5))
    app.terminate()

    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    XCTAssertTrue(app.staticTexts["Description"].waitForExistence(timeout: 10))
    XCTAssertTrue(developer.waitForNonExistence(timeout: 5))
  }

  /// Closing a pull request's agent sheet, choosing its other role, opening its task's page or leaving the app drops what its message
  /// box hears or counts down, and says so. Staying sends it once. Sample data sends nothing, and says so for each try.
  @MainActor
  func testLeavingTheAgentSheetDropsDictation() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for way in ["close", "role", "page", "app", "stay"] {
      for (voice, sign) in [("late", "Transcribing"), ("ready", "What needs me")] {
        let app = XCUIApplication.scaled()
        // Its lines stay until the next, as a slow look can outlast one.
        app.launchArguments = ["--ui-sample", "--ui-screen", "pr-147", "--ui-voice", voice, "-talkDelay", "<integer>7</integer>", "--ui-toasts-stay"]
          + XCUIApplication.heldTimers
        app.launch()
        let name = "\(way), \(sign)"
        let developer = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Developer")).firstMatch
        XCTAssertTrue(developer.waitForExistence(timeout: 10), name)
        developer.tapWhenStill()
        let field = app.otherElements["Developer conversation"].descendants(matching: .any)
          .matching(NSPredicate(format: "label == %@", "Message, or press and hold to talk")).firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 5), name)
        let finger = field.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        finger.holdToTalk(in: app)
        XCTAssertTrue(app.staticTexts[sign].waitForExistence(timeout: 5), name)
        switch way {
        case "close":
          let close = lastHittable(app.buttons.matching(identifier: "Close"))
          XCTAssertNotNil(close, name)
          close?.tapWhenStill()
        case "role": app.buttons["Reviewer"].firstMatch.tapWhenStill()
        case "page": app.buttons["Open task page"].tapWhenStill()
        case "app":
          XCUIDevice.shared.press(.home)
          XCTAssertTrue(app.wait(for: .runningBackground, timeout: 5 * waitScale) || app.state != .runningForeground, name)
          app.activate()
        default: break
        }
        let discarded = app.staticTexts["Recording discarded"].waitForExistence(timeout: 5)
        // What it heard would go now, its countdown over: at once where it stayed, else never.
        app.endTimers()
        let tried = app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: way == "stay" ? 10 : 2)
        results[name] = "\(discarded ? "discarded" : "-") · \(tried ? "tried" : "-")"
        app.terminate()
      }
    }
    var expected: [String: String] = [:]
    for sign in ["Transcribing", "What needs me"] {
      for way in ["close", "role", "page", "app"] {
        expected["\(way), \(sign)"] = "discarded · -"
      }
      expected["stay, \(sign)"] = "- · tried"
    }
    XCTAssertEqual(results, expected)
  }

  /// Words typed, or dictated and waiting to send, to one linked task never show in the other's field. They are still there back with
  /// their own task, on its page, and after leaving both without sending. Dictated words never replace typed ones.
  @MainActor
  func testALinkedTasksWordsStayWithThatTask() {
    continueAfterFailure = false
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-147", "--ui-voice", "ready", "-talkDelay", "<integer>0</integer>"]
    app.launch()
    let label = "Message, or press and hold to talk"
    func field(in container: XCUIElement) -> XCUIElement {
      container.descendants(matching: .any).matching(NSPredicate(format: "label == %@", label)).firstMatch
    }
    func sheet(_ role: String) -> XCUIElement {
      app.otherElements["\(role) conversation"]
    }
    let developer = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Developer")).firstMatch
    XCTAssertTrue(developer.waitForExistence(timeout: 10))
    developer.tapWhenStill()
    XCTAssertTrue(field(in: sheet("Developer")).waitForExistence(timeout: 5))
    field(in: sheet("Developer")).typeWhenFocused("Keep the header")
    app.buttons["Reviewer"].firstMatch.tapWhenStill()
    let reviewers = field(in: sheet("Reviewer"))
    XCTAssertTrue(reviewers.waitForExistence(timeout: 5))
    XCTAssertTrue(waits(5) { reviewers.value as? String != "Keep the header" })

    app.buttons["Developer"].firstMatch.tapWhenStill()
    let developers = field(in: sheet("Developer"))
    XCTAssertTrue(developers.waitForExistence(timeout: 5))
    XCTAssertTrue(developers.waitForValue("Keep the header", timeout: 5), developers.value as? String ?? "")
    // Holding it talks; the words wait, as Voice is set to review them first.
    developers.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).holdToTalk(in: app, slide: .zero)
    let heard = app.staticTexts["What needs me"]
    XCTAssertTrue(heard.waitForExistence(timeout: 10))
    app.buttons["Reviewer"].firstMatch.tapWhenStill()
    XCTAssertTrue(reviewers.waitForExistence(timeout: 5))
    XCTAssertTrue(heard.waitForNonExistence(timeout: 5))
    XCTAssertTrue(waits(5) { reviewers.value as? String != "Keep the header" })
    app.buttons["Developer"].firstMatch.tapWhenStill()
    XCTAssertTrue(heard.waitForExistence(timeout: 5))
    app.buttons["Edit"].firstMatch.tapWhenStill()
    XCTAssertTrue(developers.waitForExistence(timeout: 5))
    XCTAssertTrue(developers.waitForValue("Keep the header What needs me", timeout: 5), developers.value as? String ?? "")

    app.buttons["Open task page"].tapWhenStill()
    XCTAssertTrue(app.buttons["Back to #147"].waitForExistence(timeout: 5))
    // The sheet's field reads the same and stays found for a moment while the task page opens over it.
    _ = sheet("Developer").waitForNonExistence(timeout: 5)
    XCTAssertTrue(field(in: app).waitForValue("Keep the header What needs me", timeout: 5), field(in: app).value as? String ?? "")
    app.buttons["Back to #147"].firstMatch.tapWhenStill()
    XCTAssertTrue(developer.waitForExistence(timeout: 5))
    if !sheet("Developer").exists {
      developer.tapWhenStill()
    }
    XCTAssertTrue(developers.waitForExistence(timeout: 5))
    XCTAssertTrue(developers.waitForValue("Keep the header What needs me", timeout: 5), developers.value as? String ?? "")
  }

  /// The conversation and Files read every page, so the timeline's latest entry shows and the file list is whole.
  @MainActor
  func testLongPullRequestsLoadEveryPage() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let requested = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "requested a review")).firstMatch
    XCTAssertTrue(requested.waitForExistence(timeout: 10))
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Files")).firstMatch.tapWhenStill()
    XCTAssertTrue(app.buttons["test/tax/cache.test.ts, 61 additions, 0 deletions"].waitForExistence(timeout: 5))
    capture("Every file")
  }

  /// Files marks a file viewed on the tap, which folds it and counts it; sample data sends nothing.
  @MainActor
  func testFilesMarkViewed() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-files"]
    app.launch()
    let cache = app.buttons["src/tax/cache.ts, 84 additions, 0 deletions"]
    XCTAssertTrue(cache.waitForExistence(timeout: 10))
    cache.tapWhenStill()
    XCTAssertTrue(app.staticTexts["@@ -0,0 +1,9 @@"].waitForExistence(timeout: 5))
    app.buttons["Viewed"].firstMatch.tapWhenStill()
    XCTAssertTrue(app.staticTexts["1 of 4 viewed"].waitForExistence(timeout: 3))
    XCTAssertTrue(app.staticTexts["@@ -0,0 +1,9 @@"].waitForNonExistence(timeout: 5))
    capture("Viewed")
  }

  /// The bar's field opens the one-line composer; "@" and a name's start offer the conversation's people, and Reply names the
  /// thread it answers.
  @MainActor
  func testCommentWithAMentionOnSampleData() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pr-142"]
    app.launch()
    let add = app.buttons["Add a comment, or press and hold to talk"]
    XCTAssertTrue(add.waitForExistence(timeout: 10))
    add.tapWhenStill()
    let field = app.textInput("Add a comment")
    XCTAssertTrue(field.waitForExistence(timeout: 5))
    field.typeWhenFocused("Thanks @ri")
    // The suggestion itself, not the branch chip whose name starts with riley/.
    let riley = app.buttons.matching(NSPredicate(format: "label == %@", "riley")).firstMatch
    XCTAssertTrue(riley.waitForExistence(timeout: 5))
    riley.tapWhenStill()
    XCTAssertTrue(field.waitForValue("Thanks @riley ", timeout: 5), field.value as? String ?? "")
    capture("Composer")
    app.buttons["Post"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["Sample data · nothing was sent"].waitForExistence(timeout: 5))

    let reply = app.buttons["Reply, or press and hold to talk"].firstMatch
    reply.waitUntilStill()
    for _ in 0 ..< 8 where !reply.isHittable {
      app.swipeUp()
      reply.settles()
    }
    reply.tapWhenStill()
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Reply to jules · rates.ts:19")).firstMatch.waitForExistence(timeout: 5))
    capture("Reply")
  }

  @MainActor
  private func capture(_ name: String) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
