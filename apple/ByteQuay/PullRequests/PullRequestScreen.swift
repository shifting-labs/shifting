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

/// One file's diff, opened from Files.
/// A pull request opened on one of its tabs, as a task's View changes opens Files.
struct PullRequestTabRoute: Hashable {
  let pullRequest: PullRequestSummary
  let tab: PullRequestScreen.Tab
}

struct PatchRoute: Hashable {
  let pullRequest: PullRequestSummary
  let head: String
  let path: String
  let additions: Int
  let deletions: Int
  /// A review comment's line to open at, with its thread showing.
  var line: Int?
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
  /// How many of the conversation's pages to read; "Load more" adds one.
  @State private var timelinePages = 1

  init(request: PullRequestSummary, tab: Tab = Self.firstTab) {
    self.request = request
    _tab = State(initialValue: tab)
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
              DesignIcon("cloud-off", size: 36).foregroundStyle(BQ.bad)
              Text(message).bqFont(17, 22, weight: .semibold).multilineTextAlignment(.center)
              Button("Retry") { Task { await refresh() } }.buttonStyle(BQButtonStyle(fill: false))
            }
            .frame(maxWidth: .infinity).padding(.top, 80).padding(.horizontal, 20)
          } else {
            LoadingCards()
          }
        }
        .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 130)
      }
    }
    .background(BQ.canvas)
    .toolbar(.hidden, for: .navigationBar)
    .overlay(alignment: .bottom) {
      if let detail, detail.state.lowercased() == "open" {
        actionBar(detail)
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
    .modifier(ReadPolling(addresses: addresses))
    .onChange(of: detail?.expectedHead, initial: true) { _, head in
      if openedHead == nil {
        openedHead = head
      }
    }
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

  private var query: ReadQuery {
    .pullRequest(workspaceID: request.workspaceID, number: request.number)
  }

  private var state: ReadViewState {
    sync.reads.state(query, macID: request.macID)
  }

  private var detail: ReadPullRequestDetail? {
    if case let .pullRequest(value) = state.data, value.matches(request) {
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
    case "added": ("square-plus", BQ.ok)
    case "removed": ("square-minus", BQ.bad)
    case "renamed", "copied": ("square-arrow-right", BQ.info)
    default: ("square-dot", BQ.warn)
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
    // As on GitHub: the repository, a large title, the state filled in, the branches in one sliding row, then who opened it.
    return VStack(alignment: .leading, spacing: 12) {
      HStack(spacing: 8) {
        Avatar(repository: request.repository, size: 24)
        (Text(parts.first ?? request.repository) + Text(verbatim: parts.count > 1 ? " / " : "").foregroundColor(BQ.fg2)
          + Text(parts.count > 1 ? parts[1] : "") + Text(verbatim: " #\(request.number)").foregroundColor(BQ.fg2))
          .bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg).lineLimit(1)
      }
      Text(MarkdownView.title(detail.title)).bqFont(26, 32, weight: .semibold, relativeTo: .title).foregroundStyle(BQ.fg)
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 8) {
          HStack(spacing: 6) {
            DesignIcon(state.name, size: 16)
            Text(state.label)
          }
          .bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(.white)
          .padding(.horizontal, 14).frame(minHeight: 34).background(Self.stateFill(pull), in: Capsule())
          if let base = detail.baseRef {
            BranchToken(name: base)
            DesignIcon("arrow-left", size: 16).foregroundStyle(BQ.fg2)
          }
          if let head = detail.headRef {
            BranchToken(name: head)
          }
        }
      }
      .scrollClipDisabled()
      authorLine(detail, commits: facts?.commits, mac: mac).padding(.top, 6)
      if let head = detail.expectedHead, case let linked = linked(head), !linked.isEmpty {
        LinkedTaskButtons(linked: linked) { role in withAnimation(.easeOut(duration: 0.24)) { agent = role } }
      }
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

  /// Who opened it, large as on GitHub, with its commits, host and the Mac it came through under the name.
  private func authorLine(_ detail: ReadPullRequestDetail, commits: Int?, mac: MacBadge) -> some View {
    let host = request.provider == "GITLAB" ? "GitLab" : "GitHub"
    let count = commits.map { $0 == 1 ? String(localized: "1 commit") : String(localized: "\($0) commits") }
    return HStack(spacing: 12) {
      Avatar(repository: request.repository, login: detail.author, size: 44)
      VStack(alignment: .leading, spacing: 3) {
        Text(detail.author).bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg).lineLimit(1)
        HStack(spacing: 12) {
          if let commits {
            HStack(spacing: 4) { DesignIcon("git-commit-horizontal", size: 15); Text(verbatim: "\(commits)") }
          }
          HostMark(provider: request.provider, size: 14).foregroundStyle(BQ.fg2)
          MacLabel(mac: mac, size: 14)
        }
        .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
      }
    }
    .accessibilityElement(children: .ignore)
    .accessibilityLabel([detail.author, count, host, String(localized: "via \(mac.name)")].compactMap(\.self).joined(separator: ", "))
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
    let line = [facts?.mergedBy.map { Text($0).fontWeight(.semibold).foregroundColor(BQ.fg) + Text(" merged") } ?? Text("Merged"),
                facts?.mergeCommit.map { Text(" commit ") + Text($0).font(.system(size: 15, design: .monospaced)).foregroundColor(BQ.fg) },
                detail.baseRef.map { Text(" into ") + Text($0).font(.system(size: 15, design: .monospaced)).foregroundColor(BQ.fg) },
                facts?.mergedAt.map { Text(verbatim: " · \(Feed.age($0))") }].compactMap(\.self).reduce(Text(""), +)
    return VStack(alignment: .leading, spacing: 10) {
      HStack(spacing: 8) {
        DesignIcon("git-merge", size: 16).foregroundStyle(.white)
          .frame(width: 28, height: 28).background(Self.stateFill(current(detail)), in: Circle())
        Text("Branch merged").bqFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(BQ.merged)
      }
      line.bqFont(15, 21, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      if deleted {
        Label { Text("Branch deleted") } icon: { DesignIcon("check", size: 15) }
          .bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.merged)
      } else if facts?.canDeleteBranch == true || store.isPreview {
        Button { confirm(.deleteBranch, detail: detail) } label: {
          Text("Delete branch").bqFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(BQ.merged)
            .frame(maxWidth: .infinity, minHeight: 46)
            .background(BQ.merged.opacity(0.12), in: Capsule())
            .overlay { Capsule().strokeBorder(BQ.merged.opacity(0.45), lineWidth: 1) }
        }
        .buttonStyle(.plain).disabled(busy)
      }
    }
    .padding(16)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(BQ.mergedTint, in: RoundedRectangle(cornerRadius: 16))
    .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(BQ.merged.opacity(0.35), lineWidth: 1) }
    .padding(.top, 6)
  }

  /// GitHub's filled state badge: green open, purple merged, red closed, gray draft, white words on each.
  static func stateFill(_ pull: PullRequestSummary) -> Color {
    switch pull.state {
    case .merged: BQ.color(0x8250DF, 0x8957E5)
    case .closed: BQ.color(0xCF222E, 0xDA3633)
    default: pull.draft ? BQ.color(0x6E7781, 0x6E7681) : BQ.color(0x1F883D, 0x238636)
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
    .overlay(alignment: .bottom) { Rectangle().fill(BQ.sep).frame(height: 0.5) }
    .padding(.horizontal, -16)
  }

  private func tabButton(_ value: Tab, _ title: LocalizedStringKey, count: String?) -> some View {
    Button { tab = value } label: {
      HStack(spacing: 5) {
        Text(title).bqFont(15, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(tab == value ? BQ.fg : BQ.fg2)
        if let count {
          Text(count).bqFont(13, 18, weight: .medium, relativeTo: .footnote).foregroundStyle(BQ.fg2)
        }
      }
      .frame(maxWidth: .infinity, minHeight: 44)
      .overlay(alignment: .bottom) { Rectangle().fill(tab == value ? BQ.brand : .clear).frame(height: 2) }
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityAddTraits(tab == value ? .isSelected : [])
  }

  // MARK: Conversation

  @ViewBuilder private func conversation(_ detail: ReadPullRequestDetail, mac: MacBadge) -> some View {
    let facts = detail.facts
    let checks = Self.counts(detail.checks)
    // As on GitHub, the description comes first, folded when long; then Changes and the timeline.
    if detail.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
      Text("No description.").bqFont(17, 24).foregroundStyle(BQ.fg2)
    } else {
      ReadMore(background: BQ.canvas) {
        MarkdownView(text: detail.body, size: 17, repository: request.repository).foregroundStyle(BQ.fg).textSelection(.enabled)
      }
    }
    if let labels = facts?.labels, !labels.isEmpty {
      FlowRow(spacing: 6, lineSpacing: 6) {
        ForEach(labels, id: \.self) { label in
          Text(label).bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.fg)
            .padding(.horizontal, 10).padding(.vertical, 3).overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
        }
      }
    }
    Text("Changes").bqFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(BQ.fg).padding(.top, 10)
    VStack(spacing: 0) {
      if request.reviewRequested, detail.state.lowercased() == "open", !reviewed {
        summaryRow(icon: "eye", color: BQ.brandText, title: String(localized: "\(detail.reviewRequester ?? request.reviewRequester ?? String(localized: "Someone")) asked for your review"))
      }
      summaryRow(icon: "user-check", color: BQ.fg2, title: String(localized: "Reviews"), value: reviewsText(facts?.approvals))
      Button { tab = .checks } label: {
        let badge = current(detail).checkBadge
        summaryRow(icon: badge?.icon ?? "circle-dot", color: badge?.color ?? BQ.fg2, title: String(localized: "Checks"),
                   value: checks.map { "\($0.passed)/\($0.total)" } ?? String(localized: "None"), chevron: true)
      }
      .buttonStyle(.plain)
      Button { openCommits() } label: {
        summaryRow(icon: "git-commit-horizontal", color: BQ.fg2, title: String(localized: "Commits"), value: facts?.commits.map(String.init), chevron: true)
      }
      .buttonStyle(.plain)
      Button { tab = .files } label: {
        summaryRow(icon: "file-diff", color: BQ.fg2, title: String(localized: "Files changed"), value: lines(facts, detail: detail), chevron: true)
      }
      .buttonStyle(.plain)
    }
    .clipShape(RoundedRectangle(cornerRadius: 14))
    .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
    if let head = detail.expectedHead {
      PrivateReviewCard(request: request, head: head, read: section(reviewQuery(head)), mac: mac, paths: (changedFiles(head) ?? []).map(\.path))
    }
    if detail.state.lowercased() == "merged" {
      mergedBanner(detail)
    }
    Text("Timeline").bqFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(BQ.fg).padding(.top, 8)
    if let head = detail.expectedHead, case let pages = discussionPages(head), !pages.isEmpty {
      let events = pages.flatMap(\.events)
      let paths = (pages.first?.threads ?? []).map(\.path) + events.compactMap(\.thread?.path) + (changedFiles(head) ?? []).map(\.path)
      PullRequestTimeline(events: events, base: detail.baseRef ?? "", request: request, paths: Array(Set(paths))) { thread in
        // The file's +/− come from the Files list when it has loaded.
        let file = changedFiles(head)?.first { $0.path == thread.path }
        shell.show(PatchRoute(pullRequest: request, head: head, path: thread.path, additions: file?.additions ?? 0, deletions: file?.deletions ?? 0,
                              line: thread.line))
      }
      if pages.last?.hasNext == true {
        if timelinePages > pages.count {
          LoadingLine()
        } else {
          // As GitHub folds a long conversation: newer items wait behind Load more.
          Button { timelinePages += 1 } label: {
            Label { Text("Load more") } icon: { DesignIcon("chevron-down", size: 16) }
              .bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg)
              .frame(maxWidth: .infinity, minHeight: 44)
              .overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
              .contentShape(Capsule())
          }
          .buttonStyle(.plain)
        }
      }
    } else {
      LoadingLine()
    }
    AddCommentRow(repository: request.repository, login: login) { openComment(detail) }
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

  /// The Comment sheet for this pull request.
  private func openComment(_ detail: ReadPullRequestDetail) {
    let names = people(detail)
    overlays.sheet {
      CommentSheet(repository: request.repository, reference: "\(request.repository) #\(request.number)", signedIn: signedIn, people: names) { body in
        if store.isPreview {
          overlays.dismiss()
          overlays.show(toast: String(localized: "Sample data · nothing was sent"))
          return false
        }
        if let failure = await sync.comment(body, number: request.number, pullRequest: true, workspaceID: request.workspaceID, macID: request.macID) {
          overlays.show(toast: CommentSheet.failure(failure))
          return false
        }
        if let head = detail.expectedHead {
          await sync.load(discussionQuery(head), macID: request.macID, store: store, forceRefresh: true)
        }
        return true
      }
    }
  }

  private func summaryRow(icon: String, color: Color, title: String, value: String? = nil, chevron: Bool = false) -> some View {
    HStack(spacing: 12) {
      DesignIcon(icon, size: 18).foregroundStyle(color)
      Text(title).bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
      if let value {
        Text(value).bqFont(16, 21, relativeTo: .callout).monospacedDigit().foregroundStyle(BQ.fg2)
      }
      if chevron {
        DesignIcon("chevron-right", size: 17).foregroundStyle(BQ.fg3)
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 52)
    .background(BQ.page)
    .rowSeparator(inset: 0)
    .contentShape(Rectangle())
  }

  private func reviewsText(_ approvals: Int?) -> String? {
    guard let approvals else { return nil }
    return approvals == 0 ? String(localized: "None yet") : approvals == 1 ? String(localized: "1 approval") : String(localized: "\(approvals) approvals")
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
        .bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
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
      HStack {
        Text("Files changed").bqFont(15, 20, weight: .semibold, relativeTo: .subheadline)
        Spacer()
        Text(lines(detail.facts, detail: detail) ?? "").bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      }
      .foregroundStyle(BQ.fg)
      VStack(spacing: 0) {
        ForEach(files, id: \.path) { file in
          let name = (file.path as NSString).lastPathComponent
          let folder = (file.path as NSString).deletingLastPathComponent
          Button {
            shell.show(PatchRoute(pullRequest: request, head: head, path: file.path, additions: file.additions, deletions: file.deletions))
          } label: {
            HStack(spacing: 12) {
              let mark = Self.fileStatus(file.status)
              DesignIcon(mark.icon, size: 18).foregroundStyle(mark.color)
              VStack(alignment: .leading, spacing: 0) {
                Text(name).bqFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(BQ.fg)
                if !folder.isEmpty {
                  // One line, as the design shows it; a deep path keeps its nearest folders.
                  Text(folder + "/").bqFont(12.5, 17, mono: true, relativeTo: .caption).foregroundStyle(BQ.fg2).lineLimit(1).truncationMode(.head)
                }
              }
              .frame(maxWidth: .infinity, alignment: .leading)
              Text("+\(file.additions)").foregroundStyle(BQ.ok)
              Text("−\(file.deletions)").foregroundStyle(BQ.bad)
              DesignIcon("chevron-right", size: 17).foregroundStyle(BQ.fg3)
            }
            .bqFont(13, 18, relativeTo: .footnote)
            .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 52)
            .background(BQ.page).rowSeparator(inset: 0).contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .accessibilityLabel("\(file.path), \(file.additions) additions, \(file.deletions) deletions").accessibilityValue(file.status)
        }
        if let last = filePages(head).last, last.hasNext, last.page < 20 {
          LoadingLine().frame(maxWidth: .infinity, minHeight: 44).background(BQ.page)
        }
      }
      .clipShape(RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
    } else if let head = detail.expectedHead, let message = sync.reads.state(filesQuery(head), macID: request.macID).message {
      NoticeRow(icon: "circle-alert", text: message, tone: .warn, action: String(localized: "Refresh")) {
        Task { await refresh() }
      }
    } else {
      LoadingLine()
    }
  }

  // MARK: Actions

  private func actionBar(_ detail: ReadPullRequestDetail) -> some View {
    let reviewing = detail.expectedHead.map { reviewRunning(section(reviewQuery($0))) } ?? false
    let approved = outcome == .reviewed(.approve)
    // The host refuses a review of your own pull request's changes; comment on it instead.
    let review = approved || !request.isMine
    return HStack(spacing: 8) {
      // AI review and Review share the row 1 : 1.2, as the design's flex does; More keeps its 48 points.
      RatioRow(weights: [reviewing ? nil : 1, review ? 1.2 : nil].compactMap(\.self)) {
        if !reviewing {
          Button { confirm(.privateReview, detail: detail) } label: {
            barLabel("AI review", icon: "sparkles", foreground: BQ.fg, background: BQ.surface, outlined: true)
          }
          .buttonStyle(.plain)
        }
        if approved {
          barLabel("Approved", icon: "circle-check", foreground: BQ.ok, background: BQ.okTint)
        } else if review {
          Button { self.review() } label: {
            barLabel("Review", icon: "check", foreground: .white, background: BQ.brand)
          }
          .buttonStyle(.plain).disabled(busy)
        }
      }
      barCircle("message-square", label: "New comment") { openComment(detail) }
      barCircle("ellipsis", label: "More actions") { more(detail) }
    }
    .padding(6)
    .glass(in: Capsule())
    // 28 points above the screen's bottom edge, as the design floats it.
    .padding(.horizontal, 12).padding(.bottom, 28)
    .frame(maxHeight: .infinity, alignment: .bottom)
    .ignoresSafeArea(.container, edges: .bottom)
  }

  private func barCircle(_ icon: String, label: LocalizedStringKey, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      DesignIcon(icon, size: 20).foregroundStyle(BQ.fg).frame(width: 48, height: 48)
        .background(BQ.surface, in: Circle()).overlay { Circle().strokeBorder(BQ.line, lineWidth: 1) }
    }
    .buttonStyle(.plain).accessibilityLabel(label)
  }

  private func barLabel(_ title: LocalizedStringKey, icon: String, foreground: Color, background: Color, outlined: Bool = false) -> some View {
    HStack(spacing: 7) {
      DesignIcon(icon, size: 17)
      Text(title).lineLimit(1)
    }
    .bqFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(foreground)
    .frame(maxWidth: .infinity, minHeight: 48).background(background, in: Capsule())
    .overlay {
      if outlined {
        Capsule().strokeBorder(BQ.line, lineWidth: 1)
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

  /// The host review: a message and Comment, Approve or Request changes, on the version read again now.
  private func review() {
    reread { current, context in
      let names = people(current)
      overlays.sheet {
        ReviewSheet(request: request, detail: current, signedIn: signedIn, people: names, stale: openedHead != nil && current.expectedHead != openedHead,
                    refresh: {
                      openedHead = current.expectedHead
                      overlays.dismiss()
                      review()
                    },
                    submit: { review, body in await submit(review, body: body, context: context) })
      }
    }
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
    Text(name).bqFont(14, 19, mono: true, relativeTo: .footnote).foregroundStyle(BQ.info).lineLimit(1)
      .padding(.horizontal, 9).padding(.vertical, 6).background(BQ.infoTint, in: RoundedRectangle(cornerRadius: 6))
  }
}

/// A long text folded to its first part, fading out above a "Read more" button, as GitHub folds a description.
struct ReadMore<Content: View>: View {
  var background: Color = BQ.page
  @ViewBuilder var content: Content
  @State private var expanded = false
  @State private var height: CGFloat = 0
  private let folded: CGFloat = 320

  var body: some View {
    // Only text well past the fold folds; a little more shows whole.
    let folds = !expanded && height > folded + 120
    content
      .fixedSize(horizontal: false, vertical: true)
      .onGeometryChange(for: CGFloat.self, of: \.size.height) { height = $0 }
      .frame(maxHeight: folds ? folded : nil, alignment: .top)
      .clipped()
      .overlay(alignment: .bottom) {
        if folds {
          ZStack(alignment: .bottom) {
            LinearGradient(colors: [background.opacity(0), background], startPoint: .top, endPoint: .bottom)
              .frame(height: 140).allowsHitTesting(false)
            Button { withAnimation(.easeOut(duration: 0.2)) { expanded = true } } label: {
              Label { Text("Read more") } icon: { DesignIcon("arrow-down", size: 16) }
                .bqFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(BQ.fg)
                .padding(.horizontal, 18).frame(minHeight: 44)
                .background(BQ.surface, in: Capsule())
                .overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
            }
            .buttonStyle(.plain)
            .padding(.bottom, 6)
          }
        }
      }
  }
}

/// The host's checks: an outcome icon, the name, and how long it ran or has been running.
struct PullRequestChecks: View {
  let checks: [ReadCheck]
  /// Opens a check with a job.
  var open: ((ReadCheck) -> Void)?

  var body: some View {
    if checks.isEmpty {
      Text("No checks").bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg2)
    } else {
      VStack(spacing: 0) {
        ForEach(Array(checks.enumerated()), id: \.offset) { _, check in
          let look = Self.look(check)
          let opens = check.id != nil && open != nil
          let row = HStack(spacing: 12) {
            DesignIcon(look.icon, size: 18).foregroundStyle(look.color)
            Text(check.name).bqFont(14.5, 19, mono: true, relativeTo: .subheadline).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
            Text(Self.time(check)).bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).multilineTextAlignment(.trailing)
            if opens {
              DesignIcon("chevron-right", size: 17).foregroundStyle(BQ.fg3)
            }
          }
          .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 48)
          .background(BQ.page).rowSeparator(inset: 0).contentShape(Rectangle())
          .accessibilityElement(children: .combine)
          if opens {
            Button { open?(check) } label: { row }.buttonStyle(.plain)
          } else {
            row
          }
        }
      }
      .clipShape(RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
    }
  }

  static func look(_ check: ReadCheck) -> (icon: String, color: Color) {
    switch check.conclusion ?? "" {
    case "success", "neutral", "skipped": ("circle-check", BQ.ok)
    case "failure", "timed_out", "cancelled", "action_required", "error", "startup_failure", "stale": ("circle-x", BQ.bad)
    default: ("circle-dot", BQ.warn)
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
    return look(check).color == BQ.bad ? String(localized: "Failed after \(duration)") : duration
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
        (Text(author).fontWeight(.semibold) + Text(" · \(time)").foregroundColor(BQ.fg2)).bqFont(14, 19, relativeTo: .subheadline)
        if let badge {
          Spacer(minLength: 4)
          Text(badge).bqFont(12, 16, weight: .medium, relativeTo: .caption).foregroundStyle(BQ.fg2).lineLimit(1)
            .padding(.horizontal, 8).padding(.vertical, 1).overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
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
              .bqFont(12.5, 17, relativeTo: .caption).foregroundStyle(BQ.info).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(path.full)
            .accessibilityHint("Opens the file at this comment")
          } else {
            Text(path.short).bqFont(12.5, 17, relativeTo: .caption).foregroundStyle(BQ.fg2).accessibilityLabel(path.full)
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
        .overlay { RoundedRectangle(cornerRadius: 8).strokeBorder(BQ.line, lineWidth: 1) }
        .accessibilityElement(children: .combine)
      }
      MarkdownView(text: text, size: 16, repository: repository).textSelection(.enabled)
      footer
    }
    .foregroundStyle(BQ.fg)
    .padding(12).frame(maxWidth: .infinity, alignment: .leading)
    .background(BQ.page, in: RoundedRectangle(cornerRadius: 14))
    .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
  }
}

/// The host's timeline: events as a line of icons, comments as small cards.
struct PullRequestTimeline: View {
  let events: [ReadPREvent]
  let base: String
  let request: PullRequestSummary
  /// Every file the conversation names, so a short file name gains its folder when two share it.
  var paths: [String] = []
  /// Opens a review comment's file at its line.
  var openThread: ((ReadPRThread) -> Void)?
  /// Reviews opened or folded away from how they start.
  @State private var toggled: Set<Int64> = []

  var body: some View {
    // A review's line comments sit under it when it is on this page, as GitHub's "X reviewed · N comments" does.
    let reviews = Set(events.filter(Self.isReview).compactMap(\.review))
    let rows = Self.grouped(events).filter { !($0.event.event == "review_comment" && $0.event.review.map(reviews.contains) == true) }
    VStack(alignment: .leading, spacing: 0) {
      ForEach(rows, id: \.event.id) { event, reviewers in
        HStack(alignment: .top, spacing: 12) {
          if Self.isReview(event) {
            reviewRow(event, comments: events.filter { $0.event == "review_comment" && $0.review == event.review })
          } else if event.event == "review_comment" {
            ReviewCommentEntry(event: event, request: request, time: time(event), paths: paths, openThread: openThread)
          } else if let comment = Self.comment(event) {
            CommentCard(repository: request.repository, author: event.actor ?? "?", time: time(event), badge: Self.association(event.association), text: comment) {
              if let subject = event.subject {
                ReactionRow(subject: subject, reactions: event.reactions ?? [], request: request)
              }
            }
          } else {
            eventLine(event, look: look(event, reviewers: reviewers))
          }
        }
        .padding(.vertical, 8)
        .background(alignment: .leading) { Rectangle().fill(BQ.sep).frame(width: 1.5).padding(.leading, 13.25) }
        .accessibilityElement(children: .contain)
      }
    }
  }

  /// A review: who approved, asked for changes or commented, what they wrote with it, then its line comments.
  private func reviewRow(_ event: ReadPREvent, comments: [ReadPREvent]) -> some View {
    var line = look(event, reviewers: [])
    if !comments.isEmpty {
      line.text += comments.count == 1 ? String(localized: " · 1 comment") : String(localized: " · \(comments.count) comments")
    }
    let written = event.body.trimmingCharacters(in: .whitespacesAndNewlines)
    let more = !written.isEmpty || !comments.isEmpty
    // A big review starts folded to its line, as GitHub keeps one behind "N comments"; a tap on the line opens or folds any.
    let large = comments.count > 2 || written.count > 500
    let shown = more && large == toggled.contains(event.id)
    return VStack(alignment: .leading, spacing: 8) {
      Button {
        if toggled.contains(event.id) {
          toggled.remove(event.id)
        } else {
          toggled.insert(event.id)
        }
      } label: {
        HStack(alignment: .top, spacing: 12) {
          eventLine(event, look: line)
          if more {
            DesignIcon("chevron-right", size: 15).foregroundStyle(BQ.fg3).rotationEffect(.degrees(shown ? 90 : 0)).padding(.top, 6)
          }
        }
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain).disabled(!more)
      .accessibilityValue(more ? (shown ? String(localized: "Expanded") : String(localized: "Collapsed")) : "")
      if shown {
        // Full width, as every other comment card sits over the rail.
        VStack(alignment: .leading, spacing: 8) {
          if !event.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            CommentCard(repository: request.repository, author: event.actor ?? "?", time: time(event), badge: Self.association(event.association),
                        text: event.body)
            {
              if let subject = event.subject {
                ReactionRow(subject: subject, reactions: event.reactions ?? [], request: request)
              }
            }
          }
          ForEach(comments, id: \.id) { comment in
            ReviewCommentEntry(event: comment, request: request, time: time(comment), paths: paths, openThread: openThread)
          }
        }
      }
    }
  }

  /// An event as one line beside its icon: who did what, and when.
  @ViewBuilder private func eventLine(_ event: ReadPREvent, look: (icon: String, color: Color, text: String)) -> some View {
    // A merge is filled in, as on GitHub; other events sit on the page's own color over the line.
    let merged = event.event == "merged"
    DesignIcon(look.icon, size: 16).foregroundStyle(merged ? .white : look.color)
      .frame(width: 28, height: 28).background(merged ? BQ.color(0x8250DF, 0x8957E5) : BQ.canvas, in: Circle())
    HStack(alignment: .top, spacing: 8) {
      if let actor = event.actor {
        Avatar(repository: request.repository, login: actor, size: 22).padding(.top, 2)
      }
      (Text(event.actor ?? "").fontWeight(.semibold).foregroundColor(BQ.fg) + Text(" \(look.text) · \(time(event))"))
        .bqFont(15, 21, relativeTo: .subheadline).foregroundStyle(BQ.fg2).padding(.top, 3)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    .accessibilityElement(children: .combine)
  }

  /// A review's own entry, which its line comments point back to.
  static func isReview(_ event: ReadPREvent) -> Bool {
    event.review != nil && event.review == event.subject
  }

  static func comment(_ event: ReadPREvent) -> String? {
    if event.event == "review_comment" {
      return event.thread?.comments.first?.body
    }
    return ["commented"].contains(event.event) && !event.body.isEmpty ? event.body : nil
  }
}

/// A line comment in the conversation: its file and line, which open the diff there, then its replies. A resolved one folds to
/// a line until tapped.
private struct ReviewCommentEntry: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  let event: ReadPREvent
  let request: PullRequestSummary
  let time: String
  let paths: [String]
  let openThread: ((ReadPRThread) -> Void)?
  @State private var unfolded = false
  /// What a tap just made it, until the conversation is read again.
  @State private var resolvedNow: Bool?
  @State private var sending = false

  var body: some View {
    let thread = event.thread
    let resolved = resolvedNow ?? thread?.resolved ?? false
    let place = thread.map { thread in
      // An outdated one has no line now, so it names the line it was written on, as its hunk's numbers do.
      let line = thread.line ?? thread.originalLine
      return (short: PullRequestScreen.place(thread.path, line: line, among: paths), full: line.map { "\(thread.path):\($0)" } ?? thread.path)
    }
    Group {
      if resolved, !unfolded {
        fold(place ?? (short: "", full: ""))
      } else {
        card(thread, place: place, resolved: resolved)
      }
    }
    .onChange(of: thread?.resolved) { resolvedNow = nil }
  }

  private func fold(_ place: (short: String, full: String)) -> some View {
    Button { unfolded = true } label: {
      HStack(spacing: 8) {
        DesignIcon("circle-check", size: 15).foregroundStyle(BQ.ok)
        Text(verbatim: String(localized: "Resolved · \(place.short)")).foregroundStyle(BQ.fg2).lineLimit(1).truncationMode(.middle)
        Spacer(minLength: 0)
        DesignIcon("chevron-down", size: 15).foregroundStyle(BQ.fg3)
      }
      .bqFont(14, 19, relativeTo: .subheadline)
      .padding(.horizontal, 12).frame(minHeight: 40)
      // Filled like the comment cards, so the timeline's rail passes behind it.
      .background(BQ.page, in: RoundedRectangle(cornerRadius: 12))
      .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(BQ.line, lineWidth: 1) }
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    // The short name shows; VoiceOver reads the full path, as the comment's header does.
    .accessibilityLabel(String(localized: "Resolved · \(place.full)"))
    .accessibilityHint("Shows the resolved comment")
  }

  private func card(_ thread: ReadPRThread?, place: (short: String, full: String)?, resolved: Bool) -> some View {
    CommentCard(repository: request.repository, author: event.actor ?? "?", time: time, path: place,
                openPath: thread.flatMap { thread in openThread.map { open in { open(thread) } } }, outdated: thread?.outdated == true,
                hunk: thread?.hunk.map { PatchView.tail($0) } ?? [], text: thread?.comments.first?.body ?? event.body)
    {
      // A thread's replies, as GitLab and GitHub threads carry them.
      if let replies = thread?.comments.dropFirst(), !replies.isEmpty {
        VStack(alignment: .leading, spacing: 8) {
          ForEach(Array(replies.enumerated()), id: \.offset) { _, reply in
            VStack(alignment: .leading, spacing: 4) {
              HStack(spacing: 6) {
                Avatar(repository: request.repository, login: reply.actor, size: 20)
                Text(reply.actor).bqFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg)
              }
              MarkdownView(text: reply.body, size: 15, repository: request.repository).textSelection(.enabled)
            }
          }
        }
        .padding(.top, 4)
        .overlay(alignment: .top) { Rectangle().fill(BQ.sep).frame(height: 0.5).offset(y: -4) }
      }
      if let subject = event.subject {
        ReactionRow(subject: subject, reactions: event.reactions ?? [], request: request)
      }
      if let id = thread?.id, thread?.canResolve == true {
        resolveButton(id, resolved: resolved)
      }
    }
  }

  /// GitHub's Resolve conversation, or Unresolve once resolved; it acts on the tap with this iPhone's sign-in, and a resolved
  /// thread folds.
  private func resolveButton(_ id: String, resolved: Bool) -> some View {
    Button {
      sending = true
      Task {
        if await PullRequestScreen.resolve(id, resolved: !resolved, request: request, sync: sync, store: store, overlays: overlays) {
          resolvedNow = !resolved
          unfolded = false
        }
        sending = false
      }
    } label: {
      HStack(spacing: 6) {
        if sending {
          Spinner(size: 14)
        } else {
          DesignIcon(resolved ? "circle-dot" : "circle-check", size: 15)
        }
        resolved ? Text("Unresolve") : Text("Resolve conversation")
      }
      .bqFont(14, 19, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.fg)
      .padding(.horizontal, 12).frame(minHeight: 36).background(BQ.pill, in: Capsule())
    }
    .buttonStyle(.plain).disabled(sending)
  }
}

