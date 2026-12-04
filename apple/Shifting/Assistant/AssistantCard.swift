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

/// The decision card: a kind badge with what it is about and how long it has waited, the subject's title, the verdict, the facts
/// that could change the answer, two or three options as labels, and Context, the Mac and Dismiss. A tap takes it off the page at
/// once and the toast follows the answer; it comes back as a row with Cancel while its Mac is away, or with Retry or Dismiss when
/// sending fails. Home, conversations and the task page all draw these cards with this one view.
struct AssistantCard: View {
  @Environment(\.dynamicTypeSize) private var typeSize
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(HomeMemory.self) private var memory
  @Environment(Talk.self) private var talk
  let item: HomeModel.Card
  var showsMac = false
  let actions: HomeActions
  @State private var contextOpen: Bool
  @State private var commandOpen = false
  @State private var confirming: String?
  @State private var draft: String
  @State private var ownWords = false
  @State private var lit = false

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
    VStack(alignment: .leading, spacing: 8) {
      switch item.phase {
      case .queued, .sending, .failed: receipt(item.phase)
      default: full
      }
    }
    .modifier(HomeCardFrame(highlighted: highlighted, stuck: card.kind == .stuck))
    .task(id: memory.highlighted == item.id) {
      guard memory.highlighted == item.id else { return }
      lit = true
      do { try await Task.sleep(for: .seconds(2)) } catch { return }
      guard !memory.frozen else { return }
      withAnimation(reduceMotion ? nil : .easeOut(duration: 0.4)) { lit = false }
      memory.highlighted = nil
    }
  }

  // MARK: The full card

  @ViewBuilder private var full: some View {
    LineOne(spacing: 8, lineSpacing: 4, subjectBasis: 60) {
      KindBadge(label: card.kind.label, icon: card.kind.icon, hue: card.kind.hue)
      SubjectLink(subject: card.subject, title: title) { actions.open(card.subject, mac: item.mac) }
      if card.deadline != nil || card.since != nil {
        WaitChip(deadline: card.deadline.map { Date(milliseconds: $0) }, since: card.since.map { Date(milliseconds: $0) })
      }
    }
    .frame(minHeight: 24)
    if let title {
      // The title opens what the ref opens; the ref above reads both to VoiceOver.
      Button { actions.open(card.subject, mac: item.mac) } label: {
        Text(title)
          .shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg)
          .lineLimit(typeSize.isAccessibilitySize ? 4 : 2)
          .multilineTextAlignment(.leading)
          .frame(maxWidth: .infinity, alignment: .leading)
          .contentShape(Rectangle().inset(by: -10))
      }
      .buttonStyle(PressedFade())
      .padding(.top, -1)
      .accessibilityHidden(true)
    }
    Text(card.verdict)
      .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(title == nil ? SH.fg : HomeInk.verdictUnderTitle)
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
    OptionFlow(spacing: 6, onePerRow: typeSize.isAccessibilitySize) {
      ForEach(Array(card.options.enumerated()), id: \.element.id) { index, option in
        if confirming == option.id, let confirm = option.confirm {
          ConfirmBox(confirm: confirm, cancel: { confirming = nil }) {
            confirming = nil
            answer(option.id, text: edited)
          }
          .layoutValue(key: OptionFlow.FullRow.self, value: true)
        } else {
          OptionButton(option: option, primary: index == 0) { tap(option) }
        }
      }
    }
    footer
    if contextOpen {
      ContextBox(lines: card.context, ownWords: card.kind == .question ? ownWordsField : nil,
                 conversation: card.taskID.map { task in { actions.openTask(task, mac: item.mac) } })
    }
  }

  /// A pull request's or issue's title; a task's ref already is its title.
  private var title: String? {
    card.subject.kind == .task ? nil : card.subject.title.flatMap { $0.isEmpty ? nil : $0 }
  }

  /// Context when the card has some, else View conversation; the Mac when 2 or more are paired; then Dismiss. At large text sizes
  /// the buttons wrap, as the design's wrapping row does.
  private var footer: some View {
    ViewThatFits(in: .horizontal) {
      HStack(spacing: 2) { footerButtons(spaced: true) }
      FlowRow(spacing: 2, lineSpacing: 0) { footerButtons(spaced: false) }
    }
    .padding(.horizontal, -6)
  }

  private var hasContext: Bool {
    !card.context.isEmpty || card.kind == .question
  }

  @ViewBuilder private func footerButtons(spaced: Bool) -> some View {
    if hasContext {
      ContextPill(open: contextOpen) { withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16)) { contextOpen.toggle() } }
    } else if let task = card.taskID {
      Button { actions.openTask(task, mac: item.mac) } label: {
        Text("View conversation").shFont(14, 18, relativeTo: .subheadline).foregroundStyle(SH.fg2).footerTarget()
      }
      .buttonStyle(.plain)
    }
    if showsMac {
      HStack(spacing: 4) {
        DesignIcon("laptop", size: 13)
        Text(item.mac.name).lineLimit(1).truncationMode(.tail)
      }
      .shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2)
      .padding(.horizontal, 4)
      .layoutPriority(-1)
    }
    if spaced {
      Spacer(minLength: 0)
    }
    Button { answer(card.dismiss.id) } label: {
      Text(card.dismiss.label).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2).footerTarget()
    }
    .buttonStyle(.plain)
  }

  private func cancel() {
    Task { await actions.cancel(item) }
  }

  private var ownWordsField: AnyView {
    AnyView(OwnWordsField(open: $ownWords, text: typed, target: ownWordsTarget) { text in
      answer("answer", text: text)
    })
  }

  private var ownWordsTarget: String {
    "answer:\(item.id)"
  }

  private func tap(_ option: HomeOption) {
    if option.opens {
      actions.open(card.subject, mac: item.mac)
    } else if option.confirm != nil {
      withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16)) { confirming = option.id }
    } else {
      answer(option.id, text: edited)
    }
  }

  private var typed: Binding<String> {
    let key = item.id
    return Binding(get: { memory.typed[key] ?? "" }, set: { memory.typed[key] = $0 })
  }

  /// The draft's words when they were edited.
  private var edited: String? {
    card.draft != nil && draft != card.draft ? draft : nil
  }

  /// An option, Dismiss, or the card's own words, with the label the toast shows.
  private func answer(_ id: String, text: String? = nil) {
    // Words dictated here would still be sent, as a second answer.
    talk.end(ownWordsTarget)
    contextOpen = false
    let option = card.options.first { $0.id == id } ?? (id == card.dismiss.id ? card.dismiss : nil)
    actions.answer(item, option: id, label: option?.label ?? text ?? id, text: text)
  }

  // MARK: Receipts

  private func receipt(_ phase: CardPhase) -> some View {
    let option = card.options.first { $0.id == phase.option } ?? (phase.option == card.dismiss.id ? card.dismiss : nil)
    let done = option?.done ?? String(localized: "Answered")
    let short = "\(card.kind.label) · \(card.subject.ref)"
    let mac = item.mac.name
    return switch phase {
    case .sending:
      ReceiptRow(icon: "check", hue: .green, text: String(localized: "Sending: \(option?.label ?? item.answer?.homeText ?? done)"), sub: short,
                 action: String(localized: "Cancel")) { cancel() }
    case .queued:
      ReceiptRow(icon: actions.macState(item.mac) == .asleep ? "moon" : "wifi-off", hue: .amber,
                 text: actions.macState(item.mac) == .asleep ? String(localized: "\(mac) is asleep — will send when it wakes")
                   : String(localized: "\(mac) is offline — will send when it’s back"),
                 sub: "\(done) · \(short)", action: String(localized: "Cancel")) { cancel() }
    default:
      failed(phase, sub: "\(done) · \(short)")
    }
  }

  private func failed(_ phase: CardPhase, sub: String) -> ReceiptRow {
    let remedy = remedy(phase)
    return ReceiptRow(icon: "circle-alert", hue: .red, text: failedText(phase), sub: sub, action: remedy == .dismiss ? String(localized: "Dismiss") : String(localized: "Retry")) {
      switch remedy {
      case .dismiss: Task { await actions.dismissFailure(key: item.id, mac: item.mac, item: card.id) }
      case .resend: actions.resend(key: item.id, mac: item.mac, item: card.id, option: phase.option ?? card.dismiss.id)
      case .retry: answer(phase.option ?? card.dismiss.id, text: item.answer.flatMap(\.homeText))
      }
    }
  }

  private func remedy(_ phase: CardPhase) -> Remedy {
    let remedy = actions.remedy(phase, key: item.id, mac: item.mac, item: card.id, place: memory.kept[item.id] == nil ? nil : .card)
    // Sent from here, Post would send every finding, not only the ones chosen on Home.
    return remedy == .retry && item.answer?.homeFindings.isEmpty == false ? .dismiss : remedy
  }

  private func failedText(_ phase: CardPhase) -> String {
    if let unconfirmed = actions.unconfirmed(mac: item.mac, item: card.id) {
      return unconfirmed.title
    }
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
  /// A footer button's 44-point target around its words.
  func footerTarget() -> some View {
    padding(.horizontal, 6).frame(minHeight: 44).contentShape(Rectangle())
  }
}

