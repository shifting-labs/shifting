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

/// The page a chat's route names: a person's chat, or a group with its topics.
struct ChatScreen: View {
  @Environment(Chats.self) private var chats
  let route: ChatsRoute

  var body: some View {
    let state = chats.state
    let conversation = switch route {
    case let .chat(id): state.conversations[id]
    case let .person(id): state.conversation(with: id)
    default: ChatConversation?.none
    }
    if let topic = conversation?.topic, let conversation, let group = state.groups[topic.group] {
      GroupChat(group: group, first: conversation.id)
    } else if let person = personID(conversation), let known = state.person(person), conversation?.topic == nil {
      DirectChat(person: known, conversation: conversation)
    } else {
      ChatsPage(title: String(localized: "Chat")) {
        if state.link == .connecting || state.catching {
          ChatWaiting()
        } else {
          SlateEmpty(icon: "message-square", title: String(localized: "You aren’t in this chat any more, or you hid it.")) {}
        }
      }
    }
  }

  private func personID(_ conversation: ChatConversation?) -> Int64? {
    if case let .person(id) = route {
      return id
    }
    return conversation?.other?.id
  }
}

/// The server hasn't sent the chats yet.
struct ChatWaiting: View {
  var body: some View {
    HStack(spacing: 8) {
      Spinner(size: 16, color: Slate.mutedForeground)
      Text("Connecting…").slateText(.muted).foregroundStyle(Slate.mutedForeground)
    }
    .frame(maxWidth: .infinity, minHeight: 52)
  }
}

/// One conversation with a person: who they are, and what you both wrote.
private struct DirectChat: View {
  @Environment(Chats.self) private var chats
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(\.dismiss) private var dismiss
  let person: KnownPerson
  let conversation: ChatConversation?

  var body: some View {
    let login = person.github.login
    let blocked = chats.state.people?.blocked.contains { $0.github.id == person.id } == true
    ChatTalk(conversation: conversation, person: person.github, empty: String(localized: "No messages with \(login) yet."), prompt: String(localized: "Message"),
             deleting: String(localized: "It goes for \(login) too."))
    {
      ChatHeader(title: login, subtitle: person.shared.map(ChatText.inCommon)) {
        SlateIconButton(icon: "ellipsis", label: String(localized: "More")) { menu(blocked: blocked) }
      }
    } instead: {
      if blocked {
        ChatInstead(text: String(localized: "You blocked \(login).")) {
          Button("Unblock") { chats.act(.unblock(person.id)) }.buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
        }
      } else if let conversation, conversation.standing.status == .request {
        ChatInstead(text: String(localized: "\(login) isn’t a friend. They don’t know you’ve seen this until you accept.")) {
          Button("Accept") { chats.act(.accept(conversation.id)) }.buttonStyle(SlateButtonStyle(wide: true))
          Button("Delete") {
            if chats.act(.hide(conversation.id)) {
              dismiss()
            }
          }
          .buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
        }
      } else if conversation?.standing.status == .waiting {
        ChatInstead(text: String(localized: "You can write more once \(login) accepts your message.")) {}
      }
    }
  }

  private func menu(blocked: Bool) {
    let login = person.github.login
    let friend = chats.state.people?.friends.contains { $0.github.id == person.id } == true
    var actions: [Overlays.Action] = []
    if let conversation {
      let id = conversation.id
      actions.append(.init(title: String(localized: "Search this chat"), icon: "search") { shell.push(ChatsRoute.search(id)) })
      if !conversation.pins.isEmpty {
        actions.append(.init(title: String(localized: "Pinned messages"), icon: "list") { shell.push(ChatsRoute.pins(id)) })
      }
      actions += chats.keepActions(id, pinned: conversation.standing.pinned, muted: conversation.standing.muted)
      actions.append(.init(title: String(localized: "Hide until the next message"), icon: "eye-off") {
        if chats.act(.hide(conversation.id)) {
          dismiss()
        }
      })
    }
    actions.append(.init(title: String(localized: "Open GitHub profile"), icon: "external-link") { ChatPerson.openProfile(login) })
    actions += chats.reportActions(person.github, overlays)
    if friend {
      actions.append(.init(title: String(localized: "Remove friend"), destructive: true, icon: "user-minus") {
        overlays.alert(String(localized: "Remove \(login) as a friend?"), message: String(localized: "Your messages stay. They aren’t told."),
                       actions: [.init(title: String(localized: "Remove friend"), destructive: true) { chats.act(.unfriend(person.id)) }])
      })
    }
    actions.append(blocked ? .init(title: String(localized: "Unblock"), icon: "user-check") { chats.act(.unblock(person.id)) }
      : .init(title: String(localized: "Block"), destructive: true, icon: "user-x") { chats.askToBlock(person.github, overlays) })
    overlays.alert(login, actions: actions)
  }
}

