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

struct AssistantPresentationTests {
  /// A chip row placed at the width it reported breaks its lines exactly as it measured them, so its last chip never drops
  /// below the measured height and gets cut off by the next row.
  @Test func chipRowsKeepTheirLinesAtTheWidthTheyReport() {
    var seed: UInt64 = 42
    func next() -> CGFloat {
      seed = seed &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407
      return CGFloat(seed >> 11) / CGFloat(1 << 53)
    }
    for _ in 0 ..< 2000 {
      let sizes = (0 ..< 2 + Int(next() * 7)).map { _ in CGSize(width: 1 + next() * 120, height: 18) }
      let width = 60 + next() * 300
      let measured = FlowRow.arrange(sizes, width: width, spacing: 10, lineSpacing: 4)
      let placed = FlowRow.arrange(sizes, width: measured.size.width, spacing: 10, lineSpacing: 4)
      #expect(placed.origins == measured.origins && placed.size == measured.size)
    }
  }

  @Test func homeReadsEveryPartOfTheDesign() throws {
    for board in SampleHome.Board.allCases {
      let data = try JSONSerialization.data(withJSONObject: SampleHome.home(board, travel: false, now: Date(timeIntervalSince1970: 2_000_000_000)))
      guard case let .assistantHome(value) = try ReadData.decode(data, query: .assistantHome) else { Issue.record("Expected Home"); return }
      if board == .busy {
        #expect(value.cards.map(\.kind) == [.approval, .approval, .question, .stuck, .delivered])
        #expect(value.cards[0].options.map(\.label) == ["Allow once", "Allow for this task", "Deny"])
        #expect(value.cards[0].options[1].undoable && !value.cards[0].options[0].undoable)
        #expect(value.cards[1].facts.map(\.tone) == [.risk, .neutral])
        #expect(value.rows.count == 3 && value.focus?.kind == "Re-review" && value.picks.last?.upNext == true)
        #expect(value.picksDone == 1 && value.picksTotal == 5 && value.doneToday == 2)
      }
    }
  }

  @Test func homeRejectsUnboundedPartsAndLeavesOutUnknownCards() throws {
    var object = SampleHome.home(.busy, travel: false, now: Date(timeIntervalSince1970: 2_000_000_000))
    func decode(_ change: (inout [String: Any]) -> Void) throws {
      var copy = object
      change(&copy)
      _ = try ReadData.decode(JSONSerialization.data(withJSONObject: copy), query: .assistantHome)
    }
    #expect(throws: Never.self) { try decode { _ in } }
    var cards = try #require(object["cards"] as? [[String: Any]])
    // A kind this build doesn't know leaves its card out; a card out of bounds still fails the read.
    var invented = object
    invented["cards"] = [cards[0].merging(["kind": "invented"]) { $1 }]
    guard case let .assistantHome(home) = try ReadData.decode(JSONSerialization.data(withJSONObject: invented), query: .assistantHome) else {
      Issue.record("Expected the Home read")
      return
    }
    #expect(home.cards.isEmpty)
    let options = try #require(cards[0]["options"] as? [[String: Any]])
    #expect(throws: (any Error).self) { try decode { $0["cards"] = [cards[0].merging(["options": options + [options[0].merging(["id": "option.9"]) { $1 }]]) { $1 }] } }
    #expect(throws: (any Error).self) { try decode { $0["cards"] = [cards[0].merging(["options": [options[0].merging(["id": "two words"]) { $1 }]]) { $1 }] } }
    let facts = try #require(cards[1]["facts"] as? [[String: Any]])
    #expect(throws: (any Error).self) { try decode { $0["cards"] = [cards[1].merging(["facts": facts + facts]) { $1 }] } }
    #expect(throws: (any Error).self) { try decode { $0["picksDone"] = 6 } }
    #expect(throws: (any Error).self) { try decode { $0["cards"] = [cards[0], cards[0]] } }
    cards[0]["verdict"] = String(repeating: "v", count: 401)
    object["cards"] = cards
    #expect(throws: (any Error).self) { try decode { _ in } }
  }

