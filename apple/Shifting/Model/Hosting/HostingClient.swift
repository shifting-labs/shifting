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

/// Pull-request data read by this iPhone from GitHub or GitLab, before it is joined with a Mac's references.
enum HostingState: String, Equatable, Sendable {
  case open, closed, merged
}

enum HostingCheckSummary: String, Equatable, Sendable {
  case passing, failing, pending
}

/// A head commit's checks by outcome, as a pull request row shows "11/12".
struct CheckCounts: Codable, Hashable, Sendable {
  let passed: Int
  let failed: Int
  let pending: Int
  var total: Int {
    passed + failed + pending
  }
}

struct HostingPullRequest: Equatable, Sendable {
  let number: Int
  let title: String
  let author: String
  let state: HostingState
  let draft: Bool
  let updatedAt: Date
  let endedAt: Date?
  let headSHA: String
  let requestedReviewers: [String]
  /// Whether this phone's own login is among the requested reviewers.
  let viewerRequested: Bool
  /// Who last asked this phone's login for a review, when the host records it; Circles match it as the desktop does.
  let reviewRequester: String?
  let checks: HostingCheckSummary?
  /// Exact counts where the list reports them; GitLab's list doesn't.
  var checkCounts: CheckCounts?
  var comments: Int?
  var labels: [String] = []
  /// GitHub's REVIEW_REQUIRED, CHANGES_REQUESTED or APPROVED; GitLab's list has none.
  var reviewDecision: String?
}

struct HostingPullRequestPage: Equatable, Sendable {
  let viewer: String
  let pullRequests: [HostingPullRequest]
  let next: String?
}

/// What a pull request list asks the host for, as GitHub's own app does: the host filters, searches and pages; the phone only
/// shows the rows.
struct HostingPullRequestSearch: Hashable, Sendable {
  enum Involvement: Hashable, Sendable { case any, authored, reviewRequested }

  /// `owner/name` paths, all on this client's host.
  var repositories: [String]
  var involvement = Involvement.any
  /// Closed and merged, or open.
  var closed = false
  /// Words to match, as typed.
  var text = ""
  /// Also read who asked for each review, which is slow; only a Circle filter needs it in a list.
  var withRequester = false
}

/// What an issue list asks the host for: assigned to you, opened by you, or mentioning you, open or closed, with any words.
struct HostingIssueSearch: Hashable, Sendable {
  enum Involvement: Hashable, Sendable { case assigned, created, mentioned }

  var repositories: [String]
  var involvement = Involvement.assigned
  var closed = false
  var text = ""
}

struct HostingIssue: Equatable, Sendable {
  let repository: String
  let number: Int
  let title: String
  let author: String
  let closed: Bool
  let updatedAt: Date
  var labels: [String] = []
  var comments: Int?
  /// Open pull requests that close it.
  var linkedPullRequests: Int?
}

struct HostingIssuePage: Equatable, Sendable {
  let issues: [HostingIssue]
  let next: String?
}

struct HostingIssueComment: Equatable, Sendable {
  let author: String
  let at: Date?
  let body: String
}

/// An issue's own page: its description and its latest comments, oldest first.
struct HostingIssueDetail: Equatable, Sendable {
  let issue: HostingIssue
  let body: String
  let url: String?
  let comments: [HostingIssueComment]
  var assignees: [String] = []
  var milestone: String?
  /// The pull requests that close it, on GitHub.
  var linked: [HostingLink] = []
}

/// A pull request or issue another one names: an issue a pull request closes, or a pull request that closes an issue.
struct HostingLink: Codable, Equatable, Sendable {
  let number: Int
  let title: String
  let closed: Bool
  /// `owner/name`, when it is in another repository than the page that links it; an older Mac or server never says.
  var repository: String?
}

/// A reviewer and their latest review: APPROVED, CHANGES_REQUESTED, COMMENTED, or DISMISSED; nil on GitLab, which lists
/// reviewers without one.
struct HostingReviewer: Codable, Equatable, Sendable {
  let login: String
  var state: String?
}

