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

/// A card answered on a task's page: what you tapped and when, with Cancel while it can still be taken back, and under it one row
/// that says where the answer is on its way to the agent. The row shows only the newest stage, never goes back, holds each stage
/// at least half a second so a quick one doesn't flicker, and folds away once a step after the answer arrives.
struct AnswerCard: View {
  @Environment(\.dynamicTypeSize) private var typeSize
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  /// The tile's icon: a check, or a shield for an approval.
  let icon: String
  /// "Push now · 7:58 PM".
  let title: String
  /// "Question · owner/repo#41".
  let detail: String
  /// Where it is; nil once a step after it shows.
  let delivery: TaskDelivery?
  let macName: String
  /// The icon that says why it waits on this iPhone: the Mac asleep or offline.
  var away: String?
  var cancel: (() -> Void)?
  @State private var shown: TaskDelivery.Stage?
  @State private var since = Date.distantPast
  @State private var waiting: Task<Void, Never>?
  @State private var times = false

  var body: some View {
    let large = typeSize.isAccessibilitySize
    SlateCard {
      TileRow {
        DesignIcon(icon, size: 14).foregroundStyle(Slate.successText)
      } words: {
        Text(title).fixedSize(horizontal: false, vertical: true)
        Text(detail).slateCaption().fixedSize(horizontal: false, vertical: true)
      } trailing: {
        if let cancel, !large {
          Button("Cancel", action: cancel).buttonStyle(SlateButtonStyle(kind: .outline))
        }
      }
      .padding(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 8)).frame(minHeight: 60)
      // At the largest sizes Cancel goes under the words, which would otherwise split.
      if let cancel, large {
        Button("Cancel", action: cancel).buttonStyle(SlateButtonStyle(kind: .outline))
          .frame(maxWidth: .infinity, alignment: .trailing).padding(.horizontal, 12).padding(.bottom, 12)
      }
      if let delivery {
        status(shown ?? delivery.stage, delivery: delivery, large: large)
          .transition(.opacity)
      }
    }
    .accessibilityElement(children: .contain)
    .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: delivery == nil)
    .onChange(of: delivery?.stage, initial: true) { _, stage in
      if let stage {
        advance(to: stage)
      }
    }
  }

  private func status(_ stage: TaskDelivery.Stage, delivery: TaskDelivery, large: Bool) -> some View {
    VStack(spacing: 0) {
      Button {
        withAnimation(reduceMotion ? nil : .snappy(duration: 0.2)) { times.toggle() }
      } label: {
        HStack(alignment: large ? .top : .center, spacing: 8) {
          mark(stage).padding(.top, large ? 2 : 0)
          if large {
            VStack(alignment: .leading, spacing: 0) {
              words(stage)
              timer(stage, delivery: delivery)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
          } else {
            words(stage).frame(maxWidth: .infinity, alignment: .leading)
            timer(stage, delivery: delivery)
          }
          DesignIcon(times ? "chevron-up" : "chevron-down", size: 14).foregroundStyle(Slate.mutedForeground)
        }
        .padding(.leading, 16).padding(.trailing, 12).padding(.vertical, large ? 12 : 0).frame(minHeight: 44)
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel(Self.words(stage, macName: macName, away: away != nil))
      .accessibilityHint(times ? String(localized: "Hides the times") : String(localized: "Shows the times"))
      if times {
        VStack(spacing: 4) {
          ForEach(Self.times(delivery, macName: macName), id: \.0) { what, when in
            HStack(spacing: 12) {
              Text(what)
              Spacer(minLength: 0)
              Text(when).monospacedDigit()
            }
            .accessibilityElement(children: .combine)
          }
        }
        .slateCaption().padding(.leading, 40).padding(.trailing, 16).padding(.bottom, 12)
      }
    }
    .background(Slate.muted.opacity(0.4))
    .overlay(alignment: .top) { SlateDivider() }
  }

  @ViewBuilder private func mark(_ stage: TaskDelivery.Stage) -> some View {
    if stage == .onPhone, let away {
      // Nothing moves while it waits for the Mac; the icon says why.
      DesignIcon(away, size: 16).foregroundStyle(Slate.warningText)
    } else {
      Spinner(size: 16, color: Slate.mutedForeground)
    }
  }

  private func words(_ stage: TaskDelivery.Stage) -> some View {
    let text = Self.words(stage, macName: macName, away: away != nil)
    // The agent at work gets the light that crosses a running step; the stages before it keep only their spinner.
    return Sweep(on: stage == .working) { sweeping in
      Text(text).slateText(.muted).foregroundStyle(sweeping ? Slate.mutedForeground : Slate.foreground)
    }
    .id(text)
    .transition(.opacity)
  }

  static func words(_ stage: TaskDelivery.Stage, macName: String, away: Bool) -> String {
    switch stage {
    case .onPhone: away ? String(localized: "Waiting on this iPhone · sends when \(macName) is back") : String(localized: "Waiting on this iPhone")
    case .sending(iCloud: false): String(localized: "Sending to \(macName)")
    case .sending(iCloud: true): String(localized: "Sending through iCloud")
    case .inICloud: String(localized: "In iCloud · waiting for \(macName)")
    case .onServer: String(localized: "On your server · waiting for \(macName)")
    case .received: String(localized: "\(macName) has it")
    case .working: String(localized: "Agent is on it")
    }
  }

  /// One clock at a time: in iCloud it counts from the send, so a slow iCloud reads as time passing; at work, from the hand-off.
  @ViewBuilder private func timer(_ stage: TaskDelivery.Stage, delivery: TaskDelivery) -> some View {
    let from: Date? = switch stage {
    case .inICloud, .onServer: delivery.sentAt
    case .working: delivery.workingAt ?? delivery.receivedAt ?? delivery.sentAt
    default: nil
    }
    if let from {
      Clock(from: from) { now in
        Text(Talk.timer(now.timeIntervalSince(from))).slateCaption().monospacedDigit()
      }
    }
  }

  /// What a tap on the row opens: when it left this iPhone, by this iPhone's clock, and how long after that its Mac had it and
  /// handed it to the agent.
  static func times(_ delivery: TaskDelivery, macName: String) -> [(String, String)] {
    var rows = [(String(localized: "Sent from this iPhone"), Feed.clock(delivery.sentAt))]
    if let received = delivery.receivedAt {
      rows.append((String(localized: "\(macName) had it"), "+\(Talk.span(received.timeIntervalSince(delivery.sentAt)))"))
    }
    if let working = delivery.workingAt {
      rows.append((String(localized: "Agent got it"), "+\(Talk.span(working.timeIntervalSince(delivery.sentAt)))"))
    }
    return rows
  }

  /// Shows `stage` once the one showing has had half a second; one that is overtaken while it waits is never shown.
  private func advance(to stage: TaskDelivery.Stage) {
    guard let current = shown else {
      shown = stage
      since = .now
      return
    }
    guard stage != current, stage.rank >= current.rank else { return }
    waiting?.cancel()
    let wait = 0.5 - Date.now.timeIntervalSince(since)
    guard wait > 0 else { return show(stage) }
    waiting = Task {
      try? await Task.sleep(for: .seconds(wait))
      if !Task.isCancelled {
        show(stage)
      }
    }
  }

  private func show(_ stage: TaskDelivery.Stage) {
    withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.15)) { shown = stage }
    since = .now
  }
}
