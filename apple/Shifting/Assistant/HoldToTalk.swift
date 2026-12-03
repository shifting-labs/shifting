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
import ShiftingSync
import SwiftUI

/// Hold to talk: one recording at a time, owned by the field that started it. Releasing transcribes on the
/// iPhone, then sends after the Voice delay unless the person cancels or edits first. Where words are typed already, the
/// dictated ones go after them instead, and only the person sends them.
@MainActor @Observable
final class Talk {
  /// Where a field is, which can close or give way to another before the field has moved away; `agent` is a pull request's agent
  /// sheet, which is part of its page.
  enum Place { case page, sheet, agent }

  enum Phase: Equatable {
    case recording(cancel: Bool)
    case transcribing
    /// Waiting to send: seconds left, or nil when Voice is set to review first.
    case pending(left: Int?)
  }

  static let delayKey = "talkDelay"
  static let readAloudKey = "readRepliesAloud"
  /// Seconds before dictated text sends; 0 means review before sending.
  static var delay: Int {
    UserDefaults.standard.object(forKey: delayKey) as? Int ?? 3
  }

  private(set) var target: String?
  private(set) var phase: Phase?
  private(set) var text = ""
  /// The field holding dictated text the person chose to edit, marked "Dictated · check before sending".
  var reviewing: String?
  let voice: VoiceInputService
  @ObservationIgnored private var session: Session?
  /// Where to say that what was heard was discarded, once the app the user left is open again.
  @ObservationIgnored private var discarded: Overlays?
  @ObservationIgnored private var countdown: Task<Void, Never>?

  private struct Session {
    let overlays: Overlays
    let place: Place
    /// Its words send themselves; a field whose words only open or fill another one keeps them.
    let sends: Bool
    /// The field's own words, as they are when asked; nil for one whose dictated words go elsewhere.
    let typed: Binding<String>?
    /// The most UTF-16 units that can be sent from it, as it is when asked.
    let units: () -> Int
    let send: (String) -> Void
    let edit: (String) -> Void
  }

  init(voice: VoiceInputService = VoiceInputService()) {
    self.voice = voice
    voice.onLeave = { [weak self] in self?.leftApp() }
    voice.onReturn = { [weak self] in self?.returned() }
  }

  /// The words heard so far, while recording.
  var heard: String {
    voice.interimText.isEmpty ? text : voice.interimText
  }

  /// A hold records, or is about to; letting go or sliding away ends it.
  var isHeld: Bool {
    if case .recording = phase {
      true
    } else {
      false
    }
  }

  /// The microphone is on, so words said now are heard.
  var isRecording: Bool {
    isHeld && voice.phase == .listening
  }

  func begin(_ target: String, overlays: Overlays, place: Place = .page, sends: Bool = true, typed: Binding<String>? = nil, units: @escaping () -> Int = { .max },
             send: @escaping (String) -> Void, edit: @escaping (String) -> Void)
  {
    if phase != nil {
      end()
    }
    VoiceTiming.held.mark()
    self.target = target
    phase = .recording(cancel: false)
    session = Session(overlays: overlays, place: place, sends: sends, typed: typed, units: units, send: send, edit: edit)
    voice.start { [weak self] ending in self?.ended(ending) }
  }

  /// Sliding away arms the cancel zone; sliding back disarms it.
  func arm(_ cancel: Bool) {
    if case let .recording(armed) = phase, armed != cancel {
      phase = .recording(cancel: cancel)
    }
  }

  func release() {
    guard case let .recording(cancel) = phase else { return }
    guard !cancel else { return discard() }
    switch voice.phase {
    case .listening:
      VoiceTiming.letGo.mark()
      phase = .transcribing
      voice.finish()
    case .finishing:
      VoiceTiming.letGo.mark()
      // The time limit turned the microphone off first; its words are on their way.
      phase = .transcribing
    case .requestingPermission:
      // iOS's prompt takes the finger off the field. Its answer ends this hold.
      break
    case .idle, .starting, .unavailable, .failed:
      // Let go before the microphone was on.
      VoiceTiming.letGoEarly.mark()
      end(toast: String(localized: "Hold to talk"))
    }
  }

  /// Slid away, or the field went away with nothing left to stop the microphone or show its words.
  func discard(_ reason: VoiceTiming = .slidAway) {
    guard isHeld else { return }
    reason.mark()
    end(toast: String(localized: "Recording discarded"))
  }

