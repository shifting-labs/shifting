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
import Foundation
import ShiftingSync

/// Pull requests the iPhone reads itself from GitHub or GitLab with its own sign-in, in the display types the screens
/// already use. The Mac's catalog supplies only the repository's binding; pull requests are keyed by Mac, workspace,
/// and number, and none of these reads is sent to a Mac.
enum HostedPullRequests {
  static let pageSize = 30
  /// Closed and merged pull requests stay listed this long after they end, as on the Mac.
  static let endedRetention: TimeInterval = 30 * 86400

  struct Repository {
    let workspace: ReadWorkspace
    let accountID: Int64
    let repositoryID: Int64
  }

  struct Answer {
    let data: ReadData
    let next: String?
    var patches: [String: String?] = [:]
  }

  static func isHosted(_ query: ReadQuery) -> Bool {
    workspaceID(query) != nil
  }

  static func workspaceID(_ query: ReadQuery) -> String? {
    switch query {
    case let .pullRequests(workspaceID, _, _), let .pullRequest(workspaceID, _), let .pullRequestDiscussion(workspaceID, _, _, _, _),
         let .pullRequestFiles(workspaceID, _, _, _, _), let .pullRequestPatch(workspaceID, _, _, _): workspaceID
    default: nil
    }
  }

  /// How a Cloud host names a repository it may not watch, such as a Mac's: GitHub.com only.
  static func named(_ workspace: ReadWorkspace) -> String? {
    guard workspace.provider == HostingAccount.Provider.github.rawValue, ["", "github.com"].contains(workspace.serverHost.lowercased()) else { return nil }
    return PhoneRepository(provider: .github, serverHost: "github.com", name: workspace.repository)?.workspaceID
  }

  /// The same read for another workspace ID.
  static func query(_ query: ReadQuery, workspaceID id: String) -> ReadQuery {
    switch query {
    case let .pullRequests(_, page, size): .pullRequests(workspaceID: id, page: page, pageSize: size)
    case let .pullRequest(_, number): .pullRequest(workspaceID: id, number: number)
    case let .pullRequestDiscussion(_, number, head, page, size): .pullRequestDiscussion(workspaceID: id, number: number, expectedHead: head, page: page, pageSize: size)
    case let .pullRequestFiles(_, number, head, page, size): .pullRequestFiles(workspaceID: id, number: number, expectedHead: head, page: page, pageSize: size)
    case let .pullRequestPatch(_, number, head, path): .pullRequestPatch(workspaceID: id, number: number, expectedHead: head, path: path)
    default: query
    }
  }

  /// A Cloud host's answer about a repository it reads by name, labeled as this iPhone labels its own read of `workspace`, so the page
  /// shows and acts on it as on that one. The host's own account stays in its answer, which a change goes back to.
  static func relabel(_ data: ReadData, as workspace: ReadWorkspace) -> ReadData {
    func label<T>(_ value: T, _ path: WritableKeyPath<T, String>, _ account: WritableKeyPath<T, Int64>, _ repository: WritableKeyPath<T, Int64>) -> T {
      var value = value
      value[keyPath: path] = workspace.id
      value[keyPath: account] = workspace.hostingAccountID ?? value[keyPath: account]
      value[keyPath: repository] = workspace.hostingRepositoryID ?? value[keyPath: repository]
      return value
    }
    switch data {
    case let .pullRequests(value):
      var list = label(value, \.workspaceID, \.hostingAccountID, \.hostingRepositoryID)
      (list.provider, list.serverHost) = (workspace.provider, workspace.serverHost)
      return .pullRequests(list)
    case let .pullRequest(value):
      var detail = label(value, \.workspaceID, \.hostingAccountID, \.hostingRepositoryID)
      (detail.provider, detail.serverHost) = (workspace.provider, workspace.serverHost)
      detail.linkedTask = detail.linkedTask.map { label($0, \.workspaceID, \.hostingAccountID, \.hostingRepositoryID) }
      return .pullRequest(detail)
    case let .pullRequestDiscussion(value): return .pullRequestDiscussion(label(value, \.workspaceID, \.hostingAccountID, \.hostingRepositoryID))
    case let .pullRequestFiles(value): return .pullRequestFiles(label(value, \.workspaceID, \.hostingAccountID, \.hostingRepositoryID))
    case let .pullRequestPatch(value): return .pullRequestPatch(label(value, \.workspaceID, \.hostingAccountID, \.hostingRepositoryID))
    default: return data
    }
  }

