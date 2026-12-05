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

/// A pairing offer's hint only: which Mac shows a code. The current full document still requires signature checks.
public struct CloudDocumentChange: Sendable {
  public let key: String
  public let kind: CloudDocument.Kind
  public let macID: UUID
  public let expiresAt: Date

  public init(key: String, kind: CloudDocument.Kind, macID: UUID, expiresAt: Date) {
    self.key = key
    self.kind = kind
    self.macID = macID
    self.expiresAt = expiresAt
  }

  static let desiredKeys = ["version", "kind", "macID", "expiresAt"]

  static func decode(_ record: CKRecord) throws -> Self {
    guard record.recordType == DocumentRecords.recordType, record.recordID.zoneID == ProbeRecords.zoneID,
          Set(record.allKeys()) == Set(desiredKeys), ProbeRecords.integer(record["version"]) == 1,
          let rawKind = record["kind"] as? String, let kind = CloudDocument.Kind(rawValue: rawKind),
          let rawMac = record["macID"] as? String, let mac = UUID(uuidString: rawMac), rawMac == mac.uuidString.lowercased(),
          let expiry = record["expiresAt"] as? Date, expiry.timeIntervalSince1970.isFinite,
          record.recordID.recordName.hasPrefix(kind.prefix),
          let id = UUID(uuidString: String(record.recordID.recordName.dropFirst(kind.prefix.count))),
          record.recordID.recordName == CloudDocument.key(kind, id: id)
    else { throw CloudKitConnectionError.invalidCloudData }
    return Self(key: record.recordID.recordName, kind: kind, macID: mac, expiresAt: expiry)
  }
}

/// One read of a zone's changes, with the changed documents whole; each still requires signature and authority checks.
public struct CloudDocumentPage: Sendable {
  public let documents: [CloudDocument]
  public let deletedKeys: [String]
  /// Changed records the page could not read; their keys are fetched again by name.
  public let unreadableKeys: [String]
  public let cursor: Data
  public let moreComing: Bool

  public init(documents: [CloudDocument], deletedKeys: [String], unreadableKeys: [String] = [], cursor: Data, moreComing: Bool) {
    self.documents = documents
    self.deletedKeys = deletedKeys
    self.unreadableKeys = unreadableKeys
    self.cursor = cursor
    self.moreComing = moreComing
  }
}

public extension CloudKitConnection {
  /// One zone's changes since `cursor`, whole records in one request. The caller persists the returned cursor together with every
  /// pending request identifier.
  func documentChanges(in zone: CloudZone, since cursor: Data?, limit: Int = 20, accountScope: String) async throws -> CloudDocumentPage? {
    do {
      guard (1 ... 100).contains(limit) else {
        throw CloudKitConnectionError.invalidCloudData
      }
      let token: CKServerChangeToken?
      if let cursor {
        guard let decoded = Self.changeToken(from: cursor) else { return nil }
        token = decoded
      } else {
        token = nil
      }
      let account = try await boundAccount(accountScope)
      try await ensureZones([zone], account: account)
      try await admit()
      let changes = try await database.recordZoneChanges(inZoneWith: zone.id, since: token, desiredKeys: nil, resultsLimit: limit)
      try await verifyAccount(account)
      var documents: [CloudDocument] = []
      var unreadable: [String] = []
      for (id, value) in changes.modificationResultsByID {
        // One unreadable record must not fail the page and stall every later request.
        guard case let .success(modification) = value else {
          unreadable.append(id.recordName)
          continue
        }
        let record = modification.record
        guard record.recordType == DocumentRecords.recordType else { continue }
        // Malformed or newer documents are never executable and must not stall unrelated delivery.
        if let document = try? DocumentRecords.decode(record) {
          documents.append(document)
        }
      }
      let next = try NSKeyedArchiver.archivedData(withRootObject: changes.changeToken, requiringSecureCoding: true)
      guard next.count <= 32 * 1024 else { throw CloudKitConnectionError.invalidCloudData }
      return CloudDocumentPage(documents: documents, deletedKeys: changes.deletions.map(\.recordID.recordName),
                               unreadableKeys: unreadable, cursor: next, moreComing: changes.moreComing)
    } catch let error as CKError where error.code == .changeTokenExpired {
      subscriptions.invalidate(scope: accountScope)
      // A reset rebuilds only the bounded inbox; expired requests still cannot be admitted.
      return nil
    } catch { throw safeError(error) }
  }

  /// Current documents of one kind kept in the shared zone, such as pairing offers, found by the queryable `kind` field instead of a
  /// walk of the zone's whole change history. A query can trail a fresh write by a few seconds, and each result is still only a hint.
  func documentHints(of kind: CloudDocument.Kind, limit: Int, accountScope: String) async throws -> [CloudDocumentChange] {
    do {
      guard (1 ... 100).contains(limit), kind.zone(UUID()) == .shared else {
        throw CloudKitConnectionError.invalidCloudData
      }
      let account = try await boundAccount(accountScope)
      try await ensureZones([.shared], account: account)
      let query = CKQuery(recordType: DocumentRecords.recordType, predicate: NSPredicate(format: "kind == %@", kind.rawValue))
      try await admit()
      let results = try await database.records(matching: query, inZoneWith: CloudZone.shared.id,
                                               desiredKeys: CloudDocumentChange.desiredKeys, resultsLimit: limit).matchResults
      try await verifyAccount(account)
      // Malformed or newer documents are skipped, as in the change list.
      return results.compactMap { try? CloudDocumentChange.decode($0.1.get()) }.filter { $0.kind == kind }
    } catch { throw safeError(error) }
  }
}

extension CloudKitConnection {
  static func changeToken(from archive: Data) -> CKServerChangeToken? {
    guard !archive.isEmpty, archive.count <= 32 * 1024,
          let decoder = try? NSKeyedUnarchiver(forReadingFrom: archive) else { return nil }
    decoder.requiresSecureCoding = true
    decoder.decodingFailurePolicy = .setErrorAndReturn
    let token = decoder.decodeObject(of: CKServerChangeToken.self, forKey: NSKeyedArchiveRootObjectKey)
    decoder.finishDecoding()
    return decoder.error == nil ? token : nil
  }
}
