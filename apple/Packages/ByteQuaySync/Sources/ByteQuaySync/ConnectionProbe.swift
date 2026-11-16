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
  public let roundTripMilliseconds: Int

  public init(verifiedAt: Date, roundTripMilliseconds: Int) {
    self.verifiedAt = verifiedAt
    self.roundTripMilliseconds = roundTripMilliseconds
  }
}

public enum CloudKitConnectionError: Error, LocalizedError, Equatable, Sendable {
  case notSignedIn, restricted, temporarilyUnavailable, accountChanged
  /// The account's sign-in expired and only its password renews it, which waiting won't do.
  case signInNeeded
  case invalidCloudData, unsupportedVersion, storageFull, connectionFailed
  case notConfigured, busy, cleanupPending, uncertainOutcome, recordRejected

  public var errorDescription: String? {
    switch self {
    case .notSignedIn: String(localized: "Sign in to iCloud on this device, then try again.")
    case .restricted: String(localized: "iCloud access is restricted on this device.")
    case .temporarilyUnavailable: String(localized: "iCloud is temporarily unavailable. Try again later.")
    case .signInNeeded: String(localized: "Your iCloud sign-in has expired. Open Settings, tap your name, and sign in again.")
    case .accountChanged: String(localized: "Your iCloud account changed during the check. Start a new check.")
    case .invalidCloudData: String(localized: "The shared storage records could not be validated. Nothing else was uploaded.")
    case .unsupportedVersion: String(localized: "The shared storage format needs a newer version of ByteQuay.")
    case .storageFull: String(localized: "Your iCloud storage is full.")
    case .connectionFailed: String(localized: "iCloud could not be reached. Check this device's connection and try again.")
    case .notConfigured: String(localized: "This build is not configured for ByteQuay's iCloud container.")
    case .busy: String(localized: "A connection check is already running. Wait for it to finish.")
    case .cleanupPending: String(localized: "Cloud cleanup is not confirmed. ByteQuay will reconcile it when the connection returns.")
    case .uncertainOutcome: String(localized: "iCloud did not confirm the test write. A later check will reconcile the record before continuing.")
    case .recordRejected:
      String(localized: "iCloud refused ByteQuay's records. If a development build changed their format, reset the Development environment in CloudKit Console.")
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
  static let probeType = "ByteQuayConnectionProbe"

  static func probeID(_ id: UUID) -> CKRecord.ID {
    CKRecord.ID(recordName: "connection-\(id.uuidString.lowercased())", zoneID: zoneID)
  }

  /// The expiry is a plain field so the cleanup sweep can find a probe left by an interrupted check.
  static func record(_ probe: ConnectionProbe, id: CKRecord.ID) throws -> CKRecord {
    let record = CKRecord(recordType: probeType, recordID: id)
    record["expiresAt"] = probe.expiresAt
    record["payload"] = try probe.encoded()
    return record
  }

  static func decode(_ record: CKRecord) throws -> ConnectionProbe {
    guard record.recordType == probeType, record.recordID.zoneID == zoneID,
          record.recordID.recordName.hasPrefix("connection-"),
          UUID(uuidString: String(record.recordID.recordName.dropFirst("connection-".count))) != nil,
          Set(record.allKeys()) == ["expiresAt", "payload"], let data = record["payload"] as? Data
    else { throw CloudKitConnectionError.invalidCloudData }
    let probe = try ConnectionProbe.decode(data)
    guard record["expiresAt"] as? Date == probe.expiresAt else { throw CloudKitConnectionError.invalidCloudData }
    return probe
  }

  static func integer(_ value: CKRecordValue?) -> Int64? {
    guard let number = value as? NSNumber,
          ["q", "i", "s", "l"].contains(String(cString: number.objCType)) else { return nil }
    return Int64(number.stringValue)
  }
}
