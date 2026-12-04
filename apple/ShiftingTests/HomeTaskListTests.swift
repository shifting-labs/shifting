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
@testable import Shifting
import ShiftingSync
import Testing

/// Which open cards stay in Home's Tasks, as each Mac's Home read and signed status arrive. Times are seconds into the morning.
struct HomeTaskListTests {
  private static let studio = UUID(uuidString: "00000000-0000-4000-8000-000000000001")!
  private static let travel = UUID(uuidString: "00000000-0000-4000-8000-000000000002")!
  private static let task = "00000000-0000-4000-8000-000000000041"

  /// What this iPhone holds of its Macs, with the open cards as Tasks keeps them between one look and the next.
  private struct Phone {
    var homes: [UUID: ReadAssistantHome] = [:]
    var statuses: [TaskSummary] = []
    /// Where a Failed card's answer stands.
    var phase = CardPhase.idle
    var open: [String: HomeModel.Row] = [:]
    private var before: [String: HomeTaskList.Open] = [:]

    init() {}

    @discardableResult
    mutating func look() -> HomeTaskList {
      let list = list()
      open = list.remembered(open, before: before)
      before = self.list().open
      return self.list()
    }

    mutating func tap(_ mac: UUID = studio, task: String = task) throws {
      let id = HomeModel.Row.id(mac: mac, taskID: task)
      open[id] = try #require(list().items.first { $0.id == id }?.row)
      look()
    }

    private func list() -> HomeTaskList {
      let macs = homes.keys.map { HomeTaskListTests.badge($0) }
      let home = HomeModel(macs: macs, cards: macs.flatMap { mac in homes[mac.id]!.cards.map { HomeModel.Card(mac: mac, card: $0, answer: nil, phase: phase) } },
                           picks: [], done: 0, tomorrow: 0, yourDay: nil,
                           rows: macs.flatMap { mac in homes[mac.id]!.rows.map { HomeModel.Row(mac: mac, row: $0, phase: .idle) } }, work: [], decisions: [],
                           dimmed: false, loaded: !homes.isEmpty)
      return HomeTaskList(home: home, openTasks: open, reads: homes, tasks: statuses)
    }
  }

  private static func badge(_ id: UUID) -> MacBadge {
    MacBadge(id: id, name: "Studio Mac", icon: "monitor", colorIndex: 0, online: true, needsUpdate: false, lastContact: .now)
  }

  private static func ms(_ second: Int) -> Int64 {
    1_764_500_000_123 + Int64(second) * 1000
  }

  private static func row(_ task: String = task, turn: Int, step: String = "Running the tests") -> [String: Any] {
    ["id": "row:\(task)", "taskID": task, "workspaceID": "app", "title": "Backfill the new column", "step": step, "startedAt": ms(turn), "stuck": NSNull(), "links": []]
  }

  /// The sample's Home read as its Mac made it at `at`, listing these rows and, once the task failed, its Failed card.
  private static func home(at: Int, rows: [[String: Any]] = [], failed: Bool = false, cut: Bool = false) throws -> ReadAssistantHome {
    var json = SampleHome.home(.busy, travel: false, now: .now)
    json["generatedAt"] = ms(at)
    json["rows"] = rows
    if failed, var cards = json["cards"] as? [[String: Any]], var card = cards.first {
      card.merge(["id": "notice:failed", "kind": "failed", "taskID": task, "deadline": NSNull(), "command": NSNull(), "since": ms(at)] as [String: Any]) { $1 }
      cards.append(card)
      json["cards"] = cards
    }
    if cut {
      // Over its size limit the Mac drops these before any running task.
      json.merge(["decisions": [], "work": [], "picks": []] as [String: Any]) { $1 }
    }
    guard case let .assistantHome(read) = try ReadData.decode(JSONSerialization.data(withJSONObject: json), query: .assistantHome) else {
      throw CocoaError(.coderInvalidValue)
    }
    return read
  }

  private static func status(_ status: TaskStatus, turn: Int, at: Int, mac: UUID = studio) -> TaskSummary {
    TaskSummary(id: task, macID: mac, title: "Backfill the new column", repository: "owner/repo", agent: "Claude", status: status, currentRequest: "",
                latestResult: nil, updatedAt: Date(milliseconds: ms(at)), elapsedSeconds: 0, workspaceID: "app", startedAt: Date(milliseconds: ms(turn)))
  }

  /// A phone with the task's card open: its turn started at 0, its Mac's status said so at 1, and Home lists it at 100.
  private func opened() throws -> Phone {
    var phone = Phone()
    phone.homes[Self.studio] = try Self.home(at: 100, rows: [Self.row(turn: 0)])
    phone.statuses = [Self.status(.running, turn: 0, at: 1)]
    try phone.tap()
    #expect(phone.look().items.map(\.open) == [true])
    return phone
  }

