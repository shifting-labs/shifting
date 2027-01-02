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
import Observation
import Security
import ShiftingSync

/// A GitHub or GitLab sign-in on this iPhone: typed here, or handed over by a paired Mac when the user asks for it. The
/// phone matches a Mac's repository to the account with the same provider, server, and login.
struct HostingAccount: Codable, Hashable, Identifiable, Sendable {
  enum Provider: String, Codable, CaseIterable, Sendable {
    case github = "GITHUB", gitlab = "GITLAB"

    var title: String {
      self == .github ? "GitHub" : "GitLab"
    }

    var defaultHost: String {
      self == .github ? "github.com" : "gitlab.com"
    }
  }

  let provider: Provider
  let serverHost: String
  let login: String
  /// The Mac that handed this sign-in over; forgetting that Mac deletes it.
  var macID: UUID?

  var id: String {
    "\(provider.rawValue)|\(serverHost)|\(login.lowercased())"
  }

  /// Sample data's sign-in, as Settings shows it; nothing is stored.
  static let sample = HostingAccount(provider: .github, serverHost: "github.com", login: "alex")

  var apiBase: URL {
    switch provider {
    // Validated hosts always form a URL.
    case .github: URL(string: serverHost == "github.com" ? "https://api.github.com" : "https://\(serverHost)/api/v3")!
    case .gitlab: URL(string: "https://\(serverHost)/api/v4")!
    }
  }

  func matches(provider: String, serverHost: String, login: String?) -> Bool {
    guard let login else { return false }
    return self.provider.rawValue == provider && self.serverHost == serverHost.lowercased()
      && self.login.caseInsensitiveCompare(login) == .orderedSame
  }

  /// A bare host name, optionally with a port; no scheme, path, or credentials.
  static func host(_ text: String) -> String? {
    let host = text.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    guard !host.isEmpty, host.utf8.count <= 253, let parts = URLComponents(string: "https://\(host)"),
          parts.host == host.split(separator: ":").first.map(String.init), parts.path.isEmpty, parts.user == nil, parts.query == nil,
          host.allSatisfy({ $0.isLetter || $0.isNumber || ".-:".contains($0) }) else { return nil }
    return host
  }
}

enum HostingAccountError: Error, LocalizedError, Equatable {
  case invalidServer, emptyToken, rejected, unreachable, storageUnavailable

  var errorDescription: String? {
    switch self {
    case .invalidServer: "Enter a server name such as github.com, without https:// or a path."
    case .emptyToken: "Paste a personal access token."
    case .rejected: "The server did not accept this token. Check that it is current and allowed to read repositories."
    case .unreachable: "The server could not be reached from this iPhone."
    case .storageUnavailable: "The token could not be saved in this iPhone's Keychain."
    }
  }
}

protocol HostingTokenStore {
  func token(for id: String) -> String?
  func save(_ token: String, for id: String) -> Bool
  func delete(_ id: String)
}

/// Tokens live in this device's Keychain only, readable while the phone is unlocked.
struct KeychainHostingTokens: HostingTokenStore {
  var service = "io.github.shifting-labs.shifting.iphone.hosting"

  func token(for id: String) -> String? {
    var query = query(id)
    query[kSecReturnData as String] = true
    query[kSecMatchLimit as String] = kSecMatchLimitOne
    var item: CFTypeRef?
    guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess, let data = item as? Data else { return nil }
    return String(data: data, encoding: .utf8)
  }

  func save(_ token: String, for id: String) -> Bool {
    delete(id)
    var addition = query(id)
    addition[kSecValueData as String] = Data(token.utf8)
    addition[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
    return SecItemAdd(addition as CFDictionary, nil) == errSecSuccess
  }

  func delete(_ id: String) {
    SecItemDelete(query(id) as CFDictionary)
  }

  private func query(_ id: String) -> [String: Any] {
    [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: id]
  }
}

/// Asks a Mac again for a sign-in it handed over once the host refuses it: one request per Mac at a time, shared by every
/// read refused meanwhile, and none for ten minutes after one goes unanswered, so an asleep Mac never causes a loop.
@MainActor
final class SignInRenewals {
  private var running: [UUID: Task<Bool, Never>] = [:]
  private var failedAt: [UUID: Date] = [:]

  func renew(_ macID: UUID, now: Date = .now, ask: @escaping @MainActor @Sendable () async -> Bool) async -> Bool {
    if let task = running[macID] {
      return await task.value
    }
    if let failed = failedAt[macID], now.timeIntervalSince(failed) < 600 {
      return false
    }
    let task = Task { await ask() }
    running[macID] = task
    let renewed = await task.value
    running[macID] = nil
    failedAt[macID] = renewed ? nil : now
    return renewed
  }

  func forgetFailures() {
    failedAt = [:]
  }
}

/// The account lists hold no secret; tokens are in the token store.
@MainActor
@Observable
final class HostingAccounts {
  private(set) var accounts: [HostingAccount] = []
  private(set) var jiraAccounts: [JiraAccount] = []
  /// Drop data read under the previous GitHub.com sign-in, even when a new token has the same login.
  @ObservationIgnored var onGitHubChange: (() -> Void)?

  var github: HostingAccount? {
    accounts.first { $0.provider == .github && $0.serverHost == "github.com" }
  }

  @ObservationIgnored private let defaults: UserDefaults
  @ObservationIgnored private let tokens: any HostingTokenStore
  @ObservationIgnored private let session: URLSession
  /// Tokens already read this run; every pull request read asks, and the Keychain is slow to.
  @ObservationIgnored private var remembered: [String: String] = [:]

