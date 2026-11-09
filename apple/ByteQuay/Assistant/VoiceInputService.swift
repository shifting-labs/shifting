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
import Speech
import UIKit

enum VoiceRecognitionEvent: Sendable {
  case transcript(String, isFinal: Bool)
  case failed
}

@MainActor
protocol VoiceInputDriver {
  func supportsOnDevice(locale: Locale) -> Bool
  func speechPermission() async -> Bool
  func microphonePermission() async -> Bool
  func start(locale: Locale, receive: @escaping @MainActor @Sendable (VoiceRecognitionEvent) -> Void) throws
  func finish()
  func cancel()
}

@MainActor
@Observable
final class VoiceInputService {
  enum Phase: Equatable { case idle, requestingPermission, listening, finishing, unavailable, failed }

  private(set) var phase = Phase.idle
  private(set) var interimText = ""
  private(set) var message: String?
  @ObservationIgnored private let driver: any VoiceInputDriver
  @ObservationIgnored private var observers: VoiceNotificationObservers?
  @ObservationIgnored private var deadline: Task<Void, Never>?
  @ObservationIgnored private var onDraft: (@MainActor (String) -> Void)?
  private var generation = UUID()

  init(driver: (any VoiceInputDriver)? = nil, notifications: NotificationCenter = .default) {
    self.driver = driver ?? OnDeviceVoiceDriver()
    observers = VoiceNotificationObservers(center: notifications, names: [UIApplication.didEnterBackgroundNotification, AVAudioSession.interruptionNotification]) { [weak self] in
      Task { @MainActor in self?.cancel() }
    }
  }

  var isActive: Bool {
    [.requestingPermission, .listening, .finishing].contains(phase)
  }

  /// Call only from the microphone button; constructing the service never requests permission or opens audio input.
  func start(locale: Locale = .current, onDraft: @escaping @MainActor (String) -> Void) async {
    guard !isActive else { return }
    cancel()
    let session = generation
    guard driver.supportsOnDevice(locale: locale) else {
      phase = .unavailable
      message = String(localized: "On-device dictation is unavailable for this language on this iPhone. You can type instead.")
      return
    }
    phase = .requestingPermission
    let speechAllowed = await driver.speechPermission()
    guard canContinue(session) else { return }
    guard speechAllowed else {
      fail(String(localized: "Allow Speech Recognition for ByteQuay in Settings to use dictation."), unavailable: true)
      return
    }
    let microphoneAllowed = await driver.microphonePermission()
    guard canContinue(session) else { return }
    guard microphoneAllowed else {
      fail(String(localized: "Allow Microphone access for ByteQuay in Settings to use dictation."), unavailable: true)
      return
    }
    self.onDraft = onDraft
    do {
      try driver.start(locale: locale) { [weak self] event in
        self?.receive(event, session: session)
      }
      phase = .listening
      deadline = Task { [weak self] in
        do { try await Task.sleep(for: .seconds(60)) } catch { return }
        guard let self, generation == session else { return }
        finish()
      }
    } catch {
      fail(String(localized: "On-device dictation could not start. Check your microphone and try again."))
    }
  }

  func finish() {
    guard phase == .listening else { return }
    phase = .finishing
    deadline?.cancel()
    driver.finish()
    let session = generation
    deadline = Task { [weak self] in
      do { try await Task.sleep(for: .seconds(5)) } catch { return }
      guard let self, generation == session else { return }
      fail(String(localized: "Dictation could not finish on this iPhone. Please try again."))
    }
  }

  func cancel() {
    generation = UUID()
    deadline?.cancel()
    deadline = nil
    driver.cancel()
    onDraft = nil
    interimText = ""
    message = nil
    phase = .idle
  }

  private func receive(_ event: VoiceRecognitionEvent, session: UUID) {
    guard generation == session, isActive else { return }
    switch event {
    case let .transcript(text, isFinal):
      guard text.utf8.count <= 16384 else {
        fail(String(localized: "This dictation is too long. Try a shorter message."))
        return
      }
      interimText = text
      if isFinal {
        let draft = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let complete = onDraft
        cancel()
        if !draft.isEmpty {
          complete?(draft)
        }
      }
    case .failed:
      fail(String(localized: "On-device dictation stopped. Please try again or type your message."))
    }
  }

  private func canContinue(_ session: UUID) -> Bool {
    guard generation == session else { return false }
    if Task.isCancelled {
      cancel(); return false
    }
    return true
  }

  private func fail(_ message: String, unavailable: Bool = false) {
    cancel()
    phase = unavailable ? .unavailable : .failed
    self.message = message
  }
}

