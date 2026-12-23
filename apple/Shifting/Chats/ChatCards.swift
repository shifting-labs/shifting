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
import Observation
import ShiftingSync
import SwiftUI

/// What chats show of GitHub, read with this iPhone's own sign-in and kept while the app runs.
@MainActor
@Observable
final class ChatGitHub {
  private var items: [String: HostingItem] = [:]
  private(set) var people: [String: HostingProfile] = [:]
  @ObservationIgnored private var readAt: [String: Date] = [:]

  /// A card on screen is asked for again after this long.
  private static let fresh: TimeInterval = 5 * 60

  /// GitHub.com's sign-in on this iPhone, if there is one.
  static func client(_ sync: CompanionSyncService) -> GitHubClient? {
    sync.hosting.accounts.first { $0.provider == .github && $0.serverHost == "github.com" }.flatMap { sync.hosting.client(for: $0) } as? GitHubClient
  }

  /// As GitHub said last, else as the lists on this iPhone have it.
  func item(_ item: ChatItem, store: AppStore) -> HostingItem? {
    items[item.key] ?? store.pullRequests.first {
      $0.number == item.number && $0.repository.caseInsensitiveCompare(item.repository) == .orderedSame && store.isOnGitHubCom($0.repository)
    }.map { pull in
      HostingItem(title: pull.title, author: pull.author, state: HostingState(rawValue: pull.state.rawValue.lowercased()) ?? .open, updatedAt: pull.updatedAt, draft: pull.draft,
                  checks: pull.checks, reviewDecision: pull.reviewDecision)
    }
  }

  /// Its page, a pull request's once it's known to be one.
  func url(_ item: ChatItem, store: AppStore) -> URL? {
    self.item(item, store: store).map { $0.isIssue ? item.url : item.pullURL } ?? item.url
  }

  /// Reads it, with its review threads when a comment on it is shown. What can't be read stays a link.
  func read(_ item: ChatItem, threads: Bool, with client: GitHubClient?) async {
    let key = item.key + (threads ? " threads" : "")
    guard let client, readAt[key].map({ Date.now.timeIntervalSince($0) > Self.fresh }) ?? true else { return }
    readAt[key] = .now
    do {
      var read = try await client.item(repository: item.repository, number: item.number, threads: threads)
      if !threads {
        read.threads = items[item.key]?.threads ?? []
      }
      items[item.key] = read
    } catch HostingClientError.notFound {
      // Asked again only once it's old.
    } catch {
      readAt[key] = nil
    }
  }

  /// Reads someone's profile, once.
  func read(person login: String, with client: GitHubClient?) async -> HostingProfile? {
    let key = login.lowercased()
    if people[key] == nil, let client {
      people[key] = try? await client.profile(login: login)
    }
    return people[key]
  }

  /// The review comment a link names, in its thread.
  func comment(_ item: ChatItem, id: Int64) -> (thread: HostingThread, comment: HostingComment)? {
    for thread in items[item.key]?.threads ?? [] {
      if let comment = thread.comments.first(where: { $0.url?.hasSuffix("#discussion_r\(id)") == true }) {
        return (thread, comment)
      }
    }
    return nil
  }

  func show(sample: [String: HostingItem], people: [String: HostingProfile]) {
    items = sample
    self.people = people
    readAt = [:]
  }
}

/// A card for each pull request, issue and review comment a message links, as GitHub has it now, and for a group's link. What this
/// iPhone can't see stays a link.
struct ChatCards: View {
  @Environment(Shell.self) private var shell
  let text: String
  /// Who sent it, so a comment someone else wrote says so.
  let from: String

  /// What gets a card. A message that links more keeps the rest as links, so a pasted list never fills the chat.
  static func links(in text: String) -> [ChatLink] {
    Array(ChatLink.links(in: text).filter {
      if case .page = $0.kind {
        false
      } else {
        true
      }
    }.prefix(3))
  }

  var body: some View {
    ForEach(Self.links(in: text)) { ChatCard(link: $0, from: from) }
    if let code = ChatText.joinCode(text) {
      Button { shell.push(ChatsRoute.join(code: code)) } label: {
        ChatEmbed(icon: "users", color: Slate.mutedForeground) {
          Text("Invite to a group").slateText(.ui).foregroundStyle(Slate.foreground)
          Text("See who is in it before you join")
        }
      }
      .buttonStyle(.plain)
    }
  }
}

/// The quiet box a card is: an icon, then a title and small muted facts.
private struct ChatEmbed<Words: View>: View {
  let icon: String
  let color: Color
  @ViewBuilder var words: Words

  var body: some View {
    HStack(alignment: .top, spacing: 10) {
      DesignIcon(icon, size: 16).foregroundStyle(color).padding(.top, 2)
      VStack(alignment: .leading, spacing: 2) { words }.multilineTextAlignment(.leading)
    }
    .slateCaption().chatEmbed()
  }
}

private extension View {
  func chatEmbed() -> some View {
    let shape = RoundedRectangle(cornerRadius: Slate.insetRadius)
    return padding(.horizontal, 14).padding(.vertical, 12).frame(maxWidth: .infinity, alignment: .leading)
      .background(Slate.card, in: shape).overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }.contentShape(Rectangle())
  }
}

