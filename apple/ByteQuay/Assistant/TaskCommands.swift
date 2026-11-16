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
/// what follows "@", the Mac's repositories after a command, and @contribute's focus after its repository. A choice fills the
/// field; the Mac starts @contribute, @fix and @review in the named repository itself, and its Assistant reads @backport.
struct TaskCommandSuggestions: View {
  @Binding var draft: String
  /// The Mac's repositories, as owner/name.
  let repositories: [String]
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
    if let options = Self.options(draft, repositories: repositories) {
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