  @Test func messagesKeepProposalResultFailureAndOriginalOrder() throws {
    let json = """
    {"version":1,"generatedAt":2000000000000,"conversation":{"id":"00000000-0000-4000-8000-000000000003","title":"Work","updatedAt":2000000000000,"expiresAt":2000604800000},"truncated":false,"messages":[
      {"id":"draft","kind":"DRAFT","text":"Proposed task","at":2000000000000,"truncated":false,"references":[],"proposal":{"kind":"DRAFT","body":"Stored acceptance criteria","repository":"sample/project","workspaceID":"workspace","workItemID":"work-1","truncated":false}},
      {"id":"result","kind":"RECEIPT","text":"Stopped named turn","at":2000000000001,"truncated":false,"references":[],"result":{"operation":"STOP","outcome":"DONE","detail":"Named turn stopped"}},
      {"id":"failure","kind":"FAILURE","text":"Provider unavailable","at":2000000000002,"truncated":false}
    ]}
    """
    guard case let .messages(value) = try ReadData.decode(Data(json.utf8), query: .messages(conversationID: "00000000-0000-4000-8000-000000000003", limit: 50)) else { Issue.record("Expected messages"); return }
    #expect(value.messages.map(\.kind) == ["DRAFT", "RECEIPT", "FAILURE"])
    #expect(value.messages[0].proposal?.body == "Stored acceptance criteria")
    #expect(value.messages[1].result?.operation == "STOP")
    #expect(throws: (any Error).self) { try ReadData.decode(Data(json.replacingOccurrences(of: "\"outcome\":\"DONE\"", with: "\"outcome\":\"INFERRED\"").utf8), query: .messages(conversationID: "00000000-0000-4000-8000-000000000003", limit: 50)) }
  }

  private var taskID: String {
    "00000000-0000-4000-8000-000000000001"
  }

  /// The composer's "@" follows the Mac: shortcuts when empty, then commands, the Mac's repositories, and @contribute's focus.
  @Test @MainActor func taskCommandsOfferCommandsThenRepositoriesThenAFocus() {
    let repositories = ["example/project", "example/docs", "other/tool"]
    func offered(_ draft: String) -> [String]? {
      TaskCommandSuggestions.options(draft, repositories: repositories)?.map(\.text)
    }
    #expect(offered("") == nil)
    #expect(offered("@") == ["@contribute ", "@fix ", "@review ", "@backport "])
    #expect(offered("@re") == ["@review "])
    #expect(offered("@fix ") == ["@fix example/project ", "@fix example/docs ", "@fix other/tool "])
    #expect(offered("@Fix EXAMPLE/d") == ["@fix example/docs "])
    #expect(offered("@contribute example/project ")?.count == 5)
    #expect(offered("@contribute example/project per") == ["@contribute example/project performance "])
    // After @fix, @review or @backport and a known repository, the words search its items until a link is chosen.
    #expect(TaskCommandSuggestions.itemSearch("@fix example/project ", repositories: repositories)?.query == "")
    #expect(TaskCommandSuggestions.itemSearch("@Review EXAMPLE/DOCS flaky retry", repositories: repositories).map { "\($0.command) \($0.repository) \($0.query)" }
      == "review example/docs flaky retry")
    #expect(TaskCommandSuggestions.itemSearch("@fix example/project #12", repositories: repositories)?.query == "#12")
    for draft in ["@contribute example/project bug", "@fix nowhere/else 12", "@backport example/project Retry the upload #3 too"] {
      #expect(TaskCommandSuggestions.itemSearch(draft, repositories: repositories) == nil, "\(draft)")
    }
    // A chosen item reads as the Mac shows it: its title, cut to 40 characters, and its number.
    #expect(ItemSuggestions.label(title: "Retry  the upload", number: 3) == "Retry the upload #3")
    #expect(ItemSuggestions.label(title: String(repeating: "a", count: 50), number: 7) == String(repeating: "a", count: 39) + "… #7")
    // Plain words, a full command and anything that matches nothing offer nothing.
    for draft in ["Fix the flaky test", "@fix example/project the date picker", "@nothing", "@fix nowhere"] {
      #expect(offered(draft) == [], "\(draft)")
    }
  }

  /// Typing "@" and a name's start offers the conversation's people; a choice completes the name and a space.
  @Test @MainActor func commentMentionsCompleteTheTypedName() {
    #expect(CommentSheet.mention("Thanks @ri") == "ri" && CommentSheet.mention("@") == "" && CommentSheet.mention("mail@host") == nil)
    #expect(CommentSheet.mention("Thanks @riley ") == nil)
    #expect(CommentSheet.mentioning("riley", in: "Thanks @ri") == "Thanks @riley ")
  }

  /// The toolbar's pair marks open after a space and close right after the words; line marks start a new line.
  @Test @MainActor func markdownMarksGoWhereTypingGoes() {
    let bold = MentionField.marks[0]
    let quote = MentionField.marks[3]
    #expect(MentionField.adding(bold, to: "Looks") == "Looks **" && MentionField.isOpen("**", in: "Looks **"))
    #expect(MentionField.adding(bold, to: "Looks **good") == "Looks **good**" && !MentionField.isOpen("**", in: "Looks **good**"))
    #expect(MentionField.adding(quote, to: "Seen") == "Seen\n> " && MentionField.adding(quote, to: "") == "> ")
  }
}
