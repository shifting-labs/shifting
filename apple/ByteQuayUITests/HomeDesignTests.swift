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

/// Every board and card kind of the Assistant Home design, drawn by the app from the design's sample text. With
/// `BYTEQUAY_HOME_CAPTURE` set to a folder, each screen of each scroll is saved there for comparing with the design's frames.
final class HomeDesignTests: XCTestCase {
  private let boards = ["busy", "quiet", "caught", "landing", "acted", "asleep", "offline", "first", "stressA", "stressB"]
  private let kinds = ["a1", "a2", "q1", "n1", "f1", "s1", "r1", "rp1", "m1", "d1", "d2"]

  @MainActor
  func testEveryBoardInLightAndDark() {
    for board in boards {
      for dark in [false, true] {
        let app = launch(["--ui-home", board, "--ui-frozen"], dark: dark)
        switch board {
        case "caught": XCTAssertTrue(app.staticTexts["All caught up"].waitForExistence(timeout: 10))
        case "first": XCTAssertTrue(app.staticTexts["Connected"].waitForExistence(timeout: 10))
        case "quiet": XCTAssertTrue(app.staticTexts["Going on"].waitForExistence(timeout: 10))
        default: XCTAssertTrue(app.staticTexts["Needs you"].waitForExistence(timeout: 10), board)
        }
        if board == "acted" {
          XCTAssertTrue(app.staticTexts["Sending: Keep 3"].exists)
          XCTAssertTrue(app.buttons["Retry"].exists)
        }
        if board == "asleep" {
          XCTAssertTrue(app.staticTexts["Studio Mac is asleep — will send when it wakes"].exists)
          XCTAssertTrue(app.buttons["Cancel"].exists)
        }
        capture(app, "\(board)-\(dark ? "dark" : "light")")
        app.terminate()
      }
    }
  }

  @MainActor
  func testEveryCardKindInEveryState() {
    for kind in kinds {
      for dark in [false, true] {
        let app = launch(["--ui-cards", kind, "--ui-frozen"], dark: dark)
        XCTAssertTrue(app.staticTexts["Queued · Mac asleep"].waitForExistence(timeout: 10) || app.staticTexts["Idle"].exists, kind)
        capture(app, "card-\(kind)-\(dark ? "dark" : "light")")
        app.terminate()
      }
    }
  }

  /// The design's two catalog boards: every kind idle, and every kind with Context open.
  @MainActor
  func testEveryKindIdleAndWithContextOpen() {
    for key in ["all", "all-ctx"] {
      for dark in [false, true] {
        let app = launch(["--ui-cards", key, "--ui-frozen"], dark: dark)
        XCTAssertTrue(app.staticTexts["Result · findings"].waitForExistence(timeout: 10) || app.staticTexts["Approval · outside sandbox"].exists, key)
        capture(app, "catalog-\(key)-\(dark ? "dark" : "light")")
        app.terminate()
      }
    }
  }

