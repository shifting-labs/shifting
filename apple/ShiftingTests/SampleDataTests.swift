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
    // Six task reads, two Home reads, two conversation lists, six chats, three tickets, a note and three running tasks for the
    // item sheet and the open running cards, then Tasks' Open page on each Mac and each open task's own read.
    #expect(reads.count == 6 + 2 + 2 + 6 + 3 + 1 + 3 + 2 + SampleData.openTasks.count)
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
    #expect(feed.results.map(\.title) == ["Fix the flaky date picker test", "Speed up the search index rebuild"])
    #expect(feed.results.map(\.subject.repository) == ["sample/app", "sample/engine"])
    #expect(feed.results.map { $0.facts.map(\.text) } == [["Ready", "2 turns", "48 min", "#148 Freeze the clock in the date picker test"], ["Ready", "1 turn", "1 h"]])
    #expect(feed.results.first?.line == "Ready · 2 turns · #148 Freeze the clock in the date picker test")
    // The busy morning from the design on Studio Mac, with each sample Mac's pending decision answered from its status.
    let home = feed.home(memory: HomeMemory())
    #expect(Set(["decision:ap1", "decision:q1", "result:fy1"]).isSubset(of: home.cards.map(\.card.id)))
    #expect(home.rows.count == 3 && home.picks.count == 4 && home.done == 1 && home.tomorrow == 1 && !home.decisions.isEmpty)
    sync.exitSample(store: store)
    #expect(store.macs.isEmpty && Feed(store: store, sync: sync, now: now).home(memory: HomeMemory()).cards.isEmpty)
  }

  /// A Today row or a link opens its pull request even when no list on this iPhone has it; only an unknown repository has nowhere
  /// to go. A finished row's link goes by the same.
  @Test func aPullRequestOpensFromItsRepositoryAndNumber() throws {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "sample-\(UUID())")), recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, now: now)
    let listed = try #require(store.pullRequests.first { $0.macID == SampleData.studio && $0.workspaceID == "app" })
    #expect(sync.pullRequest(macID: SampleData.studio, workspaceID: "app", number: listed.number, store: store) == listed)
    let unlisted = try #require(sync.pullRequest(macID: SampleData.studio, workspaceID: "app", number: 9999, title: "Unlisted change", store: store))
    // Its account is the one its Mac's list names for that repository.
    let account = try #require(sync.repository("app", macID: SampleData.studio)).hostingAccountID.map(String.init) ?? ""
    #expect(unlisted.repository == "sample/app" && unlisted.number == 9999 && unlisted.title == "Unlisted change" && unlisted.hostingAccountID == account)
    #expect(sync.pullRequest(macID: SampleData.studio, workspaceID: "nowhere", number: 1, store: store) == nil)
    try FinishedRowChecks().aSubjectOpensOnlyWithWhatItsPageReads()
    try FinishedRowChecks().aRowLinksItsItemOnItsOwnMac()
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
