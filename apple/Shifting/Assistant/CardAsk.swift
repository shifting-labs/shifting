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

/// The Ask field, a card footer's second row: a tap moves the composer into the card; a press held 0.45 s listens, and on release
/// its words wait in the card's composer.
struct AskPill: View {
  @Environment(Talk.self) private var talk
  let placeholder: String
  let key: String
  let ask: (String?) -> Void

  var body: some View {
    let target = "ask:\(key)"
    let listening = talk.target == target && talk.isRecording
    HStack(spacing: 8) {
      if listening {
        Pulse(size: 16, color: Slate.foreground)
      }
      Text(listening ? String(localized: "Listening…") : placeholder).lineLimit(1).truncationMode(.tail)
        .foregroundStyle(listening ? Slate.foreground : Slate.mutedForeground)
    }
    .slateText(.muted)
    .padding(.horizontal, 12)
    .slateField()
    .contentShape(Rectangle())
    .modifier(TalkHold(target: target, delay: .milliseconds(450), sends: false, tap: { ask(nil) }, send: { ask($0) }, edit: { ask($0) }))
    // The pill has no room to show heard words or count them down, so they go to the composer as soon as they're heard.
    .onChange(of: heard(target)) { _, heard in
      if heard {
        talk.edit()
      }
    }
    .accessibilityElement()
    .accessibilityLabel("\(placeholder) Press and hold to talk.")
    .accessibilityAddTraits(.isButton)
    .accessibilityAction { ask(nil) }
  }

  private func heard(_ target: String) -> Bool {
    if talk.target == target, case .pending = talk.phase {
      true
    } else {
      false
    }
  }
}

/// A message of a card's thread: the user's words, or the Assistant's or the reviewer's answer.
struct ThreadMessage: Identifiable, Equatable {
  let id: String
  let mine: Bool
  let text: String
  let at: Date
}

