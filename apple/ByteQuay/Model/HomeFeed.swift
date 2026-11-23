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
import Foundation
import Observation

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

/// A Mac's state when it isn't the normal one, for the status block's chip and the Mac button's dot.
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
    var phase = CardPhase.idle
  }

  let macs: [MacBadge]
  let picksDone: Int
  let picksTotal: Int
  let doneToday: Int
  let summary: String?
  let macState: (mac: MacBadge, state: MacState)?
  let needs: [Card]
  let rows: [Row]
  let recap: Item<HomeRecap>?
  let results: [Card]
  let lines: [Item<HomeLine>]
  let focus: Item<HomeFocus>?
  let picks: [Item<HomePick>]
  /// Every Mac is offline, so the last known state shows greyed.
  let dimmed: Bool
  /// A Home read has arrived from at least one Mac.
  let loaded: Bool

  var caughtUp: Bool {
    needs.isEmpty && picksTotal > 0 && picksDone == picksTotal
  }

  /// One Mac paired and nothing from it yet: its name and "Connected", with no headers and no zeros.
  var firstRun: Bool {
    needs.isEmpty && rows.isEmpty && results.isEmpty && lines.isEmpty && recap == nil && focus == nil && picks.isEmpty && picksTotal == 0
      && summary == nil && doneToday == 0
  }

  var showsMacNames: Bool {
    macs.count > 1
  }
}

/// What Home holds between reads: the cards answered here, the newest answer for its toast, and the taps not saved yet.
@MainActor @Observable
final class HomeMemory {
  /// The newest answer tapped on a card, which the toast above the composer follows.
  struct Answer: Equatable {
    /// The card's `HomeModel.Card.id`.
    let key: String
    let mac: UUID
    let card: String
    let option: String
    let label: String
    let undoable: Bool
    var cancelling = false
    /// Answered in a conversation, where it stays as a receipt row instead of a toast.
    var inPlace = false
  }

  /// A tap whose request isn't saved yet: an answer, which already counts as sending, or an Undo.
  enum Saving: Equatable {
    case answer(option: String)
    case undo
  }

  /// Cards answered here, by `HomeModel.Card.id`, so an Undo puts one back at once even after its Mac's read dropped it.
  private(set) var kept: [String: (mac: UUID, card: HomeCard)] = [:]
  var answer: Answer?
  /// Taps whose request isn't saved yet, by `HomeModel.Card.id`.
  var saving: [String: Saving] = [:]
  /// Sample data's answers, played out here since nothing is sent.
  var previewPhases: [String: CardPhase] = [:]
  /// A card a notification landed on, highlighted for 2 s.
  var highlighted: String?
  /// Needs you shows all its cards, not just three.
  var moreOpen = false
  /// Design captures hold the landing highlight and the answer's toast still, and leave out the status block where the design does.
  var frozen = false {
    didSet { frozenAt = frozen ? .now : nil }
  }

  /// When a design capture froze the clock, so countdowns read as they did at launch.
  private(set) var frozenAt: Date?
  var hidesStatus = false

  func keep(_ card: HomeModel.Card) {
    kept[card.id] = (card.mac.id, card.card)
  }
}

extension Feed {
  /// How long a sent answer may go without a receipt while its Mac is awake before it counts as unanswered.
  static let answerTimeout: TimeInterval = 60

