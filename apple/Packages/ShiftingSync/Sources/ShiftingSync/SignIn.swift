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
#if canImport(CryptoKit)
  import CryptoKit
#else
  import Crypto
#endif
import Foundation

/// One of a Mac's GitHub or GitLab sign-ins, handed to a paired phone. The Mac seals the list to the phone's one-time
/// P-256 key: ECDH with a one-time Mac key, HKDF-SHA256 salted with that Mac key and bound to the request, then AES-256-GCM.
public struct SignIn: Codable, Equatable, Sendable {
  public let provider: String
  public let serverHost: String
  public let login: String
  public let token: String

  /// Opens what the Mac sealed for `requestID`, base64 of `Sealing`'s bytes.
  public static func open(_ sealed: String, key: P256.KeyAgreement.PrivateKey, requestID: UUID) throws -> [SignIn] {
    let signIns = try JSONDecoder().decode([SignIn].self, from: opened(sealed, key: key, requestID: requestID))
    guard (1 ... 16).contains(signIns.count), signIns.allSatisfy({ !$0.login.isEmpty && !$0.token.isEmpty }) else { throw PairingError.invalidData }
    return signIns
  }

  static func opened(_ sealed: String, key: P256.KeyAgreement.PrivateKey, requestID: UUID) throws -> Data {
    guard let data = Data(base64Encoded: sealed) else { throw PairingError.invalidData }
    return try Sealing.open(data, with: key, info: Data("Shifting.signIn.v1\n\(requestID.uuidString.lowercased())".utf8))
  }
}

/// One of a Mac's Jira accounts, handed to a paired phone sealed as ``SignIn`` is, under the Mac's connection ID, which a new
/// ticket the phone asks that Mac for names. An API token signs in with its account's `email`; a browser-made connection has
/// none and asks the Jira sign-in service at `broker` for each access token, with `token` as its key.
public struct JiraSignIn: Codable, Equatable, Sendable {
  public struct Site: Codable, Hashable, Sendable {
    public let cloudID: String
    public let name: String
    /// The site's https origin, such as https://example.atlassian.net.
    public let url: String
  }

  public let connectionID: String
  /// The account's display name.
  public let name: String
  public let email: String?
  public let broker: String?
  public let token: String
  public let sites: [Site]

  public static func open(_ sealed: String, key: P256.KeyAgreement.PrivateKey, requestID: UUID) throws -> [JiraSignIn] {
    let signIns = try JSONDecoder().decode([JiraSignIn].self, from: SignIn.opened(sealed, key: key, requestID: requestID))
    guard (1 ... 16).contains(signIns.count), signIns.allSatisfy(\.isValid) else { throw PairingError.invalidData }
    return signIns
  }

  private var isValid: Bool {
    let https = { (text: String) in URLComponents(string: text).map { $0.scheme == "https" && $0.host?.isEmpty == false && $0.user == nil } ?? false }
    return !connectionID.isEmpty && connectionID.utf8.count <= 128 && !token.isEmpty && token.utf8.count <= 16384 && !name.isEmpty
      && (email == nil) != (broker == nil) && broker.map(https) ?? true && (1 ... 30).contains(sites.count)
      && sites.allSatisfy { !$0.cloudID.isEmpty && $0.cloudID.utf8.count <= 128 && https($0.url) }
  }
}