  /// The revision a section belongs to, which patches and files share.
  private static func revisionKey(macID: UUID, workspaceID: String, number: Int, head: String) -> String {
    "\(macID.uuidString)/\(workspaceID)/\(number)/\(head)"
  }

  static func patchKey(_ query: ReadQuery, macID: UUID) -> String? {
    switch query {
    case let .pullRequestFiles(workspaceID, number, head, _, _), let .pullRequestPatch(workspaceID, number, head, _):
      revisionKey(macID: macID, workspaceID: workspaceID, number: number, head: head)
    default: nil
    }
  }

  /// The page's own position, so a later page can resume from the cursor its previous page returned.
  static func cursorKey(_ query: ReadQuery, macID: UUID) -> String? {
    switch query {
    case let .pullRequests(workspaceID, page, _): "\(macID.uuidString)/\(workspaceID)/list/\(page)"
    case let .pullRequestDiscussion(workspaceID, number, head, page, _): "\(revisionKey(macID: macID, workspaceID: workspaceID, number: number, head: head))/discussion/\(page)"
    case let .pullRequestFiles(workspaceID, number, head, page, _): "\(revisionKey(macID: macID, workspaceID: workspaceID, number: number, head: head))/files/\(page)"
    default: nil
    }
  }

  static func nextCursorKey(_ query: ReadQuery, macID: UUID) -> String? {
    switch query {
    case let .pullRequests(workspaceID, page, size): cursorKey(.pullRequests(workspaceID: workspaceID, page: page + 1, pageSize: size), macID: macID)
    case let .pullRequestDiscussion(workspaceID, number, head, page, size):
      cursorKey(.pullRequestDiscussion(workspaceID: workspaceID, number: number, expectedHead: head, page: page + 1, pageSize: size), macID: macID)
    case let .pullRequestFiles(workspaceID, number, head, page, size):
      cursorKey(.pullRequestFiles(workspaceID: workspaceID, number: number, expectedHead: head, page: page + 1, pageSize: size), macID: macID)
    default: nil
    }
  }

  /// `cursor` resumes a later page; `patches` are the file diffs already loaded for this pull request.
  static func read(_ query: ReadQuery, client: any HostingClient, repository: Repository, cursor: String?, patches: [String: String?]?,
                   tasks: [TaskSummary], macID: UUID, now: Date) async throws -> Answer
  {
    let name = repository.workspace.repository
    func checkHead(_ head: String, _ number: Int) async throws {
      guard try await client.pullRequestHead(repository: name, number: number) == head else { throw HostingClientError.headChanged }
    }
    switch query {
    case let .pullRequests(_, page, _):
      guard page == 1 || cursor != nil else { throw HostingClientError.invalidResponse }
      let result = try await client.pullRequests(repository: name, after: cursor)
      return Answer(data: .pullRequests(list(result, repository: repository, page: page, now: now)), next: result.next)
    case let .pullRequest(_, number):
      let result = try await client.pullRequest(repository: name, number: number)
      return Answer(data: .pullRequest(detail(result, repository: repository, tasks: tasks, macID: macID, now: now)), next: nil)
    case let .pullRequestDiscussion(_, number, head, page, _):
      guard page == 1 || cursor != nil else { throw HostingClientError.invalidResponse }
      let result = try await client.timeline(repository: name, number: number, after: cursor)
      return Answer(data: .pullRequestDiscussion(discussion(result, repository: repository, number: number, head: head, page: page, now: now)), next: result.next)
    case let .pullRequestFiles(_, number, head, page, _):
      guard page == 1 || cursor != nil else { throw HostingClientError.invalidResponse }
      // The hosts' file-list endpoints follow the live PR rather than accepting a head commit.
      try await checkHead(head, number)
      let result = try await client.files(repository: name, number: number, after: cursor)
      try await checkHead(head, number)
      return Answer(data: .pullRequestFiles(files(result, repository: repository, number: number, head: head, page: page, now: now)), next: result.next,
                    patches: Dictionary(result.files.map { ($0.path, $0.patch) }, uniquingKeysWith: { first, _ in first }))
    case let .pullRequestPatch(_, number, head, path):
      try await checkHead(head, number)
      var known = patches ?? [:]
      if let cached = known[path] {
        return Answer(data: .pullRequestPatch(patch(.some(cached), path: path, repository: repository, number: number, head: head, now: now)), next: nil)
      }
      var after: String?
      // A patch comes from the changed-files pages; read them only until the file appears.
      for _ in 0 ..< 10 where known[path] == nil {
        let result = try await client.files(repository: name, number: number, after: after)
        result.files.forEach { known[$0.path] = $0.patch }
        guard let next = result.next else { break }
        after = next
      }
      try await checkHead(head, number)
      return Answer(data: .pullRequestPatch(patch(known[path], path: path, repository: repository, number: number, head: head, now: now)), next: nil, patches: known)
    default:
      throw HostingClientError.invalidResponse
    }
  }

