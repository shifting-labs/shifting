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
@testable import ByteQuay
import Foundation
import Testing

@MainActor
@Suite(.serialized)
struct HostingAccountsTests {
  @Test func addsAGitHubAccountOnlyAfterTheServerAcceptsItsToken() async throws {
    let f = try HostingFixture()
    defer { f.clean() }
    HostingStub.reply = { request in
      #expect(request.url?.absoluteString == "https://api.github.com/user")
      #expect(request.value(forHTTPHeaderField: "Authorization") == "Bearer good-token")
      return (200, Data(#"{"login":"example-user","id":1}"#.utf8))
    }
    let account = try await f.accounts.add(provider: .github, serverHost: " GitHub.com ", token: " good-token\n")
    #expect(account == HostingAccount(provider: .github, serverHost: "github.com", login: "example-user"))
    #expect(f.accounts.token(for: account) == "good-token")
    let restored = HostingAccounts(defaults: f.defaults, tokens: f.tokens, session: HostingStub.session)
    #expect(restored.accounts == [account])
    #expect(restored.account(provider: "GITHUB", serverHost: "github.com", login: "Example-User") == account)
    #expect(restored.account(provider: "GITHUB", serverHost: "github.com", login: nil) == nil)
    #expect(restored.account(provider: "GITLAB", serverHost: "github.com", login: "example-user") == nil)
    restored.remove(account)
    #expect(restored.accounts.isEmpty && restored.token(for: account) == nil)
  }

  @Test func selfManagedGitLabUsesItsOwnHostAndUsername() async throws {
    let f = try HostingFixture()
    defer { f.clean() }
    HostingStub.reply = { request in
      #expect(request.url?.absoluteString == "https://gitlab.example.com:8443/api/v4/user")
      return (200, Data(#"{"username":"example-user"}"#.utf8))
    }
    let account = try await f.accounts.add(provider: .gitlab, serverHost: "gitlab.example.com:8443", token: "token")
    #expect(account.login == "example-user" && account.serverHost == "gitlab.example.com:8443")
  }

  @Test func rejectedTokensAndMalformedServersSaveNothing() async throws {
    let f = try HostingFixture()
    defer { f.clean() }
    HostingStub.reply = { _ in (401, Data(#"{"message":"Bad credentials"}"#.utf8)) }
    await #expect(throws: HostingAccountError.rejected) { try await f.accounts.add(provider: .github, serverHost: "github.com", token: "bad") }
    for server in ["https://github.com", "github.com/owner", "user@github.com", "", "git hub.com"] {
      await #expect(throws: HostingAccountError.invalidServer) { try await f.accounts.add(provider: .github, serverHost: server, token: "token") }
    }
    await #expect(throws: HostingAccountError.emptyToken) { try await f.accounts.add(provider: .github, serverHost: "github.com", token: "  ") }
    #expect(f.accounts.accounts.isEmpty && f.tokens.values.isEmpty)
  }
}

@MainActor
private struct HostingFixture {
  let suite = "HostingAccounts.\(UUID())"
  let defaults: UserDefaults
  let tokens = MemoryHostingTokens()
  let accounts: HostingAccounts

  init() throws {
    defaults = try #require(UserDefaults(suiteName: suite))
    accounts = HostingAccounts(defaults: defaults, tokens: tokens, session: HostingStub.session)
  }

  func clean() {
    defaults.removePersistentDomain(forName: suite)
    HostingStub.reply = nil
  }
}

final class MemoryHostingTokens: HostingTokenStore {
  private(set) var values: [String: String] = [:]

  func token(for id: String) -> String? {
    values[id]
  }

  func save(_ token: String, for id: String) -> Bool {
    values[id] = token
    return true
  }

  func delete(_ id: String) {
    values.removeValue(forKey: id)
  }
}

/// Answers requests from the test's handler; no network is used.
final class HostingStub: URLProtocol {
  nonisolated(unsafe) static var reply: ((URLRequest) -> (Int, Data))?

  static var session: URLSession {
    let configuration = URLSessionConfiguration.ephemeral
    configuration.protocolClasses = [HostingStub.self]
    return URLSession(configuration: configuration)
  }

  override class func canInit(with _: URLRequest) -> Bool {
    true
  }

  override class func canonicalRequest(for request: URLRequest) -> URLRequest {
    request
  }

  override func startLoading() {
    guard let reply = Self.reply, let url = request.url else {
      client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
      return
    }
    let (status, data) = reply(request)
    let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
    client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
    client?.urlProtocol(self, didLoad: data)
    client?.urlProtocolDidFinishLoading(self)
  }

  override func stopLoading() {}
}
