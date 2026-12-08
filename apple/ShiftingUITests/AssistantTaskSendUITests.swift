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

/// How a message leaves Guide and Continue: the field while it is on its way, once it went or failed, and Cancel.
final class AssistantTaskSendUITests: AssistantTestCase {
  /// A message sent from Guide or Continue keeps its field open while it's on its way, also when the keyboard closes over the field,
  /// which is empty by then. One that fails is there again, word for word.
  @MainActor
  func testAFieldStaysOpenUntilItsFailedMessageIsBack() {
    XCTAssertEqual(sentThenKeyboardClosed("fails"), expected { "open, sent [] · then \($0), sent []" })
  }

  /// Once its message went, the field closes, and one request was saved.
  @MainActor
  func testAFieldClosesOnceItsMessageWent() {
    XCTAssertEqual(sentThenKeyboardClosed("slow"), expected { "open, sent [] · then closed, sent [\($0)]" })
  }

  /// Cancel closes a field while its message is on its way. That goes or fails as it would have, and the field stays closed.
  @MainActor
  func testCancelClosesAFieldWhileItsMessageIsOnItsWay() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for (scenario, label) in taskFields {
      for sends in ["slow", "fails"] {
        let app = openTaskField(scenario, label, delay: 12, more: ["--assistant-ui-sends", sends] + XCUIApplication.heldTimers)
        type("Typed words", app, label)
        sendFromField(app, label)
        app.buttons["Cancel"].firstMatch.tapWhenStill()
        XCTAssertTrue(app.buttons["holdToTalk"].firstMatch.waitForNonExistence(timeout: 2), "\(label) \(sends)")
        let early = sent(app)
        // The send goes or fails as it would have.
        app.endTimers()
        if sends == "slow" {
          _ = waits(10) { !sent(app).isEmpty }
        }
        app.afterTimers()
        results["\(label), \(sends)"] = "sent [\(early)] · then \(app.buttons["holdToTalk"].exists ? "open" : "closed"), sent [\(sent(app))]"
        app.terminate()
      }
    }
    var expected: [String: String] = [:]
    for (_, label) in taskFields {
      expected["\(label), slow"] = "sent [] · then closed, sent [Typed words]"
      expected["\(label), fails"] = "sent [] · then closed, sent []"
    }
    XCTAssertEqual(results, expected)
  }
}
