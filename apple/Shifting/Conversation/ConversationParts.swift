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

/// A request: your words in a bubble at the right, or the Mac's label for one it made, with its icon.
struct RequestBubble: View {
  let text: String
  /// The icon of a request the Mac generated, such as a review or a conflict fix.
  var generated: String?

  var body: some View {
    TrailingFraction(fraction: 0.84) {
      HStack(alignment: .top, spacing: 8) {
        if let generated {
          DesignIcon(generated, size: 16).foregroundStyle(Slate.mutedForeground).padding(.top, 4)
        }
        Text(verbatim: text).slateText(SlateText(size: 16, line: 24, relativeTo: .body)).foregroundStyle(Slate.foreground).textSelection(.enabled)
      }
      .padding(.horizontal, 12).padding(.vertical, 8)
      .background(Slate.muted, in: UnevenRoundedRectangle(topLeadingRadius: 14, bottomLeadingRadius: 14, bottomTrailingRadius: 4, topTrailingRadius: 14))
    }
    .frame(maxWidth: .infinity, alignment: .trailing)
  }
}

/// A message that waits: its bubble faded, then where it waits, with Send now while the agent works and Undo.
struct QueuedBubble: View {
  @Environment(\.dynamicTypeSize) private var typeSize
  let text: String
  let status: String
  /// "loader" while it travels through iCloud.
  var icon = "clock"
  var sendNow: (() -> Void)?
  let undo: () -> Void

  var body: some View {
    // At the largest sizes the status and its buttons each take a line, as one line would split their words.
    let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .trailing, spacing: 0)) : AnyLayout(HStackLayout(spacing: 0))
    VStack(alignment: .trailing, spacing: 0) {
      RequestBubble(text: text).opacity(0.6)
      layout {
        HStack(spacing: 4) {
          DesignIcon(icon, size: 12)
          Text(status).multilineTextAlignment(.trailing)
        }
        if let sendNow {
          Button("Send now", action: sendNow).buttonStyle(SlateButtonStyle(kind: .ghost))
        }
        Button("Undo", action: undo).buttonStyle(SlateButtonStyle(kind: .ghost))
      }
      .slateCaption()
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

  /// What the row names: a tool's own line without its verb, else the target.
  var shownTarget: String {
    line?.rest ?? target
  }

  /// The file a file step names, which its path shortens to when the whole path doesn't fit.
  var file: String? {
    guard line == nil, [.edit, .create, .delete, .rename, .read].contains(kind) else { return nil }
    let name = (target as NSString).lastPathComponent
    return name.isEmpty ? nil : name
  }

  var live: Bool {
    state == .running || stuck
  }
}

/// One step: icon, verb, monospace target, the lines it changed, then its state. A running step keeps its own icon, fading, and a
/// light crosses its words; when it finishes only the icon's motion, the time and the fill change, in place.
struct StepRow: View {
  @Environment(\.dynamicTypeSize) private var typeSize
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let step: StepRowModel

  var body: some View {
    let running = step.state == .running && !step.stuck && !step.still
    Group {
      if typeSize.isAccessibilitySize {
        // The target takes a line of its own; the action, the lines it changed and the time keep the first.
        VStack(alignment: .leading, spacing: 0) {
          HStack(spacing: 8) {
            mark(running)
            Sweep(on: running) { verb($0) }
            counts
            Spacer(minLength: 0)
            StepTrailing(step: step)
          }
          Sweep(on: running) { target($0) }.padding(.leading, 26)
        }
      } else {
        HStack(spacing: 8) {
          mark(running)
          // One band crosses the action and the target together.
          Sweep(on: running) { sweeping in
            HStack(spacing: 8) {
              verb(sweeping)
              target(sweeping).layoutPriority(-1)
            }
          }
          .layoutPriority(-1)
          counts
          Spacer(minLength: 0)
          StepTrailing(step: step)
        }
      }
    }
    .padding(.horizontal, 8).padding(.vertical, 4).frame(minHeight: 44)
    .background(step.live ? Slate.muted.opacity(0.7) : .clear, in: RoundedRectangle(cornerRadius: Slate.controlRadius))
    .padding(.horizontal, -8)
    .animation(reduceMotion ? nil : .easeOut(duration: 0.15), value: step.state)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(label)
    .accessibilityAddTraits(.isStaticText)
  }

  private func mark(_ running: Bool) -> some View {
    Group {
      if running {
        Pulse(size: 16, icon: step.icon, color: iconColor)
      } else {
        DesignIcon(step.icon, size: 16)
      }
    }
    .foregroundStyle(iconColor).frame(width: 18)
  }

  private func verb(_ sweeping: Bool) -> some View {
    Text(step.verb).slateText(.ui).foregroundStyle(step.kind == .retry || sweeping ? Slate.mutedForeground : Slate.foreground).fixedSize()
  }

