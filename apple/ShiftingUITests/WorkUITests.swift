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
  /// The areas fold into one round button that keeps its place on Assistant, Work and Settings, in light text and in dark at the
  /// largest size, so switching areas never moves it. A tap unfolds the three areas, and a tap on the page folds them again.
  @MainActor
  func testTheAreasButtonKeepsItsPlaceAndUnfolds() {
    for dark in [false, true] {
      let app = XCUIApplication()
      app.launchArguments = ["--ui-sample"]
      if dark {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
      }
      app.launch()
      XCTAssertTrue(app.areas.waitForExistence(timeout: 10))
      var frames: [String: CGRect] = [:]
      for (area, name) in [("assistant", "Assistant"), ("work", "Work"), ("settings", "Settings")] {
        app.showArea(area)
        let named = expectation(for: NSPredicate(format: "value BEGINSWITH %@", name), evaluatedWith: app.areas)
        wait(for: [named], timeout: 5)
        frames[area] = app.areas.frame
        XCTAssertGreaterThan(app.areas.frame.minY, app.frame.height * 0.75, "\(area): at the bottom")
        XCTAssertFalse(app.buttons["tab-work"].exists, "\(area): folded after the pick")
        capture("Areas folded on \(area) · \(dark ? "Dark · Large text" : "Light")")
      }
      XCTAssertEqual(frames["work"], frames["assistant"], "Work")
      XCTAssertEqual(frames["settings"], frames["assistant"], "Settings")
      app.areas.tap()
      XCTAssertTrue(app.buttons["tab-assistant"].waitForExistence(timeout: 3) && app.buttons["tab-work"].exists && app.buttons["tab-settings"].isSelected)
      capture("Areas unfolded · \(dark ? "Dark · Large text" : "Light")")
      // A tap on the page folds them without changing the area.
      app.staticTexts["Settings"].firstMatch.tap()
      XCTAssertTrue(app.buttons["tab-work"].waitForNonExistence(timeout: 3))
      XCTAssertEqual((app.areas.value as? String)?.hasPrefix("Settings"), true)
      app.terminate()
    }
  }

  /// Scrolling down slides a home's header away and scrolling back up brings it back; the areas button stays where it is.
  @MainActor
  func testHeaderHidesWhileScrollingDownAndTheAreasStay() {
    let app = XCUIApplication()
    app.launchArguments = ["--ui-sample"]
    app.launch()
    app.showArea("work")
    XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Pull requests")).firstMatch.waitForExistence(timeout: 5))
    let filter = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Show work from")).firstMatch
    XCTAssertTrue(filter.waitForExistence(timeout: 5))
    let shown = filter.frame
    let dock = app.areas.frame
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
    XCTAssertEqual(app.areas.frame, dock, "The areas stay")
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
      app.showArea("work")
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
    waitUntilStill()
    tap()
  }

  func waitUntilStill() {
    _ = waitForExistence(timeout: 5)
    var last = CGRect.null
    for _ in 0 ..< 20 {
      let now = frame
      if now == last {
        break
      }
      last = now
      usleep(100_000)
    }
  }
}

extension XCUIApplication {
  /// A text field or view: XCTest can call one field a TextField in one look and a TextView in the next, so this takes either.
  func textInput(_ name: String) -> XCUIElement {
    textInput(NSPredicate(format: "identifier == %@ OR label == %@", name, name))
  }

  func textInput(_ predicate: NSPredicate) -> XCUIElement {
    let typed = NSPredicate(format: "elementType == %d OR elementType == %d", XCUIElement.ElementType.textField.rawValue, XCUIElement.ElementType.textView.rawValue)
    return descendants(matching: .any).matching(NSCompoundPredicate(andPredicateWithSubpredicates: [typed, predicate])).firstMatch
  }

  /// Drags the keyboard closed down the page, as a tap on the page could press what's there. A command's suggestions sit in the
  /// composer's own space, where the drag wouldn't reach the page, so it starts above them. They are read from the Mac and can show
  /// only once the drag has begun where they then are: it's dragged once more, above them.
  func hideKeyboard() {
    let keyboard = keyboards.firstMatch
    for timeout in [3.0, 5.0] where keyboard.exists {
      var top = keyboard.frame.minY / frame.height - 0.2
      let suggestions = otherElements.matching(NSPredicate(format: "label BEGINSWITH %@ OR label IN %@", "Repositories · ", ["Shortcuts", "Focus"]))
        .firstMatch
      if suggestions.exists {
        top = min(top, suggestions.frame.minY / frame.height - 0.05)
      }
      // A talk box in the composer, its heard words above its buttons, reaches higher still.
      let talk = buttons["Don’t send"].firstMatch
      if talk.exists {
        top = min(top, talk.frame.minY / frame.height - 0.12)
      }
      coordinate(withNormalizedOffset: CGVector(dx: 0.02, dy: top))
        .press(forDuration: 0.05, thenDragTo: coordinate(withNormalizedOffset: CGVector(dx: 0.02, dy: 0.98)))
      _ = keyboard.waitForNonExistence(timeout: timeout)
    }
    XCTAssertFalse(keyboard.exists, "the keyboard closed")
  }
}