struct HostingFoundPullRequest: Equatable, Sendable {
  let repository: String
  let pullRequest: HostingPullRequest
}

struct HostingSearchPage: Equatable, Sendable {
  let viewer: String
  let pullRequests: [HostingFoundPullRequest]
  let next: String?
}

struct HostingCheck: Equatable, Sendable {
  let name: String
  let status: String
  let conclusion: String?
  let startedAt: Date?
  let completedAt: Date?
  /// The GitHub Actions or GitLab job behind it, whose steps, log and Re-run the phone can reach.
  var job: Int64?
}

/// A job's steps, which only GitHub Actions has, and the end of its log.
struct HostingJob: Equatable, Sendable {
  let steps: [HostingCheck]
  let log: String
}

struct HostingPullRequestDetail: Equatable, Sendable {
  let viewer: String
  let pullRequest: HostingPullRequest
  let body: String
  let headRef: String
  let baseRef: String
  let checks: [HostingCheck]
  let viewerCanWrite: Bool
  /// What a pull request's header and confirm sheets show, when the host reports it.
  var facts = HostingPullRequestFacts()
}

struct HostingPullRequestFacts: Codable, Equatable, Sendable {
  var commits: Int?
  var additions: Int?
  var deletions: Int?
  var approvals: Int?
  var labels: [String] = []
  var url: String?
  /// How a merge goes: now, through the base branch's merge queue, or automatically once checks pass.
  var merge = Merge.now
  /// Already queued or set to merge automatically.
  var mergePending = false
  /// GitHub's merge state, such as `blocked` or `dirty`, or GitLab's detailed merge status, such as `not_approved`.
  var mergeState: String?
  /// GitHub's REVIEW_REQUIRED, CHANGES_REQUESTED or APPROVED, when its rules ask for reviews.
  var reviewDecision: String?
  /// Who merged it, the merge commit's short hash and when, once merged.
  var mergedBy: String?
  var mergeCommit: String?
  var mergedAt: Date?
  /// Whether this sign-in may delete the head branch, which still exists.
  var canDeleteBranch: Bool?
  var reviewers: [HostingReviewer]?
  var assignees: [String]?
  var milestone: String?
  /// The issues it closes, on GitHub.
  var linked: [HostingLink]?
  /// When it was opened, and GitHub's word for its author's place in the repository, such as MEMBER.
  var openedAt: Date?
  var association: String?

  enum Merge: String, Codable, Sendable { case now, queue, automatic }
}

struct HostingComment: Equatable, Sendable {
  let actor: String
  let body: String
  var at: Date?
  /// Written by an app's account.
  var bot = false
  /// That app's picture, as the host gives it.
  var picture: String?
  /// The comment's own page, which a link to it names; read only for a chat's card.
  var url: String?
}

/// What someone decided about a pull request, and when.
struct HostingVerdict: Equatable, Sendable {
  enum Kind: Sendable { case approved, changesRequested, merged, closed, ready, pushed, failed, passed }

  let kind: Kind
  let actor: String
  let at: Date
  /// False for an approval from someone who can't push, which doesn't count toward merging.
  var counts = true
  /// How many commits were pushed.
  var commits = 1
  /// Which checks failed.
  var checks: [String] = []
}

/// What a chat's card shows of a pull request or an issue, in one read, and what the chat says happened to it. `threads` are its
/// review threads, when a link names a comment.
struct HostingItem: Equatable, Sendable {
  let title: String
  let author: String
  let state: HostingState
  let updatedAt: Date
  var isIssue = false
  var draft = false
  var additions: Int?
  var deletions: Int?
  var checks: CheckCounts?
  /// GitHub's REVIEW_REQUIRED, CHANGES_REQUESTED or APPROVED.
  var reviewDecision: String?
  var threads: [HostingThread] = []
  var verdicts: [HostingVerdict] = []
  /// A pull request's own branch, the checks that fail on its last commit, and when the last of those, or of all once every one passed, was done.
  var branch: String?
  var failing: [String] = []
  var checkedAt: Date?
}

