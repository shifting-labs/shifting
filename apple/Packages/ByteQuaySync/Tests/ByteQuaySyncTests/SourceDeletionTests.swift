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

@Test func deletionsAuthenticateExactSourceAndLease() throws {
  let mac = DeviceIdentity()
  let scope = String(repeating: "a", count: 64)
  let source = try SourceRevision(epoch: UUID(), revision: 7)
  let marker = try SourceDeletion(macID: mac.id, accountScope: scope, deletionID: UUID(), source: source, kind: .task,
                                  sourceID: UUID().uuidString, workspaceID: "workspace", deletedAt: 1000,
                                  issuedAt: 2000, expiresAt: 2000 + SourceDeletion.retention)
  let signed = try mac.sign(payload: marker.encoded(), purpose: .sourceDeletion)
  #expect(try signed.verifiedSourceDeletion(mac: mac.publicIdentity, accountScope: scope, now: 3000) == marker)
  #expect(throws: PairingError.wrongAccount) {
    try signed.verifiedSourceDeletion(mac: mac.publicIdentity, accountScope: String(repeating: "b", count: 64), now: 3000)
  }
  #expect(throws: PairingError.expired) {
    try signed.verifiedSourceDeletion(mac: mac.publicIdentity, accountScope: scope, now: marker.expiresAt)
  }
  let wrongPurpose = try mac.sign(payload: marker.encoded(), purpose: .macSnapshot)
  #expect(throws: PairingError.invalidSignature) {
    try wrongPurpose.verifiedSourceDeletion(mac: mac.publicIdentity, accountScope: scope, now: 3000)
  }
  let document = try CloudDocument(key: CloudDocument.key(.sourceDeletion, id: marker.deletionID), kind: .sourceDeletion,
                                   macID: mac.id, expiresAt: Date(timeIntervalSince1970: Double(marker.expiresAt) / 1000), payload: signed.encoded())
  #expect(document.mayUseCommandReserve)
  #expect(!document.pressureEvictable)
}

@Test func checkpointsRequireACompleteContiguousCatchupOrARebuild() throws {
  let epoch = UUID()
  let rows = (4 ... 6).map { SourceCheckpoint.Reference(deletionID: UUID(), revision: Int64($0)) }
  let checkpoint = try SourceCheckpoint(macID: UUID(), accountScope: String(repeating: "a", count: 64),
                                        source: SourceRevision(epoch: epoch, revision: 6), recent: rows, publishedAt: 2000, expiresAt: 5000)
  #expect(try checkpoint.missing(after: SourceRevision(epoch: epoch, revision: 3)) == rows)
  #expect(try checkpoint.missing(after: SourceRevision(epoch: epoch, revision: 6)) == [])
  #expect(try checkpoint.missing(after: SourceRevision(epoch: epoch, revision: 2)) == nil)
  #expect(try checkpoint.missing(after: SourceRevision(epoch: epoch, revision: 7)) == nil)
  #expect(try checkpoint.missing(after: SourceRevision(epoch: UUID(), revision: 6)) == nil)
  #expect(checkpoint.missing(after: nil) == nil)
  #expect(try SourceCheckpoint.decode(checkpoint.encoded()) == checkpoint)
  #expect(!checkpoint.needsRenewal(at: 2000 + 120_000))
  #expect(!checkpoint.needsRenewal(at: 2000 + 86_400_000 - 1))
  #expect(checkpoint.needsRenewal(at: 2000 + 86_400_000))
}

@Test func deletionBoundsRejectPathsUnknownFieldsAndWrongWorkspace() throws {
  let scope = String(repeating: "a", count: 64)
  let source = try SourceRevision(epoch: UUID(), revision: 1)
  #expect(throws: PairingError.invalidData) {
    try SourceDeletion(macID: UUID(), accountScope: scope, deletionID: UUID(), source: source, kind: .workspace,
                       sourceID: "workspace", workspaceID: "other", deletedAt: 1000, issuedAt: 2000, expiresAt: 2000 + SourceDeletion.retention)
  }
  #expect(throws: PairingError.invalidData) {
    try SourceDeletion(macID: UUID(), accountScope: scope, deletionID: UUID(), source: source, kind: .conversation,
                       sourceID: "/local/path", workspaceID: nil, deletedAt: 1000, issuedAt: 2000, expiresAt: 2000 + SourceDeletion.retention)
  }
  #expect(throws: PairingError.invalidData) { try SourceRevision(epoch: UUID(), revision: 9_007_199_254_740_992) }
  let checkpoint = try SourceCheckpoint(macID: UUID(), accountScope: scope, source: source, recent: [], publishedAt: 2000, expiresAt: 5000)
  var object = try #require(JSONSerialization.jsonObject(with: checkpoint.encoded()) as? [String: Any])
  object["logs"] = "not permitted"
  #expect(throws: PairingError.invalidData) { try SourceCheckpoint.decode(JSONSerialization.data(withJSONObject: object, options: [.sortedKeys])) }
}
