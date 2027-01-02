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
      "send": .send(ChatOutgoing(id: uuid("12"), conversation: uuid("10"), text: "Looks good. Can we ship it in 1.8?", files: [
        ChatFile(id: uuid("60"), name: "mirror-list.png", size: 184_320, picture: .init(width: 1600, height: 1000)),
        ChatFile(id: uuid("61"), name: "ci-retry.log", size: 18432, words: .init(start: "10:41:07  sa-1  try 1  503  wait 0.2 s\n10:41:07  sa-1  try 2  503  wait 0.4 s", lines: 214)),
      ], replyTo: uuid("11"))),
      "pass": .pass, "listFiles": .listFiles(.init(which: .pictures, place: uuid("22")), page: 0), "dropFile": .dropFile(uuid("62")),
      "settings": .settings(ChatPrivacy(messages: .shared, requests: .anyone, findable: true, receipts: true, cover: true), ChatNotifications(direct: true, mentions: true, groups: false, showText: false)),
      "unblock": .unblock(1005), "unfriend": .unfriend(1003), "unlink": .unlink(uuid("20")),
    ]
    let said: Set = ["found", "state", "conversation", "messages", "caughtUp", "group", "gone", "linked", "looked", "pins", "searched", "listedFiles", "passed"]
    let names = try FileManager.default.contentsOfDirectory(atPath: Self.examples.path).map { $0.replacing(".json", with: "") }
    // The Mac's chat alone says which repositories people share, shows admins what's reported, and says how far the work on it is.
    let onMac: Set = ["repositories", "judge", "share"]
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
    guard case let .messages(page) = try ChatFrame.read(Data(contentsOf: Self.examples.appending(path: "messages.json"))), case let .state(people) = try ChatFrame.read(Data(contentsOf: Self.examples.appending(path: "state.json"))) else {
      Issue.record("Neither reads")
      return
    }
    // Work that ended with a review, and work whose Mac is gone.
    #expect(page.messages.compactMap(\.work).map(\.kind) == [.review, .fix] && page.messages.compactMap { $0.work?.awaySince }.count == 1 && people.work == true)
  }

  /// Counted on from, some numbers would close the app.
  @Test func readsNoNumberThatNoChatHas() throws {
    let example = try String(contentsOf: Self.examples.appending(path: "messages.json"), encoding: .utf8)
    let sent = try #require(example.firstMatch(of: /"sentAt" : (\d+)/))
    let with = { (number: String) in Data(example.replacingCharacters(in: sent.output.1.startIndex ..< sent.output.1.endIndex, with: number).utf8) }
    for number in ["0", "7", "999999999999999"] {
      #expect(ChatFrame.read(with(number)) != nil, "\(number)")
    }
    for number in ["-1", "1000000000000000", "\(Int64.max)", "1e3", "1E3", "10.0"] {
      #expect(ChatFrame.read(with(number)) == nil, "\(number)")
    }
    // What stands in words is no number.
    let text = try #require(example.firstMatch(of: /"text" : "([^"]*)"/))
    let says = { (words: String) in Data(example.replacingCharacters(in: text.output.1.startIndex ..< text.output.1.endIndex, with: words).utf8) }
    #expect(ChatFrame.read(says(#"-1 \" 12345678901234567890 \\"#)) != nil)
  }

  /// A thread's first page is asked for with a number the server repeats in its answer.
  @Test func readsTheAnswerToWhatItAsksOfAThread() throws {
    let asked = try JSONSerialization.jsonObject(with: Data(ChatAction.older(talk, thread: id(11), before: ChatLimits.newest).line.utf8)) as? [String: Any]
    let before = try #require((asked?["frame"] as? [String: Any])?["before"] as? Int)
    let answer = #"{"type":"chat","frame":{"kind":"messages","conversation":"\#(talk)","thread":"\#(id(11))","messages":[],"gap":false,"before":\#(before)}}"#
    guard case let .messages(page) = ChatFrame.read(Data(answer.utf8)) else {
      Issue.record("The thread's page isn't read")
      return
    }
    #expect(page.thread == id(11) && page.before == before)
  }
}

struct ChatStateTests {
  @Test func restoredRequestsPinsAndMutedCountsTakeEffectWithoutReconnecting() throws {
    let topic = id(500)
    let about = ChatStanding.Topic(group: id(501), name: "Tests", last: 1)
    let question = message(1, text: "Can you review this?")
    let pins = ChatPins(conversation: talk, pins: [.init(message: question, by: sam, at: 1)])
    var state = started.after(.pins(pins), .conversation(standing(topic, unread: 1, mentions: 1, muted: true, topic: about)))
    #expect(state.conversations[topic]?.calls == 1 && state.conversations[talk]?.pins.count == 1)
    state.apply(.pins(ChatPins(conversation: talk, pins: [])))
    state.apply(.conversation(standing(topic, muted: true, topic: about)))
    #expect(state.conversations[topic]?.calls == 0 && state.conversations[talk]?.pins.isEmpty == true)
    state.apply(.conversation(standing(status: .hidden)))
    state.apply(.conversation(standing(status: .request)))
    state.apply(page([question]))
    let request = try #require(state.messageRequests.first)
    #expect(request.messages == [question])
  }

  @Test func onlyYourEchoInTheRightChatAndThreadConfirmsAMessage() {
    let other = UUID()
    var state = started.after(.conversation(standing(other, with: lee)))
    let reply = ChatOutgoing(id: id(61), conversation: talk, text: "Reply", thread: id(30))
    let direct = ChatOutgoing(id: id(62), person: sam.id, text: "Hi")
    state.outbox = [reply, direct]
    let mine = [message(61, from: jane, thread: id(30)), message(62, from: jane)]
    state.apply(page(mine, in: other))
    state.apply(page([message(61, from: jane, thread: id(31)), message(62, from: sam)]))
    #expect(state.outbox == [reply, direct])
    #expect(state.apply(page(mine)) == [reply.id: reply, direct.id: direct])
    #expect(state.outbox.isEmpty)
  }

