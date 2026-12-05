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
import Foundation
import ShiftingSync

/// What a Mac's Home read listed, in its own order, and when the Mac began to gather it, by the Mac's clock.
struct HomeListing: Equatable {
  let at: Int64
  let cards: [String]
  let picks: [String]
}

/// Whether a Mac's Home read still offers an option on a card or pick.
enum HomeOffer: Equatable {
  /// Where an answer was given. A pick that needs the user becomes a Decide card with the same id.
  enum Place { case card, pick }

  case offered
  /// It is there without the option, or it is a card where it was a pick.
  case changed
  /// It is no longer there.
  case gone
  /// The read can't tell.
  case unknown
}

extension ReadAssistantHome {
  var listing: HomeListing {
    HomeListing(at: generatedAt, cards: cards.map(\.id), picks: picks.map(\.id))
  }

  /// Whether this read offers `option` on `item`. A saved answer doesn't say where it was given, so `place` may be nil; `earlier` is
  /// what the read the user tapped on listed, when known.
  func offer(_ option: String, on item: String, place: HomeOffer.Place? = nil, findings: [String] = [], after earlier: HomeListing? = nil) -> HomeOffer {
    if let pick = picks.first(where: { $0.id == item }) {
      guard place != .card else { return .changed }
      // A pick lists only its own step. Every Mac offers Tomorrow on each pick it lists, and Less like this where the pick says so.
      return option == pick.primary.id || option == "tomorrow" || option == "less" && pick.less ? .offered : .changed
    }
    if let card = cards.first(where: { $0.id == item }) {
      guard place != .pick else { return .changed }
      if place == nil, item.hasPrefix("pick:"), ["tomorrow", "review"].contains(option) {
        // Both the pick and its card send these. The tap may have been on the pick, before it needed the user.
        return .unknown
      }
      if option == "answer" {
        // Own words: a Mac takes them on some questions only, and Home doesn't say which.
        return .unknown
      }
      guard option == card.dismiss.id || card.options.contains(where: { $0.id == option }) else { return .changed }
      // A review's Post sends only the findings the user chose, so one of them must still be open.
      if option == "postFindings", !findings.isEmpty, !card.findings.contains(where: { findings.contains($0.label) && $0.postable && !$0.resolved }) {
        return .changed
      }
      return .offered
    }
    // A Mac also takes the answer to a decision its Home doesn't list, and rows and the day are never cards.
    guard !["decision:", "row:", "day:"].contains(where: item.hasPrefix) else { return .unknown }
    // An item from either list can come back in the other, so both must show it is gone.
    return left(item, cards.map(\.id), earlier?.cards, limit: Self.cardLimit) && left(item, picks.map(\.id), earlier?.picks, limit: Self.pickLimit) ? .gone : .unknown
  }

  static let cardLimit = 24
  static let pickLimit = 12

  /// An item missing from a list that can't have been cut short, or that still holds one that came after it, isn't just past the end:
  /// a Mac cuts a long list, or one too big to send, from its end, after it left out everything in Finished.
  private func left(_ item: String, _ now: [String], _ earlier: [String]?, limit: Int) -> Bool {
    if now.count < limit, !(decisions.isEmpty && work.isEmpty) {
      return true
    }
    guard let earlier, let index = earlier.firstIndex(of: item) else { return false }
    return earlier[(index + 1)...].contains(where: now.contains)
  }
}

/// What can be done about an answer that didn't go through; its card has one button for it.
enum Remedy: Equatable {
  /// A new request, held first like any tap: nothing can come of the failed one, and its Mac still offers the option.
  case retry
  /// The same request once more, which its Mac runs at most once however often it arrives.
  case resend
  /// Nothing to send again: the button only clears the failure.
  case dismiss

  /// By what became of the request, never by the words of its message.
  static func of(_ entry: OutboxEntry, place: HomeOffer.Place? = nil, home: ReadAssistantHome?, now: Date = .now) -> Remedy {
    guard case let .homeAction(item, option, _, findings) = entry.request.operation else { return .dismiss }
    return switch entry.state(now: now) {
    // Its Mac may have it already, so a new request could do it twice.
    case .localUnsent, .deliveryUnconfirmed, .cloudSubmitted: .resend
    // It never left this iPhone, and its Mac takes no expired request.
    case .expiredUnsent: .retry
    case .rejected: refused(at: entry.receipt?.updatedAt, home: home) { $0.offer(option, on: item, place: place, findings: findings) }
    // It may have happened, so the user checks first.
    case .uncertain, .outcomeUnknown, .accepted, .working, .completed: .dismiss
    }
  }

  /// A refused answer can be sent again only when its Mac's newest Home read, begun after the refusal, offers it. Both times come from
  /// that Mac's clock, so this iPhone's never counts; after a Mac's clock is set back, its reads look older and offer nothing.
  static func refused(at refusedAt: Int64?, home: ReadAssistantHome?, offer: (ReadAssistantHome) -> HomeOffer) -> Remedy {
    guard let refusedAt, let home, home.generatedAt > refusedAt else { return .dismiss }
    return offer(home) == .offered ? .retry : .dismiss
  }
}

