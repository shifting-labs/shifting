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
  func testRepositoryVisibilityAndCircleDetailsInLightAndDarkLargeText() {
    continueAfterFailure = false
    for largeText in [false, true] {
      let app = XCUIApplication()
      if largeText {
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
      }
      app.launch()
      XCTAssertTrue(app.buttons["enterPreview"].waitForExistence(timeout: 10))
      app.buttons["enterPreview"].tap()
      app.tabBars.buttons["Settings"].tap()
      capture("Settings", largeText: largeText)
      reveal(app.buttons["settingsRepositories"], in: app)
      app.buttons["settingsRepositories"].tap()
      XCTAssertTrue(app.navigationBars["Watched repositories"].waitForExistence(timeout: 5))
      capture("Watched repositories", largeText: largeText)
      let repository = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "watchedRepository-")).firstMatch
      reveal(repository, in: app)
      repository.tap()
      let visibility = app.switches["repositoryVisibility"]
      reveal(visibility, in: app)
      XCTAssertEqual(visibility.value as? String, "1")
      setVisibility(visibility, expected: "0")
      capture("Repository visibility", largeText: largeText)
      app.buttons["Done"].tap()
      XCTAssertTrue(app.staticTexts["Hidden on this iPhone"].waitForExistence(timeout: 5))
      repository.tap()
      reveal(visibility, in: app)
      XCTAssertEqual(visibility.value as? String, "0")
      setVisibility(visibility, expected: "1")
      app.buttons["Done"].tap()
      app.navigationBars.buttons.element(boundBy: 0).tap()
      reveal(app.buttons["settingsCircles"], in: app)
      app.buttons["settingsCircles"].tap()
      XCTAssertTrue(app.navigationBars["Circles"].waitForExistence(timeout: 5))
      capture("Circles", largeText: largeText)
      let product = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Product")).firstMatch
      reveal(product, in: app)
      product.tap()
      XCTAssertTrue(app.navigationBars["Product"].waitForExistence(timeout: 5))
      capture("Circle details", largeText: largeText)
      reveal(app.staticTexts["sam"], in: app)
      reveal(app.staticTexts["sample/app"], in: app)
      app.terminate()
    }
  }

  @MainActor
  private func setVisibility(_ toggle: XCUIElement, expected: String) {
    // SwiftUI exposes the entire row as a switch; its center can be the label.
    toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.5)).tap()
    let changed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", expected), object: toggle)
    XCTAssertEqual(XCTWaiter.wait(for: [changed], timeout: 5), .completed)
  }

  @MainActor
  private func reveal(_ element: XCUIElement, in app: XCUIApplication) {
    for _ in 0 ..< 10 {
      if element.exists, element.isHittable,
         element.elementType != .switch || element.frame.maxY < app.frame.maxY - 40
      {
        return
      }
      app.swipeUp()
    }
    XCTAssertTrue(element.exists && element.isHittable)
  }

  @MainActor
  private func capture(_ name: String, largeText: Bool) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = "\(name) · \(largeText ? "Dark accessibility" : "Light")"
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
