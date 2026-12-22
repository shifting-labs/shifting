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

/// One chat with a Mac's Assistant: your bubbles at the right, replies full width, cards posted inline, the composer pinned below.
struct ConversationView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(Talk.self) private var talk
  @Environment(\.dismiss) private var dismiss
  @Environment(\.isShownTab) private var shown
  let route: ChatRoute
  @State private var playback = VoicePlaybackService()
  /// Set while a message from this screen waits for its reply, which Read replies aloud then speaks.
  @State private var awaitingReply = false
  /// How tall the composer floats over the chat's end.
  @State private var chrome: CGFloat = 98
  /// The messages a tap on Retry is sending, which a second tap must not send twice.
  @State private var retrying: Set<UUID> = []
  /// Moves on when time alone changes what the chat says.
  @State private var ticked = Date.now

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let mac = feed.mac(route.macID)
    let read = messages
    // Worked out once per render, not once per message.
    let progress = progress(feed, mac: mac)
    let waits = progress.unshown.contains {
      if case .failed = $0.delivery {
        false
      } else {
        true
      }
    }
    let title = title(read, progress: progress)
    let labels = replyLabels
    ScrollViewReader { scroller in
      ScrollView {
        VStack(alignment: .leading, spacing: 16) {
          // A new chat shows the message that starts it instead.
          if read == nil, progress.unshown.isEmpty, let gap = feed.pageGap([address], mac: mac) {
            PageGapView(gap: gap, mac: mac, addresses: [address])
          }
          ConversationColumn(items: items(read, progress: progress, labels: labels, feed: feed, mac: mac), bottom: ConversationColumn.end(chrome: chrome))
        }
        .padding(.horizontal, 16).padding(.top, 8)
      }
      .modifier(OpensAtTheEnd())
      .scrollDismissesKeyboard(.interactively)
      // A tap anywhere above the composer closes its "@" shortcuts.
      .simultaneousGesture(TapGesture().onEnded { shell.shortcutsOpen = false })
      .modifier(KeepsEditingFieldVisible(scroller: scroller))
      .showsTheEnd(scroller, loaded: read != nil, bottom: ConversationColumn.end(chrome: chrome))
      // A new message, yours or a reply, brings the chat to its end.
      .onChange(of: (read?.messages.count ?? 0) + progress.unshown.count) { withAnimation { scroller.scrollTo(ConversationColumn.end, anchor: .bottom) } }
    }
    .safeAreaInset(edge: .top, spacing: 0) {
      ConversationHeader(back: String(localized: "Home"), title: title) {
        HStack(spacing: 4) {
          DesignIcon("message-circle", size: 12)
          Text("Assistant")
        }
        .slateCaption()
      } more: {
        overlays.alert(title, actions: [.init(title: String(localized: "Assistant chats"), icon: "messages-square") { shell.drawerOpen = true }])
      }
      .background(Slate.background)
    }
    .overlay(alignment: .bottom) {
      ConversationComposer(route: route, mac: mac, reply: runningReply(read)) { awaitingReply = true }
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { chrome = $0 }
    }
    .background(Slate.background)
    .toolbar(.hidden, for: .navigationBar)
    .modifier(ReadPolling(addresses: [address], interval: .seconds(20)))
    // While a reply is on its way, a Mac on the link is asked every two seconds, for up to three minutes: its words were often
    // ready many seconds before the next 20-second look. Through iCloud the 20 seconds stay, as iCloud slows a phone that asks often.
    // A Mac that answers the watched conversation as it changes needs neither.
    .task(id: shown && (awaitingReply || runningReply(read) != nil) && sync.directMacs.contains(route.macID) && !sync.reads.watched.contains(address)) {
      guard shown, awaitingReply || runningReply(messages) != nil, sync.directMacs.contains(route.macID), !sync.reads.watched.contains(address) else { return }
      for _ in 0 ..< 90 {
        do { try await Task.sleep(for: .seconds(2)) } catch { return }
        await sync.load(address.query, macID: address.macID, store: store, forceRefresh: true)
      }
    }
    .onAppear {
      if shown {
        shell.openChat = route
      }
    }
    .onChange(of: shown) { _, now in
      if now {
        shell.openChat = route
      } else if shell.openChat == route {
        shell.openChat = nil
      }
    }
    .onChange(of: waits, initial: true) { _, waits in
      if waits {
        awaitingReply = true
      }
    }
    .onChange(of: progress.spoken(mac: mac)) { _, words in
      if let words {
        AccessibilityNotification.Announcement(words).post()
      }
    }
    .task(id: progress.changesAt) {
      guard let changesAt = progress.changesAt else { return }
      do { try await Task.sleep(for: .seconds(max(0, changesAt.timeIntervalSinceNow) + 0.1)) } catch { return }
      ticked = .now
    }
    .onChange(of: latestReply(read)?.messageID) { old, _ in
      guard let reply = latestReply(read), old != nil || awaitingReply else { return }
      awaitingReply = false
      if UserDefaults.standard.bool(forKey: Talk.readAloudKey) {
        playback.play(reply)
      }
    }
    .onDisappear {
      if shell.openChat == route {
        shell.openChat = nil
      }
      // Another area showing isn't leaving the conversation.
      guard shell.area == .assistant else { return }
      shell.shortcutsOpen = false
      playback.stop()
    }
  }

  /// The chat as the conversation parts draw it: your bubbles, the Assistant's words unboxed, a meta line after each answer, its
  /// receipts, and the task and pull request cards it posted.
  private func items(_ read: ReadMessages?, progress: ChatProgress, labels: [String: (icon: String, text: String)], feed: Feed, mac: MacBadge) -> [TalkItem] {
    var items: [TalkItem] = []
    let messages = read?.messages ?? []
    var asked: Int64?
    for (index, message) in messages.enumerated() {
      let running = read?.conversation.runningReplyID == message.id
      switch message.kind {
      case "USER":
        asked = message.at
        items.append(.bubble(id: message.id, text: message.text, generated: nil))
      case "RECEIPT":
        items.append(.card(id: message.id, AnyView(ReceiptRow(icon: "check", hue: .green, text: "\(message.text) · \(Feed.clock(Date(milliseconds: message.at)))",
                                                              sub: String(localized: "Assistant")))))
      default:
        if !message.text.isEmpty {
          items.append(.reply(id: message.id, markdown: message.text + (running ? " ▍" : "")))
        }
        if let label = labels[message.id] {
          items.append(.quiet(id: "\(message.id)-label", icon: label.icon, text: label.text))
        }
      }
      var cards: [TalkItem] = []
      for (offset, reference) in (message.references ?? []).enumerated() {
        let id = "\(message.id)-ref-\(offset)"
        if reference.kind == "task", let taskID = reference.taskID, let task = store.tasks.first(where: { $0.macID == route.macID && $0.id == taskID }) {
          cards.append(.card(id: id, AnyView(InlineTaskCard(task: task, feed: feed))))
        } else if reference.kind == "pullRequest", let number = reference.number {
          let pull = sync.pullRequest(macID: route.macID, workspaceID: reference.workspaceID, number: number, title: reference.title, store: store)
          let repository = pull?.repository ?? store.repositories.first { $0.macID == route.macID && $0.id == reference.workspaceID }?.name
          cards.append(.pullRequest(id: id, ref: repository.map { "\($0)#\(number)" } ?? "#\(number)", title: reference.title,
                                    draft: pull?.draft ?? (reference.state == "draft"), checks: pull?.checks.map { (passed: $0.passed, total: $0.total) })
          {
            feed.open(pullRequest: number, title: reference.title, workspaceID: reference.workspaceID, on: route.macID, shell: shell, overlays: overlays)
            })
        }
      }
      // An answer ends where the next question starts: how long it took, with copy and read aloud.
      let next = index + 1 < messages.count ? messages[index + 1] : nil
      if message.kind == "REPLY", !running, next == nil || next?.kind == "USER", let reply = VoicePlaybackService.Reply(message: message, macID: route.macID,
                                                                                                                        conversationID: route.conversationID)
      {
        let took = asked.map { Talk.duration(Double(message.at - $0) / 1000) } ?? ""
        let reading = playback.reply == reply
        items.append(.meta(id: "\(message.id)-meta", text: took, copy: message.text, more: [
          .init(title: reading ? String(localized: "Stop reading") : String(localized: "Read aloud"), icon: reading ? "square" : "volume-2") {
            reading ? playback.stop() : playback.play(reply)
          },
        ]))
      }
      // What an answer delivered follows its meta line.
      items += cards
    }
    for item in progress.unshown {
      let message = item.message
      let id = message.id.uuidString
      switch item.delivery {
      case .queued:
        items.append(.queued(id: id, text: message.text, status: String(localized: "Queued · sends when \(mac.name) is back"), sendNow: nil) {
          Task { await sync.withdraw(message.id) }
        })
      case .sent:
        items.append(.bubble(id: id, text: message.text, generated: nil))
      case let .failed(retry):
        items.append(.bubble(id: id, text: message.text, generated: nil))
        items.append(.failed(id: "failed-\(id)", text: message.state.failure(reason: message.reason, mac: mac), retry: retry.map { retry in { send(message, as: retry) } }) {
          clear(message, mac: mac)
        })
      }
    }
    if let line = progress.line {
      items.append(.progress(line, mac: mac, address: address))
    }
    return items
  }

  private func title(_ read: ReadMessages?, progress: ChatProgress) -> String {
    read?.conversation.title ?? progress.unshown.first.map { Feed.firstLine($0.message.text) } ?? String(localized: "New chat")
  }

  /// What follows the read's messages: this phone's messages it doesn't show yet, without the failures the user cleared, and the
  /// line about the newest of them or the reply.
  private func progress(_ feed: Feed, mac: MacBadge) -> ChatProgress {
    let now = max(ticked, .now)
    let linked = LinkFacts(store: store, sync: sync).route(route.macID).isDirect
    var sent: [SentMessage] = []
    var stopped: Set<String> = []
    for entry in sync.outbox.visibleEntries.reversed() where entry.request.destinationMacID == route.macID {
      switch entry.request.operation {
      case let .assistantMessage(id, _, _) where id == route.conversationID && !store.clearedAnswers.contains(entry.id):
        if let message = SentMessage(entry, linked: linked, now: now) {
          sent.append(message)
        }
      case let .stop(.assistantReply(id, reply)) where id == route.conversationID && [.accepted, .working, .completed].contains(entry.state(now: now)):
        stopped.insert(reply)
      default: continue
      }
    }
    #if DEBUG
      if store.isPreview {
        sent = TalkFixture.sent(now: now)
      }
    #endif
    return ChatProgress(sent, read: sync.reads.state(address.query, macID: address.macID), stopped: stopped, away: feed.away(mac), retrying: retrying, now: now)
  }

  /// Retry on a failed message. Its failure goes with a new request, so it can't be sent again from here.
  private func send(_ message: SentMessage, as retry: ChatProgress.Retry) {
    guard let entry = sync.outbox.visibleEntries.first(where: { $0.id == message.id }), retrying.insert(message.id).inserted else { return }
    Task {
      switch retry {
      case .same:
        await sync.retryRequest(entry.id, store: store)
      case .again:
        _ = await CardSender(store: store, sync: sync, overlays: overlays).sendAgain(entry)
      }
      retrying.remove(message.id)
    }
  }

  /// A failed message's ✕, as on a Home card: one its Mac answered is set aside, and one that never arrived is taken back.
  private func clear(_ message: SentMessage, mac: MacBadge) {
    guard message.receiptAt == nil else { return store.clearAnswer(message.id) }
    Task {
      if await !sync.withdraw(message.id) {
        overlays.show(toast: String(localized: "Couldn’t take it back. \(mac.name) may already have it."))
      }
    }
  }

  private var address: ReadAddress {
    ReadAddress(macID: route.macID, query: .messages(conversationID: route.conversationID, limit: 50))
  }

  private var messages: ReadMessages? {
    guard case let .messages(value) = sync.reads.state(address.query, macID: address.macID).data else { return nil }
    return value
  }

  private func runningReply(_ read: ReadMessages?) -> String? {
    read?.conversation.runningReplyID
  }

  /// "Stopped" or "Guided" under each reply this phone stopped or guided, by reply; the newest request wins.
  private var replyLabels: [String: (icon: String, text: String)] {
    var labels: [String: (icon: String, text: String)] = [:]
    for entry in sync.outbox.visibleEntries.reversed() where entry.request.destinationMacID == route.macID {
      switch entry.request.operation {
      case let .stop(.assistantReply(_, replyID)): labels[replyID] = ("circle-stop", String(localized: "Stopped"))
      case let .steer(.assistantReply(_, replyID), _): labels[replyID] = ("navigation", String(localized: "Guided"))
      default: continue
      }
    }
    return labels
  }

  /// The newest reply once it has finished streaming.
  private func latestReply(_ read: ReadMessages?) -> VoicePlaybackService.Reply? {
    guard let last = read?.messages.last, last.id != read?.conversation.runningReplyID else { return nil }
    return VoicePlaybackService.Reply(message: last, macID: route.macID, conversationID: route.conversationID)
  }
}

