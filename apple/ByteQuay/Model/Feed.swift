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
import SwiftUI

/// A paired Mac as cards, menus and Settings draw it.
struct MacBadge: Identifiable, Hashable {
  let id: UUID
  let name: String
  let icon: String
  let colorIndex: Int
  let online: Bool
  let needsUpdate: Bool
  let lastContact: Date

  static let palette = [BQ.color(0x1B7C83, 0x76C9C2), BQ.color(0xBC4C00, 0xF3B17B), BQ.color(0x8250DF, 0xC3A1F7)]
  /// The presence mark is refreshed every five minutes; a little longer without one means the Mac is asleep or off.
  static let awakeWindow: TimeInterval = 6 * 60

  var color: Color {
    Self.palette[colorIndex % Self.palette.count]
  }

  var dot: Color {
    needsUpdate ? BQ.warn : online ? BQ.ok : BQ.fg3
  }

  func label(now: Date = .now) -> String {
    if needsUpdate {
      return String(localized: "Update ByteQuay on this Mac")
    }
    if online {
      return String(localized: "Online")
    }
    return String(localized: "Last seen \(Feed.ago(lastContact, now: now))")
  }

  /// MacBook models draw a laptop and iMacs a monitor with a dot; anything else a monitor.
  static func icon(model: String?) -> String {
    guard let model else { return "monitor" }
    if model.hasPrefix("MacBook") {
      return "laptop"
    }
    if model.hasPrefix("iMac") {
      return "monitor-dot"
    }
    return "monitor"
  }
}

/// One delivery or outcome chip, as `StatusChip` draws it.
struct Delivery: Equatable {
  let icon: String
  let label: String
  let tone: Tone
  var spinning = false

  var chip: StatusChip {
    StatusChip(icon: icon, text: label, tone: tone, spinning: spinning)
  }

  static func of(_ entry: OutboxEntry, mac: MacBadge, done: String = String(localized: "Done"), now: Date = .now) -> Delivery {
    switch entry.state(now: now) {
    case .localUnsent: Delivery(icon: "smartphone", label: String(localized: "Not sent"), tone: .neutral)
    case .deliveryUnconfirmed: Delivery(icon: "arrow-up", label: String(localized: "Sending"), tone: .neutral)
    case .cloudSubmitted:
      mac.online ? Delivery(icon: "arrow-up", label: String(localized: "Sending"), tone: .neutral)
        : Delivery(icon: "hourglass", label: String(localized: "Waiting · \(mac.name)"), tone: .warn)
    case .accepted: Delivery(icon: "check", label: String(localized: "Delivered"), tone: .info)
    case .completed: Delivery(icon: "circle-check", label: done, tone: .ok)
    case .rejected: Delivery(icon: "triangle-alert", label: String(localized: "Refused by \(mac.name)"), tone: .warn)
    case .uncertain, .outcomeUnknown: Delivery(icon: "triangle-alert", label: String(localized: "Not confirmed"), tone: .warn)
    case .expiredUnsent: Delivery(icon: "timer-off", label: String(localized: "Expired · not delivered"), tone: .neutral)
    }
  }
}

/// What the Assistant page and the Work lists show, built from the Macs' signed snapshots and reads. A view builds one per render,
/// and each list here is worked out at most once per Feed, however many rows ask for it.
@MainActor
final class Feed {
  let store: AppStore
  let sync: CompanionSyncService
  let now: Date

  init(store: AppStore, sync: CompanionSyncService, now: Date = .now) {
    self.store = store
    self.sync = sync
    self.now = now
  }

  /// The phone's requests, newest first; filtered and sorted once.
  private lazy var entries = sync.outbox.visibleEntries

  // MARK: Macs

  lazy var macs: [MacBadge] = store.macs.enumerated().map { index, mac in
    MacBadge(id: mac.id, name: mac.name, icon: MacBadge.icon(model: store.macFacts[mac.id]?.model), colorIndex: index,
             online: store.isPreview || now.timeIntervalSince(mac.lastContact) < MacBadge.awakeWindow,
             needsUpdate: sync.macNeedsUpdate(mac.id), lastContact: mac.lastContact)
  }

  private lazy var macsByID = Dictionary(macs.map { ($0.id, $0) }) { first, _ in first }

  /// A Mac is paired but none of its data is here yet: a loading state, never "No Macs yet".
  var isWaitingForMacs: Bool {
    !store.isPreview && store.macs.isEmpty && sync.paired.contains { $0.grant.status == .active }
  }

