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
@testable import Shifting
import Testing

@MainActor
@Suite(.serialized)
struct HostingAccountsTests {
  @Test func addsAGitHubAccountOnlyAfterTheServerAcceptsItsToken() async throws {
    let f = try HostingFixture()
    defer { f.clean() }
    let token = "good-token-\(UUID())"
    HostingStub.route(token: token) { _ in StubResponse(json: #"{"login":"example-user","id":1}"#) }
    defer { HostingStub.forget(token) }
    let account = try await f.accounts.add(provider: .github, serverHost: " GitHub.com ", token: " \(token)\n")
    #expect(HostingStub.requests(token).map(\.url) == ["https://api.github.com/user"])
    #expect(account == HostingAccount(provider: .github, serverHost: "github.com", login: "example-user"))
    #expect(f.accounts.token(for: account) == token)
    let restored = HostingAccounts(defaults: f.defaults, tokens: f.tokens, session: HostingStub.session)
    #expect(restored.accounts == [account])
    #expect(restored.account(provider: "GITHUB", serverHost: "github.com", login: "Example-User") == account)
    #expect(restored.account(provider: "GITHUB", serverHost: "github.com", login: nil) == account)
    #expect(restored.account(provider: "GITLAB", serverHost: "github.com", login: "example-user") == nil)
    restored.remove(account)
    #expect(restored.accounts.isEmpty && restored.token(for: account) == nil)
  }

  /// A repository is read with the sign-in its Mac named when this iPhone has it, else the first one on that exact host, as Settings
  /// shows it; never one on another host or port.
  @Test func aRepositoryReadsWithItsMacsLoginElseTheFirstOnItsHost() async throws {
    let f = try HostingFixture()
    defer { f.clean() }
    var added: [HostingAccount] = []
    for (host, login) in [("github.com", "riley"), ("github.com", "sam"), ("github.example.com", "riley")] {
      let token = HostingStub.route { _ in StubResponse(json: #"{"login":"\#(login)"}"#) }
      defer { HostingStub.forget(token) }
      try await added.append(f.accounts.add(provider: .github, serverHost: host, token: token))
    }
    let (riley, sam, company) = (added[0], added[1], added[2])
    #expect(f.accounts.account(provider: "GITHUB", serverHost: "github.com", login: "Sam") == sam)
    #expect(f.accounts.account(provider: "GITHUB", serverHost: "github.com", login: "jordan") == riley)
    #expect(f.accounts.account(provider: "GITHUB", serverHost: "GitHub.com", login: nil) == riley)
    #expect(f.accounts.account(provider: "GITHUB", serverHost: "github.example.com", login: "sam") == company)
    #expect(f.accounts.account(provider: "GITHUB", serverHost: "github.example.com:8443", login: "riley") == nil)
    #expect(f.accounts.account(provider: "GITLAB", serverHost: "github.com", login: "riley") == nil)
  }

  @Test func selfManagedGitLabUsesItsOwnHostAndUsername() async throws {
    let f = try HostingFixture()
    defer { f.clean() }
    let token = HostingStub.route { _ in StubResponse(json: #"{"username":"example-user"}"#) }
    defer { HostingStub.forget(token) }
    let account = try await f.accounts.add(provider: .gitlab, serverHost: "gitlab.example.com:8443", token: token)
    #expect(HostingStub.requests(token).map(\.url) == ["https://gitlab.example.com:8443/api/v4/user"])
    #expect(account.login == "example-user" && account.serverHost == "gitlab.example.com:8443")
  }

  @Test func rejectedTokensAndMalformedServersSaveNothing() async throws {
    let f = try HostingFixture()
    defer { f.clean() }
    let token = HostingStub.route { _ in StubResponse(status: 401, json: #"{"message":"Bad credentials"}"#) }
    defer { HostingStub.forget(token) }
    await #expect(throws: HostingAccountError.rejected) { try await f.accounts.add(provider: .github, serverHost: "github.com", token: token) }
    for server in ["https://github.com", "github.com/owner", "user@github.com", "", "git hub.com"] {
      await #expect(throws: HostingAccountError.invalidServer) { try await f.accounts.add(provider: .github, serverHost: server, token: "token") }
    }
    await #expect(throws: HostingAccountError.emptyToken) { try await f.accounts.add(provider: .github, serverHost: "github.com", token: "  ") }
    #expect(f.accounts.accounts.isEmpty && f.tokens.values.isEmpty)
  }

  @Test func oneRenewalPerMacAtATimeAndNoneSoonAfterAnUnansweredOne() async {
    let renewals = SignInRenewals()
    let mac = UUID()
    let asked = TestBox(0)
    let slow: @MainActor @Sendable () async -> Bool = {
      asked.value += 1
      try? await Task.sleep(for: .milliseconds(50))
      return true
    }
    async let first = renewals.renew(mac, ask: slow)
    async let second = renewals.renew(mac, ask: slow)
    #expect(await [first, second] == [true, true] && asked.value == 1)
    let now = Date.now
    #expect(await renewals.renew(mac, now: now) { asked.value += 1; return false } == false)
    #expect(await renewals.renew(mac, now: now.addingTimeInterval(300)) { asked.value += 1; return true } == false)
    #expect(asked.value == 2)
    #expect(await renewals.renew(mac, now: now.addingTimeInterval(601)) { asked.value += 1; return true })
    _ = await renewals.renew(mac, now: now) { asked.value += 1; return false }
    renewals.forgetFailures()
    #expect(await renewals.renew(mac, now: now) { asked.value += 1; return true } && asked.value == 5)
  }

  @Test func forgettingAMacDeletesOnlyTheSignInsItHandedOver() async throws {
    let f = try HostingFixture()
    defer { f.clean() }
    let token = HostingStub.route { _ in StubResponse(json: #"{"login":"example-user"}"#) }
    defer { HostingStub.forget(token) }
    let mac = UUID()
    let handed = try await f.accounts.add(provider: .github, serverHost: "github.com", token: token, from: mac)
    let typed = try await f.accounts.add(provider: .github, serverHost: "github.example.com", token: token)
    #expect(HostingAccounts(defaults: f.defaults, tokens: f.tokens, session: HostingStub.session).accounts.map(\.macID) == [mac, nil])
    f.accounts.remove(from: UUID())
    #expect(f.accounts.accounts.count == 2)
    f.accounts.remove(from: mac)
    #expect(f.accounts.accounts == [typed] && f.accounts.token(for: handed) == nil && f.accounts.token(for: typed) == token)
  }

  @Test func validatedHandoversStillNeedAuthorityWhenTheTokenIsSaved() async throws {
    let f = try HostingFixture()
    defer { f.clean() }
    let token = HostingStub.route { _ in StubResponse(json: #"{"login":"example-user"}"#) }
    defer { HostingStub.forget(token) }
    await #expect(throws: CancellationError.self) {
      try await f.accounts.add(provider: .github, serverHost: "github.com", token: token, from: UUID(), canSave: { false })
    }
    #expect(HostingStub.requests(token).count == 1)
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

/// A value closures on the main actor can change.
@MainActor
final class TestBox<Value> {
  var value: Value

  init(_ value: Value) {
    self.value = value
  }
}
