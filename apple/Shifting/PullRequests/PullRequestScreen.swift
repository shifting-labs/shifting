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

/// A pull request opened on one of its tabs, as a task's View changes opens Files.
struct PullRequestTabRoute: Hashable {
  let pullRequest: PullRequestSummary
  let tab: PullRequestScreen.Tab
  /// Where a review finding is, as a Home card's View in Changes opens it over Files.
  var finding: HomeFinding.Anchor?
}

/// One file's diff, opened from Files.
struct PatchRoute: Hashable {
  let pullRequest: PullRequestSummary
  let head: String
  let path: String
  let additions: Int
  let deletions: Int
  /// A review comment's line to open at, with its thread showing.
  var line: Int?
  /// The side a finding's line counts on: LEFT for the old file, RIGHT for the new one; nil when only its number is known.
  var side: String?
}

extension PatchRoute {
  /// A finding's file at its line, in the pull request as just read. Nil in any version but the one the finding was checked
  /// against: its lines may have moved, so there is no exact place to open.
  init?(_ finding: HomeFinding.Anchor, in request: PullRequestSummary, at head: String, files: [ReadPRFile]) {
    guard finding.head == head else { return nil }
    let file = files.first { $0.path == finding.path }
    self.init(pullRequest: request, head: head, path: finding.path, additions: file?.additions ?? 0, deletions: file?.deletions ?? 0,
              line: finding.line, side: finding.side)
  }
}

/// A pull request: title, state and branches, then Conversation, Checks and Files, with Review, Approve and more in a floating bar.
/// Approve, merge and close go to GitHub or GitLab with this iPhone's sign-in; the private review runs on the Mac.
struct PullRequestScreen: View {
  enum Tab { case conversation, checks, files }

  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(\.openURL) private var openURL
  @Environment(Shell.self) private var shell
  @Environment(\.scenePhase) private var phase
  @Environment(\.dismiss) private var dismiss
  let request: PullRequestSummary
  @State private var tab = Self.firstTab
  /// The linked task whose conversation shows in a sheet.
  @State private var agent: AgentRole?
  /// The task whose pull request card opened this page, which its back button names.
  @State private var originTask: String?
  #if DEBUG
    /// `--ui-screen pr-checks` or `pr-files` opens on that tab for screenshots.
    nonisolated(unsafe) static var firstTab = Tab.conversation
  #else
    static let firstTab = Tab.conversation
  #endif
  /// The version on screen when this opened; a newer head shows "New commits" until Refresh.
  @State private var openedHead: String?
  @State private var outcome: HostingWriteResult?
  @State private var busy = false
  @State private var message: String?
  @State private var composing: PullRequestCompose?
  @State private var draft = ""
  @State private var posting = false
  /// The finding to show once this pull request is read, until the user goes anywhere else.
  @State private var finding: HomeFinding.Anchor?
  /// Files whose diff shows in place, and the Viewed marks tapped since the files were read.
  @State private var filesOpen: Set<String> = []
  /// The finding whose Ask field is being typed in; the bar steps aside for the keyboard.
  @State private var askingFinding: String?
  @State private var viewedNow: [String: Bool] = [:]
  /// How many changed files are drawn: a screenful with the tab, then more each frame. Every row of a large pull request at once,
  /// up to 600, held the main thread before the tab showed anything.
  @State private var filesDrawn = 20
  /// The conversation's pages to read: each next one once the one before says there is more.
  // ponytail: 10 pages of the host's timeline; a longer one shows its first 10.
  private let timelinePages = 10

