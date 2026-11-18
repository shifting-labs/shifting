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
import ByteQuaySync
import SwiftUI

/// Which half of a task with a pull request shows: the task, or its pull request.
enum TaskPane {
  case task, pullRequest
}

/// The design's Task | Pull request switch under a task's nav bar.
struct TaskPaneSwitch: View {
  @Binding var pane: TaskPane

  var body: some View {
    HStack(spacing: 0) {
      segment("Task", .task)
      segment("Pull request", .pullRequest)
    }
    .padding(2)
    .background(BQ.pill, in: RoundedRectangle(cornerRadius: 10))
    .padding(.horizontal, 16).padding(.bottom, 8)
    .accessibilityElement(children: .contain)
  }

  private func segment(_ title: LocalizedStringKey, _ value: TaskPane) -> some View {
    let on = pane == value
    return Button { pane = value } label: {
      Text(title).bqFont(15, 20, weight: on ? .semibold : .regular, relativeTo: .subheadline).foregroundStyle(on ? BQ.fg : BQ.fg2)
        .frame(maxWidth: .infinity, minHeight: 36)
        .background(on ? BQ.surface : .clear, in: RoundedRectangle(cornerRadius: 8))
        .shadow(color: .black.opacity(on ? 0.12 : 0), radius: 2, y: 1)
        .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityAddTraits(on ? [.isSelected, .isButton] : .isButton)
  }
}

/// A task's pull request as the design's summary card: a tinted state tile, "repo #n · State", the title on two lines, the
/// checks by outcome, its reviews and whether it can merge. A tap opens the pull request.
struct TaskPullRequestCard: View {
  @Environment(Shell.self) private var shell
  let pull: PullRequestSummary
  let detail: ReadPullRequestDetail?
  /// Opens the pull request; its page on top by default.
  var open: (() -> Void)?

  var body: some View {
    let state = Self.state(pull, detail: detail)
    let counts = PullRequestScreen.counts(detail?.checks ?? [])
    let approvals = detail?.facts?.approvals ?? 0
    let merge = Self.merge(state: state.label, detail: detail, counts: counts)
    Button {
      if let open {
        open()
      } else {
        shell.show(pull)
      }
    } label: {
      HStack(alignment: .top, spacing: 12) {
        DesignIcon(state.icon, size: 20).foregroundStyle(state.color)
          .frame(width: 40, height: 40).background(state.tint, in: RoundedRectangle(cornerRadius: 12))
        VStack(alignment: .leading, spacing: 3) {
          Text(verbatim: "\(pull.repository) #\(pull.number) · \(state.label)").bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
          Text(MarkdownView.title(detail?.title ?? pull.title)).bqFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(BQ.fg)
            .lineLimit(2).multilineTextAlignment(.leading)
          FlowRow(spacing: 12, lineSpacing: 4) {
            if let counts {
              ForEach([(counts.passed, "circle-check", BQ.ok), (counts.failed, "circle-x", BQ.bad), (counts.pending, "circle-dot", BQ.warn)]
                .filter { $0.0 > 0 }, id: \.1)
              { count, icon, color in
                HStack(spacing: 4) {
                  DesignIcon(icon, size: 14)
                  Text(String(count)).monospacedDigit()
                }
                .fontWeight(.semibold).foregroundStyle(color)
              }
            }
            HStack(spacing: 4) {
              DesignIcon("user-check", size: 14)
              Text(approvals == 0 ? String(localized: "No reviews") : approvals == 1 ? String(localized: "1 approval") : String(localized: "\(approvals) approvals"))
            }
            .foregroundStyle(BQ.fg2)
            if let merge {
              HStack(spacing: 4) {
                DesignIcon(merge.icon, size: 14)
                Text(merge.text)
              }
              .fontWeight(.semibold).foregroundStyle(merge.color)
            }
          }
          .bqFont(13.5, 19, relativeTo: .footnote).padding(.top, 3)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        DesignIcon("chevron-right", size: 18).foregroundStyle(BQ.fg3).frame(maxHeight: .infinity)
      }
      .padding(12)
      .background(BQ.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(BQ.line, lineWidth: 1) }
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel("\(state.label) pull request \(pull.repository) number \(pull.number): \(detail?.title ?? pull.title)")
    .accessibilityValue([merge?.text, approvals == 0 ? String(localized: "No reviews") : nil].compactMap(\.self).joined(separator: ", "))
    .accessibilityHint("Opens the pull request")
  }

  /// The tile: Open green, Draft gray, Merged purple, Closed red.
  static func state(_ pull: PullRequestSummary, detail: ReadPullRequestDetail?) -> (icon: String, color: Color, tint: Color, label: String) {
    switch detail?.state.lowercased() ?? pull.state.rawValue {
    case "merged": ("git-merge", BQ.merged, BQ.mergedTint, String(localized: "Merged"))
    case "closed": ("git-pull-request-closed", BQ.bad, BQ.badTint, String(localized: "Closed"))
    default: detail?.draft ?? pull.draft ? ("git-pull-request-draft", BQ.fg2, BQ.pill, String(localized: "Draft"))
      : ("git-pull-request", BQ.ok, BQ.okTint, String(localized: "Open"))
    }
  }

  /// Where merging stands, as the design words it; none once merged.
  static func merge(state: String, detail: ReadPullRequestDetail?, counts: CheckCounts?) -> (icon: String, text: String, color: Color)? {
    switch state {
    case String(localized: "Merged"): nil
    case String(localized: "Closed"): ("x", String(localized: "Closed"), BQ.bad)
    case String(localized: "Draft"): ("pencil", String(localized: "Draft"), BQ.fg2)
    default:
      if (counts?.failed ?? 0) > 0 || PullRequestScreen.blocked(detail?.facts, counts: counts) != nil {
        ("circle-x", String(localized: "Blocked"), BQ.bad)
      } else if (counts?.pending ?? 0) > 0 {
        ("clock", String(localized: "Checks running"), BQ.warn)
      } else if (detail?.facts?.approvals ?? 0) > 0 {
        ("circle-check", String(localized: "Ready to merge"), BQ.ok)
      } else {
        ("circle-dot", String(localized: "Needs review"), BQ.fg2)
      }
    }
  }
}

/// A task's Pull request view: the summary, then Conversation, Checks and Files as pills over their content; the task's own
/// composer stays below.
struct TaskPullRequestView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  let pull: PullRequestSummary
  let detail: ReadPullRequestDetail?
  var openCard: (() -> Void)?
  @State private var tab = Tab.checks
  @State private var open: Int64?

  enum Tab: CaseIterable {
    case conversation, checks, files
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      TaskPullRequestCard(pull: pull, detail: detail, open: openCard)
      HStack(spacing: 8) {
        ForEach(Tab.allCases, id: \.self) { value in
          let on = tab == value
          Button { tab = value } label: {
            Text(value == .conversation ? "Conversation" : value == .checks ? "Checks" : "Files")
              .bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(on ? BQ.inverse : BQ.fg)
              .padding(.horizontal, 14).frame(minHeight: 36).background(on ? BQ.fg : BQ.pill, in: Capsule())
          }
          .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
        }
      }
      if let detail, let head = detail.expectedHead {
        switch tab {
        case .conversation: conversation(detail, head: head)
        case .checks: checks(detail)
        case .files: files(head)
        }
      } else {
        LoadingLine()
      }
    }
  }

