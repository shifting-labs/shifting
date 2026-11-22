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
import ByteQuaySync
import SwiftUI

extension HomeCard.Kind {
  var label: String {
    switch self {
    case .approval: String(localized: "Approval")
    case .question: String(localized: "Question")
    case .needs: String(localized: "Needs you")
    case .failed: String(localized: "Failed")
    case .stuck: String(localized: "Looks stuck")
    case .review: String(localized: "Review requested")
    case .reply: String(localized: "Reply")
    case .mention: String(localized: "Mention")
    case .delivered: String(localized: "Delivered")
    }
  }

  var icon: String {
    switch self {
    case .approval: "shield-check"
    case .question: "message-circle-question"
    case .needs: "hand"
    case .failed: "circle-x"
    case .stuck: "hourglass"
    case .review: "eye"
    case .reply: "reply"
    case .mention: "at-sign"
    case .delivered: "package-check"
    }
  }

  var hue: Hue {
    switch self {
    case .approval: .accent
    case .question, .reply: .blue
    case .needs, .stuck: .amber
    case .failed: .red
    case .review, .delivered: .green
    case .mention: .grey
    }
  }
}

extension HomeSubject {
  /// The subject's icon in its state colour, like GitHub's.
  var look: (icon: String, hue: Hue) {
    switch (kind, state) {
    case (.pullRequest, .draft): ("git-pull-request-draft", .grey)
    case (.pullRequest, .merged): ("git-merge", .purple)
    case (.pullRequest, .closed): ("git-pull-request-closed", .red)
    case (.pullRequest, _): ("git-pull-request", .green)
    case (.issue, .closed), (.issue, .done): ("circle-check", .purple)
    case (.issue, _): ("circle-dot", .green)
    case (.task, .running): ("square-terminal", .amber)
    case (.task, .failed): ("square-terminal", .red)
    case (.task, .done), (.task, .merged), (.task, .closed): ("square-terminal", .green)
    case (.task, _): ("square-terminal", .accent)
    }
  }
}

/// The decision card: a kind badge with what it is about and how long it can wait, the verdict, the facts that could change the
/// answer, two or three options with their reasons, and Context, View conversation and Dismiss. After a tap it shows its receipt,
/// which folds away after 6 s. Home, conversations and the task page all draw these cards with this one view.
struct AssistantCard: View {
  @Environment(\.dynamicTypeSize) private var typeSize
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(HomeMemory.self) private var memory
  let item: HomeModel.Card
  var showsMac = false
  let actions: HomeActions
  @State private var contextOpen: Bool
  @State private var commandOpen = false
  @State private var confirming: String?
  @State private var draft: String
  @State private var ownWords = false
  @State private var ownText = ""
  @State private var lit = false
  @State private var cancelling = false

  init(item: HomeModel.Card, showsMac: Bool = false, actions: HomeActions, contextOpen: Bool = false, confirming: String? = nil) {
    self.item = item
    self.showsMac = showsMac
    self.actions = actions
    _contextOpen = State(initialValue: contextOpen)
    _confirming = State(initialValue: confirming)
    _draft = State(initialValue: item.card.draft ?? "")
  }

  private var card: HomeCard {
    item.card
  }

  var body: some View {
    let highlighted = lit && item.phase == .idle
    VStack(alignment: .leading, spacing: 12) {
      switch item.phase {
      case .idle, .sending: full
      case let .sent(option, at): receipt(.sent(option: option, at: at))
      case let .queued(option): receipt(.queued(option: option))
      case let .failed(option, message): receipt(.failed(option: option, message: message))
      }
    }
    // The design's 14-point padding inside its 1-point border.
    .padding(15)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(highlighted ? HomeInk.highlight : card.kind == .stuck ? HomeInk.stuckCard : BQ.surface, in: RoundedRectangle(cornerRadius: 20))
    .overlay { RoundedRectangle(cornerRadius: 20).strokeBorder(highlighted ? HomeInk.highlightLine : BQ.line, lineWidth: 1) }
    .background {
      if highlighted {
        RoundedRectangle(cornerRadius: 20).stroke(Color(red: 124 / 255, green: 58 / 255, blue: 237 / 255).opacity(0.22), lineWidth: 8)
          .shadow(color: Color(red: 124 / 255, green: 58 / 255, blue: 237 / 255).opacity(0.14), radius: 12, y: 8)
      } else {
        RoundedRectangle(cornerRadius: 20).fill(BQ.surface).shadow(color: .black.opacity(0.05), radius: 1.5, y: 1)
      }
    }
    .accessibilityElement(children: .contain)
    .onChange(of: item.phase, initial: true) { _, phase in
      if case .sent = phase {
        memory.keep(item)
      }
    }
    .task(id: foldKey) {
      // The receipt folds away after 6 s.
      guard case .sent = item.phase, !memory.frozen else { return }
      do { try await Task.sleep(for: .seconds(6)) } catch { return }
      withAnimation(reduceMotion ? nil : .easeOut(duration: 0.25)) { memory.fold(item.answer?.id, card: item.id) }
    }
    .task(id: memory.highlighted == item.id) {
      guard memory.highlighted == item.id else { return }
      lit = true
      do { try await Task.sleep(for: .seconds(2)) } catch { return }
      guard !memory.frozen else { return }
      withAnimation(reduceMotion ? nil : .easeOut(duration: 0.4)) { lit = false }
      memory.highlighted = nil
    }
  }

