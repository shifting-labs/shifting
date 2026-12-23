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
import CryptoKit
import Foundation
import os
@testable import Shifting
import ShiftingRemote
import ShiftingSync
import SwiftUI
import Testing

private let jane = GitHubUser(id: 1002, login: "jane-example")
private let sam = GitHubUser(id: 1003, login: "sam-example")
private let lee = GitHubUser(id: 1005, login: "lee-example")
private let talk = id(3310)

private func id(_ number: Int) -> UUID {
  UUID(uuidString: String(format: "3F2504E0-4F89-41D3-9A0C-%012d", number)) ?? UUID()
}

private func message(_ number: Int, change: Int? = nil, from: GitHubUser = sam, text: String? = nil, replyTo: UUID? = nil, thread: UUID? = nil, replies: ChatMessage.Replies? = nil, reaches: [Int64] = [],
                     event: ChatMessage.Event? = nil, sentAt: Date = Date(timeIntervalSince1970: 1), deleted: Bool = false, offensive: Bool? = nil) -> ChatMessage
{
  ChatMessage(id: id(number), number: number, change: change ?? number, from: from, text: text ?? "Message \(number)", offensive: offensive, replyTo: replyTo, thread: thread, replies: replies, reaches: reaches, event: event,
              sentAt: Int64(sentAt.timeIntervalSince1970 * 1000), deleted: deleted)
}

private func standing(_ conversation: UUID = talk, with other: GitHubUser = sam, status: ChatStanding.Status = .open, read: Int = 0, unread: Int = 0, mentions: Int = 0, muted: Bool = false,
                      topic: ChatStanding.Topic? = nil) -> ChatStanding
{
  ChatStanding(id: conversation, status: status, members: [.init(github: jane, read: read)] + (topic == nil ? [.init(github: other)] : []), topic: topic, unread: unread, mentions: mentions, muted: muted)
}

private func page(_ messages: [ChatMessage], in conversation: UUID = talk, thread: UUID? = nil, gap: Bool = false, before: Int? = nil) -> ChatFrame {
  .messages(ChatPage(conversation: conversation, thread: thread, messages: messages, gap: gap, before: before))
}

private func people(_ notifications: ChatNotifications = ChatNotifications(direct: true, mentions: true, groups: false, showText: true), friends: [ChatPerson] = [], blocked: [ChatPerson] = []) -> ChatPeople {
  ChatPeople(privacy: ChatPrivacy(messages: .shared, requests: .anyone, findable: true, receipts: true), notifications: notifications, friends: friends, incoming: [], outgoing: [], blocked: blocked)
}

private extension ChatState {
  func after(run: Bool = false, _ frames: ChatFrame...) -> ChatState {
    var state = self
    if run {
      state.startRun()
    }
    frames.forEach { state.apply($0) }
    return state
  }

  var numbers: [Int] {
    conversations[talk]?.messages.map(\.number) ?? []
  }
}

/// Caught up with messages 11 to 60, of a longer conversation.
private let started = ChatState().after(run: true, .conversation(standing()), page((11 ... 60).map { message($0) }, gap: true), .caughtUp)

struct ChatFrameTests {
  private static let examples = URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().appending(path: "remote/protocol/examples/chat")

  /// The Java tests and the Mac's read the same files.
  @Test func readsAndWritesEveryExampleOfTheProtocol() throws {
    func uuid(_ end: String) throws -> UUID {
      try #require(UUID(uuidString: "3F2504E0-4F89-41D3-9A0C-0305E82C33" + end))
    }
    let code = "q3Vf0Zk9TnC-1xUe_LwB7A"
    let asked: [String: ChatAction] = try [
      "accept": .accept(uuid("10")), "addPeople": .addPeople(uuid("20"), [1005]), "admin": .admin(uuid("20"), 1003, on: true), "answer": .answer(uuid("01"), accept: true),
      "ask": .ask(1002, note: "Hi Jane, about example/harbor#482: can we talk it over here?"), "block": .block(1005), "cancel": .cancel(uuid("01")), "catchUp": .catchUp([(uuid("10"), 4)]),
      "delete": .delete(uuid("12")), "edit": .edit(uuid("12"), "Looks good. Can we ship it in 1.9?"), "find": .find("jane"), "hide": .hide(uuid("10")), "join": .join(code),
      "link": .link(uuid("20"), days: 7, uses: 10), "look": .look(code), "mute": .mute(uuid("10"), true), "newGroup": .newGroup(uuid("20"), name: "example/harbor", people: [1003, 1005]),
      "newTopic": .newTopic(uuid("22"), group: uuid("20"), name: "example/harbor#482"), "older": .older(uuid("22"), thread: uuid("11"), before: 51),
      "pin": .pin(uuid("11"), true), "pinChat": .pinChat(uuid("10"), true), "search": .search("ship 1.9", within: uuid("20"), page: 0),
      "posted": .posted(uuid("12"), "https://github.com/example/harbor/pull/482#discussion_r2100000001"), "react": .react(uuid("11"), "👍", on: true), "read": .read(uuid("10"), number: 2),
      "removePerson": .removePerson(uuid("20"), 1005), "rename": .rename(uuid("20"), "Harbor"),
      "report": .report(lee, message: uuid("41"), .insult, note: "Second time this week.", block: true),
      "send": .send(ChatOutgoing(id: uuid("12"), conversation: uuid("10"), text: "Looks good. Can we ship it in 1.8?", replyTo: uuid("11"))),
      "settings": .settings(ChatPrivacy(messages: .shared, requests: .anyone, findable: true, receipts: true, cover: true), ChatNotifications(direct: true, mentions: true, groups: false, showText: false)),
      "unblock": .unblock(1005), "unfriend": .unfriend(1003), "unlink": .unlink(uuid("20")),
    ]
    let said: Set = ["found", "state", "conversation", "messages", "caughtUp", "group", "gone", "linked", "looked", "pins", "searched"]
    let names = try FileManager.default.contentsOfDirectory(atPath: Self.examples.path).map { $0.replacing(".json", with: "") }
    // The Mac's chat alone says which repositories people share, and shows admins what's reported.
    let onMac: Set = ["repositories", "judge"]
    #expect(Set(names) == said.union(asked.keys).union(onMac))
    for name in names where !onMac.contains(name) {
      let example = try Data(contentsOf: Self.examples.appending(path: "\(name).json"))
      if let action = asked[name] {
        #expect(try JSONSerialization.jsonObject(with: Data(action.line.utf8)) as? NSDictionary == JSONSerialization.jsonObject(with: example) as? NSDictionary, "\(name)")
      } else {
        #expect(ChatFrame.read(example) != nil, "\(name)")
      }
    }
    #expect(ChatFrame.read(Data(#"{"type":"chat","frame":{"kind":"typing"}}"#.utf8)) == nil)
  }
}

