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

/// The one card base Decide and Today draw: line 1 (kind, the subject's link, size, the clock or the wait), the title and verdict,
/// the linked items, the facts, Context, the options, and a footer of three rows (buttons, Ask, quiet links). Every action holds 5 s
/// on its own control with Undo before it leaves the phone.
struct QueueCard: View {
  enum Source {
    case decision(HomeModel.Card)
    case pick(HomeModel.Item<HomePick>)
  }

  @Environment(HomeMemory.self) private var memory
  @Environment(\.dynamicTypeSize) private var typeSize
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let source: Source
  var fresh = false
  var showsMac = false
  let actions: HomeActions
  @State private var contextOpen = false
  @State private var commandOpen = false
  @State private var confirming: String?
  @State private var lit = false

  init(source: Source, fresh: Bool = false, showsMac: Bool = false, actions: HomeActions, confirming: String? = nil) {
    self.source = source
    self.fresh = fresh
    self.showsMac = showsMac
    self.actions = actions
    _confirming = State(initialValue: confirming)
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
    VStack(alignment: .leading, spacing: 8) {
      lineOne
      texts
      LinkChips(links: card?.links ?? pick?.links ?? []) { open($0) }
      if let card, card.command != nil || !card.facts.isEmpty {
        VStack(alignment: .leading, spacing: 6) {
          if let command = card.command {
            CommandBox(command: command, open: $commandOpen).dimmed(holding != nil)
          }
          if !card.facts.isEmpty {
            FlowRow(spacing: 6, lineSpacing: 6) {
              ForEach(card.facts, id: \.self) { FactChip(fact: $0) }
            }
          }
        }
      }
      if let card, !card.findings.isEmpty {
        FindingsList(card: card, key: key, mac: mac, actions: actions)
      }
      if let card, !card.context.isEmpty || card.asked != nil {
        ContextRow(card: card, open: $contextOpen) { task in actions.openTask(task, mac: mac) }
          .dimmed(holding != nil)
      }
      if let card, card.options.count > 1, memory.asking?.key != key {
        options(card)
      }
      CardThreadView(key: key, mac: mac, thread: card?.thread ?? pick?.thread, subject: askSubject, placeholder: askPlaceholder, quick: pick != nil,
                     actions: actions)
      if memory.asking?.key != key {
        footer
      }
    }
    .modifier(QueueCardFrame(asking: memory.asking?.key == key, stuck: card?.kind == .stuck, fresh: fresh, highlighted: lit))
    .task(id: memory.highlighted == key) {
      guard memory.highlighted == key else { return }
      lit = true
      do { try await Task.sleep(for: .seconds(2)) } catch { return }
      guard !memory.frozen else { return }
      withAnimation(reduceMotion ? nil : .easeOut(duration: 0.4)) { lit = false }
      memory.highlighted = nil
    }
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
        Text(Feed.waited(Date(milliseconds: since))).bqFont(13, 17, relativeTo: .footnote).foregroundStyle(BQ.fg2).monospacedDigit().fixedSize()
      }
      if showsMac {
        Text(mac.name).bqFont(13, 17, relativeTo: .footnote).foregroundStyle(BQ.fg2).lineLimit(1).fixedSize()
      }
    }
    .frame(minHeight: 24)
  }

  @ViewBuilder private var texts: some View {
    let title = subject.chipTitle ?? pick.map(\.title).flatMap { subject.kind == .task ? nil : $0 }
    if let title {
      Text(title).bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg)
        .lineLimit(typeSize.isAccessibilitySize ? 4 : 2)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    let verdict = card?.verdict ?? pick?.why ?? ""
    if !verdict.isEmpty {
      Text(verdict).bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(title == nil ? BQ.fg : HomeInk.verdictUnderTitle)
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
          OptionRow(option: option, recommended: index == 0, hold: holding, control: "o\(option.id)") {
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
  private func start(_ option: HomeOption, control: String, findings: [String]? = nil, present: String? = nil, past: String? = nil) {
    let look = HomeHold.look(option.id)
    let subject: HomeHold.Subject = switch source {
    case let .decision(item): .card(item.card)
    case let .pick(item): .pick(item.value)
    }
    actions.hold(HomeHold(key: key, mac: mac.id, subject: subject, option: option.id, control: control, present: present ?? HomeHold.present(option),
                          past: past ?? HomeHold.past(option, kind: card?.kind), icon: look.icon, hue: look.hue, text: nil, findings: findings, startedAt: .now))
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
          Text(hint).bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).frame(maxWidth: .infinity)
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

  private var dismissable: Bool {
    card.map { $0.kind != .approval && $0.kind != .fyi } ?? false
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
              DesignIcon("undo-2", size: 14)
              HoldCount(start: hold.startedAt)
            }
            .bqFont(14, 18, relativeTo: .subheadline).monospacedDigit()
          } else {
            DesignIcon("x", size: 18)
          }
        }
        .foregroundStyle(BQ.fg2).frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
      }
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
    } else if card.options.isEmpty, card.kind == .fyi {
      buttons.append(FooterButton.Model(control: "dismiss", label: card.dismiss.label, icon: nil, aria: card.dismiss.label, kind: .primary) {
        start(card.dismiss, control: "dismiss")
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
          Text(link.0).bqFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2).padding(.horizontal, 8).frame(minHeight: 44).contentShape(Rectangle())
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
    case "dismiss": option.label == String(localized: "Mark read") ? String(localized: "Marking read") : String(localized: "Dismissing")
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
          Text("Recommended").bqFont(12.5, 16, relativeTo: .caption).foregroundStyle(BQ.color(0xC9CFD6, 0x4B525C))
        }
        if holding, let hold {
          HStack(spacing: 4) {
            DesignIcon("undo-2", size: 15)
            Text("Undo")
            HoldCount(start: hold.startedAt)
          }
          .bqFont(14, 18, relativeTo: .subheadline).monospacedDigit()
        }
      }
      .bqFont(15, 20, weight: .medium, relativeTo: .subheadline)
      .foregroundStyle(recommended ? BQ.inverse : option.destructive ? Hue.red.color : BQ.fg)
      .padding(.horizontal, 14).padding(.vertical, 8)
      .frame(maxWidth: .infinity, minHeight: 44)
      .background(recommended ? BQ.fg : .clear, in: RoundedRectangle(cornerRadius: 12))
      .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(recommended ? .clear : BQ.line, lineWidth: 1) }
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
      .bqFont(15, 20, weight: .medium, relativeTo: .subheadline)
      .foregroundStyle(foreground)
      .padding(.horizontal, button.kind == .icon ? 0 : 12)
      .frame(maxWidth: button.kind == .icon ? 44 : .infinity, minHeight: 44)
      .frame(width: button.kind == .icon ? 44 : nil)
      .background(button.kind == .primary ? BQ.fg : .clear, in: Capsule())
      .overlay { Capsule().strokeBorder(button.kind == .secondary || button.kind == .destructive ? BQ.line : .clear, lineWidth: 1) }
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
    case .primary: BQ.inverse
    case .secondary: BQ.fg
    case .destructive: Hue.red.color
    case .icon: BQ.fg2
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
          DesignIcon("chevron-right", size: 15).foregroundStyle(BQ.fg2).rotationEffect(.degrees(open ? 90 : 0))
          Text("Context").fontWeight(.medium).foregroundStyle(BQ.fg).fixedSize()
          Text(open ? "" : card.context.first ?? card.asked ?? "").foregroundStyle(BQ.fg2).lineLimit(1).truncationMode(.tail)
            .frame(maxWidth: .infinity, alignment: .leading)
          Text(open ? String(localized: "Hide") : String(localized: "Read")).fontWeight(.medium).foregroundStyle(BQ.brandText).fixedSize()
        }
        .bqFont(14, 18, relativeTo: .subheadline)
        .padding(.horizontal, 6).frame(minHeight: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityValue(open ? String(localized: "Expanded") : String(localized: "Collapsed"))
      if open {
        VStack(alignment: .leading, spacing: 8) {
          ForEach(Array(card.context.enumerated()), id: \.offset) { _, line in
            Text(line).bqFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
          }
          if let asked = card.asked {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
              Text("Asked by").foregroundStyle(BQ.fg2).frame(width: 84, alignment: .leading)
              Text(asked).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
            }
            .bqFont(14, 19, relativeTo: .subheadline)
          }
          if let task = card.taskID {
            Button { conversation(task) } label: {
              HStack(spacing: 2) {
                Text("Full conversation")
                DesignIcon("chevron-right", size: 14)
              }
              .bqFont(14, 18, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.brandText)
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
        RoundedRectangle(cornerRadius: 18).strokeBorder(asking ? BQ.brandText : working ? HomeInk.workingLine : BQ.line, lineWidth: asking ? 1.5 : 1)
      }
      .background {
        if fresh || highlighted {
          RoundedRectangle(cornerRadius: 18).stroke(Color(red: 124 / 255, green: 58 / 255, blue: 237 / 255).opacity(0.14), lineWidth: 8)
        } else {
          RoundedRectangle(cornerRadius: 18).fill(BQ.surface).shadow(color: .black.opacity(0.05), radius: 1.5, y: 1)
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
    return BQ.surface
  }
}

extension View {
  /// Every other control fades to 40 % and stops responding while an action holds.
  func dimmed(_ on: Bool) -> some View {
    opacity(on ? 0.4 : 1).allowsHitTesting(!on).animation(.easeOut(duration: 0.16), value: on)
  }
}
