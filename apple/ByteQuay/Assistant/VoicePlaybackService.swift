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
import Observation
import UIKit

@MainActor
protocol VoicePlaybackDriver {
  func speak(_ text: String, finished: @escaping @MainActor @Sendable () -> Void) throws
  func stop()
}

@MainActor
@Observable
final class VoicePlaybackService {
  struct Reply: Equatable {
    let macID: UUID
    let conversationID: String
    let messageID: String
    let text: String

    init?(message: ReadMessage, macID: UUID, conversationID: String) {
      guard message.kind == "REPLY", !message.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
            message.text.utf8.count <= 16 * 1024 else { return nil }
      self.macID = macID
      self.conversationID = conversationID
      messageID = message.id
      text = message.text
    }
  }

  private(set) var reply: Reply?
  private(set) var isSpeaking = false
  private(set) var message: String?
  @ObservationIgnored private let driver: any VoicePlaybackDriver
  @ObservationIgnored private var observers: VoiceNotificationObservers?
  private var generation = UUID()

  init(driver: (any VoicePlaybackDriver)? = nil, notifications: NotificationCenter = .default) {
    self.driver = driver ?? LocalSpeechDriver()
    observers = VoiceNotificationObservers(center: notifications, names: [UIApplication.willResignActiveNotification, AVAudioSession.interruptionNotification]) { [weak self] in
      Task { @MainActor in self?.stop() }
    }
  }

  /// Only the explicit Play control calls this; receiving a reply never starts speech.
  func play(_ reply: Reply) {
    stop()
    self.reply = reply
    let current = generation
    isSpeaking = true
    do {
      try driver.speak(reply.text) { [weak self] in
        guard let self, generation == current else { return }
        isSpeaking = false
      }
    } catch {
      driver.stop()
      isSpeaking = false
      message = String(localized: "Spoken replies are unavailable on this iPhone. You can read the reply here.")
    }
  }

  func stop(ifPlaying reply: Reply?) {
    guard let reply, self.reply == reply else { return }
    stop()
  }

  func stop() {
    generation = UUID()
    driver.stop()
    isSpeaking = false
    reply = nil
    message = nil
  }
}

@MainActor
private final class LocalSpeechDriver: NSObject, VoicePlaybackDriver, AVSpeechSynthesizerDelegate {
  private let synthesizer = AVSpeechSynthesizer()
  private var utteranceID: ObjectIdentifier?
  private var finished: (@MainActor @Sendable () -> Void)?

  override init() {
    super.init()
    synthesizer.delegate = self
    // Speech owns its session, leaving microphone configuration to dictation.
    synthesizer.usesApplicationAudioSession = false
  }

  func speak(_ text: String, finished: @escaping @MainActor @Sendable () -> Void) throws {
    guard let voice = AVSpeechSynthesisVoice(language: AVSpeechSynthesisVoice.currentLanguageCode()),
          !voice.voiceTraits.contains(.isPersonalVoice) else { throw SpeechUnavailable.noVoice }
    let utterance = AVSpeechUtterance(string: text)
    utterance.voice = voice
    utterance.prefersAssistiveTechnologySettings = true
    utteranceID = ObjectIdentifier(utterance)
    self.finished = finished
    synthesizer.speak(utterance)
  }

  func stop() {
    utteranceID = nil
    finished = nil
    synthesizer.stopSpeaking(at: .immediate)
  }

  nonisolated func speechSynthesizer(_: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
    complete(ObjectIdentifier(utterance))
  }

  nonisolated func speechSynthesizer(_: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) {
    complete(ObjectIdentifier(utterance))
  }

  private nonisolated func complete(_ id: ObjectIdentifier) {
    Task { @MainActor [weak self] in
      guard let self, utteranceID == id else { return }
      let completion = finished
      finished = nil
      utteranceID = nil
      completion?()
    }
  }
}

private enum SpeechUnavailable: Error { case noVoice }