  private var foldKey: String {
    if case let .sent(_, at) = item.phase {
      return "\(item.answer?.id.uuidString ?? "")/\(at.timeIntervalSince1970)"
    }
    return ""
  }

  // MARK: The full card

  @ViewBuilder private var full: some View {
    LineOne(spacing: 8, lineSpacing: 6) {
      KindBadge(label: card.kind.label, icon: card.kind.icon, hue: card.kind.hue)
      SubjectRef(subject: card.subject)
      if showsMac {
        HStack(spacing: 4) {
          DesignIcon("laptop", size: 13)
          Text(item.mac.name).lineLimit(1)
        }
        .bqFont(13, 17, relativeTo: .footnote).foregroundStyle(BQ.fg2)
      }
      WaitChip(deadline: card.deadline.map { Date(milliseconds: $0) }, since: Date(milliseconds: card.since))
    }
    Text(card.verdict)
      .bqFont(17, 23, relativeTo: .body).foregroundStyle(BQ.fg)
      .lineLimit(typeSize.isAccessibilitySize ? 4 : 2)
      .frame(maxWidth: .infinity, alignment: .leading)
    if card.command != nil || !card.facts.isEmpty {
      // The command takes a whole line, as the design's full-width flex item does; the chips wrap after it.
      VStack(alignment: .leading, spacing: 6) {
        if let command = card.command {
          CommandBox(command: command, open: $commandOpen)
        }
        if !card.facts.isEmpty {
          FlowRow(spacing: 6, lineSpacing: 6) {
            ForEach(card.facts, id: \.self) { FactChip(fact: $0) }
          }
        }
      }
    }
    if card.draft != nil {
      DraftField(text: $draft)
    }
    VStack(spacing: 8) {
      ForEach(Array(card.options.enumerated()), id: \.element.id) { index, option in
        if confirming == option.id, let confirm = option.confirm {
          ConfirmBox(confirm: confirm, cancel: { confirming = nil }) {
            confirming = nil
            send(option)
          }
        } else {
          OptionButton(option: option, primary: index == 0, phase: item.phase) { tap(option) }
        }
      }
    }
    footer
    if contextOpen, !isSending {
      ContextBox(lines: card.context, ownWords: card.kind == .question ? ownWordsField : nil)
    }
  }

  private var isSending: Bool {
    if case .sending = item.phase {
      return true
    }
    return false
  }

  /// One line when it fits; at large text sizes the buttons wrap, as the design's wrapping row does.
  private var footer: some View {
    ViewThatFits(in: .horizontal) {
      HStack(spacing: 2) { footerButtons(spaced: true) }
      FlowRow(spacing: 2, lineSpacing: 0) { footerButtons(spaced: false) }
    }
    .padding(.horizontal, -8).padding(.top, -6).padding(.bottom, -8)
  }

