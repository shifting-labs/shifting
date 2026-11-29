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

/// A pull request's size on its card, in one 44-point row: commits, files, and added and removed lines. A tap opens its description
/// under the row, read as the pull request's own page reads it and cut at 150 points; Read all opens it whole in a sheet.
struct PullFacts: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let subject: HomeSubject
  let pull: HomePull
  let mac: MacBadge
  @Binding var open: Bool
  let readAll: () -> Void
  @State private var height: CGFloat = 0

  /// How much of a long description shows in the card.
  static let folded: CGFloat = 150

  var body: some View {
    let state = Self.read(subject, mac: mac.id, sync: sync)
    let detail = Self.detail(state)
    VStack(alignment: .leading, spacing: 0) {
      Button { withAnimation(.easeOut(duration: 0.16)) { open.toggle() } } label: {
        HStack(spacing: 12) {
          PullCounts(pull: pull, commits: pull.commits ?? detail?.facts?.commits)
          Spacer(minLength: 4)
          HStack(spacing: 4) {
            Text(open ? "Hide" : "Description").fontWeight(.medium).fixedSize()
            DesignIcon(open ? "chevron-up" : "chevron-down", size: 15)
          }
          .shFont(14, 18, relativeTo: .subheadline).foregroundStyle(SH.brandText)
        }
        .padding(.horizontal, 6).frame(minHeight: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityValue(open ? String(localized: "Expanded") : String(localized: "Collapsed"))
      if open {
        description(state, detail: detail).padding(.horizontal, 6).padding(.bottom, 4)
      }
    }
    .padding(.horizontal, -6)
    // The pull request's page reads the same thing, with this iPhone's own sign-in; sample data already has it.
    .task(id: open) {
      if open, !store.isPreview, let query = Self.query(subject) {
        await sync.load(query, macID: mac.id, store: store)
      }
    }
  }

  @ViewBuilder private func description(_ state: ReadViewState, detail: ReadPullRequestDetail?) -> some View {
    if let detail {
      let long = height > Self.folded + 40
      VStack(alignment: .leading, spacing: 8) {
        PullMeta(detail: detail)
        if detail.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
          Text("No description").shFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2)
        } else {
          MarkdownView(text: detail.body, size: 14.5, repository: subject.repository)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .onGeometryChange(for: CGFloat.self, of: \.size.height) { height = $0 }
            // Only text well past the fold folds; a little more shows whole.
            .frame(maxHeight: long ? Self.folded : nil, alignment: .top)
            .clipped()
            .overlay(alignment: .bottom) {
              if long {
                LinearGradient(colors: [SH.surface.opacity(0), SH.surface], startPoint: .top, endPoint: .bottom).frame(height: 52).allowsHitTesting(false)
              }
            }
          if long {
            Button(action: readAll) {
              HStack(spacing: 2) {
                Text("Read all")
                DesignIcon("chevron-right", size: 14)
              }
              .shFont(14, 18, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.brandText)
              .padding(.horizontal, 4).frame(minHeight: 44).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.horizontal, -4).padding(.top, -6).padding(.bottom, -8)
          }
        }
      }
    } else if state.isUnavailable || state.message != nil {
      Text(state.message ?? String(localized: "Couldn’t read this pull request.")).shFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2)
        .frame(maxWidth: .infinity, alignment: .leading)
    } else {
      HStack(spacing: 8) {
        Spinner(size: 15, color: SH.fg2)
        Text("Reading the pull request…").shFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2)
      }
      .frame(minHeight: 32)
    }
  }

  static func query(_ subject: HomeSubject) -> ReadQuery? {
    guard subject.kind == .pullRequest, let workspace = subject.workspaceID, let number = subject.number else { return nil }
    return .pullRequest(workspaceID: workspace, number: number)
  }

  @MainActor static func read(_ subject: HomeSubject, mac: UUID, sync: CompanionSyncService) -> ReadViewState {
    query(subject).map { sync.reads.state($0, macID: mac) } ?? ReadViewState(isUnavailable: true)
  }

  static func detail(_ state: ReadViewState) -> ReadPullRequestDetail? {
    if case let .pullRequest(detail) = state.data {
      return detail
    }
    return nil
  }
}