/// A card's thread with the Assistant: every message while the composer is in the card, else one line that opens in place; then,
/// while asking, the composer itself.
struct CardThreadView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(HomeMemory.self) private var memory
  let key: String
  let mac: MacBadge
  let workspaceID: String?
  /// The card's conversation as its Mac's Home read names it.
  let thread: String?
  let subject: String
  let placeholder: String
  /// A pick offers three quick asks before anything is asked.
  let quick: Bool
  /// Where the card's drafted reply goes, when it has one the user can edit.
  var draftTo: HomeSubject?
  let actions: HomeActions
  @State private var open = false

  /// The conversation: the read's, or the one an ask's receipt named before the next read.
  private var conversation: String? {
    thread ?? Feed.newestAsk(in: sync.outbox.visibleEntries, mac: mac.id, card: cardID)?.receipt?.result?.id
  }

  private var cardID: String {
    String(key.split(separator: "/", maxSplits: 1).last ?? Substring(key))
  }

  private var messages: [ThreadMessage] {
    var read: [ThreadMessage] = []
    if let conversation, case let .messages(page) = sync.reads.state(.messages(conversationID: conversation, limit: 30), macID: mac.id).data {
      read = page.messages.filter { ["USER", "REPLY", "FAILURE"].contains($0.kind) }
        .map { ThreadMessage(id: $0.id, mine: $0.kind == "USER", text: $0.text, at: Date(milliseconds: $0.at)) }
    }
    let mine = Set(read.filter(\.mine).map(\.text))
    let pending = (memory.pendingAsks[key] ?? []).filter { !mine.contains($0.text) }
      .map { ThreadMessage(id: "pending-\($0.at.timeIntervalSince1970)", mine: true, text: $0.text, at: $0.at) }
    return read + pending
  }

  private var replying: Bool {
    guard let last = messages.last else { return false }
    if last.mine {
      return true
    }
    if let conversation, case let .messages(page) = sync.reads.state(.messages(conversationID: conversation, limit: 30), macID: mac.id).data {
      return page.conversation.runningReplyID != nil
    }
    return false
  }

  var body: some View {
    let asking = memory.asking?.key == key && memory.asking?.finding == nil
    let messages = messages
    VStack(alignment: .leading, spacing: 16) {
      if asking || open {
        if !messages.isEmpty || replying {
          ThreadList(messages: messages, answerer: String(localized: "Assistant"), replying: replying && asking, macID: mac.id, workspaceID: workspaceID)
        }
      } else if !messages.isEmpty {
        Button { withAnimation(.easeOut(duration: 0.16)) { open = true } } label: {
          HStack(spacing: 8) {
            DesignIcon("messages-square", size: 16)
            Text(foldLine(messages)).lineLimit(1).truncationMode(.tail).frame(maxWidth: .infinity, alignment: .leading)
            DesignIcon("chevron-down", size: 16)
          }
          .slateText(.muted).foregroundStyle(Slate.mutedForeground)
          .frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityValue(String(localized: "Collapsed"))
      }
      if asking, memory.asking?.editing == true, let draftTo {
        // Editing the drafted reply: Send keeps the words on the card, and its option posts them.
        InCardComposer(key: key, answerer: draftTo.ref, icon: draftTo.look.icon, subject: String(localized: "draft"), placeholder: String(localized: "Edit the reply…"),
                       quick: [], typed: memory.asking?.typed)
        { text in
          memory.drafts[key] = text
          withAnimation(.easeOut(duration: 0.2)) { memory.asking = nil }
        }
      } else if asking {
        InCardComposer(key: key, answerer: String(localized: "Assistant"), subject: subject, placeholder: placeholder,
                       quick: quick && !messages.contains(where: \.mine) ? [String(localized: "What’s this item?"), String(localized: "Why does it need me?"),
                                                                            String(localized: "Why do you recommend it?")] : [],
                       typed: memory.asking?.typed)
        { text in
          memory.pendingAsks[key, default: []].append(HomeMemory.Pending(text: text, at: .now))
          actions.send(card: cardID, option: "ask", text: text, mac: mac)
        }
      }
    }
    // The gap to the footer, which isn't there while asking; with nothing in it, the thread takes no room.
    .padding(.bottom, asking || messages.isEmpty ? 0 : 12)
    .modifier(ReadPolling(addresses: conversation.map { [ReadAddress(macID: mac.id, query: .messages(conversationID: $0, limit: 30))] } ?? [],
                          interval: .seconds(replying ? 5 : 20)))
    .onChange(of: asking) { _, now in
      // On leaving, the thread folds to one line.
      if !now {
        open = false
      }
    }
  }

  private func foldLine(_ messages: [ThreadMessage]) -> String {
    let count = messages.count == 1 ? String(localized: "1 message") : String(localized: "\(messages.count) messages")
    return messages.last { !$0.mine }.map { "\(count) · " + String(localized: "Assistant: \($0.text.plainLine)") } ?? count
  }
}

/// A finding's thread with the reviewer, and the composer while it sits in that finding.
struct FindingThread: View {
  @Environment(HomeMemory.self) private var memory
  let finding: HomeFinding
  let key: String
  let mac: MacBadge
  let card: HomeCard
  let asking: Bool
  let actions: HomeActions