private struct ChatCard: View {
  @Environment(Chats.self) private var chats
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.openURL) private var openURL
  let link: ChatLink
  let from: String

  var body: some View {
    VStack(spacing: 0) {
      // Always there, so it's known when the message comes on screen; it takes no room until it holds a card.
      Color.clear.frame(height: 0)
      switch link.kind {
      case let .item(item): card(item)
      case let .comment(item, id):
        if let found = chats.github.comment(item, id: id) {
          comment(found.thread, found.comment, on: item)
        } else {
          card(item)
        }
      case .page: EmptyView()
      }
    }
    .task(id: link.id) {
      guard !store.isPreview else { return }
      switch link.kind {
      case let .item(item): await chats.github.read(item, threads: false, with: ChatGitHub.client(sync))
      case let .comment(item, _): await chats.github.read(item, threads: true, with: ChatGitHub.client(sync))
      case .page: break
      }
    }
  }

  @ViewBuilder private func card(_ item: ChatItem) -> some View {
    if let facts = chats.github.item(item, store: store) {
      Button { (facts.isIssue ? item.url : item.pullURL).map { openURL($0) } } label: {
        ChatEmbed(icon: facts.mark.icon, color: facts.mark.color) {
          Text(MarkdownView.slate(MarkdownView.title(facts.title), .ui)).slateText(.ui).foregroundStyle(Slate.foreground).lineLimit(3)
          FlowRow(spacing: 8, lineSpacing: 2) {
            Text(verbatim: "\(item.repository) #\(item.number)")
            Text(facts.mark.state)
            if let additions = facts.additions, let deletions = facts.deletions {
              HStack(spacing: 6) {
                Text(verbatim: "+\(additions)").foregroundStyle(Slate.successText)
                Text(verbatim: "−\(deletions)").foregroundStyle(Slate.destructive)
              }
              .slateText(.caption)
              .accessibilityElement(children: .ignore)
              .accessibilityLabel(String(localized: "\(additions) lines added, \(deletions) removed"))
            }
            if let checks = facts.checks, checks.total > 0 {
              if checks.failed > 0 {
                RowFact(icon: "circle-x", text: String(localized: "\(checks.failed) failing"), tint: Slate.destructive)
              } else if checks.pending > 0 {
                RowFact(icon: "circle-dot", text: String(localized: "Checks running"), tint: Slate.warningText)
              } else {
                RowFact(icon: "circle-check", text: String(localized: "Checks passed"), tint: Slate.successText)
              }
            }
          }
        }
      }
      .buttonStyle(.plain)
      .accessibilityElement(children: .combine)
    }
  }

  /// A review comment: what it's on, where, and its words.
  private func comment(_ thread: HostingThread, _ comment: HostingComment, on item: ChatItem) -> some View {
    VStack(alignment: .leading, spacing: 8) {
      Button { openURL(link.url) } label: {
        VStack(alignment: .leading, spacing: 8) {
          FlowRow(spacing: 6, lineSpacing: 4) {
            HStack(spacing: 6) {
              DesignIcon("message-square", size: 14)
              Text(comment.actor == from ? String(localized: "Review comment on") : String(localized: "Review comment by \(comment.actor) on"))
            }
            HStack(spacing: 4) {
              let mark = chats.github.item(item, store: store)?.mark
              DesignIcon(mark?.icon ?? "git-pull-request", size: 14).foregroundStyle(mark?.color ?? Slate.mutedForeground)
              Text(verbatim: "#\(item.number)").foregroundStyle(Slate.foreground)
            }
            Text(thread.resolved ? "· Resolved" : thread.outdated ? "· Outdated" : "· Unresolved")
          }
          HStack(spacing: 4) {
            DesignIcon("file-code", size: 14)
            Text(verbatim: thread.path).foregroundStyle(Slate.foreground).lineLimit(1).truncationMode(.head)
            if let line = thread.line ?? thread.originalLine {
              Text(verbatim: ":\(line)").fixedSize()
            }
          }
          .slateText(.diff)
        }
        .slateText(.muted).foregroundStyle(Slate.mutedForeground).multilineTextAlignment(.leading)
        .frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      MarkdownView(text: comment.body, size: 14, repository: item.repository, style: .conversation, tags: [:]).foregroundStyle(Slate.foreground)
    }
    .chatEmbed()
    .onTapGesture { openURL(link.url) }
  }
}

extension HostingItem {
  /// Its state as GitHub shows it: the icon, its color and the word.
  var mark: (icon: String, color: Color, state: String) {
    switch (isIssue, state) {
    case (true, .open): ("circle-dot", Slate.successText, String(localized: "Open"))
    case (true, _): ("circle-check", Slate.mergedText, String(localized: "Closed"))
    case (false, .merged): ("git-merge", Slate.mergedText, String(localized: "Merged"))
    case (false, .closed): ("git-pull-request-closed", Slate.destructive, String(localized: "Closed"))
    case (false, .open): draft ? ("git-pull-request-draft", Slate.mutedForeground, String(localized: "Draft")) : ("git-pull-request", Slate.successText, String(localized: "Open"))
    }
  }
}