/// A link's pressed look: 55% opacity, no underline, chevron or box.
struct PressedFade: ButtonStyle {
  func makeBody(configuration: Configuration) -> some View {
    configuration.label.opacity(configuration.isPressed ? 0.55 : 1)
  }
}

/// The first line, laid out as the design's wrapping flex row: the subject starts at `subjectBasis` points, the badge, Mac and
/// timer at their own width; whatever doesn't fit on a line moves to the next, then the subject grows to fill its line and ends in
/// an ellipsis. The badge and timer never shrink. Every piece is one line high whatever its width.
struct LineOne: Layout {
  var spacing: CGFloat
  var lineSpacing: CGFloat
  var subjectBasis: CGFloat = 80

  /// Each piece's own size, measured once per change. SwiftUI asks the line's size at several widths in each pass, narrow ones
  /// too, and measuring the pieces at each width made the subject try every shorter form of its ref each time: most of a Home
  /// update's work on the phone.
  func makeCache(subviews: Subviews) -> [CGSize] {
    subviews.map { $0.sizeThatFits(.unspecified) }
  }

  func updateCache(_ cache: inout [CGSize], subviews: Subviews) {
    cache = makeCache(subviews: subviews)
  }

  func sizeThatFits(proposal: ProposedViewSize, subviews _: Subviews, cache: inout [CGSize]) -> CGSize {
    let width = proposal.width ?? 10000
    return CGSize(width: width, height: arrange(width: width, natural: cache).map(\.maxY).max() ?? 0)
  }

