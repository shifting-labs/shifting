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

@MainActor
struct HomeFeedTests {
  private let now = Calendar.current.date(bySettingHour: 9, minute: 41, second: 0, of: .now)!

  private func sample(_ board: SampleHome.Board) throws -> (AppStore, CompanionSyncService) {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "home-\(UUID())")), recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, now: now, board: board)
    return (store, sync)
  }

  /// Both sample Macs list the same Home, read at these times; `edit` changes it first.
  private func bothMacs(_ sync: CompanionSyncService, studioAt: Date, travelAt: Date, edit: (UUID, inout [String: Any]) -> Void = { _, _ in }) throws {
    for (mac, at) in [(SampleData.studio, studioAt), (SampleData.travel, travelAt)] {
      var home = SampleHome.home(.busy, travel: false, now: now)
      home["generatedAt"] = SampleData.ms(at)
      edit(mac, &home)
      let data = try ReadData.decode(JSONSerialization.data(withJSONObject: home), query: .assistantHome)
      sync.reads.adopt(ReadViewState(data: data, generatedAt: .distantFuture), query: .assistantHome, macID: mac)
    }
  }

  /// A GitHub item two Macs list shows once, from the awake Mac with the newest read, though each Mac names it its own way; a task's
  /// card or a ticket stays each Mac's own, and so do one Mac's different items about the same pull request.
  @Test func aSharedItemShowsOnceFromTheAwakeMacWithTheNewestRead() throws {
    let (store, sync) = try sample(.stress)
    try bothMacs(sync, studioAt: now.addingTimeInterval(-600), travelAt: now) { mac, home in
      var cards = home["cards"] as? [[String: Any]] ?? []
      // An issue's id names its Mac's workspace.
      for index in cards.indices where cards[index]["id"] as? String == "pick:issue:owner/repo#61" {
        cards[index]["id"] = "pick:issue:\(mac.uuidString.lowercased()):owner/repo#61"
      }
      // Beside its ask, the Mac says the same pull request's branch is behind.
      if var behind = cards.first(where: { $0["id"] as? String == "pick:pr:owner/repo#41" }) {
        behind["id"] = "needs:owner/repo#41"
        cards.append(behind)
      }
      home["cards"] = cards
    }
    let home = Feed(store: store, sync: sync, now: now).home(memory: HomeMemory())
    let shared = home.picks.filter { $0.value.id == "pick:pr:p1" }
    #expect(shared.count == 1 && shared.first?.mac.id == SampleData.travel)
    #expect(home.picks.count { $0.value.id == "pick:jira:p3" } == 2)
    #expect(home.cards.filter { $0.card.id.hasPrefix("pick:issue:") }.map(\.mac.id) == [SampleData.travel])
    let pull = home.cards.filter { ["needs:owner/repo#41", "pick:pr:owner/repo#41"].contains($0.card.id) }
    #expect(pull.map(\.card.id).sorted() == ["needs:owner/repo#41", "pick:pr:owner/repo#41"] && pull.allSatisfy { $0.mac.id == SampleData.travel })
    #expect(home.cards.count { $0.card.id == "decision:ap1" } == 2)
    store.previewMacStates[SampleData.travel] = .asleep
    #expect(Feed(store: store, sync: sync, now: now).home(memory: HomeMemory()).picks.first { $0.value.id == "pick:pr:p1" }?.mac.id == SampleData.studio)
  }

  /// What two Macs both finished counts once in Today's tally, and shows once among the finished.
  @Test func aSharedItemDoneOnTwoMacsCountsOnce() throws {
    let (store, sync) = try sample(.stress)
    try bothMacs(sync, studioAt: now, travelAt: now) { _, home in
      home["work"] = (home["work"] as? [[String: Any]] ?? []).filter { $0["id"] as? String == "pick:pr:p5" }
      home["done"] = 1
    }
    let home = Feed(store: store, sync: sync, now: now).home(memory: HomeMemory())
    #expect(home.done == 1 && home.work.count == 1)
  }

  /// A Mac that hasn't answered for 3 hours leaves the merge; until then its read counts, and its offline mark says it is away.
  @Test func aMacWithNoFreshReadLeavesTheMerge() throws {
    func home(at date: Date) throws -> ReadAssistantHome {
      var json = SampleHome.home(.busy, travel: false, now: now)
      json["generatedAt"] = SampleData.ms(date)
      guard case let .assistantHome(home) = try ReadData.decode(JSONSerialization.data(withJSONObject: json), query: .assistantHome) else { throw PairingError.invalidData }
      return home
    }
    #expect(try Feed.merges(home(at: now.addingTimeInterval(-2 * 3600)), now: now))
    #expect(try !Feed.merges(home(at: now.addingTimeInterval(-3 * 3600 - 1)), now: now))
  }

  /// Tomorrow on an item two Macs list goes to both, so neither brings it back; a step that acts goes to one.
  @Test func aMarkGoesToEveryMacThatListsTheItem() async throws {
    let (store, sync) = try sample(.stress)
    try bothMacs(sync, studioAt: now.addingTimeInterval(-600), travelAt: now)
    let memory = HomeMemory()
    memory.frozen = true
    let actions = HomeActions(store: store, sync: sync, overlays: Overlays(), shell: Shell(), memory: memory)
    let pick = try #require(Feed(store: store, sync: sync, now: now).home(memory: memory).picks.first { $0.value.id == "pick:pr:p1" })
    let other = "\((pick.mac.id == SampleData.studio ? SampleData.travel : SampleData.studio).uuidString.lowercased())/pick:pr:p1"
    for (option, copied) in [("tomorrow", true), ("review", false)] {
      memory.previewPhases = [:]
      let hold = HomeHold(key: pick.id, mac: pick.mac.id, subject: .pick(pick.value), option: option, control: "b\(option)", present: "Sending", past: "Sent",
                          icon: "sunrise", hue: .grey, text: nil, findings: nil, startedAt: now)
      memory.holds = [hold]
      actions.release(hold.key, startedAt: hold.startedAt)
      for _ in 0 ..< 100 where memory.previewPhases[pick.id] == nil {
        try await Task.sleep(for: .milliseconds(10))
      }
      #expect(memory.previewPhases[pick.id]?.option == option)
      #expect((memory.previewPhases[other]?.option == option) == copied, "\(option)")
    }
  }

  /// A morning time drops its "AM", but not in the hour after midnight, where "12:24" alone would read as noon.
  @Test func aTimeJustAfterMidnightKeepsItsAM() throws {
    let calendar = Calendar.current
    let afternoon = try #require(calendar.date(bySettingHour: 15, minute: 0, second: 0, of: now))
    let midnight = try #require(calendar.date(bySettingHour: 0, minute: 24, second: 0, of: now))
    #expect(Feed.clock(midnight, now: afternoon) == midnight.formatted(date: .omitted, time: .shortened))
    #expect(!Feed.clock(now, now: afternoon).contains("AM"))
  }

  /// Decide: the timed asks with the least time left first, then other people's asks, results to decide and news.
  @Test func decidePutsTheMostUrgentFirst() throws {
    let (store, sync) = try sample(.busy)
    let home = Feed(store: store, sync: sync, now: now).home(memory: HomeMemory())
    #expect(home.cards.map(\.card.id) == ["decision:ap1", "decision:q1", "pick:issue:owner/repo#61", "pick:pr:owner/repo#41", "result:rv1", "result:dr1", "result:fy1"])
    #expect(home.picks.count == 4 && home.rows.count == 3 && home.yourDay == nil)
  }

  /// Nothing open leaves Your day; a Mac with nothing yet is the first run.
  @Test func aClearDayShowsYourDayAndAFirstMacIsTheFirstRun() throws {
    let (clearStore, clearSync) = try sample(.clear)
    let clear = Feed(store: clearStore, sync: clearSync, now: now).home(memory: HomeMemory())
    #expect(clear.cards.isEmpty && clear.picks.isEmpty && clear.yourDay != nil && !clear.firstRun)
    let (firstStore, firstSync) = try sample(.first)
    #expect(Feed(store: firstStore, sync: firstSync, now: now).home(memory: HomeMemory()).firstRun)
  }

  /// A held action keeps its card in the queue until the hold ends; then it folds into a line and a pick counts as done or for
  /// tomorrow at once. A queued or failed answer leaves the queue for a folded line with Cancel or Retry. The header's middle
  /// says one thing at a time: a failed send first, then what is on its way, a task that just ended, and what runs.
  @Test func heldAndWaitingAnswersFoldIntoLines() throws {
    let (store, sync) = try sample(.busy)
    let memory = HomeMemory()
    let mac = SampleData.studio.uuidString.lowercased()
    let home = Feed(store: store, sync: sync, now: now).home(memory: memory)
    // A pick its Mac hasn't counted as handled yet.
    let pick = try #require(home.picks.first { pick in !home.work.contains { $0.id == pick.id } })
    var hold = HomeHold(key: pick.id, mac: SampleData.studio, subject: .pick(pick.value), option: "tomorrow", control: "btomorrow", present: "Setting aside",
                        past: "Tomorrow", icon: "sunrise", hue: .grey, text: nil, findings: nil, startedAt: now)
    memory.holds = [hold]
    #expect(HomeQueues(home: home, memory: memory).picks.contains { $0.id == pick.id })
    hold.phase = .lingering(at: now)
    memory.holds = [hold]
    var queues = HomeQueues(home: home, memory: memory)
    #expect(!queues.picks.contains { $0.id == pick.id } && queues.pickLines.map(\.id) == [pick.id] && queues.tomorrow == home.tomorrow + 1)
    memory.previewPhases["\(mac)/decision:ap1"] = .queued(option: "approve")
    memory.previewPhases["\(mac)/decision:q1"] = .failed(option: "choice.0", message: nil)
    queues = HomeQueues(home: Feed(store: store, sync: sync, now: now).home(memory: memory), memory: memory)
    #expect(queues.cards.first?.card.id == "pick:issue:owner/repo#61" && queues.cardLines.map(\.id) == ["\(mac)/decision:ap1", "\(mac)/decision:q1"])
    let task = (title: "Fix flaky upload test", since: now)
    #expect(Now.of(failed: 1, sending: 2, running: [task], ended: nil) == .failed(1))
    #expect(Now.of(failed: 0, sending: 2, running: [task], ended: ("Review", .completed)) == .sending(2))
    #expect(Now.of(failed: 0, sending: 0, running: [task], ended: ("Review", .completed)) == .ended(title: "Review", status: .completed))
    #expect(Now.of(failed: 0, sending: 0, running: [task], ended: nil) == .running(title: task.title, since: now))
    #expect(Now.of(failed: 0, sending: 0, running: [task, task], ended: nil) == .runningMany(2) && Now.of(failed: 0, sending: 0, running: [], ended: nil) == .quiet)
  }

  /// An answer in iCloud stays on its way however slow; only one that never got there in time, or whose Mac is away, says so.
  @Test func anAnswerInICloudNeverFailsWhileICloudIsTrying() {
    #expect(Feed.unanswered(.cloudSubmitted, option: "choice.0", away: false, waited: 600) == .sending(option: "choice.0"))
    #expect(Feed.unanswered(.deliveryUnconfirmed, option: "choice.0", away: false, waited: 61) == .failed(option: "choice.0", message: nil))
    #expect(Feed.unanswered(.localUnsent, option: "choice.0", away: false, waited: 5) == .sending(option: "choice.0"))
    #expect(Feed.unanswered(.cloudSubmitted, option: "choice.0", away: true, waited: 5) == .queued(option: "choice.0"))
  }

  /// A Mac not known to be quiet is normal, or stale once this phone hasn't synced for five minutes; one known to be is offline,
  /// whether or not the whole sync worked. One that said it was going to sleep is asleep.
  @Test func aMacKnownToBeQuietIsOfflineAndAnyOtherNormalOrStale() {
    func mac(online: Bool) -> MacBadge {
      MacBadge(id: UUID(), name: "Studio Mac", icon: "monitor", colorIndex: 0, online: online, needsUpdate: false, lastContact: now.addingTimeInterval(-16 * 60))
    }
    let old = now.addingTimeInterval(-300)
    #expect(Feed.macState(asleep: false, mac: mac(online: true), synced: nil, now: now) == .normal)
    #expect(Feed.macState(asleep: false, mac: mac(online: true), synced: now, now: now) == .normal)
    #expect(Feed.macState(asleep: false, mac: mac(online: true), synced: old, now: now) == .stale(since: old))
    for synced in [nil, now, old] {
      #expect(Feed.macState(asleep: false, mac: mac(online: false), synced: synced, now: now) == .offline(since: now.addingTimeInterval(-16 * 60)))
    }
    #expect(Feed.macState(asleep: true, mac: mac(online: false), synced: nil, now: now) == .asleep)
  }

  @Test func elapsedReadsLikeTheDesign() {
    #expect(Feed.elapsed(now.addingTimeInterval(-8 * 60), now: now) == "8m")
    #expect(Feed.elapsed(now.addingTimeInterval(-102 * 60), now: now) == "1h 42m")
    #expect(Feed.elapsed(now.addingTimeInterval(-125 * 60), now: now) == "2h 05m")
    #expect(Feed.elapsed(now.addingTimeInterval(-120 * 60), now: now) == "2h")
  }

  /// A failed or waiting send names the work a start-like option starts; any other option goes by its own words, in quotes.
  @Test func aFailedSendNamesWhatItWas() {
    #expect(HomeHold.thing("review", label: "Start review") == ("Review", true))
    #expect(HomeHold.thing("rereview", label: "Re-review #618") == ("Review", true))
    #expect(HomeHold.thing("fixChecks", label: "Ask Claude to fix it") == ("Fix", true))
    #expect(HomeHold.thing("startTask", label: "Fix") == ("Fix", true))
    #expect(HomeHold.thing("startTask", label: "Start a task") == ("Task", true))
    #expect(HomeHold.thing("choice.0", label: "Only the 4 recent tables") == ("“Only the 4 recent tables”", false))
  }
}