  @ViewBuilder private func conversation(_ detail: ReadPullRequestDetail, head: String) -> some View {
    if !detail.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
      MarkdownView(text: detail.body, size: 16, repository: pull.repository).foregroundStyle(BQ.fg)
    }
    if case let .pullRequestDiscussion(page) = read(PullRequestScreen.discussionQuery(pull, head: head)) {
      // The latest few, as the design keeps this view short; the pull request page has the rest.
      PullRequestTimeline(events: Array(page.events.suffix(4)), base: detail.baseRef ?? "", request: pull)
    } else {
      LoadingLine()
    }
  }

  @ViewBuilder private func checks(_ detail: ReadPullRequestDetail) -> some View {
    if detail.checks.isEmpty {
      Text("No checks").bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg2)
    } else {
      VStack(spacing: 0) {
        ForEach(Array(detail.checks.enumerated()), id: \.offset) { _, check in
          InlineCheck(check: check, open: open == check.id && check.id != nil, toggle: { open = open == check.id ? nil : check.id },
                      load: { job in
                        store.isPreview ? SampleData.job(check) : try await sync.job(job, workspaceID: pull.workspaceID, macID: pull.macID)
                      },
                      rerun: detail.state.lowercased() == "open" && detail.viewerCanWrite == true && check.completedAt != nil
                        ? { job in await PullRequestScreen.rerun(job, request: pull, sync: sync, store: store, overlays: overlays) } : nil)
            .overlay(alignment: .bottom) { Rectangle().fill(BQ.sep).frame(height: 0.5) }
        }
      }
      .background(BQ.surface)
      .clipShape(RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
    }
  }