/// The chat's composer. It owns the draft, so typing redraws only this bar, not the conversation above it. While a reply streams,
/// an empty field stops it and words guide it; commands and "+" wait for it to finish, as they start a task.
private struct ConversationComposer: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(Talk.self) private var talk
  let route: ChatRoute
  let mac: MacBadge
  let reply: String?
  let sent: () -> Void
  @State private var draft = ""

  var body: some View {
    Composer(id: route.id, prompt: reply == nil ? String(localized: "Ask \(mac.name)") : String(localized: "Guide this reply"), draft: $draft,
             more: reply == nil ? (label: "Attach an issue or pull request", action: { shell.shortcutsOpen.toggle() }) : nil,
             commands: reply == nil ? route.macID : nil, stop: reply.map { reply in (label: "Stop reply", action: { stop(reply) }) },
             sendLabel: reply == nil ? "Send" : "Guide this reply", maximumUnits: maximumUnits) { send(streaming: reply) }
  }

  /// Words that guide a running reply aren't a message, so the Mac holds them only to what any request can carry. A reply can start
  /// or end while someone talks, so this is asked as the words join.
  private func maximumUnits() -> Int {
    let query = ReadQuery.messages(conversationID: route.conversationID, limit: 50)
    guard case let .messages(chat) = sync.reads.state(query, macID: route.macID).data, chat.conversation.runningReplyID != nil else {
      return Composer.maximumMessageUnits
    }
    return .max
  }

  private func send(streaming reply: String?) {
    let text = draft.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !text.isEmpty, text.utf8.count <= RemoteRequest.maximumTextBytes else { return }
    let operation: RemoteOperation = reply.map { .steer(target: .assistantReply(conversationID: route.conversationID, replyID: $0), text: text) }
      ?? .assistantMessage(conversationID: route.conversationID, text: text, context: AssistantContext())
    // Taken out as sent, so it can't go twice; back if sending fails.
    draft = ""
    Task {
      if await CardSender(store: store, sync: sync, overlays: overlays).send(operation, to: route.macID) {
        talk.reviewing = nil
        sent()
      } else if draft.isEmpty {
        draft = text
      }
    }
  }

  private func stop(_ reply: String) {
    Task { await CardSender(store: store, sync: sync, overlays: overlays).send(.stop(target: .assistantReply(conversationID: route.conversationID, replyID: reply)), to: route.macID) }
  }
}

/// A task card posted in a chat, as Home draws it: the decision it waits on, else the card its Mac's Home has for it; a running
/// task with neither shows as Work's run card.
struct InlineTaskCard: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(HomeMemory.self) private var memory
  let task: TaskSummary
  let feed: Feed

  var body: some View {
    let home = feed.home(memory: memory)
    if let decision = feed.decisions.first(where: { $0.task?.id == task.id && $0.mac.id == task.macID }) {
      TaskDecisionCard(decision: decision)
    } else if let card = home.cards.first(where: { $0.mac.id == task.macID && ($0.card.taskID ?? $0.card.subject.taskID) == task.id }) {
      AssistantCard(item: card, actions: HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory, inPlace: true))
        .id(card.id)
    } else if let answer = memory.answer, answer.inPlace, answer.mac == task.macID, memory.kept[answer.key] != nil {
      // Until its Mac has it; then the Mac's receipt joins the chat.
      AnsweredReceipt(taskID: task.id, macID: task.macID, untilSent: true)
    } else if let result = feed.results.first(where: { $0.run.task.id == task.id && $0.run.mac.id == task.macID }) {
      ResultCard(result: result)
    } else {
      RunCard(run: feed.run(task))
    }
  }
}
