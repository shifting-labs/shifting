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

  /// What the last finished cleanup sweep found in this account, or nil before one has finished.
  func contentBytes(accountScope: String) -> Int64? {
    sweep.scope == accountScope ? sweep.measuredBytes : nil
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

  /// One page of the cleanup sweep. Call again while true; the next pass starts from the beginning of the zone.
  func cleanExpiredDocuments(accountScope: String) async throws -> Bool {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      if sweep.scope != accountScope {
        sweep = CloudSweep(scope: accountScope)
      }
      let changes = try await database.recordZoneChanges(inZoneWith: ProbeRecords.zoneID, since: sweep.cursor,
                                                         desiredKeys: CloudSweep.desiredKeys, resultsLimit: 200)
      try await verifyAccount(account)
      let records = changes.modificationResultsByID.values.compactMap { try? $0.get().record }
      try await delete(sweep.read(records, now: .now), account: account)
      if changes.moreComing {
        sweep.cursor = changes.changeToken
        return true
      }
      try await delete(sweep.finish(), account: account)
      return false
    } catch let error as CKError where error.code == .changeTokenExpired {
      sweep = CloudSweep(scope: accountScope)
      return true
    } catch { throw safeError(error) }
  }

  /// Disabling remote access removes this Mac's cloud copies; its local admission ledger remains authoritative.
  func cleanDisabledMacDocuments(macID: UUID, accountScope: String) async throws -> Bool {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      if disabledMacCleanupScope != accountScope || disabledMacCleanupID != macID {
        disabledMacCleanupToken = nil
        disabledMacCleanupScope = accountScope
        disabledMacCleanupID = macID
      }
      let changes = try await database.recordZoneChanges(inZoneWith: ProbeRecords.zoneID, since: disabledMacCleanupToken,
                                                         desiredKeys: ["kind", "macID"], resultsLimit: 200)
      try await verifyAccount(account)
      let owned = changes.modificationResultsByID.values.compactMap { try? $0.get().record }.filter {
        $0.recordType == DocumentRecords.recordType && $0["macID"] as? String == macID.uuidString.lowercased()
          && $0["kind"] as? String != CloudDocument.Kind.pairingGrant.rawValue
      }
      try await delete(owned.map(\.recordID), account: account)
      disabledMacCleanupToken = changes.moreComing ? changes.changeToken : nil
      return changes.moreComing
    } catch let error as CKError where error.code == .changeTokenExpired {
      disabledMacCleanupToken = nil
      return true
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
      var pages = 0
      while pages < 8, try await cleanExpiredDocuments(accountScope: accountScope) {
        pages += 1
      }
      try await verifyAccount(account)
      try await modify(saving: [record], deleting: [], savePolicy: policy)
    }
  }
}