  @ViewBuilder private func files(_ head: String) -> some View {
    let pages = PullRequestScreen.filePages(pull, head: head, read: read)
    if pages.isEmpty {
      LoadingLine()
    } else {
      let files = pages.flatMap(\.files)
      Text(verbatim: "\(files.count == 1 ? String(localized: "1 file") : String(localized: "\(files.count) files")) · +\(files.map(\.additions).reduce(0, +)) −\(files.map(\.deletions).reduce(0, +))")
        .bqFont(13, 18, mono: true, relativeTo: .footnote).foregroundStyle(BQ.fg2)
      VStack(spacing: 0) {
        ForEach(files, id: \.path) { file in
          Button {
            shell.show(PatchRoute(pullRequest: pull, head: head, path: file.path, additions: file.additions, deletions: file.deletions))
          } label: {
            HStack(spacing: 10) {
              DesignIcon("file-code", size: 17).foregroundStyle(BQ.fg2)
              VStack(alignment: .leading, spacing: 0) {
                Text((file.path as NSString).lastPathComponent).bqFont(15.5, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg)
                let folder = (file.path as NSString).deletingLastPathComponent
                if !folder.isEmpty {
                  Text(folder + "/").bqFont(12, 16, mono: true, relativeTo: .caption).foregroundStyle(BQ.fg2).lineLimit(1).truncationMode(.head)
                }
              }
              .frame(maxWidth: .infinity, alignment: .leading)
              Text("+\(file.additions)").foregroundStyle(BQ.ok)
              Text("−\(file.deletions)").foregroundStyle(BQ.bad)
            }
            .bqFont(13, 18, mono: true, relativeTo: .footnote)
            .padding(.horizontal, 14).padding(.vertical, 8).frame(minHeight: 52)
            .overlay(alignment: .bottom) { Rectangle().fill(BQ.sep).frame(height: 0.5) }
            .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .accessibilityLabel("\(file.path), \(file.additions) additions, \(file.deletions) deletions")
        }
      }
      .background(BQ.surface)
      .clipShape(RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
    }
  }

  private func read(_ query: ReadQuery) -> ReadData? {
    sync.reads.state(query, macID: pull.macID).data
  }

  /// What the task's Pull request view reads while it shows: the pull request, its conversation's first page and its files.
  static func addresses(_ pull: PullRequestSummary, detail: ReadPullRequestDetail?, sync: CompanionSyncService) -> [ReadAddress] {
    var queries = [ReadQuery.pullRequest(workspaceID: pull.workspaceID, number: pull.number)]
    if let head = detail?.expectedHead {
      queries.append(PullRequestScreen.discussionQuery(pull, head: head))
      let pages = PullRequestScreen.filePages(pull, head: head) { sync.reads.state($0, macID: pull.macID).data }
      queries += (1 ... min(20, max(1, pages.count + (pages.last?.hasNext == true ? 1 : 0)))).map { PullRequestScreen.filesQuery(pull, head: head, page: $0) }
    }
    return queries.map { ReadAddress(macID: pull.macID, query: $0) }
  }
}

/// A check that opens in place, as the design's task view has it: its steps, the end of its log on dark, and Re-run.
private struct InlineCheck: View {
  let check: ReadCheck
  let open: Bool
  let toggle: () -> Void
  let load: (Int64) async throws -> HostingJob
  let rerun: ((Int64) async -> Bool)?
  @State private var job: HostingJob?
  @State private var failure: String?
  @State private var running = false

  var body: some View {
    let look = PullRequestChecks.look(check)
    VStack(alignment: .leading, spacing: 0) {
      Button(action: toggle) {
        HStack(spacing: 12) {
          DesignIcon(look.icon, size: 18).foregroundStyle(look.color)
          Text(check.name).bqFont(14.5, 19, mono: true, relativeTo: .subheadline).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
          Text(PullRequestChecks.time(check)).bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).multilineTextAlignment(.trailing)
          if check.id != nil {
            DesignIcon(open ? "chevron-up" : "chevron-down", size: 16).foregroundStyle(BQ.fg3)
          }
        }
        .padding(.leading, 16).padding(.trailing, 14).padding(.vertical, 10).frame(minHeight: 52)
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain).disabled(check.id == nil)
      .accessibilityValue(check.id == nil ? "" : open ? String(localized: "Expanded") : String(localized: "Collapsed"))
      if open, let id = check.id {
        VStack(alignment: .leading, spacing: 10) {
          if let job {
            VStack(spacing: 0) {
              ForEach(Array(job.steps.enumerated()), id: \.offset) { _, step in
                let read = CheckSheet.read(step)
                let mark = PullRequestChecks.look(read)
                HStack(spacing: 10) {
                  DesignIcon(mark.icon, size: 15).foregroundStyle(mark.color)
                  Text(step.name).bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
                  Text(PullRequestChecks.time(read)).bqFont(13, 18, relativeTo: .footnote).monospacedDigit().foregroundStyle(BQ.fg2)
                }
                .frame(minHeight: 34)
              }
            }
            if !job.log.isEmpty {
              VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(job.log.split(separator: "\n", omittingEmptySubsequences: false).enumerated()), id: \.offset) { _, line in
                  Text(String(line)).foregroundStyle(Self.color(line))
                }
              }
              .bqFont(12, 18, mono: true, relativeTo: .caption).textSelection(.enabled)
              .padding(.horizontal, 12).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading)
              .background(BQ.color(0x1F2328, 0x0D1117), in: RoundedRectangle(cornerRadius: 10))
              .accessibilityElement(children: .ignore).accessibilityLabel("Log").accessibilityValue(job.log)
            }
          } else if let failure {
            NoticeRow(icon: "cloud-off", text: failure, tone: .bad, action: String(localized: "Retry")) { Task { await fetch(id) } }
          } else {
            LoadingLine()
          }
          if let rerun {
            Button {
              running = true
              Task {
                _ = await rerun(id)
                running = false
              }
            } label: {
              Label { Text("Re-run") } icon: { DesignIcon("refresh-cw", size: 15) }
                .bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg)
                .padding(.horizontal, 14).frame(minHeight: 40)
                .background(BQ.raised, in: Capsule()).overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
            }
            .buttonStyle(.plain).disabled(running)
          }
        }
        .padding(.leading, 16).padding(.trailing, 14).padding(.bottom, 14)
        .task(id: id) { await fetch(id) }
      }
    }
  }

  private func fetch(_ id: Int64) async {
    do {
      job = try await load(id)
      failure = nil
    } catch {
      failure = (error as? HostingClientError ?? .unavailable).localizedDescription
    }
  }

  /// A log line's color on the dark card: failures red, passes green, commands gray.
  static func color(_ line: Substring) -> Color {
    if line.contains("FAIL") || line.contains("✕") || line.hasPrefix("Error") {
      return BQ.color(0xFF8589, 0xFF8589)
    }
    if line.hasPrefix("PASS") || line.hasPrefix("✓") {
      return BQ.color(0x7DCE96, 0x7DCE96)
    }
    return line.hasPrefix("$") ? BQ.color(0x8C959F, 0x8C959F) : BQ.color(0xE6EDF3, 0xE6EDF3)
  }
}