  func sendNow() {
    guard case .pending = phase, let session, !joinTyped(session) else { return }
    let text = text
    end()
    session.send(text)
  }

  func edit() {
    guard case .pending = phase, let session, !joinTyped(session) else { return }
    put(text, in: session)
  }

  /// Typed words with the dictated ones after them, and a space between unless the typed ones end in one or in a new line; nil when
  /// nothing but spaces is typed.
  nonisolated static func joined(_ typed: String, _ dictated: String) -> String? {
    guard !typed.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, let last = typed.last else { return nil }
    return last == " " || last.isNewline ? typed + dictated : "\(typed) \(dictated)"
  }

  /// Adds the dictated words to the ones typed in the field now, for the person to send; false when none are. The field can change
  /// while it talks, so this is asked again each time the words would go. Too long together to send, what was typed stays as it is.
  private func joinTyped(_ session: Session) -> Bool {
    guard let typed = session.typed, let words = Self.joined(typed.wrappedValue, text) else { return false }
    // Trimmed, as each field sends it.
    let sent = words.trimmingCharacters(in: .whitespacesAndNewlines)
    guard sent.utf8.count <= RemoteRequest.maximumTextBytes, sent.utf16.count <= session.units() else {
      end(toast: VoiceInputService.tooLong)
      return true
    }
    put(words, in: session)
    AccessibilityNotification.Announcement(DictatedLabel.words).post()
    return true
  }

  private func put(_ words: String, in session: Session) {
    let target = target
    end()
    reviewing = target
    session.edit(words)
  }

  func end() {
    countdown?.cancel()
    countdown = nil
    voice.cancel()
    target = nil
    phase = nil
    text = ""
    session = nil
  }

  /// Ends `target`'s talk wherever it is: recording, hearing its words, or waiting to send them. Another field's goes on. A field that
  /// went away (`gone`) took its Cancel with it, so a line says so.
  func end(_ target: String, gone: Bool = false) {
    guard self.target == target else { return }
    if gone {
      end(toast: String(localized: "Recording discarded"))
    } else {
      end()
    }
  }

  /// `place` closed or gave way to another, and may take a moment more to move away. Nothing heard there may send itself meanwhile.
  func left(_ place: Place) {
    if let session, session.place == place || place == .page && session.place == .agent {
      leave()
    }
  }

  /// `target` went away. Nothing sees a finger lift any more; `ends` unless it only hides, and comes back with its page.
  func fieldGone(_ target: String, ends: Bool) {
    guard self.target == target else { return }
    if isHeld {
      discard(.fieldGone)
    } else if ends {
      leave()
    }
  }

  /// The app went to the background, where a message would go unseen, so it waits for the app to be open again.
  private func leftApp() {
    guard sendsItself else { return }
    discarded = session?.overlays
    end()
  }

  private func returned() {
    discarded?.show(toast: String(localized: "Recording discarded"))
    discarded = nil
  }

  /// Ends what would send itself, and says so.
  private func leave() {
    if sendsItself {
      end(toast: String(localized: "Recording discarded"))
    }
  }

  /// It records, hears its words or counts down, with nothing more to do before they go. Words to review first wait for a tap.
  private var sendsItself: Bool {
    session?.sends == true && phase != nil && phase != .pending(left: nil)
  }

  private func end(toast: String) {
    let overlays = session?.overlays
    end()
    overlays?.show(toast: toast)
  }

  /// Every ending the person didn't choose says so.
  private func ended(_ ending: VoiceInputService.Ending) {
    switch ending {
    case .left where sendsItself: leftApp()
    case .left: end()
    // Slid away already, so whatever the recording came to is discarded.
    case _ where phase == .recording(cancel: true): discard()
    case let .words(words): transcribed(words)
    case .nothing: end(toast: String(localized: "Hold to talk"))
    case let .failed(message): end(toast: message)
    }
  }

  private func transcribed(_ draft: String) {
    text = draft
    if let session, joinTyped(session) {
      return
    }
    let delay = Self.delay
    phase = .pending(left: delay > 0 ? delay : nil)
    guard delay > 0 else { return }
    countdown = Task { [weak self] in
      while true {
        do { try await Task.sleep(for: .seconds(1)) } catch { return }
        guard let self, case let .pending(left?) = phase else { return }
        if left <= 1 {
          sendNow()
          return
        }
        phase = .pending(left: left - 1)
      }
    }
  }

