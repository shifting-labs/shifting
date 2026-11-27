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

/// The design's conversation colours beyond the shared tokens.
enum TalkInk {
  /// The open plan's to-do circles and a row's chevron.
  static let faint = BQ.fg3
  /// The dock's progress track.
  static let track = BQ.color(0xE6DCC0, 0x55503F)
}

/// A request: your words in a bubble at the right, or the Mac's label for one it made, with an accent icon.
struct RequestBubble: View {
  let text: String
  /// The accent icon of a request the Mac generated, such as a review or a conflict fix.
  var generated: String?

  var body: some View {
    TrailingFraction(fraction: 0.84) {
      HStack(alignment: .top, spacing: 8) {
        if let generated {
          DesignIcon(generated, size: 16).foregroundStyle(Hue.accent.color).padding(.top, 3)
        }
        Text(verbatim: text).bqFont(16, 22).foregroundStyle(BQ.fg).textSelection(.enabled)
      }
      .padding(.horizontal, 14).padding(.vertical, 9)
      .background(BQ.pill, in: UnevenRoundedRectangle(topLeadingRadius: 20, bottomLeadingRadius: 20, bottomTrailingRadius: 6, topTrailingRadius: 20))
    }
    .frame(maxWidth: .infinity, alignment: .trailing)
  }
}

/// A message that waits: its bubble at 60 %, then where it waits, with Send now while the agent works and Undo.
struct QueuedBubble: View {
  let text: String
  let status: String
  /// "loader" while it travels through iCloud.
  var icon = "clock"
  var sendNow: (() -> Void)?
  let undo: () -> Void

  var body: some View {
    VStack(alignment: .trailing, spacing: 2) {
      RequestBubble(text: text).opacity(0.6)
      HStack(spacing: 2) {
        DesignIcon(icon, size: 13).padding(.trailing, 3)
        Text(status)
        if let sendNow {
          Button(action: sendNow) {
            Text("Send now").fontWeight(.medium).foregroundStyle(Hue.accent.color).padding(.horizontal, 8).frame(minHeight: 44).contentShape(Rectangle())
          }
          .buttonStyle(.plain)
        }
        Button(action: undo) {
          Text("Undo").padding(.leading, 6).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
      }
      .bqFont(13, 17, relativeTo: .footnote).foregroundStyle(BQ.fg2)
      .accessibilityElement(children: .contain)
    }
    .frame(maxWidth: .infinity, alignment: .trailing)
  }
}

/// A step as one quiet row, the design's verb and icon for its kind.
struct StepRowModel: Identifiable, Equatable {
  let id: String
  let kind: ReadTaskStepRow.Kind
  let tool: String?
  let target: String
  let state: ReadTaskStepRow.State
  /// Its Mac is offline, so nothing is known to run: its icon stands still.
  var still = false
  /// A running step with no output for a while.
  var stuck = false
  let startedAt: Date
  let duration: TimeInterval?
  let added: Int?
  let removed: Int?
  /// Where its details come from, when its Mac can send them.
  let detail: ReadAddress?

  var verb: String {
    switch kind {
    case .run: String(localized: "Run")
    case .edit: String(localized: "Edit")
    case .create: String(localized: "Create")
    case .delete: String(localized: "Delete")
    case .rename: String(localized: "Rename")
    case .read: String(localized: "Read")
    case .list: String(localized: "List")
    case .search: String(localized: "Search")
    case .fetch: String(localized: "Fetch")
    case .subagent: String(localized: "Subagent")
    case .retry: String(localized: "Retrying")
    case .tool: line?.verb ?? tool ?? String(localized: "Tool")
    }
  }

  /// A tool that said what it did, such as "Read Foo.java · lines 1–40", reads as that line: its first word as the verb, the
  /// rest as the target, instead of the tool's own name.
  private var line: (verb: String, rest: String)? {
    guard kind == .tool, let first = target.split(separator: " ", maxSplits: 1).first else { return nil }
    return (String(first), String(target.dropFirst(first.count).drop { $0 == " " }))
  }

  var icon: String {
    if stuck {
      return "hourglass"
    }
    return switch kind {
    case .run: "square-terminal"
    case .edit, .rename: "pencil"
    case .create: "file-plus"
    case .delete: "file-minus"
    case .read: "file-text"
    case .list: "folder-open"
    case .search: "search"
    case .fetch: "globe"
    case .subagent: "bot"
    case .retry: "rotate-cw"
    case .tool: "wrench"
    }
  }

  /// A file is named by its file, not its path; the detail shows the path.
  var shownTarget: String {
    if let line {
      return line.rest
    }
    return switch kind {
    case .edit, .create, .delete, .rename, .read: (target as NSString).lastPathComponent.isEmpty ? target : (target as NSString).lastPathComponent
    default: target
    }
  }

