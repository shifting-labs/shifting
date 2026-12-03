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
import AVFoundation
import Foundation
@testable import Shifting
import SwiftUI
import Testing
import UIKit

@MainActor
@Suite(.serialized)
struct TalkTests {
  private let center = NotificationCenter()
  private let clock = StillClock()
  private let overlays = Overlays()
  private let holdToTalk = "Hold to talk"
  private let stopped = "On-device dictation stopped. Please try again or type your message."

  @Test func releaseTranscribesThenSendsAfterTheDelay() async throws {
    try await withDelay(1) {
      let driver = VoiceDriverStub()
      let talk = talk(driver)
      var sent: [String] = []
      talk.begin("home", overlays: overlays, send: { sent.append($0) }, edit: { _ in Issue.record("Edited") })
      try await until { talk.isRecording }
      talk.release()
      #expect(talk.phase == .transcribing)
      try await until { driver.count(.finish) == 1 }
      driver.receive?(.transcript("What needs me", isFinal: true))
      #expect(talk.phase == .pending(left: 1) && talk.text == "What needs me")
      try await until { !sent.isEmpty }
      #expect(sent == ["What needs me"] && talk.phase == nil && talk.target == nil)
    }
  }

  /// Even when the recording fails or ends by itself before the finger lifts. A field that moves from under a still finger, as
  /// when the keyboard closes, is no slide.
  @Test func slidingAwayDiscardsTheRecording() async throws {
    let press = TalkPress(clock: clock)
    #expect(!press.slidAway(to: .zero))
    press.place(CGRect(x: 100, y: 300, width: 200, height: 44))
    let still = CGPoint(x: 203, y: 320)
    let away = [CGPoint(x: 49, y: 320), CGPoint(x: 351, y: 320), CGPoint(x: 200, y: 229), CGPoint(x: 200, y: 395)]
    #expect(!press.slidAway(to: still) && away.allSatisfy(press.slidAway))
    press.place(CGRect(x: 100, y: 610, width: 200, height: 44))
    #expect(!press.slidAway(to: still) && away.allSatisfy(press.slidAway))
    // The panel above a composer makes the field larger, and so the way out of it longer.
    press.place(CGRect(x: 20, y: 240, width: 300, height: 104))
    #expect(!press.slidAway(to: CGPoint(x: 200, y: 180)) && press.slidAway(to: CGPoint(x: 200, y: 169)))
    press.place(nil)
    #expect(!press.slidAway(to: .zero))

    for ending in [nil, VoiceRecognitionEvent.failed, .transcript("Discard me", isFinal: true)] {
      let driver = VoiceDriverStub()
      let talk = talk(driver)
      begin(talk)
      try await until { talk.isRecording }
      talk.arm(true)
      #expect(talk.phase == .recording(cancel: true))
      if let ending {
        driver.receive?(ending)
      } else {
        talk.release()
      }
      #expect(talk.phase == nil && overlays.toast?.text == "Recording discarded")
      try await until { driver.calls.last == .cancel }
      #expect(driver.count(.finish) == 0 && !driver.isOn)
    }
  }

  @Test func reviewFirstWaitsAndEditHandsTheTextBack() async throws {
    try await endingAFieldStopsItWhateverItDoes()
    try await aClosedTaskFieldEndsOnlyItsOwnTalk()
    try await aClosingSheetEndsItsTalkAtOnce()
    try await wordsToReviewGoWithTheirSheet()
    try await anotherMacOnHomeEndsItsTalk()
    try await withDelay(0) {
      let driver = VoiceDriverStub()
      let talk = talk(driver)
      var edited: [String] = []
      talk.begin("home", overlays: overlays, send: { _ in Issue.record("Sent") }, edit: { edited.append($0) })
      try await until { talk.isRecording }
      talk.release()
      driver.receive?(.transcript("Keep it short", isFinal: true))
      #expect(talk.phase == .pending(left: nil))
      try await Task.sleep(for: .milliseconds(1200))
      #expect(talk.phase == .pending(left: nil))
      talk.edit()
      #expect(edited == ["Keep it short"] && talk.reviewing == "home" && talk.phase == nil)
    }
  }

  @Test func silenceOrFailureSaysSoWithoutSending() async throws {
    let endings: [(VoiceRecognitionEvent, String)] = [(.transcript(" ", isFinal: true), holdToTalk), (.failed, stopped)]
    for (event, toast) in endings {
      for released in [true, false] {
        let driver = VoiceDriverStub()
        let talk = talk(driver)
        begin(talk)
        try await until { talk.isRecording }
        if released {
          talk.release()
        }
        driver.receive?(event)
        #expect(talk.phase == nil && takeToast() == toast, "released: \(released)")
        try await until { driver.calls.last == .cancel && !driver.isOn }
      }
    }
  }