extension PullRequestTimeline {
  /// GitHub's author association in words; none for someone outside the repository.
  static func association(_ value: String?) -> String? {
    switch value {
    case "OWNER": String(localized: "Owner")
    case "MEMBER": String(localized: "Member")
    case "COLLABORATOR": String(localized: "Collaborator")
    case "CONTRIBUTOR": String(localized: "Contributor")
    case "FIRST_TIME_CONTRIBUTOR", "FIRST_TIMER": String(localized: "First-time contributor")
    default: nil
    }
  }

  /// Back-to-back review requests by one person within five minutes read as one line naming everyone asked, as on the host.
  static func grouped(_ events: [ReadPREvent]) -> [(event: ReadPREvent, reviewers: [String])] {
    var rows: [(event: ReadPREvent, reviewers: [String])] = []
    var previous: ReadPREvent?
    for event in events {
      defer { previous = event }
      let asked = event.event == "review_requested" && !event.body.isEmpty ? [event.body] : []
      if event.event == "review_requested", let previous, previous.event == event.event, previous.actor == event.actor,
         let then = previous.at, let now = event.at, (0 ... 300_000).contains(now - then), !rows.isEmpty
      {
        rows[rows.count - 1].reviewers += asked
      } else {
        rows.append((event, asked))
      }
    }
    return rows
  }