  var live: Bool {
    state == .running || stuck
  }
}

/// One step: icon, verb, monospace target, the lines it changed, then its state; a tap opens its details in place.
struct StepRow: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let step: StepRowModel
  @Binding var open: Bool
  /// Details read when the row opens; nil where there are none.
  var details: AnyView?

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      Button {
        withAnimation(reduceMotion ? nil : .snappy(duration: 0.16)) { open.toggle() }
      } label: {
        HStack(spacing: 8) {
          Group {
            if step.state == .running, !step.stuck, !step.still {
              Pulse(size: 16, color: iconColor)
            } else {
              DesignIcon(step.icon, size: 16)
            }
          }
          .foregroundStyle(iconColor).frame(width: 18)
          Text(step.verb).bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(step.kind == .retry ? BQ.fg2 : BQ.fg).fixedSize()
          Text(verbatim: step.shownTarget)
            .bqFont(step.kind == .retry ? 14 : 13.5, 18, mono: step.kind != .retry, relativeTo: .footnote).foregroundStyle(BQ.fg2)
            .lineLimit(1).truncationMode(.tail).layoutPriority(-1)
          if let added = step.added {
            HStack(spacing: 4) {
              Text(verbatim: "+\(added)").foregroundStyle(Hue.green.color)
              Text(verbatim: "−\(step.removed ?? 0)").foregroundStyle(Hue.red.color)
            }
            .bqFont(13, 18, mono: true, relativeTo: .footnote).fixedSize()
          }
          Spacer(minLength: 0)
          StepTrailing(step: step)
          DesignIcon("chevron-down", size: 14).foregroundStyle(TalkInk.faint).rotationEffect(.degrees(open ? 180 : 0))
        }
        .padding(.horizontal, 8).padding(.vertical, 4).frame(minHeight: 44)
        .background(step.live ? HomeInk.working : .clear, in: RoundedRectangle(cornerRadius: 10))
        .contentShape(RoundedRectangle(cornerRadius: 10))
      }
      .buttonStyle(.plain)
      .padding(.horizontal, -8)
      .accessibilityElement(children: .ignore)
      .accessibilityLabel(label)
      .accessibilityValue(open ? String(localized: "Expanded") : String(localized: "Collapsed"))
      .accessibilityAddTraits(.isButton)
      if open, let details {
        details.padding(.top, 2).padding(.bottom, 8)
      }
    }
  }

  private var iconColor: Color {
    switch step.state {
    case .failed, .rejected: Hue.red.color
    default: step.live ? Hue.amber.color : BQ.fg2
    }
  }

  private var label: String {
    var parts = step.kind == .tool && !step.target.isEmpty ? [step.target] : [step.verb, step.target]
    if let added = step.added {
      parts.append(String(localized: "\(added) lines added, \(step.removed ?? 0) removed"))
    }
    if let trailing = StepTrailing.text(step, now: .now) {
      parts.append(trailing)
    }
    return parts.joined(separator: ", ")
  }
}

/// The end of a step row: a running step's timer, Needs you, Failed or Rejected, or how long a finished run took.
private struct StepTrailing: View {
  let step: StepRowModel

  var body: some View {
    if step.live {
      TimelineView(.periodic(from: step.startedAt, by: 1)) { context in
        trailing(Self.text(step, now: context.date))
      }
    } else {
      trailing(Self.text(step, now: .now))
    }
  }

  @ViewBuilder private func trailing(_ text: String?) -> some View {
    if let text {
      Text(text).bqFont(13, 17, relativeTo: .footnote).monospacedDigit().foregroundStyle(color).fixedSize()
    }
  }

  private var color: Color {
    switch step.state {
    case .running: Hue.amber.color
    case .failed, .rejected: Hue.red.color
    case .waiting: Hue.accent.color
    case .done: step.stuck ? Hue.amber.color : BQ.fg2
    }
  }

  static func text(_ step: StepRowModel, now: Date) -> String? {
    switch step.state {
    case .running: Talk.timer(now.timeIntervalSince(step.startedAt))
    case .failed: String(localized: "Failed")
    case .rejected: String(localized: "Rejected")
    case .waiting: String(localized: "Needs you")
    case .done: [.run, .subagent].contains(step.kind) ? step.duration.map(Talk.duration) : nil
    }
  }
}

