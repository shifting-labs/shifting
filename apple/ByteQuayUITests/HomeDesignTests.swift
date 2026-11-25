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

/// Every frame and catalog board of the Assistant Home design, drawn by the app from the design's sample text. With
/// `BYTEQUAY_HOME_CAPTURE` set to a folder, each screen of each scroll is saved there for comparing with the design's frames.
final class HomeDesignTests: XCTestCase {
  /// Each phone frame and a text only it shows.
  private let frames = [("busy", "Run the schema migration on the staging catalog?"), ("clear", "Your day"), ("quiet", "Nothing to decide, nothing picked."),
                        ("first", "Connected"), ("todayBanner", "New decision waiting"), ("finished", "Decisions · last 24 hours"), ("ask1", "Leave"),
                        ("ask2", "this item?"), ("ask3", "Is 20 s the lock timeout everywhere?"), ("ask4", "Why only the recent ones?"),
                        ("ask5", "Only 4 tables were written this month."), ("ask6", "2 messages · Assistant: Only 4 tables"),
                        ("sheetJira", "Open in Jira"), ("sheetNote", "Docs to refresh after the migration"),
                        ("taskOpen", "Fix deprecation warnings · step 2 of 3"), ("stress", "Migrate the catalog schema and backfill")]
  /// Each catalog board and its first caption.
  private let boards = [("decide", "1 · Waiting on you · timed"), ("hold", "Sending · Undo 3s"), ("today", "Head card and peeks"),
                        ("finished", "Decisions row expanded"), ("tasks", "Open running card"), ("stress", "Approval · under 2 min")]

  @MainActor
  func testEveryFrameInLightAndDark() {
    for dark in [false, true] {
      for (frame, text) in frames {
        let app = launch(["--ui-home", frame, "--ui-frozen"], dark: dark)
        XCTAssertTrue(element(app, text).waitForExistence(timeout: 10), frame)
        capture(app, "\(frame)-\(dark ? "dark" : "light")")
        app.terminate()
      }
    }
  }

  @MainActor
  func testEveryCatalogBoardInLightAndDark() {
    for dark in [false, true] {
      for (board, caption) in boards {
        let app = launch(["--ui-cards", board, "--ui-frozen"], dark: dark)
        XCTAssertTrue(element(app, caption).waitForExistence(timeout: 10), board)
        capture(app, "cards-\(board)-\(dark ? "dark" : "light")")
        app.terminate()
      }
    }
  }

  @MainActor
  func testTheLargestTextWrapsWithoutScrollingSideways() {
    for arguments in [["--ui-home", "busy"], ["--ui-home", "stress"], ["--ui-cards", "stress"]] {
      let app = XCUIApplication()
      app.launchArguments = arguments + ["--ui-frozen", "--ui-design-capture", "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
      app.launch()
      XCTAssertTrue(app.scrollViews.firstMatch.waitForExistence(timeout: 10))
      let width = app.frame.width
      // A row too wide for the screen widens the whole page, which then shifts sideways under the area tabs.
      XCTAssertLessThanOrEqual(app.scrollViews.firstMatch.frame.width, width + 1, arguments[1])
      // A code suggestion keeps its lines and scrolls inside its own box.
      let code = app.scrollViews.matching(identifier: "code").allElementsBoundByIndex.map(\.frame)
      for element in app.staticTexts.allElementsBoundByIndex where element.frame.width > 0 && !code.contains(where: { $0.contains(element.frame.origin) }) {
        XCTAssertLessThanOrEqual(element.frame.maxX, width + 1, element.label)
      }
      capture(app, "large-\(arguments[1])")
      app.terminate()
    }
  }

  /// A tap holds for 5 s with Undo, which puts the card back as it was; once the hold ends, the card folds into its past-tense line
  /// and the next one takes the head.
  @MainActor
  func testATapHoldsWithUndoThenFoldsAndTheNextCardTakesTheHead() {
    for dark in [false, true] {
      let mode = dark ? "dark" : "light"
      let app = launch(["--ui-home", "busy"], dark: dark)
      let approve = app.buttons["Approve, recommended"]
      XCTAssertTrue(approve.waitForExistence(timeout: 10))
      approve.tap()
      let undo = app.buttons["Undo Approve"]
      XCTAssertTrue(undo.waitForExistence(timeout: 2))
      shot("flow-\(mode)-1-holding")
      undo.tap()
      XCTAssertTrue(approve.waitForExistence(timeout: 2))
      XCTAssertFalse(undo.exists)
      approve.tap()
      XCTAssertTrue(element(app, "Approved").waitForExistence(timeout: 8))
      XCTAssertTrue(element(app, "Backfill all 18 tables, or only the 4 written this month?").waitForExistence(timeout: 2))
      shot("flow-\(mode)-2-folded")
      app.terminate()
    }
  }

  /// A destructive option asks inline before its hold starts; Cancel leaves the card as it was.
  @MainActor
  func testADestructiveOptionConfirmsInlineFirst() {
    let app = launch(["--ui-home", "busy"], dark: false)
    let deny = app.buttons["Deny"].firstMatch
    XCTAssertTrue(deny.waitForExistence(timeout: 10))
    deny.tap()
    let confirm = element(app, "Claude stops before the migration and asks how to go on.")
    XCTAssertTrue(confirm.waitForExistence(timeout: 3))
    XCTAssertFalse(app.buttons["Undo Deny"].exists)
    app.buttons["Cancel"].firstMatch.tap()
    XCTAssertTrue(confirm.waitForNonExistence(timeout: 3))
    XCTAssertTrue(deny.exists)
  }

  /// Any element whose label holds the text: buttons merge their texts into one label.
  /// A reply in a card's thread reads as a chat's does: a link shows its words, never its Markdown, open or folded to one line.
  @MainActor
  func testACardThreadShowsItsRepliesLinksAsWords() {
    for (frame, text) in [("ask5", "#61 has the numbers"), ("ask6", "2 messages · Assistant: Only 4 tables")] {
      let app = launch(["--ui-home", frame, "--ui-frozen"], dark: false)
      XCTAssertTrue(element(app, text).waitForExistence(timeout: 10), frame)
      XCTAssertFalse(element(app, "](pr:").exists, frame)
      app.terminate()
    }
  }

  private func element(_ app: XCUIApplication, _ text: String) -> XCUIElement {
    app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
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
