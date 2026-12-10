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

/// The one number every released app can read. A phone and a Mac exchange anything else only when theirs match,
/// since every other format is checked strictly. Raise it with any change an older device can't read; the presence
/// record keeps exactly these three fields forever. Release the Mac first: its updates are a click, the phone's follow.
public enum CompanionProtocol {
  public static let version = 3
}

public struct MacPresence: Equatable, Sendable {
  public let seenAt: Date
  public let protocolVersion: Int
  /// The Mac marks itself present every minute, not every five.
  public let everyMinute: Bool

  public init(seenAt: Date, protocolVersion: Int, everyMinute: Bool = false) {
    self.seenAt = seenAt
    self.protocolVersion = protocolVersion
    self.everyMinute = everyMinute
  }
}

/// A Mac's liveness mark. Its own record type sits outside the push subscription, so refreshing it wakes no device.
/// It is unsigned: like any record in the private zone it shows freshness, never authority.
enum PresenceRecords {
  static let recordType = "ShiftingPresence"
  static let lifetime: TimeInterval = 30 * 86400

  /// The mark every phone reads. Macs that mark every five minutes write only this one.
  static func id(_ macID: UUID) -> CKRecord.ID {
    CKRecord.ID(recordName: "presence-\(macID.uuidString.lowercased())", zoneID: ProbeRecords.zoneID)
  }

  /// The same mark under a second name, which only a Mac marking every minute writes; finding it tells the phone so.
  static func minuteID(_ macID: UUID) -> CKRecord.ID {
    CKRecord.ID(recordName: "minute-presence-\(macID.uuidString.lowercased())", zoneID: ProbeRecords.zoneID)
  }

  static func record(macID: UUID, seenAt: Date, protocolVersion: Int = CompanionProtocol.version, everyMinute: Bool = false) -> CKRecord {
    let record = CKRecord(recordType: recordType, recordID: everyMinute ? minuteID(macID) : id(macID))
    record["seenAt"] = seenAt
    record["expiresAt"] = seenAt.addingTimeInterval(lifetime)
    record["protocol"] = Int64(protocolVersion)
    return record
  }

  static func read(_ record: CKRecord, macID: UUID) throws -> MacPresence {
    let everyMinute = record.recordID == minuteID(macID)
    guard record.recordType == recordType, everyMinute || record.recordID == id(macID), Set(record.allKeys()) == ["seenAt", "expiresAt", "protocol"],
          let seen = record["seenAt"] as? Date, let expiry = record["expiresAt"] as? Date, expiry == seen.addingTimeInterval(lifetime),
          let version = ProbeRecords.integer(record["protocol"]), version > 0, version <= Int64(Int32.max)
    else { throw CloudKitConnectionError.invalidCloudData }
    return MacPresence(seenAt: seen, protocolVersion: Int(version), everyMinute: everyMinute)
  }

  /// The newest mark; of two equally new, the minute one, so the phone knows how soon a missing mark means trouble.
  static func newest(_ marks: [MacPresence]) -> MacPresence? {
    marks.max { ($0.seenAt, $0.everyMinute ? 1 : 0) < ($1.seenAt, $1.everyMinute ? 1 : 0) }
  }
}

public extension CloudKitConnection {
  func markPresent(macID: UUID, accountScope: String) async throws {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZones([.shared], account: account)
      try await verifyAccount(account)
      let now = Date.now
      try await modify(saving: [PresenceRecords.record(macID: macID, seenAt: now), PresenceRecords.record(macID: macID, seenAt: now, everyMinute: true)],
                       deleting: [], savePolicy: .allKeys)
      try await verifyAccount(account)
    } catch { throw safeError(error) }
  }

  func presence(macID: UUID, accountScope: String) async throws -> MacPresence? {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZones([.shared], account: account)
      let records = try await fetchRecords([PresenceRecords.id(macID), PresenceRecords.minuteID(macID)], account: account)
      return try PresenceRecords.newest(records.values.map { try PresenceRecords.read($0, macID: macID) })
    } catch { throw safeError(error) }
  }
}
#endif