  init(request: PullRequestSummary, tab: Tab = Self.firstTab, finding: HomeFinding.Anchor? = nil) {
    self.request = request
    _tab = State(initialValue: tab)
    _finding = State(initialValue: finding)
  }

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let mac = feed.mac(request.macID)
    let detail = detail
    VStack(spacing: 0) {
      // As on GitHub: the title, with its repository under it.
      NavHeader(title: detail.map { $0.title.replacingOccurrences(of: "`", with: "") } ?? "\(request.repository) #\(request.number)",
                subtitle: detail == nil ? nil : request.repository) { BackButton(label: originTask == nil ? nil : String(localized: "Task")) } trailing: {
        HStack(spacing: 8) {
          if let detail {
            GlassButton(icon: "info", label: "Details") { details(detail) }
          }
          GlassButton(icon: "ellipsis", label: "More actions") { more(detail) }
        }
      }
      ScrollView {
        VStack(alignment: .leading, spacing: 14) {
          if let detail {
            header(detail, mac: mac)
            tabs(detail)
            switch tab {
            case .conversation: conversation(detail, mac: mac)
            case .checks: checksTab(detail)
            case .files: files(detail)
            }
          } else if let message = state.message, !state.isWaiting {
            VStack(spacing: 12) {
              DesignIcon("cloud-off", size: 36).foregroundStyle(SH.bad)
              Text(message).shFont(17, 22, weight: .semibold).multilineTextAlignment(.center)
              Button("Retry") { Task { await refresh() } }.buttonStyle(SHButtonStyle(fill: false))
            }
            .frame(maxWidth: .infinity).padding(.top, 80).padding(.horizontal, 20)
          } else {
            LoadingCards()
          }
        }
        .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 130)
      }
    }
    .background(SH.page)
    .toolbar(.hidden, for: .navigationBar)
    .overlay(alignment: .bottom) {
      if let detail, detail.state.lowercased() == "open", askingFinding == nil {
        bar(detail)
      }
    }
    .overlay {
      if agent != nil, let head = detail?.expectedHead {
        GeometryReader { geometry in
          AgentSheet(request: request, linked: linked(head), role: $agent, height: geometry.size.height, openTask: openTask)
        }
      }
    }
    .onAppear {
      if let origin = shell.pullRequestOrigins.removeValue(forKey: request.scopedID) {
        originTask = origin
      }
    }
    .modifier(ReadPolling(addresses: addresses, interval: .seconds(reviewWaiting ? 5 : 60)))
    .environment(\.codeLines, codeLines)
    .onChange(of: detail?.expectedHead, initial: true) { _, head in
      if openedHead == nil {
        openedHead = head
      }
    }
    .onChange(of: state.isStale ? nil : detail?.expectedHead, initial: true) { _, head in
      if let head {
        showFinding(at: head)
      }
    }
    .onChange(of: tab) { finding = nil }
    .onChange(of: filesOpen) { finding = nil }
    .onDisappear { finding = nil }
    .task(id: phase == .active) {
      guard phase == .active else { return }
      do { try await Task.sleep(for: .seconds(2)) } catch { return }
      store.visit(request)
      if let head = detail?.expectedHead {
        store.markSeen(request, head: head)
      }
    }
  }

  // MARK: Reads

  /// The review read changes soon: a finding's answer is on its way, or a request about one is.
  private var reviewWaiting: Bool {
    guard let head = detail?.expectedHead, case let .pullRequestReview(review) = section(reviewQuery(head)) else { return false }
    let inFlight: [OutboxEntry.State] = [.localUnsent, .deliveryUnconfirmed, .cloudSubmitted, .accepted]
    return review.findings.contains { $0.replying == true } || sync.outbox.visibleEntries.contains { entry in
      guard entry.request.destinationMacID == request.macID else { return false }
      switch entry.request.operation {
      case let .findingAction(target, _, _, _, _, _, _), let .submitReview(target, _, _, _):
        return target.number == Int64(request.number) && (inFlight.contains(entry.state()) || entry.request.createdAt.timeIntervalSince1970 * 1000 > Double(review.generatedAt))
      default:
        return false
      }
    }
  }

  /// The lines a permalink alone on its line embeds, from GitHub with this iPhone's sign-in.
  private var codeLines: @MainActor @Sendable (URL) async -> [String]? {
    if store.isPreview {
      return { SampleData.codeLines($0) }
    }
    let (sync, workspaceID, macID) = (sync, request.workspaceID, request.macID)
    return { url in await sync.codeLines(url, workspaceID: workspaceID, macID: macID) }
  }

  private var query: ReadQuery {
    .pullRequest(workspaceID: request.workspaceID, number: request.number)
  }

  private var state: ReadViewState {
    sync.reads.state(query, macID: request.macID)
  }

  private var detail: ReadPullRequestDetail? {
    if case let .pullRequest(value) = state.data, value.shows(request) {
      return value
    }
    return nil
  }

  private func section(_ query: ReadQuery) -> ReadData? {
    sync.reads.state(query, macID: request.macID).data
  }

  private func discussionQuery(_ head: String, page: Int = 1) -> ReadQuery {
    Self.discussionQuery(request, head: head, page: page)
  }

  /// A page of the conversation; the first also carries every review thread.
  static func discussionQuery(_ request: PullRequestSummary, head: String, page: Int = 1) -> ReadQuery {
    .pullRequestDiscussion(workspaceID: request.workspaceID, number: request.number, expectedHead: head, page: page, pageSize: 20)
  }

  private func filesQuery(_ head: String, page: Int = 1) -> ReadQuery {
    Self.filesQuery(request, head: head, page: page)
  }

  static func filesQuery(_ request: PullRequestSummary, head: String, page: Int) -> ReadQuery {
    .pullRequestFiles(workspaceID: request.workspaceID, number: request.number, expectedHead: head, page: page, pageSize: 30)
  }

  /// The conversation's pages read so far, up to the ones asked for.
  private func discussionPages(_ head: String) -> [ReadPRDiscussion] {
    var pages: [ReadPRDiscussion] = []
    for page in 1 ... max(1, timelinePages) {
      guard case let .pullRequestDiscussion(value) = section(discussionQuery(head, page: page)) else { break }
      pages.append(value)
      if !value.hasNext {
        break
      }
    }
    return pages
  }

  private func filePages(_ head: String) -> [ReadPRFiles] {
    Self.filePages(request, head: head, read: section)
  }

  /// Every page of changed files read so far: Files reads them all, up to 600 files.
  static func filePages(_ request: PullRequestSummary, head: String, read: (ReadQuery) -> ReadData?) -> [ReadPRFiles] {
    var pages: [ReadPRFiles] = []
    for page in 1 ... 20 {
      guard case let .pullRequestFiles(value) = read(filesQuery(request, head: head, page: page)) else { break }
      pages.append(value)
      if !value.hasNext {
        break
      }
    }
    return pages
  }

  /// A file as a review comment names it: its name and line, with its folder in front when another of `paths` has the same
  /// name, such as `StorageClient.java:1078` or `storage/StorageClient.java:1078`.
  static func place(_ path: String, line: Int?, among paths: [String]) -> String {
    let parts = path.split(separator: "/").map(String.init)
    let name = parts.last ?? path
    let shared = paths.contains { $0 != path && $0.split(separator: "/").last.map(String.init) == name }
    let shown = shared && parts.count > 1 ? "\(parts[parts.count - 2])/\(name)" : name
    return line.map { "\(shown):\($0)" } ?? shown
  }

  /// A changed file's mark, as GitHub's file list colors them.
  static func fileStatus(_ status: String) -> (icon: String, color: Color) {
    switch status {
    case "added": ("square-plus", SH.ok)
    case "removed": ("square-minus", SH.bad)
    case "renamed", "copied": ("square-arrow-right", SH.info)
    default: ("square-dot", SH.warn)
    }
  }

  /// The changed files read so far; nil before the first page.
  private func changedFiles(_ head: String) -> [ReadPRFile]? {
    let pages = filePages(head)
    return pages.isEmpty ? nil : pages.flatMap(\.files)
  }

  private func reviewQuery(_ head: String) -> ReadQuery {
    .pullRequestReview(workspaceID: request.workspaceID, number: request.number, expectedHead: head, page: 1, pageSize: 20)
  }

  private var addresses: [ReadAddress] {
    guard !store.isPreview else { return [] }
    var queries = [query, .catalog]
    if let head = detail?.expectedHead {
      // Each next page once the one before says there is more: every file, and the conversation's pages asked for.
      let files = filePages(head)
      let conversation = discussionPages(head)
      queries += (1 ... min(20, max(1, files.count + (files.last?.hasNext == true ? 1 : 0)))).map { filesQuery(head, page: $0) }
      queries += (1 ... min(timelinePages, max(1, conversation.count + (conversation.last?.hasNext == true ? 1 : 0)))).map { discussionQuery(head, page: $0) }
      queries.append(reviewQuery(head))
      // The diff each finding is on and each file opened in Files, from the files already read.
      let findings = if case let .pullRequestReview(review) = section(reviewQuery(head)) {
        review.listed.compactMap(\.path)
      } else {
        [String]()
      }
      queries += Array(Set(findings.prefix(10) + filesOpen)).sorted()
        .map { .pullRequestPatch(workspaceID: request.workspaceID, number: request.number, expectedHead: head, path: $0) }
    }
    return queries.map { ReadAddress(macID: request.macID, query: $0) }
  }

  private func refresh() async {
    await sync.load(query, macID: request.macID, store: store, forceRefresh: true)
  }

  // MARK: Header

  private func header(_ detail: ReadPullRequestDetail, mac: MacBadge) -> some View {
    let pull = current(detail)
    let facts = detail.facts
    let state = pull.stateIcon
    let parts = request.repository.split(separator: "/", maxSplits: 1).map(String.init)
    // As on GitHub: the repository, a large title, the state filled in, the branches, then who opened it. Nothing slides sideways:
    // long branch names shorten in the middle, and when both are long the head takes its own line.
    return VStack(alignment: .leading, spacing: 12) {
      HStack(spacing: 8) {
        Avatar(repository: request.repository, size: 24)
        (Text(parts.first ?? request.repository) + Text(verbatim: parts.count > 1 ? " / " : "").foregroundColor(SH.fg2)
          + Text(parts.count > 1 ? parts[1] : "") + Text(verbatim: " #\(request.number)").foregroundColor(SH.fg2))
          .shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg).lineLimit(1)
      }
      Text(MarkdownView.title(detail.title)).shFont(26, 32, weight: .semibold, relativeTo: .title).foregroundStyle(SH.fg)
      FlowRow(spacing: 8, lineSpacing: 8) {
        HStack(spacing: 6) {
          DesignIcon(state.name, size: 16)
          Text(state.label)
        }
        .shFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(.white)
        .padding(.horizontal, 14).frame(minHeight: 34).background(Self.stateFill(pull), in: Capsule())
        if detail.baseRef != nil || detail.headRef != nil {
          BranchLine(spacing: 6) {
            if let base = detail.baseRef {
              BranchToken(name: base)
              DesignIcon("arrow-left", size: 16).foregroundStyle(SH.fg2)
            }
            if let head = detail.headRef {
              BranchToken(name: head)
            }
          }
          .frame(minHeight: 34)
        }
      }
      authorLine(detail, mac: mac).padding(.top, 4)
      if let openedHead, let head = detail.expectedHead, head != openedHead {
        NoticeRow(icon: "git-commit-horizontal", text: String(localized: "New commits since you opened this"), tone: .warn, action: String(localized: "Refresh")) {
          self.openedHead = head
        }
      }
      if let chip = outcomeChip(facts) {
        HStack { chip.chip; Spacer() }
      }
    }
  }

  /// Who opened it and when, large as on GitHub, then their place in the repository and the Mac it came through.
  private func authorLine(_ detail: ReadPullRequestDetail, mac: MacBadge) -> some View {
    let facts = detail.facts
    let role = login.map { detail.author.caseInsensitiveCompare($0) == .orderedSame } == true ? String(localized: "You")
      : PullRequestTimeline.association(facts?.association)
    let age = facts?.openedAt.map { Feed.age($0) }
    return HStack(alignment: .top, spacing: 12) {
      Avatar(repository: request.repository, login: detail.author, size: 44)
      VStack(alignment: .leading, spacing: 5) {
        (Text(detail.author).fontWeight(.semibold).foregroundColor(SH.fg) + Text(verbatim: age.map { " · \($0)" } ?? "").foregroundColor(SH.fg2))
          .shFont(17, 22, relativeTo: .headline).lineLimit(1)
        HStack(spacing: 8) {
          if let role {
            Text(role).shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
              .padding(.horizontal, 9).padding(.vertical, 1).overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
          }
          HStack(spacing: 5) {
            DesignIcon(mac.icon, size: 13).foregroundStyle(mac.color)
            Text("via \(mac.name)").lineLimit(1)
          }
          .shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
        }
      }
      .padding(.top, 2)
    }
    .accessibilityElement(children: .ignore)
    .accessibilityLabel([detail.author, age, role, String(localized: "via \(mac.name)")].compactMap(\.self).joined(separator: ", "))
  }

  /// This iPhone's sign-in for the repository's host, as the Mac's catalog names it.
  private var login: String? {
    guard case let .catalog(catalog) = sync.reads.state(.catalog, macID: request.macID).data else { return store.isPreview ? "alex" : nil }
    return catalog.workspaces.first { $0.id == request.workspaceID }?.hostingLogin
  }

  /// The summary row with the latest state the host reported, for icons and badges.
  private func current(_ detail: ReadPullRequestDetail) -> PullRequestSummary {
    var pull = request
    pull.draft = detail.draft
    return PullRequestSummary(id: pull.id, macID: pull.macID, workspaceID: pull.workspaceID, repository: pull.repository, hostingAccountID: pull.hostingAccountID,
                              provider: pull.provider, serverHost: pull.serverHost, number: pull.number, title: detail.title, author: detail.author,
                              reviewRequester: pull.reviewRequester, requestedReviewers: pull.requestedReviewers, reviewRequested: pull.reviewRequested, isMine: pull.isMine,
                              isWatched: pull.isWatched, state: PullRequestState(rawValue: detail.state.lowercased()) ?? pull.state, summary: pull.summary,
                              checksSummary: pull.checksSummary, headSHA: detail.expectedHead ?? pull.headSHA, updatedAt: pull.updatedAt, expiresAt: pull.expiresAt,
                              draft: detail.draft, checks: Self.counts(detail.checks), comments: pull.comments)
  }

  /// As on GitHub: who merged which commit into the base and when, and Delete branch while this sign-in may delete it.
  private func mergedBanner(_ detail: ReadPullRequestDetail) -> some View {
    let facts = detail.facts
    let deleted = outcome == .branchDeleted
    let line = [facts?.mergedBy.map { Text($0).fontWeight(.semibold).foregroundColor(SH.fg) + Text(" merged") } ?? Text("Merged"),
                facts?.mergeCommit.map { Text(" commit ") + Text($0).font(.system(size: 15, design: .monospaced)).foregroundColor(SH.fg) },
                detail.baseRef.map { Text(" into ") + Text($0).font(.system(size: 15, design: .monospaced)).foregroundColor(SH.fg) },
                facts?.mergedAt.map { Text(verbatim: " · \(Feed.age($0))") }].compactMap(\.self).reduce(Text(""), +)
    return VStack(alignment: .leading, spacing: 10) {
      HStack(spacing: 8) {
        DesignIcon("git-merge", size: 16).foregroundStyle(.white)
          .frame(width: 28, height: 28).background(Self.stateFill(current(detail)), in: Circle())
        Text("Branch merged").shFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(SH.merged)
      }
      line.shFont(15, 21, relativeTo: .subheadline).foregroundStyle(SH.fg2)
      if deleted {
        Label { Text("Branch deleted") } icon: { DesignIcon("check", size: 15) }
          .shFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(SH.merged)
      } else if facts?.canDeleteBranch == true || store.isPreview {
        Button { confirm(.deleteBranch, detail: detail) } label: {
          Text("Delete branch").shFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(SH.merged)
            .frame(maxWidth: .infinity, minHeight: 46)
            .background(SH.merged.opacity(0.12), in: Capsule())
            .overlay { Capsule().strokeBorder(SH.merged.opacity(0.45), lineWidth: 1) }
        }
        .buttonStyle(.plain).disabled(busy)
      }
    }
    .padding(16)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(SH.mergedTint, in: RoundedRectangle(cornerRadius: 16))
    .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(SH.merged.opacity(0.35), lineWidth: 1) }
    .padding(.top, 6)
  }

  /// GitHub's filled state badge: green open, purple merged, red closed, gray draft, white words on each.
  static func stateFill(_ pull: PullRequestSummary) -> Color {
    switch pull.state {
    case .merged: SH.color(0x8250DF, 0x8957E5)
    case .closed: SH.color(0xCF222E, 0xDA3633)
    default: pull.draft ? SH.color(0x6E7781, 0x6E7681) : SH.color(0x1F883D, 0x238636)
    }
  }

  private func outcomeChip(_ facts: HostingPullRequestFacts?) -> Delivery? {
    switch outcome {
    case .mergeQueued: return Delivery(icon: "list-ordered", label: String(localized: "Queued to merge"), tone: .warn)
    case .autoMergeEnabled: return Delivery(icon: "clock", label: String(localized: "Automatic merge on"), tone: .info)
    case .reviewed(.approve): return Delivery(icon: "circle-check", label: String(localized: "Approved"), tone: .ok)
    default: break
    }
    guard let facts, facts.mergePending else { return nil }
    return facts.merge == .queue ? Delivery(icon: "list-ordered", label: String(localized: "Queued to merge"), tone: .warn)
      : Delivery(icon: "clock", label: String(localized: "Automatic merge on"), tone: .info)
  }

  // MARK: Tabs

  private func tabs(_ detail: ReadPullRequestDetail) -> some View {
    let checks = Self.counts(detail.checks)
    let files = detail.expectedHead.flatMap(changedFiles)
    return HStack(spacing: 0) {
      tabButton(.conversation, "Conversation", count: nil)
      tabButton(.checks, "Checks", count: checks.map { "\($0.passed)/\($0.total)" })
      tabButton(.files, "Files", count: files.map { String($0.count) })
    }
    .padding(.horizontal, 8)
    .overlay(alignment: .bottom) { Rectangle().fill(SH.sep).frame(height: 0.5) }
    .padding(.horizontal, -16)
  }

  private func tabButton(_ value: Tab, _ title: LocalizedStringKey, count: String?) -> some View {
    Button { tab = value } label: {
      HStack(spacing: 5) {
        Text(title).shFont(15, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(tab == value ? SH.fg : SH.fg2)
        if let count {
          Text(count).shFont(13, 18, weight: .medium, relativeTo: .footnote).foregroundStyle(SH.fg2)
        }
      }
      .frame(maxWidth: .infinity, minHeight: 44)
      .overlay(alignment: .bottom) { Rectangle().fill(tab == value ? SH.brand : .clear).frame(height: 2) }
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityAddTraits(tab == value ? .isSelected : [])
  }

  // MARK: Conversation

  @ViewBuilder private func conversation(_ detail: ReadPullRequestDetail, mac: MacBadge) -> some View {
    let facts = detail.facts
    // As GitHub's app: the description first, then the summary, the linked tasks, the private review and the timeline.
    VStack(alignment: .leading, spacing: 10) {
      Text("Description").shFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(SH.fg)
        .padding(.bottom, 8).frame(maxWidth: .infinity, alignment: .leading)
        .overlay(alignment: .bottom) { Rectangle().fill(SH.color(0xE3E3E6, 0x353A43)).frame(height: 0.5) }
      if detail.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
        Text("No description.").shFont(16, 23).foregroundStyle(SH.fg2)
      } else {
        ReadMore {
          MarkdownView(text: Self.withoutHeading(detail.body), size: 16, repository: request.repository).foregroundStyle(SH.fg).textSelection(.enabled)
        }
      }
    }
    VStack(spacing: 0.5) {
      if request.reviewRequested, detail.state.lowercased() == "open", !reviewed {
        summaryRow(icon: "eye", color: SH.brandText, title: String(localized: "\(detail.reviewRequester ?? request.reviewRequester ?? String(localized: "Someone")) asked for your review"))
      }
      summaryRow(icon: "user-check", color: SH.fg2, title: reviewsText(facts?.approvals) ?? String(localized: "No reviews yet"))
      Button { openCommits() } label: {
        summaryRow(icon: "git-commit-horizontal", color: SH.fg2, title: String(localized: "Commits"), value: facts?.commits.map(String.init), chevron: true)
      }
      .buttonStyle(.plain)
      if let labels = facts?.labels, !labels.isEmpty {
        HStack(spacing: 12) {
          DesignIcon("tag", size: 18).foregroundStyle(SH.fg2)
          FlowRow(spacing: 6, lineSpacing: 6) {
            ForEach(labels.prefix(3), id: \.self) { label in
              Text(label).shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg).lineLimit(1)
                .padding(.horizontal, 10).padding(.vertical, 3).overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
            }
            if labels.count > 3 {
              Text(labels.count == 4 ? String(localized: "and +1 label") : String(localized: "and +\(labels.count - 3) labels"))
                .shFont(14, 18, relativeTo: .footnote).foregroundStyle(SH.fg2).padding(.vertical, 3)
            }
          }
          .frame(maxWidth: .infinity, alignment: .leading)
          .accessibilityElement(children: .combine).accessibilityLabel(String(localized: "Labels: \(labels.joined(separator: ", "))"))
        }
        .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52)
        .background(SH.surface)
      }
    }
    .background(SH.sep)
    .clipShape(RoundedRectangle(cornerRadius: 14))
    .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
    if let head = detail.expectedHead, case let linked = linked(head), !linked.isEmpty {
      LinkedTaskButtons(linked: linked) { role in withAnimation(.easeOut(duration: 0.24)) { agent = role } }
    }
    if let head = detail.expectedHead {
      PrivateReviewCard(request: request, head: head, read: section(reviewQuery(head)), mac: mac, paths: (changedFiles(head) ?? []).map(\.path),
                        patch: { path in changedPatch(head, path: path) }, open: { path, line in openPatch(head, path: path, line: line) },
                        act: findingActions(detail), asking: $askingFinding)
    }
    if detail.state.lowercased() == "merged" {
      mergedBanner(detail)
    }
    Text("Timeline").shFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(SH.fg).padding(.top, 8)
    if let head = detail.expectedHead, case let pages = discussionPages(head), !pages.isEmpty {
      // The host's timeline starts after the pull request was opened; its first line says when, as GitHub's app does.
      let opened = facts?.openedAt.map {
        ReadPREvent(id: -2, event: "opened", actor: detail.author, at: Int64($0.timeIntervalSince1970 * 1000), body: "", thread: nil, truncated: false)
      }
      let events = [opened].compactMap(\.self) + pages.flatMap(\.events)
      let paths = (pages.first?.threads ?? []).map(\.path) + events.compactMap(\.thread?.path) + (changedFiles(head) ?? []).map(\.path)
      PullRequestTimeline(events: events, base: detail.baseRef ?? "", request: request, author: detail.author, paths: Array(Set(paths)),
                          openThread: { thread in openPatch(head, path: thread.path, line: thread.line) },
                          reply: { target, words in compose(.reply(target), words: words) })
      if pages.last?.hasNext == true {
        LoadingLine()
      }
    } else {
      LoadingLine()
    }
  }

  /// A description that starts with its own "Description" heading, as many templates do, without it: the page heads it already.
  static func withoutHeading(_ body: String) -> String {
    let text = body.trimmingCharacters(in: .whitespacesAndNewlines)
    let first = text.prefix { $0 != "\n" }
    guard first.wholeMatch(of: /#{1,6}\s*description\s*:?\s*#*\s*/.ignoresCase()) != nil else { return body }
    return String(text.dropFirst(first.count)).trimmingCharacters(in: .whitespacesAndNewlines)
  }

  /// A changed file's diff, as the files read carries it.
  private func changedPatch(_ head: String, path: String) -> String? {
    guard case let .pullRequestPatch(value) = patchState(head, path: path).data else { return nil }
    return value.patch
  }

  private func patchState(_ head: String, path: String) -> ReadViewState {
    sync.reads.state(.pullRequestPatch(workspaceID: request.workspaceID, number: request.number, expectedHead: head, path: path), macID: request.macID)
  }

  /// The file's diff at a line; its +/− come from the Files list when it has loaded.
  private func openPatch(_ head: String, path: String, line: Int?) {
    let file = changedFiles(head)?.first { $0.path == path }
    shell.show(PatchRoute(pullRequest: request, head: head, path: path, additions: file?.additions ?? 0, deletions: file?.deletions ?? 0, line: line))
  }

  /// The finding's file at its line over Files, once the pull request is read; without an exact place in this version, Files stays.
  private func showFinding(at head: String) {
    guard let place = finding else { return }
    finding = nil
    if let patch = PatchRoute(place, in: request, at: head, files: changedFiles(head) ?? []) {
      shell.show(patch)
    }
  }

  /// The author, reviewers and the timeline's people, to mention; never the viewer.
  private func people(_ detail: ReadPullRequestDetail) -> [String] {
    let events = detail.expectedHead.map { discussionPages($0).flatMap(\.events) } ?? []
    var seen = Set<String>()
    return ([detail.author] + detail.requestedReviewers + events.compactMap(\.actor))
      .filter { $0.caseInsensitiveCompare(login ?? "") != .orderedSame && seen.insert($0.lowercased()).inserted }
  }

  /// Such as "alex on GitHub".
  private var signedIn: String {
    String(localized: "\(login ?? String(localized: "you")) on \(request.provider == "GITLAB" ? "GitLab" : "GitHub")")
  }

  /// The read-only Details sheet: each reviewer's latest review, or Requested while asked again or not yet, then assignees,
  /// labels, milestone and the issues it closes.
  private func details(_ detail: ReadPullRequestDetail) {
    let facts = detail.facts
    var reviewers = (facts?.reviewers ?? []).filter { $0.login.caseInsensitiveCompare(detail.author) != .orderedSame }
    for login in detail.requestedReviewers {
      reviewers.removeAll { $0.login.caseInsensitiveCompare(login) == .orderedSame }
      reviewers.append(HostingReviewer(login: login))
    }
    overlays.sheet {
      DetailsSheet(repository: request.repository, reviewers: reviewers, assignees: facts?.assignees ?? [], labels: facts?.labels ?? [],
                   milestone: facts?.milestone, linkedTitle: "Closes", linkedPullRequests: false, linked: facts?.linked ?? [],
                   open: store.isPreview ? nil : { item in
                     overlays.dismiss()
                     shell.show(HostIssueRoute(macID: request.macID, workspaceID: request.workspaceID, repository: request.repository, number: item.number))
                   })
    }
  }

  private func summaryRow(icon: String, color: Color, title: String, value: String? = nil, chevron: Bool = false) -> some View {
    HStack(spacing: 12) {
      DesignIcon(icon, size: 18).foregroundStyle(color)
      Text(title).shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading)
      if let value {
        Text(value).shFont(16, 21, relativeTo: .callout).monospacedDigit().foregroundStyle(SH.fg2)
      }
      if chevron {
        DesignIcon("chevron-right", size: 17).foregroundStyle(SH.fg3)
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 52)
    .background(SH.surface)
    .contentShape(Rectangle())
  }

  private func reviewsText(_ approvals: Int?) -> String? {
    guard let approvals else { return nil }
    return approvals == 0 ? String(localized: "No reviews yet") : approvals == 1 ? String(localized: "1 approval") : String(localized: "\(approvals) approvals")
  }

  private func lines(_ facts: HostingPullRequestFacts?, detail: ReadPullRequestDetail) -> String? {
    if let additions = facts?.additions, let deletions = facts?.deletions {
      return "+\(additions) −\(deletions)"
    }
    guard let head = detail.expectedHead, let files = changedFiles(head) else { return nil }
    return "+\(files.map(\.additions).reduce(0, +)) −\(files.map(\.deletions).reduce(0, +))"
  }

  // MARK: Checks

  /// Why the pull request can't merge, the counts, then the checks; one with a job opens its steps and log.
  @ViewBuilder private func checksTab(_ detail: ReadPullRequestDetail) -> some View {
    let counts = Self.counts(detail.checks)
    if detail.state.lowercased() == "open", let reason = Self.blocked(detail.facts, counts: counts) {
      NoticeRow(icon: "circle-alert", text: String(localized: "Can’t merge yet · \(reason)"), tone: .warn)
    }
    if let counts {
      // Zeros hidden.
      Text([counts.failed > 0 ? String(localized: "\(counts.failed) failed") : nil, counts.pending > 0 ? String(localized: "\(counts.pending) running") : nil,
            counts.passed > 0 ? String(localized: "\(counts.passed) passed") : nil].compactMap(\.self).joined(separator: " · "))
        .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2)
    }
    PullRequestChecks(checks: detail.checks) { openCheck($0, detail: detail) }
  }

  /// GitHub's merge state with its review decision, or GitLab's detailed merge status, in words; nil when nothing blocks it.
  static func blocked(_ facts: HostingPullRequestFacts?, counts: CheckCounts?) -> String? {
    let checks = (counts?.failed ?? 0) > 0 ? String(localized: "Some checks failed")
      : (counts?.pending ?? 0) > 0 ? String(localized: "Checks are still running") : nil
    return switch facts?.mergeState {
    case "dirty", "conflict": String(localized: "This branch has conflicts")
    case "behind", "need_rebase": String(localized: "The branch is out of date")
    case "draft", "draft_status": String(localized: "It’s a draft")
    case "not_approved", "requested_changes": String(localized: "Approval is required")
    case "discussions_not_resolved": String(localized: "Threads aren’t resolved")
    case "ci_must_pass", "ci_still_running": checks ?? String(localized: "Checks must pass")
    case "blocked", "blocked_status":
      switch facts?.reviewDecision {
      case "CHANGES_REQUESTED": String(localized: "Changes were requested")
      case "REVIEW_REQUIRED": String(localized: "A review is required")
      default: checks ?? String(localized: "Branch rules block it")
      }
    default: nil
    }
  }

  private func openCheck(_ check: ReadCheck, detail: ReadPullRequestDetail) {
    guard let job = check.id else { return }
    let rerunnable = detail.state.lowercased() == "open" && detail.viewerCanWrite == true && check.completedAt != nil
    overlays.sheet {
      CheckSheet(check: check, load: {
        store.isPreview ? SampleData.job(check) : try await sync.job(job, workspaceID: request.workspaceID, macID: request.macID)
      }, rerun: rerunnable ? { await Self.rerun(job, request: request, sync: sync, store: store, overlays: overlays) } : nil)
    }
  }

  /// Runs a check's job again once the pull request reads the same; false keeps the sheet open.
  static func rerun(_ job: Int64, request: PullRequestSummary, sync: CompanionSyncService, store: AppStore, overlays: Overlays) async -> Bool {
    guard !store.isPreview else {
      overlays.dismiss()
      overlays.show(toast: String(localized: "Sample data · nothing was sent"))
      return false
    }
    let query = ReadQuery.pullRequest(workspaceID: request.workspaceID, number: request.number)
    await sync.load(query, macID: request.macID, store: store, forceRefresh: true)
    let state = sync.reads.state(query, macID: request.macID)
    guard let grant = sync.activeGrant(request.macID),
          let context = try? PullRequestActionContext(read: state, request: request, grant: grant, requiresWrite: true)
    else {
      overlays.show(toast: state.message ?? String(localized: "Couldn’t read this pull request again. Try again."))
      return false
    }
    switch await sync.write(.rerun(job: job), context: context, store: store) {
    case .success:
      overlays.show(toast: String(localized: "Re-run started"))
      return true
    case let .failure(.refused(reason)):
      overlays.show(toast: reason)
      return false
    case .failure(.unknown):
      overlays.show(toast: String(localized: "The result is unknown; this pull request was read again"))
      return false
    }
  }

  /// Resolves a review thread, or unresolves it, with this iPhone's sign-in once the pull request reads the same, then reads the
  /// conversation again; true when GitHub took it.
  static func resolve(_ thread: String, resolved: Bool, request: PullRequestSummary, sync: CompanionSyncService, store: AppStore, overlays: Overlays) async -> Bool {
    guard !store.isPreview else {
      overlays.show(toast: String(localized: "Sample data · nothing was sent"))
      return false
    }
    let query = ReadQuery.pullRequest(workspaceID: request.workspaceID, number: request.number)
    await sync.load(query, macID: request.macID, store: store, forceRefresh: true)
    let state = sync.reads.state(query, macID: request.macID)
    let merged = if case let .pullRequest(detail) = state.data {
      detail.state.uppercased() == "MERGED"
    } else {
      false
    }
    guard let grant = sync.activeGrant(request.macID),
          let context = try? PullRequestActionContext(read: state, request: request, grant: grant, requiresWrite: false, merged: merged)
    else {
      overlays.show(toast: state.message ?? String(localized: "Couldn’t read this pull request again. Try again."))
      return false
    }
    let result = await sync.write(.resolve(thread: thread, resolved: resolved), context: context, store: store)
    if case let .failure(.refused(reason)) = result {
      overlays.show(toast: reason)
      return false
    }
    await sync.load(discussionQuery(request, head: context.target.expectedHead), macID: request.macID, store: store, forceRefresh: true)
    guard case .success = result else {
      overlays.show(toast: String(localized: "The result is unknown; this pull request was read again"))
      return false
    }
    return true
  }

  /// Passed, failed and still running, as rows and tabs count them.
  static func counts(_ checks: [ReadCheck]) -> CheckCounts? {
    guard !checks.isEmpty else { return nil }
    let passed = checks.count { ["success", "neutral", "skipped"].contains($0.conclusion ?? "") }
    let failed = checks.count { ["failure", "timed_out", "cancelled", "action_required", "error", "startup_failure", "stale"].contains($0.conclusion ?? "") }
    return CheckCounts(passed: passed, failed: failed, pending: checks.count - passed - failed)
  }

  // MARK: Files

  @ViewBuilder private func files(_ detail: ReadPullRequestDetail) -> some View {
    if let head = detail.expectedHead, let files = changedFiles(head) {
      let viewed = files.count { viewedNow[$0.path] ?? $0.viewed == true }
      HStack(alignment: .firstTextBaseline, spacing: 8) {
        Text(viewed > 0 ? String(localized: "\(viewed) of \(files.count) viewed") : "").shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2)
          .frame(maxWidth: .infinity, alignment: .leading)
        if let additions = detail.facts?.additions ?? Optional(files.map(\.additions).reduce(0, +)),
           let deletions = detail.facts?.deletions ?? Optional(files.map(\.deletions).reduce(0, +))
        {
          (Text(verbatim: "+\(additions)").foregroundColor(SH.ok) + Text(verbatim: " −\(deletions)").foregroundColor(SH.bad))
            .shFont(14, 19, mono: true, relativeTo: .subheadline)
        }
      }
      .padding(.top, 2)
      VStack(spacing: 0) {
        ForEach(files.prefix(filesDrawn), id: \.path) { file in
          let open = filesOpen.contains(file.path)
          let seen = viewedNow[file.path] ?? file.viewed == true
          let answer = open ? patchState(head, path: file.path) : ReadViewState()
          ChangedFileRow(file: file, patch: open ? changedPatch(head, path: file.path) : nil, loading: open && answer.data == nil && answer.message == nil,
                         expanded: open, viewed: seen,
                         mark: request.provider == "GITLAB" ? nil : { markViewed(file.path, viewed: !seen) },
                         toggle: { withAnimation(.easeOut(duration: 0.18)) { _ = filesOpen.insert(file.path).inserted || filesOpen.remove(file.path) != nil } },
                         open: { openPatch(head, path: file.path, line: nil) }, scope: head)
            .equatable()
        }
        if let last = filePages(head).last, last.hasNext, last.page < 20 {
          LoadingLine().frame(maxWidth: .infinity, minHeight: 44)
        }
      }
      .overlay(alignment: .top) { Rectangle().fill(SH.color(0xE3E3E6, 0x353A43)).frame(height: 0.5) }
      .padding(.horizontal, -16)
      .task(id: files.count > filesDrawn) {
        while filesDrawn < files.count {
          do { try await Task.sleep(for: .milliseconds(16)) } catch { return }
          filesDrawn += 20
        }
      }
    } else if let head = detail.expectedHead, let message = sync.reads.state(filesQuery(head), macID: request.macID).message {
      NoticeRow(icon: "circle-alert", text: message, tone: .warn, action: String(localized: "Refresh")) {
        Task { await refresh() }
      }
    } else {
      LoadingLine()
    }
  }

  /// Marks a file viewed on GitHub with this iPhone's sign-in, or not, on the tap; marking it folds it. The circle changes at
  /// once and changes back if GitHub refuses.
  private func markViewed(_ path: String, viewed: Bool) {
    let before = viewedNow[path]
    viewedNow[path] = viewed
    if viewed {
      filesOpen.remove(path)
    }
    guard !store.isPreview else { return }
    Task {
      if let failure = await sync.setViewed(path, viewed: viewed, number: request.number, workspaceID: request.workspaceID, macID: request.macID) {
        viewedNow[path] = before
        overlays.show(toast: failure)
      }
    }
  }

  // MARK: Actions

  private func bar(_ detail: ReadPullRequestDetail) -> some View {
    let head = detail.expectedHead
    let review: ReadPRReview? = if let head, case let .pullRequestReview(value) = section(reviewQuery(head)) {
      value
    } else {
      nil
    }
    let approved = outcome == .reviewed(.approve)
    let comments = inReview(review).count
    // Your own pull request takes a review only to carry comments: the host refuses a verdict on it.
    let reviews = approved || !request.isMine || comments > 0
    // One button beside the field: Review, or AI review when there is no review to give; ··· offers AI review too.
    return PullRequestBar(request: request, composing: $composing, draft: $draft, people: people(detail),
                          review: reviews ? (count: comments, approved: approved, open: { self.review() }) : nil,
                          aiReview: !reviews && review?.review == nil ? { confirm(.privateReview, detail: detail) } : nil,
                          more: { more(detail) }, posting: posting, post: { post(detail) })
  }

  /// Opens the composer for a comment or a reply, with any words already spoken.
  private func compose(_ target: PullRequestCompose, words: String) {
    draft = words
    composing = target
  }

  /// Posts the composer's comment or reply with this iPhone's own sign-in, once; the words stay when the host refuses.
  private func post(_ detail: ReadPullRequestDetail) {
    let body = draft.trimmingCharacters(in: .whitespacesAndNewlines)
    guard let composing, !body.isEmpty, !posting else { return }
    if store.isPreview {
      self.composing = nil
      draft = ""
      overlays.show(toast: String(localized: "Sample data · nothing was sent"))
      return
    }
    posting = true
    Task {
      defer { posting = false }
      let failure = switch composing {
      case .comment: await sync.comment(body, number: request.number, pullRequest: true, workspaceID: request.workspaceID, macID: request.macID)
      case let .reply(target): await sync.reply(body, thread: target.thread, workspaceID: request.workspaceID, macID: request.macID)
      }
      if let failure {
        overlays.show(toast: CommentSheet.failure(failure))
        return
      }
      self.composing = nil
      draft = ""
      if let head = detail.expectedHead {
        await sync.load(discussionQuery(head), macID: request.macID, store: store, forceRefresh: true)
      }
    }
  }

  /// The Developer task that wrote this pull request and its Reviewer, from the Mac's task list and the review read.
  private func linked(_ head: String) -> LinkedTasks {
    let review: ReadPRReview? = if case let .pullRequestReview(value) = section(reviewQuery(head)) {
      value
    } else {
      nil
    }
    return LinkedTasks(request, tasks: store.tasks, review: review)
  }

  /// The task page, or back to it when it opened this pull request.
  private func openTask(_ task: TaskSummary) {
    if originTask == task.id {
      dismiss()
    } else {
      shell.show(TaskRoute(macID: task.macID, taskID: task.id, fromPullRequest: request.number))
    }
  }

  private func reviewRunning(_ data: ReadData?) -> Bool {
    guard case let .pullRequestReview(review) = data, let summary = review.review else { return false }
    return summary.active
  }

  private func more(_ detail: ReadPullRequestDetail?) {
    let open = detail?.state.lowercased() == "open"
    var actions: [Overlays.Action] = []
    if let detail {
      actions.append(.init(title: String(localized: "Merge"), icon: "git-merge", detail: detail.draft ? String(localized: "Draft") : nil,
                           disabled: !open || detail.draft || outcomeChip(detail.facts) != nil) { confirm(.merge, detail: detail) })
      actions.append(.init(title: String(localized: "Update branch"), icon: "git-branch", disabled: !open) { confirm(.updateBranch, detail: detail) })
      actions.append(.init(title: String(localized: "Close"), destructive: true, icon: "git-pull-request-closed", disabled: !open) { confirm(.close, detail: detail) })
      if open, let head = detail.expectedHead, !reviewRunning(section(reviewQuery(head))) {
        actions.append(.init(title: String(localized: "AI review"), icon: "sparkles") { confirm(.privateReview, detail: detail) })
      }
    }
    let link = URL(string: detail?.facts?.url
      ?? "https://\(request.serverHost)/\(request.repository)/\(request.provider == "GITLAB" ? "-/merge_requests" : "pull")/\(request.number)")
    actions.append(.init(title: String(localized: "Share"), icon: "share", disabled: link == nil) { link.map(Overlays.share) })
    actions.append(.init(title: String(localized: "Open in browser"), icon: "external-link", disabled: link == nil) { link.map { openURL($0) } })
    actions.append(.init(title: String(localized: "Copy link"), icon: "link") {
      UIPasteboard.general.url = link
      overlays.show(toast: String(localized: "Link copied"))
    })
    overlays.alert("\(request.repository) #\(request.number)", actions: actions)
  }

  private var reviewed: Bool {
    if case .some(.reviewed) = outcome {
      true
    } else {
      false
    }
  }

  private func confirm(_ act: PullRequestConfirm.Act, detail _: ReadPullRequestDetail) {
    reread(requiresWrite: act == .merge || act == .close || act == .updateBranch, merged: act == .deleteBranch) { current, context in
      let commits = act == .privateReview ? await reviewCommits() : []
      overlays.sheet {
        PullRequestConfirm(act: act, request: request, detail: current, mac: Feed(store: store, sync: sync).mac(request.macID), login: login, commits: commits,
                           seenHead: store.seenHead(request), run: { range, rebase in run(act, context: context, range: range, rebase: rebase) })
      }
    }
  }

  /// The host review: Comment, Approve or Request changes and a message, on the version read again now. With findings in your review,
  /// the Mac sends them together with it from your review draft; without, this iPhone's sign-in sends it.
  private func review() {
    reread { current, context in
      let read: ReadPRReview? = if let head = current.expectedHead, case let .pullRequestReview(value) = section(reviewQuery(head)) {
        value
      } else {
        nil
      }
      let comments = inReview(read)
      overlays.sheet {
        ReviewSheet(request: request, detail: current, stale: openedHead != nil && current.expectedHead != openedHead,
                    refresh: {
                      openedHead = current.expectedHead
                      overlays.dismiss()
                      review()
                    },
                    comments: comments,
                    remove: { finding in
                      overlays.dismiss()
                      findingActions(current)?(finding, "remove", nil)
                    },
                    submit: { review, body in
                      if comments.isEmpty {
                        return await submit(review, body: body, context: context)
                      }
                      return await submitThroughMac(review, body: body, detail: current, reviewID: read?.review?.id)
                    })
      }
    }
  }

  /// Your review's findings, as the review read and this iPhone's requests since it say.
  private func inReview(_ review: ReadPRReview?) -> [ReadPRFinding] {
    let states = PrivateReviewCard.states(review, entries: sync.outbox.visibleEntries, mac: request.macID)
    return (review?.listed ?? []).filter { states[$0.id]?.inReview == true && states[$0.id]?.dismissed != true }
  }

  /// The Mac sends your review with its comments from your review draft, at the head this iPhone showed.
  private func submitThroughMac(_ review: HostingReview, body: String, detail: ReadPullRequestDetail, reviewID: String?) async -> Bool {
    guard !store.isPreview else {
      overlays.dismiss()
      overlays.show(toast: String(localized: "Sample data · nothing was sent"))
      return false
    }
    guard let reviewID, let target = target(detail) else { return false }
    let event = switch review {
    case .comment: "COMMENT"
    case .approve: "APPROVE"
    case .requestChanges: "REQUEST_CHANGES"
    }
    guard await sync.send(.submitReview(target: target, reviewID: reviewID, event: event, body: body.isEmpty ? nil : body), macID: request.macID, store: store,
                          inspectionOrigin: origin(detail)) != nil
    else {
      overlays.show(toast: String(localized: "Couldn’t save the review on this iPhone"))
      return false
    }
    overlays.show(toast: String(localized: "Sending your review from \(Feed(store: store, sync: sync).mac(request.macID).name)"))
    return true
  }

  /// A finding's actions, sent to the Mac that holds the review; nil where they can't be, as for a Mac too old to say a finding's
  /// revision.
  private func findingActions(_ detail: ReadPullRequestDetail) -> ((ReadPRFinding, String, String?) -> Void)? {
    guard let head = detail.expectedHead, case let .pullRequestReview(review) = section(reviewQuery(head)), let reviewID = review.review?.id,
          store.isPreview || review.findings.allSatisfy({ $0.revision != nil && $0.version != nil })
    else { return nil }
    return { finding, action, text in
      if store.isPreview {
        overlays.show(toast: String(localized: "Sample data · nothing was sent"))
        return
      }
      guard let target = target(detail) else { return }
      Task {
        let sent = await sync.send(.findingAction(target: target, reviewID: reviewID, findingID: finding.id, action: action, revision: finding.revision ?? 0,
                                                  version: finding.version ?? 0, text: text),
                                   macID: request.macID, store: store, inspectionOrigin: origin(detail))
        if sent == nil {
          overlays.show(toast: String(localized: "Couldn’t save the request on this iPhone"))
        } else if action == "dismiss" {
          overlays.show(toast: String(localized: "Finding dismissed"))
        }
      }
    }
  }

  private func target(_ detail: ReadPullRequestDetail) -> PullRequestTarget? {
    detail.expectedHead.map { PullRequestTarget(workspaceID: detail.workspaceID, hostingAccountID: String(detail.hostingAccountID), number: Int64(detail.number), expectedHead: $0) }
  }

  private func origin(_ detail: ReadPullRequestDetail) -> RequestInspectionOrigin? {
    detail.id.map { .pullRequest(hostingRepositoryID: detail.hostingRepositoryID, pullRequestID: $0) }
  }

  /// Reads the pull request again so the sheet shows the version it will act on.
  private func reread(requiresWrite: Bool = false, merged: Bool = false,
                      present: @escaping (ReadPullRequestDetail, PullRequestActionContext?) async -> Void)
  {
    guard !busy else { return }
    busy = true
    Task {
      defer { busy = false }
      if !store.isPreview {
        await refresh()
      }
      guard let current = detail else { return }
      let context = store.isPreview ? nil : sync.activeGrant(request.macID).flatMap { grant in
        try? PullRequestActionContext(read: state, request: request, grant: grant, requiresWrite: requiresWrite, merged: merged)
      }
      if !store.isPreview, context == nil {
        overlays.show(toast: state.message ?? String(localized: "Couldn’t read this pull request again. Try again."))
        return
      }
      await present(current, context)
    }
  }

  /// Sends the review once, if the host still has the version the sheet showed; false keeps the sheet open with the words.
  private func submit(_ review: HostingReview, body: String, context: PullRequestActionContext?) async -> Bool {
    guard let context, !store.isPreview else {
      overlays.dismiss()
      overlays.show(toast: String(localized: "Sample data · nothing was sent"))
      return false
    }
    // The sheet may have been open a while.
    await refresh()
    guard context.matches(read: state, request: request, grant: sync.activeGrant(request.macID)) else {
      overlays.show(toast: String(localized: "This pull request changed. Check it again before trying."))
      return false
    }
    switch await sync.write(.review(review, body: body), context: context, store: store) {
    case let .success(result):
      outcome = result
      store.visit(request, action: review == .approve ? .approved : review == .requestChanges ? .changesRequested : .reviewed)
      if let head = detail?.expectedHead {
        await sync.load(discussionQuery(head), macID: request.macID, store: store, forceRefresh: true)
      }
      overlays.show(toast: review == .approve ? String(localized: "Approved") : String(localized: "Review submitted"))
      return true
    case let .failure(.refused(reason)):
      overlays.show(toast: reason)
      return false
    case .failure(.unknown):
      overlays.show(toast: String(localized: "The result is unknown; this pull request was read again"))
      return false
    }
  }

  private func reviewCommits() async -> [HostingCommit] {
    if store.isPreview {
      return SampleData.commits(request.number, now: .now)
    }
    return await (try? sync.commits(workspaceID: request.workspaceID, number: request.number, macID: request.macID)) ?? []
  }

  /// The pull request's commits, oldest first, as GitHub's Changes lists them.
  private func openCommits() {
    Task {
      let commits = await reviewCommits()
      overlays.sheet { CommitsSheet(repository: request.repository, commits: commits) }
    }
  }

  private func run(_ act: PullRequestConfirm.Act, context: PullRequestActionContext?, range: [String], rebase: Bool) {
    overlays.dismiss()
    guard let context, !store.isPreview else {
      overlays.show(toast: String(localized: "Sample data · nothing was sent"))
      return
    }
    busy = true
    Task {
      defer { busy = false }
      guard context.matches(read: state, request: request, grant: sync.activeGrant(request.macID)) else {
        overlays.show(toast: String(localized: "This pull request changed. Check it again before trying."))
        return
      }
      switch act {
      case .privateReview:
        if await sync.send(.startReview(target: context.target, commits: range), macID: context.macID, store: store, inspectionOrigin: context.inspectionOrigin) == nil {
          overlays.show(toast: String(localized: "Couldn’t save the review request on this iPhone"))
        }
      case .merge, .close, .deleteBranch, .updateBranch:
        let action: HostingWriteAction = switch act {
        case .merge: .merge
        case .close: .close
        case .updateBranch: .updateBranch(rebase: rebase)
        default: .deleteBranch
        }
        switch await sync.write(action, context: context, store: store) {
        case .success(.branchUpdated):
          overlays.show(toast: String(localized: "Branch updated"))
        case let .success(result):
          outcome = result
          if act != .deleteBranch {
            store.visit(request, action: act == .merge ? .merged : .closed)
          }
        case let .failure(.refused(reason)): overlays.show(toast: reason)
        case .failure(.unknown): overlays.show(toast: String(localized: "The result is unknown; this pull request was read again"))
        }
      }
    }
  }
}