  /// Opening blocks its own thread, never the main one, and the panel doesn't listen until the microphone is on.
  @Test func theMainActorIsFreeWhileTheMicrophoneOpens() async throws {
    for moment in Stuck.allCases {
      try await aHoldBehindAStuckCallEndsAndNeverStartsLater(moment)
    }
    try await aPermissionPromptHasNoTimeLimit()
    let driver = VoiceDriverStub { $0.blocks = true }
    let talk = talk(driver)
    begin(talk)
    try await until { driver.count(.open) == 1 }
    #expect(talk.isHeld && !talk.isRecording && driver.receive == nil)
    driver.proceed()
    try await until { talk.isRecording }
    #expect(driver.isOn)
    talk.end()
    try await until { !driver.isOn }
  }

  /// Let go at once, or while the microphone opens: it says so, and the late start never turns the microphone on.
  @Test(arguments: [true, false])
  func lettingGoTooEarlyNeverTurnsTheMicrophoneOn(atOnce: Bool) async throws {
    let driver = VoiceDriverStub { $0.blocks = true }
    let talk = talk(driver)
    begin(talk)
    if !atOnce {
      try await until { driver.count(.open) == 1 }
    }
    talk.release()
    #expect(talk.phase == nil && takeToast() == holdToTalk)
    driver.proceed()
    try await until { driver.calls.last == .cancel }
    try await settle()
    #expect(driver.count(.start) == 0 && !driver.isOn && talk.phase == nil)
  }

  /// A new recording waits for the last one to close, and neither the last one's late start nor its late words reach it.
  @Test func aNewRecordingStartsOnceTheLastOneHasClosed() async throws {
    try await withDelay(0) {
      let driver = VoiceDriverStub { $0.blocks = true }
      let talk = talk(driver)
      begin(talk)
      try await until { driver.count(.open) == 1 }
      begin(talk, "opened late")
      driver.proceed()
      driver.proceed()
      try await until { talk.isRecording }
      let late = driver.receive
      begin(talk, "again")
      driver.proceed()
      try await until { driver.count(.open) == 3 && talk.isRecording }
      let asked = driver.calls.filter { ![.speech, .microphone].contains($0) }
      #expect(asked == [.prepare, .open, .cancel, .prepare, .open, .start, .cancel, .prepare, .open, .start])
      late?(.failed)
      late?(.transcript("Old words", isFinal: true))
      #expect(talk.isRecording && talk.target == "again" && driver.isOn && overlays.toast == nil)
      talk.release()
      driver.receive?(.transcript("New words", isFinal: true))
      #expect(talk.phase == .pending(left: nil) && talk.text == "New words")
      talk.end()
    }
  }

  /// iOS's prompt takes the finger off the field. Nothing records by itself after it, even under a finger that stayed; the
  /// next hold does.
  @Test(arguments: [true, false])
  func permissionAsksForAnotherHold(lifted: Bool) async throws {
    let driver = VoiceDriverStub { $0.asks = true; $0.holdsPrompts = true }
    let talk = talk(driver)
    begin(talk)
    try await until { driver.isPrompting }
    if lifted {
      talk.release()
    }
    #expect(talk.isHeld && !talk.isRecording && overlays.toast == nil)
    driver.answer(true)
    try await until { driver.count(.microphone) == 1 && driver.isPrompting }
    driver.answer(true)
    try await until { talk.phase == nil }
    #expect(takeToast() == holdToTalk)
    try await settle()
    #expect(driver.count(.open) == 0)

    driver.set { $0.asks = false; $0.holdsPrompts = false }
    begin(talk)
    try await until { talk.isRecording }
    talk.end()
  }

  @Test func refusedPermissionSaysSoUntilItIsAllowed() async throws {
    let driver = VoiceDriverStub { $0.asks = true; $0.holdsPrompts = true }
    let talk = talk(driver)
    begin(talk)
    try await until { driver.isPrompting }
    talk.release()
    driver.answer(false)
    try await until { talk.phase == nil }
    #expect(takeToast() == "Allow Speech Recognition for Shifting in Settings to use dictation.")

    driver.set { $0 = .init(); $0.microphoneAllowed = false }
    begin(talk)
    try await until { talk.phase == nil }
    #expect(takeToast() == "Allow Microphone access for Shifting in Settings to use dictation.")
    #expect(driver.count(.open) == 0)

    driver.set { $0.microphoneAllowed = true }
    begin(talk)
    try await until { talk.isRecording }
    talk.end()
  }

