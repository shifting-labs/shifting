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
import Observation
import ShiftingSync

/// What happened to the option tapped on a card, worked out from this phone's request for it.
enum CardPhase: Equatable {
  case idle
  case sending(option: String)
  /// Waiting on the phone or in iCloud while its Mac sleeps or is away; Cancel takes it back.
  case queued(option: String)
  /// The Mac took it; `at` is when.
  case sent(option: String, at: Date)
  case failed(option: String, message: String?)

  var option: String? {
    switch self {
    case .idle: nil
    case let .sending(option), let .queued(option), let .sent(option, _), let .failed(option, _): option
    }
  }
}

/// A Mac's state when it isn't the normal one, for the status block's chip and Home's wait for its list.
enum MacState: Equatable {
  case normal
  case asleep
  case offline(since: Date)
  case stale(since: Date)

  /// Asleep or offline: answers wait on the phone, and an all-away Home greys.
  var isAway: Bool {
    switch self {
    case .asleep, .offline: true
    case .normal, .stale: false
    }
  }
}

/// Home waiting on a Mac's list through iCloud: the step it is at, from when, and how long the steps before it took.
struct HomeWait: Identifiable, Equatable {
  enum Step: Equatable {
    /// The account check and the Mac's checkpoint, before any request.
    case checking
    case sending
    /// iCloud has the request; the Mac hasn't answered.
    case waiting
    /// The answer came and is being checked.
    case reading
    case asleep
    /// No answer after `lateAfter`.
    case late
    /// iCloud refused, or this iPhone has no network.
    case failed

    /// A step on the way, which a spinner, a clock and the four steps show; the others say why there is no way yet.
    var moving: Bool {
      switch self {
      case .checking, .sending, .waiting, .reading: true
      case .asleep, .late, .failed: false
      }
    }
  }

  let mac: MacBadge
  let step: Step
  /// When the wait began, for its clock.
  let since: Date
  /// How long Check iCloud, Send the request and the Mac's answer took, each nil until it ended.
  let took: [TimeInterval?]
  var id: UUID {
    mac.id
  }

  /// After this long with no answer the row says so and offers Try again.
  static let lateAfter: TimeInterval = 120

  /// Where a wait is from its request's progress. The account check right after Home came into view counts toward the clock; a
  /// request made long after, as when the last one expired, starts it again.
  static func of(mac: MacBadge, verified: Bool, progress: ReadProgress?, failed: Bool, shownAt: Date, now: Date) -> HomeWait {
    let since = progress.map { $0.askedAt.timeIntervalSince(shownAt) < 30 ? min(shownAt, $0.askedAt) : $0.askedAt } ?? shownAt
    let took: [TimeInterval?] = [
      progress.map { $0.askedAt.timeIntervalSince(since) },
      progress.flatMap { progress in progress.inICloudAt.map { $0.timeIntervalSince(progress.askedAt) } },
      progress.flatMap { progress in progress.answeredAt.flatMap { answered in progress.inICloudAt.map { answered.timeIntervalSince($0) } } },
    ]
    let step: Step = if failed, progress?.answeredAt == nil {
      .failed
    } else if !verified || progress == nil {
      .checking
    } else if progress?.answeredAt != nil {
      .reading
    } else if now.timeIntervalSince(since) >= lateAfter {
      .late
    } else if progress?.inICloudAt != nil {
      .waiting
    } else {
      .sending
    }
    return HomeWait(mac: mac, step: step, since: since, took: took)
  }

  /// Sample data's wait at `step`, as the design draws it: the account check took 1 s and sending 12 s.
  static func preview(_ step: Step, mac: MacBadge, shownAt: Date, now: Date) -> HomeWait {
    let into: TimeInterval = switch step {
    case .checking: 1
    case .sending: 4
    case .waiting: 18
    case .reading: 31
    case .late: lateAfter
    case .asleep, .failed: 0
    }
    let since = min(shownAt, now.addingTimeInterval(-into))
    let took: [TimeInterval?] = switch step {
    case .checking: [nil, nil, nil]
    case .sending: [1, nil, nil]
    default: [1, 12, step == .reading ? 18 : nil]
    }
    return HomeWait(mac: mac, step: step, since: since, took: took)
  }
}

/// The Assistant Home, built from every paired Mac's Home read, its signed snapshot, and this phone's requests.
struct HomeModel {
  struct Card: Identifiable {
    let mac: MacBadge
    let card: HomeCard
    /// The newest answer this phone sent for this card that wasn't taken back.
    let answer: OutboxEntry?
    let phase: CardPhase
    var id: String {
      "\(mac.id.uuidString.lowercased())/\(card.id)"
    }
  }