/// A branch name in a brand-tinted token.
/// A branch as GitHub shows it: blue monospaced words on a light blue tile, one line.
struct BranchToken: View {
  let name: String

  var body: some View {
    // Shortened in the middle, so both ends stay readable; a tap shows the whole name and copies it.
    Menu {
      Section(name) {
        Button { UIPasteboard.general.string = name } label: { Label { Text("Copy") } icon: { DesignIcon("copy", size: 16) } }
      }
    } label: {
      Text(name).shFont(14, 19, mono: true, relativeTo: .footnote).foregroundStyle(SH.info).lineLimit(1).truncationMode(.middle)
        .padding(.horizontal, 9).padding(.vertical, 6).background(SH.infoTint, in: RoundedRectangle(cornerRadius: 6))
    }
    .accessibilityLabel(String(localized: "Branch \(name)"))
  }
}

/// Base, arrow and head on one line while they fit, the longer branch shortened in the middle; when both are long, the head
/// drops to its own line.
struct BranchLine: Layout {
  var spacing: CGFloat = 6

  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
    let frames = arrange(proposal.width ?? .infinity, subviews)
    return CGSize(width: frames.map(\.maxX).max() ?? 0, height: frames.map(\.maxY).max() ?? 0)
  }

  func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
    for (view, frame) in zip(subviews, arrange(proposal.width ?? bounds.width, subviews)) {
      view.place(at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY), proposal: ProposedViewSize(frame.size))
    }
  }

  /// Frames for base, arrow, head; without a base, the arrow and head alone.
  private func arrange(_ width: CGFloat, _ subviews: Subviews) -> [CGRect] {
    let natural = subviews.map { $0.sizeThatFits(.unspecified) }
    func size(_ index: Int, within room: CGFloat) -> CGSize {
      subviews[index].sizeThatFits(ProposedViewSize(width: max(0, min(natural[index].width, room)), height: nil))
    }
    guard subviews.count == 3 else {
      var x: CGFloat = 0
      return subviews.indices.map { index in
        let item = size(index, within: width - x)
        defer { x += item.width + spacing }
        return CGRect(origin: CGPoint(x: x, y: 0), size: item)
      }
    }
    let arrow = natural[1]
    let room = width - arrow.width - spacing * 2
    let half = room / 2
    var frames: [CGRect] = []
    if natural[0].width + natural[2].width <= room || natural[0].width <= half || natural[2].width <= half {
      // One line: the shorter branch keeps its name, the longer takes what is left.
      let baseWidth = natural[0].width <= natural[2].width ? natural[0].width : max(half, room - natural[2].width)
      let base = size(0, within: baseWidth)
      let head = size(2, within: room - base.width)
      let line = max(base.height, arrow.height, head.height)
      frames = [CGRect(x: 0, y: (line - base.height) / 2, width: base.width, height: base.height),
                CGRect(x: base.width + spacing, y: (line - arrow.height) / 2, width: arrow.width, height: arrow.height),
                CGRect(x: base.width + arrow.width + spacing * 2, y: (line - head.height) / 2, width: head.width, height: head.height)]
    } else {
      let base = size(0, within: room)
      let line = max(base.height, arrow.height)
      let head = size(2, within: width)
      frames = [CGRect(x: 0, y: (line - base.height) / 2, width: base.width, height: base.height),
                CGRect(x: base.width + spacing, y: (line - arrow.height) / 2, width: arrow.width, height: arrow.height),
                CGRect(x: 0, y: line + 6, width: head.width, height: head.height)]
    }
    return frames
  }
}

