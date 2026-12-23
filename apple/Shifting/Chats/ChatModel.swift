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

/// Someone you may be writing to, with how many repositories you share when the server said.
struct KnownPerson: Equatable, Identifiable {
  let github: GitHubUser
  var shared: Int?
  /// Whether a friend request would reach them, when a search said.
  var askable: Bool?

  var id: Int64 {
    github.id
  }
}

/// Why a message is kept from you until you ask to see it: what became of your report of it, your block of someone in a group, or its words.
enum ChatKept: Equatable {
  case reported(ChatReported.Standing), blocked, offensive

  /// In the message's place.
  var words: String {
    switch self {
    case .reported(.waiting): String(localized: "You reported this message. An admin will look at it.")
    case .reported(.left): String(localized: "You reported this message. An admin looked and left it.")
    case .reported(.suspended): String(localized: "You reported this message. An admin suspended their account.")
    case .blocked: String(localized: "You blocked them.")
    case .offensive: String(localized: "This may be offensive.")
    }
  }
}

/// A person or a group in the list. A group opens at General, and stands for all its topics: the one written in last, and what's
/// unread in any. `named` is the topic the name typed is of, when it isn't the group's.
struct ListedChat: Identifiable {
  let conversation: ChatConversation
  let name: String
  var group: ChatGroup?
  let latest: ChatConversation
  /// Its last words on one line, in a group with who said them.
  let preview: String
  let unread: Int
  var named: ChatConversation?

  var id: UUID {
    conversation.id
  }

  var pinned: Bool {
    group?.pinned ?? conversation.standing.pinned
  }

  var muted: Bool {
    group?.muted ?? conversation.standing.muted
  }
}

enum ChatFilter: CaseIterable {
  case all, unread, people, groups

  var label: String {
    switch self {
    case .all: String(localized: "All")
    case .unread: String(localized: "Unread")
    case .people: String(localized: "People")
    case .groups: String(localized: "Groups")
    }
  }
}

extension ChatConversation {
  /// The other person of a direct conversation; you come first.
  var other: GitHubUser? {
    standing.members.last?.github
  }

  /// What calls for you: every unread message, or in a muted chat those that reach you.
  var calls: Int {
    standing.muted ? standing.mentions : standing.unread
  }

  /// One nobody wrote in yet is new when it's a topic, so it comes first; a direct one comes last.
  fileprivate var lastAt: Int64 {
    messages.last?.sentAt ?? (topic == nil ? 0 : .max)
  }
}

extension ChatMessage {
  /// What it says on one line, without Markdown's marks.
  var words: String {
    deleted ? String(localized: "Message deleted") : ChatText.words(text)
  }

  /// That someone came to the server with your invite, where their name stands beside it.
  static let came = String(localized: "Joined with your invite")

  /// What someone did in a chat instead of saying something, as a line in it. Between two people, whoever joined came to the server with
  /// the other's invite.
  func eventText(you: GitHubUser?, between: Bool) -> String {
    let yours = from.id == you?.id
    let who = yours ? String(localized: "You") : from.login
    return switch event {
    case .joined where between: yours ? String(localized: "You joined with \(text)’s invite") : String(localized: "\(who) joined with your invite")
    case .joined: text.isEmpty ? String(localized: "\(who) joined with a link") : String(localized: "\(who) joined with a link from \(text)")
    case .added: String(localized: "\(who) added \(text.components(separatedBy: ", ").map { $0 == you?.login ? String(localized: "you") : $0 }.joined(separator: ", "))")
    case .removed: String(localized: "\(who) removed \(text)")
    case .renamed: String(localized: "\(who) changed the name to \(text)")
    case .pinned: String(localized: "\(who) pinned a message")
    case .left, nil: String(localized: "\(who) left")
    }
  }
}

extension ChatState {
  /// The conversations between two people; the others are a group's topics.
  private var direct: [ChatConversation] {
    conversations.values.filter { $0.topic == nil }
  }

  func conversation(with person: Int64) -> ChatConversation? {
    direct.first { $0.other?.id == person }
  }

  /// A group's topics: General, then the one written in last.
  func topics(of group: ChatGroup) -> [ChatConversation] {
    let others = conversations.values.filter { $0.topic?.group == group.id && $0.id != group.general }.sorted { $0.lastAt > $1.lastAt }
    return (conversations[group.general].map { [$0] } ?? []) + others
  }

