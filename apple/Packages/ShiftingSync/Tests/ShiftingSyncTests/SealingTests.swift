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
import ShiftingSync
import Testing

@Test func sealedBytesOpenOnlyWholeForTheirRecipientUseAndHeader() throws {
  let recipient = P256.KeyAgreement.PrivateKey()
  let info = Data("Shifting.test.v1\nrequest".utf8)
  let header = Data("from to id".utf8)
  let message = Data("a request".utf8)
  let sealed = try Sealing.seal(message, to: recipient.publicKey, info: info, authenticating: header)
  #expect(sealed.count == 91 + 12 + message.count + 16)
  #expect(try Sealing.open(sealed, with: recipient, info: info, authenticating: header) == message)
  // A fresh sender key and nonce each time.
  #expect(try Sealing.seal(message, to: recipient.publicKey, info: info, authenticating: header) != sealed)
  #expect(throws: (any Error).self) { try Sealing.open(sealed, with: P256.KeyAgreement.PrivateKey(), info: info, authenticating: header) }
  #expect(throws: (any Error).self) { try Sealing.open(sealed, with: recipient, info: Data("Shifting.test.v1\nanother".utf8), authenticating: header) }
  #expect(throws: (any Error).self) { try Sealing.open(sealed, with: recipient, info: info, authenticating: Data("from to other".utf8)) }
  #expect(throws: (any Error).self) { try Sealing.open(sealed.dropLast(), with: recipient, info: info, authenticating: header) }
  var changed = sealed
  changed[changed.count - 20] ^= 1
  #expect(throws: (any Error).self) { try Sealing.open(changed, with: recipient, info: info, authenticating: header) }
  #expect(throws: PairingError.invalidData) { try Sealing.open(sealed.prefix(91 + 12 + 16), with: recipient, info: info, authenticating: header) }
}

/// What this side seals the way a Mac seals sign-ins opens as sign-ins, so both sides keep one layout.
@Test func sealingMatchesTheSignInLayout() throws {
  let phone = P256.KeyAgreement.PrivateKey()
  let requestID = UUID()
  let signIns = Data(#"[{"provider":"GITHUB","serverHost":"github.com","login":"octo","token":"token"}]"#.utf8)
  let sealed = try Sealing.seal(signIns, to: phone.publicKey, info: Data("Shifting.signIn.v1\n\(requestID.uuidString.lowercased())".utf8))
  #expect(try SignIn.open(sealed.base64EncodedString(), key: phone, requestID: requestID).map(\.login) == ["octo"])
}
