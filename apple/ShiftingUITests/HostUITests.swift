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

/// The Cloud host on the sample (`--ui-host`): its own card at the top of Computers opens its page, the first Add shows what moves before
/// GitHub's repositories, a private repository's Add waits for the switch that names it, and its tasks name it after its mark.
final class HostUITests: XCTestCase {
  @MainActor
  func testTheHostOpensFromComputersAndAPrivateRepositoryWaitsForItsSwitch() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-host", "--ui-screen", "settings"]
    app.launch()
    let card = app.buttons["cloudHost"]
    XCTAssertTrue(card.waitForExistence(timeout: 10))
    card.tapWhenStill()
    XCTAssertTrue(app.staticTexts["owner/site-notes"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.staticTexts["Private · example-org · 1 task running"].exists)
    XCTAssertFalse(app.buttons["Remove example-org/site-api"].isEnabled, "A repository with a task running there can't be removed")
    XCTAssertTrue(app.buttons["Remove owner/site-notes"].isEnabled)
    capture("Cloud host's page")
    app.buttons["addRepository"].tapWhenStill()
    // What moves comes once on this iPhone, before its first repository.
    let repository = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "example-org/site-api")).firstMatch
    let next = app.buttons["Continue"]
    XCTAssertTrue(waits(5) { next.exists || repository.exists })
    if next.exists {
      XCTAssertTrue(app.staticTexts["What the host keeps"].exists)
      next.tapWhenStill()
    }
    XCTAssertTrue(repository.waitForExistence(timeout: 5))
    repository.tapWhenStill()
    let add = app.buttons["Add to Cloud host"]
    XCTAssertTrue(add.waitForExistence(timeout: 5))
    XCTAssertFalse(add.isEnabled, "Add waits for the switch")
    XCTAssertTrue(app.staticTexts["This repository belongs to example-org. Check that example-org allows copying its code to shifting.example.com."].exists)
    // The switch is the page's last row, above the pinned Add.
    app.swipeUp()
    let confirm = app.switches["Copy example-org/site-api to the host"]
    XCTAssertTrue(confirm.waitForExistence(timeout: 3))
    confirm.tapWhenStill()
    XCTAssertTrue(waits(3) { add.isEnabled })
    capture("A private repository, confirmed")
  }

  @MainActor
  func testTheHostsTasksNameItAfterItsMark() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-host", "--ui-screen", "tasks"]
    app.launch()
    // A row reads its parts in turn: the title, its computer, then its line.
    let row = app.buttons.matching(NSPredicate(format: "label CONTAINS %@ AND label CONTAINS %@", "Run the tests before the release", "Cloud host")).firstMatch
    XCTAssertTrue(row.waitForExistence(timeout: 10))
    XCTAssertTrue(row.label.contains("Waiting for your approval"), row.label)
    let mac = app.buttons.matching(NSPredicate(format: "label CONTAINS %@ AND label CONTAINS %@", "Write the v3 migration guide", "Studio Mac")).firstMatch
    XCTAssertTrue(mac.exists, "A Mac's task names its Mac beside the host")
    capture("Tasks on the Cloud host and the Macs")
  }

  @MainActor
  private func capture(_ name: String) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
