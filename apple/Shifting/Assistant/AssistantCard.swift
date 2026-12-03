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
  @State private var ownText = ""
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
    Group {
      switch item.phase {
      case .queued, .sending, .failed: receipt(item.phase)
      default:
        VStack(alignment: .leading, spacing: 12) { full }
          .modifier(QueueCardFrame(lit: lit && item.phase == .idle))
      }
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

  // MARK: The full card

  /// Home's card, answered in place: no hold, so a tap sends at once.
  @ViewBuilder private var full: some View {
    LineOne(spacing: 8, lineSpacing: 4, subjectBasis: 60) {
      KindTile(label: card.kind.label, icon: card.kind.icon, tint: card.kind.tint).fixedSize()
      SubjectKey(subject: card.subject) { actions.open(card.subject, mac: item.mac) }
      if let deadline = card.deadline {
        TimerRing(deadline: Date(milliseconds: deadline))
      } else if let since = card.since {
        Text(Feed.waited(Date(milliseconds: since))).slateCaption().monospacedDigit().fixedSize()
      }
    }
    .frame(minHeight: 24)
    VStack(alignment: .leading, spacing: 4) {
      if let title {
        // The title opens what the ref opens; the ref above reads both to VoiceOver.
        Button { actions.open(card.subject, mac: item.mac) } label: {
          Text(title).slateText(.muted).foregroundStyle(Slate.foreground)
            .lineLimit(typeSize.isAccessibilitySize ? 4 : 2)
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle().inset(by: -10))
        }
        .buttonStyle(PressedFade())
        .accessibilityHidden(true)
      }
      Text(card.verdict).slateText(.muted).foregroundStyle(title == nil ? Slate.foreground : Slate.mutedForeground)
        .lineLimit(typeSize.isAccessibilitySize ? 4 : 2)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    if card.command != nil || !card.facts.isEmpty {
      VStack(alignment: .leading, spacing: 12) {
        if let command = card.command {
          CommandBox(command: command, open: $commandOpen)
        }
        if !card.facts.isEmpty {
          FlowRow(spacing: 8, lineSpacing: 8) {
            ForEach(card.facts, id: \.self) { FactChip(fact: $0) }
          }
        }
      }
    }
    if hasContext {
      VStack(alignment: .leading, spacing: 8) {
        contextRow
        if contextOpen {
          ContextBox(lines: card.context, ownWords: card.kind == .question ? ownWordsField : nil,
                     conversation: card.taskID.map { task in { actions.openTask(task, mac: item.mac) } })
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
            answer(option.id, text: edited)
          }
        } else {
          OptionRow(option: option, recommended: index == 0, hold: nil, control: "o\(option.id)") { tap(option) }
        }
      }
    }
    footer
  }

  /// A pull request's or issue's title; a task's ref already is its title.
  private var title: String? {
    card.subject.kind == .task ? nil : card.subject.title.flatMap { $0.isEmpty ? nil : $0 }
  }

  private var hasContext: Bool {
    !card.context.isEmpty || card.kind == .question
  }

  /// Context as Home's row: chevron, "Context" and, while it is closed, its first line.
  private var contextRow: some View {
    Button { withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16)) { contextOpen.toggle() } } label: {
      HStack(spacing: 8) {
        DesignIcon("chevron-right", size: 16).foregroundStyle(Slate.mutedForeground).rotationEffect(.degrees(contextOpen ? 90 : 0))
        Text("Context").font(SlateText.ui.font).fixedSize()
        Text(contextOpen ? "" : card.context.first ?? "").foregroundStyle(Slate.mutedForeground).lineLimit(1).truncationMode(.tail)
          .frame(maxWidth: .infinity, alignment: .leading)
      }
      .slateText(.muted).foregroundStyle(Slate.foreground)
      .frame(minHeight: 44).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .padding(.vertical, -8)
    .accessibilityValue(contextOpen ? String(localized: "Expanded") : String(localized: "Collapsed"))
  }

  /// View conversation when the card has no Context; the Mac when 2 or more are paired; then Dismiss.
  private var footer: some View {
    HStack(spacing: 8) {
      if !hasContext, let task = card.taskID {
        QuietButton(label: String(localized: "View conversation")) { actions.openTask(task, mac: item.mac) }.padding(.leading, -16)
      }
      if showsMac {
        HStack(spacing: 4) {
          DesignIcon("laptop", size: 12)
          Text(item.mac.name).lineLimit(1).truncationMode(.tail)
        }
        .slateCaption()
        .layoutPriority(-1)
      }
      Spacer(minLength: 0)
      QuietButton(label: card.dismiss.label) { answer(card.dismiss.id) }.padding(.trailing, -16)
    }
    .padding(.vertical, -8)
  }

  private func cancel() {
    Task { await actions.cancel(item) }
  }

  private var ownWordsField: AnyView {
    AnyView(OwnWordsField(open: $ownWords, text: $ownText, target: ownWordsTarget) { text in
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

/// The command in full width: two lines, then an ellipsis; a tap shows the rest.
struct CommandBox: View {
  @Environment(\.slate) private var slate
  let command: String
  @Binding var open: Bool

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: Slate.insetRadius)
    Button { open.toggle() } label: {
      (slate ? Text(command).foregroundStyle(Slate.foreground) : Text(verbatim: "›_ ").foregroundStyle(SH.fg2) + Text(command).foregroundStyle(SH.fg))
        .slateText(.diff, if: slate, else: 13, 18, mono: true, relativeTo: .footnote)
        .lineLimit(open ? nil : 2)
        .multilineTextAlignment(.leading)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, slate ? 12 : 11).padding(.vertical, slate ? 8 : 7)
        .frame(minHeight: 44)
        .background(slate ? Slate.muted : SH.raised, in: shape)
        .overlay { shape.strokeBorder(slate ? Slate.border : SH.line, lineWidth: 1) }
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
  @Environment(\.slate) private var slate
  let fact: HomeFact

  var body: some View {
    let hue: Hue? = switch fact.tone {
    case .risk: .red
    case .warn: .amber
    case .ok: .green
    case .neutral: nil
    }
    if slate {
      // Like a badge, though a long path wraps inside it; only the icon takes the color.
      HStack(alignment: .firstTextBaseline, spacing: 4) {
        DesignIcon(DesignIcon.bundled(fact.icon), size: 12).foregroundStyle((hue ?? .grey).slate).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 2 }
        Text(fact.text).slateText(fact.mono ? .caption.monospaced : .caption)
      }
      .foregroundStyle(Slate.foreground)
      .padding(.horizontal, 8).padding(.vertical, 2)
      .overlay { RoundedRectangle(cornerRadius: 11).strokeBorder(Slate.border, lineWidth: 1) }
    } else {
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
}

/// The inline confirm that takes a risky option's place: what it will do, then Cancel and the action in red.
struct ConfirmBox: View {
  @Environment(\.slate) private var slate
  let confirm: HomeOption.Confirm
  let cancel: () -> Void
  let confirmed: () -> Void

  var body: some View {
    Group {
      if slate {
        VStack(alignment: .leading, spacing: 12) {
          Text(confirm.question).slateText(.muted).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
          HStack(spacing: 8) {
            Button("Cancel", action: cancel).buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
            Button(confirm.button, action: confirmed).buttonStyle(SlateButtonStyle(kind: .destructive, wide: true))
          }
        }
        .padding(12)
        .slateInset()
      } else {
        tinted
      }
    }
    .accessibilityElement(children: .contain)
    .accessibilityLabel("Confirm \(confirm.button)")
  }

  private var tinted: some View {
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
  }
}

/// A drafted reply, shown in full and editable; it posts only when an option is tapped.
struct DraftField: View {
  @Binding var text: String

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      HStack(spacing: 4) {
        DesignIcon("pencil-line", size: 12)
        Text("Draft reply")
      }
      .slateCaption()
      TextField("Draft reply", text: $text, axis: .vertical)
        .slateText(.muted).foregroundStyle(Slate.foreground)
        .padding(.horizontal, 12).padding(.vertical, 8)
        .frame(minHeight: 44, alignment: .topLeading)
        .overlay { RoundedRectangle(cornerRadius: Slate.controlRadius).strokeBorder(Slate.input, lineWidth: 1) }
        .accessibilityLabel("Draft reply")
        .measuredOnce()
    }
  }
}

/// The assistant's explanation, opened in place under its Context row: lines that scroll inside after 120 points, the question's
/// own-words answer, then View conversation when the card has one.
struct ContextBox: View {
  let lines: [String]
  var ownWords: AnyView?
  var conversation: (() -> Void)?

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      if !lines.isEmpty {
        ScrollView {
          VStack(alignment: .leading, spacing: 8) {
            ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
              Text(line).frame(maxWidth: .infinity, alignment: .leading)
            }
          }
          .slateText(.muted).foregroundStyle(Slate.foreground)
        }
        .frame(maxHeight: 120)
        .fixedSize(horizontal: false, vertical: true)
      }
      ownWords
      if let conversation {
        QuietButton(label: String(localized: "View conversation"), action: conversation).padding(.horizontal, -16).padding(.vertical, -8)
      }
    }
    .padding(12)
    .frame(maxWidth: .infinity, alignment: .leading)
    .slateInset()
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
          TextField("Your answer", text: $text.sendingOnReturn(submit), prompt: Text("Your answer").foregroundStyle(Slate.mutedForeground), axis: .vertical)
            .lineLimit(2 ... 5).slateText(.muted).foregroundStyle(Slate.foreground)
            .padding(.horizontal, 12).padding(.vertical, 8).frame(minHeight: 88, alignment: .topLeading)
            .overlay { RoundedRectangle(cornerRadius: Slate.controlRadius).strokeBorder(Slate.input, lineWidth: 1) }
            .focused($focused).submitLabel(.send)
            .measuredOnce()
        }
        // Stays while it talks: without the button nothing sees the finger lift.
        HStack(spacing: 8) {
          Button("Cancel") {
            // Its words would still send after the countdown.
            talk.end(target)
            open = false
          }
          .buttonStyle(SlateButtonStyle(kind: .outline)).fixedSize()
          HoldToTalkButton(target: target) { words in
            text = words
            submit()
          } edit: { words in
            text = words
            focused = true
          }
          if !talking {
            Button(action: submit) { DesignIcon("arrow-up", size: 16) }
              .buttonStyle(SlateButtonStyle(icon: true))
              .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
              .accessibilityLabel("Answer")
          }
        }
      }
      .onOpen { focused = true }
      // It doesn't go when it moves or draws the panel in place of its text, as during a hold.
      .onDisappear { talk.end(target, gone: true) }
    } else {
      Button { open = true } label: {
        HStack(spacing: 8) {
          DesignIcon("pencil-line", size: 16)
          Text("Answer in your own words")
        }
      }
      .buttonStyle(SlateButtonStyle(kind: .ghost)).fixedSize()
      .padding(.horizontal, -16).padding(.vertical, -8)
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

/// A queued or failed answer's card: a tinted tile, what is happening, what it was about, and Cancel or Retry.
struct ReceiptRow: View {
  @Environment(\.slate) private var slate
  let icon: String
  let hue: Hue
  let text: String
  let sub: String
  var action: String?
  var act: (() -> Void)?

  var body: some View {
    if slate {
      SlateCard {
        NoticeLine(icon: icon, tint: hue.slate, title: text, detail: sub) {
          if let action, let act {
            Button(action, action: act).buttonStyle(SlateButtonStyle(kind: .outline))
          }
        }
      }
      .accessibilityElement(children: .contain)
    } else {
      row
    }
  }

  private var row: some View {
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
  @Environment(\.slate) private var slate
  var highlighted = false
  var stuck = false

  /// On a Slate page what it frames draws its own card.
  func body(content: Content) -> some View {
    if slate {
      content
    } else {
      framed(content)
    }
  }

  private func framed(_ content: Content) -> some View {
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
