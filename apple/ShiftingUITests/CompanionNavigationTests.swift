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
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-design-capture", "--ui-dark"]
    app.launch()
    for (tab, title) in [("assistant", "Assistant"), ("chats", "Chats"), ("work", "Work"), ("settings", "Settings")] {
      app.showArea(tab)
      // The areas fold into one button at the bottom, which names the one showing.
      XCTAssertTrue(app.areas.waitForValue(startingWith: title, timeout: 5), title)
      capture("\(title) · Dark default")
    }
  }

  @MainActor
  func testPreviewNavigationAndExit() {
    let app = XCUIApplication.scaled()
    app.launch()
    XCTAssertTrue(app.staticTexts["No Macs yet"].waitForExistence(timeout: 10))
    capture("Unpaired")
    app.showArea("settings")
    reveal(app.buttons["Explore with sample data"], in: app)
    app.buttons["Explore with sample data"].tapWhenStill()
    // Sample data starts a fresh shell on the Assistant home.
    XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Decide")).firstMatch.waitForExistence(timeout: 5))
    app.showArea("work")
    XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Pull requests")).firstMatch.waitForExistence(timeout: 5))
    capture("Work")

    app.showArea("settings")
    // Settings' row, not Home's Mac button in the area kept behind it.
    let mac = { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Studio Mac")).allElementsBoundByIndex.first { $0.isHittable } }
    _ = waits(5) { mac() != nil }
    mac()?.tapWhenStill()
    XCTAssertTrue(app.staticTexts["Payments"].waitForExistence(timeout: 5))
    capture("Mac")
    app.buttons["Back"].firstMatch.tapWhenStill()
    reveal(app.buttons["Exit sample data"], in: app)
    app.buttons["Exit sample data"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["No Macs yet"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["Studio Mac"].waitForNonExistence(timeout: 5))
  }

  @MainActor
  func testUnsignedCloudConnectionAndPreviewIsolation() {
    let app = XCUIApplication.scaled()
    app.launch()
    app.showArea("settings")
    XCTAssertTrue(app.staticTexts["Settings"].firstMatch.waitForExistence(timeout: 5))

    reveal(app.buttons["settingsCloud"], in: app)
    app.buttons["settingsCloud"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["Not available"].waitForExistence(timeout: 5))
    let checkButton = app.buttons["checkCloudConnection"]
    XCTAssertTrue(checkButton.waitForExistence(timeout: 5))
    XCTAssertTrue(waits(5) { !checkButton.isEnabled })
    XCTAssertTrue(app.staticTexts["Connected"].waitForNonExistence(timeout: 5))
    capture("iCloud connection unavailable in unsigned build")

    app.buttons["Back"].firstMatch.tapWhenStill()
    reveal(app.buttons["Explore with sample data"], in: app)
    app.buttons["Explore with sample data"].tapWhenStill()
    XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Decide")).firstMatch.waitForExistence(timeout: 5))
    app.showArea("settings")
    reveal(app.buttons["settingsCloud"], in: app)
    app.buttons["settingsCloud"].tapWhenStill()
    reveal(app.staticTexts["Exit sample data to check your iCloud connection. Sample data is never uploaded."], in: app)
    XCTAssertTrue(app.staticTexts["Sample data"].waitForExistence(timeout: 5))
    XCTAssertTrue(checkButton.waitForNonExistence(timeout: 5))
    capture("Sample preview isolates iCloud connection")
  }

  @MainActor
  func testUnsignedPairingInDarkModeWithLargeText() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
    app.launch()
    app.showArea("settings")
    app.buttons["pairMac"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["Pair a Mac"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["iCloud pairing is not available in this build."].waitForExistence(timeout: 5))
    XCTAssertTrue(app.descendants(matching: .any)["pairingCode"].waitForNonExistence(timeout: 5))
    capture("Pairing unavailable · Dark · Large text")
  }

  /// Scrolls until `element` can be tapped: on a home, clear of the areas that float over the page's end.
  @MainActor
  private func reveal(_ element: XCUIElement, in app: XCUIApplication) {
    let areas = app.areas
    func clear() -> Bool {
      element.exists && element.isHittable && (!areas.exists || element.frame.maxY < areas.frame.minY - 14)
    }
    // Settings is built on its first visit, and a page slides in: swiping before the row is there and still scrolls past where it
    // will be, or scrolls the page being left.
    element.waitUntilStill()
    for _ in 0 ..< 8 where !clear() {
      app.swipeUp()
      element.settles()
    }
    XCTAssertTrue(waits(5) { clear() }, "Expected settings content to become visible after scrolling.")
  }

  @MainActor
  private func capture(_ name: String) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
