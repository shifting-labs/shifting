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

private let now = Date(timeIntervalSince1970: 2_000_000_000)

@Test func sweepDeletesExpiredRecordsIncludingProtectedOnesAndCountsTheRest() throws {
  var sweep = CloudSweep(scope: String(repeating: "a", count: 64))
  let live = try sweepRecord(.remoteReceipt, expiresAt: now.addingTimeInterval(60), bytes: 500)
  let expired = try sweepRecord(.readProjection, expiresAt: now, bytes: 900)
  let expiredProtected = try sweepRecord(.macSnapshot, expiresAt: now.addingTimeInterval(-1), retained: true, bytes: 900)
  let probe = try ProbeRecords.record(ConnectionProbe(now: now.addingTimeInterval(-2 * 86400)), id: ProbeRecords.probeID(UUID()))
  let deleted = sweep.read([live, expired, expiredProtected, probe], now: now)
  #expect(Set(deleted) == Set([expired.recordID, expiredProtected.recordID, probe.recordID]))
  #expect(sweep.finish().isEmpty)
  #expect(sweep.measuredBytes == 500 + CloudSweep.recordOverheadBytes)
  #expect(sweep.cursor == nil)
}

@Test func sweepAboveTheSafetyLimitRemovesViewsThenIdleSnapshotsOnly() throws {
  var sweep = CloudSweep()
  let later = now.addingTimeInterval(3600)
  let request = try sweepRecord(.remoteRequest, expiresAt: later, bytes: 40_000_000)
  let active = try sweepRecord(.macSnapshot, expiresAt: later, retained: true, bytes: 40_000_000)
  let idle = try sweepRecord(.macSnapshot, expiresAt: now.addingTimeInterval(60), bytes: 10_000_000)
  let firstView = try sweepRecord(.readProjection, expiresAt: now.addingTimeInterval(120), bytes: 10_000_000)
  let secondView = try sweepRecord(.readProjection, expiresAt: later, bytes: 10_000_000)
  #expect(sweep.read([request, active, idle, firstView, secondView], now: now).isEmpty)
  #expect(sweep.finish() == [firstView.recordID, secondView.recordID])
  #expect(sweep.measuredBytes == 110_000_000 + 5 * CloudSweep.recordOverheadBytes)
  let receipt = try sweepRecord(.remoteReceipt, expiresAt: later, bytes: 30_000_000)
  _ = sweep.read([request, active, idle, firstView, secondView, receipt], now: now)
  #expect(sweep.finish() == [firstView.recordID, secondView.recordID, idle.recordID])
}

@Test func sweepKeepsUnknownRecordsButCountsThem() {
  var sweep = CloudSweep()
  let other = CKRecord(recordType: "ByteQuayFuture", recordID: CKRecord.ID(recordName: "future-record", zoneID: ProbeRecords.zoneID))
  other["expiresAt"] = now.addingTimeInterval(-60)
  #expect(sweep.read([other], now: now).isEmpty)
  #expect(sweep.finish().isEmpty)
  #expect(sweep.measuredBytes == CloudSweep.recordOverheadBytes)
}

private func sweepRecord(_ kind: CloudDocument.Kind, expiresAt: Date, retained: Bool = false, bytes: Int) throws -> CKRecord {
  let mac = UUID()
  let record = try CKRecord(recordType: DocumentRecords.recordType, recordID: DocumentRecords.id(CloudDocument.key(kind, id: UUID())))
  record["kind"] = kind.rawValue
  record["macID"] = mac.uuidString.lowercased()
  record["expiresAt"] = expiresAt
  record["retained"] = Int64(retained ? 1 : 0)
  record["size"] = Int64(bytes)
  return record
}

@Test func presenceMarksExpireAfterThirtyDaysAndRejectOtherFields() throws {
  let mac = UUID()
  let mark = PresenceRecords.record(macID: mac, seenAt: now.addingTimeInterval(-31 * 86400))
  #expect(try PresenceRecords.read(mark, macID: mac) == MacPresence(seenAt: now.addingTimeInterval(-31 * 86400), protocolVersion: CompanionProtocol.version))
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try PresenceRecords.read(mark, macID: UUID()) }
  var sweep = CloudSweep()
  #expect(sweep.read([mark], now: now) == [mark.recordID])
  mark["expiresAt"] = now.addingTimeInterval(86400)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try PresenceRecords.read(mark, macID: mac) }
}

@Test func presenceMarksCarryTheProtocolAndNothingElse() throws {
  let mac = UUID()
  let newer = PresenceRecords.record(macID: mac, seenAt: now, protocolVersion: CompanionProtocol.version + 1)
  #expect(try PresenceRecords.read(newer, macID: mac).protocolVersion == CompanionProtocol.version + 1)
  for (key, value) in [("protocol", nil), ("protocol", "1" as CKRecordValue?), ("protocol", Int64(0) as CKRecordValue?), ("extra", Int64(1) as CKRecordValue?)] {
    let mark = PresenceRecords.record(macID: mac, seenAt: now)
    mark[key] = value
    #expect(throws: CloudKitConnectionError.invalidCloudData) { try PresenceRecords.read(mark, macID: mac) }
  }
}