  @ViewBuilder private func footerButtons(spaced: Bool) -> some View {
    if !card.context.isEmpty || card.kind == .question {
      Button { withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16)) { contextOpen.toggle() } } label: {
        HStack(spacing: 4) {
          Text("Context")
          DesignIcon("chevron-down", size: 15).rotationEffect(.degrees(contextOpen ? 180 : 0))
        }
        .footerButton()
      }
      .buttonStyle(.plain)
      .accessibilityValue(contextOpen ? String(localized: "Expanded") : String(localized: "Collapsed"))
    }
    if let task = card.taskID {
      Button { actions.openTask(task, mac: item.mac) } label: { Text("View conversation").footerButton() }.buttonStyle(.plain)
    }
    if spaced {
      Spacer(minLength: 0)
    }
    if case let .sending(sending) = item.phase {
      // While an answer waits for its Mac, the dismiss's place takes it back.
      let label = card.options.first { $0.id == sending }?.label ?? card.dismiss.label
      Button { cancel() } label: { Text("Cancel").footerButton() }
        .buttonStyle(.plain)
        .opacity(cancelling ? 0.4 : 1)
        .allowsHitTesting(!cancelling)
        .accessibilityLabel(String(localized: "Cancel \(label)"))
    } else {
      Button { actions.send(card: card.id, option: card.dismiss.id, mac: item.mac) } label: {
        Text(card.dismiss.label).footerButton()
      }
      .buttonStyle(.plain)
    }
  }

  private func cancel() {
    cancelling = true
    Task {
      await actions.cancel(item)
      cancelling = false
    }
  }

  private var ownWordsField: AnyView {
    AnyView(OwnWordsField(open: $ownWords, text: $ownText, target: "answer:\(item.id)") { text in
      actions.send(card: card.id, option: "answer", text: text, mac: item.mac)
    })
  }

  private func tap(_ option: HomeOption) {
    if option.opens {
      actions.open(card.subject, mac: item.mac)
    } else if option.confirm != nil {
      withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16)) { confirming = option.id }
    } else {
      send(option)
    }
  }

  private func send(_ option: HomeOption) {
    contextOpen = false
    let edited = card.draft != nil && draft != card.draft ? draft : nil
    actions.send(card: card.id, option: option.id, text: edited, mac: item.mac)
  }

  // MARK: Receipts

  private func receipt(_ phase: CardPhase) -> some View {
    let option = card.options.first { $0.id == phase.option } ?? (phase.option == card.dismiss.id ? card.dismiss : nil)
    let done = option?.done ?? String(localized: "Answered")
    let short = "\(card.kind.label) · \(card.subject.ref)"
    let mac = item.mac.name
    return switch phase {
    case let .sent(_, at):
      ReceiptRow(icon: "check", hue: .green, text: "\(done) · \(Feed.clock(at))", sub: short,
                 action: option?.undoable == true ? String(localized: "Undo") : nil)
      {
        actions.send(card: card.id, option: phase.option ?? "dismiss", undo: true, mac: item.mac)
      }
    case .queued:
      ReceiptRow(icon: actions.macState(item.mac) == .asleep ? "moon" : "wifi-off", hue: .amber,
                 text: actions.macState(item.mac) == .asleep ? String(localized: "\(mac) is asleep — will send when it wakes")
                   : String(localized: "\(mac) is offline — will send when it’s back"),
                 sub: "\(done) · \(short)", action: String(localized: "Cancel")) { cancel() }
    default:
      ReceiptRow(icon: "circle-alert", hue: .red, text: failedText(phase), sub: "\(done) · \(short)", action: String(localized: "Retry")) {
        actions.send(card: card.id, option: phase.option ?? "dismiss", text: item.answer.flatMap(\.homeText), mac: item.mac)
      }
    }
  }

  private func failedText(_ phase: CardPhase) -> String {
    if case let .failed(_, message?) = phase {
      return String(localized: "Not done — \(message)")
    }
    return String(localized: "Not sent — \(item.mac.name) didn’t respond")
  }
}

extension OutboxEntry {
  /// The words a Home answer carried, so Retry sends them again.
  var homeText: String? {
    if case let .homeAction(_, _, text, _) = request.operation {
      return text
    }
    return nil
  }
}

private extension View {
  func footerButton() -> some View {
    bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      .padding(.horizontal, 8).frame(minHeight: 44).contentShape(Rectangle())
  }
}