  private func target(_: Bool) -> some View {
    StepTarget(step: step).slateText(step.kind == .retry ? .caption.weight(.regular) : .diff).foregroundStyle(Slate.mutedForeground)
  }

  @ViewBuilder private var counts: some View {
    if let added = step.added {
      Counts(added: added, removed: step.removed ?? 0)
    }
  }

  private var iconColor: Color {
    switch step.state {
    case .failed, .rejected: Slate.destructive
    case .waiting: Slate.warningText
    default: step.stuck ? Slate.warningText : Slate.mutedForeground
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
      Clock(from: step.startedAt) { date in
        trailing(Self.text(step, now: date))
      }
    } else {
      trailing(Self.text(step, now: .now))
    }
  }

  /// In a slot of its own width, so the words before it stay put as it changes.
  @ViewBuilder private func trailing(_ text: String?) -> some View {
    if let text {
      Text(text).slateCaption().monospacedDigit().foregroundStyle(color).fixedSize().frame(minWidth: 40, alignment: .trailing)
    }
  }

  private var color: Color {
    switch step.state {
    case .failed, .rejected: Slate.destructive
    case .waiting: Slate.warningText
    case .running, .done: step.stuck ? Slate.warningText : Slate.mutedForeground
    }
  }

  static func text(_ step: StepRowModel, now: Date) -> String? {
    switch step.state {
    case .running: Talk.timer(now.timeIntervalSince(step.startedAt))
    case .failed: String(localized: "Failed")
    case .rejected: String(localized: "Rejected")
    case .waiting: String(localized: "Needs you")
    // A step that changed lines shows those instead.
    case .done: step.added == nil && step.kind != .retry ? step.duration.map(Talk.stepDuration) : nil
    }
  }
}

/// A step's target on one line: a path whole when it fits, else its file after "…/", else the file cut in the middle; anything
/// else cut at its end.
struct StepTarget: View {
  let step: StepRowModel

  var body: some View {
    if let file = step.file {
      ViewThatFits(in: .horizontal) {
        Text(verbatim: step.target)
        if file != step.target {
          Text(verbatim: "…/\(file)")
        }
        Text(verbatim: file).truncationMode(.middle)
      }
      .lineLimit(1)
    } else {
      Text(verbatim: step.shownTarget).lineLimit(1).truncationMode(.tail)
    }
  }
}

/// "24 earlier steps" above a turn's newest rows: a count, with nothing to open.
struct EarlierSteps: View {
  let count: Int

  var body: some View {
    HStack(spacing: 8) {
      DesignIcon("history", size: 14).frame(width: 18)
      Text(count == 1 ? String(localized: "1 earlier step") : String(localized: "\(count) earlier steps"))
    }
    .slateCaption().frame(minHeight: 32)
    .accessibilityElement(children: .combine)
  }
}

/// "Updated 12 s ago" under a running turn's rows: when the Mac last sent them, as their clocks tick between sends.
struct StepsUpdated: View {
  let at: Date

  var body: some View {
    Clock(from: at) { now in
      Text(Talk.updated(now.timeIntervalSince(at))).slateCaption().monospacedDigit()
    }
    .padding(.leading, 26).padding(.top, 4)
  }
}

/// A finished turn's steps as one line, such as "Completed · 5 steps · 2 files changed".
struct TurnSummary: View {
  let text: String
  let tone: TalkPiece.Tone

  var body: some View {
    HStack(spacing: 4) {
      DesignIcon(tone == .done ? "circle-check" : "circle-stop", size: 14)
      Text(text).multilineTextAlignment(.leading)
    }
    .slateCaption()
    .frame(minHeight: 32)
  }
}

/// The agent's or the Assistant's words on the page, with no box: Markdown, code blocks that scroll inside themselves.
struct ReplyText: View {
  let markdown: String

  var body: some View {
    MarkdownView(text: markdown, size: 16, style: .conversation).foregroundStyle(Slate.foreground).textSelection(.enabled)
  }
}

/// Under a finished reply: how long it took and its steps, then copy and more, all muted and borderless.
struct MetaLine: View {
  let text: String
  let plain: Bool
  let copy: () -> Void
  let more: [Overlays.Action]
  @Environment(Overlays.self) private var overlays

