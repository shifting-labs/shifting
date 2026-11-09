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
import OSLog

/// Account-bound private storage. Pairing and command authority remain with the Mac.
public actor CloudKitConnection {
  public static let containerIdentifier = "iCloud.com.bytequay.companion"
  private let container: CKContainer
  let database: CKDatabase
  let scopeContainerIdentifier: String
  let scopeEnvironment: String
  private let accountChanges = AccountChangeMonitor()
  private var checking = false
  private var retry = CloudRetryGate()
  var subscriptions = CloudSubscriptionState()
  var subscriptionsChecking: Set<String> = []
  var cleanupToken: CKServerChangeToken?
  var cleanupScope: String?
  var disabledMacCleanupToken: CKServerChangeToken?
  var disabledMacCleanupScope: String?
  var disabledMacCleanupID: UUID?

  /// Construct only in a signed host with the CloudKit capability enabled.
  public init(containerIdentifier: String = CloudKitConnection.containerIdentifier) {
    let container = CKContainer(identifier: containerIdentifier)
    self.container = container
    database = container.privateCloudDatabase
    scopeContainerIdentifier = containerIdentifier
    scopeEnvironment = Bundle.main.object(forInfoDictionaryKey: "ByteQuayCloudKitEnvironment") as? String ?? "Unconfigured"
  }

  public func checkConnection(probeID: UUID) async throws -> ConnectionCheck {
    guard !checking else { throw CloudKitConnectionError.busy }
    checking = true
    defer { checking = false }
    let started = ContinuousClock.now
    do {
      let account = try await currentAccount()
      try await ensureZone(account: account)
      let probe = ConnectionProbe(now: .now)
      let id = ProbeRecords.probeID(probeID)
      try await saveProbe(probe, id: id, account: account)
      try await verifyProbe(probe, id: id, account: account)
      let used = try await removeProbe(probe, id: id, account: account)
      try await verifyAccount(account)
      let elapsed = started.duration(to: .now).components
      return ConnectionCheck(verifiedAt: .now, contentBytes: used,
                             roundTripMilliseconds: Int(elapsed.seconds * 1000 + elapsed.attoseconds / 1_000_000_000_000_000))
    } catch {
      throw safeError(error)
    }
  }

  struct Account {
    let recordName: String
    let generation: UInt64
  }

  public func retryAfterSeconds() -> Double? {
    retry.remainingSeconds()
  }

  private func checkRetry() throws {
    try Task.checkCancellation()
    guard retry.remainingSeconds() == nil else { throw CloudKitConnectionError.temporarilyUnavailable }
  }

  func currentAccount() async throws -> Account {
    do {
      try checkRetry()
      let generation = accountChanges.generation
      switch try await container.accountStatus() {
      case .available: break
      case .noAccount: throw CloudKitConnectionError.notSignedIn
      case .restricted: throw CloudKitConnectionError.restricted
      case .couldNotDetermine, .temporarilyUnavailable: throw CloudKitConnectionError.temporarilyUnavailable
      @unknown default: throw CloudKitConnectionError.temporarilyUnavailable
      }
      let recordName = try await container.userRecordID().recordName
      guard generation == accountChanges.generation else { throw CloudKitConnectionError.accountChanged }
      return Account(recordName: recordName, generation: generation)
    } catch {
      noteRetry(error)
      throw error
    }
  }

  func verifyAccount(_ account: Account) async throws {
    do {
      try Task.checkCancellation()
      guard account.generation == accountChanges.generation else { throw CloudKitConnectionError.accountChanged }
      try checkRetry()
      let recordName = try await container.userRecordID().recordName
      guard recordName == account.recordName, account.generation == accountChanges.generation else {
        throw CloudKitConnectionError.accountChanged
      }
    } catch {
      noteRetry(error)
      throw error
    }
  }

  func ensureZone(account: Account) async throws {
    let zone: CKRecordZone
    do {
      zone = try await database.recordZone(for: ProbeRecords.zoneID)
    } catch let error as CKError where error.code == .zoneNotFound || error.code == .unknownItem {
      try await verifyAccount(account)
      zone = try await database.save(CKRecordZone(zoneID: ProbeRecords.zoneID))
      try subscriptions.invalidate(scope: scope(account))
    }
    try await verifyAccount(account)
    guard zone.capabilities.contains(.atomic) else { throw CloudKitConnectionError.notConfigured }
  }

  private func load(id: CKRecord.ID, account: Account) async throws -> (budget: CKRecord?, probe: CKRecord?) {
    try await verifyAccount(account)
    // The budget must be read first: a later replacement then invalidates its CAS tag.
    let budget = try await fetchRecord(ProbeRecords.budgetID, account: account)
    let probe = try await fetchRecord(id, account: account)
    if let budget {
      _ = try ProbeRecords.usedBytes(budget)
    }
    if let probe {
      _ = try ProbeRecords.charge(probe)
    }
    return (budget, probe)
  }

  func fetchRecord(_ id: CKRecord.ID, account: Account) async throws -> CKRecord? {
    try await verifyAccount(account)
    do {
      let record = try await database.record(for: id)
      try await verifyAccount(account)
      guard record.recordID == id else { throw CloudKitConnectionError.invalidCloudData }
      return record
    } catch let error as CKError where error.code == .unknownItem {
      try await verifyAccount(account)
      return nil
    } catch {
      noteRetry(error)
      throw error
    }
  }

  func initialBudget(account: Account) async throws -> CKRecord {
    // Missing accounting cannot be reconstructed from a partial or unknown populated zone.
    let changes = try await database.recordZoneChanges(inZoneWith: ProbeRecords.zoneID, since: nil, desiredKeys: [], resultsLimit: 1)
    try await verifyAccount(account)
    guard !changes.moreComing, changes.modificationResultsByID.isEmpty, changes.deletions.isEmpty else {
      throw CloudKitConnectionError.invalidCloudData
    }
    return ProbeRecords.newBudget()
  }

  private func saveProbe(_ probe: ConnectionProbe, id: CKRecord.ID, account: Account) async throws {
    // An interrupted probe stays charged until a later check or the account-wide expiry sweep confirms its deletion.
    for attempt in 0 ..< 3 {
      let snapshot = try await load(id: id, account: account)
      let budget: CKRecord
      if let current = snapshot.budget {
        budget = current
      } else {
        guard snapshot.probe == nil else { throw CloudKitConnectionError.invalidCloudData }
        budget = try await initialBudget(account: account)
      }
      let oldCharge = try snapshot.probe.map(ProbeRecords.charge) ?? 0
      let record = snapshot.probe ?? CKRecord(recordType: ProbeRecords.probeType, recordID: id)
      record["payload"] = try probe.encoded()
      budget["usedBytes"] = try ProbeRecords.nextBudget(current: ProbeRecords.usedBytes(budget), replacing: oldCharge, with: ProbeRecords.charge(record))
      try await verifyAccount(account)
      do {
        try await modify(saving: [budget, record], deleting: [])
        try await verifyAccount(account)
        return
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
        // A lost response is settled by the stored nonce, never by repeating the write.
        do {
          try await verifyProbe(probe, id: id, account: account)
          return
        } catch let error as CloudKitConnectionError where error == .accountChanged { throw error }
        catch { throw CloudKitConnectionError.uncertainOutcome }
      }
    }
  }

  private func verifyProbe(_ expected: ConnectionProbe, id: CKRecord.ID, account: Account) async throws {
    let snapshot = try await load(id: id, account: account)
    try ProbeRecords.verify(expected, budget: snapshot.budget, record: snapshot.probe, now: .now)
  }

  func removeProbe(_ expected: ConnectionProbe, id: CKRecord.ID, account: Account) async throws -> Int64 {
    for attempt in 0 ..< 3 {
      let snapshot = try await load(id: id, account: account)
      guard let budget = snapshot.budget else { throw CloudKitConnectionError.invalidCloudData }
      let current = try ProbeRecords.usedBytes(budget)
      guard let record = snapshot.probe else { return current }
      guard let payload = record["payload"] as? Data, try ConnectionProbe.decode(payload) == expected else {
        throw CloudKitConnectionError.cleanupPending
      }
      budget["usedBytes"] = try ProbeRecords.nextBudget(current: current, replacing: ProbeRecords.charge(record), with: 0)
      try await verifyAccount(account)
      do {
        try await modify(saving: [budget], deleting: [id])
      } catch {
        try await verifyAccount(account)
        if Self.hasConflict(error), attempt < 2 {
          continue
        }
        return try await confirmCleanup(id: id, account: account)
      }
      return try await confirmCleanup(id: id, account: account)
    }
    throw CloudKitConnectionError.cleanupPending
  }

  private func confirmCleanup(id: CKRecord.ID, account: Account) async throws -> Int64 {
    do {
      let confirmed = try await load(id: id, account: account)
      guard confirmed.probe == nil, let budget = confirmed.budget else { throw CloudKitConnectionError.cleanupPending }
      return try ProbeRecords.usedBytes(budget)
    } catch let error as CloudKitConnectionError where error == .accountChanged { throw error }
    catch { throw CloudKitConnectionError.cleanupPending }
  }

  func modify(saving: [CKRecord], deleting: [CKRecord.ID]) async throws {
    try checkRetry()
    do {
      let results = try await database.modifyRecords(saving: saving, deleting: deleting, savePolicy: .ifServerRecordUnchanged, atomically: true)
      guard Set(results.saveResults.keys) == Set(saving.map(\.recordID)), Set(results.deleteResults.keys) == Set(deleting) else {
        throw CloudKitConnectionError.uncertainOutcome
      }
      var failures: [any Error] = []
      for result in results.saveResults.values {
        if case let .failure(error) = result {
          failures.append(error)
        }
      }
      for result in results.deleteResults.values {
        if case let .failure(error) = result {
          failures.append(error)
        }
      }
      if !failures.isEmpty {
        throw BatchFailure(errors: failures)
      }
    } catch {
      noteRetry(error)
      throw error
    }
  }

  private struct BatchFailure: Error {
    let errors: [any Error]
  }

  static func hasConflict(_ error: any Error) -> Bool {
    if let batch = error as? BatchFailure {
      return batch.errors.contains(where: hasConflict)
    }
    guard let cloud = error as? CKError else { return false }
    return cloud.code == .serverRecordChanged || cloud.partialErrorsByItemID?.values.contains(where: hasConflict) == true
  }

  static func definitiveRejection(_ error: any Error) -> CloudKitConnectionError? {
    if let batch = error as? BatchFailure {
      return batch.errors.compactMap(definitiveRejection).first
    }
    guard let cloud = error as? CKError else { return nil }
    switch cloud.code {
    case .quotaExceeded: return .storageFull
    case .permissionFailure, .missingEntitlement, .badContainer, .badDatabase: return .notConfigured
    case .notAuthenticated: return .notSignedIn
    case .partialFailure: return cloud.partialErrorsByItemID?.values.compactMap(definitiveRejection).first
    default: return nil
    }
  }

  private func noteRetry(_ error: any Error) {
    if let seconds = Self.retryDelay(error) {
      retry.deferRequests(for: seconds)
    }
  }

  static func retryDelay(_ error: any Error) -> Double? {
    if let batch = error as? BatchFailure {
      return batch.errors.compactMap(retryDelay).max()
    }
    guard let cloud = error as? CKError else { return nil }
    let nested = cloud.partialErrorsByItemID?.values.compactMap(retryDelay).max()
    guard [.serviceUnavailable, .requestRateLimited, .zoneBusy, .accountTemporarilyUnavailable].contains(cloud.code) else { return nested }
    let seconds = (cloud.userInfo[CKErrorRetryAfterKey] as? NSNumber)?.doubleValue
    let delay = seconds.flatMap { $0.isFinite && $0 >= 0 ? max(1, $0) : nil } ?? 60
    return max(nested ?? 0, delay)
  }

  func safeError(_ error: any Error) -> any Error {
    noteRetry(error)
    return Self.sanitizedError(error)
  }

  private static func sanitizedError(_ error: any Error) -> any Error {
    if error is CancellationError || error is CloudKitConnectionError {
      return error
    }
    if let batch = error as? BatchFailure, let first = batch.errors.first {
      return sanitizedError(first)
    }
    guard let cloud = error as? CKError else { return CloudKitConnectionError.connectionFailed }
    // Record only the public error code, never cloud record names or server payloads.
    Logger(subsystem: "com.bytequay.companion", category: "CloudKitConnection")
      .error("Connection check failed with CloudKit code \(cloud.code.rawValue, privacy: .public)")
    switch cloud.code {
    case .notAuthenticated: return CloudKitConnectionError.notSignedIn
    case .permissionFailure, .missingEntitlement, .badContainer, .badDatabase: return CloudKitConnectionError.notConfigured
    case .quotaExceeded: return CloudKitConnectionError.storageFull
    case .serviceUnavailable, .requestRateLimited, .accountTemporarilyUnavailable, .zoneBusy: return CloudKitConnectionError.temporarilyUnavailable
    default: return CloudKitConnectionError.connectionFailed
    }
  }
}

/// Notification callbacks run on arbitrary queues; the lock protects the only shared mutable value.
private final class AccountChangeMonitor: @unchecked Sendable {
  private let lock = NSLock()
  private var value: UInt64 = 0
  private var observer: NSObjectProtocol?

  init() {
    observer = NotificationCenter.default.addObserver(forName: .CKAccountChanged, object: nil, queue: nil) { [weak self] _ in
      guard let self else { return }
      lock.withLock { value &+= 1 }
    }
  }

  var generation: UInt64 {
    lock.withLock { value }
  }

  deinit {
    if let observer {
      NotificationCenter.default.removeObserver(observer)
    }
  }
}
