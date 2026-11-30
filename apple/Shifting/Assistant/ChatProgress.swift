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
import SwiftUI

/// A message this phone sent to a chat, as its saved request and the Mac's receipt tell it.
struct SentMessage: Identifiable, Equatable {
  let id: UUID
  let text: String
  let sentAt: Date
  let state: OutboxEntry.State
  /// Going or gone through iCloud, not over the link.
  var iCloud = false
  /// The Mac's id for it, once its receipt names one.
  var messageID: String?
  /// The receipt's words, such as why the Mac refused it.
  var reason: String?
  /// When its receipt last changed.
  var receiptAt: Date?
}

extension SentMessage {
  init?(_ entry: OutboxEntry, linked: Bool, now: Date) {
    guard case let .assistantMessage(_, text, _) = entry.request.operation else { return nil }
    self.init(id: entry.id, text: text, sentAt: entry.request.createdAt, state: entry.state(now: now), iCloud: entry.throughICloud(linked: linked),
              messageID: entry.receipt?.result?.id, reason: entry.receipt?.message, receiptAt: entry.receipt.map { Date(milliseconds: $0.updatedAt) })
  }
}

/// What a chat shows after its read's messages: the ones this phone sent that the read doesn't show yet, then one line about the
/// newest of them or the reply on its way. It comes only from saved requests and the read, so it is the same once the chat or the
/// app reopens.
struct ChatProgress: Equatable {
  enum Retry: Equatable {
    /// The same request once more, which the Mac runs at most once.
    case same
    /// A new request, as the first one never ran.
    case again
  }

  enum Delivery: Equatable {
    /// On its way, or its Mac has it.
    case sent
    /// Waits on this phone or in iCloud for its Mac to be back.
    case queued
    /// It didn't send, or no one can tell; only a failure that can't run twice has a retry.
    case failed(Retry?)
  }

  enum Line: Equatable {
    case sending
    case iCloud(slow: Bool)
    case replying
    /// No news of the reply for a while, or its Mac is away.
    case gap(PageGap)
  }

  struct Unshown: Identifiable, Equatable {
    let message: SentMessage
    let delivery: Delivery
    var id: UUID {
      message.id
    }
  }

  /// Oldest first.
  let unshown: [Unshown]
  let line: Line?
  /// When time alone next changes this.
  let changesAt: Date?

  /// How long news of a reply keeps its spinner: a reply ends within three minutes, and the read after it takes a while to come.
  private static let newsLasts: TimeInterval = 300
  /// A read taken this soon after the Mac got a message may be from before its reply began.
  private static let replyStarts: TimeInterval = 5
  /// How far behind this phone's clock the Mac's may be when its message is matched by its words.
  private static let clocksDiffer: TimeInterval = 60

  /// `sent` is oldest first, without the failures the user cleared. `stopped` holds the replies this phone stopped, and `retrying`
  /// the messages a tap on Retry is sending.
  init(_ sent: [SentMessage], read: ReadViewState, stopped: Set<String> = [], away: MacReach? = nil, retrying: Set<UUID> = [], now: Date) {
    let chat: ReadMessages? = if case let .messages(value) = read.data {
      value
    } else {
      nil
    }
    let unshown = Self.unshown(sent, in: chat?.messages ?? [], readAt: read.generatedAt, now: now).map { message in
      Unshown(message: message, delivery: Self.delivery(message, away: away != nil, retrying: retrying.contains(message.id), now: now))
    }
    self.unshown = unshown
    var changes = unshown.filter { $0.delivery == .sent && $0.message.travels && $0.message.state != .cloudSubmitted }
      .map { $0.message.sentAt.addingTimeInterval(Feed.answerTimeout) }
    if let travelling = unshown.last(where: { $0.delivery == .sent && $0.message.travels })?.message {
      line = travelling.iCloud ? .iCloud(slow: now.timeIntervalSince(travelling.sentAt) >= Feed.slowICloud) : .sending
      changes.append(travelling.sentAt.addingTimeInterval(Feed.slowICloud))
    } else if let news = Self.replyNews(unshown, chat: chat, readAt: read.generatedAt, stopped: stopped) {
      if let away {
        // A Queued row already says its Mac is away.
        line = unshown.contains { $0.delivery == .queued } ? nil : .gap(.away(away))
      } else if now.timeIntervalSince(news) < Self.newsLasts {
        line = .replying
        changes.append(news.addingTimeInterval(Self.newsLasts))
      } else {
        line = PageGap([ReadViewState(message: read.message)]).map(Line.gap)
      }
    } else {
      line = nil
    }
    changesAt = changes.filter { $0 > now }.min()
  }

