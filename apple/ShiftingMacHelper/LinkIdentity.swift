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
import ShiftingSync
import Foundation
import Security

/// The link's TLS identity: a P-256 key and a self-signed certificate in this Mac's data protection keychain, made the first
/// time the link serves and removed when iPhone access is turned off. Nothing outside the link trusts it.
enum LinkIdentity {
  private static let tag = Data("io.github.shifting-labs.shifting.companion.link.v1".utf8)
  private static let label = "io.github.shifting-labs.shifting.companion.link.v1"

  /// The identity and the SHA-256 of its certificate, which the hello and welcome sign.
  static func loadOrCreate() throws -> (identity: SecIdentity, certificate: Data) {
    if let found = try find() {
      return found
    }
    remove()
    let attributes: [String: Any] = [
      kSecAttrKeyType as String: kSecAttrKeyTypeECSECPrimeRandom,
      kSecAttrKeySizeInBits as String: 256,
      kSecUseDataProtectionKeychain as String: true,
      kSecPrivateKeyAttrs as String: [
        kSecAttrIsPermanent as String: true,
        kSecAttrApplicationTag as String: tag,
        kSecAttrLabel as String: label,
        kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
      ],
    ]
    guard let key = SecKeyCreateRandomKey(attributes as CFDictionary, nil), let publicKey = SecKeyCopyPublicKey(key),
          let point = SecKeyCopyExternalRepresentation(publicKey, nil) as Data? else { throw HelperError.linkUnavailable }
    let der = try LinkCertificate.der(publicKey: point, serial: LinkProtocol.nonce().prefix(16), notBefore: .now.addingTimeInterval(-86400),
                                      notAfter: .now.addingTimeInterval(20 * 365 * 86400))
    { bytes in
      guard let signature = SecKeyCreateSignature(key, .ecdsaSignatureMessageX962SHA256, bytes as CFData, nil) as Data? else {
        throw HelperError.linkUnavailable
      }
      return signature
    }
    guard let certificate = SecCertificateCreateWithData(nil, der as CFData),
          SecItemAdd([kSecClass as String: kSecClassCertificate, kSecValueRef as String: certificate, kSecAttrLabel as String: label,
                      kSecUseDataProtectionKeychain as String: true] as CFDictionary, nil) == errSecSuccess,
          let found = try find() else { throw HelperError.linkUnavailable }
    return found
  }

  static func exists() -> Bool {
    (try? find()) != nil
  }

  static func remove() {
    SecItemDelete([kSecClass as String: kSecClassKey, kSecAttrApplicationTag as String: tag, kSecUseDataProtectionKeychain as String: true] as CFDictionary)
    SecItemDelete([kSecClass as String: kSecClassCertificate, kSecAttrLabel as String: label, kSecUseDataProtectionKeychain as String: true] as CFDictionary)
  }

  private static func find() throws -> (identity: SecIdentity, certificate: Data)? {
    var result: CFTypeRef?
    let status = SecItemCopyMatching([kSecClass as String: kSecClassIdentity, kSecAttrApplicationTag as String: tag,
                                      kSecUseDataProtectionKeychain as String: true, kSecReturnRef as String: true] as CFDictionary, &result)
    if status == errSecItemNotFound {
      return nil
    }
    guard status == errSecSuccess, let result, CFGetTypeID(result) == SecIdentityGetTypeID() else { throw HelperError.linkUnavailable }
    let identity = result as! SecIdentity
    var certificate: SecCertificate?
    guard SecIdentityCopyCertificate(identity, &certificate) == errSecSuccess, let certificate else { throw HelperError.linkUnavailable }
    return (identity, LinkProtocol.certificateHash(SecCertificateCopyData(certificate) as Data))
  }
}
