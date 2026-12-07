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
import CryptoKit
import Foundation
@testable import Shifting
import ShiftingSync
import Testing

@MainActor
struct FailedAnswerTests {
  private static let pick = "pick:pr:p1"
  private static let review = "result:rv1"

  /// Retry only when the Mac's newest Home read, begun after the refusal, still offers the option; the words never decide, nor does
  /// this iPhone's clock. One that never arrived goes again as itself, and one that may have happened is never sent again.
  @Test func theButtonFollowsWhatHappenedToTheRequest() throws {
    let f = try FailedFixture()
    defer { f.clean() }
    let refused = try f.entry(Self.pick, "tomorrow", .rejected, at: f.millis)
    let offered = try f.home(at: f.millis + 1)
    #expect(Remedy.of(refused, home: nil) == .dismiss)
    // Begun before the refusal, or in its very millisecond, a read can't say what the Mac offers after it.
    #expect(try Remedy.of(refused, home: f.home(at: f.millis - 1)) == .dismiss)
    #expect(try Remedy.of(refused, home: f.home(at: f.millis)) == .dismiss)
    #expect(Remedy.of(refused, home: offered) == .retry)
    // Nothing on this iPhone's clock changes that: a day behind, or a day ahead, as long as the request still reads as refused.
    #expect(Remedy.of(refused, home: offered, now: f.now.addingTimeInterval(-86400)) == .retry)
    #expect(Remedy.of(refused, home: offered, now: f.now.addingTimeInterval(5 * 86400)) == .retry)
    // After the Mac's clock is set back, its reads look older than the refusal.
    #expect(try Remedy.of(refused, home: f.home(at: f.millis - 3_600_000)) == .dismiss)
    // The pick is there without the option, or gone, or now a card.
    #expect(try Remedy.of(f.entry(Self.pick, "rerun", .rejected, at: f.millis), home: offered) == .dismiss)
    #expect(try Remedy.of(refused, home: f.home(at: f.millis + 1, without: Self.pick)) == .dismiss)
    #expect(try Remedy.of(refused, home: f.home(at: f.millis + 1, carded: Self.pick)) == .dismiss)
    #expect(try Remedy.of(f.entry("decision:q1", "choice.0", .rejected, at: f.millis), home: offered) == .retry)
    #expect(try Remedy.of(f.entry("decision:q1", "choice.2", .rejected, at: f.millis), home: offered) == .dismiss)
    #expect(try Remedy.of(f.entry("result:gone", "dismiss", .rejected, at: f.millis), home: offered) == .dismiss)

    // The Mac never answered: the same request again while it can still be taken, a new one once it expired here unsent.
    #expect(try Remedy.of(f.entry(Self.pick, "tomorrow", delivery: .localUnsent), home: offered) == .resend)
    #expect(try Remedy.of(f.entry(Self.pick, "tomorrow", delivery: .unconfirmed), home: nil) == .resend)
    #expect(try Remedy.of(f.entry(Self.pick, "tomorrow", delivery: .localUnsent), home: offered, now: f.now.addingTimeInterval(86401)) == .retry)
    // The result is unknown.
    #expect(try Remedy.of(f.entry(Self.pick, "tomorrow", delivery: .unconfirmed), home: offered, now: f.now.addingTimeInterval(86401)) == .dismiss)
    #expect(try Remedy.of(f.entry(Self.pick, "tomorrow", .uncertain, at: f.millis), home: offered) == .dismiss)
  }

  /// What a Home read says about an option: a pick's own step, Tomorrow and Less; a card's options and ✕; and when it can't tell.
  @Test func aHomeReadSaysWhetherItStillOffersAnOption() throws {
    let f = try FailedFixture()
    defer { f.clean() }
    let home = try f.home(at: f.millis)
    for option in ["review", "tomorrow", "less"] {
      #expect(home.offer(option, on: Self.pick) == .offered && home.offer(option, on: Self.pick, place: .pick) == .offered)
    }
    #expect(home.offer("rerun", on: Self.pick) == .changed)
    #expect(try f.home(at: f.millis, less: false).offer("less", on: Self.pick) == .changed)
    // A pick that needs the user is a card with the same id, which offers Keep for tomorrow itself: not what was tapped on the pick.
    let carded = try f.home(at: f.millis, carded: Self.pick)
    #expect(carded.offer("tomorrow", on: Self.pick, place: .pick) == .changed && carded.offer("tomorrow", on: Self.pick, place: .card) == .offered)
    #expect(carded.offer("tomorrow", on: Self.pick) == .unknown && carded.offer("startTask", on: Self.pick) == .offered)
    #expect(home.offer("tomorrow", on: Self.pick, place: .card) == .changed)
    #expect(home.offer("choice.1", on: "decision:q1") == .offered && home.offer("choice.5", on: "decision:q1") == .changed)
    #expect(home.offer("dismiss", on: Self.review) == .offered && home.offer("answer", on: "decision:q1") == .unknown)
    // Post sends only the chosen findings, so one of those must still be open.
    #expect(home.offer("postFindings", on: Self.review, findings: ["F-2"]) == .offered)
    #expect(home.offer("postFindings", on: Self.review, findings: ["F-9"]) == .changed)

    // Missing from a list that isn't full, it is gone; a decision can still wait on its Mac without its Home listing it.
    let left = try f.home(at: f.millis, without: Self.pick)
    #expect(left.offer("tomorrow", on: Self.pick) == .gone)
    #expect(try f.home(at: f.millis, without: "decision:q1").offer("choice.0", on: "decision:q1") == .unknown)
    // A full list may have been cut short, unless something that came after the pick is still there.
    let full = try f.home(at: f.millis, without: Self.pick, extraPicks: 9)
    let seen = try f.home(at: f.millis - 1, extraPicks: 8).listing
    #expect(full.picks.count == ReadAssistantHome.pickLimit && full.offer("tomorrow", on: Self.pick) == .unknown)
    #expect(full.offer("tomorrow", on: Self.pick, after: seen) == .gone)
    #expect(full.offer("tomorrow", on: "pick:last", after: HomeListing(at: 1, cards: [], picks: full.listing.picks + ["pick:last"])) == .unknown)
    // One too big to send loses Finished first, then picks, so with nothing there it can't tell either.
    #expect(try f.home(at: f.millis, without: Self.pick, finished: false).offer("tomorrow", on: Self.pick) == .unknown)
  }

