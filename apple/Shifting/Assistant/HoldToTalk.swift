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
import SwiftUI

/// Hold to talk: one recording at a time, owned by the field that started it. Releasing transcribes on the
/// iPhone, then sends after the Voice delay unless the person cancels or edits first.
@MainActor @Observable
final class Talk {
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
  @ObservationIgnored private var countdown: Task<Void, Never>?
  @ObservationIgnored private var started = false

  private struct Session {
    let overlays: Overlays
    let send: (String) -> Void
    let edit: (String) -> Void
  }

  init(voice: VoiceInputService = VoiceInputService()) {
    self.voice = voice
  }

  /// The words heard so far, while recording.
  var heard: String {
    voice.interimText.isEmpty ? text : voice.interimText
  }

  var isRecording: Bool {
    if case .recording = phase {
      true
    } else {
      false
    }
  }

  func begin(_ target: String, overlays: Overlays, send: @escaping (String) -> Void, edit: @escaping (String) -> Void) {
    end()
    self.target = target
    phase = .recording(cancel: false)
    session = Session(overlays: overlays, send: send, edit: edit)
    started = false
    watch()
    Task { await voice.start { [weak self] draft in self?.transcribed(draft) } }
  }

  /// Sliding away arms the cancel zone; sliding back disarms it.
  func arm(_ cancel: Bool) {
    if case let .recording(armed) = phase, armed != cancel {
      phase = .recording(cancel: cancel)
    }
  }

  func release() {
    guard case let .recording(cancel) = phase else { return }
    if cancel {
      let overlays = session?.overlays
      end()
      overlays?.show(toast: String(localized: "Recording discarded"))
    } else if voice.phase == .listening {
      phase = .transcribing
      voice.finish()
    } else {
      end()
    }
  }

  func sendNow() {
    guard case .pending = phase, let session else { return }
    let text = text
    end()
    session.send(text)
  }