extension Chats {
  func askToBlock(_ person: GitHubUser, _ overlays: Overlays) {
    overlays.alert(String(localized: "Block \(person.login)?"), message: String(localized: "What they send no longer reaches you, and they can’t find you. They aren’t told."),
                   actions: [.init(title: String(localized: "Block"), destructive: true) { [self] in act(.block(person.id)) }])
  }
}

@MainActor
extension ChatPerson {
  static func openProfile(_ login: String) {
    URL(string: "https://github.com/\(login)").map { UIApplication.shared.open($0) }
  }
}

/// In the message box's place: why there's none, and what can be done about it.
struct ChatInstead<Actions: View>: View {
  let text: String
  @ViewBuilder var actions: Actions

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      Text(text).slateText(.muted).foregroundStyle(Slate.mutedForeground).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 4)
      HStack(spacing: 8) { actions }
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 28 - Composer.homeIndicator)
    .background(Slate.background)
    .overlay(alignment: .top) { SlateDivider() }
  }
}

/// What people wrote and the box for the next words: in a direct chat, a group's topic, or, given `under`, the thread of that message.
struct ChatTalk<Header: View, Instead: View>: View {
  @Environment(Chats.self) private var chats
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(\.isShownTab) private var shownTab
  @Environment(\.scenePhase) private var scenePhase
  let conversation: ChatConversation?
  /// Whom a first message goes to, before there's a conversation.
  var person: GitHubUser?
  var under: ChatMessage?
  /// Everyone in the group, for `@`.
  var people: [GitHubUser] = []
  /// Whether this person may delete what others wrote.
  var admin = false
  let empty: String
  let prompt: String
  /// What deleting a message does to the others.
  let deleting: String
  /// The review comment on GitHub this thread is about, when a reply here can go there too.
  var review: (item: ChatItem, thread: String, reply: (String) async throws -> String)?
  @ViewBuilder var header: Header
  /// Stands in the box's place, saying why there's none.
  @ViewBuilder var instead: Instead

  @State private var visible = false
  @State private var end = End()
  /// Shown from its end, or at a message jumped to, since it opened.
  @State private var placed = false
  /// The messages around one jumped to, further back than the newest ones, show instead of those, until they meet or you go back down.
  @State private var back = false
  /// The message jumped to, whose words stay marked.
  @State private var found: (jump: UUID, id: UUID, query: String?)?
  @State private var lit = false
  /// The page a jump asked for: one that comes without its message ends it.
  @State private var asked: Int?
  /// Older pages wait until the chat has opened at its end.
  @State private var settled = false
  @State private var answering: ChatAnswering?
  /// What was read as the chat opened, or as the app was left: the first message after it stands under "New".
  @State private var readTo: Int?
  /// The threads opened here, and the last message there was as each was: what's up to there isn't new any more.
  @State private var opened: [UUID: Int] = [:]

  private var held: ChatThread? {
    under.map { conversation?.threads[$0.id] } ?? conversation?.log
  }

  /// How far down it's scrolled: near enough to its last line that this counts as reading it, or more than a screen above it.
  private struct End: Equatable {
    var near = true
    var far = false
  }

  private var atEnd: Bool {
    end.near && !back
  }

  private var newest: Int {
    max(conversation?.topic?.last ?? 0, conversation?.messages.last?.number ?? 0)
  }