/// The first line, laid out as the design's wrapping flex row: the subject starts at 80 points, the badge, Mac and timer at their
/// own width; whatever doesn't fit on a line moves to the next, then the subject grows to fill its line and ends in an ellipsis.
/// The badge and timer never shrink.
struct LineOne: Layout {
  var spacing: CGFloat
  var lineSpacing: CGFloat
  static let subjectBasis: CGFloat = 80

  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
    let width = proposal.width ?? 10000
    let frames = arrange(width: width, subviews: subviews)
    return CGSize(width: width, height: frames.map(\.maxY).max() ?? 0)
  }

  func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
    for (index, frame) in arrange(width: proposal.width ?? bounds.width, subviews: subviews).enumerated() {
      subviews[index].place(at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY), proposal: ProposedViewSize(frame.size))
    }
  }

  /// The second subview is the subject.
  private func arrange(width: CGFloat, subviews: Subviews) -> [CGRect] {
    let basis = subviews.indices.map { index in
      index == 1 ? Self.subjectBasis : min(subviews[index].sizeThatFits(.unspecified).width, width)
    }
    var lines: [[Int]] = []
    var used: CGFloat = 0
    for index in subviews.indices {
      if let last = lines.last, !last.isEmpty, used + spacing + basis[index] <= width {
        lines[lines.count - 1].append(index)
        used += spacing + basis[index]
      } else {
        lines.append([index])
        used = basis[index]
      }
    }
    var frames = Array(repeating: CGRect.zero, count: subviews.count)
    var y: CGFloat = 0
    for line in lines {
      let taken = line.reduce(0) { $0 + basis[$1] } + spacing * CGFloat(line.count - 1)
      let widths = line.map { $0 == 1 ? basis[$0] + max(0, width - taken) : basis[$0] }
      let heights = zip(line, widths).map { subviews[$0].sizeThatFits(ProposedViewSize(width: $1, height: nil)).height }
      let height = heights.max() ?? 0
      var x: CGFloat = 0
      for (position, index) in line.enumerated() {
        frames[index] = CGRect(x: x, y: y + (height - heights[position]) / 2, width: widths[position], height: heights[position])
        x += widths[position] + spacing
      }
      y += height + lineSpacing
    }
    return frames
  }
}

/// The kind as a tinted pill: icon and label, 24 points high.
struct KindBadge: View {
  let label: String
  let icon: String
  var hue: Hue?

  var body: some View {
    HStack(spacing: 5) {
      DesignIcon(icon, size: 14)
      Text(label).lineLimit(1)
    }
    .bqFont(13, 17, weight: .medium, relativeTo: .footnote)
    .foregroundStyle(hue?.color ?? BQ.fg)
    .padding(.horizontal, 9).frame(minHeight: 24)
    .background(hue?.tint(0.17) ?? BQ.pill, in: Capsule())
    .fixedSize()
  }
}

/// What a card is about: its PR, issue or task icon in its state colour, and its short ref on one line; VoiceOver reads it whole.
struct SubjectRef: View {
  let subject: HomeSubject

  var body: some View {
    let look = subject.look
    HStack(spacing: 5) {
      DesignIcon(look.icon, size: 15).foregroundStyle(look.hue.color)
      Text(subject.ref).lineLimit(1).truncationMode(.tail)
    }
    .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
    .frame(maxWidth: .infinity, alignment: .leading)
    .accessibilityElement(children: .ignore).accessibilityLabel(subject.ref)
  }
}

/// "0:45 left" while an answer has a deadline, amber, then red under a minute; otherwise how long it has waited, plain.
struct WaitChip: View {
  @Environment(HomeMemory.self) private var memory
  let deadline: Date?
  let since: Date

  var body: some View {
    if let deadline {
      TimelineView(.periodic(from: .now, by: 1)) { context in
        let left = deadline.timeIntervalSince(memory.frozenAt ?? context.date)
        let hue: Hue = left < 60 ? .red : .amber
        HStack(spacing: 4) {
          DesignIcon("timer", size: 13)
          Text("\(Feed.countdown(left)) left").monospacedDigit()
        }
        .bqFont(13, 17, weight: .medium, relativeTo: .footnote).foregroundStyle(hue.color)
        .padding(.horizontal, 8).frame(minHeight: 24)
        .background(hue.tint(0.17), in: Capsule())
        .accessibilityElement(children: .ignore).accessibilityLabel("\(Feed.countdown(left)) left to answer")
      }
      .fixedSize()
    } else {
      HStack(spacing: 4) {
        DesignIcon("clock", size: 13)
        Text(Feed.waited(since)).monospacedDigit()
      }
      .bqFont(13, 17, weight: .medium, relativeTo: .footnote).foregroundStyle(BQ.fg2)
      .padding(.horizontal, 2).frame(minHeight: 24)
      .fixedSize()
      .accessibilityElement(children: .ignore).accessibilityLabel("Waiting \(Feed.waited(since))")
    }
  }
}

/// The command in full width: two lines, then an ellipsis; a tap shows the rest.
struct CommandBox: View {
  let command: String
  @Binding var open: Bool