  func mac(_ id: UUID) -> MacBadge {
    macsByID[id] ?? MacBadge(id: id, name: String(localized: "Mac"), icon: "monitor", colorIndex: 0, online: false, needsUpdate: false, lastContact: .distantPast)
  }

  // MARK: Decisions

  struct Decision: Identifiable {
    let id: String
    let mac: MacBadge
    let task: TaskSummary?
    let entry: SnapshotProjection.Attention
    /// The task read's card, once loaded: its question, options, command and scope.
    let card: ReadTaskDecision?
    let reply: OutboxEntry?

    /// The task read that carries the card.
    var read: ReadAddress {
      ReadAddress(macID: mac.id, query: .task(workspaceID: entry.workspaceID, taskID: entry.taskID))
    }

    var isQuestion: Bool {
      card.map { $0.kind == "question" } ?? (entry.ask == .question)
    }

    /// The question to answer: the task read's once loaded, else the one the Mac's status carries.
    var question: SnapshotProjection.Attention.Question? {
      if let question = card?.questions.first {
        return try? SnapshotProjection.Attention.Question(id: question.id, text: question.text, options: question.options.map(\.label))
      }
      return entry.question
    }

    /// What an approval asks to run and where: the task read's once loaded, else what the Mac's status carries.
    var approval: (command: String?, repository: String?, hosts: [String])? {
      if let card {
        return (card.command, card.scope?.repository, card.scope?.hosts ?? [])
      }
      return entry.approval.map { ($0.command, $0.repository, $0.hosts) }
    }

    /// The answer as a request: from the task read once loaded, else from the status, whose deadline is the card's.
    func request(answering answer: DecisionAnswer) -> RemoteOperation? {
      if let card {
        return .replyToDecision(decisionID: card.decisionID, taskID: card.taskID, turnID: card.turnID, sourceDeadline: card.sourceDeadline, answer: answer)
      }
      guard let turnID = entry.turnID, let deadline = entry.deadline else { return nil }
      return .replyToDecision(decisionID: entry.decisionID ?? entry.id, taskID: entry.taskID, turnID: turnID, sourceDeadline: deadline, answer: answer)
    }

    var deadline: Date {
      Date(milliseconds: entry.deadline ?? entry.occurredAt)
    }

    var title: String {
      if let question {
        return question.text
      }
      if approval?.command != nil, let agent = task?.agent {
        return String(localized: "Allow \(agent) to run this command?")
      }
      return card?.title ?? entry.title
    }
  }

  /// Whether an attention item is a decision still waiting for an answer; the tab bar counts these without building cards.
  static func isPending(_ item: SnapshotProjection.Attention, now: Date) -> Bool {
    item.kind == .decision && item.status == .pending && (item.deadline ?? 0) > milliseconds(now)
  }

  /// Pending decisions, soonest deadline first, with any answer this phone sent.
  lazy var decisions: [Decision] = store.attentionNow.flatMap { macID, items in
    items.filter { Feed.isPending($0, now: now) }.map { item in
      let task = store.tasks.first { $0.macID == macID && $0.id == item.taskID }
      let card = taskDetail(macID: macID, workspaceID: item.workspaceID, taskID: item.taskID)?.decisions.first { $0.decisionID == item.id }
      let reply = entries.last { entry in
        guard entry.request.destinationMacID == macID, case let .replyToDecision(decisionID, _, _, _, _) = entry.request.operation else { return false }
        return decisionID == item.id
      }
      return Decision(id: item.id, mac: mac(macID), task: task, entry: item, card: card, reply: reply)
    }
  }.sorted { ($0.entry.deadline ?? 0) < ($1.entry.deadline ?? 0) }

  // MARK: Tasks

  struct Run: Identifiable {
    let task: TaskSummary
    let mac: MacBadge
    let detail: ReadTaskDetail?
    let latest: OutboxEntry?
    var id: String {
      task.scopedID
    }

    /// What the agent is doing now, for a card or row: its newest step from the Mac's log ("Reading IndexWriter.java",
    /// "Running mvn test"), else the plan step it is on.
    var step: String? {
      detail?.currentTurn?.activity?.first?.title ?? detail?.currentTurn?.plan?.first { $0.state == .inProgress }?.text
    }