  struct Row: Identifiable {
    let mac: MacBadge
    let row: HomeRow
    let phase: CardPhase
    var id: String {
      "\(mac.id.uuidString.lowercased())/\(row.id)"
    }
  }

  struct Item<Value>: Identifiable {
    let mac: MacBadge
    let id: String
    let value: Value
    var answer: OutboxEntry?
    var phase = CardPhase.idle
  }

  let macs: [MacBadge]
  /// The Decide queue in its order: what waits on the user, results to decide, next steps, then news.
  let cards: [Card]
  /// Today's open picks in their Macs' order.
  let picks: [Item<HomePick>]
  let done: Int
  let tomorrow: Int
  let yourDay: Item<HomeYourDay>?
  let rows: [Row]
  let work: [Item<HomeHandled>]
  let decisions: [Item<HomeDecided>]
  /// Every Mac is offline, so the last known state shows greyed.
  let dimmed: Bool
  /// A Home read has arrived from at least one Mac.
  let loaded: Bool
  /// No Mac's list is newer than `Feed.mergedFor`, so the newest saved one shows, faded, until a Mac answers.
  var saved = false
  /// When the newest of those saved lists was made.
  var savedAt: Date?

  /// One Mac paired and nothing from it yet: its name and "Connected", with no headers and no zeros.
  var firstRun: Bool {
    loaded && cards.isEmpty && picks.isEmpty && rows.isEmpty && work.isEmpty && decisions.isEmpty && yourDay == nil && done + tomorrow == 0
  }
}

/// Where a held action's answer is, for its folded line: whether it goes through iCloud, when it left, and once its Mac took it,
/// when and how long that took.
struct AnswerTravel: Equatable {
  let iCloud: Bool
  let sentAt: Date
  var deliveredAt: Date?
  var took: TimeInterval?

  init(iCloud: Bool, sentAt: Date, deliveredAt: Date? = nil, took: TimeInterval? = nil) {
    self.iCloud = iCloud
    self.sentAt = sentAt
    self.deliveredAt = deliveredAt
    self.took = took
  }

  init(_ entry: OutboxEntry, linked: Bool) {
    self.init(iCloud: entry.throughICloud(linked: linked), sentAt: entry.request.createdAt,
              deliveredAt: entry.receipt.map { Date(timeIntervalSince1970: TimeInterval($0.acceptedAt) / 1000) }, took: entry.took())
  }
}

/// Where a held action stands on the phone: counting down with Undo, then folded into one past-tense line that lingers.
struct HomeHold: Equatable {
  enum Phase: Equatable {
    /// Counting down; nothing has left the phone.
    case holding
    /// Sent at `at`; the folded line lingers.
    case lingering(at: Date)
  }

  /// What the hold is on: a Decide card or a pick, as drawn when it was tapped.
  enum Subject: Equatable {
    case card(HomeCard)
    case pick(HomePick)
  }

  let key: String
  let mac: UUID
  let subject: Subject
  /// The option, or "tomorrow", "less", "dismiss" or a pick's primary.
  let option: String
  /// The tapped control, so it keeps its label and counts down: an option row or a footer button.
  let control: String
  let present: String
  let past: String
  let icon: String
  let hue: Hue
  let text: String?
  let findings: [String]?
  let startedAt: Date
  /// What its Mac's newest Home read listed as the hold began.
  var seen: HomeListing?
  var phase = Phase.holding
  /// The folded line is open, so it stays until folded again.
  var open = false
  var id: String {
    key
  }

  /// The item's id on its Mac: the card's or the pick's.
  var item: String {
    switch subject {
    case let .card(card): card.id
    case let .pick(pick): pick.id
    }
  }

  var isPick: Bool {
    if case .pick = subject {
      return true
    }
    return false
  }

  /// A pick's Merge, which this iPhone does itself: it sends its Mac no answer, so none of the pick's answers is its own.
  var merges: Bool {
    isPick && option == "merge"
  }

  /// A swipe's hold, which folds the card into its counting row at once and lets the next card take the head.
  var swiped: Bool {
    control == Self.swipe
  }

  /// The control a swipe holds on.
  static let swipe = "swipe"
  static let holdFor: TimeInterval = 5
  static let lingerFor: TimeInterval = 10
}

/// What Home holds between reads: the actions held or lingering, the card the composer sits in, the window's tab, and the taps not
/// saved yet.
@MainActor @Observable
final class HomeMemory {
  /// The newest answer tapped on a card in a conversation, which stays there as its receipt row.
  struct Answer: Equatable {
    /// The card's `HomeModel.Card.id`.
    let key: String
    let mac: UUID
    let card: String
    let option: String
    let label: String
    var cancelling = false
    var inPlace = true
  }

