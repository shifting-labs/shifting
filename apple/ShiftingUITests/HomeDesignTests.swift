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

/// Every frame and catalog board of the Assistant Home design, drawn by the app from the design's sample text. With
/// `SHIFTING_HOME_CAPTURE` set to a folder, each screen of each scroll is saved there for comparing with the design's frames.
final class HomeDesignTests: XCTestCase {
  /// Each phone frame and a text only it shows.
  private let frames = [("busy", "Run the schema migration on the staging catalog?"), ("clear", "Your day"), ("quiet", "Nothing to decide, nothing picked."),
                        ("first", "Connected"), ("todayBanner", "New decision waiting"), ("finished", "Decisions · last 24 hours"), ("ask1", "Leave"),
                        ("ask2", "this item?"), ("ask3", "Is 20 s the lock timeout everywhere?"), ("ask4", "Why only the recent ones?"),
                        ("ask5", "Only 4 tables were written this month."), ("ask6", "2 messages · Assistant: Only 4 tables"),
                        ("sheetJira", "Open in Jira"), ("sheetNote", "Docs to refresh after the migration"),
                        ("taskOpen", "Fix deprecation warnings · step 2 of 3"), ("stress", "Migrate the catalog schema and backfill"),
                        ("sw1", "riley asks you to confirm"), ("sw2", "riley asks you to confirm"), ("sw3", "Dismissing"), ("sw4", "Answer to move on"),
                        ("sw5", "Retry storage reads with jittered backoff"), ("sw6", "1–2 of 5"), ("sw7", "1 of 4 · 1 done"), ("sw8", "Decisions · last 24 hours"),
                        ("crowded", "1–2 of 24")]
  /// Each catalog board and its first caption.
  private let boards = [("decide", "1 · Waiting on you · timed"), ("hold", "Sending · Undo 3s"), ("today", "Head card and peeks"),
                        ("finished", "Decisions row expanded"), ("tasks", "Open running card"), ("stress", "Approval · under 2 min"), ("notice", "Send failed")]

  @MainActor
  func testEveryFrameInLightAndDark() {
    for dark in [false, true] {
      for (frame, text) in frames {
        let app = launch(["--ui-home", frame, "--ui-frozen"], dark: dark)
        XCTAssertTrue(element(app, text).waitForExistence(timeout: 10), frame)
        capture(app, "\(frame)-\(dark ? "dark" : "light")")
        app.terminate()
      }
    }
  }

  @MainActor
  func testEveryCatalogBoardInLightAndDark() {
    for dark in [false, true] {
      for (board, caption) in boards {
        let app = launch(["--ui-cards", board, "--ui-frozen"], dark: dark)
        XCTAssertTrue(element(app, caption).waitForExistence(timeout: 10), board)
        capture(app, "cards-\(board)-\(dark ? "dark" : "light")")
        app.terminate()
      }
    }
  }