  func home(memory: HomeMemory) -> HomeModel {
    var reads: [(MacBadge, ReadAssistantHome)] = []
    for mac in macs {
      if case let .assistantHome(value) = sync.reads.state(.assistantHome, macID: mac.id).data {
        reads.append((mac, value))
      }
    }
    var needs: [HomeModel.Card] = []
    var results: [HomeModel.Card] = []
    var shown = Set<String>()
    for (mac, home) in reads {
      for card in home.cards {
        shown.insert("\(mac.id.uuidString.lowercased())/\(card.id)")
        guard let item = homeCard(mac: mac, card: card, memory: memory, day: home.day) else { continue }
        if card.kind == .delivered {
          results.append(item)
        } else {
          needs.append(item)
        }
      }
    }
    // A pending decision the Mac's Home read doesn't carry yet, such as one a notification just announced.
    for decision in decisions {
      let card = Self.card(decision)
      let id = "\(decision.mac.id.uuidString.lowercased())/\(card.id)"
      if !shown.contains(id), let item = homeCard(mac: decision.mac, card: card, memory: memory) {
        shown.insert(id)
        needs.append(item)
      }
    }
    // A card answered here comes back at once on an Undo, before its Mac's next read offers it again; and with its Cancel or Retry
    // while its answer waits or failed, even once its Mac stopped offering it.
    for (id, kept) in memory.kept where !shown.contains(id) {
      guard let item = homeCard(mac: mac(kept.mac), card: kept.card, memory: memory) else { continue }
      if item.phase == .idle, memory.saving[id] != .undo,
         Self.newestRequest(in: sync.outbox.visibleEntries, mac: kept.mac, card: kept.card.id, now: now)?.undo != true
      {
        continue
      }
      if kept.card.kind == .delivered {
        results.append(item)
      } else {
        needs.append(item)
      }
    }
    needs.sort(by: Self.needsOrder)
    let rows = reads.flatMap { mac, home in
      home.rows.map { row in HomeModel.Row(mac: mac, row: row, phase: phase(mac: mac, card: row.id, memory: memory)) }
    }.sorted { $0.row.startedAt < $1.row.startedAt }
    let recap = reads.lazy.compactMap { mac, home in
      home.recap.map { HomeModel.Item(mac: mac, id: $0.id, value: $0, phase: self.phase(mac: mac, card: $0.id, memory: memory)) }
    }.first
    let lines = reads.flatMap { mac, home in home.lines.enumerated().map { HomeModel.Item(mac: mac, id: "\(mac.id)/line/\($0.offset)", value: $0.element) } }
    let fyi = lines.filter { $0.value.kind == .fyi }
    let focus = reads.lazy.compactMap { mac, home in
      home.focus.map { HomeModel.Item(mac: mac, id: $0.id, value: $0, phase: self.phase(mac: mac, card: $0.id, memory: memory)) }
    }.first
    let picks = reads.flatMap { mac, home in home.picks.map { HomeModel.Item(mac: mac, id: $0.id, value: $0, phase: phase(mac: mac, card: $0.id, memory: memory)) } }
    let offline = macs.filter {
      if case .offline = macState($0) {
        true
      } else {
        false
      }
    }
    return HomeModel(macs: macs, picksDone: reads.reduce(0) { $0 + $1.1.picksDone }, picksTotal: reads.reduce(0) { $0 + $1.1.picksTotal },
                     doneToday: reads.reduce(0) { $0 + $1.1.doneToday }, summary: reads.lazy.compactMap(\.1.summary).first { !$0.isEmpty },
                     macState: macs.lazy.map { ($0, self.macState($0)) }.first { $0.1 != .normal },
                     needs: needs, rows: rows, recap: recap, results: results, lines: lines.filter { $0.value.kind != .fyi } + fyi,
                     focus: focus, picks: picks, dimmed: !macs.isEmpty && offline.count == macs.count, loaded: !reads.isEmpty)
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

  /// Least time left first, then the longest waiting.
  nonisolated static func needsOrder(_ a: HomeModel.Card, _ b: HomeModel.Card) -> Bool {
    switch (a.card.deadline, b.card.deadline) {
    case let (x?, y?): x < y
    case (.some, nil): true
    case (nil, .some): false
    // A card with no known wait goes after the ones that have waited.
    case (nil, nil): (a.card.since ?? .max) < (b.card.since ?? .max)
    }
  }

  /// A card, unless its answer is sending or its Mac took it: an answered card leaves the page at once, and its toast follows it.
  /// `day`: the day of the Mac's read that offers the card, when it comes from one.
  private func homeCard(mac: MacBadge, card: HomeCard, memory: HomeMemory, day: String? = nil) -> HomeModel.Card? {
    let answer = store.isPreview ? nil : latestAnswer(mac: mac, card: card.id).flatMap { found in day.map { Self.answer(found, appliesOn: $0) } ?? found }
    let phase = cardPhase("\(mac.id.uuidString.lowercased())/\(card.id)", answer: answer, mac: mac, memory: memory)
    switch phase {
    case .sending, .sent: return nil
    default: return HomeModel.Card(mac: mac, card: card, answer: answer, phase: phase)
    }
  }

  /// Where the toast's answer stands.
  func phase(of answer: HomeMemory.Answer, memory: HomeMemory) -> CardPhase {
    let mac = mac(answer.mac)
    return cardPhase(answer.key, answer: store.isPreview ? nil : latestAnswer(mac: mac, card: answer.card), mac: mac, memory: memory)
  }

  /// A tap not saved yet already counts as sending, or queued while its Mac is away; then its request decides.
  private func cardPhase(_ key: String, answer: OutboxEntry?, mac: MacBadge, memory: HomeMemory) -> CardPhase {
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
  /// tomorrow, shows again instead of staying hidden behind yesterday's answer.
  static func answer(_ answer: OutboxEntry, appliesOn day: String) -> OutboxEntry? {
    dayFormat.string(from: answer.request.createdAt) < day ? nil : answer
  }

  private static let dayFormat: DateFormatter = {
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "en_US_POSIX")
    formatter.dateFormat = "yyyy-MM-dd"
    return formatter
  }()

  /// The newest answer to a card, unless an Undo or Cancel came after it.
  func latestAnswer(mac: MacBadge, card: String) -> OutboxEntry? {
    Self.latestAnswer(in: sync.outbox.visibleEntries, mac: mac.id, card: card, now: now)
  }

  static func latestAnswer(in entries: [OutboxEntry], mac: UUID, card: String, now: Date = .now) -> OutboxEntry? {
    newestRequest(in: entries, mac: mac, card: card, now: now).flatMap { $0.undo ? nil : $0.entry }
  }

  /// The newest request about a card: an answer, or an Undo of one. An Undo the Mac refused, or one that never left this phone,
  /// doesn't count, so its answer still stands. `entries` newest first, as the outbox lists them.
  static func newestRequest(in entries: [OutboxEntry], mac: UUID, card: String, now: Date = .now) -> (entry: OutboxEntry, undo: Bool)? {
    for entry in entries where entry.request.destinationMacID == mac {
      if case let .homeAction(id, _, _, undo) = entry.request.operation, id == card {
        if undo, [.rejected, .expiredUnsent].contains(entry.state(now: now)) {
          continue
        }
        return (entry, undo)
      }
    }
    return nil
  }

  /// The Mac's words when it refused the card's newest request, an Undo; nil otherwise.
  static func refusedUndo(in entries: [OutboxEntry], mac: UUID, card: String, now: Date = .now) -> String? {
    for entry in entries where entry.request.destinationMacID == mac {
      if case let .homeAction(id, _, _, undo) = entry.request.operation, id == card {
        return undo && entry.state(now: now) == .rejected ? entry.receipt?.message ?? String(localized: "That can no longer be taken back") : nil
      }
    }
    return nil
  }

  func phase(_ entry: OutboxEntry?, mac: MacBadge) -> CardPhase {
    guard let entry, case let .homeAction(_, option, _, _) = entry.request.operation else { return .idle }
    let away = macState(mac).isAway
    switch entry.state(now: now) {
    case .localUnsent, .deliveryUnconfirmed, .cloudSubmitted:
      if away {
        return .queued(option: option)
      }
      return now.timeIntervalSince(entry.request.createdAt) > Self.answerTimeout ? .failed(option: option, message: nil) : .sending(option: option)
    case .accepted, .completed:
      return .sent(option: option, at: Date(milliseconds: entry.receipt?.acceptedAt ?? Self.milliseconds(now)))
    case .rejected:
      return .failed(option: option, message: entry.receipt?.message)
    case .uncertain, .outcomeUnknown, .expiredUnsent:
      return .failed(option: option, message: nil)
    }
  }

  /// Asleep when it said so before sleeping; offline when nothing came from it for a while; stale when this phone hasn't
  /// heard from iCloud for five minutes.
  func macState(_ mac: MacBadge) -> MacState {
    if store.isPreview {
      return store.previewMacStates[mac.id] ?? .normal
    }
    return Self.macState(asleep: store.sleeping.contains(mac.id), mac: mac, synced: sync.lastSyncedAt, now: now)
  }

  static func macState(asleep: Bool, mac: MacBadge, synced: Date?, now: Date) -> MacState {
    if asleep {
      return .asleep
    }
    // Only a phone that has heard from iCloud since it opened can tell that its Mac went quiet; one that hasn't for five
    // minutes says so first, as the Mac may well be fine.
    guard let synced else { return .normal }
    if now.timeIntervalSince(synced) >= 300 {
      return .stale(since: synced)
    }
    if !mac.online {
      return .offline(since: mac.lastContact)
    }
    return .normal
  }

  /// A pending decision as a card, from the Mac's signed snapshot alone: enough to answer it before its Home read arrives.
  static func card(_ decision: Decision) -> HomeCard {
    let agent = decision.task?.agent ?? "The agent"
    let subject = HomeSubject(kind: .task, state: .waiting, ref: decision.task?.title ?? decision.entry.title, title: nil, workspaceID: decision.entry.workspaceID,
                              number: nil, taskID: decision.entry.taskID, workItemID: nil)
    let id = "decision:\(decision.id.lowercased())"
    if let question = decision.question {
      return HomeCard(id: id, kind: .question, subject: subject, taskID: decision.entry.taskID, deadline: decision.entry.deadline,
                      since: decision.entry.occurredAt, verdict: question.text, command: nil, facts: [],
                      options: question.options.prefix(3).enumerated().map { index, label in
                        HomeOption(id: "choice.\(index)", label: label, done: String(localized: "Answered: \(label)"), confirm: nil, undoable: false, opens: false)
                      }, context: [], draft: nil, dismiss: dismiss)
    }
    let approval = decision.approval
    var facts: [HomeFact] = []
    if let hosts = approval?.hosts, !hosts.isEmpty {
      facts.append(HomeFact(icon: "globe", text: hosts.count == 1 ? String(localized: "network: \(hosts[0])") : String(localized: "network access"), tone: .warn, mono: false))
    }
    return HomeCard(id: id, kind: .approval, subject: subject, taskID: decision.entry.taskID, deadline: decision.entry.deadline, since: decision.entry.occurredAt,
                    verdict: approval?.command == nil ? decision.title : String(localized: "\(agent) wants to run a command."), command: approval?.command, facts: facts,
                    options: [
                      HomeOption(id: "allowOnce", label: String(localized: "Allow once"),
                                 done: String(localized: "Allowed once"), confirm: nil, undoable: false, opens: false),
                      HomeOption(id: "deny", label: String(localized: "Deny"),
                                 done: String(localized: "Denied"), confirm: nil, undoable: false, opens: false),
                    ], context: [], draft: nil, dismiss: dismiss)
  }

  private static let dismiss = HomeOption(id: "dismiss", label: String(localized: "Dismiss"), done: String(localized: "Dismissed"), confirm: nil,
                                          undoable: true, opens: false)
}