  /// A tap whose request isn't saved yet: an answer, which already counts as sending, or an Undo.
  enum Saving: Equatable {
    case answer(option: String)
    case undo
  }

  /// The Up front window's tabs.
  enum Tab: String {
    case decide, today, finished
  }

  /// A linked Jira ticket or local note, opened in the item sheet.
  struct Sheet: Equatable, Identifiable {
    let mac: UUID
    let subject: HomeSubject
    var id: String {
      "\(mac.uuidString)/\(subject.ref)"
    }
  }

  /// Where the composer sits: in a card, or in one finding of a review card.
  struct Asking: Equatable {
    let key: String
    var finding: String?
    /// Words a press and hold on the Ask pill heard, put in the card's composer.
    var typed: String?
    /// The composer edits the card's drafted reply instead of asking.
    var editing = false
  }

  /// Cards answered here, by `HomeModel.Card.id`, so a queued or failed answer's card stays even after its Mac's read dropped it.
  private(set) var kept: [String: (mac: UUID, card: HomeCard)] = [:]
  var answer: Answer?
  /// Taps whose request isn't saved yet, by `HomeModel.Card.id`.
  var saving: [String: Saving] = [:]
  /// Sample data's answers, played out here since nothing is sent.
  var previewPhases: [String: CardPhase] = [:]
  /// Sample data's answers on their way, by hold key, since the sample sends nothing.
  var previewTravel: [String: AnswerTravel] = [:]
  /// A card a notification landed on, highlighted for 2 s.
  var highlighted: String?
  /// Actions held or lingering, by the card's or pick's key, in the order they were tapped.
  var holds: [HomeHold] = []
  /// The tab the user picked, until they leave Home.
  var tab: Tab?
  /// The last decision was just answered: Decide says so for a moment before Today takes over.
  var settling = false
  /// The new-decision banner on Today: when its countdown began, or nil once gone.
  var bannerSince: Date?
  var bannerPaused = false
  /// How many decisions waited the last time the user saw Decide, so a new one dots its tab.
  var seenDecisions = 0
  /// The pick the user moved to the head from a peek.
  var headPick: String?
  /// The composer's card, when it sits in one.
  var asking: Asking?
  /// Running tasks opened into their card, by task, with their row as last read: one that fails while open stays until closed.
  var openTasks: [String: HomeModel.Row] = [:]
  /// Findings the user took out of their review, by the review card's key; the rest go out with its Post.
  var outOfReview: [String: Set<String>] = [:]
  /// Findings resolved or opened again here, until their Mac's read says so.
  var resolvedHere: [String: Bool] = [:]
  /// Words asked in a card, or in one of its findings, that its Mac's thread doesn't show yet, by the card's key or "key#finding".
  var pendingAsks: [String: [Pending]] = [:]

  struct Pending: Equatable {
    let text: String
    let at: Date
  }

  /// Drafted replies the user edited, by the card's key; the card's option posts these words.
  var drafts: [String: String] = [:]
  /// What's typed on cards outside Home, by question: its own words. No other question shows or sends it.
  var typed: [String: String] = [:]
  /// A swipe moved a card or the window: the lift that ends it is no tap on what lies under the finger.
  var swipeMoved = false
  /// The decision a notification landed on, at the head of Decide.
  var headCard: String?
  /// The item sheet open over Home: a linked Jira ticket or local note.
  var sheet: Sheet?
  /// Design captures hold the clocks still, and the landing highlight.
  var frozen = false {
    didSet { frozenAt = frozen ? .now : nil }
  }

  /// When a design capture froze the clock, so countdowns read as they did at launch.
  private(set) var frozenAt: Date?

  func keep(_ card: HomeModel.Card) {
    kept[card.id] = (card.mac.id, card.card)
  }

  func keep(mac: UUID, card: HomeCard) {
    kept["\(mac.uuidString.lowercased())/\(card.id)"] = (mac, card)
  }

  func hold(_ key: String) -> HomeHold? {
    holds.first { $0.key == key }
  }
}

extension Feed {
  /// How long an answer may go without reaching iCloud while its Mac is awake before it counts as not sent.
  nonisolated static let answerTimeout: TimeInterval = 60
  /// After this long in iCloud, a sending row says iCloud is slow right now.
  nonisolated static let slowICloud: TimeInterval = 30

  /// How long a Mac's Home read stays in the merge; its offline mark says it is away well before then.
  nonisolated static let mergedFor: TimeInterval = 3 * 3600