  /// `retaining` drops ended pull requests past their retention, as the Mac's lists do; a search shows every match.
  static func list(_ page: HostingPullRequestPage, repository: Repository, page number: Int, now: Date, retaining: Bool = true) -> ReadPullRequests {
    let rows = page.pullRequests.compactMap { pullRequest -> ReadPullRequest? in
      let expires = ended(pullRequest)
      guard !retaining || expires.map({ $0 > now }) ?? true else { return nil }
      let (title, shortened) = bounded(pullRequest.title, 2000)
      let origin = pullRequest.viewerRequested ? "REVIEW_REQUESTED" : pullRequest.author.caseInsensitiveCompare(page.viewer) == .orderedSame ? "AUTHORED" : "OTHER"
      return ReadPullRequest(id: Int64(pullRequest.number), number: pullRequest.number, repository: repository.workspace.repository, title: title,
                             author: pullRequest.author, state: pullRequest.state.rawValue, draft: pullRequest.draft, updatedAt: millis(pullRequest.updatedAt),
                             expiresAt: expires.map(millis), origin: origin, requestedReviewers: Array(pullRequest.requestedReviewers.prefix(200)),
                             reviewRequester: pullRequest.reviewRequester, ciStatus: pullRequest.checks.map(checksLabel), expectedHead: pullRequest.headSHA.isEmpty ? nil : pullRequest.headSHA,
                             truncated: shortened, checks: pullRequest.checkCounts, comments: pullRequest.comments,
                             labels: pullRequest.labels.prefix(20).map { bounded($0, 200).0 }, reviewDecision: pullRequest.reviewDecision.map { String($0.prefix(32)) })
    }
    return ReadPullRequests(version: 1, generatedAt: millis(now), workspaceID: repository.workspace.id, hostingAccountID: repository.accountID,
                            hostingRepositoryID: repository.repositoryID, provider: repository.workspace.provider, serverHost: repository.workspace.serverHost,
                            lastMetadataSyncAt: repository.workspace.lastMetadataSyncAt, page: number, pageSize: max(pageSize, rows.count), pullRequests: rows,
                            hasNext: page.next != nil, truncated: rows.contains(where: \.truncated))
  }

  /// A search page's rows as the list shows them, each joined to its watched repository on this Mac; a row from a repository
  /// this Mac doesn't watch is left out.
  static func summaries(_ page: HostingSearchPage, repositories: [Repository], macID: UUID, now: Date) -> [PullRequestSummary] {
    let byName = Dictionary(repositories.map { ($0.workspace.repository.lowercased(), $0) }) { first, _ in first }
    return Dictionary(grouping: page.pullRequests) { $0.repository.lowercased() }.flatMap { name, found -> [PullRequestSummary] in
      guard let repository = byName[name] else { return [] }
      let rows = HostingPullRequestPage(viewer: page.viewer, pullRequests: found.map(\.pullRequest), next: nil)
      return list(rows, repository: repository, page: 1, now: now, retaining: false).summaries(macID: macID)
    }
  }

