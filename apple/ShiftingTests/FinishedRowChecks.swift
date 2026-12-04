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
import SwiftUI
import Testing

/// What a row of Today's work opens to, with two Macs that watch the same repository as the same workspace. `SampleDataTests` runs
/// these, as more tests of their own can make `MotionTests`' spinner test fail in a full run.
@MainActor
struct FinishedRowChecks {
  private let macs = [UUID(), UUID()]
  private let sync = CompanionSyncService(isEnabled: false)

  private func store() throws -> AppStore {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "finished-\(UUID())")), recentFile: nil, attentionFile: nil)
    let now = Date.now
    try store.replaceConnectedSnapshots(macs.map {
      try MacSnapshot(source: SourceRevision(epoch: UUID(), revision: 0), macID: $0, accountScope: String(repeating: "a", count: 64), macName: "Test Mac",
                      publishedAt: SampleData.ms(now), expiresAt: SampleData.ms(now) + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))
    }, now: now)
    let catalog = ReadCatalog(version: 1, generatedAt: SampleData.ms(now), workspaces: [
      ReadWorkspace(id: "app", name: "app", repository: "owner/repo", watched: true, hostingAccountID: 1, hostingRepositoryID: 1, provider: "GITHUB",
                    serverHost: "github.com", lastMetadataSyncAt: nil),
    ], circles: [], truncated: false, mac: ReadMacFacts(model: nil, version: "1.0.0"))
    for mac in macs {
      store.apply(ReadViewState(data: .catalog(catalog)), query: .catalog, macID: mac)
      sync.reads.adopt(ReadViewState(data: .catalog(catalog), generatedAt: now), query: .catalog, macID: mac)
    }
    return store
  }

  private func actions(_ store: AppStore) -> HomeActions {
    HomeActions(store: store, sync: sync, overlays: Overlays(), shell: Shell(), memory: HomeMemory())
  }

  private func subject(_ kind: HomeSubject.Kind, state: HomeSubject.State = .open, in workspaceID: String? = "app", number: Int? = nil, task: String? = nil,
                       item: String? = nil, ticket: HomeSubject.Ticket? = nil) -> HomeSubject
  {
    HomeSubject(kind: kind, state: state, ref: "owner/repo#41", title: "Retry storage reads", author: nil, workspaceID: workspaceID, number: number,
                taskID: task, workItemID: item, ticket: ticket)
  }

  /// A subject can be opened exactly when `HomeActions.open` reaches its page. A ticket or a note always brings its sheet up, but
  /// without its ids the sheet has nothing to read and never stops loading. The phone lists no pull requests here, as for one
  /// merged a while ago.
  func aSubjectOpensOnlyWithWhatItsPageReads() throws {
    let store = try store()
    let feed = Feed(store: store, sync: sync)
    let task = UUID().uuidString
    let cases: [(HomeSubject, Bool)] = [
      (subject(.pullRequest, state: .merged, number: 41), true),
      (subject(.pullRequest, state: .merged, in: "unwatched", number: 41), false),
      (subject(.pullRequest, in: nil, number: 41), false),
      (subject(.pullRequest), false),
      (subject(.issue, number: 61), true),
      (subject(.issue, in: "unwatched", number: 61), false),
      (subject(.issue, in: nil, number: 61), false),
      (subject(.issue), false),
      (subject(.issue, in: "unwatched", item: "item"), true),
      (subject(.issue, in: nil, item: "item"), false),
      (subject(.task, in: nil, task: task), true),
      (subject(.task), false),
      (subject(.jira, in: nil, ticket: HomeSubject.Ticket(cloudID: "cloud", issueID: "10088")), true),
      (subject(.jira), false),
      (subject(.note, item: "note"), true),
      (subject(.note, in: nil, item: "note"), false),
      (subject(.note), false),
    ]
    for (subject, opens) in cases {
      #expect(feed.link(subject, on: macs[0]).opens == opens, "\(subject)")
      if !subject.opensSheet {
        let actions = actions(store)
        actions.open(subject, mac: feed.mac(macs[0]))
        #expect(actions.shell.assistantPath.isEmpty != opens, "\(subject)")
      }
    }
    #expect(!feed.link(subject(.pullRequest, number: 41), on: UUID()).opens)
    // One no list on this iPhone has carries the account its Mac's list names.
    #expect(sync.pullRequest(macID: macs[0], workspaceID: "app", number: 9999, store: store)?.hostingAccountID == "1")
  }

  /// A row links what it was about, finished, set for tomorrow or asked for less of, in the state its Mac gives, and the link opens on
  /// the row's own Mac, or in the browser where that Mac watches no repository. An item this iPhone can't open has no link.
  func aRowLinksItsItemOnItsOwnMac() throws {
    let store = try store()
    let feed = Feed(store: store, sync: sync)
    func detail(_ kind: HomeHandled.Kind, _ subject: HomeSubject, _ mac: UUID, _ actions: HomeActions) -> HoldDetail.Model {
      let handled = HomeHandled(id: "pick:\(subject.ref)", kind: kind, outcome: "Outcome", subject: subject, title: "Retry storage reads", at: nil, where: nil)
      return FinishedTab(home: feed.home(memory: actions.memory), actions: actions)
        .row(HomeModel.Item(mac: feed.mac(mac), id: "\(mac)/\(handled.id)", value: handled)).detail
    }
    for mac in macs {
      for (kind, state, icon) in [(HomeHandled.Kind.done, HomeSubject.State.merged, "git-merge"), (.tomorrow, .open, "git-pull-request"),
                                  (.less, .draft, "git-pull-request-draft")]
      {
        let actions = actions(store)
        let row = detail(kind, subject(.pullRequest, state: state, number: 41), mac, actions)
        #expect(row.links.map(\.look.icon) == [icon])
        for link in row.links {
          actions.open(link, mac: feed.mac(row.mac))
        }
        // A path doesn't give back what it holds, but it describes it.
        let path = String(describing: actions.shell.assistantPath)
        #expect(macs.filter { path.contains($0.uuidString) } == [mac])
      }
    }
    #expect(detail(.done, subject(.pullRequest, state: .merged, in: "unwatched", number: 41), macs[0], actions(store)).links.isEmpty)

    // Where its Mac watches no repository, the link opens its own page outside the app, once.
    let page = "https://github.com/owner/repo/pull/41"
    let outside = HomeSubject(kind: .pullRequest, state: .merged, ref: "owner/repo#41", title: "Retry storage reads", author: nil, workspaceID: nil, number: 41,
                              taskID: nil, workItemID: nil, ticket: nil, url: page)
    let actions = actions(store)
    var opened: [String] = []
    actions.shell.openOutside = { opened.append($0.absoluteString) }
    let link = detail(.done, outside, macs[0], actions).links.first
    #expect(link == outside)
    if let link {
      actions.open(link, mac: feed.mac(macs[0]))
    }
    #expect(opened == [page] && actions.shell.assistantPath.isEmpty)

    // Its Mac's newest list decides, so a repository it no longer has leaves no link that does nothing, though the store still has it.
    let listed = subject(.pullRequest, state: .merged, number: 41)
    #expect(detail(.done, listed, macs[0], self.actions(store)).links == [listed])
    sync.reads.adopt(ReadViewState(data: .catalog(ReadCatalog(version: 1, generatedAt: 1, workspaces: [], circles: [], truncated: false,
                                                              mac: ReadMacFacts(model: nil, version: "1.0.0"))), generatedAt: .now), query: .catalog, macID: macs[0])
    #expect(detail(.done, listed, macs[0], self.actions(store)).links.isEmpty)
    #expect(detail(.done, listed, macs[1], self.actions(store)).links == [listed])
  }
}