  /// Whether a Mac's Home read is fresh enough to merge with the others'.
  nonisolated static func merges(_ home: ReadAssistantHome, now: Date) -> Bool {
    now.timeIntervalSince(Date(timeIntervalSince1970: TimeInterval(home.generatedAt) / 1000)) < mergedFor
  }

  /// Each Mac's Home read while it merges. The sample never refreshes, so it always does, unless a fixture says it is old.
  func homeReads() -> [(MacBadge, ReadAssistantHome)] {
    macs.compactMap { mac in
      guard case let .assistantHome(value) = sync.reads.state(.assistantHome, macID: mac.id).data,
            store.isPreview ? !store.previewSavedHome : Self.merges(value, now: now) else { return nil }
      return (mac, value)
    }
  }

  /// Each Mac's Home read as saved, however old, up to the day a read is kept: what Home shows, faded, while none merges.
  func savedHomeReads() -> [(MacBadge, ReadAssistantHome)] {
    macs.compactMap { mac in
      guard case let .assistantHome(value) = sync.reads.state(.assistantHome, macID: mac.id).data else { return nil }
      return (mac, value)
    }
  }

  /// Each Mac Home waits on through iCloud while nothing from it newer than `mergedFor` shows, and where that wait is, from when
  /// Home came into view. A Mac on the Wi-Fi link or its server answers in under a second, so none waits there; an offline one's
  /// line says so, and its list waits faded.
  func homeWaits(shownAt: Date) -> [HomeWait] {
    if store.isPreview {
      return macs.compactMap { mac in
        store.previewWaits[mac.id].map { HomeWait.preview($0, mac: mac, shownAt: shownAt, now: now) }
      }
    }
    let facts = LinkFacts(store: store, sync: sync)
    return macs.compactMap { mac in
      let state = sync.reads.state(.assistantHome, macID: mac.id)
      if case let .assistantHome(value) = state.data, Self.merges(value, now: now) {
        return nil
      }
      let route = facts.route(mac.id)
      guard !route.isDirect, route != .looking else { return nil }
      switch macState(mac) {
      case .asleep: return HomeWait(mac: mac, step: .asleep, since: shownAt, took: [])
      case .offline: return nil
      case .normal, .stale: break
      }
      return HomeWait.of(mac: mac, verified: sync.accountVerified, progress: sync.reads.progress[ReadAddress(macID: mac.id, query: .assistantHome)],
                         failed: sync.isOffline || state.message != nil && !state.isWaiting, shownAt: shownAt, now: now)
    }
  }

  /// The key of an item about a GitHub pull request or issue, the same on every Mac that lists it: its subject and its form. A pick and
  /// the card it becomes are both "pick"; a Mac's other cards about the item have their own form, such as "needs". Ids can't be the key:
  /// an issue's names the Mac's own workspace. A task's card or pick, or anything else, is one Mac's own.
  nonisolated static func sharedKey(_ subject: HomeSubject, taskID: String?, id: String) -> String? {
    guard taskID == nil, subject.kind == .pullRequest || subject.kind == .issue else { return nil }
    return "\(subject.kind.rawValue):\(subject.ref.lowercased())|\(id.prefix { $0 != ":" })"
  }

  /// One Mac's copy of each GitHub item several Macs list: the copy whose answer is on its way, else the awake Mac's with the newest
  /// read, which takes the actions on it. One Mac's own items never merge with each other.
  private func onePerItem<T>(_ items: [T], key: (T) -> String?, mac: (T) -> MacBadge, busy: (T) -> Bool, readAt: [UUID: Int64]) -> [T] {
    func rank(_ item: T) -> (Int, Int, Int64) {
      (busy(item) ? 1 : 0, macState(mac(item)).isAway ? 0 : 1, readAt[mac(item).id] ?? 0)
    }
    var chosen: [String: Int] = [:]
    for (index, item) in items.enumerated() {
      guard let key = key(item) else { continue }
      if let best = chosen[key], rank(items[best]) >= rank(item) {
        continue
      }
      chosen[key] = index
    }
    return items.filter { item in key(item).flatMap { chosen[$0] }.map { mac(items[$0]).id == mac(item).id } ?? true }
  }