  /// At the largest text size, line 1 wraps with the badge and timer whole, options and chips wrap, and nothing scrolls sideways.
  @MainActor
  func testTheLargestTextWrapsWithoutScrollingSideways() {
    for arguments in [["--ui-home", "stressA"], ["--ui-cards", "n1"]] {
      let app = XCUIApplication()
      app.launchArguments = arguments + ["--ui-design-capture", "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
      app.launch()
      XCTAssertTrue(app.scrollViews.firstMatch.waitForExistence(timeout: 10))
      let width = app.frame.width
      for element in app.staticTexts.allElementsBoundByIndex where element.frame.width > 0 {
        XCTAssertLessThanOrEqual(element.frame.maxX, width + 1, element.label)
      }
      capture(app, "large-\(arguments[1])")
      app.terminate()
    }
  }

  /// A tap takes its card off the page at once and the toast follows: Answered with the time, with Undo, which puts the card
  /// back; without Undo when the answer can't be undone, gone after 6 s.
  @MainActor
  func testAnAnsweredCardLeavesAtOnceAndUndoPutsItBack() {
    for dark in [false, true] {
      let mode = dark ? "dark" : "light"
      let app = launch(["--ui-home", "busy"], dark: dark)
      let verdict = app.staticTexts["Claude wants to run the catalog tests before pushing."]
      XCTAssertTrue(verdict.waitForExistence(timeout: 10))
      shot("flow-\(mode)-1-idle")
      app.buttons["Allow for this task"].tap()
      XCTAssertTrue(verdict.waitForNonExistence(timeout: 1))
      let answered = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Answered: Allow for this task · ")).firstMatch
      XCTAssertTrue(answered.waitForExistence(timeout: 5))
      shot("flow-\(mode)-2-answered")
      app.buttons["Undo"].tap()
      XCTAssertTrue(verdict.waitForExistence(timeout: 3))
      XCTAssertFalse(answered.exists)
      shot("flow-\(mode)-3-undone")
      app.buttons["Allow once"].firstMatch.tap()
      XCTAssertTrue(verdict.waitForNonExistence(timeout: 1))
      let once = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Answered: Allow once · ")).firstMatch
      XCTAssertTrue(once.waitForExistence(timeout: 5))
      XCTAssertFalse(app.buttons["Undo"].exists)
      XCTAssertTrue(once.waitForNonExistence(timeout: 10))
      XCTAssertFalse(verdict.exists)
      shot("flow-\(mode)-4-gone")
      app.terminate()
    }
  }

  /// While an answer sends, its toast's Cancel puts the card back; a failed answer's card shows Retry, which sends it again.
  @MainActor
  func testASendingAnswerCanBeCancelledAndAFailedOneRetried() {
    for dark in [false, true] {
      let mode = dark ? "dark" : "light"
      let app = launch(["--ui-home", "acted"], dark: dark)
      let sending = app.staticTexts["Sending: Keep 3"]
      XCTAssertTrue(sending.waitForExistence(timeout: 10))
      XCTAssertFalse(app.buttons["Keep 3"].exists)
      let retry = app.buttons["Retry"]
      XCTAssertTrue(retry.exists && app.staticTexts["Not sent — Studio Mac didn’t respond"].exists)
      shot("flow-\(mode)-5-sending-failed")
      let cancel = app.buttons["Cancel"]
      XCTAssertGreaterThanOrEqual(cancel.frame.height, 20)
      cancel.tap()
      XCTAssertTrue(app.buttons["Keep 3"].waitForExistence(timeout: 3))
      XCTAssertFalse(sending.exists)
      shot("flow-\(mode)-6-cancelled")
      retry.tap()
      XCTAssertTrue(retry.waitForNonExistence(timeout: 1))
      XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Answered: Restart the daemon · ")).firstMatch.waitForExistence(timeout: 5))
      shot("flow-\(mode)-7-retried")
      app.terminate()
    }
  }

  /// While its Mac sleeps a tapped card stays, as a row that sends when the Mac wakes, with Cancel, and no toast.
  @MainActor
  func testATapWhileTheMacSleepsKeepsTheCardQueued() {
    for dark in [false, true] {
      let app = launch(["--ui-home", "asleep"], dark: dark)
      let queued = app.staticTexts.matching(NSPredicate(format: "label == %@", "Studio Mac is asleep — will send when it wakes"))
      XCTAssertTrue(queued.firstMatch.waitForExistence(timeout: 10))
      XCTAssertEqual(queued.count, 1)
      // The first approval already waits; the second's Allow once is the one still offered.
      app.buttons["Allow once"].firstMatch.tap()
      XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label == %@", "Cancel")).element(boundBy: 1).waitForExistence(timeout: 3))
      XCTAssertEqual(queued.count, 2)
      XCTAssertFalse(app.staticTexts["Sending: Allow once"].exists)
      shot("flow-\(dark ? "dark" : "light")-8-queued")
      app.terminate()
    }
  }

  @MainActor
  func testARiskyOptionAsksInlineFirst() {
    let app = launch(["--ui-cards", "n1"], dark: false)
    let force = app.buttons["Rebase and force-push"].firstMatch
    XCTAssertTrue(force.waitForExistence(timeout: 10))
    force.tap()
    XCTAssertTrue(app.staticTexts["Force-push rewrites 3 commits on plugin/storage. riley has them checked out."].firstMatch.waitForExistence(timeout: 5))
    app.buttons["Cancel"].firstMatch.tap()
    XCTAssertTrue(force.waitForExistence(timeout: 5))
  }

  private func launch(_ arguments: [String], dark: Bool) -> XCUIApplication {
    let app = XCUIApplication()
    app.launchArguments = arguments + ["--ui-design-capture", "-AppleICUForce24HourTime", "YES"] + (dark ? ["-AppleInterfaceStyle", "Dark", "--ui-dark"] : [])
    app.launch()
    return app
  }

  /// One screenshot, when `BYTEQUAY_HOME_CAPTURE` names a folder.
  private func shot(_ name: String) {
    guard let folder = ProcessInfo.processInfo.environment["BYTEQUAY_HOME_CAPTURE"] else { return }
    try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: folder).appendingPathComponent("\(name).png"))
  }

  /// The first screen, then each further screen of the scroll, until it stops moving.
  @MainActor
  private func capture(_ app: XCUIApplication, _ name: String) {
    guard let folder = ProcessInfo.processInfo.environment["BYTEQUAY_HOME_CAPTURE"] else { return }
    // Each text's frame on the first screen, which the style diff compares with the design's boxes.
    let texts = app.staticTexts.allElementsBoundByIndex.map { ["text": $0.label, "x": $0.frame.minX, "y": $0.frame.minY, "w": $0.frame.width, "h": $0.frame.height] as [String: Any] }
    let buttons = app.buttons.allElementsBoundByIndex.map { ["text": $0.label, "x": $0.frame.minX, "y": $0.frame.minY, "w": $0.frame.width, "h": $0.frame.height] as [String: Any] }
    if let json = try? JSONSerialization.data(withJSONObject: ["screen": [app.frame.width, app.frame.height], "texts": texts, "buttons": buttons]) {
      try? json.write(to: URL(fileURLWithPath: folder).appendingPathComponent("\(name).json"))
    }
    let scroll = app.scrollViews.firstMatch
    var previous: CGFloat?
    for page in 0 ..< 12 {
      // A countdown ticks every second, so the scroll's end shows in where its first text sits, not in the pixels.
      let top = scroll.staticTexts.element(boundBy: 0).frame.minY
      if top == previous {
        break
      }
      try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: folder).appendingPathComponent("\(name)-\(page).png"))
      previous = top
      // Half a screen at a time, slowly, so the scroll stops where the finger does.
      let start = scroll.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7))
      start.press(forDuration: 0.05, thenDragTo: scroll.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25)), withVelocity: .slow, thenHoldForDuration: 0.3)
    }
  }
}
