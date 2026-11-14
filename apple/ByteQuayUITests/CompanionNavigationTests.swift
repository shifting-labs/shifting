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

final class CompanionNavigationTests: XCTestCase {
  @MainActor
  func testRootDesignInDarkAppearance() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-design-capture", "--ui-dark"]
    app.launch()
    for (tab, title) in [("assistant", "Assistant"), ("work", "Work"), ("settings", "Settings")] {
      app.buttons["tab-\(tab)"].tap()
      XCTAssertTrue(app.staticTexts[title].firstMatch.waitForExistence(timeout: 5))
      capture("\(title) · Dark default")
    }
  }

  @MainActor
  func testPreviewNavigationAndExit() {
    let app = XCUIApplication()
    app.launch()
    XCTAssertTrue(app.staticTexts["No Macs yet"].waitForExistence(timeout: 10))
    capture("Unpaired")
    app.buttons["tab-settings"].tap()
    reveal(app.buttons["Explore with sample data"], in: app)
    app.buttons["Explore with sample data"].tap()
    // Sample data starts a fresh shell on the Assistant home.
    XCTAssertTrue(app.staticTexts["Decision"].waitForExistence(timeout: 5))
    app.buttons["tab-work"].tap()
    XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Pull requests")).firstMatch.waitForExistence(timeout: 5))
    capture("Work")

    app.buttons["tab-settings"].tap()
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Studio Mac")).firstMatch.tap()
    XCTAssertTrue(app.staticTexts["Payments"].waitForExistence(timeout: 5))
    capture("Mac")
    app.buttons["Back"].firstMatch.tap()
    reveal(app.buttons["Exit sample data"], in: app)
    app.buttons["Exit sample data"].tap()
    XCTAssertTrue(app.staticTexts["No Macs yet"].waitForExistence(timeout: 5))
    XCTAssertFalse(app.staticTexts["Studio Mac"].exists)
  }

  @MainActor
  func testUnsignedCloudConnectionAndPreviewIsolation() {
    let app = XCUIApplication()
    app.launch()
    app.buttons["tab-settings"].tap()
    XCTAssertTrue(app.staticTexts["Settings"].firstMatch.waitForExistence(timeout: 5))

    reveal(app.buttons["settingsCloud"], in: app)
    app.buttons["settingsCloud"].tap()
    XCTAssertTrue(app.staticTexts["Not available"].waitForExistence(timeout: 5))
    let checkButton = app.buttons["checkCloudConnection"]
    XCTAssertTrue(checkButton.exists)
    XCTAssertFalse(checkButton.isEnabled)
    XCTAssertFalse(app.staticTexts["Connected"].exists)
    capture("iCloud connection unavailable in unsigned build")

    app.buttons["Back"].firstMatch.tap()
    reveal(app.buttons["Explore with sample data"], in: app)
    app.buttons["Explore with sample data"].tap()
    XCTAssertTrue(app.staticTexts["Decision"].waitForExistence(timeout: 5))
    app.buttons["tab-settings"].tap()
    reveal(app.buttons["settingsCloud"], in: app)
    app.buttons["settingsCloud"].tap()
    reveal(app.staticTexts["Exit sample data to check your iCloud connection. Sample data is never uploaded."], in: app)
    XCTAssertTrue(app.staticTexts["Sample data"].exists)
    XCTAssertFalse(checkButton.exists)
    capture("Sample preview isolates iCloud connection")
  }

  @MainActor
  func testUnsignedPairingInDarkModeWithLargeText() {
    let app = XCUIApplication()
    app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
    app.launch()
    app.buttons["tab-settings"].tap()
    app.buttons["pairMac"].tap()
    XCTAssertTrue(app.staticTexts["Pair a Mac"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["iCloud pairing is not available in this build."].exists)
    XCTAssertFalse(app.descendants(matching: .any)["pairingCode"].exists)
    capture("Pairing unavailable · Dark · Large text")
  }

  @MainActor
  private func reveal(_ element: XCUIElement, in app: XCUIApplication) {
    // The floating tab bar covers the bottom rows, so a row counts once it is above it.
    let bar = app.descendants(matching: .any)["tabBar"]
    for _ in 0 ..< 8 {
      if element.exists, element.isHittable, !bar.exists || element.frame.maxY <= bar.frame.minY {
        return
      }
      app.swipeUp()
    }
    XCTAssertTrue(element.exists && element.isHittable, "Expected settings content to become visible after scrolling.")
  }

  @MainActor
  private func capture(_ name: String) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
