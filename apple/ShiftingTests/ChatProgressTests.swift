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

struct ChatProgressTests {
  private let now = Date(timeIntervalSince1970: 2_000_000_000)

  /// Over the link it is sending; through iCloud it says so, and after 30 seconds that iCloud is slow, never that it failed.
  @Test func aMessageOnItsWaySaysHowItTravels() {
    let linked = progress([sent("Hi", .deliveryUnconfirmed, ago: 2)])
    #expect(linked.line == .sending && linked.unshown.map(\.delivery) == [.sent])
    let cloud = progress([sent("Hi", .cloudSubmitted, ago: 2, iCloud: true)])
    #expect(cloud.line == .iCloud(slow: false) && cloud.changesAt == now.addingTimeInterval(28))
    for ago in [30.0, 3600] {
      #expect(progress([sent("Hi", .cloudSubmitted, ago: ago, iCloud: true)]).line == .iCloud(slow: true))
    }
  }

  /// Taken by the Mac, with or without its id, and the read doesn't show it yet: the reply is on its way. A refusal is not taken.
  @Test func replyingShowsOnlyOnceTheMacTookTheMessage() {
    for message in [sent("Hi", .accepted, ago: 9, receiptAgo: 4), sent("Hi", .completed, ago: 9, id: "u1", receiptAgo: 4)] {
      #expect(progress([message]).line == .replying)
      #expect(progress([message], read: read([], ago: 20)).line == .replying)
    }
    #expect(progress([sent("Hi", .rejected, ago: 9, receiptAgo: 4, reason: "No")]).line == nil)
    #expect(progress([sent("Hi", .uncertain, ago: 9, receiptAgo: 4, reason: "Check")]).line == nil)
  }

  /// The Mac names the running reply by the message it answers, which has no words of its own; the words end the line. A message
  /// sent from the Mac shows the same line.
  @Test func aRunningReplyShowsUntilItsWords() {
    let running = read([user("u1", "Hi")], running: "u1")
    #expect(progress([], read: running).line == .replying)
    #expect(progress([sent("Hi", .completed, ago: 9, id: "u1", receiptAgo: 4)], read: running).line == .replying)
    let answered = read([user("u1", "Hi"), reply("r1", "Hello")])
    #expect(progress([sent("Hi", .completed, ago: 9, id: "u1", receiptAgo: 4)], read: answered) == progress([]))
    // Words under the reply's own id carry the cursor, so there is no line beside it; with none yet, there is.
    #expect(progress([], read: read([user("u1", "Hi"), reply("r1", "Hel")], running: "r1")).line == nil)
    #expect(progress([], read: read([user("u1", "Hi"), reply("r1", "")], running: "r1")).line == .replying)
    // What the reply left so far, such as a started task, isn't its words.
    #expect(progress([], read: read([user("u1", "Hi"), item("c1", "RECEIPT", "Started")], running: "u1")).line == .replying)
  }

  /// A reply that ended without words leaves nothing spinning: nothing runs in a newer read, the phone's stop went through, or the
  /// Mac said why. A read taken as the Mac accepted the message can't tell yet, so it still waits.
  @Test func aReplyThatEndedWithoutWordsLeavesNoLine() {
    let message = sent("Hi", .completed, ago: 90, id: "u1", receiptAgo: 80)
    #expect(progress([message], read: read([user("u1", "Hi", ago: 80)])) == progress([]))
    #expect(progress([message], read: read([user("u1", "Hi", ago: 80)], running: "u1"), stopped: ["u1"]).line == nil)
    #expect(progress([message], read: read([user("u1", "Hi", ago: 80), item("f1", "FAILURE", "The reply was stopped")])) == progress([]))
    #expect(progress([message], read: read([user("u1", "Hi", ago: 2)])).line == .replying)
    // A read newer than its receipt without the message: there is nothing more to wait for.
    #expect(progress([message], read: read([])) == progress([]))
  }

