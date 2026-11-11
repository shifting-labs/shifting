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
import CloudKit
import Foundation
import Testing

@Test func sourceCleanupRemovesOnlyOlderSignedViewsAndDebitsBothBudgets() async throws {
  let f = try SourceCleanupFixture()
  let older = try f.view(revision: 1)
  let current = try f.view(revision: 2)
  let newer = try f.view(revision: 3)
  let other = try f.view(revision: 1, signer: DeviceIdentity())
  let wrongScope = try f.view(revision: 1, scope: String(repeating: "b", count: 64))
  let request = try CloudDocument(key: CloudDocument.key(.remoteRequest, id: UUID()), kind: .remoteRequest, macID: f.mac.id,
                                  expiresAt: .now.addingTimeInterval(300), payload: Data([1]))
  let protected = try CloudDocument(key: CloudDocument.key(.remoteReceipt, id: UUID()), kind: .remoteReceipt, macID: f.mac.id,
                                    expiresAt: .now.addingTimeInterval(300), retainWhileActive: true, payload: Data([1]))
  let cloud = try CleanupCloud([older, current, newer, other, wrongScope, request, protected], source: f.source)
  let before = await cloud.usage
  var cleanup = try f.cleanup()
  try await cloud.sweep(&cleanup)
  #expect(cleanup.isComplete)
  #expect(await cloud.keys == Set([current, newer, other, wrongScope, request, protected].map(\.key)))
  let charge = try CleanupCloud.charge(older)
  #expect(await cloud.usage == before - charge)
  #expect(try await cloud.viewUsage == before - 8192 - (CleanupCloud.charge(request)) - (CleanupCloud.charge(protected)) - charge)
}

@Test func sourceCleanupLimitsEachPageAndResumesBeforeAdvancing() async throws {
  let f = try SourceCleanupFixture()
  let documents = try (0 ..< 9).map { _ in try f.view(revision: 1) }
  let cloud = try CleanupCloud(documents, source: f.source)
  var cleanup = try f.cleanup()
  try await cloud.sweep(&cleanup)
  #expect(!cleanup.isComplete)
  #expect(await cloud.keys.count == 1)
  try await cloud.sweep(&cleanup)
  #expect(cleanup.isComplete)
  #expect(await cloud.keys.isEmpty)
  #expect(await cloud.usage == 8192)
  #expect(await cloud.viewUsage == 0)
  #expect(await cloud.requestedCursors.count == 2)
  #expect(await cloud.requestedCursors.allSatisfy { $0 == nil })
}

@Test func sourceCleanupPreservesAConcurrentReplacementAndStopsAtANewCheckpoint() async throws {
  let f = try SourceCleanupFixture()
  let older = try f.view(revision: 1)
  let cloud = try CleanupCloud([older], source: f.source)
  let replacement = try f.view(revision: 3, phone: ReadProjection.decode(SignedPayload.decode(older.payload).payload).phoneID)
  await cloud.replaceBeforeDeletion(replacement)
  var cleanup = try f.cleanup()
  try await cloud.sweep(&cleanup)
  #expect(await cloud.keys == [replacement.key])
  #expect(await cloud.removed.isEmpty)

  let changed = try CleanupCloud([older], source: SourceRevision(epoch: f.source.epoch, revision: 3))
  cleanup = try f.cleanup()
  await #expect(throws: CloudKitConnectionError.cleanupPending) { try await changed.sweep(&cleanup) }
  #expect(await changed.removed.isEmpty)
  #expect(!cleanup.isComplete)
}

@Test func sourceCleanupRequiresIndependentMacSignatureAndCanRebuildAfterCursorReset() async throws {
  let f = try SourceCleanupFixture()
  let oldEpoch = try f.view(revision: 1, epoch: UUID())
  let valid = try f.view(revision: 1)
  let payload = try SignedPayload.decode(valid.payload).payload
  let forged = try CloudDocument(key: valid.key, kind: .readProjection, macID: f.mac.id, expiresAt: valid.expiresAt,
                                 payload: DeviceIdentity().sign(payload: payload, purpose: .readProjection).encoded())
  let cloud = try CleanupCloud([oldEpoch, forged], source: f.source)
  var cleanup = try f.cleanup()
  await cloud.resetNextPage()
  await #expect(throws: CloudKitConnectionError.cleanupPending) { try await cloud.sweep(&cleanup) }
  #expect(await cloud.removed.isEmpty)
  try await cloud.sweep(&cleanup)
  #expect(cleanup.isComplete)
  #expect(await cloud.keys == [forged.key])
}