/// A finished turn's steps as one line, such as "Completed · 5 steps · 2 files changed"; it opens to its rows in place.
struct TurnFold: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let text: String
  let tone: TalkPiece.Tone
  @Binding var open: Bool

  var body: some View {
    Button {
      withAnimation(reduceMotion ? nil : .snappy(duration: 0.16)) { open.toggle() }
    } label: {
      HStack(spacing: 7) {
        DesignIcon(tone == .done ? "circle-check" : tone == .stopped ? "circle-stop" : "circle-x", size: 15)
          .foregroundStyle(tone == .failed ? Hue.red.color : Hue.grey.color)
        Text(text).multilineTextAlignment(.leading)
        DesignIcon("chevron-down", size: 14).rotationEffect(.degrees(open ? 180 : 0))
      }
      .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      .padding(.horizontal, 8).frame(minHeight: 44).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .padding(.horizontal, -8)
    .accessibilityValue(open ? String(localized: "Expanded") : String(localized: "Collapsed"))
  }
}

/// The agent's or the Assistant's words on the page, with no box: Markdown, code blocks that scroll inside themselves.
struct ReplyText: View {
  let markdown: String

  var body: some View {
    MarkdownView(text: markdown, size: 16, style: .conversation).foregroundStyle(BQ.fg).textSelection(.enabled)
  }
}

/// Under a finished reply: how long it took and its steps, then copy and more, all muted and borderless.
struct MetaLine: View {
  let text: String
  var open: (() -> Void)?
  let copy: () -> Void
  let more: [Overlays.Action]
  @Environment(Overlays.self) private var overlays

  var body: some View {
    HStack(spacing: 0) {
      Button { open?() } label: {
        HStack(spacing: 2) {
          Text(text).monospacedDigit()
          DesignIcon("chevron-right", size: 13)
        }
        .bqFont(13, 17, relativeTo: .footnote).padding(.horizontal, 8).frame(minHeight: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      Button(action: copy) { DesignIcon("copy", size: 15).frame(width: 40, height: 44).contentShape(Rectangle()) }
        .buttonStyle(.plain).accessibilityLabel("Copy reply")
      if !more.isEmpty {
        Button { overlays.alert(text, actions: more) } label: { DesignIcon("ellipsis", size: 16).frame(width: 40, height: 44).contentShape(Rectangle()) }
          .buttonStyle(.plain).accessibilityLabel("More")
      }
    }
    .foregroundStyle(BQ.fg2)
    .padding(.horizontal, -8).padding(.top, -4)
  }
}

/// What a turn delivered when it changed files: "Changed n files +a −d", a row per file, and View changes.
struct FilesCard: View {
  let files: [ReadTaskTurn.File]
  let count: Int
  var viewChanges: (() -> Void)?

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      HStack(spacing: 8) {
        Text(count == 1 ? String(localized: "Changed 1 file") : String(localized: "Changed \(count) files"))
          .bqFont(15, 20, weight: .medium, relativeTo: .subheadline).frame(maxWidth: .infinity, alignment: .leading)
        Counts(added: files.reduce(0) { $0 + $1.added }, removed: files.reduce(0) { $0 + $1.removed }, size: 13, spacing: 5)
      }
      .frame(minHeight: 28)
      ForEach(files, id: \.path) { file in
        HStack(spacing: 8) {
          DesignIcon("file-code", size: 14).foregroundStyle(BQ.fg2)
          Text(verbatim: (file.path as NSString).lastPathComponent).bqFont(13, 18, mono: true, relativeTo: .footnote)
            .lineLimit(1).truncationMode(.middle).frame(maxWidth: .infinity, alignment: .leading)
          Counts(added: file.added, removed: file.removed, size: 12.5, spacing: 4)
        }
        .frame(minHeight: 32)
        .accessibilityElement(children: .combine)
      }
      if let viewChanges {
        Button(action: viewChanges) {
          HStack(spacing: 2) {
            Text("View changes")
            DesignIcon("chevron-right", size: 14)
          }
          .bqFont(14, 19, weight: .medium, relativeTo: .subheadline).foregroundStyle(Hue.accent.color)
          .padding(.horizontal, 4).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain).padding(.leading, -4)
      } else {
        Color.clear.frame(height: 10)
      }
    }
    .foregroundStyle(BQ.fg)
    .padding(.horizontal, 14).padding(.top, 10)
    .background(BQ.surface, in: RoundedRectangle(cornerRadius: 16))
    .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(BQ.line, lineWidth: 1) }
  }
}

/// Lines added and removed, green and red, in monospace.
struct Counts: View {
  let added: Int
  let removed: Int
  var size: CGFloat = 13
  var spacing: CGFloat = 4

  var body: some View {
    HStack(spacing: spacing) {
      Text(verbatim: "+\(added)").foregroundStyle(Hue.green.color)
      Text(verbatim: "−\(removed)").foregroundStyle(Hue.red.color)
    }
    .bqFont(size, 18, mono: true, relativeTo: .footnote).fixedSize()
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(String(localized: "\(added) lines added, \(removed) removed"))
  }
}

