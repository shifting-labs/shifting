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
struct ConnectionTests {
  private let now = Date(timeIntervalSince1970: 1_800_000_000)

  /// Each way to a Mac has its own icon and word; the fast ways are green, iCloud grey, and iCloud with no network red.
  @Test func eachRouteDrawsItsOwnIconAndWord() {
    let link = ConnectionMark.of(.online(.link), unreachable: false)
    #expect(link.icon == "wifi" && link.tone == .ok && link.route == "Wi-Fi link")
    #expect(ConnectionMark.of(.online(.server), unreachable: false) == ConnectionMark(icon: "server", tone: .ok, route: "Your server"))
    #expect(ConnectionMark.of(.online(.iCloud), unreachable: false) == ConnectionMark(icon: "cloud", tone: .neutral, route: "iCloud"))
    #expect(ConnectionMark.of(.online(.iCloud), unreachable: true) == ConnectionMark(icon: "cloud-off", tone: .bad, route: "Can’t reach"))
    #expect(ConnectionMark.of(.online(.looking), unreachable: false).motion == .turning)
    #expect(ConnectionMark.of(.online(.reconnecting), unreachable: false).motion == .pulsing)
    #expect(ConnectionMark.of(.asleep(since: now), unreachable: false).icon == "moon")
    #expect(ConnectionMark.of(.offline(lastSeen: now.addingTimeInterval(-2 * 3600)), unreachable: false, now: now).route == "Offline · 2 h")
    #expect(ConnectionMark.of(.needsUpdate, unreachable: false).tone == .warn)
  }

  /// The sheet marks the way in use and says why each other way isn't: a cellular iPhone has no Wi-Fi link, a server shows only
  /// for a Mac that names one, and taps to an asleep Mac wait in iCloud. An offline Mac has no way in use.
  @Test func theSheetSaysWhyEachWayIsOrIsNotInUse() {
    func ways(_ reach: MacReach, onWiFi: Bool = true, found: Bool = false, server: (address: String, connected: Bool)? = nil, denied: Bool = false,
              unreachable: Bool = false) -> [ConnectionWay]
    {
      ConnectionWay.all(reach: reach, denied: denied, asked: true, onWiFi: onWiFi, found: found, server: server, unreachable: unreachable)
    }
    let linked = ways(.online(.link), found: true)
    #expect(linked.map(\.kind) == [.link, .iCloud] && linked.map(\.inUse) == [true, false])
    let cellular = ways(.online(.iCloud), onWiFi: false, server: ("relay.example.com", false))
    #expect(cellular.map(\.inUse) == [false, false, true])
    #expect(cellular[0].detail == "iPhone is on cellular" && cellular[1].failing && cellular[2].detail == "Answers in about 30 s")
    let served = ways(.online(.server), onWiFi: false, server: ("relay.example.com", true))
    #expect(served.map(\.inUse) == [false, true, false])
    #expect(ways(.online(.iCloud), denied: true)[0].failing)
    #expect(ways(.asleep(since: now))[1] == ConnectionWay(kind: .iCloud, detail: "Taps wait here until it wakes", inUse: true))
    #expect(ways(.offline(lastSeen: now)).allSatisfy { !$0.inUse })
    #expect(ways(.online(.iCloud), unreachable: true)[1].failing)
  }

  /// A wait steps from the account check to sending, waiting and the answer; its clock counts the check made as Home came into view
  /// but not hours before a request; after two minutes it is late; a failure before any answer says so.
  @Test func aWaitStepsFromTheAccountCheckToTheAnswer() {
    let mac = MacBadge(id: SampleData.travel, name: "Travel Mac", icon: "laptop", colorIndex: 1, online: true, needsUpdate: false, lastContact: now)
    let shown = now
    func wait(_ progress: ReadProgress?, verified: Bool = true, failed: Bool = false, at: TimeInterval) -> HomeWait {
      HomeWait.of(mac: mac, verified: verified, progress: progress, failed: failed, shownAt: shown, now: now.addingTimeInterval(at))
    }
    #expect(wait(nil, verified: false, at: 1).step == .checking)
    #expect(wait(nil, at: 1).step == .checking)
    var progress = ReadProgress(askedAt: now.addingTimeInterval(1))
    #expect(wait(progress, at: 5).step == .sending)
    progress.inICloudAt = now.addingTimeInterval(13)
    let waiting = wait(progress, at: 20)
    #expect(waiting.step == .waiting && waiting.since == shown && waiting.took[0] == 1 && waiting.took[1] == 12 && waiting.took[2] == nil)
    #expect(wait(progress, at: HomeWait.lateAfter).step == .late)
    #expect(wait(progress, failed: true, at: 20).step == .failed)
    progress.answeredAt = now.addingTimeInterval(30)
    #expect(wait(progress, failed: true, at: 31).step == .reading)
    let later = ReadProgress(askedAt: now.addingTimeInterval(3600))
    #expect(wait(later, at: 3605).since == later.askedAt)
  }

  /// With no Mac's list fresh, Home shows the newest saved one, faded, and says when it was saved; a fixture's wait shows for its Mac.
  @Test func nothingFreshShowsTheSavedListAndItsWait() throws {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "connection-\(UUID())")), recentFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, now: now, board: .stress)
    #expect(!Feed(store: store, sync: sync, now: now).home(memory: HomeMemory()).saved)
    store.previewSavedHome = true
    store.previewWaits[SampleData.travel] = .waiting
    let feed = Feed(store: store, sync: sync, now: now)
    let home = feed.home(memory: HomeMemory())
    #expect(home.saved && home.loaded && !home.cards.isEmpty && home.savedAt == now.addingTimeInterval(-3 * 3600))
    #expect(feed.homeWaits(shownAt: now).map(\.mac.id) == [SampleData.travel])
  }
}
