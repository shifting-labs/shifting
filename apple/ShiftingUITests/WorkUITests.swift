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

final class WorkUITests: XCTestCase {
  /// The areas sit at the bottom of every area's home at one height: icons beside the composer on Assistant, and their names in
  /// one place on Work and Settings, in light text and in dark at the largest size.
  @MainActor
  func testAreasSitAtTheBottomOfEveryHome() {
    for dark in [false, true] {
      let app = XCUIApplication()
      app.launchArguments = ["--ui-sample"]
      if dark {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
      }
      app.launch()
      XCTAssertTrue(app.buttons["tab-assistant"].waitForExistence(timeout: 10))
      // The dock the three areas fill; within it they may trade half a point as the selection's bolder name lays out.
      var frames: [String: CGRect] = [:]
      for area in ["assistant", "work", "settings"] {
        app.buttons["tab-\(area)"].tap()
        let selected = expectation(for: NSPredicate(format: "isSelected == true"), evaluatedWith: app.buttons["tab-\(area)"])
        wait(for: [selected], timeout: 5)
        let dock = ["assistant", "work", "settings"].map { app.buttons["tab-\($0)"].frame }.reduce(CGRect.null) { $0.union($1) }
        frames[area] = dock
        XCTAssertGreaterThan(dock.minY, app.frame.height * 0.75, "\(area): at the bottom")
        capture("Areas on \(area) · \(dark ? "Dark · Large text" : "Light")")
      }
      XCTAssertEqual(frames["settings"], frames["work"], "Settings")
      XCTAssertEqual(frames["work"]?.maxY ?? 0, frames["assistant"]?.maxY ?? -1, accuracy: 1, "One height")
      app.terminate()
    }
  }

  /// Scrolling down slides a home's header away and scrolling back up brings it back; the areas stay where they are.
  @MainActor
  func testHeaderHidesWhileScrollingDownAndTheAreasStay() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample"]
    app.launch()
    let tab = app.buttons["tab-work"]
    XCTAssertTrue(tab.waitForExistence(timeout: 10))
    tab.tap()
    XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Pull requests")).firstMatch.waitForExistence(timeout: 5))
    let filter = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Show work from")).firstMatch
    XCTAssertTrue(filter.waitForExistence(timeout: 5))
    let shown = filter.frame
    let dock = tab.frame
    // Whether `done` holds within three seconds, as the header slides.
    func soon(_ done: () -> Bool) -> Bool {
      let end = Date.now.addingTimeInterval(3)
      while !done(), Date.now < end {
        RunLoop.current.run(until: .now.addingTimeInterval(0.1))
      }
      return done()
    }
    app.swipeUp()
    XCTAssertTrue(soon { filter.frame.minY < shown.minY - 30 }, "Slides up")
    XCTAssertEqual(tab.frame, dock, "The areas stay")
    capture("Header hidden after scrolling down")
    app.swipeDown()
    XCTAssertTrue(soon { filter.frame == shown }, "Comes back")
  }

  @MainActor
  func testWorkHomeListsFiltersAndMacFilterInLightAndDarkLargeText() {
    continueAfterFailure = false
    for dark in [false, true] {
      let app = XCUIApplication()
      app.launchArguments = ["--ui-sample", "--ui-design-capture"]
      if dark {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
      }
      app.launch()
      let suffix = dark ? "Dark · Large text" : "Light"
      app.buttons["tab-work"].tap()
      XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Pull requests")).firstMatch.waitForExistence(timeout: 5))
      XCTAssertTrue(app.buttons["New task"].exists)
      capture("Work · \(suffix)")

      app.buttons["Show work from All Macs"].tap()
      XCTAssertTrue(app.staticTexts["Show work from"].waitForExistence(timeout: 3))
      capture("Mac filter · \(suffix)")
      app.buttons["Travel Mac"].tap()
      XCTAssertTrue(app.buttons["Show work from Travel Mac"].waitForExistence(timeout: 3))
      app.buttons["Show work from Travel Mac"].tap()
      app.buttons["All Macs"].tap()

      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Pull requests")).firstMatch.tap()
      let cache = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Cache tax rates per region")).firstMatch
      XCTAssertTrue(cache.waitForExistence(timeout: 5))
      capture("Review requested · \(suffix)")
      reach(app.buttons["Circle"], from: app.buttons["Repository"])
      app.buttons["Circle"].tap()
      XCTAssertTrue(app.buttons["Everyone"].waitForExistence(timeout: 3))
      capture("Circle menu · \(suffix)")
      app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Mobile")).firstMatch.tap()
      XCTAssertTrue(app.staticTexts["No matches"].waitForExistence(timeout: 3))
      // The filter count leads the chips; its menu clears them.
      let filters = app.buttons["1 filter"]
      for _ in 0 ..< 3 where filters.frame.minX < app.frame.minX {
        app.buttons["Mobile"].swipeRight()
      }
      filters.tap()
      app.buttons["Clear all filters"].tapWhenStill()
      XCTAssertTrue(cache.waitForExistence(timeout: 5))
      reach(app.buttons["Recent"], from: app.buttons["Review requested"])
      app.buttons["Recent"].tap()
      XCTAssertTrue(app.buttons.matching(NSPredicate(format: "value CONTAINS %@", "Viewed")).firstMatch.waitForExistence(timeout: 3))
      capture("Recent · \(suffix)")
      app.terminate()
    }
  }

  /// Scrolls a row of chips sideways until `element` can be tapped.
  @MainActor
  private func reach(_ element: XCUIElement, from chip: XCUIElement) {
    let screen = XCUIApplication().frame
    for _ in 0 ..< 3 where element.frame.maxX > screen.maxX {
      chip.swipeLeft()
    }
  }

  @MainActor
  private func capture(_ name: String) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}

extension XCUIElement {
  /// Taps once the element stops moving: the app's sheets and menus spring in, and XCTest's idle wait doesn't cover a SwiftUI
  /// spring, so a plain tap can land where the row was mid-slide.
  func tapWhenStill() {
    _ = waitForExistence(timeout: 3)
    var last = CGRect.null
    for _ in 0 ..< 20 {
      let now = frame
      if now == last {
        break
      }
      last = now
      usleep(100_000)
    }
    tap()
  }
}