  /// Someone the server told you of, or who's in your conversation or group, which don't say what you share.
  func person(_ id: Int64) -> KnownPerson? {
    let told = [people?.friends ?? [], (people?.incoming ?? []).map(\.person), (people?.outgoing ?? []).map(\.person), people?.blocked ?? []].joined()
    if let known = told.first(where: { $0.github.id == id }) {
      return KnownPerson(github: known.github, shared: known.shared)
    }
    if let found = found?.people.first(where: { $0.github.id == id }) {
      return KnownPerson(github: found.github, shared: found.shared)
    }
    return (groups.values.flatMap(\.people).first { $0.github.id == id }?.github ?? conversation(with: id)?.other).map { KnownPerson(github: $0) }
  }

  /// Why a message is kept from you, by the same rules as the Mac's `hiddenBy`; nil for one you see as it is.
  func kept(_ message: ChatMessage, in conversation: ChatConversation?) -> ChatKept? {
    let from = message.from.id
    guard let people, !message.deleted, message.event == nil, from != conversation?.me?.id else { return nil }
    if let reported = people.reported?.first(where: { $0.message == message.id }) {
      return .reported(reported.standing)
    }
    if conversation?.topic != nil, people.blocked.contains(where: { $0.github.id == from }) {
      return .blocked
    }
    return covers(message.offensive, from: from) ? .offensive : nil
  }

  /// Whether words that may be offensive are covered, coming from this person.
  func covers(_ offensive: Bool?, from person: Int64) -> Bool {
    offensive == true && people?.privacy.cover != false && people?.friends.contains { $0.github.id == person } == false
  }

  /// Whether you can report someone, or that message of theirs: to an admin who isn't them, and once.
  func canReport(_ person: Int64, message: UUID? = nil) -> Bool {
    people?.admins?.contains { $0 != person } == true && people?.reported?.contains { $0.message == message } != true
  }

  /// A chat's last words on one line, in a group with who said them.
  func preview(_ conversation: ChatConversation) -> String {
    guard let last = conversation.messages.last else { return conversation.topic == nil ? "" : String(localized: "No messages yet") }
    if last.event != nil {
      let between = conversation.topic == nil
      return between && last.event == .joined && last.from.id != conversation.me?.id ? ChatMessage.came : last.eventText(you: conversation.me, between: between)
    }
    let words = kept(last, in: conversation)?.words ?? last.words
    return last.from.id == conversation.me?.id ? String(localized: "You: \(words)") : conversation.topic == nil ? words : "\(last.from.login): \(words)"
  }

  /// Message requests, which wait with the friend requests instead of in the list.
  var messageRequests: [ChatConversation] {
    conversations.values.filter { $0.standing.status == .request }.sorted { $0.lastAt > $1.lastAt }
  }

  /// What waits for you: what calls for you in each chat, and each request.
  var waiting: Int {
    conversations.values.reduce(people?.incoming.count ?? 0) { $0 + ($1.standing.status == .request ? 1 : $1.calls) }
  }

  /// The chats a list shows, newest first, by the name typed; a group also goes by its topics' names.
  func list(_ filter: ChatFilter, typed: String) -> [ListedChat] {
    let name = typed.trimmingCharacters(in: .whitespaces)
    let people = filter == .groups ? [] : direct.filter { $0.standing.status != .request }
      .map { ListedChat(conversation: $0, name: $0.other?.login ?? "", latest: $0, preview: preview($0), unread: $0.standing.unread) }
    let grouped = filter == .people ? [] : groups.values.compactMap { group -> ListedChat? in
      let topics = topics(of: group)
      guard let general = topics.first, general.id == group.general else { return nil }
      let latest = topics.filter { !$0.messages.isEmpty }.max { $0.lastAt < $1.lastAt } ?? general
      return ListedChat(conversation: general, name: group.name, group: group, latest: latest, preview: preview(latest), unread: topics.reduce(0) { $0 + $1.calls })
    }
    return (people + grouped).compactMap { chat -> ListedChat? in
      guard filter != .unread || chat.unread > 0 else { return nil }
      if name.isEmpty || chat.name.localizedCaseInsensitiveContains(name) {
        return chat
      }
      guard let topic = chat.group.map(topics)?.first(where: { $0.topic?.name.localizedCaseInsensitiveContains(name) == true }) else { return nil }
      var named = chat
      named.named = topic
      return named
    }
    .sorted { ($0.latest.lastAt, $0.name) > ($1.latest.lastAt, $1.name) }
  }

