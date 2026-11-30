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

/// Finished's rows on the design's sample: a tap on a row only opens and closes it, and its chip goes to the item.
final class FinishedUITests: XCTestCase {
  private let merged = "Merged, Cache manifest lists per snapshot"
  private let mergedChip = "Open pull request owner/repo#36, Cache manifest lists per snapshot"

  /// The chip of a merged pull request the phone no longer lists opens it, anywhere in 44 points, and Back returns to Home.
  @MainActor
  func testAFinishedRowOpensInPlaceAndItsChipOpensThePullRequest() {
    let app = launch()
    let row = button(app, merged)
    let chip = app.buttons[mergedChip]
    XCTAssertTrue(row.waitForExistence(timeout: 20))
    XCTAssertFalse(chip.exists)
    row.tap()
    XCTAssertTrue(chip.waitForExistence(timeout: 5))
    XCTAssertEqual(row.value as? String, "Expanded")
    row.tap()
    XCTAssertTrue(chip.waitForNonExistence(timeout: 5))
    XCTAssertEqual(row.value as? String, "Collapsed")
    row.tap()
    XCTAssertTrue(chip.waitForExistence(timeout: 5))

    // VoiceOver reads two buttons, neither inside the other.
    XCTAssertTrue(row.isHittable && chip.isHittable)
    XCTAssertFalse(row.buttons[mergedChip].exists)
    XCTAssertFalse(row.frame.intersects(chip.frame))

    let finished = button(app, "Finished")
    for edge in [-20.0, 0, 20] {
      if !chip.exists {
        finished.tap()
        XCTAssertTrue(row.waitForExistence(timeout: 5), "\(edge)")
        row.tap()
        XCTAssertTrue(chip.waitForExistence(timeout: 5), "\(edge)")
      }
      chip.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).withOffset(CGVector(dx: 0, dy: edge)).tap()
      XCTAssertTrue(app.staticTexts["sample/app #36"].waitForExistence(timeout: 10), "\(edge)")
      app.buttons["Back"].firstMatch.tap()
      XCTAssertTrue(finished.waitForExistence(timeout: 10), "\(edge)")
    }
  }

  /// Picks set for tomorrow or asked for less of have their chip too, and at the largest text size none runs off the screen.
  @MainActor
  func testTomorrowAndLessRowsHaveTheirChipsAtTheLargestTextSize() {
    let app = launch(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])
    let all = app.buttons["Show all 5"]
    XCTAssertTrue(all.waitForExistence(timeout: 20))
    scroll(app, to: all)
    all.tap()
    for (label, chip) in [("Tomorrow, Add Parquet stats to plugin/storage", "Open task Add Parquet stats to plugin/storage"),
                          ("Fewer picks like this, Bump the parquet reader", "Open pull request owner/repo#29, Bump the parquet reader")]
    {
      let row = button(app, label)
      scroll(app, to: row)
      row.tap()
      XCTAssertTrue(app.buttons[chip].waitForExistence(timeout: 5), chip)
      XCTAssertLessThanOrEqual(app.buttons[chip].frame.maxX, app.frame.width, chip)
    }
  }

  private func button(_ app: XCUIApplication, _ label: String) -> XCUIElement {
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", label)).firstMatch
  }

  /// Until it is above the dock, which floats over the page's end and would take the tap.
  @MainActor
  private func scroll(_ app: XCUIApplication, to element: XCUIElement) {
    for _ in 0 ..< 20 where !element.isHittable || element.frame.maxY > app.frame.height * 0.75 {
      let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.65))
      start.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.4)), withVelocity: .slow, thenHoldForDuration: 0.3)
    }
  }

  private func launch(_ arguments: [String] = []) -> XCUIApplication {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-home", "finished", "--ui-frozen", "--ui-design-capture"] + arguments
    app.launch()
    return app
  }
}
