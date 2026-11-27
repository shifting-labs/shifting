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

/// A step's details in place under its row, read from its Mac when the row opens: the command and its output's tail, an edit's
/// first diff lines, the lines read, or the first matches, each cut as the design cuts it.
struct StepDetails: View {
  @Environment(CompanionSyncService.self) private var sync
  let step: StepRowModel
  /// Opens the changes, for an edit's View changes, at the file its details name.
  var viewChanges: ((_ path: String?) -> Void)?
  /// A run shows its last 12 lines until Show more, then all the Mac sent.
  @State private var more = false

  var body: some View {
    let detail: ReadTaskStep? = step.detail.flatMap {
      if case let .taskStep(value) = sync.reads.state($0.query, macID: $0.macID).data {
        return value
      }
      return nil
    }
    StepDetailBox(step: step, detail: detail, more: $more, viewChanges: viewChanges.map { open in { open(detail?.head) } })
      .modifier(ReadPolling(addresses: step.detail.map { [$0] } ?? [], interval: .seconds(step.live ? 20 : 3600)))
  }
}

/// The details' box, drawn from what the Mac sent; while it is on its way, the step's own target and a spinner.
struct StepDetailBox: View {
  let step: StepRowModel
  let detail: ReadTaskStep?
  @Binding var more: Bool
  var viewChanges: (() -> Void)?

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      if let head {
        HStack(alignment: .top, spacing: 8) {
          Text(verbatim: head).frame(maxWidth: .infinity, alignment: .leading).textSelection(.enabled)
          if let added = detail?.added ?? step.added {
            Counts(added: added, removed: detail?.removed ?? step.removed ?? 0, size: 12.5)
          }
        }
        .bqFont(12.5, 18, mono: true, relativeTo: .caption).foregroundStyle(BQ.fg)
        .padding(.horizontal, 12).padding(.top, 9).padding(.bottom, 6)
      }
      if let detail, !detail.rows.isEmpty {
        VStack(alignment: .leading, spacing: 0) {
          ForEach(detail.rows) { row in
            SubagentRow(row: StepRowModel(id: "\(row.id)", kind: row.kind, tool: row.tool, target: row.target, state: row.state, still: step.still,
                                          startedAt: Date(milliseconds: row.at), duration: nil, added: row.added, removed: row.removed, detail: nil))
          }
        }
        .padding(.horizontal, 12).padding(.top, 6)
      }
      if let detail {
        let shown = shownLines(detail)
        let hidden = detail.earlier + detail.lines.count - shown.count
        if hidden > 0 {
          Text("··· \(hidden.formatted()) earlier lines").bqFont(12.5, 17, relativeTo: .caption).foregroundStyle(BQ.fg2)
            .padding(.horizontal, 12).padding(.bottom, 4)
        }
        if !shown.isEmpty {
          DetailLines(lines: shown, numbered: detail.numbered, wraps: wraps)
        }
        if let foot = foot(detail) {
          HStack(spacing: 8) {
            Text(foot).frame(maxWidth: .infinity, alignment: .leading)
            if let action = action(detail) {
              Button(action: action.run) {
                HStack(spacing: 2) {
                  Text(action.title)
                  DesignIcon("chevron-right", size: 13)
                }
                .bqFont(13, 17, weight: .medium, relativeTo: .footnote).foregroundStyle(Hue.accent.color)
                .padding(.horizontal, 8).frame(minHeight: 44).contentShape(Rectangle())
              }
              .buttonStyle(.plain).padding(.vertical, -4)
            }
          }
          .bqFont(12.5, 17, relativeTo: .caption).foregroundStyle(BQ.fg2)
          .padding(.leading, 12).padding(.trailing, 4).frame(minHeight: 36)
        }
      } else if step.detail != nil {
        Spinner(size: 15, color: BQ.fg2).padding(.horizontal, 12).frame(minHeight: 36)
      }
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(BQ.raised, in: RoundedRectangle(cornerRadius: 12))
    .clipShape(RoundedRectangle(cornerRadius: 12))
  }

  private var head: String? {
    let text = detail?.head ?? step.target
    // A subagent's details are its own steps.
    guard !text.isEmpty, step.kind != .subagent else { return nil }
    return [.run, .retry].contains(step.kind) || step.state == .rejected ? "$ \(text)" : text
  }

  /// Fetched pages and prose read as text wrap; code, output and diffs keep their lines and scroll sideways.
  private var wraps: Bool {
    step.kind == .fetch || [".md", ".markdown", ".txt"].contains { step.target.lowercased().hasSuffix($0) }
  }

  private func shownLines(_ detail: ReadTaskStep) -> [ReadTaskStep.Line] {
    guard detail.kind == .run, !more, detail.lines.count > 12 else { return detail.lines }
    return Array(detail.lines.suffix(12))
  }

  private func foot(_ detail: ReadTaskStep) -> String? {
    switch detail.state {
    case .rejected:
      return detail.deniedAt.map { String(localized: "You denied it · \(Feed.clock(Date(milliseconds: $0)))") } ?? String(localized: "You denied it")
    case .waiting:
      return String(localized: "Waiting for your approval")
    case .running:
      return [.run, .subagent].contains(detail.kind) ? String(localized: "Running · \(Talk.timer(Date.now.timeIntervalSince(step.startedAt)))") : nil
    default: break
    }
    switch detail.kind {
    case .subagent:
      let took = (detail.durationMs ?? step.duration.map { Int64($0 * 1000) }).map { Talk.duration(Double($0) / 1000) }
      let state = detail.state == .failed ? String(localized: "Failed") : String(localized: "Done")
      return ([state, detail.rowCount > 0 ? String(localized: "\(detail.rowCount) steps") : nil, took] as [String?]).compactMap(\.self).joined(separator: " · ")
    case .retry:
      guard let attempt = detail.attempt else { return nil }
      let count = detail.attempts.map { String(localized: "Attempt \(attempt) of \($0)") } ?? String(localized: "Attempt \(attempt)")
      let wait = detail.nextAt.map { Date(milliseconds: $0).timeIntervalSinceNow }.flatMap { $0 >= 1 ? $0 : nil }
      return wait.map { String(localized: "\(count) · next in \(Talk.duration($0.rounded()))") } ?? count
    case .run:
      let parts = [detail.exitCode.map { String(localized: "Exit \($0)") }, (detail.durationMs ?? step.duration.map { Int64($0 * 1000) }).map { Talk.duration(Double($0) / 1000) }]
      let text = parts.compactMap(\.self).joined(separator: " · ")
      return text.isEmpty ? nil : text
    case .edit, .create, .delete, .rename:
      return detail.later > 0 ? String(localized: "\(detail.later) more lines") : (viewChanges == nil ? nil : "")
    case .read:
      guard let first = detail.lines.first?.number, let last = detail.lines.last?.number else { return nil }
      return String(localized: "Lines \(first)–\(last)")
    case .search, .list:
      let total = detail.lines.count + detail.later
      return detail.later > 0 ? String(localized: "\(total) matches · first \(detail.lines.count)") : nil
    case .fetch:
      return detail.lines.isEmpty ? nil : String(localized: "Lines 1–\(detail.lines.count) of \(detail.lines.count + detail.later)")
    default:
      return nil
    }
  }

  private func action(_ detail: ReadTaskStep) -> (title: String, run: () -> Void)? {
    switch detail.kind {
    case .run where detail.lines.count > 12 && !more:
      (String(localized: "Show more"), { more = true })
    case .edit, .create, .delete, .rename:
      viewChanges.map { (String(localized: "View changes"), $0) }
    default:
      nil
    }
  }
}

