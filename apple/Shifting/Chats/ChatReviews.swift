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
import SwiftUI

/// Someone approved, asked for changes on or merged a pull request the chat mentions. Each app adds these itself from what it reads
/// on GitHub, so the server never learns of a review, and nobody sees one of a pull request they can't open.
struct ChatReview: Equatable {
  let item: ChatItem
  let verdict: HostingVerdict

  var id: String {
    "\(item.key) \(verdict.kind) \(verdict.actor) \(verdict.at.timeIntervalSince1970)"
  }

  /// What these messages mention on GitHub, and since when; what a topic is about counts from its first message.
  static func mentions(in messages: [ChatMessage], topic: String?) -> [(item: ChatItem, since: Date)] {
    var found: [(item: ChatItem, since: Date)] = []
    if let first = messages.first, let about = topic.flatMap(ChatLink.topic) {
      found.append((about.item, Date(milliseconds: first.sentAt)))
    }
    for message in messages {
      for link in ChatLink.links(in: message.text) {
        switch link.kind {
        case let .item(item), let .comment(item, _):
          if !found.contains(where: { $0.item.key == item.key }) {
            found.append((item, Date(milliseconds: message.sentAt)))
          }
        case .page: break
        }
      }
    }
    return found
  }

  /// What happened to them after that and up to `until`, in order, as far as they were read.
  static func happened(to mentions: [(item: ChatItem, since: Date)], until: Date = .distantFuture, _ verdicts: (ChatItem) -> [HostingVerdict]) -> [ChatReview] {
    mentions.flatMap { mention in verdicts(mention.item).filter { $0.at > mention.since && $0.at <= until }.map { ChatReview(item: mention.item, verdict: $0) } }
      .sorted { $0.verdict.at < $1.verdict.at }
  }
}

/// "kenji-mori approved #482", in a message's place.
struct ChatReviewRow: View {
  @Environment(Chats.self) private var chats
  @Environment(AppStore.self) private var store
  @Environment(\.openURL) private var openURL
  let review: ChatReview
  let you: String

  var body: some View {
    let who = review.verdict.actor.caseInsensitiveCompare(you) == .orderedSame ? String(localized: "You") : review.verdict.actor
    let look = switch review.verdict.kind {
    case .approved: (icon: "circle-check", color: review.verdict.counts ? Slate.successText : Slate.mutedForeground, words: String(localized: "\(who) approved"))
    case .changesRequested: (icon: "file-diff", color: Slate.destructive, words: String(localized: "\(who) asked for changes on"))
    case .merged: (icon: "git-merge", color: Slate.mergedText, words: String(localized: "\(who) merged"))
    }
    let mark = chats.github.item(review.item, store: store)?.mark
    Button { review.item.pullURL.map { openURL($0) } } label: {
      ChatLine(icon: look.icon, color: look.color, at: review.verdict.at) {
        FlowRow(spacing: 6, lineSpacing: 2) {
          // As tall as the number's box, so both stand on one line.
          Text(look.words).frame(minHeight: 20)
          HStack(spacing: 4) {
            DesignIcon(mark?.icon ?? "git-pull-request", size: 14).foregroundStyle(mark?.color ?? Slate.mutedForeground)
            Text(verbatim: "#\(review.item.number)").slateText(.ui.weight(.semibold)).foregroundStyle(Slate.foreground)
          }
          .padding(.horizontal, 6).frame(minHeight: 20).background(Slate.muted, in: RoundedRectangle(cornerRadius: 6))
        }
      }
    }
    .buttonStyle(.plain)
    .accessibilityElement(children: .combine)
  }
}

/// What happened, as one quiet line among the messages: an icon under their faces, the words, and when.
struct ChatLine<Words: View>: View {
  let icon: String
  var color = Slate.mutedForeground
  let at: Date
  @ViewBuilder var words: Words
  /// As wide as a message's face.
  @ScaledMetric private var face: CGFloat = 32

  var body: some View {
    HStack(spacing: 12) {
      DesignIcon(icon, size: 16).foregroundStyle(color).frame(width: face)
      words.slateText(.muted).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
      Text(ChatTime.clock(at)).fixedSize()
    }
    .slateCaption().padding(.top, 12).contentShape(Rectangle())
  }
}
