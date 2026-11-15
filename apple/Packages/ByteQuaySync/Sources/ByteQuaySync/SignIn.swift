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
import CryptoKit
import Foundation

/// One of a Mac's GitHub or GitLab sign-ins, handed to a paired phone. The Mac seals the list to the phone's one-time
/// P-256 key: ECDH with a one-time Mac key, HKDF-SHA256 salted with that Mac key and bound to the request, then AES-256-GCM.
public struct SignIn: Codable, Equatable, Sendable {
  public let provider: String
  public let serverHost: String
  public let login: String
  public let token: String

  /// Opens what the Mac sealed for `requestID`: its one-time key as 91-byte X.509 DER, the 12-byte nonce, then the
  /// ciphertext and tag.
  public static func open(_ sealed: String, key: P256.KeyAgreement.PrivateKey, requestID: UUID) throws -> [SignIn] {
    guard let data = Data(base64Encoded: sealed), data.count > 91 + 12 + 16 else { throw PairingError.invalidData }
    let macKey = Data(data.prefix(91))
    let secret = try key.sharedSecretFromKeyAgreement(with: P256.KeyAgreement.PublicKey(derRepresentation: macKey))
    let symmetric = secret.hkdfDerivedSymmetricKey(using: SHA256.self, salt: macKey,
                                                   sharedInfo: Data("ByteQuay.signIn.v1\n\(requestID.uuidString.lowercased())".utf8), outputByteCount: 32)
    let signIns = try JSONDecoder().decode([SignIn].self, from: AES.GCM.open(AES.GCM.SealedBox(combined: Data(data.dropFirst(91))), using: symmetric))
    guard (1 ... 16).contains(signIns.count), signIns.allSatisfy({ !$0.login.isEmpty && !$0.token.isEmpty }) else { throw PairingError.invalidData }
    return signIns
  }
}
