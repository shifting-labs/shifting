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

  /// A message that links more keeps the rest as links, so a pasted list never fills the chat.
  private static let most = 3

  var body: some View {
    let links = ChatLink.links(in: text).filter {
      if case .page = $0.kind {
        false
      } else {
        true
      }
    }.prefix(Self.most)
    ForEach(links) { ChatCard(link: $0) }
    if let code = ChatText.joinCode(text) {
      Button { shell.push(ChatsRoute.join(code: code)) } label: {
        SlateCard {
          ListRow(icon: "users", tile: true, chevron: true) {
            VStack(alignment: .leading, spacing: 0) {
              Text("Invite to a group")
              Text("See who is in it before you join").slateCaption()
            }
          }
        }
      }
      .buttonStyle(.plain)
    }
  }
}

private struct ChatCard: View {
  @Environment(Chats.self) private var chats
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.openURL) private var openURL
  let link: ChatLink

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
        SlateCard {
          ItemRow(owner: item.repository, reference: "\(item.repository) #\(item.number)", time: Feed.age(facts.updatedAt), title: facts.title) {
            StateBadge(item: facts, small: true)
          } facts: {
            HStack(spacing: 4) {
              Avatar(repository: item.repository, login: facts.author, size: 16)
              Text(facts.author)
            }
            if let additions = facts.additions, let deletions = facts.deletions {
              Counts(added: additions, removed: deletions)
            }
            if let checks = facts.checks, checks.total > 0 {
              RowFact(icon: checks.failed > 0 ? "circle-x" : checks.pending > 0 ? "circle-dot" : "circle-check", text: "\(checks.passed)/\(checks.total)",
                      tint: checks.failed > 0 ? Slate.destructive : checks.pending > 0 ? Slate.warningText : Slate.successText)
            }
            if facts.reviewDecision == "APPROVED" {
              RowFact(icon: "circle-check", text: String(localized: "Approved"), tint: Slate.successText)
            } else if facts.reviewDecision == "CHANGES_REQUESTED" {
              RowFact(icon: "circle-x", text: String(localized: "Changes requested"), tint: Slate.destructive)
            }
          }
        }
      }
      .buttonStyle(.plain)
      .accessibilityElement(children: .combine)
    }
  }

  /// A review comment with the lines it's about, as the pull request's page draws its thread.
  private func comment(_ thread: HostingThread, _ comment: HostingComment, on item: ChatItem) -> some View {
    SlateCard {
      Button { openURL(link.url) } label: {
        HStack(spacing: 8) {
          DesignIcon("message-square", size: 16).foregroundStyle(Slate.mutedForeground)
          VStack(alignment: .leading, spacing: 0) {
            Text(verbatim: thread.path.split(separator: "/").last.map(String.init).map { name in (thread.line ?? thread.originalLine).map { "\(name):\($0)" } ?? name } ?? thread.path)
              .slateText(.ui).foregroundStyle(Slate.foreground).lineLimit(1).truncationMode(.head)
            Text(thread.resolved ? String(localized: "Review comment on #\(String(item.number)) · Resolved") : thread.outdated ? String(localized: "Review comment on #\(String(item.number)) · Outdated")
              : String(localized: "Review comment on #\(String(item.number))")).slateCaption()
          }
          .frame(maxWidth: .infinity, alignment: .leading)
          DesignIcon("chevron-right", size: 16).foregroundStyle(Slate.mutedForeground)
        }
        .padding(.horizontal, 12).padding(.vertical, 8).slateCardHeader()
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      if let hunk = thread.hunk {
        HunkRows(lines: PatchView.tail(hunk))
        SlateDivider()
      }
      ThreadComment(comment: ReadPRComment(id: nil, actor: comment.actor, at: nil, body: comment.body, truncated: false, bot: comment.bot), repository: item.repository,
                    time: comment.at.map { Feed.age($0) } ?? "", style: .conversation)
        .padding(12)
    }
  }
}

extension StateBadge {
  /// A pull request or issue a chat links, as GitHub has it.
  init(item: HostingItem, small: Bool = false) {
    if item.isIssue {
      self.init(issue: "circle-dot", closed: item.state != .open, small: small)
    } else {
      self.init(state: item.state, draft: item.draft, small: small)
    }
  }
}
