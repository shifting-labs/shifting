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

/// One message in a chat, as Slate draws it: who and when over the words, then what it links, reactions, its thread and how it went.
/// A hold on it opens what can be done with it.
struct ChatMessageRow: View {
  @Environment(Chats.self) private var chats
  @Environment(AppStore.self) private var store
  let row: ChatRow
  let you: GitHubUser
  /// The message it answers; nil inside when that isn't held here.
  var quoted: ChatRow??
  /// The other person has read up to here.
  var read = false
  /// Its thread has replies you haven't seen.
  var newReply = false
  /// Everyone in the group, whose names stand out.
  var named: Set<String> = []
  /// Only in a chat both sides opened.
  var canAct = false
  /// Opens its thread; nil where there are none.
  var openThread: (() -> Void)?
  /// The words it was found by, which are marked.
  var found: String?
  /// Just jumped to, so it stands out for a moment.
  var lit = false
  /// Goes to the message it answers or pinned.
  var go: (ChatMessage) -> Void = { _ in }
  let hold: () -> Void

  /// As wide as the face, which grows with the text.
  @ScaledMetric private var face: CGFloat = 32

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      if let day = row.day {
        ChatDivider(text: day)
      }
      if row.isNew {
        ChatDivider(text: String(localized: "New"), new: true)
      }
      if let review = row.review {
        ChatReviewRow(review: review, you: you.login)
      } else if let event = row.message?.event {
        line(event)
      } else {
        message
      }
    }
  }

  @ViewBuilder private func line(_ event: ChatMessage.Event) -> some View {
    let icon = switch event {
    case .joined, .added: "user-plus"
    case .left, .removed: "user-minus"
    case .renamed: "pencil"
    case .pinned: "pin"
    }
    let line = ChatLine(icon: icon, at: row.sentAt) { Text(row.message?.eventText(you: you.id) ?? "") }.accessibilityElement(children: .combine)
    if let pinned = quoted??.message {
      Button { go(pinned) } label: { line }.buttonStyle(.plain)
    } else {
      line
    }
  }

  private var message: some View {
    HStack(alignment: .top, spacing: 12) {
      if row.continued {
        Color.clear.frame(width: face, height: 1)
      } else {
        Avatar(repository: "", login: row.from.login, size: 32)
      }
      VStack(alignment: .leading, spacing: 8) {
        VStack(alignment: .leading, spacing: 2) {
          if !row.continued {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
              Text(row.from.login).slateText(.ui.weight(.semibold)).foregroundStyle(Slate.foreground).lineLimit(1)
              Text(ChatTime.clock(row.sentAt)).slateCaption().fixedSize()
              edited
            }
          }
          if let quoted {
            quote(quoted)
          }
          words
        }
        if let message = row.message, !message.deleted {
          ChatCards(text: message.text, from: message.from.login)
          if !message.reactions.isEmpty {
            reactions(message)
          }
        }
        if let replies = row.message?.replies, let openThread {
          thread(replies, open: openThread)
        }
        status
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      // As tall as its words: large text in a card would lose its last lines otherwise.
      .fixedSize(horizontal: false, vertical: true)
    }
    .padding(.top, row.continued ? 4 : 12)
    .background { Slate.muted.padding(.horizontal, -16).padding(.bottom, -8).opacity(lit ? 1 : 0) }
    .contentShape(Rectangle())
    .onLongPressGesture(minimumDuration: 0.4) {
      guard row.message?.deleted == false else { return }
      UIImpactFeedbackGenerator(style: .light).impactOccurred()
      hold()
    }
    .accessibilityElement(children: .contain)
    .accessibilityAction(named: "Reply, react and more") { hold() }
  }

  @ViewBuilder private var edited: some View {
    if row.message?.editedAt != nil, row.message?.deleted == false {
      Text("Edited").slateCaption()
    }
  }

  @ViewBuilder private var words: some View {
    if row.message?.deleted == true {
      Text("Message deleted").slateText(.muted).foregroundStyle(Slate.mutedForeground)
    } else {
      let cards = ChatCards.links(in: row.text)
      let text = ChatLink.without(commentsShown(cards), in: row.text)
      if !text.isEmpty {
        MarkdownView(text: ChatLink.linked(text, named: named) { chats.github.url($0, store: store) }, size: 14, style: .conversation, tags: tags(cards), found: found).foregroundStyle(Slate.foreground)
      }
      if row.continued {
        edited
      }
    }
  }

  /// The review comments whose words show in a card, so their links needn't.
  private func commentsShown(_ cards: [ChatLink]) -> Set<String> {
    Set(cards.filter {
      if case let .comment(item, id) = $0.kind {
        return chats.github.comment(item, id: id) != nil
      }
      return false
    }.map(\.id))
  }

  /// A tag for each pull request and issue with a card, which names its repository.
  private func tags(_ cards: [ChatLink]) -> [String: LinkTag] {
    cards.reduce(into: [:]) { tags, link in
      if case let .item(item) = link.kind, let mark = chats.github.item(item, store: store)?.mark {
        tags[item.key] = LinkTag(icon: mark.icon, color: mark.color, text: "#\(item.number)")
      }
    }
  }

  @ViewBuilder private func quote(_ quoted: ChatRow?) -> some View {
    if let message = quoted?.message {
      Button { go(message) } label: { quote(message.from.login, message.words) }.buttonStyle(.plain)
    } else {
      quote(quoted?.from.login, quoted.map { ChatText.words($0.text) } ?? String(localized: "An earlier message"))
    }
  }

  private func quote(_ who: String?, _ words: String) -> some View {
    VStack(alignment: .leading, spacing: 0) {
      if let who {
        Text(who).slateText(.caption).foregroundStyle(Slate.foreground)
      }
      Text(words).lineLimit(1)
    }
    .slateText(.caption.weight(.regular)).foregroundStyle(Slate.foreground)
    .padding(.horizontal, 10).padding(.vertical, 6).frame(maxWidth: .infinity, alignment: .leading)
    .background(Slate.fill, in: RoundedRectangle(cornerRadius: Slate.controlRadius)).padding(.vertical, 2)
    .accessibilityElement(children: .combine)
  }

  private func reactions(_ message: ChatMessage) -> some View {
    FlowRow(spacing: 8, lineSpacing: 8) {
      ForEach(message.reactions, id: \.emoji) { reaction in
        let mine = reaction.people.contains { $0.id == you.id }
        Button { chats.act(.react(message.id, reaction.emoji, on: !mine)) } label: {
          HStack(spacing: 6) {
            Text(reaction.emoji).font(.system(size: 14))
            Text(verbatim: "\(reaction.people.count)").monospacedDigit()
          }
          .slateText(.caption).foregroundStyle(Slate.foreground)
          .padding(.horizontal, 10).frame(minHeight: 28)
          .background(mine ? Slate.secondary : .clear, in: Capsule())
          .overlay { Capsule().strokeBorder(mine ? Slate.foreground : Slate.border, lineWidth: 1) }
          .contentShape(Rectangle().inset(by: -8))
        }
        .buttonStyle(.plain).disabled(!canAct)
        .accessibilityLabel("\(reaction.emoji) \(reaction.people.map { $0.id == you.id ? String(localized: "you") : $0.login }.joined(separator: ", "))")
      }
      if canAct {
        Button(action: hold) {
          DesignIcon("smile-plus", size: 14).foregroundStyle(Slate.mutedForeground).padding(.horizontal, 10).frame(minHeight: 28)
            .overlay { Capsule().strokeBorder(Slate.border, lineWidth: 1) }
            .contentShape(Rectangle().inset(by: -8))
        }
        .buttonStyle(.plain).accessibilityLabel("Add a reaction")
      }
    }
  }

  private func thread(_ replies: ChatMessage.Replies, open: @escaping () -> Void) -> some View {
    Button(action: open) {
      HStack(spacing: 8) {
        HStack(spacing: -4) {
          ForEach(replies.people.prefix(3), id: \.id) { Avatar(repository: "", login: $0.login, size: 20) }
        }
        Text(replies.count == 1 ? String(localized: "1 reply") : String(localized: "\(replies.count) replies")).slateText(.caption.weight(.semibold)).foregroundStyle(Slate.chatAccent).fixedSize()
        Text("Last reply \(ChatTime.listed(Date(milliseconds: replies.lastAt)))").slateCaption().lineLimit(1)
        if newReply {
          Text("New").slateText(.caption).foregroundStyle(Slate.chatAccent)
        }
      }
      .frame(minHeight: 28).contentShape(Rectangle().inset(by: -8))
    }
    .buttonStyle(.plain)
    .accessibilityElement(children: .combine)
  }

  @ViewBuilder private var status: some View {
    if let outgoing = row.outgoing {
      if outgoing.unsent {
        HStack(spacing: 12) {
          HStack(spacing: 4) {
            DesignIcon("circle-alert", size: 14)
            Text("Not sent")
          }
          Button("Try again") { chats.sendAgain(outgoing) }.underline()
          Button("Discard") { chats.discard(outgoing.id) }.underline()
        }
        .buttonStyle(.plain).slateText(.caption).foregroundStyle(Slate.destructive).frame(minHeight: 28)
      } else {
        HStack(spacing: 4) {
          DesignIcon("clock", size: 14)
          Text("Sending…")
        }
        .slateCaption()
      }
    } else if read {
      HStack(spacing: 4) {
        DesignIcon("check", size: 14)
        Text("Read")
      }
      .slateCaption()
    }
    if let message = row.message, !message.deleted {
      ChatPostedLine(message: message, you: you.id)
    }
  }
}

