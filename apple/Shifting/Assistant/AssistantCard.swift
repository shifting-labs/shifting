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
  let actions: HomeActions
  @State private var contextOpen: Bool
  @State private var commandOpen = false
  @State private var confirming: String?
  @State private var draft: String
  @State private var ownWords = false
  @State private var lit = false

  init(item: HomeModel.Card, actions: HomeActions, contextOpen: Bool = false, confirming: String? = nil) {
    self.item = item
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
    LineOne {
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
      CardWords(words: card.verdict, card: card, mac: item.mac.id, lines: typeSize.isAccessibilitySize ? 4 : 2, quiet: title != nil)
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
          ContextBox(lines: card.context, whole: card.kind == .approval, ownWords: card.kind == .question ? ownWordsField : nil,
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

  /// View conversation when the card has no Context; the Mac it came from; then Dismiss.
  private var footer: some View {
    HStack(spacing: 8) {
      if !hasContext, let task = card.taskID {
        QuietButton(label: String(localized: "View conversation")) { actions.openTask(task, mac: item.mac) }.padding(.leading, -16)
      }
      HStack(spacing: 4) {
        DesignIcon("laptop", size: 12)
        Text(item.mac.name).lineLimit(1).truncationMode(.tail).accessibilityIdentifier("card-mac")
      }
      .slateCaption()
      .layoutPriority(-1)
      Spacer(minLength: 0)
      if let dismiss = card.dismiss {
        QuietButton(label: dismiss.label) { answer(dismiss.id) }.padding(.trailing, -16)
      }
    }
    .padding(.vertical, -8)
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
    let option = card.choices.first { $0.id == id }
    actions.answer(item, option: id, label: option?.label ?? text ?? id, text: text)
  }

  // MARK: Receipts

  private func receipt(_ phase: CardPhase) -> some View {
    let option = card.choices.first { $0.id == phase.option }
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
      case .resend: actions.resend(key: item.id, mac: item.mac, item: card.id, option: phase.option ?? card.dismiss?.id ?? "")
      case .retry: answer(phase.option ?? card.dismiss?.id ?? "", text: item.answer.flatMap(\.homeText))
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
  private let spacing: CGFloat = 8
  private let lineSpacing: CGFloat = 4
  private let subjectBasis: CGFloat = 60

  /// Each piece's own size, measured once per change. SwiftUI asks the line's size at several widths in each pass, narrow ones
  /// too, and measuring the pieces at each width made the subject try every shorter form of its ref each time: most of a Home
  /// update's work on the phone.
  func makeCache(subviews: Subviews) -> [CGSize] {
    subviews.map { $0.sizeThatFits(.unspecified) }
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

/// The command in full width: two lines, then an ellipsis and how many lines follow; a tap shows the rest.
struct CommandBox: View {
  let command: String
  @Binding var open: Bool
  /// How tall it is whole, and as it shows now.
  @State private var whole: CGFloat = 0
  @State private var shown: CGFloat = 0

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: Slate.insetRadius)
    // Folded it shows two lines. Allow is right under it, so it says how many follow.
    let more = open || shown == 0 ? 0 : Int(((whole - shown) / (shown / 2)).rounded())
    Button { open.toggle() } label: {
      VStack(alignment: .leading, spacing: 4) {
        Text(command).foregroundStyle(Slate.foreground)
          .slateText(.diff)
          .lineLimit(open ? nil : 2)
          .multilineTextAlignment(.leading)
          .frame(maxWidth: .infinity, alignment: .leading)
          .onGeometryChange(for: CGFloat.self, of: \.size.height) { shown = $0 }
          .background(alignment: .top) {
            Text(command).slateText(.diff).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
              .frame(maxWidth: .infinity, alignment: .leading).hidden()
              .onGeometryChange(for: CGFloat.self, of: \.size.height) { whole = $0 }
          }
        if more > 0 {
          Text(more == 1 ? "1 more line" : "\(more) more lines").slateCaption()
        }
      }
      .padding(.horizontal, 12).padding(.vertical, 8)
      .frame(minHeight: 44)
      .background(Slate.muted, in: shape)
      .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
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
    // Like a badge, though a long path wraps inside it; only the icon takes the color.
    HStack(alignment: .firstTextBaseline, spacing: 4) {
      DesignIcon(DesignIcon.bundled(fact.icon), size: 12).foregroundStyle((hue ?? .grey).slate).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 2 }
      Text(fact.text).slateText(fact.mono ? .caption.monospaced : .caption)
    }
    .foregroundStyle(Slate.foreground)
    .padding(.horizontal, 8).padding(.vertical, 2)
    .overlay { RoundedRectangle(cornerRadius: 11).strokeBorder(Slate.border, lineWidth: 1) }
  }
}

/// The inline confirm that takes a risky option's place: what it will do, then Cancel and the action in red.
struct ConfirmBox: View {
  let confirm: HomeOption.Confirm
  let cancel: () -> Void
  let confirmed: () -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      Text(confirm.question).slateText(.muted).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
      HStack(spacing: 8) {
        Button("Cancel", action: cancel).buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
        Button(confirm.button, action: confirmed).buttonStyle(SlateButtonStyle(kind: .destructive, wide: true))
      }
    }
    .padding(12)
    .slateInset()
    .accessibilityElement(children: .contain)
    .accessibilityLabel("Confirm \(confirm.button)")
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
  /// What an approval would send, which stands right over Allow: none of it is out of sight.
  var whole = false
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
        .frame(maxHeight: whole ? nil : 120)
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
          SendsOnReturn(owner: target, text: $text, send: submit) { text in
            TextField("Your answer", text: text, prompt: Text("Your answer").foregroundStyle(Slate.mutedForeground), axis: .vertical)
              .lineLimit(2 ... 5).slateText(.muted).foregroundStyle(Slate.foreground)
              .padding(.horizontal, 12).padding(.vertical, 8).frame(minHeight: 88, alignment: .topLeading)
              .overlay { RoundedRectangle(cornerRadius: Slate.controlRadius).strokeBorder(Slate.input, lineWidth: 1) }
              .focused($focused).submitLabel(.send)
              .quotesPastes(text.wrappedValue)
              .measuredOnce()
          }
        }
        // Stays while it talks: without the button nothing sees the finger lift.
        HStack(spacing: 8) {
          Button("Cancel") {
            // Its words would still send after the countdown.
            talk.end(target)
            open = false
          }
          .buttonStyle(SlateButtonStyle(kind: .outline)).fixedSize()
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
    SlateCard {
      NoticeLine(icon: icon, tint: hue.slate, title: text, detail: sub) {
        if let action, let act {
          Button(action, action: act).buttonStyle(SlateButtonStyle(kind: .outline))
        }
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

/// In a conversation, a card answered there stays as its receipt. On a task's page that is the answer and its time with a row
/// that says where it is on its way to the agent, and Cancel while it can still be taken back; a chat shows Sending with Cancel
/// until its Mac has it. A queued or failed answer brings its card back, which shows its own receipt.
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
  /// Where the answer is, on a task's page.
  var delivery: TaskDelivery?

  var body: some View {
    if let answer = memory.answer, answer.inPlace, answer.mac == macID, let kept = memory.kept[answer.key],
       (kept.card.taskID ?? kept.card.subject.taskID) == taskID
    {
      let feed = Feed(store: store, sync: sync)
      let actions = HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory, inPlace: true)
      let short = "\(kept.card.kind.label) · \(kept.card.subject.ref)"
      let phase = feed.phase(of: answer, memory: memory)
      let cancel: (() -> Void)? = answer.cancelling ? nil : { Task { await actions.cancel(answer) } }
      if untilSent {
        if case .sending = phase {
          ReceiptRow(icon: "check", hue: .green, text: String(localized: "Sending: \(answer.label)"), sub: short,
                     action: cancel == nil ? nil : String(localized: "Cancel"), act: cancel)
        }
      } else if let shown = Self.shown(phase, delivery: delivery) {
        let mac = feed.mac(macID)
        let away: String? = switch feed.macState(mac) {
        case .asleep: "moon"
        case .offline: "wifi-off"
        case .normal, .stale: nil
        }
        // One card from the tap on, so its row keeps the stage it shows as the answer moves on.
        AnswerCard(icon: kept.card.kind == .approval ? "shield-check" : "check", title: "\(answer.label) · \(Feed.clock(shown.at))", detail: short,
                   delivery: shown.delivery, macName: mac.name, away: away, cancel: shown.cancellable ? cancel : nil)
      }
    }
  }

  /// The tap's time and where the answer is while it is sending or sent; a tap not saved yet already counts as sending. Nil once it
  /// waits for its Mac or failed, when its card comes back instead, and once it is sent with nothing left to say where it is, when
  /// the turn it started shows it as its request.
  static func shown(_ phase: CardPhase, delivery: TaskDelivery?) -> (at: Date, delivery: TaskDelivery?, cancellable: Bool)? {
    switch phase {
    case .sending:
      let delivery = delivery ?? TaskDelivery(stage: .sending(iCloud: false), sentAt: .now)
      return (delivery.sentAt, delivery, delivery.stage.rank < TaskDelivery.Stage.received.rank)
    case .sent: return delivery.map { ($0.sentAt, $0, false) }
    case .idle, .queued, .failed: return nil
    }
  }
}