  /// The messages the read doesn't show yet. One whose receipt hasn't come is matched by its words, each of the read's messages
  /// once; one that never ran has no match. One the Mac took before the read, or long ago, is in the chat's earlier history.
  private static func unshown(_ sent: [SentMessage], in messages: [ReadMessage], readAt: Date?, now: Date) -> [SentMessage] {
    var claimed = Set(sent.compactMap(\.messageID))
    let shown = Set(messages.map(\.id))
    return sent.filter { message in
      if let id = message.messageID, shown.contains(id) {
        return false
      }
      switch message.state {
      case .localUnsent, .rejected, .expiredUnsent:
        return true
      case .completed:
        guard let takenAt = message.receiptAt else { return false }
        return now.timeIntervalSince(takenAt) < newsLasts && readAt.map { $0 < takenAt } ?? true
      case .deliveryUnconfirmed, .cloudSubmitted, .accepted, .uncertain, .outcomeUnknown:
        let words = message.text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let match = messages.first(where: {
          $0.kind == "USER" && !claimed.contains($0.id) && $0.text.trimmingCharacters(in: .whitespacesAndNewlines) == words
            && Date(milliseconds: $0.at).timeIntervalSince(message.sentAt) > -clocksDiffer
        }) else { return true }
        claimed.insert(match.id)
        return false
      }
    }
  }

  private static func delivery(_ message: SentMessage, away: Bool, retrying: Bool, now: Date) -> Delivery {
    switch message.state {
    case .accepted, .completed: .sent
    case .rejected, .expiredUnsent: .failed(.again)
    case .uncertain, .outcomeUnknown: .failed(nil)
    case _ where retrying: .sent
    case .localUnsent, .deliveryUnconfirmed, .cloudSubmitted:
      // As Home's answers wait, go and fail.
      switch Feed.unanswered(message.state, option: "", away: away, waited: now.timeIntervalSince(message.sentAt)) {
      case .queued: .queued
      case .failed: .failed(.same)
      default: .sent
      }
    }
  }

  /// When the Mac last said a reply is on its way; nil when none is, or when its words already show. The Mac names a running reply
  /// by the message it answers, and adds its words once it ends.
  private static func replyNews(_ unshown: [Unshown], chat: ReadMessages?, readAt: Date?, stopped: Set<String>) -> Date? {
    if let taken = unshown.filter({ $0.delivery == .sent && !$0.message.travels }).compactMap(\.message.receiptAt).max() {
      return taken
    }
    guard let chat, let readAt else { return nil }
    if let running = chat.conversation.runningReplyID {
      let words = chat.messages.contains { $0.id == running && $0.kind != "USER" && !$0.text.isEmpty }
      return stopped.contains(running) || words ? nil : readAt
    }
    guard let last = chat.messages.last, last.kind == "USER", readAt.timeIntervalSince(Date(milliseconds: last.at)) < replyStarts else { return nil }
    return readAt
  }
}

private extension SentMessage {
  /// On this phone, over the link or in iCloud, and not yet taken by its Mac.
  var travels: Bool {
    [.localUnsent, .deliveryUnconfirmed, .cloudSubmitted].contains(state)
  }
}

extension ChatProgress {
  /// Why a message failed. One that may have run never says "Not sent".
  static func failure(_ message: SentMessage, mac: MacBadge) -> String {
    switch message.state {
    case .rejected: message.reason.map { String(localized: "Not sent · \($0)") } ?? String(localized: "Not sent")
    case .uncertain: message.reason ?? String(localized: "Not confirmed")
    case .outcomeUnknown: String(localized: "Not confirmed · \(mac.name) didn’t respond")
    default: String(localized: "Not sent · \(mac.name) didn’t respond")
    }
  }

  /// What VoiceOver says, once, each time it changes: how the newest message failed, else the line.
  func spoken(mac: MacBadge) -> String? {
    if let last = unshown.last, case .failed = last.delivery {
      return Self.failure(last.message, mac: mac)
    }
    return line.flatMap { ChatLineRow.words($0, mac: mac) }
  }
}

/// A chat's one line: how the newest message travels, under its bubble, or that the reply is on its way, where its words will be.
struct ChatLineRow: View {
  let line: ChatProgress.Line
  let mac: MacBadge
  /// The read that Refresh asks again.
  let address: ReadAddress

  var body: some View {
    if case let .gap(gap) = line {
      PageGapView(gap: gap, mac: mac, addresses: [address])
    } else if let words = Self.words(line, mac: mac) {
      HStack(spacing: 8) {
        if line == .iCloud(slow: true) {
          DesignIcon("clock", size: 14)
        } else {
          Spinner(size: 14, icon: "loader-circle", color: SH.fg2)
        }
        Text(words)
      }
      .shFont(14, 18, relativeTo: .subheadline).foregroundStyle(SH.fg2).frame(minHeight: 22)
      .frame(maxWidth: .infinity, alignment: line == .replying ? .leading : .trailing)
      .accessibilityElement(children: .combine)
    }
  }

  static func words(_ line: ChatProgress.Line, mac: MacBadge) -> String? {
    switch line {
    case .sending: String(localized: "Sending…")
    case .iCloud(slow: false): String(localized: "Through iCloud · usually 5–15 s")
    case .iCloud(slow: true): String(localized: "iCloud is slow right now · \(mac.name) will get it")
    case .replying: String(localized: "\(String(localized: "Assistant")) is replying…")
    case .gap: nil
    }
  }
}