  var body: some View {
    Button { open.toggle() } label: {
      (Text(verbatim: "›_ ").foregroundStyle(BQ.fg2) + Text(command).foregroundStyle(BQ.fg))
        .bqFont(13.5, 19, mono: true, relativeTo: .footnote)
        .lineLimit(open ? nil : 2)
        .multilineTextAlignment(.leading)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 11).padding(.vertical, 9)
        .frame(minHeight: 44)
        .background(BQ.raised, in: RoundedRectangle(cornerRadius: 10))
        .overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(BQ.line, lineWidth: 1) }
        .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .frame(maxWidth: .infinity)
    .accessibilityLabel("Command: \(command)")
    .accessibilityValue(open ? String(localized: "Expanded") : String(localized: "Collapsed"))
  }
}

/// A fact that could change the answer: red for risks, amber for warnings, green when good, plain otherwise. Long paths wrap
/// inside the chip.
struct FactChip: View {
  let fact: HomeFact

  var body: some View {
    let hue: Hue? = switch fact.tone {
    case .risk: .red
    case .warn: .amber
    case .ok: .green
    case .neutral: nil
    }
    HStack(alignment: .firstTextBaseline, spacing: 5) {
      DesignIcon(DesignIcon.bundled(fact.icon), size: 14).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 3 }
      Text(fact.text).bqFont(13.5, 18, mono: fact.mono, relativeTo: .footnote)
    }
    .foregroundStyle(hue?.color ?? BQ.fg)
    .padding(.horizontal, 10).padding(.vertical, 4)
    .frame(minHeight: 28)
    .background(hue?.tint(0.17) ?? BQ.pill, in: RoundedRectangle(cornerRadius: 14))
  }
}

/// An option: its label and the reason under it. The first is the recommendation, in ink; one that deletes, force-pushes or merges
/// has a red label and asks first. While one sends, it spins and the others fade.
struct OptionButton: View {
  let option: HomeOption
  let primary: Bool
  let phase: CardPhase
  let tap: () -> Void

  var body: some View {
    let sending = phase == .sending(option: option.id)
    let busy = if case .sending = phase {
      true
    } else {
      false
    }
    Button(action: tap) {
      VStack(alignment: .leading, spacing: 2) {
        HStack(spacing: 8) {
          if sending {
            Spinner(size: 17, icon: "loader-circle")
          }
          Text(sending ? String(localized: "Sending") : option.label)
        }
        .bqFont(16, 21, weight: .medium, relativeTo: .callout)
        .foregroundStyle(primary ? BQ.inverse : option.confirm != nil ? Hue.red.color : BQ.fg)
        if let reason = option.reason, !sending {
          Text(reason).bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(primary ? HomeInk.primaryReason : BQ.fg2)
        }
      }
      .multilineTextAlignment(.leading)
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(.horizontal, 15).padding(.vertical, 10)
      .frame(minHeight: 52)
      .background(primary ? BQ.fg : .clear, in: RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(primary ? .clear : BQ.line, lineWidth: 1) }
      .contentShape(RoundedRectangle(cornerRadius: 14))
    }
    .buttonStyle(.plain)
    .opacity(busy && !sending ? 0.4 : 1)
    .animation(.easeOut(duration: 0.16), value: busy)
    // Not `disabled`, which would also dim the option that is sending.
    .allowsHitTesting(!busy)
    .accessibilityLabel(sending ? String(localized: "Sending \(option.label)") : option.reason.map { "\(option.label). \($0)" } ?? option.label)
  }
}

/// The inline confirm that takes a risky option's place: what it will do, then Cancel and the action in red.
struct ConfirmBox: View {
  let confirm: HomeOption.Confirm
  let cancel: () -> Void
  let confirmed: () -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text(confirm.question).bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg)
        .frame(maxWidth: .infinity, alignment: .leading)
      HStack(spacing: 8) {
        Button(action: cancel) {
          Text("Cancel").frame(maxWidth: .infinity, minHeight: 44)
            .background(BQ.surface, in: Capsule()).overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }.contentShape(Capsule())
        }
        Button(action: confirmed) {
          Text(confirm.button).foregroundStyle(BQ.inverse).frame(maxWidth: .infinity, minHeight: 44).background(Hue.red.color, in: Capsule()).contentShape(Capsule())
        }
      }
      .buttonStyle(.plain)
      .bqFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.fg)
    }
    .padding(12)
    .background(HomeInk.confirmBox, in: RoundedRectangle(cornerRadius: 14))
    .accessibilityElement(children: .contain)
    .accessibilityLabel("Confirm \(confirm.button)")
  }
}

