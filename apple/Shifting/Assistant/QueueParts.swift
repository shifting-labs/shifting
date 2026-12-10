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

extension HomeCard.Kind {
  var label: String {
    switch self {
    case .question: String(localized: "Question")
    case .approval: String(localized: "Approval")
    case .mention: String(localized: "Mention")
    case .reply: String(localized: "Reply")
    case .failed: String(localized: "Failed")
    case .stuck: String(localized: "Looks stuck")
    case .review: String(localized: "Review")
    case .outdated: String(localized: "Out of date")
    case .draft: String(localized: "Draft ready")
    case .delivered: String(localized: "Delivered")
    case .fyi: String(localized: "FYI")
    case .close: String(localized: "Ready to close")
    case .reviewRequest: String(localized: "Review request")
    case .reviewAgain: String(localized: "Review again")
    case .changesRequested: String(localized: "Changes requested")
    case .checkFailed: String(localized: "Check failed")
    case .markReady: String(localized: "Draft ready")
    case .readyToMerge: String(localized: "Ready to merge")
    case .yourPull: String(localized: "Your pull request")
    case .assigned: String(localized: "Assigned to you")
    }
  }

  var icon: String {
    switch self {
    case .question: "message-circle-question"
    case .approval: "shield-check"
    case .mention: "at-sign"
    case .reply: "message-square"
    case .failed: "circle-x"
    case .stuck: "hourglass"
    case .review: "eye"
    case .outdated: "history"
    case .draft: "git-pull-request-draft"
    case .delivered: "package-check"
    case .fyi: "info"
    case .close: "circle-check"
    case .reviewRequest: "eye"
    case .reviewAgain: "refresh-cw"
    case .changesRequested: "file-diff"
    case .checkFailed: "circle-x"
    case .markReady: "git-pull-request-draft"
    case .readyToMerge: "git-merge"
    case .yourPull: "git-pull-request"
    case .assigned: "circle-dot"
    }
  }

  var hue: Hue {
    switch self {
    case .question, .mention, .reply, .review, .reviewRequest, .reviewAgain, .assigned: .blue
    case .approval: .accent
    case .failed, .checkFailed: .red
    case .stuck, .outdated, .changesRequested: .amber
    case .draft, .delivered, .markReady, .readyToMerge, .yourPull, .close: .green
    case .fyi: .grey
    }
  }

  /// Its icon on home: neutral, unless something failed, is stuck, is out of date or has changes asked of it.
  var tint: Color {
    switch self {
    case .failed, .checkFailed: Slate.destructive
    case .stuck, .outdated, .changesRequested: Slate.warningText
    default: Slate.foreground
    }
  }

  /// Question and Approval wait on a clock.
  var timed: Bool {
    self == .question || self == .approval
  }
}

extension HomePick.Reason {
  var label: String {
    switch self {
    case .asked: String(localized: "Asked of you")
    case .unfinished: String(localized: "Unfinished")
    case .focus: String(localized: "Your focus")
    case .explore: String(localized: "Explore")
    }
  }

  var icon: String {
    switch self {
    case .asked: "user"
    case .unfinished: "circle-dashed"
    case .focus: "target"
    case .explore: "compass"
    }
  }
}

extension HomeSubject {
  /// The subject's type icon in its state colour, like GitHub's.
  var look: (icon: String, hue: Hue) {
    switch (kind, state) {
    case (.pullRequest, .draft): ("git-pull-request-draft", .grey)
    case (.pullRequest, .merged): ("git-merge", .purple)
    case (.pullRequest, .closed): ("git-pull-request-closed", .red)
    case (.pullRequest, _): ("git-pull-request", .green)
    case (.issue, .closed), (.issue, .done): ("circle-check", .purple)
    case (.issue, _): ("circle-dot", .green)
    case (.jira, _): ("ticket", .blue)
    case (.note, _): ("notebook-pen", .purple)
    case (.task, .running): ("bot", .amber)
    case (.task, .failed): ("bot", .red)
    case (.task, .waiting): ("bot", .accent)
    case (.task, _): ("bot", .grey)
    }
  }

  /// Its icon on home: its state's color, but neutral for a ticket or a note, whose icon says only what it is.
  var tint: Color {
    switch (kind, state) {
    case (.jira, _), (.note, _): Slate.mutedForeground
    case (.task, .running): Slate.infoText
    default: look.hue.slate
    }
  }

  /// A pull request's or issue's "owner/repo", whose host says whether its people's GitHub faces load.
  var repository: String {
    String(ref.split(separator: "#").first ?? Substring(ref))
  }

  /// A Jira ticket or a local note opens in the item sheet; the rest open their own page.
  var opensSheet: Bool {
    kind == .jira || kind == .note
  }

