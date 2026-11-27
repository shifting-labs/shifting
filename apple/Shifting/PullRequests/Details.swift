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
  @Environment(Overlays.self) private var overlays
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
      HStack {
        Text("Details").shFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(SH.fg)
        Spacer()
        Button("Done") { overlays.dismiss() }
          .shFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(SH.brandText).buttonStyle(.plain).frame(minHeight: 44)
      }
      if let reviewers {
        section("Reviewers", empty: reviewers.isEmpty) {
          ForEach(reviewers, id: \.login) { reviewer in
            let (icon, text, tone) = Self.state(reviewer.state)
            person(reviewer.login) { StatusChip(icon: icon, text: text, tone: tone).fixedSize() }
          }
        }
      }
      section("Assignees", empty: assignees.isEmpty) {
        ForEach(assignees, id: \.self) { person($0) { EmptyView() } }
      }
      section("Labels", empty: labels.isEmpty) {
        FlowRow(spacing: 6, lineSpacing: 6) {
          ForEach(labels, id: \.self) { label in
            Text(label).shFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(SH.fg)
              .padding(.horizontal, 10).padding(.vertical, 3).overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
          }
        }
        .padding(.horizontal, 14).padding(.vertical, 12).frame(maxWidth: .infinity, alignment: .leading)
      }
      section("Milestone", empty: milestone == nil) {
        row { Text(milestone ?? "").shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg) }
      }
      section(linkedTitle, empty: linked.isEmpty) {
        ForEach(linked, id: \.number) { item in
          Button { open?(item) } label: {
            row {
              DesignIcon(linkedPullRequests ? "git-pull-request" : "circle-dot", size: 17).foregroundStyle(item.closed ? SH.merged : SH.ok)
              Text(verbatim: "\(item.title) #\(item.number)").shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg).lineLimit(2)
                .frame(maxWidth: .infinity, alignment: .leading)
              if open != nil {
                DesignIcon("chevron-right", size: 17).foregroundStyle(SH.fg3)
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
      Text(title).textCase(.uppercase).shFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(SH.fg2).kerning(0.3)
      VStack(spacing: 0) {
        if empty {
          row { Text("None").shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg2) }
        } else {
          rows()
        }
      }
      .background(SH.surface)
      .clipShape(RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
    }
  }

  private func person(_ login: String, @ViewBuilder trailing: () -> some View) -> some View {
    row {
      Avatar(repository: repository, login: login, size: 28)
      Text(login).shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
      trailing()
    }
  }

  private func row(@ViewBuilder content: () -> some View) -> some View {
    HStack(spacing: 10, content: content)
      .padding(.horizontal, 14).padding(.vertical, 8).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
      .overlay(alignment: .bottom) { Rectangle().fill(SH.sep).frame(height: 0.5) }
      .contentShape(Rectangle())
  }
}

/// A pull request's commits, oldest first, as GitHub's Changes lists them: title, short hash, author and age.
struct CommitsSheet: View {
  @Environment(Overlays.self) private var overlays
  let repository: String
  let commits: [HostingCommit]

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      HStack {
        Text("Commits").shFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(SH.fg)
        Spacer()
        Button("Done") { overlays.dismiss() }
          .shFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(SH.brandText).buttonStyle(.plain).frame(minHeight: 44)
      }
      if commits.isEmpty {
        Text("Couldn’t read the commits. Try again.").shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2)
      } else {
        VStack(spacing: 0) {
          ForEach(commits, id: \.sha) { commit in
            HStack(alignment: .top, spacing: 10) {
              Avatar(repository: repository, login: commit.author, size: 24)
              VStack(alignment: .leading, spacing: 2) {
                Text(commit.title).shFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(SH.fg).lineLimit(2)
                Text([String(commit.sha.prefix(7)), commit.author, commit.at.map { Feed.age($0) }].compactMap(\.self).joined(separator: " · "))
                  .shFont(12.5, 17, relativeTo: .caption).foregroundStyle(SH.fg2)
              }
              .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 14).padding(.vertical, 10)
            .overlay(alignment: .bottom) { Rectangle().fill(SH.sep).frame(height: 0.5) }
            .accessibilityElement(children: .combine)
          }
        }
        .background(SH.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
      }
    }
  }
}