  static func detail(_ detail: HostingPullRequestDetail, repository: Repository, tasks: [TaskSummary], macID: UUID, now: Date) -> ReadPullRequestDetail {
    let pullRequest = detail.pullRequest
    let (title, shortTitle) = bounded(pullRequest.title, 2000)
    let (body, shortBody) = bounded(detail.body, 16 * 1024)
    let checks = detail.checks.prefix(100).map {
      ReadCheck(id: $0.job, name: bounded($0.name, 1000).0, status: $0.status, conclusion: $0.conclusion, startedAt: $0.startedAt.map(millis), completedAt: $0.completedAt.map(millis))
    }
    // The Mac's status names the pull request each task opened; that task is linked here, not the pull request's review.
    let task = tasks.first {
      $0.macID == macID && $0.workspaceID == repository.workspace.id && $0.pullRequestNumber == pullRequest.number && $0.kind != .review
    }
    let link = task.map {
      ReadPullRequestTaskLink(workspaceID: repository.workspace.id, hostingAccountID: repository.accountID, hostingRepositoryID: repository.repositoryID,
                              number: pullRequest.number, taskID: $0.id, title: bounded($0.title, 2000).0,
                              state: $0.status == .failed ? "FAILED" : [.completed, .stopped].contains($0.status) ? "COMPLETED" : "OPEN")
    }
    let fetched = millis(now)
    return ReadPullRequestDetail(version: 1, generatedAt: fetched, workspaceID: repository.workspace.id, hostingAccountID: repository.accountID,
                                 hostingRepositoryID: repository.repositoryID, provider: repository.workspace.provider, serverHost: repository.workspace.serverHost,
                                 id: Int64(pullRequest.number), number: pullRequest.number, title: title, author: pullRequest.author,
                                 state: pullRequest.state.rawValue, draft: pullRequest.draft, body: body, expectedHead: pullRequest.headSHA.isEmpty ? nil : pullRequest.headSHA,
                                 requestedReviewers: Array(pullRequest.requestedReviewers.prefix(200)), requestedReviewersComplete: pullRequest.requestedReviewers.count <= 200,
                                 viewerCanWrite: pullRequest.headSHA.isEmpty ? nil : detail.viewerCanWrite, validatedAt: fetched, permissionsValidatedAt: fetched,
                                 checksValidatedAt: fetched, checks: Array(checks), checksComplete: detail.checks.count <= 100, stale: false,
                                 truncated: shortTitle || shortBody, headRef: bounded(detail.headRef, 1000).0, baseRef: bounded(detail.baseRef, 1000).0,
                                 linkedTask: link, privateReview: nil, linksComplete: true, cardExpiresAt: ended(pullRequest).map(millis), facts: detail.facts,
                                 reviewRequester: pullRequest.reviewRequester)
  }

  static func discussion(_ page: HostingTimelinePage, repository: Repository, number: Int, head: String, page index: Int, now: Date) -> ReadPRDiscussion {
    let events = page.events.enumerated().map { offset, event in
      let (body, shortened) = bounded(event.body, 16 * 1024)
      let thread = event.thread.map(readThread)
      // Hosts name events with strings; a stable number per page position is enough for display.
      return ReadPREvent(id: Int64((index - 1) * 1000 + offset + 1), event: event.event, actor: event.actor, at: event.at.map(millis), body: body,
                         thread: thread, truncated: shortened, subject: event.subject, reactions: Array(event.reactions.prefix(8)), review: event.review,
                         association: event.association.map { String($0.prefix(32)) }, bot: event.bot ? true : nil,
                         url: event.url.flatMap { $0.count <= 2048 ? $0 : nil })
    }
    // Every page reads the threads; the first keeps them, for the files' diffs.
    return ReadPRDiscussion(version: 1, generatedAt: millis(now), workspaceID: repository.workspace.id, hostingAccountID: repository.accountID,
                            hostingRepositoryID: repository.repositoryID, number: number, expectedHead: head, validatedAt: millis(now), stale: false,
                            page: index, pageSize: pageSize, events: events, hasNext: page.next != nil, truncated: events.contains(where: \.truncated),
                            threads: index == 1 ? page.threads.prefix(100).map(readThread) : nil)
  }

