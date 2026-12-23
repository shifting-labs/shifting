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
import ShiftingSync
import SwiftUI

/// Chats among made-up people, shown with the rest of the sample data.
enum ChatSample {
  private static let dana = GitHubUser(id: 1, login: "dana-lee")
  private static let kenji = GitHubUser(id: 2, login: "kenji-mori")
  private static let sam = GitHubUser(id: 3, login: "sam-reyes")
  private static let leo = GitHubUser(id: 4, login: "leo-brandt")
  private static let mira = GitHubUser(id: 5, login: "mira-okafor")
  private static let ana = GitHubUser(id: 6, login: "ana-silva")
  private static let priya = GitHubUser(id: 7, login: "priya-nair")
  private static let ads = GitHubUser(id: 8, login: "ads-example")
  private static let spam = GitHubUser(id: 9, login: "spam-example")

  private static func id(_ number: Int) -> UUID {
    UUID(uuidString: SampleData.id(number)) ?? UUID()
  }

  private static let withKenji = id(9001), general = id(9002), about482 = id(9003), about491 = id(9004), release = id(9005),
                     withMira = id(9006), withPriya = id(9007), group = id(9010), beforeTheCut = id(9104)

  static func state(now: Date = .now) -> ChatState {
    var state = ChatState()
    state.link = .connected
    state.caughtUp = true
    state.people = ChatPeople(privacy: ChatPrivacy(messages: .shared, requests: .anyone, findable: true, receipts: true, cover: true),
                              notifications: ChatNotifications(direct: true, mentions: true, groups: false, showText: false),
                              friends: [ChatPerson(github: kenji, shared: 3), ChatPerson(github: mira, shared: 2), ChatPerson(github: ana, shared: 1)],
                              incoming: [
                                ChatRequest(id: id(9201), person: ChatPerson(github: sam, shared: 2),
                                            note: "Hi! I maintain the S3 backend for harbor/mirror. Would love to sync on #470 before 1.8.", askedAt: ago(120, now)),
                                ChatRequest(id: id(9202), person: ChatPerson(github: leo, shared: 0),
                                            note: "Saw your talk on retry budgets. I have a question about the jitter part.", askedAt: ago(24 * 60, now)),
                              ], outgoing: [], blocked: [ChatPerson(github: ads, shared: 0), ChatPerson(github: spam, shared: 0)],
                              admins: [mira.id, dana.id], contact: "admins@example.com")
    state.groups[group] = ChatGroup(id: group, name: "harbor/mirror", general: general, people: [
      .init(github: mira, admin: true), .init(github: dana, admin: true), .init(github: kenji, admin: false), .init(github: sam, admin: false), .init(github: ana, admin: false),
      .init(github: leo, admin: false),
    ], muted: false, pinned: true)

    direct(withKenji, kenji, unread: 1, read: 9, pinned: true, in: &state, [
      message(9295, dana, "Do you know why the client has no backoff at all?", ago(25 * day, now)),
      message(9296, kenji, "Exponential backoff with no cap is how we got the 3 h outage in spring.", ago(21 * day, now)),
      message(9297, dana, "Pushed the first version. The backoff doubles from 200 ms.", ago(15 * day, now)),
      message(9298, kenji, "Ship the retry fix in 1.8", ago(8 * day, now)),
      message(9299, kenji, "", ago(8 * day - 2, now), replyTo: 9298, event: .pinned),
      message(9300, kenji, "Same as last week. Do we cap the wait anywhere?", ago(17 * 60 + 14, now)),
      message(9301, kenji, "One thing on the backoff before I approve:\nhttps://github.com/harbor/mirror/pull/482#discussion_r4821", ago(17 * 60, now)),
      message(9302, dana, "Capped at 30 s in the last push.", ago(16 * 60 + 40, now), replyTo: 9301, reactions: [.init(emoji: "👍", people: [kenji])]),
      message(9303, kenji, "Thanks, approved.", ago(16 * 60 + 20, now)),
      message(9304, kenji, "Can you look at harbor/mirror#491? Docs only.", ago(18, now)),
    ])
    pin([(9298, kenji), (9297, dana)], in: withKenji, of: &state, now)
    direct(withMira, mira, unread: 0, read: 1, in: &state, [message(9311, dana, "The mirror docs are live, thanks for the review.", ago(26 * 60, now))])
    direct(withPriya, priya, status: .request, unread: 1, read: 0, in: &state, [message(9321, priya, "Hi, is harbor/mirror#455 still open for someone new? I’d like to take it.", ago(20, now))])

    let cut = ChatMessage(id: beforeTheCut, number: 6, change: 9, from: ana, text: "Before the cut:\nhttps://github.com/harbor/mirror/pull/482#discussion_r4822",
                          replies: .init(count: 2, lastNumber: 9, lastAt: ago(30, now), people: [kenji, mira]), sentAt: ago(50, now))
    topic(general, "General", unread: 0, last: 9, in: &state, [
      message(9398, ana, "Mirror status page: status.example.com. Check it before you open an issue about a slow download.", ago(20 * day, now)),
      message(9399, mira, "Ask in Release 1.8 before you merge anything this week.", ago(8 * day, now)),
      message(9401, sam, "Release 1.8 is cut tomorrow at 10:00 UTC. Anything still open?", ago(78, now), reactions: [.init(emoji: "👀", people: [mira, kenji, dana])]),
      message(9402, mira, "harbor/mirror#482 is merged. Only harbor/mirror#491 is left.", ago(75, now)),
      message(9403, leo, "mira-okafor", ago(69, now), event: .joined),
      cut,
      message(9405, kenji, "Full jitter goes on top of the backoff, not instead:\n```\nrandom(0, min(MAX_WAIT, BASE * 2 ** n))\n```", ago(46, now)),
    ])
    state.conversations[general]?.threads[beforeTheCut] = ChatThread(messages: [
      message(9406, mira, "I’d read it from the mirror config too.", ago(36, now), thread: true), message(9407, kenji, "@dana-lee can you take it?", ago(30, now), thread: true),
    ].enumerated().map { numbered($1, $0 + 8) }, whole: true)
    pin([(9401, sam), (9399, mira), (9398, dana)], in: general, of: &state, now)
    topic(about482, "harbor/mirror#482 Retry with a capped backoff", unread: 2, last: 3, in: &state, [
      message(9410, ana, "The backoff never resets after a success. Is that on purpose?", ago(12 * day, now)),
      message(9411, kenji, "Merged, so the retry fix is in 1.8.", ago(200, now)), message(9412, ana, "The nightly run is green with it.", ago(190, now)),
    ])
    topic(about491, "harbor/mirror#491 Document mirror timeouts and retries", unread: 0, last: 0, in: &state, [])
    topic(release, "Release 1.8", unread: 0, last: 1, in: &state, [message(9431, sam, "Notes are in the draft release.", ago(300, now))])
    return state
  }