/// Someone's public profile.
struct HostingProfile: Decodable, Equatable, Sendable {
  let id: Int64
  let login: String
  var name: String?
  var bio: String?
}

struct HostingThread: Equatable, Sendable {
  let path: String
  /// The line it sits on now; nil once outdated code no longer has it.
  let line: Int?
  var resolved: Bool
  let outdated: Bool
  let comments: [HostingComment]
  /// LEFT for the old file's removed lines, RIGHT for the new file's.
  var side: String?
  /// The diff from its hunk's header down to the line it is on, on GitHub.
  var hunk: String?
  /// The host's id for it, and whether this sign-in may resolve it, or unresolve it once resolved; GitHub only.
  var id: String?
  var canResolve = false
  /// The line it was written on, which an outdated one still names; GitHub only.
  var originalLine: Int?
  /// The first of its lines when it covers several, as written; GitHub only.
  var originalStartLine: Int?
}

struct HostingEvent: Equatable, Sendable {
  let id: String
  /// A snake-case name such as `commented`, `approved`, or `merged`.
  let event: String
  let actor: String?
  let at: Date?
  let body: String
  let thread: HostingThread?
  /// What a reaction attaches to, on hosts this app can react on; nil elsewhere.
  var subject: String?
  var reactions: [HostingReaction] = []
  /// The review it belongs to: a review's own id on the review, its id on each of its line comments.
  var review: String?
  /// GitHub's word for the author's place in the repository, such as MEMBER or CONTRIBUTOR.
  var association: String?
  /// Written by an app's account, which GitHub marks "bot".
  var bot = false
  /// That app's picture, as the host gives it.
  var picture: String?
  /// The comment's own page, where the host gives one.
  var url: String?
}

/// One emoji's reactions: `content` is GitHub's name, such as `THUMBS_UP`.
struct HostingReaction: Decodable, Equatable, Sendable {
  let content: String
  let count: Int
  let mine: Bool
}

struct HostingTimelinePage: Equatable, Sendable {
  let events: [HostingEvent]
  let next: String?
  /// Every review thread on the pull request with all its replies, for the files' diffs.
  var threads: [HostingThread] = []
}

struct HostingFile: Equatable, Sendable {
  let path: String
  let status: String
  let additions: Int
  let deletions: Int
  /// Absent when the host leaves a large or binary file's diff out.
  let patch: String?
  /// Whether this sign-in marked it viewed, on GitHub.
  var viewed: Bool?
}

/// One pull-request commit, as the private review's range picker lists it.
struct HostingCommit: Equatable, Sendable {
  let sha: String
  /// The message's first line.
  let title: String
  let author: String
  let at: Date?
}

struct HostingFilePage: Equatable, Sendable {
  let files: [HostingFile]
  let next: String?
}

enum HostingClientError: Error, LocalizedError, Equatable {
  case unauthorized, notFound, rateLimited, unavailable, invalidResponse, headChanged

  var errorDescription: String? {
    switch self {
    case .unauthorized: "The server no longer accepts this iPhone's sign-in. Add the account again in Settings."
    case .notFound: "This pull request or repository is not visible to this iPhone's account."
    case .rateLimited: "The server's request limit was reached. Try again in a few minutes."
    case .unavailable: "The server could not be reached from this iPhone."
    case .invalidResponse: "The server's response could not be read."
    case .headChanged: String(localized: "The pull request changed. Refresh its details to see the current files.")
    }
  }
}

/// Why an issue closes. GitHub keeps the reason; GitLab only closes.
enum HostingIssueClose: String, CaseIterable, Sendable {
  case completed, notPlanned = "not_planned"
}

/// What a review says. GitHub takes all three; GitLab approves or comments.
enum HostingReview: String, CaseIterable, Sendable {
  case comment, approve, requestChanges
}

