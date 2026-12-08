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

/// One pass over the shared zone, reading only small fields. It deletes every expired record, protected ones included
/// once their hard lifetime ends, and adds up what remains. Normal use stays in the low megabytes, so a total above the
/// safety limit means a defect: the pass then removes copies a Mac can publish again.
public enum CloudSweep {
  static let recordTypes = [DocumentRecords.recordType, PhoneAlerts.recordType, PresenceRecords.recordType, ProbeRecords.probeType]
  static let desiredKeys = ["kind", "expiresAt", "retained", "size"]
  /// Every record of a type, by its queryable `expiresAt`: each record type here sets it, and none can query by name.
  static var everyRecord: NSPredicate {
    NSPredicate(format: "expiresAt > %@", Date(timeIntervalSince1970: 0) as NSDate)
  }

  // ponytail: a pass reads at most this many of each type; normal use keeps the zone in the hundreds.
  static let maximumRecords = 10000
  public static let safetyLimitBytes: Int64 = 100_000_000
  /// Record names, field names, and Apple's own metadata are counted as a flat per-record estimate.
  static let recordOverheadBytes: Int64 = 1024

  /// What one pass over every record deletes: the expired ones, then, above the safety limit, requested views and then
  /// snapshots without active work, soonest-expiring first. `measuredBytes` is the size it found before any removal.
  static func plan(_ records: [CKRecord], now: Date) -> (expired: [CKRecord.ID], excess: [CKRecord.ID], measuredBytes: Int64) {
    var expired: [CKRecord.ID] = []
    var total: Int64 = 0
    var rebuildable: [(id: CKRecord.ID, views: Bool, expiresAt: Date, bytes: Int64)] = []
    for record in records {
      let expiresAt = record["expiresAt"] as? Date
      if let expiresAt, expiresAt <= now {
        expired.append(record.recordID)
        continue
      }
      let size = record.recordType == DocumentRecords.recordType ? max(0, ProbeRecords.integer(record["size"]) ?? 0) : 0
      let bytes = size + recordOverheadBytes
      total += bytes
      let kind = (record["kind"] as? String).flatMap(CloudDocument.Kind.init(rawValue:))
      if record.recordType == DocumentRecords.recordType, let expiresAt, ProbeRecords.integer(record["retained"]) == 0,
         kind == .readProjection || kind == .macSnapshot
      {
        rebuildable.append((record.recordID, kind == .readProjection, expiresAt, bytes))
      }
    }
    var excess = total - safetyLimitBytes
    var removed: [CKRecord.ID] = []
    for item in rebuildable.sorted(by: { ($0.views ? 0 : 1, $0.expiresAt) < ($1.views ? 0 : 1, $1.expiresAt) }) where excess > 0 {
      removed.append(item.id)
      excess -= item.bytes
    }
    return (expired, removed, total)
  }
}
#endif