struct ChatStateTests {
  @Test func keepsMessagesInOrderEachAsItsLatestChangeLeftIt() {
    let later = started.after(page([message(62)]), page([message(61)]), page([message(20, change: 64, text: "Edited")]), page([message(20, change: 63, text: "Older words")]))
    #expect(Array(later.numbers.suffix(3)) == [60, 61, 62])
    #expect(later.conversations[talk]?.messages.first { $0.number == 20 }?.text == "Edited")
    #expect(later.conversations[talk]?.change == 64)
  }

  @Test func putsAnOlderPageFirstAndLeavesOutNewsOfAMessageItDoesNotHold() {
    var waiting = started
    waiting.load(talk, thread: nil)
    waiting = waiting.after(page([message(3, change: 61, text: "Edited")]))
    #expect(waiting.numbers.first == 11)
    #expect(waiting.conversations[talk]?.log.loading == true && waiting.conversations[talk]?.change == 61)
    let answered = waiting.after(page((1 ... 10).map { message($0, change: $0 == 5 ? 70 : $0) }, before: 11))
    #expect(answered.numbers.count == 60)
    #expect(answered.conversations[talk]?.log.whole == true && answered.conversations[talk]?.log.loading == false && answered.conversations[talk]?.change == 61)
  }

  @Test func catchesUpFromTheLastChangeItSurelyHolds() {
    // Message 70 comes before the server got to what was missed, and the connection drops again.
    let cut = started.after(run: true, .conversation(standing()), page([message(70)]))
    #expect(cut.conversations[talk]?.change == 60)
    let caught = cut.after(run: true, .conversation(standing()), page([message(5, change: 66), message(61), message(70)]), .caughtUp)
    #expect(caught.numbers.first == 11 && Array(caught.numbers.suffix(3)) == [60, 61, 70])
    #expect(caught.conversations[talk]?.change == 70)
    // Too much missed: what's held before the newest page goes, since the ones between aren't there.
    #expect(started.after(run: true, .conversation(standing()), page((101 ... 150).map { message($0) }, gap: true), .caughtUp).numbers.first == 101)
    // One the server no longer lists is gone, as is one hidden here or on another device.
    #expect(started.after(run: true, .caughtUp).conversations.isEmpty)
    #expect(started.after(.conversation(standing(status: .hidden))).conversations.isEmpty)
    // Without members it's over: they left the server, whatever a search said before.
    let found = started.after(.found(ChatFound(query: "sam", people: [ChatMatch(github: sam, shared: 1, askable: false)])))
    #expect(found.after(.conversation(standing(status: .hidden))).found != nil)
    let over = found.after(.conversation(ChatStanding(id: talk, status: .hidden, members: [], unread: 0, mentions: 0, muted: false)))
    #expect(over.conversations.isEmpty && over.found == nil)
  }

  @Test func keepsATopicApartFromItsThreadsAndAGroupUntilItsGone() {
    let harbor = id(900)
    func topic(_ last: Int) -> ChatFrame {
      .conversation(standing(topic: .init(group: harbor, name: "example/harbor#482", last: last)))
    }
    let group = ChatFrame.group(ChatGroup(id: harbor, name: "example/harbor", general: id(901), people: [.init(github: jane, admin: true)], muted: false))
    let caught = ChatState().after(run: true, group, topic(63), page((11 ... 60).map { message($0) }, gap: true), .caughtUp)
    #expect(caught.conversations[talk]?.latest == 63)
    // News of a thread nobody opened here only counts as heard; the message it's under says how many replies it has.
    let replies = ChatMessage.Replies(count: 1, lastNumber: 64, lastAt: 1, people: [sam])
    let news = caught.after(topic(64), page([message(11, change: 64, replies: replies), message(64, change: 65, thread: id(11))]))
    #expect(news.numbers.count == 50 && news.conversations[talk]?.threads.isEmpty == true && news.conversations[talk]?.change == 65)
    #expect(news.conversations[talk]?.messages.first?.replies == replies)
    // Opened, it's asked for: what comes meanwhile and its page end up in order, and the topic's own page is untouched.
    var open = news
    open.load(talk, thread: id(11))
    // A page that never came is asked for again after the next connection.
    #expect(open.after(run: true).conversations[talk]?.threads.isEmpty == true)
    open = open.after(page([message(65, change: 67, thread: id(11))]), page([message(64, change: 65, thread: id(11))], thread: id(11), before: ChatLimits.newest))
    #expect(open.conversations[talk]?.threads[id(11)]?.messages.map(\.number) == [64, 65])
    #expect(open.conversations[talk]?.threads[id(11)]?.whole == true && open.numbers.count == 50 && open.conversations[talk]?.log.whole == false)
    // A gap may have skipped replies, so the thread is asked for again.
    #expect(open.after(run: true, group, topic(200), page([message(200)], gap: true), .caughtUp).conversations[talk]?.threads.isEmpty == true)
    // Left, here or on another device, or while away: the group and its topics go.
    for left in [open.after(.gone(harbor)), open.after(run: true, .caughtUp)] {
      #expect(left.groups.isEmpty && left.conversations.isEmpty)
    }
  }
}

struct ChatFindTests {
  private func search(_ query: String, in group: UUID? = nil, page: Int = 0, _ hits: [ChatMessage], more: Bool = false) -> ChatFrame {
    .searched(ChatSearched(query: query, within: group, page: page, hits: hits.map { ChatHit(conversation: talk, message: $0) }, more: more))
  }

