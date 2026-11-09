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
    catch { throw Self.safeError(error) }
  }

  func document(for key: String, accountScope: String) async throws -> CloudDocument? {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      guard let record = try await fetchRecord(DocumentRecords.id(key), account: account) else { return nil }
      return try DocumentRecords.decode(record)
    } catch { throw Self.safeError(error) }
  }

  func contentBytes(accountScope: String) async throws -> Int64 {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      guard let budget = try await fetchRecord(ProbeRecords.budgetID, account: account) else {
        _ = try await initialBudget(account: account)
        return 0
      }
      return try ProbeRecords.usedBytes(budget)
    } catch { throw Self.safeError(error) }
  }

  @discardableResult
  func putDocument(_ document: CloudDocument, accountScope: String) async throws -> Int64 {
    do {
      try document.validate()
      guard document.expiresAt <= Date.now.addingTimeInterval(document.kind.lifetime + 30) else {
        throw CloudKitConnectionError.invalidCloudData
      }
      // Continue a bounded sweep before growth; the budget CAS still gates admission.
      do { _ = try await cleanExpiredDocuments(accountScope: accountScope) }
      catch let error as CloudKitConnectionError where error == .accountChanged { throw error }
      catch {
        // An unrelated stale record must not block revocation receipts; admission still fails closed below.
        try Task.checkCancellation()
      }
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      let id = try DocumentRecords.id(document.key)
      for attempt in 0 ..< 3 {
        // Sequential reads make every intervening content mutation invalidate this budget tag.
        let existingBudget = try await fetchRecord(ProbeRecords.budgetID, account: account)
        let existing = try await fetchRecord(id, account: account)
        let budget: CKRecord
        if let existingBudget {
          budget = existingBudget
        } else {
          guard existing == nil else { throw CloudKitConnectionError.invalidCloudData }
          budget = try await initialBudget(account: account)
        }
        let used = try ProbeRecords.usedBytes(budget)
        let oldCharge = try existing.map(DocumentRecords.charge) ?? 0
        _ = try ProbeRecords.nextBudget(current: used, replacing: oldCharge, with: oldCharge)
        var viewBudget: CKRecord?
        var viewBytes: Int64 = 0
        var addedMetadata: Int64 = 0
        if document.kind == .readProjection {
          if let current = try await fetchRecord(ProjectionBudget.id, account: account) {
            viewBudget = current
            viewBytes = try ProjectionBudget.usedBytes(current, accountBytes: used)
            guard oldCharge <= viewBytes else { throw CloudKitConnectionError.invalidCloudData }
          } else {
            guard existing == nil else { throw CloudKitConnectionError.invalidCloudData }
            viewBudget = try await initialProjectionBudget(account: account)
            addedMetadata = ProjectionBudget.metadataCharge
          }
        }
        if let existing {
          let previous = try DocumentRecords.decode(existing)
          guard previous.kind == document.kind, previous.macID == document.macID else {
            throw CloudKitConnectionError.invalidCloudData
          }
          if previous == document {
            return used
          }
          // A retry keeps the original signed claim/request; new intent requires a new identifier.
          guard document.kind != .pairingClaim, document.kind != .remoteRequest else { throw CloudKitConnectionError.invalidCloudData }
        }
        let record = existing ?? CKRecord(recordType: DocumentRecords.recordType, recordID: id)
        DocumentRecords.apply(document, to: record)
        let charge = try DocumentRecords.charge(record)
        let next = try ProbeRecords.nextBudget(current: used, replacing: oldCharge, with: charge + addedMetadata, preservingCommandReserve: !document.mayUseCommandReserve)
        if let viewBudget {
          try ProjectionBudget.replacing(viewBudget, current: viewBytes, oldCharge: oldCharge, newCharge: charge)
        }
        budget["usedBytes"] = next
        try await verifyAccount(account)
        do {
          try await modify(saving: [budget, record] + (viewBudget.map { [$0] } ?? []), deleting: [])
          try await verifyAccount(account)
          return next
        } catch {
          try await verifyAccount(account)
          if Self.hasConflict(error) {
            if attempt < 2 {
              continue
            }
            throw CloudKitConnectionError.busy
          }
          if let rejection = Self.definitiveRejection(error) {
            throw rejection
          }
          // Read back the exact payload after an ambiguous save; never debit a second time.
          guard let confirmed = try? await fetchRecord(id, account: account),
                (try? DocumentRecords.decode(confirmed)) == document,
                let confirmedBudget = try? await fetchRecord(ProbeRecords.budgetID, account: account)
          else { throw CloudKitConnectionError.uncertainOutcome }
          try await verifyAccount(account)
          let confirmedUsed = try ProbeRecords.usedBytes(confirmedBudget)
          let charge = try DocumentRecords.charge(confirmed)
          _ = try ProbeRecords.nextBudget(current: confirmedUsed, replacing: charge, with: charge)
          if document.kind == .readProjection {
            guard let confirmedViews = try await fetchRecord(ProjectionBudget.id, account: account),
                  try ProjectionBudget.usedBytes(confirmedViews, accountBytes: confirmedUsed) >= charge
            else {
              throw CloudKitConnectionError.uncertainOutcome
            }
          }
          return confirmedUsed
        }
      }
      throw CloudKitConnectionError.busy
    } catch { throw Self.safeError(error) }
  }

  @discardableResult
  func removeDocument(_ key: String, accountScope: String, matchingPayload: Data? = nil) async throws -> Int64 {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      return try await deleteDocument(key, account: account, expiredOnly: false, matchingPayload: matchingPayload)
    } catch { throw Self.safeError(error) }
  }

  /// One bounded sweep page. Call again while true; a finished sweep restarts from the beginning next time.
  func cleanExpiredDocuments(accountScope: String) async throws -> Bool {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      if cleanupScope != accountScope {
        cleanupToken = nil
        cleanupScope = accountScope
      }
      let changes = try await database.recordZoneChanges(inZoneWith: ProbeRecords.zoneID, since: cleanupToken, resultsLimit: 100)
      try await verifyAccount(account)
      let now = Date.now
      var candidates: [CloudDocument] = []
      for result in changes.modificationResultsByID.values {
        let record = try result.get().record
        if record.recordType == DocumentRecords.recordType {
          // Unknown or malformed content is not safe to debit, but cannot block cleanup of other records.
          if let document = try? DocumentRecords.decode(record), !document.retainWhileActive,
             document.expiresAt <= now || document.pressureEvictable
          {
            candidates.append(document)
          }
        } else if record.recordType == ProbeRecords.probeType,
                  let data = record["payload"] as? Data,
                  let probe = try? ConnectionProbe.decode(data), probe.expiresAt <= now
        {
          // The nonce check in removeProbe preserves a newer check on the same installation.
          do { _ = try await removeProbe(probe, id: record.recordID, account: account) }
          catch CloudKitConnectionError.cleanupPending { continue }
        }
      }
      if candidates.contains(where: { $0.expiresAt > now }) {
        guard let budget = try await fetchRecord(ProbeRecords.budgetID, account: account) else { throw CloudKitConnectionError.invalidCloudData }
        let used = try ProbeRecords.usedBytes(budget)
        let views = try await fetchRecord(ProjectionBudget.id, account: account)
        let viewBytes = try views.map { try ProjectionBudget.usedBytes($0, accountBytes: used) } ?? 0
        candidates = candidates.filter { document in
          document.expiresAt <= now || used >= BudgetPolicy.cleanupThresholdBytes
            || document.kind == .readProjection && viewBytes >= BudgetPolicy.detailCleanupThresholdBytes
        }
      }
      // Expired content first; then the oldest requested views before compact completed-work copies.
      candidates.sort {
        let left = $0.expiresAt <= now ? 0 : $0.kind == .readProjection ? 1 : 2
        let right = $1.expiresAt <= now ? 0 : $1.kind == .readProjection ? 1 : 2
        return left == right ? $0.expiresAt < $1.expiresAt : left < right
      }
      var deleted = 0
      for document in candidates {
        _ = try await deleteDocument(document.key, account: account, expiredOnly: true, allowPressure: true)
        deleted += 1
        // Keep this page's starting cursor so a long cleanup cannot block one sync operation indefinitely.
        if deleted == 8 {
          return true
        }
      }
      try await verifyAccount(account)
      cleanupToken = changes.moreComing ? changes.changeToken : nil
      return changes.moreComing
    } catch let error as CKError where error.code == .changeTokenExpired {
      cleanupToken = nil
      return true
    } catch { throw Self.safeError(error) }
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
      let changes = try await database.recordZoneChanges(inZoneWith: ProbeRecords.zoneID, since: disabledMacCleanupToken, resultsLimit: 100)
      try await verifyAccount(account)
      var removed = 0
      for result in changes.modificationResultsByID.values {
        let record = try result.get().record
        guard let document = try? DocumentRecords.decode(record), document.macID == macID,
              document.kind != .pairingGrant else { continue }
        _ = try await deleteDocument(document.key, account: account, expiredOnly: false, matchingPayload: document.payload)
        removed += 1
        if removed == 8 {
          return true
        }
      }
      disabledMacCleanupToken = changes.moreComing ? changes.changeToken : nil
      return changes.moreComing
    } catch let error as CKError where error.code == .changeTokenExpired {
      disabledMacCleanupToken = nil
      return true
    } catch { throw Self.safeError(error) }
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

  func deletionNeeded(_ document: CloudDocument, account: Account, budget: CKRecord? = nil) async throws -> Bool {
    guard !document.retainWhileActive else { return false }
    if document.expiresAt <= .now {
      return true
    }
    guard document.pressureEvictable else { return false }
    let current: CKRecord? = if let budget {
      budget
    } else {
      try await fetchRecord(ProbeRecords.budgetID, account: account)
    }
    guard let current else { throw CloudKitConnectionError.invalidCloudData }
    let used = try ProbeRecords.usedBytes(current)
    if used >= BudgetPolicy.cleanupThresholdBytes {
      return true
    }
    guard document.kind == .readProjection, let views = try await fetchRecord(ProjectionBudget.id, account: account) else { return false }
    return try ProjectionBudget.usedBytes(views, accountBytes: used) >= BudgetPolicy.detailCleanupThresholdBytes
  }

  func deleteDocument(_ key: String, account: Account, expiredOnly: Bool, matchingPayload: Data? = nil, allowPressure: Bool = false) async throws -> Int64 {
    let id = try DocumentRecords.id(key)
    for attempt in 0 ..< 3 {
      let budget = try await fetchRecord(ProbeRecords.budgetID, account: account)
      let record = try await fetchRecord(id, account: account)
      guard let budget else {
        guard record == nil else { throw CloudKitConnectionError.invalidCloudData }
        _ = try await initialBudget(account: account)
        return 0
      }
      let used = try ProbeRecords.usedBytes(budget)
      guard let record else { return used }
      let document = try DocumentRecords.decode(record)
      // A view refresh may replace its interest while the previous response is being published.
      if let matchingPayload, document.payload != matchingPayload {
        return used
      }
      if expiredOnly {
        if allowPressure {
          guard try await deletionNeeded(document, account: account, budget: budget) else { return used }
        } else if document.expiresAt > .now || document.retainWhileActive {
          return used
        }
      }
      let charge = try DocumentRecords.charge(record)
      var changes = [budget]
      if document.kind == .readProjection {
        guard let views = try await fetchRecord(ProjectionBudget.id, account: account) else { throw CloudKitConnectionError.invalidCloudData }
        let viewBytes = try ProjectionBudget.usedBytes(views, accountBytes: used)
        try ProjectionBudget.replacing(views, current: viewBytes, oldCharge: charge, newCharge: 0)
        changes.append(views)
      }
      budget["usedBytes"] = try ProbeRecords.nextBudget(current: used, replacing: charge, with: 0)
      try await verifyAccount(account)
      do { try await modify(saving: changes, deleting: [id]) }
      catch {
        try await verifyAccount(account)
        if Self.hasConflict(error), attempt < 2 {
          continue
        }
        // No automatic retry when the deletion's outcome is unknown.
      }
      guard try await fetchRecord(id, account: account) == nil,
            let confirmed = try await fetchRecord(ProbeRecords.budgetID, account: account)
      else { throw CloudKitConnectionError.cleanupPending }
      return try ProbeRecords.usedBytes(confirmed)
    }
    throw CloudKitConnectionError.cleanupPending
  }
}
