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

public extension CloudKitConnection {
  func accountScope() async throws -> String {
    do { return try await scope(currentAccount()) }
    catch { throw safeError(error) }
  }

  func document(for key: String, accountScope: String) async throws -> CloudDocument? {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      guard let record = try await fetchRecord(DocumentRecords.id(key), account: account) else { return nil }
      return try DocumentRecords.decode(record)
    } catch { throw safeError(error) }
  }

  /// Several documents in one request, by key; a missing one is absent.
  func documents(for keys: [String], accountScope: String) async throws -> [String: CloudDocument] {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      let ids = try keys.map { try DocumentRecords.id($0) }
      let records = try await fetchRecords(ids, account: account)
      var documents: [String: CloudDocument] = [:]
      for (key, id) in zip(keys, ids) {
        documents[key] = try records[id].map(DocumentRecords.decode)
      }
      return documents
    } catch { throw safeError(error) }
  }

  /// What the last finished cleanup pass found in this account, or nil before one has finished.
  func contentBytes(accountScope: String) -> Int64? {
    measured?.scope == accountScope ? measured?.bytes : nil
  }

  /// Each record has one writer that replaces it in place, except signed claims and requests, which keep their first bytes.
  func putDocument(_ document: CloudDocument, accountScope: String) async throws {
    do {
      try document.validate()
      guard document.expiresAt <= Date.now.addingTimeInterval(document.kind.lifetime + 30) else {
        throw CloudKitConnectionError.invalidCloudData
      }
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      let record = try CKRecord(recordType: DocumentRecords.recordType, recordID: DocumentRecords.id(document.key))
      DocumentRecords.apply(document, to: record)
      do {
        try await save(record, immutable: document.kind.isImmutable, account: account, accountScope: accountScope)
      } catch where document.kind.isImmutable && Self.hasConflict(error) {
        // A retry after a lost reply finds its own bytes already saved.
        guard let current = try await fetchRecord(record.recordID, account: account), try DocumentRecords.decode(current) == document else {
          throw CloudKitConnectionError.invalidCloudData
        }
      }
      try await verifyAccount(account)
    } catch { throw safeError(error) }
  }

  /// Documents with one writer each, with any other records, saved in one request that also removes `removing`. When iCloud is
  /// full it clears expired copies once and tries a single time more.
  func replaceDocuments(_ documents: [CloudDocument], removing keys: [String] = [], accountScope: String,
                        records: @Sendable () throws -> [CKRecord] = { [] }) async throws
  {
    do {
      for document in documents {
        try document.validate()
        guard !document.kind.isImmutable, document.expiresAt <= Date.now.addingTimeInterval(document.kind.lifetime + 30) else {
          throw CloudKitConnectionError.invalidCloudData
        }
      }
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      var saving = try documents.map { document in
        let record = try CKRecord(recordType: DocumentRecords.recordType, recordID: DocumentRecords.id(document.key))
        DocumentRecords.apply(document, to: record)
        return record
      }
      saving += try records()
      let deleting = try keys.map { try DocumentRecords.id($0) }
      do {
        try await replace(saving: saving, deleting: deleting, account: account)
      } catch where Self.definitiveRejection(error) == .storageFull {
        try await cleanExpiredDocuments(accountScope: accountScope)
        try await replace(saving: saving, deleting: deleting, account: account)
      }
    } catch { throw safeError(error) }
  }

  func removeDocument(_ key: String, accountScope: String, matchingPayload: Data? = nil) async throws {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      let id = try DocumentRecords.id(key)
      if let matchingPayload {
        // A view refresh may replace its interest while the previous response is being published.
        guard let record = try await fetchRecord(id, account: account), try DocumentRecords.decode(record).payload == matchingPayload else { return }
      }
      try await delete([id], account: account)
    } catch { throw safeError(error) }
  }

  /// Every current document of one kind, whole, found by the queryable `kind` field. Malformed or newer ones are skipped.
  func documents(of kind: CloudDocument.Kind, accountScope: String) async throws -> [CloudDocument] {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      return try await queryRecords(DocumentRecords.recordType, NSPredicate(format: "kind == %@", kind.rawValue), desiredKeys: nil,
                                    limit: CloudSweep.maximumRecords, account: account)
        .compactMap { try? DocumentRecords.decode($0) }.filter { $0.kind == kind }
    } catch { throw safeError(error) }
  }

  /// One cleanup pass, by query on `expiresAt` rather than a walk of the zone's change history: every expired record leaves, and
  /// above the safety limit so do rebuildable copies. It measures the rest.
  func cleanExpiredDocuments(accountScope: String) async throws {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      var records: [CKRecord] = []
      // ponytail: one type after another, about a second each; CKRecord can't cross task boundaries to overlap them.
      for type in CloudSweep.recordTypes {
        records += try await queryRecords(type, CloudSweep.everyRecord, desiredKeys: CloudSweep.desiredKeys, limit: CloudSweep.maximumRecords, account: account)
      }
      let plan = CloudSweep.plan(records, now: .now)
      try await delete(plan.expired + plan.excess, account: account)
      measured = (accountScope, plan.measuredBytes)
    } catch { throw safeError(error) }
  }

  /// Disabling remote access removes this Mac's cloud copies; its local admission ledger remains authoritative. True while a
  /// pass still finds some, since a query can trail the deletes it just made.
  func cleanDisabledMacDocuments(macID: UUID, accountScope: String) async throws -> Bool {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      let owned = try await queryRecords(DocumentRecords.recordType, CloudSweep.everyRecord, desiredKeys: ["kind", "macID"],
                                         limit: CloudSweep.maximumRecords, account: account).filter {
        $0["macID"] as? String == macID.uuidString.lowercased() && $0["kind"] as? String != CloudDocument.Kind.pairingGrant.rawValue
      }
      try await delete(owned.map(\.recordID), account: account)
      return !owned.isEmpty
    } catch { throw safeError(error) }
  }
}

extension CloudKitConnection {
  func scope(_ account: Account) throws -> String {
    try PairingAccount.scope(containerIdentifier: scopeContainerIdentifier, environment: scopeEnvironment,
                             userRecordName: account.recordName)
  }

  func boundAccount(_ scope: String) async throws -> Account {
    let account = try await currentAccount()
    guard try self.scope(account) == scope else { throw CloudKitConnectionError.accountChanged }
    return account
  }

  /// When iCloud is full, clear expired copies once and try a single time more; the caller keeps its input unsent otherwise.
  private func save(_ record: CKRecord, immutable: Bool, account: Account, accountScope: String) async throws {
    let policy: CKModifyRecordsOperation.RecordSavePolicy = immutable ? .ifServerRecordUnchanged : .allKeys
    try await verifyAccount(account)
    do {
      try await modify(saving: [record], deleting: [], savePolicy: policy)
    } catch where Self.definitiveRejection(error) == .storageFull {
      try await cleanExpiredDocuments(accountScope: accountScope)
      try await verifyAccount(account)
      try await modify(saving: [record], deleting: [], savePolicy: policy)
    }
  }
}