/// One of a subagent's own steps: a 32-point row with a 14-point icon, its verb and its monospace target.
private struct SubagentRow: View {
  let row: StepRowModel

  var body: some View {
    HStack(spacing: 8) {
      Group {
        if row.live && !row.still {
          Pulse(size: 14, color: Hue.amber.color)
        } else {
          DesignIcon(row.icon, size: 14)
        }
      }
      .foregroundStyle(row.live && !row.still ? Hue.amber.color : BQ.fg2).frame(width: 16)
      Text(row.verb).bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg)
      // The design names a subagent's files by their paths.
      Text(verbatim: row.target).bqFont(12.5, 17, mono: true, relativeTo: .caption).foregroundStyle(BQ.fg2).lineLimit(1).truncationMode(.middle)
      Spacer(minLength: 0)
    }
    .frame(minHeight: 32)
    .accessibilityElement(children: .combine)
  }
}

/// A detail's lines: numbered in a 34-point gutter when they come from a file, added and removed lines tinted, errors red.
private struct DetailLines: View {
  let lines: [ReadTaskStep.Line]
  let numbered: Bool
  let wraps: Bool
  @State private var width: CGFloat = 0

  var body: some View {
    if wraps {
      column.padding(.top, 2).padding(.bottom, 6)
    } else {
      ScrollView(.horizontal, showsIndicators: false) {
        column.frame(minWidth: width, alignment: .leading)
      }
      .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
      .padding(.top, 2).padding(.bottom, 6)
    }
  }

