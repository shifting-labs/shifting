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

public struct CloudDocument: Equatable, Sendable {
  public enum Kind: String, Codable, Sendable {
    case pairingOffer, pairingExchange, pairingResponse, pairingClaim, pairingGrant, macSnapshot, remoteRequest, remoteReceipt, readInterest, readProjection, sourceDeletion, sourceCheckpoint

    var prefix: String {
      switch self {
      case .pairingOffer: "offer-"
      case .pairingExchange: "exchange-"
      case .pairingResponse: "pair-response-"
      case .pairingClaim: "claim-"
      case .pairingGrant: "grant-"
      case .macSnapshot: "mac-"
      case .remoteRequest: "request-"
      case .remoteReceipt: "receipt-"
      case .readInterest: "read-"
      case .readProjection: "view-"
      case .sourceDeletion: "deleted-"
      case .sourceCheckpoint: "sources-"
      }
    }

    var maximumBytes: Int {
      switch self {
      case .macSnapshot, .readProjection: 384 * 1024
      case .remoteRequest: 128 * 1024
      case .remoteReceipt, .sourceCheckpoint: 16 * 1024
      case .pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .pairingGrant, .readInterest, .sourceDeletion: 8192
      }
    }

    /// A signed claim or request keeps its first bytes: a retry of the same bytes succeeds, and new intent needs a new key.
    var isImmutable: Bool {
      [.pairingExchange, .pairingResponse, .pairingClaim, .remoteRequest].contains(self)
    }

    var lifetime: TimeInterval {
      switch self {
      case .pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .readInterest: 300
      case .readProjection: 900
      case .remoteRequest: 86400
      case .pairingGrant, .macSnapshot, .remoteReceipt, .sourceDeletion, .sourceCheckpoint: 30 * 86400
      }
    }
  }

  public let key: String
  public let kind: Kind
  public let macID: UUID
  public let expiresAt: Date
  public let retainWhileActive: Bool
  public let payload: Data

  public init(key: String, kind: Kind, macID: UUID, expiresAt: Date,
              retainWhileActive: Bool = false, payload: Data) throws
  {
    self.key = key
    self.kind = kind
    self.macID = macID
    self.expiresAt = expiresAt
    self.retainWhileActive = retainWhileActive
    self.payload = payload
    try validate()
  }

  public static func key(_ kind: Kind, id: UUID) -> String {
    kind.prefix + id.uuidString.lowercased()
  }

  func validate() throws {
    guard key.hasPrefix(kind.prefix),
          let id = UUID(uuidString: String(key.dropFirst(kind.prefix.count))),
          key == Self.key(kind, id: id),
          ![.pairingOffer, .macSnapshot, .sourceCheckpoint].contains(kind) || id == macID,
          !payload.isEmpty, payload.count <= kind.maximumBytes,
          expiresAt.timeIntervalSince1970.isFinite, expiresAt.timeIntervalSince1970 > 0,
          !retainWhileActive || kind == .macSnapshot || kind == .remoteReceipt
    else { throw CloudKitConnectionError.invalidCloudData }
  }
}

enum DocumentRecords {
  static let recordType = "ByteQuayDocument"
  static let keys: Set<String> = ["version", "kind", "macID", "expiresAt", "retained", "size", "payload"]

  static func id(_ key: String) throws -> CKRecord.ID {
    guard CloudDocument.Kind.allKeys.contains(where: { prefix in
      key.hasPrefix(prefix) && UUID(uuidString: String(key.dropFirst(prefix.count))) != nil
    }), key.utf8.count <= 64 else { throw CloudKitConnectionError.invalidCloudData }
    return CKRecord.ID(recordName: key, zoneID: ProbeRecords.zoneID)
  }

  static func decode(_ record: CKRecord) throws -> CloudDocument {
    // The payload is end-to-end encrypted, and only some systems list encrypted keys in allKeys().
    guard record.recordType == recordType, record.recordID.zoneID == ProbeRecords.zoneID,
          Set(record.allKeys()).union(["payload"]) == keys, let version = ProbeRecords.integer(record["version"])
    else { throw CloudKitConnectionError.invalidCloudData }
    guard version == 1 else { throw CloudKitConnectionError.unsupportedVersion }
    guard let rawKind = record["kind"] as? String, let kind = CloudDocument.Kind(rawValue: rawKind),
          let rawMac = record["macID"] as? String, let mac = UUID(uuidString: rawMac),
          rawMac == mac.uuidString.lowercased(), let expiry = record["expiresAt"] as? Date,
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

private extension CloudDocument.Kind {
  static let allKeys = [pairingOffer.prefix, pairingExchange.prefix, pairingResponse.prefix, pairingClaim.prefix, pairingGrant.prefix, macSnapshot.prefix, remoteRequest.prefix, remoteReceipt.prefix, readInterest.prefix, readProjection.prefix, sourceDeletion.prefix, sourceCheckpoint.prefix]
}