  @Test func readsAroundAMessageFurtherBackUntilThatMeetsTheNewest() {
    // Messages 200 to 249 of a longer conversation, then the page around message 50.
    let newest = ChatState().after(run: true, .conversation(standing()), page((200 ... 249).map { message($0) }, gap: true), .caughtUp)
    let away = newest.after(page((26 ... 75).map { message($0) }, before: 76))
    #expect(away.numbers.first == 200 && away.conversations[talk]?.past?.start == 26 && away.conversations[talk]?.past?.end == 76)
    // News changes a message in either, and says nothing of one between them.
    let news = away.after(page([message(30, change: 250, text: "Edited"), message(90, change: 251), message(252)]))
    #expect(news.conversations[talk]?.past?.messages.first { $0.number == 30 }?.text == "Edited")
    #expect(news.conversations[talk]?.past?.messages.count == 50 && news.numbers.last == 252 && news.conversations[talk]?.message(id(90)) == nil)
    // Pages on either side join it, and the last one the newest.
    let wider = news.after(page((1 ... 25).map { message($0) }, before: 26), page((76 ... 125).map { message($0) }, before: 126), page((126 ... 175).map { message($0) }, before: 176))
    #expect(wider.conversations[talk]?.past?.whole == true && wider.conversations[talk]?.past?.messages.count == 175)
    let met = wider.after(page((176 ... 225).map { message($0) }, before: 226))
    #expect(met.conversations[talk]?.past == nil && met.numbers == Array(1 ... 249) + [252] && met.conversations[talk]?.log.whole == true)
    // One somewhere else takes its place, and a gap leaves none.
    #expect(news.after(page((101 ... 150).map { message($0) }, before: 151)).conversations[talk]?.past?.start == 101)
    #expect(news.after(run: true, .conversation(standing()), page((400 ... 449).map { message($0) }, gap: true), .caughtUp).conversations[talk]?.past == nil)
  }

  @Test func keepsWhatsPinnedAsTheMessagesChange() {
    let pinned = started.after(.pins(ChatPins(conversation: talk, pins: [.init(message: message(3), by: jane, at: 2), .init(message: message(20), by: sam, at: 1)])))
    let later = pinned.after(page([message(3, change: 61, text: "Edited"), message(20, change: 62, deleted: true)]))
    #expect(later.conversations[talk]?.pins.map(\.message.text) == ["Edited"])
  }

  @Test func goesToAMessageHeldFurtherBackOrInAThread() throws {
    let held = try #require(started.after(page((1 ... 4).map { message($0) }, before: 5)).conversations[talk])
    func step(_ jump: ChatJump, in conversation: ChatConversation? = nil, under: UUID? = nil) -> ChatJump.Step? {
      jump.step(in: conversation ?? held, under: under)
    }
    #expect(step(ChatJump(conversation: talk, to: message(20))) == .show(id(20), past: false))
    #expect(step(ChatJump(conversation: talk, to: message(3))) == .show(id(3), past: true))
    #expect(step(ChatJump(conversation: talk, to: message(8))) == .load(before: 34))
    #expect(step(ChatJump(conversation: id(1), to: message(20))) == nil)
    // One in a thread first goes to the message that thread is under.
    var reply = ChatJump(ChatHit(conversation: talk, message: message(44, thread: id(20)), under: 20), query: "x")
    #expect(step(reply) == .show(id(20), past: false) && step(reply, under: id(20)) == nil)
    reply.entered = true
    var open = held
    open.threads[id(20)] = ChatThread(messages: [message(44, thread: id(20))])
    #expect(step(reply) == nil && step(reply, in: open, under: id(20)) == .show(id(44), past: false))
    open.threads[id(20)] = ChatThread(messages: [message(50, thread: id(20))])
    #expect(step(reply, in: open, under: id(20)) == .load(before: 50))
    open.threads[id(20)]?.whole = true
    #expect(step(reply, in: open, under: id(20)) == .gone)
  }

  @Test func addsEachPageOfASearchOnceAndKeepsWhatFitsWhileTypingOn() {
    let found = started.after(search("back", [message(9, text: "Backoff"), message(8, text: "Back off")], more: true))
    #expect(found.hits("back", within: nil).hits.map(\.message.number) == [9, 8] && found.hits("back", within: nil).next == 1)
    let more = found.after(search("back", page: 1, [message(8, text: "Back off"), message(2, text: "Back")]), search("other", page: 2, [message(1)]))
    #expect(more.searched?.hits.map(\.message.number) == [9, 8, 2] && more.hits("back", within: nil).next == nil)
    let typing = more.hits("BACKOFF", within: nil)
    #expect(typing.hits.map(\.message.number) == [9] && typing.waiting && typing.next == nil)
    // One within a chat is kept apart.
    let within = more.after(search("back", in: talk, [message(2, text: "Back")]))
    #expect(within.searched?.hits.count == 3 && within.hits("back", within: talk).hits.count == 1 && within.hits("back", within: id(1)).hits.isEmpty)
    #expect(within.hits("", within: nil).hits.isEmpty && !within.hits("", within: nil).waiting)
  }

  /// The Mac's `search.test.tsx` and `model.test.ts` hold its own rules to the same examples.
  @Test func marksEachWordAndStartsALongMessageNearTheFirst() {
    func marked(_ text: String, _ query: String) -> [String] {
      let words = ChatFind.marked(AttributedString(text), query)
      return words.runs.filter { $0.swiftUI.backgroundColor != nil }.map { String(words[$0.range].characters) }
    }
    #expect(marked("Backoff, then back off", "back backoff") == ["Backoff", "back"] && marked("a+b (or a*b)", "A+B") == ["a+b"] && marked("as it is", "").isEmpty)
    let long = message(1, text: "Please put **full jitter** on top of the backoff, not instead")
    #expect(ChatFind.excerpt(long, "backoff", lead: 20) == "…on top of the backoff, not instead")
    #expect(ChatFind.excerpt(long, "please", lead: 20) == "Please put full jitter on top of the backoff, not instead")
    #expect(ChatFind.excerpt(message(1, text: "See [the plan](https://example.com/backoff)"), "backoff", lead: 60) == "See [the plan](https://example.com/backoff)")
    #expect(ChatFind.excerpt(message(1, text: String(repeating: "x", count: 80) + "backoff"), "backoff", lead: 20) == "…backoff")
    #expect(ChatFind.query("  ship\n 1.9 ") == "ship 1.9" && ChatFind.query(String(repeating: "a", count: 200)).count == 100)
  }

  @Test func saysAMessageInPlainWordsOnOneLine() {
    #expect(message(1, text: "lee-example, jane-example", event: .added).eventText(you: jane, between: false) == "sam-example added lee-example, you")
    #expect(message(1, text: "jane-example", event: .joined).eventText(you: jane, between: true) == "sam-example joined with your invite")
    for (text, words) in [
      ("**One** thing on the `backoff`,\nsee [the *docs*](https://example.com/a_b)", "One thing on the backoff, see the docs"), ("> quoted\n\n- first\n- second", "quoted first second"),
      ("Cap `max_wait_ms` in harbor/mirror#482, not https://github.com/harbor/mirror/pull/9", "Cap max_wait_ms in #482, not #9"),
      ("Before I approve:\nhttps://github.com/harbor/mirror/pull/482#discussion_r7", "Before I approve: #482"), ("```ts\nconst a = b * c * d;\n```", "const a = b * c * d;"),
      ("2 * 3 * 4 is __not__ a_b_c", "2 * 3 * 4 is not a_b_c"), ("# Plan\n1. ~~Wait~~ go", "Plan 1. Wait go"),
    ] {
      #expect(message(1, text: text).words == words)
    }
  }

