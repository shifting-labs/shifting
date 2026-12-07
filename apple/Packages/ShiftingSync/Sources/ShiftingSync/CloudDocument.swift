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
  public enum Kind: String, CaseIterable, Codable, Sendable {
    case pairingOffer, pairingExchange, pairingResponse, pairingClaim, pairingGrant, macSnapshot, remoteRequest, remoteReceipt, readInterest, readProjection, sourceDeletion, sourceCheckpoint, sessionMark
    /// The Remote server a Mac's phones reach it through. Its own document, so phones that don't read it skip it.
    case remoteServer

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
      case .sessionMark: "session-"
      case .remoteServer: "server-"
      }
    }

    var maximumBytes: Int {
      switch self {
      case .macSnapshot, .readProjection: 384 * 1024
      case .remoteRequest: 128 * 1024
      case .remoteReceipt, .sourceCheckpoint: 16 * 1024
      case .pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .pairingGrant, .readInterest, .sourceDeletion, .remoteServer: 8192
      case .sessionMark: 1024
      }
    }

    /// A signed claim or request keeps its first bytes: a retry of the same bytes succeeds, and new intent needs a new key.
    var isImmutable: Bool {
      [.pairingExchange, .pairingResponse, .pairingClaim, .remoteRequest].contains(self)
    }

    var lifetime: TimeInterval {
      switch self {
      case .pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .readInterest, .sessionMark: 300
      case .readProjection: 900
      case .remoteRequest: 86400
      case .pairingGrant, .macSnapshot, .remoteReceipt, .sourceDeletion, .sourceCheckpoint, .remoteServer: 30 * 86400
      }
    }

    /// What phones send a Mac goes to its inbox and what it answers to its outbox. Pairing stays in the shared zone, where a phone
    /// finds a Mac's code before it knows the Mac.
    func zone(_ macID: UUID) -> CloudZone {
      switch self {
      case .remoteRequest, .readInterest, .sessionMark: .inbox(macID)
      case .pairingGrant, .macSnapshot, .remoteReceipt, .readProjection, .sourceDeletion, .sourceCheckpoint, .remoteServer: .outbox(macID)
      case .pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim: .shared
      }
    }

    static func of(key: String) -> Self? {
      allCases.first { key.hasPrefix($0.prefix) && UUID(uuidString: String(key.dropFirst($0.prefix.count))) != nil }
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

  var zone: CloudZone {
    kind.zone(macID)
  }

  public static func key(_ kind: Kind, id: UUID) -> String {
    kind.prefix + id.uuidString.lowercased()
  }

  func validate() throws {
    guard key.hasPrefix(kind.prefix),
          let id = UUID(uuidString: String(key.dropFirst(kind.prefix.count))),
          key == Self.key(kind, id: id),
          ![.pairingOffer, .macSnapshot, .sourceCheckpoint, .remoteServer].contains(kind) || id == macID,
          !payload.isEmpty, payload.count <= kind.maximumBytes,
          expiresAt.timeIntervalSince1970.isFinite, expiresAt.timeIntervalSince1970 > 0,
          !retainWhileActive || kind == .macSnapshot || kind == .remoteReceipt
    else { throw CloudKitConnectionError.invalidCloudData }
  }
}

/// Where a record lives. Each Mac has an inbox only phones write and an outbox only it writes, so a push names whom it's for;
/// pairing, alerts, presence marks and connection probes stay in the shared zone.
public enum CloudZone: Hashable, Sendable {
  case shared, inbox(UUID), outbox(UUID)

  var id: CKRecordZone.ID {
    CKRecordZone.ID(zoneName: name, ownerName: CKCurrentUserDefaultName)
  }

  var name: String {
    switch self {
    case .shared: "ShiftingCompanion"
    case let .inbox(mac): "inbox-" + mac.uuidString.lowercased()
    case let .outbox(mac): "outbox-" + mac.uuidString.lowercased()
    }
  }

  /// The zone a name is, or nil for a name this app never makes.
  init?(name: String) {
    let candidates: [Self] = [.shared] + [("inbox-", Self.inbox), ("outbox-", Self.outbox)].compactMap { prefix, make in
      name.hasPrefix(prefix) ? UUID(uuidString: String(name.dropFirst(prefix.count))).map(make) : nil
    }
    guard let zone = candidates.first(where: { $0.name == name }) else { return nil }
    self = zone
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
