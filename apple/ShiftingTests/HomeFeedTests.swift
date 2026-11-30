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

  /// A morning time drops its "AM", but not in the hour after midnight, where "12:24" alone would read as noon.
  @Test func aTimeJustAfterMidnightKeepsItsAM() throws {
    let calendar = Calendar.current
    let afternoon = try #require(calendar.date(bySettingHour: 15, minute: 0, second: 0, of: now))
    let midnight = try #require(calendar.date(bySettingHour: 0, minute: 24, second: 0, of: now))
    #expect(Feed.clock(midnight, now: afternoon) == midnight.formatted(date: .omitted, time: .shortened))
    #expect(!Feed.clock(now, now: afternoon).contains("AM"))
  }

  /// Decide: the timed asks with the least time left first, then other people's asks, results to decide and news; Mac names
  /// only with two Macs.
  @Test func decidePutsTheMostUrgentFirst() throws {
    let (store, sync) = try sample(.busy)
    let home = Feed(store: store, sync: sync, now: now).home(memory: HomeMemory())
    #expect(home.cards.map(\.card.id) == ["decision:ap1", "decision:q1", "pick:issue:owner/repo#61", "pick:pr:owner/repo#41", "result:rv1", "result:dr1", "result:fy1"])
    #expect(home.picks.count == 4 && home.rows.count == 3 && home.yourDay == nil && !home.showsMacNames)
    let (stressStore, stressSync) = try sample(.stress)
    #expect(Feed(store: stressStore, sync: stressSync, now: now).home(memory: HomeMemory()).showsMacNames)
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