/// A drafted reply, shown in full and editable; it posts only when an option is tapped.
struct DraftField: View {
  @Binding var text: String

  var body: some View {
    VStack(alignment: .leading, spacing: 6) {
      HStack(spacing: 5) {
        DesignIcon("pencil-line", size: 13)
        Text("Draft reply")
      }
      .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
      TextField("Draft reply", text: $text, axis: .vertical)
        .bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg)
        .padding(.horizontal, 13).padding(.vertical, 11)
        .frame(minHeight: 66, alignment: .topLeading)
        .background(BQ.raised, in: RoundedRectangle(cornerRadius: 12))
        .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(BQ.line, lineWidth: 1) }
        .accessibilityLabel("Draft reply")
    }
  }
}

/// The assistant's explanation, opened in place: a few lines that scroll inside after 132 points of text.
struct ContextBox: View {
  let lines: [String]
  var ownWords: AnyView?

  var body: some View {
    VStack(alignment: .leading, spacing: 6) {
      if !lines.isEmpty {
        ScrollView {
          VStack(alignment: .leading, spacing: 6) {
            ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
              Text(line).frame(maxWidth: .infinity, alignment: .leading)
            }
          }
          .bqFont(15, 21, relativeTo: .subheadline).foregroundStyle(BQ.fg)
        }
        // The design caps the content at 132 inside its padding (CSS content-box).
        .frame(maxHeight: 132)
        .fixedSize(horizontal: false, vertical: true)
      }
      ownWords
    }
    .padding(.horizontal, 12).padding(.vertical, 10)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(BQ.raised, in: RoundedRectangle(cornerRadius: 12))
    .padding(.top, -4)
  }
}

/// A question answered in the user's own words, typed or held to talk; kept in the card's Context.
struct OwnWordsField: View {
  @Environment(Talk.self) private var talk
  @Binding var open: Bool
  @Binding var text: String
  let target: String
  let send: (String) -> Void
  @FocusState private var focused: Bool

  var body: some View {
    if talk.target == target {
      TalkPanel(verb: "Answering", now: "Answer")
    } else if open {
      VStack(spacing: 8) {
        TextField("Your answer", text: $text.sendingOnReturn(submit), axis: .vertical).lineLimit(2 ... 5)
          .bqFont(16, 21, relativeTo: .callout).focused($focused).submitLabel(.send)
        HStack {
          Button("Cancel") { open = false }.buttonStyle(BQButtonStyle(fill: false))
          HoldToTalkButton(target: target) { words in
            text = words
            submit()
          } edit: { words in
            text = words
            focused = true
          }
          SendButton(text: text, label: "Answer", action: submit)
        }
      }
      .onAppear { focused = true }
    } else {
      Button { open = true } label: {
        HStack(spacing: 5) {
          DesignIcon("pencil-line", size: 15)
          Text("Answer in your own words")
        }
        .bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.brandText).frame(minHeight: 44)
      }
      .buttonStyle(.plain)
    }
  }

  private func submit() {
    let words = text.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !words.isEmpty else { return }
    text = ""
    open = false
    send(words)
  }
}

/// A card's receipt: a tinted tile, what happened with its time, what it was about, and Undo, Cancel or Retry.
struct ReceiptRow: View {
  let icon: String
  let hue: Hue
  let text: String
  let sub: String
  let action: String?
  let act: () -> Void

  var body: some View {
    HStack(spacing: 10) {
      DesignIcon(icon, size: 16).foregroundStyle(hue.color)
        .frame(width: 30, height: 30).background(hue.tint(), in: RoundedRectangle(cornerRadius: 9))
      VStack(alignment: .leading, spacing: 1) {
        Text(text).bqFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.fg)
        Text(sub).bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).lineLimit(1)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      if let action {
        Button(action: act) {
          Text(action).bqFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.fg)
            .padding(.horizontal, 14).frame(minHeight: 44).background(BQ.pill, in: Capsule()).contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .fixedSize()
      }
    }
    .frame(minHeight: 44)
    .padding(.vertical, -4)
    .accessibilityElement(children: .contain)
  }
}

/// A task's pending decision, drawn as the Home card wherever a task shows it: its chat, its page, a pull request's agents.
struct TaskDecisionCard: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(HomeMemory.self) private var memory
  let decision: Feed.Decision

  var body: some View {
    if let item = Feed(store: store, sync: sync).card(for: decision, memory: memory) {
      AssistantCard(item: item, actions: HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory))
    }
  }
}