  #if DEBUG
    /// `--ui-talk rec|cancel|pending` with `--ui-screen chat`: the conversation's panel, for screenshots.
    func preview(_ target: String, _ state: String) {
      self.target = target
      switch state {
      case "rec": phase = .recording(cancel: false); text = "What else needs me"
      case "cancel": phase = .recording(cancel: true); text = "What else needs me"
      default: phase = .pending(left: 2); text = "What else needs me today"
      }
    }
  #endif
}

extension EnvironmentValues {
  @Entry var talkPlace = Talk.Place.page
}

/// The one "Hold to talk" bar every field uses. Holding for 220 ms records; release sends after the Voice delay; sliding
/// 50 points past the sides or below, or 70 above, cancels. A tap explains it; VoiceOver's double-tap records a clip.
struct HoldToTalkButton: View {
  @Environment(Talk.self) private var talk
  @Environment(Overlays.self) private var overlays
  @Environment(\.talkPlace) private var place
  let target: String
  /// The field's own words, which dictated ones join.
  var typed: Binding<String>?
  let send: (String) -> Void
  let edit: (String) -> Void

  var body: some View {
    let mine = talk.target == target && talk.isHeld
    let cancelling = mine && talk.phase == .recording(cancel: true)
    HStack(spacing: 8) {
      DesignIcon("audio-lines", size: 18)
      Text(mine ? (cancelling ? "Release to cancel" : "Release to send") : "Hold to talk").lineLimit(1)
    }
    .shFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(mine ? .white : SH.fg)
    .padding(.horizontal, 16)
    .frame(minWidth: 130, maxWidth: .infinity, minHeight: 44)
    .background(mine ? (cancelling ? SH.fg3 : SH.bad) : SH.pill, in: Capsule())
    .contentShape(Capsule())
    .animation(.easeOut(duration: 0.12), value: mine)
    .modifier(TalkHold(target: target, typed: typed, tap: { overlays.show(toast: String(localized: "Hold to talk")) }, send: send, edit: edit))
    .accessibilityElement()
    .accessibilityLabel(mine ? "Stop recording" : "Hold to talk")
    .accessibilityIdentifier("holdToTalk")
    .accessibilityHint(mine ? "" : "Double-tap to record, then double-tap again to stop.")
    .accessibilityAddTraits(.isButton)
    .accessibilityAction {
      if mine {
        talk.release()
      } else {
        // VoiceOver's double-tap stands in for the finger.
        VoiceTiming.fingerDown.mark()
        talk.begin(target, overlays: overlays, place: place, typed: typed, send: send, edit: edit)
      }
    }
  }
}

/// One finger on a field that talks. Held still for a moment it holds; only a finger that never held can tap, however its
/// recording ended.
@MainActor
final class TalkPress {
  private let clock: any _Concurrency.Clock<Duration>
  /// Waits for the hold to begin, with the recognizer getting ready meanwhile.
  private var hold: Task<Void, Never>?
  private var voice: VoiceInputService?
  private var held = false
  /// Where the field was as the finger went down, and where it is now: a closing keyboard moves it from under a still finger,
  /// and the panel makes it larger.
  private var field: (down: CGRect, now: CGRect)?

  init(clock: any _Concurrency.Clock<Duration> = ContinuousClock()) {
    self.clock = clock
  }

  func down(for delay: Duration, voice: VoiceInputService, begin: @escaping @MainActor () -> Void) {
    release()
    VoiceTiming.fingerDown.mark()
    held = false
    self.voice = voice
    voice.prepare()
    hold = Task { [clock] in
      do { try await clock.sleep(for: delay) } catch { return }
      // The wait can end just before the finger lifts and only run after it, when nothing would turn the microphone off.
      guard !Task.isCancelled else { return }
      hold = nil
      held = true
      begin()
    }
  }

  /// The finger lifted, or moved before the hold began: a swipe or a scroll. A hold that began goes on.
  func release(_ reason: VoiceTiming = .lifted) {
    guard let hold else { return }
    reason.mark()
    hold.cancel()
    self.hold = nil
    voice?.drop()
  }

  /// The field's place on the screen while the finger is down, else nil.
  func place(_ frame: CGRect?) {
    field = frame.map { (down: field?.down ?? $0, now: $0) }
  }

