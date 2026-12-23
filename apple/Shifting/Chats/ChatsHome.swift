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

/// Your chats, newest first, with the requests on top; before chat is on, what it is and one button.
struct ChatsHome: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Chats.self) private var chats
  @Environment(Shell.self) private var shell
  @Environment(Overlays.self) private var overlays
  @State private var filter = ChatFilter.all
  @State private var finding = false

  var body: some View {
    let state = chats.state
    // What the Macs name, known from the app's start; the connection's own address comes seconds later and outlives the last Mac.
    let hasServer = chats.isSample || !sync.serverAddresses.isEmpty && !chats.hasNoChat
    let listed = chats.isOn && hasServer && ![.unsupported, .suspended].contains(state.link) && !chats.isUnnamed
    Group {
      if finding, listed {
        ChatFindAll { withAnimation(.easeOut(duration: 0.2)) { finding = false } }.transition(.opacity)
      } else {
        home(state, hasServer: hasServer, listed: listed).transition(.opacity)
      }
    }
    .safeAreaInset(edge: .bottom, spacing: 0) { AreaDockBar(area: .chats, backdrop: Slate.background) {} }
    .environment(\.quietSections, true)
    .background(Slate.background)
    .toolbar(.hidden, for: .navigationBar)
    // One still on its way to a message further back would go there the next time its chat opens.
    .onAppear { chats.jump = nil }
  }

  private func home(_ state: ChatState, hasServer: Bool, listed: Bool) -> some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 16) {
        VStack(alignment: .leading, spacing: 4) {
          Text("Chats").slateText(.h2).foregroundStyle(Slate.foreground).accessibilityAddTraits(.isHeader)
          if listed, state.link == .connecting, state.people != nil {
            Text("Connecting…").slateCaption()
          }
        }
        if !hasServer {
          SlateEmpty(icon: "server", title: String(localized: "Chat runs on your team’s or company’s own server")) {
            Text("Message the people you work with on GitHub. Join the server on your Mac, in Settings › Remote server, with an invite from its admin. This iPhone then uses it too.")
              .slateText(.muted).foregroundStyle(Slate.mutedForeground).multilineTextAlignment(.center)
          }
        } else if !chats.isOn {
          TurnOnChat(host: chats.host ?? sync.serverAddresses.values.map(\.host).min() ?? "")
        } else if state.link == .unsupported {
          SlateEmpty(icon: "server", title: String(localized: "Your server is too old for chat")) {
            Text("Its admin updates it to the latest version.").slateText(.muted).foregroundStyle(Slate.mutedForeground)
          }
        } else if state.link == .suspended {
          SlateEmpty(icon: "circle-slash", title: String(localized: "An admin suspended your account")) {
            if let contact = state.people?.contact {
              Text("If that’s a mistake, write to \(contact).").slateText(.muted).foregroundStyle(Slate.mutedForeground).multilineTextAlignment(.center)
            }
          }
        } else if chats.isUnnamed {
          SlateEmpty(icon: "at-sign", title: String(localized: "Chat needs your GitHub username")) {
            Text(chats.connectsOnMac ? String(localized: "Open Chats on your Mac and connect GitHub there.") : String(localized: "Ask an admin of \(chats.host ?? "") to add it."))
              .slateText(.muted).foregroundStyle(Slate.mutedForeground).multilineTextAlignment(.center)
          }
        } else if state.people == nil {
          ChatWaiting()
        } else {
          list(state)
        }
      }
      .padding(.horizontal, 16).padding(.bottom, 16)
    }
    .foldsAreas(shell)
    .areaBar(background: Slate.background) {
      // As tall as every home's `TopBar`, which holds one button at each side.
      HStack(spacing: 0) {
        if listed {
          SlateIconButton(icon: "user-plus", label: String(localized: "Add a friend")) { shell.push(ChatsRoute.add) }
          SlateIconButton(icon: "square-pen", label: String(localized: "New chat")) { overlays.sheet { NewChatSheet() } }
        }
      }
      .frame(maxWidth: .infinity, minHeight: 45, alignment: .trailing)
      .padding(.horizontal, 12).padding(.top, -Slate.headerLift).padding(.bottom, 4)
    }
  }

  private func list(_ state: ChatState) -> some View {
    let listed = state.list(filter, typed: "")
    let pinned = listed.filter(\.pinned)
    let requests = (state.people?.incoming ?? []).map(\.person.github.login) + state.messageRequests.compactMap { $0.other?.login }
    return VStack(alignment: .leading, spacing: 12) {
      Button { withAnimation(.easeOut(duration: 0.2)) { finding = true } } label: {
        HStack(spacing: 8) {
          DesignIcon("search", size: 16)
          Text("Search chats and messages").slateText(.muted)
        }
        .foregroundStyle(Slate.mutedForeground).padding(.horizontal, 12).slateField().contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      SlateSegments(options: ChatFilter.allCases.map { ($0, $0.label) }, picked: $filter)
      VStack(alignment: .leading, spacing: 0) {
        if !requests.isEmpty {
          Button { shell.push(ChatsRoute.requests) } label: {
            ChatListRow(name: state.people?.incoming.count == requests.count ? String(localized: "Friend requests") : String(localized: "Requests"),
                        preview: requests.count > 2 ? String(localized: "\(requests.prefix(2).joined(separator: ", ")) and \(requests.count - 2) more") : requests.formatted(.list(type: .and)),
                        unread: requests.count, bold: false) { ChatGroupFace(icon: "user-plus", size: 36) }
          }
          .buttonStyle(.plain)
        }
        if !pinned.isEmpty {
          ChatListLabel("Pinned")
          ForEach(pinned, content: row)
          if pinned.count < listed.count {
            ChatListLabel("Recent")
          }
        }
        ForEach(listed.filter { !$0.pinned }, content: row)
        if listed.isEmpty, !state.catching {
          none.padding(.top, requests.isEmpty ? 0 : 12)
        }
      }
    }
  }

  /// A tap opens it, and a hold what can be done with it from here.
  private func row(_ chat: ListedChat) -> some View {
    let open = { shell.push(ChatsRoute.chat(chat.id)) }
    let hold = {
      UIImpactFeedbackGenerator(style: .light).impactOccurred()
      overlays.alert(chat.name, actions: chats.keepActions(chat.group?.id ?? chat.id, pinned: chat.pinned, muted: chat.muted)
        + (chat.group == nil ? [.init(title: String(localized: "Hide until the next message"), icon: "eye-off") { chats.act(.hide(chat.id)) }] : []))
    }
    return ChatListRow(chat: chat)
      .onTapGesture(perform: open)
      .onLongPressGesture(minimumDuration: 0.4, perform: hold)
      .accessibilityAddTraits(.isButton).accessibilityAction(.default, open).accessibilityAction(named: "Pin, mute and more", hold)
  }

  @ViewBuilder private var none: some View {
    if filter == .unread {
      ChatNone(String(localized: "Nothing unread."))
    } else if filter == .groups {
      SlateEmpty(icon: "users", title: String(localized: "You’re in no group yet")) {
        Button("New group") { overlays.sheet { NewGroupSheet() } }.buttonStyle(SlateButtonStyle(kind: .outline))
      }
    } else {
      SlateEmpty(icon: "message-square", title: String(localized: "No chats yet")) {
        Button("Add a friend") { shell.push(ChatsRoute.add) }.buttonStyle(SlateButtonStyle())
      }
    }
  }

  @ViewBuilder static func page(_ route: ChatsRoute) -> some View {
    switch route {
    case .chat, .person: ChatScreen(route: route)
    case let .thread(conversation, message): ThreadPage(conversation: conversation, message: message)
    case .requests: ChatRequestsPage()
    case .add: AddFriendPage()
    case let .group(id): GroupPage(id: id)
    case let .join(code): JoinPage(code: code)
    case let .search(id): ChatFindPage(id: id)
    case let .pins(id): ChatPinsPage(id: id)
    }
  }
}