@MainActor
private final class OnDeviceVoiceDriver: VoiceInputDriver {
  private var engine: AVAudioEngine?
  private var request: SFSpeechAudioBufferRecognitionRequest?
  private var task: SFSpeechRecognitionTask?
  private var recognizer: SFSpeechRecognizer?
  private var tapped = false
  private var sessionActive = false
  private var endedAudio = false

  func supportsOnDevice(locale: Locale) -> Bool {
    let identifier = Locale.identifier(.bcp47, from: locale.identifier)
    return SFSpeechRecognizer.supportedLocales().contains { Locale.identifier(.bcp47, from: $0.identifier) == identifier }
      && SFSpeechRecognizer(locale: locale)?.supportsOnDeviceRecognition == true
  }

  nonisolated func speechPermission() async -> Bool {
    if SFSpeechRecognizer.authorizationStatus() != .notDetermined {
      return SFSpeechRecognizer.authorizationStatus() == .authorized
    }
    return await withCheckedContinuation { continuation in
      SFSpeechRecognizer.requestAuthorization { status in continuation.resume(returning: status == .authorized) }
    }
  }

  nonisolated func microphonePermission() async -> Bool {
    await AVAudioApplication.requestRecordPermission()
  }

  func start(locale: Locale, receive: @escaping @MainActor @Sendable (VoiceRecognitionEvent) -> Void) throws {
    cancel()
    guard let recognizer = SFSpeechRecognizer(locale: locale), recognizer.supportsOnDeviceRecognition, recognizer.isAvailable else {
      throw VoiceDriverFailure.unavailable
    }
    self.recognizer = recognizer
    let audioSession = AVAudioSession.sharedInstance()
    try audioSession.setCategory(.record, mode: .measurement, options: .duckOthers)
    try audioSession.setActive(true)
    sessionActive = true
    let engine = AVAudioEngine()
    self.engine = engine
    let format = engine.inputNode.outputFormat(forBus: 0)
    guard format.sampleRate > 0, format.channelCount > 0 else { throw VoiceDriverFailure.unavailable }
    let request = SFSpeechAudioBufferRecognitionRequest()
    request.requiresOnDeviceRecognition = true
    request.shouldReportPartialResults = true
    request.addsPunctuation = true
    request.taskHint = .dictation
    self.request = request
    endedAudio = false
    engine.inputNode.installTap(onBus: 0, bufferSize: 1024, format: format, block: Self.audioTap(request))
    tapped = true
    task = recognizer.recognitionTask(with: request, resultHandler: Self.resultHandler(receive))
    engine.prepare()
    try engine.start()
  }

  func finish() {
    stopInput()
    endAudio()
  }

  func cancel() {
    stopInput()
    endAudio()
    task?.cancel()
    task = nil
    request = nil
    recognizer = nil
    engine = nil
  }

  private func endAudio() {
    guard !endedAudio else { return }
    request?.endAudio()
    endedAudio = true
  }

  private func stopInput() {
    engine?.stop()
    if tapped {
      engine?.inputNode.removeTap(onBus: 0); tapped = false
    }
    if sessionActive {
      try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
      sessionActive = false
    }
  }

  /// These legacy callbacks run on audio/recognition queues, not the main actor where the driver is owned.
  private nonisolated static func audioTap(_ request: SFSpeechAudioBufferRecognitionRequest) -> AVAudioNodeTapBlock {
    { buffer, _ in request.append(buffer) }
  }

  private nonisolated static func resultHandler(_ receive: @escaping @MainActor @Sendable (VoiceRecognitionEvent) -> Void) -> (SFSpeechRecognitionResult?, (any Error)?) -> Void {
    { result, error in
      let event: VoiceRecognitionEvent
      if let result, result.isFinal {
        event = .transcript(result.bestTranscription.formattedString, isFinal: true)
      } else if error != nil {
        event = .failed
      } else if let result {
        event = .transcript(result.bestTranscription.formattedString, isFinal: false)
      } else {
        return
      }
      Task { @MainActor in receive(event) }
    }
  }
}

private enum VoiceDriverFailure: Error { case unavailable }

private final class VoiceNotificationObservers {
  private let center: NotificationCenter
  private var tokens: [NSObjectProtocol]

  init(center: NotificationCenter, names: [Notification.Name], receive: @escaping @Sendable () -> Void) {
    self.center = center
    tokens = names.map { name in center.addObserver(forName: name, object: nil, queue: nil) { _ in receive() } }
  }

  deinit { tokens.forEach(center.removeObserver) }
}
