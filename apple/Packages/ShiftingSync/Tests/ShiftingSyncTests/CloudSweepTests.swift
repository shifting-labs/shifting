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

private let now = Date(timeIntervalSince1970: 2_000_000_000)

@Test func sweepDeletesExpiredRecordsIncludingProtectedOnesAndCountsTheRest() throws {
  let live = try sweepRecord(.remoteReceipt, expiresAt: now.addingTimeInterval(60), bytes: 500)
  let expired = try sweepRecord(.readProjection, expiresAt: now, bytes: 900)
  let expiredProtected = try sweepRecord(.macSnapshot, expiresAt: now.addingTimeInterval(-1), retained: true, bytes: 900)
  let probe = try ProbeRecords.record(ConnectionProbe(now: now.addingTimeInterval(-2 * 86400)), id: ProbeRecords.probeID(UUID()))
  let plan = CloudSweep.plan([live, expired, expiredProtected, probe], now: now)
  #expect(Set(plan.expired) == Set([expired.recordID, expiredProtected.recordID, probe.recordID]))
  #expect(plan.excess.isEmpty)
  #expect(plan.measuredBytes == 500 + CloudSweep.recordOverheadBytes)
}

@Test func aPassQueriesEveryRecordTypeAndDeletesExpiredCopiesOfEachKind() throws {
  let mac = UUID()
  let kinds: [CloudDocument.Kind] = [.pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .pairingGrant, .macSnapshot, .remoteRequest,
                                     .remoteReceipt, .readInterest, .readProjection, .sourceDeletion, .sourceCheckpoint]
  let documents = try kinds.map { try sweepRecord($0, expiresAt: now.addingTimeInterval(-1), bytes: 100) }
  let alert = PhoneAlerts.record(macID: mac, macName: "Office Mac",
                                 alert: PhoneAlerts.Alert(id: "result-1", kind: .result, label: "Result", expiresAt: Int64(now.timeIntervalSince1970 * 1000) - 1))
  let presence = PresenceRecords.record(macID: mac, seenAt: now.addingTimeInterval(-PresenceRecords.lifetime - 1))
  let probe = try ProbeRecords.record(ConnectionProbe(now: now.addingTimeInterval(-2 * 86400)), id: ProbeRecords.probeID(UUID()))
  let current = try sweepRecord(.remoteReceipt, expiresAt: now.addingTimeInterval(86400), bytes: 100)
  #expect(Set(CloudSweep.recordTypes) == Set([DocumentRecords.recordType, PhoneAlerts.recordType, PresenceRecords.recordType, ProbeRecords.probeType]))
  #expect(Set([alert, presence, probe, current].map(\.recordType)).isSubset(of: Set(CloudSweep.recordTypes)))
  let plan = CloudSweep.plan(documents + [alert, presence, probe, current], now: now)
  #expect(Set(plan.expired) == Set((documents + [alert, presence, probe]).map(\.recordID)))
  #expect(plan.measuredBytes == 100 + CloudSweep.recordOverheadBytes)
}

@Test func sweepAboveTheSafetyLimitRemovesViewsThenIdleSnapshotsOnly() throws {
  let later = now.addingTimeInterval(3600)
  let request = try sweepRecord(.remoteRequest, expiresAt: later, bytes: 40_000_000)
  let active = try sweepRecord(.macSnapshot, expiresAt: later, retained: true, bytes: 40_000_000)
  let idle = try sweepRecord(.macSnapshot, expiresAt: now.addingTimeInterval(60), bytes: 10_000_000)
  let firstView = try sweepRecord(.readProjection, expiresAt: now.addingTimeInterval(120), bytes: 10_000_000)
  let secondView = try sweepRecord(.readProjection, expiresAt: later, bytes: 10_000_000)
  let plan = CloudSweep.plan([request, active, idle, firstView, secondView], now: now)
  #expect(plan.expired.isEmpty)
  #expect(plan.excess == [firstView.recordID, secondView.recordID])
  #expect(plan.measuredBytes == 110_000_000 + 5 * CloudSweep.recordOverheadBytes)
  let receipt = try sweepRecord(.remoteReceipt, expiresAt: later, bytes: 30_000_000)
  #expect(CloudSweep.plan([request, active, idle, firstView, secondView, receipt], now: now).excess == [firstView.recordID, secondView.recordID, idle.recordID])
}

private func sweepRecord(_ kind: CloudDocument.Kind, expiresAt: Date, retained: Bool = false, bytes: Int) throws -> CKRecord {
  let mac = UUID()
  let record = try CKRecord(recordType: DocumentRecords.recordType, recordID: DocumentRecords.id(CloudDocument.key(kind, id: UUID()), macID: mac))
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
  #expect(CloudSweep.plan([mark], now: now).expired == [mark.recordID])
  mark["expiresAt"] = now.addingTimeInterval(86400)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try PresenceRecords.read(mark, macID: mac) }
}

@Test func aMinuteMarkSaysSoAndTheNewestMarkWins() throws {
  let mac = UUID()
  let minute = try PresenceRecords.read(PresenceRecords.record(macID: mac, seenAt: now, everyMinute: true), macID: mac)
  let five = try PresenceRecords.read(PresenceRecords.record(macID: mac, seenAt: now), macID: mac)
  #expect(minute == MacPresence(seenAt: now, protocolVersion: CompanionProtocol.version, everyMinute: true) && !five.everyMinute)
  #expect(throws: CloudKitConnectionError.invalidCloudData) {
    try PresenceRecords.read(PresenceRecords.record(macID: mac, seenAt: now, everyMinute: true), macID: UUID())
  }
  // A Mac writes both at once; a Mac back on a version that marks every five minutes leaves its minute mark behind.
  #expect(PresenceRecords.newest([five, minute]) == minute && PresenceRecords.newest([minute, five]) == minute)
  let later = MacPresence(seenAt: now.addingTimeInterval(300), protocolVersion: CompanionProtocol.version)
  #expect(PresenceRecords.newest([minute, later]) == later && PresenceRecords.newest([]) == nil)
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
#endif
