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
          HStack(spacing: 8) {
            Text(open ? "Hide" : "Description").fixedSize()
            DesignIcon(open ? "chevron-up" : "chevron-down", size: 16).foregroundStyle(Slate.mutedForeground)
          }
          .slateText(.ui).foregroundStyle(Slate.foreground)
        }
        .frame(minHeight: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityValue(open ? String(localized: "Expanded") : String(localized: "Collapsed"))
      if open {
        description(state, detail: detail).padding(.bottom, 4)
      }
    }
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
          Text("No description").slateText(.muted).foregroundStyle(Slate.mutedForeground)
        } else {
          MarkdownView(text: detail.body, size: 14.5, repository: subject.repository, style: .conversation)
            .foregroundStyle(Slate.foreground)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .onGeometryChange(for: CGFloat.self, of: \.size.height) { height = $0 }
            // Only text well past the fold folds; a little more shows whole.
            .frame(maxHeight: long ? Self.folded : nil, alignment: .top)
            .clipped()
            .overlay(alignment: .bottom) {
              if long {
                LinearGradient(colors: [Slate.card.opacity(0), Slate.card], startPoint: .top, endPoint: .bottom).frame(height: 32).allowsHitTesting(false)
              }
            }
          if long {
            Button("Read all", action: readAll).buttonStyle(SlateButtonStyle(kind: .ghost))
              .padding(.horizontal, -16).padding(.vertical, -8)
          }
        }
      }
    } else if state.isUnavailable || state.message != nil {
      Text(state.message ?? String(localized: "Couldn’t read this pull request.")).slateText(.muted).foregroundStyle(Slate.mutedForeground)
        .frame(maxWidth: .infinity, alignment: .leading)
    } else {
      HStack(spacing: 8) {
        Spinner(size: 16, color: Slate.mutedForeground)
        Text("Reading the pull request…").slateText(.muted).foregroundStyle(Slate.mutedForeground)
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
      HStack(spacing: 8) {
        Text(verbatim: "+\(pull.additions.formatted())").foregroundStyle(Slate.successText)
        Text(verbatim: "−\(pull.deletions.formatted())").foregroundStyle(Slate.destructive)
      }
    }
    .slateText(.caption.weight(.regular)).foregroundStyle(Slate.foreground).monospacedDigit().lineLimit(1).minimumScaleFactor(0.7)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(Self.spoken(pull, commits: commits))
  }

  private func count(_ icon: String, _ value: Int) -> some View {
    HStack(spacing: 4) {
      DesignIcon(icon, size: 16)
      Text(verbatim: value.formatted())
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
    let shape = RoundedRectangle(cornerRadius: Slate.cardRadius)
    HStack(spacing: 0) {
      if let commits {
        cell(Text(verbatim: commits.formatted()), commits == 1 ? "commit" : "commits", first: true)
      }
      if let files = pull.files {
        cell(Text(verbatim: files.formatted()), files == 1 ? "file" : "files", first: commits == nil)
      }
      cell(Text(verbatim: "+\(pull.additions.formatted())").foregroundStyle(Slate.successText) + Text(verbatim: " −\(pull.deletions.formatted())").foregroundStyle(Slate.destructive),
           "lines", first: commits == nil && pull.files == nil)
      if let checks {
        cell(Text(verbatim: "\(checks.passed)/\(checks.total)"), "checks", first: false)
      }
    }
    .background(Slate.card, in: shape)
    .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(PullCounts.spoken(pull, commits: commits) + (checks.map { String(localized: ", \($0.passed) of \($0.total) checks passed") } ?? ""))
  }

  private func cell(_ value: Text, _ name: LocalizedStringKey, first: Bool) -> some View {
    VStack(spacing: 0) {
      value.slateText(.ui).foregroundStyle(Slate.foreground).monospacedDigit().lineLimit(1).minimumScaleFactor(0.6)
      Text(name).slateCaption().lineLimit(1)
    }
    .padding(.horizontal, 4).padding(.vertical, 12)
    .frame(maxWidth: .infinity)
    .overlay(alignment: .leading) {
      if !first {
        Rectangle().fill(Slate.border).frame(width: 1)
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
    FlowRow(spacing: 8, lineSpacing: 8) {
      if let head = detail.headRef, let base = detail.baseRef {
        DesignIcon("git-branch", size: 16).accessibilityLabel("Branch")
        branch(head)
        DesignIcon("arrow-right", size: 12).accessibilityLabel("into")
        branch(base)
      }
      if checks, let counts = PullRequestScreen.counts(detail.checks) {
        let look: (icon: String, hue: Hue) = counts.failed > 0 ? ("circle-x", .red) : counts.pending > 0 ? ("clock", .amber) : ("circle-check", .green)
        HStack(spacing: 4) {
          DesignIcon(look.icon, size: 16).foregroundStyle(look.hue.slate)
          Text(verbatim: "\(counts.passed)/\(counts.total)").monospacedDigit().foregroundStyle(Slate.foreground)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(String(localized: "\(counts.passed) of \(counts.total) checks passed"))
      }
    }
    .slateCaption()
  }

  private func branch(_ name: String) -> some View {
    Text(name).slateText(.caption.monospaced).foregroundStyle(Slate.foreground).lineLimit(1).truncationMode(.middle)
      .padding(.horizontal, 6).padding(.vertical, 2).background(Slate.muted, in: RoundedRectangle(cornerRadius: 6))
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
      HStack(spacing: 4) {
        DesignIcon(subject.look.icon, size: 16).foregroundStyle(subject.tint)
        KeyText(key: subject.ref).slateText(.ui).foregroundStyle(Slate.foreground)
        Spacer(minLength: 0)
        SlateIconButton(icon: "arrow-up-right", color: Slate.mutedForeground, label: String(localized: "Open the pull request")) {
          dismiss()
          openPull()
        }
        SlateIconButton(icon: "x", color: Slate.mutedForeground, label: String(localized: "Close")) { dismiss() }
      }
      .padding(.leading, 16).padding(.trailing, 4).padding(.top, 16)
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          if let title = subject.chipTitle {
            Text(title).slateText(.h4).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
              .accessibilityAddTraits(.isHeader)
          }
          if let author = subject.author {
            HStack(spacing: 8) {
              Avatar(repository: subject.repository, login: author, size: 24)
              Text(author).slateText(.muted).foregroundStyle(Slate.foreground)
            }
          }
          PullGrid(pull: pull, commits: pull.commits ?? detail?.facts?.commits, checks: detail.flatMap { PullRequestScreen.counts($0.checks) })
          if let detail {
            PullMeta(detail: detail, checks: false)
            SlateDivider()
            if detail.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
              Text("No description").slateText(.muted).foregroundStyle(Slate.mutedForeground)
            } else {
              Prose(text: detail.body, repository: subject.repository)
            }
          }
        }
        .padding(.horizontal, 16).padding(.top, 4).padding(.bottom, 16)
      }
      if !card.options.isEmpty {
        VStack(spacing: 8) {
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
    .background(Slate.background)
    .presentationDetents([.fraction(0.86), .large])
    .presentationDragIndicator(.visible)
    .presentationCornerRadius(Slate.cardRadius)
  }
}