  /// In front of this person now.
  private var reading: Bool {
    visible && shownTab && scenePhase == .active
  }

  var body: some View {
    let me = conversation?.me ?? chats.me ?? GitHubUser(id: 0, login: String(localized: "You"))
    let outbox = chats.state.outbox.filter { waiting in
      waiting.thread == under?.id && (waiting.conversation != nil ? waiting.conversation == conversation?.id : waiting.person == person?.id)
    }
    let past = under == nil && back ? conversation?.past : nil
    let messages = past?.messages ?? held?.messages ?? []
    let mentions = under == nil ? ChatReview.mentions(in: messages, topic: conversation?.topic?.name) : []
    let reviews = ChatReview.happened(to: mentions, until: past?.messages.last.map { Date(milliseconds: $0.sentAt) } ?? .distantFuture) { chats.github.item($0, store: store)?.verdicts ?? [] }
    let rows = ChatRow.rows((under.map { [$0] } ?? []) + messages, reviews: reviews, outbox: past == nil ? outbox : [], me: me, readTo: under == nil ? readTo ?? .max : .max)
    // What's pinned is known wherever it is.
    let byID = Dictionary(((conversation?.pins ?? []).map { ChatRow.row($0.message) } + rows).map { ($0.id, $0) }) { $1 }
    let ready = chats.state.link == .connected && !chats.state.catching && held?.loading != true
    let going = Going(jump: chats.jump?.id, step: visible ? conversation.flatMap { chats.jump?.step(in: $0, under: under?.id) } : nil, ready: ready)
    let opens = !rows.isEmpty && !placed && chats.jump?.target(in: conversation?.id, under: under?.id) == nil
    ScrollViewReader { scroller in
      ScrollView {
        // ponytail: every message held is laid out; a list that builds only what shows once people scroll back thousands.
        VStack(alignment: .leading, spacing: 0) {
          if under != nil, let root = rows.first {
            message(root, byID, me: me)
            if let replies = under?.replies {
              ChatDivider(text: replies.count == 1 ? String(localized: "1 reply") : String(localized: "\(replies.count) replies"))
            }
          }
          start(rows, first: messages.first?.number, whole: past?.whole ?? held?.whole ?? true)
          ForEach(under == nil ? rows : Array(rows.dropFirst()), id: \.key) { message($0, byID, me: me) }
          Color.clear.frame(height: 12).id(ConversationColumn.end)
            .onGeometryChange(for: End.self) { proxy in
              proxy.bounds(of: .scrollView).map { End(near: $0.maxY > -80, far: $0.maxY < -$0.height) } ?? End()
            } action: { end = $0 }
        }
        .padding(.horizontal, 16)
      }
      .modifier(OpensAtTheEnd(grows: back ? .top : .bottom))
      .scrollDismissesKeyboard(.interactively)
      .overlay(alignment: .bottomTrailing) {
        ZStack {
          if past != nil || end.far {
            latest { toTheEnd(scroller) }
          }
        }
        .animation(.easeOut(duration: 0.15), value: past != nil || end.far)
      }
      .showsTheEnd(scroller, loaded: opens, bottom: 0)
      .onChange(of: opens, initial: true) { _, now in placed = placed || now }
      .onChange(of: rows.last?.key) { _, last in
        if atEnd || !back && rows.last?.from.id == me.id, last != nil {
          withAnimation { scroller.scrollTo(ConversationColumn.end, anchor: .bottom) }
        }
      }
      .onChange(of: outbox.last?.id) { _, sent in
        if sent != nil, back {
          toTheEnd(scroller)
        }
      }
      .onChange(of: going, initial: true) { _, now in go(now, scroller) }
      // The newest messages meet the ones around a message jumped to, which go on into them.
      .onChange(of: back && conversation?.past == nil) { _, met in back = back && !met }
      .onChange(of: Newer(end: past?.end, asks: end.near && settled && ready)) { _, now in
        if let end = now.end, now.asks, let conversation {
          chats.load(conversation, before: end + ChatLimits.page)
        }
      }
      // What was first stays where it was as older ones arrive above it.
      .onChange(of: messages.first?.id) { old, _ in
        if let old, settled {
          scroller.scrollTo(old, anchor: .top)
        }
      }
      .onChange(of: shell.keyboardVisible) { _, now in
        if now, atEnd {
          withAnimation { scroller.scrollTo(ConversationColumn.end, anchor: .bottom) }
        }
      }
    }
    .safeAreaInset(edge: .top, spacing: 0) {
      VStack(spacing: 0) {
        header
        if under == nil, let conversation, let last = conversation.pins.first {
          ChatPinBar(conversation: conversation).id(last.message.id)
        }
      }
      .background(Slate.background)
    }
    .safeAreaInset(edge: .bottom, spacing: 0) {
      if chats.state.link == .suspended {
        ChatInstead(text: String(localized: "An admin suspended your account.")) {}
      } else if Instead.self != EmptyView.self, hasInstead {
        instead
      } else {
        ChatComposer(conversation: conversation, person: person, under: under, people: people.filter { $0.id != me.id }, prompt: prompt, review: review, answering: $answering)
      }
    }
    .background(Slate.background)
    .toolbar(.hidden, for: .navigationBar)
    .onAppear { visible = true }
    .onDisappear { visible = false }
    .task {
      try? await Task.sleep(for: .milliseconds(500))
      settled = true
    }
    .task(id: found?.jump) {
      guard lit else { return }
      try? await Task.sleep(for: .seconds(3))
      if !Task.isCancelled {
        withAnimation(.easeOut(duration: 0.6)) { lit = false }
      }
    }
    .task(id: Followed(items: mentions.suffix(3).map(\.item), on: reading && !store.isPreview)) { await follow(mentions.suffix(3).map(\.item)) }
    .onChange(of: conversation?.id, initial: true) {
      if readTo == nil, let standing = conversation?.standing {
        readTo = standing.unread > 0 ? standing.members.first?.read ?? 0 : .max
      }
    }
    .onChange(of: reading, initial: true) { _, now in
      if let id = conversation?.id {
        chats.shown = now ? id : chats.shown == id ? nil : chats.shown
      }
      guard settled else { return }
      if !now {
        readTo = newest
      } else if newest <= readTo ?? 0 {
        // Nothing came meanwhile, so what comes now is read as it comes.
        readTo = .max
      }
    }
    .onChange(of: Reading(on: reading && atEnd, newest: newest, unread: conversation?.standing.unread ?? 0), initial: true) { _, now in markRead(now) }
    // A thread is asked for as it opens, and again when a long time away left what's held of it behind.
    .onChange(of: under != nil && held == nil && chats.state.link == .connected && !chats.state.catching, initial: true) { _, missing in
      if missing, let conversation, let under {
        chats.load(conversation, thread: under.id)
      }
    }
  }

