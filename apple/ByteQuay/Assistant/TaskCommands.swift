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

/// The Mac's "@" task commands above an Assistant composer: the shortcuts while the field is empty, then the commands matching
/// what follows "@", the Mac's repositories after a command, @contribute's focus after its repository, and for @fix, @review and
/// @backport the issues or pull requests its words find. A choice fills the field; the Mac starts @contribute, @fix and @review
/// in the named repository itself, and its Assistant reads @backport.
struct TaskCommandSuggestions: View {
  @Environment(AppStore.self) private var store
  @Binding var draft: String
  /// The Mac the message goes to, whose repositories it offers.
  let macID: UUID
  /// Puts the caret back in the field after a choice.
  let chose: () -> Void

  struct Option: Equatable {
    let icon: String
    let title: String
    var detail: String?
    /// The field's text once chosen.
    let text: String
  }

  static let commands = [
    (name: "contribute", label: "Contribute", detail: "Find one small, worthwhile improvement", icon: "git-pull-request"),
    (name: "fix", label: "Fix", detail: "Fix an open issue", icon: "circle-dot"),
    (name: "review", label: "Review", detail: "Review someone else’s open PR", icon: "list-checks"),
    (name: "backport", label: "Backport", detail: "Backport a PR through related workspaces", icon: "git-branch"),
  ]

  /// The Mac's TaskCommand.FOCUSES: the word after @contribute's repository that narrows it to one kind of change.
  static let focuses = [
    (name: "bug", detail: "A problem users hit, with a regression test", icon: "bug"),
    (name: "performance", detail: "Faster or leaner, with before and after numbers", icon: "gauge"),
    (name: "cleanup", detail: "Simpler code, same behavior", icon: "eraser"),
    (name: "tests", detail: "A missing test or a flaky one", icon: "flask-conical"),
    (name: "docs", detail: "Docs or messages that disagree with the code", icon: "book-open"),
  ]