  var body: some View {
    let pendingKey = "\(key)#\(finding.id)"
    let read = finding.messages.enumerated().map { ThreadMessage(id: "\(finding.id)-\($0.offset)", mine: $0.element.mine, text: $0.element.text,
                                                                 at: Date(milliseconds: $0.element.at)) }
    let mine = Set(read.filter(\.mine).map(\.text))
    let messages = read + (memory.pendingAsks[pendingKey] ?? []).filter { !mine.contains($0.text) }
      .map { ThreadMessage(id: "pending-\($0.at.timeIntervalSince1970)", mine: true, text: $0.text, at: $0.at) }
    let replying = finding.replying || messages.last?.mine == true
    VStack(alignment: .leading, spacing: 16) {
      if !messages.isEmpty {
        ThreadList(messages: messages, answerer: String(localized: "Reviewer"), replying: replying, macID: mac.id, workspaceID: card.subject.workspaceID)
      }
      if asking {
        InCardComposer(key: pendingKey, answerer: String(localized: "Reviewer"), subject: [finding.label, finding.place].compactMap(\.self).joined(separator: " · "),
                       placeholder: String(localized: "Ask the reviewer about this finding…"), quick: [], typed: nil)
        { text in
          memory.pendingAsks[pendingKey, default: []].append(HomeMemory.Pending(text: text, at: .now))
          actions.send(card: card.id, option: "finding.ask:\(finding.label)", text: text, mac: mac)
        }
      }
    }
  }
}

/// Messages as the design's thread: a face, the name and time, the words; then who is answering, with a spinner.
struct ThreadList: View {
  let messages: [ThreadMessage]
  let answerer: String
  let replying: Bool
  /// Where the thread is, which says whose face the user's own messages show.
  let macID: UUID
  let workspaceID: String?

  var body: some View {
    VStack(alignment: .leading, spacing: 16) {
      ForEach(messages) { message in
        HStack(alignment: .top, spacing: 8) {
          if message.mine {
            ViewerFace(macID: macID, workspaceID: workspaceID)
          } else {
            ThreadMark { DesignIcon("sparkles", size: 12).foregroundStyle(Slate.brandText) }
          }
          VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
              Text(message.mine ? String(localized: "You") : answerer).font(SlateText.ui.font).foregroundStyle(Slate.foreground)
              Text(Feed.clock(message.at))
            }
            .slateCaption()
            // Replies are Markdown, with links to the items they name, as in a chat.
            MarkdownView(text: message.text, size: 15, style: .conversation).foregroundStyle(Slate.foreground)
          }
        }
        .accessibilityElement(children: .combine)
      }
      if replying {
        HStack(spacing: 8) {
          Spinner(size: 16, icon: "loader-circle", color: Slate.mutedForeground)
          Text("\(answerer) is replying…")
        }
        .slateText(.muted).foregroundStyle(Slate.mutedForeground).padding(.leading, 4).frame(minHeight: 24)
        .accessibilityElement(children: .combine)
      }
    }
  }
}

/// The user's avatar beside their own messages, as on the Mac, or "Y" while no login is known. A view of its own, so a new catalog
/// redraws this and not the messages.
private struct ViewerFace: View {
  @Environment(AppStore.self) private var store
  let macID: UUID
  let workspaceID: String?

  var body: some View {
    if let viewer = store.viewer(macID: macID, workspaceID: workspaceID) {
      // As wide as the answerer's mark at every text size, so the words line up.
      Avatar(repository: viewer.repository, login: viewer.login, size: 24).dynamicTypeSize(.large)
    } else {
      ThreadMark { Text("Y").slateText(.caption.weight(.regular)).foregroundStyle(Slate.foreground) }
    }
  }
}

private struct ThreadMark<Mark: View>: View {
  @ViewBuilder var mark: Mark

  var body: some View {
    mark.frame(width: 24, height: 24).overlay { Circle().strokeBorder(Slate.border, lineWidth: 1) }
  }
}

/// The composer inside a card: "To ✦ Assistant · subject" with Leave, a pick's quick asks, the field and Send. Hold the field to
/// talk, as the bottom composer does.
struct InCardComposer: View {
  @Environment(HomeMemory.self) private var memory
  @Environment(Shell.self) private var shell
  @Environment(Talk.self) private var talk
  let key: String
  let answerer: String
  var icon = "sparkles"
  let subject: String
  let placeholder: String
  let quick: [String]
  let typed: String?
  let send: (String) -> Void
  @State private var text = ""
  @FocusState private var focused: Bool
  /// A quick ask or Send went since the field last had the keyboard, so losing it doesn't close the box over the reply.
  @State private var sent = false