  /// A task that finished, was stopped, or asks something leaves Tasks, whichever says so first: the Mac's next Home read, whose
  /// status may still be on its way or long gone, or its status, while Home still lists it. Its card doesn't open by itself when
  /// the task runs again.
  @Test(arguments: [TaskStatus.completed, .stopped, .needsInput])
  func anEndedOrAskingTaskLeavesAndIsForgotten(_ ended: TaskStatus) throws {
    let words: [[TaskSummary]] = [[], [Self.status(.running, turn: 0, at: 1)], [Self.status(ended, turn: 0, at: 150)], [Self.status(ended, turn: 0, at: 250)]]
    for statuses in words {
      var phone = try opened()
      phone.homes[Self.studio] = try Self.home(at: 200)
      phone.statuses = statuses
      let list = phone.look()
      #expect(list.items.isEmpty && list.running == 0 && phone.open.isEmpty)
      phone.homes[Self.studio] = try Self.home(at: 900, rows: [Self.row(turn: 800)])
      phone.statuses = [Self.status(.running, turn: 800, at: 801)]
      #expect(phone.look().items.map(\.open) == [false])
    }
    var phone = try opened()
    phone.statuses = [Self.status(ended, turn: 0, at: 150)]
    #expect(phone.look().items.isEmpty && phone.open.isEmpty)
  }

  /// The card that showed a task at 6:29:17: it finished 5 h 58 min before, after a follow-up turn, and its card was still open.
  @Test func aTaskThatFinishedHoursAgoIsNotRunning() throws {
    var phone = try opened()
    phone.homes[Self.studio] = try Self.home(at: 23357)
    phone.statuses = [Self.status(.completed, turn: 991, at: 1870)]
    #expect(phone.look().items.isEmpty && phone.open.isEmpty)
  }

  /// A failed task's card keeps its place, not counted as running, until the user closes it; its Failed card then waits in Decide.
  @Test func aFailedTasksCardStaysUntilClosed() throws {
    let other = "00000000-0000-4000-8000-000000000042"
    var phone = try opened()
    phone.homes[Self.studio] = try Self.home(at: 200, rows: [Self.row(turn: 0), Self.row(other, turn: 50)])
    phone.look()
    // The status says so first: failed at once, with nothing to retry until Home brings its card.
    phone.statuses = [Self.status(.failed, turn: 0, at: 210)]
    var list = phone.look()
    #expect(list.items.map(\.failed) == [true, false] && list.items.first?.failure == nil && list.running == 1)
    phone.homes[Self.studio] = try Self.home(at: 220, rows: [Self.row(other, turn: 50)], failed: true)
    list = phone.look()
    #expect(list.items.map(\.failed) == [true, false] && list.items.first?.failure?.card.id == "notice:failed" && list.running == 1)
    phone.open = [:]
    #expect(phone.look().items.map(\.row.row.taskID) == [other])
    // The status of a task no one opened says it left too, before Home does.
    phone.homes[Self.studio] = try Self.home(at: 200, rows: [Self.row(turn: 0)])
    #expect(phone.look().items.isEmpty)
  }

  /// Dismissed, or answered even while the answer waits or wasn't sent, a Failed card is gone from Decide's queue, and the open
  /// card with it: never back to a running one. The retried task's row is closed.
  @Test func anOpenCardGoesWithItsFailedCard() throws {
    for phase in [CardPhase.idle, .queued(option: "retry"), .failed(option: "retry", message: nil)] {
      var phone = try opened()
      phone.homes[Self.studio] = try Self.home(at: 200, failed: true)
      phone.statuses = [Self.status(.failed, turn: 0, at: 190)]
      #expect(phone.look().items.map(\.failed) == [true])
      phone.phase = phase
      if phase == .idle {
        phone.homes[Self.studio] = try Self.home(at: 300)
        // Another task's change republished the status since.
        phone.statuses = [Self.status(.failed, turn: 0, at: 310)]
      }
      #expect(phone.look().items.isEmpty && phone.open.isEmpty)
      phone.homes[Self.studio] = try Self.home(at: 500, rows: [Self.row(turn: 400)])
      #expect(phone.look().items.map(\.open) == [false])
    }
  }

  /// Retried on its Mac, the task whose failed card is still open shows as running again, from its new turn.
  @Test func aFailedCardStillOpenFollowsItsTasksNewTurn() throws {
    var phone = try opened()
    phone.homes[Self.studio] = try Self.home(at: 200, failed: true)
    phone.statuses = [Self.status(.failed, turn: 0, at: 190)]
    phone.look()
    phone.statuses = [Self.status(.running, turn: 300, at: 301)]
    let list = phone.look()
    #expect(list.items.map(\.failed) == [false] && list.items.first?.row.row.startedAt == Self.ms(300) && list.running == 1)
  }