  private struct Going: Equatable {
    let jump: UUID?
    let step: ChatJump.Step?
    let ready: Bool
  }

  private struct Newer: Equatable {
    let end: Int?
    let asks: Bool
  }

  private struct Followed: Equatable {
    let items: [ChatItem]
    let on: Bool
  }

  /// What the chat says of the last pull requests in it stays true while it's on screen, their cards scrolled away or not.
  private func follow(_ items: [ChatItem]) async {
    while reading, !store.isPreview, !Task.isCancelled {
      for item in items {
        await chats.github.read(item, threads: false, with: ChatGitHub.client(sync))
      }
      try? await Task.sleep(for: .seconds(60))
    }
  }

  /// Takes a jump one step on: asks for the page its message is on, or shows it. One in a thread goes on in that thread.
  private func go(_ now: Going, _ scroller: ScrollViewProxy) {
    guard let jump = chats.jump, let conversation, let step = now.step else { return }
    switch step {
    case let .load(before) where asked != before:
      if now.ready {
        asked = before
        chats.load(conversation, thread: under?.id, before: before)
      }
    case .load, .gone:
      if now.ready {
        asked = nil
        chats.jump = nil
        overlays.show(toast: String(localized: "This message isn’t here any more."))
      }
    case let .show(id, past):
      let near = settled && placed && back == past && asked == nil
      asked = nil
      placed = true
      back = past
      if under == nil, jump.thread != nil {
        chats.jump?.entered = true
        Task {
          try? await Task.sleep(for: .milliseconds(settled ? 0 : 500))
          openThread(id)
        }
      } else {
        found = (jump.id, id, jump.query)
        lit = true
        chats.jump = nil
      }
      Task {
        // After the first layout of the messages around it.
        try? await Task.sleep(for: .milliseconds(near ? 0 : 100))
        withAnimation(near ? .default : nil) { scroller.scrollTo(id, anchor: .center) }
      }
    }
  }

