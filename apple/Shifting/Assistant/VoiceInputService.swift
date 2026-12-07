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
import os
import Speech
import UIKit

enum VoiceRecognitionEvent: Sendable {
  case transcript(String, isFinal: Bool)
  case failed
}

/// Where a hold's time goes, and why it ended early, for checks on a real iPhone. A line holds only one of these steps and the
/// milliseconds since the finger went down: never words, audio, the language, the account or the device.
enum VoiceTiming: String {
  case fingerDown = "finger down"
  case lifted = "lifted before the hold"
  case moved = "moved before the hold"
  case held = "hold began"
  case recognizerReady = "recognizer ready"
  case audioReady = "audio set up"
  case microphoneOn = "engine running"
  case firstAudio = "first audio"
  case firstWords = "first words"
  case letGo = "let go"
  case finalText = "final text"
  case letGoEarly = "ended: let go before the microphone was on"
  case slidAway = "ended: slid away"
  case fieldGone = "ended: the field went away"
  case asked = "ended: iOS asked for permission"
  case refused = "ended: permission refused"
  case unsupported = "ended: no on-device recognizer"
  case notStarted = "ended: could not start"
  case interrupted = "ended: interrupted"
  case deviceChanged = "ended: audio device changed"
  case engineStopped = "engine stopped itself"
  case recognizerFailed = "ended: recognition failed"
  case tooLong = "ended: too many words"
  case noWords = "ended: no words"
  case timeLimit = "60-second limit"
  case notFinished = "ended: no final text in 5 seconds"
  case leftApp = "ended: left the app"

  private static let log = Logger(subsystem: "io.github.shifting-labs.shifting.companion", category: "VoiceTiming")
  private static let down = OSAllocatedUnfairLock(initialState: ContinuousClock.now)

  func mark() {
    let elapsed = Self.down.withLock { down in
      if self == .fingerDown {
        down = .now
      }
      return Int((ContinuousClock.now - down) / .milliseconds(1))
    }
    Self.log.notice("\(rawValue, privacy: .public) \(elapsed, privacy: .public) ms")
  }
}

/// How iOS gives the app a little longer in the background, and takes that back.
struct BackgroundTime {
  /// Given what to do when the time runs out, which iOS may call before this returns.
  var begin: @MainActor (_ expired: @escaping @MainActor @Sendable () -> Void) -> UIBackgroundTaskIdentifier = {
    UIApplication.shared.beginBackgroundTask(expirationHandler: $0)
  }

  var end: @MainActor (UIBackgroundTaskIdentifier) -> Void = { UIApplication.shared.endBackgroundTask($0) }
}

/// Time in the background, given back once: when its work is done or when iOS's time runs out, whichever comes first. iOS closes an
/// app that keeps it. Giving it back doesn't wait for the work or stop it, so it doesn't show that the microphone is off.
@MainActor
private final class BackgroundStay {
  private let time: BackgroundTime
  private var id = UIBackgroundTaskIdentifier.invalid
  private var isOver = false

  init(_ time: BackgroundTime) {
    self.time = time
    id = time.begin { [weak self] in self?.end() }
    // It can run out before its id is known.
    if isOver {
      end()
    }
  }

  func end() {
    isOver = true
    guard id != .invalid else { return }
    let ended = id
    id = .invalid
    time.end(ended)
  }
}

/// The microphone and the recognizer. Opening, starting and closing them can block for as long as the audio hardware takes, so
/// an actor does it off the main thread, and `VoiceInputService` asks for one thing at a time.
protocol VoiceInputDriver: Actor {
  /// Whether iOS still has to ask the person for a permission.
  func asksPermission() async -> Bool
  func speechPermission() async -> Bool
  func microphonePermission() async -> Bool
  /// Gets the language's on-device recognizer, unless it is ready already, without touching audio; false when there is none.
  func prepare(locale: Locale) -> Bool
  /// Opens the audio session and connects the microphone to the recognizer, still off.
  func open(receive: @escaping @MainActor @Sendable (VoiceRecognitionEvent) -> Void) throws
  /// Turns the microphone on.
  func start() throws
  /// Turns the microphone off and waits for the last words.
  func finish()
  /// Turns the microphone off and drops everything.
  func cancel()
}

