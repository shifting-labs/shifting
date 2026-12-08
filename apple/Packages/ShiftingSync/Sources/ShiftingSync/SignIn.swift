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
    guard let data = Data(base64Encoded: sealed) else { throw PairingError.invalidData }
    let opened = try Sealing.open(data, with: key, info: Data("Shifting.signIn.v1\n\(requestID.uuidString.lowercased())".utf8))
    let signIns = try JSONDecoder().decode([SignIn].self, from: opened)
    guard (1 ... 16).contains(signIns.count), signIns.allSatisfy({ !$0.login.isEmpty && !$0.token.isEmpty }) else { throw PairingError.invalidData }
    return signIns
  }
}
