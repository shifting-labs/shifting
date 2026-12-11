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

/// Jira accounts open in the shape the Mac writes, an absent field as null; one that names both or neither way of signing in, or
/// a site that isn't https, is refused whole.
@Test func opensJiraAccountsAsTheMacWritesThem() throws {
  let phone = P256.KeyAgreement.PrivateKey()
  let requestID = UUID()
  let seal = { (json: String) in
    try Sealing.seal(Data(json.utf8), to: phone.publicKey, info: Data("Shifting.signIn.v1\n\(requestID.uuidString.lowercased())".utf8)).base64EncodedString()
  }
  let site = #"{"cloudID":"11111111-2222-3333-4444-555555555555","name":"Example","url":"https://example.atlassian.net"}"#
  let token = #"{"connectionID":"token","name":"Sample User","email":"dev@example.com","broker":null,"token":"api-token","sites":[\#(site)]}"#
  let browser = #"{"connectionID":"browser","name":"Sample User","email":null,"broker":"https://jira-auth.example.com","token":"key","sites":[\#(site)]}"#
  let opened = try JiraSignIn.open(seal("[\(token),\(browser)]"), key: phone, requestID: requestID)
  #expect(opened.map(\.connectionID) == ["token", "browser"])
  #expect(opened.map(\.email) == ["dev@example.com", nil])
  #expect(opened.last?.sites.first?.url == "https://example.atlassian.net")
  let both = browser.replacingOccurrences(of: #""email":null"#, with: #""email":"dev@example.com""#)
  #expect(throws: PairingError.invalidData) { try JiraSignIn.open(seal("[\(both)]"), key: phone, requestID: requestID) }
  let plain = token.replacingOccurrences(of: "https://example", with: "http://example")
  #expect(throws: PairingError.invalidData) { try JiraSignIn.open(seal("[\(plain)]"), key: phone, requestID: requestID) }
  #expect(throws: (any Error).self) { try JiraSignIn.open(seal("[\(token)]"), key: phone, requestID: UUID()) }
}