/// A long text cut at 138 points with a fade and a centred "Read more" over it, as GitHub's app folds a description; opened,
/// "Show less" sits under the text. `below` puts a link-coloured Read more under the fade instead, never over the text, as an
/// issue's description folds.
struct ReadMore<Content: View>: View {
  /// How tall the text shows until opened.
  var folded: CGFloat = 138
  var below = false
  @ViewBuilder var content: Content
  @State private var expanded = false
  @State private var height: CGFloat = 0

  var body: some View {
    // Only text well past the fold folds; a little more shows whole.
    let long = height > folded + 40
    VStack(spacing: 0) {
      content
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
        .onGeometryChange(for: CGFloat.self, of: \.size.height) { height = $0 }
        .frame(maxHeight: long && !expanded ? folded : nil, alignment: .top)
        .clipped()
        .overlay(alignment: .bottom) {
          if long, !expanded {
            LinearGradient(colors: [SH.page.opacity(0), SH.page], startPoint: .top, endPoint: .bottom).frame(height: below ? 72 : 56).allowsHitTesting(false)
          }
        }
      if long, below {
        Button { withAnimation(.easeOut(duration: 0.2)) { expanded.toggle() } } label: {
          HStack(spacing: 4) {
            expanded ? Text("Show less") : Text("Read more")
            DesignIcon(expanded ? "chevron-up" : "chevron-down", size: 15)
          }
          .shFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.brandText)
          .padding(.horizontal, 2).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityValue(expanded ? String(localized: "Expanded") : String(localized: "Collapsed"))
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.top, 6)
      } else if long {
        Button { withAnimation(.easeOut(duration: 0.2)) { expanded.toggle() } } label: {
          Label { expanded ? Text("Show less") : Text("Read more") } icon: { DesignIcon(expanded ? "arrow-up" : "arrow-down", size: 15) }
            .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg)
            .padding(.horizontal, 16).frame(minHeight: 40)
            .background(SH.surface, in: Capsule())
            .overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
        }
        .buttonStyle(.plain)
        .accessibilityValue(expanded ? String(localized: "Expanded") : String(localized: "Collapsed"))
        .padding(.top, expanded ? 10 : -20)
      }
    }
    .frame(maxWidth: .infinity)
  }
}

