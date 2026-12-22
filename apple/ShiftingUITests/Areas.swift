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

@MainActor
extension XCUIApplication {
  /// The round button a home folds its areas into; its value names the area showing.
  var areas: XCUIElement {
    buttons["areas"]
  }

  /// Switches to an area ("assistant", "chats", "work" or "settings") as a tap does: unfolds the areas, then picks one. The areas spring open,
  /// so the pick waits for its row to settle; a tap while it moves lands beside it and leaves the area as it was.
  func showArea(_ area: String) {
    let tab = buttons["tab-\(area)"]
    if !tab.exists {
      XCTAssertTrue(areas.waitForExistence(timeout: 10), "The areas button")
      areas.tapWhenStill()
      XCTAssertTrue(tab.waitForExistence(timeout: 3), "The areas unfold")
    }
    tab.tapWhenStill()
    let name = area.prefix(1).uppercased() + area.dropFirst()
    XCTAssertTrue(areas.waitForValue(startingWith: name, timeout: 5), "\(name) shows: \(areas.value as? String ?? "")")
  }
}
