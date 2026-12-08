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

/// The Mac's Java code sealed this fixture; its own test opens the same file.
@Test func opensWhatTheMacSealedOnlyForItsRequest() throws {
  struct Fixture: Decodable { let phoneKey: Data; let requestID: UUID; let sealed: String; let signIns: [SignIn] }
  let url = try #require(Bundle.module.url(forResource: "sign-in-seal", withExtension: "json", subdirectory: "Fixtures"))
  let fixture = try JSONDecoder().decode(Fixture.self, from: Data(contentsOf: url))
  let key = try P256.KeyAgreement.PrivateKey(rawRepresentation: fixture.phoneKey)
  #expect(try SignIn.open(fixture.sealed, key: key, requestID: fixture.requestID) == fixture.signIns)
  #expect(fixture.signIns.map(\.serverHost) == ["github.com", "gitlab.example.com"])
  #expect(throws: (any Error).self) { try SignIn.open(fixture.sealed, key: key, requestID: UUID()) }
  #expect(throws: (any Error).self) { try SignIn.open(fixture.sealed, key: P256.KeyAgreement.PrivateKey(), requestID: fixture.requestID) }
  let result = try RequestReceipt.Result(kind: .signIn, id: "accounts", sealed: fixture.sealed)
  #expect(try JSONDecoder().decode(RequestReceipt.Result.self, from: JSONEncoder().encode(result)) == result)
  #expect(throws: PairingError.invalidData) { try RequestReceipt.Result(kind: .signIn, id: "accounts", sealed: "not base64!") }
}