/// The host's checks: an outcome icon, the name, and how long it ran or has been running.
struct PullRequestChecks: View {
  let checks: [ReadCheck]
  /// Opens a check with a job.
  var open: ((ReadCheck) -> Void)?

  var body: some View {
    if checks.isEmpty {
      Text("No checks").shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg2)
    } else {
      VStack(spacing: 0) {
        ForEach(Array(checks.enumerated()), id: \.offset) { _, check in
          let look = Self.look(check)
          let opens = check.id != nil && open != nil
          let row = HStack(spacing: 12) {
            DesignIcon(look.icon, size: 18).foregroundStyle(look.color)
            Text(check.name).shFont(14.5, 19, mono: true, relativeTo: .subheadline).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading)
            Text(Self.time(check)).shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2).multilineTextAlignment(.trailing)
            if opens {
              DesignIcon("chevron-right", size: 17).foregroundStyle(SH.fg3)
            }
          }
          .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 48)
          .background(SH.page).rowSeparator(inset: 0).contentShape(Rectangle())
          .accessibilityElement(children: .combine)
          if opens {
            Button { open?(check) } label: { row }.buttonStyle(.plain)
          } else {
            row
          }
        }
      }
      .clipShape(RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
    }
  }

  static func look(_ check: ReadCheck) -> (icon: String, color: Color) {
    switch check.conclusion ?? "" {
    case "success", "neutral", "skipped": ("circle-check", SH.ok)
    case "failure", "timed_out", "cancelled", "action_required", "error", "startup_failure", "stale": ("circle-x", SH.bad)
    default: ("circle-dot", SH.warn)
    }
  }

  /// "1m 10s", "Running · 3 min", "Failed after 2m 10s".
  static func time(_ check: ReadCheck, now: Date = .now) -> String {
    guard let started = check.startedAt.map({ Date(milliseconds: $0) }) else { return "" }
    guard let completed = check.completedAt.map({ Date(milliseconds: $0) }) else {
      return String(localized: "Running · \(Feed.span(now.timeIntervalSince(started)))")
    }
    let seconds = max(0, Int(completed.timeIntervalSince(started)))
    let duration = seconds >= 60 ? "\(seconds / 60)m \(seconds % 60)s" : "\(seconds)s"
    return look(check).color == SH.bad ? String(localized: "Failed after \(duration)") : duration
  }
}