@MainActor
@Observable
final class VoiceInputService {
  /// `starting` gets the microphone ready; it is on only while `listening`.
  enum Phase: Equatable { case idle, starting, requestingPermission, listening, finishing, unavailable, failed }

  /// How a recording ended that its owner didn't cancel.
  enum Ending: Equatable {
    case words(String)
    /// Nothing was heard, or iOS asked for a permission it now has: hold again to talk.
    case nothing
    case failed(String)
    /// The app left the screen.
    case left
  }

  private(set) var phase = Phase.idle
  private(set) var interimText = ""
  private(set) var message: String?
  @ObservationIgnored private let driver: any VoiceInputDriver
  @ObservationIgnored private let clock: any _Concurrency.Clock<Duration>
  @ObservationIgnored private let background: BackgroundTime
  /// The app went to the background, whether or not anything records, and is open again.
  @ObservationIgnored var onLeave: (@MainActor () -> Void)?
  @ObservationIgnored var onReturn: (@MainActor () -> Void)?
  @ObservationIgnored private var observers: [VoiceNotificationObservers] = []
  @ObservationIgnored private var deadline: Task<Void, Never>?
  /// Turns the microphone on; canceled, it stops before its next step.
  @ObservationIgnored private var opening: Task<Void, any Error>?
  /// Returns once the driver has done everything asked of it.
  @ObservationIgnored private var settled: (@Sendable () async -> Void)?
  @ObservationIgnored private var onEnd: (@MainActor (Ending) -> Void)?
  private var generation = UUID()

  init(driver: (any VoiceInputDriver)? = nil, notifications: NotificationCenter = .default, clock: any _Concurrency.Clock<Duration> = ContinuousClock(),
       background: BackgroundTime = BackgroundTime())
  {
    #if DEBUG
      self.driver = driver ?? HomeFixture.argument("--ui-voice").map(FixtureVoiceDriver.init) ?? OnDeviceVoiceDriver()
    #else
      self.driver = driver ?? OnDeviceVoiceDriver()
    #endif
    self.clock = clock
    self.background = background
    observers = [
      // Posted on the main thread, and handled before it returns: iOS may suspend the app soon after.
      VoiceNotificationObservers(center: notifications, names: [UIApplication.didEnterBackgroundNotification]) { [weak self] in
        MainActor.assumeIsolated { self?.leave() }
      },
      VoiceNotificationObservers(center: notifications, names: [UIApplication.didBecomeActiveNotification]) { [weak self] in
        MainActor.assumeIsolated { self?.onReturn?() }
      },
      VoiceNotificationObservers(center: notifications, names: [AVAudioSession.interruptionNotification], when: Self.interrupts) { [weak self] in
        Task { @MainActor in self?.loseMicrophone(during: [.starting, .listening], .interrupted) }
      },
      // Opening and closing the audio session can change the route too, so only a change while listening counts.
      VoiceNotificationObservers(center: notifications, names: [AVAudioSession.routeChangeNotification], when: Self.changesDevice) { [weak self] in
        Task { @MainActor in self?.loseMicrophone(during: [.listening], .deviceChanged) }
      },
    ]
  }

  var isActive: Bool {
    [.starting, .requestingPermission, .listening, .finishing].contains(phase)
  }

  /// A finger went down on a field and may hold: gets the recognizer ready, which asks for nothing and touches no audio.
  func prepare(locale: Locale = .current) {
    guard !isActive else { return }
    ask { _ = $0.prepare(locale: locale) }
  }

  /// That finger tapped or scrolled instead.
  func drop() {
    guard !isActive else { return }
    ask { $0.cancel() }
  }

