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
  var showsMac = false
  let actions: HomeActions
  @State private var contextOpen = false
  /// The pull request's description is open under its facts row.
  @State private var pullOpen = false
  /// The pull request's whole description is open in its sheet.
  @State private var pullSheet = false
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

  init(source: Source, fresh: Bool = false, showsMac: Bool = false, actions: HomeActions, confirming: String? = nil, contextOpen: Bool = false,
       pullOpen: Bool = false, drag: SwipeDrag? = nil)
  {
    self.source = source
    self.fresh = fresh
    self.showsMac = showsMac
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
        Text("Answer to move on").shFont(13, 18, relativeTo: .footnote).foregroundStyle(Hue.amber.color)
          .padding(.horizontal, 12).frame(height: 28).background(SH.color(0xFBF3DF, 0x3D3524), in: Capsule())
          .transition(.opacity)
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
  }

  private var cardBody: some View {
    VStack(alignment: .leading, spacing: 8) {
      lineOne
      texts
      LinkChips(links: card?.links ?? pick?.links ?? []) { open($0) }
      if let card, card.command != nil || !facts(card).isEmpty {
        VStack(alignment: .leading, spacing: 6) {
          if let command = card.command {
            CommandBox(command: command, open: $commandOpen).dimmed(holding != nil)
          }
          if !facts(card).isEmpty {
            FlowRow(spacing: 6, lineSpacing: 6) {
              ForEach(facts(card), id: \.self) { FactChip(fact: $0) }
            }
          }
        }
      }
      if let card, !card.findings.isEmpty {
        FindingsList(card: card, key: key, mac: mac, actions: actions)
      }
      if let card, pull(card) != nil || !card.context.isEmpty || card.asked != nil {
        // Two 44-point rows, one under the other.
        VStack(alignment: .leading, spacing: 0) {
          if let pull = pull(card) {
            PullFacts(subject: card.subject, pull: pull, mac: mac, open: $pullOpen) { pullSheet = true }
          }
          if !card.context.isEmpty || card.asked != nil {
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
      if let card, card.options.count > 1, memory.asking?.key != key {
        options(card)
      }
      CardThreadView(key: key, mac: mac, workspaceID: subject.workspaceID, thread: card?.thread ?? pick?.thread, subject: askSubject,
                     placeholder: askPlaceholder, quick: pick != nil, draftTo: card?.draft == nil ? nil : subject, actions: actions)
      if memory.asking?.key != key {
        footer
      }
    }
    .modifier(QueueCardFrame(asking: memory.asking?.key == key, stuck: card?.kind == .stuck, fresh: fresh, highlighted: lit))
    .sheet(isPresented: $pullSheet) {
      if let card, let pull = pull(card) {
        PullDescriptionSheet(card: card, pull: pull, mac: mac) { actions.open(card.subject, mac: mac) } choose: { tap($0, control: "o\($0.id)") }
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
    LineOne(spacing: 6, lineSpacing: 4, subjectBasis: 60) {
      HStack(spacing: 6) {
        if let card {
          KindDot(label: card.kind.label, icon: card.kind.icon, hue: card.kind.hue)
        } else if let pick {
          KindDot(label: pick.reason.label, icon: pick.reason.icon, hue: pick.reason.hue)
          if pick.upNext || fresh {
            KindDot(label: String(localized: "Up next"), icon: "corner-down-right", hue: .accent)
          }
        }
      }
      .fixedSize()
      SubjectKey(subject: subject) { actions.open(subject, mac: mac) }
      if let size = pick?.size {
        SizeBox(size: size)
      }
      if let card, card.kind.timed, let deadline = card.deadline {
        TimerRing(deadline: Date(milliseconds: deadline))
      } else if let since = card?.since ?? pick?.since {
        Text(Feed.waited(Date(milliseconds: since))).shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2).monospacedDigit().fixedSize()
      }
      if showsMac {
        Text(mac.name).shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2).lineLimit(1).fixedSize()
      }
    }
    .frame(minHeight: 24)
  }

  /// The title and verdict, read as one, with the swipe's action for VoiceOver.
  private var texts: some View {
    VStack(alignment: .leading, spacing: 8) {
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
      Text(title).shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg)
        .lineLimit(typeSize.isAccessibilitySize ? 4 : 2)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    let verdict = card?.verdict ?? pick?.why ?? ""
    if !verdict.isEmpty {
      Text(verdict).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(title == nil ? SH.fg : HomeInk.verdictUnderTitle)
        .lineLimit(pick != nil ? 1 : typeSize.isAccessibilitySize ? 4 : 2)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
  }

  // MARK: Options

  private func options(_ card: HomeCard) -> some View {
    VStack(spacing: 6) {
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
    VStack(spacing: 6) {
      if !buttons.isEmpty {
        HStack(spacing: 6) {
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
          Text(hint).shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2).frame(maxWidth: .infinity)
        }
      }
      HStack(spacing: 2) {
        AskPill(placeholder: askPlaceholder, key: key) { words in
          memory.asking = HomeMemory.Asking(key: key, finding: nil, typed: words)
        }
        .dimmed(holding != nil)
        dismissButton
      }
      quietRow
    }
  }

  /// Question and Approval need an answer, so they have no ✕.
  private var dismissable: Bool {
    card.map { !$0.kind.timed } ?? false
  }

  /// What a swipe does: what the ✕ does, or a pick's Tomorrow; never a card's own answer, post, merge or start. `go` takes whether a
  /// swipe ends with it, as VoiceOver's action doesn't, and returns whether its hold started.
  private var swipeAction: (label: String, icon: String, go: (Bool) -> Bool)? {
    if pick != nil {
      let tomorrow = HomeOption(id: "tomorrow", label: String(localized: "Tomorrow"), done: String(localized: "Tomorrow"), confirm: nil, opens: false)
      return (tomorrow.label, "sunrise", { start(tomorrow, control: HomeHold.swipe, present: String(localized: "Setting aside"), endsSwipe: $0) })
    }
    guard dismissable, let card else { return nil }
    return (card.dismiss.label, HomeHold.look(card.dismiss).icon, { start(card.dismiss, control: HomeHold.swipe, endsSwipe: $0) })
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
    if dismissable, let card {
      let held = holding?.control == "dismiss"
      Button {
        if held {
          actions.undo(key)
        } else if holding == nil {
          start(card.dismiss, control: "dismiss")
        }
      } label: {
        Group {
          if held, let hold = holding {
            HStack(spacing: 3) {
              DesignIcon("undo-2", size: 15)
              HoldCount(start: hold.startedAt)
            }
            .shFont(13, 17, relativeTo: .footnote).monospacedDigit()
          } else {
            DesignIcon("x", size: 19)
          }
        }
        .foregroundStyle(SH.fg2).padding(.horizontal, 6).frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
      }
      .padding(.trailing, -6)
      .buttonStyle(.plain)
      .opacity(holding != nil && !held ? 0.4 : 1)
      .accessibilityLabel(held ? String(localized: "Undo \(card.dismiss.label)") : card.dismiss.label)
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
      buttons.append(FooterButton.Model(control: "o\(option.id)", label: option.label, icon: nil, aria: option.label, kind: option.destructive ? .destructive : .primary) {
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
        Button(action: link.1) {
          Text(link.0).shFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2).padding(.horizontal, 8).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .dimmed(holding != nil)
        Spacer(minLength: 0)
      }
      .padding(.horizontal, -8).padding(.top, -2).padding(.bottom, -4)
    }
  }

  /// The quiet row's link: the review, the task's conversation, or the pull request.
  private var quietLink: (String, () -> Void)? {
    guard let card else { return nil }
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
  /// Deny, Stop and Close read in red and ask first.
  var destructive: Bool {
    confirm != nil || ["deny", "stop", "close"].contains(id)
  }
}

extension HomeHold {
  /// What a held action says while it counts down: "Sending: Only the 4 recent tables", or the option's own verb.
  static func present(_ option: HomeOption) -> String {
    switch option.id {
    case "allowOnce", "allowForTask": String(localized: "Allowing")
    case "deny": String(localized: "Denying")
    case "dismiss": option.label == String(localized: "Mark read") ? String(localized: "Marking read")
      : option.label == String(localized: "Got it") ? String(localized: "Clearing") : String(localized: "Dismissing")
    case "tomorrow": String(localized: "Setting aside")
    case "restart": String(localized: "Restarting")
    case "stop": String(localized: "Stopping")
    case "merge": String(localized: "Merging")
    default: String(localized: "Sending: \(option.label)")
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
    option.id == "dismiss" && option.label != String(localized: "Dismiss") ? ("check", .grey) : look(option.id)
  }

  /// The folded line's tile.
  static func look(_ option: String) -> (icon: String, hue: Hue) {
    switch option {
    case "allowOnce", "allowForTask": ("shield-check", .green)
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
    default: option.hasPrefix("requestReview:") ? ("user-check", .green) : ("check", .green)
    }
  }
}

/// An option as a 44-point row: the first, recommended, in ink with "Recommended"; a destructive one in red. While it holds it keeps
/// its label, counts down "Undo 5s" over a draining blue bar, and the others fade.
struct OptionRow: View {
  let option: HomeOption
  let recommended: Bool
  let hold: HomeHold?
  let control: String
  let tap: () -> Void

  var body: some View {
    let holding = hold?.control == control
    Button(action: tap) {
      HStack(spacing: 10) {
        Text(option.label).frame(maxWidth: .infinity, alignment: .leading).multilineTextAlignment(.leading)
        if recommended, !holding {
          Text("Recommended").shFont(12.5, 16, relativeTo: .caption).foregroundStyle(SH.color(0xC9CFD6, 0x4B525C))
        }
        if holding, let hold {
          HStack(spacing: 4) {
            DesignIcon("undo-2", size: 15)
            Text("Undo")
            HoldCount(start: hold.startedAt)
          }
          .shFont(14, 18, relativeTo: .subheadline).monospacedDigit()
        }
      }
      .shFont(15, 20, weight: .medium, relativeTo: .subheadline)
      .foregroundStyle(recommended ? SH.inverse : option.destructive ? Hue.red.color : SH.fg)
      .padding(.horizontal, 14).padding(.vertical, 8)
      .frame(maxWidth: .infinity, minHeight: 44)
      .background(recommended ? SH.fg : .clear, in: RoundedRectangle(cornerRadius: 12))
      .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(recommended ? .clear : SH.line, lineWidth: 1) }
      .overlay(alignment: .bottom) {
        if holding, let hold {
          DrainBar(start: hold.startedAt, duration: HomeHold.holdFor, color: Hue.blue.color)
        }
      }
      .clipShape(RoundedRectangle(cornerRadius: 12))
      .contentShape(RoundedRectangle(cornerRadius: 12))
    }
    .buttonStyle(.plain)
    .opacity(hold != nil && !holding ? 0.4 : 1)
    .animation(.easeOut(duration: 0.16), value: hold?.control)
    .accessibilityLabel(holding ? String(localized: "Undo \(option.label)") : option.label + (recommended ? String(localized: ", recommended") : ""))
  }
}

/// A footer button: 44 points high, equal widths in its row, the primary last in ink; the icon-only one 44 wide. While it holds it
/// counts down over a draining bar.
struct FooterButton: View {
  enum Kind { case primary, secondary, destructive, icon }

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
      HStack(spacing: 6) {
        if let icon = button.icon, !holding {
          DesignIcon(icon, size: 17)
        }
        if let label = button.label {
          Text(label).lineLimit(2).multilineTextAlignment(.center)
        }
        if holding, let hold {
          HStack(spacing: 3) {
            DesignIcon("undo-2", size: 14)
            HoldCount(start: hold.startedAt)
          }
          .monospacedDigit()
        }
      }
      .shFont(15, 20, weight: .medium, relativeTo: .subheadline)
      .foregroundStyle(foreground)
      .padding(.horizontal, button.kind == .icon ? 0 : 12)
      .frame(maxWidth: button.kind == .icon ? 44 : .infinity, minHeight: 44)
      .frame(width: button.kind == .icon ? 44 : nil)
      .background(button.kind == .primary ? SH.fg : .clear, in: Capsule())
      .overlay { Capsule().strokeBorder(button.kind == .secondary || button.kind == .destructive ? SH.line : .clear, lineWidth: 1) }
      .overlay(alignment: .bottom) {
        if holding, let hold {
          DrainBar(start: hold.startedAt, duration: HomeHold.holdFor, color: Hue.blue.color)
        }
      }
      .clipShape(Capsule())
      .contentShape(Capsule())
    }
    .buttonStyle(.plain)
    .disabled(button.disabled)
    .opacity(button.disabled || hold != nil && !holding ? 0.4 : 1)
    .accessibilityLabel(holding ? String(localized: "Undo \(button.aria)") : button.aria)
  }

  private var foreground: Color {
    switch button.kind {
    case .primary: SH.inverse
    case .secondary: SH.fg
    case .destructive: Hue.red.color
    case .icon: SH.fg2
    }
  }
}

/// Context as a 44-point row: chevron, "Context", a muted preview and Read; open, the full text, who asked, and the task's whole
/// conversation.
struct ContextRow: View {
  let card: HomeCard
  @Binding var open: Bool
  let conversation: (String) -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      Button { withAnimation(.easeOut(duration: 0.16)) { open.toggle() } } label: {
        HStack(spacing: 6) {
          DesignIcon("chevron-right", size: 15).foregroundStyle(SH.fg2).rotationEffect(.degrees(open ? 90 : 0))
          Text("Context").fontWeight(.medium).foregroundStyle(SH.fg).fixedSize()
          Text(open ? "" : card.context.first ?? card.asked ?? "").foregroundStyle(SH.fg2).lineLimit(1).truncationMode(.tail)
            .frame(maxWidth: .infinity, alignment: .leading)
          Text(open ? String(localized: "Hide") : String(localized: "Read")).fontWeight(.medium).foregroundStyle(SH.brandText).fixedSize()
        }
        .shFont(14, 18, relativeTo: .subheadline)
        .padding(.horizontal, 6).frame(minHeight: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityValue(open ? String(localized: "Expanded") : String(localized: "Collapsed"))
      if open {
        VStack(alignment: .leading, spacing: 8) {
          ForEach(Array(card.context.enumerated()), id: \.offset) { _, line in
            Text(line).shFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading)
          }
          if let asked = card.asked {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
              Text("Asked by").foregroundStyle(SH.fg2).frame(width: 84, alignment: .leading)
              Text(asked).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading)
            }
            .shFont(14, 19, relativeTo: .subheadline)
          }
          if let task = card.taskID {
            Button { conversation(task) } label: {
              HStack(spacing: 2) {
                Text("Full conversation")
                DesignIcon("chevron-right", size: 14)
              }
              .shFont(14, 18, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.brandText)
              .padding(.horizontal, 4).frame(minHeight: 44).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.horizontal, -4).padding(.top, -6).padding(.bottom, -8)
          }
        }
        .padding(.leading, 27).padding(.trailing, 6).padding(.bottom, 4)
      }
    }
    .padding(.horizontal, -6)
  }
}