  func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout [CGSize]) {
    for (index, frame) in arrange(width: proposal.width ?? bounds.width, natural: cache).enumerated() {
      subviews[index].place(at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY), proposal: ProposedViewSize(frame.size))
    }
  }

  /// The second subview is the subject.
  private func arrange(width: CGFloat, natural: [CGSize]) -> [CGRect] {
    let basis = natural.indices.map { index in
      index == 1 ? subjectBasis : min(natural[index].width, width)
    }
    var lines: [[Int]] = []
    var used: CGFloat = 0
    for index in natural.indices {
      if let last = lines.last, !last.isEmpty, used + spacing + basis[index] <= width {
        lines[lines.count - 1].append(index)
        used += spacing + basis[index]
      } else {
        lines.append([index])
        used = basis[index]
      }
    }
    var frames = Array(repeating: CGRect.zero, count: natural.count)
    var y: CGFloat = 0
    for line in lines {
      let taken = line.reduce(0) { $0 + basis[$1] } + spacing * CGFloat(line.count - 1)
      let widths = line.map { $0 == 1 ? basis[$0] + max(0, width - taken) : basis[$0] }
      let height = line.map { natural[$0].height }.max() ?? 0
      var x: CGFloat = 0
      for (position, index) in line.enumerated() {
        frames[index] = CGRect(x: x, y: y + (height - natural[index].height) / 2, width: widths[position], height: natural[index].height)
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
    .shFont(13, 17, weight: .medium, relativeTo: .footnote)
    .foregroundStyle(hue?.color ?? SH.fg)
    .padding(.horizontal, 9).frame(minHeight: 24)
    .background(hue?.tint(0.17) ?? SH.pill, in: Capsule())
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
    .shFont(14, 19, relativeTo: .subheadline).foregroundStyle(SH.fg2)
    .frame(maxWidth: .infinity, alignment: .leading)
    .accessibilityElement(children: .ignore).accessibilityLabel(subject.ref)
  }
}

/// A card's link to what it is about: the state icon and the ref, the card's only accent text. It and the title open the subject,
/// and VoiceOver reads them as one. The number is never cut: a long ref drops its owner, then shortens the repository in the middle.
struct SubjectLink: View {
  let subject: HomeSubject
  let title: String?
  let open: () -> Void

  var body: some View {
    let look = subject.look
    Button(action: open) {
      HStack(spacing: 5) {
        DesignIcon(look.icon, size: 15).foregroundStyle(look.hue.color)
        if subject.kind == .task {
          Text(subject.ref).lineLimit(1).truncationMode(.tail)
        } else {
          ViewThatFits(in: .horizontal) {
            ForEach(Self.fits(subject.ref), id: \.self) { Text($0).lineLimit(1).fixedSize() }
            // At the largest text sizes even the number alone can be wider than the card.
            Text(Self.fits(subject.ref).last ?? subject.ref).lineLimit(1)
          }
        }
      }
      .shFont(14, 19, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.brandText)
      .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
      .contentShape(Rectangle())
    }
    .buttonStyle(PressedFade())
    .padding(.vertical, -10)
    .accessibilityLabel(label)
  }

  private var label: String {
    String(localized: "Open \(subject.noun) \(subject.ref)") + (title.map { ", \($0)" } ?? "")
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

/// "0:45 left" while an answer has a deadline, amber, then red under a minute; otherwise how long it has waited, plain.
struct WaitChip: View {
  @Environment(HomeMemory.self) private var memory
  let deadline: Date?
  let since: Date?

  var body: some View {
    if let deadline {
      Clock(from: .now) { date in
        let left = deadline.timeIntervalSince(memory.frozenAt ?? date)
        let hue: Hue = left < 60 ? .red : .amber
        HStack(spacing: 4) {
          DesignIcon("timer", size: 13)
          Text("\(Feed.countdown(left)) left").monospacedDigit()
        }
        .shFont(13, 17, weight: .medium, relativeTo: .footnote).foregroundStyle(hue.color)
        .padding(.horizontal, 8).frame(minHeight: 24)
        .background(hue.tint(0.17), in: Capsule())
        .accessibilityElement(children: .ignore).accessibilityLabel("\(Feed.countdown(left)) left to answer")
      }
      .fixedSize()
    } else if let since {
      HStack(spacing: 4) {
        DesignIcon("clock", size: 13)
        Text(Feed.waited(since)).monospacedDigit()
      }
      .shFont(13, 17, weight: .medium, relativeTo: .footnote).foregroundStyle(SH.fg2)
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
      (Text(verbatim: "›_ ").foregroundStyle(SH.fg2) + Text(command).foregroundStyle(SH.fg))
        .shFont(13, 18, mono: true, relativeTo: .footnote)
        .lineLimit(open ? nil : 2)
        .multilineTextAlignment(.leading)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 11).padding(.vertical, 7)
        .frame(minHeight: 44)
        .background(SH.raised, in: RoundedRectangle(cornerRadius: 10))
        .overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(SH.line, lineWidth: 1) }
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
      DesignIcon(DesignIcon.bundled(fact.icon), size: 13).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 3 }
      Text(fact.text).shFont(13, 18, mono: fact.mono, relativeTo: .footnote)
    }
    .foregroundStyle(hue?.color ?? SH.fg)
    .padding(.horizontal, 9).padding(.vertical, 3)
    .frame(minHeight: 26)
    .background(hue?.tint(0.17) ?? SH.pill, in: RoundedRectangle(cornerRadius: 13))
  }
}