  /// The same GitHub item as `subject` on the other Macs that list it and offer `option` there, so a mark reaches each of them.
  func copies(of subject: HomeHold.Subject, option: String, besides mac: UUID) -> [(mac: MacBadge, item: String)] {
    let key = switch subject {
    case let .card(card): Self.sharedKey(card.subject, taskID: card.taskID, id: card.id)
    case let .pick(pick): Self.sharedKey(pick.subject, taskID: nil, id: pick.id)
    }
    guard let key else { return [] }
    return homeReads().filter { $0.0.id != mac }.flatMap { other, home in
      Set(home.cards.filter { Self.sharedKey($0.subject, taskID: $0.taskID, id: $0.id) == key }.map(\.id)
        + home.picks.filter { Self.sharedKey($0.subject, taskID: nil, id: $0.id) == key }.map(\.id))
        .filter { home.offer(option, on: $0) == .offered }.map { (mac: other, item: $0) }
    }
  }

  func home(memory: HomeMemory) -> HomeModel {
    let fresh = homeReads()
    // Nothing from any Mac is fresh: the saved lists show, faded, until one answers.
    let saved = fresh.isEmpty ? savedHomeReads() : []
    let reads = fresh.isEmpty ? saved : fresh
    let readAt = Dictionary(reads.map { ($0.0.id, $0.1.generatedAt) }, uniquingKeysWith: max)
    var cards: [HomeModel.Card] = []
    var shown = Set<String>()
    for (mac, home) in reads {
      for card in home.cards {
        shown.insert("\(mac.id.uuidString.lowercased())/\(card.id)")
        if let item = homeCard(mac: mac, card: card, memory: memory) {
          cards.append(item)
        }
      }
    }
    // A pending decision the Mac's Home read doesn't carry yet, such as one a notification just announced.
    for decision in decisions {
      let card = Self.card(decision)
      let id = "\(decision.mac.id.uuidString.lowercased())/\(card.id)"
      if !shown.contains(id), let item = homeCard(mac: decision.mac, card: card, memory: memory) {
        shown.insert(id)
        cards.append(item)
      }
    }
    // A card answered here stays with its Cancel or Retry while its answer waits or failed, even once its Mac stopped offering it.
    for (id, kept) in memory.kept where !shown.contains(id) {
      guard let item = homeCard(mac: mac(kept.mac), card: kept.card, memory: memory), item.phase != .idle else { continue }
      cards.append(item)
    }
    cards.sort(by: Self.decideOrder)
    cards = Self.deadlineNext(onePerItem(cards, key: { Self.sharedKey($0.card.subject, taskID: $0.card.taskID, id: $0.card.id) }, mac: \.mac,
                                         busy: { $0.phase != .idle }, readAt: readAt))
    let listed = reads.flatMap { mac, home in
      home.picks.compactMap { pick -> HomeModel.Item<HomePick>? in
        let answer = store.isPreview ? nil : latestAnswer(mac: mac, card: pick.id)
        let phase = cardPhase("\(mac.id.uuidString.lowercased())/\(pick.id)", answer: answer, mac: mac, memory: memory)
        if case .sending = phase, !isLate(answer) {
          return nil
        }
        if case .sent = phase {
          return nil
        }
        return HomeModel.Item(mac: mac, id: "\(mac.id.uuidString.lowercased())/\(pick.id)", value: pick, answer: answer, phase: phase)
      }
    }
    let picks = onePerItem(listed, key: { Self.sharedKey($0.value.subject, taskID: nil, id: $0.value.id) }, mac: \.mac, busy: { $0.phase != .idle }, readAt: readAt)
    let rows = reads.flatMap { mac, home in
      home.rows.map { row in HomeModel.Row(mac: mac, row: row, phase: phase(mac: mac, card: row.id, memory: memory)) }
    }.sorted { $0.row.startedAt < $1.row.startedAt }
    let yourDay = reads.lazy.compactMap { mac, home in
      home.yourDay.map { HomeModel.Item(mac: mac, id: "\(mac.id.uuidString.lowercased())/\($0.id)", value: $0) }
    }.first
    let handled = reads.flatMap { mac, home in home.work.map { HomeModel.Item(mac: mac, id: "\(mac.id.uuidString.lowercased())/\($0.id)", value: $0) } }
      .sorted { ($0.value.at ?? 0) > ($1.value.at ?? 0) }
    let work = onePerItem(handled, key: { Self.sharedKey($0.value.subject, taskID: nil, id: $0.value.id) }, mac: \.mac, busy: { _ in false }, readAt: readAt)
    // A GitHub item handled on several Macs counts once.
    // ponytail: only the 20 newest handled items of each Mac are known, so a repeat older than those still counts twice.
    func repeats(_ kinds: Set<HomeHandled.Kind>) -> Int {
      let macs = Dictionary(grouping: handled.filter { kinds.contains($0.value.kind) }.compactMap { item in
        Self.sharedKey(item.value.subject, taskID: nil, id: item.value.id).map { (key: $0, mac: item.mac.id) }
      }, by: \.key)
      return macs.values.reduce(0) { $0 + Set($1.map(\.mac)).count - 1 }
    }
    let decided = reads.flatMap { mac, home in home.decisions.map { HomeModel.Item(mac: mac, id: "\(mac.id.uuidString.lowercased())/\($0.id)", value: $0) } }
      .sorted { $0.value.at > $1.value.at }
    let offline = macs.filter {
      if case .offline = macState($0) {
        true
      } else {
        false
      }
    }
    return HomeModel(macs: macs, cards: cards, picks: picks, done: reads.reduce(0) { $0 + $1.1.done } - repeats([.done]),
                     tomorrow: reads.reduce(0) { $0 + $1.1.tomorrow } - repeats([.tomorrow, .less]),
                     yourDay: yourDay, rows: rows, work: work, decisions: decided, dimmed: !macs.isEmpty && offline.count == macs.count, loaded: !reads.isEmpty,
                     saved: !saved.isEmpty, savedAt: store.isPreview ? now.addingTimeInterval(-3 * 3600) : saved.map { Date(milliseconds: $0.1.generatedAt) }.max())
  }