  @Test func tellsWhatHappenedToAPullRequestAfterTheChatFirstMentionedIt() {
    func at(_ seconds: Int) -> Date {
      Date(timeIntervalSince1970: Double(seconds))
    }
    let messages = [message(10, text: "Morning", sentAt: at(10)), message(20, text: "See harbor/mirror#482", sentAt: at(20)), message(30, text: "And https://github.com/harbor/mirror/pull/482 again", sentAt: at(30))]
    let verdicts = [(HostingVerdict.Kind.changesRequested, 15), (.changesRequested, 25), (.approved, 40), (.merged, 50)].map { HostingVerdict(kind: $0, actor: "kim-example", at: at($1)) }
    func lines(topic: String? = nil, until: Date = .distantFuture) -> [ChatReview] {
      ChatReview.happened(to: ChatReview.mentions(in: messages, topic: topic), until: until) { $0.number == 482 ? verdicts : [] }
    }
    #expect(lines().map(\.verdict.at) == [25, 40, 50].map(at))
    // A topic about it tells everything since it started; a stretch further back only what came before its end.
    #expect(lines(topic: "harbor/mirror#482 Cap the wait").count == 4 && lines(until: at(41)).count == 2)
    let rows = ChatRow.rows(messages, reviews: lines(), outbox: [], me: jane, readTo: .max)
    #expect(rows.map { $0.review == nil ? $0.message?.number ?? 0 : -1 } == [10, 20, -1, 30, -1, -1] && Set(rows.map(\.key)).count == 6)
    #expect(rows[3].continued == false)
  }
}

struct ChatListTests {
  private let noon = Calendar.current.date(from: DateComponents(year: 2026, month: 12, day: 22, hour: 12)) ?? .now

  private func before(_ minutes: Double) -> Date {
    noon.addingTimeInterval(-60 * minutes)
  }

  private func state(_ conversations: [(ChatStanding, [ChatMessage])]) -> ChatState {
    var state = ChatState()
    state.people = people(friends: [ChatPerson(github: sam, shared: 2), ChatPerson(github: lee, shared: 0)])
    for (standing, messages) in conversations {
      state = state.after(.conversation(standing), page(messages, in: standing.id))
    }
    return state
  }

  @Test func listsChatsNewestFirstApartFromRequestsAndFriendsYouHaveNoneWith() {
    let held = state([
      (standing(id(1), unread: 2), [message(1, sentAt: before(1))]), (standing(id(2), with: GitHubUser(id: 1007, login: "kim-example"), unread: 5, muted: true), [message(1, sentAt: noon)]),
      (standing(id(3), with: GitHubUser(id: 1008, login: "ann-example"), status: .request, unread: 1), [message(1, sentAt: noon)]),
    ])
    #expect(held.list(.all, typed: "").map(\.name) == ["kim-example", "sam-example"])
    #expect(held.list(.unread, typed: " SAM").map(\.name) == ["sam-example"])
    #expect(held.friendsWithoutChat(typed: "").map(\.github.login) == ["lee-example"])
    // Two unread, and one request; a muted chat adds nothing.
    #expect(held.waiting == 3)
    func preview(_ message: ChatMessage) -> String? {
      state([(standing(), [message])]).list(.all, typed: "").first?.preview
    }
    #expect(preview(message(1, from: jane, text: "Thanks,\nmerged")) == "You: Thanks, merged" && preview(message(1, text: "", deleted: true)) == "Message deleted")
    // Between two, whoever joined came to the server with the other's invite. The list has their name right above.
    #expect(preview(message(1, text: "jane-example", event: .joined)) == "Joined with your invite" && preview(message(1, from: jane, text: "sam-example", event: .joined)) == "You joined with sam-example’s invite")
  }

  @Test func listsAGroupOnceForAllItsTopicsAndWhatCallsForYouInIt() {
    let harbor = id(900), general = id(901), pull = id(902), release = id(903)
    func held(muted: Bool) -> ChatState {
      func topic(_ topic: UUID, _ name: String, unread: Int = 0, mentions: Int = 0) -> ChatStanding {
        standing(topic, unread: unread, mentions: mentions, muted: muted, topic: .init(group: harbor, name: name, last: 1))
      }
      return state([
        (standing(), [message(1, sentAt: before(5))]), (topic(general, "General", unread: 1), [message(1, from: lee, text: "sam-example", event: .joined, sentAt: before(9))]),
        (topic(pull, "harbor/mirror#482 Cap the wait", unread: 4, mentions: 1), [message(1, text: "Merged", sentAt: before(1))]), (topic(release, "Release 1.8"), []),
      ]).after(.group(ChatGroup(id: harbor, name: "harbor/mirror", general: general, people: [.init(github: GitHubUser(id: 1009, login: "max-example"), admin: true)], muted: muted)))
    }
    let open = held(muted: false)
    #expect(open.list(.all, typed: "").map { "\($0.name) \($0.unread) \($0.preview)" } == ["harbor/mirror 5 sam-example: Merged", "sam-example 0 Message 1"])
    #expect(open.list(.people, typed: "").map(\.name) == ["sam-example"] && open.list(.groups, typed: "").map(\.name) == ["harbor/mirror"])
    #expect(open.list(.all, typed: "release").map { "\($0.name) \($0.named?.topic?.name ?? "")" } == ["harbor/mirror Release 1.8"] && open.list(.all, typed: "harbor").first?.named == nil)
    #expect([talk, general, pull].compactMap { open.conversations[$0] }.map(open.place) == ["sam-example", "harbor/mirror · General", "harbor/mirror · #482"])
    #expect(open.groups[harbor].map(open.topics)?.map(\.id) == [general, release, pull])
    // Muted, only what reaches you counts.
    #expect(held(muted: true).list(.groups, typed: "").first?.unread == 1 && held(muted: true).waiting == 1)
    #expect([general, release].compactMap { open.conversations[$0] }.map(open.preview) == ["lee-example joined with a link from sam-example", "No messages yet"])
    // Its topics aren't chats with someone, and the people in it can be written to.
    #expect(open.conversation(with: jane.id) == nil && open.person(1009)?.github.login == "max-example")
  }

