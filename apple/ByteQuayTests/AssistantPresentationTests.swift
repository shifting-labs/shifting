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

  @Test func todayReadsAuthoritativeStatesAndBoundedReferences() throws {
    let data = Data(today.utf8)
    guard case let .assistantToday(value) = try ReadData.decode(data, query: .assistantToday) else { Issue.record("Expected Today"); return }
    #expect(value.items.first?.status == "dismissed")
    #expect(value.items.first?.reference?.workItemID == "work-1")
    #expect(value.attention.first?.state == "ANSWER_REQUIRED")
    #expect(value.attention.first?.reference?.taskID == taskID)
    #expect(value.truncated)
  }

  @Test func rejectsMalformedReferenceScopeAndUnboundedCards() throws {
    #expect(throws: (any Error).self) { try ReadData.decode(Data(today.replacingOccurrences(of: "\"hostingRepositoryID\":2", with: "\"hostingRepositoryID\":null").utf8), query: .assistantToday) }
    #expect(throws: (any Error).self) { try ReadData.decode(Data(today.replacingOccurrences(of: "ANSWER_REQUIRED", with: "invented").utf8), query: .assistantToday) }
    var object = try #require(JSONSerialization.jsonObject(with: Data(today.utf8)) as? [String: Any])
    let items = try #require(object["items"] as? [[String: Any]])
    object["items"] = (0 ..< 21).map { index in var item = items[0]; item["id"] = "work-\(index)"; return item }
    #expect(throws: (any Error).self) { try ReadData.decode(JSONSerialization.data(withJSONObject: object), query: .assistantToday) }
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

  private var today: String {
    """
    {"version":1,"generatedAt":2000000000000,"day":"2033-05-18","state":"READY","enabled":true,"agendaGeneratedAt":2000000000000,"summary":"Stored agenda","failure":null,"truncated":true,
     "items":[{"id":"work:work-1","title":"Plan","action":"Review","reason":"Stored reason","status":"dismissed","doneText":null,"truncated":false,"reference":{"kind":"workItem","workspaceID":"workspace","hostingAccountID":1,"hostingRepositoryID":2,"workItemID":"work-1","title":"Plan"}}],
     "attention":[{"id":"question:1","title":"Question","message":"Choose a scope","state":"ANSWER_REQUIRED","occurredAt":2000000000000,"expiresAt":2000000300000,"truncated":false,"reference":{"kind":"task","workspaceID":"workspace","hostingAccountID":1,"hostingRepositoryID":2,"taskID":"\(taskID)","title":"Task"}}]}
    """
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
