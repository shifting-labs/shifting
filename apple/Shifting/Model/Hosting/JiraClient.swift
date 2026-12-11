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

/// One of a Mac's Jira accounts on this iPhone, as that Mac handed it over: its connection ID there, which a new ticket the phone
/// asks that Mac for names, and the sites it reaches. Its secret, an API token or the Jira sign-in service's key, is in the Keychain.
struct JiraAccount: Codable, Hashable, Identifiable, Sendable {
  let connectionID: String
  /// The Mac that handed it over; forgetting that Mac deletes it.
  let macID: UUID
  let name: String
  /// An API token's account email; nil for a browser-made connection, which asks `broker` for each access token.
  let email: String?
  let broker: String?
  let sites: [JiraSignIn.Site]

  var id: String {
    "JIRA|\(macID.uuidString.lowercased())|\(connectionID)"
  }

  init(_ signIn: JiraSignIn, from macID: UUID) {
    connectionID = signIn.connectionID
    self.macID = macID
    name = signIn.name
    email = signIn.email
    broker = signIn.broker
    sites = signIn.sites
  }

  /// The sign-in that reads a ticket on `cloudID`: one `macID` handed over first, as the ticket came from that Mac.
  static func reading(_ cloudID: String, preferring macID: UUID, in accounts: [JiraAccount]) -> JiraAccount? {
    let reaching = accounts.filter { $0.sites.contains { $0.cloudID == cloudID } }
    return reaching.first { $0.macID == macID } ?? reaching.first
  }
}

/// Jira Cloud's tickets and work types, read through Atlassian's API gateway the way the Mac reads them: an API token with its
/// account's email, or a browser-made connection's access token from the Jira sign-in service. Answers have the shapes a Mac's do.
struct JiraClient: Sendable {
  let account: JiraAccount
  let secret: String
  let session: URLSession

  /// The reads this iPhone answers from Jira itself rather than asking a Mac.
  static func answers(_ query: ReadQuery) -> Bool {
    switch query {
    case .jiraTicket, .jiraSites, .jiraIssueTypes: true
    default: false
    }
  }

  /// A ticket's page: its state, people, description and latest comments, as plain text.
  func ticket(cloudID: String, issueID: String, now: Date = .now) async throws -> ReadJiraTicket {
    guard let site = account.sites.first(where: { $0.cloudID == cloudID }) else { throw HostingClientError.notFound }
    let data = try await get(cloudID, "/rest/api/3/issue/\(Self.segment(issueID))",
                             query: [URLQueryItem(name: "fields", value: "summary,status,reporter,assignee,priority,description,comment,updated")])
    return try Self.ticket(data, cloudID: cloudID, issueID: issueID, site: site, now: now)
  }

  /// The work types a project takes for a new ticket, without sub-tasks, as the Mac's New work lists them.
  func types(cloudID: String, project: String, now: Date = .now) async throws -> ReadJiraTypes {
    struct Page: Decodable {
      struct Kind: Decodable { let id: String; let name: String; let subtask: Bool? }
      let issueTypes: [Kind]
    }
    // ponytail: one page of 50; a project with more work types than that is rare, and the sheet lists 30.
    let data = try await get(cloudID, "/rest/api/3/issue/createmeta/\(Self.segment(project))/issuetypes", query: [URLQueryItem(name: "maxResults", value: "50")])
    guard let page = try? JSONDecoder().decode(Page.self, from: data) else { throw HostingClientError.invalidResponse }
    let types = page.issueTypes.filter { $0.subtask != true }.prefix(30).map { ReadJiraTypes.Choice(id: $0.id, name: String($0.name.prefix(256))) }
    return ReadJiraTypes(version: 1, generatedAt: Self.millis(now), connectionID: account.connectionID, cloudID: cloudID, project: project, types: Array(types))
  }

