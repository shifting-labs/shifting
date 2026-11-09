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

@Test func connectionProbeRoundTripsOnlyBoundedSyntheticData() throws {
  let probe = ConnectionProbe(now: Date(timeIntervalSince1970: 2_000_000_000.123456))
  let encoded = try probe.encoded()
  #expect(try ConnectionProbe.decode(encoded) == probe)
  #expect(probe.expiresAt.timeIntervalSince(probe.createdAt) == 86400)
  let fields = try #require(JSONSerialization.jsonObject(with: encoded) as? [String: Any])
  #expect(Set(fields.keys) == ["version", "nonce", "createdAt", "expiresAt"])
  #expect(encoded.count < ConnectionProbe.maximumBytes)
  #expect(throws: CloudKitConnectionError.invalidCloudData) {
    try ConnectionProbe.decode(Data(repeating: 0, count: ConnectionProbe.maximumBytes + 1))
  }
}

@Test func connectionProbeRejectsUnknownVersionsAndExtendedLifetime() throws {
  let probe = ConnectionProbe(now: Date(timeIntervalSince1970: 2_000_000_000))
  var fields = try #require(JSONSerialization.jsonObject(with: probe.encoded()) as? [String: Any])
  fields["version"] = 2
  let unsupported = try JSONSerialization.data(withJSONObject: fields)
  #expect(throws: CloudKitConnectionError.unsupportedVersion) { try ConnectionProbe.decode(unsupported) }
  fields["version"] = 1
  fields["expiresAt"] = probe.expiresAt.addingTimeInterval(1).timeIntervalSince1970 * 1000
  let extended = try JSONSerialization.data(withJSONObject: fields)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try ConnectionProbe.decode(extended) }
}

@Test func probeAccountingIncludesItsBudgetAndConfirmedReplacement() throws {
  let record = CKRecord(recordType: ProbeRecords.probeType, recordID: ProbeRecords.probeID(UUID()))
  record["payload"] = try ConnectionProbe(now: .now).encoded()
  let charge = try ProbeRecords.charge(record)
  #expect(charge > ProbeRecords.metadataCharge)
  let admitted = try ProbeRecords.nextBudget(current: ProbeRecords.budgetCharge, replacing: 0, with: charge)
  #expect(try ProbeRecords.nextBudget(current: admitted, replacing: charge, with: charge) == admitted)
  #expect(try ProbeRecords.nextBudget(current: admitted, replacing: charge, with: 0) == ProbeRecords.budgetCharge)
  #expect(throws: CloudKitConnectionError.invalidCloudData) {
    try ProbeRecords.nextBudget(current: ProbeRecords.budgetCharge, replacing: charge, with: 0)
  }
  #expect(throws: CloudKitConnectionError.storageFull) {
    try ProbeRecords.nextBudget(current: BudgetPolicy.contentLimitBytes, replacing: 0, with: charge)
  }
  record["unaccounted"] = "Unexpected content"
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try ProbeRecords.charge(record) }
}

@Test func probeBudgetRejectsMalformedAndUnsupportedRecords() throws {
  let budget = ProbeRecords.newBudget()
  #expect(try ProbeRecords.usedBytes(budget) == ProbeRecords.budgetCharge)
  budget["usedBytes"] = Int64(0)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try ProbeRecords.usedBytes(budget) }
  budget["usedBytes"] = BudgetPolicy.contentLimitBytes + 1
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try ProbeRecords.usedBytes(budget) }
  budget["usedBytes"] = NSNumber(value: true)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try ProbeRecords.usedBytes(budget) }
  budget["usedBytes"] = NSNumber(value: 4096.5)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try ProbeRecords.usedBytes(budget) }
  budget["usedBytes"] = ProbeRecords.budgetCharge
  budget["version"] = Int64(2)
  #expect(throws: CloudKitConnectionError.unsupportedVersion) { try ProbeRecords.usedBytes(budget) }
}

@Test func lostWriteResponseRequiresMatchingNonceAndChargedBudget() throws {
  let now = Date(timeIntervalSince1970: 2_000_000_000)
  let expected = ConnectionProbe(now: now)
  let record = CKRecord(recordType: ProbeRecords.probeType, recordID: ProbeRecords.probeID(UUID()))
  record["payload"] = try expected.encoded()
  let budget = ProbeRecords.newBudget()
  #expect(throws: CloudKitConnectionError.uncertainOutcome) {
    try ProbeRecords.verify(expected, budget: budget, record: record, now: now)
  }
  budget["usedBytes"] = try ProbeRecords.budgetCharge + ProbeRecords.charge(record)
  try ProbeRecords.verify(expected, budget: budget, record: record, now: now)
  #expect(throws: CloudKitConnectionError.uncertainOutcome) {
    try ProbeRecords.verify(ConnectionProbe(now: now), budget: budget, record: record, now: now)
  }
  #expect(throws: CloudKitConnectionError.uncertainOutcome) {
    try ProbeRecords.verify(expected, budget: budget, record: nil, now: now)
  }
  #expect(throws: CloudKitConnectionError.uncertainOutcome) {
    try ProbeRecords.verify(expected, budget: budget, record: record, now: expected.expiresAt)
  }
}
