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

@Test(arguments: [CloudDocument.Kind.pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .pairingGrant, .macSnapshot, .remoteRequest, .remoteReceipt, .readInterest, .readProjection])
func cloudDocumentsRoundTripWithChargedMetadata(kind: CloudDocument.Kind) throws {
  let mac = UUID()
  let document = try CloudDocument(key: CloudDocument.key(kind, id: mac), kind: kind, macID: mac,
                                   expiresAt: Date(timeIntervalSince1970: 2_000_000_000), payload: Data("Public projection".utf8))
  let record = try documentRecord(document)
  #expect(try DocumentRecords.decode(record) == document)
  #expect(Set(record.allKeys()) == DocumentRecords.keys)
  #expect(try DocumentRecords.charge(record) > ProbeRecords.metadataCharge + Int64(document.payload.count))
  let charged = try ProbeRecords.nextBudget(current: ProbeRecords.budgetCharge, replacing: 0, with: DocumentRecords.charge(record))
  #expect(try ProbeRecords.nextBudget(current: charged, replacing: DocumentRecords.charge(record), with: 0) == ProbeRecords.budgetCharge)
}

@Test func cloudDocumentsRejectAliasesAndWrongMacSnapshotIdentity() throws {
  let mac = try #require(UUID(uuidString: "AAAAAAAA-0000-0000-0000-000000000001"))
  let expiry = Date(timeIntervalSince1970: 2_000_000_000)
  #expect(throws: CloudKitConnectionError.invalidCloudData) {
    try CloudDocument(key: "mac-" + mac.uuidString, kind: .macSnapshot, macID: mac, expiresAt: expiry, payload: Data([1]))
  }
  #expect(throws: CloudKitConnectionError.invalidCloudData) {
    try CloudDocument(key: CloudDocument.key(.macSnapshot, id: mac), kind: .macSnapshot, macID: UUID(), expiresAt: expiry, payload: Data([1]))
  }
  #expect(throws: CloudKitConnectionError.invalidCloudData) {
    try CloudDocument(key: CloudDocument.key(.pairingClaim, id: mac), kind: .pairingGrant, macID: mac, expiresAt: expiry, payload: Data([1]))
  }
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.id("account-budget") }
}

@Test func cloudDocumentsBoundPayloadAndRetentionFields() throws {
  let mac = UUID()
  let expiry = Date(timeIntervalSince1970: 2_000_000_000)
  for kind in [CloudDocument.Kind.pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .pairingGrant, .macSnapshot, .remoteRequest, .remoteReceipt, .readInterest, .readProjection] {
    #expect(throws: CloudKitConnectionError.invalidCloudData) {
      try CloudDocument(key: CloudDocument.key(kind, id: mac), kind: kind, macID: mac, expiresAt: expiry, payload: Data())
    }
    #expect(throws: CloudKitConnectionError.invalidCloudData) {
      try CloudDocument(key: CloudDocument.key(kind, id: mac), kind: kind, macID: mac, expiresAt: expiry,
                        payload: Data(repeating: 0, count: kind.maximumBytes + 1))
    }
  }
  for kind in [CloudDocument.Kind.pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .pairingGrant] {
    #expect(throws: CloudKitConnectionError.invalidCloudData) {
      try CloudDocument(key: CloudDocument.key(kind, id: mac), kind: kind, macID: mac, expiresAt: expiry,
                        retainWhileActive: true, payload: Data([1]))
    }
  }
  let retained = try CloudDocument(key: CloudDocument.key(.macSnapshot, id: mac), kind: .macSnapshot, macID: mac,
                                   expiresAt: expiry, retainWhileActive: true, payload: Data([1]))
  #expect(try DocumentRecords.decode(documentRecord(retained)).retainWhileActive)
  #expect(throws: CloudKitConnectionError.invalidCloudData) {
    try CloudDocument(key: retained.key, kind: retained.kind, macID: mac,
                      expiresAt: Date(timeIntervalSince1970: .infinity), payload: Data([1]))
  }
}

@Test func cloudDocumentsRejectUnknownFieldsVersionsAndNumericCoercion() throws {
  let document = try sampleDocument()
  let record = try documentRecord(document)
  record["unaccounted"] = "Extra content"
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.charge(record) }
  record["unaccounted"] = nil
  record["version"] = Int64(2)
  #expect(throws: CloudKitConnectionError.unsupportedVersion) { try DocumentRecords.decode(record) }
  record["version"] = NSNumber(value: true)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.decode(record) }
  record["version"] = Int64(1)
  record["retained"] = NSNumber(value: 0.5)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.decode(record) }
  record["retained"] = Int64(2)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.decode(record) }
  record["retained"] = Int64(0)
  record["macID"] = "not-a-Mac"
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.decode(record) }
}