  private func get(_ cloudID: String, _ path: String, query: [URLQueryItem]) async throws -> Data {
    guard var parts = URLComponents(string: "https://api.atlassian.com/ex/jira/\(Self.segment(cloudID))\(path)") else { throw HostingClientError.invalidResponse }
    parts.queryItems = query
    guard let url = parts.url else { throw HostingClientError.invalidResponse }
    var request = URLRequest(url: url, timeoutInterval: 30)
    try await request.setValue(authorization(cloudID), forHTTPHeaderField: "Authorization")
    request.setValue("application/json", forHTTPHeaderField: "Accept")
    do {
      return try await Self.send(request, session: session)
    } catch HostingClientError.unauthorized where account.email == nil {
      // The next read asks the sign-in service again rather than reusing a refused access token.
      await JiraAccessTokens.shared.forget("\(account.id)|\(cloudID)")
      throw HostingClientError.unauthorized
    }
  }

  private func authorization(_ cloudID: String) async throws -> String {
    if let email = account.email {
      return "Basic \(Data("\(email):\(secret)".utf8).base64EncodedString())"
    }
    guard let broker = account.broker.flatMap(URL.init(string:)) else { throw HostingClientError.unauthorized }
    let token = try await JiraAccessTokens.shared.token("\(account.id)|\(cloudID)") {
      // The sign-in service keeps the refresh token and refreshes it once at a time, so the Mac and this iPhone share one key.
      var request = URLRequest(url: broker.appending(path: "v1/connections").appending(path: account.connectionID).appending(path: "token"), timeoutInterval: 30)
      request.httpMethod = "POST"
      request.setValue("Bearer \(secret)", forHTTPHeaderField: "Authorization")
      request.setValue("application/json", forHTTPHeaderField: "Content-Type")
      request.setValue("application/json", forHTTPHeaderField: "Accept")
      request.httpBody = try JSONSerialization.data(withJSONObject: ["cloudId": cloudID])
      struct Answer: Decodable { let accessToken: String; let expiresAt: String }
      // A refused key is refused, not an unreadable answer: the Mac's Jira account needs reconnecting.
      let data = try await Self.send(request, session: session)
      guard let answer = try? JSONDecoder().decode(Answer.self, from: data), !answer.accessToken.isEmpty,
            let expires = try? Date(answer.expiresAt, strategy: Date.ISO8601FormatStyle(includingFractionalSeconds: true))
      else { throw HostingClientError.invalidResponse }
      return (answer.accessToken, expires)
    }
    return "Bearer \(token)"
  }

  private static func send(_ request: URLRequest, session: URLSession) async throws -> Data {
    let data: Data
    let response: URLResponse
    do { (data, response) = try await session.data(for: request) }
    catch { throw HostingClientError.unavailable }
    switch (response as? HTTPURLResponse)?.statusCode ?? 0 {
    case 200 ..< 300: return data
    case 401: throw HostingClientError.unauthorized
    case 403, 404: throw HostingClientError.notFound
    case 429: throw HostingClientError.rateLimited
    default: throw HostingClientError.unavailable
    }
  }