/// Reviews, merge, and close are sent by this iPhone to the host itself, each naming the head it displayed.
enum HostingWriteAction: Equatable, Sendable {
  /// Comment and Request changes need a message; Approve may go without one.
  case review(HostingReview, body: String)
  case merge, close, deleteBranch
  /// Runs a check's job again.
  case rerun(job: Int64)
  /// Brings the base branch's new commits in, by merge or by rebase.
  case updateBranch(rebase: Bool)
  /// Resolves a review thread, named by the host's id for it, or unresolves it.
  case resolve(thread: String, resolved: Bool)
}

enum HostingWriteResult: Equatable, Sendable {
  case reviewed(HostingReview), merged, mergeQueued, autoMergeEnabled, closed, branchDeleted, rerun, branchUpdated, resolved(Bool)
}

enum HostingWriteError: Error, Equatable {
  /// The host answered and did not act, or nothing was sent.
  case refused(String)
  /// The request may have reached the host; only reading the pull request again settles it.
  case unknown
}

/// `repository` is the host's full name, such as `owner/project`; page tokens are opaque to callers.
protocol HostingClient: Sendable {
  func pullRequests(repository: String, after: String?) async throws -> HostingPullRequestPage
  func pullRequest(repository: String, number: Int) async throws -> HostingPullRequestDetail
  func pullRequestHead(repository: String, number: Int) async throws -> String
  func timeline(repository: String, number: Int, after: String?) async throws -> HostingTimelinePage
  func files(repository: String, number: Int, after: String?) async throws -> HostingFilePage
  /// Oldest first, at most 250, as the host lists them.
  func commits(repository: String, number: Int) async throws -> [HostingCommit]
  /// Throws only `HostingWriteError`.
  func write(_ action: HostingWriteAction, repository: String, number: Int, head: String) async throws -> HostingWriteResult
  /// Posts a comment on a pull request or an issue. Throws only `HostingWriteError`.
  func comment(repository: String, number: Int, pullRequest: Bool, body: String) async throws
  /// Closes an issue for a reason, or reopens it when `close` is nil. Throws only `HostingWriteError`.
  func setIssue(repository: String, number: Int, close: HostingIssueClose?) async throws
  /// Adds or removes this sign-in's reaction on a comment's `subject`. Throws only `HostingWriteError`.
  func react(subject: String, content: String, add: Bool) async throws
  /// Replies in a review thread, named by the host's id for it. Throws only `HostingWriteError`.
  func reply(repository: String, thread: String, body: String) async throws
  /// A file's text at a commit, as a permalink to its lines names it.
  func file(repository: String, path: String, ref: String) async throws -> String
  /// Marks a changed file viewed by this sign-in, or not. Throws only `HostingWriteError`.
  func setViewed(repository: String, number: Int, path: String, viewed: Bool) async throws
  /// One page of a pull request list, newest update first; `after` is the previous page's `next`.
  func searchPullRequests(_ search: HostingPullRequestSearch, after: String?) async throws -> HostingSearchPage
  /// One page of an issue list, newest update first.
  func searchIssues(_ search: HostingIssueSearch, after: String?) async throws -> HostingIssuePage
  func issue(repository: String, number: Int) async throws -> HostingIssueDetail
  func job(repository: String, id: Int64) async throws -> HostingJob
}

extension HostingClient {
  func pullRequestHead(repository: String, number: Int) async throws -> String {
    try await pullRequest(repository: repository, number: number).pullRequest.headSHA
  }

  func reply(repository _: String, thread _: String, body _: String) async throws {
    throw HostingWriteError.refused(String(localized: "Replies from this iPhone work on GitHub only."))
  }

  func file(repository _: String, path _: String, ref _: String) async throws -> String {
    throw HostingClientError.unavailable
  }

  func setViewed(repository _: String, number _: Int, path _: String, viewed _: Bool) async throws {
    throw HostingWriteError.refused(String(localized: "Viewed works on GitHub only."))
  }
}