  private static func readThread(_ thread: HostingThread) -> ReadPRThread {
    ReadPRThread(path: bounded(thread.path, 2048).0, line: thread.line, side: thread.side, resolved: thread.resolved, outdated: thread.outdated,
                 comments: thread.comments.prefix(50).map {
                   let (text, cut) = bounded($0.body, 16 * 1024)
                   return ReadPRComment(id: nil, actor: $0.actor, at: $0.at.map(millis), body: text, truncated: cut, bot: $0.bot ? true : nil)
                 }, truncated: thread.comments.count > 50,
                 // A cut hunk would lose the lines the comment is on, which come last.
                 hunk: thread.hunk.flatMap { bounded($0, 64 * 1024).1 ? nil : $0 },
                 id: thread.id.flatMap { $0.utf8.count <= 256 ? $0 : nil }, canResolve: thread.canResolve, originalLine: thread.originalLine,
                 originalStartLine: thread.originalStartLine)
  }

  static func files(_ page: HostingFilePage, repository: Repository, number: Int, head: String, page index: Int, now: Date) -> ReadPRFiles {
    ReadPRFiles(version: 1, generatedAt: millis(now), workspaceID: repository.workspace.id, hostingAccountID: repository.accountID,
                hostingRepositoryID: repository.repositoryID, number: number, expectedHead: head, validatedAt: millis(now), stale: false, page: index,
                pageSize: pageSize, files: page.files.map {
                  ReadPRFile(path: $0.path, status: $0.status, additions: $0.additions, deletions: $0.deletions, patchAvailable: $0.patch != nil, viewed: $0.viewed)
                },
                hasNext: page.next != nil, truncated: false)
  }

  static func patch(_ text: String??, path: String, repository: Repository, number: Int, head: String, now: Date) -> ReadPRPatch {
    let found = text.flatMap(\.self)
    let (patch, shortened) = found.map { bounded($0, 64 * 1024) } ?? (nil, false)
    return ReadPRPatch(version: 1, generatedAt: millis(now), workspaceID: repository.workspace.id, hostingAccountID: repository.accountID,
                       hostingRepositoryID: repository.repositoryID, number: number, expectedHead: head, validatedAt: millis(now), stale: false, path: path,
                       patch: patch, unavailableReason: patch == nil ? (text == nil ? "This file is not in the pull request's changed files." : "The server leaves this file's diff out, such as for a large or binary file.") : nil,
                       truncated: shortened)
  }

  private static func ended(_ pullRequest: HostingPullRequest) -> Date? {
    pullRequest.state == .open ? nil : (pullRequest.endedAt ?? pullRequest.updatedAt).addingTimeInterval(endedRetention)
  }

  private static func checksLabel(_ summary: HostingCheckSummary) -> String {
    switch summary {
    case .passing: "Checks passing"
    case .failing: "Checks failing"
    case .pending: "Checks running"
    }
  }

  private static func bounded(_ text: String, _ limit: Int) -> (String, Bool) {
    guard text.utf8.count > limit else { return (text, false) }
    var end = text.utf8.index(text.utf8.startIndex, offsetBy: limit)
    while !text.isEmpty, String(text.utf8[..<end]) == nil {
      end = text.utf8.index(before: end)
    }
    return (String(text.utf8[..<end]) ?? "", true)
  }

  private static func millis(_ date: Date) -> Int64 {
    Int64((date.timeIntervalSince1970 * 1000).rounded())
  }
}

/// One host request of a pull request or issue list: a sign-in's client and the watched repositories on one Mac it searches.
struct HostSource {
  let client: any HostingClient
  let macID: UUID
  var repositories: [HostedPullRequests.Repository]

