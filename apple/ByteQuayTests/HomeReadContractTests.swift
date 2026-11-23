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

/// A Home read as the Mac's own reader and the desktop's relay make it, decoded here as the phone does.
struct HomeReadContractTests {
  @Test func theMacsHomeReadDecodesWithEveryPart() throws {
    guard case let .assistantHome(home) = try ReadData.decode(Data(Self.macHome.utf8), query: .assistantHome) else {
      Issue.record("Expected the Home read")
      return
    }
    #expect(home.cards.map(\.kind) == [.approval, .question, .stuck, .failed, .reply, .delivered])
    #expect(home.cards[0].options.map(\.id) == ["allowOnce", "allowForTask", "deny"])
    #expect(home.cards.allSatisfy { $0.dismiss.id == "dismiss" && $0.dismiss.undoable })
    #expect(home.cards.first { $0.kind == .reply }?.draft != nil)
    #expect(home.cards.first { $0.kind == .question }?.subject.title == "Parallelize manifest reads in storage plugins")
    #expect(home.cards.first { $0.kind == .approval }?.subject.title == nil)
    #expect(home.rows.first?.stuck?.action?.id == "restart")
    #expect(home.recap != nil && home.focus != nil && !home.picks.isEmpty && home.lines.contains { $0.kind == .fyi })
  }