  /// Whether the finger is 50 points past the field's sides or below it, or 70 above, both where it was and where it is.
  func slidAway(to point: CGPoint) -> Bool {
    guard let field else { return false }
    return ![field.down, field.now].contains { frame in
      CGRect(x: frame.minX - 50, y: frame.minY - 70, width: frame.width + 100, height: frame.height + 120).contains(point)
    }
  }

  /// Whether the finger that just lifted, `distance` from where it went down, tapped.
  func tapped(distance: CGFloat) -> Bool {
    release()
    defer { held = false }
    return !held && distance < 10
  }
}

/// Press and hold to talk into `target`, as on Hold to talk and, as the design has it, a composer's text: recording starts
/// after `delay`; sliding 50 points past the sides or below, or 70 above, cancels; release sends after the Voice delay. A
/// shorter press that lifts where it went down is `tap`; one a scroll view takes over is a scroll, never a tap. Inactive, it
/// leaves every touch to what it covers.
struct TalkHold: ViewModifier {
  @Environment(Talk.self) private var talk
  @Environment(Overlays.self) private var overlays
  @Environment(\.talkPlace) private var place
  let target: String
  var delay = Duration.milliseconds(220)
  var active = true
  /// Its words send themselves, rather than open or fill another field.
  var sends = true
  /// It ends what it hears as it goes; false for one that only hides, and comes back with its page.
  var endsWithField = true
  /// The field's own words, which dictated ones join; nil where they go elsewhere.
  var typed: Binding<String>?
  /// The most UTF-16 units that can be sent from it.
  var units: () -> Int = { .max }
  let tap: () -> Void
  let send: (String) -> Void
  let edit: (String) -> Void
  @State private var press = TalkPress()
  /// Resets when the finger lifts and when a scroll view takes the touch, so neither leaves the microphone on.
  @GestureState private var pressed = false

  func body(content: Content) -> some View {
    content
      // Only under a finger, so scrolling the other fields costs nothing.
      .onGeometryChange(for: CGRect?.self, of: { [pressed] in pressed ? $0.frame(in: .global) : nil }, action: { press.place($0) })
      .highPriorityGesture(
        // On the screen, not the field, which can move.
        DragGesture(minimumDistance: 0, coordinateSpace: .global)
          .updating($pressed) { _, pressed, _ in pressed = true }
          .onChanged { value in
            if talk.target == target {
              talk.arm(press.slidAway(to: value.location))
            } else if hypot(value.translation.width, value.translation.height) >= 10 {
              // A finger that moves before the hold begins is a swipe or a scroll, not a press and hold.
              press.release(.moved)
            }
          }
          // A gesture a scroll view cancels never ends here.
          .onEnded { value in
            if press.tapped(distance: hypot(value.translation.width, value.translation.height)), talk.target != target {
              tap()
            }
          },
        including: active ? .all : .subviews
      )
      .onChange(of: pressed) { _, down in
        if down {
          press.down(for: delay, voice: talk.voice) { talk.begin(target, overlays: overlays, place: place, sends: sends, typed: typed, units: units, send: send, edit: edit) }
        } else {
          press.release()
          if talk.target == target {
            talk.release()
          }
        }
      }
      .onDisappear {
        press.release()
        talk.fieldGone(target, ends: endsWithField)
      }
  }
}

/// Sends a field's typed words, beside Hold to talk while there are any: a keyboard without a send key, such as a hardware one,
/// still has a way to send.
struct SendButton: View {
  let text: String
  var label: LocalizedStringResource = "Send"
  let action: () -> Void