/// An option: its label, saying what it does. The first is the recommendation, in ink; one that deletes, force-pushes or merges
/// has a red label and asks first. While one sends, it spins and the others fade.
struct OptionButton: View {
  let option: HomeOption
  let primary: Bool
  let tap: () -> Void

  var body: some View {
    Button(action: tap) {
      Text(option.label)
        .shFont(15, 20, weight: .medium, relativeTo: .subheadline)
        .foregroundStyle(primary ? SH.inverse : option.confirm != nil ? Hue.red.color : SH.fg)
        .multilineTextAlignment(.center)
        // The design's 6 × 14 padding inside its 1-point border.
        .padding(.horizontal, 15).padding(.vertical, 7)
        .frame(maxWidth: .infinity, minHeight: 44, maxHeight: .infinity)
        .background(primary ? SH.fg : .clear, in: RoundedRectangle(cornerRadius: 12))
        .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(primary ? .clear : SH.line, lineWidth: 1) }
        .contentShape(RoundedRectangle(cornerRadius: 12))
    }
    .buttonStyle(.plain)
  }
}

/// The options as the design's wrapping row: each at its own width, a line broken where the next doesn't fit, then every option on
/// a line grows by an equal share of what's left and takes the line's height, so short ones sit side by side and fill the card. A
/// confirm box takes a line of its own, and at accessibility sizes every option does.
struct OptionFlow: Layout {
  struct FullRow: LayoutValueKey {
    static let defaultValue = false
  }

