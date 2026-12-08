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
// swiftformat:options --ifdef no-indent
#if canImport(CloudKit)
import CloudKit
import Foundation
@testable import ShiftingSync
import Testing

@Test(arguments: [CloudDocument.Kind.pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .pairingGrant, .macSnapshot, .remoteRequest, .remoteReceipt, .readInterest, .readProjection,
                  .remoteServer])
func cloudDocumentsRoundTripWithTheirPayloadSize(kind: CloudDocument.Kind) throws {
  let mac = UUID()
  let document = try CloudDocument(key: CloudDocument.key(kind, id: mac), kind: kind, macID: mac,
                                   expiresAt: Date(timeIntervalSince1970: 2_000_000_000), payload: Data("Public projection".utf8))
  let record = try documentRecord(document)
  #expect(try DocumentRecords.decode(record) == document)
  #expect(Set(record.allKeys()) == DocumentRecords.keys)
  #expect(ProbeRecords.integer(record["size"]) == Int64(document.payload.count))
  #expect(record["payload"] == nil)
  #expect(record.encryptedValues["payload"] as? Data == document.payload)
}

@Test func cloudDocumentsRejectAnUnencryptedPayload() throws {
  let document = try sampleDocument()
  let record = try documentRecord(document)
  record.encryptedValues["payload"] = nil
  record["payload"] = document.payload
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.decode(record) }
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
  // A Mac's server note is its own, as its status is.
  #expect(throws: CloudKitConnectionError.invalidCloudData) {
    try CloudDocument(key: CloudDocument.key(.remoteServer, id: mac), kind: .remoteServer, macID: UUID(), expiresAt: expiry, payload: Data([1]))
  }
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.id("account-budget", macID: mac) }
}

@Test func cloudDocumentsBoundPayloadAndRetentionFields() throws {
  let mac = UUID()
  let expiry = Date(timeIntervalSince1970: 2_000_000_000)
  for kind in [CloudDocument.Kind.pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .pairingGrant, .macSnapshot, .remoteRequest, .remoteReceipt, .readInterest, .readProjection,
               .remoteServer]
  {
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
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.decode(record) }
  record["unaccounted"] = nil
  record["size"] = Int64(document.payload.count + 1)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.decode(record) }
  record["size"] = Int64(document.payload.count)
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

@Test func cloudDocumentsFromAnotherZoneAreRejected() throws {
  let document = try sampleDocument()
  let otherZone = CKRecord(recordType: DocumentRecords.recordType, recordID: CKRecord.ID(recordName: document.key))
  DocumentRecords.apply(document, to: otherZone)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.decode(otherZone) }
}

private func sampleDocument() throws -> CloudDocument {
  let mac = UUID()
  return try CloudDocument(key: CloudDocument.key(.macSnapshot, id: mac), kind: .macSnapshot, macID: mac,
                           expiresAt: Date(timeIntervalSince1970: 2_000_000_000), payload: Data([1, 2, 3]))
}

private func documentRecord(_ document: CloudDocument) throws -> CKRecord {
  let record = try CKRecord(recordType: DocumentRecords.recordType, recordID: DocumentRecords.id(document.key, macID: document.macID))
  DocumentRecords.apply(document, to: record)
  return record
}

@Test func onlySignedClaimsAndRequestsKeepTheirFirstBytes() {
  let immutable: Set<CloudDocument.Kind> = [.pairingExchange, .pairingResponse, .pairingClaim, .remoteRequest]
  for kind in [CloudDocument.Kind.pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .pairingGrant, .macSnapshot, .remoteRequest,
               .remoteReceipt, .readInterest, .readProjection, .sourceDeletion, .sourceCheckpoint, .remoteServer]
  {
    #expect(kind.isImmutable == immutable.contains(kind))
  }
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
#endif