  /// The chat a message is in: whom it's with, or the group and the topic.
  func place(of conversation: ChatConversation) -> String {
    guard let topic = conversation.topic else { return conversation.other?.login ?? "" }
    return "\(groups[topic.group]?.name ?? String(localized: "Group")) · \(topic.tab)"
  }

  /// Friends you have no chat with yet, by the name typed.
  func friendsWithoutChat(typed: String) -> [ChatPerson] {
    let name = typed.trimmingCharacters(in: .whitespaces)
    return (people?.friends ?? []).filter { friend in
      conversation(with: friend.github.id) == nil && (name.isEmpty || friend.github.login.localizedCaseInsensitiveContains(name))
    }
  }

  /// People here a typed username could mean: the ones the server found, and the ones you know here already, whom it leaves out when
  /// they can't be searched for.
  // ponytail: someone it leaves out counts no shared repositories unless they're a friend or a request.
  func peopleHere(_ login: String) -> [KnownPerson] {
    let found = (found?.people ?? []).map { KnownPerson(github: $0.github, shared: $0.shared, askable: $0.askable) }
    let told = ((people?.friends ?? []) + (people?.incoming ?? []).map(\.person) + (people?.outgoing ?? []).map(\.person))
      .map { KnownPerson(github: $0.github, shared: $0.shared) }
    var seen: Set<Int64> = []
    return (found + told + direct.compactMap(\.other).map { KnownPerson(github: $0) }).filter {
      $0.github.login.localizedCaseInsensitiveContains(login) && seen.insert($0.id).inserted
    }
  }
}

extension ChatStanding.Topic {
  /// What its tab says: the number of the pull request or issue it's about, so more topics fit, or its own words.
  var tab: String {
    ChatLink.topic(name).map { "#\($0.item.number)" } ?? name
  }
}

/// A message, or what happened on GitHub, in the order it's drawn, under the dividers that come before it.
struct ChatRow: Identifiable {
  let id: UUID
  let from: GitHubUser
  let text: String
  let replyTo: UUID?
  let thread: UUID?
  let sentAt: Date
  /// As the server has it; nil while it's on its way.
  let message: ChatMessage?
  let outgoing: ChatOutgoing?
  /// What happened on GitHub at this time, in a message's place.
  var review: ChatReview?
  /// The day changed since the message before.
  var day: String?
  /// The first one you hadn't read as you opened the chat.
  var isNew = false
  /// From the same person soon after their last, so it goes without its head. A thread's first reply keeps it, under the message above.
  var continued = false

  private static let sameBreath: TimeInterval = 5 * 60

  /// Its place on the page, the same each time it's drawn.
  var key: String {
    review?.id ?? id.uuidString
  }

  private var isSaid: Bool {
    review == nil && message?.event == nil
  }

  static func row(_ message: ChatMessage) -> ChatRow {
    ChatRow(id: message.id, from: message.from, text: message.text, replyTo: message.replyTo, thread: message.thread, sentAt: Date(milliseconds: message.sentAt), message: message, outgoing: nil)
  }

  /// `reviews` come in order of time, each before the first message after it.
  static func rows(_ messages: [ChatMessage], reviews: [ChatReview] = [], outbox: [ChatOutgoing], me: GitHubUser, readTo: Int, now: Date = .now) -> [ChatRow] {
    var happened = reviews.map {
      ChatRow(id: UUID(), from: GitHubUser(id: 0, login: $0.verdict.actor), text: "", replyTo: nil, thread: nil, sentAt: $0.verdict.at, message: nil, outgoing: nil, review: $0)
    }[...]
    var rows: [ChatRow] = []
    for message in messages.map(row) {
      let earlier = happened.prefix { $0.sentAt < message.sentAt }
      happened = happened.dropFirst(earlier.count)
      rows += earlier + [message]
    }
    rows += happened + outbox.map { ChatRow(id: $0.id, from: me, text: $0.text, replyTo: $0.replyTo, thread: $0.thread, sentAt: $0.sentAt, message: nil, outgoing: $0) }
    var marked = false
    for index in rows.indices {
      let row = rows[index]
      let before = index > 0 ? rows[index - 1] : nil
      if before.map({ !Calendar.current.isDate($0.sentAt, inSameDayAs: row.sentAt) }) ?? true {
        rows[index].day = ChatTime.day(row.sentAt, now: now)
      }
      if !marked, let message = row.message, message.number > readTo, row.from.id != me.id, message.event == nil {
        rows[index].isNew = true
        marked = true
      }
      if let before, rows[index].day == nil, !rows[index].isNew {
        rows[index].continued = before.from.id == row.from.id && before.thread == row.thread && row.replyTo == nil && row.isSaid && before.isSaid
          && row.sentAt.timeIntervalSince(before.sentAt) < sameBreath
      }
    }
    return rows
  }
}

