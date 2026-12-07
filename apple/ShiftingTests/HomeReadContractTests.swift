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

/// A Home read as the desktop's relay passes it, from its own tests, decoded here as the phone does.
struct HomeReadContractTests {
  @Test func theRelaysHomeReadDecodesWithEveryPart() throws {
    let home = try Self.decode(Self.relayHome)
    #expect(home.cards.map(\.kind) == [.approval, .review])
    #expect(home.cards[0].options.map(\.id) == ["allowOnce"] && home.cards[0].dismiss?.id == "dismiss" && home.cards[0].links.first?.kind == .jira)
    #expect(home.cards[1].findings.first?.suggestion == "delay = min(delay, 19)" && home.cards[1].reviewID == "review")
    #expect(home.picks.first?.reason == .asked && home.picks.first?.primary.label == "Re-review" && home.picks.first?.less == true)
    #expect(home.yourDay?.verdict == "1 finished." && home.rows.first?.stuck?.action?.id == "stop")
    #expect(home.work.first?.outcome == "Merged" && home.decisions.first?.options == ["Approve", "Deny"])
    // A card says its pull request's size when its Mac sends it, less a count the Mac doesn't know; an older Mac sends none.
    #expect(home.cards[0].pull == HomePull(commits: nil, files: 6, additions: 420, deletions: 30) && home.cards[1].pull == nil)
    #expect(PullCounts.spoken(HomePull(commits: nil, files: 6, additions: 420, deletions: 30), commits: 1) == "1 commit, 6 files, 420 lines added, 30 removed")
  }

  /// A card's, a pick's and a decision's line reads as plain text, as on the Mac: code keeps its characters, and bold marks and link
  /// addresses go, even where a cut left half of a pair.
  @Test func aLineWrittenInMarkdownReadsAsPlainText() throws {
    let lines = [("Squashed into `abc1234` with an updated message, but **left…", "Squashed into abc1234 with an updated message, but left…"),
                 ("**Pushed** the fix; see [#41](pr:owner/repo#41) and [`abc1234`](https://example.com/abc1234).", "Pushed the fix; see #41 and abc1234."),
                 ("Match `**/*.java` and `[a](b)` in __init__.py, not 2*3*4 or List<String>", "Match **/*.java and [a](b) in __init__.py, not 2*3*4 or List<String>"),
                 ("[core] Keep first_non_null_value", "[core] Keep first_non_null_value")]
    for (markdown, plain) in lines {
      let json = Self.relayHome.replacingOccurrences(of: "Claude wants to run the catalog tests.", with: markdown)
        .replacingOccurrences(of: "riley pushed fixes", with: markdown).replacingOccurrences(of: "Run the migration?", with: markdown)
      let home = try Self.decode(json)
      #expect(home.cards[0].verdict == plain)
      #expect(home.picks[0].why == plain)
      #expect(home.decisions[0].verdict == plain)
    }
  }