  var noun: String {
    switch kind {
    case .pullRequest: state == .draft ? String(localized: "draft pull request") : String(localized: "pull request")
    case .issue: String(localized: "issue")
    case .task: String(localized: "task")
    case .jira: String(localized: "Jira ticket")
    case .note: String(localized: "local note")
    }
  }

  /// The title beside a chip's key; a task's and a note's ref already is their title.
  var chipTitle: String? {
    kind == .task || kind == .note ? nil : title.flatMap { $0.isEmpty ? nil : $0 }
  }
}

/// The kind's icon on a small tile; the kind's name is for VoiceOver.
struct KindTile: View {
  let label: String
  let icon: String
  var tint = Slate.foreground

  var body: some View {
    DesignIcon(icon, size: 14).foregroundStyle(tint).slateTile()
      .accessibilityElement().accessibilityLabel(label)
  }
}

/// The subject's link on line 1: its type icon in its state's color, which a task's kind already says, its key, the author's face
/// and a chevron; the key drops the owner, then shortens the repository in the middle, never the number.
struct SubjectKey: View {
  let subject: HomeSubject
  let open: () -> Void

  var body: some View {
    Button(action: open) {
      HStack(spacing: 4) {
        if subject.kind != .task {
          DesignIcon(subject.look.icon, size: 14).foregroundStyle(subject.tint)
        }
        KeyText(key: subject.ref)
        if let author = subject.author, subject.kind == .pullRequest || subject.kind == .issue {
          Avatar(repository: subject.repository, login: author, size: 16)
        }
        DesignIcon("chevron-right", size: 12).foregroundStyle(Slate.mutedForeground)
      }
      .slateText(.ui).foregroundStyle(Slate.foreground)
      .frame(minHeight: 44, alignment: .leading)
      .contentShape(Rectangle())
    }
    .buttonStyle(PressedFade())
    .padding(.vertical, -10)
    .accessibilityLabel(String(localized: "Open \(subject.noun) \(subject.ref)") + (subject.chipTitle.map { ", \($0)" } ?? ""))
  }
}

/// A key on one line: the whole ref, or a shorter form that keeps its number.
struct KeyText: View {
  let key: String

  var body: some View {
    if key.range(of: #"#\d+$"#, options: .regularExpression) == nil {
      Text(key).lineLimit(1).truncationMode(.tail)
    } else {
      ViewThatFits(in: .horizontal) {
        ForEach(Self.fits(key), id: \.self) { Text($0).lineLimit(1).fixedSize() }
        Text(Self.fits(key).last ?? key).lineLimit(1)
      }
    }
  }

  /// The ref, then shorter forms that keep its number: owner/repository#12350 → repository#12350 → repos…tory#12350, one
  /// letter fewer each time, then the number alone.
  static func fits(_ ref: String) -> [String] {
    guard let hash = ref.lastIndex(of: "#") else { return [ref] }
    let number = String(ref[hash...])
    let path = String(ref[..<hash])
    let repository = path.split(separator: "/").last.map(String.init) ?? path
    var forms = [ref]
    if repository != path {
      forms.append(repository + number)
    }
    for kept in stride(from: repository.count - 1, through: 2, by: -1) {
      forms.append(String(repository.prefix((kept + 1) / 2)) + "…" + String(repository.suffix(kept / 2)) + number)
    }
    return forms + [number]
  }
}

/// A question's or approval's clock: a 12-point ring that drains over its 15-minute window, and the time left: "13m", then "9:12"
/// under 10 minutes; red under 2 minutes, "expired" at 0. With Reduce Motion the ring steps once a minute.
struct TimerRing: View {
  @Environment(HomeMemory.self) private var memory
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let deadline: Date

  var body: some View {
    Clock(from: .now, every: reduceMotion ? 60 : 1) { date in
      let left = deadline.timeIntervalSince(memory.frozenAt ?? date)
      let color = left < 120 ? Slate.destructive : Slate.mutedForeground
      HStack(spacing: 4) {
        ZStack {
          Circle().stroke(Slate.border, lineWidth: 2)
          Circle().trim(from: 0, to: max(0, min(1, left / 900))).stroke(color, style: StrokeStyle(lineWidth: 2)).rotationEffect(.degrees(-90))
        }
        .frame(width: 10, height: 10).padding(1)
        Text(Self.text(left)).monospacedDigit()
      }
      .slateText(.caption.weight(.regular)).foregroundStyle(color)
      .fixedSize()
      .accessibilityElement(children: .ignore).accessibilityLabel(Self.spoken(left))
    }
  }

  static func text(_ left: TimeInterval) -> String {
    guard left > 0 else { return String(localized: "expired") }
    return left >= 600 ? String(localized: "\(Int(left / 60))m") : Feed.countdown(left)
  }

