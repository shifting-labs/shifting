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
import Observation
import ShiftingSync
import UserNotifications

/// Chat on this iPhone with the people on its Macs' Remote server: it keeps the conversations while the app runs, asks for what it
/// missed after each connection, and sends again what the server never answered.
@MainActor
@Observable
final class Chats {
  /// A build for the App Store has no Chats until a closed iPhone hears about messages on every server and people can report one.
  static let isInThisBuild = Bundle.main.object(forInfoDictionaryKey: "ShiftingChats") as? String == "YES"
  let isIncluded: Bool
  private(set) var state = ChatState()
  /// Turned on on this iPhone; nothing connects for chat until then.
  private(set) var isOn: Bool
  /// Sample data stands in, and nothing is sent.
  private(set) var isSample = false
  /// Where each message's reply on GitHub stands, until the server says it was posted. Kept here, so leaving the chat doesn't lose it.
  private(set) var replies: [UUID: GitHubReply] = [:]
  /// What GitHub says about the pull requests, issues and people in them.
  let github = ChatGitHub()
  /// What a tapped notification or link opens; the shell takes it and clears it.
  var opening: ChatsRoute?
  /// A message to go to: the chat it's in takes it, once it's on screen.
  var jump: ChatJump?
  /// The chat on screen, which needs no banner.
  @ObservationIgnored var shown: UUID?
  /// Says why something didn't go.
  @ObservationIgnored var say: (String) -> Void = { _ in }

  enum GitHubReply: Equatable {
    case posting, failed(String), posted(String)
  }

  /// A message the server hasn't sent back by now, while connected, didn't go: it gives no answer to one it won't take.
  @ObservationIgnored private let echo: Duration
  @ObservationIgnored private let defaults: UserDefaults
  @ObservationIgnored private let server: CompanionServer
  @ObservationIgnored private var run: UUID?
  /// What turning chat on says once the server knows this person: who may write to them, if chosen, and what they follow on GitHub.
  @ObservationIgnored private var starting: (who: ChatWho?, repositories: [String])?
  /// What waits until the server has a message.
  @ObservationIgnored private var afterSent: [UUID: @MainActor () async -> Void] = [:]
  /// Words typed and not sent, by conversation or person, or by the thread they're for.
  @ObservationIgnored var drafts: [String: String] = [:]

  private static let onKey = "chatOn"

  init(server: CompanionServer, defaults: UserDefaults = .standard, echo: Duration = .seconds(20), isIncluded: Bool = Chats.isInThisBuild) {
    self.server = server
    self.defaults = defaults
    self.echo = echo
    self.isIncluded = isIncluded
    isOn = isIncluded && defaults.bool(forKey: Self.onKey)
    server.onChat = { [weak self] in self?.take($0) }
    server.update(chat: isOn)
  }

  /// The server chat runs on, as its address; nil when no paired Mac names one.
  var host: String? {
    isSample ? "chat.example.com" : server.chatHost
  }

  /// Who the server says you are: your GitHub username there, once an admin gave it.
  var me: GitHubUser? {
    state.conversations.values.lazy.compactMap(\.me).first ?? server.chatAccount?.github
  }

  /// Connected, but the server doesn't know who this person is on GitHub, so nobody could find them.
  var isUnnamed: Bool {
    state.link == .connected && state.people == nil && server.chatAccount.map { $0.github == nil } == true
  }

  /// A server where anyone may sign up has no chat; it's the one that says how many devices an account can have.
  var hasNoChat: Bool {
    server.chatAccount?.mostDevices != nil
  }

  func turnOn(who: ChatWho? = nil, repositories: [String] = []) {
    guard isIncluded, !isOn else { return }
    starting = (who, repositories)
    turn(true)
  }

  func turnOff() {
    turn(false)
  }

  private func turn(_ on: Bool) {
    isOn = on
    defaults.set(on, forKey: Self.onKey)
    server.update(chat: on)
  }

  /// Sample data in or out; the real chats stand again after it.
  func show(sample: ChatState?) {
    guard isIncluded, isSample != (sample != nil) else { return }
    isSample = sample != nil
    state = sample ?? ChatState()
    isOn = isSample || defaults.bool(forKey: Self.onKey)
    run = nil
    github.show(sample: isSample ? ChatSample.items() : [:], people: isSample ? ChatSample.people : [:])
  }

  // MARK: What the server says