  var body: some View {
    let field = "ask-\(key)"
    VStack(alignment: .leading, spacing: 4) {
      HStack(spacing: 4) {
        Text("To").foregroundStyle(Slate.mutedForeground).fixedSize()
        HStack(spacing: 4) {
          DesignIcon(icon, size: 12)
          Text(answerer).font(SlateText.caption.font)
        }
        // The accent names AI; a drafted reply goes to a pull request.
        .foregroundStyle(icon == "sparkles" ? Slate.brandText : Slate.foreground).fixedSize()
        Text("· \(subject)").foregroundStyle(Slate.mutedForeground).lineLimit(1).truncationMode(.tail).frame(maxWidth: .infinity, alignment: .leading)
        Button("Leave") { withAnimation(.easeOut(duration: 0.2)) { memory.asking = nil } }.buttonStyle(SlateButtonStyle(kind: .ghost)).fixedSize()
      }
      .slateText(.caption.weight(.regular))
      // One line; past this size its fixed words would push the whole page wider than the screen.
      .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
      if !quick.isEmpty {
        FlowRow(spacing: 8, lineSpacing: 8) {
          ForEach(quick, id: \.self) { ask in
            Button {
              sent = true
              send(ask)
            } label: { Text(ask).font(SlateText.muted.font) }.buttonStyle(SlateButtonStyle(kind: .outline))
          }
        }
        .padding(.bottom, 8)
      }
      HStack(alignment: .bottom, spacing: 8) {
        TextField(placeholder, text: $text, prompt: Text(placeholder).foregroundStyle(Slate.mutedForeground), axis: .vertical).lineLimit(1 ... 5)
          .slateText(.muted).foregroundStyle(Slate.foreground)
          .focused($focused).submitLabel(.send)
          .onSubmit(submit)
          .measuredOnce()
          .padding(.vertical, 8)
          .frame(minHeight: 44)
        SlateSendButton(label: "Send", action: submit)
          .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
          .padding(.vertical, 6)
      }
      .padding(.leading, 12).padding(.trailing, 6)
      .slateField()
      .modifier(TalkHold(target: field, active: text.isEmpty, tap: { focused = true }, send: { words in text = words; submit() }, edit: { words in text = words }))
    }
    .padding(EdgeInsets(top: 0, leading: 12, bottom: 8, trailing: 8))
    .overlay { RoundedRectangle(cornerRadius: Slate.insetRadius).strokeBorder(Slate.foreground, lineWidth: 1) }
    .id(field)
    .onOpen {
      if let typed, text.isEmpty {
        text = typed
      }
      focused = !memory.frozen
    }
    // A tap elsewhere leaves an empty box, as the Guide box does; with words in it, it stays open without the keyboard.
    .onChange(of: focused) { _, now in
      if now {
        shell.editingField = field
        sent = false
      } else if text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, talk.target != field {
        Task { @MainActor in
          // After the tap's own button, so a quick ask sent by that tap keeps the box open for its reply.
          try? await Task.sleep(for: .milliseconds(150))
          if !focused, !sent, text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, talk.target != field {
            withAnimation(.easeOut(duration: 0.2)) { memory.asking = nil }
          }
        }
      }
    }
  }

  private func submit() {
    let words = text.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !words.isEmpty else { return }
    text = ""
    sent = true
    send(words)
  }
}

extension Feed {
  /// The newest question this phone asked in a card, whose receipt names the card's conversation before the next Home read does.
  static func newestAsk(in entries: [OutboxEntry], mac: UUID, card: String) -> OutboxEntry? {
    entries.first { entry in
      guard entry.request.destinationMacID == mac, case let .homeAction(id, option, _, _) = entry.request.operation else { return false }
      return id == card && option == "ask" && entry.receipt?.result?.kind == .assistantMessage
    }
  }
}
