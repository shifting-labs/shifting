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
import os
@testable import Shifting
import ShiftingSync
import Testing

@MainActor
@Suite(.serialized)
struct JiraClientTests {
  private static let cloud = "11111111-2222-3333-4444-555555555555"

  /// An API token signs in with its account's email; a ticket reads as the item sheet shows it: Jira's rich text as plain text,
  /// the newest ten comments, and Jira's times in milliseconds.
  @Test func readsATicketWithAnAPITokenAsPlainText() async throws {
    let f = try JiraFixture()
    defer { f.clean() }
    let mac = UUID()
    let secret = "api-\(UUID())"
    try f.accounts.setJira([f.signIn(#""connectionID":"token","email":"dev@example.com","broker":null,"token":"\#(secret)""#)], from: mac)
    let routed = String("Basic \(Data("dev@example.com:\(secret)".utf8).base64EncodedString())".dropFirst("Bearer ".count))
    let comments = (1 ... 12).map { #"{"author":{"displayName":"Person \#($0)"},"body":{"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"Note \#($0)"}]}]},"created":"2024-05-01T10:00:00.000+0000"}"# }
    let description = """
    {"type":"doc","version":1,"content":[{"type":"paragraph","content":[{"type":"text","text":"First line"},{"type":"hardBreak"},{"type":"text","text":"Second "},\
    {"type":"mention","attrs":{"id":"1","text":"@Sam"}}]},{"type":"bulletList","content":[{"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"one"}]}]},\
    {"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"two"}]}]}]},{"type":"heading","attrs":{"level":2},"content":[{"type":"text","text":"Done"}]}]}
    """
    HostingStub.route(token: routed) { _ in
      StubResponse(json: """
      {"id":"10001","key":"SHOP-7","fields":{"summary":"Fix checkout","status":{"name":"In Progress","statusCategory":{"key":"indeterminate"}},
      "reporter":{"displayName":"Riley"},"assignee":null,"priority":{"name":"High"},"description":\(description),
      "comment":{"comments":[\(comments.joined(separator: ","))]},"updated":"2024-05-02T08:30:00.000+0200"}}
      """)
    }
    defer { HostingStub.forget(routed) }
    let account = try #require(f.accounts.jiraAccounts.first)
    let ticket = try await #require(f.accounts.client(for: account)).ticket(cloudID: Self.cloud, issueID: "10001")
    let request = try #require(HostingStub.requests(routed).first)
    #expect(request.url == "https://api.atlassian.com/ex/jira/\(Self.cloud)/rest/api/3/issue/10001?fields=summary,status,reporter,assignee,priority,description,comment,updated")
    #expect(request.authorization?.hasPrefix("Basic ") == true)
    #expect(ticket.key == "SHOP-7" && ticket.url == "https://example.atlassian.net/browse/SHOP-7")
    #expect(ticket.status == "In Progress" && ticket.category == "indeterminate" && ticket.priority == "High")
    #expect(ticket.reporter?.name == "Riley" && ticket.assignee == nil)
    #expect(ticket.description == "First line\nSecond @Sam\n\n• one\n• two\n\nDone")
    #expect(ticket.comments.map(\.body) == (3 ... 12).map { "Note \($0)" })
    #expect(ticket.comments.first?.at == 1_714_557_600_000 && ticket.updatedAt == 1_714_631_400_000)
    // Kept across launches; forgetting the Mac takes them and their secrets away.
    #expect(HostingAccounts(defaults: f.defaults, tokens: f.tokens, session: HostingStub.session).jiraAccounts == [account])
    f.accounts.remove(from: mac)
    #expect(f.accounts.jiraAccounts.isEmpty && f.tokens.values.isEmpty)
  }

  /// A browser-made connection asks the Jira sign-in service for an access token once, keeps it while it is good, and asks again
  /// after Jira refuses it. A project's work types leave out sub-tasks.
  @Test func aBrowserMadeConnectionAsksTheSignInServiceForItsAccessToken() async throws {
    let f = try JiraFixture()
    defer { f.clean() }
    let key = "key-\(UUID())"
    let access = "access-\(UUID())"
    try f.accounts.setJira([f.signIn(#""connectionID":"browser","email":null,"broker":"https://jira-auth.example.com","token":"\#(key)""#)], from: UUID())
    HostingStub.route(token: key) { _ in StubResponse(json: #"{"accessToken":"\#(access)","expiresAt":"2099-01-01T00:00:00.000Z"}"#) }
    let refused = OSAllocatedUnfairLock(initialState: false)
    HostingStub.route(token: access) { _ in
      refused.withLock { $0 } ? StubResponse(status: 401, json: "{}")
        : StubResponse(json: #"{"issueTypes":[{"id":"1","name":"Task","subtask":false},{"id":"2","name":"Sub-task","subtask":true},{"id":"3","name":"Bug"}]}"#)
    }
    defer {
      HostingStub.forget(key)
      HostingStub.forget(access)
    }
    let client = try #require(f.accounts.jiraAccounts.first.flatMap(f.accounts.client(for:)))
    let types = try await client.types(cloudID: Self.cloud, project: "SHOP")
    _ = try await client.types(cloudID: Self.cloud, project: "SHOP")
    #expect(types.types.map(\.name) == ["Task", "Bug"] && types.connectionID == "browser" && types.project == "SHOP")
    let asked = HostingStub.requests(key)
    #expect(asked.count == 1)
    #expect(asked.first?.url == "https://jira-auth.example.com/v1/connections/browser/token" && asked.first?.method == "POST")
    #expect(asked.first?.json?["cloudId"] as? String == Self.cloud)
    #expect(HostingStub.requests(access).first?.url == "https://api.atlassian.com/ex/jira/\(Self.cloud)/rest/api/3/issue/createmeta/SHOP/issuetypes?maxResults=50")
    refused.withLock { $0 = true }
    await #expect(throws: HostingClientError.unauthorized) { try await client.types(cloudID: Self.cloud, project: "SHOP") }
    refused.withLock { $0 = false }
    _ = try await client.types(cloudID: Self.cloud, project: "SHOP")
    #expect(HostingStub.requests(key).count == 2)
  }
}

@MainActor
private struct JiraFixture {
  let suite = "JiraAccounts.\(UUID())"
  let defaults: UserDefaults
  let tokens = MemoryHostingTokens()
  let accounts: HostingAccounts

  init() throws {
    defaults = try #require(UserDefaults(suiteName: suite))
    accounts = HostingAccounts(defaults: defaults, tokens: tokens, session: HostingStub.session)
  }

  /// One Jira account on the Example site, as a Mac hands it over, with `fields` naming how it signs in.
  func signIn(_ fields: String) throws -> JiraSignIn {
    try JSONDecoder().decode(JiraSignIn.self, from: Data(#"{"name":"Sample User","sites":[{"cloudID":"11111111-2222-3333-4444-555555555555","name":"Example","url":"https://example.atlassian.net"}],\#(fields)}"#.utf8))
  }

  func clean() {
    defaults.removePersistentDomain(forName: suite)
  }
}
