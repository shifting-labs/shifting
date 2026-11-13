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

/// A content-free mark that a Mac raised a decision. Its own record type has a query subscription that shows the phone a
/// visible notification; the decision itself stays in the Mac's signed snapshot. Like presence, it is unsigned and never
/// authority: tapping it only opens the Inbox, which shows what the signed snapshot says.
public enum DecisionAlerts {
  static let recordType = "ByteQuayAlert"
  static let subscriptionID = "io.github.shifting-labs.bytequay.iphone.decision-alerts.v1"
  static let text = "A Mac needs your decision."

  static func id(macID: UUID, decisionID: String) -> CKRecord.ID {
    CKRecord.ID(recordName: "alert-\(macID.uuidString.lowercased())-\(decisionID.lowercased())", zoneID: ProbeRecords.zoneID)
  }

  static func record(macID: UUID, decisionID: String, expiresAt: Date) -> CKRecord {
    let record = CKRecord(recordType: recordType, recordID: id(macID: macID, decisionID: decisionID))
    record["expiresAt"] = expiresAt
    return record
  }

  /// The decisions in a snapshot still waiting for an answer, each with its deadline in milliseconds.
  public static func pending(in projection: SnapshotProjection, now: Int64) -> [(id: String, deadline: Int64)] {
    projection.attention.compactMap { item in
      guard item.kind == .decision, item.status == .pending, let deadline = item.deadline, deadline > now else { return nil }
      return (item.id, deadline)
    }
  }

  /// The Mac an alert names, or nil for any other notification.
  public static func macID(subscriptionID: String?, recordName: String?) -> UUID? {
    guard subscriptionID == self.subscriptionID, let recordName, recordName.hasPrefix("alert-") else { return nil }
    return UUID(uuidString: String(recordName.dropFirst("alert-".count).prefix(36)))
  }

  public static func macID(fromNotification userInfo: [AnyHashable: Any]) -> UUID? {
    guard let notification = CKNotification(fromRemoteNotificationDictionary: userInfo) as? CKQueryNotification,
          notification.containerIdentifier == CloudKitConnection.containerIdentifier else { return nil }
    return macID(subscriptionID: notification.subscriptionID, recordName: notification.recordID?.recordName)
  }
}

public extension CloudKitConnection {
  /// Saving the same decision's alert again only updates it, which the subscription does not announce.
  func raiseDecisionAlert(macID: UUID, decisionID: String, expiresAt: Date, accountScope: String) async throws {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      try await verifyAccount(account)
      try await modify(saving: [DecisionAlerts.record(macID: macID, decisionID: decisionID, expiresAt: expiresAt)], deleting: [], savePolicy: .allKeys)
      try await verifyAccount(account)
    } catch { throw safeError(error) }
  }
}
