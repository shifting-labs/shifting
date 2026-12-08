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
import OSLog

/// Account-bound private storage. Pairing and command authority remain with the Mac.
public actor CloudKitConnection {
  public static let containerIdentifier = "iCloud.io.github.shifting-labs.shifting"
  private let container: CKContainer
  let database: CKDatabase
  let scopeContainerIdentifier: String
  let scopeEnvironment: String
  private let accountChanges = AccountChangeMonitor()
  private var checking = false
  private var retry = CloudRetryGate()
  private let savedRetry: SavedCloudRetry?
  private var account: Account?
  /// Zones known to exist, as account and zone name.
  private var readyZones: Set<String> = []
  var subscriptions = CloudSubscriptionState()
  var subscriptionsChecking: Set<String> = []
  /// What the last finished cleanup pass found in an account, before any safety removal.
  var measured: (scope: String, bytes: Int64)?
  private var budget = CloudBudget()

  /// Construct only in a signed host with the CloudKit capability enabled. `retryDefaults` keeps a delay iCloud asks for
  /// across launches.
  public init(containerIdentifier: String = CloudKitConnection.containerIdentifier, retryDefaults: UserDefaults? = nil) {
    savedRetry = retryDefaults.map(SavedCloudRetry.init)
    let container = CKContainer(identifier: containerIdentifier)
    self.container = container
    database = container.privateCloudDatabase
    scopeContainerIdentifier = containerIdentifier
    scopeEnvironment = Bundle.main.object(forInfoDictionaryKey: "ShiftingCloudKitEnvironment") as? String ?? "Unconfigured"
  }

  public func checkConnection(probeID: UUID) async throws -> ConnectionCheck {
    guard !checking else { throw CloudKitConnectionError.busy }
    checking = true
    defer { checking = false }
    let started = ContinuousClock.now
    do {
      let account = try await currentAccount()
      try await ensureZones([.shared], account: account)
      let probe = ConnectionProbe(now: .now)
      let id = ProbeRecords.probeID(probeID)
      try await verifyAccount(account)
      try await modify(saving: [ProbeRecords.record(probe, id: id)], deleting: [], savePolicy: .allKeys)
      // Reading the nonce back proves the write reached this account; a probe left by an interruption expires and is swept.
      guard let saved = try await fetchRecord(id, account: account), try ProbeRecords.decode(saved) == probe else {
        throw CloudKitConnectionError.uncertainOutcome
      }
      try await delete([id], account: account)
      return ConnectionCheck(verifiedAt: .now, roundTripMilliseconds: Int(started.duration(to: .now) / .milliseconds(1)))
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

  /// How many devices use the account now, this one included: each gets an equal share of its requests.
  public func share(devices: Int) {
    budget.share(devices: devices)
  }

  /// Waits for this request's place in the budget, at the calling task's priority. Every iCloud request comes through here.
  func admit() async throws {
    let wait = budget.take(CloudBudget.priority)
    if wait > .zero {
      try await Task.sleep(for: wait)
    }
    try checkRetry()
  }

  private func checkRetry() throws {
    try Task.checkCancellation()
    guard retry.remainingSeconds() == nil else { throw CloudKitConnectionError.temporarilyUnavailable }
  }

  func currentAccount() async throws -> Account {
    do {
      try checkRetry()
      let generation = accountChanges.generation
      // The account-change notice moves the generation, so the account is looked up again only after one.
      if let account, account.generation == generation {
        return account
      }
      try await admit()
      switch try await container.accountStatus() {
      case .available: break
      case .noAccount: throw CloudKitConnectionError.notSignedIn
      case .restricted: throw CloudKitConnectionError.restricted
      case .temporarilyUnavailable: throw CloudKitConnectionError.signInNeeded
      case .couldNotDetermine: throw CloudKitConnectionError.temporarilyUnavailable
      @unknown default: throw CloudKitConnectionError.temporarilyUnavailable
      }
      try await admit()
      let recordName = try await container.userRecordID().recordName
      guard generation == accountChanges.generation else { throw CloudKitConnectionError.accountChanged }
      let value = Account(recordName: recordName, generation: generation)
      account = value
      // After a relaunch the account check is the only request; everything after it waits out a delay iCloud asked for.
      if let remaining = try savedRetry?.remainingSeconds(scope: scope(value)) {
        retry.deferRequests(for: remaining)
      }
      return value
    } catch {
      noteRetry(error)
      throw error
    }
  }

  /// Checked around each cloud call without a network request; an account change moves the generation.
  func verifyAccount(_ account: Account) async throws {
    try Task.checkCancellation()
    guard account.generation == accountChanges.generation else { throw CloudKitConnectionError.accountChanged }
    try checkRetry()
  }

  /// Checked once per account and zone, in one request for those not yet checked; a later zone-missing error clears this, so the
  /// next call makes them again. Any device may make a zone: saving one only creates it.
  func ensureZones(_ zones: Set<CloudZone>, account: Account) async throws {
    let unchecked = zones.filter { !readyZones.contains(account.recordName + "/" + $0.name) }
    guard !unchecked.isEmpty else { return }
    try await verifyAccount(account)
    try await admit()
    let found = try await database.recordZones(for: unchecked.map(\.id))
    var missing: [CloudZone] = []
    for zone in unchecked {
      switch found[zone.id] {
      case .success?: continue
      case let .failure(error as CKError)? where error.code == .zoneNotFound || error.code == .unknownItem: missing.append(zone)
      case let .failure(error)?: throw error
      case nil: missing.append(zone)
      }
    }
    if !missing.isEmpty {
      try await verifyAccount(account)
      try await admit()
      _ = try await database.modifyRecordZones(saving: missing.map { CKRecordZone(zoneID: $0.id) }, deleting: [])
      // A zone made again lost its subscriptions with it.
      try subscriptions.invalidate(scope: scope(account))
    }
    try await verifyAccount(account)
    readyZones.formUnion(unchecked.map { account.recordName + "/" + $0.name })
  }

  func fetchRecord(_ id: CKRecord.ID, account: Account) async throws -> CKRecord? {
    try await verifyAccount(account)
    do {
      try await admit()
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

  /// The records of one type a query matches, page by page, up to `limit`. A query can trail a fresh write by a few seconds.
  func queryRecords(_ type: String, _ predicate: NSPredicate, in zone: CloudZone, desiredKeys: [String]?, limit: Int,
                    account: Account) async throws -> [CKRecord]
  {
    try await verifyAccount(account)
    do {
      try await admit()
      var page = try await database.records(matching: CKQuery(recordType: type, predicate: predicate), inZoneWith: zone.id,
                                            desiredKeys: desiredKeys, resultsLimit: min(limit, 200))
      var records = page.matchResults.compactMap { try? $0.1.get() }
      while let cursor = page.queryCursor, records.count < limit {
        try await verifyAccount(account)
        try await admit()
        page = try await database.records(continuingMatchFrom: cursor, desiredKeys: desiredKeys, resultsLimit: min(limit - records.count, 200))
        records += page.matchResults.compactMap { try? $0.1.get() }
      }
      try await verifyAccount(account)
      return records
    } catch {
      noteRetry(error)
      throw error
    }
  }

  /// Several records in one request; a missing one is absent.
  func fetchRecords(_ ids: [CKRecord.ID], account: Account) async throws -> [CKRecord.ID: CKRecord] {
    try await verifyAccount(account)
    do {
      try await admit()
      let results = try await database.records(for: ids)
      try await verifyAccount(account)
      var records: [CKRecord.ID: CKRecord] = [:]
      for id in ids {
        switch results[id] {
        case let .success(record)?:
          guard record.recordID == id else { throw CloudKitConnectionError.invalidCloudData }
          records[id] = record
        case let .failure(error as CKError)? where error.code == .unknownItem: continue
        case let .failure(error)?: throw error
        case nil: throw CloudKitConnectionError.invalidCloudData
        }
      }
      return records
    } catch {
      noteRetry(error)
      throw error
    }
  }

  func modify(saving: [CKRecord], deleting: [CKRecord.ID], savePolicy: CKModifyRecordsOperation.RecordSavePolicy = .ifServerRecordUnchanged,
              atomically: Bool = true) async throws
  {
    try checkRetry()
    do {
      try await admit()
      let results = try await database.modifyRecords(saving: saving, deleting: deleting, savePolicy: savePolicy, atomically: atomically)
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

  /// Saves that replace in place and deletes, in one request; a delete of a record another client already removed counts as done.
  func replace(saving: [CKRecord], deleting: [CKRecord.ID], account: Account) async throws {
    try await verifyAccount(account)
    try checkRetry()
    do {
      try await admit()
      let results = try await database.modifyRecords(saving: saving, deleting: deleting, savePolicy: .allKeys, atomically: false)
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
        if case let .failure(error) = result, !Self.onlyMissing(error) {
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
    try await verifyAccount(account)
  }

  /// Deleting a record that another client already removed counts as done.
  func delete(_ ids: [CKRecord.ID], account: Account) async throws {
    for start in stride(from: 0, to: ids.count, by: 200) {
      try await verifyAccount(account)
      do { try await modify(saving: [], deleting: Array(ids[start ..< min(start + 200, ids.count)]), savePolicy: .allKeys, atomically: false) }
      catch where Self.onlyMissing(error) {}
      try await verifyAccount(account)
    }
  }

  private struct BatchFailure: Error {
    let errors: [any Error]
  }

  static func onlyMissing(_ error: any Error) -> Bool {
    if let batch = error as? BatchFailure {
      return !batch.errors.isEmpty && batch.errors.allSatisfy(onlyMissing)
    }
    guard let cloud = error as? CKError else { return false }
    if cloud.code == .unknownItem {
      return true
    }
    guard cloud.code == .partialFailure, let partial = cloud.partialErrorsByItemID, !partial.isEmpty else { return false }
    return partial.values.allSatisfy(onlyMissing)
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
    if Self.hasCode(error, Self.throttles) {
      // A delay iCloud names is kept as named; without one, waits grow while refusals keep coming.
      retry.deferRequests(for: Self.retryDelay(error) ?? retry.backOff())
      if let savedRetry, let account, let scope = try? scope(account), let remaining = retry.remainingSeconds() {
        savedRetry.save(remaining, scope: scope)
      }
    }
    if Self.hasCode(error, [.notAuthenticated]) {
      account = nil
      readyZones = []
    } else if Self.hasCode(error, [.zoneNotFound, .userDeletedZone]) {
      readyZones = []
    }
  }

  static func hasCode(_ error: any Error, _ codes: Set<CKError.Code>) -> Bool {
    if let batch = error as? BatchFailure {
      return batch.errors.contains { hasCode($0, codes) }
    }
    guard let cloud = error as? CKError else { return false }
    return codes.contains(cloud.code) || cloud.partialErrorsByItemID?.values.contains { hasCode($0, codes) } == true
  }

  /// iCloud asking this device for fewer requests.
  static let throttles: Set<CKError.Code> = [.serviceUnavailable, .requestRateLimited, .zoneBusy, .accountTemporarilyUnavailable]

  /// The longest delay a throttling error or any of its parts names, or nil when none names a usable one.
  static func retryDelay(_ error: any Error) -> Double? {
    if let batch = error as? BatchFailure {
      return batch.errors.compactMap(retryDelay).max()
    }
    guard let cloud = error as? CKError else { return nil }
    let nested = cloud.partialErrorsByItemID?.values.compactMap(retryDelay).max()
    guard throttles.contains(cloud.code),
          let seconds = (cloud.userInfo[CKErrorRetryAfterKey] as? NSNumber)?.doubleValue, seconds.isFinite, seconds >= 0 else { return nested }
    return max(nested ?? 0, max(1, seconds))
  }

  func safeError(_ error: any Error) -> any Error {
    noteRetry(error)
    return Self.sanitizedError(error)
  }

  /// The CloudKit code behind the latest failure, nil when it wasn't CloudKit's, for a device's own failure log: a number only,
  /// never records or payloads.
  public static var lastFailureCode: Int? {
    failureCode.withLock { $0 }
  }

  private static let failureCode = OSAllocatedUnfairLock<Int?>(initialState: nil)

  static func sanitizedError(_ error: any Error) -> any Error {
    if error is CancellationError || error is CloudKitConnectionError {
      return error
    }
    if let batch = error as? BatchFailure, let first = batch.errors.first {
      return sanitizedError(first)
    }
    guard let cloud = error as? CKError else {
      failureCode.withLock { $0 = nil }
      return CloudKitConnectionError.connectionFailed
    }
    if cloud.code == .partialFailure, let first = cloud.partialErrorsByItemID?.values.first {
      return sanitizedError(first)
    }
    // Record only the public error code, never cloud record names or server payloads.
    failureCode.withLock { $0 = cloud.code.rawValue }
    Logger(subsystem: "io.github.shifting-labs.shifting.companion", category: "CloudKitConnection")
      .error("Connection check failed with CloudKit code \(cloud.code.rawValue, privacy: .public)")
    switch cloud.code {
    case .notAuthenticated: return CloudKitConnectionError.notSignedIn
    case .permissionFailure, .missingEntitlement, .badContainer, .badDatabase: return CloudKitConnectionError.notConfigured
    case .quotaExceeded: return CloudKitConnectionError.storageFull
    // An expired sign-in renews only with the account's password, in Settings.
    case .accountTemporarilyUnavailable: return CloudKitConnectionError.signInNeeded
    case .serviceUnavailable, .requestRateLimited, .zoneBusy: return CloudKitConnectionError.temporarilyUnavailable
    // A field whose stored type differs from the schema's comes back as a refused request.
    case .invalidArguments, .serverRejectedRequest: return CloudKitConnectionError.recordRejected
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

extension CloudKitConnection: CompanionDocuments {}
#endif
