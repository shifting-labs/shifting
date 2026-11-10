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
  func testPreviewNavigationAndExit() {
    let app = XCUIApplication()
    app.launch()
    XCTAssertTrue(app.buttons["enterPreview"].waitForExistence(timeout: 10))
    capture("Unpaired")
    app.buttons["enterPreview"].tap()
    XCTAssertTrue(app.buttons["exitPreview"].waitForExistence(timeout: 5))
    capture("Assistant")

    app.tabBars.buttons["Work"].tap()
    XCTAssertTrue(app.segmentedControls.buttons["Tasks"].exists)
    app.segmentedControls.buttons["Work items"].tap()
    XCTAssertTrue(app.staticTexts["Work"].firstMatch.exists)
    capture("Work items")

    app.tabBars.buttons["Pull requests"].tap()
    XCTAssertTrue(app.buttons["Recent"].waitForExistence(timeout: 5))
    capture("Recent pull requests")

    app.tabBars.buttons["Settings"].tap()
    app.buttons["settingsCircles"].tap()
    XCTAssertTrue(app.navigationBars["Circles"].waitForExistence(timeout: 5))
    capture("Circles")
    app.buttons["exitPreview"].tap()
    XCTAssertTrue(app.navigationBars["Settings"].waitForExistence(timeout: 5))
    XCTAssertFalse(app.staticTexts["Studio Mac"].exists)
    app.tabBars.buttons["Assistant"].tap()
    XCTAssertTrue(app.buttons["enterPreview"].waitForExistence(timeout: 5))
  }

  @MainActor
  func testComposerPreservesDraftWhenChangingMac() {
    let app = XCUIApplication()
    app.launch()
    app.buttons["enterPreview"].tap()
    app.buttons["macScope"].tap()
    app.collectionViews.buttons["Studio Mac"].tap()
    let editor = app.textViews["assistantDraft"]
    XCTAssertTrue(editor.waitForExistence(timeout: 5))
    editor.tap()
    editor.typeText("Keep this draft with Studio Mac")
    app.buttons["macScope"].tap()
    app.collectionViews.buttons["Travel Mac"].tap()
    XCTAssertEqual(editor.value as? String ?? "", "")
    app.buttons["macScope"].tap()
    app.collectionViews.buttons["Studio Mac"].tap()
    XCTAssertEqual(editor.value as? String, "Keep this draft with Studio Mac")
  }

  @MainActor
  func testRecentFiltersAndHistoryClear() {
    let app = XCUIApplication()
    app.launch()
    app.buttons["enterPreview"].tap()
    app.tabBars.buttons["Pull requests"].tap()
    XCTAssertTrue(app.buttons["Recent"].waitForExistence(timeout: 5))
    app.buttons["Manage"].tap()
    XCTAssertTrue(app.navigationBars["Recent history"].waitForExistence(timeout: 5))
    app.buttons["Clear recent history"].tap()
    app.buttons["Clear history"].tap()
    app.navigationBars.buttons.element(boundBy: 0).tap()
    XCTAssertTrue(app.staticTexts["No recent pull requests"].waitForExistence(timeout: 5))
    app.buttons["Review requested"].tap()
    XCTAssertFalse(app.staticTexts["No matching pull requests"].exists)
  }

  @MainActor
  func testUnsignedCloudConnectionAndPreviewIsolation() {
    let app = XCUIApplication()
    app.launch()
    app.tabBars.buttons["Settings"].tap()
    XCTAssertTrue(app.navigationBars["Settings"].waitForExistence(timeout: 5))

    reveal(app.staticTexts["iCloud checking is unavailable in this build."], in: app)
    XCTAssertTrue(app.staticTexts["Not checked"].exists)
    let checkButton = app.buttons["checkCloudConnection"]
    XCTAssertTrue(checkButton.exists)
    XCTAssertFalse(checkButton.isEnabled)
    XCTAssertFalse(app.staticTexts["Connection verified"].exists)
    capture("iCloud connection unavailable in unsigned build")

    app.tabBars.buttons["Assistant"].tap()
    XCTAssertTrue(app.buttons["enterPreview"].waitForExistence(timeout: 5))
    app.buttons["enterPreview"].tap()
    app.tabBars.buttons["Settings"].tap()
    reveal(app.staticTexts["Exit preview to check your iCloud connection. Sample data is never uploaded."], in: app)
    XCTAssertTrue(app.staticTexts["Sample preview"].exists)
    XCTAssertFalse(checkButton.exists)
    capture("Sample preview isolates iCloud connection")
  }

  @MainActor
  func testUnsignedPairingInDarkModeWithLargeText() {
    let app = XCUIApplication()
    app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]
    app.launch()
    app.tabBars.buttons["Settings"].tap()
    app.buttons["pairMac"].tap()
    XCTAssertTrue(app.navigationBars["Pair a Mac"].waitForExistence(timeout: 5))
    reveal(app.staticTexts["iCloud pairing is not available in this build."], in: app)
    XCTAssertFalse(app.textFields["pairingCode"].exists)
    XCTAssertFalse(app.buttons["requestPairing"].exists)
    capture("Pairing unavailable · Dark · Large text")
  }

  @MainActor
  func testPairingInvitationCanBeTypedInEnabledBuild() throws {
    let app = XCUIApplication()
    app.launch()
    app.tabBars.buttons["Settings"].tap()
    app.buttons["pairMac"].tap()
    let code = app.textFields["pairingCode"]
    guard code.waitForExistence(timeout: 3) else {
      throw XCTSkip("Typing an invitation requires a signed CloudKit-enabled build; unsigned pairing stays unavailable.")
    }
    let request = app.buttons["requestPairing"]
    XCTAssertFalse(request.isEnabled)
    code.tap()
    code.typeText("bytequay-pair:v1:sample")
    XCTAssertTrue(request.isEnabled)
    capture("Invitation code editing")
  }

  @MainActor
  private func reveal(_ element: XCUIElement, in app: XCUIApplication) {
    for _ in 0 ..< 8 {
      if element.exists, element.isHittable {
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
