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

/// Who and what a pull request or issue involves, read-only, as GitHub's (i) sheet lists them. `reviewers` is nil for an issue,
/// which has none; `open` opens a linked item's page.
struct DetailsSheet: View {
  @Environment(\.dynamicTypeSize) private var typeSize
  let repository: String
  let reviewers: [HostingReviewer]?
  let assignees: [String]
  let labels: [String]
  let milestone: String?
  /// "Closes" for a pull request's issues, "Linked pull requests" for an issue's.
  let linkedTitle: LocalizedStringKey
  let linkedPullRequests: Bool
  let linked: [HostingLink]
  let open: ((HostingLink) -> Void)?

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      SheetHead(title: String(localized: "Details")) { SheetDone() }
      if let reviewers {
        section("Reviewers", empty: reviewers.isEmpty) {
          DividedRows(reviewers) { reviewer in
            let (icon, text, tone) = Self.state(reviewer.state)
            person(reviewer.login) {
              // A badge keeps to one line; at the largest sizes its words wrap instead.
              if typeSize.isAccessibilitySize {
                HStack(alignment: .firstTextBaseline, spacing: 4) {
                  DesignIcon(icon, size: 12).foregroundStyle(tone.slate)
                  Text(text)
                }
                .slateText(.caption).foregroundStyle(Slate.foreground)
              } else {
                SlateBadge(text: text, icon: icon, tint: tone.slate)
              }
            }
          }
        }
      }
      section("Assignees", empty: assignees.isEmpty) {
        DividedRows(assignees) { person($0) { EmptyView() } }
      }
      section("Labels", empty: labels.isEmpty) {
        FlowRow(spacing: 8, lineSpacing: 8) {
          ForEach(labels, id: \.self) { SlateBadge(text: $0) }
        }
        .padding(.horizontal, 12).padding(.vertical, 12).frame(maxWidth: .infinity, alignment: .leading)
      }
      section("Milestone", empty: milestone == nil) {
        SheetRow { Text(milestone ?? "") }
      }
      section(linkedTitle, empty: linked.isEmpty) {
        DividedRows(linked) { item in
          Button { open?(item) } label: {
            SheetRow {
              DesignIcon(linkedPullRequests ? "git-pull-request" : "circle-dot", size: 16).foregroundStyle(item.closed ? Slate.mergedText : Slate.successText)
              (Text(item.title) + Text(verbatim: " #\(item.number)").foregroundStyle(Slate.mutedForeground)).lineLimit(2)
                .frame(maxWidth: .infinity, alignment: .leading)
              if open != nil {
                DesignIcon("chevron-right", size: 16).foregroundStyle(Slate.mutedForeground)
              }
            }
          }
          .buttonStyle(.plain).allowsHitTesting(open != nil)
        }
      }
    }
  }

  /// A reviewer's latest review, or Requested while they have none.
  static func state(_ state: String?) -> (String, String, Tone) {
    switch state {
    case "APPROVED": ("circle-check", String(localized: "Approved"), .ok)
    case "CHANGES_REQUESTED": ("circle-x", String(localized: "Changes requested"), .bad)
    case "COMMENTED": ("message-square", String(localized: "Commented"), .neutral)
    case "DISMISSED": ("circle-dot", String(localized: "Dismissed"), .neutral)
    default: ("eye", String(localized: "Requested"), .neutral)
    }
  }

  private func section(_ title: LocalizedStringKey, empty: Bool, @ViewBuilder rows: () -> some View) -> some View {
    VStack(alignment: .leading, spacing: 8) {
      SheetLabel(title)
      SlateCard {
        if empty {
          SheetRow { Text("None").foregroundStyle(Slate.mutedForeground) }
        } else {
          rows()
        }
      }
    }
  }

  /// At the largest sizes the review's badge goes under the name, so the row keeps to the screen.
  private func person(_ login: String, @ViewBuilder trailing: () -> some View) -> some View {
    let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 12))
    return SheetRow {
      Avatar(repository: repository, login: login, size: 24)
      layout {
        Text(login).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
        trailing().fixedSize(horizontal: !typeSize.isAccessibilitySize, vertical: false)
      }
    }
  }
}

