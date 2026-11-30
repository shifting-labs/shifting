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

/// Every state of the Task Conversation design, the step catalog and the Assistant chat, drawn by the app from the design's sample
/// text. With `SHIFTING_TASK_CAPTURE` set to a folder, each is saved there, with its texts' frames, for comparing with the design.
final class TaskDesignTests: XCTestCase {
  private let states = ["runPlan", "planOpen", "runNoPlan", "waitApproval", "waitQuestion", "donePR", "doneQuiet", "review", "failed", "stuck", "stopped",
                        "offline", "long", "stress", "chat", "steps", "changes"]

  @MainActor
  func testEveryStateInLightAndDark() {
    for state in states {
      for dark in [false, true] {
        let app = launch(["--ui-task", state], dark: dark)
        switch state {
        case "chat": XCTAssertTrue(app.staticTexts["Is the storage reader ready to ship?"].waitForExistence(timeout: 10), state)
        case "steps": XCTAssertTrue(app.staticTexts["Fold · opened"].waitForExistence(timeout: 10) || app.staticTexts["Run"].exists, state)
        case "changes": XCTAssertTrue(app.buttons["Next file"].waitForExistence(timeout: 10), state)
        default: XCTAssertTrue(app.buttons["More"].waitForExistence(timeout: 10), state)
        }
        capture(app, "\(state)-\(dark ? "dark" : "light")")
        app.terminate()
      }
    }
  }

  /// A page none of whose conversation has loaded says so, and one that couldn't load says why, with Refresh; with its Mac away
  /// it says that instead of a spinner. A page with its conversation shows none of these.
  @MainActor
  func testAPageWithNothingToShowSaysWhy() {
    let failed = NSPredicate(format: "label BEGINSWITH %@", "This view could not be refreshed")
    for dark in [false, true] {
      for (state, shown) in [("readLoading", "Loading"), ("readFailed", nil), ("readOffline", "Studio Mac"),
                             ("readGone", "This task is no longer on Studio Mac."), ("runPlan", "Parallelize manifest reads in plugin/storage. Keep the reader API unchanged."),
                             ("chatLoading", "Loading"), ("chatFailed", nil), ("chat", "Is the storage reader ready to ship?")]
      {
        let app = launch(["--ui-task", state], dark: dark)
        let notice = app.staticTexts.matching(failed).firstMatch
        XCTAssertTrue((shown.map { app.staticTexts[$0] } ?? notice).waitForExistence(timeout: 10), state)
        XCTAssertEqual(app.staticTexts["Loading"].exists, state.hasSuffix("Loading"), state)
        XCTAssertEqual(notice.exists, state.hasSuffix("Failed"), state)
        XCTAssertEqual(app.buttons["Refresh"].exists, state.hasSuffix("Failed"), state)
        if state.hasSuffix("Failed") {
          XCTAssertGreaterThanOrEqual(app.buttons["Refresh"].frame.height, 44)
        }
        for text in app.staticTexts.allElementsBoundByIndex where text.frame.width > 0 {
          XCTAssertLessThanOrEqual(text.frame.maxX, app.frame.width + 1, "\(state): \(text.label)")
        }
        capture(app, "\(state)-\(dark ? "dark" : "light")")
        app.terminate()
      }
    }
  }