  /// "requested a review from alex, kim and 2 other reviewers".
  static func requested(_ reviewers: [String]) -> String {
    let names = Array(Set(reviewers)).sorted { $0.localizedCompare($1) == .orderedAscending }
    guard !names.isEmpty else { return String(localized: "requested a review") }
    let others = names.count - 3
    let shown = others > 0 ? Array(names.prefix(3)) + [others == 1 ? String(localized: "1 other reviewer") : String(localized: "\(others) other reviewers")] : names
    return String(localized: "requested a review from \(ListFormatter.localizedString(byJoining: shown))")
  }

  private func time(_ event: ReadPREvent) -> String {
    event.at.map { Feed.age(Date(milliseconds: $0)) } ?? ""
  }

  private func look(_ event: ReadPREvent, reviewers: [String]) -> (icon: String, color: Color, text: String) {
    switch event.event {
    case "committed":
      let count = Int(event.body) ?? 1
      return ("git-commit-horizontal", BQ.fg2, count == 1 ? String(localized: "added 1 commit") : String(localized: "added \(count) commits"))
    case "approved": return ("circle-check", BQ.ok, String(localized: "approved"))
    case "changes_requested": return ("file-diff", BQ.bad, String(localized: "requested changes"))
    case "review_requested": return ("eye", BQ.fg2, Self.requested(reviewers))
    case "merged": return ("git-merge", BQ.merged, String(localized: "merged into \(base)"))
    case "closed": return ("git-pull-request-closed", BQ.bad, String(localized: "closed this"))
    case "reopened": return ("git-pull-request", BQ.ok, String(localized: "reopened this"))
    case "commented": return ("message-square", BQ.fg2, String(localized: "reviewed"))
    default: return ("message-square", BQ.fg2, event.body.isEmpty ? String(localized: "updated this") : event.body)
    }
  }
}