  /// A card this build can't read, such as a kind or a chip tone a newer Mac added, is left out; the rest of the Home still shows.
  @Test func aCardOfAKindItDoesntKnowIsLeftOut() throws {
    let newer = Self.macHome.replacingOccurrences(of: #""kind":"approval""#, with: #""kind":"someNewKind""#)
      .replacingOccurrences(of: #""tone":"ok""#, with: #""tone":"someNewTone""#)
    guard case let .assistantHome(home) = try ReadData.decode(Data(newer.utf8), query: .assistantHome) else {
      Issue.record("Expected the Home read")
      return
    }
    #expect(home.cards.map(\.kind) == [.question, .stuck, .failed, .reply])
    #expect(home.focus != nil && !home.picks.isEmpty && home.rows.count == 2)
  }

  /// An ask whose moment the Mac doesn't know comes with no time: it still reads, shows no wait, and goes after the cards that
  /// have waited.
  @Test func anAskWithNoKnownTimeStillReadsAndGoesLast() throws {
    let unknown = Self.macHome.replacingOccurrences(of: #""since":1794121140000,"subject":{"kind":"pullRequest","number":41"#,
                                                    with: #""since":null,"subject":{"kind":"pullRequest","number":41"#)
    guard case let .assistantHome(home) = try ReadData.decode(Data(unknown.utf8), query: .assistantHome) else {
      Issue.record("Expected the Home read")
      return
    }
    #expect(home.cards.count == 6 && home.cards.first { $0.id == "pick:pr:owner/repo#41" }?.since == nil)
    let mac = MacBadge(id: UUID(), name: "Studio Mac", icon: "monitor", colorIndex: 0, online: true, needsUpdate: false, lastContact: .now)
    let waiting = home.cards.filter { $0.deadline == nil }.map { HomeModel.Card(mac: mac, card: $0, answer: nil, phase: .idle) }
    #expect(waiting.sorted(by: Feed.needsOrder).last?.card.id == "pick:pr:owner/repo#41")
  }

  /// The Mac's own words, from its reader's test fixtures with neutral names.
  static let macHome = #"""
  {"cards":[{"command":"./mvnw test -pl :catalog -Dtest=ManifestReaderTest","context":["Run a command"],"deadline":1794294060000,"dismiss":{"confirm":null,"done":"Dismissed","id":"dismiss","label":"Dismiss","opens":false,"undoable":true},"draft":null,"facts":[{"icon":"globe","mono":false,"text":"network: catalog.example.com","tone":"warn"}],"id":"decision:33333333-3333-4333-8333-33333333333a","kind":"approval","options":[{"confirm":null,"done":"Allowed once","id":"allowOnce","label":"Allow once","opens":false,"undoable":false},{"confirm":null,"done":"Allowed for this task","id":"allowForTask","label":"Allow for this task","opens":false,"undoable":false},{"confirm":null,"done":"Denied","id":"deny","label":"Deny","opens":false,"undoable":false}],"since":1794293760000,"subject":{"kind":"task","number":null,"ref":"Parallelize manifest reads","state":"waiting","taskID":"11111111-1111-4111-8111-111111111111","workItemID":null,"workspaceID":"workspace"},"taskID":"11111111-1111-4111-8111-111111111111","verdict":"Claude wants to run the catalog tests before pushing."},{"command":null,"context":[],"deadline":1794294180000,"dismiss":{"confirm":null,"done":"Dismissed","id":"dismiss","label":"Dismiss","opens":false,"undoable":true},"draft":null,"facts":[],"id":"decision:99999999-9999-4999-8999-999999999999","kind":"question","options":[{"confirm":null,"done":"Answered: Keep 3","id":"choice.0","label":"Keep 3","opens":false,"undoable":false},{"confirm":null,"done":"Answered: Use the config default","id":"choice.1","label":"Use the config default","opens":false,"undoable":false}],"since":1794293880000,"subject":{"kind":"pullRequest","number":41,"ref":"owner/repo#41","state":"open","taskID":null,"title":"Parallelize manifest reads in storage plugins","workItemID":null,"workspaceID":"workspace"},"taskID":"77777777-7777-4777-8777-777777777777","verdict":"Keep the retry limit at 3, or follow the config default of 5?"},{"command":null,"context":[],"deadline":null,"dismiss":{"confirm":null,"done":"Dismissed","id":"dismiss","label":"Dismiss","opens":false,"undoable":true},"draft":null,"facts":[{"icon":"clock","mono":false,"text":"no output 18 min","tone":"warn"}],"id":"notice:stuck:aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa:1","kind":"stuck","options":[{"confirm":null,"done":"Restarting","id":"restart","label":"Restart from the last step","opens":false,"undoable":false},{"confirm":null,"done":"Stopped","id":"stop","label":"Stop this turn","opens":false,"undoable":false}],"since":1794292920000,"subject":{"kind":"task","number":null,"ref":"Add Parquet stats to plugin/storage","state":"running","taskID":"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb","workItemID":null,"workspaceID":"workspace"},"taskID":"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb","verdict":"No output for 18 min; the last step was Running ./gradlew :plugin:storage:test."},{"command":null,"context":[],"deadline":null,"dismiss":{"confirm":null,"done":"Dismissed","id":"dismiss","label":"Dismiss","opens":false,"undoable":true},"draft":null,"facts":[],"id":"notice:failed:cccccccc-cccc-4ccc-8ccc-cccccccccccc","kind":"failed","options":[{"confirm":null,"done":"Retried","id":"retry","label":"Retry","opens":false,"undoable":false}],"since":1794293640000,"subject":{"kind":"task","number":null,"ref":"Fix flaky ManifestCacheTest","state":"failed","taskID":"dddddddd-dddd-4ddd-8ddd-dddddddddddd","workItemID":null,"workspaceID":"workspace"},"taskID":"dddddddd-dddd-4ddd-8ddd-dddddddddddd","verdict":"The last turn failed: The provider stopped responding."},{"command":null,"context":["It is a question to you."],"deadline":null,"dismiss":{"confirm":null,"done":"Got it","id":"dismiss","label":"Got it","opens":false,"undoable":true},"draft":"Yes, I’ll read it from storage.retry.max and keep 3 as the default.","facts":[{"icon":"user","mono":false,"text":"waiting 2d","tone":"warn"}],"id":"pick:pr:owner/repo#41","kind":"reply","options":[{"confirm":null,"done":"Reply posted","id":"reply","label":"Post reply","opens":false,"undoable":false},{"confirm":null,"done":"Thread resolved","id":"resolve:881","label":"Resolve the thread","opens":false,"undoable":true},{"confirm":null,"done":"Kept for tomorrow","id":"tomorrow","label":"Keep for tomorrow","opens":false,"undoable":true}],"since":1794121140000,"subject":{"kind":"pullRequest","number":41,"ref":"owner/repo#41","state":"open","taskID":null,"title":"Parallelize manifest reads in storage plugins","workItemID":null,"workspaceID":"workspace"},"taskID":null,"verdict":"riley asked whether the retry limit should be configurable."},{"command":null,"context":["PR #58 · checks passing. Parallel manifest reads cut the benchmark from 9.1 s to 3.4 s."],"deadline":null,"dismiss":{"confirm":null,"done":"Dismissed","id":"dismiss","label":"Dismiss","opens":false,"undoable":true},"draft":null,"facts":[{"icon":"circle-check","mono":false,"text":"12/12","tone":"ok"},{"icon":"file-diff","mono":true,"text":"+180 −42 · 6 files","tone":"neutral"}],"id":"result:eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee","kind":"delivered","options":[{"confirm":null,"done":"Asked riley","id":"requestReview:riley","label":"Ask riley to review","opens":false,"undoable":true}],"since":1794293280000,"subject":{"kind":"pullRequest","number":58,"ref":"owner/repo#58","state":"open","taskID":null,"workItemID":null,"workspaceID":"workspace"},"taskID":"ffffffff-ffff-4fff-8fff-ffffffffffff","verdict":"PR #58 · checks passing."}],"day":"2026-11-10","doneToday":2,"focus":{"button":{"confirm":null,"done":"Re-review started","id":"review","label":"Re-review","opens":false,"undoable":false},"icon":"eye","id":"pick:pr:owner/repo#44","kind":"Re-review","since":1794121140000,"subject":{"kind":"pullRequest","number":44,"ref":"owner/repo#44","state":"open","taskID":null,"workItemID":null,"workspaceID":"workspace"},"title":"Manifest reads time out","why":"reported twice this week"},"generatedAt":1794294000000,"lines":[{"fact":"11 days, 3 review rounds","kind":"shipped","subject":null,"text":"Merged owner/repo#36 · Cache manifest lists per snapshot"},{"fact":null,"kind":"fyi","subject":{"kind":"pullRequest","number":57,"ref":"owner/repo#57","state":"open","taskID":null,"workItemID":null,"workspaceID":"workspace"},"text":"riley thanked you on owner/repo#57"}],"picks":[{"id":"pick:issue:owner/repo#61","kind":"Issue","subject":{"kind":"issue","number":61,"ref":"owner/repo#61","state":"open","taskID":null,"workItemID":null,"workspaceID":"workspace"},"title":"Manifest reads time out","upNext":false,"why":"reported twice this week"},{"id":"pick:issue:owner/repo#62","kind":"Issue","subject":{"kind":"issue","number":62,"ref":"owner/repo#62","state":"open","taskID":null,"workItemID":null,"workspaceID":"workspace"},"title":"Manifest reads time out","upNext":true,"why":"reported twice this week"}],"picksDone":1,"picksTotal":5,"recap":{"at":1794294000000,"button":{"confirm":null,"done":"Carried to tomorrow","id":"carry","label":"Carry 4 picks to tomorrow","opens":false,"undoable":true},"id":"recap:2026-11-10","lines":[{"kind":"shipped","text":"Shipped #36"}],"title":"Today"},"rows":[{"id":"row:34343434-3434-4434-8434-343434343434","startedAt":1794290760000,"step":"Running ./gradlew :plugin:catalog:test","stuck":{"action":{"confirm":null,"done":"Restarting","id":"restart","label":"Restart from the last step","opens":false,"undoable":false},"since":1794293280000},"taskID":"34343434-3434-4434-8434-343434343434","title":"Add retry budget"},{"id":"row:12121212-1212-4212-8212-121212121212","startedAt":1794293520000,"step":"Editing StorageClient.java","stuck":null,"taskID":"12121212-1212-4212-8212-121212121212","title":"Add retry budget"}],"summary":"Storage reader work is close: one review left, then the manifest change can ship today for sure once riley approves","version":1}
  """#
}
