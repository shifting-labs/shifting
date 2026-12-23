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
import ShiftingSync
import SwiftUI

/// Finds a chat, a friend or a message by its words. What was found stays behind a chat opened from it.
struct ChatFindAll: View {
  @Environment(Chats.self) private var chats
  @Environment(Shell.self) private var shell
  let close: () -> Void
  @State private var typed = ""

  var body: some View {
    let state = chats.state
    let query = ChatFind.query(typed)
    let listed = state.list(.all, typed: query)
    let friends = query.isEmpty ? [] : state.friendsWithoutChat(typed: query)
    ScrollView {
      VStack(alignment: .leading, spacing: 0) {
        if !listed.isEmpty {
          ChatListLabel(query.isEmpty ? "Recent" : "Chats")
          ForEach(listed) { chat in
            Button { shell.push(ChatsRoute.chat(chat.named?.id ?? chat.id)) } label: { ChatListRow(chat: chat, query: query) }.buttonStyle(.plain)
          }
        }
        if !friends.isEmpty {
          ChatListLabel("Friends")
          ForEach(friends, id: \.github.id) { friend in
            Button { shell.push(ChatsRoute.person(friend.github.id)) } label: {
              ChatListRow(name: friend.github.login, preview: ChatText.inCommon(friend.shared), query: query) { Avatar(repository: "", login: friend.github.login, size: 36) }
            }
            .buttonStyle(.plain)
          }
        }
        if !state.hits(query, within: nil).hits.isEmpty {
          ChatListLabel("Messages")
        }
        ChatHits(query: query, none: listed.isEmpty && friends.isEmpty ? String(localized: "No chat or message has these words.") : nil) { hit, conversation in
          let from = hit.message.from
          let who = from.id == conversation.me?.id ? String(localized: "You: ") : conversation.topic == nil ? "" : "\(from.login): "
          let words = state.kept(hit.message, in: conversation)?.words ?? who + ChatFind.excerpt(hit.message, query, lead: 20)
          Button {
            chats.jump = ChatJump(hit, query: query)
            shell.push(ChatsRoute.chat(conversation.id))
          } label: {
            ChatListRow(name: state.place(of: conversation), preview: words, query: query, time: ChatTime.listed(Date(milliseconds: hit.message.sentAt))) {
              Avatar(repository: "", login: conversation.topic == nil ? conversation.other?.login ?? from.login : from.login, size: 36)
            }
          }
          .buttonStyle(.plain)
        }
      }
      .padding(.horizontal, 16).padding(.bottom, 16)
    }
    .scrollDismissesKeyboard(.immediately)
    .safeAreaInset(edge: .top, spacing: 0) { ChatFindBar(text: $typed, prompt: String(localized: "Search chats and messages"), cancel: close) }
  }
}

/// Finds a message in a chat, or in all of a group's topics. What was looked for here last is there again.
struct ChatFindPage: View {
  @Environment(Chats.self) private var chats
  @Environment(Shell.self) private var shell
  @Environment(\.dismiss) private var dismiss
  let id: UUID
  @State private var typed: String?

  var body: some View {
    let last = chats.state.searchedWithin.flatMap { $0.within == id ? $0.query : nil } ?? ""
    let query = ChatFind.query(typed ?? last)
    ScrollView {
      ChatHits(query: query, within: id, none: String(localized: "No message has these words.")) { hit, conversation in
        Button {
          chats.jump = ChatJump(hit, query: query)
          // A group's search is over its details.
          shell.back(conversation.topic == nil ? 1 : 2)
        } label: {
          ChatHitRow(message: hit.message, text: chats.state.kept(hit.message, in: conversation)?.words ?? ChatFind.excerpt(hit.message, query, lead: 60), query: query, under: conversation.topic.map { String(localized: "In \($0.tab)") })
        }
        .buttonStyle(.plain)
      }
      .padding(.horizontal, 16).padding(.bottom, 16)
    }
    .scrollDismissesKeyboard(.immediately)
    .safeAreaInset(edge: .top, spacing: 0) {
      ChatFindBar(text: Binding(get: { typed ?? last }, set: { typed = $0 }), prompt: chats.state.groups[id] == nil ? String(localized: "Search this chat") : String(localized: "Search this group")) { dismiss() }
    }
    .background(Slate.background)
    .toolbar(.hidden, for: .navigationBar)
  }
}

/// Everything pinned in a chat or a topic, the last pinned first. A tap goes to it.
struct ChatPinsPage: View {
  @Environment(Chats.self) private var chats
  @Environment(\.dismiss) private var dismiss
  let id: UUID

  var body: some View {
    let conversation = chats.state.conversations[id]
    let pins = conversation?.pins ?? []
    VStack(spacing: 0) {
      ChatHeader(title: String(localized: "Pinned messages"), subtitle: conversation.map(chats.state.place)) {}
      ScrollView {
        LazyVStack(alignment: .leading, spacing: 0) {
          ForEach(pins, id: \.message.id) { pin in
            Button {
              chats.jump = ChatJump(conversation: id, to: pin.message)
              dismiss()
            } label: {
              ChatHitRow(message: pin.message, text: chats.state.kept(pin.message, in: conversation)?.words ?? pin.message.words,
                         under: pin.by.id == conversation?.me?.id ? String(localized: "Pinned by you") : String(localized: "Pinned by \(pin.by.login)"))
            }
            .buttonStyle(.plain)
          }
          if pins.isEmpty {
            ChatNone("Nothing is pinned here. Hold a message to pin it for everyone in this chat.")
          }
        }
        .padding(.horizontal, 16).padding(.vertical, 4)
      }
    }
    .background(Slate.background)
    .toolbar(.hidden, for: .navigationBar)
  }
}