  /// Call only once the person holds to talk; constructing the service never requests permission or opens audio input.
  /// `onEnd` hears how the recording ended, once, unless `cancel` or another `start` ends it.
  @discardableResult
  func start(locale: Locale = .current, onEnd: @escaping @MainActor (Ending) -> Void) -> Task<Void, Never> {
    if isActive {
      cancel()
    } else {
      // Keeps what `prepare` got ready.
      reset()
    }
    self.onEnd = onEnd
    // Set before the task runs, so letting go right away finds a recording to end.
    phase = .starting
    // An earlier audio call that hangs would hold this one up in silence. Ending it also cancels what it asked for, so a late call
    // can't turn the microphone on. As long as `finish` gets, well over a slow start.
    limit(.seconds(5)) { $0.fail(Self.couldNotStart, .notStarted) }
    let session = generation
    let prepared = ask { $0.prepare(locale: locale) }
    return Task { await begin(prepared, session: session) }
  }

  func finish() {
    guard phase == .listening else { return }
    phase = .finishing
    ask { $0.finish() }
    limit(.seconds(5)) { $0.fail(String(localized: "Dictation could not finish on this iPhone. Please try again."), .notFinished) }
  }

  func cancel() {
    reset()
    ask { $0.cancel() }
  }

  private func reset() {
    generation = UUID()
    deadline?.cancel()
    deadline = nil
    opening?.cancel()
    opening = nil
    onEnd = nil
    interimText = ""
    message = nil
    phase = .idle
  }

  private func begin(_ prepared: Task<Bool, any Error>, session: UUID) async {
    let supported = try? await prepared.value
    guard canContinue(session) else { return }
    guard supported == true else {
      fail(String(localized: "On-device dictation is unavailable for this language on this iPhone. You can type instead."), .unsupported, unavailable: true)
      return
    }
    let asks = await driver.asksPermission()
    guard canContinue(session) else { return }
    if asks {
      phase = .requestingPermission
      // The person may take any time to answer, and then holds again.
      deadline?.cancel()
    }
    let speechAllowed = await driver.speechPermission()
    guard canContinue(session) else { return }
    guard speechAllowed else {
      fail(String(localized: "Allow Speech Recognition for Shifting in Settings to use dictation."), .refused, unavailable: true)
      return
    }
    let microphoneAllowed = await driver.microphonePermission()
    guard canContinue(session) else { return }
    guard microphoneAllowed else {
      fail(String(localized: "Allow Microphone access for Shifting in Settings to use dictation."), .refused, unavailable: true)
      return
    }
    // iOS's prompt took the finger off the field, so the person holds again to record.
    guard !asks else {
      VoiceTiming.asked.mark()
      end(.nothing)
      return
    }
    let opening = ask { driver in
      try Task.checkCancellation()
      try driver.open { [weak self] event in self?.receive(event, session: session) }
      VoiceTiming.audioReady.mark()
      // Opening takes longest, and the person may have let go meanwhile.
      try Task.checkCancellation()
      try driver.start()
      VoiceTiming.microphoneOn.mark()
    }
    self.opening = opening
    let result = await opening.result
    guard canContinue(session) else { return }
    guard case .success = result else {
      fail(Self.couldNotStart, .notStarted)
      return
    }
    phase = .listening
    limit(.seconds(60)) { service in
      VoiceTiming.timeLimit.mark()
      service.finish()
    }
  }

  /// Asks the driver for `work` once it has done all it was asked before, however long that takes: a stop lands after the start
  /// it ends, and before the next recording's. Detached, so none of it waits for the main thread.
  @discardableResult
  private func ask<Value: Sendable>(_ work: @escaping @Sendable (isolated any VoiceInputDriver) throws -> Value) -> Task<Value, any Error> {
    let earlier = settled
    let task = Task.detached(priority: .userInitiated) { [driver] in
      await earlier?()
      return try await work(driver)
    }
    settled = { _ = await task.result }
    return task
  }

  /// Does `work` after `delay`, unless the recording ends or the next limit replaces this one first.
  private func limit(_ delay: Duration, _ work: @escaping @MainActor (VoiceInputService) -> Void) {
    deadline?.cancel()
    deadline = Task { [weak self, clock] in
      do {
        #if DEBUG
          // A UI test that holds its timers holds these too, as a slow look must not outlast them; each counts from its end.
          if UITestClock.isOn {
            try await UITestClock.ended()
          }
        #endif
        try await clock.sleep(for: delay)
      } catch { return }
      guard let self, !Task.isCancelled else { return }
      work(self)
    }
  }