  /// A decision's card: its Mac's Home card once read, else one made from the signed snapshot.
  func card(for decision: Decision, memory: HomeMemory) -> HomeModel.Card? {
    let id = "decision:\(decision.id.lowercased())"
    var read: HomeCard?
    if case let .assistantHome(home) = sync.reads.state(.assistantHome, macID: decision.mac.id).data {
      read = home.cards.first { $0.id == id }
    }
    return homeCard(mac: decision.mac, card: read ?? Self.card(decision), memory: memory)
  }

  /// Where a card waits in Decide: 0 the timed asks, 1 other people's asks, 2 results to decide, 3 next steps, 4 news.
  /// As the Mac's Decide orders it: people waiting on the user, then the agents' cards, then the user's own work, then news.
  nonisolated static func group(_ card: HomeCard) -> Int {
    if card.kind == .fyi {
      return 9
    }
    switch card.group {
    case .people: return 0
    case .work: return 8
    case nil: break
    }
    return switch card.kind {
    case .question, .approval: card.deadline == nil ? 2 : 1
    case .mention, .reply: 2
    case .failed, .stuck, .review, .outdated, .draft: 3
    case .delivered, .close: 4
    default: 7
    }
  }

  /// The card with the soonest deadline right behind the first, as the Mac's Decide puts it, so a decision that runs out never waits
  /// behind the whole queue.
  nonisolated static func deadlineNext(_ cards: [HomeModel.Card]) -> [HomeModel.Card] {
    let timed = cards.indices.dropFirst().compactMap { index in cards[index].card.deadline.map { (index, $0) } }
    guard let soonest = timed.min(by: { $0.1 < $1.1 })?.0, soonest > 1 else { return cards }
    var moved = cards
    moved.insert(moved.remove(at: soonest), at: 1)
    return moved
  }

  /// By group; timed asks with the least time left first, the rest oldest first.
  nonisolated static func decideOrder(_ a: HomeModel.Card, _ b: HomeModel.Card) -> Bool {
    let (left, right) = (group(a.card), group(b.card))
    if left != right {
      return left < right
    }
    if let x = a.card.deadline, let y = b.card.deadline, x != y {
      return x < y
    }
    // A card with no known wait goes after the ones that have waited.
    return (a.card.since ?? .max) < (b.card.since ?? .max)
  }

  /// A card, unless its answer is sending or its Mac took it: once its hold ends, its folded line stands for it.
  private func homeCard(mac: MacBadge, card: HomeCard, memory: HomeMemory) -> HomeModel.Card? {
    let answer = store.isPreview ? nil : latestAnswer(mac: mac, card: card.id)
    let phase = cardPhase("\(mac.id.uuidString.lowercased())/\(card.id)", answer: answer, mac: mac, memory: memory)
    switch phase {
    case .sending where !isLate(answer), .sent: return nil
    default: return HomeModel.Card(mac: mac, card: card, answer: answer, phase: phase)
    }
  }

  /// Where the toast's answer stands.
  func phase(of answer: HomeMemory.Answer, memory: HomeMemory) -> CardPhase {
    let mac = mac(answer.mac)
    return cardPhase(answer.key, answer: store.isPreview ? nil : latestAnswer(mac: mac, card: answer.card), mac: mac, memory: memory)
  }

