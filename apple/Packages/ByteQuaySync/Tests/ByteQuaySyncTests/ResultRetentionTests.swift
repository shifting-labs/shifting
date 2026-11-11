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
@testable import ByteQuaySync
import Foundation
import Testing

@Test func signedResultDeadlineCannotBeExtendedByTransportRenewal() throws {
  let now: Int64 = 1_800_000_000_000
  let scope = String(repeating: "a", count: 64)
  let interest = try ReadInterest(grantID: UUID(), phoneID: UUID(), destinationMacID: UUID(), accountScope: scope,
                                  createdAt: now, expiresAt: now + 300_000, query: .task(workspaceID: "workspace", taskID: UUID().uuidString))
  let bytes = try JSONSerialization.data(withJSONObject: ["generatedAt": now, "latestResult": ["text": "Stored result", "expiresAt": now + 1000]])
  let first = try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: now, status: .ok, data: bytes)
  let renewed = try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: now + 500, status: .ok, data: bytes)
  #expect(first.expiresAt == now + 1000 && renewed.expiresAt == first.expiresAt)
  #expect(throws: PairingError.expired) { try renewed.checkCurrent(now: now + 1000) }
  #expect(throws: PairingError.invalidData) { try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: now + 1000, status: .ok, data: bytes) }
  var wire = try #require(JSONSerialization.jsonObject(with: first.encoded()) as? [String: Any])
  wire["expiresAt"] = now + 900_000
  #expect(throws: PairingError.invalidData) { try ReadProjection.decode(JSONSerialization.data(withJSONObject: wire)) }
}

@Test func activeResultsRenewAndExpiredIdentityRowsDoNotExpireTheWholeView() throws {
  let now: Int64 = 1_800_000_000_000
  let interest = try ReadInterest(grantID: UUID(), phoneID: UUID(), destinationMacID: UUID(), accountScope: String(repeating: "a", count: 64),
                                  createdAt: now, expiresAt: now + 300_000, query: .taskResults(workspaceID: "workspace"))
  let body: [String: Any] = ["generatedAt": now, "results": [["text": NSNull(), "expiresAt": now - 1], ["text": "Active result", "expiresAt": now + 86_400_000]]]
  let projection = try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: now, status: .ok, data: JSONSerialization.data(withJSONObject: body))
  #expect(try projection.displayExpiresAt == now + 86_400_000)
  #expect(projection.expiresAt == now + 900_000)
  for invalid in [true, 1.5, NSNull()] as [Any] {
    let malformed: [String: Any] = ["generatedAt": now, "results": [["text": "Result", "expiresAt": invalid]]]
    #expect(throws: PairingError.invalidData) { try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: now, status: .ok, data: JSONSerialization.data(withJSONObject: malformed)) }
  }
  let missing = Data("{\"generatedAt\":1800000000000,\"results\":[{\"text\":\"Result\"}]}".utf8)
  #expect(throws: PairingError.invalidData) { try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: now, status: .ok, data: missing) }
}

@Test func cardAndConversationDeadlinesCannotRenewThroughFreshViewLeases() throws {
  let now: Int64 = 1_800_000_000_000
  let conversation = UUID().uuidString
  let cases: [(ReadQuery, [String: Any])] = [
    (.pullRequests(workspaceID: "workspace", page: 1, pageSize: 30), ["pullRequests": [["expiresAt": now + 1000], ["expiresAt": NSNull()]]]),
    (.taskResults(workspaceID: "workspace"), ["results": [["text": NSNull(), "expiresAt": now - 1, "cardExpiresAt": now + 1000]]]),
    (.conversations, ["conversations": [["expiresAt": now + 1000]]]),
    (.messages(conversationID: conversation, limit: 50), ["conversation": ["expiresAt": now + 1000]]),
  ]
  for (query, value) in cases {
    let interest = try ReadInterest(grantID: UUID(), phoneID: UUID(), destinationMacID: UUID(), accountScope: String(repeating: "a", count: 64),
                                    createdAt: now, expiresAt: now + 300_000, query: query)
    var body = value
    body["generatedAt"] = now
    let bytes = try JSONSerialization.data(withJSONObject: body)
    let first = try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: now, status: .ok, data: bytes)
    let renewed = try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: now + 500, status: .ok, data: bytes)
    #expect(first.expiresAt == now + 1000 && renewed.expiresAt == first.expiresAt)
    #expect(throws: PairingError.invalidData) { try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: now + 1000, status: .ok, data: bytes) }
    var wire = try #require(JSONSerialization.jsonObject(with: first.encoded()) as? [String: Any])
    wire["expiresAt"] = now + 900_000
    #expect(throws: PairingError.invalidData) { try ReadProjection.decode(JSONSerialization.data(withJSONObject: wire)) }
  }
}
