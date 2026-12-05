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

/// While a task runs: its plan's progress and the step it is on with its timer, in a bar floating above the composer. A tap opens
/// the plan in place. The step's line shows only while its own row is out of sight, so the dock never repeats a row you can see.
struct LiveDock: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  /// Done and total steps of the plan, and the one in progress; nil without a plan.
  let plan: [ReadTaskPlanStep]?
  /// The step it is on, when its line shows.
  let step: StepRowModel?
  let stuck: Bool
  @State private var open: Bool

  init(plan: [ReadTaskPlanStep]?, step: StepRowModel?, stuck: Bool, open: Bool = false) {
    self.plan = plan
    self.step = step
    self.stuck = stuck
    _open = State(initialValue: open)
  }

  var body: some View {
    let done = plan?.count { $0.state == .completed } ?? 0
    let total = plan?.count ?? 0
    let now = plan?.first { $0.state == .inProgress }
    let shape = RoundedRectangle(cornerRadius: Slate.cardRadius)
    Button {
      guard plan != nil else { return }
      withAnimation(reduceMotion ? nil : .snappy(duration: 0.2)) { open.toggle() }
    } label: {
      VStack(alignment: .leading, spacing: 6) {
        if let plan, total > 0 {
          VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
              Text(verbatim: "\(min(total, done + (now == nil ? 0 : 1)))/\(total)").slateText(.ui).monospacedDigit().foregroundStyle(Slate.foreground).fixedSize()
              if let now {
                Text("Now: \(now.text)").slateText(.muted).foregroundStyle(Slate.mutedForeground).lineLimit(1)
              }
              Spacer(minLength: 0)
              DesignIcon("chevron-up", size: 14).foregroundStyle(Slate.mutedForeground).rotationEffect(.degrees(open ? 180 : 0))
            }
            GeometryReader { geometry in
              Capsule().fill(Slate.muted)
                .overlay(alignment: .leading) {
                  Capsule().fill(Slate.primary).frame(width: geometry.size.width * max(0, Double(done) + (now == nil ? 0 : 0.5)) / Double(total))
                }
            }
            .frame(height: 4)
          }
          if open {
            VStack(alignment: .leading, spacing: 0) {
              ForEach(plan.indices, id: \.self) { index in
                let item = plan[index]
                HStack(spacing: 8) {
                  DesignIcon(item.state == .completed ? "circle-check" : item.state == .inProgress ? "circle-dot" : "circle", size: 16)
                    .foregroundStyle(item.state == .completed ? Slate.successText : item.state == .inProgress ? Slate.infoText : Slate.mutedForeground)
                  Text(item.text).foregroundStyle(item.state == .pending ? Slate.mutedForeground : Slate.foreground).lineLimit(1)
                }
                .slateText(.muted).frame(minHeight: 32)
                .accessibilityElement(children: .combine)
                .accessibilityValue(item.state.label)
              }
            }
          }
        }
        if let step {
          HStack(spacing: 8) {
            Group {
              if stuck {
                DesignIcon("hourglass", size: 16).foregroundStyle(Slate.warningText)
              } else {
                Pulse(size: 16, icon: step.icon, color: Slate.mutedForeground)
              }
            }
            Sweep(on: !stuck) { sweeping in
              HStack(spacing: 8) {
                Text(step.verb).slateText(.ui).foregroundStyle(sweeping ? Slate.mutedForeground : Slate.foreground).fixedSize()
                StepTarget(step: step).slateText(.diff).foregroundStyle(Slate.mutedForeground)
              }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Clock(from: step.startedAt) { date in
              Text(Talk.timer(date.timeIntervalSince(step.startedAt))).slateCaption().monospacedDigit().foregroundStyle(stuck ? Slate.warningText : Slate.mutedForeground)
            }
            .fixedSize()
          }
          .frame(minHeight: 20)
        }
      }
      .padding(.horizontal, 12).padding(.vertical, 8).frame(minHeight: 44)
      .background { shape.fill(Slate.popover).shadow(color: .black.opacity(0.1), radius: 3, y: 4) }
      .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
      .contentShape(shape)
    }
    .buttonStyle(.plain)
    .accessibilityLabel(dockLabel(done: done, total: total))
    // The open plan reads as the button's value, each step with its state.
    .accessibilityValue(open ? (plan ?? []).map { "\($0.text), \($0.state.label)" }.joined(separator: "; ") : "")
  }
}

extension LiveDock {
  private func dockLabel(done: Int, total: Int) -> String {
    let doing = step.map { "\($0.verb) \($0.target)" }
    guard plan != nil else { return doing ?? "" }
    let at = String(localized: "Step \(min(total, done + 1)) of \(total)")
    return doing.map { "\(at), \($0)" } ?? at
  }
}

/// A send that failed: one small dismissible line above the dock, or whole under a chat's message, with Retry where it is safe.
struct SendBanner: View {
  @Environment(\.dynamicTypeSize) private var typeSize
  let text: String
  var lines: Int? = 1
  let retry: (() -> Void)?
  let dismiss: () -> Void

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: Slate.cardRadius)
    // At the largest sizes Retry and ✕ move under the words, which would otherwise split letter by letter.
    let large = typeSize.isAccessibilitySize
    let layout = large ? AnyLayout(VStackLayout(alignment: .trailing, spacing: 0)) : AnyLayout(HStackLayout(spacing: 8))
    layout {
      HStack(spacing: 8) {
        DesignIcon("circle-alert", size: 16).foregroundStyle(Slate.destructive)
        Text(text).slateText(.muted).foregroundStyle(Slate.foreground).lineLimit(large ? nil : lines).padding(.vertical, lines == nil ? 10 : 0)
          .frame(maxWidth: .infinity, alignment: .leading)
      }
      HStack(spacing: 8) {
        if let retry {
          Button("Retry", action: retry).buttonStyle(SlateButtonStyle(kind: .outline))
        }
        SlateIconButton(icon: "x", size: 16, color: Slate.mutedForeground, label: String(localized: "Dismiss"), action: dismiss)
      }
    }
    .padding(.leading, 16).padding(.trailing, 4).padding(.vertical, 4).frame(minHeight: 52)
    .background { shape.fill(Slate.card).shadow(color: .black.opacity(0.1), radius: 1.5, y: 1) }
    .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
    .accessibilityElement(children: .contain)
    .accessibilityAddTraits(.isStaticText)
  }
}

/// A conversation's header: back, naming where you came from; the title with one small status line under it; and More. Like a
/// system bar, its text stops growing at the largest ordinary size.
struct ConversationHeader<Status: View>: View {
  let back: String
  let title: String
  @ViewBuilder var status: Status
  let more: () -> Void

  var body: some View {
    HStack(spacing: 0) {
      SlateBackButton(label: back).fixedSize()
      VStack(spacing: 0) {
        Text(title).slateText(.ui).foregroundStyle(Slate.foreground).lineLimit(1)
          .accessibilityAddTraits(.isHeader)
        status
      }
      .frame(maxWidth: .infinity)
      SlateIconButton(icon: "ellipsis", label: String(localized: "More"), action: more)
    }
    .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    .padding(.horizontal, 4).frame(minHeight: 44)
    .padding(.top, -Slate.headerLift).padding(.bottom, 8)
    .overlay(alignment: .bottom) { SlateDivider() }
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
