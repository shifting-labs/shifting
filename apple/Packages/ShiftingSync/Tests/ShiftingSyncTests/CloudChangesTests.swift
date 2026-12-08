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

@Test func offerHintsContainNoPayloadAndCannotAuthorizeDocumentUse() throws {
  let mac = UUID()
  let key = CloudDocument.key(.pairingOffer, id: mac)
  let record = try CKRecord(recordType: DocumentRecords.recordType, recordID: DocumentRecords.id(key, macID: mac))
  record["version"] = Int64(1)
  record["kind"] = CloudDocument.Kind.pairingOffer.rawValue
  record["macID"] = mac.uuidString.lowercased()
  record["expiresAt"] = Date.now.addingTimeInterval(300)
  let change = try CloudDocumentChange.decode(record)
  #expect(change.key == key)
  #expect(change.macID == mac)
  #expect(!CloudDocumentChange.desiredKeys.contains("payload"))
  #expect(!CloudDocumentChange.desiredKeys.contains("retained"))
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.decode(record) }
  record["kind"] = CloudDocument.Kind.pairingExchange.rawValue
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try CloudDocumentChange.decode(record) }
  record["kind"] = CloudDocument.Kind.pairingOffer.rawValue
  record["version"] = Int64(2)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try CloudDocumentChange.decode(record) }
  let uppercase = CKRecord(recordType: DocumentRecords.recordType,
                           recordID: CKRecord.ID(recordName: "offer-AAAAAAAA-AAAA-4AAA-8AAA-AAAAAAAAAAAA", zoneID: ProbeRecords.zoneID))
  for field in CloudDocumentChange.desiredKeys {
    uppercase[field] = record[field]
  }
  uppercase["version"] = Int64(1)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try CloudDocumentChange.decode(uppercase) }
}

/// A record is read only from the zone its kind and its Mac name, so a request can't arrive through an outbox or another Mac's inbox.
@Test func aDocumentOutsideItsKindsZoneIsRefused() throws {
  let mac = UUID()
  let request = try CloudDocument(key: CloudDocument.key(.remoteRequest, id: UUID()), kind: .remoteRequest, macID: mac,
                                  expiresAt: .now.addingTimeInterval(300), payload: Data([1]))
  let record = try CKRecord(recordType: DocumentRecords.recordType, recordID: DocumentRecords.id(request.key, macID: mac))
  DocumentRecords.apply(request, to: record)
  #expect(record.recordID.zoneID == CloudZone.inbox(mac).id)
  #expect(try DocumentRecords.decode(record) == request)
  for zone in [CloudZone.outbox(mac), .inbox(UUID()), .shared] {
    let moved = CKRecord(recordType: DocumentRecords.recordType, recordID: CKRecord.ID(recordName: request.key, zoneID: zone.id))
    DocumentRecords.apply(request, to: moved)
    #expect(throws: CloudKitConnectionError.invalidCloudData) { try DocumentRecords.decode(moved) }
  }
}

@Test func invalidArchivedChangeTokensRequireAReset() throws {
  let wrongClass = try NSKeyedArchiver.archivedData(withRootObject: NSString(string: "untrusted"), requiringSecureCoding: true)
  for archive in [Data(), Data("broken archive".utf8), wrongClass, Data(repeating: 1, count: 32 * 1024 + 1)] {
    #expect(CloudKitConnection.changeToken(from: archive) == nil)
  }
}

@Test func cloudRetryHonorsTheLongestDelayWithoutWallClockOrTimerOverflow() {
  let now = ContinuousClock.now
  var retry = CloudRetryGate()
  retry.deferRequests(for: 120.5, now: now)
  #expect(retry.remainingSeconds(now: now) == 121)
  #expect(retry.remainingSeconds(now: now.advanced(by: .seconds(120))) == 1)
  retry.deferRequests(for: 2, now: now.advanced(by: .seconds(10)))
  #expect(retry.remainingSeconds(now: now.advanced(by: .seconds(10))) == 111)
  #expect(retry.remainingSeconds(now: now.advanced(by: .seconds(122))) == nil)
  retry.deferRequests(for: 1e100, now: now)
  #expect(retry.remainingSeconds(now: now.advanced(by: .seconds(86400))) == 1e100)
}

@Test func invalidRetryValuesCannotShortenAnExistingCooldown() {
  let now = ContinuousClock.now
  var retry = CloudRetryGate()
  for delay in [-1, Double.nan, .infinity] {
    retry.deferRequests(for: delay, now: now)
    #expect(retry.remainingSeconds(now: now) == nil)
  }
  retry.deferRequests(for: 60, now: now)
  retry.deferRequests(for: .nan, now: now)
  #expect(retry.remainingSeconds(now: now) == 60)
}