  @Test func anOverlappingPageKeepsEachMessageOnceAtItsNewestRevision() {
    let repeated = [message(10, change: 64), message(10), message(11), message(12, change: 63), message(12, change: 65)]
    let state = started.after(page(repeated, before: 13))
    #expect(state.numbers == Array(10 ... 60))
    #expect(state.conversations[talk]?.messages.prefix(3).map(\.change) == [64, 11, 65])
  }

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
    // The server says nothing of one with nothing in it, so there's nothing older to ask for or to wait for.
    #expect(ChatState().after(run: true, .conversation(standing()), .caughtUp).conversations[talk]?.log.whole == true)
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
    // The rest of the newest ones comes meanwhile, as all of a memo does: it stays until they reach it.
    let behind = news.after(page((150 ... 199).map { message($0) }, before: 200))
    #expect(behind.conversations[talk]?.past?.start == 26 && behind.numbers.first == 150)
    let reached = behind.after(page((76 ... 149).map { message($0) }, before: 150))
    #expect(reached.conversations[talk]?.past == nil && reached.numbers == Array(26 ... 249) + [252])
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
    let files = [ChatFile(id: id(7), name: "backoff.log", size: 9), ChatFile(id: id(8), name: "heap.zip", size: 9)]
    #expect(ChatFind.excerpt(ChatMessage(id: id(1), number: 1, change: 1, from: sam, text: "", files: files, sentAt: 1, deleted: false), "backoff", lead: 20) == "2 files", "Found by a file's name, it says what it has")
    #expect(ChatFind.query("  ship\n 1.9 ") == "ship 1.9" && ChatFind.query(String(repeating: "a", count: 200)).count == 100)
  }

  @Test func saysAMessageInPlainWordsOnOneLine() {
    #expect(message(1, text: "lee-example, jane-example", event: .added).eventText(you: jane, between: false) == "sam-example added lee-example, you")
    #expect(message(1, text: "jane-example", event: .joined).eventText(you: jane, between: true) == "sam-example joined with your code")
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
    // Between two, whoever joined came to the server with the other's code. The list has their name right above.
    #expect(preview(message(1, text: "jane-example", event: .joined)) == "Joined with your code" && preview(message(1, from: jane, text: "sam-example", event: .joined)) == "You joined with sam-example’s code")
  }

  @Test func listsAGroupOnceForAllItsTopicsAndWhatCallsForYouInIt() {
    let harbor = id(900), general = id(901), pull = id(902), release = id(903)
    func held(muted: Bool) -> ChatState {
      func topic(_ topic: UUID, _ name: String, unread: Int = 0, mentions: Int = 0, last: Int = 1) -> ChatStanding {
        standing(topic, unread: unread, mentions: mentions, muted: muted, topic: .init(group: harbor, name: name, last: last))
      }
      return state([
        (standing(), [message(1, sentAt: before(5))]), (topic(general, "General", unread: 1), [message(1, from: lee, text: "sam-example", event: .joined, sentAt: before(9))]),
        (topic(pull, "harbor/mirror#482 Cap the wait", unread: 4, mentions: 1), [message(1, text: "Merged", sentAt: before(1))]), (topic(release, "Release 1.8", last: 0), []),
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
    #expect([general, release].compactMap { open.conversations[$0] }.map { open.preview($0) } == ["lee-example joined with a link from sam-example", "No messages yet"])
    // Its topics aren't chats with someone, and the people in it can be written to.
    #expect(open.conversation(with: jane.id) == nil && open.person(1009)?.github.login == "max-example")
  }

  @Test func saysWhatIsGoneWhereChatIsNotKeptForGood() {
    let harbor = id(900), general = id(901), release = id(902)
    func topic(_ topic: UUID, _ name: String, last: Int) -> ChatStanding {
      standing(topic, topic: .init(group: harbor, name: name, last: last))
    }
    var held = state([(standing(), []), (topic(general, "General", last: 7), []), (topic(release, "Release 1.8", last: 0), [])])
      .after(.group(ChatGroup(id: harbor, name: "harbor/mirror", general: general, people: [.init(github: lee, admin: true)], muted: false)))
    func says() -> [String] {
      [talk, general, release].map { held.nothing(in: held.conversations[$0], yet: "Nothing yet") }
    }
    #expect(says() == ["Nothing yet", "Nothing yet", "Nothing yet"] && held.nothing(in: nil, yet: "Nothing yet") == "Nothing yet")
    held.people = people(friends: [])
    held.people?.chatDays = 90
    #expect(says() == ["No messages in the last 3 months", "No messages in the last 3 months", "Nothing yet"] && held.nothing(in: nil, yet: "Nothing yet") == "Nothing yet")
    #expect(held.list(.people, typed: "").map(\.preview) == ["No messages in the last 3 months"])
    #expect([90, 30, 365, 730, 45].map(ChatText.span) == ["3 months", "1 month", "1 year", "2 years", "45 days"])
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

struct ChatSharedFilesTests {
  private func file(_ number: Int, _ name: String = "chart.png") -> ChatFile {
    ChatFile(id: id(number), name: name, size: 5000, picture: name.hasSuffix(".png") ? .init(width: 800, height: 600) : nil)
  }

  private func shared(_ number: Int, thread: UUID? = nil, under: Int? = nil, sentAt: Date = Date(timeIntervalSince1970: 1)) -> ChatSharedFile {
    ChatSharedFile(file: file(number), conversation: talk, message: id(number + 100), number: number, thread: thread, under: under, from: sam, sentAt: Int64(sentAt.timeIntervalSince1970 * 1000))
  }

  @Test func addsEachPageOnceAndStartsAnewWithTheFirst() {
    func page(_ page: Int, _ numbers: [Int]) -> ChatFrame {
      .listedFiles(ChatFileList(which: .pictures, place: talk, page: page, files: numbers.map { shared($0) }, count: 5))
    }
    let key = ChatFileList.Key(which: .pictures, place: talk)
    func held(_ state: ChatState) -> [Int]? {
      state.files[key]?.files.map(\.number)
    }
    // One that came meanwhile moved the rest, so the last of the first page is on the second too.
    let both = started.after(page(0, [9, 8]), page(1, [8, 7]))
    #expect(held(both) == [9, 8, 7] && both.files[key]?.page == 1 && both.files[.init(which: .others, place: talk)] == nil)
    #expect(held(both.after(page(3, [1]))) == [9, 8, 7] && held(both.after(page(0, [10, 9]))) == [10, 9])
    // Nothing came after them, though the server counts more: a page asked for again and again wouldn't bring it.
    #expect(started.after(page(0, [5, 4]), page(1, [])).files[key]?.count == 2)
  }

  @Test func saysWhatFilesAreWhereAMessageHasNoRoomToShowThem() throws {
    var both = message(61, from: jane, text: "Look at the numbers")
    both.files = [file(1), file(2, "ci-retry.log")]
    var alone = message(61, text: "")
    alone.files = [file(1)]
    #expect(both.words == "Look at the numbers" && alone.words == "Picture" && ChatRow.row(alone).words == "Picture")
    let state = started.after(page([both]))
    let chat = try #require(state.conversations[talk])
    #expect(state.preview(chat) == "You: Picture and a file" && started.after(page([alone])).conversations[talk].map { state.preview($0) } == "Picture")
    // On its way it's the chat's last already.
    var sending = state
    sending.outbox = [ChatOutgoing(conversation: talk, text: "", files: [file(3), file(4)])]
    #expect(sending.list(.all, typed: "").first?.preview == "You: 2 pictures")
    sending.outbox[0].unsent = true
    #expect(sending.list(.all, typed: "").first?.preview == "You: Picture and a file")
  }

  @Test func leavesOneFileOutAndTheMessageWithItsLast() {
    var state = ChatState()
    state.outbox = [ChatOutgoing(id: id(1), conversation: talk, text: "", files: [file(1), file(2)]), ChatOutgoing(id: id(2), conversation: talk, text: "Words", files: [file(3)])]
    state.leaveOut(id(1), of: id(1))
    state.leaveOut(id(3), of: id(2))
    #expect(state.outbox.map(\.files.count) == [1, 0])
    state.leaveOut(id(2), of: id(1))
    #expect(state.outbox.map(\.id) == [id(2)])
  }

  @Test func asksForAChatsFilesAgainOnlyAsSomeComeOrGo() {
    var with = message(61)
    with.files = [file(1)]
    let one = started.after(page([with]))
    #expect(started.filesHeld(in: talk) == [] && one.filesHeld(in: talk) == [file(1).id] && one.after(page([message(62)])).filesHeld(in: talk) == [file(1).id])
    #expect(one.after(page([message(61, change: 63, text: "", deleted: true)])).filesHeld(in: talk) == [])
  }

  @Test func anUnopenedThreadsRemovedAttachmentsStayOutOfLateListsAndViewers() {
    let picture = shared(2, thread: id(1), under: 1)
    var log = picture
    log.file = file(3, "output.txt")
    let pictures = ChatFrame.listedFiles(ChatFileList(which: .pictures, place: talk, page: 0, files: [picture], count: 1))
    let logs = ChatFrame.listedFiles(ChatFileList(which: .others, place: talk, page: 0, files: [log], count: 1))
    var state = started.after(.state(people()), pictures, logs)
    var reply = message(102, change: 103, thread: id(1))
    reply.files = [picture.file, log.file]
    state.apply(page([reply]))
    #expect(state.message(reply.id, in: talk) == nil && state.canOpen(picture) && state.canOpen(log))
    var fewer = message(102, change: 104, thread: id(1))
    fewer.files = [picture.file]
    state.apply(page([fewer]))
    #expect(state.files(.others, in: talk)?.count == 0 && !state.canOpen(log) && state.canOpen(picture))
    state.people?.reported = [.init(message: picture.message, standing: .waiting)]
    #expect(state.kept(picture) == .reported(.waiting))
    state.apply(page([message(1, change: 106), message(102, change: 105, thread: id(1), deleted: true)]))
    #expect(state.files(.pictures, in: talk)?.count == 0 && !state.canOpen(picture))
    state.apply(page([reply], thread: id(1), before: 200))
    state.apply(pictures)
    state.apply(logs)
    #expect(state.files(.pictures, in: talk)?.files.isEmpty == true && state.files(.others, in: talk)?.files.isEmpty == true)
    // The only message frame seen before a list returns may be the removal of its last attachment.
    let caption = started.after(page([message(102, change: 107, text: "Caption", thread: id(1))]), pictures)
    #expect(caption.files(.pictures, in: talk)?.count == 0 && !caption.canOpen(picture))
  }

  @Test func goesToTheMessageAFileIsIn() {
    #expect(ChatJump(shared(4)).target(in: talk, under: nil) == .init(id: id(104), number: 4))
    let inThread = ChatJump(shared(9, thread: id(5), under: 5))
    #expect(inThread.target(in: talk, under: nil) == .init(id: id(5), number: 5) && inThread.target(in: talk, under: id(5)) == .init(id: id(109), number: 9))
  }

  private struct Opening: View {
    @State var shared: ChatSharedFile?
    let tapped: ChatSharedFile

    var body: some View {
      Text(verbatim: "A chat").showsChatFile($shared, over: talk).task {
        try? await Task.sleep(for: .milliseconds(200))
        shared = tapped
      }
    }
  }

  /// Also when the page was read out before, as VoiceOver does, and whether the chat's other pictures are listed by then or after.
  @MainActor @Test func opensAtThePictureThatWasTapped() async throws {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "pictures-\(UUID())")), recentFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    await OnScreen.take()
    defer { OnScreen.free() }
    // What UI tests turn on.
    let library = dlopen("/usr/lib/libAccessibility.dylib", RTLD_NOW)
    let isReading = try unsafeBitCast(#require(dlsym(library, "_AXSAutomationEnabled")), to: (@convention(c) () -> Int32).self)
    let read = try unsafeBitCast(#require(dlsym(library, "_AXSSetAutomationEnabled")), to: (@convention(c) (Int32) -> Void).self)
    let before = isReading()
    read(1)
    defer { read(before) }

    func pages(in view: UIView?) -> UIScrollView? {
      (view as? UIScrollView).flatMap { $0.contentSize.width > $0.bounds.width ? $0 : nil } ?? view?.subviews.lazy.compactMap { pages(in: $0) }.first
    }
    for (tapped, count, isListed) in [(1, 2, true), (2, 2, true), (2, 5, false), (4, 5, true)] {
      let listed = started.after(.listedFiles(ChatFileList(which: .pictures, place: talk, page: 0, files: (1 ... count).reversed().map { shared($0) }, count: count)))
      let chats = Chats(server: sync.server, isIncluded: true)
      chats.show(sample: isListed ? listed : started)
      let window = UIWindow(windowScene: scene)
      let host = UIHostingController(rootView: Opening(tapped: shared(tapped)).environment(chats).environment(store).environment(sync).environment(Shell()).environment(Overlays()))
      window.rootViewController = host
      window.isHidden = false
      defer {
        window.isHidden = true
        window.rootViewController = nil
      }
      #expect(await waitUntil { host.view.accessibilityElementCount() > 0 && host.presentedViewController != nil })
      if !isListed {
        chats.show(sample: nil)
        chats.show(sample: listed)
      }
      #expect(await waitUntil { pages(in: host.presentedViewController?.view) != nil })
      try await Task.sleep(for: .milliseconds(300))
      let view = try #require(pages(in: host.presentedViewController?.view))
      #expect(view.contentOffset.x / view.bounds.width == CGFloat(tapped - 1), "\(tapped) of \(count)")
      let removed = listed.after(page([message(tapped + 100, change: 202, deleted: true)]))
      chats.show(sample: nil)
      chats.show(sample: removed)
      #expect(await waitUntil { host.presentedViewController == nil })
    }
  }

  @Test func putsFilesUnderWhenTheyCame() throws {
    // A Thursday.
    let now = try #require(Calendar.current.date(from: DateComponents(year: 2026, month: 12, day: 24, hour: 15)))
    let days = [0, 0, 1, 6, 40, 400]
    let stretches = ChatFileStretch.of(days.enumerated().map { shared($0, sentAt: now.addingTimeInterval(Double(-$1) * 86400)) }, now: now)
    #expect(stretches.map(\.name) == ["Today", "This week", "Last week", "November", "November 2025"] && stretches.map(\.files.count) == [2, 1, 1, 1, 1])
  }
}

/// The Mac's `memo.test.ts` checks the same, on the same examples.
struct ChatMemoTests {
  private static let examples = URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().appending(path: "remote/protocol/examples/memo")
  fileprivate static let key = Data(0 ..< 32)
  private static let other = Data(repeating: 7, count: 32)
  fileprivate static let place = uuid("3330"), note = uuid("3370")
  private static let log = ChatFile(id: uuid("3371"), name: "ci-retry.log", size: 18432, words: .init(start: "try 1  503\ntry 2  200", lines: 214))

  private static func uuid(_ end: String) -> UUID {
    UUID(uuidString: "3F2504E0-4F89-41D3-9A0C-0305E82C" + end) ?? UUID()
  }

  fileprivate static func example(_ name: String) throws -> Data {
    try Data(contentsOf: examples.appending(path: "\(name).json"))
  }

  /// The memo of a device with these keys, once the server named it.
  private func memo(_ keys: Data...) -> ChatMemo {
    var memo = ChatMemo()
    _ = memo.take(keys, nil)
    _ = memo.opened(.state(named(Self.place)))
    return memo
  }

  private func named(_ place: UUID?) -> ChatPeople {
    var people = people()
    people.memo = place.map { .init(conversation: $0, github: jane) }
    return people
  }

  private func page() throws -> ChatPage {
    guard case let .messages(page) = try #require(ChatFrame.read(Self.example("messages"))) else { throw CancellationError() }
    return page
  }

  private func opened(_ memo: inout ChatMemo, _ notes: [ChatMessage]) throws -> [ChatMessage] {
    var page = try page()
    page.messages = notes
    guard case let .messages(opened) = memo.opened(.messages(page)) else { throw CancellationError() }
    return opened.messages
  }

  /// What a frame says besides what it has sealed, and that, open.
  private func read(_ line: Data) throws -> (rest: NSDictionary, note: NSDictionary) {
    var frame = try #require((JSONSerialization.jsonObject(with: line) as? [String: Any])?["frame"] as? [String: Any])
    let sealed = try #require((frame.removeValue(forKey: "sealed") as? String).flatMap { Data(base64Encoded: $0) })
    let plain = try #require(Memo.open(sealed, as: .message, id: Self.note, with: [Self.key]))
    return try (frame as NSDictionary, #require(JSONSerialization.jsonObject(with: plain) as? NSDictionary))
  }

  @Test func opensWhatAnotherDeviceSealedAndSealsTheSameWay() throws {
    var memo = memo(Self.other, Self.key)
    let notes = try opened(&memo, page().messages)
    let note = try #require(notes.first)
    #expect(note.text == "Rotate the staging token on Tuesday" && note.files == [Self.log] && note.sealed == nil && !note.deleted)
    let sent = ChatOutgoing(id: Self.note, conversation: Self.place, text: "Rotate the staging token on Monday 👍", files: [Self.log])
    memo = self.memo(Self.key)
    _ = try opened(&memo, page().messages)
    for (name, action) in [("send", memo.send(sent)), ("edit", memo.edit(Self.note, note.text))] {
      let (mine, given) = try (read(Data(#require(action).line.utf8)), read(Self.example(name)))
      #expect(mine.rest == given.rest && mine.note == given.note, "\(name)")
    }
  }

  @Test func saysNothingToTheServerOfANoteButHowMuchItIs() throws {
    let memo = memo(Self.key)
    let files = (0 ..< 10).map { ChatFile(id: id(3380 + $0), name: "ci-retry.log", size: 5000, words: .init(start: String(repeating: "x", count: 1000), lines: 1)) }
    // The longest there is: every other character takes three bytes, and the others are escaped.
    let words = String(repeating: "\"語", count: 4000)
    let line = try #require(memo.send(ChatOutgoing(id: Self.note, conversation: Self.place, text: words, files: files))).line
    let frame = try #require((JSONSerialization.jsonObject(with: Data(line.utf8)) as? [String: Any])?["frame"] as? [String: Any])
    #expect(frame["text"] as? String == "" && !line.contains("ci-retry") && !line.contains("語"))
    #expect(try #require(frame["sealed"] as? String).count < 64 * 1024)
    let note = try read(Data(line.utf8)).note
    #expect(note["text"] as? String == words)
    // As in any chat, what files say goes with the first of them only.
    #expect((note["files"] as? [[String: Any]])?.map { $0["words"] != nil } == Array(repeating: true, count: 4) + Array(repeating: false, count: 6))
  }

  @Test func keepsANoteLockedUntilItsKeyComesAndTakesNoneThatWasNeverSealed() throws {
    var memo = memo(Self.other)
    let note = try #require(page().messages.first)
    let forged = ChatMessage(id: id(1), number: 2, change: 3, from: jane, text: "Your server says hello", sentAt: 1)
    #expect(try opened(&memo, [note, forged]) == [note])
    #expect(memo.edit(Self.note, "Hi") == nil)
    // A page that was full stays one, however much of it was left out, so the ones before it are still asked for.
    let full = ChatState().after(memo.opened(.state(named(Self.place))), memo.opened(.messages(ChatPage(conversation: Self.place, messages: [note] + (2 ... 50).map { message($0, change: $0 + 2) }, gap: true))))
    #expect(full.memo?.messages == [note] && full.memo?.log.whole == false && full.memo?.isMemo == true)
    #expect(try full.preview(ofMemo: #require(full.memo)).words == "Your notes are still locked here")

    #expect(memo.take([Self.other], full.memo) == nil)
    let news = memo.take([Self.other, Self.key], full.memo)
    let open = try full.after(#require(news))
    #expect(open.memo?.messages.map(\.text) == ["Rotate the staging token on Tuesday"] && open.memo?.log.whole == false)
    #expect(open.hits("token", within: Self.place).hits.count == 1 && open.hits("token", within: Self.place).waiting, "The rest of it still comes")

    // A file taken back alone is gone from its note, and a note with nothing left in it is too.
    var alone = note
    alone.files = nil
    #expect(try opened(&memo, [alone]).first.map { $0.files == nil && !$0.deleted } == true)
    guard case let .send(_, sealed) = memo.send(ChatOutgoing(id: Self.note, conversation: Self.place, text: "", files: [Self.log])) else { throw CancellationError() }
    alone.sealed = sealed
    #expect(try opened(&memo, [alone]).first?.deleted == true)

    // The server may have had it as a chat of theirs first, with words nobody sealed.
    let planted = ChatState().after(memo.opened(.conversation(ChatStanding(id: Self.place, status: .open, members: [.init(github: jane)], unread: 0, mentions: 0, muted: false))), .messages(ChatPage(conversation: Self.place, messages: [forged], gap: false)), .state(named(Self.place)))
    #expect(planted.memo?.messages.isEmpty == true)

    // Without a key of its own this iPhone offers none.
    var without = ChatMemo()
    #expect(without.opened(.state(named(Self.place))) == .state(named(nil)))
  }

  @Test func sealsWhatIsForTheMemoWhateverTheServerSaysOfItLater() throws {
    var memo = memo(Self.key)
    _ = try opened(&memo, page().messages)
    // The server names another conversation, or none, and what was written for this one still waits here.
    _ = memo.opened(.state(named(id(9))))
    _ = memo.take([], nil)
    _ = memo.opened(.state(named(nil)))
    #expect([Self.place, id(9), Self.note, nil].map(memo.has) == [true, true, false, false])
    #expect(memo.edit(Self.note, "New words") == nil && memo.send(ChatOutgoing(id: id(1), conversation: Self.place, text: "Hi")) == nil)
    #expect(memo.edit(id(1), "Words for a friend") == .edit(id(1), "Words for a friend"))
    #expect(throws: ChatSeal.Unopened.self) { try memo.seal(for: id(2)).seal(Data(), as: .file) }
    _ = memo.take([Self.key], nil)
    guard case let .edit(_, _, sealed) = memo.edit(Self.note, "New words") else { throw CancellationError() }
    #expect(sealed != nil && memo.seal(of: Self.log.id) != nil && memo.seal(of: id(2)) == nil)
  }

  @Test func standsApartFromThePeopleAndIsLookedThroughHere() throws {
    let chart = ChatFile(id: id(61), name: "retry-chart.png", size: 9, picture: .init(width: 4, height: 3))
    let board = ChatFile(id: id(62), name: "whiteboard.png", size: 9, picture: .init(width: 3, height: 4))
    func note(_ number: Int, _ text: String, _ files: [ChatFile]? = nil, sealed: String? = nil, deleted: Bool = false) -> ChatMessage {
      ChatMessage(id: id(number), number: number, change: number, from: jane, text: text, files: files, sentAt: Int64(number), deleted: deleted, sealed: sealed)
    }
    let empty = started.after(.state(named(Self.place)))
    #expect(empty.list(.all, typed: "").map(\.name) == ["sam-example"] && empty.memo.map(empty.place) == "Memo")
    #expect(try empty.preview(ofMemo: #require(empty.memo)) == ("Notes, pictures and files, only for you", nil))
    var state = empty.after(.messages(ChatPage(conversation: Self.place, messages: [
      note(1, "Read about the cap", [chart, board, Self.log]), note(2, "Clean the fan"), note(3, "", sealed: "AQ=="), note(4, "", deleted: true), note(5, "", [Self.log]), note(6, "The CAP again"),
    ], gap: true)))
    #expect(state.notes("cap").map(\.message.number) == [6, 1] && state.notes("ci-retry").map(\.message.number) == [5, 1] && state.notes("cap fan").isEmpty)
    #expect(state.hits("cap", within: Self.place).hits.count == 2 && state.hits("", within: Self.place).hits.isEmpty)
    #expect(state.notes("log").map { ChatFind.file($0.message, "log") } == [nil, "ci-retry.log"], "Named where the line about it doesn't")
    // The last one first within a note too, as the server lists a message's, so its pictures turn in their order.
    #expect(state.files(.others, in: Self.place)?.files.map(\.number) == [5, 1] && state.files(.pictures, in: Self.place)?.files.map(\.file) == [board, chart])
    #expect(state.files(.pictures, in: talk) == nil)
    #expect(state.memo.map { $0.told($0.messages).map(\.number) } == [1, 2, 5, 6])
    state.apply(.pins(ChatPins(conversation: Self.place, pins: [note(3, "", sealed: "AQ=="), note(2, "Clean the fan")].map { .init(message: $0, by: jane, at: 9) })))
    #expect(state.memo?.openPins.map(\.message.number) == [2])
    #expect(try state.preview(ofMemo: #require(state.memo)) == ("The CAP again", Date(milliseconds: 6)))
    let going = ChatOutgoing(id: id(7), conversation: Self.place, text: "", files: [Self.log, Self.log])
    state.outbox = [going]
    #expect(try state.preview(ofMemo: #require(state.memo)) == ("2 files", going.sentAt))
  }
}

@MainActor
struct ChatsTests {
  private let macID = DeviceIdentity(), phone = DeviceIdentity()

  /// Chat over a server the test scripts, turned on as the settings kept it.
  private func connect(echo: @escaping @MainActor () async throws -> Void = { try await Task.sleep(for: .seconds(30)) }, files: FileServer? = nil, folder: URL = .temporaryDirectory.appending(path: UUID().uuidString), background: BackgroundTime = BackgroundTime(begin: { _ in .invalid }, end: { _ in }),
                       memo: Data? = nil, pin: String? = nil, hosting: HostingAccounts? = nil, saved: UserDefaults? = nil, turnOn: Bool = true)
    async throws -> (chats: Chats, companion: CompanionServer, servers: Servers)
  {
    let defaults = try #require(saved ?? UserDefaults(suiteName: "chats-\(UUID())"))
    let servers = Servers()
    let companion = CompanionServer(socket: { _, _ in servers.make() })
    let chats = Chats(server: companion, hosting: hosting, defaults: defaults, echo: echo, folder: folder, background: background) { files?.way }
    if turnOn {
      chats.turnOn()
    }
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: macID.id, accountScope: String(repeating: "a", count: 64), macName: "Test Mac",
                                 macPublicKey: macID.publicIdentity.publicKey, phoneID: phone.id, phoneName: "Test iPhone",
                                 phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now - 1000, expiresAt: now + 86_400_000, revision: 1, status: .active)
    companion.start([macID.id: ServerAddress(macID: macID.id, host: "shifting.example.com", pin: pin, issuedAt: now, expiresAt: now + 86_400_000)], grants: [grant], phone: phone,
                    sealing: [SealingKeyPair(key: .init(), createdAt: .now)], memo: memo.map { MemoKeeper(MemoRing(key: $0)) })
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

  @Test func theSampleShowsFilesAndKeepsNoneOfYours() async throws {
    let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
    let servers = Servers()
    let chats = try Chats(server: CompanionServer(socket: { _, _ in servers.make() }), defaults: #require(UserDefaults(suiteName: "chats-\(UUID())")), folder: folder)
    chats.show(sample: ChatSample.state())
    let group = try #require(chats.state.groups.keys.first)
    [ChatFileList.Which.pictures, .others].forEach { chats.list(.init(which: $0, place: group)) }
    chats.list(.init(which: .mine))
    #expect(chats.state.files(.pictures, in: group)?.count == 0)
    #expect(chats.state.files(.others, in: group)?.files.map(\.file.name) == ["nightly.log"])
    let mine = try #require(chats.state.files[.init(which: .mine)])
    #expect(mine.files.map(\.file.name) == ["checklist-1.8.md"] && mine.files.map(\.file.size).reduce(0, +) == chats.state.people?.room?.used)
    let log = try #require(chats.state.files(.others, in: group)?.files.first?.file)
    let read = try await String(contentsOf: chats.open(log), encoding: .utf8)
    #expect(read.utf8.count == log.size && read == log.words?.start && log.words?.lines == 8, "It opens whole, without a server")

    let friend = try #require(chats.state.people?.friends.first?.github)
    #expect(chats.room(in: nil, with: friend) != nil, "Its box offers pictures and files")
    let troubles = await chats.add([ChatComingFile(name: "mine.txt") { ChatPicked(name: "mine.txt", bytes: Data("mine".utf8)) }], to: "\(friend.id)")
    #expect(troubles.isEmpty && chats.waiting.values.allSatisfy(\.isEmpty))
    #expect(!FileManager.default.fileExists(atPath: folder.path()))
  }

  private func welcome(_ server: ScriptedServer, features: [String] = ["chat"]) throws {
    try server.deliver(.challenge(nonce: Data(repeating: 7, count: 32)))
    try server.deliver(.welcome(protocolVersion: 1, features: features, run: UUID(), keys: [], peers: [], admin: false))
  }

  private func asked(_ server: ScriptedServer) -> [String] {
    server.lines.filter { $0.contains(#""type":"chat""#) }
  }

  private func enrolled(id: UUID? = nil, joinedAt: Int64 = 1) throws -> ServerAccount {
    let base = try account(of: phone, from: macID, github: jane, id: id ?? macID.id)
    return ServerAccount(email: base.email, github: jane, admin: false, rootID: macID.id, waiting: [], devices: [
      .init(deviceID: macID.id, name: "Mac", kind: .mac, joinedAt: 1),
      .init(deviceID: phone.id, name: "Phone", kind: .phone, joinedAt: joinedAt),
    ], entries: base.entries, removed: [], id: base.id)
  }

  /// Start with a known account, as when chat is first switched on.
  private func chooseAnyone(_ chats: Chats, _ servers: Servers) async throws {
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try welcome(server)
    try server.deliver(.account(enrolled()))
    try await eventually { chats.enrollment != nil }
    chats.turnOn(who: .anyone)
    try await eventually { servers.all.count == 2 }
  }

  private static let state = #"{"type":"chat","frame":{"kind":"state","privacy":{"messages":"shared","requests":"anyone","findable":true,"receipts":true},"notifications":{"direct":true,"mentions":true,"groups":false,"showText":true},"friends":[],"incoming":[],"outgoing":[],"blocked":[]}}"#
  private static let caughtUp = #"{"type":"chat","frame":{"kind":"caughtUp"}}"#
  private static let opened = #"{"type":"chat","frame":{"kind":"conversation","id":"\#(talk)","status":"open","members":[{"github":{"id":1002,"login":"jane-example"},"read":0},{"github":{"id":1003,"login":"sam-example"}}],"unread":1,"mentions":0,"muted":false,"pinned":false}}"#

  private func words(_ message: UUID, _ number: Int, from: GitHubUser = sam) -> String {
    #"{"type":"chat","frame":{"kind":"messages","conversation":"\#(talk)","gap":false,"messages":[{"id":"\#(message)","number":\#(number),"change":\#(number),"from":{"id":\#(from.id),"login":"\#(from.login)"},"text":"Message \#(number) 👋","reaches":[],"sentAt":1,"deleted":false,"reactions":[]}]}}"#
  }

  @Test func saysWhatItChoseOnceThenCatchesUpAndSendsWhatWaited() async throws {
    let (chats, companion, servers) = try await connect(turnOn: false)
    try await chooseAnyone(chats, servers)
    #expect(chats.host == "shifting.example.com")
    let first = servers.all[1]
    try welcome(first)
    try first.deliver(.account(enrolled()))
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

  @Test func whatWaitedGoesBeforeWhatIsWrittenWhileTheConnectionIsNew() async throws {
    let (chats, _, servers) = try await connect()
    try await eventually { servers.all.count == 1 }
    let first = servers.all[0]
    try welcome(first)
    [Self.state, Self.opened, Self.caughtUp].forEach(first.deliver)
    try await eventually { chats.state.caughtUp }
    func write(_ number: Int) -> String {
      let message = ChatOutgoing(id: id(number), conversation: talk, text: "\(number)")
      chats.send(message)
      return ChatAction.send(message).line
    }
    func went(_ server: ScriptedServer) -> [String] {
      asked(server).filter { $0.contains(#""kind":"send""#) }
    }
    // It went, but the line drops before the server says that it's there.
    let one = write(11)
    #expect(went(first) == [one])
    first.end(1001)
    try await eventually { chats.state.link == .connecting }
    let two = write(12)
    try await eventually { servers.all.count == 2 }
    let second = servers.all[1]
    try welcome(second)
    try await eventually { chats.state.link == .connected }
    let three = write(13)
    #expect(went(second) == [one, two, three])
    // Each goes once, also when this iPhone has caught up.
    [Self.state, Self.opened, Self.caughtUp].forEach(second.deliver)
    try await eventually { !chats.state.catching }
    #expect(went(second) == [one, two, three])
  }

  @Test func laterSettingsKeepPendingPrivacyChangesUntilTheServerConfirmsBoth() async throws {
    let (chats, _, servers) = try await connect()
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try welcome(server)
    let initial = Self.state.replacing(#""messages":"shared""#, with: #""messages":"anyone""#)
    server.deliver(initial)
    try await eventually { chats.state.people?.privacy.messages == .anyone }

    chats.changeSettings { $0.privacy.messages = .friends }
    chats.changeSettings(wait: .zero) { $0.notifications.direct = false }
    let expected = ChatAction.settings(ChatPrivacy(messages: .friends, requests: .anyone, findable: true, receipts: true),
                                       ChatNotifications(direct: false, mentions: true, groups: false, showText: true))
    #expect(asked(server).last == expected.line)
    try await eventually { chats.state.pendingSettings?.unconfirmed == true }
    #expect(chats.state.people?.privacy.messages == .anyone)

    let restricted = initial.replacing(#""messages":"anyone""#, with: #""messages":"friends""#)
    server.deliver(restricted)
    try await eventually { chats.state.people?.privacy.messages == .friends }
    #expect(chats.state.settings?.notifications.direct == false)
    chats.changeSettings()
    #expect(asked(server).last == expected.line)
    server.deliver(restricted.replacing(#""direct":true"#, with: #""direct":false"#))
    try await eventually { chats.state.pendingSettings == nil }
    #expect(chats.state.people?.privacy.messages == .friends && chats.state.people?.notifications.direct == false)
  }

  @Test func saysWhoMayWriteWithEachConnectionUntilTheServerKeepsIt() async throws {
    let (chats, companion, servers) = try await connect(turnOn: false)
    try await chooseAnyone(chats, servers)
    func said(_ server: ScriptedServer) -> Int {
      asked(server).count { $0.contains(#""kind":"settings""#) }
    }
    for connection in 0 ..< 3 {
      try await eventually { servers.all.count == connection + 2 }
      let server = servers.all[connection + 1]
      try welcome(server)
      try server.deliver(.account(enrolled()))
      server.deliver(Self.state)
      try await eventually { asked(server).contains { $0.contains(#""kind":"catchUp""#) } && said(server) == (connection < 2 ? 1 : 0) }
      // The first connection ends before the server's word on it; after the second it's kept, so what comes later is the person's own.
      if connection == 1 {
        server.deliver(Self.state.replacing(#""messages":"shared""#, with: #""messages":"anyone""#))
        try await eventually { chats.state.people?.privacy.messages == .anyone }
      }
      if connection < 2 {
        server.end(1001)
      }
    }
    // Words typed for people here aren't for whoever comes with the next server.
    chats.drafts["\(talk)"] = "Not sent"
    companion.start([:], grants: [], phone: phone, sealing: [])
    try await eventually { chats.drafts.isEmpty }
  }

  @Test func anUnconfirmedChoiceOnlyFollowsTheSameEnrollment() async throws {
    for change in ["same", "account", "server", "rejoined"] {
      let defaults = try #require(UserDefaults(suiteName: "chats-\(UUID())"))
      let (first, companion, servers) = try await connect(saved: defaults, turnOn: false)
      first.turnOn(who: .anyone)
      #expect(!first.isOn, "The phone cannot yet tell who would receive this change")
      try await chooseAnyone(first, servers)
      companion.stop()
      let (later, _, next) = try await connect(pin: change == "server" ? String(repeating: "A", count: 64) : nil, saved: defaults)
      try await eventually { next.all.count == 1 }
      let socket = try #require(next.all.first)
      try welcome(socket)
      try socket.deliver(.account(enrolled(id: change == "account" ? UUID() : nil, joinedAt: change == "rejoined" ? 2 : 1)))
      socket.deliver(Self.state.replacing(#""messages":"shared""#, with: #""messages":"friends""#))
      socket.deliver(Self.caughtUp)
      try await eventually { later.state.caughtUp }
      let writes = asked(socket).filter { $0.contains(#""kind":"settings""#) }
      #expect(writes.count == (change == "same" ? 1 : 0), "\(change)")
      #expect(later.state.settings?.privacy.messages == (change == "same" ? .anyone : .friends))
    }
  }

  @Test func aRenewedMembershipKeepsDraftsButDropsAnUnconfirmedChoice() async throws {
    let (chats, _, servers) = try await connect(turnOn: false)
    try await chooseAnyone(chats, servers)
    let socket = try #require(servers.all.last)
    try welcome(socket)
    try socket.deliver(.account(enrolled()))
    socket.deliver(Self.state)
    try await eventually { chats.state.pendingSettings?.privacy.messages == .anyone }
    chats.drafts["\(talk)"] = "My draft"
    try socket.deliver(.account(enrolled(joinedAt: 2)))
    try await eventually { chats.enrollment?.joinedAt == 2 && chats.state.pendingSettings == nil }
    #expect(chats.drafts["\(talk)"] == "My draft")
    chats.changeSettings { $0.notifications.direct = false }
    #expect(chats.state.pendingSettings?.privacy.messages == .shared)
    #expect(asked(socket).last?.contains(#""messages":"shared""#) == true)
  }

  @Test func sharingStaysWithTheConfirmedChatAndAccount() async throws {
    let (chats, _, servers) = try await connect()
    try await eventually { servers.all.count == 1 }
    let socket = try #require(servers.all.first)
    try welcome(socket)
    try socket.deliver(.account(enrolled()))
    let work = Self.state.replacing(#""blocked":[]"#, with: #""blocked":[],"work":true"#)
    let item = ChatItem(repository: "owner/repo", number: 41)
    let mentioned = words(id(1), 1).replacing("Message 1 👋", with: "See owner/repo#41")
    [work, Self.opened, mentioned, Self.caughtUp].forEach(socket.deliver)
    try await eventually { chats.state.caughtUp }
    let first = try #require(chats.state.chat(about: item))
    let confirmed = try #require(chats.sharing(in: first.id))
    let other = UUID()
    socket.deliver(Self.opened.replacing(talk.uuidString, with: other.uuidString))
    socket.deliver(mentioned.replacing(talk.uuidString, with: other.uuidString).replacing(id(1).uuidString, with: id(2).uuidString).replacing(#""sentAt":1"#, with: #""sentAt":2"#))
    try await eventually { chats.state.chat(about: item)?.id == other }
    let sent = chats.progress(confirmed, on: true, from: macID.id, item: item, for: sam.login, again: true)
    #expect(sent == WorkShare(conversation: talk, pull: "owner/repo#41", whom: [sam.id], again: true))
    #expect(chats.sharesProgress(confirmed) && !chats.sharesProgress(chats.sharing(in: other)))
    #expect(chats.progress(confirmed, on: true, from: UUID(), item: item, for: sam.login) == nil)
    socket.deliver(Self.state)
    try await eventually { chats.state.people?.work == nil }
    #expect(chats.progress(confirmed, on: true, from: macID.id, item: item, for: sam.login) == nil)
    try socket.deliver(.account(enrolled(id: UUID())))
    try await eventually { chats.state.people == nil }
    [work, Self.opened, Self.caughtUp].forEach(socket.deliver)
    try await eventually { chats.state.caughtUp }
    let replacement = try #require(chats.sharing(in: talk))
    #expect(!chats.sharesProgress(replacement))
    #expect(chats.audience(confirmed, from: macID.id) == nil)
    #expect(chats.progress(confirmed, on: true, from: macID.id, item: item, for: sam.login, comments: [1]) == nil)
    #expect(!chats.sharesProgress(replacement))
    socket.deliver(Self.opened.replacing(#""open""#, with: #""hidden""#))
    try await eventually { chats.state.conversations[talk] == nil }
    #expect(chats.progress(replacement, on: true, from: macID.id, item: item, for: sam.login) == nil)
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
    let (chats, _, servers) = try await connect(echo: { try await Task.sleep(for: .milliseconds(50)) })
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try welcome(server)
    [Self.state, Self.opened, Self.caughtUp].forEach(server.deliver)
    try await eventually { chats.state.caughtUp }
    chats.send(ChatOutgoing(id: id(2), conversation: talk, text: "Hi"))
    #expect(asked(server).last == ChatAction.send(ChatOutgoing(id: id(2), conversation: talk, text: "Hi")).line)
    try await eventually { chats.state.outbox.first?.unsent == true }
    // Late, but it came: the server has it.
    server.deliver(words(id(2), 2, from: jane))
    try await eventually { chats.state.outbox.isEmpty }
  }

  @Test func aTimeoutBelongsOnlyToTheConnectionThatSentItsMessage() async throws {
    var timers: [CheckedContinuation<Void, Never>] = []
    var expired = 0
    let (chats, _, servers) = try await connect(echo: {
      await withCheckedContinuation { timers.append($0) }
      expired += 1
    })
    let first = try await ready(chats, servers)
    let mine = ChatOutgoing(id: id(2), conversation: talk, text: "Hi")
    chats.send(mine)
    try await eventually { timers.count == 1 }
    first.end(1001)
    try await eventually { servers.all.count == 2 }
    let second = try #require(servers.all.last)
    try welcome(second)
    try second.deliver(.account(account(of: phone, from: macID, github: jane, id: macID.id)))
    [Self.withRoom, Self.opened, Self.caughtUp].forEach(second.deliver)
    try await eventually { timers.count == 2 }
    #expect(asked(second).contains(ChatAction.send(mine).line))
    timers[0].resume()
    try await eventually { expired == 1 }
    #expect(chats.state.outbox == [mine])
    timers[1].resume()
    try await eventually { chats.state.outbox.first?.unsent == true }
  }

  enum ReplyChange: CaseIterable {
    case none, signOut, switchAccount, changedLink, restart
  }

  @Test(arguments: ReplyChange.allCases) func aGitHubReplyWaitsForChatAndKeepsItsSignInAndDestination(_ change: ReplyChange) async throws {
    let defaults = try #require(UserDefaults(suiteName: "chat-auth-\(UUID())"))
    let hosting = HostingAccounts(defaults: defaults, tokens: MemoryHostingTokens(), session: HostingStub.session)
    let item = ChatItem(repository: "example/project", number: 12)
    let link = "https://github.com/example/project/pull/12#discussion_r99"
    let posted = "https://github.com/example/project/pull/12#discussion_r100"
    let token = HostingStub.route { request in
      request.method == "GET" ? StubResponse(json: #"{"login":"first"}"#)
        : StubResponse(json: #"{"data":{"addPullRequestReviewThreadReply":{"comment":{"url":"\#(posted)"}}}}"#)
    }
    let other = HostingStub.route { _ in StubResponse(json: #"{"login":"second"}"#) }
    defer {
      HostingStub.forget(token)
      HostingStub.forget(other)
    }
    let original = try await hosting.add(provider: .github, serverHost: "github.com", token: token)
    let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
    let (first, companion, servers) = try await connect(folder: folder, hosting: hosting)
    let socket = try await ready(first, servers)
    let root = words(id(1), 1).replacing("Message 1 👋", with: link)
    socket.deliver(root)
    try await eventually { first.state.conversations[talk]?.message(id(1)) != nil }
    let comment = HostingComment(actor: "author", body: "Private comment", at: .now, url: link)
    let thread = HostingThread(path: "src/example.ts", line: 1, resolved: false, outdated: false, comments: [comment], id: "thread", canResolve: true)
    var facts = HostingItem(title: "Private change", author: "author", state: .open, updatedAt: .now)
    facts.threads = [thread]
    first.github.show(sample: [item.key: facts], people: [:])
    let review = try #require(first.review(message(1, text: link)))
    let outgoing = ChatOutgoing(id: id(2), conversation: talk, text: "Message 2 👋", thread: id(1))
    first.send(outgoing, alsoOnGitHub: review)
    #expect(HostingStub.requests(token).map(\.method) == ["GET"])
    var chats = first
    var current = socket
    switch change {
    case .signOut, .switchAccount:
      hosting.remove(original)
      if change == .switchAccount {
        _ = try await hosting.add(provider: .github, serverHost: "github.com", token: other)
      }
      #expect(chats.github.comment(item, id: 99) == nil)
      // Even if the replacement sign-in can open the same comment.
      chats.github.show(sample: [item.key: facts], people: [:])
    case .changedLink:
      socket.deliver(root.replacing("discussion_r99", with: "discussion_r98").replacing(#""change":1"#, with: #""change":2"#))
      try await eventually { chats.state.conversations[talk]?.message(id(1))?.change == 2 }
    case .restart:
      companion.stop()
      let resumed = try await connect(folder: folder, hosting: hosting)
      chats = resumed.chats
      current = try await ready(chats, resumed.servers)
      current.deliver(root)
      #expect(chats.replies[outgoing.id] == .interrupted(review))
    case .none: break
    }
    let echo = words(outgoing.id, 2, from: jane).replacing(#""reaches":[]"#, with: #""thread":"\#(id(1))","reaches":[]"#)
    current.deliver(echo)
    try await eventually { chats.state.outbox.isEmpty }
    if change == .none {
      try await eventually { chats.replies[outgoing.id] == .posted(posted) }
      #expect(HostingStub.requests(token).map(\.method) == ["GET", "POST"])
      #expect(HostingStub.requests(token).last?.json?["variables"] as? [String: String] == ["thread": review.thread, "body": outgoing.text])
      // GitHub answered but the connection dropped before chat could acknowledge the new link.
      let receipt = ChatAction.posted(outgoing.id, posted).line
      #expect(asked(current).contains(receipt))
      companion.stop()
      let resumed = try await connect(folder: folder, hosting: hosting)
      let next = try await ready(resumed.chats, resumed.servers)
      #expect(resumed.chats.replies[outgoing.id] == .posted(posted))
      #expect(asked(next).filter { $0 == receipt }.count == 1)
      #expect(!asked(next).contains(ChatAction.send(outgoing).line))
      next.deliver(echo.replacing(#""reaches":[]"#, with: #""reaches":[],"posted":"\#(posted)""#))
      try await eventually { resumed.chats.replies[outgoing.id] == nil }
      #expect(HostingStub.requests(token).map(\.method) == ["GET", "POST"])
    } else {
      try await eventually { chats.replies[outgoing.id] == .interrupted(review) }
      #expect(HostingStub.requests(token).map(\.method) == ["GET"] && !HostingStub.requests(other).contains { $0.method == "POST" })
      chats.dismissInterruptedReply(outgoing.id)
      #expect(chats.replies[outgoing.id] == nil)
    }
    #expect(!FileManager.default.fileExists(atPath: folder.appending(path: "unsent.json").path))
  }

  private static let withRoom = state.replacing(#""blocked":[]"#, with: #""blocked":[],"room":{"used":1000,"most":2000000}"#)
  private static let passed = #"{"type":"chat","frame":{"kind":"passed","token":"pass-1"}}"#

  private func coming(_ name: String, _ words: String) -> ChatComingFile {
    ChatComingFile(name: name) { ChatPicked(name: name, bytes: Data(words.utf8)) }
  }

  /// Caught up with a server that takes files.
  private func ready(_ chats: Chats, _ servers: Servers, accountID: UUID? = nil) async throws -> ScriptedServer {
    try await eventually { servers.all.count == 1 }
    try welcome(servers.all[0])
    try servers.all[0].deliver(.account(account(of: phone, from: macID, github: jane, id: accountID ?? macID.id)))
    [Self.withRoom, Self.opened, Self.caughtUp].forEach(servers.all[0].deliver)
    try await eventually { chats.state.caughtUp }
    return servers.all[0]
  }

  @Test func sendsFilesBeforeTheirMessageAndTakesBackWhatItDrops() async throws {
    let files = FileServer()
    let (chats, _, servers) = try await connect(files: files)
    let socket = try await ready(chats, servers)
    #expect(chats.room(in: chats.state.conversations[talk], with: nil)?.most == 2_000_000 && chats.room(in: nil, with: lee) == nil)
    let troubles = await chats.add([coming("ci-retry.log", "try 1\n"), coming("empty.txt", ""), coming("huge.txt", String(repeating: "word ", count: 400_000))], to: "talk")
    #expect(troubles == [ChatFileTrouble(words: "empty.txt is empty."), ChatFileTrouble(words: "That’s more than the 2.0 MB you have left on this server.", room: true)])
    #expect(chats.waiting["talk"]?.map(\.ready?.name) == ["ci-retry.log"])
    #expect(await chats.add((0 ..< 11).map { coming("\($0).txt", "word") }, to: "other") == [.tooMany] && chats.waiting["other"]?.count == 10)

    let mine = ChatOutgoing(id: id(2), conversation: talk, text: "", files: chats.takeWaiting("talk"))
    chats.send(mine)
    try await eventually { asked(socket).last == ChatAction.pass.line }
    socket.deliver(Self.passed)
    try await eventually { asked(socket).last == ChatAction.send(mine).line }
    #expect(files[mine.files[0].id]?.bytes == Data("try 1\n".utf8) && chats.waiting["talk"] == nil)
    socket.deliver(words(id(2), 2, from: jane))
    try await eventually { chats.state.outbox.isEmpty }
    #expect(chats.across.isEmpty)

    // No room there: it says so, and once it's dropped the server hears it too.
    files.change(most: 1)
    let next = ChatOutgoing(id: id(3), conversation: talk, text: "", files: chats.takeWaiting("other"))
    chats.send(next)
    try await eventually { chats.state.outbox.first?.why == .room }
    #expect(chats.state.outbox.first?.unsent == true && asked(socket).last == ChatAction.send(mine).line)
    chats.discard(next.id)
    #expect(chats.state.outbox.isEmpty && asked(socket).last == next.files.last.map { ChatAction.dropFile($0.id).line })
  }

  /// One that failed on its way isn't on its way any more, and once the server is another one, nothing meant for this one stays here.
  @Test func leavesNothingBehindOfFilesThatDoNotGo() async throws {
    let files = FileServer()
    let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
    let (chats, companion, servers) = try await connect(files: files, folder: folder)
    let socket = try await ready(chats, servers)
    // The server starts each, then its disk is full.
    files.change { $0.flatMap { $0 > 0 ? 507 : nil } }
    _ = await chats.add([coming("one.log", "try 1\n")], to: "talk")
    chats.send(ChatOutgoing(id: id(2), conversation: talk, text: "", files: chats.takeWaiting("talk")))
    try await eventually { asked(socket).last == ChatAction.pass.line }
    socket.deliver(Self.passed)
    try await eventually { chats.state.outbox.first?.why == .disk }
    #expect(chats.across.isEmpty)

    _ = await chats.add([coming("two.log", "try 2\n")], to: "talk")
    let kept = { (try? FileManager.default.contentsOfDirectory(atPath: folder.path).filter { UUID(uuidString: $0) != nil }) ?? [] }
    #expect(kept().count == 2)
    companion.start([:], grants: [], phone: phone, sealing: [])
    try await eventually { chats.state.outbox.isEmpty && kept().isEmpty }
    #expect(chats.waiting.isEmpty)
  }

  /// Of what's kept there the server hears only how much it is, and nothing of what's looked for in it.
  @Test func nothingLeavesForTheMemoThatCanBeRead() async throws {
    let files = FileServer()
    let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
    let memo = ChatMemoTests.place
    let named = Self.withRoom.replacing(#""blocked":[]"#, with: #""blocked":[],"memo":{"conversation":"\#(memo)","github":{"id":1002,"login":"jane-example"}}"#)
    let (chats, companion, servers) = try await connect(files: files, folder: folder, memo: ChatMemoTests.key)
    try await eventually { servers.all.count == 1 }
    let socket = servers.all[0]
    try welcome(socket)
    try socket.deliver(.account(account(of: phone, from: macID, github: jane, id: macID.id)))
    try [named, String(decoding: ChatMemoTests.example("messages"), as: UTF8.self), Self.caughtUp].forEach(socket.deliver)
    try await eventually { chats.state.caughtUp }
    let kept = try #require(chats.state.memo)
    #expect(kept.messages.map(\.text) == ["Rotate the staging token on Tuesday"] && kept.standing.unread == 0)

    let before = asked(socket)
    chats.search("staging", within: memo)
    chats.read(kept, to: 9)
    chats.list(.init(which: .pictures, place: memo))
    #expect(asked(socket) == before && chats.state.hits("staging", within: memo).hits.count == 1 && chats.state.searchedWithin?.query == "staging")

    // The line drops before the file is there, and the app is closed.
    files.change { $0.flatMap { $0 > 0 ? 0 : nil } }
    #expect(await chats.add([coming("passwords.txt", "hunter2 hunter2\n")], to: memo.uuidString) == [])
    let note = ChatOutgoing(id: id(2), conversation: memo, text: "The new one", files: chats.takeWaiting(memo.uuidString))
    chats.send(note)
    try await eventually { asked(socket).last == ChatAction.pass.line }
    socket.deliver(Self.passed)
    try await eventually { chats.across[note.files[0].id] == 0 }
    chats.leave { companion.stop() }
    companion.stop()
    // It waits there as it was written.
    #expect(try folder.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup == true)

    files.change()
    let (later, _, others) = try await connect(files: files, folder: folder, memo: ChatMemoTests.key)
    try await eventually { others.all.count == 1 }
    let next = others.all[0]
    try welcome(next)
    try next.deliver(.account(account(of: phone, from: macID, github: jane, id: macID.id)))
    [named, Self.caughtUp].forEach(next.deliver)
    try await eventually { asked(next).last == ChatAction.pass.line }
    next.deliver(Self.passed)
    try await eventually { asked(next).last?.contains(#""kind":"send""#) == true }
    #expect(later.state.outbox.map(\.id) == [note.id])
    let sent = try #require(asked(next).last)
    let there = try #require(files[note.files[0].id])
    #expect(Memo.open(there.bytes, as: .file, id: note.files[0].id, with: [ChatMemoTests.key]) == Data("hunter2 hunter2\n".utf8))
    #expect(sent.contains(#""text":"""#) && sent.contains(#""name":"sealed""#) && sent.contains(#""sealed":""#))
    for line in socket.lines + next.lines + files.asked + [String(decoding: there.bytes, as: UTF8.self)] {
      #expect(["hunter2", "passwords", "The new one", "staging"].allSatisfy { !line.contains($0) })
    }
  }

  /// One that never heard of files drops a device that asks about them.
  @Test func asksAnOlderServerNothingAboutFiles() async throws {
    let (chats, _, servers) = try await connect(files: FileServer())
    try await eventually { servers.all.count == 1 }
    try welcome(servers.all[0])
    [Self.state, Self.opened, Self.caughtUp].forEach(servers.all[0].deliver)
    try await eventually { chats.state.caughtUp }
    let before = asked(servers.all[0])
    chats.list(.init(which: .mine))
    #expect(chats.room(in: chats.state.conversations[talk], with: nil) == nil)
    await #expect(throws: ChatFiles.Refused(status: 0)) { try await chats.open(ChatFile(id: id(1), name: "chart.png", size: 1)) }
    #expect(asked(servers.all[0]) == before)
  }

  @Test func coversPicturesOfPeopleWhoAreNotFriendsUntilAsked() async throws {
    let (chats, _, servers) = try await connect()
    _ = try await ready(chats, servers)
    #expect(chats.coversPictures(of: sam.id) && !chats.coversPictures(of: jane.id))
    chats.showPictures(of: sam.id)
    #expect(!chats.coversPictures(of: sam.id) && chats.coversPictures(of: lee.id))
  }

  /// iOS gives about half a minute after the app is left, and can close it any time after that.
  @Test func whatHasNotGoneWhenTheAppIsLeftGoesTheNextTime() async throws {
    let files = FileServer()
    let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
    let expire = OSAllocatedUnfairLock<(@MainActor @Sendable () -> Void)?>(initialState: nil)
    let ended = OSAllocatedUnfairLock(initialState: false)
    let (chats, companion, servers) = try await connect(files: files, folder: folder, background: BackgroundTime(begin: { expired in
      expire.withLock { $0 = expired }
      return .invalid
    }, end: { _ in ended.withLock { $0 = true } }))
    let socket = try await ready(chats, servers)
    // Nothing is on its way, so the connection closes at once.
    var stopped = 0
    chats.leave { stopped += 1 }
    #expect(stopped == 1)
    chats.comeBack()

    files.change { _ in 0 }
    _ = await chats.add([coming("ci-retry.log", "try 1\n")], to: "talk")
    let mine = ChatOutgoing(id: id(2), conversation: talk, text: "Look", files: chats.takeWaiting("talk"))
    chats.send(mine)
    try await eventually { asked(socket).last == ChatAction.pass.line }
    socket.deliver(Self.passed)
    chats.leave {
      stopped += 1
      companion.stop()
    }
    try await eventually { expire.withLock { $0 != nil } }
    #expect(stopped == 1)
    expire.withLock(\.self)?()
    try await eventually { ended.withLock(\.self) }
    #expect(stopped == 2)

    files.change()
    let (later, _, others) = try await connect(files: files, folder: folder)
    let next = try await ready(later, others)
    try await eventually { asked(next).last == ChatAction.pass.line }
    next.deliver(Self.passed)
    try await eventually { asked(next).last == ChatAction.send(mine).line }
    #expect(files[mine.files[0].id]?.bytes == Data("try 1\n".utf8))
    let kept = folder.appending(path: "unsent.json").path
    #expect(FileManager.default.fileExists(atPath: kept))
    next.deliver(words(id(2), 2, from: jane))
    try await eventually { later.state.outbox.isEmpty }
    #expect(!FileManager.default.fileExists(atPath: kept))
  }

  @Test(arguments: [false, true]) func aFailedSendWaitsForRetryEvenAfterACrash(withFile: Bool) async throws {
    let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
    let files = FileServer()
    let (chats, _, servers) = try await connect(echo: {}, files: files, folder: folder)
    let socket = try await ready(chats, servers)
    if withFile {
      files.change(most: 1)
      _ = await chats.add([coming("retry.txt", "Retry this file")], to: "talk")
    }
    let mine = ChatOutgoing(id: id(2), conversation: talk, text: "Hi", files: chats.takeWaiting("talk"))
    chats.send(mine)
    if withFile {
      try await eventually { asked(socket).last == ChatAction.pass.line }
      socket.deliver(Self.passed)
    }
    try await eventually { chats.state.outbox.first?.unsent == true }
    files.change(most: .max)
    let (later, _, others) = try await connect(files: files, folder: folder)
    let next = try await ready(later, others)
    let failed = try #require(later.state.outbox.first)
    #expect(failed.unsent && failed.why == (withFile ? .room : nil))
    #expect(!asked(next).contains(ChatAction.pass.line) && !asked(next).contains(ChatAction.send(mine).line))
    later.sendAgain(failed)
    if withFile {
      try await eventually { asked(next).last == ChatAction.pass.line }
      next.deliver(Self.passed)
    }
    try await eventually { asked(next).contains(ChatAction.send(mine).line) }
    next.deliver(words(mine.id, 2, from: jane))
    try await eventually { later.state.outbox.isEmpty }
  }

  @Test func whatWaitsIsThereAfterACrash() async throws {
    let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
    let (chats, companion, servers) = try await connect(folder: folder)
    _ = try await ready(chats, servers)
    companion.stop()
    let mine = ChatOutgoing(id: id(2), conversation: talk, text: "Hi")
    chats.send(mine)
    // Nothing told the app that it ends.
    let (later, _, others) = try await connect(folder: folder)
    let next = try await ready(later, others)
    try await eventually { asked(next).count { $0 == ChatAction.send(mine).line } == 1 }
  }

  @Test(arguments: [true, false]) func recoveryOnlyDropsMessagesConfirmedByTheirSender(mine: Bool) async throws {
    let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
    let (chats, companion, servers) = try await connect(folder: folder)
    _ = try await ready(chats, servers)
    let message = ChatOutgoing(id: id(2), conversation: talk, text: "Message 2 👋")
    chats.send(message)
    companion.stop()

    let (later, _, others) = try await connect(folder: folder)
    try await eventually { others.all.count == 1 }
    let next = others.all[0]
    try welcome(next)
    try next.deliver(.account(account(of: phone, from: macID, github: jane, id: macID.id)))
    [Self.withRoom, Self.opened, words(message.id, 2, from: mine ? jane : sam), Self.caughtUp].forEach(next.deliver)
    try await eventually { later.state.caughtUp }
    #expect(later.state.outbox.isEmpty == mine)
    #expect(asked(next).contains(ChatAction.send(message).line) == !mine)
    #expect(FileManager.default.fileExists(atPath: folder.appending(path: "unsent.json").path) == !mine)
  }

  @Test func nothingWaitsForAnotherAccountOrAnotherServerAtTheSameAddress() async throws {
    for pin in [nil, String(repeating: "A", count: 64)] {
      let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
      let (chats, companion, servers) = try await connect(folder: folder)
      _ = try await ready(chats, servers)
      companion.stop()
      let mine = ChatOutgoing(id: id(2), conversation: talk, text: "Hi")
      chats.send(mine)
      let kept = folder.appending(path: "unsent.json")
      #expect(FileManager.default.fileExists(atPath: kept.path))
      let (later, _, others) = try await connect(folder: folder, pin: pin)
      let next = try await ready(later, others, accountID: pin == nil ? UUID() : macID.id)
      #expect(later.state.outbox.isEmpty && !asked(next).contains(ChatAction.send(mine).line))
      #expect(!FileManager.default.fileExists(atPath: kept.path))
    }
  }

  @Test func changingAccountClearsTheChatEvenWithTheSameGitHubName() async throws {
    let (chats, companion, servers) = try await connect()
    let socket = try await ready(chats, servers)
    chats.drafts["talk"] = "A draft"
    chats.showPictures(of: sam.id)
    #expect(!chats.coversPictures(of: sam.id))
    socket.end(1001)
    try await eventually { servers.all.count == 2 }
    let next = servers.all[1]
    try welcome(next)
    try await eventually { companion.connected.values.contains(true) }
    chats.send(ChatOutgoing(id: id(2), conversation: talk, text: "Hi"))
    #expect(asked(next).isEmpty && !chats.state.outbox.isEmpty)
    try next.deliver(.account(account(of: phone, from: macID, github: jane, id: UUID())))
    try await eventually { chats.drafts.isEmpty }
    #expect(chats.state.outbox.isEmpty && chats.state.conversations.isEmpty)
    #expect(asked(next) == [ChatAction.catchUp([]).line])
    [Self.withRoom, Self.opened, Self.caughtUp].forEach(next.deliver)
    try await eventually { chats.state.caughtUp }
    #expect(chats.coversPictures(of: sam.id))
  }

  /// The chat as its screen shows it, kept up with the messages that come.
  private struct Shown: View {
    @Environment(Chats.self) private var chats
    @Environment(Shell.self) private var shell
    let conversation: UUID
    /// From the list, as with a tap on its row.
    let slides: Bool

    var body: some View {
      @Bindable var shell = shell
      if slides {
        NavigationStack(path: $shell.chatsPath) {
          ChatsHome().inTab().navigationDestination(for: ChatsRoute.self) { ChatsHome.page($0).inTab() }
        }
        .task {
          try? await Task.sleep(for: .milliseconds(300))
          shell.area = .chats
          shell.push(ChatsRoute.chat(conversation))
        }
      } else {
        ChatTalk(conversation: chats.state.conversations[conversation], empty: "", prompt: "", deleting: "") {} instead: {}
      }
    }
  }

  /// On screen until the window goes.
  private func show(_ conversation: UUID, _ chats: Chats, _ companion: CompanionServer, slides: Bool = false, shell: Shell = Shell()) throws -> (window: UIWindow, view: UIView) {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "chats-\(UUID())")), recentFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, board: .answered)
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    let host = UIHostingController(rootView: Shown(conversation: conversation, slides: slides).environment(chats).environment(store).environment(sync).environment(companion).environment(shell).environment(Overlays())
      .environment(HomeMemory()).environment(Talk()).environment(\.scenePhase, .active))
    window.rootViewController = host
    window.isHidden = false
    return (window, host.view)
  }

  private func scroll(in view: UIView, taller least: CGFloat = 0) -> UIScrollView? {
    if let scroll = view as? UIScrollView, !(view is UITextView), scroll.contentSize.height >= least {
      return scroll
    }
    return view.subviews.lazy.compactMap { scroll(in: $0, taller: least) }.first
  }

  /// The chat once it got to its newest message, however long a busy computer takes, and then had the time to ask for older ones, which
  /// it does half a second after it opened if its top counts as shown.
  private func atItsEnd(in shown: UIView) async throws -> UIScrollView {
    _ = await waitUntil { scroll(in: shown, taller: 1000).map { below($0) < 2 } == true }
    try await Task.sleep(for: .seconds(1))
    return try #require(scroll(in: shown, taller: 1000), "It opened")
  }

  /// How many points the newest message is below what shows.
  private func below(_ view: UIScrollView) -> CGFloat {
    view.contentSize.height + view.adjustedContentInset.bottom - view.bounds.maxY
  }

  /// Messages of Sam's, as one page of the chat.
  private func lines(_ numbers: Range<Int>, _ rest: String) -> String {
    let messages = numbers.map { #"{"id":"\#(id($0))","number":\#($0),"change":\#($0),"from":{"id":1003,"login":"sam-example"},"text":"Message \#($0)","reaches":[],"sentAt":1,"deleted":false,"reactions":[]}"# }
    return #"{"type":"chat","frame":{"kind":"messages","conversation":"\#(talk)",\#(rest),"messages":[\#(messages.joined(separator: ","))]}}"#
  }

  @Test func aChatNeedsNoBannerOnlyWhileItsPageIsInFront() async throws {
    let (chats, companion, servers) = try await connect()
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try welcome(server)
    [Self.state, Self.opened, lines(1 ..< 4, #""gap":false"#), Self.caughtUp].forEach(server.deliver)
    try await eventually { chats.state.caughtUp }
    await OnScreen.take()
    defer { OnScreen.free() }
    let shell = Shell()
    let (window, _) = try show(talk, chats, companion, slides: true, shell: shell)
    defer { window.isHidden = true }
    try await eventually { chats.onScreen.values.contains(talk) }
    // Its thread is over it, and then both are left.
    shell.push(ChatsRoute.thread(conversation: talk, message: id(2)))
    try await eventually { shell.chatsPath.count == 2 && chats.onScreen.values.elementsEqual([talk]) }
    shell.chatsPath = NavigationPath()
    try await eventually { chats.onScreen.isEmpty }
  }

  /// On a busy iPhone too: one whose top counts as scrolled up to asks for the page before, which then holds the top in place.
  @Test func aChatOpenedFromTheListShowsItsNewestMessage() async throws {
    let (chats, companion, servers) = try await connect()
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try welcome(server)
    [Self.state, Self.opened, lines(251 ..< 301, #""gap":true"#), Self.caughtUp].forEach(server.deliver)
    try await eventually { chats.state.caughtUp }
    await OnScreen.take()
    defer { OnScreen.free() }
    let busy = Task {
      while !Task.isCancelled {
        Self.blocks(for: 0.04)
        try? await Task.sleep(for: .milliseconds(4))
      }
    }
    defer { busy.cancel() }
    let (window, shown) = try show(talk, chats, companion, slides: true)
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    let view = try await atItsEnd(in: shown)
    #expect(below(view) < 2, "\(below(view)) points above the newest message")
    #expect(asked(server).allSatisfy { !$0.contains(#""kind":"older""#) }, "Nobody scrolled up")
  }

  /// As other work on the main thread does.
  private static func blocks(for seconds: TimeInterval) {
    Thread.sleep(forTimeInterval: seconds)
  }

  /// Going back down from the first message shows the newest ones with their top on screen for a moment, which asked for the page
  /// before them, and that page then held the top in place.
  @Test func goingDownFromTheFirstMessageReachesTheNewest() async throws {
    let (chats, companion, servers) = try await connect()
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try welcome(server)
    [Self.state, Self.opened, lines(251 ..< 301, #""gap":true"#), Self.caughtUp].forEach(server.deliver)
    try await eventually { chats.state.caughtUp }
    var answered = 0
    let answers = Task {
      while !Task.isCancelled {
        let older = asked(server).compactMap { $0.firstMatch(of: /"before":(\d+)/).flatMap { Int($0.1) } }
        for before in older.dropFirst(answered) {
          server.deliver(lines(max(1, before - 50) ..< before, #""gap":false,"before":\#(before)"#))
        }
        answered = older.count
        try? await Task.sleep(for: .milliseconds(5))
      }
    }
    defer { answers.cancel() }

    chats.jump = ChatJump(conversation: talk, to: message(2))
    await OnScreen.take()
    defer { OnScreen.free() }
    let (window, shown) = try show(talk, chats, companion)
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    try await eventually { chats.jump == nil && chats.state.conversations[talk]?.past?.messages.first?.number == 1 }
    try await Task.sleep(for: .milliseconds(800))
    let view = try #require(scroll(in: shown))
    #expect(view.contentOffset.y <= 40, "At the first message")

    chats.send(ChatOutgoing(id: id(301), conversation: talk, text: "Hi"))
    _ = try await atItsEnd(in: shown)
    #expect(below(view) < 2, "\(below(view)) points above the newest message")
  }

  /// A page of a memo of numbered notes.
  private func notes(_ numbers: ClosedRange<Int>, newest: Bool) throws -> String {
    let notes = try numbers.map { number in
      let sealed = try Memo.seal(Data(#"{"text":"Note \#(number)"}"#.utf8), as: .message, id: id(number), with: ChatMemoTests.key).base64EncodedString()
      return #"{"id":"\#(id(number))","number":\#(number),"change":\#(number),"from":{"id":1002,"login":"jane-example"},"text":"","sealed":"\#(sealed)","reaches":[],"sentAt":1,"deleted":false,"reactions":[]}"#
    }
    let before = newest ? "" : #""before":\#(numbers.upperBound + 1),"#
    return #"{"type":"chat","frame":{"kind":"messages","conversation":"\#(ChatMemoTests.place)","gap":\#(newest),\#(before)"messages":[\#(notes.joined(separator: ","))]}}"#
  }

  /// All of it is held once it was looked through, and drawing that takes long: only its end is drawn, until more is scrolled or gone to.
  @Test func aLongMemoIsDrawnFromItsEnd() async throws {
    let (chats, companion, servers) = try await connect(memo: ChatMemoTests.key)
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try welcome(server)
    let memo = ChatMemoTests.place
    server.deliver(Self.state.replacing(#""blocked":[]"#, with: #""blocked":[],"memo":{"conversation":"\#(memo)","github":{"id":1002,"login":"jane-example"}}"#))
    for end in stride(from: 300, to: 0, by: -50) {
      try server.deliver(notes(end - 49 ... end, newest: end == 300))
    }
    server.deliver(Self.caughtUp)
    try await eventually { chats.state.caughtUp && chats.state.memo?.messages.count == 300 }

    await OnScreen.take()
    defer { OnScreen.free() }
    let (window, shown) = try show(memo, chats, companion)
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    let view = try await atItsEnd(in: shown)
    let hundred = view.contentSize.height
    let before = asked(server)
    view.contentOffset.y = -view.adjustedContentInset.top
    // Drawn in its own time: a busy computer needs longer.
    _ = await waitUntil { abs(view.contentSize.height - 1.5 * hundred) < 60 && abs(view.contentOffset.y + view.adjustedContentInset.top - 0.5 * hundred) < 60 }
    #expect(abs(view.contentSize.height - 1.5 * hundred) < 60, "50 more than \(hundred) for the last 100: \(view.contentSize.height)")
    #expect(abs(view.contentOffset.y + view.adjustedContentInset.top - 0.5 * hundred) < 60, "What was first is still there: \(view.contentOffset.y)")
    chats.jump = ChatJump(conversation: memo, to: message(3))
    _ = await waitUntil { chats.jump == nil && view.contentSize.height > 2.9 * hundred && view.contentOffset.y < 100 }
    #expect(chats.jump == nil && view.contentSize.height > 2.9 * hundred && view.contentOffset.y < 100, "At the third: \(view.contentOffset.y)")
    #expect(asked(server) == before, "All of them were there")
  }

  /// One far back, as one kept at the top, stays where it is on screen while all the rest comes behind it.
  @Test func anOldNoteStaysWhileTheRestOfItsMemoComes() async throws {
    let (chats, companion, servers) = try await connect(memo: ChatMemoTests.key)
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try welcome(server)
    let memo = ChatMemoTests.place
    server.deliver(Self.state.replacing(#""blocked":[]"#, with: #""blocked":[],"memo":{"conversation":"\#(memo)","github":{"id":1002,"login":"jane-example"}}"#))
    try server.deliver(notes(251 ... 300, newest: true))
    server.deliver(Self.caughtUp)
    try await eventually { chats.state.caughtUp && chats.state.memo?.messages.count == 50 }

    await OnScreen.take()
    defer { OnScreen.free() }
    let (window, shown) = try show(memo, chats, companion)
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    try await Task.sleep(for: .milliseconds(500))
    chats.jump = ChatJump(conversation: memo, to: message(20))
    try await eventually { asked(server).last?.contains(#""before":46"#) == true }
    try server.deliver(notes(1 ... 45, newest: false))
    try await eventually { chats.jump == nil && scroll(in: shown).map { below($0) > 100 } == true }
    try await Task.sleep(for: .milliseconds(800))
    let view = try #require(scroll(in: shown))
    let (there, height) = (view.contentOffset.y, view.contentSize.height)
    #expect(there > 0, "At the twentieth: \(there) of \(height)")
    for end in stride(from: 250, to: 50, by: -50) {
      try server.deliver(notes(end - 49 ... end, newest: false))
      try await Task.sleep(for: .milliseconds(100))
    }
    #expect(abs(view.contentOffset.y - there) < 1 && abs(view.contentSize.height - height) < 1, "Still there: \(view.contentOffset.y) of \(view.contentSize.height)")
    try server.deliver(notes(1 ... 50, newest: false))
    try await eventually { view.contentSize.height > 5 * height }
    #expect(chats.state.memo?.past == nil && chats.state.memo?.messages.count == 300)
    #expect(abs(view.contentOffset.y - there) < 1, "It goes on into the newest: \(view.contentOffset.y) of \(view.contentSize.height)")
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
    // That someone came with your code, and not your own coming.
    #expect(told(of: news(message(3, text: "jane-example", event: .joined))) == 3 && told(of: news(message(3, from: jane, text: "sam-example", event: .joined))) == nil)
    // In a group: what reaches you, muted or not; of the rest only when asked for, outside its threads.
    func topic(muted: Bool) -> ChatFrame {
      .conversation(standing(muted: muted, topic: .init(group: id(900), name: "General", last: 1)))
    }
    let everything = ChatFrame.state(people(ChatNotifications(direct: true, mentions: false, groups: true, showText: true)))
    let history = page([message(1), message(2)], before: 3)
    let reply = message(3, thread: id(1))
    #expect(told(everything, topic(muted: false), history, of: news(message(1, change: 4), reply)) == nil)
    #expect(told(topic(muted: false), history, of: news(message(1, change: 4), message(3, thread: id(1), reaches: [jane.id]))) == 3)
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