  var spacing: CGFloat
  var onePerRow: Bool

  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
    let width = proposal.width ?? 10000
    return CGSize(width: width, height: arrange(width: width, subviews: subviews).map(\.maxY).max() ?? 0)
  }

  func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
    for (index, frame) in arrange(width: proposal.width ?? bounds.width, subviews: subviews).enumerated() {
      subviews[index].place(at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY), proposal: ProposedViewSize(frame.size))
    }
  }

  private func arrange(width: CGFloat, subviews: Subviews) -> [CGRect] {
    let natural = subviews.map { min($0.sizeThatFits(.unspecified).width, width) }
    let alone = subviews.map { onePerRow || $0[FullRow.self] }
    var lines: [[Int]] = []
    var used: CGFloat = 0
    for index in subviews.indices {
      if let last = lines.last?.last, !alone[index], !alone[last], used + spacing + natural[index] <= width {
        lines[lines.count - 1].append(index)
        used += spacing + natural[index]
      } else {
        lines.append([index])
        used = natural[index]
      }
    }
    var frames = Array(repeating: CGRect.zero, count: subviews.count)
    var y: CGFloat = 0
    for line in lines {
      let taken = line.reduce(0) { $0 + natural[$1] } + spacing * CGFloat(line.count - 1)
      let share = max(0, width - taken) / CGFloat(line.count)
      let widths = line.map { natural[$0] + share }
      let height = zip(line, widths).map { subviews[$0].sizeThatFits(ProposedViewSize(width: $1, height: nil)).height }.max() ?? 0
      var x: CGFloat = 0
      for (position, index) in line.enumerated() {
        frames[index] = CGRect(x: x, y: y, width: widths[position], height: height)
        x += widths[position] + spacing
      }
      y += height + spacing
    }
    return frames
  }
}

/// The inline confirm that takes a risky option's place: what it will do, then Cancel and the action in red.
struct ConfirmBox: View {
  let confirm: HomeOption.Confirm
  let cancel: () -> Void
  let confirmed: () -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      Text(confirm.question).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg)
        .frame(maxWidth: .infinity, alignment: .leading)
      HStack(spacing: 6) {
        Button(action: cancel) {
          Text("Cancel").frame(maxWidth: .infinity, minHeight: 44)
            .background(SH.surface, in: RoundedRectangle(cornerRadius: 12))
            .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(SH.line, lineWidth: 1) }
            .contentShape(RoundedRectangle(cornerRadius: 12))
        }
        Button(action: confirmed) {
          Text(confirm.button).foregroundStyle(SH.inverse).frame(maxWidth: .infinity, minHeight: 44)
            .background(Hue.red.color, in: RoundedRectangle(cornerRadius: 12)).contentShape(RoundedRectangle(cornerRadius: 12))
        }
      }
      .buttonStyle(.plain)
      .shFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.fg)
    }
    .padding(10)
    .background(HomeInk.confirmBox, in: RoundedRectangle(cornerRadius: 12))
    .accessibilityElement(children: .contain)
    .accessibilityLabel("Confirm \(confirm.button)")
  }
}

/// A drafted reply, shown in full and editable; it posts only when an option is tapped.
struct DraftField: View {
  @Binding var text: String

