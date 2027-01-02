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

/// The one card base Decide and Today draw: line 1 (kind, the subject's link, size, the clock or the wait), the title and verdict,
/// the linked items, the facts, Context, a drafted reply, the options, and a footer of three rows (buttons, Ask with the card's ✕, quiet
/// links). Every action holds 5 s on its own control with Undo before it leaves the phone. A swipe either way does what the ✕ does,
/// or a pick's Tomorrow, through the same hold; a Question or an Approval only gives a little, as it needs an answer.
struct QueueCard: View {
  enum Source {
    case decision(HomeModel.Card)
    case pick(HomeModel.Item<HomePick>)
  }

  @Environment(HomeMemory.self) private var memory
  @Environment(\.dynamicTypeSize) private var typeSize
  @Environment(\.accessibilityReduceMotion) private var reducesMotion
  let source: Source
  var fresh = false
  let actions: HomeActions
  @State private var contextOpen = false
  /// The pull request's description is open under its facts row.
  @State private var pullOpen = false
  /// The pull request's whole description is open in its sheet.
  @State private var pullSheet = false
  /// Later's choices are open in their sheet.
  @State private var laterOpen = false
  @State private var commandOpen = false
  @State private var confirming: String?
  @State private var lit = false
  /// How far the card follows the finger.
  @State private var drag: SwipeDrag
  /// Past 40 % of the card: letting go commits.
  @State private var past: Bool
  /// "Answer to move on", under a card a swipe can't move on.
  @State private var hint: Bool
  /// Let go past the threshold: the card flies out, or fades with Reduce Motion, then its hold starts.
  @State private var leaving = false
  @State private var size = CGSize.zero
  private var width: CGFloat {
    size.width
  }

  private var reduceMotion: Bool {
    #if DEBUG
      // For a UI test, which can't change the simulator's setting.
      reducesMotion || ProcessInfo.processInfo.arguments.contains("--ui-reduce-motion")
    #else
      reducesMotion
    #endif
  }

  init(source: Source, fresh: Bool = false, actions: HomeActions, confirming: String? = nil, contextOpen: Bool = false,
       pullOpen: Bool = false, drag: SwipeDrag? = nil)
  {
    self.source = source
    self.fresh = fresh
    self.actions = actions
    _confirming = State(initialValue: confirming)
    _contextOpen = State(initialValue: contextOpen)
    _pullOpen = State(initialValue: pullOpen)
    #if DEBUG
      // A design capture poses its card mid-swipe.
      let id = switch source {
      case let .decision(card): card.card.id
      case let .pick(pick): pick.value.id
      }
      let posed = HomeFixture.swiped == id ? HomeFixture.swipe : 0
    #else
      let posed: CGFloat = 0
    #endif
    _drag = State(initialValue: drag ?? SwipeDrag(x: posed))
    _past = State(initialValue: false)
    _hint = State(initialValue: posed != 0)
  }

  private var key: String {
    switch source {
    case let .decision(card): card.id
    case let .pick(pick): pick.id
    }
  }

  private var mac: MacBadge {
    switch source {
    case let .decision(card): card.mac
    case let .pick(pick): pick.mac
    }
  }

  private var subject: HomeSubject {
    switch source {
    case let .decision(card): card.card.subject
    case let .pick(pick): pick.value.subject
    }
  }

  private var card: HomeCard? {
    if case let .decision(item) = source {
      return item.card
    }
    return nil
  }

  private var pick: HomePick? {
    if case let .pick(item) = source {
      return item.value
    }
    return nil
  }

  /// The action counting down on this card, if any.
  private var holding: HomeHold? {
    memory.hold(key).flatMap { $0.phase == .holding ? $0 : nil }
  }