  /// After @fix, @review or @backport and a repository: the words that search its issues or pull requests, until one is chosen.
  static func itemSearch(_ draft: String, repositories: [String]) -> (command: String, repository: String, query: String)? {
    guard let match = draft.wholeMatch(of: /(?i)\s*@(fix|review|backport)[ \t]+(\S+)[ \t]+(.*)/),
          let repository = repositories.first(where: { $0.caseInsensitiveCompare(match.2) == .orderedSame })
    else { return nil }
    let query = match.3.trimmingCharacters(in: .whitespaces)
    // A chosen item's "title #123 " ends the search; the words after it are the user's own.
    guard query.firstMatch(of: /#\d+\s/) == nil, query.count <= 100 else { return nil }
    return (match.1.lowercased(), repository, query)
  }

  /// What to offer for the text so far: nil offers the shortcuts, and an empty list nothing.
  static func options(_ draft: String, repositories: [String]) -> [Option]? {
    if draft.isEmpty {
      return nil
    }
    if let match = draft.wholeMatch(of: /\s*@([^\s@]*)/) {
      let typed = match.1.lowercased()
      return commands.filter { $0.name.hasPrefix(typed) }.map { Option(icon: $0.icon, title: "@\($0.name)", detail: $0.detail, text: "@\($0.name) ") }
    }
    if let match = draft.wholeMatch(of: /(?i)\s*@(contribute|fix|review|backport)[ \t]+(\S*)/) {
      let command = match.1.lowercased()
      let typed = match.2.lowercased()
      return repositories.filter { typed.isEmpty || $0.lowercased().contains(typed) }
        .map { Option(icon: "book-marked", title: $0, text: "@\(command) \($0) ") }
    }
    if let match = draft.wholeMatch(of: /(?i)\s*@contribute[ \t]+(\S+)[ \t]+(\S*)/) {
      let typed = match.2.lowercased()
      return focuses.filter { $0.name.hasPrefix(typed) }.map { Option(icon: $0.icon, title: $0.name, detail: $0.detail, text: "@contribute \(match.1) \($0.name) ") }
    }
    return []
  }

  var body: some View {
    let watched = store.repositories.filter { $0.macID == macID }
    let repositories = store.repositoryNames(macID: macID)
    if let search = Self.itemSearch(draft, repositories: repositories),
       let repository = watched.first(where: { $0.name == search.repository })
    {
      ItemSuggestions(command: search.command, repository: repository, query: search.query) { label in
        pick("@\(search.command) \(repository.name) \(label) ")
      }
    } else if let options = Self.options(draft, repositories: repositories) {
      if !options.isEmpty {
        let shown = Array(options.prefix(6))
        VStack(spacing: 0) {
          ForEach(shown, id: \.text) { option in
            Button { pick(option.text) } label: { row(option) }
              .buttonStyle(.plain)
              .overlay(alignment: .top) {
                if option != shown.first {
                  Rectangle().fill(BQ.sep).frame(height: 0.5).padding(.leading, 44)
                }
              }
          }
        }
        .background(BQ.surface, in: RoundedRectangle(cornerRadius: 18))
        .overlay { RoundedRectangle(cornerRadius: 18).strokeBorder(BQ.line, lineWidth: 1) }
        .shadow(color: .black.opacity(0.08), radius: 10, y: 4)
      }
    } else {
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 6) {
          ForEach(Self.commands, id: \.name) { command in
            Button { pick("@\(command.name) ") } label: {
              HStack(spacing: 5) {
                DesignIcon(command.icon, size: 14)
                Text(command.label)
              }
              .bqFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg)
              .padding(.horizontal, 10).frame(minHeight: 34)
              .background(BQ.surface, in: Capsule())
              .overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
            }
            .buttonStyle(.plain)
            .accessibilityHint("Starts an @\(command.name) message")
          }
        }
        .padding(.horizontal, 2)
      }
      .scrollClipDisabled()
    }
  }

  private func pick(_ text: String) {
    draft = text
    chose()
  }

  private func row(_ option: Option) -> some View {
    HStack(spacing: 12) {
      DesignIcon(option.icon, size: 16).foregroundStyle(BQ.fg2).frame(width: 20)
      VStack(alignment: .leading, spacing: 1) {
        Text(verbatim: option.title).bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg).lineLimit(1)
        if let detail = option.detail {
          Text(detail).bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).lineLimit(1)
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(.horizontal, 14).padding(.vertical, 8)
    .frame(minHeight: 44)
    .contentShape(Rectangle())
  }
}

