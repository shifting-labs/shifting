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

/// A card once its action left the phone, folded into one 44-point line: the outcome's tile, its past tense, the verdict and key,
/// "just now", a dashed line and a grey bar draining 10 s. A swiped card folds at once and counts down here first, with Undo and a
/// blue bar draining 5 s. Through iCloud it first says where the tap is and how long that usually
/// takes, and drains from delivery. A tap opens what it was. A send that waits on an asleep or offline Mac, or that failed, is a
/// card instead: what didn't happen, why, its subject as a row that opens it, and Cancel, Dismiss, or Retry and a ✕ (see `Remedy`).
struct FoldedRow: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(HomeMemory.self) private var memory
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.dynamicTypeSize) private var typeSize
  let line: FoldedLine
  let actions: HomeActions
  /// Moves on when a tap has been in iCloud long enough to call it slow.
  @State private var now = Date.now

  var body: some View {
    let look = look
    Group {
      if let headline = look.headline {
        problem(look, headline: headline).padding(.horizontal, 12).padding(.top, 10).padding(.bottom, 12)
      } else {
        row(look).padding(.horizontal, 10).padding(.vertical, 2)
      }
    }
    .background(look.wash, in: RoundedRectangle(cornerRadius: 18))
    .overlay {
      RoundedRectangle(cornerRadius: 18).strokeBorder(SH.line, style: look.dashed ? StrokeStyle(lineWidth: 1.5, dash: [5, 4]) : StrokeStyle(lineWidth: 1))
    }
    .overlay(alignment: .bottom) {
      if case let .held(hold, phase) = line, case let .lingering(at) = hold.phase, !hold.open, look.bar, phase == .idle || isSending(phase) {
        DrainBar(start: at, duration: HomeHold.lingerFor, color: SH.fg3)
      } else if look.undo, case let .held(hold, _) = line {
        DrainBar(start: hold.startedAt, duration: HomeHold.holdFor, color: Hue.blue.color)
      }
    }
    .clipShape(RoundedRectangle(cornerRadius: 18))
    .transition(reduceMotion ? .identity : .opacity)
    .task(id: slowAt) {
      guard let slowAt, slowAt > .now else { return }
      try? await Task.sleep(for: .seconds(slowAt.timeIntervalSinceNow))
      now = .now
    }
    .task(id: deliveredAt) {
      if case let .held(hold, _) = line, let deliveredAt, case let .lingering(at) = hold.phase, at < deliveredAt {
        actions.delivered(hold.key)
      }
    }
  }

  /// The one-line row: the tile, the words, and Undo, the row's one action or "just now"; open, what it was.
  private func row(_ look: Look) -> some View {
    VStack(alignment: .leading, spacing: 0) {
      HStack(spacing: 6) {
        Button(action: toggle) {
          HStack(spacing: 10) {
            Group {
              if look.spinning {
                Spinner(size: 15, icon: look.icon, color: look.hue.color)
              } else {
                DesignIcon(look.icon, size: 15)
              }
            }
            .foregroundStyle(look.hue.color)
            .frame(width: 28, height: 28).background(look.hue.tint(0.18), in: RoundedRectangle(cornerRadius: 8))
            VStack(alignment: .leading, spacing: 0) {
              Text(look.label).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg)
                .frame(maxWidth: .infinity, alignment: .leading)
              HStack(spacing: 4) {
                if let icon = look.subIcon {
                  DesignIcon(icon, size: 13)
                }
                Text(look.sub).lineLimit(1).truncationMode(.tail)
              }
              .shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2)
            }
          }
          .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
          .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityValue(open ? String(localized: "Expanded") : String(localized: "Collapsed"))
        if look.undo, case let .held(hold, _) = line {
          Button { actions.undo(hold.key) } label: {
            HStack(spacing: 5) {
              DesignIcon("undo-2", size: 15)
              Text("Undo")
              HoldCount(start: hold.startedAt)
            }
            .shFont(14.5, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.fg).monospacedDigit()
            .padding(.horizontal, 12).frame(minHeight: 44)
            .background(SH.surface, in: Capsule()).overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
            .contentShape(Capsule())
          }
          .buttonStyle(.plain)
          .fixedSize()
          .accessibilityLabel(String(localized: "Undo \(hold.past)"))
        } else if let act = look.act {
          Button(action: act.1) {
            Text(act.0).shFont(14.5, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.fg)
              .padding(.horizontal, 14).frame(minHeight: 44).background(SH.pill, in: Capsule()).contentShape(Capsule())
          }
          .buttonStyle(.plain)
          .fixedSize()
        } else if look.bar {
          Text("just now").shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2).padding(.trailing, 4).fixedSize()
        }
      }
      if open, let detail {
        HoldDetail(detail: detail, actions: actions)
          .padding(.leading, 38).padding(.bottom, 8)
      }
    }
  }

  /// A send that failed or waits, as a card: what didn't happen, why in one line, the subject as a row that opens it, the one
  /// thing to do about it, and beside Retry a ✕ that clears it.
  private func problem(_ look: Look, headline: String) -> some View {
    // Beside the buttons, the largest text would break inside its words.
    let below = typeSize.isAccessibilitySize
    return VStack(alignment: .leading, spacing: 8) {
      HStack(spacing: 10) {
        DesignIcon(look.icon, size: 15).foregroundStyle(look.hue.color)
          .frame(width: 28, height: 28).background(look.hue.tint(0.18), in: RoundedRectangle(cornerRadius: 8))
        // Takes the lines it needs: cut short, it lost the words that say what happened.
        Text(headline).shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg).fixedSize(horizontal: false, vertical: true)
          .frame(maxWidth: .infinity, alignment: .leading)
        if !below {
          buttons(look)
        }
      }
      Text(look.label).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(HomeInk.verdictUnderTitle).fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 38).padding(.top, -6)
      if below {
        HStack(spacing: 10) { buttons(look) }.padding(.leading, 38)
      }
      if let subject = look.subject, let mac = look.mac {
        SubjectRow(subject: subject) { actions.open(subject, mac: mac) }
      }
    }
    .accessibilityElement(children: .contain)
  }

  @ViewBuilder private func buttons(_ look: Look) -> some View {
    if let act = look.act {
      Button(action: act.1) {
        Text(act.0).shFont(14.5, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(look.clear == nil ? SH.fg : SH.inverse)
          .padding(.horizontal, 16).frame(minHeight: 44)
          .background(look.clear == nil ? HomeInk.selectedTab : SH.fg, in: Capsule()).contentShape(Capsule())
      }
      .buttonStyle(.plain)
      .fixedSize()
    }
    if let clear = look.clear {
      Button(action: clear) {
        DesignIcon("x", size: 19).foregroundStyle(SH.fg2).frame(width: 44, height: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .padding(.horizontal, -8)
      .accessibilityLabel("Dismiss")
    }
  }

  /// Where the held action's answer is.
  private var travel: AnswerTravel? {
    guard case let .held(hold, _) = line, !hold.merges else { return nil }
    if store.isPreview {
      return memory.previewTravel[hold.key]
    }
    return Feed.latestAnswer(in: sync.outbox.visibleEntries, mac: hold.mac, card: hold.item)
      .map { AnswerTravel($0, linked: LinkFacts(store: store, sync: sync).route(hold.mac) == .link) }
  }

  /// When a tap still in iCloud turns slow.
  private var slowAt: Date? {
    guard let travel, travel.iCloud, travel.deliveredAt == nil else { return nil }
    return travel.sentAt.addingTimeInterval(Feed.slowICloud)
  }

  /// When its Mac took an answer that went through iCloud.
  private var deliveredAt: Date? {
    guard let travel, travel.iCloud, !store.isPreview else { return nil }
    return travel.deliveredAt
  }

  private func isSending(_ phase: CardPhase) -> Bool {
    switch phase {
    case .sending, .sent: true
    default: false
    }
  }

  private var open: Bool {
    switch line {
    case let .held(hold, _): hold.open
    default: false
    }
  }

  private func toggle() {
    if case let .held(hold, _) = line {
      withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16)) { actions.toggle(hold.key) }
    }
  }

  private struct Look {
    let icon: String
    let hue: Hue
    let label: String
    let sub: String
    var subIcon: String?
    var spinning = false
    var wash = SH.surface
    var dashed = true
    /// "just now" and the draining bar: the action is where it was going.
    var bar = true
    var act: (String, () -> Void)?
    /// Still counting down: Undo puts the card back.
    var undo = false
    /// A send that failed or waits draws as a card under this headline, with `label` as its cause.
    var headline: String?
    /// The card's subject, drawn as a row that opens it on `mac`.
    var subject: HomeSubject?
    var mac: MacBadge?
    /// The ✕ beside Retry, which clears the failure.
    var clear: (() -> Void)?
  }

  private var look: Look {
    switch line {
    case let .held(hold, phase):
      let sub = "\(verdict(hold.subject)) · \(key(hold.subject))"
      if hold.phase == .holding {
        return Look(icon: "clock", hue: .blue, label: hold.present, sub: sub, dashed: false, bar: false, undo: true)
      }
      if let look = waitingLook(phase) ?? iCloudLook(hold, phase: phase, mac: Feed(store: store, sync: sync).mac(hold.mac)) {
        return look
      }
      if case .sending = phase {
        // Its Mac hasn't taken it, so it doesn't say it's done.
        return Look(icon: "loader", hue: .blue, label: hold.present, sub: sub, spinning: true, dashed: false, bar: false)
      }
      return Look(icon: hold.icon, hue: hold.hue, label: hold.past, sub: sub)
    case let .waiting(card):
      return waitingLook(card.phase) ?? lateLook(card.phase) ?? Look(icon: line.action.icon, hue: line.action.hue, label: line.action.past, sub: card.card.verdict)
    case let .waitingPick(pick):
      return waitingLook(pick.phase) ?? lateLook(pick.phase) ?? Look(icon: "check", hue: .green, label: pick.value.title, sub: pick.value.subject.ref)
    }
  }

  /// Through iCloud: on its way, usually 5–15 s; after 30 s slow but still going, never failed; once taken, how long it took.
  private func iCloudLook(_ hold: HomeHold, phase: CardPhase, mac: MacBadge) -> Look? {
    guard let travel, travel.iCloud else { return nil }
    switch phase {
    case .sending:
      if now.timeIntervalSince(travel.sentAt) < Feed.slowICloud {
        return Look(icon: "loader", hue: .blue, label: hold.present, sub: String(localized: "Through iCloud · usually 5–15 s"), subIcon: "cloud", spinning: true,
                    dashed: false, bar: false)
      }
      return Look(icon: "cloud", hue: .grey, label: String(localized: "Still on its way: \(chosen(hold) ?? hold.past)"),
                  sub: String(localized: "iCloud is slow right now · \(mac.name) will get it"), subIcon: "clock", dashed: false, bar: false)
    case .sent:
      let took = travel.took.map(OutboxEntry.took) ?? ""
      return Look(icon: hold.icon, hue: hold.hue, label: hold.past, sub: String(localized: "Delivered through iCloud · \(took)"))
    default:
      return nil
    }
  }

  /// A saved answer still on its way on its Mac's next day, with Cancel.
  private func lateLook(_ phase: CardPhase) -> Look? {
    guard case .sending = phase else { return nil }
    let action = line.action
    let mac = Feed(store: store, sync: sync).mac(action.mac)
    return Look(icon: "cloud", hue: .grey, label: String(localized: "Still on its way: \(chosen(action) ?? action.past)"),
                sub: String(localized: "iCloud is slow right now · \(mac.name) will get it"), subIcon: "clock", dashed: false, bar: false,
                act: (String(localized: "Cancel"), {
                  Task { await actions.cancel(key: action.key, mac: mac, item: action.item) }
                }))
  }

  /// The chosen option's own words; nil once its card no longer lists it.
  private func chosen(_ action: HomeHold) -> String? {
    switch action.subject {
    case let .card(card):
      (card.options + [card.dismiss] + (memory.kept[action.key]?.card.options ?? [])).first { $0.id == action.option }?.label
    case let .pick(pick):
      switch action.option {
      case pick.primary.id: pick.primary.label
      case "tomorrow": String(localized: "Tomorrow")
      case "less": String(localized: "Less like this")
      default: nil
      }
    }
  }

  private func thing(_ action: HomeHold) -> (name: String, starts: Bool) {
    let chosen = chosen(action)
    let thing = HomeHold.thing(action.option, label: chosen ?? "")
    return chosen == nil && !thing.starts ? (String(localized: "Your answer"), false) : thing
  }

  /// Waiting on its Mac, amber with Cancel; failed, red with Retry and a ✕ when sending it again can work, else with Dismiss; nil
  /// while it sends or once taken. Both draw as a card: what didn't happen, then why: the Mac's own reason when it refused, that it
  /// never answered, or that it may have happened.
  private func waitingLook(_ phase: CardPhase) -> Look? {
    let action = line.action
    let mac = Feed(store: store, sync: sync).mac(action.mac)
    switch phase {
    case .queued:
      let asleep = actions.macState(mac) == .asleep
      return Look(icon: asleep ? "moon" : "wifi-off", hue: .amber,
                  label: asleep ? String(localized: "\(mac.name) is asleep. It goes when it wakes.") : String(localized: "\(mac.name) is offline. It goes when it’s back."),
                  sub: "", wash: Hue.amber.tint(0.06), dashed: false, act: (String(localized: "Cancel"), {
                    Task { await actions.cancel(key: action.key, mac: mac, item: action.item) }
                  }), headline: String(localized: "\(thing(action).name) is waiting"), subject: subject(action.subject), mac: mac)
    case let .failed(_, message):
      let thing = thing(action)
      let unconfirmed = actions.unconfirmed(mac: mac, item: action.item)
      let silent = mac.online || mac.lastContact == .distantPast ? String(localized: "\(mac.name) didn’t answer.")
        : String(localized: "\(mac.name) didn’t answer. Last online at \(Feed.clock(mac.lastContact)).")
      let headline = message == nil ? String(localized: "\(thing.name) not sent")
        : thing.starts ? String(localized: "\(thing.name) didn’t start") : String(localized: "\(thing.name) didn’t go through")
      let remedy = actions.remedy(phase, key: action.key, mac: mac, item: action.item, place: line.place(memory))
      let dismiss = { _ = Task { await actions.dismissFailure(key: action.key, mac: mac, item: action.item) } }
      return Look(icon: "circle-alert", hue: .red, label: unconfirmed?.detail ?? message ?? silent, sub: "", wash: Hue.red.tint(0.06), dashed: false,
                  act: remedy == .dismiss ? (String(localized: "Dismiss"), dismiss) : (String(localized: "Retry"), { actions.retry(action, remedy) }),
                  headline: unconfirmed?.title ?? headline, subject: subject(action.subject), mac: mac, clear: remedy == .dismiss ? nil : dismiss)
    default:
      return nil
    }
  }

  private func subject(_ subject: HomeHold.Subject) -> HomeSubject {
    switch subject {
    case let .card(card): card.subject
    case let .pick(pick): pick.subject
    }
  }

  private func verdict(_ subject: HomeHold.Subject) -> String {
    switch subject {
    case let .card(card): card.verdict
    case let .pick(pick): pick.title
    }
  }

  private func key(_ subject: HomeHold.Subject) -> String {
    switch subject {
    case let .card(card): card.subject.ref
    case let .pick(pick): pick.subject.ref
    }
  }

  private var detail: HoldDetail.Model? {
    guard case let .held(hold, _) = line else { return nil }
    switch hold.subject {
    case let .card(card):
      let labels = card.options.map(\.label)
      let chosen = card.options.firstIndex { $0.id == hold.option }
      return HoldDetail.Model(question: card.verdict, options: chosen == nil ? [hold.past] : labels, chosen: chosen ?? 0, recommended: chosen == nil ? nil : card.recommended,
                              by: String(localized: "\(hold.past) by you from this iPhone · \(Feed.clock(hold.startedAt))"), links: card.links, mac: hold.mac, tone: hold.hue)
    case let .pick(pick):
      return HoldDetail.Model(question: pick.why.isEmpty ? pick.title : pick.why, options: [hold.past], chosen: 0, recommended: nil,
                              by: String(localized: "\(pick.reason.label) · \(pick.size.map { String(localized: "size \($0)") } ?? pick.subject.ref)"), links: pick.links,
                              mac: hold.mac, tone: hold.hue)
    }
  }
}