  init(defaults: UserDefaults = .standard, tokens: any HostingTokenStore = KeychainHostingTokens(), session: URLSession = HostingHTTP.session) {
    self.defaults = defaults
    self.tokens = tokens
    self.session = session
    if !defaults.bool(forKey: "hostingLeftDiskCache") {
      // What earlier versions left in the system's cache: answers, each with the token they were asked with.
      URLCache.shared.removeAllCachedResponses()
      defaults.set(true, forKey: "hostingLeftDiskCache")
    }
    if let data = defaults.data(forKey: "hostingAccounts"), data.count <= 64 * 1024,
       let saved = try? JSONDecoder().decode([HostingAccount].self, from: data)
    {
      accounts = saved
    }
    if let data = defaults.data(forKey: "jiraAccounts"), data.count <= 64 * 1024,
       let saved = try? JSONDecoder().decode([JiraAccount].self, from: data)
    {
      jiraAccounts = saved
    }
  }

  /// The sign-in that reads a repository on this exact host: the one its Mac named when this iPhone has it, else the first one on
  /// that host, as Settings shows it.
  func account(provider: String, serverHost: String, login: String?) -> HostingAccount? {
    let here = accounts.filter { $0.provider.rawValue == provider && $0.serverHost == serverHost.lowercased() }
    return here.first { $0.matches(provider: provider, serverHost: serverHost, login: login) } ?? here.first
  }

  func token(for account: HostingAccount) -> String? {
    if let token = remembered[account.id] {
      return token
    }
    let token = tokens.token(for: account.id)
    remembered[account.id] = token
    return token
  }

  /// `watched` are the repositories whose private items may show on other repositories' pages.
  func client(for account: HostingAccount, watched: [ReadWorkspace] = []) -> (any HostingClient)? {
    guard let token = token(for: account) else { return nil }
    return switch account.provider {
    case .github: GitHubClient(account: account, token: token, session: session, watched: watched)
    case .gitlab: GitLabClient(account: account, token: token, session: session)
    }
  }

  /// Checks the token against the server's current-user endpoint before saving anything. `macID` names the Mac that
  /// handed the token over.
  @discardableResult
  func add(provider: HostingAccount.Provider, serverHost: String, token: String, from macID: UUID? = nil, canSave: () -> Bool = { true }) async throws -> HostingAccount {
    guard let host = HostingAccount.host(serverHost) else { throw HostingAccountError.invalidServer }
    let secret = token.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !secret.isEmpty else { throw HostingAccountError.emptyToken }
    let probe = HostingAccount(provider: provider, serverHost: host, login: "")
    var request = URLRequest(url: probe.apiBase.appending(path: "user"), timeoutInterval: 20)
    request.setValue("Bearer \(secret)", forHTTPHeaderField: "Authorization")
    request.setValue("application/json", forHTTPHeaderField: "Accept")
    let data: Data
    let response: URLResponse
    do { (data, response) = try await session.data(for: request) }
    catch { throw HostingAccountError.unreachable }
    guard let status = (response as? HTTPURLResponse)?.statusCode, (200 ..< 300).contains(status) else { throw HostingAccountError.rejected }
    struct User: Decodable { let login: String?; let username: String? }
    guard let user = try? JSONDecoder().decode(User.self, from: data), let login = provider == .github ? user.login : user.username,
          !login.isEmpty, login.utf8.count <= 256 else { throw HostingAccountError.rejected }
    guard canSave() else { throw CancellationError() }
    let account = HostingAccount(provider: provider, serverHost: host, login: login, macID: macID)
    guard tokens.save(secret, for: account.id) else { throw HostingAccountError.storageUnavailable }
    remembered[account.id] = secret
    let before = github
    accounts.removeAll { $0.id == account.id }
    accounts.append(account)
    if before != github || account.id == github?.id {
      onGitHubChange?()
    }
    save()
    return account
  }

  func remove(_ account: HostingAccount) {
    let before = github
    tokens.delete(account.id)
    remembered[account.id] = nil
    accounts.removeAll { $0.id == account.id }
    if before != github {
      onGitHubChange?()
    }
    save()
  }

  /// Deletes every sign-in that Mac handed over.
  func remove(from macID: UUID) {
    accounts.filter { $0.macID == macID }.forEach(remove)
    jiraAccounts.filter { $0.macID == macID }.forEach(remove)
  }

  /// A Mac's Jira accounts, in place of the ones it handed over before, so one it no longer has leaves this iPhone too.
  func setJira(_ signIns: [JiraSignIn], from macID: UUID) throws(HostingAccountError) {
    jiraAccounts.filter { $0.macID == macID }.forEach(remove)
    for signIn in signIns {
      let account = JiraAccount(signIn, from: macID)
      guard tokens.save(signIn.token, for: account.id) else { throw .storageUnavailable }
      remembered[account.id] = signIn.token
      jiraAccounts.append(account)
      saveJira()
    }
  }

  func remove(_ account: JiraAccount) {
    tokens.delete(account.id)
    remembered[account.id] = nil
    jiraAccounts.removeAll { $0.id == account.id }
    saveJira()
  }

  func client(for account: JiraAccount) -> JiraClient? {
    let secret = remembered[account.id] ?? tokens.token(for: account.id)
    remembered[account.id] = secret
    return secret.map { JiraClient(account: account, secret: $0, session: session) }
  }

  private func save() {
    if let data = try? JSONEncoder().encode(accounts) {
      defaults.set(data, forKey: "hostingAccounts")
    }
  }

  private func saveJira() {
    if let data = try? JSONEncoder().encode(jiraAccounts) {
      defaults.set(data, forKey: "jiraAccounts")
    }
  }
}
