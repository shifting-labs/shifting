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
                        "offline", "long", "stress", "chat", "steps", "changes", "runTen", "answerSending", "answerICloud", "answerReceived",
                        "answerWorking", "answerApproval"]

  @MainActor
  func testEveryStateInLightAndDark() {
    for state in states {
      for dark in [false, true] {
        let app = launch(["--ui-task", state], dark: dark)
        switch state {
        case "chat": XCTAssertTrue(app.staticTexts["Is the storage reader ready to ship?"].waitForExistence(timeout: 10), state)
        case "steps": XCTAssertTrue(app.staticTexts["Summary"].waitForExistence(timeout: 10) || app.staticTexts["Run"].waitForExistence(timeout: 5), state)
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
        XCTAssertTrue(waits(5) { app.staticTexts["Loading"].exists == state.hasSuffix("Loading") }, state)
        XCTAssertTrue(waits(5) { notice.exists == state.hasSuffix("Failed") }, state)
        XCTAssertTrue(waits(5) { app.buttons["Refresh"].exists == state.hasSuffix("Failed") }, state)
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

  /// A running or failed turn shows its ten newest steps as text, here all eight: none is a button, and a tap opens nothing.
  @MainActor
  func testStepsAreTextThatOpensNothing() {
    for (state, newest) in [("runSteps", "Run, ./mvnw test -pl :catalog, 0:"), ("failedSteps", "Run, ./mvnw -pl :catalog verify, Failed")] {
      for dark in [false, true] {
        let app = launch(["--ui-task", state], dark: dark)
        let last = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", newest)).firstMatch
        XCTAssertTrue(last.waitForExistence(timeout: 10), state)
        let steps = app.staticTexts.matching(NSPredicate(format: "label MATCHES %@", "(Read|Search|Create|Edit|Run), .*"))
        XCTAssertEqual(steps.allElementsBoundByIndex.map { $0.label.components(separatedBy: ",")[0] }, ["Read", "Read", "Search", "Create", "Edit", "Edit", "Run", "Run"], state)
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label MATCHES %@", "(Read|Search|Create|Edit|Run), .*")).firstMatch.waitForNonExistence(timeout: 5), state)
        let first = steps.firstMatch
        let (top, bottom) = (first.frame, last.frame)
        first.tapWhenStill()
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "Anything that opens has opened")], timeout: 1 * waitScale)
        XCTAssertEqual(first.frame, top, state)
        XCTAssertEqual(last.frame, bottom, state)
        capture(app, "\(state)-\(dark ? "dark" : "light")")
        app.terminate()
      }
    }
  }

  /// A finished or stopped turn is its summary and its time as text, with nothing to open; a stopped one also says who stopped it.
  @MainActor
  func testAFinishedTurnIsItsSummary() {
    let done = launch(["--ui-task", "donePR"], dark: false)
    XCTAssertTrue(done.staticTexts["Completed · 4 steps · 2 files changed"].waitForExistence(timeout: 10))
    XCTAssertTrue(done.staticTexts["2 min 05 s · 4 steps"].waitForExistence(timeout: 5))
    for text in ["Completed · 4 steps · 2 files changed", "2 min 05 s · 4 steps"] {
      XCTAssertTrue(done.buttons[text].waitForNonExistence(timeout: 5), text)
    }
    XCTAssertTrue(done.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Run, ")).firstMatch.waitForNonExistence(timeout: 5))
    done.terminate()
    let stopped = launch(["--ui-task", "stopped"], dark: false)
    XCTAssertTrue(stopped.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Stopped by you · ")).firstMatch.waitForExistence(timeout: 10))
    XCTAssertTrue(stopped.staticTexts["Stopped · 3 steps · 2 files changed"].waitForExistence(timeout: 5))
  }

  /// A chat says one thing about the newest message or its reply. A failed message shows its whole reason, with Retry only where
  /// it can't run twice.
  @MainActor
  func testAChatSaysWhereItsNewestMessageIs() {
    let lines = ["Sending…", "Through iCloud · usually 5–15 s", "iCloud is slow right now · Studio Mac will get it", "Assistant is replying…",
                 "Not sent · Enable Assistant on the Mac before sending a message", "Not confirmed · Studio Mac didn’t respond"]
    for (state, line, retry) in [("chatSending", 0, false), ("chatICloud", 1, false), ("chatSlow", 2, false), ("chatReplying", 3, false),
                                 ("chatNotSent", 4, true), ("chatUnknown", 5, false)]
    {
      for dark in [false, true] {
        let app = launch(["--ui-task", state], dark: dark)
        XCTAssertTrue(app.staticTexts[lines[line]].waitForExistence(timeout: 10), state)
        XCTAssertTrue(waits(5) { lines.filter { app.staticTexts[$0].exists } == [lines[line]] }, "\(state): \(lines.filter { app.staticTexts[$0].exists })")
        XCTAssertTrue(waits(5) { app.staticTexts.matching(identifier: "Does it also fix #61 for partitioned tables?").count == 1 }, state)
        XCTAssertTrue(waits(5) { app.buttons["Retry"].exists == retry }, state)
        XCTAssertTrue(waits(5) { app.buttons["Dismiss"].exists == (line >= 4) }, state)
        for button in [app.buttons["Retry"], app.buttons["Dismiss"]] where button.exists {
          XCTAssertGreaterThanOrEqual(min(button.frame.width, button.frame.height), 44, state)
        }
        // The row and the words inside it, drawn once.
        let frames = app.staticTexts.matching(identifier: lines[line]).allElementsBoundByIndex.map(\.frame)
        let row = frames.reduce(CGRect.null) { $0.union($1) }
        XCTAssertTrue(frames.contains { $0.insetBy(dx: -1, dy: -1).contains(row) }, "\(state): \(frames)")
        XCTAssertTrue(row.minX >= 0 && row.maxX <= app.frame.width, "\(state): \(row)")
        capture(app, "\(state)-\(dark ? "dark" : "light")")
        app.terminate()
      }
    }
    // An answered chat says nothing.
    let app = launch(["--ui-task", "chat"], dark: false)
    XCTAssertTrue(app.staticTexts["Is the storage reader ready to ship?"].waitForExistence(timeout: 10))
    XCTAssertTrue(waits(5) { !lines.contains { app.staticTexts[$0].exists } })
  }

  /// A task message that failed has Retry only when it never ran; one that may have run says so in full, clear of the page's edges.
  @MainActor
  func testATaskMessageThatMayHaveRunHasNoRetry() {
    for (state, text, retry) in [("runNoPlan", "Not sent · Studio Mac didn’t respond", true), ("runUnknown", "Not confirmed · Studio Mac didn’t respond", false),
                                 ("runUncertain", "Steering delivery needs checking; it will not be repeated", false)]
    {
      for dark in [false, true] {
        let app = launch(["--ui-task", state], dark: dark)
        XCTAssertTrue(app.staticTexts[text].waitForExistence(timeout: 10), state)
        XCTAssertTrue(waits(5) { app.buttons["Retry"].exists == retry }, state)
        XCTAssertTrue(app.buttons["Dismiss"].waitForExistence(timeout: 5), state)
        for button in [app.buttons["Retry"], app.buttons["Dismiss"]] where button.exists {
          XCTAssertGreaterThanOrEqual(min(button.frame.width, button.frame.height), 44, state)
          XCTAssertTrue(button.frame.minX >= 0 && button.frame.maxX <= app.frame.width, "\(state): \(button.frame)")
        }
        capture(app, "\(state)-\(dark ? "dark" : "light")")
        app.terminate()
      }
    }
  }

  /// A queued message waits after the turn with Send now and Undo; a turn's file diff pages through the turn's files.
  @MainActor
  func testAQueuedMessageWaitsAfterTheTurnAndChangesPageThroughFiles() {
    let app = launch(["--ui-task", "runPlan"], dark: false)
    XCTAssertTrue(app.staticTexts["Queued · after this turn"].waitForExistence(timeout: 10))
    XCTAssertTrue(app.buttons["Send now"].waitForExistence(timeout: 5))
    app.terminate()
    let changes = launch(["--ui-task", "changes"], dark: false)
    XCTAssertTrue(changes.staticTexts["ManifestReader.java"].waitForExistence(timeout: 10))
    changes.buttons["Next file"].tapWhenStill()
    XCTAssertTrue(changes.staticTexts["CatalogCache.java"].waitForExistence(timeout: 5))
  }

  /// A long conversation opens at its latest turn; Earlier turns at the top pages in the ones before.
  @MainActor
  func testEarlierTurnsPageIn() {
    let app = launch(["--ui-task", "long"], dark: false)
    let earlier = app.buttons["Earlier turns"]
    XCTAssertTrue(app.buttons["More"].waitForExistence(timeout: 10))
    // Short of the page's top the button can sit under the header, which takes a tap there though the button counts as hittable:
    // the page is swiped until it no longer moves.
    var last = CGRect.null
    for _ in 0 ..< 8 {
      let now = earlier.exists ? earlier.frame : .null
      if !now.isNull, now == last {
        break
      }
      last = now
      app.swipeDown()
    }
    let first = app.staticTexts["Parallelize manifest reads in plugin/storage. Keep the reader API unchanged."]
    XCTAssertTrue(first.waitForNonExistence(timeout: 5))
    earlier.tapWhenStill()
    XCTAssertTrue(first.waitForExistence(timeout: 5))
  }

  /// A long command or path keeps its step to one line inside the page.
  @MainActor
  func testALongStepKeepsToOneLine() {
    let app = launch(["--ui-task", "stress"], dark: false)
    let command = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Run, ./gradlew :plugin:storage:integrationTest")).firstMatch
    XCTAssertTrue(app.buttons["More"].waitForExistence(timeout: 10))
    for _ in 0 ..< 10 where !command.isHittable {
      app.swipeDown()
      command.settles()
    }
    XCTAssertLessThanOrEqual(command.frame.height, 44)
    XCTAssertGreaterThanOrEqual(command.frame.minX, 0)
    XCTAssertLessThanOrEqual(command.frame.maxX, app.frame.width)
    shot("stress-rows")
  }

  /// The plan opens from the dock, and the header's pull request opens its page.
  @MainActor
  func testTheDockOpensThePlan() {
    let app = launch(["--ui-task", "runPlan"], dark: false)
    let dock = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Step 4 of 5")).firstMatch
    XCTAssertTrue(dock.waitForExistence(timeout: 10))
    dock.tapWhenStill()
    XCTAssertTrue(app.buttons.matching(NSPredicate(format: "value CONTAINS %@", "Report the timings, Pending")).firstMatch.waitForExistence(timeout: 5))
  }

  /// The step a running turn is on shows once, as its newest row; the dock over the composer leaves it out while that row shows.
  @MainActor
  func testTheRunningStepShowsOnce() {
    for (state, live) in [("runNoPlan", "Compare CI and local JVM flags"), ("runPlan", "./mvnw test -pl :catalog")] {
      let app = launch(["--ui-task", state], dark: false)
      let shown = app.staticTexts.matching(NSPredicate(format: "label == %@", live))
      XCTAssertTrue(shown.firstMatch.waitForExistence(timeout: 10), state)
      XCTAssertTrue(waits(5) { shown.count == 1 }, "\(state): \(shown.count)")
      app.terminate()
    }
  }

  /// An answer given on the page that the Mac has shows once, as the request of the turn it started.
  @MainActor
  func testAnAnswerTheMacHasShowsOnce() {
    let app = launch(["--ui-task", "answered"], dark: false)
    let shown = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Cap at 16"))
    XCTAssertTrue(shown.firstMatch.waitForExistence(timeout: 10))
    XCTAssertTrue(waits(5) { shown.count == 1 }, "\(shown.count)")
  }

  /// The newest ten of 34 steps say how many came before and when they came; the dock repeats the running step only once its row is
  /// out of sight. An answer says where it is, with Cancel until its Mac has it, and its times on a tap.
  @MainActor
  func testStepsAndAnAnswerSayWhatIsHappening() {
    var app = launch(["--ui-task", "runTen"], dark: false)
    XCTAssertTrue(app.staticTexts["24 earlier steps"].waitForExistence(timeout: 10))
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Updated ")).firstMatch.waitForExistence(timeout: 5))
    let dock = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Run ./mvnw test")).firstMatch
    XCTAssertTrue(dock.waitForNonExistence(timeout: 5))
    let row = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Run, ./mvnw test -pl :catalog, 0:")).firstMatch
    for _ in 0 ..< 5 where row.isHittable {
      app.swipeDown()
      row.settles()
    }
    XCTAssertTrue(dock.waitForExistence(timeout: 5))
    app.terminate()
    for (state, words, cancel) in [("answerICloud", "In iCloud · waiting for Studio Mac", true), ("answerReceived", "Studio Mac has it", false),
                                   ("answerWorking", "Agent is on it", false)]
    {
      app = launch(["--ui-task", state], dark: false)
      let status = app.buttons[words]
      XCTAssertTrue(status.waitForExistence(timeout: 10), state)
      XCTAssertTrue(waits(5) { app.buttons["Cancel"].exists == cancel }, state)
      status.tapWhenStill()
      XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Sent from this iPhone")).firstMatch.waitForExistence(timeout: 5), state)
      app.terminate()
    }
  }

  private func launch(_ arguments: [String], dark: Bool) -> XCUIApplication {
    let app = XCUIApplication.scaled()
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
    _ = XCTWaiter.wait(for: [XCTestExpectation(description: "Reads and the scroll settle")], timeout: 1.5 * waitScale)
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