  /// No Home read isn't a finish: the Mac's status decides. Without one, or with one from an earlier turn, the card isn't drawn,
  /// so no clock runs and nothing is read, but it comes back with its turn. One that comes back in another turn stays closed.
  @Test func aMissingHomeReadNeitherEndsNorRunsATask() throws {
    var phone = try opened()
    phone.homes = [:]
    #expect(phone.look().items.map(\.open) == [true], "its status says it runs")
    for statuses in [[], [Self.status(.completed, turn: -500, at: 50)], [Self.status(.failed, turn: 0, at: 150)]] {
      phone.statuses = statuses
      #expect(phone.look().items.isEmpty && phone.open.count == 1)
    }
    var back = phone
    back.homes[Self.studio] = try Self.home(at: 300, rows: [Self.row(turn: 0)])
    back.statuses = []
    #expect(back.look().items.map(\.open) == [true])
    phone.homes[Self.studio] = try Self.home(at: 900, rows: [Self.row(turn: 800)])
    phone.statuses = []
    #expect(phone.look().items.map(\.open) == [false] && phone.open.isEmpty)
    var ended = try opened()
    ended.homes = [:]
    ended.statuses = [Self.status(.completed, turn: 0, at: 150)]
    #expect(ended.look().items.isEmpty && ended.open.isEmpty)
  }

  /// A failed Home read keeps the last one, which can still list a task its Mac's newer status says has ended; an older status
  /// doesn't overrule it.
  @Test func anOldHomeReadGivesWayToANewerStatus() throws {
    var phone = try opened()
    phone.statuses = [Self.status(.needsInput, turn: 0, at: 60)]
    #expect(phone.look().items.map(\.open) == [true], "answered since")
    phone.statuses = [Self.status(.completed, turn: 0, at: 5000)]
    #expect(phone.look().items.isEmpty && phone.open.isEmpty)
  }

  /// A Home read with 20 running tasks, or one that may have dropped some to fit, doesn't end a task it leaves out: its status
  /// decides, and the card it keeps counts as running.
  @Test func aTrimmedHomeReadDoesNotEndATask() throws {
    let full = try Self.home(at: 200, rows: (100 ..< 120).map { Self.row("00000000-0000-4000-8000-000000000\($0)", turn: -$0) })
    let cut = try Self.home(at: 200, cut: true)
    for (read, listed) in [(full, 20), (cut, 0)] {
      var phone = try opened()
      phone.homes[Self.studio] = read
      let list = phone.look()
      #expect(list.items.count == listed + 1 && list.running == listed + 1 && list.items.last?.open == true)
      phone.statuses = []
      #expect(phone.look().items.count == listed && phone.open.count == 1)
      phone.statuses = [Self.status(.completed, turn: 0, at: 150)]
      #expect(phone.look().items.count == listed && phone.open.isEmpty)
    }
  }

  /// A Home read made in the second between two turns leaves the task out. With the next turn's status already here, the card
  /// stays in place on that turn's clock, without the last turn's step. Without it, the gap looks like a finish, so the card goes.
  @Test func aGapBetweenTurnsKeepsTheCardOnceTheNextTurnIsKnown() throws {
    var phone = try opened()
    phone.homes[Self.studio] = try Self.home(at: 990)
    var unknown = phone
    phone.statuses = [Self.status(.running, turn: 991, at: 992)]
    var list = phone.look()
    #expect(list.items.map(\.open) == [true] && list.items.first?.row.row.startedAt == Self.ms(991) && list.items.first?.row.row.step == nil && list.running == 1)
    phone.homes[Self.studio] = try Self.home(at: 1010, rows: [Self.row(turn: 991, step: "Fixing the tests")])
    list = phone.look()
    #expect(list.items.map(\.open) == [true] && list.items.first?.row.row.step == "Fixing the tests" && phone.open.values.first?.row.startedAt == Self.ms(991))
    unknown.statuses = [Self.status(.completed, turn: 0, at: 989)]
    #expect(unknown.look().items.isEmpty && unknown.open.isEmpty)
  }

  /// A task's read from before its row's turn started still names the last turn, so Stop has no turn to name until it catches up.
  @Test func stopNamesNoTurnFromBeforeTheRows() throws {
    let row = try #require(Self.home(at: 100, rows: [Self.row(turn: 0)]).rows.first)
    let query = ReadQuery.task(workspaceID: "app", taskID: Self.task)
    for (created, names) in [(-1, false), (0, true), (1, true)] {
      var json = SampleHome.taskRead(SampleHome.running[0], now: .now)
      json["currentTurn"] = (json["currentTurn"] as? [String: Any])?.merging(["createdAt": Self.ms(created)]) { $1 }
      guard case let .task(read) = try ReadData.decode(JSONSerialization.data(withJSONObject: json), query: query) else {
        Issue.record("Expected a task")
        return
      }
      #expect((RunningCard.turn(of: read, in: row, isPreview: false) != nil) == names, "a turn from \(created) s")
    }
    #expect(RunningCard.turn(of: nil, in: row, isPreview: false) == nil)
  }