  /// GitLab searches one project at a time; GitHub's query holds about 250 characters, so its repositories go in batches that
  /// leave room for the filters and the words typed.
  func split() -> [Self] {
    guard repositories.first?.workspace.provider == "GITHUB" else {
      return repositories.map { Self(client: client, macID: macID, repositories: [$0]) }
    }
    var batches: [[HostedPullRequests.Repository]] = [[]]
    var length = 0
    for repository in repositories {
      let added = repository.workspace.repository.count + 6
      if length + added > 150, !batches[batches.count - 1].isEmpty {
        batches.append([])
        length = 0
      }
      batches[batches.count - 1].append(repository)
      length += added
    }
    return batches.map { Self(client: client, macID: macID, repositories: $0) }
  }
}

/// A repository no Mac lists, which this iPhone reads on its host with its own sign-in. Its pages carry it as their workspace ID,
/// `phone|PROVIDER|host|owner/name`, so they open without any Mac's list. That ID never goes to a Mac: what only a Mac has stays off
/// its pages, and `CompanionSyncService` refuses to send a read or request that names it.
struct PhoneRepository: Hashable {
  let provider: HostingAccount.Provider
  /// As `HostingAccount.serverHost` has it: lowercased, with its port when it has one.
  let serverHost: String
  let name: String

  init?(provider: HostingAccount.Provider, serverHost: String, name: String) {
    guard HostingAccount.host(serverHost) == serverHost, Self.isName(name, provider) else { return nil }
    self.provider = provider
    self.serverHost = serverHost
    self.name = name
  }

  init?(workspaceID: String) {
    let parts = workspaceID.split(separator: "|", maxSplits: 3, omittingEmptySubsequences: false).map(String.init)
    guard parts.count == 4, parts[0] == "phone", let provider = HostingAccount.Provider(rawValue: parts[1]) else { return nil }
    self.init(provider: provider, serverHost: parts[2], name: parts[3])
  }

  var workspaceID: String {
    "phone|\(provider.rawValue)|\(serverHost)|\(name)"
  }

  /// As a Mac's list would name it, with 0 for the account and repository only a Mac has.
  var workspace: ReadWorkspace {
    ReadWorkspace(id: workspaceID, name: name, repository: name, watched: false, hostingAccountID: 0, hostingRepositoryID: 0, provider: provider.rawValue,
                  serverHost: serverHost, lastMetadataSyncAt: nil)
  }

  /// The pull request or issue a link is, when it is on exactly `account`'s host, port included, as `ItemLink` reads it.
  static func page(_ url: URL, on account: HostingAccount) -> (repository: PhoneRepository, link: ItemLink)? {
    guard let link = ItemLink(url, provider: account.provider), link.host == account.serverHost,
          let repository = Self(provider: account.provider, serverHost: account.serverHost, name: link.repository) else { return nil }
    return (repository, link)
  }

  static func number(_ text: String) -> Int? {
    guard (1 ... 9).contains(text.count), text.first != "0", text.allSatisfy({ $0.isASCII && $0.isNumber }) else { return nil }
    return Int(text)
  }

  /// owner/name on GitHub, group/name or deeper on GitLab: ASCII letters, digits, dots, dashes and underscores, never `.`, `..` or `-`.
  private static func isName(_ name: String, _ provider: HostingAccount.Provider) -> Bool {
    let segments = name.split(separator: "/", omittingEmptySubsequences: false)
    guard name.utf8.count <= 256, provider == .github ? segments.count == 2 : (2 ... 20).contains(segments.count) else { return false }
    return segments.allSatisfy { segment in
      !segment.isEmpty && ![".", "..", "-"].contains(segment) && segment.allSatisfy { $0.isASCII && ($0.isLetter || $0.isNumber || "._-".contains($0)) }
    }
  }
}