/// A comment as GitHub shows one: its author, age and file, the Markdown text and what goes under it, all in one card.
struct CommentCard<Footer: View>: View {
  let repository: String
  let author: String
  let time: String
  /// The file and line it is on, short, with the whole path for VoiceOver.
  var path: (short: String, full: String)?
  /// Opens the file's diff at the comment's line, from the path.
  var openPath: (() -> Void)?
  /// Marked when the code it was on has changed since.
  var outdated = false
  /// The lines it is on, as GitHub shows them above a review comment.
  var hunk: [PatchView.Line] = []
  /// The author's place in the repository, such as Member, as GitHub badges it.
  var badge: String?
  let text: String
  @ViewBuilder let footer: Footer

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      HStack(spacing: 8) {
        Avatar(repository: repository, login: author, size: 24)
        (Text(author).fontWeight(.semibold) + Text(" · \(time)").foregroundColor(SH.fg2)).shFont(14, 19, relativeTo: .subheadline)
        if let badge {
          Spacer(minLength: 4)
          Text(badge).shFont(12, 16, weight: .medium, relativeTo: .caption).foregroundStyle(SH.fg2).lineLimit(1)
            .padding(.horizontal, 8).padding(.vertical, 1).overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
        }
      }
      if let path {
        HStack(spacing: 8) {
          if let openPath {
            Button(action: openPath) {
              HStack(spacing: 4) {
                DesignIcon("file-diff", size: 13)
                Text(path.short).multilineTextAlignment(.leading)
              }
              .shFont(12.5, 17, relativeTo: .caption).foregroundStyle(SH.info).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(path.full)
            .accessibilityHint("Opens the file at this comment")
          } else {
            Text(path.short).shFont(12.5, 17, relativeTo: .caption).foregroundStyle(SH.fg2).accessibilityLabel(path.full)
          }
          if outdated {
            StatusChip(icon: "clock", text: String(localized: "Outdated"), tone: .warn)
          }
        }
      }
      if !hunk.isEmpty {
        VStack(alignment: .leading, spacing: 0) {
          ForEach(hunk.indices, id: \.self) { DiffLine(line: hunk[$0]) }
        }
        .padding(.vertical, 4)
        .clipShape(RoundedRectangle(cornerRadius: 8))
        .overlay { RoundedRectangle(cornerRadius: 8).strokeBorder(SH.line, lineWidth: 1) }
        .accessibilityElement(children: .combine)
      }
      MarkdownView(text: text, size: 16, repository: repository).textSelection(.enabled)
      footer
    }
    .foregroundStyle(SH.fg)
    .padding(12).frame(maxWidth: .infinity, alignment: .leading)
    .background(SH.page, in: RoundedRectangle(cornerRadius: 14))
    .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
  }
}