/// The issues or pull requests a command's words find in one repository, read from GitHub or GitLab with this iPhone's sign-in,
/// as the Mac offers them: open issues for @fix, others' open pull requests for @review, merged ones for @backport; an exact
/// number leads. A choice puts the item's title and number in the message, as the Mac shows it.
struct ItemSuggestions: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let command: String
  let repository: WatchedRepository
  let query: String
  let pick: (String) -> Void
  @State private var found: (key: String, items: [Item])?
  @State private var failed: (key: String, text: String)?

  struct Item: Equatable {
    let number: Int
    let title: String
    let author: String
  }

  var body: some View {
    let key = "\(command)|\(repository.scopedID)|\(query)"
    VStack(alignment: .leading, spacing: 0) {
      HStack(spacing: 8) {
        Text(command == "fix" ? "Open issues" : command == "review" ? "Open pull requests from others" : "Merged pull requests")
          .fontWeight(.semibold).foregroundStyle(BQ.fg).layoutPriority(1)
        Spacer(minLength: 0)
        Text("Search by title or number").foregroundStyle(BQ.fg2)
      }
      .bqFont(13, 18, relativeTo: .footnote).lineLimit(1)
      .padding(.horizontal, 14).padding(.vertical, 10)
      if let found, found.key == key {
        if found.items.isEmpty {
          note(String(localized: "Nothing matches"))
        }
        ForEach(found.items.prefix(6), id: \.number) { item in
          Button { pick(ItemSuggestions.label(title: item.title, number: item.number)) } label: {
            VStack(alignment: .leading, spacing: 1) {
              Text(item.title).bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg).lineLimit(1)
              Text(verbatim: "#\(item.number) · \(item.author)").bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).lineLimit(1)
            }
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .padding(.horizontal, 14).padding(.vertical, 6)
            .contentShape(Rectangle())
            .overlay(alignment: .top) { Rectangle().fill(BQ.sep).frame(height: 0.5).padding(.leading, 14) }
          }
          .buttonStyle(.plain)
        }
      } else if let failed, failed.key == key {
        note(failed.text)
      } else {
        HStack(spacing: 8) {
          Spinner(size: 14)
          Text("Searching…")
        }
        .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
        .padding(.horizontal, 14).padding(.bottom, 10)
      }
    }
    .background(BQ.surface, in: RoundedRectangle(cornerRadius: 18))
    .overlay { RoundedRectangle(cornerRadius: 18).strokeBorder(BQ.line, lineWidth: 1) }
    .shadow(color: .black.opacity(0.08), radius: 10, y: 4)
    .task(id: key) { await load(key) }
  }

  private func note(_ text: String) -> some View {
    Text(text).bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      .padding(.horizontal, 14).padding(.bottom, 10)
  }

  /// Waits for typing to pause, then asks the host once.
  private func load(_ key: String) async {
    do { try await Task.sleep(for: .milliseconds(300)) } catch { return }
    do {
      let items = try await search()
      guard !Task.isCancelled else { return }
      // A number leads when it is one; items that only mention it follow.
      let number = query.hasPrefix("#") ? String(query.dropFirst()) : query
      found = (key, items.filter { String($0.number) == number } + items.filter { String($0.number) != number })
    } catch {
      guard !Task.isCancelled else { return }
      failed = (key, (error as? SearchError)?.text ?? String(localized: "Couldn’t search \(repository.name). Type the number instead."))
    }
  }

  private struct SearchError: Error {
    let text: String
  }

  private func search() async throws -> [Item] {
    if store.isPreview {
      // Sample data reads nothing; its pull requests stand in.
      return store.pullRequests.filter { $0.macID == repository.macID && $0.workspaceID == repository.id && (command == "backport") == ($0.state == .merged) }
        .filter { query.isEmpty || $0.title.localizedCaseInsensitiveContains(query) || String($0.number) == query }
        .map { Item(number: $0.number, title: $0.title, author: $0.author) }
    }
    guard let client = sync.hostSources(for: [repository]).first?.client else {
      throw SearchError(text: String(localized: "Sign in to \(host) in Settings to search \(repository.name) here."))
    }
    if command == "fix" {
      let page = try await client.searchIssues(HostingIssueSearch(repositories: [repository.name], involvement: .any, text: query), after: nil)
      return page.issues.map { Item(number: $0.number, title: $0.title, author: $0.author) }
    }
    let page = try await client.searchPullRequests(HostingPullRequestSearch(repositories: [repository.name], closed: command == "backport", text: query), after: nil)
    return page.pullRequests.map(\.pullRequest)
      .filter { command == "backport" ? $0.state == .merged : $0.author.caseInsensitiveCompare(page.viewer) != .orderedSame }
      .map { Item(number: $0.number, title: $0.title, author: $0.author) }
  }

  private var host: String {
    repository.serverHost.isEmpty ? (repository.provider == "GITLAB" ? "gitlab.com" : "github.com") : repository.serverHost
  }

  /// The Mac's label for a chosen item: its title, cut to 40 characters, then its number.
  static func label(title: String, number: Int) -> String {
    let words = title.split(whereSeparator: \.isWhitespace).joined(separator: " ")
    return "\(words.count > 40 ? String(words.prefix(39)) + "…" : words) #\(number)"
  }
}
