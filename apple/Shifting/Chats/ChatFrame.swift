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

// Chat as the Remote server speaks it (remote/protocol's ChatFrame): what it says, and what this iPhone asks of it.

enum ChatWho: String, Codable, CaseIterable {
  case friends, shared, anyone
}

/// Who may message a person, who may ask to be their friend, whether a search finds them, whether others see what they've read, and
/// whether offensive messages from people who aren't their friends are covered.
struct ChatPrivacy: Codable, Equatable {
  var messages: ChatWho
  var requests: ChatWho
  var findable: Bool
  var receipts: Bool
  var cover: Bool?
}

/// Direct messages; what reaches you in a group by naming or answering you, or in a thread you're in; every other message of groups
/// you didn't mute; and whether a notification shows the words.
struct ChatNotifications: Codable, Equatable {
  var direct: Bool
  var mentions: Bool
  var groups: Bool
  var showText: Bool
}

/// Someone here, and how many repositories you share.
struct ChatPerson: Codable, Equatable {
  let github: GitHubUser
  let shared: Int
}

struct ChatRequest: Codable, Equatable, Identifiable {
  let id: UUID
  let person: ChatPerson
  var note: String?
  let askedAt: Int64
  /// Its note may be.
  var offensive: Bool?
}

enum ChatReason: String, Codable, CaseIterable {
  case spam, insult, sexual, other
}

/// A message you reported that's still there: an admin hasn't looked yet, left it, or suspended who wrote it.
struct ChatReported: Codable, Equatable {
  enum Standing: String, Codable {
    case waiting, left, suspended
  }

  let message: UUID
  let standing: Standing
}

struct ChatMatch: Codable, Equatable {
  let github: GitHubUser
  let shared: Int
  /// Whether a friend request would reach them.
  let askable: Bool
}

struct ChatPeople: Codable, Equatable {
  var privacy: ChatPrivacy
  var notifications: ChatNotifications
  var friends: [ChatPerson]
  var incoming: [ChatRequest]
  var outgoing: [ChatRequest]
  var blocked: [ChatPerson]
  /// The GitHub user IDs of the server's admins, who judge what's reported, and where to email them.
  var admins: [Int64]?
  var contact: String?
  var reported: [ChatReported]?
}

/// A message as it stands: its place in the conversation, and the conversation's change that last touched it.
struct ChatMessage: Codable, Equatable, Identifiable {
  /// What its own thread holds, with whoever wrote the latest, last first.
  struct Replies: Codable, Equatable {
    let count: Int
    let lastNumber: Int
    let lastAt: Int64
    let people: [GitHubUser]
  }

  struct Reaction: Codable, Equatable {
    let emoji: String
    let people: [GitHubUser]
  }

  /// What `from` did in the chat instead of saying something: `text` is whose link they joined by, whom they added or removed, or the
  /// new name, and `replyTo` the message they pinned.
  enum Event: String, Codable {
    case joined, added, left, removed, renamed, pinned
  }

  let id: UUID
  let number: Int
  let change: Int
  let from: GitHubUser
  let text: String
  /// Its words may be.
  var offensive: Bool?
  var replyTo: UUID?
  /// The message whose thread it's in.
  var thread: UUID?
  var replies: Replies?
  /// The GitHub user IDs of whom it names or answers, or who's in its thread.
  var reaches: [Int64] = []
  /// The review comment on GitHub its sender posted it as, too.
  var posted: String?
  var event: Event?
  let sentAt: Int64
  var editedAt: Int64?
  var deleted = false
  var reactions: [Reaction] = []
}

/// Where a conversation stands. You come first of its members; the other's `read` is left out while they don't show it. A group's
/// topic names only you.
struct ChatStanding: Codable, Equatable {
  enum Status: String, Codable {
    case open, request, waiting, hidden
  }

  struct Member: Codable, Equatable {
    let github: GitHubUser
    var read: Int?
  }

  struct Topic: Codable, Equatable {
    let group: UUID
    let name: String
    /// The number of its last message, in a thread or not.
    let last: Int
  }

  let id: UUID
  let status: Status
  let members: [Member]
  var topic: Topic?
  let unread: Int
  /// The unread messages that reach you, which `unread` counts too.
  let mentions: Int
  let muted: Bool
  /// At the top of this person's own list.
  var pinned = false
}

/// A group you're in, with everyone in it, first come first. An admin also sees until when its link works, and for how many more people.
struct ChatGroup: Codable, Equatable, Identifiable {
  struct Member: Codable, Equatable {
    let github: GitHubUser
    let admin: Bool
  }

  struct Link: Codable, Equatable {
    let from: GitHubUser
    let expiresAt: Int64
    var uses: Int?
  }

  let id: UUID
  let name: String
  let general: UUID
  let people: [Member]
  let muted: Bool
  var pinned = false
  var link: Link?
}

/// The group behind a link, and which of the people in it are your friends.
struct ChatInvite: Codable, Equatable {
  let group: UUID
  let name: String
  let people: Int
  let friends: [GitHubUser]
  let admins: [GitHubUser]
  let from: GitHubUser
  let expiresAt: Int64
  let joined: Bool
}