/// Confirms a merge, close, branch delete or private review, with the facts it acts on; a private review picks all commits or one
/// consecutive range.
struct PullRequestConfirm: View {
  enum Act { case merge, close, privateReview, deleteBranch, updateBranch }

  let act: Act
  let request: PullRequestSummary
  let detail: ReadPullRequestDetail
  let mac: MacBadge
  let login: String?
  let commits: [HostingCommit]
  let seenHead: String?
  /// The commits a private review covers, empty for all, and whether Update branch rebases.
  let run: ([String], Bool) -> Void
  @Environment(Overlays.self) private var overlays
  @State private var rebase = false
  @State private var range: ClosedRange<Int>?
  @State private var anchor: Int?

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      Text(title).shFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(SH.fg)
      Text(verbatim: "\(request.repository) #\(request.number) · \(detail.title)").shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2)
      VStack(spacing: 0) {
        ForEach(facts, id: \.0) { label, value in
          HStack(alignment: .firstTextBaseline, spacing: 10) {
            Text(label).foregroundStyle(SH.fg2).frame(width: 72, alignment: .leading)
            Text(value).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading)
          }
          .shFont(15, 20, relativeTo: .subheadline)
          .padding(.horizontal, 14).padding(.vertical, 10)
          .overlay(alignment: .bottom) { Rectangle().fill(SH.sep).frame(height: 0.5) }
        }
      }
      .clipShape(RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
      if act == .privateReview, !commits.isEmpty {
        picker
      }
      if act == .updateBranch, github {
        // As GitHub's Update branch: a merge by default, or a rebase.
        HStack(spacing: 6) {
          ForEach([false, true], id: \.self) { choice in
            let on = rebase == choice
            Button { rebase = choice } label: {
              Text(choice ? "Rebase" : "Merge").shFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(on ? SH.inverse : SH.fg)
                .padding(.horizontal, 13).frame(minHeight: 34).background(on ? SH.fg : SH.pill, in: Capsule())
            }
            .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
          }
        }
      }
      Button { run(selectedCommits, rebase || !github) } label: {
        Text(button).shFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(act == .privateReview ? SH.inverse : .white)
          .frame(maxWidth: .infinity, minHeight: 52).background(buttonColor, in: Capsule())
      }
      .buttonStyle(.plain)
      Button { overlays.dismiss() } label: {
        Text("Cancel").shFont(17, 22, relativeTo: .headline).foregroundStyle(SH.brandText).frame(maxWidth: .infinity, minHeight: 44)
      }
      .buttonStyle(.plain)
    }
  }

  private var github: Bool {
    request.provider != "GITLAB"
  }

  private var host: String {
    github ? "GitHub" : "GitLab"
  }

  private var merge: HostingPullRequestFacts.Merge {
    detail.facts?.merge ?? .now
  }

  private var title: String {
    switch act {
    case .merge: String(localized: "Merge #\(String(request.number))?")
    case .close: String(localized: "Close #\(String(request.number))?")
    case .privateReview: String(localized: "Request a private review?")
    case .deleteBranch: String(localized: "Delete branch?")
    case .updateBranch: String(localized: "Update branch?")
    }
  }

  private var facts: [(String, String)] {
    let base = detail.baseRef ?? ""
    return switch act {
    case .merge: [(String(localized: "Into"), github ? "\(base) · rebase" : base),
                  (String(localized: "Result"), merge == .queue ? String(localized: "Joins the merge queue")
                    : merge == .automatic ? String(localized: "Automatic merge when checks pass") : String(localized: "Merges now"))]
    case .close: [(String(localized: "Branch"), String(localized: "\(detail.headRef ?? "") · kept"))]
    case .privateReview: [(String(localized: "Runs on"), mac.name)]
    case .deleteBranch: [(String(localized: "Branch"), detail.headRef ?? ""), (String(localized: "As"), login.map { String(localized: "\($0) on \(host)") } ?? host)]
    case .updateBranch: [(String(localized: "Branch"), detail.headRef ?? ""),
                         (String(localized: "How"), rebase || !github ? String(localized: "Rebase onto \(base)") : String(localized: "Merge \(base) into it"))]
    }
  }

  private var button: String {
    switch act {
    case .merge: return merge == .queue ? String(localized: "Merge when ready") : merge == .automatic ? String(localized: "Turn on automatic merge") : String(localized: "Merge")
    case .close: return String(localized: "Close pull request")
    case .deleteBranch: return String(localized: "Delete branch")
    case .updateBranch: return String(localized: "Update branch")
    case .privateReview:
      guard let range, range.count < commits.count else { return String(localized: "Review all \(commits.count) commits") }
      return range.count == 1 ? String(localized: "Review 1 commit") : String(localized: "Review \(range.count) commits")
    }
  }

  private var buttonColor: Color {
    act == .privateReview ? SH.fg : act == .close || act == .deleteBranch ? SH.bad : SH.brand
  }

  /// Empty means all commits; otherwise the chosen consecutive range, oldest first.
  private var selectedCommits: [String] {
    guard let range, range.count < commits.count else { return [] }
    return commits[range].map(\.sha)
  }

  private var picker: some View {
    let chosen = range ?? 0 ... commits.count - 1
    let seen = seenHead.flatMap { head in commits.firstIndex { $0.sha == head } }
    return VStack(alignment: .leading, spacing: 8) {
      HStack {
        Text("COMMITS").shFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(SH.fg2).kerning(0.3)
        Spacer()
        let all = range == nil && anchor == nil
        Button {
          range = nil
          anchor = nil
        } label: {
          Text("All \(commits.count)").shFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(all ? SH.inverse : SH.fg)
            .padding(.horizontal, 13).frame(minHeight: 34).background(all ? SH.fg : SH.pill, in: Capsule())
        }
        .buttonStyle(.plain).accessibilityAddTraits(all ? .isSelected : [])
      }
      VStack(spacing: 0) {
        ForEach(commits.indices, id: \.self) { index in
          let commit = commits[index]
          let on = chosen.contains(index)
          Button { pick(index) } label: {
            HStack(spacing: 12) {
              ZStack {
                VStack(spacing: 0) {
                  Rectangle().fill(on && index > chosen.lowerBound ? SH.brand : .clear).frame(width: 2)
                  Rectangle().fill(on && index < chosen.upperBound ? SH.brand : .clear).frame(width: 2)
                }
                .padding(.vertical, -8)
                if on {
                  DesignIcon("check", size: 14).foregroundStyle(.white).frame(width: 22, height: 22).background(SH.brand, in: Circle())
                } else {
                  Circle().strokeBorder(SH.fg3, lineWidth: 1.5).background(SH.surface, in: Circle()).frame(width: 22, height: 22)
                }
              }
              .frame(width: 24)
              VStack(alignment: .leading, spacing: 2) {
                Text(commit.title).shFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(SH.fg)
                Text([String(commit.sha.prefix(7)), commit.author, commit.at.map { Feed.age($0) }].compactMap(\.self).joined(separator: " · "))
                  .shFont(12.5, 17, relativeTo: .caption).foregroundStyle(SH.fg2)
              }
              .frame(maxWidth: .infinity, alignment: .leading)
              if let seen, index > seen {
                Text("New").shFont(12, 16, weight: .bold, relativeTo: .caption).foregroundStyle(SH.warn)
                  .padding(.horizontal, 8).padding(.vertical, 1).background(SH.warnTint, in: Capsule())
              }
            }
            .padding(.leading, 12).padding(.trailing, 14).padding(.vertical, 8).frame(minHeight: 56)
            .background(on ? SH.brandTint : SH.surface)
            .overlay(alignment: .bottom) { Rectangle().fill(SH.sep).frame(height: 0.5) }
            .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .accessibilityLabel("\(commit.title), \(String(commit.sha.prefix(7)))")
          .accessibilityAddTraits(on ? .isSelected : [])
        }
      }
      .clipShape(RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
      Text(hint(chosen)).shFont(13.5, 18, relativeTo: .footnote).foregroundStyle(anchor == nil ? SH.fg2 : SH.brandText)
    }
  }

  private func pick(_ index: Int) {
    if let start = anchor {
      range = min(start, index) ... max(start, index)
      anchor = nil
    } else {
      range = index ... index
      anchor = index
    }
  }

  private func hint(_ chosen: ClosedRange<Int>) -> String {
    if anchor != nil {
      return String(localized: "Tap the other end of the range")
    }
    let first = String(commits[chosen.lowerBound].sha.prefix(7))
    let last = String(commits[chosen.upperBound].sha.prefix(7))
    let span = chosen.count == 1 ? first : "\(first) → \(last)"
    return chosen.count == commits.count ? String(localized: "All \(commits.count) commits · \(span)")
      : String(localized: "\(chosen.count) of \(commits.count) commits · \(span)")
  }
}