  /// A step's row opens its details in place, which its Mac sends when asked; a fold opens to its rows.
  @MainActor
  func testAStepOpensItsDetailsAndAFoldItsRows() {
    let app = launch(["--ui-task", "donePR"], dark: false)
    let fold = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Completed · 4 steps")).firstMatch
    XCTAssertTrue(fold.waitForExistence(timeout: 10))
    fold.tap()
    let run = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Run, ./mvnw test -pl :catalog")).firstMatch
    XCTAssertTrue(run.waitForExistence(timeout: 5))
    run.tap()
    XCTAssertTrue(app.staticTexts["[INFO] BUILD SUCCESS"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["Exit 0 · 41 s"].exists)
    shot("donePR-step-open")
  }

  /// A subagent's row opens to the steps it took, a retry's to its attempt and next try, and a turn someone stopped says who and when.
  @MainActor
  func testASubagentListsItsStepsARetryItsAttemptAndAStopWhoStoppedIt() {
    let app = launch(["--ui-task", "runNoPlan"], dark: false)
    let subagent = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Subagent, Compare CI and local JVM flags")).firstMatch
    XCTAssertTrue(subagent.waitForExistence(timeout: 10))
    subagent.tap()
    XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", ".mvn/jvm.config")).firstMatch.waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Running · ")).firstMatch.exists)
    let retry = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Retrying, 2/5")).firstMatch
    retry.tap()
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Attempt 2 of 5 · next in")).firstMatch.waitForExistence(timeout: 5))
    shot("runNoPlan-sub-retry-open")
    app.terminate()
    let stopped = launch(["--ui-task", "stopped"], dark: false)
    XCTAssertTrue(stopped.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Stopped by you · ")).firstMatch.waitForExistence(timeout: 10))
  }

  /// A queued message waits after the turn with Send now and Undo; a turn's file diff pages through the turn's files.
  @MainActor
  func testAQueuedMessageWaitsAfterTheTurnAndChangesPageThroughFiles() {
    let app = launch(["--ui-task", "runPlan"], dark: false)
    XCTAssertTrue(app.staticTexts["Queued · after this turn"].waitForExistence(timeout: 10))
    XCTAssertTrue(app.buttons["Send now"].exists)
    app.terminate()
    let changes = launch(["--ui-task", "changes"], dark: false)
    XCTAssertTrue(changes.staticTexts["ManifestReader.java"].waitForExistence(timeout: 10))
    changes.buttons["Next file"].tap()
    XCTAssertTrue(changes.staticTexts["CatalogCache.java"].waitForExistence(timeout: 5))
  }

  /// A long conversation opens at its latest turn; Earlier turns at the top pages in the ones before.
  @MainActor
  func testEarlierTurnsPageIn() {
    let app = launch(["--ui-task", "long"], dark: false)
    let earlier = app.buttons["Earlier turns"]
    XCTAssertTrue(app.buttons["More"].waitForExistence(timeout: 10))
    for _ in 0 ..< 8 where !earlier.isHittable {
      app.swipeDown()
    }
    let first = app.staticTexts["Parallelize manifest reads in plugin/storage. Keep the reader API unchanged."]
    XCTAssertFalse(first.exists)
    earlier.tap()
    XCTAssertTrue(first.waitForExistence(timeout: 5))
  }

  /// Long commands and paths wrap in their details, a huge output shows its tail under its count, and only code scrolls sideways.
  @MainActor
  func testLongTextWrapsAndHugeOutputShowsItsTail() {
    let app = launch(["--ui-task", "stress"], dark: false)
    let cut = app.staticTexts["··· 4,812 earlier lines"]
    XCTAssertTrue(app.buttons["More"].waitForExistence(timeout: 10))
    for _ in 0 ..< 10 where !cut.isHittable {
      app.swipeDown()
    }
    XCTAssertTrue(cut.exists)
    XCTAssertTrue(app.staticTexts["··· 48,203 earlier lines"].exists || app.staticTexts["210 more lines"].exists)
    for text in app.staticTexts.allElementsBoundByIndex where text.frame.width > 0 && text.label.hasPrefix("$ ./gradlew") {
      XCTAssertLessThanOrEqual(text.frame.maxX, app.frame.width + 1)
    }
    shot("stress-rows")
  }

  /// The plan opens from the dock, and the header's pull request opens its page.
  @MainActor
  func testTheDockOpensThePlan() {
    let app = launch(["--ui-task", "runPlan"], dark: false)
    let dock = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Step 4 of 5")).firstMatch
    XCTAssertTrue(dock.waitForExistence(timeout: 10))
    dock.tap()
    XCTAssertTrue(app.buttons.matching(NSPredicate(format: "value CONTAINS %@", "Report the timings, Pending")).firstMatch.waitForExistence(timeout: 5))
  }

  private func launch(_ arguments: [String], dark: Bool) -> XCUIApplication {
    let app = XCUIApplication()
    app.launchArguments = arguments + ["--ui-design-capture", "-AppleICUForce24HourTime", "YES"] + (dark ? ["-AppleInterfaceStyle", "Dark", "--ui-dark"] : [])
    app.launch()
    return app
  }

  private func shot(_ name: String) {
    guard let folder = ProcessInfo.processInfo.environment["SHIFTING_TASK_CAPTURE"] else { return }
    try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: folder).appendingPathComponent("\(name).png"))
  }

  /// The screen as it opens, scrolled to the latest, with each text's and button's frame.
  @MainActor
  private func capture(_ app: XCUIApplication, _ name: String) {
    guard let folder = ProcessInfo.processInfo.environment["SHIFTING_TASK_CAPTURE"] else { return }
    _ = XCTWaiter.wait(for: [XCTestExpectation(description: "Reads and the scroll settle")], timeout: 1.5)
    let frame = { (element: XCUIElement) -> [String: Any] in
      ["text": element.label, "x": element.frame.minX, "y": element.frame.minY, "w": element.frame.width, "h": element.frame.height]
    }
    let json: [String: Any] = ["screen": [app.frame.width, app.frame.height], "texts": app.staticTexts.allElementsBoundByIndex.map(frame),
                               "buttons": app.buttons.allElementsBoundByIndex.map(frame)]
    if let data = try? JSONSerialization.data(withJSONObject: json) {
      try? data.write(to: URL(fileURLWithPath: folder).appendingPathComponent("\(name).json"))
    }
    shot(name)
  }
}