/// Whether a message in a thread also went to the review thread on GitHub it's about.
private struct ChatPostedLine: View {
  @Environment(Chats.self) private var chats
  @Environment(\.openURL) private var openURL
  let message: ChatMessage
  let you: Int64

  var body: some View {
    let reply = message.from.id == you ? chats.replies[message.id] : nil
    let posted: String? = if case let .posted(url)? = reply {
      message.posted ?? url
    } else {
      message.posted
    }
    if let posted, let url = URL(string: posted), let link = ChatLink.links(in: posted).first, case let .comment(item, _) = link.kind {
      Button { openURL(url) } label: {
        line("git-pull-request", message.from.id == you ? String(localized: "You also posted this to the review thread on #\(String(item.number))")
          : String(localized: "\(message.from.login) also posted this to the review thread on #\(String(item.number))"))
      }
      .buttonStyle(.plain)
    } else if case .posting? = reply {
      line("clock", String(localized: "Posting on GitHub…"))
    } else if case let .failed(reason)? = reply {
      line("circle-alert", String(localized: "Not posted on GitHub: \(reason)"), color: Slate.destructive)
    }
  }

  private func line(_ icon: String, _ text: String, color: Color = Slate.mutedForeground) -> some View {
    HStack(alignment: .firstTextBaseline, spacing: 4) {
      DesignIcon(icon, size: 14).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 2 }
      Text(text).multilineTextAlignment(.leading)
    }
    .slateText(.caption.weight(.regular)).foregroundStyle(color)
  }
}