@Test(arguments: [false, true], [false, true])
func sourceCleanupResumesInterruptedDeletionWithoutDoubleRefund(afterCommit: Bool, restart: Bool) async throws {
  let f = try SourceCleanupFixture()
  let obsolete = try (0 ..< 3).map { _ in try f.view(revision: 1) }.sorted { $0.key < $1.key }
  let current = try f.view(revision: 2)
  let other = try f.view(revision: 1, signer: DeviceIdentity())
  let request = try CloudDocument(key: CloudDocument.key(.remoteRequest, id: UUID()), kind: .remoteRequest, macID: f.mac.id,
                                  expiresAt: .now.addingTimeInterval(300), payload: Data([1]))
  let receipt = try CloudDocument(key: CloudDocument.key(.remoteReceipt, id: UUID()), kind: .remoteReceipt, macID: f.mac.id,
                                  expiresAt: .now.addingTimeInterval(300), retainWhileActive: true, payload: Data([2]))
  let retained = [current, other, request, receipt]
  let cloud = try CleanupCloud(obsolete + retained, source: f.source)
  let before = await cloud.usage
  await cloud.interruptRemoval(of: obsolete[1].key, afterCommit: afterCommit)
  var cleanup = try f.cleanup()

  await #expect(throws: CloudKitConnectionError.cleanupPending) { try await cloud.sweep(&cleanup) }
  #expect(!cleanup.isComplete)
  let removedBeforeRetry = afterCommit ? 2 : 1
  let chargedRemoval = try obsolete.prefix(removedBeforeRetry).reduce(0) { try $0 + CleanupCloud.charge($1) }
  #expect(await cloud.usage == before - chargedRemoval)
  #expect(await cloud.removed.count == removedBeforeRetry)

  if restart {
    cleanup = try f.cleanup()
  }
  try await cloud.sweep(&cleanup)
  #expect(cleanup.isComplete)
  #expect(await cloud.keys == Set(retained.map(\.key)))
  #expect(await cloud.removed.count == obsolete.count)
  #expect(await Set(cloud.removed) == Set(obsolete.map(\.key)))
  #expect(try await cloud.usage == 8192 + retained.reduce(0) { try $0 + CleanupCloud.charge($1) })
  #expect(try await cloud.viewUsage == CleanupCloud.charge(current) + CleanupCloud.charge(other))
  #expect(await cloud.requestedCursors == [nil, nil])
}

@Test(arguments: [CloudKitConnectionError.connectionFailed, .temporarilyUnavailable, .storageFull])
func sourceCleanupRetainsUnfinishedPageAfterReadFailure(failure: CloudKitConnectionError) async throws {
  let f = try SourceCleanupFixture()
  let obsolete = try (0 ..< 3).map { _ in try f.view(revision: 1) }.sorted { $0.key < $1.key }
  let cloud = try CleanupCloud(obsolete, source: f.source)
  await cloud.failLoad(of: obsolete[1].key, with: failure)
  var cleanup = try f.cleanup()

  await #expect(throws: failure) { try await cloud.sweep(&cleanup) }
  #expect(!cleanup.isComplete)
  #expect(await cloud.removed == [obsolete[0].key])
  try await cloud.sweep(&cleanup)
  #expect(cleanup.isComplete)
  #expect(await cloud.keys.isEmpty)
  #expect(await cloud.usage == 8192)
  #expect(await cloud.viewUsage == 0)
  #expect(await cloud.removed.count == obsolete.count)
  #expect(await cloud.requestedCursors == [nil, nil])
}

private struct SourceCleanupFixture {
  let mac = DeviceIdentity()
  let scope = String(repeating: "a", count: 64)
  let source: SourceRevision
  init() throws {
    source = try SourceRevision(epoch: UUID(), revision: 2)
  }

  func cleanup() throws -> SourceViewCleanup {
    try SourceViewCleanup(source: source, mac: mac.publicIdentity, accountScope: scope)
  }