  /// Only what takes the microphone stops a recording, and it says so.
  @Test func onlyLosingTheMicrophoneStopsTheRecording() async throws {
    let driver = VoiceDriverStub()
    let talk = talk(driver)
    for lost in [interruption(.began), route(.oldDeviceUnavailable), route(.newDeviceAvailable), route(.noSuitableRouteForCategory)] {
      begin(talk)
      try await until { talk.isRecording }
      center.post(interruption(.ended))
      center.post(route(.categoryChange))
      center.post(route(.routeConfigurationChange))
      try await settle()
      #expect(talk.isRecording && driver.isOn)
      center.post(lost)
      try await until { talk.phase == nil && !driver.isOn }
      #expect(takeToast() == stopped)
    }
    // Once the microphone is off, its words still come.
    begin(talk)
    try await until { talk.isRecording }
    talk.release()
    center.post(interruption(.began))
    center.post(route(.oldDeviceUnavailable))
    try await settle()
    #expect(talk.phase == .transcribing && overlays.toast == nil)
    talk.end()
  }

  /// At once, while the microphone opens, while it listens and while its words are on their way.
  @Test func leavingTheAppTurnsTheMicrophoneOffWithoutAMessage() async throws {
    for moment in Stays.Moment.allCases {
      try await theTimeToCloseIsGivenBackOnce(moment)
    }
    try await aRecordingStartedWhileTheLastClosesEndsWithTheApp()
    try await aLateCloseNeverEndsTheNextRecording()
    for step in 0 ..< 4 {
      let driver = VoiceDriverStub { $0.blocks = true }
      let talk = talk(driver)
      begin(talk)
      if step > 0 {
        try await until { driver.count(.open) == 1 }
      }
      if step > 1 {
        driver.proceed()
        try await until { talk.isRecording }
      }
      if step > 2 {
        talk.release()
      }
      center.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
      #expect(talk.phase == nil && overlays.toast == nil, "step \(step)")
      driver.proceed()
      try await until { driver.calls.last == .cancel }
      try await settle()
      #expect(driver.count(.start) == (step > 1 ? 1 : 0) && !driver.isOn, "step \(step)")
    }
  }

  /// After 60 seconds the microphone is off but the words are kept; one that never gets its last words says so after 5.
  @Test func theTimeLimitsKeepTheWordsOrSaySo() async throws {
    try await withDelay(0) {
      for finishes in [true, false] {
        let driver = VoiceDriverStub()
        let talk = talk(driver)
        begin(talk)
        try await until { talk.isRecording && clock.waits == 1 }
        clock.advance(by: .seconds(60))
        try await until { !driver.isOn && clock.waits == 1 }
        #expect(talk.isHeld && !talk.isRecording)
        talk.release()
        #expect(talk.phase == .transcribing)
        if finishes {
          driver.receive?(.transcript("A long message", isFinal: true))
          #expect(talk.phase == .pending(left: nil) && talk.text == "A long message")
          talk.end()
        } else {
          clock.advance(by: .seconds(5))
          try await until { talk.phase == nil }
          #expect(takeToast() == "Dictation could not finish on this iPhone. Please try again.")
        }
      }
    }
  }

  /// Until the hold begins, a finger gets only the recognizer ready; a tap or a scroll drops it.
  @Test func onlyAHoldAsksOrRecords() async throws {
    let driver = VoiceDriverStub { $0.asks = true }
    let voice = VoiceInputService(driver: driver, notifications: center, clock: clock)
    let press = TalkPress(clock: clock)
    press.down(for: .milliseconds(450), voice: voice) { Issue.record("Held") }
    try await until { driver.calls == [.prepare] && clock.waits == 1 }
    clock.advance(by: .milliseconds(449))
    #expect(press.tapped(distance: 2))
    try await until { driver.calls == [.prepare, .cancel] }
    // It moved, so it scrolls.
    press.down(for: .milliseconds(450), voice: voice) { Issue.record("Held") }
    try await until { clock.waits == 1 }
    press.release()
    clock.advance(by: .seconds(1))
    #expect(!press.tapped(distance: 30))
    // The wait ended, but the finger lifted before the hold could begin.
    press.down(for: .milliseconds(450), voice: voice) { Issue.record("Held after the finger lifted") }
    try await until { clock.waits == 1 }
    clock.advance(by: .milliseconds(450))
    #expect(press.tapped(distance: 0))
    try await until { driver.calls == [.prepare, .cancel, .prepare, .cancel, .prepare, .cancel] }
    try await settle()
    #expect(!voice.isActive)
  }