  private func receive(_ event: VoiceRecognitionEvent, session: UUID) {
    guard generation == session, isActive else { return }
    switch event {
    case let .transcript(text, isFinal):
      guard text.utf8.count <= 16384 else {
        fail(Self.tooLong, .tooLong)
        return
      }
      if interimText.isEmpty, !text.isEmpty {
        VoiceTiming.firstWords.mark()
      }
      interimText = text
      if isFinal {
        let words = text.trimmingCharacters(in: .whitespacesAndNewlines)
        (words.isEmpty ? VoiceTiming.noWords : .finalText).mark()
        end(words.isEmpty ? .nothing : .words(words))
      }
    case .failed:
      fail(String(localized: "On-device dictation stopped. Please try again or type your message."), .recognizerFailed)
    }
  }

  private func canContinue(_ session: UUID) -> Bool {
    guard generation == session else { return false }
    if Task.isCancelled {
      cancel(); return false
    }
    return true
  }

  private func end(_ ending: Ending) {
    let onEnd = onEnd
    cancel()
    onEnd?(ending)
  }

  private func fail(_ message: String, _ reason: VoiceTiming, unavailable: Bool = false) {
    reason.mark()
    let onEnd = onEnd
    cancel()
    phase = unavailable ? .unavailable : .failed
    self.message = message
    onEnd?(.failed(message))
  }

  static var tooLong: String {
    String(localized: "This dictation is too long. Try a shorter message.")
  }

  private static var couldNotStart: String {
    String(localized: "On-device dictation could not start. Check your microphone and try again.")
  }

  private func loseMicrophone(during phases: [Phase], _ reason: VoiceTiming) {
    guard phases.contains(phase) else { return }
    fail(String(localized: "On-device dictation stopped. Please try again or type your message."), reason)
  }

  private func leave() {
    if isActive {
      VoiceTiming.leftApp.mark()
      end(.left)
    }
    onLeave?()
    // This recording, or one that just ended, may still be closing off the main thread, and iOS could suspend the app first.
    guard let settled else { return }
    let stay = BackgroundStay(background)
    Task {
      await settled()
      stay.end()
    }
  }

  /// A call or another app takes the microphone; one that ends gives it back.
  private nonisolated static func interrupts(_ notification: Notification) -> Bool {
    notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt == AVAudioSession.InterruptionType.began.rawValue
  }

  /// A headset or microphone was connected or removed, or none is left.
  private nonisolated static func changesDevice(_ notification: Notification) -> Bool {
    let reason = notification.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt
    return [AVAudioSession.RouteChangeReason.newDeviceAvailable, .oldDeviceUnavailable, .noSuitableRouteForCategory].contains { $0.rawValue == reason }
  }
}