  /// A tap not saved yet already counts as sending, or queued while its Mac is away; then its request decides.
  func cardPhase(_ key: String, answer: OutboxEntry?, mac: MacBadge, memory: HomeMemory) -> CardPhase {
    switch memory.saving[key] {
    case let .answer(option): macState(mac).isAway ? .queued(option: option) : .sending(option: option)
    case .undo: .idle
    case nil: store.isPreview ? memory.previewPhases[key] ?? .idle : phase(answer, mac: mac)
    }
  }

  private func phase(mac: MacBadge, card: String, memory: HomeMemory) -> CardPhase {
    if store.isPreview {
      return memory.previewPhases["\(mac.id.uuidString.lowercased())/\(card)"] ?? .idle
    }
    return phase(latestAnswer(mac: mac, card: card), mac: mac)
  }

  /// An answer from before the day of the Mac's read no longer applies: a card offered again on a new day, such as a pick kept for
  /// tomorrow, shows again instead of staying hidden behind yesterday's answer. Its date is this iPhone's, in `zone`.
  static func answer(_ answer: OutboxEntry, appliesOn day: String, in zone: TimeZone = .current) -> OutboxEntry? {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = zone
    let date = calendar.dateComponents([.year, .month, .day], from: answer.request.createdAt)
    return String(format: "%04d-%02d-%02d", date.year ?? 0, date.month ?? 0, date.day ?? 0) < day ? nil : answer
  }

  /// The newest answer to a card, while it counts; a question asked in it is not an answer, nor is a failed answer the user cleared.
  /// Home's cards and picks, held lines and conversations all ask here, so they always agree.
  func latestAnswer(mac: MacBadge, card: String) -> OutboxEntry? {
    Self.latestAnswer(in: sync.outbox.visibleEntries.filter { !store.clearedAnswers.contains($0.id) }, mac: mac.id, card: card)
      .flatMap { offeredAgain($0, card: card) ? nil : $0 }
  }

  /// Only a finished answer stops counting with its Mac's day, once that day's read offers its card or pick again. A failure counts
  /// until it's cleared or answered again, whatever the date here or on its Mac, and so does an answer its Mac may still take: its
  /// card, offered again, could be answered twice.
  private func offeredAgain(_ entry: OutboxEntry, card: String) -> Bool {
    guard entry.state(now: now) == .completed, let home = homeRead(entry.request.destinationMacID), Self.answer(entry, appliesOn: home.day) == nil
    else { return false }
    return home.cards.contains { $0.id == card } || home.picks.contains { $0.id == card }
  }

  /// An answer still on its way on its Mac's next day. Its card or pick says so, with Cancel, rather than stay hidden until the
  /// request expires.
  private func isLate(_ entry: OutboxEntry?) -> Bool {
    guard let entry, entry.state(now: now).canArrive, let home = homeRead(entry.request.destinationMacID) else { return false }
    return Self.answer(entry, appliesOn: home.day) == nil
  }

  private func homeRead(_ mac: UUID) -> ReadAssistantHome? {
    if case let .assistantHome(home) = sync.reads.state(.assistantHome, macID: mac).data {
      return home
    }
    return nil
  }

  /// `entries` newest first, as the outbox lists them.
  static func latestAnswer(in entries: [OutboxEntry], mac: UUID, card: String) -> OutboxEntry? {
    entries.first { entry in
      guard entry.request.destinationMacID == mac, case let .homeAction(id, option, _, _) = entry.request.operation else { return false }
      return id == card && option != "ask" && !option.hasPrefix("finding.") && !option.hasPrefix("worth.")
    }
  }

  /// An answer its Mac hasn't taken: queued while the Mac is away; saved in iCloud it is still on its way however slow, never
  /// "failed" while iCloud is trying; one that never reached iCloud in time failed.
  nonisolated static func unanswered(_ state: OutboxEntry.State, option: String, away: Bool, waited: TimeInterval) -> CardPhase {
    if away {
      return .queued(option: option)
    }
    return state != .cloudSubmitted && waited > answerTimeout ? .failed(option: option, message: nil) : .sending(option: option)
  }

  func phase(_ entry: OutboxEntry?, mac: MacBadge) -> CardPhase {
    guard let entry, case let .homeAction(_, option, _, _) = entry.request.operation else { return .idle }
    let away = macState(mac).isAway
    switch entry.state(now: now) {
    case .localUnsent, .deliveryUnconfirmed, .cloudSubmitted:
      return Self.unanswered(entry.state(now: now), option: option, away: away, waited: now.timeIntervalSince(entry.request.createdAt))
    case .accepted, .working, .completed:
      return .sent(option: option, at: Date(milliseconds: entry.receipt?.acceptedAt ?? Self.milliseconds(now)))
    case .rejected:
      return .failed(option: option, message: entry.receipt?.message)
    case .uncertain, .outcomeUnknown, .expiredUnsent:
      return .failed(option: option, message: nil)
    }
  }