  private func toTheEnd(_ scroller: ScrollViewProxy) {
    let near = !back
    back = false
    // The newest messages may show from their top until this scrolled, which must not ask for older ones: those would hold it there.
    settled = near
    Task {
      try? await Task.sleep(for: .milliseconds(near ? 0 : 50))
      withAnimation(near ? .default : nil) { scroller.scrollTo(ConversationColumn.end, anchor: .bottom) }
      try? await Task.sleep(for: .milliseconds(100))
      settled = true
    }
  }

  private func latest(_ action: @escaping () -> Void) -> some View {
    let unread = under == nil ? conversation?.standing.unread ?? 0 : 0
    return Button(action: action) {
      DesignIcon("arrow-down", size: 20).foregroundStyle(Slate.foreground).frame(width: 40, height: 40)
        .background { Circle().fill(Slate.popover).shadow(color: .black.opacity(0.1), radius: 3, y: 2) }
        .overlay { Circle().strokeBorder(Slate.border, lineWidth: 1) }
        .overlay(alignment: .top) { UnreadCount(unread).offset(y: -10) }
        .contentShape(Circle().inset(by: -4))
    }
    .buttonStyle(.plain).padding(.trailing, 16).padding(.bottom, 8).transition(.opacity.combined(with: .scale(scale: 0.8)))
    .accessibilityLabel("Latest messages").accessibilityValue(unread > 0 ? UnreadCount.spoken(unread) : "")
  }

  private struct Reading: Equatable {
    let on: Bool
    let newest: Int
    let unread: Int
  }

  private var hasInstead: Bool {
    conversation.map { [.request, .waiting].contains($0.standing.status) } == true || chats.state.people?.blocked.contains { $0.github.id == person?.id } == true
  }

  /// Seen once it's on screen; a request stays unread, so its sender isn't told until you accept. A thread's reply counts when it's the
  /// newest there is, since the topic's own messages aren't on screen then.
  private func markRead(_ now: Reading) {
    guard now.on, now.unread > 0, let conversation, conversation.standing.status != .request, under == nil || held?.messages.last?.number == now.newest else { return }
    chats.read(conversation, to: now.newest)
    chats.clearNotifications(conversation.id)
  }

  /// Above the first message: what loads, or that there's nothing yet. Reaching it asks for the page before.
  @ViewBuilder private func start(_ rows: [ChatRow], first: Int?, whole: Bool) -> some View {
    let loading = held?.loading == true
    let older = settled && !loading && !whole && first ?? 0 > 1
    Group {
      if loading, !whole, !back || reached {
        Text(under == nil ? "Loading earlier messages…" : "Loading replies…").slateCaption().frame(maxWidth: .infinity).padding(.top, 12)
      } else if rows.count == (under == nil ? 0 : 1), under == nil ? !chats.state.catching : held != nil {
        Text(empty).slateText(.muted).foregroundStyle(Slate.mutedForeground).frame(maxWidth: .infinity).padding(.top, 24)
      } else {
        Color.clear.frame(height: 1)
      }
    }
    .onGeometryChange(for: Bool.self) { proxy in proxy.bounds(of: .scrollView).map { $0.minY < 40 } ?? false } action: { reached = $0 }
    .onChange(of: reached && older) { _, asks in
      if asks, let conversation, let first {
        chats.load(conversation, thread: under?.id, before: first)
      }
    }
  }

  @State private var reached = false