private actor OnDeviceVoiceDriver: VoiceInputDriver {
  /// A thread of its own for calls that block, rather than one of the few Swift's tasks share.
  private nonisolated let queue = DispatchSerialQueue(label: "VoiceInput", qos: .userInitiated)
  private var engine: AVAudioEngine?
  private var request: SFSpeechAudioBufferRecognitionRequest?
  private var task: SFSpeechRecognitionTask?
  private var recognizer: SFSpeechRecognizer?
  private var preparedLocale: Locale?
  private var engineChanges: VoiceNotificationObservers?
  private var tapped = false
  private var sessionActive = false
  private var endedAudio = false

  nonisolated var unownedExecutor: UnownedSerialExecutor {
    queue.asUnownedSerialExecutor()
  }

  nonisolated func asksPermission() async -> Bool {
    SFSpeechRecognizer.authorizationStatus() == .notDetermined || AVAudioApplication.shared.recordPermission == .undetermined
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

  func prepare(locale: Locale) -> Bool {
    guard recognizer == nil || preparedLocale != locale else { return true }
    let identifier = Locale.identifier(.bcp47, from: locale.identifier)
    guard SFSpeechRecognizer.supportedLocales().contains(where: { Locale.identifier(.bcp47, from: $0.identifier) == identifier }),
          let recognizer = SFSpeechRecognizer(locale: locale), recognizer.supportsOnDeviceRecognition else { return false }
    self.recognizer = recognizer
    preparedLocale = locale
    VoiceTiming.recognizerReady.mark()
    return true
  }

  func open(receive: @escaping @MainActor @Sendable (VoiceRecognitionEvent) -> Void) throws {
    guard let recognizer, recognizer.isAvailable else { throw VoiceDriverFailure.unavailable }
    let audioSession = AVAudioSession.sharedInstance()
    try audioSession.setCategory(.record, mode: .measurement, options: .duckOthers)
    try audioSession.setActive(true)
    sessionActive = true
    let engine = AVAudioEngine()
    self.engine = engine
    // The engine stops itself when the microphone's format changes, as with another device. It must not be released in here.
    engineChanges = VoiceNotificationObservers(center: .default, names: [.AVAudioEngineConfigurationChange]) { [weak self] in
      Task { await self?.checkEngine(receive) }
    }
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
  }

  func start() throws {
    try engine?.start()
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

  private func checkEngine(_ receive: @MainActor @Sendable (VoiceRecognitionEvent) -> Void) async {
    guard tapped, let engine, !engine.isRunning else { return }
    VoiceTiming.engineStopped.mark()
    await receive(.failed)
  }

  private func endAudio() {
    guard !endedAudio else { return }
    request?.endAudio()
    endedAudio = true
  }

  private func stopInput() {
    engineChanges = nil
    engine?.stop()
    if tapped {
      engine?.inputNode.removeTap(onBus: 0); tapped = false
    }
    if sessionActive {
      try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
      sessionActive = false
    }
  }

  /// These legacy callbacks run on audio/recognition queues, not the actor that owns the driver.
  private static func audioTap(_ request: SFSpeechAudioBufferRecognitionRequest) -> AVAudioNodeTapBlock {
    var heard = false
    return { buffer, _ in
      request.append(buffer)
      if !heard {
        heard = true
        VoiceTiming.firstAudio.mark()
      }
    }
  }

  private static func resultHandler(_ receive: @escaping @MainActor @Sendable (VoiceRecognitionEvent) -> Void) -> (SFSpeechRecognitionResult?, (any Error)?) -> Void {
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

#if DEBUG
  /// `--ui-voice ready|slow|fails|late|silent` in place of the microphone, for UI tests: it hears "What needs me", takes 4 seconds
  /// to open first, never opens, hears it 3 seconds after letting go (with `--ui-clock`, once the test ends its timers), or hears
  /// nothing.
  private actor FixtureVoiceDriver: VoiceInputDriver {
    private let state: String
    private var receive: (@MainActor @Sendable (VoiceRecognitionEvent) -> Void)?

    init(state: String) {
      self.state = state
    }

    func asksPermission() -> Bool {
      false
    }

    func speechPermission() -> Bool {
      true
    }

    func microphonePermission() -> Bool {
      true
    }

    func prepare(locale _: Locale) -> Bool {
      true
    }

    func open(receive: @escaping @MainActor @Sendable (VoiceRecognitionEvent) -> Void) throws {
      switch state {
      case "fails": throw VoiceDriverFailure.unavailable
      case "slow": Thread.sleep(forTimeInterval: 4)
      default: break
      }
      self.receive = receive
    }

    func start() {}

    func finish() {
      guard state != "silent" else { return }
      let receive = receive
      let late = state == "late"
      Task { @MainActor in
        if late {
          try? await UITestClock.sleep(for: .seconds(3))
        }
        receive?(.transcript("What needs me", isFinal: true))
      }
    }

    func cancel() {
      receive = nil
    }
  }
#endif

private enum VoiceDriverFailure: Error { case unavailable }

final class VoiceNotificationObservers {
  private let center: NotificationCenter
  private var tokens: [NSObjectProtocol]

  init(center: NotificationCenter, names: [Notification.Name], when matches: @escaping @Sendable (Notification) -> Bool = { _ in true }, receive: @escaping @Sendable () -> Void) {
    self.center = center
    tokens = names.map { name in
      center.addObserver(forName: name, object: nil, queue: nil) { notification in
        if matches(notification) {
          receive()
        }
      }
    }
  }

  deinit { tokens.forEach(center.removeObserver) }
}