/// What a folded or finished row was: the question, its options with the chosen one checked, who did it where and when, and the
/// linked items.
struct HoldDetail: View {
  struct Model {
    let question: String
    let options: [String]
    let chosen: Int?
    let recommended: Int?
    let by: String
    let links: [HomeSubject]
    let mac: UUID
    let tone: Hue
  }

  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let detail: Model
  let actions: HomeActions

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      Text(detail.question).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading)
      VStack(alignment: .leading, spacing: 4) {
        ForEach(Array(detail.options.enumerated()), id: \.offset) { index, label in
          let chosen = index == detail.chosen
          let note = chosen ? (index == detail.recommended ? String(localized: "your choice · recommended") : String(localized: "your choice"))
            : index == detail.recommended ? String(localized: "recommended") : nil
          HStack(alignment: .top, spacing: 8) {
            DesignIcon(chosen ? "circle-check" : "circle", size: 15).foregroundStyle(chosen ? (detail.tone == .grey ? Hue.green.color : detail.tone.color) : SH.fg3)
              .padding(.top, 2)
            VStack(alignment: .leading, spacing: 0) {
              Text(label).shFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(chosen ? SH.fg : SH.fg2)
              if let note {
                Text(note).shFont(12.5, 17, relativeTo: .caption).foregroundStyle(SH.fg2)
              }
            }
          }
        }
      }
      Text(detail.by).shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
      LinkChips(links: detail.links) { actions.open($0, mac: Feed(store: store, sync: sync).mac(detail.mac)) }
    }
  }
}
