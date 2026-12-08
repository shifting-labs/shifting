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

/// Sealing to one recipient's P-256 key-agreement key, the way a Mac seals sign-ins: ECDH with a one-time sender key, HKDF-SHA256
/// salted with that key's 91-byte X.509 DER and bound by an info line, then AES-256-GCM. The sealed bytes are the sender key's DER,
/// the 12-byte nonce, the ciphertext and the 16-byte tag. Each use has its own info line, so bytes sealed for one use never open
/// as another.
public enum Sealing {
  public static func seal(_ plaintext: Data, to recipient: P256.KeyAgreement.PublicKey, info: Data, authenticating header: Data = Data()) throws -> Data {
    let sender = P256.KeyAgreement.PrivateKey()
    let senderKey = sender.publicKey.derRepresentation
    let key = try symmetricKey(sender.sharedSecretFromKeyAgreement(with: recipient), senderKey: senderKey, info: info)
    guard let combined = try AES.GCM.seal(plaintext, using: key, authenticating: header).combined else { throw PairingError.invalidData }
    return senderKey + combined
  }

  public static func open(_ sealed: Data, with recipient: P256.KeyAgreement.PrivateKey, info: Data, authenticating header: Data = Data()) throws -> Data {
    guard sealed.count > 91 + 12 + 16 else { throw PairingError.invalidData }
    let senderKey = Data(sealed.prefix(91))
    let secret = try recipient.sharedSecretFromKeyAgreement(with: P256.KeyAgreement.PublicKey(derRepresentation: senderKey))
    return try AES.GCM.open(AES.GCM.SealedBox(combined: Data(sealed.dropFirst(91))), using: symmetricKey(secret, senderKey: senderKey, info: info),
                            authenticating: header)
  }

  /// The info line of an envelope one device sealed for another through a Remote server: bound to both devices and its ID, so the
  /// server can't redirect it or pass it off as another.
  public static func envelopeInfo(from: UUID, to: UUID, id: UUID) -> Data {
    Data("Shifting.envelope.v1\n\(from.uuidString.lowercased())\n\(to.uuidString.lowercased())\n\(id.uuidString.lowercased())".utf8)
  }

  private static func symmetricKey(_ secret: SharedSecret, senderKey: Data, info: Data) -> SymmetricKey {
    secret.hkdfDerivedSymmetricKey(using: SHA256.self, salt: senderKey, sharedInfo: info, outputByteCount: 32)
  }
}