  /// A recording that fails while the finger is down leaves nothing for lifting it to tap; the next press taps again.
  @Test func liftingAfterAFailureIsNoTap() async throws {
    let driver = VoiceDriverStub { $0.fails = true }
    let talk = talk(driver)
    let press = TalkPress(clock: clock)
    press.down(for: .milliseconds(450), voice: talk.voice) { begin(talk) }
    try await until { clock.waits == 1 }
    clock.advance(by: .milliseconds(450))
    try await until { talk.phase == nil && overlays.toast != nil }
    #expect(takeToast() == "On-device dictation could not start. Check your microphone and try again.")
    #expect(driver.calls.filter { $0 == .prepare }.count == 2 && talk.target == nil)
    press.release()
    #expect(!press.tapped(distance: 0))
    press.down(for: .milliseconds(450), voice: talk.voice) { Issue.record("Held") }
    #expect(press.tapped(distance: 0))
    try await until { !driver.isOn }
  }

  /// A field's talk ends while it records, hears its words or waits to send them; what is heard afterwards is ignored, and nothing is
  /// ever sent. One whose field went away says so. Another field's end changes nothing.
  private func endingAFieldStopsItWhateverItDoes() async throws {
    try await withDelay(1) {
      for phase in ["recording", "transcribing", "pending"] {
        for gone in [false, true] {
          let driver = VoiceDriverStub()
          let talk = talk(driver)
          overlays.toast.map { overlays.hide(toast: $0.id) }
          begin(talk, "answer:card")
          try await until { talk.isRecording }
          let receive = try #require(driver.receive)
          if phase != "recording" {
            talk.release()
            try await until { driver.count(.finish) == 1 }
          }
          if phase == "pending" {
            receive(.transcript("Use 64", isFinal: true))
          }
          let before = talk.phase
          talk.end("answer:another", gone: gone)
          #expect(talk.phase == before && talk.target == "answer:card" && overlays.toast == nil, "\(phase)")
          talk.end("answer:card", gone: gone)
          #expect(talk.phase == nil && talk.target == nil && overlays.toast?.text == (gone ? "Recording discarded" : nil), "\(phase)")
          receive(.transcript("Use 64", isFinal: true))
          try await until { driver.count(.cancel) > 0 }
          try await Task.sleep(for: .milliseconds(1300))
          // `begin` records an issue if anything is sent.
          #expect(talk.phase == nil && talk.text.isEmpty, "\(phase)")
        }
      }
    }
  }

  private enum Leaving: CaseIterable {
    /// Closed, for a sent message, Cancel, no words or an ended task; Continue in Guide's place; another task; its page gone; the app
    /// in the background.
    case closed, kind, task, page, background
  }

  /// Records for `target` up to `step`.
  private func reach(_ step: String, _ talk: Talk, _ target: String, _ driver: VoiceDriverStub, place: Talk.Place = .page) async throws {
    begin(talk, target, place: place)
    try await until { talk.isRecording }
    if step != "recording" {
      talk.release()
      try await until { driver.count(.finish) == 1 }
    }
    if step == "pending" {
      driver.receive?(.transcript("Use 64", isFinal: true))
    }
  }