  var body: some View {
    VStack(spacing: 8) {
      cardBody
        .modifier(SwipeMotion(drag: drag, tiles: swipeAction.map { ($0.label, $0.icon) }, past: past, leaving: leaving, reduceMotion: reduceMotion))
      if hint, swipeAction == nil {
        SlateBadge(text: String(localized: "Answer to move on"), kind: .secondary).transition(.opacity)
      }
    }
    .onGeometryChange(for: CGSize.self) { $0.size } action: { size in
      self.size = size
      // A posed swipe in a design capture shows the threshold as a finger there would.
      if drag.x != 0, !leaving {
        past = abs(drag.x) > size.width * 0.4
      }
    }
    .modifier(swipeGesture)
    .allowsHitTesting(!leaving)
    // Undone while its leaving still animates, the card comes back as this same view, flown out or faded: it returns in place.
    .onChange(of: memory.hold(key) == nil) { _, gone in
      if gone, leaving {
        past = false
        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.2)) {
          leaving = false
          drag.x = 0
        }
      }
    }
  }

  private var cardBody: some View {
    VStack(alignment: .leading, spacing: 12) {
      lineOne
      texts
      LinkChips(links: card?.links ?? pick?.links ?? []) { open($0) }
      if let card, card.command != nil || !facts(card).isEmpty {
        VStack(alignment: .leading, spacing: 12) {
          if let command = card.command {
            CommandBox(command: command, open: $commandOpen).dimmed(holding != nil)
          }
          if !facts(card).isEmpty {
            FlowRow(spacing: 8, lineSpacing: 8) {
              ForEach(facts(card), id: \.self) { FactChip(fact: $0) }
            }
          }
        }
      }
      if let card, !card.findings.isEmpty {
        FindingsList(card: card, key: key, mac: mac, actions: actions)
      }
      if issue || card.map({ pull($0) != nil || ContextRow.shows($0) }) == true {
        // Two 44-point rows, one under the other.
        VStack(alignment: .leading, spacing: 0) {
          if let card, let pull = pull(card) {
            PullFacts(subject: card.subject, pull: pull, mac: mac, open: $pullOpen) { pullSheet = true }
          }
          if issue {
            IssueFacts(subject: subject, mac: mac, open: $pullOpen) { actions.open(subject, mac: mac) }
          }
          if let card, ContextRow.shows(card) {
            ContextRow(card: card, open: $contextOpen) { task in actions.openTask(task, mac: mac) }
          }
        }
        .dimmed(holding != nil)
      }
      if let card, let draft = card.draft, memory.asking?.key != key {
        DraftBox(text: memory.drafts[key] ?? draft) {
          memory.asking = HomeMemory.Asking(key: key, finding: nil, typed: memory.drafts[key] ?? draft, editing: true)
        }
        .dimmed(holding != nil)
      }
      if let card, card.options.count > 1, memory.asking?.key != key, !queued {
        options(card)
      }
      VStack(alignment: .leading, spacing: 0) {
        CardThreadView(key: key, mac: mac, workspaceID: subject.workspaceID, thread: card?.thread ?? pick?.thread, subject: askSubject,
                       placeholder: askPlaceholder, quick: pick != nil, draftTo: card?.draft == nil ? nil : subject, actions: actions)
        if memory.asking?.key != key {
          footer
        }
      }
    }
    .modifier(QueueCardFrame(lit: fresh || lit))
    .sheet(isPresented: $pullSheet) {
      if let card, let pull = pull(card) {
        PullDescriptionSheet(card: card, pull: pull, mac: mac) { actions.open(card.subject, mac: mac) } choose: { tap($0, control: "o\($0.id)") }
      }
    }
    .sheet(isPresented: $laterOpen) {
      if let card {
        LaterSheet(card: card) { option in
          laterOpen = false
          start(option, control: "blater")
        }
      }
    }
    .task(id: memory.highlighted == key) {
      guard memory.highlighted == key else { return }
      lit = true
      do { try await Task.sleep(for: .seconds(2)) } catch { return }
      guard !memory.frozen else { return }
      withAnimation(reduceMotion ? nil : .easeOut(duration: 0.4)) { lit = false }
      memory.highlighted = nil
    }
  }

  /// An issue the iPhone can read itself, whose Description opens under its own row.
  private var issue: Bool {
    subject.kind == .issue && subject.workspaceID != nil && subject.number != nil
  }

  /// The pull request's size, on a card about one.
  private func pull(_ card: HomeCard) -> HomePull? {
    card.subject.kind == .pullRequest ? card.pull : nil
  }

  /// The card's facts; the facts row already gives a pull request's lines, so its own lines chip is left out beside it.
  private func facts(_ card: HomeCard) -> [HomeFact] {
    pull(card) == nil ? card.facts : card.facts.filter { $0.icon != "file-diff" }
  }

  // MARK: Line 1, title, verdict

  private var lineOne: some View {
    LineOne {
      HStack(spacing: 4) {
        if let card {
          KindTile(label: card.kind.label, icon: card.kind.icon, tint: card.kind.tint)
        } else if let pick {
          KindTile(label: pick.reason.label, icon: pick.reason.icon)
          if pick.upNext || fresh {
            KindTile(label: String(localized: "Up next"), icon: "corner-down-right")
          }
        }
      }
      .fixedSize()
      SubjectKey(subject: subject) { actions.open(subject, mac: mac) }
      if let size = pick?.size ?? card?.size {
        SlateBadge(text: size, kind: .secondary).fixedSize().accessibilityLabel(String(localized: "Size \(size)"))
      }
      if let card, card.kind.timed, let deadline = card.deadline {
        TimerRing(deadline: Date(milliseconds: deadline))
      } else if let since = card?.since ?? pick?.since {
        Text(Feed.waited(Date(milliseconds: since))).slateCaption().monospacedDigit().fixedSize()
      }
      ComputerName(mac: mac).slateCaption().fixedSize().accessibilityIdentifier("card-mac")
    }
    .frame(minHeight: 24)
  }

  /// The title and verdict, read as one, with the swipe's action for VoiceOver.
  private var texts: some View {
    VStack(alignment: .leading, spacing: 4) {
      titleAndVerdict
    }
    .accessibilityElement(children: .combine)
    .accessibilityActions {
      if let action = swipeAction {
        Button(action.label) { _ = action.go(false) }
      }
    }
  }

  @ViewBuilder private var titleAndVerdict: some View {
    let title = subject.chipTitle ?? pick.map(\.title).flatMap { subject.kind == .task ? nil : $0 }
    if let title {
      Text(title).slateText(.muted).foregroundStyle(Slate.foreground)
        .lineLimit(typeSize.isAccessibilitySize ? 4 : 2)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    let verdict = card?.verdict ?? pick?.why ?? ""
    if !verdict.isEmpty {
      CardWords(words: verdict, card: card, mac: mac.id, lines: pick != nil ? 1 : typeSize.isAccessibilitySize ? 4 : 2, quiet: title != nil)
    }
  }

  // MARK: Options

  private func options(_ card: HomeCard) -> some View {
    VStack(spacing: 8) {
      ForEach(Array(card.options.enumerated()), id: \.element.id) { index, option in
        if confirming == option.id, let confirm = option.confirm {
          ConfirmBox(confirm: confirm, cancel: { confirming = nil }) {
            confirming = nil
            start(option, control: "o\(option.id)")
          }
        } else {
          OptionRow(option: option, recommended: index == card.recommended, hold: holding, control: "o\(option.id)") {
            if holding?.control == "o\(option.id)" {
              actions.undo(key)
            } else if holding == nil {
              tap(option, control: "o\(option.id)")
            }
          }
        }
      }
    }
  }

  private func tap(_ option: HomeOption, control: String) {
    if option.opens, option.id != "merge" {
      actions.open(subject, mac: mac)
    } else if option.confirm != nil {
      withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16)) { confirming = option.id }
    } else {
      start(option, control: control)
    }
  }

  /// Starts the hold on an option, a button or Dismiss; its words for the folded line come from the option.
  @discardableResult private func start(_ option: HomeOption, control: String, findings: [String]? = nil, present: String? = nil, past: String? = nil,
                                        endsSwipe: Bool = false) -> Bool
  {
    let look = HomeHold.look(option)
    let subject: HomeHold.Subject = switch source {
    case let .decision(item): .card(item.card)
    case let .pick(item): .pick(item.value)
    }
    return actions.hold(HomeHold(key: key, mac: mac.id, subject: subject, option: option.id, control: control, present: present ?? HomeHold.present(option),
                                 past: past ?? HomeHold.past(option, kind: card?.kind), icon: look.icon, hue: look.hue,
                                 text: option.id == "reply" ? memory.drafts[key] : nil, findings: findings, startedAt: .now), endsSwipe: endsSwipe)
  }

  // MARK: Footer

  @ViewBuilder private var footer: some View {
    let buttons = footerButtons
    VStack(spacing: 12) {
      if !buttons.isEmpty {
        HStack(spacing: 8) {
          ForEach(buttons, id: \.control) { button in
            FooterButton(button: button, hold: holding) {
              if holding?.control == button.control {
                actions.undo(key)
              } else if holding == nil {
                button.tap()
              }
            }
          }
        }
        if let hint = reviewHint {
          Text(hint).slateCaption().frame(maxWidth: .infinity)
        }
      }
      HStack(spacing: 4) {
        AskPill(placeholder: askPlaceholder, key: key) { words in
          memory.asking = HomeMemory.Asking(key: key, finding: nil, typed: words)
        }
        .dimmed(holding != nil)
        dismissButton
      }
      quietRow
    }
  }

  /// Question and Approval need an answer, so they have no ✕, nor does the user's own pull request, which only Later sets aside.
  private var dismissable: Bool {
    card.map { !$0.kind.timed && $0.dismiss != nil } ?? false
  }

  /// An item of the Mac's waiting queue: a person's ask, the user's own pull request, or what was assigned to them.
  private var queued: Bool {
    card?.group != nil
  }

  /// What a swipe does: what the ✕ does, or Tomorrow on a pick or a queued item with no ✕; never a card's own answer, post, merge or
  /// start. `go` takes whether a swipe ends with it, as VoiceOver's action doesn't, and returns whether its hold started.
  private var swipeAction: (label: String, icon: String, go: (Bool) -> Bool)? {
    if pick != nil {
      let tomorrow = HomeOption(id: "tomorrow", label: String(localized: "Tomorrow"), done: String(localized: "Tomorrow"), confirm: nil, opens: false)
      return (tomorrow.label, "sunrise", { start(tomorrow, control: HomeHold.swipe, present: String(localized: "Setting aside"), endsSwipe: $0) })
    }
    if !dismissable, let tomorrow = card?.later?.first(where: { $0.id == "later:tomorrow" })?.option {
      return (tomorrow.label, "sunrise", { start(tomorrow, control: HomeHold.swipe, endsSwipe: $0) })
    }
    guard dismissable, let dismiss = card?.dismiss else { return nil }
    return (dismiss.label, HomeHold.look(dismiss).icon, { start(dismiss, control: HomeHold.swipe, endsSwipe: $0) })
  }

  /// Either way, from 6 points in from the card's edge; never while the composer is in a card or while this card's action counts
  /// down.
  private var swipeGesture: SidewaysSwipe {
    SidewaysSwipe { start in
      // The pan sees touches beyond the card, so only one that starts on it, 6 points in from its edge, is the card's.
      guard holding == nil, memory.asking == nil, !leaving, start.x >= 6, CGRect(origin: .zero, size: size).contains(start) else { return false }
      memory.swipeMoved = true
      return true
    } changed: { dx in
      guard swipeAction != nil else {
        drag.x = (dx < 0 ? -1 : 1) * min(28, abs(dx) * 0.3)
        hint = true
        return
      }
      drag.x = dx
      let crossed = abs(dx) > width * 0.4
      if crossed != past {
        past = crossed
        if crossed {
          UIImpactFeedbackGenerator(style: .light).impactOccurred()
        }
      }
    } ended: { dx, _ in
      Task { @MainActor in
        try? await Task.sleep(for: .milliseconds(100))
        memory.swipeMoved = false
      }
      if abs(dx) > width * 0.4, let action = swipeAction {
        leave(action.go)
        return
      }
      withAnimation(.timingCurve(0.2, 1.4, 0.4, 1, duration: 0.26)) { drag.x = 0 }
      past = false
      Task { @MainActor in
        try? await Task.sleep(for: .seconds(1.2))
        if drag.x == 0 {
          withAnimation(.easeOut(duration: 0.16)) { hint = false }
        }
      }
    }
  }

  /// The card flies out the way it went, or fades with Reduce Motion; then its hold starts, once, and its row takes its place. If
  /// nothing started, the card comes back, as no row stands for it.
  private func leave(_ go: @escaping (Bool) -> Bool) {
    guard !leaving else { return }
    let end = {
      guard !go(true) else { return }
      past = false
      withAnimation(reduceMotion ? nil : .easeOut(duration: 0.2)) {
        leaving = false
        drag.x = 0
      }
    }
    if reduceMotion {
      withAnimation(.easeOut(duration: 0.16)) { leaving = true } completion: { end() }
    } else {
      withAnimation(.easeIn(duration: 0.22)) {
        leaving = true
        drag.x = (drag.x < 0 ? -1 : 1) * (width + 80)
      } completion: { end() }
    }
  }

  /// Dismiss, Got it or Mark read as an X beside the Ask pill; while it holds, Undo and the count.
  @ViewBuilder private var dismissButton: some View {
    if dismissable, let dismiss = card?.dismiss {
      let held = holding?.control == "dismiss"
      Button {
        if held {
          actions.undo(key)
        } else if holding == nil {
          start(dismiss, control: "dismiss")
        }
      } label: {
        if held, let hold = holding {
          HStack(spacing: 4) {
            DesignIcon("undo-2", size: 16)
            HoldCount(start: hold.startedAt)
          }
        } else {
          DesignIcon("x", size: 20).foregroundStyle(Slate.mutedForeground)
        }
      }
      .buttonStyle(SlateButtonStyle(kind: .ghost, icon: true))
      .padding(.trailing, held ? 0 : -12)
      .opacity(holding != nil && !held ? 0.4 : 1)
      .accessibilityLabel(held ? String(localized: "Undo \(dismiss.label)") : dismiss.label)
    }
  }

  private var askPlaceholder: String {
    if pick != nil {
      return String(localized: "Ask about this pick…")
    }
    switch card?.kind {
    case .question, .approval: return String(localized: "Ask about this decision…")
    case .review: return String(localized: "Ask about this review…")
    default: return String(localized: "Ask about this…")
    }
  }

  private var askSubject: String {
    subject.chipTitle.map { "\(subject.ref) · \($0)" } ?? pick.map { "\(subject.ref) · \($0.title)" } ?? subject.ref
  }

  private var reviewHint: String? {
    guard let card, card.options.contains(where: { $0.id == "postFindings" }) else { return nil }
    return memory.reviewCount(key: key, card: card) == 0 ? String(localized: "Add a finding to your review first") : nil
  }

  private var footerButtons: [FooterButton.Model] {
    if let pick {
      let less = HomeOption(id: "less", label: String(localized: "Less like this"), done: String(localized: "Fewer picks like this"), confirm: nil, opens: false)
      let tomorrow = HomeOption(id: "tomorrow", label: String(localized: "Tomorrow"), done: String(localized: "Tomorrow"), confirm: nil, opens: false)
      // The Mac offers Less like this only where it can learn from it.
      return (pick.less ? [FooterButton.Model(control: "bless", label: nil, icon: "thumbs-down", aria: less.label, kind: .icon) {
        start(less, control: "bless", present: String(localized: "Setting aside · fewer like this"))
      }] : []) + [
        FooterButton.Model(control: "btomorrow", label: tomorrow.label, icon: nil, aria: tomorrow.label, kind: .secondary) {
          start(tomorrow, control: "btomorrow", present: String(localized: "Setting aside"))
        },
        FooterButton.Model(control: "bprimary", label: pick.primary.label, icon: nil, aria: pick.primary.label, kind: .primary) {
          tap(pick.primary, control: "bprimary")
        },
      ]
    }
    guard let card else { return [] }
    var buttons: [FooterButton.Model] = []
    // An item of the waiting queue: Later, then its other steps, then its own step filled, last.
    if queued {
      if !(card.later ?? []).isEmpty {
        buttons.append(FooterButton.Model(control: "blater", label: String(localized: "Later"), icon: "alarm-clock", aria: String(localized: "Later"),
                                          kind: .secondary) { laterOpen = true })
      }
      for option in card.options.dropFirst() {
        buttons.append(FooterButton.Model(control: "o\(option.id)", label: option.label, icon: option.id == "startTask" ? "wrench" : nil, aria: option.label,
                                          kind: .secondary) { tap(option, control: "o\(option.id)") })
      }
      if let step = card.options.first {
        buttons.append(FooterButton.Model(control: "o\(step.id)", label: step.label, icon: nil, aria: step.label, kind: .primary) {
          tap(step, control: "o\(step.id)")
        })
      }
      return buttons
    }
    if let post = card.options.first(where: { $0.id == "postFindings" }) {
      let count = memory.reviewCount(key: key, card: card)
      for option in card.options where option.id != "postFindings" {
        buttons.append(FooterButton.Model(control: "o\(option.id)", label: option.label, icon: nil, aria: option.label, kind: .secondary) {
          start(option, control: "o\(option.id)")
        })
      }
      let words = count == 0 ? String(localized: "Post comments") : count == 1 ? String(localized: "Post 1 comment") : String(localized: "Post \(count) comments")
      buttons.append(FooterButton.Model(control: "opostFindings", label: words, icon: nil, aria: words, kind: .primary, disabled: count == 0) {
        start(post, control: "opostFindings", findings: memory.reviewLabels(key: key, card: card),
              present: count == 1 ? String(localized: "Posting 1 comment") : String(localized: "Posting \(count) comments"),
              past: count == 1 ? String(localized: "Posted 1 comment") : String(localized: "Posted \(count) comments"))
      })
      return buttons
    }
    if card.options.count == 1, let option = card.options.first {
      buttons.append(FooterButton.Model(control: "o\(option.id)", label: option.label, icon: nil, aria: option.label, kind: option.destructive ? .secondary : .primary) {
        tap(option, control: "o\(option.id)")
      })
    } else if card.options.isEmpty, card.kind == .draft {
      buttons.append(FooterButton.Model(control: "bopen", label: String(localized: "Open draft"), icon: nil, aria: String(localized: "Open draft"), kind: .primary) {
        actions.open(card.subject, mac: mac)
      })
    }
    return buttons
  }

  /// The quiet row: the review, the task's conversation or the pull request, when the card has one.
  @ViewBuilder private var quietRow: some View {
    if let link = quietLink {
      HStack(spacing: 0) {
        QuietButton(label: link.0, action: link.1).dimmed(holding != nil)
        Spacer(minLength: 0)
      }
      .padding(.horizontal, -16).padding(.top, -4).padding(.bottom, -8)
    }
  }

  /// The quiet row's link: the review, the task's conversation, or the pull request.
  private var quietLink: (String, () -> Void)? {
    // An item of the waiting queue opens from its key on line 1, as the design draws it.
    guard let card, !queued else { return nil }
    if card.kind == .review {
      return (String(localized: "Open review"), { actions.open(card.subject, mac: mac) })
    }
    if let task = card.taskID {
      return (String(localized: "View conversation"), { actions.openTask(task, mac: mac) })
    }
    if card.subject.kind == .pullRequest {
      return (String(localized: "Open PR"), { actions.open(card.subject, mac: mac) })
    }
    return nil
  }

  private func open(_ link: HomeSubject) {
    actions.open(link, mac: mac)
  }
}

