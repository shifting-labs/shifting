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

/// One pass over the shared zone, reading only small fields. It deletes every expired record, protected ones included
/// once their hard lifetime ends, and adds up what remains. Normal use stays in the low megabytes, so a total above the
/// safety limit means a defect: the pass then removes copies a Mac can publish again.
public struct CloudSweep {
  static let desiredKeys = ["kind", "expiresAt", "retained", "size"]
  public static let safetyLimitBytes: Int64 = 100_000_000
  /// Record names, field names, and Apple's own metadata are counted as a flat per-record estimate.
  static let recordOverheadBytes: Int64 = 1024

  private struct Rebuildable {
    let id: CKRecord.ID
    let views: Bool
    let expiresAt: Date
    let bytes: Int64
  }

  private(set) var scope: String?
  var cursor: CKServerChangeToken?
  private var total: Int64 = 0
  private var rebuildable: [Rebuildable] = []
  /// The size the last finished pass found, before any safety removal.
  private(set) var measuredBytes: Int64?

  init(scope: String? = nil) {
    self.scope = scope
  }

  /// Returns the records of this page to delete now.
  mutating func read(_ records: [CKRecord], now: Date) -> [CKRecord.ID] {
    var expired: [CKRecord.ID] = []
    for record in records {
      let expiresAt = record["expiresAt"] as? Date
      if let expiresAt, expiresAt <= now, [DocumentRecords.recordType, ProbeRecords.probeType, PresenceRecords.recordType, DecisionAlerts.recordType].contains(record.recordType) {
        expired.append(record.recordID)
        continue
      }
      // Unknown or newer records are left alone, but still counted.
      let size = record.recordType == DocumentRecords.recordType ? max(0, ProbeRecords.integer(record["size"]) ?? 0) : 0
      let bytes = size + Self.recordOverheadBytes
      total += bytes
      let kind = (record["kind"] as? String).flatMap(CloudDocument.Kind.init(rawValue:))
      if record.recordType == DocumentRecords.recordType, let expiresAt, ProbeRecords.integer(record["retained"]) == 0,
         kind == .readProjection || kind == .macSnapshot
      {
        rebuildable.append(Rebuildable(id: record.recordID, views: kind == .readProjection, expiresAt: expiresAt, bytes: bytes))
      }
    }
    return expired
  }

  /// Ends the pass. Above the safety limit, returns the rebuildable copies to remove: requested views first, then
  /// snapshots without active work, soonest-expiring first.
  mutating func finish() -> [CKRecord.ID] {
    measuredBytes = total
    var excess = total - Self.safetyLimitBytes
    var removed: [CKRecord.ID] = []
    for item in rebuildable.sorted(by: { ($0.views ? 0 : 1, $0.expiresAt) < ($1.views ? 0 : 1, $1.expiresAt) }) where excess > 0 {
      removed.append(item.id)
      excess -= item.bytes
    }
    total = 0
    rebuildable = []
    cursor = nil
    return removed
  }
}
