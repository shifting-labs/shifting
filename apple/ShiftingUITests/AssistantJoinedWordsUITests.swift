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

/// Dictated words joining typed ones in every field: after a command, up to a Mac's longest message, and as drawn. Timers are held
/// until the test ends them, so a check that no countdown sends the words doesn't wait one out.
final class AssistantJoinedWordsUITests: AssistantTestCase {
  /// In every field, dictated words go after typed ones. They wait, past any countdown, and one tap on the field's own button sends
  /// them all as one real saved request.
  @MainActor
  func testDictatedWordsJoinTypedOnes() {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for field in talkFields {
      let app = openField(field, more: XCUIApplication.heldTimers)
      enterWords(app, field, "Typed words")
      holdToTalk(app, field)
      _ = waits(5) { fieldWords(app, field).exists && fieldWords(app, field).value as? String != "Typed words" }
      let joined = fieldWords(app, field).exists ? fieldWords(app, field).value as? String ?? "" : "no field"
      // Past any countdown.
      app.afterTimers()
      let waiting = sent(app)
      let kept = fieldWords(app, field).exists ? fieldWords(app, field).value as? String ?? "" : "no field"
      showFieldButtons(app, field)
      let button = app.buttons[field.send].firstMatch
      if button.waitForExistence(timeout: 3) {
        button.tapWhenStill()
      }
      _ = waits(10) { !sent(app).isEmpty }
      app.afterTimers()
      results[field.name] = "\(joined) · \(kept) · waiting [\(waiting)] · sent [\(sent(app))]"
      app.terminate()
    }
    let expected = "Typed words What needs me · Typed words What needs me · waiting [] · sent [Typed words What needs me]"
    XCTAssertEqual(results, Dictionary(uniqueKeysWithValues: talkFields.map { ($0.name, expected) }))
  }

  /// In each field that takes commands, one typed, or still being typed with its suggestions open, keeps every letter, with the dictated
  /// words after it. Nothing is chosen or sent until the person sends it, once, exactly as it reads. The fixture keeps the request, so
  /// no task or review starts.
  @MainActor
  func testDictatedWordsFollowATypedCommand() throws {
    continueAfterFailure = false
    let cases = ["Home", "Chat"].flatMap { name in ["@repo-app", "@repo-", "/contribute", "@dev", "@reviewer"].map { (name, $0) } } + [("New task", "/contribute")]
    var results: [String: String] = [:]
    for (name, command) in cases {
      let field = try XCTUnwrap(talkFields.first { $0.name == name })
      let app = openField(field, more: XCUIApplication.heldTimers)
      enterWords(app, field, command)
      holdToTalk(app, field)
      let all = "\(command) What needs me"
      _ = waits(5) { fieldWords(app, field).value as? String == all }
      // Past any countdown.
      app.afterTimers()
      let kept = fieldWords(app, field).value as? String ?? ""
      let waiting = sent(app)
      if command == "@repo-" {
        capture("Joined command · \(name)")
      }
      let button = app.buttons[field.send].firstMatch
      XCTAssertTrue(button.waitForExistence(timeout: 3), "\(name) \(command)")
      button.tapWhenStill()
      _ = waits(10) { !sent(app).isEmpty }
      app.afterTimers()
      results["\(name), \(command)"] = kept == all && waiting.isEmpty && sent(app) == all ? "as it reads, once" : "[\(kept)] waiting [\(waiting)] sent [\(sent(app))]"
      app.terminate()
    }
    XCTAssertEqual(results, results.mapValues { _ in "as it reads, once" })
    XCTAssertEqual(results.count, cases.count)
  }

  /// On Home and in a chat, dictated words join up to the longest message a Mac takes. One more letter, and what was typed stays
  /// exactly as it was, with a line saying why. Guiding a running reply, which isn't a message, they still join. Nothing is sent.
  @MainActor
  func testDictatedWordsJoinUpToAMacsLongestMessage() throws {
    continueAfterFailure = false
    // A space and "What needs me" are 14 of its 16384 units.
    let room = 16384 - 14
    var results: [String: String] = [:]
    for name in ["Home", "Chat", "Guiding"] {
      let field = try XCTUnwrap(talkFields.first { $0.name == (name == "Home" ? "Home" : "Chat") })
      for extra in name == "Guiding" ? [1] : [-1, 0, 1] {
        // Its "too long" line stays: with this many letters in the field, each look takes seconds on a busy machine.
        let app = openField(field, more: ["--ui-typed", "\(room + extra)", "--ui-toasts-stay"] + (name == "Guiding" ? ["--assistant-ui-replying"] : [])
          + XCUIApplication.heldTimers)
        XCTAssertTrue(waits(10) { (fieldWords(app, field).value as? String)?.count == room + extra }, "\(name) \(extra): the letters are there")
        // Send is named for what it does, once the chat's read says whether a reply runs.
        XCTAssertTrue(waits(20) { app.buttons["sendTyped"].firstMatch.label == (name == "Guiding" ? "Guide this reply" : "Send") }, name)
        holdToTalk(app, field)
        // Once the dictation is over its field is back, with the line if they didn't fit, else with them after its letters. A look at
        // the letters takes seconds on a busy machine, so they're read only once the field is back.
        let tooLong = app.staticTexts["This dictation is too long. Try a shorter message."]
        _ = waits(15) { fieldWords(app, field).exists }
        _ = waits(15, every: 1) { tooLong.exists || (fieldWords(app, field).value as? String)?.hasSuffix(" What needs me") == true }
        let long = tooLong.exists
        app.afterTimers()
        let words = fieldWords(app, field).value as? String ?? ""
        let letters = words.prefix { $0 == "a" }.count
        results["\(name) \(extra)"] = "\(letters)+\(words.dropFirst(letters)) · \(long ? "too long" : "fits") · sent [\(sent(app))]"
        app.terminate()
      }
    }
    var expected: [String: String] = [:]
    for name in ["Home", "Chat"] {
      for extra in [-1, 0] {
        expected["\(name) \(extra)"] = "\(room + extra)+ What needs me · fits · sent []"
      }
      expected["\(name) 1"] = "\(room + 1)+ · too long · sent []"
    }
    expected["Guiding 1"] = "\(room + 1)+ What needs me · fits · sent []"
    XCTAssertEqual(results, expected)
  }

  /// New task, Guide and own words with typed and dictated words together, in light, dark and at the largest text.
  @MainActor
  func testJoinedWordsScreenshots() {
    for (style, arguments) in [("light", []), ("dark", ["--ui-dark", "--assistant-ui-dark", "-AppleInterfaceStyle", "Dark"]),
                               ("largest text", ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])] as [(String, [String])]
    {
      for field in talkFields where ["New task", "Guide", "Own words"].contains(field.name) {
        let app = openField(field, more: arguments)
        enterWords(app, field, "Typed words")
        holdToTalk(app, field)
        _ = waits(5) { (fieldWords(app, field).value as? String)?.hasSuffix("What needs me") == true }
        _ = waits(1) { false }
        capture("Joined · \(field.name) · \(style)")
        XCTAssertEqual(fieldWords(app, field).value as? String, "Typed words What needs me", "\(field.name) \(style)")
        app.terminate()
      }
    }
  }
}
