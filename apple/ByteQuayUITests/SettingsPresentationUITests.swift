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
      app.launchArguments = ["--ui-design-capture"]
      if largeText {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
      }
      app.launch()
      XCTAssertTrue(app.buttons["enterPreview"].waitForExistence(timeout: 10))
      app.buttons["enterPreview"].tap()
      app.buttons["tab-settings"].tap()
      capture("Settings", largeText: largeText)
      reveal(app.buttons["settingsRepositories"], in: app)
      app.buttons["settingsRepositories"].tap()
      XCTAssertTrue(app.staticTexts["screenTitle"].waitForExistence(timeout: 5))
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
      let browse = app.buttons["browseRepositoryPullRequests"]
      reveal(browse, in: app)
      browse.tap()
      XCTAssertTrue(app.staticTexts["screenTitle"].waitForExistence(timeout: 5))
      XCTAssertEqual(app.staticTexts["screenTitle"].label, "Pull requests")
      XCTAssertEqual(app.buttons["macScope"].label, "Mac: Studio Mac")
      let matching = app.buttons.matching(NSPredicate(format: "label CONTAINS %@ AND label CONTAINS %@", "Keep filters while loading the next page", "#142")).firstMatch
      reveal(matching, in: app)
      XCTAssertTrue(matching.isHittable)
      XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Cache repository metadata between refreshes")).firstMatch.exists)
      capture("Repository pull requests", largeText: largeText)
      app.buttons["designBack"].tap()
      XCTAssertTrue(app.staticTexts["Hidden on this iPhone"].waitForExistence(timeout: 5))
      reveal(repository, in: app)
      repository.tap()
      reveal(visibility, in: app)
      XCTAssertEqual(visibility.value as? String, "0")
      setVisibility(visibility, expected: "1")
      app.buttons["Done"].tap()
      app.buttons["designBack"].tap()
      reveal(app.buttons["settingsCircles"], in: app)
      app.buttons["settingsCircles"].tap()
      XCTAssertTrue(app.staticTexts["screenTitle"].waitForExistence(timeout: 5))
      capture("Circles", largeText: largeText)
      let product = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Product")).firstMatch
      reveal(product, in: app)
      product.tap()
      XCTAssertTrue(app.staticTexts["screenTitle"].waitForExistence(timeout: 5))
      capture("Circle details", largeText: largeText)
      reveal(app.staticTexts["sam"], in: app)
      reveal(app.staticTexts["sample/app"], in: app)
      let show = app.buttons["showCirclePullRequests"]
      reveal(show, in: app)
      show.tap()
      XCTAssertTrue(app.staticTexts["screenTitle"].waitForExistence(timeout: 5))
      XCTAssertEqual(app.staticTexts["screenTitle"].label, "Pull requests")
      XCTAssertEqual(app.buttons["macScope"].label, "Mac: Studio Mac")
      capture("Circle pull requests", largeText: largeText)
      app.buttons["designBack"].tap()
      XCTAssertEqual(app.staticTexts["screenTitle"].label, "Circle")
      app.terminate()
    }
  }

  @MainActor
  func testStorageAndVoiceDetailsInLightAndDarkLargeText() {
    continueAfterFailure = false
    for largeText in [false, true] {
      let app = XCUIApplication()
      app.launchArguments = ["--ui-design-capture"]
      if largeText {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
      }
      app.launch()
      XCTAssertTrue(app.buttons["enterPreview"].waitForExistence(timeout: 10))
      app.buttons["enterPreview"].tap()
      app.buttons["tab-settings"].tap()
      let storage = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Synced storage")).firstMatch
      reveal(storage, in: app)
      storage.tap()
      XCTAssertTrue(app.staticTexts["screenTitle"].waitForExistence(timeout: 5))
      XCTAssertEqual(app.staticTexts["screenTitle"].label, "Synced storage")
      XCTAssertEqual(app.staticTexts["storageUsage"].label, "Sample preview · Usage not checked")
      XCTAssertFalse(app.descendants(matching: .any)["storageUsageProgress"].exists)
      capture("Synced storage", largeText: largeText)
      let retention = app.buttons["storageRetention"]
      reveal(retention, in: app)
      XCTAssertEqual(retention.value as? String, "Collapsed")
      retention.tap()
      XCTAssertEqual(retention.value as? String, "Expanded")
      reveal(app.staticTexts["Pairing requests"], in: app)
      capture("Storage retention", largeText: largeText)
      reveal(app.staticTexts["24 hours · 8 MiB maximum"], in: app)
      app.buttons["designBack"].tap()
      XCTAssertEqual(app.staticTexts["screenTitle"].label, "Settings")
      reveal(app.buttons["settingsVoice"], in: app)
      app.buttons["settingsVoice"].tap()
      XCTAssertTrue(app.staticTexts["screenTitle"].waitForExistence(timeout: 5))
      XCTAssertEqual(app.staticTexts["screenTitle"].label, "Voice")
      XCTAssertTrue(app.staticTexts["Dictation language"].exists)
      capture("Voice", largeText: largeText)
      reveal(app.staticTexts["Read replies aloud"], in: app)
      XCTAssertEqual(app.switches.count, 0)
      capture("Voice playback instructions", largeText: largeText)
      reveal(app.staticTexts["Recordings and partial transcripts are not stored in iCloud."], in: app)
      app.buttons["designBack"].tap()
      XCTAssertEqual(app.staticTexts["screenTitle"].label, "Settings")
      XCTAssertTrue(app.buttons["tab-settings"].exists)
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
