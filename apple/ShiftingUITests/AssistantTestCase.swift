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

/// What the Assistant's UI tests share: their fields, their sample apps, and how they talk, type and send. It has no tests of
/// its own; its subclasses split them by area, so parallel runs can share them out.
class AssistantTestCase: XCTestCase {
  let darkLarge = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL", "-AppleInterfaceStyle", "Dark", "--ui-dark"]

  /// How a message leaves Guide or Continue, and its words. The keyboard is closed as it goes, and but for one dictated message it
  /// opens and closes again before that is sent.
  let sendWays = [("typed", "Typed words"), ("dictated", "What needs me"), ("dictated, then typing", "What needs me"), ("both", "Typed words What needs me")]

  /// How Guide and Continue each are while a message is on its way and the keyboard closed, and once that's over. Each message is
  /// held on its way until that's been looked at, however long the steps before take.
  @MainActor
  func sentThenKeyboardClosed(_ sends: String) -> [String: String] {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for (scenario, label) in taskFields {
      for (way, words) in sendWays {
        let name = "\(label), \(way)"
        let held = UUID().uuidString
        let app = openTaskField(scenario, label, delay: 3, more: ["--assistant-ui-sends", sends, "--assistant-ui-release", held] + XCUIApplication.heldTimers)
        if way.hasPrefix("dictated") {
          holdInTaskField(app, label)
          XCTAssertTrue(app.staticTexts[words].waitForExistence(timeout: 10), name)
          app.endTimers()
          XCTAssertTrue(waits(5) { !app.staticTexts[words].exists && taskWords(app).exists }, "\(name): its countdown ended")
        } else {
          type("Typed words", app, label)
          if way == "both" {
            holdInTaskField(app, label)
            XCTAssertTrue(waits(5) { taskWords(app).exists && taskWords(app).value as? String == words }, "\(name): joined")
          }
          sendFromField(app, label)
        }
        if way != "dictated" {
          XCTAssertTrue(waits(3) { taskWords(app).value as? String != words }, "\(name): its words left the field")
          taskWords(app).tapWhenStill()
          XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 3), name)
          app.hideKeyboard()
        }
        // Still on its way: not saved, and its words aren't back.
        let open = app.buttons["holdToTalk"].waitForExistence(timeout: 5)
        let back = open && taskWords(app).value as? String == words
        let during = "\(open ? "open" : "closed")\(back ? " with its words" : ""), sent [\(sent(app))]"
        letGo(held)
        // Until it went and its field closed, or it failed and its words are back; then a moment more for anything after that.
        _ = waits(10) { !app.buttons["holdToTalk"].exists || (try? taskWords(app).snapshot())?.value as? String == words }
        app.afterTimers()
        let after = app.buttons["holdToTalk"].exists ? taskWords(app).value as? String ?? "" : "closed"
        results[name] = "\(during) · then \(after), sent [\(sent(app))]"
        app.terminate()
      }
    }
    return results
  }

  /// What every way of sending comes to, for its words.
  func expected(_ outcome: (String) -> String) -> [String: String] {
    var all: [String: String] = [:]
    for (_, label) in taskFields {
      for (way, words) in sendWays {
        all["\(label), \(way)"] = outcome(words)
      }
    }
    return all
  }

  /// What Guide and Continue each sent after `leave`, with words counting down, once their countdowns would have ended.
  @MainActor
  func heardThenLeft(_ leave: (XCUIApplication) -> Void) -> [String: String] {
    continueAfterFailure = false
    var results: [String: String] = [:]
    for (scenario, label) in taskFields {
      let app = openTaskField(scenario, label, delay: 8, more: XCUIApplication.heldTimers)
      holdInTaskField(app, label)
      XCTAssertTrue(app.staticTexts["What needs me"].waitForExistence(timeout: 10), label)
      leave(app)
      app.afterTimers()
      results[label] = sent(app)
      app.terminate()
    }
    return results
  }

  /// A task's page, whose message box isn't one of the fields dictated words join.
  let taskPage = TalkField(name: "Task page", scenario: "guide", send: "sendTyped")

  /// A field that talks, in the fixture's `scenario`: its button's label, and its panel's.
  struct TalkField {
    let name: String
    let scenario: String
    let send: String
    var now = "Send"
  }

  let talkFields = [
    TalkField(name: "New task", scenario: "fields", send: "Start on Fixture Mac", now: "Start"),
    TalkField(name: "Own words", scenario: "question", send: "sendTyped", now: "Answer"),
    TalkField(name: "Home", scenario: "fields", send: "sendTyped"),
    TalkField(name: "Chat", scenario: "fields", send: "sendTyped"),
    TalkField(name: "Guide", scenario: "guide", send: "sendTyped"),
    TalkField(name: "Continue", scenario: "continue", send: "sendTyped"),
  ]

  @MainActor
  func openField(_ field: TalkField, delay: Int = 4, voice: String = "ready", more: [String] = []) -> XCUIApplication {
    if field.name == "Task page" {
      let app = openTaskField(field.scenario, nil, delay: delay, voice: voice, more: more)
      // The chat's only task: the whole card is its button on Slate, else only its chevron, "Open task".
      app.buttons.matching(NSPredicate(format: "label CONTAINS %@ OR label == %@", "Improve repository cache", "Open task")).firstMatch.tapWhenStill()
      XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Back to")).firstMatch.waitForExistence(timeout: 10))
      XCTAssertTrue(homeField(app).waitForExistence(timeout: 10))
      return app
    }
    if field.name == "Own words" {
      // In its conversation, as Home's cards don't take own words.
      let app = openTaskField(field.scenario, nil, delay: delay, voice: voice, more: more)
      openContext(app, field.name)
      // At the largest text the opened Context leaves it under the page's top bar, which reaches about 60 points below its Back
      // button and would take the tap: the page is dragged down first.
      let answer = app.buttons["Answer in your own words"].firstMatch
      let back = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Back to")).firstMatch
      // Context opens with an animation, and a frame read while it runs isn't where the button stops.
      answer.waitUntilStill()
      if answer.exists, back.exists, answer.frame.midY < back.frame.maxY + 60 {
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        start.press(forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: 250)), withVelocity: .slow, thenHoldForDuration: 0.3)
      }
      answer.tapWhenStill()
      XCTAssertTrue(fieldWords(app, field).waitForExistence(timeout: 10), field.name)
      return app
    }
    if field.scenario != "fields" {
      return openTaskField(field.scenario, field.name == "Guide" ? "Guide" : "Continue this work", delay: delay, voice: voice, more: more)
    }
    let app = launch(["--assistant-ui-fixture", field.scenario, "--ui-voice", voice, "-talkDelay", "<integer>\(delay)</integer>"] + more)
    XCTAssertTrue(app.buttons["Chats"].firstMatch.waitForExistence(timeout: 15), field.name)
    switch field.name {
    case "New task":
      app.buttons["New task, attach, choose Mac"].firstMatch.tapWhenStill()
      app.buttons["New task"].firstMatch.tapWhenStill()
      // Its repository is read from the Mac first.
      XCTAssertTrue(app.buttons["sample/app"].firstMatch.waitForExistence(timeout: 20), field.name)
    case "Chat":
      openChat(app, ready: app.staticTexts["What should I work on next?"], field.name)
    default: break
    }
    XCTAssertTrue(fieldWords(app, field).waitForExistence(timeout: 10), field.name)
    return app
  }

  @MainActor
  func enterWords(_ app: XCUIApplication, _ field: TalkField, _ words: String) {
    fieldWords(app, field).typeWhenFocused(words)
  }

  @MainActor
  func fieldWords(_ app: XCUIApplication, _ field: TalkField) -> XCUIElement {
    switch field.name {
    case "New task": app.textInput("Prompt")
    case "Home", "Chat", "Task page": homeField(app)
    default: taskWords(app)
    }
  }

  /// Scrolls the buttons of a field in a chat's card out from under the chat's message.
  @MainActor
  func showFieldButtons(_ app: XCUIApplication, _ field: TalkField) {
    if field.scenario != "fields", field.name != "Task page" {
      showTaskButtons(app, field.name)
    }
  }

  /// Holds to talk in `field`. A message box is held itself, which takes its keyboard closed. Whatever is held is still first: a
  /// finger that moves with a page still scrolling for the keyboard is a scroll, not a hold.
  @MainActor
  func holdToTalk(_ app: XCUIApplication, _ field: TalkField, slide: CGVector = CGVector(dx: 3, dy: 0)) {
    let finger: XCUICoordinate
    if ["Home", "Chat", "Task page"].contains(field.name) {
      if app.keyboards.firstMatch.exists {
        app.hideKeyboard()
      }
      homeField(app).waitUntilStill()
      finger = homeField(app).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    } else {
      showFieldButtons(app, field)
      let talk = app.buttons["holdToTalk"].firstMatch
      XCTAssertTrue(talk.waitForExistence(timeout: 5), field.name)
      // At the largest text New task's button sits under the keyboard, where a press types: its sheet is scrolled up to it.
      let keyboard = app.keyboards.firstMatch
      for _ in 0 ..< 3 where keyboard.exists && talk.frame.maxY > keyboard.frame.minY {
        let above = fieldWords(app, field).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0)).withOffset(CGVector(dx: 0, dy: -20))
        above.press(forDuration: 0.05, thenDragTo: above.withOffset(CGVector(dx: 0, dy: -200)), withVelocity: .slow, thenHoldForDuration: 0.3)
      }
      talk.waitUntilStill()
      finger = talk.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    }
    // "Hold to talk" sits over a message box's middle, so a second hold is beside it.
    let box = ["Home", "Chat", "Task page"].contains(field.name)
    finger.holdToTalk(in: app, slide: slide, again: box ? homeField(app).coordinate(withNormalizedOffset: CGVector(dx: 0.15, dy: 0.5)) : nil)
  }

  let taskFields = [("guide", "Guide"), ("continue", "Continue this work")]

  /// Guide or Continue, open in the conversation of a paired phone.
  @MainActor
  func openTaskField(_ scenario: String, _ label: String?, delay: Int, voice: String = "ready", more: [String] = []) -> XCUIApplication {
    let app = launch(["--assistant-ui-fixture", scenario, "--ui-voice", voice, "-talkDelay", "<integer>\(delay)</integer>"] + more)
    XCTAssertTrue(app.buttons["Chats"].firstMatch.waitForExistence(timeout: 15), scenario)
    // A waiting task's question has no Guide: its card's Context, which opens its own words, says the chat is there.
    let ready = label.map { app.buttons[$0].firstMatch } ?? (scenario == "question" ? chatContext(app) : app.buttons["Guide"].firstMatch)
    openChat(app, ready: ready, label ?? scenario)
    if label != nil {
      ready.tapWhenStill()
    }
    return app
  }

  @MainActor
  func type(_ words: String, _ app: XCUIApplication, _ label: String) {
    let field = taskWords(app)
    XCTAssertTrue(field.waitForExistence(timeout: 5), label)
    field.typeWhenFocused(words)
  }

  /// Guide's or Continue's own words, not the chat's message below them.
  @MainActor
  func taskWords(_ app: XCUIApplication) -> XCUIElement {
    app.textInput(NSPredicate(format: "label != %@", "Message, or press and hold to talk"))
  }

  /// Empties Guide's or Continue's field, from its end.
  @MainActor
  func emptyField(_ app: XCUIApplication) {
    taskWords(app).coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.25)).tap()
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
    let count = (taskWords(app).value as? String ?? "").count
    taskWords(app).typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: count))
  }

  /// XCTest's own tap fails on a button that's off.
  @MainActor
  func tapMiddle(_ element: XCUIElement) {
    element.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
  }

  /// The paired phone's `name` field, not yet typed in. Own words' Mac is asleep, so its question stays.
  @MainActor
  func openForSendKey(_ name: String, _ more: [String]) -> XCUIApplication {
    switch name {
    case "Guide": return openTaskField("guide", "Guide", delay: 12, more: more)
    case "Continue": return openTaskField("continue", "Continue this work", delay: 12, more: more)
    default: break
    }
    let scenario = name == "Own words" ? "question" : name == "Task page" ? "continue" : "guide"
    let app = launch(["--assistant-ui-fixture", scenario] + more + (name == "Own words" ? ["--assistant-ui-asleep"] : []))
    XCTAssertTrue(app.buttons["Chats"].firstMatch.waitForExistence(timeout: 15), name)
    if name == "Home" {
      return app
    }
    // The chat's only task: the whole card is its button on Slate, else only its chevron, "Open task".
    let task = app.buttons.matching(NSPredicate(format: "label CONTAINS %@ OR label == %@", "Improve repository cache", "Open task")).firstMatch
    openChat(app, ready: name == "Own words" ? chatContext(app) : name == "Task page" ? task : app.buttons["Guide"].firstMatch, name)
    if name == "Task page" {
      task.tapWhenStill()
      XCTAssertTrue(app.staticTexts["The stored result is ready for review."].firstMatch.waitForExistence(timeout: 10), name)
    } else if name == "Own words" {
      openOwnWords(app, name)
    }
    return app
  }

  /// Opens Chats. On a crawling machine a tap can land before the page takes it, which leaves the button there to tap again.
  @MainActor
  func openChats(_ app: XCUIApplication) {
    let chats = app.buttons["Chats"].firstMatch
    let list = app.buttons["New chat"].firstMatch
    chats.tapWhenStill()
    if !list.waitForExistence(timeout: 10), chats.exists, chats.isHittable {
      chats.tapWhenStill()
    }
    XCTAssertTrue(list.waitForExistence(timeout: 10), "Chats opened")
  }

  /// Opens the example chat from Chats and waits for `ready`, something only that chat shows; its row, like Chats, is tapped again
  /// if the tap didn't take.
  @MainActor
  func openChat(_ app: XCUIApplication, ready: XCUIElement, _ label: String) {
    let chat = app.buttons["Example conversation, Fixture Mac"].firstMatch
    openChats(app)
    chat.tapWhenStill()
    if !ready.waitForExistence(timeout: 20), chat.exists, chat.isHittable {
      chat.tapWhenStill()
    }
    XCTAssertTrue(ready.waitForExistence(timeout: 20), label)
  }

  /// The Context of the question's card in its chat or on its task's page. Home's card has one too, ending in Read, until the page
  /// opening over Home covers it.
  @MainActor
  func chatContext(_ app: XCUIApplication) -> XCUIElement {
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@ AND NOT label ENDSWITH %@", "Context", ", Read")).firstMatch
  }

  /// Opens own words in its question's Context. A card still coming back from a failed answer can be drawn again, closed, after a
  /// tap opened it: Context is opened, by its own state, until its button or its open field shows.
  @MainActor
  func openOwnWords(_ app: XCUIApplication, _ label: String) {
    let open = app.buttons["Answer in your own words"].firstMatch
    let talk = app.buttons["holdToTalk"].firstMatch
    openContext(app, label)
    if !talk.exists {
      open.tapWhenStill()
    }
    XCTAssertTrue(talk.waitForExistence(timeout: 5), label)
  }

  /// Opens the question card's Context until its "Answer in your own words" (or own words already open) shows. A card redrawn as the
  /// chat loads can draw Context closed again after a tap, so it is opened by its state, up to three times.
  @MainActor
  func openContext(_ app: XCUIApplication, _ label: String) {
    let open = app.buttons["Answer in your own words"].firstMatch
    let talk = app.buttons["holdToTalk"].firstMatch
    let context = chatContext(app)
    XCTAssertTrue(context.waitForExistence(timeout: 20), label)
    for _ in 0 ..< 3 where !open.exists && !talk.exists {
      context.waitUntilStill()
      if context.value as? String != "Expanded" {
        context.tap()
      }
      _ = waits(5) { open.exists || talk.exists }
    }
  }

  /// Closes the keyboard, which the chat's message would keep over Guide's or Continue's buttons, and taps the field's Send.
  @MainActor
  func sendFromField(_ app: XCUIApplication, _ label: String) {
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), label)
    app.hideKeyboard()
    showTaskButtons(app, label)
    app.buttons["sendTyped"].firstMatch.tapWhenStill()
  }

  /// Holds Guide's or Continue's Hold to talk, once it is still, as a finger that moves a little does.
  @MainActor
  func holdInTaskField(_ app: XCUIApplication, _ label: String) {
    showTaskButtons(app, label)
    app.buttons["holdToTalk"].firstMatch.waitUntilStill()
    app.buttons["holdToTalk"].firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).holdToTalk(in: app)
  }

  /// Scrolls Guide's or Continue's buttons out from under the chat's message, where XCTest calls them hittable but a tap or a hold
  /// reaches the message, and out from under the page's top bar, where the keyboard can leave them at the largest text. Each drag,
  /// slow and in the page's margin, holds still for `dragHold` and then goes as far as they are out, and 16 points more. Only their
  /// middle, where a press lands, needs to be clear, and a page at its end doesn't move: a needless drag can end an empty Guide's
  /// typing, which closes it.
  @MainActor
  func showTaskButtons(_ app: XCUIApplication, _ label: String) {
    let talk = app.buttons["holdToTalk"].firstMatch
    XCTAssertTrue(talk.waitForExistence(timeout: 5), label)
    let message = homeField(app)
    let top = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Back to")).firstMatch
    // A field that took the focus itself as it opened, as Guide does, brings the keyboard up under them: that's over first.
    if app.descendants(matching: .any).matching(NSPredicate(format: "hasKeyboardFocus == true")).firstMatch.exists {
      XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), label)
      message.waitUntilStill()
    }
    for _ in 0 ..< 4 {
      let low = message.frame.minY - 16
      let high = top.exists ? top.frame.maxY + 16 : 0
      let before = talk.frame
      let move = before.midY > low ? low - before.maxY - 16 : before.midY < high ? high - before.minY + 16 : 0
      guard move != 0 else { break }
      // Above the composer's fade, which is its own, not the page's.
      let start = app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: 8, dy: move < 0 ? low - 30 : high))
      start.press(forDuration: dragHold, thenDragTo: start.withOffset(CGVector(dx: 0, dy: move)), withVelocity: .slow, thenHoldForDuration: 0.3)
      talk.settles()
      if talk.frame == before {
        break
      }
    }
    XCTAssertTrue(waits(5) { talk.frame.maxY < message.frame.minY }, label)
  }

  /// The words of each request the phone saved to send, the oldest first.
  @MainActor
  func sent(_ app: XCUIApplication) -> String {
    app.descendants(matching: .any)["assistantUIFixture"].firstMatch.value as? String ?? ""
  }

  /// A slow drag in the page's margin, held at its end: a card's Ask field takes a drag that starts on it.
  @MainActor
  func drag(_ app: XCUIApplication, from: CGFloat, to: CGFloat) {
    let point = { (y: CGFloat) in app.coordinate(withNormalizedOffset: CGVector(dx: 0, dy: y)).withOffset(CGVector(dx: 8, dy: 0)) }
    point(from).press(forDuration: 0.05, thenDragTo: point(to), withVelocity: .slow, thenHoldForDuration: 0.3)
  }

  /// Up front's Decide tab, whose label carries its count.
  @MainActor
  func decideTab(_ app: XCUIApplication) -> XCUIElement {
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Decide")).firstMatch
  }

  @MainActor
  func homeField(_ app: XCUIApplication) -> XCUIElement {
    app.textInput("Message, or press and hold to talk")
  }

  @MainActor
  func launch(_ arguments: [String]) -> XCUIApplication {
    let app = XCUIApplication.scaled()
    app.launchArguments = arguments
    app.launch()
    return app
  }

  @MainActor
  func capture(_ name: String) {
    let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