  /// A refused answer on a pick and on a card, held and then saved: Dismiss clears only that failure, for good, sends nothing, and
  /// leaves the pick and card to use, even when an earlier tap on them worked. Retry sends the same words and findings once more.
  @Test func dismissAndRetryWorkForPicksAndCardsHeldAndSavedAfterARestart() async throws {
    let f = try FailedFixture()
    defer { f.clean() }
    for saved in [false, true] {
      for (item, option, findings) in [(Self.pick, "tomorrow", [String]()), (Self.review, "postFindings", ["F-2"])] {
        var phone = try await f.launch()
        let key = "\(f.mac.id.uuidString.lowercased())/\(item)"
        // An earlier tap today worked, and an earlier one failed.
        for status in [RequestReceipt.Status.completed, .rejected, .rejected] {
          let id = try phone.sync.outbox.enqueue(.homeAction(card: item, option: option, text: nil, findings: findings), grant: f.grant, phone: f.phone, now: f.tick())
          try phone.sync.outbox.adoptLinkReceipt(f.receipt(#require(phone.entry(id)), status, at: f.millis))
        }
        if saved {
          phone = try await f.launch()
        } else {
          try phone.memory.holds = [f.hold(phone, item: item, option: option, findings: findings)]
        }
        try f.show(phone, home: f.home(at: f.millis - 1))
        let line = try #require(phone.line(key))
        #expect(line.action.option == option && line.action.findings ?? [] == findings)
        #expect(phone.remedy(line) == .dismiss)

        // A newer read offers it again, so it can be sent again: the same findings, after the hold, and nothing before it ends.
        try f.show(phone, home: f.home(at: f.millis + 1))
        let again = try #require(phone.line(key))
        #expect(phone.remedy(again) == .retry)
        let requests = phone.sync.outbox.visibleEntries.count
        phone.memory.frozen = true
        phone.actions.retry(again.action, .retry)
        let held = try #require(phone.memory.hold(key))
        #expect(held.phase == .holding && held.swiped && held.option == option && held.findings ?? [] == findings)
        // Its line is the counting row, with Undo.
        #expect(phone.line(key)?.action.phase == .holding)
        // Undo leaves the failure as it was.
        phone.actions.undo(key)
        #expect(phone.sync.outbox.visibleEntries.count == requests && phone.line(key) != nil)

        // Dismiss: the failure goes for good, the pick or card reads as unanswered, and nothing is sent or taken back.
        let writes = await f.cloud.writes
        await phone.actions.dismissFailure(key: key, mac: phone.mac(f), item: item)
        for now in try await [phone, f.launch()] {
          try f.show(now, home: f.home(at: f.millis + 1))
          #expect(now.line(key) == nil && now.shown(key), "\(item) \(saved)")
        }
        #expect(await f.cloud.writes == writes)
        #expect(await f.cloud.removals.isEmpty)
        // With the pick or card gone, there was only the failure to clear.
        try f.show(phone, home: f.home(at: f.millis + 2, without: item))
        #expect(phone.line(key) == nil && !phone.shown(key))
        try f.clearOutbox()
      }
    }
  }

  /// Cancel takes a waiting answer back, on a pick and on a card, held and then saved; and a Retry the Mac never answered sends the
  /// same request again, so it can't be done twice.
  @Test func cancelAndResendWorkForPicksAndCardsHeldAndSavedAfterARestart() async throws {
    try await aCardIsAnsweredOnlyOnce()
    try await ownWordsStayUntilTheirAnswerIsSaved()
    try await aMessageSentAgainStaysCleared()
    let f = try FailedFixture()
    defer { f.clean() }
    for saved in [false, true] {
      for (item, option) in [(Self.pick, "tomorrow"), (Self.review, "dismiss")] {
        var phone = try await f.launch()
        let key = "\(f.mac.id.uuidString.lowercased())/\(item)"
        // Two minutes ago iCloud failed it, so whether it got there isn't known.
        await f.cloud.failWrites(true)
        let sentAt = f.now.addingTimeInterval(-120)
        let id = try phone.sync.outbox.enqueue(.homeAction(card: item, option: option), grant: f.grant, phone: f.phone, now: sentAt)
        await phone.sync.outbox.deliver(id, via: f.cloud, grant: f.grant, now: sentAt)
        await f.cloud.failWrites(false)
        if saved {
          phone = try await f.launch()
        } else {
          try phone.memory.holds = [f.hold(phone, item: item, option: option, findings: [])]
        }
        try f.show(phone, home: f.home(at: f.millis + 1))
        let line = try #require(phone.line(key))
        #expect(phone.remedy(line) == .resend)
        phone.actions.retry(line.action, .resend)
        while phone.memory.saving[key] != nil {
          try await Task.sleep(for: .milliseconds(10))
        }
        #expect(phone.sync.outbox.visibleEntries.map(\.id) == [id])
        #expect(await f.cloud.requests == [id])
        #expect(phone.entry(id)?.state() == .cloudSubmitted)

        // Its Mac sleeps, so it waits; Cancel takes it back, and the pick or card reads as unanswered, now and after a restart.
        try f.show(phone, home: f.home(at: f.millis + 1), asleep: true)
        let waiting = try #require(phone.line(key))
        await phone.actions.cancel(key: key, mac: phone.mac(f), item: waiting.action.item)
        #expect(await f.cloud.requests.isEmpty)
        for now in try await [phone, f.launch()] {
          try f.show(now, home: f.home(at: f.millis + 1))
          #expect(now.line(key) == nil && now.shown(key), "\(item) \(saved)")
        }
        try f.clearOutbox()
        await f.cloud.reset()
      }
    }
  }

  /// A newer read that no longer offers an action counting down stops it before it leaves this iPhone, tapped or swiped, and says why:
  /// as it arrives while Home shows, else as the hold ends. An older read, the same one, one that can't tell, or leaving the app lets
  /// it go, once, for the Mac to decide. One undone never goes.
  @Test func aNewerReadStopsACountingActionItNoLongerOffers() async throws {
    try await onlyASwipesOwnActionStartsDuringAnotherSwipe()
    let f = try FailedFixture()
    defer { f.clean() }
    let phone = try await f.launch()
    phone.memory.frozen = true
    let first = try f.home(at: f.millis)
    func start(_ item: String, _ option: String, control: String = "btomorrow") throws -> HomeHold {
      try f.show(phone, home: first)
      phone.overlays.toast.map { phone.overlays.hide(toast: $0.id) }
      phone.memory.holds = []
      var hold = try f.hold(phone, item: item, option: option, findings: [], control: control)
      hold.phase = .holding
      phone.actions.hold(hold)
      return hold
    }
    func arrives(_ next: ReadAssistantHome, item: String, option: String, control: String) throws -> Bool {
      _ = try start(item, option, control: control)
      try f.show(phone, home: next)
      phone.actions.recheck()
      return phone.memory.holds.isEmpty
    }
    for control in ["btomorrow", HomeHold.swipe] {
      #expect(try arrives(f.home(at: f.millis + 1, without: Self.pick), item: Self.pick, option: "tomorrow", control: control))
      #expect(phone.overlays.toast?.text == "That pick is no longer on today's list")
      // Now a Decide card, which waits there.
      #expect(try arrives(f.home(at: f.millis + 1, carded: Self.pick), item: Self.pick, option: "tomorrow", control: control))
      #expect(phone.overlays.toast?.text == "This card has changed" && phone.shown("\(f.mac.id.uuidString.lowercased())/\(Self.pick)"))
      // With another tab showing, nothing looks at the read as it arrives.
      let hold = try start(Self.pick, "tomorrow", control: control)
      try f.show(phone, home: f.home(at: f.millis + 1, without: Self.pick))
      phone.actions.release(hold.key, startedAt: hold.startedAt)
      #expect(phone.memory.holds.isEmpty && phone.memory.saving.isEmpty && phone.overlays.toast?.text == "That pick is no longer on today's list")
      phone.overlays.toast.map { phone.overlays.hide(toast: $0.id) }
      #expect(try !arrives(f.home(at: f.millis + 1), item: Self.pick, option: "tomorrow", control: control))
      #expect(try !arrives(f.home(at: f.millis, without: Self.pick), item: Self.pick, option: "tomorrow", control: control))
      #expect(try !arrives(f.home(at: f.millis - 1, without: Self.pick), item: Self.pick, option: "tomorrow", control: control))
      #expect(phone.overlays.toast == nil)
    }
    #expect(try arrives(f.home(at: f.millis + 1, without: Self.review), item: Self.review, option: "dismiss", control: HomeHold.swipe))
    #expect(try !arrives(f.home(at: f.millis + 1, without: "decision:q1"), item: "decision:q1", option: "choice.0", control: "ochoice.0"))
    let undone = try start(Self.pick, "tomorrow")
    phone.actions.undo(undone.key)
    phone.actions.release(undone.key, startedAt: undone.startedAt)
    phone.actions.releaseAll()
    #expect(phone.memory.holds.isEmpty && phone.memory.saving.isEmpty)
    #expect(await f.cloud.writes == 0)
    #expect(phone.sync.outbox.visibleEntries.isEmpty)

    // As the user leaves the app it goes whatever the newer read says, once, so what became of it is kept after a restart too.
    let goes = try start(Self.pick, "tomorrow")
    try f.show(phone, home: f.home(at: f.millis + 1, without: Self.pick))
    phone.actions.releaseAll()
    phone.actions.release(goes.key, startedAt: goes.startedAt)
    phone.actions.releaseAll()
    while phone.memory.saving[goes.key] != nil {
      try await Task.sleep(for: .milliseconds(10))
    }
    #expect(phone.sync.outbox.visibleEntries.count == 1 && phone.overlays.toast == nil)
    let saved = try await f.launch().sync.outbox.visibleEntries
    #expect(saved.map(\.id) == phone.sync.outbox.visibleEntries.map(\.id))
  }

  /// A refused action whose pick its Mac then dropped says so until it is cleared, never that it worked, and counts as nothing done.
  /// Once the pick is a Decide card instead, its line doesn't hide the card.
  @Test func aFailedLineOutlastsItsPickAndNeverHidesItsCard() async throws {
    try await aFailureShowsWhateverTheDate()
    try aFinishedAnswersDateFollowsThisIPhonesZone()
    try await aMergeIsNeverAnEarlierFailure()
    try await anAnswerStillOnItsWaySaysSo()
    try await aHeldLineIsDoneOnlyOnceItsMacSaysSo()
    try await aHeldLineWaitsForAMacThatIsAway()
    try await aRefusedMessageCanBeReadInItsChatAfterReopening()
    let f = try FailedFixture()
    defer { f.clean() }
    let phone = try await f.launch()
    let key = "\(f.mac.id.uuidString.lowercased())/\(Self.pick)"
    // Sent just now, so it isn't overdue yet.
    let id = try phone.sync.outbox.enqueue(.homeAction(card: Self.pick, option: "review"), grant: f.grant, phone: f.phone)
    try f.show(phone, home: f.home(at: f.millis))
    phone.memory.holds = try [f.hold(phone, item: Self.pick, option: "review", findings: [])]
    try f.show(phone, home: f.home(at: f.millis + 1, without: Self.pick))
    #expect(phone.queues.failed.isEmpty && phone.queues.sentPick && phone.queues.done == phone.home.done + 1)

    try phone.sync.outbox.adoptLinkReceipt(f.receipt(#require(phone.entry(id)), .rejected, at: f.millis))
    #expect(phone.queues.failed == [key] && !phone.queues.sentPick && phone.queues.done == phone.home.done)
    guard case let .held(_, phase)? = phone.line(key) else {
      Issue.record("no line")
      return
    }
    #expect(phase == .failed(option: "review", message: "This card has changed"))
    // Its time is up, whatever shows; and again after delivery through iCloud starts it over.
    phone.memory.frozen = true
    for delivered in [false, true] {
      if delivered {
        phone.actions.confirmed(key)
      }
      guard case let .lingering(at)? = phone.memory.hold(key)?.phase else {
        Issue.record("the failed line went by itself")
        return
      }
      phone.actions.fade(key, at: at)
      #expect(phone.memory.hold(key) != nil)
    }

    try f.show(phone, home: f.home(at: f.millis + 1, carded: Self.pick))
    let queues = phone.queues
    #expect(queues.pickLines.isEmpty && queues.failed.isEmpty && queues.cardLines.map(\.id) == [key])
    await phone.actions.dismissFailure(key: key, mac: phone.mac(f), item: Self.pick)
    #expect(phone.memory.holds.isEmpty && phone.queues.cards.contains { $0.id == key })
  }
}

// MARK: One answer

private extension FailedAnswerTests {
  /// A task's failed message that was sent again stays set aside over restarts, with 499 answers cleared since, so it can't be sent a
  /// third time.
  func aMessageSentAgainStaysCleared() async throws {
    let f = try FailedFixture()
    defer { f.clean() }
    let phone = try await f.launch()
    (0 ..< 100).forEach { _ in phone.store.clearAnswer(UUID()) }
    let message = RemoteOperation.continueTask(workspaceID: "app", taskID: "00000000-0000-4000-8000-000000000041", expectedTaskVersion: 1, text: "Go on")
    let id = try phone.sync.outbox.enqueue(message, grant: f.grant, phone: f.phone, now: f.tick())
    try phone.sync.outbox.adoptLinkReceipt(f.receipt(#require(phone.entry(id)), .rejected, at: f.millis))
    let failed = try #require(phone.entry(id))
    #expect(await CardSender(store: phone.store, sync: phone.sync, overlays: phone.overlays).sendAgain(failed))
    (0 ..< 499).forEach { _ in phone.store.clearAnswer(UUID()) }
    for _ in 0 ..< 3 {
      let again = try await f.launch()
      let entry = try #require(again.entry(id))
      #expect(await !(CardSender(store: again.store, sync: again.sync, overlays: again.overlays).sendAgain(entry)))
      #expect(again.store.clearedAnswers.contains(id) && again.sync.outbox.visibleEntries.count == 2)
    }
  }

  /// Own words stay with their question, exactly as they were typed, until their answer is saved, with its Mac online or asleep: a
  /// second one that isn't taken, or a failed save, leaves them. Once it's saved they're cleared, but never newer ones, another
  /// question's, nor those still typed when an option is picked.
  func ownWordsStayUntilTheirAnswerIsSaved() async throws {
    let f = try FailedFixture()
    defer { f.clean() }
    let key = "\(f.mac.id.uuidString.lowercased())/decision:q1"
    for asleep in [false, true] {
      for fails in [false, true] {
        for (option, newer) in [("answer", nil), ("answer", "Mine, and more"), ("choice.0", nil)] as [(String, String?)] {
          let phone = try await f.launch()
          phone.memory.frozen = true
          try f.show(phone, home: f.home(at: f.millis), asleep: asleep)
          let card = try #require(phone.home.cards.first { $0.id == key })
          await f.cloud.failReads(fails)
          phone.memory.typed = [key: " Mine ", "other": "Mine"]
          for _ in 1 ... 2 {
            phone.actions.answer(card, option: option, label: "Mine", text: option == "answer" ? "Mine" : nil)
          }
          let label = "asleep \(asleep) fails \(fails) \(option) newer \(newer ?? "none")"
          #expect(phone.memory.typed == [key: " Mine ", "other": "Mine"], "\(label)")
          if let newer {
            phone.memory.typed[key] = newer
          }
          while phone.memory.saving[key] != nil {
            try await Task.sleep(for: .milliseconds(10))
          }
          let kept = !fails && option == "answer" && newer == nil ? nil : newer ?? " Mine "
          #expect(phone.memory.typed[key] == kept && phone.memory.typed["other"] == "Mine", "\(label): \(phone.memory.typed)")
          #expect(phone.sync.outbox.visibleEntries.count == (fails ? 0 : 1) && (phone.home.cards.first { $0.id == key }?.phase == .idle) == fails, "\(label)")
          await f.cloud.failReads(false)
          try f.clearOutbox()
          await f.cloud.reset()
        }
      }
    }
  }

  /// A card takes one answer from this iPhone, with its Mac online or asleep: no second in its conversation while the first is saved,
  /// on its way, taken or may have run, nor an action held on Home meanwhile, even as the user leaves. One refused can be given again,
  /// and so can a row's step.
  func aCardIsAnsweredOnlyOnce() async throws {
    let f = try FailedFixture()
    defer { f.clean() }
    let question = "decision:q1"
    let key = "\(f.mac.id.uuidString.lowercased())/\(question)"
    func settled(_ phone: Phone) async throws {
      while phone.memory.saving[key] != nil {
        try await Task.sleep(for: .milliseconds(10))
      }
    }
    for asleep in [false, true] {
      for status in [nil, .accepted, .completed, .uncertain, .rejected] as [RequestReceipt.Status?] {
        let phone = try await f.launch()
        phone.memory.frozen = true
        try f.show(phone, home: f.home(at: f.millis), asleep: asleep)
        let card = try #require(phone.home.cards.first { $0.id == key })
        phone.actions.answer(card, option: "choice.0", label: "A")
        phone.actions.answer(card, option: "answer", label: "Mine", text: "Mine")
        try await settled(phone)
        phone.actions.answer(card, option: "answer", label: "Mine", text: "Mine")
        try await settled(phone)
        let sent = phone.sync.outbox.visibleEntries
        #expect(sent.count == 1 && phone.memory.answer?.option == "choice.0", "asleep \(asleep)")
        if let status {
          // A receipt that lands while its send is still on its way is left for a later look, so it is offered until it is kept.
          let receipt = try f.receipt(#require(sent.first), status, at: f.millis)
          #expect(await waitUntil {
            phone.sync.outbox.adoptLinkReceipt(receipt)
            return phone.sync.outbox.visibleEntries.first?.receipt?.status == status
          }, "\(status)")
          phone.actions.answer(card, option: "answer", label: "Mine", text: "Mine")
          try await settled(phone)
          // A rejected answer's resend can enqueue after the save settles; any other status sends nothing more.
          let expected = status == .rejected ? 2 : 1
          #expect(await waitUntil(timeout: .seconds(status == .rejected ? 15 : 0.3)) { phone.sync.outbox.visibleEntries.count == expected },
                  "\(status): \(phone.sync.outbox.visibleEntries.count) sent")
        }
        try f.clearOutbox()
        await f.cloud.reset()
      }
      for leaving in [false, true] {
        let phone = try await f.launch()
        phone.memory.frozen = true
        try f.show(phone, home: f.home(at: f.millis), asleep: asleep)
        let card = try #require(phone.home.cards.first { $0.id == key })
        var held = try f.hold(phone, item: question, option: "choice.1", findings: [], control: "ochoice.1")
        held.phase = .holding
        phone.actions.hold(held)
        phone.actions.answer(card, option: "choice.0", label: "A")
        if leaving {
          phone.actions.releaseAll()
        } else {
          try await settled(phone)
          phone.actions.release(held.key, startedAt: held.startedAt)
        }
        try await settled(phone)
        #expect(phone.sync.outbox.visibleEntries.count == 1 && phone.memory.holds.isEmpty && phone.overlays.toast?.text == "This card has changed")
        try f.clearOutbox()
        await f.cloud.reset()
      }
    }

    let phone = try await f.launch()
    phone.memory.frozen = true
    let row = try #require(f.home(at: f.millis, carded: "row:r1").cards.first { $0.id == "row:r1" })
    for count in [1, 2] {
      let restart = HomeHold(key: "\(f.mac.id.uuidString.lowercased())/row:r1", mac: f.mac.id, subject: .card(row), option: "restart", control: "brestart",
                             present: "Restarting", past: "Restarted", icon: "rotate-cw", hue: .blue, text: nil, findings: nil, startedAt: f.tick())
      phone.memory.holds = [restart]
      phone.actions.release(restart.key, startedAt: restart.startedAt)
      while phone.memory.saving[restart.key] != nil {
        try await Task.sleep(for: .milliseconds(10))
      }
      #expect(phone.sync.outbox.visibleEntries.count == count)
    }
  }
}

// MARK: Swipes

private extension FailedAnswerTests {
  /// While a swipe is on, only the action of a swipe that has ended starts, once; a tap on it or on anything else starts nothing. Undo
  /// takes it back, and nothing was sent.
  func onlyASwipesOwnActionStartsDuringAnotherSwipe() async throws {
    let f = try FailedFixture()
    defer { f.clean() }
    let phone = try await f.launch()
    phone.memory.frozen = true
    try f.show(phone, home: f.home(at: f.millis))
    var swiped = try f.hold(phone, item: Self.pick, option: "tomorrow", findings: [], control: HomeHold.swipe)
    var tapped = try f.hold(phone, item: Self.review, option: "dismiss", findings: [], control: "dismiss")
    swiped.phase = .holding
    tapped.phase = .holding
    phone.memory.swipeMoved = true
    #expect(!phone.actions.hold(swiped) && !phone.actions.hold(tapped) && phone.memory.holds.isEmpty)
    #expect(phone.actions.hold(swiped, endsSwipe: true))
    #expect(!phone.actions.hold(swiped, endsSwipe: true) && !phone.actions.hold(tapped))
    #expect(phone.memory.holds.map(\.key) == [swiped.key])
    phone.actions.undo(swiped.key)
    #expect(phone.memory.holds.isEmpty && phone.shown(swiped.key))
    // Once no swipe is on, a tap starts as before.
    phone.memory.swipeMoved = false
    #expect(phone.actions.hold(tapped))
    phone.actions.undo(tapped.key)
    #expect(await f.cloud.writes == 0)
    #expect(phone.sync.outbox.visibleEntries.isEmpty)
  }
}

// MARK: The Mac's day

private extension FailedAnswerTests {
  /// A failure shows until it's cleared or answered again, whatever its Mac's date: behind this iPhone's, the same, or ahead of it, as
  /// over midnight or in another time zone. Held and after a restart, it never reads as done and never fades. A newer answer replaces
  /// it for good, and Dismiss clears it on any day.
  func aFailureShowsWhateverTheDate() async throws {
    let f = try FailedFixture()
    defer { f.clean() }
    for (item, option, findings) in [(Self.pick, "review", [String]()), (Self.review, "postFindings", ["F-2"])] {
      for status in [RequestReceipt.Status.rejected, .uncertain] {
        var phone = try await f.launch()
        phone.memory.frozen = true
        let key = "\(f.mac.id.uuidString.lowercased())/\(item)"
        let answered = f.tick()
        let operation = RemoteOperation.homeAction(card: item, option: option, text: nil, findings: findings)
        let id = try phone.sync.outbox.enqueue(operation, grant: f.grant, phone: f.phone, now: answered)
        phone.memory.holds = try [f.hold(phone, item: item, option: option, findings: findings)]
        try phone.sync.outbox.adoptLinkReceipt(f.receipt(#require(phone.entry(id)), status, at: f.millis))
        for held in [true, false] {
          if !held {
            phone = try await f.launch()
            phone.memory.frozen = true
          }
          for day in [0, -1, 1, 2, 0] {
            try f.show(phone, home: f.home(at: f.millis + 1, day: f.day(day, from: answered)))
            let line = try #require(phone.line(key), "\(item) \(status) held \(held) day \(day)")
            #expect(phone.remedy(line) != nil && !phone.shown(key), "\(item) \(status) held \(held) day \(day)")
            #expect(phone.queues.done == phone.home.done && !phone.queues.sentPick)
            if held, case let .lingering(at)? = phone.memory.hold(key)?.phase {
              phone.actions.fade(key, at: at)
              #expect(phone.memory.hold(key) != nil && phone.queues.failed == [key], "day \(day)")
            }
          }
        }
        // Answered again, it's gone: while that answer counts, and once its Mac offers the pick or card again.
        let again = try phone.sync.outbox.enqueue(operation, grant: f.grant, phone: f.phone, now: f.tick())
        try phone.sync.outbox.adoptLinkReceipt(f.receipt(#require(phone.entry(again)), .completed, at: f.millis))
        for (day, offered) in [(-1, false), (0, false), (1, true)] {
          try f.show(phone, home: f.home(at: f.millis + 2, day: f.day(day, from: answered)))
          #expect(phone.line(key) == nil && phone.shown(key) == offered, "\(item) day \(day)")
        }
        // Another Mac's date changes nothing.
        try f.show(phone, home: f.home(at: f.millis + 2, day: f.day(0, from: answered)))
        try phone.sync.reads.adopt(ReadViewState(data: .assistantHome(f.home(at: f.millis + 2, day: f.day(1, from: answered))), generatedAt: f.now),
                                   query: .assistantHome, macID: UUID())
        #expect(phone.line(key) == nil && !phone.shown(key))
        try f.clearOutbox()
      }
      for day in [-1, 1] {
        let phone = try await f.launch()
        let key = "\(f.mac.id.uuidString.lowercased())/\(item)"
        let answered = f.tick()
        let id = try phone.sync.outbox.enqueue(.homeAction(card: item, option: option, text: nil, findings: findings), grant: f.grant, phone: f.phone, now: answered)
        try phone.sync.outbox.adoptLinkReceipt(f.receipt(#require(phone.entry(id)), .rejected, at: f.millis))
        try f.show(phone, home: f.home(at: f.millis + 1, day: f.day(day, from: answered)))
        #expect(phone.line(key) != nil)
        await phone.actions.dismissFailure(key: key, mac: phone.mac(f), item: item)
        #expect(phone.line(key) == nil && phone.shown(key), "\(item) day \(day)")
        try f.clearOutbox()
      }
    }
  }

  /// A finished answer's date is this iPhone's, in its own zone: over midnight, in UTC+14, UTC+8 and UTC-8, on the days the clocks
  /// change, and in the zone it's in now, not the one it was tapped in.
  func aFinishedAnswersDateFollowsThisIPhonesZone() throws {
    let f = try FailedFixture()
    defer { f.clean() }
    func counts(_ time: String, on day: String, in zone: String) throws -> Bool {
      let entry = try f.entry(Self.pick, "tomorrow", .completed, at: f.millis, created: #require(try? Date(time, strategy: .iso8601)))
      return try Feed.answer(entry, appliesOn: day, in: #require(TimeZone(identifier: zone))) != nil
    }
    for (zone, midnight) in [("Pacific/Kiritimati", "2026-06-14T10:00:00Z"), ("Asia/Shanghai", "2026-06-14T16:00:00Z"), ("Etc/GMT+8", "2026-06-15T08:00:00Z")] {
      let before = try Date(midnight, strategy: .iso8601).addingTimeInterval(-1).ISO8601Format()
      #expect(try !counts(before, on: "2026-06-15", in: zone) && counts(midnight, on: "2026-06-15", in: zone), "\(zone)")
    }
    // Clocks go back an hour on 1 November 2026, and forward on 8 March.
    for (last, next, day) in [("2026-11-02T07:59:59Z", "2026-11-02T08:00:00Z", "2026-11-02"), ("2026-03-09T06:59:59Z", "2026-03-09T07:00:00Z", "2026-03-09")] {
      #expect(try !counts(last, on: day, in: "America/Los_Angeles") && counts(next, on: day, in: "America/Los_Angeles"), "\(day)")
    }
    // Tapped late in the evening in Shanghai, then taken to each of the others.
    let tapped = "2026-06-15T15:30:00Z"
    for (zone, onTheNextDay) in [("Asia/Shanghai", false), ("Pacific/Kiritimati", true), ("Etc/GMT+8", false)] {
      #expect(try counts(tapped, on: "2026-06-15", in: zone) && counts(tapped, on: "2026-06-16", in: zone) == onTheNextDay, "\(zone)")
    }
  }

  /// A Merge sends its Mac no answer, so a failure on its pick, however old, never speaks for it, listed or gone; its line goes in time.
  func aMergeIsNeverAnEarlierFailure() async throws {
    let f = try FailedFixture()
    defer { f.clean() }
    let phone = try await f.launch()
    phone.memory.frozen = true
    let key = "\(f.mac.id.uuidString.lowercased())/\(Self.pick)"
    let answered = f.tick()
    let id = try phone.sync.outbox.enqueue(.homeAction(card: Self.pick, option: "tomorrow"), grant: f.grant, phone: f.phone, now: answered)
    try phone.sync.outbox.adoptLinkReceipt(f.receipt(#require(phone.entry(id)), .rejected, at: f.millis))
    phone.memory.holds = try [f.hold(phone, item: Self.pick, option: "merge", findings: [])]
    for day in [-1, 0, 1] {
      for without in [nil, Self.pick] {
        try f.show(phone, home: f.home(at: f.millis + 1, without: without, day: f.day(day, from: answered)))
        guard case let .held(hold, phase)? = phone.line(key) else {
          Issue.record("no line for a Merge, day \(day)")
          return
        }
        #expect(hold.merges && phase == .idle && phone.queues.failed.isEmpty && phone.queues.sentPick, "day \(day) \(without ?? "listed")")
      }
    }
    guard case let .lingering(at)? = phone.memory.hold(key)?.phase else {
      Issue.record("no Merge line")
      return
    }
    phone.actions.fade(key, at: at)
    #expect(phone.memory.hold(key) == nil)
  }

  /// An answer its Mac may still take is never offered to be answered twice, on any date, and never reads as done. On its Mac's next day
  /// it says that it's still on its way, also after a restart. Cancel takes it back, its Mac's answer settles it, and once the
  /// request expires the user can act again.
  func anAnswerStillOnItsWaySaysSo() async throws {
    let f = try FailedFixture()
    defer { f.clean() }
    for item in [Self.pick, Self.review] {
      let key = "\(f.mac.id.uuidString.lowercased())/\(item)"
      let option = item == Self.pick ? "tomorrow" : "dismiss"
      for end in ["cancel", "taken", "refused"] {
        var phone = try await f.launch()
        phone.memory.frozen = true
        // Just now, so it isn't overdue.
        let answered = Date.now
        let id = try phone.sync.outbox.enqueue(.homeAction(card: item, option: option), grant: f.grant, phone: f.phone, now: answered)
        phone.memory.holds = try [f.hold(phone, item: item, option: option, findings: [])]
        for (day, without) in [(0, nil), (1, nil), (0, item), (1, item)] {
          try f.show(phone, home: f.home(at: f.millis + 1, without: without, day: f.day(day, from: answered)))
          guard case let .held(_, phase)? = phone.line(key) else {
            Issue.record("no line, \(item) day \(day)")
            return
          }
          #expect(phase == .sending(option: option) && !phone.shown(key), "\(item) day \(day) \(without ?? "listed")")
        }
        phone = try await f.launch()
        phone.memory.frozen = true
        try f.show(phone, home: f.home(at: f.millis + 1, day: f.day(0, from: answered)))
        #expect(phone.line(key) == nil && !phone.shown(key))
        try f.show(phone, home: f.home(at: f.millis + 1, day: f.day(1, from: answered)))
        let late: CardPhase? = switch phone.line(key) {
        case let .waiting(card)?: card.phase
        case let .waitingPick(pick)?: pick.phase
        case .held?, nil: nil
        }
        #expect(late == .sending(option: option) && !phone.shown(key) && phone.actions.answered(key, item: item, on: phone.mac(f)), "\(item)")
        try f.show(phone, home: f.home(at: f.millis + 1, day: f.day(1, from: answered)), asleep: true)
        #expect(phone.line(key) != nil && !phone.shown(key), "asleep")
        try f.show(phone, home: f.home(at: f.millis + 1, day: f.day(1, from: answered)))
        switch end {
        case "cancel": await phone.actions.cancel(key: key, mac: phone.mac(f), item: item)
        default: try phone.sync.outbox.adoptLinkReceipt(f.receipt(#require(phone.entry(id)), end == "taken" ? .completed : .rejected, at: f.millis))
        }
        #expect(phone.shown(key) == (end != "refused") && (phone.line(key) != nil) == (end == "refused"), "\(item) \(end)")
        #expect(!phone.actions.answered(key, item: item, on: phone.mac(f)), "\(item) \(end)")
        try f.clearOutbox()
        await f.cloud.reset()
      }
    }
    // Expired without an answer, its result is unknown if it may have left, and a second answer waits for the user to clear it.
    let expired = f.now.addingTimeInterval(86401)
    #expect(try f.entry(Self.pick, "tomorrow", delivery: .cloudSubmitted).state(now: expired) == .outcomeUnknown)
    #expect(try f.entry(Self.pick, "tomorrow", delivery: .localUnsent).state(now: expired) == .expiredUnsent)
    for (state, again) in [(OutboxEntry.State.rejected, true), (.expiredUnsent, true), (.outcomeUnknown, false), (.uncertain, false), (.accepted, false),
                           (.completed, false), (.localUnsent, false), (.deliveryUnconfirmed, false), (.cloudSubmitted, false)]
    {
      #expect(state.neverRan == again, "\(state)")
    }
  }
}

// MARK: Refused messages

private extension FailedAnswerTests {
  /// Words that guide a reply can be longer than a message. When the reply ends before they're sent, they go as a message, which the
  /// Mac refuses. Once the app reopens, all of them are still in their chat, with why and a way to send them again, until the user
  /// clears them. They're only in their own chat.
  func aRefusedMessageCanBeReadInItsChatAfterReopening() async throws {
    let f = try FailedFixture()
    defer { f.clean() }
    let chat = UUID().uuidString.lowercased()
    let words = String(repeating: "a", count: Composer.maximumMessageUnits + 1 - 14) + " What needs me"
    let refusal = "The Assistant message is too long"
    var phone = try await f.launch()
    let id = try phone.sync.outbox.enqueue(.assistantMessage(conversationID: chat, text: words, context: AssistantContext()), grant: f.grant, phone: f.phone)
    try phone.sync.outbox.adoptLinkReceipt(f.receipt(#require(phone.entry(id)), .rejected, at: f.millis, message: refusal))
    for launch in 0 ... 1 {
      if launch == 1 {
        phone = try await f.launch()
      }
      let entry = try #require(phone.entry(id), "launch \(launch)")
      let sent = try #require(SentMessage(entry, linked: false, now: .now))
      // The chat was there before, and its read doesn't have the refused message.
      let progress = ChatProgress([sent], read: ReadViewState(generatedAt: .now), now: .now)
      #expect(progress.unshown.map(\.message.text) == [words] && progress.unshown.map(\.delivery) == [.failed(.again)] && progress.line == nil, "launch \(launch)")
      #expect(sent.state.failure(reason: sent.reason, mac: phone.mac(f)) == "Not sent · \(refusal)")
      guard case let .assistantMessage(conversation, _, _) = entry.request.operation else {
        Issue.record("not a message")
        return
      }
      #expect(conversation == chat)
    }
    // It stays saved for as long as any settled request does.
    #expect(try #require(phone.entry(id)).isFinal)
    phone.store.clearAnswer(id)
    #expect(phone.store.clearedAnswers.contains(id))
  }
}

// MARK: Held lines

private extension FailedAnswerTests {
  /// From the end of its hold until its Mac says it's done, a line says it's being sent, also once its Mac took it, and never goes by
  /// itself. Then it's done, lingers once and goes. Refused or unknown, it goes straight to that, never by way of done. By the link
  /// or through slow iCloud, listed or not. One that couldn't be saved, or was taken back, leaves no line, and its card shows.
  func aHeldLineIsDoneOnlyOnceItsMacSaysSo() async throws {
    let f = try FailedFixture()
    defer { f.clean() }
    for item in [Self.pick, Self.review] {
      let key = "\(f.mac.id.uuidString.lowercased())/\(item)"
      let option = item == Self.pick ? "tomorrow" : "dismiss"
      for (slow, outcome) in [(false, RequestReceipt.Status.completed), (true, .completed), (false, .rejected), (true, .uncertain)] {
        let phone = try await f.launch()
        phone.memory.frozen = true
        // Slow: two minutes ago, and in iCloud since.
        let sentAt = slow ? f.now.addingTimeInterval(-120) : Date.now
        let id = try phone.sync.outbox.enqueue(.homeAction(card: item, option: option), grant: f.grant, phone: f.phone, now: sentAt)
        if slow {
          await phone.sync.outbox.deliver(id, via: f.cloud, grant: f.grant, now: sentAt)
        }
        phone.memory.holds = try [f.hold(phone, item: item, option: option, findings: [])]
        func says(_ without: String?) throws -> CardPhase? {
          try f.show(phone, home: f.home(at: f.millis + 1, without: without))
          if case let .held(hold, phase)? = phone.line(key) {
            if case let .lingering(at) = hold.phase {
              phone.actions.fade(key, at: at)
            }
            return phase
          }
          return nil
        }
        for accepted in [false, true] {
          if accepted {
            try phone.sync.outbox.adoptLinkReceipt(f.receipt(#require(phone.entry(id)), .accepted, at: f.millis))
          }
          for without in [nil, item] {
            #expect(try says(without) == .sending(option: option) && phone.memory.hold(key) != nil, "\(item) slow \(slow) accepted \(accepted)")
            #expect(phone.queues.confirmed.isEmpty && phone.queues.failed.isEmpty)
          }
        }
        try phone.sync.outbox.adoptLinkReceipt(f.receipt(#require(phone.entry(id)), outcome, at: f.millis + 1, revision: 2))
        try f.show(phone, home: f.home(at: f.millis + 1))
        #expect(phone.queues.confirmed == (outcome == .completed ? [key] : []) && phone.queues.failed == (outcome == .completed ? [] : [key]), "\(outcome)")
        if outcome == .completed {
          // Its time had run out, so it lingers again, once, as it's confirmed or as Home shows again.
          phone.memory.holds[0].phase = .lingering(at: f.now.addingTimeInterval(-60))
          phone.actions.confirmedMeanwhile(phone.queues.confirmed)
          let lingers = phone.memory.hold(key)?.phase
          #expect(lingers != .lingering(at: f.now.addingTimeInterval(-60)))
          phone.actions.confirmedMeanwhile(phone.queues.confirmed)
          #expect(phone.memory.hold(key)?.phase == lingers)
          if case let .lingering(at)? = lingers {
            phone.actions.fade(key, at: at)
          }
          #expect(phone.memory.hold(key) == nil && !phone.shown(key))
        } else {
          #expect(try says(nil) != .sending(option: option) && phone.memory.hold(key) != nil, "\(outcome)")
        }
        // After a restart, nothing says it's done; a failure shows while its card or pick is listed.
        let again = try await f.launch()
        try f.show(again, home: f.home(at: f.millis + 1))
        #expect((again.line(key) != nil) == (outcome != .completed) && !again.shown(key), "\(outcome)")
        try f.clearOutbox()
        await f.cloud.reset()
      }

      // Never saved, or taken back in its conversation.
      let phone = try await f.launch()
      try f.show(phone, home: f.home(at: f.millis))
      phone.memory.holds = try [f.hold(phone, item: item, option: option, findings: [])]
      #expect(phone.line(key) == nil && phone.shown(key), "\(item)")
    }
  }

  /// While its Mac sleeps or is offline, a line waits for it with Cancel and never fades or says it's done; Cancel brings its card back.
  func aHeldLineWaitsForAMacThatIsAway() async throws {
    let f = try FailedFixture()
    defer { f.clean() }
    let phone = try await f.launch()
    phone.memory.frozen = true
    let key = "\(f.mac.id.uuidString.lowercased())/\(Self.pick)"
    _ = try phone.sync.outbox.enqueue(.homeAction(card: Self.pick, option: "tomorrow"), grant: f.grant, phone: f.phone)
    phone.memory.holds = try [f.hold(phone, item: Self.pick, option: "tomorrow", findings: [])]
    try f.show(phone, home: f.home(at: f.millis + 1), asleep: true)
    guard case let .held(hold, .queued)? = phone.line(key), case let .lingering(at) = hold.phase else {
      Issue.record("no waiting line")
      return
    }
    phone.actions.fade(key, at: at)
    #expect(phone.memory.hold(key) != nil && !phone.shown(key))
    await phone.actions.cancel(key: key, mac: phone.mac(f), item: Self.pick)
    #expect(phone.line(key) == nil && phone.shown(key))

    for state in [MacState.asleep, .offline(since: f.now)] {
      let store = try AppStore(defaults: #require(UserDefaults(suiteName: "away-\(UUID())")), recentFile: nil)
      let sync = CompanionSyncService(isEnabled: false)
      sync.enterSample(store: store, board: .busy)
      store.previewMacStates[SampleData.studio] = state
      let memory = HomeMemory()
      memory.frozen = true
      let actions = HomeActions(store: store, sync: sync, overlays: Overlays(), shell: Shell(), memory: memory)
      let pick = try #require(Feed(store: store, sync: sync).home(memory: memory).picks.first)
      let away = HomeHold(key: pick.id, mac: SampleData.studio, subject: .pick(pick.value), option: "tomorrow", control: "btomorrow", present: "Setting aside",
                          past: "Tomorrow", icon: "sunrise", hue: .grey, text: nil, findings: nil, startedAt: f.now)
      memory.holds = [away]
      actions.release(away.key, startedAt: away.startedAt)
      for _ in 0 ..< 100 where memory.saving[pick.id] != nil {
        try await Task.sleep(for: .milliseconds(10))
      }
      #expect(actions.phase(away) == .queued(option: "tomorrow"), "\(state)")
      if case let .lingering(at)? = memory.hold(pick.id)?.phase {
        actions.fade(pick.id, at: at)
      }
      #expect(memory.hold(pick.id) != nil, "\(state)")
    }
  }
}

// MARK: Fixture

/// This iPhone as one launch of the app has it.
@MainActor
private struct Phone {
  let store: AppStore
  let sync: CompanionSyncService
  let memory = HomeMemory()
  let overlays = Overlays()
  let shell = Shell()

  var actions: HomeActions {
    HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory)
  }

  var home: HomeModel {
    Feed(store: store, sync: sync).home(memory: memory)
  }

  var queues: HomeQueues {
    HomeQueues(home: home, memory: memory, phase: actions.phase)
  }

  func line(_ key: String) -> FoldedLine? {
    (queues.cardLines + queues.pickLines).first { $0.id == key }
  }

  /// Drawn as an open card or pick, to act on.
  func shown(_ key: String) -> Bool {
    queues.cards.contains { $0.id == key } || queues.picks.contains { $0.id == key }
  }

  func entry(_ id: UUID) -> OutboxEntry? {
    sync.outbox.visibleEntries.first { $0.id == id }
  }

  func mac(_ f: FailedFixture) -> MacBadge {
    Feed(store: store, sync: sync).mac(f.mac.id)
  }

  func remedy(_ line: FoldedLine) -> Remedy? {
    let phase: CardPhase = switch line {
    case let .held(_, phase): phase
    case let .waiting(card): card.phase
    case let .waitingPick(pick): pick.phase
    }
    guard case .failed = phase else { return nil }
    return actions.remedy(phase, key: line.id, mac: Feed(store: store, sync: sync).mac(line.action.mac), item: line.action.item, place: line.place(memory))
  }
}

/// A paired Mac and phone, whose saved requests, pairing and cleared answers outlive each launch.
@MainActor
private final class FailedFixture {
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let scope = String(repeating: "a", count: 64)
  let now = Date.now
  let cloud = AnswerCloud(scope: String(repeating: "a", count: 64))
  let grant: PairingGrant
  private let suite = "failed-answers-\(UUID())"
  private let folder = FileManager.default.temporaryDirectory.appending(path: "failed-answers-\(UUID())", directoryHint: .isDirectory)
  private let source: SourceRevision
  private var ticks = 0
  /// Each launch's requests, which still save themselves again once iCloud takes them.
  private var outboxes: [RemoteOutbox] = []

  var millis: Int64 {
    Int64(now.timeIntervalSince1970 * 1000)
  }

  init() throws {
    source = try SourceRevision(epoch: UUID(), revision: 0)
    let issued = Int64(now.timeIntervalSince1970 * 1000) - 3_600_000
    grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: scope, macName: "Test Mac", macPublicKey: mac.publicIdentity.publicKey,
                             phoneID: phone.id, phoneName: "Test iPhone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: issued,
                             expiresAt: issued + 30 * 86_400_000, revision: 1, status: .active)
    // As the app saves a pairing.
    struct Saved: Encodable {
      let scope: String
      let pending: [PendingPairing]
      let paired: [PairedMac]
    }
    try defaults.set(JSONEncoder().encode(Saved(scope: scope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
  }

  private var defaults: UserDefaults {
    get throws { try #require(UserDefaults(suiteName: suite)) }
  }

  private var outboxFile: URL {
    folder.appending(path: "requests.json")
  }

  /// Opens the app again on what it saved: its pairing, requests and cleared answers.
  func launch() async throws -> Phone {
    try await cloud.publish(grant: grant, source: source, mac: mac, now: millis)
    let cloud = cloud
    let phone = phone
    let store = try AppStore(defaults: defaults, recentFile: nil)
    let sync = try CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, outboxFile: outboxFile, failureLog: nil, makeCloud: { cloud },
                                        identity: { phone }, publicIdentity: { try phone.publicIdentity })
    await sync.refresh(store: store)
    _ = try #require(sync.activeGrant(mac.id))
    outboxes.append(sync.outbox)
    return Phone(store: store, sync: sync)
  }

  /// The next launch starts with no saved requests. The earlier ones stop first, as when the app quits: a request still on its way to
  /// iCloud saves the file again once it gets there, and the next launch would find it answered.
  func clearOutbox() throws {
    outboxes.forEach { $0.suspend() }
    try? FileManager.default.removeItem(at: outboxFile)
  }

  func clean() {
    UserDefaults.standard.removePersistentDomain(forName: suite)
    try? FileManager.default.removeItem(at: folder)
  }

  /// Each answer a moment after the one before, so the newest is never in doubt.
  func tick() -> Date {
    ticks += 1
    return now.addingTimeInterval(-60 + TimeInterval(ticks) / 10)
  }

  /// The date `days` after `date`'s, as Home compares it.
  func day(_ days: Int, from date: Date) -> String {
    let format = DateFormatter()
    format.locale = Locale(identifier: "en_US_POSIX")
    format.dateFormat = "yyyy-MM-dd"
    return format.string(from: Calendar.current.date(byAdding: .day, value: days, to: date) ?? date)
  }

  func show(_ phone: Phone, home: ReadAssistantHome, asleep: Bool = false) throws {
    let snapshot = try MacSnapshot(source: source, macID: mac.id, accountScope: scope, macName: "Test Mac", publishedAt: millis, expiresAt: millis + 86_400_000,
                                   snapshot: SnapshotProjection(tasks: [], truncated: false, attention: []), sleepingSince: asleep ? millis : nil)
    phone.store.replaceConnectedSnapshots([snapshot])
    phone.sync.reads.adopt(ReadViewState(sourceGrant: grant, data: .assistantHome(home), generatedAt: now), query: .assistantHome, macID: mac.id)
  }

  /// The sample's Home, made at `at` by the Mac's clock.
  func home(at: Int64, without: String? = nil, carded: String? = nil, less: Bool = true, extraPicks: Int = 0, finished: Bool = true,
            day: String? = nil) throws -> ReadAssistantHome
  {
    var json = SampleHome.home(.busy, travel: false, now: now)
    json["generatedAt"] = at
    if let day {
      json["day"] = day
    }
    var cards = try #require(json["cards"] as? [[String: Any]])
    var picks = try #require(json["picks"] as? [[String: Any]])
    for index in picks.indices {
      picks[index]["less"] = less
    }
    let spare = picks[0]
    picks += (0 ..< extraPicks).map { number in spare.merging(["id": "pick:extra\(number)"]) { $1 } }
    if let carded, let mention = cards.first(where: { $0["kind"] as? String == "mention" }) {
      cards.append(mention.merging(["id": carded]) { $1 })
    }
    json["cards"] = cards.filter { $0["id"] as? String != without }
    json["picks"] = Array(picks.filter { $0["id"] as? String != without && $0["id"] as? String != carded }.prefix(ReadAssistantHome.pickLimit))
    // The sample already handled its first pick; here it is still open.
    json["work"] = (json["work"] as? [[String: Any]])?.filter { $0["id"] as? String != picks[0]["id"] as? String }
    if !finished {
      json["work"] = [Any]()
      json["decisions"] = [Any]()
    }
    guard case let .assistantHome(home) = try ReadData.decode(JSONSerialization.data(withJSONObject: json), query: .assistantHome) else { throw PairingError.invalidData }
    return home
  }

  /// A request in the state a Mac's answer, or none, leaves it in.
  func entry(_ item: String, _ option: String, _ status: RequestReceipt.Status? = nil, at: Int64 = 0, delivery: OutboxEntry.Delivery = .cloudSubmitted,
             created: Date? = nil) throws -> OutboxEntry
  {
    let created = created ?? now.addingTimeInterval(-1)
    let request = try RemoteRequest(requestID: UUID(), phoneID: phone.id, destinationMacID: mac.id, accountScope: scope, createdAt: created,
                                    expiresAt: created.addingTimeInterval(86400), operation: .homeAction(card: item, option: option))
    let entry = try OutboxEntry(signedRequest: phone.sign(request: request, grantID: grant.grantID), macPublicKey: grant.macPublicKey,
                                phonePublicKey: phone.publicIdentity.publicKey, delivery: delivery)
    guard let status else { return entry }
    return try OutboxEntry(signedRequest: entry.signedRequest, macPublicKey: grant.macPublicKey, phonePublicKey: phone.publicIdentity.publicKey, delivery: delivery,
                           signedReceipt: receipt(entry, status, at: at))
  }

  /// The Mac's signed answer, as the link carries it.
  func receipt(_ entry: OutboxEntry, _ status: RequestReceipt.Status, at: Int64, revision: Int64 = 1, message: String? = nil) throws -> SignedPayload {
    try mac.sign(payload: RequestReceipt(requestID: entry.id, grantID: grant.grantID, phoneID: phone.id, macID: mac.id, accountScope: scope,
                                         wireHash: RequestReceipt.hash(of: entry.signedRequest),
                                         requestExpiresAt: Int64((entry.request.expiresAt.timeIntervalSince1970 * 1000).rounded()), revision: revision, status: status,
                                         protectedOutcome: !status.isTerminal, message: message ?? (status == .rejected ? "This card has changed" : "Done"), acceptedAt: entry.receipt?.acceptedAt ?? at, updatedAt: at,
                                         expiresAt: millis + 30 * 86_400_000).encoded(), purpose: .remoteReceipt)
  }

  /// A held action once its hold ended, on the card or pick as it was drawn.
  func hold(_: Phone, item: String, option: String, findings: [String], control: String = "btomorrow") throws -> HomeHold {
    let home = try home(at: millis)
    let subject = try home.picks.first { $0.id == item }.map { HomeHold.Subject.pick($0) } ?? .card(#require(home.cards.first { $0.id == item }))
    var hold = HomeHold(key: "\(mac.id.uuidString.lowercased())/\(item)", mac: mac.id, subject: subject, option: option, control: control, present: "Setting aside",
                        past: "Tomorrow", icon: "sunrise", hue: .grey, text: nil, findings: findings.isEmpty ? nil : findings, startedAt: now)
    hold.phase = .lingering(at: now)
    return hold
  }
}

/// iCloud, holding what each side saved and counting what this iPhone sent.
private actor AnswerCloud: CompanionCloud {
  private let scope: String
  private var documents: [String: CloudDocument] = [:]
  private var failing = false
  private var failingReads = false
  /// Requests this iPhone put there, or tried to.
  private(set) var writes = 0
  private(set) var removals: [String] = []

  init(scope: String) {
    self.scope = scope
  }

  /// The requests now waiting for the Mac.
  var requests: [UUID] {
    documents.values.filter { $0.kind == .remoteRequest }
      .compactMap { try? RemoteRequest.decode(RemoteRequestAuthorization.decode(SignedPayload.decode($0.payload).payload).request).requestID }
  }

  func reset() {
    documents = documents.filter { $0.value.kind != .remoteRequest }
    removals = []
    writes = 0
  }

  func failReads(_ value: Bool) {
    failingReads = value
  }

  func failWrites(_ value: Bool) {
    failing = value
  }

  func publish(grant: PairingGrant, source: SourceRevision, mac: DeviceIdentity, now: Int64) throws {
    let checkpoint = try SourceCheckpoint(macID: mac.id, accountScope: scope, source: source, recent: [], publishedAt: now, expiresAt: now + SourceDeletion.retention)
    let key = CloudDocument.key(.pairingGrant, id: grant.grantID)
    documents[key] = try CloudDocument(key: key, kind: .pairingGrant, macID: mac.id, expiresAt: Date(milliseconds: grant.expiresAt),
                                       payload: mac.sign(payload: grant.encoded(), purpose: .pairingGrant).encoded())
    let sources = CloudDocument.key(.sourceCheckpoint, id: mac.id)
    documents[sources] = try CloudDocument(key: sources, kind: .sourceCheckpoint, macID: mac.id, expiresAt: Date(milliseconds: checkpoint.expiresAt),
                                           payload: mac.sign(payload: checkpoint.encoded(), purpose: .sourceCheckpoint).encoded())
  }

  func accountScope() -> String {
    scope
  }

  func ensureChangeSubscription(accountScope _: String, macID _: UUID) {}

  func document(for key: String, macID _: UUID, accountScope _: String) throws -> CloudDocument? {
    if failingReads {
      throw CloudKitConnectionError.connectionFailed
    }
    return documents[key]
  }

  func putDocument(_ document: CloudDocument, accountScope _: String) throws {
    if document.kind == .remoteRequest {
      writes += 1
      if failing {
        throw CloudKitConnectionError.connectionFailed
      }
    }
    documents[document.key] = document
  }

  func removeDocument(_ key: String, macID _: UUID, accountScope _: String, matchingPayload _: Data?) {
    removals.append(key)
    documents[key] = nil
  }

  func contentBytes(accountScope _: String) -> Int64? {
    nil
  }

  func cleanExpiredDocuments(accountScope _: String) {}
}
