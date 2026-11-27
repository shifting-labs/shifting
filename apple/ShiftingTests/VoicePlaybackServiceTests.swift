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
import Testing
import UIKit

@MainActor
struct VoicePlaybackServiceTests {
  @Test func repliesDoNotPlayUntilExplicitlyRequested() throws {
    let driver = PlaybackDriverStub()
    let service = VoicePlaybackService(driver: driver)
    let reply = try #require(VoicePlaybackService.Reply(message: playbackMessage(), macID: UUID(), conversationID: "conversation"))
    #expect(driver.texts.isEmpty)
    #expect(!service.isSpeaking)
    service.play(reply)
    #expect(driver.texts == [reply.text])
    #expect(service.reply == reply)
    #expect(service.isSpeaking)
    driver.completions.last?()
    #expect(!service.isSpeaking)
  }

  @Test func onlyBoundedNonemptyAssistantRepliesAreSpeakable() {
    for message in [playbackMessage(kind: "USER"), playbackMessage(kind: "DRAFT"), playbackMessage(text: "  "), playbackMessage(text: String(repeating: "a", count: 16 * 1024 + 1))] {
      #expect(VoicePlaybackService.Reply(message: message, macID: UUID(), conversationID: "conversation") == nil)
    }
  }

  @Test func replacingAReplyStopsTheOldUtteranceAndIgnoresItsLateCompletion() throws {
    let driver = PlaybackDriverStub()
    let service = VoicePlaybackService(driver: driver)
    let first = try #require(VoicePlaybackService.Reply(message: playbackMessage(), macID: UUID(), conversationID: "conversation"))
    let second = try #require(VoicePlaybackService.Reply(message: playbackMessage(), macID: UUID(), conversationID: "conversation"))
    service.play(first)
    let oldCompletion = try #require(driver.completions.first)
    service.play(second)
    #expect(driver.stops == 2)
    #expect(service.reply == second)
    oldCompletion()
    #expect(service.isSpeaking)
    service.stop(ifPlaying: first)
    #expect(service.isSpeaking)
    service.stop(ifPlaying: second)
    #expect(service.reply == nil)
    #expect(!service.isSpeaking)
  }

  @Test func sameMessageIDKeepsMacConversationAndTextIdentity() throws {
    let mac = UUID()
    let message = playbackMessage()
    let reply = try #require(VoicePlaybackService.Reply(message: message, macID: mac, conversationID: "one"))
    #expect(reply != VoicePlaybackService.Reply(message: message, macID: UUID(), conversationID: "one"))
    #expect(reply != VoicePlaybackService.Reply(message: message, macID: mac, conversationID: "two"))
    #expect(reply != VoicePlaybackService.Reply(message: playbackMessage(text: "New reply"), macID: mac, conversationID: "one"))
  }

  @Test(arguments: [UIApplication.willResignActiveNotification, AVAudioSession.interruptionNotification])
  func leavingForegroundOrAudioInterruptionStopsWithoutResuming(_ notification: Notification.Name) async throws {
    let driver = PlaybackDriverStub()
    let center = NotificationCenter()
    let service = VoicePlaybackService(driver: driver, notifications: center)
    try service.play(#require(VoicePlaybackService.Reply(message: playbackMessage(), macID: UUID(), conversationID: "conversation")))
    center.post(name: notification, object: nil)
    for _ in 0 ..< 100 where service.isSpeaking {
      await Task.yield()
    }
    #expect(!service.isSpeaking)
    #expect(service.reply == nil)
    center.post(name: UIApplication.didBecomeActiveNotification, object: nil)
    await Task.yield()
    #expect(driver.texts.count == 1)
    #expect(!service.isSpeaking)
  }

  @Test func unavailableVoiceStopsAndShowsOnlySafeText() throws {
    let driver = PlaybackDriverStub()
    driver.unavailable = true
    let service = VoicePlaybackService(driver: driver)
    try service.play(#require(VoicePlaybackService.Reply(message: playbackMessage(), macID: UUID(), conversationID: "conversation")))
    #expect(!service.isSpeaking)
    #expect(service.message != nil)
    #expect(service.message?.contains("private-voice") == false)
    service.stop()
    #expect(service.message == nil)
    #expect(service.reply == nil)
  }
}

@MainActor
final class PlaybackDriverStub: VoicePlaybackDriver {
  var texts: [String] = []
  var completions: [@MainActor @Sendable () -> Void] = []
  var stops = 0
  var unavailable = false

  func speak(_ text: String, finished: @escaping @MainActor @Sendable () -> Void) throws {
    if unavailable {
      throw NSError(domain: "private-voice", code: 1)
    }
    texts.append(text)
    completions.append(finished)
  }

  func stop() {
    stops += 1
  }
}

func playbackMessage(kind: String = "REPLY", text: String = "The task finished. Open its result to review the changes.") -> ReadMessage {
  ReadMessage(id: "reply", kind: kind, text: text, at: 2_000_000_000_000, truncated: false, navigation: nil, references: nil, proposal: nil, result: nil, report: nil)
}