  private var column: some View {
    VStack(alignment: .leading, spacing: 0) {
      ForEach(lines.indices, id: \.self) { index in
        let line = lines[index]
        HStack(alignment: .top, spacing: 0) {
          if numbered {
            Text(line.number.map(String.init) ?? "").foregroundStyle(TalkInk.faint).frame(width: 26, alignment: .trailing).padding(.trailing, 8)
              .accessibilityHidden(true)
          }
          Text(verbatim: sign(line) + line.text).foregroundStyle(color(line))
            .fixedSize(horizontal: !wraps, vertical: true)
            .padding(.leading, numbered ? 0 : 12).padding(.trailing, 12)
        }
        .bqFont(12.5, 18, mono: true, relativeTo: .caption)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(tint(line))
      }
    }
    .textSelection(.enabled)
  }

  private func sign(_ line: ReadTaskStep.Line) -> String {
    switch line.kind {
    case .add: "+ "
    case .del: "− "
    case .ctx where numbered: "  "
    default: ""
    }
  }

  private func color(_ line: ReadTaskStep.Line) -> Color {
    switch line.kind {
    case .hunk: BQ.fg2
    case .err: Hue.red.color
    default: BQ.fg
    }
  }

  private func tint(_ line: ReadTaskStep.Line) -> Color {
    switch line.kind {
    case .add: Hue.green.tint(0.14)
    case .del: Hue.red.tint(0.14)
    default: .clear
    }
  }
}

/// While a task runs: its plan's progress and the step it is on with its timer, in a slim tinted dock above the composer. A tap
/// opens the plan in place.
struct LiveDock: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  /// Done and total steps of the plan, and the one in progress; nil without a plan.
  let plan: [ReadTaskPlanStep]?
  let verb: String
  let target: String
  let since: Date
  let stuck: Bool
  @State private var open: Bool

  init(plan: [ReadTaskPlanStep]?, verb: String, target: String, since: Date, stuck: Bool, open: Bool = false) {
    self.plan = plan
    self.verb = verb
    self.target = target
    self.since = since
    self.stuck = stuck
    _open = State(initialValue: open)
  }

  var body: some View {
    let done = plan?.count { $0.state == .completed } ?? 0
    let total = plan?.count ?? 0
    let now = plan?.first { $0.state == .inProgress }
    Button {
      guard plan != nil else { return }
      withAnimation(reduceMotion ? nil : .snappy(duration: 0.2)) { open.toggle() }
    } label: {
      VStack(alignment: .leading, spacing: 6) {
        if let plan, total > 0 {
          VStack(alignment: .leading, spacing: 5) {
            HStack(spacing: 6) {
              Text(verbatim: "\(min(total, done + (now == nil ? 0 : 1)))/\(total)").fontWeight(.medium).monospacedDigit().fixedSize()
              if let now {
                Text("Now: \(now.text)").foregroundStyle(BQ.fg2).lineLimit(1)
              }
              Spacer(minLength: 0)
              DesignIcon("chevron-up", size: 14).foregroundStyle(TalkInk.faint).rotationEffect(.degrees(open ? 180 : 0))
            }
            .bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(BQ.fg)
            GeometryReader { geometry in
              Capsule().fill(TalkInk.track)
                .overlay(alignment: .leading) {
                  Capsule().fill(BQ.fg).frame(width: geometry.size.width * max(0, Double(done) + (now == nil ? 0 : 0.5)) / Double(total))
                }
            }
            .frame(height: 3)
          }
          if open {
            VStack(alignment: .leading, spacing: 0) {
              ForEach(plan.indices, id: \.self) { index in
                let item = plan[index]
                HStack(spacing: 8) {
                  DesignIcon(item.state == .completed ? "circle-check" : item.state == .inProgress ? "circle-dot" : "circle", size: 14)
                    .foregroundStyle(item.state == .completed ? Hue.green.color : item.state == .inProgress ? Hue.amber.color : TalkInk.faint)
                  Text(item.text).foregroundStyle(item.state == .pending ? BQ.fg2 : BQ.fg).lineLimit(1)
                }
                .bqFont(14, 19, relativeTo: .subheadline).frame(minHeight: 26)
                .accessibilityElement(children: .combine)
                .accessibilityValue(item.state.label)
              }
            }
            .padding(.vertical, 2)
          }
        }
        HStack(spacing: 8) {
          Group {
            if stuck {
              DesignIcon("hourglass", size: 15)
            } else {
              Pulse(size: 16, color: Hue.amber.color)
            }
          }
          .foregroundStyle(Hue.amber.color)
          Text(verb).foregroundStyle(BQ.fg).fixedSize()
          Text(verbatim: target).font(.system(size: 12.5, design: .monospaced)).foregroundStyle(BQ.fg2).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
          TimelineView(.periodic(from: since, by: 1)) { context in
            Text(Talk.timer(context.date.timeIntervalSince(since))).monospacedDigit().foregroundStyle(stuck ? Hue.amber.color : BQ.fg2)
          }
          .fixedSize()
        }
        .bqFont(13.5, 18, relativeTo: .footnote).frame(minHeight: 22)
      }
      .padding(.horizontal, 12).padding(.vertical, 8).frame(minHeight: 44)
      .background(HomeInk.working, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(HomeInk.workingLine, lineWidth: 1) }
      .contentShape(RoundedRectangle(cornerRadius: 16))
    }
    .buttonStyle(.plain)
    .accessibilityLabel(plan.map { _ in String(localized: "Step \(min(total, done + 1)) of \(total), \(verb) \(target)") } ?? "\(verb) \(target)")
    // The open plan reads as the button's value, each step with its state.
    .accessibilityValue(open ? (plan ?? []).map { "\($0.text), \($0.state.label)" }.joined(separator: "; ") : "")
    .padding(.horizontal, 2)
  }
}

