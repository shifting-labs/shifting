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

/// Requested views have their own ceiling inside the account total, updated in the same atomic operation.
enum ProjectionBudget {
  static let id = CKRecord.ID(recordName: "requested-view-budget", zoneID: ProbeRecords.zoneID)
  static let recordType = "ByteQuayViewBudget"
  static let metadataCharge: Int64 = 4096

  static func usedBytes(_ record: CKRecord, accountBytes: Int64) throws -> Int64 {
    guard record.recordType == recordType, record.recordID == id, Set(record.allKeys()) == ["version", "usedBytes"],
          let version = ProbeRecords.integer(record["version"]), version == 1,
          let used = ProbeRecords.integer(record["usedBytes"]), (0 ... BudgetPolicy.detailCacheLimitBytes).contains(used),
          accountBytes >= ProbeRecords.budgetCharge + metadataCharge + used else { throw CloudKitConnectionError.invalidCloudData }
    return used
  }

  static func replacing(_ record: CKRecord, current: Int64, oldCharge: Int64, newCharge: Int64) throws {
    guard current >= 0, oldCharge >= 0, oldCharge <= current, newCharge >= 0 else { throw CloudKitConnectionError.invalidCloudData }
    let (next, overflow) = (current - oldCharge).addingReportingOverflow(newCharge)
    guard !overflow, next <= BudgetPolicy.detailCacheLimitBytes else { throw CloudKitConnectionError.storageFull }
    record["usedBytes"] = next
  }

  static func empty() -> CKRecord {
    let record = CKRecord(recordType: recordType, recordID: id)
    record["version"] = Int64(1)
    record["usedBytes"] = Int64(0)
    return record
  }
}

extension CloudKitConnection {
  func initialProjectionBudget(account: Account) async throws -> CKRecord {
    // Missing accounting is safe to initialize only when no view has ever been admitted without it.
    var token: CKServerChangeToken?
    repeat {
      let changes = try await database.recordZoneChanges(inZoneWith: ProbeRecords.zoneID, since: token, desiredKeys: ["kind"], resultsLimit: 100)
      try await verifyAccount(account)
      for result in changes.modificationResultsByID.values {
        let record = try result.get().record
        guard record.recordType != ProjectionBudget.recordType,
              record.recordType != DocumentRecords.recordType || record["kind"] as? String != CloudDocument.Kind.readProjection.rawValue
        else {
          throw CloudKitConnectionError.invalidCloudData
        }
      }
      if !changes.moreComing {
        return ProjectionBudget.empty()
      }
      token = changes.changeToken
    } while true
  }
}