  var body: some View {
    HStack(spacing: 0) {
      if plain {
        Text(text).monospacedDigit().slateCaption().padding(.horizontal, 8).frame(minHeight: 44)
      } else {
        // A chat's opens nothing.
        Button {} label: {
          HStack(spacing: 2) {
            Text(text).monospacedDigit()
            DesignIcon("chevron-right", size: 12)
          }
          .slateCaption().padding(.horizontal, 8).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
      }
      SlateIconButton(icon: "copy", size: 16, color: Slate.mutedForeground, label: String(localized: "Copy reply"), action: copy)
      if !more.isEmpty {
        SlateIconButton(icon: "ellipsis", size: 16, color: Slate.mutedForeground, label: String(localized: "More")) { overlays.alert(text, actions: more) }
      }
    }
    .padding(.horizontal, -8).padding(.top, -4)
  }
}

/// What a turn delivered when it changed files: "Changed n files +a −d", a row per file, and View changes.
struct FilesCard: View {
  let files: [ReadTaskTurn.File]
  let count: Int
  var viewChanges: (() -> Void)?

  var body: some View {
    SlateCard {
      HStack(spacing: 8) {
        Text(count == 1 ? String(localized: "Changed 1 file") : String(localized: "Changed \(count) files"))
          .slateText(.ui).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
        Counts(added: files.reduce(0) { $0 + $1.added }, removed: files.reduce(0) { $0 + $1.removed })
      }
      .padding(.horizontal, 16).slateCardHeader()
      VStack(spacing: 0) {
        ForEach(files, id: \.path) { file in
          HStack(spacing: 8) {
            DesignIcon("file-code", size: 14).foregroundStyle(Slate.mutedForeground)
            Text(verbatim: (file.path as NSString).lastPathComponent).slateText(.diff).foregroundStyle(Slate.foreground)
              .lineLimit(1).truncationMode(.middle).frame(maxWidth: .infinity, alignment: .leading)
            Counts(added: file.added, removed: file.removed)
          }
          .frame(minHeight: 32)
          .accessibilityElement(children: .combine)
        }
      }
      .padding(.horizontal, 16).padding(.vertical, 4)
      if let viewChanges {
        SlateDivider()
        Button(action: viewChanges) {
          HStack(spacing: 4) {
            Text("View changes")
            DesignIcon("chevron-right", size: 16)
          }
        }
        .buttonStyle(SlateButtonStyle(kind: .ghost))
        .padding(.horizontal, 4)
      }
    }
  }
}

/// Lines added and removed, green and red, in monospace.
struct Counts: View {
  let added: Int
  let removed: Int

  var body: some View {
    HStack(spacing: 4) {
      Text(verbatim: "+\(added)").foregroundStyle(Slate.successText)
      Text(verbatim: "−\(removed)").foregroundStyle(Slate.destructive)
    }
    .slateText(.diff).fixedSize()
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(String(localized: "\(added) lines added, \(removed) removed"))
  }
}

/// The pull request a turn opened, as a pull request list's row in a card: Draft or Open, the ref, the title and its checks.
struct DeliveredPullRequest: View {
  let ref: String
  let title: String
  let draft: Bool
  /// Passed and total checks, when known.
  let checks: (passed: Int, total: Int)?
  let open: () -> Void

  var body: some View {
    Button(action: open) {
      SlateCard {
        ItemRow(owner: ref.split(separator: "#").first.map(String.init), reference: ref, title: title, chevron: true) {
          StateBadge(draft: draft, small: true)
        } facts: {
          if let checks {
            RowFact(icon: "circle-check", text: "\(checks.passed)/\(checks.total)", tint: Slate.successText)
          }
        }
      }
      .contentShape(RoundedRectangle(cornerRadius: Slate.cardRadius))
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
    HStack(spacing: 4) {
      DesignIcon(icon, size: 14)
      Text(text)
    }
    .slateCaption().frame(minHeight: 32)
    .accessibilityElement(children: .combine)
  }
}

/// "Earlier turns" at the top of a long conversation.
struct EarlierTurns: View {
  let loading: Bool
  let action: () -> Void

  var body: some View {
    Button(action: action) {
      HStack(spacing: 8) {
        if loading {
          Spinner(size: 16, color: Slate.mutedForeground)
        } else {
          DesignIcon("arrow-up", size: 16)
        }
        Text("Earlier turns")
      }
    }
    .buttonStyle(SlateButtonStyle(kind: .ghost))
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

  /// "0.4 s", "8 s", "41 s", "1 min 04 s": how long a step took, to a tenth under ten seconds.
  nonisolated static func stepDuration(_ seconds: TimeInterval) -> String {
    seconds < 9.95 ? String(localized: "\(max(0, seconds).formatted(.number.precision(.fractionLength(0 ... 1)))) s") : duration(seconds)
  }

  /// "Updated just now", "Updated 12 s ago", "Updated 3 min ago": how old the newest steps are.
  nonisolated static func updated(_ seconds: TimeInterval) -> String {
    let value = max(0, Int(seconds))
    if value < 5 {
      return String(localized: "Updated just now")
    }
    return value < 60 ? String(localized: "Updated \(value) s ago") : String(localized: "Updated \(value / 60) min ago")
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