extension Chats {
  /// Pinning and muting a chat, a group by its own ID, as its row's menu and its own offer them.
  func keepActions(_ id: UUID, pinned: Bool, muted: Bool) -> [Overlays.Action] {
    [
      .init(title: pinned ? String(localized: "Unpin") : String(localized: "Pin"), icon: pinned ? "pin-off" : "pin") { [self] in act(.pinChat(id, !pinned)) },
      .init(title: muted ? String(localized: "Unmute") : String(localized: "Mute"), icon: muted ? "bell" : "bell-off") { [self] in act(.mute(id, !muted)) },
    ]
  }
}

extension ChatListRow where Face == ChatListFace {
  /// A chat, or the topic of it that has the words searched for.
  init(chat: ListedChat, query: String? = nil) {
    self.init(name: chat.name, preview: chat.named?.topic.map { ChatLink.topic($0.name)?.short ?? $0.name } ?? chat.preview, query: query,
              time: chat.latest.messages.last.map { ChatTime.listed(Date(milliseconds: $0.sentAt)) }, unread: chat.unread, muted: chat.muted) { ChatListFace(chat: chat) }
  }
}

struct ChatListFace: View {
  let chat: ListedChat

  var body: some View {
    if chat.group == nil {
      Avatar(repository: "", login: chat.name, size: 36)
    } else {
      ChatGroupFace(size: 36)
    }
  }
}

/// A chat in the list: its face, name and time, then its last words and how many wait. Those of a search are marked.
struct ChatListRow<Face: View>: View {
  let name: String
  let preview: String
  var query: String?
  var time: String?
  var unread = 0
  var bold = true
  var muted = false
  @ViewBuilder var face: Face

