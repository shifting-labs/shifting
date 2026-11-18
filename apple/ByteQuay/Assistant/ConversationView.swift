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
import ByteQuaySync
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

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let mac = feed.mac(route.macID)
    let read = messages
    // Worked out once per render, not once per message.
    let pending = pending(read)
    let labels = replyLabels
    ScrollViewReader { scroller in
      ScrollView {
        LazyVStack(alignment: .leading, spacing: 14) {
          let lastUser = read?.messages.last { $0.kind == "USER" }?.id
          ForEach(read?.messages ?? [], id: \.id) { message in
            row(message, feed: feed, label: labels[message.id], running: read?.conversation.runningReplyID == message.id, delivered: message.id == lastUser && pending.isEmpty)
          }
          ForEach(pending, id: \.id) { entry in
            if case let .assistantMessage(_, text, _) = entry.request.operation {
              UserBubble(text: text, delivery: entry.id == pending.last?.id ? Delivery.of(entry, mac: mac) : nil)
            }
          }
          Color.clear.frame(height: 1).id("end")
        }
        .padding(.horizontal, 16).padding(.top, 4).padding(.bottom, 20)
      }
      .scrollDismissesKeyboard(.interactively)
      // A tap anywhere above the composer closes its "@" shortcuts.
      .simultaneousGesture(TapGesture().onEnded { shell.shortcutsOpen = false })
      .onChange(of: (read?.messages.count ?? 0) + pending.count) { _, _ in withAnimation { scroller.scrollTo("end", anchor: .bottom) } }
      .modifier(KeepsEditingFieldVisible(scroller: scroller))
      .onAppear { scroller.scrollTo("end", anchor: .bottom) }
    }
    .safeAreaInset(edge: .top, spacing: 0) { header(mac) }
    .safeAreaInset(edge: .bottom, spacing: 0) {
      ConversationComposer(route: route, mac: mac, reply: runningReply(read)) { awaitingReply = true }
    }
    .background(BQ.page)
    .toolbar(.hidden, for: .navigationBar)
    .hidesTabBar()
    .modifier(ReadPolling(addresses: [ReadAddress(macID: route.macID, query: .messages(conversationID: route.conversationID, limit: 50))], interval: .seconds(20)))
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
    .onChange(of: pending.isEmpty, initial: true) { _, empty in
      if !empty {
        awaitingReply = true
      }
    }
    .onChange(of: latestReply(read)?.messageID) { old, _ in
      guard let reply = latestReply(read), old != nil || awaitingReply else { return }
      awaitingReply = false
      if UserDefaults.standard.bool(forKey: Talk.readAloudKey) {
        playback.play(reply)
      }
    }
    .onDisappear {
      shell.shortcutsOpen = false
      playback.stop()
      if shell.openChat == route {
        shell.openChat = nil
      }
    }
  }

  private func header(_ mac: MacBadge) -> some View {
    HStack(spacing: 8) {
      GlassButton(icon: "chevron-left", label: "Assistant") { dismiss() }
      VStack(spacing: 1) {
        Text(title).bqFont(16, 21, weight: .semibold, relativeTo: .headline).lineLimit(1).foregroundStyle(BQ.fg)
        MacLabel(mac: mac).bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
      }
      .frame(maxWidth: .infinity)
      GlassButton(icon: "messages-square", label: "Chats") { shell.drawerOpen = true }
    }
    .padding(.horizontal, 12).padding(.top, -BQ.headerLift).padding(.bottom, 4)
    .background(BQ.page)
  }

  /// A message in the Mac's read reached it; the latest of yours says so.
  @ViewBuilder private func row(_ message: ReadMessage, feed: Feed, label: (icon: String, text: String)?, running: Bool, delivered: Bool) -> some View {
    if message.kind == "USER" {
      UserBubble(text: message.text, delivery: delivered ? Delivery(icon: "check", label: String(localized: "Delivered"), tone: .info) : nil)
    } else {
      VStack(alignment: .leading, spacing: 4) {
        if !message.text.isEmpty {
          (Text(message.text) + Text(running ? " ▍" : "").foregroundColor(BQ.fg2))
            .bqFont(17, 24).foregroundStyle(BQ.fg).textSelection(.enabled)
        }
        if let label {
          HStack(spacing: 5) { DesignIcon(label.icon, size: 13); Text(label.text) }.bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
        }
        if !running, let reply = VoicePlaybackService.Reply(message: message, macID: route.macID, conversationID: route.conversationID) {
          HStack(spacing: 2) {
            Button {
              UIPasteboard.general.string = message.text
              overlays.show(toast: String(localized: "Copied"))
            } label: { DesignIcon("copy", size: 17).frame(width: 40, height: 40) }
              .accessibilityLabel("Copy")
            Button { playback.reply == reply ? playback.stop() : playback.play(reply) } label: {
              DesignIcon(playback.reply == reply ? "square" : "volume-2", size: 17).frame(minWidth: 40, minHeight: 40)
            }
            .accessibilityLabel(playback.reply == reply ? "Stop playback" : "Play reply")
          }
          .buttonStyle(.plain).foregroundStyle(BQ.fg2).padding(.leading, -10)
        }
      }
      ForEach(Array((message.references ?? []).enumerated()), id: \.offset) { _, reference in
        if reference.kind == "task", let id = reference.taskID, let task = store.tasks.first(where: { $0.macID == route.macID && $0.id == id }) {
          InlineTaskCard(task: task, feed: feed)
        }
      }
    }
  }

  private var title: String {
    if let read = messages {
      return read.conversation.title
    }
    if case let .assistantMessage(_, text, _) = pending(messages).first?.request.operation {
      return Feed.firstLine(text)
    }
    return String(localized: "New chat")
  }

  private var messages: ReadMessages? {
    guard case let .messages(value) = sync.reads.state(.messages(conversationID: route.conversationID, limit: 50), macID: route.macID).data else { return nil }
    return value
  }

  /// Messages this phone sent that the Mac's read doesn't show yet.
  private func pending(_ read: ReadMessages?) -> [OutboxEntry] {
    let shown = Set(read?.messages.map(\.id) ?? [])
    return sync.outbox.visibleEntries.filter { entry in
      guard entry.request.destinationMacID == route.macID, case let .assistantMessage(id, _, _) = entry.request.operation, id == route.conversationID else { return false }
      return entry.receipt?.result.map { !shown.contains($0.id) } ?? true
    }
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

/// The chat's composer. It owns the draft, so typing redraws only this bar, not the conversation above it.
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
  @FocusState private var focused: Bool

  var body: some View {
    VStack(spacing: 8) {
      // A command starts a task, so it isn't offered while guiding a reply.
      if reply == nil, talk.target != route.id {
        TaskCommandSuggestions(draft: $draft, macID: route.macID) { focused = true }
      }
      VStack(alignment: .leading, spacing: 0) {
        VStack(alignment: .leading, spacing: 0) {
          if talk.target == route.id {
            TalkPanel(verb: "Sending", now: "Send")
          } else {
            if talk.reviewing == route.id, !draft.isEmpty {
              DictatedLabel().padding(.top, 8)
            }
            TextField(reply == nil ? "Message the Assistant" : "Guide this reply", text: $draft.sendingOnReturn { send(streaming: reply) }, axis: .vertical)
              .composerLines().bqFont(17, 22).foregroundStyle(BQ.fg)
              .padding(.top, 8).padding(.trailing, 6).padding(.bottom, 4)
              .focused($focused).submitLabel(.send)
              .accessibilityLabel("Message")
          }
        }
        .contentShape(Rectangle())
        // Holding the message talks, as Hold to talk does; a tap types.
        .modifier(TalkHold(target: route.id, delay: .milliseconds(450), active: reply == nil && !focused && (talk.target != route.id || talk.isRecording),
                           tap: { focused = true }, send: { text in
                             draft = text
                             send(streaming: nil)
                           }, edit: { text in
                             draft = text
                             focused = true
                           }))
        HStack(spacing: 6) {
          MacPill(mac: mac, locked: true) {}
          if reply == nil {
            ShortcutsButton()
          }
          if let reply {
            Spacer(minLength: 0)
            // Words typed while it answers guide the reply; without any, the button stops it.
            if draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
              Button { stop(reply) } label: {
                RoundedRectangle(cornerRadius: 3).fill(BQ.inverse).frame(width: 12, height: 12)
                  .frame(width: 40, height: 40).background(BQ.fg, in: Circle())
              }
              .buttonStyle(.plain).accessibilityLabel("Stop reply")
            } else {
              SendButton(text: draft, label: "Guide this reply") { send(streaming: reply) }
            }
          } else {
            HoldToTalkButton(target: route.id) { text in
              draft = text
              send(streaming: nil)
            } edit: { text in
              draft = text
              focused = true
            }
            SendButton(text: draft) { send(streaming: nil) }
          }
        }
        .frame(minHeight: 44)
      }
      .padding(EdgeInsets(top: 6, leading: 14, bottom: 6, trailing: 6))
      .background(BQ.surface, in: RoundedRectangle(cornerRadius: 26))
      .overlay { RoundedRectangle(cornerRadius: 26).strokeBorder(BQ.line, lineWidth: 1) }
      .shadow(color: .black.opacity(0.08), radius: 10, y: 4)
    }
    .padding(.horizontal, 10).padding(.top, 10)
    .padding(.bottom, shell.keyboardVisible ? 8 : -8)
    .background(LinearGradient(stops: [.init(color: BQ.page.opacity(0), location: 0), .init(color: BQ.page, location: 0.28)], startPoint: .top, endPoint: .bottom))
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

/// Your message: a pill-colored bubble at the right, with its delivery on the latest one.
struct UserBubble: View {
  let text: String
  let delivery: Delivery?

  var body: some View {
    VStack(alignment: .trailing, spacing: 5) {
      TrailingFraction {
        Text(text).bqFont(17, 23).foregroundStyle(BQ.fg).textSelection(.enabled)
          .padding(.horizontal, 15).padding(.vertical, 10)
          .background(BQ.pill, in: RoundedRectangle(cornerRadius: 20))
      }
      delivery?.chip
    }
    .frame(maxWidth: .infinity, alignment: .trailing)
  }
}

/// A task card posted in a chat, the same as on the Assistant page.
struct InlineTaskCard: View {
  let task: TaskSummary
  let feed: Feed

  var body: some View {
    if let decision = feed.decisions.first(where: { $0.task?.id == task.id && $0.mac.id == task.macID }) {
      DecisionCard(decision: decision)
    } else if let result = feed.results.first(where: { $0.run.task.id == task.id && $0.run.mac.id == task.macID }) {
      ResultCard(result: result)
    } else {
      RunCard(run: feed.run(task))
    }
  }
}