extension HomeOption {
  /// Deny, Stop, Close and whatever asks first: never the footer's main button.
  var destructive: Bool {
    confirm != nil || ["deny", "stop", "close"].contains(id)
  }
}

extension HomeHold {
  /// What a held action says while it counts down: "Sending: Only the 4 recent tables", or the option's own verb.
  static func present(_ option: HomeOption) -> String {
    switch option.id {
    case "allowOnce", "allowShown", "allowForTask": String(localized: "Allowing")
    case "deny": String(localized: "Denying")
    case "dismiss": option.label == String(localized: "Mark read") ? String(localized: "Marking read")
      : option.label == String(localized: "Got it") ? String(localized: "Clearing") : String(localized: "Dismissing")
    case "tomorrow", "less": String(localized: "Setting aside")
    case "restart": String(localized: "Restarting")
    case "stop": String(localized: "Stopping")
    case "merge": String(localized: "Merging")
    default: option.id.hasPrefix("later:") ? String(localized: "Setting aside") : String(localized: "Sending: \(option.label)")
    }
  }

  /// The past tense the card folds into: the Mac's own words, or "Sent: …" for an answer.
  static func past(_ option: HomeOption, kind _: HomeCard.Kind?) -> String {
    if option.id.hasPrefix("choice.") {
      return String(localized: "Sent: \(option.label)")
    }
    return option.done
  }