  /// Two Macs can hold the same task, as when one was set up from the other: each has its own card, and one Mac's Home read, its
  /// status or its missing read says nothing of the other's. Nor do they share the words typed to them.
  @Test func eachMacSpeaksOnlyForItsOwnTasks() async throws {
    try await eachTaskKeepsItsOwnWords()
    var phone = try opened()
    phone.homes[Self.travel] = try Self.home(at: 100, rows: [Self.row(turn: 20)])
    #expect(phone.look().items.map(\.open) == [true, false])
    try phone.tap(Self.travel)
    phone.homes[Self.travel] = try Self.home(at: 200, failed: true)
    phone.statuses.append(Self.status(.failed, turn: 20, at: 190, mac: Self.travel))
    let list = phone.look()
    #expect(list.items.map(\.failed) == [false, true] && list.items.map(\.row.mac.id) == [Self.studio, Self.travel] && list.running == 1)
    phone.homes[Self.studio] = try Self.home(at: 300)
    #expect(phone.look().items.map(\.row.mac.id) == [Self.travel])
    phone.homes[Self.travel] = nil
    #expect(phone.look().items.isEmpty && phone.open.count == 1)
  }

  /// Words stay with one task on one Mac until they are sent or cleared. A send that fails puts its words back before what was typed
  /// meanwhile, dictated ones too. They go with their task, its workspace or their Mac, and no failed send brings those back.
  @MainActor private func eachTaskKeepsItsOwnWords() async throws {
    let other = "00000000-0000-4000-8000-000000000042"
    let (mine, others, travels) = (HomeModel.Row.id(mac: Self.studio, taskID: Self.task), HomeModel.Row.id(mac: Self.studio, taskID: other),
                                   HomeModel.Row.id(mac: Self.travel, taskID: Self.task))
    let memory = HomeMemory()
    let typed = memory.words(mine)
    typed.wrappedValue = "Keep the old column"
    #expect(memory.words(mine).wrappedValue == "Keep the old column" && memory.words(others).wrappedValue.isEmpty && memory.words(travels).wrappedValue.isEmpty)
    memory.words(others).wrappedValue = "Other task"
    memory.words(travels).wrappedValue = "Other Mac"
    #expect(typed.wrappedValue == "Keep the old column")

    // Sent as sample data sends: not at all. Its words left the field first, and more were typed since.
    let preview = try AppStore(defaults: #require(UserDefaults(suiteName: "words-\(UUID())")), recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: preview, board: .busy)
    let steer = RemoteOperation.steer(target: .task(taskID: Self.task, turnID: Self.task), text: "Keep the old column")
    typed.wrappedValue = "and its index"
    #expect(await !(CardSender(store: preview, sync: sync, overlays: Overlays()).send(steer, words: "Keep the old column", task: mine, memory: memory, to: Self.studio)))
    #expect(typed.wrappedValue == "Keep the old column and its index" && memory.words(others).wrappedValue == "Other task")

    // Deleted on its Mac, named in either case, or unpaired: gone, and a send still failing brings nothing back.
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "words-\(UUID())")), recentFile: nil, attentionFile: nil)
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    try store.removeDeletedSource(SourceDeletion(macID: Self.studio, accountScope: String(repeating: "a", count: 64), deletionID: UUID(),
                                                 source: SourceRevision(epoch: UUID(), revision: 1), kind: .task, sourceID: Self.task.uppercased(),
                                                 workspaceID: "app", deletedAt: now, issuedAt: now, expiresAt: now + SourceDeletion.retention))
    #expect(store.deletedTasks == [mine])
    memory.forgetWords(tasks: store.deletedTasks, macs: nil)
    #expect(memory.drafts == [others: "Other task", travels: "Other Mac"])
    #expect(await !(CardSender(store: store, sync: CompanionSyncService(isEnabled: false), overlays: Overlays())
        .send(steer, words: "Keep the old column", task: mine, memory: memory, to: Self.studio)))
    let answers = [Self.studio, Self.travel].map { "\($0.uuidString.lowercased())/decision:q1" }
    memory.typed = [answers[0]: "Own words", answers[1]: "Other Mac's"]
    memory.forgetWords(tasks: [], macs: [Self.travel])
    #expect(memory.drafts == [travels: "Other Mac"] && memory.typed == [answers[1]: "Other Mac's"])
    typed.wrappedValue = ""
    memory.words(travels).wrappedValue = ""
    #expect(memory.drafts.isEmpty)
  }
}