  /// Asleep when it said so before sleeping; offline when a recent look found it quiet (`isOnline`); stale when this phone hasn't
  /// heard from iCloud for five minutes.
  func macState(_ mac: MacBadge) -> MacState {
    if store.isPreview {
      return store.previewMacStates[mac.id] ?? .normal
    }
    return Self.macState(asleep: store.sleeping[mac.id] != nil, mac: mac, synced: sync.lastSyncedAt, now: now)
  }

  static func macState(asleep: Bool, mac: MacBadge, synced: Date?, now: Date) -> MacState {
    if asleep {
      return .asleep
    }
    // Before stale, as another Mac's failed read holds back `synced` but not the look that found this one quiet.
    if !mac.online {
      return .offline(since: mac.lastContact)
    }
    if let synced, !isRecent(synced, now: now) {
      return .stale(since: synced)
    }
    return .normal
  }

  /// A pending decision as a card, from the Mac's signed snapshot alone: enough to answer it before its Home read arrives.
  static func card(_ decision: Decision) -> HomeCard {
    let agent = decision.task?.agent ?? "The agent"
    let subject = HomeSubject(kind: .task, state: .waiting, ref: decision.task?.title ?? decision.entry.title, title: nil, author: nil,
                              workspaceID: decision.entry.workspaceID, number: nil, taskID: decision.entry.taskID, workItemID: nil, ticket: nil)
    let id = "decision:\(decision.id.lowercased())"
    let asked = decision.task.map { "\($0.agent) · \($0.title)" }
    if let question = decision.question {
      return HomeCard(id: id, kind: .question, subject: subject, links: [], taskID: decision.entry.taskID, deadline: decision.entry.deadline,
                      since: decision.entry.occurredAt, verdict: question.text, command: nil, facts: [],
                      options: question.options.prefix(3).enumerated().map { index, label in
                        HomeOption(id: "choice.\(index)", label: label, done: String(localized: "Sent: \(label)"), confirm: nil, opens: false)
                      }, dismiss: dismiss, context: [], asked: asked, draft: nil, reviewID: nil, findings: [], thread: nil)
    }
    let approval = decision.approval
    var facts: [HomeFact] = []
    if let hosts = approval?.hosts, !hosts.isEmpty {
      facts.append(HomeFact(icon: "globe", text: hosts.count == 1 ? String(localized: "network: \(hosts[0])") : String(localized: "network access"), tone: .warn, mono: false))
    }
    return HomeCard(id: id, kind: .approval, subject: subject, links: [], taskID: decision.entry.taskID, deadline: decision.entry.deadline,
                    since: decision.entry.occurredAt, verdict: approval?.command == nil ? decision.title : String(localized: "\(agent) wants to run a command."),
                    command: approval?.command, facts: facts,
                    options: [
                      // The Mac takes this answer only for a command its status holds whole.
                      decision.entry.approval?.command == nil ? HomeOption(id: "open", label: String(localized: "Open"), done: "", confirm: nil, opens: true)
                        : HomeOption(id: "allowOnce", label: String(localized: "Allow once"), done: String(localized: "Allowed once"), confirm: nil, opens: false),
                      HomeOption(id: "deny", label: String(localized: "Deny"), done: String(localized: "Denied"), confirm: nil, opens: false),
                    ], dismiss: dismiss, context: [], asked: asked, draft: nil, reviewID: nil, findings: [], thread: nil)
  }

  private static let dismiss = HomeOption(id: "dismiss", label: String(localized: "Dismiss"), done: String(localized: "Dismissed"), confirm: nil, opens: false)
}

extension HomeMemory {
  /// Whether a finding is resolved: the user's own Resolve or Reopen here, else its Mac's word.
  func resolved(_ finding: HomeFinding) -> Bool {
    resolvedHere[finding.id] ?? finding.resolved
  }

  /// A finding goes out with its card's Post when it can be posted, is not resolved, and the user left it in their review.
  func inReview(_ finding: HomeFinding, key: String) -> Bool {
    finding.postable && !resolved(finding) && !(outOfReview[key]?.contains(finding.id) ?? false)
  }

  func reviewLabels(key: String, card: HomeCard) -> [String] {
    card.findings.filter { inReview($0, key: key) }.map(\.label)
  }

  func reviewCount(key: String, card: HomeCard) -> Int {
    reviewLabels(key: key, card: card).count
  }
}