  /// What GitHub would say about what they link.
  static func items(now: Date = .now) -> [String: HostingItem] {
    let hunk = "@@ -36,6 +36,8 @@ export async function pull(mirror: Mirror) {\n   const response = await request(mirror)\n-  await sleep(BASE)\n+  const wait = retryAfter(response)\n+  await sleep(wait)"
    func thread(_ id: String, _ line: Int, _ who: String, _ body: String, resolved: Bool) -> HostingThread {
      HostingThread(path: "src/retry.ts", line: line, resolved: resolved, outdated: false,
                    comments: [HostingComment(actor: who, body: body, at: now.addingTimeInterval(-17 * 3600), url: "https://github.com/harbor/mirror/pull/482#discussion_r\(id)")], side: "RIGHT", hunk: hunk, id: id)
    }
    return [
      "harbor/mirror#482": HostingItem(title: "Retry with a capped backoff", author: "dana-lee", state: .merged, updatedAt: now.addingTimeInterval(-3 * 3600), additions: 148, deletions: 31,
                                       checks: CheckCounts(passed: 6, failed: 0, pending: 0), reviewDecision: "APPROVED", threads: [
                                         thread("4821", 41, "kenji-mori", "This waits as long as the server says. Cap it at 30 s?", resolved: true),
                                         thread("4822", 38, "ana-silva", "`MAX_WAIT` should come from the mirror config, not a constant.", resolved: false),
                                       ], verdicts: [
                                         HostingVerdict(kind: .approved, actor: "kenji-mori", at: now.addingTimeInterval(-978 * 60)),
                                         HostingVerdict(kind: .merged, actor: "dana-lee", at: now.addingTimeInterval(-970 * 60)),
                                       ]),
      "harbor/mirror#491": HostingItem(title: "Document mirror timeouts and retries", author: "mira-okafor", state: .open, updatedAt: now.addingTimeInterval(-3600), draft: true, additions: 86,
                                       deletions: 12, checks: CheckCounts(passed: 6, failed: 0, pending: 0)),
      "harbor/mirror#455": HostingItem(title: "Report which mirror served a file", author: "sam-reyes", state: .open, updatedAt: now.addingTimeInterval(-48 * 3600), isIssue: true),
    ]
  }