  var body: some View {
    VStack(alignment: .leading, spacing: 4) {
      HStack(spacing: 5) {
        DesignIcon("pencil-line", size: 13)
        Text("Draft reply")
      }
      .shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
      TextField("Draft reply", text: $text, axis: .vertical)
        .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg)
        .padding(.horizontal, 12).padding(.vertical, 10)
        .frame(minHeight: 44, alignment: .topLeading)
        .background(SH.raised, in: RoundedRectangle(cornerRadius: 12))
        .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(SH.line, lineWidth: 1) }
        .accessibilityLabel("Draft reply")
        .measuredOnce()
    }
  }
}

/// The Context control: a filled 30-point pill (info · Context · chevron) in a 44-point target, so it reads as a control; open, it
/// takes the accent tint and its chevron turns up.
struct ContextPill: View {
  let open: Bool
  let toggle: () -> Void

  var body: some View {
    Button(action: toggle) {
      HStack(spacing: 5) {
        DesignIcon("info", size: 14)
        Text("Context")
        DesignIcon("chevron-down", size: 14).rotationEffect(.degrees(open ? 180 : 0))
      }
      .shFont(14, 18, weight: .medium, relativeTo: .subheadline).foregroundStyle(open ? SH.brandText : SH.fg)
      .padding(.leading, 8).padding(.trailing, 9).frame(minHeight: 30)
      .background(open ? Hue.accent.tint(0.16) : SH.pill, in: Capsule())
      .padding(.horizontal, 6).frame(minHeight: 44).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityValue(open ? String(localized: "Expanded") : String(localized: "Collapsed"))
  }
}

/// The assistant's explanation, opened in place under the footer: lines that scroll inside after 120 points, then View
/// conversation when the card has one.
struct ContextBox: View {
  let lines: [String]
  var ownWords: AnyView?
  var conversation: (() -> Void)?

  var body: some View {
    VStack(alignment: .leading, spacing: 4) {
      if !lines.isEmpty {
        ScrollView {
          VStack(alignment: .leading, spacing: 6) {
            ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
              Text(line).frame(maxWidth: .infinity, alignment: .leading)
            }
          }
          .shFont(14, 20, relativeTo: .subheadline).foregroundStyle(SH.fg)
        }
        .frame(maxHeight: 120)
        .fixedSize(horizontal: false, vertical: true)
      }
      ownWords
      if let conversation {
        Button(action: conversation) {
          HStack(spacing: 4) {
            Text("View conversation")
            DesignIcon("chevron-right", size: 14)
          }
          .shFont(14, 18, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.brandText)
          .padding(.horizontal, 4).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(.horizontal, -4)
      }
    }
    .padding(.horizontal, 12).padding(.top, 8).padding(.bottom, conversation == nil ? 8 : 0)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(SH.raised, in: RoundedRectangle(cornerRadius: 12))
    .padding(.top, -6).padding(.bottom, 8)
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
    let talking = talk.target == target
    if open || talking {
      VStack(spacing: 8) {
        if talking {
          TalkPanel(verb: "Answering", now: "Answer")
        } else {
          SendsOnReturn(owner: target, text: $text, send: submit) { text in
            TextField("Your answer", text: text, axis: .vertical).lineLimit(2 ... 5)
              .shFont(16, 21, relativeTo: .callout).focused($focused).submitLabel(.send)
              .measuredOnce()
          }
        }
        // Stays while it talks: without the button nothing sees the finger lift.
        HStack {
          Button("Cancel") {
            // Its words would still send after the countdown.
            talk.end(target)
            open = false
          }
          .buttonStyle(SHButtonStyle(fill: false))
          HoldToTalkButton(target: target, typed: $text) { words in
            text = words
            submit()
          } edit: { words in
            text = words
            focused = true
          }
          if !talking {
            SendButton(text: text, label: "Answer", action: submit)
          }
        }
      }
      .onOpen { focused = true }
      // It doesn't go when it moves or draws the panel in place of its text, as during a hold.
      .onDisappear { talk.end(target, gone: true) }
    } else {
      Button { open = true } label: {
        HStack(spacing: 5) {
          DesignIcon("pencil-line", size: 15)
          Text("Answer in your own words")
        }
        .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.brandText).frame(minHeight: 44)
      }
      .buttonStyle(.plain)
    }
  }