  /// What a failed or waiting line calls the action: the work an option starts, which then "didn't start", or the option's own
  /// words in quotes.
  static func thing(_ option: String, label: String) -> (name: String, starts: Bool) {
    switch option {
    case "review", "rereview": (String(localized: "Review"), true)
    case "fixChecks", "fixFindings": (String(localized: "Fix"), true)
    case "startTask": (label == "Fix" ? String(localized: "Fix") : String(localized: "Task"), true)
    case "start": (String(localized: "Task"), true)
    default: ("“\(label)”", false)
    }
  }

  /// The folded line's tile: Got it and Mark read take a check, Dismiss an eye.
  static func look(_ option: HomeOption) -> (icon: String, hue: Hue) {
    if option.id == "less", option.label == String(localized: "Not interested") {
      return ("circle-minus", .grey)
    }
    return option.id == "dismiss" && option.label != String(localized: "Dismiss") ? ("check", .grey) : look(option.id)
  }

  /// The folded line's tile.
  static func look(_ option: String) -> (icon: String, hue: Hue) {
    switch option {
    case "allowOnce", "allowShown", "allowForTask": ("shield-check", .green)
    case "deny": ("shield-x", .red)
    case "dismiss": ("eye-off", .grey)
    case "tomorrow": ("sunrise", .grey)
    case "less": ("thumbs-down", .grey)
    case "stop": ("circle-stop", .grey)
    case "merge": ("git-merge", .purple)
    case "restart", "retry", "rerunChecks", "rerun": ("rotate-cw", .blue)
    case "postFindings": ("message-square", .green)
    case "markReady": ("check", .green)
    case "review", "rereview", "start", "startTask", "fixChecks", "fixFindings": ("play", .blue)
    default: option.hasPrefix("later:") ? ("alarm-clock", .grey) : option.hasPrefix("requestReview:") ? ("user-check", .green) : ("check", .green)
    }
  }
}

