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

/// The one number every released app can read. A phone and a Mac exchange anything else only when theirs match,
/// since every other format is checked strictly. Raise it with any change an older device can't read; the presence
/// record keeps exactly these three fields forever. Release the Mac first: its updates are a click, the phone's follow.
public enum CompanionProtocol {
  public static let version = 1
}

public struct MacPresence: Equatable, Sendable {
  public let seenAt: Date
  public let protocolVersion: Int

  public init(seenAt: Date, protocolVersion: Int) {
    self.seenAt = seenAt
    self.protocolVersion = protocolVersion
  }
}

/// A Mac's liveness mark. Its own record type sits outside the push subscription, so refreshing it wakes no device.
/// It is unsigned: like any record in the private zone it shows freshness, never authority.
enum PresenceRecords {
  static let recordType = "ByteQuayPresence"
  static let lifetime: TimeInterval = 30 * 86400

  static func id(_ macID: UUID) -> CKRecord.ID {
    CKRecord.ID(recordName: "presence-\(macID.uuidString.lowercased())", zoneID: ProbeRecords.zoneID)
  }

  static func record(macID: UUID, seenAt: Date, protocolVersion: Int = CompanionProtocol.version) -> CKRecord {
    let record = CKRecord(recordType: recordType, recordID: id(macID))
    record["seenAt"] = seenAt
    record["expiresAt"] = seenAt.addingTimeInterval(lifetime)
    record["protocol"] = Int64(protocolVersion)
    return record
  }

  static func read(_ record: CKRecord, macID: UUID) throws -> MacPresence {
    guard record.recordType == recordType, record.recordID == id(macID), Set(record.allKeys()) == ["seenAt", "expiresAt", "protocol"],
          let seen = record["seenAt"] as? Date, let expiry = record["expiresAt"] as? Date, expiry == seen.addingTimeInterval(lifetime),
          let version = ProbeRecords.integer(record["protocol"]), version > 0, version <= Int64(Int32.max)
    else { throw CloudKitConnectionError.invalidCloudData }
    return MacPresence(seenAt: seen, protocolVersion: Int(version))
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

  func presence(macID: UUID, accountScope: String) async throws -> MacPresence? {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      return try await fetchRecord(PresenceRecords.id(macID), account: account).map { try PresenceRecords.read($0, macID: macID) }
    } catch { throw safeError(error) }
  }
}