    /// The step the agent is on, else what it was asked.
    var line: String {
      if let step = detail?.currentTurn?.plan?.first(where: { $0.state == .inProgress }) {
        return step.text
      }
      return detail?.currentTurn?.request?.text ?? task.currentRequest
    }
  }

  lazy var running: [Run] = store.tasks.filter { $0.status == .running || $0.status == .stopped || $0.status == .failed }.map { run($0) }

  func run(_ task: TaskSummary) -> Run {
    let detail = task.workspaceID.flatMap { taskDetail(macID: task.macID, workspaceID: $0, taskID: task.id) }
    let latest = entries.last { entry in
      guard entry.request.destinationMacID == task.macID else { return false }
      return switch entry.request.operation {
      case let .stop(.task(taskID, _)), let .steer(.task(taskID, _), _): taskID == task.id
      case let .continueTask(_, taskID, _, _): taskID == task.id
      default: false
      }
    }
    return Run(task: task, mac: mac(task.macID), detail: detail, latest: latest)
  }

  struct Result: Identifiable {
    let run: Run
    let entry: SnapshotProjection.Attention
    var id: String {
      entry.id
    }

    var result: ReadTaskLatestResult? {
      run.detail?.latestResult
    }

    /// A review's findings, when the Mac counted them; nil for other tasks.
    var findings: ReadTaskLatestResult.Findings? {
      result?.findings
    }

    /// The design's title line: the reviewed pull request's title, else the task's.
    var title: String {
      findings == nil ? run.task.title : result?.pullRequest?.title ?? run.task.title
    }

    /// The design's meta line beside the Mac: a review's repository and pull request, else the task's repository.
    var subject: (repository: String, pullRequest: Int?) {
      if findings != nil, let pull = result?.pullRequest {
        return (pull.repository, pull.number)
      }
      return (run.task.repository, nil)
    }

    /// The design's evidence chips: a review's findings; else the task's state, turns, run time and the pull request it opened.
    var facts: [Fact] {
      guard let result else { return [] }
      if let findings {
        return [Feed.fact(findings)]
      }
      let state = switch run.task.status {
      case .failed: Fact(icon: "circle-x", text: String(localized: "Failed"), tone: .bad)
      case .stopped: Fact(icon: "circle-stop", text: String(localized: "Stopped"), tone: .neutral)
      default: switch result.readyForDelivery {
        case false?: Fact(icon: "circle-alert", text: String(localized: "Needs work"), tone: .neutral)
        case true?: Fact(icon: "circle-check", text: String(localized: "Ready"), tone: .ok)
        case nil: Fact(icon: "circle-check", text: String(localized: "Done"), tone: .ok)
        }
      }
      var facts = [state]
      if result.turns > 0 {
        facts.append(Fact(icon: "message-square", text: result.turns == 1 ? String(localized: "1 turn") : String(localized: "\(result.turns) turns"), tone: .neutral))
      }
      let seconds = Double(run.task.runSeconds(finishedAt: Date(milliseconds: result.updatedAt)))
      facts.append(Fact(icon: "clock", text: seconds < 60 ? String(localized: "<1 min") : Feed.span(seconds), tone: .neutral))
      if let pull = result.pullRequest {
        facts.append(Feed.fact(pull))
      }
      return facts
    }

    /// One line for a list row: the facts without the run time, which the row shows on its own.
    var line: String {
      facts.filter { $0.icon != "clock" }.map(\.text).joined(separator: " · ")
    }
  }

  /// An evidence chip: an icon and short text, green or red only when good or bad.
  struct Fact: Hashable {
    let icon: String
    let text: String
    let tone: Tone
  }

  /// A review's findings: "All good", or the count with its most severe level, such as "3 findings · 2 critical"; red for critical or high.
  nonisolated static func fact(_ findings: ReadTaskLatestResult.Findings) -> Fact {
    guard findings.total > 0 else { return Fact(icon: "circle-check", text: String(localized: "All good"), tone: .ok) }
    let total = findings.total == 1 ? String(localized: "1 finding") : String(localized: "\(findings.total) findings")
    let levels = [(findings.critical, String(localized: "critical")), (findings.high, String(localized: "high")), (findings.medium, String(localized: "medium")),
                  (findings.low, String(localized: "low"))]
    let worst = levels.first { $0.0 > 0 }
    return Fact(icon: "circle-alert", text: worst.map { "\(total) · \($0.0) \($0.1)" } ?? total, tone: findings.critical + findings.high > 0 ? .bad : .neutral)
  }