/// An option as a 44-point button: the recommended one filled, with "Recommended"; the rest outlined, and red waits for the confirm.
/// While it holds it keeps its label, counts down "Undo 5s" over a draining bar, and the others fade.
struct OptionRow: View {
  @Environment(\.dynamicTypeSize) private var typeSize
  let option: HomeOption
  let recommended: Bool
  let hold: HomeHold?
  let control: String
  let tap: () -> Void

  var body: some View {
    let holding = hold?.control == control
    // At the largest sizes what follows the label goes under it; side by side, words would break in two.
    let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 12))
    Button(action: tap) {
      layout {
        Text(option.label).frame(maxWidth: .infinity, alignment: .leading).multilineTextAlignment(.leading)
        if recommended, !holding {
          Text("Recommended").font(SlateText.caption.weight(.regular).font).opacity(0.8)
        }
        if holding, let hold {
          HStack(spacing: 4) {
            DesignIcon("undo-2", size: 16)
            Text("Undo")
            HoldCount(start: hold.startedAt)
          }
          .fixedSize()
        }
      }
      .padding(8)
    }
    .buttonStyle(SlateButtonStyle(kind: recommended ? .default : .outline, wide: true))
    .drains(from: holding ? hold?.startedAt : nil, over: HomeHold.holdFor, color: recommended ? Slate.primaryForeground : Slate.foreground)
    .opacity(hold != nil && !holding ? 0.4 : 1)
    .animation(.easeOut(duration: 0.16), value: hold?.control)
    .accessibilityLabel(holding ? String(localized: "Undo \(option.label)") : option.label + (recommended ? String(localized: ", recommended") : ""))
  }
}