extension OutboxEntry {
  /// The findings a Home answer posts, so Retry posts those and no others.
  var homeFindings: [String] {
    if case let .homeAction(_, _, _, findings) = request.operation {
      return findings
    }
    return []
  }
}

extension FoldedLine {
  /// The action its answer was: a held one's own, or a saved one's as its card or pick shows it now, with the words and findings the
  /// request carries, so Retry sends those and no others.
  var action: HomeHold {
    switch self {
    case let .held(hold, _):
      return hold
    case let .waiting(card):
      let option = card.phase.option ?? card.card.dismiss.id
      let chosen = (card.card.options + [card.card.dismiss]).first { $0.id == option }
      return Self.saved(key: card.id, mac: card.mac, subject: .card(card.card), option: option, answer: card.answer,
                        words: chosen.map { (HomeHold.present($0), HomeHold.past($0, kind: card.card.kind)) })
    case let .waitingPick(pick):
      let option = pick.phase.option ?? pick.value.primary.id
      let words: (String, String)? = switch option {
      case pick.value.primary.id: (HomeHold.present(pick.value.primary), pick.value.primary.done)
      case "tomorrow": (String(localized: "Setting aside"), String(localized: "Tomorrow"))
      case "less": (String(localized: "Setting aside · fewer like this"), String(localized: "Fewer picks like this"))
      default: nil
      }
      return Self.saved(key: pick.id, mac: pick.mac, subject: .pick(pick.value), option: option, answer: pick.answer, words: words)
    }
  }

  private static func saved(key: String, mac: MacBadge, subject: HomeHold.Subject, option: String, answer: OutboxEntry?, words: (String, String)?) -> HomeHold {
    let look = HomeHold.look(option)
    let findings = answer?.homeFindings ?? []
    return HomeHold(key: key, mac: mac.id, subject: subject, option: option, control: HomeHold.swipe, present: words?.0 ?? String(localized: "Sending"),
                    past: words?.1 ?? String(localized: "Answered"), icon: look.icon, hue: look.hue, text: answer?.homeText, findings: findings.isEmpty ? nil : findings,
                    startedAt: .now)
  }

  /// Where the answer was given; nil for a saved one, which doesn't say, unless its card was answered since this app opened.
  @MainActor func place(_ memory: HomeMemory) -> HomeOffer.Place? {
    switch self {
    case let .held(hold, _): hold.isPick ? .pick : .card
    case let .waiting(card): memory.kept[card.id] == nil ? nil : .card
    case .waitingPick: nil
    }
  }
}

/// What the buttons of a failed or waiting answer do. Each works from the card's or pick's newest answer, held or saved, so it does the
/// same before and after this app closes.
extension HomeActions {
  /// Where a held action's answer stands, whatever its Mac's newest read lists; nil when none stands for it, as it couldn't be saved,
  /// was taken back or no longer counts. One its Mac took can still fail, so it's on its way until that Mac says it's done. A Merge
  /// has none of its own.
  func phase(_ hold: HomeHold) -> CardPhase? {
    guard !hold.merges else { return .idle }
    let feed = Feed(store: store, sync: sync)
    let mac = feed.mac(hold.mac)
    let answer = newest(hold.item, on: mac)
    let phase = feed.cardPhase(hold.key, answer: answer, mac: mac, memory: memory)
    if case .sent = phase, [.accepted, .working].contains(answer?.state()) {
      return .sending(option: hold.option)
    }
    return phase == .idle && !store.isPreview ? nil : phase
  }

  /// Whether this iPhone already answered a card or pick: its answer is being saved, is on its way, was taken, or may have run. One its
  /// Mac refused, or that never left, can be given again.
  func answered(_ key: String, item: String, on mac: MacBadge) -> Bool {
    if case .answer = memory.saving[key] {
      return true
    }
    if store.isPreview {
      switch memory.previewPhases[key] {
      case .sending, .queued, .sent: return true
      case .idle, .failed, nil: return false
      }
    }
    return newest(item, on: mac).map { !$0.state().neverRan } ?? false
  }

  /// What the failed answer's button does. `place` is where it was given, or nil for a saved one that doesn't say.
  func remedy(_ phase: CardPhase, key: String, mac: MacBadge, item: String, place: HomeOffer.Place?) -> Remedy {
    let home = home(mac.id)
    if let answer = newest(item, on: mac) {
      return .of(answer, place: place, home: home)
    }
    // Sample data sends nothing: one with a reason was refused when its travel says, and one without never arrived.
    guard case let .failed(option, message) = phase, message != nil else { return .retry }
    let refusedAt = memory.previewTravel[key]?.deliveredAt.map { Int64($0.timeIntervalSince1970 * 1000) }
    return .refused(at: refusedAt, home: home) { $0.offer(option, on: item, place: place) }
  }