  /// The pull request a task opened: its number and title.
  nonisolated static func fact(_ pull: ReadTaskLatestResult.PullRequest) -> Fact {
    Fact(icon: "git-pull-request", text: "#\(pull.number) \(pull.title)", tone: .neutral)
  }

  /// Results not dismissed on this phone, newest first; `keeping` is one just dismissed that can still be undone.
  var results: [Result] {
    results(keeping: nil)
  }

  func results(keeping undo: String?) -> [Result] {
    store.attentionNow.flatMap { macID, items in
      items.filter { item in
        let key = Feed.resultKey(macID: macID, id: item.id)
        return item.kind == .result && (!store.dismissedResults.contains(key) || key == undo)
      }.compactMap { item -> Result? in
        guard let task = store.tasks.first(where: { $0.macID == macID && $0.id == item.taskID }) else { return nil }
        return Result(run: run(task), entry: item)
      }
    }.sorted { $0.entry.occurredAt > $1.entry.occurredAt }
  }

  nonisolated static func resultKey(macID: UUID, id: String) -> String {
    "\(macID.uuidString)/\(id)"
  }

  // MARK: Today

  struct TodayItem: Identifiable {
    let mac: MacBadge
    let day: String
    let item: ReadAssistantTodayItem
    let tick: OutboxEntry?
    var id: String {
      "\(mac.id.uuidString)/\(item.id)"
    }

    /// Done on the Mac, or ticked here and not refused.
    var done: Bool {
      if let tick, case let .markToday(_, _, done) = tick.request.operation, ![.rejected, .expiredUnsent].contains(tick.state()) {
        return done
      }
      return item.status == "done"
    }

    var kind: Kind {
      switch item.reference?.kind {
      case "pullRequest": .pullRequest
      case "task": .task
      case "workItem": .issue
      default: .todo
      }
    }

    enum Kind {
      case pullRequest, task, issue, todo

      var icon: String {
        switch self {
        case .pullRequest: "git-pull-request"
        case .task: "square-terminal"
        case .issue: "circle-dot"
        case .todo: "list-todo"
        }
      }

      var label: String {
        switch self {
        case .pullRequest: String(localized: "Pull request")
        case .task: String(localized: "Task")
        case .issue: String(localized: "Issue")
        case .todo: String(localized: "To-do")
        }
      }
    }
  }

  struct Today {
    let day: String
    let items: [TodayItem]
    var done: Int {
      items.filter(\.done).count
    }
  }

  /// Every paired Mac's plan for today in one list.
  /// Whether Today may still arrive soon after launch: no Mac has answered it yet, saved or new, and Home holds its place.
  var todayExpected: Bool {
    guard !store.isPreview, now.timeIntervalSince(Self.launchedAt) < 15 else { return false }
    return macs.contains { mac in
      let state = sync.reads.state(.assistantToday, macID: mac.id)
      return state.generatedAt == nil && state.message == nil
    }
  }

  /// When this run began; Today's held place lasts only the first seconds, so an offline Mac doesn't leave it loading.
  static let launchedAt = Date.now

  var today: Today? {
    var day: String?
    var items: [TodayItem] = []
    for badge in macs {
      guard case let .assistantToday(value) = sync.reads.state(.assistantToday, macID: badge.id).data, value.state == "READY" else { continue }
      day = day ?? value.day
      for item in value.items {
        let tick = entries.last { entry in
          guard entry.request.destinationMacID == badge.id, case let .markToday(day, id, _) = entry.request.operation else { return false }
          return day == value.day && id == item.id
        }
        items.append(TodayItem(mac: badge, day: value.day, item: item, tick: tick))
      }
    }
    guard let day, !items.isEmpty else { return nil }
    return Today(day: day, items: items)
  }

  // MARK: Helpers

  func taskDetail(macID: UUID, workspaceID: String, taskID: String) -> ReadTaskDetail? {
    guard case let .task(detail) = sync.reads.state(.task(workspaceID: workspaceID, taskID: taskID), macID: macID).data else { return nil }
    return detail
  }

  nonisolated static func milliseconds(_ date: Date) -> Int64 {
    Int64(date.timeIntervalSince1970 * 1000)
  }

  nonisolated static func firstLine(_ text: String) -> String {
    String(text.split(separator: "\n", omittingEmptySubsequences: true).first ?? Substring(text))
  }