  /// A chat with nothing on its way shows no line, whatever it holds: an unanswered old message, or messages sent long ago that
  /// its read no longer shows, or that its read hasn't come for.
  @Test func anOlderChatShowsNoLine() {
    let old = sent("Hi", .completed, ago: 90000, id: "u1", receiptAgo: 90000)
    #expect(progress([old], read: read([user("u1", "Hi", ago: 90000)])) == progress([]))
    #expect(progress([old], read: read([user("u9", "Later", ago: 60), reply("r9", "Yes")])) == progress([]))
    #expect(progress([old], read: ReadViewState(isWaiting: true)) == progress([]))
    #expect(progress([], read: read([user("u1", "Hi", ago: 90000)])) == progress([]))
  }

  /// The spinner stops when nothing new has come for five minutes: a reply ends within three. The page then says it is loading,
  /// or why its read failed, never that the reply failed.
  @Test func noNewsForFiveMinutesEndsTheSpinner() {
    let running = read([user("u1", "Hi", ago: 400)], running: "u1", ago: 299)
    #expect(progress([], read: running).line == .replying && progress([], read: running).changesAt == now.addingTimeInterval(1))
    var quiet = read([user("u1", "Hi", ago: 400)], running: "u1", ago: 300)
    #expect(progress([], read: quiet).line == .gap(.loading))
    quiet.message = "Not refreshed"
    #expect(progress([], read: quiet).line == .gap(.failed("Not refreshed")))
    #expect(progress([sent("Hi", .accepted, ago: 310, receiptAgo: 300)]).line == .gap(.loading))
  }

  /// With its Mac away, an unsent message waits in its Queued row, with no line beside it; one the Mac already has shows the Mac
  /// as away, not a spinner.
  @Test func anAwayMacQueuesWhatItHasNotTaken() {
    let away = MacReach.offline(lastSeen: .distantPast)
    for state in [OutboxEntry.State.localUnsent, .deliveryUnconfirmed, .cloudSubmitted] {
      let waiting = progress([sent("Hi", state, ago: 200)], away: away)
      #expect(waiting.unshown.map(\.delivery) == [.queued] && waiting.line == nil)
    }
    let taken = progress([sent("Hi", .accepted, ago: 60, receiptAgo: 50)], away: away)
    #expect(taken.unshown.map(\.delivery) == [.sent] && taken.line == .gap(.away(away)))
    #expect(progress([sent("Hi", .accepted, ago: 60, receiptAgo: 50), sent("And", .localUnsent, ago: 3)], away: away).line == nil)
    #expect(progress([sent("Hi", .rejected, ago: 60, receiptAgo: 50)], away: away).unshown.map(\.delivery) == [.failed(.again)])
  }

  /// Retry only where the message can't run twice: anew when it never ran, the same request while the Mac may still take it, and
  /// none once no one can tell. While it is retried it is on its way again.
  @Test func onlyAFailureThatCannotRunTwiceCanBeRetried() {
    func delivery(_ message: SentMessage) -> [ChatProgress.Delivery] {
      let progress = progress([message])
      #expect(progress.line == nil)
      return progress.unshown.map(\.delivery)
    }
    #expect(delivery(sent("Hi", .rejected, ago: 5, receiptAgo: 2)) == [.failed(.again)])
    #expect(delivery(sent("Hi", .expiredUnsent, ago: 90000)) == [.failed(.again)])
    #expect(delivery(sent("Hi", .uncertain, ago: 5, receiptAgo: 2)) == [.failed(nil)])
    #expect(delivery(sent("Hi", .outcomeUnknown, ago: 90000, iCloud: true)) == [.failed(nil)])
    for state in [OutboxEntry.State.localUnsent, .deliveryUnconfirmed] {
      let message = sent("Hi", state, ago: 61)
      #expect(delivery(message) == [.failed(.same)])
      #expect(progress([message], retrying: [message.id]).line == .sending)
      let soon = progress([sent("Hi", state, ago: 59)])
      #expect(soon.line == .sending && soon.changesAt == now.addingTimeInterval(1))
    }
  }