/// The host's REST answers by sign-in and address, each with its ETag: a read sends the tag back, and an unchanged answer (304),
/// which GitHub doesn't count against the rate limit, reuses the one kept. Kept in memory only.
actor HostingResponseCache {
  static let shared = HostingResponseCache()
  struct Entry: Sendable {
    let etag: String
    let data: Data
    let headers: [String: String]
  }

  private var entries: [String: Entry] = [:]
  private var order: [String] = []
  // ponytail: the latest 200 answers; the oldest goes first.
  private let capacity = 200

  func entry(_ key: String) -> Entry? {
    entries[key]
  }

  func keep(_ entry: Entry, for key: String) {
    if entries.updateValue(entry, forKey: key) == nil {
      order.append(key)
    }
    while order.count > capacity {
      entries.removeValue(forKey: order.removeFirst())
    }
  }

  /// A sign-in's key for an address, without the token itself.
  static func key(token: String, url: URL) -> String {
    "\(token.hashValue):\(url.absoluteString)"
  }
}

enum HostingHTTP {
  /// Keeps nothing on disk. The system's shared session writes answers there, each with the request and so the token in it, in a file that opens while
  /// the iPhone is locked and that signing out doesn't touch.
  static let session = URLSession(configuration: .ephemeral)

  /// GitHub and GitLab both accept a personal access token as a bearer token. A read sends back the ETag of the answer kept for
  /// its address, and an unchanged answer reuses that one.
  static func send(_ request: URLRequest, token: String, session: URLSession, cache: HostingResponseCache = .shared) async throws -> (Data, HTTPURLResponse) {
    var request = request
    request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
    request.setValue("application/json", forHTTPHeaderField: "Accept")
    request.timeoutInterval = 30
    let read = (request.httpMethod ?? "GET") == "GET"
    let key = request.url.map { HostingResponseCache.key(token: token, url: $0) }
    let kept = if read, let key {
      await cache.entry(key)
    } else {
      HostingResponseCache.Entry?.none
    }
    if let kept {
      request.setValue(kept.etag, forHTTPHeaderField: "If-None-Match")
      request.cachePolicy = .reloadIgnoringLocalCacheData
    }
    let data: Data
    let response: URLResponse
    do { (data, response) = try await session.data(for: request) }
    catch { throw HostingClientError.unavailable }
    guard let http = response as? HTTPURLResponse else { throw HostingClientError.invalidResponse }
    if http.statusCode == 304, let kept, let url = http.url,
       let same = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: kept.headers)
    {
      return (kept.data, same)
    }
    if read, let key, (200 ..< 300).contains(http.statusCode), let etag = http.value(forHTTPHeaderField: "ETag") {
      let headers = Dictionary(uniqueKeysWithValues: http.allHeaderFields.compactMap { name, value in (name as? String).map { ($0, "\(value)") } })
      await cache.keep(.init(etag: etag, data: data, headers: headers), for: key)
    }
    switch http.statusCode {
    case 200 ..< 300: return (data, http)
    case 401: throw HostingClientError.unauthorized
    case 403, 429:
      throw http.value(forHTTPHeaderField: "X-RateLimit-Remaining") == "0" || http.statusCode == 429 ? HostingClientError.rateLimited : HostingClientError.unauthorized
    case 404: throw HostingClientError.notFound
    default: throw HostingClientError.unavailable
    }
  }

  /// Sends one write. A request that never left this iPhone, or that the host answered with a client error, was not acted on;
  /// anything else may have been.
  static func write(_ request: URLRequest, body: [String: Any], token: String, session: URLSession) async throws -> Data {
    var request = request
    request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
    request.setValue("application/json", forHTTPHeaderField: "Accept")
    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    request.timeoutInterval = 30
    request.httpBody = try? JSONSerialization.data(withJSONObject: body)
    let data: Data
    let response: URLResponse
    do { (data, response) = try await session.data(for: request) }
    catch let error as URLError where [.notConnectedToInternet, .cannotFindHost, .cannotConnectToHost, .dnsLookupFailed, .dataNotAllowed,
                                       .internationalRoamingOff, .secureConnectionFailed].contains(error.code)
    {
      throw HostingWriteError.refused("The server could not be reached from this iPhone; nothing was sent.")
    } catch { throw HostingWriteError.unknown }
    guard let http = response as? HTTPURLResponse else { throw HostingWriteError.unknown }
    switch http.statusCode {
    case 200 ..< 300: return data
    case 401: throw HostingWriteError.refused(HostingClientError.unauthorized.localizedDescription)
    case 400 ..< 500: throw HostingWriteError.refused(refusal(data) ?? "The server refused this action.")
    default: throw HostingWriteError.unknown
    }
  }

  /// GitHub and GitLab explain a refusal in `message`, except that GitHub puts a 422's reason in `errors`
  /// under a generic "Unprocessable Entity".
  static func refusal(_ data: Data) -> String? {
    guard let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
    let details = (object["errors"] as? [Any] ?? []).compactMap { ($0 as? String) ?? (($0 as? [String: Any])?["message"] as? String) }
    let text = details.isEmpty ? (object["message"] as? String) ?? (object["message"] as? [String])?.joined(separator: " ") ?? (object["error"] as? String)
      : details.joined(separator: " ")
    return text.map { String($0.prefix(500)) }.flatMap { $0.isEmpty ? nil : $0 }
  }

  /// The end of a job's log, without color codes, GitLab's section marks or GitHub's timestamps; empty when the host keeps
  /// none. GitHub redirects to storage, which gets the range but not the token.
  static func logTail(_ url: URL, token: String, session: URLSession) async -> String {
    var request = URLRequest(url: url)
    request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
    request.setValue("bytes=-\(tailBytes)", forHTTPHeaderField: "Range")
    request.timeoutInterval = 30
    guard let (data, response) = try? await session.data(for: request, delegate: TailRedirect()),
          let http = response as? HTTPURLResponse, (200 ..< 300).contains(http.statusCode) else { return "" }
    return tail(data)
  }

  static let tailBytes = 8192

  /// A host that ignores the range sends the whole log; only its end is kept.
  static func tail(_ data: Data) -> String {
    var text = String(decoding: data.suffix(tailBytes), as: UTF8.self)
    if data.count >= tailBytes, let newline = text.firstIndex(of: "\n") {
      // The range starts mid-line.
      text = String(text[text.index(after: newline)...])
    }
    let noise = /\x1B\[[0-9;]*[A-Za-z]|section_(?:start|end):\d+:[^\r\n]*\r?|^\d{4}-\d\d-\d\dT[\d:.]+Z\x20/.anchorsMatchLineEndings()
    return text.replacing(noise, with: "").replacingOccurrences(of: "\r\n", with: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
  }

  private final class TailRedirect: NSObject, URLSessionTaskDelegate {
    func urlSession(_: URLSession, task _: URLSessionTask, willPerformHTTPRedirection _: HTTPURLResponse, newRequest request: URLRequest) async -> URLRequest? {
      guard let url = request.url else { return nil }
      var next = URLRequest(url: url)
      next.setValue("bytes=-\(HostingHTTP.tailBytes)", forHTTPHeaderField: "Range")
      return next
    }
  }

  static func decode<T: Decodable>(_ type: T.Type, from data: Data) throws -> T {
    let decoder = JSONDecoder()
    decoder.dateDecodingStrategy = .custom { decoder in
      let text = try decoder.singleValueContainer().decode(String.self)
      // GitHub sends whole seconds and GitLab fractional ones.
      if let date = (try? Date(text, strategy: .iso8601)) ?? (try? Date(text, strategy: Date.ISO8601FormatStyle(includingFractionalSeconds: true))) {
        return date
      }
      throw DecodingError.dataCorrupted(.init(codingPath: decoder.codingPath, debugDescription: "Invalid date"))
    }
    do { return try decoder.decode(type, from: data) }
    catch { throw HostingClientError.invalidResponse }
  }
}