/// A send that failed: one small dismissible line above the dock, with Retry.
struct SendBanner: View {
  let text: String
  let retry: () -> Void
  let dismiss: () -> Void

  var body: some View {
    HStack(spacing: 8) {
      DesignIcon("circle-alert", size: 15).foregroundStyle(Hue.red.color)
      Text(text).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
      Button("Retry", action: retry).fontWeight(.medium).padding(.horizontal, 6).frame(minHeight: 44).buttonStyle(.plain)
      Button(action: dismiss) { DesignIcon("x", size: 16).foregroundStyle(BQ.fg2).frame(width: 44, height: 44).contentShape(Rectangle()) }
        .buttonStyle(.plain).accessibilityLabel("Dismiss")
    }
    .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg)
    .padding(.leading, 12).frame(minHeight: 44)
    .background(Hue.red.tint(0.14), in: RoundedRectangle(cornerRadius: 14))
    .padding(.horizontal, 2)
    .accessibilityElement(children: .contain)
    .accessibilityAddTraits(.isStaticText)
  }
}

/// A conversation's header: the back pill naming where you came from, the title with one small status line under it, and ···.
struct ConversationHeader<Status: View>: View {
  let back: String
  let title: String
  @ViewBuilder var status: Status
  let more: () -> Void
  @Environment(\.dismiss) private var dismiss

  var body: some View {
    HStack(spacing: 8) {
      Button { dismiss() } label: {
        HStack(spacing: 2) {
          DesignIcon("chevron-left", size: 20)
          Text(back).lineLimit(1)
        }
        .bqFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.fg)
        .padding(.leading, 8).padding(.trailing, 14).frame(minHeight: 44)
        .glass(in: Capsule())
      }
      .buttonStyle(.plain)
      .fixedSize()
      .accessibilityLabel("Back to \(back)")
      VStack(spacing: 1) {
        Text(title).bqFont(16, 21, weight: .medium, relativeTo: .headline).foregroundStyle(BQ.fg).lineLimit(1)
          .accessibilityAddTraits(.isHeader)
        status
      }
      .frame(maxWidth: .infinity)
      GlassButton(icon: "ellipsis", label: "More", action: more)
    }
    .padding(.horizontal, 12).padding(.top, -BQ.headerLift).padding(.bottom, 6)
  }
}

/// The status line's parts, 8 points apart, wrapping onto a second centred line when they don't fit.
struct CentredWrap: Layout {
  var spacing: CGFloat = 8

  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
    let rows = rows(width: proposal.width ?? .infinity, subviews: subviews)
    let height = rows.reduce(0) { $0 + $1.height }
    let width = rows.map(\.width).max() ?? 0
    return CGSize(width: proposal.width ?? width, height: height)
  }

  func placeSubviews(in bounds: CGRect, proposal _: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
    var y = bounds.minY
    for row in rows(width: bounds.width, subviews: subviews) {
      var x = bounds.midX - row.width / 2
      for index in row.indices {
        let size = subviews[index].sizeThatFits(ProposedViewSize(width: bounds.width, height: nil))
        let width = min(size.width, bounds.width)
        subviews[index].place(at: CGPoint(x: x, y: y + (row.height - size.height) / 2), proposal: ProposedViewSize(width: width, height: size.height))
        x += width + spacing
      }
      y += row.height
    }
  }

  private struct Row {
    var indices: [Int] = []
    var width: CGFloat = 0
    var height: CGFloat = 0
  }

  private func rows(width: CGFloat, subviews: Subviews) -> [Row] {
    var rows: [Row] = []
    var row = Row()
    for index in subviews.indices {
      let size = subviews[index].sizeThatFits(ProposedViewSize(width: width, height: nil))
      let item = min(size.width, width)
      if !row.indices.isEmpty, row.width + spacing + item > width {
        rows.append(row)
        row = Row()
      }
      row.width += (row.indices.isEmpty ? 0 : spacing) + item
      row.height = max(row.height, size.height)
      row.indices.append(index)
    }
    if !row.indices.isEmpty {
      rows.append(row)
    }
    return rows
  }
}
