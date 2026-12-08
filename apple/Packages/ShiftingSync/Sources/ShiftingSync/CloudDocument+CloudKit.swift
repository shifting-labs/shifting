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

extension CloudZone {
  var id: CKRecordZone.ID {
    CKRecordZone.ID(zoneName: name, ownerName: CKCurrentUserDefaultName)
  }
}

enum DocumentRecords {
  static let recordType = "ShiftingDocument"
  static let keys: Set<String> = ["version", "kind", "macID", "expiresAt", "retained", "size", "payload"]

  /// A record's name is its key; the zone comes from its kind and its Mac.
  static func id(_ key: String, macID: UUID) throws -> CKRecord.ID {
    guard let kind = CloudDocument.Kind.of(key: key), key.utf8.count <= 64 else { throw CloudKitConnectionError.invalidCloudData }
    return CKRecord.ID(recordName: key, zoneID: kind.zone(macID).id)
  }

  static func decode(_ record: CKRecord) throws -> CloudDocument {
    // The payload is end-to-end encrypted, and only some systems list encrypted keys in allKeys().
    guard record.recordType == recordType, Set(record.allKeys()).union(["payload"]) == keys, let version = ProbeRecords.integer(record["version"])
    else { throw CloudKitConnectionError.invalidCloudData }
    guard version == 1 else { throw CloudKitConnectionError.unsupportedVersion }
    guard let rawKind = record["kind"] as? String, let kind = CloudDocument.Kind(rawValue: rawKind),
          let rawMac = record["macID"] as? String, let mac = UUID(uuidString: rawMac),
          rawMac == mac.uuidString.lowercased(), record.recordID.zoneID == kind.zone(mac).id, let expiry = record["expiresAt"] as? Date,
          let retained = ProbeRecords.integer(record["retained"]), [0, 1].contains(retained),
          record["payload"] == nil, let payload = record.encryptedValues["payload"] as? Data,
          ProbeRecords.integer(record["size"]) == Int64(payload.count)
    else { throw CloudKitConnectionError.invalidCloudData }
    return try CloudDocument(key: record.recordID.recordName, kind: kind, macID: mac,
                             expiresAt: expiry, retainWhileActive: retained == 1, payload: payload)
  }

  static func apply(_ document: CloudDocument, to record: CKRecord) {
    record["version"] = Int64(1)
    record["kind"] = document.kind.rawValue
    record["macID"] = document.macID.uuidString.lowercased()
    record["expiresAt"] = document.expiresAt
    record["retained"] = Int64(document.retainWhileActive ? 1 : 0)
    // A plain size lets the cleanup sweep add up the zone without downloading payloads.
    record["size"] = Int64(document.payload.count)
    // Only the user's own devices can read prompts, replies, and task text; Apple stores ciphertext.
    record.encryptedValues["payload"] = document.payload
  }
}
#endif