/// Commits, files, and added and removed lines, each with its icon; a count its Mac doesn't know is left out.
struct PullCounts: View {
  let pull: HomePull
  var commits: Int?

  var body: some View {
    HStack(spacing: 12) {
      if let commits {
        count("git-commit-horizontal", commits)
      }
      if let files = pull.files {
        count("file-diff", files)
      }
      HStack(spacing: 6) {
        Text(verbatim: "+\(pull.additions.formatted())").foregroundStyle(Hue.green.color)
        Text(verbatim: "−\(pull.deletions.formatted())").foregroundStyle(Hue.red.color)
      }
    }
    .shFont(13.5, 18, relativeTo: .footnote).monospacedDigit().lineLimit(1).minimumScaleFactor(0.7)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(Self.spoken(pull, commits: commits))
  }

  private func count(_ icon: String, _ value: Int) -> some View {
    HStack(spacing: 4) {
      DesignIcon(icon, size: 15).foregroundStyle(SH.fg2)
      Text(verbatim: value.formatted()).foregroundStyle(SH.fg)
    }
  }

  static func spoken(_ pull: HomePull, commits: Int?) -> String {
    var parts: [String] = []
    if let commits {
      parts.append(commits == 1 ? String(localized: "1 commit") : String(localized: "\(commits) commits"))
    }
    if let files = pull.files {
      parts.append(files == 1 ? String(localized: "1 file") : String(localized: "\(files) files"))
    }
    parts.append(String(localized: "\(pull.additions) lines added, \(pull.deletions) removed"))
    return parts.joined(separator: ", ")
  }
}

/// A pull request's size as the sheet shows it: each count over its name, in equal cells; a count nobody knows has no cell.
struct PullGrid: View {
  let pull: HomePull
  var commits: Int?
  var checks: CheckCounts?

  var body: some View {
    HStack(spacing: 0) {
      if let commits {
        cell(Text(verbatim: commits.formatted()), commits == 1 ? "commit" : "commits", first: true)
      }
      if let files = pull.files {
        cell(Text(verbatim: files.formatted()), files == 1 ? "file" : "files", first: commits == nil)
      }
      cell(Text(verbatim: "+\(pull.additions.formatted())").foregroundStyle(Hue.green.color) + Text(verbatim: " −\(pull.deletions.formatted())").foregroundStyle(Hue.red.color),
           "lines", first: commits == nil && pull.files == nil)
      if let checks {
        cell(Text(verbatim: "\(checks.passed)/\(checks.total)"), "checks", first: false)
      }
    }
    .background(SH.surface, in: RoundedRectangle(cornerRadius: 14))
    .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(PullCounts.spoken(pull, commits: commits) + (checks.map { String(localized: ", \($0.passed) of \($0.total) checks passed") } ?? ""))
  }

  private func cell(_ value: Text, _ name: LocalizedStringKey, first: Bool) -> some View {
    VStack(spacing: 0) {
      value.shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg).monospacedDigit().lineLimit(1).minimumScaleFactor(0.6)
      Text(name).shFont(12.5, 16, relativeTo: .caption).foregroundStyle(SH.fg2).lineLimit(1)
    }
    .padding(.horizontal, 4).padding(.vertical, 10)
    .frame(maxWidth: .infinity)
    .overlay(alignment: .leading) {
      if !first {
        Rectangle().fill(SH.sep).frame(width: 1)
      }
    }
  }
}

/// A pull request's branches and how its checks stand, wrapping.
struct PullMeta: View {
  let detail: ReadPullRequestDetail
  /// The sheet says the checks in its grid.
  var checks = true