  func edit() {
    guard case .pending = phase, let session else { return }
    let (text, target) = (text, target)
    end()
    reviewing = target
    session.edit(text)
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

  private func transcribed(_ draft: String) {
    guard phase == .transcribing || isRecording else { return }
    text = draft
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

  /// Ends the recording when the recognizer stops without text: a failure, an interruption or silence.
  private func watch() {
    withObservationTracking { _ = voice.phase } onChange: { [weak self] in
      Task { @MainActor in self?.voiceChanged() }
    }
  }

  private func voiceChanged() {
    guard phase == .transcribing || isRecording else { return }
    switch voice.phase {
    case .requestingPermission, .listening, .finishing:
      started = true
      watch()
    case .unavailable, .failed:
      let overlays = session?.overlays
      let message = voice.message
      end()
      if let message {
        overlays?.show(toast: message)
      }
    case .idle:
      guard started else { return watch() }
      let overlays = session?.overlays
      let silent = phase == .transcribing
      end()
      if silent {
        overlays?.show(toast: String(localized: "Hold to talk"))
      }
    }
  }
}

/// The one "Hold to talk" bar every field uses. Holding for 220 ms records; release sends after the Voice delay; sliding
/// 50 points past the sides or below, or 70 above, cancels. A tap explains it; VoiceOver's double-tap records a clip.
struct HoldToTalkButton: View {
  @Environment(Talk.self) private var talk
  @Environment(Overlays.self) private var overlays
  @Environment(\.slate) private var slate
  let target: String
  let send: (String) -> Void
  let edit: (String) -> Void

  var body: some View {
    let mine = talk.target == target && talk.isRecording
    let cancelling = mine && talk.phase == .recording(cancel: true)
    HStack(spacing: 8) {
      DesignIcon("audio-lines", size: 18)
      Text(mine ? (cancelling ? "Release to cancel" : "Release to send") : "Hold to talk").lineLimit(1)
    }
    .slateText(.ui, if: slate, else: 15, 20, weight: .semibold, relativeTo: .subheadline)
    .foregroundStyle(mine ? .white : slate ? Slate.secondaryForeground : SH.fg)
    .padding(.horizontal, 16)
    .frame(minWidth: 130, maxWidth: .infinity, minHeight: 44)
    .background(mine ? (cancelling ? (slate ? Slate.mutedForeground : SH.fg3) : (slate ? Slate.destructiveFill : SH.bad)) : (slate ? Slate.secondary : SH.pill),
                in: slate ? AnyShape(RoundedRectangle(cornerRadius: Slate.controlRadius)) : AnyShape(Capsule()))
    .contentShape(Capsule())
    .animation(.easeOut(duration: 0.12), value: mine)
    .modifier(TalkHold(target: target, tap: { overlays.show(toast: String(localized: "Hold to talk")) }, send: send, edit: edit))
    .accessibilityElement()
    .accessibilityLabel(mine ? "Stop recording" : "Hold to talk")
    .accessibilityIdentifier("holdToTalk")
    .accessibilityHint(mine ? "" : "Double-tap to record, then double-tap again to stop.")
    .accessibilityAddTraits(.isButton)
    .accessibilityAction {
      if mine {
        talk.release()
      } else {
        talk.begin(target, overlays: overlays, send: send, edit: edit)
      }
    }
  }
}

/// Press and hold to talk into `target`, as on Hold to talk and, as the design has it, a composer's text: recording starts
/// after `delay`; sliding 50 points past the sides or below, or 70 above, cancels; release sends after the Voice delay. A
/// shorter press that lifts where it went down is `tap`; one a scroll view takes over is a scroll, never a tap. Inactive, it
/// leaves every touch to what it covers.
struct TalkHold: ViewModifier {
  @Environment(Talk.self) private var talk
  @Environment(Overlays.self) private var overlays
  let target: String
  var delay = Duration.milliseconds(220)
  var active = true
  let tap: () -> Void
  let send: (String) -> Void
  let edit: (String) -> Void
  @State private var hold: Task<Void, Never>?
  @State private var size = CGSize.zero
  /// Resets when the finger lifts and when a scroll view takes the touch, so neither leaves the microphone on.
  @GestureState private var pressed = false

  func body(content: Content) -> some View {
    content
      .onGeometryChange(for: CGSize.self, of: \.size) { size = $0 }
      .highPriorityGesture(
        DragGesture(minimumDistance: 0)
          .updating($pressed) { _, pressed, _ in pressed = true }
          .onChanged { value in
            if talk.target == target {
              let point = value.location
              talk.arm(point.x < -50 || point.x > size.width + 50 || point.y < -70 || point.y > size.height + 50)
            } else if hypot(value.translation.width, value.translation.height) >= 10 {
              // A finger that moves before the hold begins is a swipe or a scroll, not a press and hold.
              hold?.cancel()
              hold = nil
            }
          }
          // A gesture a scroll view cancels never ends here.
          .onEnded { value in
            if talk.target != target, hypot(value.translation.width, value.translation.height) < 10 {
              tap()
            }
          },
        including: active ? .all : .subviews
      )
      .onChange(of: pressed) { _, down in
        hold?.cancel()
        hold = nil
        if down {
          hold = Task {
            do { try await Task.sleep(for: delay) } catch { return }
            talk.begin(target, overlays: overlays, send: send, edit: edit)
          }
        } else if talk.target == target, talk.isRecording {
          talk.release()
        }
      }
  }
}

/// Sends a field's typed words, beside Hold to talk while there are any: a keyboard without a send key, such as a hardware one,
/// still has a way to send.
struct SendButton: View {
  @Environment(\.slate) private var slate
  let text: String
  var label: LocalizedStringResource = "Send"
  let action: () -> Void

  var body: some View {
    if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
      Group {
        if slate {
          SlateSendButton(label: label, action: action).padding(6)
        } else {
          Button(action: action) {
            DesignIcon("arrow-up", size: 20).foregroundStyle(SH.inverse)
              .frame(width: 44, height: 44).background(SH.fg, in: Circle())
          }
          .buttonStyle(.plain)
          .accessibilityLabel(Text(label))
        }
      }
      .accessibilityIdentifier("sendTyped")
    }
  }
}

/// What a field shows while its recording runs: live words, then Transcribing, then the text with a countdown
/// and ✕ · Edit · the field's own verb.
struct TalkPanel: View {
  @Environment(Talk.self) private var talk
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.slate) private var slate
  /// "Sending", "Answering" or "Starting".
  let verb: LocalizedStringResource
  /// "Send", "Answer" or "Start".
  let now: LocalizedStringResource

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      switch talk.phase {
      case let .recording(cancel):
        HStack(alignment: .top, spacing: 10) {
          RecordingDot().padding(.top, 6)
          Text(talk.heard.isEmpty ? String(localized: "Listening…") : talk.heard)
            .slateText(.muted, if: slate, else: 17, 22)
            .foregroundStyle(talk.heard.isEmpty ? (slate ? Slate.mutedForeground : SH.fg2) : (slate ? Slate.foreground : SH.fg))
            .frame(maxWidth: .infinity, alignment: .leading)
          Waveform()
        }
        HStack(spacing: 6) {
          DesignIcon(cancel ? "x" : "arrow-up", size: slate ? 12 : 13)
          Text(cancel ? "Release to cancel" : "Release to send · slide away to cancel")
        }
        .slateText(.caption, if: slate, else: 13, 18, weight: .semibold, relativeTo: .footnote)
        .foregroundStyle(cancel ? (slate ? Slate.destructive : SH.bad) : (slate ? Slate.mutedForeground : SH.fg2))
      case .transcribing:
        HStack(spacing: 8) {
          Spinner(size: 16, color: slate ? Slate.mutedForeground : SH.fg2)
          Text("Transcribing")
        }
        .slateText(.muted, if: slate, else: 16, 21, relativeTo: .callout).foregroundStyle(slate ? Slate.mutedForeground : SH.fg2).frame(minHeight: 30)
      case let .pending(left):
        Text(talk.text).slateText(.muted, if: slate, else: 17, 22).foregroundStyle(slate ? Slate.foreground : SH.fg).frame(maxWidth: .infinity, alignment: .leading)
        if left != nil {
          CountdownBar(seconds: Talk.delay)
        }
        if slate {
          HStack(spacing: 8) {
            Group {
              if let left {
                Text("\(Text(verb)) in \(left)")
              } else {
                Text("Ready")
              }
            }
            .slateText(.ui).monospacedDigit().foregroundStyle(Slate.foreground)
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityAddTraits(.updatesFrequently)
            Button { talk.end() } label: { DesignIcon("x", size: 16) }
              .buttonStyle(SlateButtonStyle(kind: .outline, icon: true)).accessibilityLabel("Don’t send")
            Button { talk.edit() } label: {
              HStack(spacing: 6) {
                DesignIcon("pencil", size: 16)
                Text("Edit")
              }
            }
            .buttonStyle(SlateButtonStyle(kind: .outline))
            Button { talk.sendNow() } label: { Text(now) }.buttonStyle(SlateButtonStyle())
          }
        } else {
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
        }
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
  @Environment(\.slate) private var slate
  let seconds: Int
  @State private var empty = false

  var body: some View {
    Capsule().fill(slate ? Slate.muted : SH.pill).frame(height: slate ? 4 : 3)
      .overlay(alignment: .leading) {
        Capsule().fill(slate ? Slate.primary : SH.brand).scaleEffect(x: empty ? 0 : 1, anchor: .leading)
      }
      .clipShape(Capsule())
      .onAppear { withAnimation(.linear(duration: Double(seconds))) { empty = true } }
      .accessibilityHidden(true)
  }
}

private struct RecordingDot: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.slate) private var slate
  @State private var dim = false

  var body: some View {
    Circle().fill(slate ? Slate.destructive : SH.bad).frame(width: 10, height: 10).opacity(dim ? 0.35 : 1)
      .onAppear {
        guard !reduceMotion else { return }
        withAnimation(.easeInOut(duration: 0.6).repeatForever()) { dim = true }
      }
      .accessibilityHidden(true)
  }
}

/// Twelve bars that rise and fall while the microphone listens, in brand or, on Slate, the text's color; still with Reduce Motion.
private struct Waveform: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.slate) private var slate

  var body: some View {
    TimelineView(.animation(paused: reduceMotion)) { context in
      let time = context.date.timeIntervalSinceReferenceDate
      HStack(spacing: 3) {
        ForEach(0 ..< 12, id: \.self) { index in
          let period = 0.7 + Double(index % 3) * 0.17
          let level = reduceMotion ? 0.5 : 0.3 + 0.7 * abs(sin((time - Double(index) * 0.06) * .pi / period))
          Capsule().fill(slate ? Slate.foreground : SH.brand).frame(width: 3, height: 24 * level)
        }
      }
      .frame(height: 24)
    }
    .accessibilityHidden(true)
  }
}