  /// New task's or Start's sheet ends its talk as it closes or gives way to another, before it has moved away, at each step, so a
  /// countdown that would end meanwhile sends nothing. Another repository or Mac does too, also when the first comes back. Another
  /// field's talk goes on, and so does its own while it moves or is drawn again, or its repository has only now been read.
  private func aClosingSheetEndsItsTalkAtOnce() async throws {
    await OnScreen.take()
    defer { OnScreen.free() }
    defer { overlays.closed = nil }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    try await withDelay(3) {
      for closing in ["closed", "replaced", "switched", "switched back"] {
        for step in ["recording", "transcribing", "pending"] {
          for target in ["prompt", "chat"] {
            let driver = VoiceDriverStub()
            let talk = talk(driver)
            let card = TaskSheetCard()
            let window = UIWindow(windowScene: scene)
            defer { window.isHidden = true }
            window.rootViewController = UIHostingController(rootView: OverlayHost { Color.clear }.environment(overlays).environment(talk))
            overlays.sheet { TaskSheetPage(card: card) }
            window.isHidden = false
            window.layoutIfNeeded()
            try await settle()
            _ = takeToast()

            overlays.closed = { talk.left(.sheet) }
            try await reach(step, talk, target, driver, place: target == "prompt" ? .sheet : .page)
            let receive = try #require(driver.receive)
            let before = talk.phase
            card.top = 40
            card.subject = "first"
            try await settle()
            #expect(before != nil && talk.phase == before && talk.target == target, "\(step) moved")

            switch closing {
            case "closed": overlays.dismiss()
            case "replaced": overlays.sheet { Text(verbatim: "Another") }
            default:
              card.subject = "second"
              try await settle()
              if closing == "switched back" {
                card.subject = "first"
                try await settle()
              }
            }
            // The sheet hasn't moved away yet.
            let name = "\(closing) \(step) \(target)"
            if target == "prompt" {
              #expect(talk.phase == nil && talk.target == nil && takeToast() == "Recording discarded", "\(name)")
              receive(.transcript("Late", isFinal: true))
              #expect(talk.phase == nil && talk.text.isEmpty, "\(name)")
            } else {
              #expect(talk.phase == before && talk.target == target && overlays.toast == nil, "\(name)")
              talk.end()
            }
            overlays.dismiss()
            window.rootViewController = nil
            try await until { !driver.isOn }
          }
        }
      }
    }
  }

  /// Words to review first send nothing by themselves, but New task's and Start's go with their sheet, so they can't start a task from
  /// another one.
  private func wordsToReviewGoWithTheirSheet() async throws {
    await OnScreen.take()
    defer { OnScreen.free() }
    defer { overlays.closed = nil }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    try await withDelay(0) {
      let driver = VoiceDriverStub()
      let talk = talk(driver)
      let window = UIWindow(windowScene: scene)
      defer { window.isHidden = true }
      window.rootViewController = UIHostingController(rootView: OverlayHost { Color.clear }.environment(overlays).environment(talk))
      overlays.sheet { TaskSheetPage(card: TaskSheetCard()) }
      overlays.closed = { talk.left(.sheet) }
      window.isHidden = false
      window.layoutIfNeeded()
      try await settle()
      try await reach("pending", talk, "prompt", driver, place: .sheet)
      #expect(talk.phase == .pending(left: nil))
      overlays.dismiss()
      try await until { talk.phase == nil }
      #expect(talk.target == nil)
      window.rootViewController = nil
    }
  }

