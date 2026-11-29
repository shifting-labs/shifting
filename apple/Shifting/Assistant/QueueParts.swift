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
    }
  }

  var hue: Hue {
    switch self {
    case .question, .mention, .reply, .review: .blue
    case .approval: .accent
    case .failed: .red
    case .stuck, .outdated: .amber
    case .draft, .delivered: .green
    case .fyi: .grey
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

  var hue: Hue {
    switch self {
    case .asked: .blue
    case .unfinished: .amber
    case .focus: .accent
    case .explore: .grey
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

/// The kind as a 24-point tinted circle with its icon; the kind's name is for VoiceOver.
struct KindDot: View {
  let label: String
  let icon: String
  let hue: Hue

  var body: some View {
    DesignIcon(icon, size: 14).foregroundStyle(hue.color)
      .frame(width: 24, height: 24).background(hue.tint(0.17), in: Circle())
      .accessibilityElement().accessibilityLabel(label)
  }
}

/// A person's face as the design draws it: the login's first letter on a tint of a colour the login picks.
struct InitialAvatar: View {
  let login: String
  let size: CGFloat

  var body: some View {
    // A stable pick, so a face keeps its colour across launches.
    let hue = Self.hues[login.lowercased().unicodeScalars.reduce(0) { $0 + Int($1.value) } % Self.hues.count]
    Text(login.prefix(1).uppercased())
      .font(.system(size: size * 0.58, weight: .semibold))
      .foregroundStyle(hue.color)
      .frame(width: size, height: size).background(hue.tint(0.24), in: Circle())
      .accessibilityHidden(true)
  }

  private static let hues: [Hue] = [.accent, .blue, .green, .amber, .purple]
}

/// The subject's link on line 1: its type icon in state colour, its key in link colour and the author's face; the key drops the
/// owner, then shortens the repository in the middle, never the number. The title stays plain.
struct SubjectKey: View {
  let subject: HomeSubject
  let open: () -> Void

  var body: some View {
    let look = subject.look
    Button(action: open) {
      HStack(spacing: 5) {
        DesignIcon(look.icon, size: 14).foregroundStyle(look.hue.color)
        KeyText(key: subject.ref)
        if let author = subject.author, subject.kind == .pullRequest || subject.kind == .issue {
          Avatar(repository: subject.repository, login: author, size: 16)
        }
      }
      .shFont(13.5, 18, weight: .medium, relativeTo: .footnote).foregroundStyle(SH.brandText)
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
        ForEach(SubjectLink.fits(key), id: \.self) { Text($0).lineLimit(1).fixedSize() }
        Text(SubjectLink.fits(key).last ?? key).lineLimit(1)
      }
    }
  }
}

/// A pick's size, S to XL, in a small outlined box.
struct SizeBox: View {
  let size: String

  var body: some View {
    Text(size).shFont(11.5, 18, weight: .semibold, relativeTo: .caption2).foregroundStyle(SH.fg2)
      .padding(.horizontal, 5).frame(minWidth: 22, minHeight: 20)
      .overlay { RoundedRectangle(cornerRadius: 6).strokeBorder(SH.color(0xD0D7DE, 0x4A515C), lineWidth: 1) }
      .fixedSize()
      .accessibilityLabel(String(localized: "Size \(size)"))
  }
}

/// A question's or approval's clock: a 14-point ring that drains over its 15-minute window, and the time left: "13m", then "9:12"
/// under 10 minutes; amber, red under 2 minutes, "expired" at 0. With Reduce Motion the ring steps once a minute.
struct TimerRing: View {
  @Environment(HomeMemory.self) private var memory
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let deadline: Date

  var body: some View {
    Clock(from: .now, every: reduceMotion ? 60 : 1) { date in
      let left = deadline.timeIntervalSince(memory.frozenAt ?? date)
      let hue: Hue = left < 120 ? .red : .amber
      HStack(spacing: 5) {
        ZStack {
          Circle().stroke(SH.line, lineWidth: 3)
          Circle().trim(from: 0, to: max(0, min(1, left / 900))).stroke(hue.color, style: StrokeStyle(lineWidth: 3)).rotationEffect(.degrees(-90))
        }
        .frame(width: 11, height: 11).padding(1.5)
        Text(Self.text(left)).monospacedDigit()
      }
      .shFont(13, 17, weight: .medium, relativeTo: .footnote).foregroundStyle(hue.color)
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

/// One linked item: its icon in its kind's colour, its key in link colour, its title muted and the author's face; 32 points high in a
/// 44-point target. It wraps with the others and its title ends in an ellipsis.
struct LinkChip: View {
  let subject: HomeSubject
  let tap: () -> Void

  var body: some View {
    let look = subject.look
    Button(action: tap) {
      HStack(spacing: 5) {
        DesignIcon(look.icon, size: 14).foregroundStyle(look.hue.color)
        KeyText(key: subject.ref).fontWeight(.medium).foregroundStyle(SH.brandText).layoutPriority(1)
        if let title = subject.chipTitle {
          Text(title).lineLimit(1).truncationMode(.tail).foregroundStyle(SH.fg2)
        }
        if let author = subject.author, subject.kind == .pullRequest || subject.kind == .issue {
          Avatar(repository: subject.repository, login: author, size: 18).padding(.trailing, -4)
        }
      }
      .shFont(13.5, 18, relativeTo: .footnote)
      .padding(.leading, 8).padding(.trailing, 10).frame(height: 32)
      .background(SH.surface, in: Capsule())
      .overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
      .padding(.vertical, 6).contentShape(Rectangle()).padding(.vertical, -6)
    }
    .buttonStyle(PressedFade())
    .accessibilityLabel((subject.opensSheet ? String(localized: "Quick look: ") : String(localized: "Open ")) + "\(subject.noun) \(subject.ref)"
      + (subject.chipTitle.map { ", \($0)" } ?? ""))
  }
}

/// A subject as a 44-point row that opens it: its icon in its state's colour, its key in link colour, its title muted and ending in
/// an ellipsis, and a chevron.
struct SubjectRow: View {
  let subject: HomeSubject
  let open: () -> Void

  var body: some View {
    let look = subject.look
    Button(action: open) {
      HStack(spacing: 6) {
        DesignIcon(look.icon, size: 14).foregroundStyle(look.hue.color)
        KeyText(key: subject.ref).fontWeight(.medium).foregroundStyle(SH.brandText).layoutPriority(1)
        Text(subject.chipTitle ?? "").lineLimit(1).truncationMode(.tail).foregroundStyle(SH.fg2).frame(maxWidth: .infinity, alignment: .leading)
        DesignIcon("chevron-right", size: 16).foregroundStyle(SH.fg2)
      }
      .shFont(13.5, 18, relativeTo: .footnote)
      .padding(.leading, 12).padding(.trailing, 8).frame(minHeight: 44)
      .background(SH.surface, in: RoundedRectangle(cornerRadius: 12))
      .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(SH.line, lineWidth: 1) }
      .contentShape(RoundedRectangle(cornerRadius: 12))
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
      FlowRow(spacing: 6, lineSpacing: 8) {
        ForEach(links, id: \.self) { link in LinkChip(subject: link) { open(link) } }
      }
    }
  }
}

/// A 3-point bar along the bottom that drains from full over `duration` from `start`; it steps once a second with Reduce Motion.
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
    .frame(height: 3)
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