  static func ticket(_ data: Data, cloudID: String, issueID: String, site: JiraSignIn.Site, now: Date) throws -> ReadJiraTicket {
    struct Named: Decodable { let name: String?; let displayName: String? }
    struct Status: Decodable { struct Category: Decodable { let key: String? }; let name: String?; let statusCategory: Category? }
    struct Comment: Decodable { let author: Named?; let body: RichText?; let created: String? }
    struct Comments: Decodable { let comments: [Comment] }
    struct Fields: Decodable {
      let summary: String?
      let status: Status?
      let reporter: Named?
      let assignee: Named?
      let priority: Named?
      let description: RichText?
      let comment: Comments?
      let updated: String?
    }
    struct Issue: Decodable { let key: String; let fields: Fields }
    guard let issue = try? JSONDecoder().decode(Issue.self, from: data), !issue.key.isEmpty else { throw HostingClientError.invalidResponse }
    let fields = issue.fields
    let person = { (named: Named?) in named?.displayName.map { ReadJiraTicket.Person(name: String($0.prefix(200))) } }
    let comments = (fields.comment?.comments ?? []).suffix(10).map {
      ReadJiraTicket.Comment(author: String(($0.author?.displayName ?? "Unknown user").prefix(200)), body: String(($0.body?.plain ?? "").prefix(2000)),
                             at: $0.created.flatMap(time) ?? 0)
    }
    return ReadJiraTicket(version: 1, generatedAt: millis(now), cloudID: cloudID, issueID: issueID, key: String(issue.key.prefix(64)),
                          url: "\(site.url)/browse/\(segment(issue.key))", title: String((fields.summary ?? "").prefix(2000)),
                          status: String((fields.status?.name ?? "").prefix(100)), category: (fields.status?.statusCategory?.key ?? "").lowercased(),
                          reporter: person(fields.reporter), assignee: person(fields.assignee), priority: fields.priority?.name.map { String($0.prefix(100)) },
                          description: String((fields.description?.plain ?? "").prefix(4000)), comments: Array(comments),
                          updatedAt: fields.updated.flatMap(time) ?? 0)
  }

  /// Jira's times, such as 2024-05-01T10:00:00.000+0000, in milliseconds.
  private static func time(_ text: String) -> Int64? {
    let format = DateFormatter()
    format.locale = Locale(identifier: "en_US_POSIX")
    format.dateFormat = "yyyy-MM-dd'T'HH:mm:ss.SSSZ"
    return format.date(from: text).map(millis)
  }

  private static func millis(_ date: Date) -> Int64 {
    Int64(date.timeIntervalSince1970 * 1000)
  }

  private static func segment(_ text: String) -> String {
    text.addingPercentEncoding(withAllowedCharacters: .alphanumerics.union(CharacterSet(charactersIn: "-_."))) ?? ""
  }
}

/// Jira's rich text (Atlassian Document Format), read as the plain text the phone shows: each block on its own lines, a list
/// item after a bullet, a mention by its name, a link card by its address.
struct RichText: Decodable, Sendable {
  struct Attributes: Decodable, Sendable { let text: String?; let url: String?; let shortName: String? }
  let type: String?
  let text: String?
  let attrs: Attributes?
  let content: [RichText]?

  var plain: String {
    var text = rendered
    while text.contains("\n\n\n") {
      text = text.replacingOccurrences(of: "\n\n\n", with: "\n\n")
    }
    return text.trimmingCharacters(in: .whitespacesAndNewlines)
  }

  private var rendered: String {
    let inner = (content ?? []).map(\.rendered).joined()
    return switch type {
    case "text": text ?? ""
    case "hardBreak": "\n"
    case "mention", "emoji": attrs?.text ?? attrs?.shortName ?? ""
    case "inlineCard", "blockCard": attrs?.url ?? ""
    case "listItem": "• \(inner.trimmingCharacters(in: .whitespacesAndNewlines))\n"
    case "bulletList", "orderedList", "paragraph", "heading", "blockquote", "codeBlock", "panel", "table", "tableRow": "\(inner)\n\n"
    case "tableCell", "tableHeader": "\(inner.trimmingCharacters(in: .whitespacesAndNewlines)) "
    case "rule": "\n\n"
    default: inner
    }
  }
}

/// A browser-made connection's access tokens, kept in memory until shortly before each expires.
actor JiraAccessTokens {
  static let shared = JiraAccessTokens()
  private var kept: [String: (value: String, expires: Date)] = [:]

  func token(_ key: String, now: Date = .now, fetch: @Sendable () async throws -> (String, Date)) async throws -> String {
    if let token = kept[key], token.expires > now.addingTimeInterval(30) {
      return token.value
    }
    let (value, expires) = try await fetch()
    kept[key] = (value, expires)
    return value
  }

  func forget(_ key: String) {
    kept[key] = nil
  }
}
