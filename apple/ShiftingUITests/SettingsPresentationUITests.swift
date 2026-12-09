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

final class SettingsPresentationUITests: XCTestCase {
  @MainActor
  func testMacDetailNotificationsRecentAndICloudInLightAndDarkLargeText() {
    continueAfterFailure = false
    for largeText in [false, true] {
      let app = launch(largeText: largeText)
      app.showArea("settings")
      XCTAssertTrue(app.staticTexts["Settings"].firstMatch.waitForExistence(timeout: 5))
      capture("Settings", largeText: largeText)

      // Settings' row, not Home's Mac button in the area kept behind it.
      let mac = { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Studio Mac")).allElementsBoundByIndex.first { $0.isHittable } }
      _ = waits(5) { mac() != nil }
      mac()?.tapWhenStill()
      XCTAssertTrue(app.staticTexts["Mac Studio"].waitForExistence(timeout: 5))
      reveal(app.staticTexts["Payments"], in: app)
      capture("Mac", largeText: largeText)
      reveal(app.buttons["Forget on this iPhone"], in: app)
      app.buttons["Forget on this iPhone"].tapWhenStill()
      XCTAssertTrue(app.buttons["Forget"].waitForExistence(timeout: 3))
      app.buttons["Cancel"].firstMatch.tapWhenStill()
      app.buttons["Back"].firstMatch.tapWhenStill()

      reveal(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Notifications")).firstMatch, in: app)
      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Notifications")).firstMatch.tapWhenStill()
      XCTAssertTrue(app.switches["Decisions"].waitForExistence(timeout: 5))
      XCTAssertTrue(app.switches["Stopped tasks"].waitForExistence(timeout: 5))
      capture("Notifications", largeText: largeText)
      app.buttons["Back"].firstMatch.tapWhenStill()

      let recent = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Recent history")).firstMatch
      reveal(recent, in: app)
      recent.tapWhenStill()
      let ninety = app.buttons["90 days"]
      XCTAssertTrue(ninety.waitForExistence(timeout: 5))
      ninety.tapWhenStill()
      XCTAssertTrue(waits(5) { ninety.isSelected })
      app.buttons["30 days"].tapWhenStill()
      capture("Recent history", largeText: largeText)
      app.buttons["Back"].firstMatch.tapWhenStill()

      reveal(app.buttons["settingsCloud"], in: app)
      app.buttons["settingsCloud"].tapWhenStill()
      XCTAssertTrue(app.staticTexts["Exit sample data to check your iCloud connection. Sample data is never uploaded."].waitForExistence(timeout: 5))
      capture("iCloud", largeText: largeText)
      app.terminate()
    }
  }

  @MainActor
  func testVoiceDelayInLightAndDarkLargeText() {
    continueAfterFailure = false
    for largeText in [false, true] {
      let app = launch(largeText: largeText)
      app.showArea("settings")
      reveal(app.buttons["settingsVoice"], in: app)
      app.buttons["settingsVoice"].tapWhenStill()
      XCTAssertTrue(app.staticTexts["Dictation language"].waitForExistence(timeout: 5))
      XCTAssertTrue(app.switches["Read replies aloud"].waitForExistence(timeout: 5))
      let review = app.buttons["Review before sending"]
      reveal(review, in: app)
      review.tapWhenStill()
      XCTAssertTrue(waits(5) { review.isSelected })
      capture("Voice", largeText: largeText)
      let threeSeconds = app.buttons["Send after 3 seconds"]
      threeSeconds.tapWhenStill()
      XCTAssertTrue(waits(5) { threeSeconds.isSelected && !review.isSelected })
      app.buttons["Back"].firstMatch.tapWhenStill()
      XCTAssertTrue(app.areas.waitForExistence(timeout: 5))
      app.terminate()
    }
  }

  @MainActor
  private func launch(largeText: Bool) -> XCUIApplication {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-design-capture"]
    if largeText {
      app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
    }
    app.launch()
    return app
  }

  /// Scrolls until `element` can be tapped: on a home, clear of the areas that float over the page's end.
  @MainActor
  private func reveal(_ element: XCUIElement, in app: XCUIApplication) {
    let areas = app.areas
    func clear() -> Bool {
      element.exists && element.isHittable && (!areas.exists || element.frame.maxY < areas.frame.minY - 14)
    }
    // A row a page reads in arrives after the page, and a page slides in: swiping before the row is there and still scrolls past
    // where it will be, or scrolls the page being left.
    element.waitUntilStill()
    for _ in 0 ..< 10 where !clear() {
      app.swipeUp()
      element.settles()
    }
    XCTAssertTrue(waits(5) { clear() })
  }

  @MainActor
  private func capture(_ name: String, largeText: Bool) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = "\(name) · \(largeText ? "Dark · Large text" : "Light")"
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