/// A day, or where the new messages start: the words, then a line.
struct ChatDivider: View {
  let text: String
  var new = false

  var body: some View {
    HStack(spacing: 12) {
      Text(text).slateText(.caption.weight(.semibold)).foregroundStyle(new ? Slate.chatAccent : Slate.mutedForeground).fixedSize()
      Rectangle().fill(new ? Slate.chatAccent.opacity(0.4) : Slate.border).frame(height: 1)
    }
    .padding(.top, 16)
    .accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
  }
}

/// What a hold on a message offers: GitHub's reactions, then answering it, and what its writer or an admin can do.
struct ChatMessageSheet: View {
  @Environment(Chats.self) private var chats
  @Environment(Overlays.self) private var overlays
  let message: ChatMessage
  let you: Int64
  let canAct: Bool
  /// Whether this person may delete what others wrote.
  let admin: Bool
  /// What deleting it does to the others.
  let deleting: String
  /// Whether it's pinned, and pins or unpins it for everyone; nil where it can't be.
  var pin: (on: Bool, turn: () -> Void)?
  let reply: () -> Void
  var openThread: (() -> Void)?
  let edit: () -> Void

  var body: some View {
    let mine = message.reactions.first { $0.people.contains { $0.id == you } }?.emoji
    if canAct {
      HStack(spacing: 0) {
        ForEach(GitHubClient.reactionNames.compactMap { ReactionRow.emoji[$0] }, id: \.self) { emoji in
          Button {
            overlays.dismiss()
            chats.act(.react(message.id, emoji, on: emoji != mine))
          } label: {
            Text(emoji).font(.system(size: 24)).frame(maxWidth: .infinity, minHeight: 44).contentShape(Rectangle())
              .background(emoji == mine ? Slate.secondary : .clear, in: RoundedRectangle(cornerRadius: Slate.controlRadius))
          }
          .buttonStyle(.plain).accessibilityAddTraits(emoji == mine ? .isSelected : [])
        }
      }
      SlateDivider()
    }
    VStack(alignment: .leading, spacing: 0) {
      if canAct {
        action("corner-up-left", String(localized: "Reply"), reply)
        if let openThread {
          action("messages-square", String(localized: "Reply in thread"), openThread)
        }
        if let pin {
          action(pin.on ? "pin-off" : "pin", pin.on ? String(localized: "Unpin message") : String(localized: "Pin message"), pin.turn)
        }
      }
      action("copy", String(localized: "Copy text")) {
        UIPasteboard.general.string = message.text
        overlays.show(toast: String(localized: "Copied"))
      }
      if message.from.id == you {
        action("pencil", String(localized: "Edit"), edit)
      }
      if message.from.id == you || admin {
        action("trash-2", String(localized: "Delete"), color: Slate.destructive) {
          overlays.alert(message.from.id == you ? String(localized: "Delete this message?") : String(localized: "Delete this message from \(message.from.login)?"), message: deleting,
                         actions: [.init(title: String(localized: "Delete"), destructive: true) { chats.act(.delete(message.id)) }])
        }
      }
    }
  }

  private func action(_ icon: String, _ title: String, color: Color = Slate.foreground, _ perform: @escaping () -> Void) -> some View {
    Button {
      overlays.dismiss()
      perform()
    } label: {
      SheetRow {
        DesignIcon(icon, size: 16).foregroundStyle(color)
        Text(title).foregroundStyle(color)
      }
    }
    .buttonStyle(.plain)
  }
}