  /// The Mac's `model.test.ts` holds its own rules to the same.
  @Test func keepsFromYouWhatYouReportedBlockedOrMayFindOffensive() {
    let max = GitHubUser(id: 1009, login: "max-example")
    var held = state([(standing(topic: .init(group: id(900), name: "General", last: 1)), [message(1)]), (standing(id(1)), [])])
    held.people = people(friends: [ChatPerson(github: lee, shared: 0)], blocked: [ChatPerson(github: sam, shared: 2)])
    held.people?.reported = [ChatReported(message: id(3), standing: .left), ChatReported(message: id(4), standing: .waiting)]
    func kept(_ message: ChatMessage, in conversation: UUID = talk) -> ChatKept? {
      held.kept(message, in: held.conversations[conversation])
    }
    #expect([kept(message(1)), kept(message(3)), kept(message(4, from: lee))] == [.blocked, .reported(.left), .reported(.waiting)])
    #expect(kept(message(1, from: max, offensive: true)) == .offensive && kept(message(1, from: max)) == nil && kept(message(1, from: lee, offensive: true)) == nil)
    #expect(kept(message(1, from: jane, offensive: true)) == nil && kept(message(1, deleted: true)) == nil && kept(message(1), in: id(1)) == nil)
    #expect(held.list(.all, typed: "").isEmpty == false && held.preview(held.conversations[talk] ?? .init(standing: standing())) == "sam-example: You blocked them.")
    held.people?.privacy.cover = false
    #expect(kept(message(1, from: max, offensive: true)) == nil)

    // Reports need an admin who isn't the one reported, and one message is reported once.
    #expect(!held.canReport(sam.id))
    held.people?.admins = [sam.id]
    #expect(!held.canReport(sam.id) && held.canReport(lee.id) && !held.canReport(lee.id, message: id(4)) && held.canReport(lee.id, message: id(5)))
  }

  @Test func findsPeopleYouKnowHereWhoCannotBeSearchedFor() {
    var held = state([(standing(with: GitHubUser(id: 1007, login: "kim-example")), [])])
    held.found = ChatFound(query: "example", people: [ChatMatch(github: sam, shared: 2, askable: false)])
    #expect(held.peopleHere("example").map(\.github.login) == ["sam-example", "lee-example", "kim-example"])
    #expect(held.peopleHere("example").first?.askable == false && held.peopleHere("LEE").count == 1)
  }

  @Test func saysWhenByHowLongAgo() {
    let day = 24.0 * 60
    #expect([0, 1, 3].map { ChatTime.day(before($0 * day), now: noon) } == ["Today", "Yesterday", "Saturday"])
    #expect(ChatTime.day(before(30 * day), now: noon) == "Nov 22")
    #expect([1, 3, 400].map { ChatTime.listed(before($0 * day), now: noon) } == ["Yesterday", "Sat", "Nov 17, 2025"])
    #expect(ChatTime.listed(noon, now: noon) == ChatTime.clock(noon))
  }

  @Test func putsDaysNewMessagesAndOnePersonsRunInTheLogAndWhatsOnItsWayLast() {
    let rows = ChatRow.rows([
      message(1, sentAt: before(1440)), message(2, sentAt: before(1439)), message(3, sentAt: before(10)), message(4, sentAt: before(4)), message(5, replyTo: id(1), sentAt: before(3)),
    ], outbox: [ChatOutgoing(id: id(6), text: "On it", sentAt: noon, unsent: true)], me: jane, readTo: 3, now: noon)
    #expect(rows.map(\.day) == ["Yesterday", nil, "Today", nil, nil, nil])
    #expect(rows.map(\.isNew) == [false, false, false, true, false, false] && rows.map(\.continued) == [false, true, false, false, false, false])
    #expect(rows.last?.from == jane && rows.last?.outgoing?.unsent == true)
    // A thread's replies start apart from the message they're under.
    #expect(ChatRow.rows([message(1, sentAt: before(3)), message(2, thread: id(1), sentAt: before(2)), message(3, thread: id(1), sentAt: before(1))], outbox: [], me: jane, readTo: 3, now: noon)
      .map(\.continued) == [false, false, true])
    // Your own words are never new to you.
    #expect(ChatRow.rows([message(9, from: jane, sentAt: noon)], outbox: [], me: jane, readTo: 3, now: noon).first?.isNew == false)
  }

  /// The Mac's `model.test.ts` holds its own rules to the same examples.
  @Test func saysAMessageInPlainWordsOnOneLine() {
    for (text, words) in [
      ("**One** thing on the `backoff`,\nsee [the *docs*](https://example.com/a_b)", "One thing on the backoff, see the docs"), ("> quoted\n\n- first\n- second", "quoted first second"),
      ("Cap `max_wait_ms` in harbor/mirror#482, not https://github.com/harbor/mirror/pull/9", "Cap max_wait_ms in #482, not #9"),
      ("```ts\nconst a = b * c * d;\n```", "const a = b * c * d;"), ("2 * 3 * 4 is __not__ a_b_c", "2 * 3 * 4 is not a_b_c"), ("# Plan\n1. ~~Wait~~ go", "Plan 1. Wait go"),
    ] {
      #expect(ChatText.words(text) == words)
    }
  }

  /// Whoever writes to you can make a text to hold your screen up with.
  @Test(arguments: ["\n", "[", "![", " \n", "`a ", "**a "]) func saysOneMadeToBeSlowAtOnce(piece: String) {
    let text = "a" + String(repeating: piece, count: ChatLimits.text / piece.count) + "b"
    var words = ""
    #expect(cpuTime { words = ChatText.words(text) } < .milliseconds(100))
    #expect(words.hasPrefix("a") && words.hasSuffix("b"))
  }

  @Test func readsAUsernameHoweverItsPastedAndWordsWithoutWhatTheServerTurnsAway() {
    for typed in ["jane-example", " @jane-example ", "https://github.com/jane-example/", "github.com/jane-example"] {
      #expect(ChatText.login(typed) == "jane-example", "\(typed)")
    }
    for typed in ["", "Jane Example", "https://github.com/example/harbor", "-jane"] {
      #expect(ChatText.login(typed) == nil, "\(typed)")
    }
    #expect(ChatText.cleaned("  \u{1b}[31mred\u{7}\tand\nplain ") == "[31mred\tand\nplain")
    let code = "AbCdEfGhIjKlMnOpQrStUv"
    #expect(ChatText.groupLink(code).flatMap { ChatText.joinCode("Come in: \($0.absoluteString).") } == code)
    for text in ["", code, "shifting://group/\(code)x", "shifting://join?server=example.com"] {
      #expect(ChatText.joinCode(text) == nil, "\(text)")
    }
  }
}

