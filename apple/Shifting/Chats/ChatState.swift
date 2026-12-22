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

/// Words of yours the server hasn't sent back yet, to a conversation or to a person you have none with; `unsent` once it should have.
struct ChatOutgoing: Equatable, Identifiable {
  var id = UUID()
  var conversation: UUID?
  var person: Int64?
  let text: String
  var replyTo: UUID?
  var thread: UUID?
  var sentAt = Date.now
  var unsent = false
}

struct ChatThread: Equatable {
  var messages: [ChatMessage] = []
  /// It starts with the first message held.
  var whole = false
  var loading = false
}

struct ChatConversation: Equatable, Identifiable {
  var standing: ChatStanding
  /// In order; older ones wait on the server until they're asked for. What's in a thread is left out.
  var log = ChatThread()
  /// The threads opened here, by the message each is under.
  var threads: [UUID: ChatThread] = [:]
  /// The highest message number heard, in a thread or not.
  var latest = 0
  /// Every change up to here is held, so a catch-up asks for what's after it.
  var change = 0
  /// The latest change heard, which may come before earlier ones while catching up.
  var heard = 0
  /// The server listed it since this run started.
  var listed = true

  var id: UUID {
    standing.id
  }

  var messages: [ChatMessage] {
    log.messages
  }

  var topic: ChatStanding.Topic? {
    standing.topic
  }

  var me: GitHubUser? {
    standing.members.first?.github
  }
}

/// What this iPhone keeps of its chats, in memory: it starts from the server each time the app does, and catches up after each
/// connection. The Mac's `chat.ts` keeps the same by the same rules.
struct ChatState: Equatable {
  /// Where chat stands: off, not connected, connected, or on a server that has no chat.
  enum Link: Equatable {
    case off, connecting, connected, unsupported
  }

  var link = Link.off
  /// Until the first run's frames are all in.
  var catching = false
  /// It caught up once since chat came on.
  var caughtUp = false
  /// Nil until the server says; it never does to someone without a GitHub username on their account.
  var people: ChatPeople?
  var conversations: [UUID: ChatConversation] = [:]
  var groups: [UUID: ChatGroup] = [:]
  /// The groups the server listed since this run started.
  var listedGroups: Set<UUID> = []
  var outbox: [ChatOutgoing] = []
  var found: ChatFound?
  var looked: ChatLooked?
  var linked: ChatLinked?

  /// Each connection starts a run, after which the server says what was missed. A thread whose page the last one didn't bring is
  /// asked for again.
  mutating func startRun() {
    catching = true
    listedGroups = []
    for id in conversations.keys {
      conversations[id]?.listed = false
      conversations[id]?.log.loading = false
      let waiting = conversations[id]?.threads.filter(\.value.loading).keys ?? [:].keys
      waiting.forEach { conversations[id]?.threads[$0] = nil }
    }
  }

  mutating func apply(_ frame: ChatFrame) {
    switch frame {
    case let .state(people): self.people = people
    case let .found(found): self.found = found
    case let .looked(looked): self.looked = looked
    case let .linked(linked): self.linked = linked
    case let .conversation(standing):
      guard standing.status != .hidden else {
        conversations[standing.id] = nil
        return
      }
      conversations[standing.id, default: ChatConversation(standing: standing)].standing = standing
      conversations[standing.id]?.listed = true
    case let .messages(page):
      outbox.removeAll { waiting in page.messages.contains { $0.id == waiting.id } }
      conversations[page.conversation]?.receive(page, catching: catching)
    case let .group(group):
      groups[group.id] = group
      listedGroups.insert(group.id)
    case let .gone(group):
      groups[group] = nil
      conversations = conversations.filter { $0.value.topic?.group != group }
    case .caughtUp:
      catching = false
      caughtUp = true
      groups = groups.filter { listedGroups.contains($0.key) }
      conversations = conversations.filter(\.value.listed).mapValues { held in
        var held = held
        held.change = held.heard
        held.latest = max(held.latest, held.topic?.last ?? 0)
        return held
      }
    }
  }

  /// The page before the first message held is on its way; for a thread not opened yet, its newest.
  mutating func load(_ conversation: UUID, thread: UUID?) {
    if let thread {
      conversations[conversation]?.threads[thread, default: ChatThread()].loading = true
    } else {
      conversations[conversation]?.log.loading = true
    }
  }
}

private extension ChatConversation {
  /// The older page this iPhone asked for, or news. A page says nothing about what was heard, since it can hold changes whose news
  /// never came or is still on its way. News of a message older than the first held is left out, since the ones between aren't held;
  /// its page comes as it stands then.
  mutating func receive(_ page: ChatPage, catching: Bool) {
    if page.older {
      if let thread = page.thread {
        threads[thread]?.add(page: page.messages)
      } else {
        log.add(page: page.messages)
      }
      return
    }
    heard = page.messages.reduce(heard) { max($0, $1.change) }
    if !catching {
      change = heard
    }
    latest = page.messages.reduce(latest) { max($0, $1.number) }
    let news = page.messages.filter { $0.thread == nil }
    guard !page.gap else {
      threads = [:]
      let first = news.first?.number ?? 0
      log.messages.removeAll { $0.number < first }
      log.merge(news)
      log.whole = news.count < ChatLimits.page
      return
    }
    log.merge(news.filter { [first = log.messages.first?.number ?? 0] in $0.number >= first })
    // The rest of a thread is asked for as it opens.
    for (id, thread) in threads {
      let first = thread.messages.first?.number ?? 0
      threads[id]?.merge(page.messages.filter { $0.thread == id && (thread.loading || $0.number >= first) })
    }
  }
}

private extension ChatThread {
  mutating func add(page: [ChatMessage]) {
    merge(page)
    whole = page.count < ChatLimits.page
    loading = false
  }

  /// Each message once, as its latest change left it, by its number; numbers may skip.
  mutating func merge(_ news: [ChatMessage]) {
    guard !news.isEmpty else { return }
    var held = Dictionary(messages.map { ($0.id, $0) }) { $1 }
    for message in news where held[message.id]?.change ?? 0 <= message.change {
      held[message.id] = message
    }
    messages = held.values.sorted { $0.number < $1.number }
  }
}