/// The box a search is typed in, over what it finds, and the way out.
private struct ChatFindBar: View {
  @Binding var text: String
  let prompt: String
  let cancel: () -> Void
  @FocusState private var focused: Bool

  var body: some View {
    HStack(spacing: 12) {
      HStack(spacing: 8) {
        DesignIcon("search", size: 16).foregroundStyle(Slate.mutedForeground)
        TextField(prompt, text: $text, prompt: Text(prompt).foregroundStyle(Slate.mutedForeground))
          .slateText(.muted).foregroundStyle(Slate.foreground).submitLabel(.search).autocorrectionDisabled().textInputAutocapitalization(.never).focused($focused)
        if !text.isEmpty {
          Button {
            text = ""
            focused = true
          } label: { DesignIcon("x", size: 16).foregroundStyle(Slate.foreground).frame(width: 40, height: 40).contentShape(Rectangle()) }
            .buttonStyle(.plain).accessibilityLabel("Clear")
        }
      }
      .padding(.leading, 12).frame(minHeight: 40).background(Slate.muted, in: RoundedRectangle(cornerRadius: 10))
      Button(action: cancel) { Text("Cancel").slateText(.p).foregroundStyle(Slate.foreground).frame(minHeight: 44).contentShape(Rectangle()) }.buttonStyle(.plain)
    }
    .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    .padding(.horizontal, 16).padding(.top, -Slate.headerLift).padding(.bottom, 4)
    .background(Slate.background)
    // Back from a chat, what was found is what matters, not the keyboard.
    .onAppear { focused = text.isEmpty }
  }
}

/// The messages with these words, newest first; reaching the last one brings the ones before it.
private struct ChatHits<Row: View>: View {
  @Environment(Chats.self) private var chats
  let query: String
  var within: UUID?
  /// Said when there are none; nil when something else was found.
  var none: String?
  @ViewBuilder var row: (ChatHit, ChatConversation) -> Row

  private struct Ask: Equatable {
    let query: String
    let connected: Bool
  }

  var body: some View {
    let state = chats.state
    let found = state.hits(query, within: within)
    let connected = state.link == .connected && !state.catching
    LazyVStack(alignment: .leading, spacing: 0) {
      ForEach(found.hits, id: \.message.id) { hit in
        if let conversation = state.conversations[hit.conversation] {
          row(hit, conversation)
        }
      }
      if let next = found.next {
        Color.clear.frame(height: 1).id(next).onAppear { chats.search(query, within: within, page: next) }
      }
      if found.hits.isEmpty, !query.isEmpty {
        if !connected {
          ChatWaiting()
        } else if !found.waiting, let none {
          ChatNone(none)
        }
      }
    }
    .task(id: Ask(query: query, connected: connected)) {
      guard connected, found.waiting else { return }
      // Once the typing stops for a moment.
      try? await Task.sleep(for: .milliseconds(200))
      if !Task.isCancelled {
        chats.search(query, within: within)
      }
    }
  }
}

/// A message out of its place: who said it and when, its first lines, and one more thing about it.
private struct ChatHitRow: View {
  let message: ChatMessage
  let text: String
  var query: String?
  var under: String?

  var body: some View {
    HStack(alignment: .top, spacing: 12) {
      Avatar(repository: "", login: message.from.login, size: 24)
      VStack(alignment: .leading, spacing: 0) {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
          Text(message.from.login).slateText(.ui).foregroundStyle(Slate.foreground).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
          Text(ChatTime.listed(Date(milliseconds: message.sentAt))).slateCaption().fixedSize()
        }
        ChatMarked(text: text, query: query).slateText(.muted).foregroundStyle(Slate.mutedForeground).lineLimit(3)
        if let under {
          Text(under).slateCaption().lineLimit(1).padding(.top, 4)
        }
      }
      .multilineTextAlignment(.leading)
    }
    .padding(.vertical, 8).contentShape(Rectangle())
    .accessibilityElement(children: .combine)
  }
}

/// Words with those of a search marked.
struct ChatMarked: View {
  let text: String
  var query: String?

  var body: some View {
    let words = AttributedString(text)
    TaggedText(text: query.map { ChatFind.marked(words, $0) } ?? words, tags: nil)
  }
}

/// Why a list is empty.
struct ChatNone: View {
  let text: String

  init(_ text: String) {
    self.text = text
  }

  var body: some View {
    Text(text).slateText(.muted).foregroundStyle(Slate.mutedForeground).multilineTextAlignment(.center).frame(maxWidth: .infinity).padding(.top, 24)
  }
}

/// The name of a part of a list of chats.
struct ChatListLabel: View {
  let text: LocalizedStringKey

  init(_ text: LocalizedStringKey) {
    self.text = text
  }

  var body: some View {
    Text(text).slateText(.caption).foregroundStyle(Slate.mutedForeground).padding(.top, 12).padding(.bottom, 4).accessibilityAddTraits(.isHeader)
  }
}