  /// A read can show a message before its receipt arrives: it is neither drawn twice nor called unsent. Each message counts once,
  /// and one the Mac never ran is never taken for another with the same words.
  @Test func aMessageTheReadAlreadyShowsIsNotShownAgain() {
    for state in [OutboxEntry.State.deliveryUnconfirmed, .cloudSubmitted, .accepted, .uncertain, .outcomeUnknown] {
      #expect(progress([sent("Hi ", state, ago: 100)], read: read([user("u1", "Hi", ago: 90), reply("r1", "Hello")])) == progress([]), "\(state)")
    }
    let twice = [sent("Yes", .cloudSubmitted, ago: 40, iCloud: true), sent("Yes", .cloudSubmitted, ago: 5, iCloud: true)]
    #expect(progress(twice, read: read([user("u1", "Yes", ago: 30), reply("r1", "Done")])).unshown.map(\.message) == [twice[1]])
    let anew = [sent("Yes", .rejected, ago: 40, receiptAgo: 38), sent("Yes", .completed, ago: 20, id: "u1", receiptAgo: 18)]
    #expect(progress(anew, read: read([user("u1", "Yes", ago: 18), reply("r1", "Done")])).unshown.map(\.message) == [anew[0]])
    // The same words from long before this message.
    #expect(progress([twice[1]], read: read([user("u0", "Yes", ago: 900), reply("r0", "Done")])).unshown.count == 1)
  }

  /// Several messages keep the order they were sent in, and one line speaks for them: the newest still on its way, else the reply.
  @Test func twoMessagesWaitInOrderWithOneLine() {
    let first = sent("First", .completed, ago: 20, id: "u1", receiptAgo: 15)
    let second = sent("Second", .cloudSubmitted, ago: 3, iCloud: true)
    let running = read([user("u1", "First", ago: 15)], running: "u1")
    #expect(progress([first, second], read: running).unshown.map(\.message) == [second])
    #expect(progress([first, second], read: running).line == .iCloud(slow: false))
    #expect(progress([first, second]).unshown.map(\.message) == [first, second])
    let both = read([user("u1", "First", ago: 15), user("u2", "Second", ago: 2)], running: "u1")
    #expect(progress([first, second], read: both).line == .replying)
    // The first is answered and the next reply runs.
    #expect(progress([], read: read([user("u1", "First"), user("u2", "Second"), reply("r1", "One")], running: "u2")).line == .replying)
    let failed = progress([sent("First", .rejected, ago: 9, receiptAgo: 8), second])
    #expect(failed.unshown.map(\.delivery) == [.failed(.again), .sent] && failed.line == .iCloud(slow: false))
  }

  private func progress(_ sent: [SentMessage], read: ReadViewState = ReadViewState(), stopped: Set<String> = [], away: MacReach? = nil,
                        retrying: Set<UUID> = []) -> ChatProgress
  {
    ChatProgress(sent, read: read, stopped: stopped, away: away, retrying: retrying, now: now)
  }

  private func sent(_ text: String, _ state: OutboxEntry.State, ago: TimeInterval, iCloud: Bool = false, id: String? = nil, receiptAgo: TimeInterval? = nil,
                    reason: String? = nil) -> SentMessage
  {
    SentMessage(id: UUID(), text: text, sentAt: now.addingTimeInterval(-ago), state: state, iCloud: iCloud, messageID: id, reason: reason,
                receiptAt: receiptAgo.map { now.addingTimeInterval(-$0) })
  }

  private func read(_ messages: [ReadMessage], running: String? = nil, ago: TimeInterval = 0) -> ReadViewState {
    let at = now.addingTimeInterval(-ago)
    let conversation = ReadConversation(id: "chat", title: "Chat", updatedAt: 1, expiresAt: 2, runningReplyID: running)
    return ReadViewState(data: .messages(ReadMessages(version: 1, generatedAt: 1, conversation: conversation, messages: messages, truncated: false)), generatedAt: at)
  }

  private func user(_ id: String, _ text: String, ago: TimeInterval = 60) -> ReadMessage {
    item(id, "USER", text, ago: ago)
  }

  private func reply(_ id: String, _ text: String) -> ReadMessage {
    item(id, "REPLY", text)
  }

  private func item(_ id: String, _ kind: String, _ text: String, ago: TimeInterval = 1) -> ReadMessage {
    ReadMessage(id: id, kind: kind, text: text, at: Int64(now.addingTimeInterval(-ago).timeIntervalSince1970 * 1000), truncated: false, navigation: nil,
                references: nil, proposal: nil, result: nil, report: nil)
  }
}
