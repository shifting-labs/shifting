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
@testable import Shifting
import ShiftingSync
import Testing

@MainActor
struct SourceSynchronizationTests {
  @Test func aCompleteMarkerSuffixKeepsItsExactMacAndSource() async throws {
    let f = try SourceFixture()
    let marker = try f.marker(revision: 1)
    let checkpoint = try f.checkpoint(revision: 1, recent: [SourceCheckpoint.Reference(deletionID: marker.deletionID, revision: 1)])
    try await f.cloud.set(f.document(checkpoint))
    try await f.cloud.set(f.document(marker))
    let update = try await SourceUpdate.fetch(grant: f.grant, previous: f.progress(), via: f.cloud, now: f.now)
    #expect(!update.rebuild && update.deletions == [marker])
    #expect(update.progress.source == checkpoint.source)
    #expect(await f.cloud.writes == 0)
  }

  @Test func missingOrThirtyDayOldHistoryRebuildsWithoutInventingDeletedIDs() async throws {
    let f = try SourceFixture()
    let marker = try f.marker(revision: 1)
    let checkpoint = try f.checkpoint(revision: 1, recent: [SourceCheckpoint.Reference(deletionID: marker.deletionID, revision: 1)])
    try await f.cloud.set(f.document(checkpoint))
    let missing = try await SourceUpdate.fetch(grant: f.grant, previous: f.progress(), via: f.cloud, now: f.now)
    #expect(missing.rebuild && missing.deletions.isEmpty)
    try await f.cloud.set(f.document(marker))
    let stale = try await SourceUpdate.fetch(grant: f.grant, previous: f.progress(verifiedAt: f.now - SourceDeletion.retention), via: f.cloud, now: f.now)
    #expect(stale.rebuild && stale.deletions.isEmpty)
    #expect(await f.cloud.writes == 0)
  }

  @Test func aSignedButWrongMarkerCannotStandInForTheMissingSource() async throws {
    let f = try SourceFixture()
    let marker = try f.marker(revision: 2)
    let checkpoint = try f.checkpoint(revision: 1, recent: [SourceCheckpoint.Reference(deletionID: marker.deletionID, revision: 1)])
    try await f.cloud.set(f.document(checkpoint))
    try await f.cloud.set(f.document(marker))
    await #expect(throws: PairingError.invalidData) { try await SourceUpdate.fetch(grant: f.grant, previous: f.progress(), via: f.cloud, now: f.now) }
  }

  @Test func corruptSavedProgressCannotOverflowTheStaleClientCheck() throws {
    let f = try SourceFixture()
    let corrupt = try SourceProgress(source: SourceRevision(epoch: f.epoch, revision: 0), publishedAt: 0, digest: Data(count: 32), verifiedAt: Int64.min)
    #expect(!corrupt.isValid)
    #expect(corrupt.needsRebuild(at: f.now))
  }
}

private struct SourceFixture {
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let epoch = UUID()
  let scope = String(repeating: "a", count: 64)
  let now: Int64 = 2_000_000_000_000
  let cloud = SourceTestCloud()
  let grant: PairingGrant

  init() throws {
    grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: scope, macName: "Fixture Mac", macPublicKey: mac.publicIdentity.publicKey,
                             phoneID: phone.id, phoneName: "Fixture phone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now, expiresAt: now + 86_400_000,
                             revision: 1, status: .active)
  }

  func progress(verifiedAt: Int64? = nil) throws -> SourceProgress {
    try SourceProgress(source: SourceRevision(epoch: epoch, revision: 0), publishedAt: now - 1000, digest: Data(count: 32), verifiedAt: verifiedAt ?? now - 1000)
  }

  func checkpoint(revision: Int64, recent: [SourceCheckpoint.Reference]) throws -> SourceCheckpoint {
    try SourceCheckpoint(macID: mac.id, accountScope: scope, source: SourceRevision(epoch: epoch, revision: revision), recent: recent,
                         publishedAt: now, expiresAt: now + SourceDeletion.retention)
  }

  func marker(revision: Int64) throws -> SourceDeletion {
    try SourceDeletion(macID: mac.id, accountScope: scope, deletionID: UUID(), source: SourceRevision(epoch: epoch, revision: revision), kind: .conversation,
                       sourceID: UUID().uuidString, workspaceID: nil, deletedAt: now - 500, issuedAt: now, expiresAt: now + SourceDeletion.retention)
  }

  func document(_ value: SourceCheckpoint) throws -> CloudDocument {
    try CloudDocument(key: CloudDocument.key(.sourceCheckpoint, id: mac.id), kind: .sourceCheckpoint, macID: mac.id,
                      expiresAt: Date(timeIntervalSince1970: Double(value.expiresAt) / 1000), payload: mac.sign(payload: value.encoded(), purpose: .sourceCheckpoint).encoded())
  }

  func document(_ value: SourceDeletion) throws -> CloudDocument {
    try CloudDocument(key: CloudDocument.key(.sourceDeletion, id: value.deletionID), kind: .sourceDeletion, macID: mac.id,
                      expiresAt: Date(timeIntervalSince1970: Double(value.expiresAt) / 1000), payload: mac.sign(payload: value.encoded(), purpose: .sourceDeletion).encoded())
  }
}

private actor SourceTestCloud: CompanionCloud {
  private var records: [String: CloudDocument] = [:]
  private(set) var writes = 0
  func set(_ document: CloudDocument) {
    records[document.key] = document
  }

  func accountScope() -> String {
    String(repeating: "a", count: 64)
  }

  func ensureChangeSubscription(accountScope _: String, macID _: UUID) {}
  func document(for key: String, macID _: UUID, accountScope _: String) -> CloudDocument? {
    records[key]
  }

  func putDocument(_ document: CloudDocument, accountScope _: String) {
    writes += 1; records[document.key] = document
  }

  func removeDocument(_ key: String, macID _: UUID, accountScope _: String, matchingPayload _: Data?) {
    writes += 1; records.removeValue(forKey: key)
  }

  func contentBytes(accountScope _: String) -> Int64? {
    8192
  }

  func cleanExpiredDocuments(accountScope _: String) {}
}