  private func message(_ row: ChatRow, _ byID: [UUID: ChatRow], me: GitHubUser) -> some View {
    let direct = conversation?.topic == nil ? conversation : nil
    let lastMine = direct?.messages.last { $0.from.id == me.id }
    let canThread = under == nil && conversation?.topic != nil
    let replies = row.message?.replies
    let quoted = row.replyTo.map { byID[$0] }
    let kept = { (row: ChatRow?) in row?.message.flatMap { chats.state.kept($0, in: conversation)?.words } }
    return ChatMessageRow(row: row, you: me, between: conversation?.topic == nil, quoted: quoted, kept: kept(row), quotedKept: kept(quoted ?? nil),
                          read: lastMine.map { $0.id == row.id && direct?.standing.members.last?.read ?? 0 >= $0.number } == true,
                          newReply: replies.map { $0.lastNumber > max(readTo ?? .max, opened[row.id] ?? 0) && $0.people.first?.id != me.id } == true,
                          named: Set(people.map { $0.login.lowercased() }), canAct: conversation?.standing.status == .open,
                          openThread: canThread ? { openThread(row.id) } : nil, found: found?.id == row.id ? found?.query : nil, lit: lit && found?.id == row.id,
                          go: { message in chats.jump = conversation.map { ChatJump(conversation: $0.id, to: message, in: under) } })
    {
      guard let message = row.message else { return }
      overlays.sheet {
        ChatMessageSheet(message: message, you: me.id, canAct: conversation?.standing.status == .open, canEdit: conversation?.standing.status != .waiting,
                         admin: admin, deleting: deleting, pin: pin(message),
                         reply: { answering = ChatAnswering(row: row, edits: false) }, openThread: canThread ? { openThread(row.id) } : nil,
                         edit: { answering = ChatAnswering(row: row, edits: true) })
      }
    }
    .id(row.id)
  }

  /// Pins a message of the chat or topic itself, or takes it off, for everyone in it.
  private func pin(_ message: ChatMessage) -> (on: Bool, turn: () -> Void)? {
    guard let conversation, conversation.standing.status == .open, message.thread == nil else { return nil }
    let on = conversation.pins.contains { $0.message.id == message.id }
    return (on, {
      if !on, conversation.pins.count >= ChatLimits.pins {
        overlays.show(toast: String(localized: "\(ChatLimits.pins) messages are pinned here already. Unpin one first."))
      } else {
        chats.act(.pin(message.id, !on))
      }
    })
  }

  private func openThread(_ message: UUID) {
    guard let conversation else { return }
    opened[message] = newest
    shell.push(ChatsRoute.thread(conversation: conversation.id, message: message))
  }
}

/// What's pinned here, one at a time: a tap goes to it and brings up the one pinned before it. How many there are opens them all.
private struct ChatPinBar: View {
  @Environment(Chats.self) private var chats
  @Environment(Shell.self) private var shell
  let conversation: ChatConversation
  @State private var next = 0

  var body: some View {
    let pins = conversation.pins
    let at = next % pins.count
    let message = pins[at].message
    HStack(spacing: 8) {
      Button {
        chats.jump = ChatJump(conversation: conversation.id, to: message)
        next = at + 1
      } label: {
        HStack(spacing: 8) {
          DesignIcon("pin", size: 14)
          Text("Pinned").fixedSize()
          Text(chats.state.kept(message, in: conversation)?.words ?? message.words).foregroundStyle(Slate.foreground).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
        }
        .frame(minHeight: 36).contentShape(Rectangle().inset(by: -4))
      }
      .accessibilityHint("Goes to this message")
      if pins.count > 1 {
        Button { shell.push(ChatsRoute.pins(conversation.id)) } label: {
          Text("\(at + 1) of \(pins.count)").slateCaption().monospacedDigit().fixedSize().padding(.leading, 8).frame(minHeight: 36).contentShape(Rectangle().inset(by: -4))
        }
        .accessibilityLabel("All \(pins.count) pinned messages")
      }
    }
    .buttonStyle(.plain).slateText(.muted).foregroundStyle(Slate.mutedForeground)
    .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    .padding(.horizontal, 16).frame(maxWidth: .infinity, alignment: .leading)
    .background(Slate.background)
    .overlay(alignment: .bottom) { SlateDivider() }
    // Close under the header and over its line, so both read as one.
    .padding(.top, -4)
  }
}