  /// As the server answers it.
  static func search(_ query: String, within: UUID?, in state: ChatState) -> ChatSearched {
    let hits = state.conversations.values.filter { within == nil || $0.id == within || $0.topic?.group == within }.flatMap { conversation in
      (conversation.messages + conversation.threads.values.flatMap(\.messages)).filter { $0.event == nil && !$0.deleted && ChatFind.hasAll(query, $0.text) }.map { message in
        ChatHit(conversation: conversation.id, message: message, under: message.thread.flatMap { conversation.message($0)?.number })
      }
    }
    return ChatSearched(query: query, within: within, page: 0, hits: hits.sorted { $0.message.sentAt > $1.message.sentAt }, more: false)
  }

  static let people = ["kenji-mori": HostingProfile(id: 2, login: "kenji-mori", name: "Kenji Mori", bio: "Maintains harbor/mirror. Likes boring, correct code.")]

  #if DEBUG
    /// `--ui-screen chats-‹page›`: a page of the sample chats.
    @MainActor static func open(_ screen: String, in shell: Shell, _ chats: Chats) {
      let route: ChatsRoute? = switch screen {
      case "chats-direct": .chat(withKenji)
      case "chats-request": .chat(withPriya)
      case "chats-group": .chat(general)
      case "chats-thread": .thread(conversation: general, message: beforeTheCut)
      case "chats-details": .group(group)
      case "chats-requests": .requests
      case "chats-add": .add
      case "chats-pins": .pins(general)
      case "chats-found", "chats-find": .chat(withKenji)
      default: nil
      }
      route.map(shell.open(chat:))
      if ["chats-found", "chats-find"].contains(screen) {
        Task {
          // Once the sample chats are there.
          try? await Task.sleep(for: .seconds(1))
          chats.search("backoff", within: withKenji)
          if screen == "chats-find" {
            shell.push(ChatsRoute.search(withKenji))
          } else {
            chats.jump = chats.state.searchedWithin?.hits.first.map { ChatJump($0, query: "backoff") }
          }
        }
      }
      if screen == "chats-settings" {
        shell.area = .settings
        shell.settingsPath = NavigationPath([SettingsRoute.chat])
      }
    }
  #endif

  /// In minutes.
  private static let day = 24 * 60

  private static func ago(_ minutes: Int, _ now: Date) -> Int64 {
    Int64(now.timeIntervalSince1970 * 1000) - Int64(minutes) * 60000
  }

  private static func message(_ number: Int, _ from: GitHubUser, _ text: String, _ at: Int64, replyTo: Int? = nil, thread: Bool = false, event: ChatMessage.Event? = nil,
                              reactions: [ChatMessage.Reaction] = []) -> ChatMessage
  {
    ChatMessage(id: id(number), number: 0, change: 0, from: from, text: text, replyTo: replyTo.map { id($0) }, thread: thread ? beforeTheCut : nil, event: event, sentAt: at,
                reactions: reactions)
  }

  private static func numbered(_ message: ChatMessage, _ number: Int) -> ChatMessage {
    ChatMessage(id: message.id, number: number, change: number, from: message.from, text: message.text, replyTo: message.replyTo, thread: message.thread, replies: message.replies, event: message.event,
                sentAt: message.sentAt, reactions: message.reactions)
  }

  private static func direct(_ id: UUID, _ other: GitHubUser, status: ChatStanding.Status = .open, unread: Int, read: Int, pinned: Bool = false, in state: inout ChatState,
                             _ messages: [ChatMessage])
  {
    add(ChatStanding(id: id, status: status, members: [.init(github: dana, read: read), .init(github: other, read: messages.count)], unread: unread, mentions: unread, muted: false, pinned: pinned), messages, to: &state)
  }

  private static func topic(_ id: UUID, _ name: String, unread: Int, last: Int, in state: inout ChatState, _ messages: [ChatMessage]) {
    add(ChatStanding(id: id, status: .open, members: [.init(github: dana, read: last - unread)], topic: .init(group: group, name: name, last: last), unread: unread, mentions: 0, muted: false), messages, to: &state)
  }

  private static func pin(_ messages: [(number: Int, by: GitHubUser)], in conversation: UUID, of state: inout ChatState, _ now: Date) {
    let held = state.conversations[conversation]
    state.conversations[conversation]?.pins = messages.compactMap { pin in held?.message(id(pin.number)).map { .init(message: $0, by: pin.by, at: ago(60, now)) } }
  }

  private static func add(_ standing: ChatStanding, _ messages: [ChatMessage], to state: inout ChatState) {
    var held = ChatConversation(standing: standing)
    held.log = ChatThread(messages: messages.enumerated().map { numbered($1, $0 + 1) }, whole: true)
    held.latest = messages.count
    state.conversations[standing.id] = held
  }
}