/// GitHub's reactions under a comment: a chip per emoji with its count, yours tinted, and a button for a new one. A tap adds
/// or takes back yours with this iPhone's sign-in; the chip changes at once and changes back if GitHub refuses.
struct ReactionRow: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  let subject: String
  let reactions: [HostingReaction]
  let request: PullRequestSummary
  @State private var shown: [HostingReaction]?
  @State private var picking = false

  static let emoji = ["THUMBS_UP": "👍", "THUMBS_DOWN": "👎", "LAUGH": "😄", "HOORAY": "🎉", "CONFUSED": "😕", "HEART": "❤️", "ROCKET": "🚀", "EYES": "👀"]

  var body: some View {
    FlowRow(spacing: 6, lineSpacing: 6) {
      Button { picking = true } label: {
        DesignIcon("smile-plus", size: 17).foregroundStyle(BQ.fg2).frame(width: 38, height: 30).background(BQ.pill, in: Capsule())
      }
      .buttonStyle(.plain)
      .accessibilityLabel("Add a reaction")
      .popover(isPresented: $picking) {
        HStack(spacing: 2) {
          ForEach(GitHubClient.reactionNames, id: \.self) { name in
            Button { picking = false; toggle(name) } label: { Text(Self.emoji[name] ?? "").font(.system(size: 26)).frame(width: 40, height: 44) }
              .buttonStyle(.plain)
          }
        }
        .padding(.horizontal, 8)
        .presentationCompactAdaptation(.popover)
      }
      ForEach(shown ?? reactions, id: \.content) { reaction in
        Button { toggle(reaction.content) } label: {
          HStack(spacing: 4) {
            Text(Self.emoji[reaction.content] ?? "")
            Text(verbatim: "\(reaction.count)").monospacedDigit().foregroundStyle(reaction.mine ? BQ.brandText : BQ.fg2)
          }
          .bqFont(14, 19, relativeTo: .subheadline).padding(.horizontal, 10).frame(minHeight: 30)
          .background(reaction.mine ? BQ.brandTint : BQ.pill, in: Capsule())
          .overlay { Capsule().strokeBorder(reaction.mine ? BQ.brandText : .clear, lineWidth: 1) }
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(Self.emoji[reaction.content] ?? "") \(reaction.count)\(reaction.mine ? ", yours" : "")")
      }
    }
  }

  private func toggle(_ content: String) {
    if store.isPreview {
      overlays.show(toast: String(localized: "Sample data · nothing was sent"))
      return
    }
    let before = shown
    var list = shown ?? reactions
    let add = list.first { $0.content == content }?.mine != true
    if let index = list.firstIndex(where: { $0.content == content }) {
      let count = list[index].count + (add ? 1 : -1)
      if count > 0 {
        list[index] = HostingReaction(content: content, count: count, mine: add)
      } else {
        list.remove(at: index)
      }
    } else {
      list.append(HostingReaction(content: content, count: 1, mine: true))
    }
    shown = list.sorted { (GitHubClient.reactionNames.firstIndex(of: $0.content) ?? 8) < (GitHubClient.reactionNames.firstIndex(of: $1.content) ?? 8) }
    Task {
      if let failure = await sync.react(subject, content: content, add: add, workspaceID: request.workspaceID, macID: request.macID) {
        shown = before
        overlays.show(toast: failure)
      }
    }
  }
}