  func take(_ chat: HelperChat) {
    guard !isSample else { return }
    guard chat.state != .off else {
      state = ChatState()
      run = nil
      return
    }
    let link: ChatState.Link = switch chat.state {
    case .connected: .connected
    case .unsupported: .unsupported
    default: .connecting
    }
    if state.link != link {
      state.link = link
    }
    let starts = chat.run != nil && chat.run != run && link == .connected
    if chat.run != run {
      if chat.run != nil {
        state.startRun()
      }
      // One that dropped before it was asked what this iPhone missed starts over with the next connection.
      run = starts ? chat.run : nil
    }
    let unnamed = state.people == nil
    for line in chat.frames.split(separator: UInt8(ascii: "\n")) {
      ChatFrame.read(line).map(apply)
    }
    // The server passes over someone it has no GitHub name for, so they ask again once an admin gives it.
    if starts || unnamed && state.people != nil {
      begin()
    }
  }

  private func apply(_ frame: ChatFrame) {
    let before = state
    state.apply(frame)
    switch frame {
    case let .messages(page):
      announce(before, page)
      for message in page.messages {
        if let next = afterSent.removeValue(forKey: message.id) {
          Task { await next() }
        }
      }
    case .caughtUp: state.outbox.filter { !$0.unsent }.forEach(deliver)
    default: break
    }
  }

  /// Asks for what this iPhone missed; the first time, says what turning chat on chose.
  // ponytail: repositories go once, as chat is turned on; the Mac's chat tells the server of later ones.
  private func begin() {
    if let people = state.people, let starting {
      self.starting = nil
      let names = Set(starting.repositories.map { $0.lowercased() }).filter { $0.wholeMatch(of: /[a-z0-9_.-]{1,100}\/[a-z0-9_.-]{1,100}/) != nil }
      if !names.isEmpty {
        _ = server.send(chat: ChatAction.repositories(Array(names.sorted().prefix(ChatLimits.repositories))).line)
      }
      if let who = starting.who {
        var privacy = people.privacy
        privacy.messages = who
        _ = server.send(chat: ChatAction.settings(privacy, people.notifications).line)
      }
    }
    _ = server.send(chat: ChatAction.catchUp(state.conversations.values.filter { $0.change > 0 }.map { ($0.id, $0.change) }).line)
  }

  // MARK: What you ask for

  /// Asks the server for one thing, and says whether it went; what changed comes back in `state`.
  @discardableResult
  func act(_ action: ChatAction) -> Bool {
    guard !isSample else {
      say(String(localized: "Sample data · nothing was sent"))
      return false
    }
    guard server.send(chat: action.line) else {
      say(String(localized: "Not connected to \(host ?? String(localized: "your server")). Try again once it is."))
      return false
    }
    return true
  }

  /// Sends words, which show at once and stay in the outbox until the server sends them back; `next` runs once it has.
  func send(_ message: ChatOutgoing, then next: (@MainActor () async -> Void)? = nil) {
    guard !isSample else {
      say(String(localized: "Sample data · nothing was sent"))
      return
    }
    state.outbox.removeAll { $0.id == message.id }
    state.outbox.append(message)
    if let next {
      afterSent[message.id] = next
    }
    deliver(message)
  }

  /// Sends one that didn't go once more, under the same ID, so the server keeps it once.
  func sendAgain(_ message: ChatOutgoing) {
    var again = message
    again.unsent = false
    again.sentAt = .now
    send(again)
  }

  /// Takes a message that didn't go off the outbox.
  func discard(_ id: UUID) {
    state.outbox.removeAll { $0.id == id }
    afterSent[id] = nil
  }

  private func deliver(_ message: ChatOutgoing) {
    // Not connected: it goes once this iPhone caught up.
    guard server.send(chat: ChatAction.send(message).line) else { return }
    Task { [weak self, echo] in
      try? await Task.sleep(for: echo)
      guard let self, state.link == .connected, let index = state.outbox.firstIndex(where: { $0.id == message.id }) else { return }
      state.outbox[index].unsent = true
    }
  }

  /// The page of messages before a number, in a thread or not.
  func load(_ conversation: ChatConversation, thread: UUID? = nil, before: Int = ChatLimits.newest) {
    guard !isSample, state.link == .connected else { return }
    if server.send(chat: ChatAction.older(conversation.id, thread: thread, before: before).line) {
      state.load(conversation.id, thread: thread)
    }
  }

  /// Asks for the messages with these words; `state` has them once they come.
  func search(_ query: String, within: UUID?, page: Int = 0) {
    if isSample {
      state.apply(.searched(ChatSample.search(query, within: within, in: state)))
    } else {
      act(.search(query, within: within, page: page))
    }
  }