  /// What became of a request that may have run, in the words the request's own page uses; nil for one that failed outright.
  func unconfirmed(mac: MacBadge, item: String) -> RequestPresentation? {
    newest(item, on: mac).flatMap { [.uncertain, .outcomeUnknown].contains($0.state()) ? RequestPresentation(entry: $0) : nil }
  }

  /// A failed answer sent again: the same words and findings as a new request, after the usual hold. Its line becomes the counting row
  /// at once, as after a swipe, so Undo shows there; or the same request again, which goes at once.
  func retry(_ hold: HomeHold, _ remedy: Remedy) {
    guard remedy == .resend else {
      self.hold(HomeHold(key: hold.key, mac: hold.mac, subject: hold.subject, option: hold.option, control: HomeHold.swipe, present: hold.present, past: hold.past,
                         icon: hold.icon, hue: hold.hue, text: hold.text, findings: hold.findings, startedAt: .now))
      return
    }
    resend(key: hold.key, mac: Feed(store: store, sync: sync).mac(hold.mac), item: hold.item, option: hold.option)
  }

  func resend(key: String, mac: MacBadge, item: String, option: String) {
    guard let entry = newest(item, on: mac), memory.saving[key] == nil else { return }
    let sending = HomeMemory.Saving.answer(option: option)
    // It reads as sending until this try is over.
    memory.saving[key] = sending
    Task {
      await sync.retryRequest(entry.id, store: store)
      if memory.saving[key] == sending {
        memory.saving[key] = nil
      }
    }
  }

  /// A waiting answer's Cancel takes it back, so its card or pick reads as unanswered again; when its Mac already has it, it says so.
  func cancel(key: String, mac: MacBadge, item: String) async {
    // A tap still being saved has no request to take back yet.
    while memory.saving[key] != nil {
      try? await Task.sleep(for: .milliseconds(100))
    }
    if store.isPreview {
      memory.previewPhases[key] = nil
    } else if let entry = newest(item, on: mac), await !(sync.withdraw(entry.id)) {
      overlays.show(toast: String(localized: "Couldn’t take it back. \(mac.name) may already have it."))
      return
    }
    memory.holds.removeAll { $0.key == key }
  }

  /// A failed answer's Dismiss or ✕ clears only that failure: nothing goes to its Mac, and its card or pick, if still there, reads as
  /// unanswered. One that could still reach its Mac is taken back first.
  func dismissFailure(key: String, mac: MacBadge, item: String) async {
    if store.isPreview {
      memory.previewPhases[key] = nil
    }
    if let entry = newest(item, on: mac), entry.state().canArrive, await !(sync.withdraw(entry.id)) {
      overlays.show(toast: String(localized: "Couldn’t take it back. \(mac.name) may already have it."))
      return
    }
    // Earlier answers go with it. Left behind, an older failure would come back in its place, or an older tap that worked would hide
    // the card again.
    while let entry = newest(item, on: mac), !entry.state().canArrive {
      store.clearAnswer(entry.id)
    }
    memory.holds.removeAll { $0.key == key }
  }

  /// What a Mac's newest Home read listed, and when that Mac made it.
  func listing(_ mac: UUID) -> HomeListing? {
    home(mac)?.listing
  }

  /// When each Mac with an action counting down made its newest Home read, and what that listed.
  func countingListings() -> [UUID: HomeListing] {
    let macs = Set(memory.holds.filter { $0.phase == .holding }.map(\.mac))
    return Dictionary(uniqueKeysWithValues: macs.compactMap { mac in listing(mac).map { (mac, $0) } })
  }

  /// A Home read arrived while actions count down, before anything left this iPhone.
  func recheck() {
    for hold in memory.holds where hold.phase == .holding {
      _ = stop(hold)
    }
  }

  /// Stops an action counting down that its Mac's Home read, newer than the one it was tapped on, no longer offers: it isn't sent, its
  /// card shows as it is now, and a line says why. When the read is no newer or can't tell, it goes as before, and the Mac decides.
  func stop(_ hold: HomeHold) -> Bool {
    guard let seen = hold.seen, let home = home(hold.mac), home.generatedAt > seen.at else { return false }
    let why: String
    switch home.offer(hold.option, on: hold.item, place: hold.isPick ? .pick : .card, findings: hold.findings ?? [], after: seen) {
    case .offered, .unknown: return false
    case .gone where hold.isPick: why = String(localized: "That pick is no longer on today's list")
    case .gone, .changed: why = String(localized: "This card has changed")
    }
    undo(hold.key)
    overlays.show(toast: why)
    return true
  }

  private func home(_ mac: UUID) -> ReadAssistantHome? {
    if case let .assistantHome(home) = sync.reads.state(.assistantHome, macID: mac).data {
      return home
    }
    return nil
  }

  /// The newest answer to a card or pick, while it counts.
  private func newest(_ item: String, on mac: MacBadge) -> OutboxEntry? {
    store.isPreview ? nil : Feed(store: store, sync: sync).latestAnswer(mac: mac, card: item)
  }
}
