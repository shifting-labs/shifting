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

public struct ConnectionCheck: Sendable {
  public let verifiedAt: Date
  public let contentBytes: Int64
  public let roundTripMilliseconds: Int

  public init(verifiedAt: Date, contentBytes: Int64, roundTripMilliseconds: Int) {
    self.verifiedAt = verifiedAt
    self.contentBytes = contentBytes
    self.roundTripMilliseconds = roundTripMilliseconds
  }
}

public enum CloudKitConnectionError: Error, LocalizedError, Equatable, Sendable {
  case notSignedIn, restricted, temporarilyUnavailable, accountChanged
  case invalidCloudData, unsupportedVersion, storageFull, connectionFailed
  case notConfigured, busy, cleanupPending, uncertainOutcome

  public var errorDescription: String? {
    switch self {
    case .notSignedIn: String(localized: "Sign in to iCloud on this device, then try again.")
    case .restricted: String(localized: "iCloud access is restricted on this device.")
    case .temporarilyUnavailable: String(localized: "iCloud is temporarily unavailable. Try again later.")
    case .accountChanged: String(localized: "Your iCloud account changed during the check. Start a new check.")
    case .invalidCloudData: String(localized: "The shared storage records could not be validated. Nothing else was uploaded.")
    case .unsupportedVersion: String(localized: "The shared storage format needs a newer version of ByteQuay.")
    case .storageFull: String(localized: "There is not enough available storage for this connection check.")
    case .connectionFailed: String(localized: "The iCloud connection check could not finish. Check your connection and try again.")
    case .notConfigured: String(localized: "This build is not configured for ByteQuay's iCloud container.")
    case .busy: String(localized: "A connection check is already running. Wait for it to finish.")
    case .cleanupPending: String(localized: "Cloud cleanup is not confirmed. ByteQuay will reconcile it when the connection returns.")
    case .uncertainOutcome: String(localized: "iCloud did not confirm the test write. A later check will reconcile the record before continuing.")
    }
  }
}

struct ConnectionProbe: Codable, Equatable, Sendable {
  static let maximumBytes = 1024
  static let lifetime: TimeInterval = 24 * 60 * 60
  let version: Int
  let nonce: UUID
  let createdAt: Date
  let expiresAt: Date

  init(nonce: UUID = UUID(), now: Date) {
    version = 1
    self.nonce = nonce
    createdAt = Date(timeIntervalSince1970: floor(now.timeIntervalSince1970))
    expiresAt = createdAt.addingTimeInterval(Self.lifetime)
  }

  func encoded() throws -> Data {
    try validate()
    let encoder = JSONEncoder()
    encoder.dateEncodingStrategy = .millisecondsSince1970
    encoder.outputFormatting = [.sortedKeys]
    let data = try encoder.encode(self)
    guard data.count <= Self.maximumBytes else { throw CloudKitConnectionError.invalidCloudData }
    return data
  }

  static func decode(_ data: Data) throws -> Self {
    guard data.count <= maximumBytes else { throw CloudKitConnectionError.invalidCloudData }
    let decoder = JSONDecoder()
    decoder.dateDecodingStrategy = .millisecondsSince1970
    do {
      let probe = try decoder.decode(Self.self, from: data)
      try probe.validate()
      return probe
    } catch let error as CloudKitConnectionError { throw error }
    catch { throw CloudKitConnectionError.invalidCloudData }
  }

  private func validate() throws {
    guard version == 1 else { throw CloudKitConnectionError.unsupportedVersion }
    guard createdAt.timeIntervalSince1970.isFinite, expiresAt.timeIntervalSince1970.isFinite,
          expiresAt > createdAt, expiresAt.timeIntervalSince(createdAt) <= Self.lifetime
    else { throw CloudKitConnectionError.invalidCloudData }
  }
}

enum ProbeRecords {
  static let zoneID = CKRecordZone.ID(zoneName: "ByteQuayCompanion", ownerName: CKCurrentUserDefaultName)
  static let budgetID = CKRecord.ID(recordName: "account-budget", zoneID: zoneID)
  static let budgetType = "ByteQuayBudget"
  static let probeType = "ByteQuayConnectionProbe"
  // A fixed reserve counts app-owned record/zone metadata without claiming Apple's storage measurement.
  static let budgetCharge: Int64 = 4096
  static let metadataCharge: Int64 = 4096

  static func probeID(_ id: UUID) -> CKRecord.ID {
    CKRecord.ID(recordName: "connection-\(id.uuidString.lowercased())", zoneID: zoneID)
  }

  static func charge(_ record: CKRecord) throws -> Int64 {
    guard record.recordType == probeType, record.recordID.zoneID == zoneID,
          record.recordID.recordName.hasPrefix("connection-"),
          UUID(uuidString: String(record.recordID.recordName.dropFirst("connection-".count))) != nil,
          Set(record.allKeys()) == ["payload"], let data = record["payload"] as? Data
    else { throw CloudKitConnectionError.invalidCloudData }
    _ = try ConnectionProbe.decode(data)
    return metadataCharge + Int64(data.count + record.recordID.recordName.utf8.count + probeType.utf8.count + "payload".utf8.count)
  }

  static func usedBytes(_ record: CKRecord) throws -> Int64 {
    guard record.recordType == budgetType, record.recordID == budgetID,
          Set(record.allKeys()) == ["version", "usedBytes"],
          let version = integer(record["version"]), let used = integer(record["usedBytes"])
    else { throw CloudKitConnectionError.invalidCloudData }
    guard version == 1 else { throw CloudKitConnectionError.unsupportedVersion }
    guard (budgetCharge ... BudgetPolicy.contentLimitBytes).contains(used) else { throw CloudKitConnectionError.invalidCloudData }
    return used
  }

  static func nextBudget(current: Int64, replacing: Int64, with charge: Int64, preservingCommandReserve: Bool = false) throws -> Int64 {
    guard current >= budgetCharge, replacing <= current - budgetCharge else { throw CloudKitConnectionError.invalidCloudData }
    do { return try BudgetPolicy.admitting(currentBytes: current, replacingBytes: replacing, withBytes: charge, preservingCommandReserve: preservingCommandReserve) }
    catch BudgetError.limitExceeded { throw CloudKitConnectionError.storageFull }
    catch { throw CloudKitConnectionError.invalidCloudData }
  }

  static func newBudget() -> CKRecord {
    let record = CKRecord(recordType: budgetType, recordID: budgetID)
    record["version"] = Int64(1)
    record["usedBytes"] = budgetCharge
    return record
  }

  static func verify(_ expected: ConnectionProbe, budget: CKRecord?, record: CKRecord?, now: Date) throws {
    guard let budget, let record, let payload = record["payload"] as? Data,
          try ConnectionProbe.decode(payload) == expected, expected.expiresAt > now,
          try usedBytes(budget) >= budgetCharge + charge(record)
    else { throw CloudKitConnectionError.uncertainOutcome }
  }

  static func integer(_ value: CKRecordValue?) -> Int64? {
    guard let number = value as? NSNumber,
          ["q", "i", "s", "l"].contains(String(cString: number.objCType)) else { return nil }
    return Int64(number.stringValue)
  }
}
