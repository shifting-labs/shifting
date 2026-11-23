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
          XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Allowed once · ")).firstMatch.exists)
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

  @MainActor
  func testAnOptionSendsThenShowsItsReceiptAndFolds() {
    let app = launch(["--ui-home", "busy"], dark: false)
    let allow = app.buttons["Allow once"].firstMatch
    XCTAssertTrue(allow.waitForExistence(timeout: 10))
    allow.tap()
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Allowed once · ")).firstMatch.waitForExistence(timeout: 5))
    // The receipt folds away after 6 s.
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Allowed once · ")).firstMatch.waitForNonExistence(timeout: 10))
  }

  @MainActor
  func testASendingAnswerCanBeCancelled() {
    let app = launch(["--ui-home", "acted"], dark: false)
    let cancel = app.buttons["Cancel Keep 3"]
    XCTAssertTrue(cancel.waitForExistence(timeout: 10))
    XCTAssertGreaterThanOrEqual(cancel.frame.height, 44)
    XCTAssertTrue(app.buttons["Sending Keep 3"].exists)
    cancel.tap()
    // Back to its options, as before the tap.
    XCTAssertTrue(app.buttons["Keep 3"].waitForExistence(timeout: 5))
    XCTAssertFalse(app.buttons["Sending Keep 3"].exists)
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
