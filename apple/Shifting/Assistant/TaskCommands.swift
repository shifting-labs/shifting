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

/// The Mac's task commands in a panel above an Assistant composer: the shortcuts once its @ button opens it, the commands matching
/// a typed "@" or "/", the Mac's repositories after @repo-, /contribute or @backport, /contribute's focus after its repository, and
/// for @backport the merged pull requests its words find. A choice fills the field and closes the shortcuts. The Mac sends what
/// follows @repo- to that repository as a new task, as its own task composer would, /contribute included; its Assistant reads @backport.
struct TaskCommandSuggestions: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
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
    var text: String

    func with(_ text: String) -> Option {
      var option = self
      option.text = text
      return option
    }
  }

  /// What a panel lists, which its header says.
  enum Kind {
    case shortcuts, repositories, focus
  }

  /// The design's icons; the words stay the Mac's, which say what each command really does. @repo- takes its repository right
  /// after the dash, so the list of repositories opens next.
  static let commands = [
    Option(icon: "book-marked", title: "@repo-", detail: "Send this message to a watched repository", text: "@repo-"),
    Option(icon: "git-pull-request-arrow", title: "/contribute", detail: "Find one small, worthwhile improvement", text: "/contribute "),
    Option(icon: "git-branch", title: "@backport", detail: "Backport a PR through related workspaces", text: "@backport "),
  ]

  /// The Mac's TaskCommand.FOCUSES: the word after /contribute and its repository that narrows it to one kind of change.
  static let focuses = [
    (name: "bug", detail: "A problem users hit, with a regression test", icon: "bug"),
    (name: "performance", detail: "Faster or leaner, with before and after numbers", icon: "gauge"),
    (name: "cleanup", detail: "Simpler code, same behavior", icon: "eraser"),
    (name: "tests", detail: "A missing test or a flaky one", icon: "flask-conical"),
    (name: "docs", detail: "Docs or messages that disagree with the code", icon: "book-open"),
  ]

  /// The @ button's shortcuts. @repo- and /contribute lead the message, so words already typed move after the @repo- whose
  /// repository is still to choose; @backport, which the Mac's Assistant reads anywhere, follows them.
  static func shortcuts(_ draft: String) -> [Option] {
    let words = draft.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !words.isEmpty else { return commands }
    return [commands[0].with("@repo- \(words)"), commands[1].with("/contribute @repo- \(words)"), commands[2].with("\(words) @backport ")]
  }

  /// What @repo- puts before the words, as the Mac's list does: the repository's name alone, or owner/name for a name two of the
  /// Mac's repositories share.
  static func tag(_ repository: String, among repositories: [String]) -> String {
    let name = { (full: String) in full.split(separator: "/").last.map(String.init) ?? full }
    return repositories.count(where: { name($0).caseInsensitiveCompare(name(repository)) == .orderedSame }) > 1 ? repository : name(repository)
  }

  /// The repository a leading @repo- names, also after /contribute, which needs one: the text before it, what of its name is typed,
  /// and the words after it, which only a shortcut picked with words already typed leaves there.
  static func repositorySlot(_ draft: String) -> (head: String, query: String, tail: String)? {
    // The word after /contribute is the name, with or without its @repo-.
    if let match = draft.wholeMatch(of: /(?i)(\s*\/contribute[ \t]+)(\S*)/) {
      let word = match.2.lowercased()
      return (String(match.1), word.hasPrefix("@repo-") ? String(match.2.dropFirst(6)) : "@repo-".hasPrefix(word) ? "" : String(match.2), "")
    }
    if let match = draft.wholeMatch(of: /(?i)(\s*)@repo-(\S*)/) {
      return (String(match.1), String(match.2), "")
    }
    if let match = draft.wholeMatch(of: /(?is)(\s*(?:\/contribute[ \t]+)?)@repo-[ \t]+(\S.*)/) {
      return (String(match.1), "", String(match.2))
    }
    return nil
  }

  /// After @backport and a repository: the words that search its merged pull requests, until one is chosen.
  static func itemSearch(_ draft: String, repositories: [String]) -> (repository: String, query: String)? {
    guard let match = draft.wholeMatch(of: /(?i)\s*@backport[ \t]+(\S+)[ \t]+(.*)/),
          let repository = repositories.first(where: { $0.caseInsensitiveCompare(match.1) == .orderedSame })
    else { return nil }
    let query = match.2.trimmingCharacters(in: .whitespaces)
    // A chosen item's "title #123 " ends the search; the words after it are the user's own.
    guard query.firstMatch(of: /#\d+\s/) == nil, query.count <= 100 else { return nil }
    return (repository, query)
  }

  /// What to offer for the text so far: nil offers the shortcuts, and no options nothing.
  static func options(_ draft: String, repositories: [String]) -> (kind: Kind, options: [Option])? {
    if draft.isEmpty {
      return nil
    }
    if let slot = repositorySlot(draft) {
      let query = slot.query.lowercased()
      return (.repositories, repositories.filter { query.isEmpty || $0.lowercased().contains(query) }.map {
        Option(icon: "book-marked", title: $0, text: "\(slot.head)@repo-\(tag($0, among: repositories)) \(slot.tail)")
      })
    }
    if let match = draft.wholeMatch(of: /(?i)(\s*(?:\/contribute[ \t]+@repo-\S+|@repo-\S+[ \t]+\/contribute)[ \t]+)(\S*)/) {
      let typed = match.2.lowercased()
      return (.focus, focuses.filter { $0.name.hasPrefix(typed) }.map { Option(icon: $0.icon, title: $0.name, detail: $0.detail, text: "\(match.1)\($0.name) ") })
    }
    // A slash command leads the message, or follows its @repo-.
    if let match = draft.wholeMatch(of: /(?i)(\s*(?:@repo-\S+[ \t]+)?)(\/\S*)/) {
      let typed = match.2.lowercased()
      return (.shortcuts, commands.filter { $0.title.hasPrefix(typed) }.map { $0.with(match.1 + $0.text) })
    }
    if let match = draft.wholeMatch(of: /\s*(@[^\s@]*)/) {
      let typed = match.1.lowercased()
      return (.shortcuts, commands.filter { $0.title.hasPrefix(typed) })
    }
    if let match = draft.wholeMatch(of: /(?i)\s*@backport[ \t]+(\S*)/) {
      let typed = match.1.lowercased()
      return (.repositories, repositories.filter { typed.isEmpty || $0.lowercased().contains(typed) }.map { Option(icon: "book-marked", title: $0, text: "@backport \($0) ") })
    }
    return (.shortcuts, [])
  }

  var body: some View {
    let watched = store.repositories.filter { $0.macID == macID }
    let repositories = store.repositoryNames(macID: macID)
    if let search = Self.itemSearch(draft, repositories: repositories),
       let repository = watched.first(where: { $0.name == search.repository })
    {
      ItemSuggestions(repository: repository, query: search.query) { label in
        pick("@backport \(repository.name) \(label) ")
      }
    } else if let found = Self.options(draft, repositories: repositories), !found.options.isEmpty {
      panel(title(found.kind), options: found.options)
    } else if shell.shortcutsOpen {
      panel(String(localized: "Shortcuts"), options: Self.shortcuts(draft))
    }
  }

  private func title(_ kind: Kind) -> String {
    switch kind {
    case .shortcuts: String(localized: "Shortcuts")
    case .repositories: String(localized: "Repositories · \(Feed(store: store, sync: sync).mac(macID).name)")
    case .focus: String(localized: "Focus")
    }
  }

  /// The design's panel: a quiet header, then rows of a tinted tile, a title and one line of description; five rows at most.
  private func panel(_ title: String, options: [Option]) -> some View {
    VStack(alignment: .leading, spacing: 0) {
      Text(title).bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.fg2)
        .padding(.horizontal, 14).padding(.top, 10).padding(.bottom, 4)
      ForEach(Array(options.prefix(5)), id: \.text) { option in
        Button { pick(option.text) } label: { row(option) }
          .buttonStyle(.plain)
          .overlay(alignment: .top) { Rectangle().fill(BQ.sep).frame(height: 0.5) }
      }
    }
    .background(BQ.surface, in: RoundedRectangle(cornerRadius: 18))
    .overlay { RoundedRectangle(cornerRadius: 18).strokeBorder(BQ.line, lineWidth: 1) }
    .clipShape(RoundedRectangle(cornerRadius: 18))
    .shadow(color: .black.opacity(0.14), radius: 14, y: 8)
    .padding(.horizontal, 4)
    .accessibilityElement(children: .contain).accessibilityLabel(title)
  }

  private func pick(_ text: String) {
    draft = text
    shell.shortcutsOpen = false
    chose()
  }

  private func row(_ option: Option) -> some View {
    HStack(spacing: 12) {
      DesignIcon(option.icon, size: 17).foregroundStyle(BQ.brandText)
        .frame(width: 32, height: 32).background(BQ.pill, in: RoundedRectangle(cornerRadius: 9))
      VStack(alignment: .leading, spacing: 0) {
        Text(verbatim: option.title).bqFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(BQ.fg).lineLimit(1)
        if let detail = option.detail {
          Text(detail).bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).lineLimit(1)
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(.horizontal, 14).padding(.vertical, 8)
    .frame(minHeight: 52)
    .contentShape(Rectangle())
  }
}

/// The merged pull requests @backport's words find in one repository, read from GitHub or GitLab with this iPhone's sign-in, as
/// the Mac offers them; an exact number leads. A choice puts the item's title and number in the message, as the Mac shows it.
struct ItemSuggestions: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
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
    let key = "\(repository.scopedID)|\(query)"
    VStack(alignment: .leading, spacing: 0) {
      HStack(spacing: 8) {
        Text("Merged pull requests")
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
          Spinner(size: 14, color: BQ.fg2)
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
      return store.pullRequests.filter { $0.macID == repository.macID && $0.workspaceID == repository.id && $0.state == .merged }
        .filter { query.isEmpty || $0.title.localizedCaseInsensitiveContains(query) || String($0.number) == query }
        .map { Item(number: $0.number, title: $0.title, author: $0.author) }
    }
    guard let client = sync.hostSources(for: [repository]).first?.client else {
      throw SearchError(text: String(localized: "Sign in to \(host) in Settings to search \(repository.name) here."))
    }
    let page = try await client.searchPullRequests(HostingPullRequestSearch(repositories: [repository.name], closed: true, text: query), after: nil)
    return page.pullRequests.map(\.pullRequest).filter { $0.state == .merged }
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