struct ChatLinkTests {
  private let repository = "https://github.com/owner/repo"

  private func shown(_ text: String) -> [String] {
    ChatLink.links(in: text).map { link in
      switch link.kind {
      case let .item(item): item.key
      case let .comment(item, id): "\(id) on \(item.key)"
      case let .page(title, place): "\(title) in \(place)"
      }
    }
  }

  /// The Mac's `links.test.ts` holds its own rules to the same examples.
  @Test func findsEachFormOfAGitHubLink() {
    #expect(shown("\(repository)/pull/12, \(repository)/issues/13#issuecomment-5 and Other-Org/some.repo#14.") == ["owner/repo#12", "owner/repo#13", "other-org/some.repo#14"])
    #expect(shown("\(repository)/pull/12/files \(repository)/pull/15/checks?check_run_id=1") == ["owner/repo#12", "owner/repo#15"])
    #expect(shown("\(repository)/pull/12#discussion_r99 \(repository)/pull/12/files#r97 \(repository)/pull/12/changes#r98") == ["99 on owner/repo#12", "97 on owner/repo#12", "98 on owner/repo#12"])
    let sha = String(repeating: "3f2a91c0", count: 5)
    #expect(shown("\(repository)/commit/\(sha) \(repository)/pull/12/commits/\(sha)") == ["Commit 3f2a91c in owner/repo", "Commit 3f2a91c in owner/repo"])
    #expect(shown("\(repository)/blob/\(sha)/src/retry.ts#L40-L48 \(repository)/blob/main/README.md") == ["retry.ts:40–48 in owner/repo", "README.md in owner/repo"])
  }

  @Test func leavesOutCodeRepeatsAndWhatOnlyLooksLikeALink() {
    #expect(shown("See [the fix](\(repository)/pull/12), **\(repository)/pull/12** and owner/repo#12") == ["owner/repo#12"])
    #expect(shown("`owner/repo#1` and ``\(repository)/pull/2``\n```ts\n\(repository)/pull/3\n```\nowner/repo#4") == ["owner/repo#4"])
    #expect(shown("```\n\(repository)/pull/3").isEmpty)
    #expect(shown("#12, a/b/c#1, owner/repo#0, owner/repo#12a, https://, https://%").isEmpty)
    #expect(shown("https://example.com/ https://www.example.com/a/retry?x=1") == ["example.com in example.com", "a/retry in example.com"])
  }

  @Test func readsATextMadeToBeSlowAtOnce() {
    // Every row of ticks is longer than the last, so none has its end.
    let ticks = (1 ... 125).map { String(repeating: "`", count: $0) }.joined(separator: "a")
    var links = [""]
    #expect(cpuTime { links = shown(ticks) } < .milliseconds(200))
    #expect(links.isEmpty)
  }

  @Test func namesATopicByItsPullRequest() {
    let about = ChatLink.topic("harbor/mirror#482 Cap the wait")
    #expect(about?.item == ChatItem(repository: "harbor/mirror", number: 482) && about?.short == "#482 Cap the wait")
    #expect(["Release 1.8", "After harbor/mirror#482", "#482"].allSatisfy { ChatLink.topic($0) == nil })
  }

  @Test func linksAndNamesStandOutButNotInCodeOrAnAddress() {
    let text = "👋 @Sam-Example see owner/repo#12, `@sam-example owner/repo#13`, [owner/repo#14](https://example.com), https://example.com/?to=@sam-example and @nobody or me@sam-example"
    #expect(ChatLink.linked(text, named: ["sam-example"]) { $0.url }
      == "👋 **@Sam-Example** see [owner/repo#12](https://github.com/owner/repo/issues/12), `@sam-example owner/repo#13`, [owner/repo#14](https://example.com), "
      + "https://example.com/?to=@sam-example and @nobody or me@sam-example")
  }

  @Test func dropsALineThatIsOnlyALinkWithACard() {
    let link = "\(repository)/pull/12#discussion_r7"
    let ids: Set = ["comment:7"]
    #expect(ChatLink.without(ids, in: "Before the cut:\n\(link)") == "Before the cut:")
    #expect(ChatLink.without(ids, in: " \(link) ").isEmpty)
    #expect(ChatLink.without(ids, in: "\(link)\nCan you?\n\nThanks") == "Can you?\n\nThanks")
    // Its place in a sentence, another comment, and a comment without a card stay.
    for text in ["See \(link)", "\(link)8", "Before the cut:\n\(link)\n".replacing("r7", with: "r8")] {
      #expect(ChatLink.without(ids, in: text) == text.trimmingCharacters(in: .newlines))
    }
    #expect(ChatLink.without([], in: link) == link)
  }
}

@MainActor
struct ChatsTests {
  private let macID = DeviceIdentity(), phone = DeviceIdentity()