/// The message being answered, or changed when `edits`.
struct ChatAnswering: Equatable {
  let row: ChatRow
  let edits: Bool

  static func == (one: Self, other: Self) -> Bool {
    one.row.id == other.row.id && one.edits == other.edits
  }
}

/// The app's message box for a chat: # links a pull request or issue, @ names someone in the group.
private struct ChatComposer: View {
  @Environment(Chats.self) private var chats
  @Environment(AppStore.self) private var store
  @Environment(Overlays.self) private var overlays
  let conversation: ChatConversation?
  let person: GitHubUser?
  let under: ChatMessage?
  let people: [GitHubUser]
  let prompt: String
  let review: (item: ChatItem, thread: String, reply: (String) async throws -> String)?
  @Binding var answering: ChatAnswering?
  @State private var draft = ""
  /// Kept aside while a message is edited.
  @State private var typed = ""
  @State private var focus = 0
  @State private var alsoOnGitHub = false

  private var key: String {
    under?.id.uuidString ?? (conversation?.topic == nil ? person.map { String($0.id) } : conversation?.id.uuidString) ?? ""
  }

  var body: some View {
    VStack(spacing: 0) {
      if let answering {
        HStack(spacing: 8) {
          VStack(alignment: .leading, spacing: 0) {
            Text(answering.edits ? String(localized: "Edit message") : answering.row.from.id == conversation?.me?.id ? String(localized: "Reply to yourself")
              : String(localized: "Reply to \(answering.row.from.login)")).slateText(.caption).foregroundStyle(Slate.foreground)
            Text(ChatText.words(answering.row.text)).slateCaption().lineLimit(1)
          }
          .frame(maxWidth: .infinity, alignment: .leading)
          SlateIconButton(icon: "x", size: 16, label: String(localized: "Cancel")) { self.answering = nil }
        }
        .padding(.leading, 24).padding(.trailing, 12).padding(.top, 4)
      }
      suggestions
      if let review {
        Toggle(isOn: $alsoOnGitHub) { Text("Also reply on GitHub, on \(review.item.repository)#\(String(review.item.number))").slateText(.muted).foregroundStyle(Slate.foreground) }
          .toggleStyle(SlateToggleStyle()).padding(.horizontal, 24).padding(.top, 8)
          .accessibilityHint("Posts the same words to this review thread on GitHub, as you")
      }
      Composer(id: "chats:\(key)", prompt: prompt, draft: $draft, tools: tools, focus: focus, send: send)
    }
    .background(Slate.background)
    .overlay(alignment: .top) { SlateDivider() }
    .onAppear { draft = chats.drafts[key] ?? "" }
    // Whoever wrote the message above can make it link another comment meanwhile.
    .onChange(of: review?.thread) { alsoOnGitHub = false }
    .onChange(of: draft) { _, now in
      if answering?.edits != true {
        chats.drafts[key] = now.isEmpty ? nil : now
      }
    }
    .onChange(of: answering) { old, now in
      if now?.edits == true {
        if old?.edits != true {
          typed = draft
        }
        draft = now?.row.text ?? ""
      } else if old?.edits == true {
        draft = typed
      }
      if now != nil {
        focus += 1
      }
    }
  }

  private var tools: [(icon: String, label: String, action: () -> Void)] {
    [("hash", String(localized: "Link a pull request or issue"), { insert("#") })] + (people.isEmpty ? [] : [("at-sign", String(localized: "Mention someone"), { insert("@") })])
  }

  private func insert(_ mark: String) {
    draft += (draft.isEmpty || draft.last?.isWhitespace == true ? "" : " ") + mark
  }

