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
                Text("Now: \(now.text)").foregroundStyle(SH.fg2).lineLimit(1)
              }
              Spacer(minLength: 0)
              DesignIcon("chevron-up", size: 14).foregroundStyle(TalkInk.faint).rotationEffect(.degrees(open ? 180 : 0))
            }
            .shFont(13.5, 18, relativeTo: .footnote).foregroundStyle(SH.fg)
            GeometryReader { geometry in
              Capsule().fill(TalkInk.track)
                .overlay(alignment: .leading) {
                  Capsule().fill(SH.fg).frame(width: geometry.size.width * max(0, Double(done) + (now == nil ? 0 : 0.5)) / Double(total))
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
                  Text(item.text).foregroundStyle(item.state == .pending ? SH.fg2 : SH.fg).lineLimit(1)
                }
                .shFont(14, 19, relativeTo: .subheadline).frame(minHeight: 26)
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
          Text(verb).foregroundStyle(SH.fg).fixedSize()
          Text(verbatim: target).font(.system(size: 12.5, design: .monospaced)).foregroundStyle(SH.fg2).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
          Clock(from: since) { date in
            Text(Talk.timer(date.timeIntervalSince(since))).monospacedDigit().foregroundStyle(stuck ? Hue.amber.color : SH.fg2)
          }
          .fixedSize()
        }
        .shFont(13.5, 18, relativeTo: .footnote).frame(minHeight: 22)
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

/// A send that failed: one small dismissible line above the dock, or whole under a chat's message, with Retry where it is safe.
struct SendBanner: View {
  let text: String
  var lines: Int? = 1
  let retry: (() -> Void)?
  let dismiss: () -> Void

  var body: some View {
    HStack(spacing: 8) {
      DesignIcon("circle-alert", size: 15).foregroundStyle(Hue.red.color)
      Text(text).lineLimit(lines).padding(.vertical, lines == nil ? 10 : 0).frame(maxWidth: .infinity, alignment: .leading)
      if let retry {
        Button(action: retry) { Text("Retry").fontWeight(.medium).padding(.horizontal, 6).frame(minWidth: 44, minHeight: 44).contentShape(Rectangle()) }
          .buttonStyle(.plain)
      }
      Button(action: dismiss) { DesignIcon("x", size: 16).foregroundStyle(SH.fg2).frame(width: 44, height: 44).contentShape(Rectangle()) }
        .buttonStyle(.plain).accessibilityLabel("Dismiss")
    }
    .shFont(14, 19, relativeTo: .subheadline).foregroundStyle(SH.fg)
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
        .shFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.fg)
        .padding(.leading, 8).padding(.trailing, 14).frame(minHeight: 44)
        .glass(in: Capsule())
      }
      .buttonStyle(.plain)
      .fixedSize()
      .accessibilityLabel("Back to \(back)")
      VStack(spacing: 1) {
        Text(title).shFont(16, 21, weight: .medium, relativeTo: .headline).foregroundStyle(SH.fg).lineLimit(1)
          .accessibilityAddTraits(.isHeader)
        status
      }
      .frame(maxWidth: .infinity)
      GlassButton(icon: "ellipsis", label: "More", action: more)
    }
    .padding(.horizontal, 12).padding(.top, -SH.headerLift).padding(.bottom, 6)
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