/// A pull request's commits, oldest first, as GitHub's Changes lists them: title, short hash, author and age.
struct CommitsSheet: View {
  let repository: String
  let commits: [HostingCommit]

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      SheetHead(title: String(localized: "Commits")) { SheetDone() }
      if commits.isEmpty {
        Text("Couldn’t read the commits. Try again.").slateText(.muted).foregroundStyle(Slate.mutedForeground)
      } else {
        SlateCard {
          DividedRows(commits) { commit in
            SheetRow {
              Avatar(repository: repository, login: commit.author, size: 24)
              CommitWords(commit: commit).frame(maxWidth: .infinity, alignment: .leading)
            }
            .accessibilityElement(children: .combine)
          }
        }
      }
    }
  }
}

/// A commit's title, then its short hash, author and age.
struct CommitWords: View {
  let commit: HostingCommit

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      Text(commit.title).slateText(.ui).foregroundStyle(Slate.foreground).lineLimit(2)
      (Text(verbatim: String(commit.sha.prefix(7))).font(SlateText.caption.weight(.regular).monospaced.font)
        + Text(verbatim: [commit.author, commit.at.map { Feed.age($0) }].compactMap(\.self).map { " · \($0)" }.joined()))
        .slateCaption()
    }
  }
}

/// A sheet's title row: what comes before the title, the title, and what comes after it.
struct SheetHead<Leading: View, Trailing: View>: View {
  let title: String
  /// Between Cancel and an action, as iOS centers a sheet's title.
  var centered = false
  @ViewBuilder var leading: Leading
  @ViewBuilder var trailing: Trailing

  var body: some View {
    HStack(spacing: 8) {
      leading
      SheetTitle(text: title).frame(maxWidth: .infinity, alignment: centered ? .center : .leading).multilineTextAlignment(centered ? .center : .leading)
      trailing
    }
    .frame(minHeight: 44)
  }
}

extension SheetHead where Leading == EmptyView {
  init(title: String, @ViewBuilder trailing: () -> Trailing) {
    self.init(title: title, leading: { EmptyView() }, trailing: trailing)
  }
}

extension SheetHead where Leading == EmptyView, Trailing == EmptyView {
  init(title: String) {
    self.init(title: title, leading: { EmptyView() }, trailing: { EmptyView() })
  }
}

/// Done at a sheet's top right.
struct SheetDone: View {
  @Environment(Overlays.self) private var overlays

  var body: some View {
    Button("Done") { overlays.dismiss() }.buttonStyle(SlateButtonStyle(kind: .ghost)).fixedSize()
  }
}

/// A quiet label over a sheet's card.
struct SheetLabel: View {
  let text: Text

  init(_ key: LocalizedStringKey) {
    text = Text(key)
  }

  init(verbatim words: String) {
    text = Text(verbatim: words)
  }

  var body: some View {
    text.slateText(.caption).foregroundStyle(Slate.mutedForeground).padding(.top, 4).accessibilityAddTraits(.isHeader)
  }
}

/// A row in a sheet's card: 44 points or more, 12 from the card's sides.
struct SheetRow<Content: View>: View {
  @ViewBuilder var content: Content

  var body: some View {
    HStack(spacing: 12) { content }
      .slateText(.muted).foregroundStyle(Slate.foreground)
      .padding(.horizontal, 12).padding(.vertical, 8).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
      .contentShape(Rectangle())
  }
}

/// A card's rows with a line between each two.
struct DividedRows<Item, Row: View>: View {
  let items: [Item]
  @ViewBuilder var row: (Item) -> Row

  init(_ items: [Item], @ViewBuilder row: @escaping (Item) -> Row) {
    self.items = items
    self.row = row
  }

  var body: some View {
    ForEach(Array(items.enumerated()), id: \.offset) { index, item in
      if index > 0 {
        SlateDivider()
      }
      row(item)
    }
  }
}