  var body: some View {
    if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
      Button(action: action) {
        DesignIcon("arrow-up", size: 20).foregroundStyle(SH.inverse)
          .frame(width: 44, height: 44).background(SH.fg, in: Circle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel(Text(label))
      .accessibilityIdentifier("sendTyped")
    }
  }
}

/// What a field shows while its recording runs: live words, then Transcribing, then the text with a countdown
/// and ✕ · Edit · the field's own verb.
struct TalkPanel: View {
  @Environment(Talk.self) private var talk
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  /// "Sending", "Answering" or "Starting".
  let verb: LocalizedStringResource
  /// "Send", "Answer" or "Start".
  let now: LocalizedStringResource

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      switch talk.phase {
      case let .recording(cancel) where talk.voice.phase != .finishing:
        HStack(alignment: .top, spacing: 10) {
          if talk.isRecording || !talk.heard.isEmpty {
            RecordingDot().padding(.top, 6)
            Text(talk.heard.isEmpty ? String(localized: "Listening…") : talk.heard)
              .shFont(17, 22).foregroundStyle(talk.heard.isEmpty ? SH.fg2 : SH.fg)
              .frame(maxWidth: .infinity, alignment: .leading)
            Waveform()
          } else {
            // Words said before the microphone is on are lost, so nothing here says to talk yet.
            Spinner(size: 16, color: SH.fg2).frame(maxWidth: .infinity, minHeight: 24, alignment: .leading)
          }
        }
        HStack(spacing: 6) {
          DesignIcon(cancel ? "x" : "arrow-up", size: 13)
          Text(cancel ? "Release to cancel" : "Release to send · slide away to cancel")
        }
        .shFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(cancel ? SH.bad : SH.fg2)
      case .transcribing, .recording:
        HStack(spacing: 8) {
          Spinner(size: 16, color: SH.fg2)
          Text("Transcribing")
        }
        .shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg2).frame(minHeight: 30)
      case let .pending(left):
        Text(talk.text).shFont(17, 22).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading)
        if left != nil {
          CountdownBar(seconds: Talk.delay)
        }
        HStack(spacing: 6) {
          Group {
            if let left {
              Text("\(Text(verb)) in \(left)")
            } else {
              Text("Ready")
            }
          }
          .shFont(14, 19, weight: .semibold, relativeTo: .subheadline).monospacedDigit().foregroundStyle(SH.brandText)
          .frame(maxWidth: .infinity, alignment: .leading)
          .accessibilityAddTraits(.updatesFrequently)
          Button { talk.end() } label: {
            DesignIcon("x", size: 17).frame(width: 36, height: 36).overlay { Circle().strokeBorder(SH.line, lineWidth: 1) }
          }
          .buttonStyle(.plain).foregroundStyle(SH.fg).accessibilityLabel("Don’t send")
          Button { talk.edit() } label: {
            HStack(spacing: 5) {
              DesignIcon("pencil", size: 14)
              Text("Edit")
            }
            .padding(.horizontal, 12).frame(minHeight: 36).overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
          }
          .buttonStyle(.plain).foregroundStyle(SH.fg)
          Button { talk.sendNow() } label: {
            Text(now).padding(.horizontal, 14).frame(minHeight: 36).foregroundStyle(.white).background(SH.brand, in: Capsule())
          }
          .buttonStyle(.plain)
        }
        .shFont(14, 19, weight: .semibold, relativeTo: .subheadline)
      case nil:
        EmptyView()
      }
    }
    .padding(EdgeInsets(top: 8, leading: 0, bottom: 6, trailing: 6))
    .accessibilityElement(children: .contain)
  }
}

/// The 3-point bar that empties while dictated text waits to send.
private struct CountdownBar: View {
  let seconds: Int
  @State private var empty = false

  var body: some View {
    Capsule().fill(SH.pill).frame(height: 3)
      .overlay(alignment: .leading) {
        Capsule().fill(SH.brand).scaleEffect(x: empty ? 0 : 1, anchor: .leading)
      }
      .clipShape(Capsule())
      .onAppear { withAnimation(.linear(duration: Double(seconds))) { empty = true } }
      .accessibilityHidden(true)
  }
}

private struct RecordingDot: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var dim = false

  var body: some View {
    Circle().fill(SH.bad).frame(width: 10, height: 10).opacity(dim ? 0.35 : 1)
      .onAppear {
        guard !reduceMotion else { return }
        withAnimation(.easeInOut(duration: 0.6).repeatForever()) { dim = true }
      }
      .accessibilityHidden(true)
  }
}

/// Twelve brand bars that rise and fall while the microphone listens; still with Reduce Motion.
private struct Waveform: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion

  var body: some View {
    TimelineView(.animation(paused: reduceMotion)) { context in
      let time = context.date.timeIntervalSinceReferenceDate
      HStack(spacing: 3) {
        ForEach(0 ..< 12, id: \.self) { index in
          let period = 0.7 + Double(index % 3) * 0.17
          let level = reduceMotion ? 0.5 : 0.3 + 0.7 * abs(sin((time - Double(index) * 0.06) * .pi / period))
          Capsule().fill(SH.brand).frame(width: 3, height: 24 * level)
        }
      }
      .frame(height: 24)
    }
    .accessibilityHidden(true)
  }
}