  func view(revision: Int64, epoch: UUID? = nil, signer: DeviceIdentity? = nil, scope: String? = nil, phone: UUID = UUID()) throws -> CloudDocument {
    let mac = signer ?? mac
    let scope = scope ?? self.scope
    let now: Int64 = 1_800_000_000_000
    let interest = try ReadInterest(grantID: UUID(), phoneID: phone, destinationMacID: mac.id, accountScope: scope,
                                    createdAt: now, expiresAt: now + 300_000, query: .catalog)
    let projection = try ReadProjection(source: SourceRevision(epoch: epoch ?? source.epoch, revision: revision), interest: interest,
                                        generatedAt: now, status: .ok, data: Data("{\"version\":1}".utf8))
    return try CloudDocument(key: CloudDocument.key(.readProjection, id: interest.cacheID), kind: .readProjection, macID: mac.id,
                             expiresAt: Date(timeIntervalSince1970: Double(projection.expiresAt) / 1000),
                             payload: mac.sign(payload: projection.encoded(), purpose: .readProjection).encoded())
  }
}

private actor CleanupCloud {
  var documents: [String: CloudDocument]
  let source: SourceRevision
  var usage: Int64
  var viewUsage: Int64
  var requestedCursors: [Data?] = []
  var removed: [String] = []
  var replacement: CloudDocument?
  var resets = false
  var interruptedRemoval: (key: String, afterCommit: Bool)?
  var failedLoad: (key: String, error: CloudKitConnectionError)?
  var keys: Set<String> {
    Set(documents.keys)
  }

  init(_ values: [CloudDocument], source: SourceRevision) throws {
    documents = Dictionary(uniqueKeysWithValues: values.map { ($0.key, $0) })
    self.source = source
    usage = try 8192 + values.reduce(0) { try $0 + Self.charge($1) }
    viewUsage = try values.filter { $0.kind == .readProjection }.reduce(0) { try $0 + Self.charge($1) }
  }

  static func charge(_ document: CloudDocument) throws -> Int64 {
    let record = try DocumentRecords.id(document.key)
    let value = CKRecord(recordType: DocumentRecords.recordType, recordID: record)
    DocumentRecords.apply(document, to: value)
    return try DocumentRecords.charge(value)
  }

  func replaceBeforeDeletion(_ value: CloudDocument) {
    replacement = value
  }

  func resetNextPage() {
    resets = true
  }

  func interruptRemoval(of key: String, afterCommit: Bool) {
    interruptedRemoval = (key, afterCommit)
  }

  func failLoad(of key: String, with error: CloudKitConnectionError) {
    failedLoad = (key, error)
  }

  func load(_ key: String) throws -> CloudDocument? {
    if let failedLoad, failedLoad.key == key {
      self.failedLoad = nil
      throw failedLoad.error
    }
    return documents[key]
  }

  func page(_ cursor: Data?) -> CloudDocumentPage? {
    requestedCursors.append(cursor)
    if resets {
      resets = false; return nil
    }
    return CloudDocumentPage(documents: documents.values.sorted { $0.key < $1.key }.map {
      CloudDocumentChange(key: $0.key, kind: $0.kind, macID: $0.macID, expiresAt: $0.expiresAt)
    }, deletedKeys: [], cursor: Data([1]), moreComing: false)
  }

  func remove(_ key: String, payload: Data) throws {
    let interruption = interruptedRemoval?.key == key ? interruptedRemoval : nil
    if let interruption {
      interruptedRemoval = nil
      if !interruption.afterCommit {
        throw CloudKitConnectionError.cleanupPending
      }
    }
    if let replacement {
      documents[key] = replacement
      self.replacement = nil
    }
    guard let existing = documents[key], existing.payload == payload else { return }
    let charge = try Self.charge(existing)
    usage -= charge
    viewUsage -= charge
    documents[key] = nil
    removed.append(key)
    if interruption != nil {
      throw CloudKitConnectionError.cleanupPending
    }
  }

  nonisolated func sweep(_ cleanup: inout SourceViewCleanup) async throws {
    try await cleanup.sweep(fetch: { await self.page($0) }, load: { try await self.load($0) }, current: { self.source }, remove: { try await self.remove($0, payload: $1) })
  }
}