  /// You have read up to here; while not connected, the next look at the chat says it.
  func read(_ conversation: ChatConversation, to number: Int) {
    guard !isSample, number > conversation.standing.members.first?.read ?? 0 else { return }
    _ = server.send(chat: ChatAction.read(conversation.id, number: number).line)
  }

  /// Posts what you wrote in a chat thread to the review thread it's about too, with this iPhone's own GitHub sign-in, once the chat
  /// has it. `post` returns the new comment's address.
  func replyOnGitHub(_ id: UUID, post: () async throws -> String) async {
    replies[id] = .posting
    do {
      let url = try await post()
      replies[id] = .posted(url)
      // ponytail: with chat gone meanwhile only this iPhone says so; the others see it once this is sent again.
      _ = server.send(chat: ChatAction.posted(id, url).line)
    } catch {
      replies[id] = .failed((error as? HostingWriteError).map(CommentSheet.failure) ?? error.localizedDescription)
    }
  }

  // MARK: Notifications

  /// The newest message to tell of: from the other in a direct conversation that isn't muted; in a group, one that reaches this person,
  /// muted or not, or any other outside its threads when they asked for every message. What waited before this iPhone first caught up
  /// only counts as unread.
  static func wanted(_ before: ChatState, _ state: ChatState, _ page: ChatPage) -> ChatMessage? {
    guard state.caughtUp, before.caughtUp, page.before == nil, let conversation = state.conversations[page.conversation], conversation.standing.status == .open,
          let notifications = state.people?.notifications, let me = conversation.standing.members.first else { return nil }
    let muted = conversation.standing.muted
    let seen = max(before.conversations[page.conversation]?.latest ?? 0, me.read ?? 0)
    return page.messages.last { message in
      message.number > seen && !message.deleted && message.from.id != me.github.id && message.event == nil
        && (conversation.topic == nil ? notifications.direct && !muted
          : message.reaches.contains(me.github.id) ? notifications.mentions : notifications.groups && !muted && message.thread == nil)
    }
  }

  /// A banner for it, unless its chat is on screen; the server pushes only while chat isn't connected here.
  private func announce(_ before: ChatState, _ page: ChatPage) {
    guard let message = Self.wanted(before, state, page), shown != page.conversation, let conversation = state.conversations[page.conversation] else { return }
    let content = UNMutableNotificationContent()
    let group = conversation.topic.flatMap { state.groups[$0.group]?.name }
    content.title = group.map { String(localized: "\(message.from.login) in \($0)") } ?? message.from.login
    content.body = state.people?.notifications.showText == true ? String(message.text.prefix(500)) : String(localized: "New message")
    content.sound = .default
    content.threadIdentifier = page.conversation.uuidString.lowercased()
    content.userInfo = ["chat": ["conversation": page.conversation.uuidString, "message": message.id.uuidString]]
    UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: message.id.uuidString.lowercased(), content: content, trigger: nil))
  }

  /// The conversation a chat notification names, pushed by the server or shown by this app.
  nonisolated static func conversation(fromNotification userInfo: [AnyHashable: Any]) -> UUID? {
    ((userInfo["chat"] as? [String: Any])?["conversation"] as? String).flatMap(UUID.init(uuidString:))
  }

  /// Opens the chat a tapped notification names. One for an account whose chat this iPhone doesn't have on yet turns it on.
  func open(notified conversation: UUID) {
    guard isIncluded, !isSample else { return }
    turnOn()
    opening = .chat(conversation)
  }

  /// Takes a chat's banners off the lock screen and Notification Center, once it's read.
  func clearNotifications(_ conversation: UUID) {
    let center = UNUserNotificationCenter.current()
    Task {
      let read = await center.deliveredNotifications().filter { Self.conversation(fromNotification: $0.request.content.userInfo) == conversation }
      center.removeDeliveredNotifications(withIdentifiers: read.map(\.request.identifier))
    }
  }
}

/// A page of the Chats tab.
enum ChatsRoute: Hashable {
  /// A direct chat or a group's topic.
  case chat(UUID)
  /// The direct chat with a person, by GitHub ID, which one with no messages yet has too.
  case person(Int64)
  case thread(conversation: UUID, message: UUID)
  case requests
  case add
  case group(UUID)
  case join(code: String)
  /// The messages in a direct chat, or in all of a group's topics.
  case search(UUID)
  /// What's pinned in a direct chat or a topic.
  case pins(UUID)
}