  @MainActor
  func testTheLargestTextWrapsWithoutScrollingSideways() {
    for arguments in [["--ui-home", "busy"], ["--ui-home", "stress"], ["--ui-home", "ask2"], ["--ui-cards", "stress"]] {
      let app = XCUIApplication.scaled()
      app.launchArguments = arguments + ["--ui-frozen", "--ui-design-capture", "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
      app.launch()
      XCTAssertTrue(app.scrollViews.firstMatch.waitForExistence(timeout: 10))
      let width = app.frame.width
      // A row too wide for the screen widens the whole page, which then shifts sideways under the header.
      XCTAssertLessThanOrEqual(app.scrollViews.firstMatch.frame.width, width + 1, arguments[1])
      // A code suggestion keeps its lines and scrolls inside its own box.
      let code = app.scrollViews.matching(identifier: "code").allElementsBoundByIndex.map(\.frame)
      for element in app.staticTexts.allElementsBoundByIndex where element.frame.width > 0 && !code.contains(where: { $0.contains(element.frame.origin) }) {
        XCTAssertLessThanOrEqual(element.frame.maxX, width + 1, element.label)
      }
      capture(app, "large-\(arguments[1])")
      app.terminate()
    }
  }

  /// A tap holds for 5 s with Undo, which puts the card back as it was; once the hold ends, the card folds into its past-tense line
  /// and the card that peeked moves up into the open two.
  @MainActor
  func testATapHoldsWithUndoThenFoldsAndTheNextCardMovesUp() {
    for dark in [false, true] {
      let mode = dark ? "dark" : "light"
      // The hold waits for the test to end it, so the look and the screenshot before Undo can take as long as they need.
      let app = launch(["--ui-home", "busy"] + XCUIApplication.heldTimers, dark: dark)
      let approve = app.buttons["Approve, recommended"]
      XCTAssertTrue(approve.waitForExistence(timeout: 10))
      // The Approval and the Question are open; the Mention only peeks, so its options aren't drawn yet.
      let question = element(app, "Backfill all 18 tables, or only the 4 written this month?")
      let mention = element(app, "Start a task to check")
      XCTAssertTrue(question.waitForExistence(timeout: 5))
      XCTAssertTrue(element(app, "1–2 of 7").waitForExistence(timeout: 5))
      XCTAssertTrue(mention.waitForNonExistence(timeout: 5))
      approve.tapWhenStill()
      let undo = app.buttons["Undo Approve"]
      XCTAssertTrue(undo.waitForExistence(timeout: 2))
      shot("flow-\(mode)-1-holding")
      undo.tapWhenStill()
      XCTAssertTrue(approve.waitForExistence(timeout: 2))
      XCTAssertTrue(undo.waitForNonExistence(timeout: 5))
      approve.tapWhenStill()
      XCTAssertTrue(undo.waitForExistence(timeout: 2))
      app.endTimers()
      XCTAssertTrue(element(app, "Approved").waitForExistence(timeout: 8))
      XCTAssertTrue(mention.waitForExistence(timeout: 2))
      XCTAssertTrue(question.waitForExistence(timeout: 5))
      XCTAssertTrue(element(app, "1–2 of 6").waitForExistence(timeout: 5))
      shot("flow-\(mode)-2-folded")
      app.terminate()
    }
  }

  /// A destructive option asks inline before its hold starts; Cancel leaves the card as it was.
  @MainActor
  func testADestructiveOptionConfirmsInlineFirst() {
    let app = launch(["--ui-home", "busy"], dark: false)
    let deny = app.buttons["Deny"].firstMatch
    XCTAssertTrue(deny.waitForExistence(timeout: 10))
    deny.tapWhenStill()
    let confirm = element(app, "Claude stops before the migration and asks how to go on.")
    XCTAssertTrue(confirm.waitForExistence(timeout: 3))
    XCTAssertFalse(app.buttons["Undo Deny"].exists)
    app.buttons["Cancel"].firstMatch.tapWhenStill()
    XCTAssertTrue(confirm.waitForNonExistence(timeout: 3))
    XCTAssertTrue(deny.waitForExistence(timeout: 5))
  }

  /// A swipe on either open card does what its ✕ does, through the same hold: the card folds into its counting row at once, the next
  /// card moves up, and Undo puts it back. Held still, so the hold waits for the checks.
  @MainActor
  func testASwipeDismissesEitherOpenCardThroughTheHold() {
    let app = launch(["--ui-home", "swipe", "--ui-frozen"], dark: false)
    let mention = element(app, "riley asks you to confirm the timeouts come from the reader")
    XCTAssertTrue(mention.waitForExistence(timeout: 10))
    // Let go before the threshold: the card springs back and nothing holds.
    drag(app, from: 0.6, to: 0.45, on: mention)
    XCTAssertTrue(mention.waitForExistence(timeout: 3))
    XCTAssertTrue(app.buttons["Undo Dismissed"].waitForNonExistence(timeout: 5))
    drag(app, from: 0.8, to: 0.1, on: mention)
    XCTAssertTrue(app.buttons["Undo Dismissed"].waitForExistence(timeout: 5))
    XCTAssertTrue(element(app, "Dismissing").waitForExistence(timeout: 5))
    // The hold row repeats the verdict; the queue says the card left it.
    XCTAssertTrue(element(app, "1–2 of 4").waitForExistence(timeout: 5))
    shot("swipe-1-held")
    app.buttons["Undo Dismissed"].tapWhenStill()
    XCTAssertTrue(element(app, "1–2 of 5").waitForExistence(timeout: 5))
    XCTAssertTrue(element(app, "Dismissing").waitForNonExistence(timeout: 5))
    // The second open card, the Review, swipes away the same way; the first stays and the Draft that peeked moves up.
    let review = element(app, "3 findings. Suggestion: cap the backoff below the lock timeout.")
    let openDraft = app.buttons["Open draft"]
    XCTAssertTrue(review.waitForExistence(timeout: 3))
    XCTAssertTrue(openDraft.waitForNonExistence(timeout: 5))
    // Undo springs the first card back in; a drag aimed while it settles lands where the Review was moving from.
    review.waitUntilStill()
    drag(app, from: 0.8, to: 0.1, on: review)
    XCTAssertTrue(app.buttons["Undo Dismissed"].waitForExistence(timeout: 5))
    XCTAssertTrue(element(app, "1–2 of 4").waitForExistence(timeout: 3))
    XCTAssertTrue(openDraft.waitForExistence(timeout: 3))
    XCTAssertTrue(mention.waitForExistence(timeout: 3))
  }

  /// Words typed in a running task's card are on its page too, and stay after going back without sending, however often. What is added
  /// on the page is in the card.
  @MainActor
  func testWordsTypedOnHomeStayAfterTheTasksPage() {
    continueAfterFailure = false
    let app = launch(["--ui-home", "taskOpen", "--ui-frozen"], dark: false)
    let card = app.textFields["Message the agent…"]
    for _ in 0 ..< 6 where !(card.exists && card.isHittable) {
      app.swipeUp()
      card.settles()
    }
    card.typeWhenFocused("Keep the old column")
    // The card's own View conversation, the first under its field: back from the page, the decision cards above show theirs first.
    func view() -> XCUIElement {
      app.buttons.matching(identifier: "View conversation").allElementsBoundByIndex.filter { $0.frame.minY > card.frame.minY }
        .min { $0.frame.minY < $1.frame.minY } ?? app.buttons["View conversation"].firstMatch
    }
    for words in ["Keep the old column", "Keep the old column, and its index"] {
      tapAboveBar(view(), in: app)
      // Home's own message box has the same label until the page has slid over it: the page's is the one holding the words.
      let page = app.descendants(matching: .any)
        .matching(NSPredicate(format: "label == %@ AND value == %@", "Message, or press and hold to talk", words)).firstMatch
      XCTAssertTrue(page.waitForExistence(timeout: 5), words)
      if words == "Keep the old column" {
        // After the old words, where these go: XCTest's own tap aims at the caret, which is before them in a field not typed in yet.
        page.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
        page.typeWhenFocused(", and its index")
      }
      app.buttons["Back to Home"].firstMatch.tapWhenStill()
      XCTAssertTrue(card.waitForExistence(timeout: 5), words)
      XCTAssertTrue(card.waitForValue("Keep the old column, and its index", timeout: 5), "\(words): \(card.value as? String ?? "")")
    }
  }

  /// A card that flew out is never left blank: its action starts though another swipe has begun since, and when nothing can start, the
  /// card comes back, with Reduce Motion too. A test can't overlap two real swipes, so the frame blocks taps as a second one would,
  /// while the card flies out or fades. Undone at once, while its leaving may still animate, it is back whole and takes taps.
  @MainActor
  func testACardThatFlewOutStartsItsActionOrComesBack() {
    for (frame, motion) in [("swOverlap", []), ("swTaken", []), ("swOverlap", ["--ui-reduce-motion"]), ("swTaken", ["--ui-reduce-motion"])] as [(String, [String])] {
      let app = launch(["--ui-home", frame, "--ui-frozen"] + motion, dark: false)
      let mention = element(app, "riley asks you to confirm the timeouts come from the reader")
      XCTAssertTrue(mention.waitForExistence(timeout: 10), frame)
      drag(app, from: 0.8, to: 0.1, on: mention)
      if frame == "swOverlap" {
        XCTAssertTrue(app.buttons["Undo Dismissed"].waitForExistence(timeout: 5), frame)
        XCTAssertTrue(element(app, "1–2 of 4").waitForExistence(timeout: 5), frame)
        // At once, as a quick person can.
        app.buttons["Undo Dismissed"].tap()
      } else {
        // Its ✕ counts down already, so the swipe starts nothing.
        XCTAssertFalse(app.buttons["Undo Dismissed"].waitForExistence(timeout: 2), frame)
        XCTAssertTrue(app.buttons["Undo Dismiss"].waitForExistence(timeout: 5), frame)
        // Hittable once it has come to rest, not while it slides in.
        app.buttons["Undo Dismiss"].waitUntilStill()
        XCTAssertTrue(waits(5) { app.buttons["Undo Dismiss"].isHittable }, frame)
        app.buttons["Undo Dismiss"].tapWhenStill()
      }
      XCTAssertTrue(element(app, "1–2 of 5").waitForExistence(timeout: 5), frame)
      XCTAssertTrue(mention.waitForExistence(timeout: 3), frame)
      mention.waitUntilStill()
      XCTAssertTrue(waits(5) { mention.isHittable }, frame)
      // Its own ✕, the top card's, holds again. The frame's second swipe goes on for a second past the first, and a tap during it is
      // no tap, so the ✕ is tapped until it holds.
      let undo = app.buttons["Undo Dismiss"]
      for _ in 0 ..< 4 where !undo.exists {
        let dismiss = app.buttons.matching(identifier: "Dismiss").allElementsBoundByIndex.filter(\.isHittable).min { $0.frame.minY < $1.frame.minY }
        XCTAssertGreaterThan(dismiss?.frame.minY ?? 0, mention.frame.minY, frame)
        dismiss?.tap()
        _ = undo.waitForExistence(timeout: 1)
      }
      XCTAssertTrue(undo.waitForExistence(timeout: 5), frame)
      app.terminate()
    }
  }

  /// A Question needs an answer: a swipe only gives a little and starts nothing. ("Answer to move on" is checked on frame sw4.)
  @MainActor
  func testASwipeOnAQuestionOnlyGivesALittle() {
    let app = launch(["--ui-home", "question", "--ui-frozen"], dark: false)
    let question = element(app, "Backfill all 18 tables, or only the 4 written this month?")
    XCTAssertTrue(question.waitForExistence(timeout: 10))
    drag(app, from: 0.8, to: 0.1, on: question)
    XCTAssertTrue(question.waitForExistence(timeout: 3))
    XCTAssertTrue(element(app, "Sending").waitForNonExistence(timeout: 5))
    XCTAssertTrue(element(app, "Dismissing").waitForNonExistence(timeout: 5))
  }

  /// A swipe off a card switches the tabs, Decide to Today to Finished and back. On Finished it starts on a row where Today's card
  /// was, in the gap between the two lists, on the empty page under them above the composer, or between the window and Tasks. One
  /// from a Tasks row, the composer or the screen's left edge never does.
  @MainActor
  func testASwipeOffACardSwitchesTheTabs() {
    let app = launch(["--ui-home", "swipe", "--ui-frozen"], dark: false)
    let head = element(app, "1–2 of 5")
    XCTAssertTrue(head.waitForExistence(timeout: 10))
    // Across the tab row, which is the window's and never a card's.
    let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Decide'")).firstMatch.frame.midY
    drag(app, from: 0.85, to: 0.15, y: row)
    let today = element(app, "1 of 4 · 1 done")
    XCTAssertTrue(today.waitForExistence(timeout: 5))
    XCTAssertTrue(waits(5) { app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Today'")).firstMatch.isSelected })
    let merged = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Merged, Cache manifest lists per snapshot'")).firstMatch
    let last = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Marked read, Updated the catalog docs'")).firstMatch
    for place in ["row", "gap", "page"] {
      drag(app, from: 0.85, to: 0.15, y: row)
      XCTAssertTrue(last.waitForExistence(timeout: 5) && today.waitForNonExistence(timeout: 5), place)
      let bar = app.buttons["areas"].frame.minY
      let y = switch place {
      case "row": merged.frame.midY
      case "gap": (app.buttons["Show all 5"].frame.maxY + element(app, "Decisions · last 24 hours").frame.minY) / 2
      default: (last.frame.maxY + bar) / 2
      }
      XCTAssertLessThan(last.frame.maxY + 40, bar, "Finished leaves no empty page above the composer")
      drag(app, from: 0.15, to: 0.85, y: y)
      XCTAssertTrue(today.waitForExistence(timeout: 5), place)
    }
    drag(app, from: 0.5, to: 0.95, on: app.buttons["areas"])
    XCTAssertFalse(head.waitForExistence(timeout: 2), "composer")
    drag(app, from: 0.15, to: 0.85, y: row)
    XCTAssertTrue(head.waitForExistence(timeout: 5))
    drag(app, from: 0.01, to: 0.8, y: row)
    XCTAssertTrue(head.waitForExistence(timeout: 2))
    XCTAssertTrue(today.waitForNonExistence(timeout: 5))
    app.terminate()

    let busy = launch(["--ui-home", "finished", "--ui-frozen"], dark: false)
    let task = busy.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Fix deprecation warnings'")).firstMatch
    XCTAssertTrue(task.waitForExistence(timeout: 10))
    busy.swipeUp()
    // The swipe leaves the list coasting, so the drag waits for the row to stop where it starts.
    task.waitUntilStill()
    let busyToday = element(busy, "1 of 4 · 1 done")
    drag(busy, from: 0.15, to: 0.85, y: task.frame.midY)
    XCTAssertFalse(busyToday.waitForExistence(timeout: 2), "Tasks row")
    let shown = busy.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Marked read, Updated the catalog docs'")).firstMatch
    let tasks = busy.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Tasks, '")).firstMatch
    drag(busy, from: 0.15, to: 0.85, y: (shown.frame.maxY + tasks.frame.minY) / 2)
    XCTAssertTrue(busyToday.waitForExistence(timeout: 5), "above Tasks")
  }

  /// A drag up from a card's question box scrolls Home, as one from the page's margin does, and doesn't open the box. The slow one
  /// outlasts the press that listens.
  @MainActor
  func testADragFromAQuestionBoxScrollsHome() {
    for (speed, velocity) in [("slow", .slow), ("default", .default), ("fast", .fast)] as [(String, XCUIGestureVelocity)] {
      for place in ["margin", "box"] {
        let name = "\(place), \(speed)"
        let app = launch(["--ui-home", "busy", "--ui-frozen"], dark: false)
        let box = element(app, "Ask about this decision")
        XCTAssertTrue(box.waitForExistence(timeout: 10), name)
        let before = box.frame
        XCTAssertLessThan(before.maxY, app.buttons["areas"].frame.minY, "\(name): the composer covers the box")
        let start = app.coordinate(withNormalizedOffset: .zero)
          .withOffset(CGVector(dx: place == "margin" ? app.frame.width - 8 : before.midX, dy: before.midY))
        start.press(forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: -300)), withVelocity: velocity, thenHoldForDuration: 0.2)
        XCTAssertTrue(waits(5) { before.minY - box.frame.minY > 200 }, name)
        XCTAssertTrue(app.buttons["Leave"].waitForNonExistence(timeout: 5), name)
        app.terminate()
      }
    }
  }

  /// A tap on a card's question box opens it.
  @MainActor
  func testATapOnAQuestionBoxOpensIt() {
    let app = launch(["--ui-home", "busy", "--ui-frozen"], dark: false)
    let box = element(app, "Ask about this decision")
    XCTAssertTrue(box.waitForExistence(timeout: 10))
    box.tapWhenStill()
    XCTAssertTrue(app.buttons["Leave"].waitForExistence(timeout: 5))
  }

  /// A review card's View in Changes opens its finding's own file at its line, screens below that file's top, though another changed
  /// file has the same name. Back shows the pull request's Files, then Home.
  @MainActor
  func testViewInChangesOpensTheFindingsFileAtItsLine() {
    for dark in [false, true] {
      let mode = dark ? "dark" : "light"
      let app = launch(["--ui-home", "review", "--ui-frozen"], dark: dark)
      let view = app.buttons["View in Changes"].firstMatch
      XCTAssertTrue(view.waitForExistence(timeout: 10))
      tapAboveBar(view, in: app, shot: "changes-\(mode)-1-card")
      let line = element(app, "delay = base * 2 ** attempt")
      XCTAssertTrue(line.waitForExistence(timeout: 10), mode)
      XCTAssertTrue(waits(5) { app.frame.insetBy(dx: 0, dy: 60).contains(line.frame) }, "\(line.frame)")
      // Neither the other commit.py's line 212 nor the top of this one. The top may still be built just above the screen.
      XCTAssertTrue(element(app, "lock.expired()").waitForNonExistence(timeout: 5))
      let top = element(app, "DEFAULT_DELAYS")
      XCTAssertTrue(waits(5) { !(top.exists && app.frame.intersects(top.frame)) }, "\(top.exists ? top.frame : .zero)")
      shot("changes-\(mode)-2-line")
      app.buttons["Back"].firstMatch.tapWhenStill()
      let files = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'plugin/'"))
      XCTAssertTrue(files.firstMatch.waitForExistence(timeout: 5), mode)
      XCTAssertTrue(waits(5) { app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Files'")).firstMatch.isSelected }, mode)
      // Files stays: the finding opens once, not again on the way back. The file's page can still be found for a moment as it leaves.
      _ = line.waitForNonExistence(timeout: 5)
      XCTAssertFalse(line.waitForExistence(timeout: 2))
      shot("changes-\(mode)-3-files")
      app.buttons["Back"].firstMatch.tapWhenStill()
      XCTAssertTrue(view.waitForExistence(timeout: 5), mode)
      app.terminate()
    }
  }

  /// A swipe, of a card or between the tabs, can be cut short under the finger: the card goes, as one answered on its Mac, or another
  /// area or a page shows. The app stays open, the lift taps nothing, and Home takes taps again, so the card's pull request opens.
  @MainActor
  func testASwipeCutShortLeavesHomeTakingTaps() {
    for frame in ["swGone", "swArea", "swPage"] {
      for onCard in [true, false] {
        let name = "\(frame) \(onCard ? "card" : "tabs")"
        let app = launch(["--ui-home", frame, "--ui-frozen"], dark: false)
        let review = element(app, "3 findings. Suggestion: cap the backoff below the lock timeout.")
        XCTAssertTrue(review.waitForExistence(timeout: 10), name)
        let decide = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Decide'")).firstMatch
        drag(app, from: 0.6, to: 0.45, on: onCard ? review : decide, velocity: .slow, holding: 3)
        switch frame {
        case "swArea":
          XCTAssertTrue(decide.waitForNonExistence(timeout: 5), name)
          app.buttons["areas"].tapWhenStill()
          app.buttons["tab-assistant"].tapWhenStill()
        case "swPage":
          XCTAssertTrue(app.buttons["Back"].waitForExistence(timeout: 5), name)
          app.buttons["Back"].firstMatch.tapWhenStill()
        default:
          XCTAssertTrue(element(app, "Decisions · last 24 hours").waitForExistence(timeout: 5), name)
        }
        XCTAssertTrue(decide.waitForExistence(timeout: 5), name)
        decide.tapWhenStill()
        let key = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Open pull request owner/repo#612'")).firstMatch
        XCTAssertTrue(key.waitForExistence(timeout: 5), name)
        key.tapWhenStill()
        XCTAssertTrue(element(app, "#612").waitForExistence(timeout: 10) && app.buttons["Back"].waitForExistence(timeout: 5), name)
        app.terminate()
      }
    }
  }

  /// A pick in a repository its Mac doesn't watch opens its own page outside the app, from its Open, its key and its chip. The address
  /// is shown instead of opened, so no real page loads.
  @MainActor
  func testAPickOutsideTheWatchedRepositoriesOpensItsOwnPage() {
    for (index, link) in ["Open", "key", "chip"].enumerated() {
      let app = launch(["--ui-home", "links", "--ui-frozen", "--ui-links"], dark: index == 1)
      showPick(app, "Bound the retry queue")
      let links = app.buttons.matching(NSPredicate(format: "label CONTAINS 'other/repo#77'"))
      XCTAssertTrue(waits(5) { links.count >= 2 }, "\(links.count)")
      shot("links-\(index == 1 ? "dark" : "light")-outside")
      tapAboveBar(link == "Open" ? app.buttons["Open"] : links.element(boundBy: link == "key" ? 0 : 1), in: app)
      XCTAssertTrue(app.staticTexts["https://github.example.com/other/repo/pull/77"].waitForExistence(timeout: 5), link)
      XCTAssertTrue(app.buttons["Back"].waitForNonExistence(timeout: 5), link)
      XCTAssertEqual(app.state, .runningForeground)
      app.terminate()
    }
  }

  /// A pick in a repository no Mac watches opens in the app when this iPhone is signed in to its host, as the sample is to GitHub.com:
  /// its Open opens its pull request and its chip its issue, read with that sign-in. The page leaves out what only a Mac has, which the
  /// watched one offers. The sample sends no repository list, so the watched one opens from the one this iPhone keeps.
  @MainActor
  func testAPickNoMacWatchesOpensInTheAppWithThisPhonesSignIn() {
    let app = launch(["--ui-home", "links", "--ui-frozen", "--ui-links"], dark: false)
    func offersAIReview() -> Bool {
      app.buttons["More actions"].firstMatch.tapWhenStill()
      XCTAssertTrue(app.buttons["Copy link"].waitForExistence(timeout: 5))
      let offered = app.buttons["AI review"].exists
      app.buttons["Cancel"].firstMatch.tapWhenStill()
      return offered
    }
    showPick(app, "Retry catalog commits on lock contention")
    tapAboveBar(app.buttons["Open"], in: app)
    XCTAssertTrue(element(app, "#612").waitForExistence(timeout: 10) && app.buttons["Back"].firstMatch.waitForExistence(timeout: 5))
    XCTAssertTrue(offersAIReview())
    // A link in its description to a pull request no Mac watches opens that one here, on the Files tab it names.
    let link = app.links["the upload cap"].firstMatch
    XCTAssertTrue(link.waitForExistence(timeout: 5))
    // This page has no areas button to clear. A link that wraps reads as one frame around both its lines, whose middle can fall on
    // other words, so the tap goes to its last line's start, which is always the link's own.
    link.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: 8, dy: link.frame.height - 8)).tap()
    XCTAssertTrue(element(app, "#78").waitForExistence(timeout: 10))
    XCTAssertTrue(waits(5) { app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Files'")).firstMatch.isSelected })
    XCTAssertEqual(app.state, .runningForeground)
    app.buttons["Back"].firstMatch.tapWhenStill()
    XCTAssertTrue(element(app, "#612").waitForExistence(timeout: 5))
    app.buttons["Back"].firstMatch.tapWhenStill()

    showPick(app, "Cap the upload size")
    tapAboveBar(app.buttons["Open"], in: app, shot: "links-light-phone")
    XCTAssertTrue(app.buttons["Back"].firstMatch.waitForExistence(timeout: 10))
    XCTAssertFalse(offersAIReview())
    shot("links-light-phone-page")
    XCTAssertFalse(app.staticTexts["https://github.com/other/tools/pull/78"].exists)
    app.buttons["Back"].firstMatch.tapWhenStill()

    showPick(app, "Cap the upload size")
    tapAboveBar(app.buttons.matching(NSPredicate(format: "label CONTAINS 'other/tools#79'")).firstMatch, in: app)
    XCTAssertTrue(element(app, "other/tools #79").waitForExistence(timeout: 10) && app.buttons["Back"].firstMatch.waitForExistence(timeout: 5))
    XCTAssertFalse(app.staticTexts["https://github.com/other/tools/issues/79"].exists)
    XCTAssertEqual(app.state, .runningForeground)
  }

  /// A watched pull request opens in the app each time: from Today's Open, from Decide's key, after the tabs, after another area and
  /// after a long scroll, while Home is read again every second.
  @MainActor
  func testWatchedPullRequestsOpenAgainAndAgain() {
    let app = launch(["--ui-home", "links", "--ui-refresh", "--ui-links"], dark: false)
    func openFromToday(_ name: String) {
      showPick(app, "Retry catalog commits on lock contention")
      tapAboveBar(app.buttons["Open"], in: app)
      XCTAssertTrue(element(app, "#612").waitForExistence(timeout: 10), name)
      XCTAssertTrue(app.buttons["Back"].firstMatch.waitForExistence(timeout: 5), name)
      if name == "first" {
        shot("links-light-watched")
      }
      app.buttons["Back"].firstMatch.tapWhenStill()
      XCTAssertTrue(app.buttons["areas"].waitForExistence(timeout: 5), name)
    }
    openFromToday("first")
    openFromToday("again")
    // Another one, from a decision's key.
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Decide'")).firstMatch.tapWhenStill()
    let other = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Open pull request owner/repo#41'")).firstMatch
    XCTAssertTrue(other.waitForExistence(timeout: 5))
    tapAboveBar(other, in: app)
    XCTAssertTrue(app.buttons["Back"].firstMatch.waitForExistence(timeout: 5))
    XCTAssertTrue(element(app, "#41").waitForExistence(timeout: 5))
    app.buttons["Back"].firstMatch.tapWhenStill()
    XCTAssertTrue(app.buttons["areas"].waitForExistence(timeout: 5))
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Finished'")).firstMatch.tapWhenStill()
    openFromToday("after the tabs")
    app.buttons["areas"].tapWhenStill()
    app.buttons["tab-work"].tapWhenStill()
    XCTAssertTrue(app.buttons["areas"].waitForExistence(timeout: 5))
    app.buttons["areas"].tapWhenStill()
    app.buttons["tab-assistant"].tapWhenStill()
    openFromToday("after another area")
    // With the areas unfolded, the tap folds them and still opens.
    showPick(app, "Retry catalog commits on lock contention")
    app.buttons["areas"].tapWhenStill()
    XCTAssertTrue(app.buttons["tab-work"].waitForExistence(timeout: 5))
    shot("links-light-areas")
    app.buttons["Open"].tapWhenStill()
    XCTAssertTrue(app.buttons["Back"].firstMatch.waitForExistence(timeout: 10), "areas unfolded")
    XCTAssertTrue(element(app, "#612").waitForExistence(timeout: 5), "areas unfolded")
    app.buttons["Back"].firstMatch.tapWhenStill()
    XCTAssertTrue(app.buttons["areas"].waitForExistence(timeout: 5))
    for _ in 0 ..< 3 {
      app.swipeUp()
    }
    for _ in 0 ..< 4 {
      app.swipeDown()
    }
    openFromToday("after a long scroll")
  }

  /// Today, with the pick named at its head: its row moves it there when it isn't.
  @MainActor
  private func showPick(_ app: XCUIApplication, _ title: String) {
    let today = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Today'")).firstMatch
    XCTAssertTrue(today.waitForExistence(timeout: 10), title)
    today.tapWhenStill()
    // The row is looked for once Today shows; looked for sooner, it isn't there yet and another pick stays at the head.
    _ = waits(5) { today.isSelected }
    XCTAssertTrue(app.buttons["Open"].waitForExistence(timeout: 5), title)
    let row = app.buttons.matching(NSPredicate(format: "label ENDSWITH %@ AND label CONTAINS ': '", ": \(title)")).firstMatch
    if row.exists {
      row.tapWhenStill()
      XCTAssertTrue(row.waitForNonExistence(timeout: 5), title)
    }
  }

  /// Taps a button once it is clear of the composer floating over the page's end, which would take the tap. A card's own field hides
  /// that composer while its keyboard is up, and the keyboard covers the button, so it closes first. The button is found again at
  /// each step, as the page moves under it.
  private func tapAboveBar(_ button: @autoclosure () -> XCUIElement, in app: XCUIApplication, shot name: String? = nil) {
    if app.keyboards.firstMatch.exists {
      app.hideKeyboard()
    }
    // Its frame decides the drags, so it is read once a page that just opened or a card that just moved has come to rest.
    button().waitUntilStill()
    let bar = app.buttons["areas"]
    for _ in 0 ..< 6 where button().frame.maxY > bar.frame.minY - 14 {
      let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.6))
      start.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.4)), withVelocity: .slow, thenHoldForDuration: 0.3)
    }
    if let name {
      shot(name)
    }
    button().tapWhenStill()
  }

  /// A horizontal drag across the screen at one height, between shares of its width.
  /// A swipe across `element`'s middle once it has stopped moving: cards spring in as a page draws, and a swipe aimed at where one was
  /// a moment ago misses it.
  private func drag(_ app: XCUIApplication, from: CGFloat, to: CGFloat, on element: XCUIElement, velocity: XCUIGestureVelocity = .default, holding: TimeInterval = 0) {
    element.waitUntilStill()
    drag(app, from: from, to: to, y: element.frame.midY, velocity: velocity, holding: holding)
  }

  private func drag(_ app: XCUIApplication, from: CGFloat, to: CGFloat, y: CGFloat, velocity: XCUIGestureVelocity = .default, holding: TimeInterval = 0) {
    let origin = app.coordinate(withNormalizedOffset: .zero)
    let start = origin.withOffset(CGVector(dx: app.frame.width * from, dy: y))
    start.press(forDuration: 0.05, thenDragTo: origin.withOffset(CGVector(dx: app.frame.width * to, dy: y)), withVelocity: velocity, thenHoldForDuration: holding)
  }

  /// Any element whose label holds the text: buttons merge their texts into one label.
  /// A reply in a card's thread reads as a chat's does: a link shows its words, never its Markdown, open or folded to one line.
  @MainActor
  func testACardThreadShowsItsRepliesLinksAsWords() {
    for (frame, text) in [("ask5", "#61 has the numbers"), ("ask6", "2 messages · Assistant: Only 4 tables")] {
      let app = launch(["--ui-home", frame, "--ui-frozen"], dark: false)
      XCTAssertTrue(element(app, text).waitForExistence(timeout: 10), frame)
      XCTAssertTrue(element(app, "](pr:").waitForNonExistence(timeout: 5), frame)
      app.terminate()
    }
  }

  /// A pull request's card gives its size in one row. Its description opens under the row, cut with Read all when it is long, and
  /// Read all opens the whole of it in a sheet with a way to the pull request. Its Context opens whole, however long.
  @MainActor
  func testAPullRequestCardOpensItsDescription() {
    let app = launch(["--ui-cards", "decide", "--ui-frozen"], dark: false)
    // The board draws every card at once, so its last ones are there to tap, which scrolls to them.
    let readAll = app.buttons["Read all"]
    XCTAssertTrue(readAll.waitForExistence(timeout: 10))
    XCTAssertTrue(element(app, "3 commits, 6 files, 420 lines added, 30 removed").waitForExistence(timeout: 5))
    XCTAssertTrue(element(app, "No description").waitForExistence(timeout: 5))
    readAll.tapWhenStill()
    XCTAssertTrue(app.buttons["Open the pull request"].waitForExistence(timeout: 3))
    XCTAssertTrue(element(app, "7 of 9 checks passed").waitForExistence(timeout: 5))
    shot("pull-sheet")
    app.buttons["Close"].firstMatch.tapWhenStill()
    XCTAssertTrue(app.buttons["Open the pull request"].waitForNonExistence(timeout: 3))
    shot("pull-description")
    let line = "riley commented on ManifestReader.java:88, asking whether the pool can grow without a limit, and asks for two small edits "
      + "and a test that fills the pool before merging."
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Context' AND label CONTAINS 'ManifestReader.java:88'")).firstMatch.tapWhenStill()
    let context = app.staticTexts.matching(NSPredicate(format: "label == %@", line)).firstMatch
    XCTAssertTrue(context.waitForExistence(timeout: 3))
    XCTAssertTrue(waits(5) { context.frame.height > 60 }, "Context shows all of its line")
    app.terminate()
  }

  /// While tasks run, the header's middle says so, and a tap lists them with a way to every task; a lone task is named.
  @MainActor
  func testTheHeaderSaysWhatRunsAndListsIt() {
    var app = launch(["--ui-home", "busy", "--ui-frozen"], dark: false)
    var capsule = app.buttons["nowCapsule"]
    XCTAssertTrue(capsule.waitForExistence(timeout: 10))
    XCTAssertTrue(waits(5) { capsule.label.hasSuffix("running") }, capsule.label)
    shot("now-running")
    capsule.tapWhenStill()
    XCTAssertTrue(app.buttons["All tasks"].waitForExistence(timeout: 3))
    shot("now-list")
    app.terminate()
    app = launch(["--ui-home", "quiet", "--ui-frozen"], dark: false)
    capsule = app.buttons["nowCapsule"]
    XCTAssertTrue(capsule.waitForExistence(timeout: 10))
    XCTAssertTrue(waits(5) { !(capsule.label.isEmpty || capsule.label.hasSuffix("running")) }, capsule.label)
    shot("now-one")
    app.terminate()
  }

  /// A task that finishes with its card open takes the card and one from Tasks' count, and is a closed row when it runs again. One
  /// that fails keeps its card, uncounted and with Retry instead of Stop, until it's closed. Words typed meanwhile are kept.
  @MainActor
  func testAnOpenTasksCardLeavesWhenItFinishesAndStaysWhenItFails() {
    for dark in [false, true] {
      let name = dark ? "dark" : "light"
      // Its line stays until the next, as a slow look can outlast the 2 s it shows.
      let app = launch(["--ui-cards", "taskEnds", "--ui-frozen", "--ui-toasts-stay"], dark: dark)
      let title = "Fix deprecation warnings"
      let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "\(title), Rewriting call sites")).firstMatch
      XCTAssertTrue(row.waitForExistence(timeout: 20))
      XCTAssertTrue(app.staticTexts["Tasks, 3"].waitForExistence(timeout: 5))
      row.tapWhenStill()
      let field = app.textFields["Message the agent…"]
      XCTAssertTrue(field.waitForExistence(timeout: 5))
      XCTAssertTrue(waits(5) { app.buttons["Stop"].isEnabled })
      shot("task-running-\(name)")
      field.typeWhenFocused("Keep the old column too")
      app.buttons["Finish"].tapWhenStill()
      XCTAssertTrue(element(app, "This task changed. Open it to send a message.").waitForExistence(timeout: 3))
      shot("task-finished-words-\(name)")
      XCTAssertTrue(field.waitForNonExistence(timeout: 5))
      XCTAssertTrue(app.staticTexts["Tasks, 2"].waitForExistence(timeout: 5))
      XCTAssertTrue(app.buttons["Stop"].waitForNonExistence(timeout: 5) && element(app, title).waitForNonExistence(timeout: 5))
      shot("task-finished-\(name)")
      app.buttons["Run again"].tapWhenStill()
      XCTAssertTrue(row.waitForExistence(timeout: 5))
      XCTAssertTrue(app.staticTexts["Tasks, 3"].waitForExistence(timeout: 5))
      XCTAssertTrue(field.waitForNonExistence(timeout: 5))
      row.tapWhenStill()
      XCTAssertTrue(field.waitForExistence(timeout: 5))
      XCTAssertTrue(field.waitForValue("Keep the old column too", timeout: 5), "\(field.value as? String ?? "")")
      app.buttons["Fail"].tapWhenStill()
      let retry = app.buttons["Retry step 2"]
      XCTAssertTrue(retry.waitForExistence(timeout: 5))
      XCTAssertTrue(app.staticTexts["Tasks, 2"].waitForExistence(timeout: 5))
      XCTAssertTrue(element(app, "The last turn failed: the catalog tests stopped.").waitForExistence(timeout: 5))
      XCTAssertTrue(field.waitForNonExistence(timeout: 5) && app.buttons["Stop"].waitForNonExistence(timeout: 5))
      shot("task-failed-\(name)")
      app.buttons["Close"].firstMatch.tapWhenStill()
      XCTAssertTrue(retry.waitForNonExistence(timeout: 5))
      XCTAssertTrue(app.staticTexts["Tasks, 2"].waitForExistence(timeout: 5))
      app.terminate()
    }
  }

  /// Stop asks again once another turn runs or the task's read is gone, so it never stops a turn it wasn't tapped for. A message
  /// that can't be sent stays in the field, and the phone says why.
  @MainActor
  func testStopKeepsItsTurnAndAMessageThatCannotBeSentStays() {
    let app = launch(["--ui-cards", "taskEnds", "--ui-frozen"], dark: false)
    let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Fix deprecation warnings, Rewriting call sites")).firstMatch
    XCTAssertTrue(row.waitForExistence(timeout: 20))
    row.tapWhenStill()
    let stop = app.buttons["Stop"]
    let question = element(app, "Stops the task after the current command.")
    XCTAssertTrue(stop.waitForExistence(timeout: 5))
    stop.tapWhenStill()
    XCTAssertTrue(question.waitForExistence(timeout: 3))
    app.buttons["Next turn"].tapWhenStill()
    XCTAssertTrue(question.waitForNonExistence(timeout: 3))
    XCTAssertTrue(waits(5) { stop.isEnabled })
    stop.tapWhenStill()
    XCTAssertTrue(question.waitForExistence(timeout: 3))
    app.buttons["No read"].tapWhenStill()
    XCTAssertTrue(question.waitForNonExistence(timeout: 3))
    XCTAssertTrue(waits(5) { !stop.isEnabled })
    let field = app.textFields["Message the agent…"]
    field.typeWhenFocused("Keep the old column too")
    app.buttons["Send to the agent"].tapWhenStill()
    XCTAssertTrue(app.staticTexts["Loading"].waitForExistence(timeout: 3))
    XCTAssertTrue(field.waitForValue("Keep the old column too", timeout: 5), "\(field.value as? String ?? "")")
    app.terminate()
  }

  private func element(_ app: XCUIApplication, _ text: String) -> XCUIElement {
    app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
  }

  private func launch(_ arguments: [String], dark: Bool) -> XCUIApplication {
    let app = XCUIApplication.scaled()
    app.launchArguments = arguments + ["--ui-design-capture", "-AppleICUForce24HourTime", "YES"] + (dark ? ["-AppleInterfaceStyle", "Dark", "--ui-dark"] : [])
    app.launch()
    return app
  }

  /// One screenshot, when `SHIFTING_HOME_CAPTURE` names a folder.
  private func shot(_ name: String) {
    guard let folder = ProcessInfo.processInfo.environment["SHIFTING_HOME_CAPTURE"] else { return }
    try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: folder).appendingPathComponent("\(name).png"))
  }

  /// The first screen, then each further screen of the scroll, until it stops moving.
  @MainActor
  private func capture(_ app: XCUIApplication, _ name: String) {
    guard let folder = ProcessInfo.processInfo.environment["SHIFTING_HOME_CAPTURE"] else { return }
    // Each text's frame on the first screen, which the style diff compares with the design's boxes.
    // An element with no place on screen, such as a hidden menu's, has an infinite frame.
    let placed = { (element: XCUIElement) in [element.frame.minX, element.frame.minY, element.frame.width, element.frame.height].allSatisfy(\.isFinite) }
    let texts = app.staticTexts.allElementsBoundByIndex.filter(placed)
      .map { ["text": $0.label, "x": $0.frame.minX, "y": $0.frame.minY, "w": $0.frame.width, "h": $0.frame.height] as [String: Any] }
    let buttons = app.buttons.allElementsBoundByIndex.filter(placed)
      .map { ["text": $0.label, "x": $0.frame.minX, "y": $0.frame.minY, "w": $0.frame.width, "h": $0.frame.height] as [String: Any] }
    if let json = try? JSONSerialization.data(withJSONObject: ["screen": [app.frame.width, app.frame.height], "texts": texts, "buttons": buttons]) {
      try? json.write(to: URL(fileURLWithPath: folder).appendingPathComponent("\(name).json"))
    }
    let scroll = app.scrollViews.firstMatch
    var previous: CGFloat?
    for page in 0 ..< 12 {
      // A countdown ticks every second, so the scroll's end shows in where its first text sits, not in the pixels.
      let top = scroll.staticTexts.element(boundBy: 0).frame.minY
      if top == previous {
        break
      }
      try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: folder).appendingPathComponent("\(name)-\(page).png"))
      previous = top
      // Half a screen at a time, slowly, so the scroll stops where the finger does.
      let start = scroll.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7))
      start.press(forDuration: 0.05, thenDragTo: scroll.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25)), withVelocity: .slow, thenHoldForDuration: 0.3)
    }
  }
}