@Test func aDelayICloudAskedForStillHoldsAfterARelaunchForItsAccountOnly() throws {
  let suite = "SavedCloudRetryTests-\(UUID().uuidString)"
  let defaults = try #require(UserDefaults(suiteName: suite))
  defer { defaults.removePersistentDomain(forName: suite) }
  let now = Date(timeIntervalSince1970: 2_000_000_000)
  SavedCloudRetry(defaults: defaults).save(120, scope: "first", now: now)
  // A relaunch reads it back: it still holds for that account until its deadline, and never for another account.
  let relaunched = try SavedCloudRetry(defaults: #require(UserDefaults(suiteName: suite)))
  #expect(relaunched.remainingSeconds(scope: "first", now: now.addingTimeInterval(30)) == 90)
  #expect(relaunched.remainingSeconds(scope: "second", now: now.addingTimeInterval(30)) == nil)
  // A wall clock set back never stretches it past the delay asked for.
  #expect(relaunched.remainingSeconds(scope: "first", now: now.addingTimeInterval(-3600)) == 120)
  #expect(relaunched.remainingSeconds(scope: "first", now: now.addingTimeInterval(121)) == nil)
  #expect(defaults.dictionary(forKey: "cloudRetryUntil") == nil)
}

@Test func cloudRetryReadsNestedThrottleDelaysAndFallsBackForMalformedValues() {
  let limited = CKError(.requestRateLimited, userInfo: [CKErrorRetryAfterKey: 120.5])
  #expect(CloudKitConnection.retryDelay(limited) == 120.5)
  let nested = CKError(.partialFailure, userInfo: [CKPartialErrorsByItemIDKey: ["first": limited,
                                                                                "second": CKError(.serviceUnavailable, userInfo: [CKErrorRetryAfterKey: 240.0])]])
  #expect(CloudKitConnection.retryDelay(nested) == 240)
  // A malformed delay is none: the device backs off on its own.
  for delay in [-1, Double.nan, .infinity] {
    #expect(CloudKitConnection.retryDelay(CKError(.zoneBusy, userInfo: [CKErrorRetryAfterKey: delay])) == nil)
  }
  #expect(CloudKitConnection.retryDelay(CKError(.requestRateLimited)) == nil)
  #expect(CloudKitConnection.retryDelay(CKError(.networkFailure)) == nil)
  #expect(CloudKitConnection.retryDelay(CKError(.serviceUnavailable, userInfo: [CKErrorRetryAfterKey: 1e100])) == 1e100)
}

@Test func refusalsThatNameNoDelayWaitLongerEachTimeUpToFifteenMinutes() {
  let now = ContinuousClock.now
  var retry = CloudRetryGate()
  // 30 seconds, doubling, at most 15 minutes, each up to a fifth longer at random.
  let waits = (0 ..< 7).map { retry.backOff(now: now.advanced(by: .seconds($0)), random: 0) }
  #expect(waits == [30, 60, 120, 240, 480, 900, 900])
  #expect(retry.backOff(now: now.advanced(by: .seconds(10)), random: 1) == 1080)
  // Five quiet minutes after the last wait, a refusal starts a new row.
  #expect(retry.backOff(now: now.advanced(by: .seconds(10 + 1080 + 301)), random: 0) == 30)
}

@Test func cloudConflictsRemainDistinctFromAmbiguousWriteFailures() {
  let conflict = CKError(.serverRecordChanged)
  let atomicFailure = CKError(.partialFailure, userInfo: [CKPartialErrorsByItemIDKey: [
    "budget": conflict, "document": CKError(.batchRequestFailed),
  ]])
  #expect(CloudKitConnection.hasConflict(conflict))
  #expect(CloudKitConnection.hasConflict(atomicFailure))
  #expect(CloudKitConnection.definitiveRejection(atomicFailure) == nil)
  for code in [CKError.Code.networkFailure, .networkUnavailable, .serverResponseLost, .batchRequestFailed] {
    let failure = CKError(code)
    #expect(!CloudKitConnection.hasConflict(failure))
    #expect(CloudKitConnection.definitiveRejection(failure) == nil)
  }
}

@Test func cloudQuotaRejectionDoesNotAuthorizeAConflictRetry() {
  let failure = CKError(.partialFailure, userInfo: [CKPartialErrorsByItemIDKey: [
    "budget": CKError(.quotaExceeded), "document": CKError(.batchRequestFailed),
  ]])
  #expect(!CloudKitConnection.hasConflict(failure))
  #expect(CloudKitConnection.definitiveRejection(failure) == .storageFull)
}

@Test func zoneAndSignInErrorsAreFoundInsideBatchFailures() {
  let missing = CKError(.partialFailure, userInfo: [CKPartialErrorsByItemIDKey: ["document": CKError(.zoneNotFound)]])
  #expect(CloudKitConnection.hasCode(missing, [.zoneNotFound, .userDeletedZone]))
  #expect(CloudKitConnection.hasCode(CKError(.notAuthenticated), [.notAuthenticated]))
  #expect(!CloudKitConnection.hasCode(CKError(.networkFailure), [.zoneNotFound, .userDeletedZone, .notAuthenticated]))
}
#endif