/// The pull request a turn opened, as its one card: the ref, the title, Draft or Open, and its checks.
struct DeliveredPullRequest: View {
  let ref: String
  let title: String
  let draft: Bool
  /// Passed and total checks, when known.
  let checks: (passed: Int, total: Int)?
  let open: () -> Void

  var body: some View {
    let hue: Hue = draft ? .grey : .green
    Button(action: open) {
      HStack(alignment: .top, spacing: 12) {
        DesignIcon(draft ? "git-pull-request-draft" : "git-pull-request", size: 17).foregroundStyle(hue.color)
          .frame(width: 32, height: 32).background(hue.tint(0.17), in: RoundedRectangle(cornerRadius: 9))
        VStack(alignment: .leading, spacing: 4) {
          Text(verbatim: ref).bqFont(14, 19, weight: .medium, relativeTo: .subheadline).foregroundStyle(Hue.accent.color).lineLimit(1)
          Text(verbatim: title).bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg).lineLimit(2).multilineTextAlignment(.leading)
          HStack(spacing: 8) {
            Text(draft ? "Draft" : "Open").bqFont(12.5, 22, weight: .medium, relativeTo: .caption).foregroundStyle(hue.color)
              .padding(.horizontal, 8).background(hue.tint(0.17), in: Capsule())
            if let checks {
              HStack(spacing: 3) {
                DesignIcon("check", size: 14).foregroundStyle(Hue.green.color)
                Text(verbatim: "\(checks.passed)/\(checks.total)").bqFont(13, 17, relativeTo: .footnote).monospacedDigit().foregroundStyle(BQ.fg)
              }
            }
          }
          .padding(.top, 2)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        DesignIcon("chevron-right", size: 17).foregroundStyle(TalkInk.faint).frame(maxHeight: .infinity)
      }
      .padding(.horizontal, 14).padding(.vertical, 12)
      .background(BQ.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(BQ.line, lineWidth: 1) }
      .contentShape(RoundedRectangle(cornerRadius: 16))
    }
    .buttonStyle(.plain)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(checks.map { String(localized: "Pull request \(ref), \(title), \($0.passed) of \($0.total) checks pass") }
      ?? String(localized: "Pull request \(ref), \(title)"))
    .accessibilityAddTraits(.isButton)
  }
}

/// One muted line for something that needs no card: a retry, a rate limit, who stopped the task.
struct QuietLine: View {
  let icon: String
  let text: String

  var body: some View {
    HStack(spacing: 7) {
      DesignIcon(icon, size: 14)
      Text(text)
    }
    .bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).frame(minHeight: 32)
    .accessibilityElement(children: .combine)
  }
}

/// "Earlier turns" at the top of a long conversation.
struct EarlierTurns: View {
  let loading: Bool
  let action: () -> Void

  var body: some View {
    Button(action: action) {
      HStack(spacing: 6) {
        if loading {
          Spinner(size: 15, color: BQ.fg2)
        } else {
          DesignIcon("arrow-up", size: 15)
        }
        Text("Earlier turns")
      }
      .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      .padding(.horizontal, 14).frame(minHeight: 44).contentShape(Capsule())
    }
    .buttonStyle(.plain)
    .disabled(loading)
    .frame(maxWidth: .infinity)
  }
}

/// The time words a conversation uses.
extension Talk {
  /// "0:19", "18:04", "1:42:03": a running step's timer.
  nonisolated static func timer(_ seconds: TimeInterval) -> String {
    let value = max(0, Int(seconds))
    return value < 3600 ? String(format: "%d:%02d", value / 60, value % 60) : String(format: "%d:%02d:%02d", value / 3600, value / 60 % 60, value % 60)
  }

  /// "41 s", "1 min 04 s", "1 h 42 min": how long something took.
  nonisolated static func duration(_ seconds: TimeInterval) -> String {
    let value = max(0, Int(seconds.rounded()))
    if value < 60 {
      return String(localized: "\(value) s")
    }
    if value < 3600 {
      return String(localized: "\(value / 60) min \(String(format: "%02d", value % 60)) s")
    }
    return String(localized: "\(value / 3600) h \(value / 60 % 60) min")
  }

  /// "48 s", "12 min", "2 h 10 min": how long a task has run, for its header.
  nonisolated static func span(_ seconds: TimeInterval) -> String {
    let value = max(0, Int(seconds))
    if value < 60 {
      return String(localized: "\(value) s")
    }
    if value < 3600 {
      return String(localized: "\(value / 60) min")
    }
    return value % 3600 < 60 ? String(localized: "\(value / 3600) h") : String(localized: "\(value / 3600) h \(value / 60 % 60) min")
  }
}