/// Messages of a conversation: news, or with `before` the page this iPhone asked for, which ends before that number, of `thread` when
/// it names one. A `gap` says what was held before them no longer meets them.
struct ChatPage: Codable, Equatable {
  let conversation: UUID
  var thread: UUID?
  let messages: [ChatMessage]
  let gap: Bool
  var before: Int?
}

/// What's pinned in a conversation for everyone in it, the last pinned first.
struct ChatPins: Codable, Equatable {
  struct Pin: Codable, Equatable {
    let message: ChatMessage
    let by: GitHubUser
    let at: Int64
  }

  let conversation: UUID
  let pins: [Pin]
}

/// A message a search found; `under` is the number of the one whose thread it's in.
struct ChatHit: Codable, Equatable {
  let conversation: UUID
  let message: ChatMessage
  var under: Int?
}

/// A page of the messages that hold every word of `query`, newest first, in every chat or `within` one conversation or group.
struct ChatSearched: Codable, Equatable {
  let query: String
  var within: UUID?
  let page: Int
  var hits: [ChatHit]
  let more: Bool

  private enum CodingKeys: String, CodingKey {
    case query, within = "in", page, hits, more
  }
}

struct ChatFound: Codable, Equatable {
  let query: String
  let people: [ChatMatch]
}

/// The last link looked at; no invite where it doesn't work.
struct ChatLooked: Codable, Equatable {
  let code: String
  var invite: ChatInvite?
}

/// A link made here, whose code the server doesn't tell again.
struct ChatLinked: Codable, Equatable {
  let group: UUID
  let code: String
}

/// What the server says.
enum ChatFrame: Decodable, Equatable {
  case found(ChatFound)
  case state(ChatPeople)
  case conversation(ChatStanding)
  case messages(ChatPage)
  case caughtUp
  case group(ChatGroup)
  case gone(UUID)
  case linked(ChatLinked)
  case looked(ChatLooked)
  case pins(ChatPins)
  case searched(ChatSearched)

  private enum Key: CodingKey {
    case kind, group
  }

  init(from decoder: any Decoder) throws {
    let values = try decoder.container(keyedBy: Key.self)
    switch try values.decode(String.self, forKey: .kind) {
    case "found": self = try .found(ChatFound(from: decoder))
    case "state": self = try .state(ChatPeople(from: decoder))
    case "conversation": self = try .conversation(ChatStanding(from: decoder))
    case "messages": self = try .messages(ChatPage(from: decoder))
    case "caughtUp": self = .caughtUp
    case "group": self = try .group(ChatGroup(from: decoder))
    case "gone": self = try .gone(values.decode(UUID.self, forKey: .group))
    case "linked": self = try .linked(ChatLinked(from: decoder))
    case "looked": self = try .looked(ChatLooked(from: decoder))
    case "pins": self = try .pins(ChatPins(from: decoder))
    case "searched": self = try .searched(ChatSearched(from: decoder))
    case let kind: throw DecodingError.dataCorruptedError(forKey: .kind, in: values, debugDescription: "Chat doesn’t know \(kind)")
    }
  }

  private struct Carried: Decodable {
    let frame: ChatFrame
  }

  /// A frame as the server wrote it, a line of JSON; nil for one this version doesn't read.
  static func read(_ line: Data) -> ChatFrame? {
    try? JSONDecoder().decode(Carried.self, from: line).frame
  }
}

/// What this iPhone asks of the server; each change comes back to every device of the person as a frame.
enum ChatAction: Equatable {
  case catchUp([(conversation: UUID, change: Int)])
  case settings(ChatPrivacy, ChatNotifications)
  case find(String)
  case ask(Int64, note: String?)
  case answer(UUID, accept: Bool)
  case cancel(UUID)
  case unfriend(Int64), block(Int64), unblock(Int64)
  /// A message, or without one a person, to the server's admins; `block` blocks them too.
  case report(GitHubUser, message: UUID?, ChatReason, note: String?, block: Bool)
  case send(ChatOutgoing)
  case edit(UUID, String)
  case delete(UUID)
  case react(UUID, String, on: Bool)
  case read(UUID, number: Int)
  /// A direct conversation, or a whole group by its ID.
  case mute(UUID, Bool), pinChat(UUID, Bool)
  /// A message, for everyone in its conversation.
  case pin(UUID, Bool)
  /// In every chat, or within one conversation or group.
  case search(String, within: UUID?, page: Int)
  case accept(UUID), hide(UUID)
  case older(UUID, thread: UUID?, before: Int)
  /// Your message in a thread also went to GitHub, as this review comment.
  case posted(UUID, String)
  case newGroup(UUID, name: String, people: [Int64])
  case newTopic(UUID, group: UUID, name: String)
  /// A group, or one of its topics.
  case rename(UUID, String)
  case addPeople(UUID, [Int64])
  /// Yourself, to leave.
  case removePerson(UUID, Int64)
  case admin(UUID, Int64, on: Bool)
  case link(UUID, days: Int, uses: Int?)
  case unlink(UUID)
  case look(String), join(String)