/// A queue card's frame: radius 18 and 12 points in, a 1-point line that turns the link colour while the composer sits in it, the
/// amber wash of a stuck task, and the accent tint of a pick that just took the head.
struct QueueCardFrame: ViewModifier {
  var asking = false
  var stuck = false
  var fresh = false
  var highlighted = false
  var working = false
  var failed = false

  func body(content: Content) -> some View {
    content
      .padding(12)
      .frame(maxWidth: .infinity, alignment: .leading)
      .background(background, in: RoundedRectangle(cornerRadius: 18))
      .overlay {
        RoundedRectangle(cornerRadius: 18).strokeBorder(asking ? SH.brandText : working ? HomeInk.workingLine : SH.line, lineWidth: asking ? 1.5 : 1)
      }
      .background {
        if fresh || highlighted {
          RoundedRectangle(cornerRadius: 18).stroke(Color(red: 124 / 255, green: 58 / 255, blue: 237 / 255).opacity(0.14), lineWidth: 8)
        } else {
          RoundedRectangle(cornerRadius: 18).fill(SH.surface).shadow(color: .black.opacity(0.05), radius: 1.5, y: 1)
        }
      }
      .accessibilityElement(children: .contain)
  }

  private var background: Color {
    if failed {
      return Hue.red.tint(0.06)
    }
    if working {
      return HomeInk.working
    }
    if stuck {
      return HomeInk.stuckCard
    }
    if fresh || highlighted {
      return Hue.accent.tint(0.07)
    }
    return SH.surface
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
    VStack(spacing: 5) {
      DesignIcon(icon, size: 20).foregroundStyle(past ? SH.inverse : SH.fg2)
        .frame(width: 44, height: 44).background(past ? SH.fg : SH.pill, in: RoundedRectangle(cornerRadius: 13))
      Text(label).shFont(13, 16, relativeTo: .footnote).foregroundStyle(SH.fg2).lineLimit(1).fixedSize()
    }
  }
}

/// A drafted reply under Context: "Draft reply" with Edit, which puts the words in the card's composer, then the words its option
/// posts.
struct DraftBox: View {
  let text: String
  let edit: () -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: 2) {
      HStack(spacing: 6) {
        DesignIcon("pen-line", size: 13)
        Text("Draft reply").frame(maxWidth: .infinity, alignment: .leading)
        Button(action: edit) {
          Text("Edit").shFont(14, 18, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.brandText)
            .padding(.horizontal, 10).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(String(localized: "Edit the reply"))
      }
      .shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
      Text(text).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(.leading, 12).padding(.trailing, 4).padding(.top, 2).padding(.bottom, 8)
    .background(SH.raised, in: RoundedRectangle(cornerRadius: 12))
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