  var body: some View {
    let new = bold && unread > 0
    HStack(spacing: 12) {
      face
      VStack(alignment: .leading, spacing: 0) {
        HStack(spacing: 8) {
          ChatMarked(text: name, query: query).slateText(.ui.weight(new ? .semibold : .medium)).foregroundStyle(Slate.foreground).lineLimit(1)
          if muted {
            DesignIcon("bell-off", size: 12).foregroundStyle(Slate.mutedForeground)
          }
          Spacer(minLength: 0)
          if let time {
            Text(time).slateCaption().fixedSize()
          }
        }
        HStack(spacing: 8) {
          ChatMarked(text: preview, query: query).slateText(.muted).foregroundStyle(new ? Slate.foreground : Slate.mutedForeground).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
          UnreadCount(unread, quiet: muted)
        }
      }
    }
    .padding(.vertical, 8).frame(minHeight: 56).contentShape(Rectangle())
    .accessibilityElement(children: .combine)
    .accessibilityValue([unread > 0 ? UnreadCount.spoken(unread) : nil, muted ? String(localized: "Muted") : nil].compactMap(\.self).joined(separator: ", "))
  }
}

/// How many wait, in a small pill; nothing at zero.
struct UnreadCount: View {
  let count: Int
  var quiet: Bool

  init(_ count: Int, quiet: Bool = false) {
    self.count = count
    self.quiet = quiet
  }

  var body: some View {
    if count > 0 {
      Text(verbatim: count > 99 ? "99+" : "\(count)").monospacedDigit().slateText(.caption).foregroundStyle(quiet ? Slate.mutedForeground : Slate.primaryForeground)
        .padding(.horizontal, 6).frame(minWidth: 20, minHeight: 20).background(quiet ? Slate.muted : Slate.primary, in: Capsule())
        .fixedSize().accessibilityHidden(true)
    }
  }

  static func spoken(_ count: Int) -> String {
    count == 1 ? String(localized: "1 unread") : String(localized: "\(count) unread")
  }
}

/// Chat before it's on: what it is, who can write to you, and what the server is told.
private struct TurnOnChat: View {
  @Environment(Chats.self) private var chats
  let host: String
  /// Said only when picked: the server may hold a choice made on the Mac already.
  @State private var who: ChatWho?

  var body: some View {
    VStack(alignment: .leading, spacing: 16) {
      VStack(alignment: .leading, spacing: 4) {
        Text("Turn on chat").slateText(.h4).foregroundStyle(Slate.foreground)
        Text("Message the people you work with on GitHub. They find you by your GitHub username.").slateText(.muted).foregroundStyle(Slate.mutedForeground)
      }
      GroupedSection {
        if let login = chats.me?.login {
          GroupedRow(title: login, subtitle: String(localized: "Your GitHub username")) { Avatar(repository: "", login: login, size: 32) }
        }
        GroupedRow(title: host, subtitle: String(localized: "Your server")) { IconTile(icon: "server") }
      }
      VStack(alignment: .leading, spacing: 8) {
        Text("Who can message you").slateText(.caption).foregroundStyle(Slate.mutedForeground)
        ChatChoiceList(options: ChatWho.allCases.map { choice in (choice.label, choice.detail, (who ?? .shared) == choice, { who = choice }) })
      }
      Text("By turning on chat you agree: no insults, threats, hate, sexual content or spam.").slateCaption()
      Button("Turn on chat") {
        chats.turnOn(who: who)
      }
      .buttonStyle(SlateButtonStyle(wide: true))
      Text("With chat on in Shifting on your Mac, people also see how many public GitHub repositories you share. The server keeps your messages, and whoever runs it can read them. Nothing is posted to GitHub.")
        .slateCaption()
    }
  }
}

extension ChatWho {
  var label: String {
    switch self {
    case .friends: String(localized: "Friends only")
    case .shared: String(localized: "Friends and shared repositories")
    case .anyone: String(localized: "Anyone on this server")
    }
  }

  var detail: String {
    switch self {
    case .friends: String(localized: "Everyone else has to send a friend request first.")
    case .shared: String(localized: "People who share a repository with you can write too.")
    case .anyone: String(localized: "Messages from people who aren’t friends wait in Requests.")
    }
  }
}

/// Opens what a notification or a group's link names, and shows sample chats with the rest of the sample data.
struct OpensChats: ViewModifier {
  @Environment(AppStore.self) private var store
  @Environment(Chats.self) private var chats
  let shell: Shell
  let overlays: Overlays

  func body(content: Content) -> some View {
    content
      .onOpenURL { url in
        if chats.isIncluded, let code = ChatText.joinCode(url.absoluteString) {
          chats.opening = .join(code: code)
        } else if url.scheme == "shifting" {
          overlays.show(toast: String(localized: "Open this link on your Mac"))
        }
      }
      .onChange(of: chats.opening, initial: true) { _, route in
        if let route {
          shell.open(chat: route)
          chats.opening = nil
        }
      }
      .onChange(of: ObjectIdentifier(overlays), initial: true) { chats.say = { [overlays] in overlays.show(toast: $0) } }
      .onChange(of: store.isPreview, initial: true) { _, sample in chats.show(sample: sample ? ChatSample.state() : nil) }
  }
}