  var body: some View {
    FlowRow(spacing: 6, lineSpacing: 6) {
      if let head = detail.headRef, let base = detail.baseRef {
        DesignIcon("git-branch", size: 14).accessibilityLabel("Branch")
        branch(head)
        DesignIcon("arrow-right", size: 13).accessibilityLabel("into")
        branch(base)
      }
      if checks, let counts = PullRequestScreen.counts(detail.checks) {
        let look: (icon: String, hue: Hue) = counts.failed > 0 ? ("circle-x", .red) : counts.pending > 0 ? ("clock", .amber) : ("circle-check", .green)
        HStack(spacing: 4) {
          DesignIcon(look.icon, size: 14).foregroundStyle(look.hue.color)
          Text(verbatim: "\(counts.passed)/\(counts.total)").monospacedDigit().foregroundStyle(SH.fg)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(String(localized: "\(counts.passed) of \(counts.total) checks passed"))
      }
    }
    .shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2)
  }

  private func branch(_ name: String) -> some View {
    Text(name).shFont(12, 16, mono: true, relativeTo: .caption).foregroundStyle(SH.fg).lineLimit(1).truncationMode(.middle)
      .padding(.horizontal, 6).padding(.vertical, 2).background(SH.pill, in: RoundedRectangle(cornerRadius: 6))
  }
}

/// A pull request's whole description in a sheet over Home: its key, title and author, its size and checks, its branches, the text,
/// and the card's own options, so the decision can be made where it was read.
struct PullDescriptionSheet: View {
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.dismiss) private var dismiss
  let card: HomeCard
  let pull: HomePull
  let mac: MacBadge
  let openPull: () -> Void
  let choose: (HomeOption) -> Void

  var body: some View {
    let subject = card.subject
    let detail = PullFacts.detail(PullFacts.read(subject, mac: mac.id, sync: sync))
    VStack(spacing: 0) {
      HStack(spacing: 6) {
        DesignIcon(subject.look.icon, size: 15).foregroundStyle(subject.look.hue.color)
        KeyText(key: subject.ref).shFont(13.5, 18, weight: .medium, relativeTo: .footnote).foregroundStyle(SH.brandText)
        Spacer(minLength: 0)
        Button {
          dismiss()
          openPull()
        } label: {
          DesignIcon("arrow-up-right", size: 20).foregroundStyle(SH.fg2).frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Open the pull request")
        Button { dismiss() } label: {
          DesignIcon("x", size: 20).foregroundStyle(SH.fg2).frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Close")
      }
      .padding(.leading, 16).padding(.trailing, 6).padding(.top, 14)
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          if let title = subject.chipTitle {
            Text(title).shFont(20, 25, weight: .medium, relativeTo: .title3).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading)
              .accessibilityAddTraits(.isHeader)
          }
          if let author = subject.author {
            HStack(spacing: 6) {
              Avatar(repository: subject.repository, login: author, size: 20)
              Text(author).shFont(13.5, 18, relativeTo: .footnote).foregroundStyle(SH.fg)
            }
          }
          PullGrid(pull: pull, commits: pull.commits ?? detail?.facts?.commits, checks: detail.flatMap { PullRequestScreen.counts($0.checks) })
          if let detail {
            PullMeta(detail: detail, checks: false)
            Rectangle().fill(SH.sep).frame(height: 1)
            if detail.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
              Text("No description").shFont(15, 21, relativeTo: .subheadline).foregroundStyle(SH.fg2)
            } else {
              MarkdownView(text: detail.body, size: 15, repository: subject.repository)
            }
          }
        }
        .padding(.horizontal, 16).padding(.top, 4).padding(.bottom, 16)
      }
      if !card.options.isEmpty {
        VStack(spacing: 6) {
          ForEach(Array(card.options.enumerated()), id: \.element.id) { index, option in
            OptionRow(option: option, recommended: index == card.recommended, hold: nil, control: "o\(option.id)") {
              dismiss()
              choose(option)
            }
          }
        }
        .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 12)
      }
    }
    .background(SH.raised)
    .presentationDetents([.fraction(0.86), .large])
    .presentationDragIndicator(.visible)
    .presentationCornerRadius(28)
  }
}
