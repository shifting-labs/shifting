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
}

struct HostingPullRequestPage: Equatable, Sendable {
  let viewer: String
  let pullRequests: [HostingPullRequest]
  let next: String?
}

struct HostingCheck: Equatable, Sendable {
  let name: String
  let status: String
  let conclusion: String?
  let startedAt: Date?
  let completedAt: Date?
}

struct HostingPullRequestDetail: Equatable, Sendable {
  let viewer: String
  let pullRequest: HostingPullRequest
  let body: String
  let headRef: String
  let baseRef: String
  let checks: [HostingCheck]
  let viewerCanWrite: Bool
}

struct HostingComment: Equatable, Sendable {
  let actor: String
  let body: String
}

struct HostingThread: Equatable, Sendable {
  let path: String
  let line: Int?
  let resolved: Bool
  let outdated: Bool
  let comments: [HostingComment]
}

struct HostingEvent: Equatable, Sendable {
  let id: String
  /// A snake-case name such as `commented`, `approved`, or `merged`.
  let event: String
  let actor: String?
  let at: Date?
  let body: String
  let thread: HostingThread?
}

struct HostingTimelinePage: Equatable, Sendable {
  let events: [HostingEvent]
  let next: String?
}

struct HostingFile: Equatable, Sendable {
  let path: String
  let status: String
  let additions: Int
  let deletions: Int
  /// Absent when the host leaves a large or binary file's diff out.
  let patch: String?
}

struct HostingFilePage: Equatable, Sendable {
  let files: [HostingFile]
  let next: String?
}

enum HostingClientError: Error, LocalizedError, Equatable {
  case unauthorized, notFound, rateLimited, unavailable, invalidResponse

  var errorDescription: String? {
    switch self {
    case .unauthorized: "The server no longer accepts this iPhone's sign-in. Add the account again in Settings."
    case .notFound: "This pull request or repository is not visible to this iPhone's account."
    case .rateLimited: "The server's request limit was reached. Try again in a few minutes."
    case .unavailable: "The server could not be reached from this iPhone."
    case .invalidResponse: "The server's response could not be read."
    }
  }
}

/// `repository` is the host's full name, such as `owner/project`; page tokens are opaque to callers.
protocol HostingClient: Sendable {
  func pullRequests(repository: String, after: String?) async throws -> HostingPullRequestPage
  func pullRequest(repository: String, number: Int) async throws -> HostingPullRequestDetail
  func timeline(repository: String, number: Int, after: String?) async throws -> HostingTimelinePage
  func files(repository: String, number: Int, after: String?) async throws -> HostingFilePage
}

enum HostingHTTP {
  /// GitHub and GitLab both accept a personal access token as a bearer token.
  static func send(_ request: URLRequest, token: String, session: URLSession) async throws -> (Data, HTTPURLResponse) {
    var request = request
    request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
    request.setValue("application/json", forHTTPHeaderField: "Accept")
    request.timeoutInterval = 30
    let data: Data
    let response: URLResponse
    do { (data, response) = try await session.data(for: request) }
    catch { throw HostingClientError.unavailable }
    guard let http = response as? HTTPURLResponse else { throw HostingClientError.invalidResponse }
    switch http.statusCode {
    case 200 ..< 300: return (data, http)
    case 401: throw HostingClientError.unauthorized
    case 403, 429:
      throw http.value(forHTTPHeaderField: "X-RateLimit-Remaining") == "0" || http.statusCode == 429 ? HostingClientError.rateLimited : HostingClientError.unauthorized
    case 404: throw HostingClientError.notFound
    default: throw HostingClientError.unavailable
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