  /// Chat over a server the test scripts, turned on as the settings kept it.
  private func connect(echo: Duration = .seconds(30)) async throws -> (chats: Chats, companion: CompanionServer, servers: Servers) {
    let defaults = try #require(UserDefaults(suiteName: "chats-\(UUID())"))
    let servers = Servers()
    let companion = CompanionServer(socket: { _, _ in servers.make() })
    let chats = Chats(server: companion, defaults: defaults, echo: echo)
    chats.turnOn(who: .anyone)
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: macID.id, accountScope: String(repeating: "a", count: 64), macName: "Test Mac",
                                 macPublicKey: macID.publicIdentity.publicKey, phoneID: phone.id, phoneName: "Test iPhone",
                                 phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now - 1000, expiresAt: now + 86_400_000, revision: 1, status: .active)
    companion.start([macID.id: ServerAddress(macID: macID.id, host: "shifting.example.com", pin: nil, issuedAt: now, expiresAt: now + 86_400_000)], grants: [grant], phone: phone,
                    sealing: [SealingKeyPair(key: .init(), createdAt: .now)])
    return (chats, companion, servers)
  }

  /// Yours end at the right edge without a face, the others' start at the left with theirs, each as wide as its words and never the whole way.
  @Test func yoursStandAtTheRightAndTheOthersAtTheLeft() async throws {
    let (chats, _, _) = try await connect()
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "chats-\(UUID())")), recentFile: nil)
    func drawn(_ from: GitHubUser, _ text: String) throws -> ClosedRange<Int> {
      let row = ChatMessageRow(row: .row(message(1, from: from, text: text)), you: jane) {}
      let image = try #require(ImageRenderer(content: row.environment(chats).environment(store).environment(Shell()).frame(width: 358)).cgImage)
      var pixels = [UInt8](repeating: 0, count: image.width * image.height * 4)
      let context = CGContext(data: &pixels, width: image.width, height: image.height, bitsPerComponent: 8, bytesPerRow: image.width * 4, space: CGColorSpaceCreateDeviceRGB(),
                              bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
      context?.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
      let columns = (0 ..< image.width).filter { x in (0 ..< image.height).contains { pixels[($0 * image.width + x) * 4 + 3] > 0 } }
      return try #require(columns.first) ... #require(columns.last)
    }
    let long = String(repeating: "The mirror list loads twice on start. ", count: 6)
    let (mine, theirs) = try (drawn(jane, "Hi"), drawn(sam, "Hi"))
    #expect(mine.upperBound == 357 && mine.lowerBound > 280, "Yours: \(mine)")
    #expect(theirs.lowerBound == 0 && theirs.upperBound < 240, "Theirs: \(theirs)")
    let (myLong, theirLong) = try (drawn(jane, long), drawn(sam, long))
    #expect((78 ... 100).contains(myLong.lowerBound), "At most 78% of the width: \(myLong)")
    #expect((260 ... 289).contains(theirLong.upperBound), "At most 78% of what's beside the face: \(theirLong)")
  }

  @Test func anAppWithoutChatsNeverTurnsItOn() throws {
    #expect(Chats.isInThisBuild, "A development build has Chats")
    let defaults = try #require(UserDefaults(suiteName: "chats-\(UUID())"))
    defaults.set(true, forKey: "chatOn")
    let servers = Servers()
    let chats = Chats(server: CompanionServer(socket: { _, _ in servers.make() }), defaults: defaults, isIncluded: false)
    chats.turnOn()
    chats.open(notified: UUID())
    chats.show(sample: ChatSample.state())
    #expect(!chats.isOn && chats.opening == nil && !chats.isSample)
  }

  private func welcome(_ server: ScriptedServer, features: [String] = ["chat"]) throws {
    try server.deliver(.challenge(nonce: Data(repeating: 7, count: 32)))
    try server.deliver(.welcome(protocolVersion: 1, features: features, run: UUID(), keys: [], peers: [], admin: false))
  }

  private func asked(_ server: ScriptedServer) -> [String] {
    server.lines.filter { $0.contains(#""type":"chat""#) }
  }

  private static let state = #"{"type":"chat","frame":{"kind":"state","privacy":{"messages":"shared","requests":"anyone","findable":true,"receipts":true},"notifications":{"direct":true,"mentions":true,"groups":false,"showText":true},"friends":[],"incoming":[],"outgoing":[],"blocked":[]}}"#
  private static let caughtUp = #"{"type":"chat","frame":{"kind":"caughtUp"}}"#
  private static let opened = #"{"type":"chat","frame":{"kind":"conversation","id":"\#(talk)","status":"open","members":[{"github":{"id":1002,"login":"jane-example"},"read":0},{"github":{"id":1003,"login":"sam-example"}}],"unread":1,"mentions":0,"muted":false,"pinned":false}}"#

  private func words(_ message: UUID, _ number: Int, from: GitHubUser = sam) -> String {
    #"{"type":"chat","frame":{"kind":"messages","conversation":"\#(talk)","gap":false,"messages":[{"id":"\#(message)","number":\#(number),"change":\#(number),"from":{"id":\#(from.id),"login":"\#(from.login)"},"text":"Message \#(number) 👋","reaches":[],"sentAt":1,"deleted":false,"reactions":[]}]}}"#
  }

  @Test func saysWhatItChoseOnceThenCatchesUpAndSendsWhatWaited() async throws {
    let (chats, companion, servers) = try await connect()
    #expect(chats.state.link == .connecting && chats.host == "shifting.example.com")
    try await eventually { servers.all.count == 1 }
    let first = servers.all[0]
    try welcome(first)
    try await eventually { asked(first).count == 1 }
    // Nobody's words were read yet, so what turning it on chose waits for the server to know this person.
    #expect(asked(first) == [ChatAction.catchUp([]).line])
    first.deliver(Self.state)
    try await eventually { asked(first).count == 3 }
    #expect(Array(asked(first).dropFirst()) == [ChatAction.settings(ChatPrivacy(messages: .anyone, requests: .anyone, findable: true, receipts: true),
                                                                    ChatNotifications(direct: true, mentions: true, groups: false, showText: true)).line, ChatAction.catchUp([]).line])
    [Self.opened, words(id(1), 1), #"{"type":"chat","frame":{"kind":"later"}}"#, Self.caughtUp].forEach(first.deliver)
    try await eventually { chats.state.caughtUp }
    #expect(chats.state.conversations[talk]?.messages.map(\.text) == ["Message 1 👋"] && chats.me == jane)

    // Out of reach: the message waits, and goes once caught up again, under the same ID; anything else says it didn't go.
    companion.stop()
    var told: [String] = []
    chats.say = { told.append($0) }
    let mine = ChatOutgoing(id: id(2), conversation: talk, text: "Hi")
    chats.send(mine)
    #expect(chats.state.outbox == [mine] && !chats.act(.mute(talk, true)) && told.count == 1)
  }

  @Test func tellsItsPagesOnceTheServerSaysWhoThisPersonIsOnGitHub() async throws {
    let (chats, _, servers) = try await connect()
    try await eventually { servers.all.count == 1 }
    try welcome(servers.all[0])
    try await eventually { chats.state.link == .connected }
    #expect(chats.me == nil && !chats.isUnnamed)
    for github in [nil, jane] {
      let told = OSAllocatedUnfairLock(initialState: false)
      withObservationTracking { _ = (chats.isUnnamed, chats.me) } onChange: { told.withLock { $0 = true } }
      try servers.all[0].deliver(.account(account(of: phone, from: macID, github: github)))
      try await eventually { told.withLock(\.self) }
      #expect(chats.me == github && chats.isUnnamed == (github == nil) && !chats.hasNoChat)
    }
    // The same server without chat, as it says when it welcomes this iPhone again.
    try welcome(servers.all[0], features: [])
    try servers.all[0].deliver(.account(account(of: phone, from: macID)))
    try await eventually { chats.hasNoChat }
  }

  @Test func aMessageTheServerNeverSendsBackDidNotGo() async throws {
    let (chats, _, servers) = try await connect(echo: .milliseconds(50))
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try welcome(server)
    [Self.state, Self.opened, Self.caughtUp].forEach(server.deliver)
    try await eventually { chats.state.caughtUp }
    var went = false
    chats.send(ChatOutgoing(id: id(2), conversation: talk, text: "Hi")) { went = true }
    #expect(asked(server).last == ChatAction.send(ChatOutgoing(id: id(2), conversation: talk, text: "Hi")).line)
    try await eventually { chats.state.outbox.first?.unsent == true }
    #expect(!went)
    // Late, but it came: the server has it.
    server.deliver(words(id(2), 2, from: jane))
    try await eventually { went }
    #expect(chats.state.outbox.isEmpty)
  }

  /// The chat as its screen shows it, kept up with the messages that come.
  private struct Shown: View {
    @Environment(Chats.self) private var chats

    var body: some View {
      ChatTalk(conversation: chats.state.conversations[talk], empty: "", prompt: "", deleting: "") {} instead: {}
    }
  }

  private func scroll(in view: UIView) -> UIScrollView? {
    if let scroll = view as? UIScrollView, !(view is UITextView) {
      return scroll
    }
    return view.subviews.lazy.compactMap { scroll(in: $0) }.first
  }

  /// Going back down from the first message shows the newest ones with their top on screen for a moment, which asked for the page
  /// before them, and that page then held the top in place.
  @Test func goingDownFromTheFirstMessageReachesTheNewest() async throws {
    let (chats, companion, servers) = try await connect()
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try welcome(server)
    func page(_ numbers: Range<Int>, _ rest: String) -> String {
      let messages = numbers.map { #"{"id":"\#(id($0))","number":\#($0),"change":\#($0),"from":{"id":1003,"login":"sam-example"},"text":"Message \#($0)","reaches":[],"sentAt":1,"deleted":false,"reactions":[]}"# }
      return #"{"type":"chat","frame":{"kind":"messages","conversation":"\#(talk)",\#(rest),"messages":[\#(messages.joined(separator: ","))]}}"#
    }
    [Self.state, Self.opened, page(251 ..< 301, #""gap":true"#), Self.caughtUp].forEach(server.deliver)
    try await eventually { chats.state.caughtUp }
    var answered = 0
    let answers = Task {
      while !Task.isCancelled {
        let older = asked(server).compactMap { $0.firstMatch(of: /"before":(\d+)/).flatMap { Int($0.1) } }
        for before in older.dropFirst(answered) {
          server.deliver(page(max(1, before - 50) ..< before, #""gap":false,"before":\#(before)"#))
        }
        answered = older.count
        try? await Task.sleep(for: .milliseconds(5))
      }
    }
    defer { answers.cancel() }

    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "chats-\(UUID())")), recentFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, board: .answered)
    chats.jump = ChatJump(conversation: talk, to: message(2))
    await OnScreen.take()
    defer { OnScreen.free() }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    let host = UIHostingController(rootView: Shown().environment(chats).environment(store).environment(sync).environment(companion).environment(Shell()).environment(Overlays()).environment(HomeMemory()).environment(Talk()))
    window.rootViewController = host
    window.isHidden = false
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    try await eventually { chats.jump == nil && chats.state.conversations[talk]?.past?.messages.first?.number == 1 }
    try await Task.sleep(for: .milliseconds(800))
    let view = try #require(scroll(in: host.view))
    #expect(view.contentOffset.y <= 40, "At the first message")

    chats.send(ChatOutgoing(id: id(301), conversation: talk, text: "Hi"))
    try await Task.sleep(for: .milliseconds(800))
    let left = view.contentSize.height + view.adjustedContentInset.bottom - view.bounds.maxY
    #expect(left < 2, "\(left) points above the newest message")
  }

  @Test func tellsOfNewMessagesOnlyAsThePersonSetIt() {
    /// What the frames so far, then this one, tell of.
    func told(_ frames: ChatFrame..., of page: ChatPage) -> Int? {
      var before = ChatState().after(run: true, .state(people()), .conversation(standing()), .caughtUp)
      frames.forEach { before.apply($0) }
      var after = before
      after.apply(.messages(page))
      return Chats.wanted(before, after, page)?.number
    }
    func news(_ messages: ChatMessage..., before: Int? = nil) -> ChatPage {
      ChatPage(conversation: talk, messages: messages, gap: false, before: before)
    }
    #expect(told(of: news(message(2), message(3))) == 3)
    #expect(told(of: news(message(2), before: 9)) == nil && told(of: news(message(2, from: jane))) == nil && told(of: news(message(2, text: "", deleted: true))) == nil)
    #expect(told(page([message(2)]), of: news(message(2, change: 3, text: "Edited"))) == nil)
    #expect(told(.conversation(standing(muted: true)), of: news(message(5))) == nil && told(.conversation(standing(status: .request)), of: news(message(5))) == nil)
    #expect(told(.conversation(standing(read: 7)), of: news(message(7))) == nil)
    #expect(told(.state(people(ChatNotifications(direct: false, mentions: true, groups: true, showText: false))), of: news(message(8))) == nil)
    // That someone came with your invite, and not your own coming.
    #expect(told(of: news(message(3, text: "jane-example", event: .joined))) == 3 && told(of: news(message(3, from: jane, text: "sam-example", event: .joined))) == nil)
    // In a group: what reaches you, muted or not; of the rest only when asked for, outside its threads.
    func topic(muted: Bool) -> ChatFrame {
      .conversation(standing(muted: muted, topic: .init(group: id(900), name: "General", last: 1)))
    }
    let everything = ChatFrame.state(people(ChatNotifications(direct: true, mentions: false, groups: true, showText: true)))
    #expect(told(topic(muted: true), of: news(message(4, thread: id(1), reaches: [jane.id]))) == 4)
    #expect(told(topic(muted: false), of: news(message(4))) == nil && told(everything, topic(muted: false), of: news(message(4))) == 4)
    #expect(told(everything, topic(muted: true), of: news(message(4))) == nil && told(everything, topic(muted: false), of: news(message(4, thread: id(1)))) == nil)
    #expect(told(everything, topic(muted: false), of: news(message(4, reaches: [jane.id]))) == nil && told(everything, topic(muted: false), of: news(message(4, event: .joined))) == nil)
    #expect(told(.state(people(blocked: [ChatPerson(github: sam, shared: 0)])), topic(muted: false), of: news(message(4, reaches: [jane.id]))) == nil)
  }

  @Test func aNotificationNamesItsChat() {
    #expect(Chats.conversation(fromNotification: ["chat": ["conversation": talk.uuidString.lowercased(), "message": "x"]]) == talk)
    #expect(Chats.conversation(fromNotification: ["alert": "x"]) == nil)
  }
}