  /// "12 min", "1 h", "3 d": how long ago or how long something has run.
  /// The design's sync line: Offline, or how old the last update is once it is stale.
  var syncLine: (icon: String, text: String)? {
    guard !store.isPreview, sync.isEnabled, !sync.paired.isEmpty else { return nil }
    if sync.isOffline {
      return ("wifi-off", String(localized: "Offline"))
    }
    if let synced = sync.lastSyncedAt, now.timeIntervalSince(synced) > 120 {
      return ("clock", String(localized: "Updated \(Feed.ago(synced, now: now))"))
    }
    return nil
  }

  /// "25m", "3h", "Yesterday", "Mon": how long ago, as a pull request row shows it.
  nonisolated static func age(_ date: Date, now: Date = .now) -> String {
    let minutes = Int(now.timeIntervalSince(date) / 60)
    if minutes < 60 {
      return minutes < 1 ? String(localized: "now") : String(localized: "\(minutes)m")
    }
    if Calendar.current.isDate(date, inSameDayAs: now) || minutes < 6 * 60 {
      return String(localized: "\(minutes / 60)h")
    }
    return clock(date, now: now)
  }

  /// "5h", "2d", "1w": an issue's age, as compact as its row needs.
  nonisolated static func shortAge(_ date: Date, now: Date = .now) -> String {
    let minutes = max(0, Int(now.timeIntervalSince(date) / 60))
    return switch minutes {
    case ..<1: String(localized: "now")
    case ..<60: String(localized: "\(minutes)m")
    case ..<(24 * 60): String(localized: "\(minutes / 60)h")
    case ..<(7 * 24 * 60): String(localized: "\(minutes / (24 * 60))d")
    default: String(localized: "\(minutes / (7 * 24 * 60))w")
    }
  }

  /// "9:31", "6:20 PM", "Mon": when this iPhone last opened a pull request.
  nonisolated static func visited(_ date: Date, now: Date = .now) -> String {
    guard Calendar.current.isDateInYesterday(date) else { return clock(date, now: now) }
    return date.formatted(date: .omitted, time: .shortened).replacingOccurrences(of: "\u{202F}AM", with: "").replacingOccurrences(of: " AM", with: "")
  }

  nonisolated static func span(_ seconds: TimeInterval) -> String {
    let minutes = max(0, Int(seconds / 60))
    if minutes < 60 {
      return minutes == 0 ? String(localized: "now") : String(localized: "\(minutes) min")
    }
    let hours = minutes / 60
    if hours < 24 {
      return String(localized: "\(hours) h")
    }
    return String(localized: "\(hours / 24) d")
  }

  nonisolated static func ago(_ date: Date, now: Date = .now) -> String {
    let text = span(now.timeIntervalSince(date))
    return text == String(localized: "now") ? String(localized: "just now") : String(localized: "\(text) ago")
  }

  /// "4:12": minutes and seconds left.
  nonisolated static func countdown(_ seconds: TimeInterval) -> String {
    let value = max(0, Int(seconds.rounded(.up)))
    return String(format: "%d:%02d", value / 60, value % 60)
  }

  /// "8:53", "Yesterday", "Mon": when something happened, as lists show it.
  nonisolated static func clock(_ date: Date, now: Date = .now) -> String {
    let calendar = Calendar.current
    // Like the design, a morning time drops its "AM"; an afternoon one keeps "PM".
    if calendar.isDate(date, inSameDayAs: now) {
      return date.formatted(date: .omitted, time: .shortened).replacingOccurrences(of: "\u{202F}AM", with: "").replacingOccurrences(of: " AM", with: "")
    }
    if calendar.isDateInYesterday(date) {
      return String(localized: "Yesterday")
    }
    if now.timeIntervalSince(date) < 6 * 86400 {
      return date.formatted(.dateTime.weekday(.abbreviated))
    }
    return date.formatted(.dateTime.month(.abbreviated).day())
  }
}

extension TaskSummary {
  /// How long it ran: until its result for a finished task, until now for one still going.
  func runSeconds(finishedAt: Date?) -> Int {
    guard let finishedAt, status != .running, status != .needsInput else { return elapsedSeconds }
    // The snapshot's time counts to when it was published, so the start is that time minus the elapsed seconds.
    let started = updatedAt.addingTimeInterval(-Double(elapsedSeconds))
    return max(0, Int(finishedAt.timeIntervalSince(started)))
  }
}