/// The pull requests around a task as chips, as the Mac's task panel switcher lists them; shown when there is more than one.
/// The chosen one is filled in. A started task without a pull request yet opens that task, as on the Mac.
struct RelatedPullRequestChips: View {
  @Environment(CompanionSyncService.self) private var sync
  let items: [ReadRelatedPullRequest]
  /// The task's own repository, whose name the chips leave out.
  let repository: String
  let macID: UUID
  /// The chosen pull request, as "owner/name#number".
  let selected: String?
  let pick: (ReadRelatedPullRequest) -> Void

  var body: some View {
    FlowRow(spacing: 8, lineSpacing: 8) {
      ForEach(Array(items.enumerated()), id: \.offset) { _, item in
        let key = Self.key(item)
        let on = key != nil && key == selected
        let look = Self.look(item)
        Button { pick(item) } label: {
          HStack(spacing: 6) {
            DesignIcon(look.icon, size: 15).foregroundStyle(on ? BQ.inverse : look.color)
            Text(item.number.map { "#\($0)" } ?? String(localized: "Task")).bqFont(14, 19, weight: .semibold, relativeTo: .subheadline)
              .foregroundStyle(on ? BQ.inverse : BQ.fg)
            if let detail = Self.detail(item, repository: repository) {
              Text(detail).bqFont(12.5, 17, weight: .medium, mono: true, relativeTo: .caption).foregroundStyle(on ? BQ.inverse : BQ.fg2)
                .lineLimit(1).truncationMode(.middle)
            }
          }
          .padding(.horizontal, 12).frame(minHeight: 36).background(on ? BQ.fg : BQ.pill, in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(item.number.map { String(localized: "Pull request \(item.repository) number \($0): \(item.title)") } ?? item.title)
        .accessibilityAddTraits(on ? .isSelected : [])
      }
    }
    .accessibilityElement(children: .contain).accessibilityLabel("Pull requests")
  }

  static func key(_ item: ReadRelatedPullRequest) -> String? {
    item.number.map { "\(item.repository.lowercased())#\($0)" }
  }

  /// The repository's name when it isn't the task's own, else nothing; a task without a pull request shows its title.
  static func detail(_ item: ReadRelatedPullRequest, repository: String) -> String? {
    guard item.number != nil else { return item.title.isEmpty ? nil : String(item.title.prefix(24)) }
    guard item.repository.caseInsensitiveCompare(repository) != .orderedSame else { return nil }
    return item.repository.split(separator: "/").last.map(String.init) ?? item.repository
  }

  static func look(_ item: ReadRelatedPullRequest) -> (icon: String, color: Color) {
    guard item.number != nil else { return ("square-terminal", BQ.info) }
    return switch item.state {
    case "merged": ("git-merge", BQ.merged)
    case "closed": ("git-pull-request-closed", BQ.bad)
    default: item.draft ? ("git-pull-request-draft", BQ.fg2) : ("git-pull-request", BQ.ok)
    }
  }
}
