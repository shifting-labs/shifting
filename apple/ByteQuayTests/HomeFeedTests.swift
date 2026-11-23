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
@testable import ByteQuay
import ByteQuaySync
import Foundation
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

  /// Countdowns first, the least time left first, then the longest waiting; Mac names only with two Macs.
  @Test func needsYouPutsTheMostUrgentFirst() throws {
    let (store, sync) = try sample(.stressA)
    let home = Feed(store: store, sync: sync, now: now).home(memory: HomeMemory())
    #expect(home.needs.map { String($0.card.verdict.prefix(24)) } == ["Claude wants to run the ", "Claude wants to delete a", "Should the reader keep r",
                                                                      "14 commits behind main; ", "No output for 47 minutes", "ManifestReaderIT times o"])
    #expect(home.showsMacNames && home.macs.map(\.name) == ["Studio Mac", "Travel MacBook Pro"])
  }

  /// A part with nothing in it is left out; the day's end shows All caught up; a Mac with nothing yet is the first run.
  @Test func emptyPartsGoAndTheDayCanBeCaughtUp() throws {
    let (quietStore, quietSync) = try sample(.quiet)
    let quiet = Feed(store: quietStore, sync: quietSync, now: now).home(memory: HomeMemory())
    #expect(quiet.needs.isEmpty && quiet.rows.count == 1 && quiet.lines.map(\.value.kind) == [.shipped, .unblocked, .learned, .closed, .fyi])
    #expect(!quiet.caughtUp && !quiet.firstRun)
    let (caughtStore, caughtSync) = try sample(.caught)
    let caught = Feed(store: caughtStore, sync: caughtSync, now: now).home(memory: HomeMemory())
    #expect(caught.caughtUp && caught.recap?.value.lines.count == 4)
    let (firstStore, firstSync) = try sample(.first)
    #expect(Feed(store: firstStore, sync: firstSync, now: now).home(memory: HomeMemory()).firstRun)
  }

  /// An answered card leaves the page at once, from the tap until its Mac took it; a queued or failed one stays, with Cancel or
  /// Retry, and an Undo puts its card back before the Undo is saved.
  @Test func anAnsweredCardLeavesThePageAtOnce() throws {
    let (store, sync) = try sample(.busy)
    let memory = HomeMemory()
    let mac = SampleData.studio.uuidString.lowercased()
    let key = { (card: String) in "\(mac)/\(SampleHome.cardID(card))" }
    memory.saving[key("a1")] = .answer(option: "option.0")
    memory.previewPhases[key("q1")] = .sending(option: "option.0")
    memory.previewPhases[key("s1")] = .sent(option: "option.0", at: now)
    memory.previewPhases[key("a2")] = .queued(option: "option.0")
    var home = Feed(store: store, sync: sync, now: now).home(memory: memory)
    #expect(home.needs.map(\.id) == [key("a2")] && home.needs.first?.phase == .queued(option: "option.0"))
    memory.saving[key("s1")] = .undo
    memory.previewPhases[key("q1")] = .failed(option: "option.0", message: nil)
    home = Feed(store: store, sync: sync, now: now).home(memory: memory)
    #expect(Set(home.needs.map(\.id)) == [key("a2"), key("q1"), key("s1")])
  }

  /// A phone that just opened doesn't call its Mac offline from an old mark; one that hasn't synced for five minutes says so
  /// before blaming the Mac.
  @Test func aMacIsOfflineOnlyOnceThePhoneHasHeardFromICloud() {
    let quiet = MacBadge(id: UUID(), name: "Studio Mac", icon: "monitor", colorIndex: 0, online: false, needsUpdate: false,
                         lastContact: now.addingTimeInterval(-16 * 60))
    #expect(Feed.macState(asleep: false, mac: quiet, synced: nil, now: now) == .normal)
    #expect(Feed.macState(asleep: false, mac: quiet, synced: now, now: now) == .offline(since: quiet.lastContact))
    #expect(Feed.macState(asleep: false, mac: quiet, synced: now.addingTimeInterval(-300), now: now) == .stale(since: now.addingTimeInterval(-300)))
    #expect(Feed.macState(asleep: true, mac: quiet, synced: nil, now: now) == .asleep)
  }

  @Test func elapsedReadsLikeTheDesign() {
    #expect(Feed.elapsed(now.addingTimeInterval(-8 * 60), now: now) == "8m")
    #expect(Feed.elapsed(now.addingTimeInterval(-102 * 60), now: now) == "1h 42m")
    #expect(Feed.elapsed(now.addingTimeInterval(-125 * 60), now: now) == "2h 05m")
    #expect(Feed.elapsed(now.addingTimeInterval(-120 * 60), now: now) == "2h")
  }
}