  static func spoken(_ left: TimeInterval) -> String {
    guard left > 0 else { return String(localized: "Expired") }
    let seconds = Int(left.rounded(.up))
    return String(localized: "\(seconds / 60) minutes \(seconds % 60) seconds left")
  }
}

/// One linked item: its icon in its state's color, its key, its title muted and the author's face; 32 points high in a 44-point
/// target. It wraps with the others and its title ends in an ellipsis.
struct LinkChip: View {
  let subject: HomeSubject
  let tap: () -> Void

  var body: some View {
    Button(action: tap) {
      HStack(spacing: 6) {
        DesignIcon(subject.look.icon, size: 12).foregroundStyle(subject.tint)
        KeyText(key: subject.ref).font(SlateText.caption.font).foregroundStyle(Slate.foreground).layoutPriority(1)
        if let title = subject.chipTitle {
          Text(title).lineLimit(1).truncationMode(.tail)
        }
        if let author = subject.author, subject.kind == .pullRequest || subject.kind == .issue {
          Avatar(repository: subject.repository, login: author, size: 16)
        }
      }
      .slateCaption()
      .padding(.horizontal, 10).frame(minHeight: 32)
      .overlay { RoundedRectangle(cornerRadius: Slate.controlRadius).strokeBorder(Slate.border, lineWidth: 1) }
      .padding(.vertical, 6).contentShape(Rectangle()).padding(.vertical, -6)
    }
    .buttonStyle(PressedFade())
    .accessibilityLabel((subject.opensSheet ? String(localized: "Quick look: ") : String(localized: "Open ")) + "\(subject.noun) \(subject.ref)"
      + (subject.chipTitle.map { ", \($0)" } ?? ""))
  }
}

/// A subject as a 44-point row that opens it: its icon in its state's color, its key, its title muted and ending in an ellipsis, and
/// a chevron.
struct SubjectRow: View {
  let subject: HomeSubject
  let open: () -> Void

  var body: some View {
    Button(action: open) {
      HStack(spacing: 8) {
        DesignIcon(subject.look.icon, size: 16).foregroundStyle(subject.tint)
        KeyText(key: subject.ref).font(SlateText.ui.font).foregroundStyle(Slate.foreground).layoutPriority(1)
        Text(subject.chipTitle ?? "").lineLimit(1).truncationMode(.tail).frame(maxWidth: .infinity, alignment: .leading)
        DesignIcon("chevron-right", size: 16)
      }
      .slateText(.muted).foregroundStyle(Slate.mutedForeground)
      .padding(.horizontal, 16).frame(minHeight: 44)
      .contentShape(Rectangle())
    }
    .buttonStyle(PressedFade())
    .accessibilityLabel((subject.opensSheet ? String(localized: "Quick look: ") : String(localized: "Open ")) + "\(subject.noun) \(subject.ref)"
      + (subject.chipTitle.map { ", \($0)" } ?? ""))
  }
}

/// The linked items, wrapping; nothing scrolls sideways.
struct LinkChips: View {
  let links: [HomeSubject]
  let open: (HomeSubject) -> Void

  var body: some View {
    if !links.isEmpty {
      FlowRow(spacing: 8, lineSpacing: 12) {
        ForEach(links, id: \.self) { link in LinkChip(subject: link) { open(link) } }
      }
    }
  }
}

/// A 2-point bar along the bottom that drains from full over `duration` from `start`; it steps once a second with Reduce Motion.
struct DrainBar: View {
  @Environment(HomeMemory.self) private var memory
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let start: Date
  let duration: TimeInterval
  let color: Color

  var body: some View {
    Group {
      if reduceMotion || memory.frozen {
        // Whole seconds with Reduce Motion; held still for a design capture.
        TimelineView(.periodic(from: start, by: 1)) { context in
          let raw = 1 - (memory.frozenAt ?? context.date).timeIntervalSince(start) / duration
          let left = memory.frozen ? raw : (raw * duration).rounded(.up) / duration
          GeometryReader { box in
            Rectangle().fill(color).frame(width: box.size.width * max(0, min(1, left)))
          }
        }
      } else {
        // Core Animation drains it, so the hold's seconds cost no frames on the main thread.
        LayerLoop(kind: .drain(start: start, duration: duration), color: color)
      }
    }
    .frame(height: 2)
    .accessibilityHidden(true)
  }
}

/// "5s" counting down to the end of a hold.
struct HoldCount: View {
  @Environment(HomeMemory.self) private var memory
  let start: Date

  var body: some View {
    Clock(from: start, every: 0.25) { date in
      let left = HomeHold.holdFor - (memory.frozenAt ?? date).timeIntervalSince(start)
      Text(verbatim: "\(max(0, Int(left.rounded(.up))))s").monospacedDigit()
    }
  }
}