  private func submit() {
    let words = text.trimmingCharacters(in: .whitespacesAndNewlines)
    // They stay until they're saved, so only an open field sends them.
    guard open, !words.isEmpty else { return }
    open = false
    send(words)
  }
}

/// A queued or failed answer's card: a tinted tile, what is happening, what it was about, and Cancel or Retry.
struct ReceiptRow: View {
  let icon: String
  let hue: Hue
  let text: String
  let sub: String
  var action: String?
  var act: (() -> Void)?

  var body: some View {
    HStack(spacing: 10) {
      DesignIcon(icon, size: 16).foregroundStyle(hue.color)
        .frame(width: 30, height: 30).background(hue.tint(), in: RoundedRectangle(cornerRadius: 9))
      VStack(alignment: .leading, spacing: 1) {
        Text(text).shFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.fg)
        Text(sub).shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2).lineLimit(1)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      if let action, let act {
        Button(action: act) {
          Text(action).shFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.fg)
            .padding(.horizontal, 14).frame(minHeight: 44).background(SH.pill, in: Capsule()).contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .fixedSize()
      }
    }
    .frame(minHeight: 44)
    .padding(.top, -4).padding(.bottom, 4)
    .accessibilityElement(children: .contain)
  }
}

/// A Home card's frame: the design's 12-point padding inside its 1-point border, 4 at the bottom under the footer's 44-point
/// targets; a soft shadow, or the purple ring while a notification's landing lights it.
struct HomeCardFrame: ViewModifier {
  var highlighted = false
  var stuck = false

  func body(content: Content) -> some View {
    content
      .padding(.top, 13).padding(.horizontal, 13).padding(.bottom, 5)
      .frame(maxWidth: .infinity, alignment: .leading)
      .background(highlighted ? HomeInk.highlight : stuck ? HomeInk.stuckCard : SH.surface, in: RoundedRectangle(cornerRadius: 18))
      .overlay { RoundedRectangle(cornerRadius: 18).strokeBorder(highlighted ? HomeInk.highlightLine : SH.line, lineWidth: 1) }
      .background {
        if highlighted {
          RoundedRectangle(cornerRadius: 18).stroke(Color(red: 124 / 255, green: 58 / 255, blue: 237 / 255).opacity(0.22), lineWidth: 8)
            .shadow(color: Color(red: 124 / 255, green: 58 / 255, blue: 237 / 255).opacity(0.14), radius: 12, y: 8)
        } else {
          RoundedRectangle(cornerRadius: 18).fill(SH.surface).shadow(color: .black.opacity(0.05), radius: 1.5, y: 1)
        }
      }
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
  @Environment(\.answersInPlace) private var inPlace
  let decision: Feed.Decision

  var body: some View {
    if let item = Feed(store: store, sync: sync).card(for: decision, memory: memory) {
      AssistantCard(item: item, actions: HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory, inPlace: inPlace))
        .id(item.id)
    }
  }
}

/// In a conversation, a card answered there stays as its receipt: Sending with Cancel, then the answer and its time, with Undo when
/// it can be undone. A queued or failed answer brings its card back, which shows its own receipt.
struct AnsweredReceipt: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(HomeMemory.self) private var memory
  let taskID: String
  let macID: UUID
  /// Until its Mac has it; then the Mac's own receipt in the conversation takes over.
  var untilSent = false

  var body: some View {
    if let answer = memory.answer, answer.inPlace, answer.mac == macID, let kept = memory.kept[answer.key],
       (kept.card.taskID ?? kept.card.subject.taskID) == taskID
    {
      let actions = HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory, inPlace: true)
      let short = "\(kept.card.kind.label) · \(kept.card.subject.ref)"
      switch Feed(store: store, sync: sync).phase(of: answer, memory: memory) {
      case .sending:
        ReceiptRow(icon: "check", hue: .green, text: String(localized: "Sending: \(answer.label)"), sub: short,
                   action: answer.cancelling ? nil : String(localized: "Cancel")) { Task { await actions.cancel(answer) } }
          .modifier(HomeCardFrame())
      case let .sent(_, at) where !untilSent:
        ReceiptRow(icon: "check", hue: .green, text: "\(answer.label) · \(Feed.clock(at))", sub: short)
          .modifier(HomeCardFrame())
      default:
        EmptyView()
      }
    }
  }
}