/// A tapped link to a pull request or issue in the shape `provider` gives it: `/owner/name/pull/12` or `/issues/12` on GitHub,
/// `/group/name/-/merge_requests/12` or `/-/issues/12` on GitLab, with any tab after the number and any trailing slash, query or
/// fragment. Nothing is read from the link: its host only picks a repository a Mac lists, or one on the host of this iPhone's sign-in.
struct ItemLink: Equatable {
  /// Lowercased, with the port the link names.
  let host: String
  let repository: String
  let number: Int
  let pullRequest: Bool
  /// Files for `/files` (GitLab's `/diffs`), Checks for `/checks` (`/pipelines`); nil for the page itself or another tab.
  let tab: PullRequestScreen.Tab?

  init?(_ url: URL, provider: HostingAccount.Provider) {
    guard let parts = URLComponents(url: url, resolvingAgainstBaseURL: false), ["http", "https"].contains(parts.scheme?.lowercased()),
          let host = parts.host?.lowercased(), !host.isEmpty, parts.user == nil, parts.password == nil else { return nil }
    var path = parts.percentEncodedPath.split(separator: "/", omittingEmptySubsequences: false).map(String.init)
    guard path.first == "" else { return nil }
    path.removeFirst()
    if path.last == "" {
      path.removeLast()
    }
    // The kind's place: after owner/name on GitHub, after the `-` that ends the repository's path on GitLab.
    let at = provider == .github ? 2 : (path.firstIndex(of: "-") ?? 0) + 1
    let kinds = provider == .github ? ["pull", "issues"] : ["merge_requests", "issues"]
    guard at >= (provider == .github ? 2 : 3), path.count > at + 1, let kind = kinds.firstIndex(of: path[at]), let number = PhoneRepository.number(path[at + 1])
    else { return nil }
    self.host = parts.port.map { "\(host):\($0)" } ?? host
    repository = path[..<(provider == .github ? at : at - 1)].joined(separator: "/")
    self.number = number
    pullRequest = kind == 0
    tab = switch pullRequest ? path.dropFirst(at + 2).first : nil {
    case "files", "diffs": .files
    case "checks", "pipelines": .checks
    default: nil
    }
  }
}

extension ReadQuery {
  /// The Mac workspace a read names, if any.
  var workspaceID: String? {
    switch self {
    case .catalog, .conversations, .assistantHome, .messages, .jiraTicket, .openTasks, .usage, .repositorySearch, .repositoryPreview, .repositories, .workLinkCandidates, .workDraft,
         .jiraSites, .jiraIssueTypes, .pullRequestSearch, .issueSearch, .issue, .pullRequestCommits, .checkJob, .codeLines: nil
    case let .pullRequests(id, _, _), let .pullRequest(id, _), let .workItems(id), let .workItem(id, _), let .taskResults(id), let .task(id, _),
         let .taskTurns(id, _, _), let .taskStep(id, _, _, _), let .taskTurnFile(id, _, _, _), let .pullRequestDiscussion(id, _, _, _, _),
         let .pullRequestFiles(id, _, _, _, _), let .pullRequestPatch(id, _, _, _), let .pullRequestReview(id, _, _, _, _): id
    }
  }
}

extension RemoteOperation {
  /// The Mac workspaces a request names.
  var workspaceIDs: [String] {
    switch self {
    case let .startTask(id, _), let .startWorkItem(id, _, _, _, _), let .continueTask(id, _, _, _), let .openTask(id, _), let .queueTask(id, _, _, _),
         let .sendQueuedNow(id, _, _, _), let .removeQueued(id, _, _), let .removeRepository(id, _),
         let .linkWorkItem(id, _, _, _, _, _), let .setWorkItemCloseRule(id, _, _, _, _, _), let .answerWorkItemClose(id, _, _),
         let .createWork(_, id, _, _, _, _), let .changeIssue(id, _, _): [id]
    case let .startReview(target, _), let .findingAction(target, _, _, _, _, _, _), let .submitReview(target, _, _, _), let .changePullRequest(target, _): [target.workspaceID]
    case let .assistantMessage(_, _, context): context.observedPullRequests.map(\.workspaceID)
    case .stop, .steer, .replyToDecision, .homeAction, .shareSignIn, .addRepository, .draftWork, .chooseFlow: []
    }
  }
}