  /// The first option is recommended, unless Keep for tomorrow is all the card offers.
  @Test func aCardRecommendsItsFirstOptionButNeverSettingItAside() throws {
    var json = try #require(SampleHome.cards(now: .now).first { $0.key == "mn1" }).card
    var card = try JSONDecoder().decode(HomeCard.self, from: JSONSerialization.data(withJSONObject: json))
    #expect(card.options.map(\.id) == ["startTask", "tomorrow"] && card.recommended == 0)
    json["options"] = try Array(#require(json["options"] as? [Any]).suffix(1))
    card = try JSONDecoder().decode(HomeCard.self, from: JSONSerialization.data(withJSONObject: json))
    #expect(card.options.map(\.id) == ["tomorrow"] && card.recommended == nil)
  }

  /// A card this build can't read, such as a kind or a fact tone a newer Mac added, is left out; the rest of the Home still shows.
  /// A finding's exact place is optional, as an older Mac sends none; one this iPhone couldn't open is refused.
  @Test func aCardOfAKindItDoesntKnowIsLeftOut() throws {
    let home = try Self.decode(Self.relayHome.replacingOccurrences(of: #""kind":"approval""#, with: #""kind":"someNewKind""#))
    #expect(home.cards.map(\.kind) == [.review] && home.picks.count == 1 && home.rows.count == 1)
    // Both sample cards carry the fact.
    let tone = try Self.decode(Self.relayHome.replacingOccurrences(of: #""tone":"warn""#, with: #""tone":"someNewTone""#))
    #expect(tone.cards.isEmpty && tone.picks.count == 1)
    // A size that can't be one.
    let size = try Self.decode(Self.relayHome.replacingOccurrences(of: #""additions":420"#, with: #""additions":-1"#))
    #expect(size.cards.map(\.kind) == [.review])
    func anchor(_ fields: String) throws -> HomeFinding.Anchor? {
      let home = try Self.decode(Self.relayHome.replacingOccurrences(of: #""place":"commit.py:212""#, with: fields))
      return try #require(home.cards.last?.findings.first).anchor
    }
    let head = String(repeating: "a", count: 40)
    let place: [String: Any] = ["path": "plugin/storage/commit.py", "side": "RIGHT", "line": 212, "head": head]
    func sent(_ changes: [String: Any]) throws -> HomeFinding.Anchor? {
      let json = try String(decoding: JSONSerialization.data(withJSONObject: place.merging(changes) { _, new in new }), as: UTF8.self)
      return try anchor(#""anchor":\#(json),"place":"commit.py:212""#)
    }
    #expect(try sent([:]) == HomeFinding.Anchor(path: "plugin/storage/commit.py", side: "RIGHT", line: 212, head: head))
    #expect(try anchor(#""place":"commit.py:212""#) == nil)
    #expect(try anchor(#""anchor":null,"place":null"#) == nil)
    // A subject's page is optional too, and any text: opening it checks it.
    for page in ["https://github.com/owner/repo/pull/41", "not a page"] {
      let sent = try Self.decode(Self.relayHome.replacingOccurrences(of: #""ref":"owner/repo#41""#, with: #""url":"\#(page)","ref":"owner/repo#41""#))
      #expect(sent.picks.first?.subject.url == page && (sent.picks.first?.subject.page != nil) == page.hasPrefix("https"))
    }
    #expect(try Self.decode(Self.relayHome).picks.first?.subject.url == nil)
    for bad: [String: Any] in [["path": ""], ["path": "plugin/\ncommit.py"], ["path": String(repeating: "d/", count: 1100)], ["side": "BOTH"], ["line": 0],
                               ["head": "main"]]
    {
      #expect(throws: (any Error).self, "\(bad)") { try sent(bad) }
    }
  }

  /// A card whose moment the Mac doesn't know comes with no time: it still reads, and goes after the cards of its group that
  /// have waited.
  @Test func aCardWithNoKnownTimeStillReadsAndGoesLast() throws {
    // Both cards as reviews: the first waited since 1, the second's moment is unknown.
    let home = try Self.decode(Self.relayHome.replacingOccurrences(of: #""kind":"approval""#, with: #""kind":"review""#)
      .replacingOccurrences(of: #""deadline":300001"#, with: #""deadline":null"#))
    #expect(home.cards.last?.since == nil)
    let mac = MacBadge(id: UUID(), name: "Studio Mac", icon: "monitor", colorIndex: 0, online: true, needsUpdate: false, lastContact: .now)
    let cards = home.cards.reversed().map { HomeModel.Card(mac: mac, card: $0, answer: nil, phase: .idle) }
    #expect(cards.sorted(by: Feed.decideOrder).map(\.card.id) == ["decision:d8d2cb88-1636-48bd-8221-e45d0d3fdf9e", "result:review"])
  }

  /// Each item of the Mac's waiting queue reads as its own kind, with the person its words name, Later's choices and its Context; the
  /// user's own pull request has no Dismiss.
  @Test func theWaitingQueueReadsWithItsPeopleLaterAndContext() throws {
    let cards = try SampleHome.queue(now: .now).map { try JSONDecoder().decode(HomeCard.self, from: JSONSerialization.data(withJSONObject: $0.card)) }
    try cards.forEach { try $0.validate() }
    #expect(cards.map(\.kind) == [.reviewRequest, .reviewAgain, .assigned, .changesRequested, .checkFailed, .markReady, .readyToMerge])
    #expect(cards.map(\.group) == [.people, .people, .people, .work, .work, .work, .work])
    let request = cards[0]
    #expect(request.by == "riley" && request.dismiss?.label == "Got it")
    #expect(request.later?.map(\.id) == ["later:tomorrow", "later:push", "later:checks", "later:time", "less"])
    #expect(request.choices.map(\.id) == ["review", "dismiss", "later:tomorrow", "later:push", "later:checks", "later:time", "less"])
    #expect(request.parts?.map(\.kind) == [.summary, .row, .row, .row] && request.parts?[1].people == ["riley"])
    #expect(cards[1].parts?.map(\.kind) == [.row, .quote, .commit, .commit, .commit] && cards[1].parts?[1].place == "RetryingReader.java:57")
    #expect(cards[4].dismiss == nil && cards[4].options.map(\.id) == ["rerun", "startTask"])
    // A Later id the Mac couldn't take, or a person's name that can't be a login, leaves the card out.
    var json = try #require(SampleHome.queue(now: .now).first).card
    json["later"] = [["id": "later push", "label": "Next push", "hint": "when new commits are pushed", "done": "Set aside"]]
    #expect(throws: (any Error).self) { try JSONDecoder().decode(HomeCard.self, from: JSONSerialization.data(withJSONObject: json)).validate() }
    json = try #require(SampleHome.queue(now: .now).first).card
    json["by"] = "riley smith"
    #expect(throws: (any Error).self) { try JSONDecoder().decode(HomeCard.self, from: JSONSerialization.data(withJSONObject: json)).validate() }
  }

  /// Decide follows the Mac's order: people, the longest waiting first, then the agents' cards, then the user's own work, then news;
  /// and the soonest deadline comes right behind the first card, so it never waits behind the queue.
  @Test func decideFollowsTheMacsOrderAndTheSoonestDeadlineComesSecond() {
    let mac = MacBadge(id: UUID(), name: "Studio Mac", icon: "monitor", colorIndex: 0, online: true, needsUpdate: false, lastContact: .now)
    let queued = ["mr1", "cf1", "ra1", "rr1"].compactMap { SampleHome.queued($0, now: .now) }
    let agents = ["fy1", "f1", "ap1"].compactMap { SampleHome.card($0, now: .now) }
    #expect(queued.count == 4 && agents.count == 3)
    let cards = (queued + agents).map { HomeModel.Card(mac: mac, card: $0, answer: nil, phase: .idle) }
    #expect(Feed.deadlineNext(cards.sorted(by: Feed.decideOrder)).map(\.card.id)
      == ["pick:pr:owner/repo#142", "decision:ap1", "pick:pr:owner/repo#118", "result:f1", "pick:pr:owner/repo#103", "pick:pr:owner/repo#97", "result:fy1"])
    // A first card with the deadline stays first.
    let timedFirst = cards.filter { $0.card.id == "decision:ap1" || $0.card.id == "result:f1" }
    #expect(Feed.deadlineNext(timedFirst.sorted(by: Feed.decideOrder)).map(\.card.id) == ["decision:ap1", "result:f1"])
  }

  private static func decode(_ json: String) throws -> ReadAssistantHome {
    guard case let .assistantHome(home) = try ReadData.decode(Data(json.utf8), query: .assistantHome) else {
      throw CocoaError(.coderReadCorrupt)
    }
    return home
  }

  /// The relay's own sample, from its tests.
  static let relayHome = #"""
  {"version":2,"generatedAt":2,"day":"2026-01-02","cards":[{"id":"decision:d8d2cb88-1636-48bd-8221-e45d0d3fdf9e","kind":"approval","subject":{"kind":"pullRequest","state":"open","ref":"owner/repo#41","title":"Retry storage reads","author":"riley","workspaceID":"workspace","number":41,"taskID":null,"workItemID":null,"ticket":null},"links":[{"kind":"jira","state":"open","ref":"STOR-88","title":"Manifest stats are missing","author":null,"workspaceID":"workspace","number":null,"taskID":null,"workItemID":null,"ticket":{"cloudID":"cloud","issueID":"10088"}}],"taskID":"d8d2cb88-1636-48bd-8221-e45d0d3fdf9e","deadline":300001,"since":1,"verdict":"Claude wants to run the catalog tests.","command":"./mvnw test -pl :catalog","facts":[{"icon":"globe","text":"network access","tone":"warn","mono":false}],"options":[{"id":"allowOnce","label":"Allow once","done":"Allowed once","confirm":null,"opens":false}],"dismiss":{"id":"dismiss","label":"Dismiss","done":"Dismissed","confirm":null,"opens":false},"context":[],"asked":"Claude · your task","draft":null,"reviewID":null,"findings":[],"thread":null,"pull":{"commits":null,"files":6,"additions":420,"deletions":30}},{"id":"result:review","kind":"review","subject":{"kind":"pullRequest","state":"open","ref":"owner/repo#41","title":"Retry storage reads","author":"riley","workspaceID":"workspace","number":41,"taskID":null,"workItemID":null,"ticket":null},"links":[{"kind":"jira","state":"open","ref":"STOR-88","title":"Manifest stats are missing","author":null,"workspaceID":"workspace","number":null,"taskID":null,"workItemID":null,"ticket":{"cloudID":"cloud","issueID":"10088"}}],"taskID":"d8d2cb88-1636-48bd-8221-e45d0d3fdf9e","deadline":null,"since":null,"verdict":"Claude wants to run the catalog tests.","command":"./mvnw test -pl :catalog","facts":[{"icon":"globe","text":"network access","tone":"warn","mono":false}],"options":[{"id":"allowOnce","label":"Allow once","done":"Allowed once","confirm":null,"opens":false}],"dismiss":{"id":"dismiss","label":"Dismiss","done":"Dismissed","confirm":null,"opens":false},"context":[],"asked":"Claude · your task","draft":null,"reviewID":"review","findings":[{"id":"finding","label":"F-1","severity":"high","title":"Backoff passes the lock timeout","body":"Cap it.","place":"commit.py:212","suggestion":"delay = min(delay, 19)","revision":1,"version":3,"resolved":false,"postable":true,"messages":[{"mine":true,"text":"Everywhere?","at":1}],"replying":true}],"thread":null}],"picks":[{"id":"pick:pr:owner/repo#44","reason":"asked","upNext":false,"subject":{"kind":"pullRequest","state":"open","ref":"owner/repo#41","title":"Retry storage reads","author":"riley","workspaceID":"workspace","number":41,"taskID":null,"workItemID":null,"ticket":null},"links":[],"size":"M","since":1,"title":"Retry storage reads","why":"riley pushed fixes","primary":{"id":"review","label":"Re-review","done":"Re-review started","confirm":null,"opens":false},"less":true,"thread":"d8d2cb88-1636-48bd-8221-e45d0d3fdf9e"}],"done":1,"tomorrow":1,"yourDay":{"id":"day:2026-01-02","day":"2026-01-02","verdict":"1 finished.","finished":[{"kind":"shipped","text":"Merged Cache manifest lists","key":"owner/repo#36"}],"open":[{"kind":"tomorrow","text":"Add Parquet stats","key":null}],"worth":null},"rows":[{"id":"row:d8d2cb88-1636-48bd-8221-e45d0d3fdf9e","taskID":"d8d2cb88-1636-48bd-8221-e45d0d3fdf9e","workspaceID":"workspace","title":"Add retry budget","step":"Editing StorageClient.java","startedAt":1,"stuck":{"since":1,"action":{"id":"stop","label":"Stop this turn","done":"Stopped","confirm":null,"opens":false}},"links":[{"kind":"pullRequest","state":"open","ref":"owner/repo#41","title":"Retry storage reads","author":"riley","workspaceID":"workspace","number":41,"taskID":null,"workItemID":null,"ticket":null}]}],"work":[{"id":"pick:pr:owner/repo#36","kind":"done","outcome":"Merged","subject":{"kind":"pullRequest","state":"open","ref":"owner/repo#41","title":"Retry storage reads","author":"riley","workspaceID":"workspace","number":41,"taskID":null,"workItemID":null,"ticket":null},"title":"Cache manifest lists","at":1,"where":"phone"}],"decisions":[{"id":"d-1","card":"approval:a1","outcome":"Approved","option":null,"tone":"success","verdict":"Run the migration?","key":"repo#41","options":["Approve","Deny"],"chosen":0,"where":"mac","at":1,"failed":null}]}
  """#
}
