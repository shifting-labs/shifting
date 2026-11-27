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
@testable import Shifting
import Foundation
import Testing

@MainActor
@Suite(.serialized)
struct TalkTests {
  @Test func releaseTranscribesThenSendsAfterTheDelay() async throws {
    try await withDelay(1) {
      let (talk, driver) = try await recording()
      var sent: [String] = []
      talk.begin("home", overlays: Overlays(), send: { sent.append($0) }, edit: { _ in Issue.record("Edited") })
      try await until { driver.receive != nil }
      talk.release()
      #expect(talk.phase == .transcribing && driver.finishes == 1)
      driver.receive?(.transcript("What needs me", isFinal: true))
      #expect(talk.phase == .pending(left: 1) && talk.text == "What needs me")
      try await until { !sent.isEmpty }
      #expect(sent == ["What needs me"] && talk.phase == nil && talk.target == nil)
    }
  }

  @Test func slidingAwayDiscardsTheRecording() async throws {
    let (talk, driver) = try await recording()
    talk.begin("home", overlays: Overlays(), send: { _ in Issue.record("Sent") }, edit: { _ in Issue.record("Edited") })
    try await until { driver.receive != nil }
    talk.arm(true)
    #expect(talk.phase == .recording(cancel: true))
    talk.release()
    #expect(talk.phase == nil && driver.finishes == 0 && driver.cancels > 0)
  }

  @Test func reviewFirstWaitsAndEditHandsTheTextBack() async throws {
    try await withDelay(0) {
      let (talk, driver) = try await recording()
      var edited: [String] = []
      talk.begin("home", overlays: Overlays(), send: { _ in Issue.record("Sent") }, edit: { edited.append($0) })
      try await until { driver.receive != nil }
      talk.release()
      driver.receive?(.transcript("Keep it short", isFinal: true))
      #expect(talk.phase == .pending(left: nil))
      try await Task.sleep(for: .milliseconds(1200))
      #expect(talk.phase == .pending(left: nil))
      talk.edit()
      #expect(edited == ["Keep it short"] && talk.reviewing == "home" && talk.phase == nil)
    }
  }

  @Test func silenceOrFailureEndsWithoutSending() async throws {
    for event in [VoiceRecognitionEvent.transcript("", isFinal: true), .failed] {
      let (talk, driver) = try await recording()
      talk.begin("home", overlays: Overlays(), send: { _ in Issue.record("Sent") }, edit: { _ in Issue.record("Edited") })
      try await until { driver.receive != nil }
      talk.release()
      driver.receive?(event)
      try await until { talk.phase == nil }
    }
  }

  private func recording() async throws -> (Talk, TalkDriverStub) {
    let driver = TalkDriverStub()
    return (Talk(voice: VoiceInputService(driver: driver)), driver)
  }

  private func until(_ condition: () -> Bool) async throws {
    for _ in 0 ..< 100 where !condition() {
      try await Task.sleep(for: .milliseconds(30))
    }
    #expect(condition())
  }

  private func withDelay(_ seconds: Int, _ body: () async throws -> Void) async throws {
    let saved = UserDefaults.standard.object(forKey: Talk.delayKey)
    UserDefaults.standard.set(seconds, forKey: Talk.delayKey)
    defer { UserDefaults.standard.set(saved, forKey: Talk.delayKey) }
    try await body()
  }
}

@MainActor
private final class TalkDriverStub: VoiceInputDriver {
  var finishes = 0
  var cancels = 0
  var receive: (@MainActor @Sendable (VoiceRecognitionEvent) -> Void)?

  func supportsOnDevice(locale _: Locale) -> Bool {
    true
  }

  func speechPermission() async -> Bool {
    true
  }

  func microphonePermission() async -> Bool {
    true
  }

  func start(locale _: Locale, receive: @escaping @MainActor @Sendable (VoiceRecognitionEvent) -> Void) throws {
    self.receive = receive
  }

  func finish() {
    finishes += 1
  }

  func cancel() {
    cancels += 1
  }
}
