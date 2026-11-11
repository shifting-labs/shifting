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

final class PullRequestBrowsingUITests: XCTestCase {
  @MainActor
  func testSearchAndOpenPullRequestInLightAndDarkLargeText() {
    continueAfterFailure = false
    for largeText in [false, true] {
      let app = XCUIApplication()
      app.launchArguments = ["--ui-design-capture"]
      if largeText {
        app.launchArguments += ["--ui-dark", "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
      }
      app.launch()
      XCTAssertTrue(app.buttons["enterPreview"].waitForExistence(timeout: 10))
      app.buttons["enterPreview"].tap()
      app.buttons["tab-pullRequests"].tap()
      let search = app.textFields["pullRequestSearch"]
      XCTAssertTrue(search.waitForExistence(timeout: 5))
      capture(largeText ? "PR browsing · Dark · Accessibility XXXL" : "PR browsing · Light")
      search.tap()
      search.typeText("#142")
      XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
      capture(largeText ? "PR search keyboard · Dark · Accessibility XXXL" : "PR search keyboard · Light")
      search.typeText("\n")
      let dismissed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: app.keyboards.firstMatch)
      XCTAssertEqual(XCTWaiter.wait(for: [dismissed], timeout: 5), .completed)
      let matching = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Keep filters while loading the next page")).firstMatch
      reveal(matching, in: app)
      XCTAssertTrue(matching.isHittable)
      XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Cache repository metadata between refreshes")).firstMatch.exists)
      capture(largeText ? "PR search result · Dark · Accessibility XXXL" : "PR search result · Light")
      matching.tap()
      XCTAssertTrue(app.staticTexts["screenTitle"].waitForExistence(timeout: 5))
      XCTAssertEqual(app.staticTexts["screenTitle"].label, "#142")
      capture(largeText ? "PR detail actions · Dark · Accessibility XXXL" : "PR detail actions · Light")
      selectTab("Checks", in: app)
      XCTAssertTrue(app.staticTexts["This preview includes the checks summary. Connect a Mac to load individual checks."].waitForExistence(timeout: 5))
      capture(largeText ? "PR checks · Dark · Accessibility XXXL" : "PR checks · Light")
      selectTab("Discussion", in: app)
      XCTAssertTrue(app.staticTexts["Detail not loaded in this preview. Connected Macs provide requested PR detail without syncing task logs."].waitForExistence(timeout: 5))
      selectTab("Files", in: app)
      XCTAssertTrue(app.staticTexts["Changed files"].waitForExistence(timeout: 5))
      capture(largeText ? "PR files · Dark · Accessibility XXXL" : "PR files · Light")
      selectTab("Overview", in: app)
      let review = app.buttons["Start private review"]
      XCTAssertTrue(review.isHittable)
      review.tap()
      XCTAssertTrue(app.navigationBars["Start private review"].waitForExistence(timeout: 5))
      reveal(app.staticTexts["Preview only"], in: app)
      XCTAssertTrue(app.staticTexts["No request will be sent. Connect a Mac to perform this action when remote access is available."].exists)
      capture(largeText ? "PR review preview confirmation · Dark · Accessibility XXXL" : "PR review preview confirmation · Light")
      app.buttons["Done"].tap()
      XCTAssertTrue(app.staticTexts["screenTitle"].waitForExistence(timeout: 5))
      XCTAssertEqual(app.staticTexts["screenTitle"].label, "#142")
      app.buttons["designBack"].tap()
      let clear = app.buttons["Clear search"]
      for _ in 0 ..< 10 where !clear.isHittable {
        app.swipeDown()
      }
      XCTAssertTrue(clear.isHittable)
      clear.tap()
      let restored = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Cache repository metadata between refreshes")).firstMatch
      reveal(restored, in: app)
      XCTAssertTrue(restored.isHittable)
      app.terminate()
    }
  }

  @MainActor
  private func selectTab(_ title: String, in app: XCUIApplication) {
    let tabs = app.scrollViews["prDetailTabs"]
    XCTAssertTrue(tabs.waitForExistence(timeout: 5))
    let header = app.otherElements["detailHeader"]
    XCTAssertTrue(header.waitForExistence(timeout: 5))
    let top = header.frame.maxY + 8
    let bottom = app.buttons["Start private review"].frame.minY - 16
    XCTAssertGreaterThan(bottom - top, tabs.frame.height + 48)
    let origin = app.coordinate(withNormalizedOffset: .zero)
    let center = (top + bottom) / 2
    // Keep both gesture endpoints below the full header, including its scaled subtitle.
    for _ in 0 ..< 8 {
      if tabs.frame.minY >= top, tabs.frame.maxY <= bottom {
        break
      }
      let delta = tabs.frame.midY - center
      let distance = min(abs(delta), (bottom - top) * 0.6)
      let startY = center + (delta > 0 ? distance / 2 : -distance / 2)
      let endY = center + (delta > 0 ? -distance / 2 : distance / 2)
      let start = origin.withOffset(CGVector(dx: app.frame.midX, dy: startY))
      let end = origin.withOffset(CGVector(dx: app.frame.midX, dy: endY))
      start.press(forDuration: 0.1, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 0.2)
    }
    XCTAssertGreaterThanOrEqual(tabs.frame.minY, top)
    XCTAssertLessThanOrEqual(tabs.frame.maxY, bottom)
    let button = app.buttons["prTab\(title)"]
    for _ in 0 ..< 5 where !button.isHittable {
      if button.frame.midX < tabs.frame.midX {
        tabs.swipeRight()
      } else {
        tabs.swipeLeft()
      }
    }
    XCTAssertTrue(button.isHittable)
    button.tap()
    XCTAssertTrue(button.isSelected)
    XCTAssertGreaterThanOrEqual(button.frame.minY, top)
    XCTAssertLessThanOrEqual(button.frame.maxY, bottom)
  }

  @MainActor
  private func reveal(_ element: XCUIElement, in app: XCUIApplication) {
    for _ in 0 ..< 12 {
      if element.exists, element.isHittable {
        return
      }
      app.swipeUp()
    }
    XCTAssertTrue(element.exists && element.isHittable)
  }

  @MainActor
  private func capture(_ name: String) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