  static func == (one: ChatAction, other: ChatAction) -> Bool {
    one.line == other.line
  }

  /// The frame as the server reads it, one line of JSON.
  var line: String {
    let frame = frame.compactMapValues(\.self)
    let data = try? JSONSerialization.data(withJSONObject: ["type": "chat", "frame": frame], options: [.sortedKeys, .withoutEscapingSlashes])
    return data.map { String(decoding: $0, as: UTF8.self) } ?? ""
  }

  /// Without what an older server didn't say, which it would refuse.
  private func said(_ privacy: ChatPrivacy) -> [String: Any] {
    var said: [String: Any] = ["messages": privacy.messages.rawValue, "requests": privacy.requests.rawValue, "findable": privacy.findable, "receipts": privacy.receipts]
    said["cover"] = privacy.cover
    return said
  }

  private var frame: [String: Any?] {
    switch self {
    case let .catchUp(seen): ["kind": "catchUp", "seen": seen.map { ["conversation": $0.conversation.uuidString, "change": $0.change] }]
    case let .settings(privacy, notifications):
      ["kind": "settings", "privacy": said(privacy),
       "notifications": ["direct": notifications.direct, "mentions": notifications.mentions, "groups": notifications.groups, "showText": notifications.showText]]
    case let .find(query): ["kind": "find", "query": query]
    case let .ask(person, note): ["kind": "ask", "githubID": person, "note": note]
    case let .answer(request, accept): ["kind": "answer", "request": request.uuidString, "choice": accept ? "accept" : "decline"]
    case let .cancel(request): ["kind": "cancel", "request": request.uuidString]
    case let .unfriend(person): ["kind": "unfriend", "githubID": person]
    case let .block(person): ["kind": "block", "githubID": person]
    case let .unblock(person): ["kind": "unblock", "githubID": person]
    case let .report(person, message, reason, note, block):
      ["kind": "report", "message": message?.uuidString, "githubID": message == nil ? person.id : nil, "reason": reason.rawValue, "note": note, "block": block]
    case let .send(message):
      ["kind": "send", "id": message.id.uuidString, "conversation": message.conversation?.uuidString, "githubID": message.person, "text": message.text,
       "replyTo": message.replyTo?.uuidString, "thread": message.thread?.uuidString]
    case let .edit(id, text): ["kind": "edit", "id": id.uuidString, "text": text]
    case let .delete(id): ["kind": "delete", "id": id.uuidString]
    case let .react(id, emoji, on): ["kind": "react", "id": id.uuidString, "emoji": emoji, "on": on]
    case let .read(conversation, number): ["kind": "read", "conversation": conversation.uuidString, "number": number]
    case let .mute(conversation, muted): ["kind": "mute", "conversation": conversation.uuidString, "muted": muted]
    case let .pinChat(conversation, pinned): ["kind": "pinChat", "conversation": conversation.uuidString, "pinned": pinned]
    case let .pin(id, pinned): ["kind": "pin", "id": id.uuidString, "pinned": pinned]
    case let .search(query, within, page): ["kind": "search", "query": query, "in": within?.uuidString, "page": page]
    case let .accept(conversation): ["kind": "accept", "conversation": conversation.uuidString]
    case let .hide(conversation): ["kind": "hide", "conversation": conversation.uuidString]
    case let .older(conversation, thread, before): ["kind": "older", "conversation": conversation.uuidString, "thread": thread?.uuidString, "before": before]
    case let .posted(id, url): ["kind": "posted", "id": id.uuidString, "url": url]
    case let .newGroup(id, name, people): ["kind": "newGroup", "id": id.uuidString, "name": name, "githubIDs": people]
    case let .newTopic(id, group, name): ["kind": "newTopic", "id": id.uuidString, "group": group.uuidString, "name": name]
    case let .rename(id, name): ["kind": "rename", "id": id.uuidString, "name": name]
    case let .addPeople(group, people): ["kind": "addPeople", "group": group.uuidString, "githubIDs": people]
    case let .removePerson(group, person): ["kind": "removePerson", "group": group.uuidString, "githubID": person]
    case let .admin(group, person, on): ["kind": "admin", "group": group.uuidString, "githubID": person, "on": on]
    case let .link(group, days, uses): ["kind": "link", "group": group.uuidString, "days": days, "uses": uses]
    case let .unlink(group): ["kind": "unlink", "group": group.uuidString]
    case let .look(code): ["kind": "look", "code": code]
    case let .join(code): ["kind": "join", "code": code]
    }
  }
}

/// What the server holds a person to.
enum ChatLimits {
  static let text = 8000
  static let note = 280
  static let name = 100
  /// In a group.
  static let people = 200
  static let page = 50
  /// In one conversation.
  static let pins = 50
  static let search = 100
  /// Messages in no thread come after every one asked for from here: the highest whole number JSON holds everywhere.
  static let newest = 9_007_199_254_740_991
}