/// A card's quiet text link, such as "View conversation".
struct QuietButton: View {
  let label: String
  let action: () -> Void

  var body: some View {
    Button(action: action) { Text(label).font(SlateText.muted.font).foregroundStyle(Slate.mutedForeground).multilineTextAlignment(.leading) }
      .buttonStyle(SlateButtonStyle(kind: .ghost))
  }
}

/// A footer button: 44 points high, equal widths in its row, the primary last and filled; the icon-only one 44 wide. While it holds
/// it counts down over a draining bar.
struct FooterButton: View {
  enum Kind { case primary, secondary, icon }

  struct Model {
    let control: String
    let label: String?
    let icon: String?
    let aria: String
    let kind: Kind
    var disabled = false
    let tap: () -> Void
  }

  let button: Model
  let hold: HomeHold?
  let tap: () -> Void

  var body: some View {
    let holding = hold?.control == button.control
    Button(action: tap) {
      HStack(spacing: 8) {
        if let icon = button.icon, !holding {
          DesignIcon(icon, size: 20).foregroundStyle(Slate.mutedForeground)
        }
        if let label = button.label {
          Text(label).lineLimit(2)
        }
        if holding, let hold {
          HStack(spacing: 4) {
            DesignIcon("undo-2", size: 16)
            HoldCount(start: hold.startedAt)
          }
        }
      }
      .padding(.vertical, 4)
    }
    .buttonStyle(SlateButtonStyle(kind: kind, wide: button.kind != .icon, icon: button.kind == .icon))
    .drains(from: holding ? hold?.startedAt : nil, over: HomeHold.holdFor, color: button.kind == .primary ? Slate.primaryForeground : Slate.foreground)
    .disabled(button.disabled)
    .opacity(hold != nil && !holding ? 0.4 : 1)
    .accessibilityLabel(holding ? String(localized: "Undo \(button.aria)") : button.aria)
  }

