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
import CloudKit
import Foundation

/// A Mac's liveness mark. Its own record type sits outside the push subscription, so refreshing it wakes no device.
/// It is unsigned: like any record in the private zone it shows freshness, never authority.
enum PresenceRecords {
  static let recordType = "ByteQuayPresence"
  static let lifetime: TimeInterval = 30 * 86400

  static func id(_ macID: UUID) -> CKRecord.ID {
    CKRecord.ID(recordName: "presence-\(macID.uuidString.lowercased())", zoneID: ProbeRecords.zoneID)
  }

  static func record(macID: UUID, seenAt: Date) -> CKRecord {
    let record = CKRecord(recordType: recordType, recordID: id(macID))
    record["seenAt"] = seenAt
    record["expiresAt"] = seenAt.addingTimeInterval(lifetime)
    return record
  }

  static func seenAt(_ record: CKRecord, macID: UUID) throws -> Date {
    guard record.recordType == recordType, record.recordID == id(macID), Set(record.allKeys()) == ["seenAt", "expiresAt"],
          let seen = record["seenAt"] as? Date, let expiry = record["expiresAt"] as? Date, expiry == seen.addingTimeInterval(lifetime)
    else { throw CloudKitConnectionError.invalidCloudData }
    return seen
  }
}

public extension CloudKitConnection {
  func markPresent(macID: UUID, accountScope: String) async throws {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      try await verifyAccount(account)
      try await modify(saving: [PresenceRecords.record(macID: macID, seenAt: .now)], deleting: [], savePolicy: .allKeys)
      try await verifyAccount(account)
    } catch { throw safeError(error) }
  }

  func presence(macID: UUID, accountScope: String) async throws -> Date? {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      return try await fetchRecord(PresenceRecords.id(macID), account: account).map { try PresenceRecords.seenAt($0, macID: macID) }
    } catch { throw safeError(error) }
  }
}