/// The private review on the Mac: running, waiting to be delivered, or its findings for the version it read.
struct PrivateReviewCard: View {
  @Environment(CompanionSyncService.self) private var sync
  let request: PullRequestSummary
  let head: String
  let read: ReadData?
  let mac: MacBadge
  /// The changed files, so a finding's short file name gains its folder when two share it.
  var paths: [String] = []

  var body: some View {
    let review: ReadPRReview? = if case let .pullRequestReview(value) = read {
      value
    } else {
      nil
    }
    let pending = sync.outbox.visibleEntries.filter { entry in
      guard entry.request.destinationMacID == request.macID, case let .startReview(target, _) = entry.request.operation else { return false }
      return target.number == Int64(request.number) && ![.accepted, .completed].contains(entry.state())
    }.last
    if review?.review != nil || pending != nil {
      VStack(alignment: .leading, spacing: 10) {
        HStack(spacing: 8) {
          DesignIcon("sparkles", size: 17).foregroundStyle(BQ.brandText)
          Text("Private review").bqFont(17, 22, weight: .semibold, relativeTo: .headline).frame(maxWidth: .infinity, alignment: .leading)
          if let review, review.review?.active == false {
            Text(review.listed.count == 1 ? String(localized: "1 finding") : String(localized: "\(review.listed.count) findings"))
              .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
          }
        }
        if let summary = review?.review, !summary.active {
          let findings = review?.listed ?? []
          let named = paths + findings.compactMap(\.path)
          ForEach(findings, id: \.id) { finding in
            VStack(alignment: .leading, spacing: 5) {
              HStack(spacing: 8) {
                let severity = (finding.severity ?? "Low").capitalized
                Text(severity).bqFont(12, 16, weight: .bold, relativeTo: .caption)
                  .foregroundStyle(severity == "Low" ? BQ.fg2 : severity == "High" ? BQ.bad : BQ.warn)
                  .padding(.horizontal, 8).padding(.vertical, 1)
                  .background(severity == "Low" ? BQ.pill : severity == "High" ? BQ.badTint : BQ.warnTint, in: Capsule())
                Text(finding.title).bqFont(15, 20, weight: .medium, relativeTo: .subheadline)
              }
              if let path = finding.path {
                Text(PullRequestScreen.place(path, line: finding.startLine, among: named)).bqFont(12.5, 17, mono: true, relativeTo: .caption).foregroundStyle(BQ.fg2)
                  .accessibilityLabel(finding.startLine.map { "\(path):\($0)" } ?? path)
              }
              if let code = finding.code {
                // The drawn code box: one line of the code it is about, wrapping rather than scrolling.
                Text(verbatim: code).bqFont(12.5, 17, mono: true, relativeTo: .caption).foregroundStyle(BQ.fg)
                  .padding(.horizontal, 8).padding(.vertical, 5).frame(maxWidth: .infinity, alignment: .leading)
                  .background(BQ.page, in: RoundedRectangle(cornerRadius: 6))
                  .overlay { RoundedRectangle(cornerRadius: 6).strokeBorder(BQ.line, lineWidth: 1) }
              }
              if !finding.body.isEmpty {
                Text(finding.body).bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg).lineLimit(2)
              }
            }
            .padding(.horizontal, 12).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading)
            .background(BQ.raised, in: RoundedRectangle(cornerRadius: 12))
          }
          let observed = summary.observedHead.map { String($0.prefix(7)) } ?? ""
          Text(summary.observedHead == head ? String(localized: "Reviewed \(observed)") : String(localized: "Reviewed \(observed) · newer commit not covered"))
            .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
        } else if review?.review?.active == true {
          HStack(spacing: 8) {
            Spinner(size: 16).foregroundStyle(BQ.info)
            Text("Reviewing on \(mac.name)")
          }
          .bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
        } else if let pending {
          HStack { Delivery.of(pending, mac: mac).chip; Spacer() }
        }
      }
      .foregroundStyle(BQ.fg)
      .padding(14)
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(BQ.line, lineWidth: 1) }
    }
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
      Text(title).bqFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(BQ.fg)
      Text(verbatim: "\(request.repository) #\(request.number) · \(detail.title)").bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      VStack(spacing: 0) {
        ForEach(facts, id: \.0) { label, value in
          HStack(alignment: .firstTextBaseline, spacing: 10) {
            Text(label).foregroundStyle(BQ.fg2).frame(width: 72, alignment: .leading)
            Text(value).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
          }
          .bqFont(15, 20, relativeTo: .subheadline)
          .padding(.horizontal, 14).padding(.vertical, 10)
          .overlay(alignment: .bottom) { Rectangle().fill(BQ.sep).frame(height: 0.5) }
        }
      }
      .clipShape(RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
      if act == .privateReview, !commits.isEmpty {
        picker
      }
      if act == .updateBranch, github {
        // As GitHub's Update branch: a merge by default, or a rebase.
        HStack(spacing: 6) {
          ForEach([false, true], id: \.self) { choice in
            let on = rebase == choice
            Button { rebase = choice } label: {
              Text(choice ? "Rebase" : "Merge").bqFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(on ? BQ.inverse : BQ.fg)
                .padding(.horizontal, 13).frame(minHeight: 34).background(on ? BQ.fg : BQ.pill, in: Capsule())
            }
            .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
          }
        }
      }
      Button { run(selectedCommits, rebase || !github) } label: {
        Text(button).bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(act == .privateReview ? BQ.inverse : .white)
          .frame(maxWidth: .infinity, minHeight: 52).background(buttonColor, in: Capsule())
      }
      .buttonStyle(.plain)
      Button { overlays.dismiss() } label: {
        Text("Cancel").bqFont(17, 22, relativeTo: .headline).foregroundStyle(BQ.brandText).frame(maxWidth: .infinity, minHeight: 44)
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
    case .merge: String(localized: "Merge #\(request.number)?")
    case .close: String(localized: "Close #\(request.number)?")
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
    act == .privateReview ? BQ.fg : act == .close || act == .deleteBranch ? BQ.bad : BQ.brand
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
        Text("COMMITS").bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.fg2).kerning(0.3)
        Spacer()
        let all = range == nil && anchor == nil
        Button {
          range = nil
          anchor = nil
        } label: {
          Text("All \(commits.count)").bqFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(all ? BQ.inverse : BQ.fg)
            .padding(.horizontal, 13).frame(minHeight: 34).background(all ? BQ.fg : BQ.pill, in: Capsule())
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
                  Rectangle().fill(on && index > chosen.lowerBound ? BQ.brand : .clear).frame(width: 2)
                  Rectangle().fill(on && index < chosen.upperBound ? BQ.brand : .clear).frame(width: 2)
                }
                .padding(.vertical, -8)
                if on {
                  DesignIcon("check", size: 14).foregroundStyle(.white).frame(width: 22, height: 22).background(BQ.brand, in: Circle())
                } else {
                  Circle().strokeBorder(BQ.fg3, lineWidth: 1.5).background(BQ.surface, in: Circle()).frame(width: 22, height: 22)
                }
              }
              .frame(width: 24)
              VStack(alignment: .leading, spacing: 2) {
                Text(commit.title).bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg)
                Text([String(commit.sha.prefix(7)), commit.author, commit.at.map { Feed.age($0) }].compactMap(\.self).joined(separator: " · "))
                  .bqFont(12.5, 17, relativeTo: .caption).foregroundStyle(BQ.fg2)
              }
              .frame(maxWidth: .infinity, alignment: .leading)
              if let seen, index > seen {
                Text("New").bqFont(12, 16, weight: .bold, relativeTo: .caption).foregroundStyle(BQ.warn)
                  .padding(.horizontal, 8).padding(.vertical, 1).background(BQ.warnTint, in: Capsule())
              }
            }
            .padding(.leading, 12).padding(.trailing, 14).padding(.vertical, 8).frame(minHeight: 56)
            .background(on ? BQ.brandTint : BQ.surface)
            .overlay(alignment: .bottom) { Rectangle().fill(BQ.sep).frame(height: 0.5) }
            .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .accessibilityLabel("\(commit.title), \(String(commit.sha.prefix(7)))")
          .accessibilityAddTraits(on ? .isSelected : [])
        }
      }
      .clipShape(RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
      Text(hint(chosen)).bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(anchor == nil ? BQ.fg2 : BQ.brandText)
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
