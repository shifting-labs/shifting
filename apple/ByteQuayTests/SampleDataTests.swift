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
import Foundation
import Testing

@MainActor
struct SampleDataTests {
  private let now = Calendar.current.date(bySettingHour: 9, minute: 41, second: 0, of: .now)!

  @Test func everySampleSnapshotAndReadIsValid() throws {
    #expect(SampleData.snapshots(now: now).count == 2)
    // Before the sample's 8:53 finish, its times are a minute ago rather than in the future.
    for hour in [0, 8] {
      #expect(try SampleData.snapshots(now: #require(Calendar.current.date(bySettingHour: hour, minute: 28, second: 0, of: now))).count == 2)
    }
    let reads = SampleData.reads(now: now)
    // Six task reads, two Today reads, two conversation lists and six chats.
    #expect(reads.count == 6 + 2 + 2 + 6)
  }

  @Test func sampleModeShowsTheDesignsAssistantPage() throws {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "sample-\(UUID())")), recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, now: now)
    let feed = Feed(store: store, sync: sync, now: now)
    #expect(feed.macs.map(\.name) == ["Studio Mac", "Travel Mac"])
    #expect(feed.macs.map(\.icon) == ["monitor", "laptop"])
    #expect(feed.decisions.map(\.title) == ["Allow Codex to run this command?", "Which versions should the migration guide cover?"])
    #expect(feed.running.map(\.line) == ["Running the webhook tests", "Writing tests for cache expiry"])
    #expect(feed.results.map(\.verdict) == ["Fixed: the test now uses a frozen clock", "Rebuild is 38% faster with identical output"])
    #expect(feed.today.map { "\($0.done)/\($0.items.count)" } == "2/6")
    #expect(Evidence.items(feed.results.first?.result).map(\.text) == ["3/3 checks", "+42 −11", "1 commit"])
    sync.exitSample(store: store)
    #expect(store.macs.isEmpty && Feed(store: store, sync: sync, now: now).today == nil)
  }
}

@MainActor
struct TaskRunTimeTests {
  @Test func finishedTaskRunsUntilItsResultAndRunningOneUntilNow() {
    let published = Date(timeIntervalSince1970: 2_000_000_000)
    func task(_ status: TaskStatus) -> TaskSummary {
      TaskSummary(id: "t", macID: SampleData.studio, title: "T", repository: "sample/app", agent: "Claude", status: status, currentRequest: "",
                  latestResult: nil, updatedAt: published, elapsedSeconds: 11 * 3600)
    }
    let started = published.addingTimeInterval(-11 * 3600)
    #expect(task(.completed).runSeconds(finishedAt: started.addingTimeInterval(48 * 60)) == 48 * 60)
    #expect(task(.running).runSeconds(finishedAt: started.addingTimeInterval(48 * 60)) == 11 * 3600)
    #expect(task(.completed).runSeconds(finishedAt: nil) == 11 * 3600)
  }
}