  /// Switching Mac on Home ends what its message box hears, at each step, also when the first comes back. Another field's goes on.
  private func anotherMacOnHomeEndsItsTalk() async throws {
    await OnScreen.take()
    defer { OnScreen.free() }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    try await withDelay(0) {
      for step in ["recording", "transcribing", "pending"] {
        for target in [HomeComposer.fieldID, "chat"] {
          let driver = VoiceDriverStub()
          let talk = talk(driver)
          let store = try AppStore(defaults: #require(UserDefaults(suiteName: "home-field-\(UUID())")), recentFile: nil, attentionFile: nil)
          let sync = CompanionSyncService(isEnabled: false)
          sync.enterSample(store: store, board: .busy)
          let card = TaskSheetCard()
          let window = UIWindow(windowScene: scene)
          defer { window.isHidden = true }
          window.rootViewController = UIHostingController(rootView: HomeFieldPage(card: card).environment(store).environment(sync).environment(overlays)
            .environment(Shell()).environment(talk))
          window.isHidden = false
          window.layoutIfNeeded()
          try await settle()
          _ = takeToast()
          try await reach(step, talk, target, driver)
          let before = talk.phase
          card.top = 40
          try await settle()
          #expect(before != nil && talk.phase == before, "\(step) moved")
          card.mac = SampleData.travel
          try await settle()
          card.mac = SampleData.studio
          try await settle()
          if target == HomeComposer.fieldID {
            #expect(talk.phase == nil && takeToast() == "Recording discarded", "\(step)")
          } else {
            #expect(talk.phase == before && overlays.toast == nil, "\(step)")
            talk.end()
          }
          window.rootViewController = nil
          try await until { !driver.isOn }
        }
      }
    }
  }

  /// However Guide or Continue goes, it ends its own talk at each step, and no other field's. One that moves or is drawn again keeps it.
  private func aClosedTaskFieldEndsOnlyItsOwnTalk() async throws {
    await OnScreen.take()
    defer { OnScreen.free() }
    func task(_ id: String) -> TaskSummary {
      TaskSummary(id: id, macID: SampleData.studio, title: "Task", repository: "owner/repo", agent: "Codex", status: .running, currentRequest: "", latestResult: nil,
                  updatedAt: .now, elapsedSeconds: 0)
    }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    try await withDelay(0) {
      for leaving in Leaving.allCases {
        for step in ["recording", "transcribing", "pending", "another field's"] {
          let driver = VoiceDriverStub()
          let talk = talk(driver)
          let card = TaskFieldCard(task("one"))
          let window = UIWindow(windowScene: scene)
          defer { window.isHidden = true }
          let store = try AppStore(defaults: #require(UserDefaults(suiteName: "task-field-\(UUID())")), recentFile: nil, attentionFile: nil)
          window.rootViewController = UIHostingController(rootView: TaskFieldPage(card: card).environment(store).environment(CompanionSyncService(isEnabled: false))
            .environment(overlays).environment(talk).environment(Shell()))
          window.isHidden = false
          window.layoutIfNeeded()
          try await settle()
          _ = takeToast()

          let target = step == "another field's" ? "chat" : "guide"
          begin(talk, target)
          try await until { talk.isRecording }
          if step != "recording" {
            talk.release()
            try await until { driver.count(.finish) == 1 }
          }
          if step == "pending" || step == "another field's" {
            driver.receive?(.transcript("Use 64", isFinal: true))
          }
          let before = talk.phase
          card.top = 40
          card.task = task("one")
          try await settle()
          #expect(before != nil && talk.phase == before && talk.target == target, "\(step) moved")

          switch leaving {
          case .closed: card.shows = false
          case .kind: card.kind = .continue
          case .task: card.task = task("two")
          case .page: window.rootViewController = UIViewController()
          case .background: card.phase = .background
          }
          if target == "guide" {
            try await until { talk.phase == nil }
            #expect(talk.target == nil && takeToast() == "Recording discarded", "\(step) \(leaving)")
          } else {
            try await settle()
            #expect(talk.phase == before && talk.target == target && overlays.toast == nil, "\(step) \(leaving)")
            talk.end()
          }
          window.rootViewController = nil
          try await until { !driver.isOn }
        }
      }
    }
  }

  /// iOS's time in the background, as these tests see it asked for, running out and given back.
  @MainActor
  private final class Stays {
    /// When iOS's time runs out, or that iOS gives none.
    enum Moment: CaseIterable { case atOnce, whileClosing, onceClosed, refused }

    let moment: Moment
    private(set) var expire: [@MainActor @Sendable () -> Void] = []
    private(set) var ended: [Int] = []

    init(_ moment: Moment) {
      self.moment = moment
    }

    var time: BackgroundTime {
      BackgroundTime(begin: { expired in
        self.expire.append(expired)
        if self.moment == .atOnce {
          expired()
        }
        return self.moment == .refused ? .invalid : UIBackgroundTaskIdentifier(rawValue: self.expire.count)
      }, end: { self.ended.append($0.rawValue) })
    }
  }

  /// The time asked for as the app leaves is given back exactly once: when the microphone has closed, or when the time runs out first,
  /// without waiting for a close that hangs. That goes on, nothing starts again and nothing is sent.
  private func theTimeToCloseIsGivenBackOnce(_ moment: Stays.Moment) async throws {
    let driver = VoiceDriverStub { $0.blocksClosing = true }
    let stays = Stays(moment)
    let talk = Talk(voice: VoiceInputService(driver: driver, notifications: center, clock: clock, background: stays.time))
    begin(talk)
    try await until { talk.isRecording }
    center.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
    try await until { driver.count(.cancel) == 1 }
    // Only this close hangs: leaving asks for another, which finds the microphone off.
    driver.set { $0.blocksClosing = false }
    #expect(stays.expire.count == 1 && stays.ended == (moment == .atOnce ? [1] : []) && talk.phase == nil, "\(moment)")
    if moment == .whileClosing {
      stays.expire[0]()
      // The close still hangs, so giving the time back says nothing of the microphone.
      #expect(stays.ended == [1] && driver.isOn)
    }
    driver.close()
    try await until { !driver.isOn }
    try await until { moment == .refused || stays.ended == [1] }
    stays.expire[0]()
    stays.expire[0]()
    try await Task.sleep(for: .milliseconds(100))
    #expect(stays.ended == (moment == .refused ? [] : [1]), "\(moment)")
    #expect(driver.count(.start) == 1 && driver.calls.last == .cancel && !driver.isOn && talk.phase == nil, "\(moment)")
  }

  /// A recording begun while the last one is still closing waits for that, and if the app leaves first its microphone never turns on.
  /// Each time the app left gets its own time, given back once.
  private func aRecordingStartedWhileTheLastClosesEndsWithTheApp() async throws {
    let driver = VoiceDriverStub { $0.blocksClosing = true }
    let stays = Stays(.whileClosing)
    let talk = Talk(voice: VoiceInputService(driver: driver, notifications: center, clock: clock, background: stays.time))
    begin(talk)
    try await until { talk.isRecording }
    center.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
    try await until { driver.count(.cancel) == 1 }
    begin(talk)
    center.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
    #expect(stays.expire.count == 2 && stays.ended.isEmpty && talk.phase == nil)
    for expire in stays.expire {
      expire()
    }
    #expect(stays.ended == [1, 2])
    for _ in 0 ..< 4 {
      driver.close()
    }
    // Leaving can ask for more than one close, so this waits until nothing more is asked for, rather than for a number of them.
    try await quiet(driver)
    #expect(driver.count(.start) == 1 && driver.calls.last == .cancel && !driver.isOn && stays.ended == [1, 2] && talk.phase == nil, "\(driver.calls)")
  }

  /// Back in the app, a recording begun while the last one's close still hangs waits for every close asked for as the app left, and
  /// then goes on: none of them ends it. The time asked for is given back once.
  private func aLateCloseNeverEndsTheNextRecording() async throws {
    let driver = VoiceDriverStub { $0.blocksClosing = true }
    let stays = Stays(.onceClosed)
    let talk = Talk(voice: VoiceInputService(driver: driver, notifications: center, clock: clock, background: stays.time))
    begin(talk)
    try await until { talk.isRecording }
    center.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
    try await until { driver.count(.cancel) == 1 }
    driver.set { $0.blocksClosing = false }
    center.post(name: UIApplication.didBecomeActiveNotification, object: nil)
    begin(talk, "chat")
    #expect(talk.isHeld && !talk.isRecording && driver.count(.start) == 1 && stays.ended.isEmpty)
    driver.close()
    try await until { talk.isRecording }
    try await quiet(driver)
    #expect(driver.count(.start) == 2 && driver.calls.last == .start && driver.isOn && talk.isRecording && talk.target == "chat", "\(driver.calls)")
    #expect(stays.expire.count == 1 && stays.ended == [1])
    stays.expire[0]()
    #expect(driver.isOn && talk.isRecording && stays.ended == [1])
    talk.end()
    try await until { !driver.isOn }
    _ = takeToast()
  }

  /// When the stuck call returns, or the finger lifts instead.
  private enum Stuck: CaseIterable { case returnsJustBefore, returnsJustAfter, releasedFirst }

  /// With the last recording's close stuck, a new hold says after 5 seconds that it couldn't start, and never starts later, whenever
  /// that call returns. If it returns in time, the hold records as usual, past those 5 seconds. Let go first, it says to hold. The next
  /// hold records.
  private func aHoldBehindAStuckCallEndsAndNeverStartsLater(_ moment: Stuck) async throws {
    let driver = VoiceDriverStub { $0.blocksClosing = true }
    let talk = talk(driver)
    begin(talk)
    try await until { talk.isRecording }
    talk.end()
    try await until { driver.count(.cancel) == 1 }
    driver.set { $0.blocksClosing = false }
    overlays.toast.map { overlays.hide(toast: $0.id) }

    begin(talk, "chat")
    try await until { clock.waits == 1 }
    clock.advance(by: .milliseconds(4999))
    #expect(talk.isHeld && talk.target == "chat" && driver.count(.open) == 1, "\(moment)")
    switch moment {
    case .returnsJustBefore:
      driver.close()
      try await until { talk.isRecording && clock.waits == 1 }
      clock.advance(by: .seconds(10))
      try await settle()
      #expect(talk.isRecording && talk.target == "chat" && overlays.toast == nil)
      talk.end()
    case .returnsJustAfter:
      clock.advance(by: .milliseconds(1))
      try await until { talk.phase == nil }
      #expect(takeToast() == "On-device dictation could not start. Check your microphone and try again.")
      #expect(talk.target == nil && driver.count(.open) == 1)
      driver.close()
    case .releasedFirst:
      talk.release()
      #expect(talk.phase == nil && takeToast() == holdToTalk)
      clock.advance(by: .seconds(1))
      driver.close()
    }
    try await until { driver.calls.last == .cancel && !driver.isOn }
    try await settle()
    let started = moment == .returnsJustBefore ? 2 : 1
    #expect(driver.count(.start) == started && driver.count(.open) == started && !driver.isOn && overlays.toast == nil, "\(moment)")

    begin(talk, "task")
    try await until { talk.isRecording }
    #expect(talk.target == "task" && driver.count(.start) == started + 1, "\(moment)")
    talk.end()
    try await until { !driver.isOn }
  }

  /// iOS's own prompt can wait for as long as the person takes.
  private func aPermissionPromptHasNoTimeLimit() async throws {
    let driver = VoiceDriverStub { $0.asks = true; $0.holdsPrompts = true }
    let talk = talk(driver)
    overlays.toast.map { overlays.hide(toast: $0.id) }
    begin(talk)
    try await until { driver.isPrompting && clock.waits == 0 }
    clock.advance(by: .seconds(60))
    try await settle()
    #expect(talk.isHeld && overlays.toast == nil)
    talk.end()
    driver.answer(false)
    try await until { driver.count(.cancel) > 0 }
  }

  private func talk(_ driver: VoiceDriverStub) -> Talk {
    Talk(voice: VoiceInputService(driver: driver, notifications: center, clock: clock))
  }

  private func begin(_ talk: Talk, _ target: String = "home", place: Talk.Place = .page) {
    talk.begin(target, overlays: overlays, place: place, send: { _ in Issue.record("Sent") }, edit: { _ in Issue.record("Edited") })
  }

  private func takeToast() -> String? {
    guard let toast = overlays.toast else { return nil }
    overlays.hide(toast: toast.id)
    return toast.text
  }

  private func interruption(_ type: AVAudioSession.InterruptionType) -> Notification {
    Notification(name: AVAudioSession.interruptionNotification, userInfo: [AVAudioSessionInterruptionTypeKey: type.rawValue])
  }

  private func route(_ reason: AVAudioSession.RouteChangeReason) -> Notification {
    Notification(name: AVAudioSession.routeChangeNotification, userInfo: [AVAudioSessionRouteChangeReasonKey: reason.rawValue])
  }

  private func until(_ condition: () -> Bool) async throws {
    for _ in 0 ..< 200 where !condition() {
      try await Task.sleep(for: .milliseconds(30))
    }
    #expect(condition())
  }

  /// Until a driver has been asked for nothing new for a while, and so has done all it was asked for.
  private func quiet(_ driver: VoiceDriverStub) async throws {
    var calls: [VoiceDriverStub.Call] = []
    for _ in 0 ..< 30 where calls.isEmpty || calls != driver.calls {
      calls = driver.calls
      try await Task.sleep(for: .milliseconds(300))
    }
    #expect(calls == driver.calls && !calls.isEmpty, "still being asked")
  }

  /// Long enough for anything late to show.
  private func settle() async throws {
    try await Task.sleep(for: .milliseconds(50))
  }

  private func withDelay(_ seconds: Int, _ body: () async throws -> Void) async throws {
    let saved = UserDefaults.standard.object(forKey: Talk.delayKey)
    UserDefaults.standard.set(seconds, forKey: Talk.delayKey)
    defer { UserDefaults.standard.set(saved, forKey: Talk.delayKey) }
    try await body()
  }
}

/// Guide or Continue, as a chat's card shows it.
@MainActor @Observable
private final class TaskFieldCard {
  var shows = true
  var kind = InlineField.Kind.guide
  var task: TaskSummary
  var top: CGFloat = 0
  var phase = ScenePhase.active

  init(_ task: TaskSummary) {
    self.task = task
  }
}

private struct TaskFieldPage: View {
  let card: TaskFieldCard

  var body: some View {
    VStack {
      if card.shows {
        InlineField(kind: card.kind, task: card.task, detail: nil, close: {}, target: "guide").padding(.top, card.top)
      }
    }
    .environment(\.scenePhase, card.phase)
  }
}

/// New task's or Start's field in its sheet, or Home's, with what its words are for.
@MainActor @Observable
private final class TaskSheetCard {
  /// Unknown until its Mac's repositories are read.
  var subject: String?
  var mac: UUID? = SampleData.studio
  var top: CGFloat = 0
  var text = ""
}

private struct TaskSheetPage: View {
  @Bindable var card: TaskSheetCard

  var body: some View {
    PromptField(text: $card.text, target: "prompt", subject: card.subject) {}.padding(.top, card.top)
  }
}

private struct HomeFieldPage: View {
  @Bindable var card: TaskSheetCard

  var body: some View {
    HomeComposer(destination: $card.mac).padding(.top, card.top)
  }
}