  private var kind: SlateButtonStyle.Kind {
    switch button.kind {
    case .primary: .default
    case .secondary: .outline
    case .icon: .ghost
    }
  }
}

/// What a card says of its item, `quiet` under a title. The person the words start with shows their face before their name, and so
/// does the agent whose card it is; an agent's question has its name over it.
struct CardWords: View {
  @Environment(AppStore.self) private var store
  let words: String
  let card: HomeCard?
  let mac: UUID
  let lines: Int
  let quiet: Bool

  var body: some View {
    // Its lines, whatever height it's offered.
    let text = Text(words).slateText(.muted).foregroundStyle(quiet ? Slate.mutedForeground : Slate.foreground).lineLimit(lines)
      .fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
    if card?.kind == .question, let who = card?.agent {
      Said(who: who, agent: store.tasks.first { $0.macID == mac && $0.id == card?.taskID }?.agent) { text }
    } else {
      HStack(alignment: .firstTextBaseline, spacing: 4) {
        Group {
          if let card, let by = card.by, words.lowercased().hasPrefix(by.lowercased()) {
            Avatar(repository: card.subject.repository, login: by, size: 16)
          } else if let who = card?.agent {
            BotFace(who: who, size: 16)
          }
        }
        .alignmentGuide(.firstTextBaseline) { $0[.bottom] - 3 }
        text
      }
    }
  }
}

/// Context as a 44-point row: chevron, "Context", a muted preview and Read; open, the full text, who asked, and the task's whole
/// conversation.
struct ContextRow: View {
  let card: HomeCard
  @Binding var open: Bool
  let conversation: (String) -> Void

  /// Whether the card has anything for its Context to open to.
  static func shows(_ card: HomeCard) -> Bool {
    !card.context.isEmpty || card.asked != nil || !(card.parts ?? []).isEmpty
  }

  /// What the folded row shows of it: the first line, or the first part's words.
  private var preview: String {
    card.context.first ?? card.asked ?? (card.parts ?? []).first.map { part in
      switch part.kind {
      case .quote: part.people.first.map { "\($0): \(part.text)" } ?? part.text
      // "Approved by sam", or "Checks: Pass".
      case .row: part.people.isEmpty ? [part.label, part.text].compactMap(\.self).filter { !$0.isEmpty }.joined(separator: ": ")
        : ([part.label].compactMap(\.self) + part.people).joined(separator: " ")
      case .commit: "\(part.label ?? "") \(part.text)"
      case .summary, .check: part.text
      }
    } ?? ""
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      Button { withAnimation(.easeOut(duration: 0.16)) { open.toggle() } } label: {
        HStack(spacing: 8) {
          DesignIcon("chevron-right", size: 16).foregroundStyle(Slate.mutedForeground).rotationEffect(.degrees(open ? 90 : 0))
          Text("Context").font(SlateText.ui.font).fixedSize()
          Text(open ? "" : preview).foregroundStyle(Slate.mutedForeground).lineLimit(1).truncationMode(.tail)
            .frame(maxWidth: .infinity, alignment: .leading)
          Text(open ? String(localized: "Hide") : String(localized: "Read")).font(SlateText.ui.font).fixedSize()
        }
        .slateText(.muted).foregroundStyle(Slate.foreground)
        .frame(minHeight: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityValue(open ? String(localized: "Expanded") : String(localized: "Collapsed"))
      if open {
        VStack(alignment: .leading, spacing: 8) {
          // Every line it needs, whatever height it's offered: Context says what the work is, so it is never cut.
          ForEach(Array(card.context.enumerated()), id: \.offset) { _, line in
            Text(line).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
          }
          ForEach(Array((card.parts ?? []).enumerated()), id: \.offset) { _, part in
            ContextPart(part: part, repository: card.subject.repository)
          }
          if let asked = card.asked {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
              Text("Asked by").frame(width: 84, alignment: .leading)
              Text(asked).foregroundStyle(Slate.foreground).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
            }
          }
          if let task = card.taskID {
            Button { conversation(task) } label: {
              HStack(spacing: 4) {
                Text("Full conversation")
                DesignIcon("chevron-right", size: 16)
              }
            }
            .buttonStyle(SlateButtonStyle(kind: .ghost))
            .padding(.horizontal, -16).padding(.vertical, -8)
          }
        }
        .slateText(.muted).foregroundStyle(Slate.mutedForeground)
        .padding(.leading, 24).padding(.bottom, 4)
      }
    }
  }
}