  /// Who or what the word being typed could be.
  @ViewBuilder private var suggestions: some View {
    if let name = CommentSheet.mention(draft), !people.isEmpty {
      let matches = people.filter { $0.login.lowercased().hasPrefix(name.lowercased()) }.prefix(4)
      ChatChoices(items: Array(matches), id: \.id) { person in
        Avatar(repository: "", login: person.login, size: 20)
        Text(person.login).lineLimit(1)
      } pick: { draft = CommentSheet.mentioning($0.login, in: draft) }
    } else if let words = draft.firstMatch(of: /(?:^|\s)#([\w-]*)$/).map({ String($0.1) }) {
      ChatChoices(items: Array(ChatPick.matching(words, store: store).prefix(4)), id: \.name) { item in
        item.icon
        VStack(alignment: .leading, spacing: 0) {
          Text(item.title).lineLimit(1)
          Text(item.name).slateCaption().lineLimit(1)
        }
      } pick: { draft = draft.replacing(/#[\w-]*$/, with: "\($0.name) ") }
    }
  }

  private func send() {
    let text = ChatText.cleaned(draft)
    guard !text.isEmpty else { return }
    // The server counts as Java does.
    guard text.utf16.count <= ChatLimits.text else {
      overlays.show(toast: String(localized: "Too long by \(text.utf16.count - ChatLimits.text) characters"))
      return
    }
    if let answering, answering.edits {
      if text == answering.row.text || chats.act(.edit(answering.row.id, text)) {
        self.answering = nil
      }
      return
    }
    let outgoing = ChatOutgoing(conversation: conversation?.id, person: conversation == nil ? person?.id : nil, text: text, replyTo: answering?.row.id, thread: under?.id)
    if alsoOnGitHub, let review {
      chats.send(outgoing) { await chats.replyOnGitHub(outgoing.id) { try await review.reply(text) } }
    } else {
      chats.send(outgoing)
    }
    draft = ""
    answering = nil
  }
}

/// Rows to pick from over the message box.
private struct ChatChoices<Item, ID: Hashable, Label: View>: View {
  let items: [Item]
  let id: KeyPath<Item, ID>
  @ViewBuilder var label: (Item) -> Label
  let pick: (Item) -> Void

  var body: some View {
    if !items.isEmpty {
      VStack(spacing: 0) {
        ForEach(items, id: id) { item in
          Button { pick(item) } label: { SheetRow { label(item) } }.buttonStyle(.plain)
        }
      }
      .slateBar().padding(.horizontal, 12).padding(.top, 12)
    }
  }
}

/// A pull request or issue on GitHub.com that this iPhone's lists hold, to link or to start a topic about.
struct ChatPick: Equatable {
  /// `owner/repo#12`.
  let name: String
  let title: String
  let updatedAt: Date
  let pull: PullRequestSummary?

  @ViewBuilder var icon: some View {
    if let pull {
      DesignIcon(pull.stateIcon.name, size: 16)
        .foregroundStyle(pull.state == .merged ? Slate.mergedText : pull.state == .closed ? Slate.destructive : pull.draft ? Slate.mutedForeground : Slate.successText)
    } else {
      DesignIcon("circle-dot", size: 16).foregroundStyle(Slate.successText)
    }
  }

  /// The newest first; by number, or by words in the title or repository.
  @MainActor static func matching(_ words: String, store: AppStore) -> [ChatPick] {
    let pulls = store.pullRequests.filter { store.isOnGitHubCom($0.repository) }.map { ChatPick(name: "\($0.repository)#\($0.number)", title: $0.title, updatedAt: $0.updatedAt, pull: $0) }
    let issues = store.workItems.filter { $0.source == .github && store.isOnGitHubCom($0.repository) }.compactMap { item in
      item.ref.flatMap { $0.firstMatch(of: /#([0-9]+)$/) }.map { ChatPick(name: "\(item.repository)#\($0.1)", title: item.title, updatedAt: item.updatedAt ?? .distantPast, pull: nil) }
    }
    var seen: Set<String> = []
    return (pulls + issues).filter { pick in
      (words.isEmpty || pick.name.split(separator: "#").last?.hasPrefix(words) == true || pick.title.localizedCaseInsensitiveContains(words) || pick.name.localizedCaseInsensitiveContains(words))
        && seen.insert(pick.name.lowercased()).inserted
    }
    .sorted { $0.updatedAt > $1.updatedAt }
  }
}
