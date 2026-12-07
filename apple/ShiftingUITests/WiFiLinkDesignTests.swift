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

/// Every state of the Wi-Fi link design, drawn by the app on sample data. With `SHIFTING_HOME_CAPTURE` set to a folder, each is
/// saved there for comparing with the design's frames.
final class WiFiLinkDesignTests: XCTestCase {
  /// Each state: its name, launch arguments, and words only it shows.
  private let states: [(String, [String], String)] = [
    ("macs", ["--ui-screen", "settings", "--ui-long-macs"], "Wi-Fi link"),
    ("macs-denied", ["--ui-screen", "settings", "--ui-long-macs", "--ui-link", "denied"], "iCloud · Local Network off"),
    ("mac-link", ["--ui-screen", "mac"], "Connected now · taps show right away"),
    ("mac-icloud", ["--ui-screen", "mac", "--ui-link", "icloud"], "iPhone is on cellular"),
    ("mac-asleep", ["--ui-screen", "mac", "--ui-link", "asleep"], "Taps wait in iCloud and send when the Mac wakes. Notifications still arrive."),
    ("mac-offline", ["--ui-screen", "mac-travel", "--ui-long-macs", "--ui-link", "offline"], "Not reachable"),
    ("explainer", ["--ui-screen", "pair", "--ui-link", "explainer"], "Faster on the same Wi-Fi"),
    ("mac-denied", ["--ui-screen", "mac", "--ui-link", "denied"], "Off in iOS Settings"),
    ("mac-looking", ["--ui-screen", "mac", "--ui-link", "looking"], "Looking for the Wi-Fi link"),
    ("mac-reconnecting", ["--ui-screen", "mac", "--ui-link", "reconnecting"], "Wi-Fi link lost · reconnecting"),
    ("sending", ["--ui-cards", "sending", "--ui-frozen"], "Through iCloud · usually 5–15 s"),
    ("task-queued", ["--ui-task", "queuedICloud"], "Queued · on its way through iCloud"),
  ]

  @MainActor
  func testEveryStateInLightAndDark() {
    for dark in [false, true] {
      for (name, arguments, text) in states {
        let app = XCUIApplication.scaled()
        app.launchArguments = ["--ui-sample", "-AppleICUForce24HourTime", "YES"] + arguments + (dark ? ["-AppleInterfaceStyle", "Dark", "--ui-dark"] : [])
        app.launch()
        let shown = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        if name == "task-queued" {
          // Its page first: swipes before it is drawn are spent on nothing, and the line further down is never reached.
          _ = app.buttons["More"].waitForExistence(timeout: 10)
          for _ in 0 ..< 8 where !shown.exists {
            app.swipeUp()
          }
        }
        XCTAssertTrue(shown.waitForExistence(timeout: 10), name)
        if let folder = ProcessInfo.processInfo.environment["SHIFTING_HOME_CAPTURE"] {
          let file = URL(fileURLWithPath: folder).appendingPathComponent("link-\(name)-\(dark ? "dark" : "light").png")
          try? XCUIScreen.main.screenshot().pngRepresentation.write(to: file)
        }
        app.terminate()
      }
    }
  }

  /// Home waiting on Travel Mac through iCloud: the saved list says when it was saved, the waiting row opens onto its steps, and
  /// the header's connection line opens the sheet, which says which way each Mac is reached; a failure offers Try again.
  @MainActor
  func testHomeSaysWhichWayAndWhereItsWaitIs() {
    var app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-wait", "waiting", "--ui-saved"]
    app.launch()
    let wait = app.buttons.matching(NSPredicate(format: "label == %@", "Waiting for Travel Mac to answer")).firstMatch
    XCTAssertTrue(wait.waitForExistence(timeout: 10))
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Saved 3 h")).firstMatch.exists)
    wait.tap()
    XCTAssertTrue(app.staticTexts["Send the request"].waitForExistence(timeout: 3))
    XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Through iCloud this takes about 35 s")).firstMatch.exists)
    let line = app.buttons["connectionLine"].firstMatch
    XCTAssertTrue(line.label.contains("Studio Mac, Wi-Fi link") && line.label.contains("Travel Mac, iCloud"), line.label)
    line.tap()
    XCTAssertTrue(app.staticTexts["Connection"].waitForExistence(timeout: 3))
    XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Answers in about 30 s")).firstMatch.exists)
    app.terminate()

    app = XCUIApplication()
    app.launchArguments = ["--ui-sample", "--ui-wait", "failed"]
    app.launch()
    XCTAssertTrue(app.buttons["Try again"].waitForExistence(timeout: 10))
    XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Couldn’t reach iCloud")).firstMatch.exists)
    app.terminate()
  }

  /// Not now leaves the phone on iCloud: the Mac's page then offers Turn on.
  @MainActor
  func testTheExplainerOffersContinueAndNotNow() {
    let app = XCUIApplication.scaled()
    app.launchArguments = ["--ui-sample", "--ui-screen", "pair", "--ui-link", "explainer"]
    app.launch()
    XCTAssertTrue(app.staticTexts["Paired with Studio Mac"].waitForExistence(timeout: 10))
    XCTAssertTrue(app.buttons["linkContinue"].waitForExistence(timeout: 5))
    app.buttons["Not now"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["Settings"].firstMatch.waitForExistence(timeout: 5))
  }
}