/// A queue card's frame: Slate's card, unclipped so its controls keep their shadows. Its line turns dark while it is `lit`: a pick
/// that just took the head, or a card a notification just opened.
struct QueueCardFrame: ViewModifier {
  let lit: Bool

  func body(content: Content) -> some View {
    let shape = RoundedRectangle(cornerRadius: Slate.cardRadius)
    content
      .padding(16)
      .frame(maxWidth: .infinity, alignment: .leading)
      .background { shape.fill(Slate.card).shadow(color: .black.opacity(0.1), radius: 1.5, y: 1) }
      .overlay { shape.strokeBorder(lit ? Slate.foreground : Slate.border, lineWidth: 1) }
      .accessibilityElement(children: .contain)
  }
}

extension View {
  /// Every other control fades to 40 % and stops responding while an action holds.
  func dimmed(_ on: Bool) -> some View {
    opacity(on ? 0.4 : 1).allowsHitTesting(!on).animation(.easeOut(duration: 0.16), value: on)
  }
}

/// What a swiped card leaves behind on both sides: a 44-point tile with the action's icon and its name under it, soft until the
/// threshold, then filled with ink.
struct SwipeTiles: View {
  let label: String
  let icon: String
  let past: Bool

  var body: some View {
    HStack {
      tile
      Spacer(minLength: 0)
      tile
    }
    .padding(.horizontal, 16)
    .animation(.easeOut(duration: 0.12), value: past)
    .accessibilityHidden(true)
  }

  private var tile: some View {
    VStack(spacing: 4) {
      DesignIcon(icon, size: 20).foregroundStyle(past ? Slate.primaryForeground : Slate.secondaryForeground)
        .frame(width: 44, height: 44).background(past ? Slate.primary : Slate.secondary, in: RoundedRectangle(cornerRadius: Slate.controlRadius))
      Text(label).slateCaption().lineLimit(1).fixedSize()
    }
  }
}

/// A drafted reply under Context: "Draft reply" with Edit, which puts the words in the card's composer, then the words its option
/// posts.
struct DraftBox: View {
  let text: String
  let edit: () -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      HStack(spacing: 8) {
        DesignIcon("pen-line", size: 12)
        Text("Draft reply").frame(maxWidth: .infinity, alignment: .leading)
        Button("Edit", action: edit).buttonStyle(SlateButtonStyle(kind: .ghost))
          .accessibilityLabel(String(localized: "Edit the reply"))
      }
      .slateCaption()
      Text(text).slateText(.muted).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(EdgeInsets(top: 0, leading: 12, bottom: 12, trailing: 4))
    .slateInset()
  }
}

/// A card's sideways drag, read only where the card moves.
@MainActor @Observable final class SwipeDrag {
  var x: CGFloat

  init(x: CGFloat) {
    self.x = x
  }
}

/// Moves and tilts a card as it is dragged, with its swipe's action behind it. Only this runs for each frame of a swipe: when the
/// card read the drag itself, every frame ran the whole card again, about 100 ms on the phone for the first.
struct SwipeMotion: ViewModifier {
  let drag: SwipeDrag
  let tiles: (label: String, icon: String)?
  let past: Bool
  let leaving: Bool
  let reduceMotion: Bool

  func body(content: Content) -> some View {
    content
      .offset(x: drag.x)
      .rotationEffect(.degrees(reduceMotion ? 0 : leaving ? (drag.x < 0 ? -6 : 6) : drag.x * 0.02))
      .opacity(leaving && reduceMotion ? 0 : 1)
      .background {
        // Always there, shown once the card moves: bringing them in on the first frame placed all of the card's parts again.
        if let tiles {
          SwipeTiles(label: tiles.label, icon: tiles.icon, past: past).opacity(drag.x != 0 ? 1 : 0)
        }
      }
  }
}