@Test func cloudDocumentAccountingRejectsUnchargedReplacementAndFullBudget() throws {
  let document = try sampleDocument()
  let charge = try DocumentRecords.charge(documentRecord(document))
  #expect(throws: CloudKitConnectionError.invalidCloudData) {
    try ProbeRecords.nextBudget(current: ProbeRecords.budgetCharge, replacing: charge, with: charge)
  }
  #expect(throws: CloudKitConnectionError.storageFull) {
    try ProbeRecords.nextBudget(current: BudgetPolicy.contentLimitBytes, replacing: 0, with: charge)
  }
  #expect(try ProbeRecords.nextBudget(current: BudgetPolicy.contentLimitBytes, replacing: charge, with: charge) == BudgetPolicy.contentLimitBytes)
  let otherZone = CKRecord(recordType: DocumentRecords.recordType, recordID: CKRecord.ID(recordName: document.key))
  DocumentRecords.apply(document, to: otherZone)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.charge(otherZone) }
}

private func sampleDocument() throws -> CloudDocument {
  let mac = UUID()
  return try CloudDocument(key: CloudDocument.key(.macSnapshot, id: mac), kind: .macSnapshot, macID: mac,
                           expiresAt: Date(timeIntervalSince1970: 2_000_000_000), payload: Data([1, 2, 3]))
}

private func documentRecord(_ document: CloudDocument) throws -> CKRecord {
  let record = try CKRecord(recordType: DocumentRecords.recordType, recordID: DocumentRecords.id(document.key))
  DocumentRecords.apply(document, to: record)
  return record
}

@Test func viewBudgetIsAccountedSeparatelyAndNeverBorrowsCommandReserve() throws {
  let budget = ProjectionBudget.empty()
  let reserve = ProbeRecords.budgetCharge + ProjectionBudget.metadataCharge
  #expect(try ProjectionBudget.usedBytes(budget, accountBytes: reserve) == 0)
  try ProjectionBudget.replacing(budget, current: 0, oldCharge: 0, newCharge: BudgetPolicy.detailCacheLimitBytes)
  #expect(try ProjectionBudget.usedBytes(budget, accountBytes: reserve + BudgetPolicy.detailCacheLimitBytes) == BudgetPolicy.detailCacheLimitBytes)
  #expect(throws: CloudKitConnectionError.storageFull) {
    try ProjectionBudget.replacing(budget, current: BudgetPolicy.detailCacheLimitBytes, oldCharge: 0, newCharge: 1)
  }
  #expect(throws: CloudKitConnectionError.invalidCloudData) {
    try ProjectionBudget.usedBytes(budget, accountBytes: BudgetPolicy.detailCacheLimitBytes)
  }
  try ProjectionBudget.replacing(budget, current: BudgetPolicy.detailCacheLimitBytes, oldCharge: BudgetPolicy.detailCacheLimitBytes, newCharge: 0)
  #expect(try ProjectionBudget.usedBytes(budget, accountBytes: reserve) == 0)
  let ordinaryLimit = BudgetPolicy.contentLimitBytes - BudgetPolicy.commandReserveBytes
  #expect(throws: BudgetError.limitExceeded) { try BudgetPolicy.admitting(currentBytes: ordinaryLimit, withBytes: 1, preservingCommandReserve: true) }
  #expect(try BudgetPolicy.admitting(currentBytes: ordinaryLimit, withBytes: 1) == ordinaryLimit + 1)
  #expect(try BudgetPolicy.admitting(currentBytes: BudgetPolicy.contentLimitBytes, replacingBytes: 2, withBytes: 1, preservingCommandReserve: true) == BudgetPolicy.contentLimitBytes - 1)
}

@Test func pressureCannotEvictCommandsDecisionsOrUncertainReceipts() throws {
  let mac = UUID()
  for kind in [CloudDocument.Kind.pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .pairingGrant, .remoteRequest, .remoteReceipt] {
    let document = try CloudDocument(key: CloudDocument.key(kind, id: mac), kind: kind, macID: mac, expiresAt: .distantFuture, payload: Data([1]))
    #expect(document.mayUseCommandReserve)
    #expect(!document.pressureEvictable)
  }
  let active = try CloudDocument(key: CloudDocument.key(.macSnapshot, id: mac), kind: .macSnapshot, macID: mac, expiresAt: .distantFuture,
                                 retainWhileActive: true, payload: Data([1]))
  #expect(active.mayUseCommandReserve && !active.pressureEvictable)
  let detail = try CloudDocument(key: CloudDocument.key(.readProjection, id: mac), kind: .readProjection, macID: mac, expiresAt: .distantFuture, payload: Data([1]))
  #expect(!detail.mayUseCommandReserve && detail.pressureEvictable)
}

@Test func shortCodeOfferBelongsToItsMacAndAllExchangeDocumentsExpireInFiveMinutes() throws {
  let mac = UUID()
  #expect(throws: CloudKitConnectionError.invalidCloudData) {
    try CloudDocument(key: CloudDocument.key(.pairingOffer, id: UUID()), kind: .pairingOffer, macID: mac,
                      expiresAt: .distantFuture, payload: Data([1]))
  }
  for kind in [CloudDocument.Kind.pairingOffer, .pairingExchange, .pairingResponse] {
    #expect(kind.lifetime == 300)
    #expect(kind.maximumBytes == 8192)
  }
}