enum ChatTime {
  private static func daysAgo(_ date: Date, now: Date) -> Int {
    let calendar = Calendar.current
    return calendar.dateComponents([.day], from: calendar.startOfDay(for: date), to: calendar.startOfDay(for: now)).day ?? 0
  }

  private static func dated(_ date: Date, now: Date) -> String {
    let format = Date.FormatStyle.dateTime.month(.abbreviated).day()
    return date.formatted(Calendar.current.isDate(date, equalTo: now, toGranularity: .year) ? format : format.year())
  }

  /// The day a message came, over the first of that day.
  static func day(_ date: Date, now: Date = .now) -> String {
    switch daysAgo(date, now: now) {
    case ...0: String(localized: "Today")
    case 1: String(localized: "Yesterday")
    case ..<7: date.formatted(.dateTime.weekday(.wide))
    default: dated(date, now: now)
    }
  }

  static func clock(_ date: Date) -> String {
    date.formatted(date: .omitted, time: .shortened)
  }

  /// When a chat's last message came: its time today, else its day.
  static func listed(_ date: Date, now: Date = .now) -> String {
    switch daysAgo(date, now: now) {
    case ...0: clock(date)
    case 1: String(localized: "Yesterday")
    case ..<7: date.formatted(.dateTime.weekday(.abbreviated))
    default: dated(date, now: now)
    }
  }
}

enum ChatText {
  private static let marks = [
    (#"^ {0,3}(?:`{3,}|~{3,}).*$"#, " "), (#"!?\[([^\[\]\n]+)\]\([^()\s]*\)"#, "$1"), (#"^[ \t]*(?:#{1,6}|>|[-*+])(?=\s)"#, ""),
    (#"(\*\*|__|~~|(?<!`)`+(?!`))(?=\S)((?:(?!\1)[\s\S])*\S)\1"#, "$2"),
    (#"(?<![\p{L}\p{N}*_])([*_])(?=\S)([^*_\n]*\S)\1(?![\p{L}\p{N}*_])"#, "$2"),
  ].map { (try! NSRegularExpression(pattern: $0, options: .anchorsMatchLines), $1) }

  /// A message on one line without Markdown's marks, in the same rules as the Mac's `wordsOf`. Whatever it holds is read in one pass,
  /// since the screen waits for it.
  // ponytail: the common marks, found by pattern, since the message itself is drawn in full; a real parse once a line reads wrong.
  static func words(_ text: String) -> String {
    let plain = marks.reduce(text) { text, mark in mark.0.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: mark.1) }
    return ChatLink.withNumbers(plain).split(whereSeparator: \.isWhitespace).joined(separator: " ")
  }

  static func inCommon(_ shared: Int) -> String {
    switch shared {
    case 0: String(localized: "No repositories in common")
    case 1: String(localized: "1 repository in common")
    default: String(localized: "\(shared) repositories in common")
    }
  }

  static func people(_ count: Int) -> String {
    count == 1 ? String(localized: "1 person") : String(localized: "\(count) people")
  }

  /// Without what a paste may carry that the server turns away: control characters, but line breaks and tabs.
  static func cleaned(_ text: String) -> String {
    String(String.UnicodeScalarView(text.unicodeScalars.filter { $0 == "\n" || $0 == "\t" || $0.properties.generalCategory != .control }))
      .trimmingCharacters(in: .whitespacesAndNewlines)
  }

  /// A GitHub username, as typed or from a profile's address.
  static func login(_ typed: String) -> String? {
    typed.trimmingCharacters(in: .whitespaces).wholeMatch(of: /(?:(?:https?:\/\/)?(?:www\.)?github\.com\/)?@?([a-z0-9][a-z0-9-]{0,38})\/?/.ignoresCase())
      .map { String($0.1) }
  }

  /// A group's link, as an admin copies it, and the code in one.
  static func groupLink(_ code: String) -> URL? {
    URL(string: "shifting://group/\(code)")
  }

  static func joinCode(_ text: String) -> String? {
    text.firstMatch(of: /shifting:\/\/group\/([A-Za-z0-9_-]{22})(?![A-Za-z0-9_-])/.ignoresCase()).map { String($0.1) }
  }
}
