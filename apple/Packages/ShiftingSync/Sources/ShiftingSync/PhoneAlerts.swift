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
import UserNotifications

/// A mark that a Mac raised a decision, a result or a stopped task. Its record type has a query subscription that shows the phone
/// a visible notification naming only the Mac and the kind; what happened stays in the Mac's signed snapshot. Like presence, it is
/// unsigned and never authority: tapping it only opens the app, which shows what the signed snapshot says.
public enum PhoneAlerts {
  /// The kinds Settings › Notifications turns on and off.
  public enum Kind: String, CaseIterable, Codable, Sendable {
    case decision, result, stopped
  }

  public struct Alert: Equatable, Sendable {
    /// One per event, so raising it again only updates its record, which the subscription does not announce.
    public let id: String
    public let kind: Kind
    /// Approval, Question, Delivered or Stopped.
    public let label: String
    public let expiresAt: Int64
  }

  static let recordType = "ShiftingAlert"
  // Kept from when only decisions alerted, so saving the subscription replaces the earlier one on a phone that has it.
  static let subscriptionID = "io.github.shifting-labs.shifting.iphone.decision-alerts.v1"
  static let enabledKey = "phoneAlerts.enabledKinds"
  public static let defaultKinds: Set<Kind> = [.decision, .result]

  /// The lock-screen text: the Mac and the kind, never the question or the task.
  public static func title(macName: String, label: String) -> String {
    "\(macName) · \(label)"
  }

  static func id(macID: UUID, alertID: String) -> CKRecord.ID {
    CKRecord.ID(recordName: "alert-\(macID.uuidString.lowercased())-\(alertID.lowercased())", zoneID: ProbeRecords.zoneID)
  }

  static func record(macID: UUID, macName: String, alert: Alert) -> CKRecord {
    let record = CKRecord(recordType: recordType, recordID: id(macID: macID, alertID: alert.id))
    record["expiresAt"] = Date(timeIntervalSince1970: Double(alert.expiresAt) / 1000)
    record["kind"] = alert.kind.rawValue
    record["title"] = title(macName: macName, label: alert.label)
    return record
  }

  /// Pending decisions every time, since an existing record is not announced again; results and stops only when they are new
  /// since `previous`. Without a previous snapshot nothing but decisions alerts, so a restart never repeats old news.
  public static func alerts(in projection: SnapshotProjection, previous: SnapshotProjection?, now: Int64) -> [Alert] {
    var alerts: [Alert] = projection.attention.compactMap { item in
      guard item.kind == .decision, item.status == .pending, let deadline = item.deadline, deadline > now else { return nil }
      return Alert(id: item.id, kind: .decision, label: item.ask == .question ? "Question" : "Approval", expiresAt: deadline)
    }
    guard let previous else { return alerts }
    let day: Int64 = 86_400_000
    let results = Set(previous.attention.filter { $0.kind == .result }.map(\.id))
    alerts += projection.attention.filter { $0.kind == .result && !results.contains($0.id) }
      .map { Alert(id: "result-\($0.id)", kind: .result, label: "Delivered", expiresAt: now + day) }
    let stopped = Set(previous.tasks.compactMap(stopKey))
    alerts += projection.tasks.compactMap(stopKey).filter { !stopped.contains($0) }
      .map { Alert(id: "stopped-\($0)", kind: .stopped, label: "Stopped", expiresAt: now + day) }
    return alerts
  }

  /// The task an alert's card reads, named as `alerts(in:previous:now:)` names its alert; nil until the snapshot holds it.
  public static func task(alertID: String, in projection: SnapshotProjection) -> (workspaceID: String, taskID: String)? {
    let id = alertID.lowercased()
    if let item = projection.attention.first(where: { ($0.kind == .decision ? $0.id : "result-\($0.id)").lowercased() == id }) {
      return (item.workspaceID, item.taskID)
    }
    return projection.tasks.first { stopKey($0).map { "stopped-\($0)".lowercased() } == id }.map { ($0.workspaceID, $0.id) }
  }

  /// A stopped or failed run, once per run of the task.
  private static func stopKey(_ task: SnapshotProjection.Task) -> String? {
    [.stopped, .failed].contains(task.status) ? "\(task.id)-\(task.startedAt)" : nil
  }

  /// The kinds this phone shows.
  public static func enabledKinds(_ defaults: UserDefaults = .standard) -> Set<Kind> {
    guard let saved = defaults.stringArray(forKey: enabledKey) else { return defaultKinds }
    return Set(saved.compactMap(Kind.init))
  }

  public static func setEnabledKinds(_ kinds: Set<Kind>, defaults: UserDefaults = .standard) {
    defaults.set(kinds.map(\.rawValue).sorted(), forKey: enabledKey)
  }

  static func predicate(_ kinds: Set<Kind>) -> NSPredicate {
    NSPredicate(format: "kind IN %@", kinds.map(\.rawValue).sorted())
  }

  /// The Mac an alert names, or nil for any other notification.
  public static func macID(subscriptionID: String?, recordName: String?) -> UUID? {
    guard subscriptionID == self.subscriptionID, let recordName, recordName.hasPrefix("alert-") else { return nil }
    return UUID(uuidString: String(recordName.dropFirst("alert-".count).prefix(36)))
  }

  /// The alert's own id from its record name: a decision's id, or `result-…` or `stopped-…`.
  public static func alertID(recordName: String) -> String? {
    let prefix = "alert-".count + 36 + 1
    guard recordName.hasPrefix("alert-"), recordName.count > prefix else { return nil }
    return String(recordName.dropFirst(prefix))
  }

  public static func macID(fromNotification userInfo: [AnyHashable: Any]) -> UUID? {
    alert(fromNotification: userInfo)?.macID
  }

  /// The Mac and the alert a notification names, or nil for any other notification.
  public static func alert(fromNotification userInfo: [AnyHashable: Any]) -> (macID: UUID, alertID: String)? {
    guard let notification = CKNotification(fromRemoteNotificationDictionary: userInfo) as? CKQueryNotification,
          notification.containerIdentifier == CloudKitConnection.containerIdentifier, let recordName = notification.recordID?.recordName,
          let macID = macID(subscriptionID: notification.subscriptionID, recordName: recordName), let alertID = alertID(recordName: recordName) else { return nil }
    return (macID, alertID)
  }

  /// A notification iOS still shows for one of these alerts, and when it showed it by this phone's clock.
  public struct Shown: Equatable, Sendable {
    public let identifier: String
    public let macID: UUID
    public let alertID: String
    public let shownAt: Int64

    public init(identifier: String, macID: UUID, alertID: String, shownAt: Int64) {
      self.identifier = identifier
      self.macID = macID
      self.alertID = alertID
      self.shownAt = shownAt
    }
  }

  /// The shown alerts that are handled, by identifier:
  /// - a decision once its own Mac's status lists it as no longer pending, or once it was shown longer ago than any decision waits,
  ///   plus a minute for the trip and the two clocks;
  /// - a result once its own Mac's status lists it cleared from Home, there or on a phone;
  /// - a stop once its own Mac's status lists that task started again;
  /// - a result or a stop once it was shown a day ago.
  /// Missing from a status proves nothing, since a status can be old or cut short, so only this phone's clock times an alert out.
  public static func handled(_ shown: [Shown], statuses: [MacSnapshot], now: Int64) -> [String] {
    let settled = Set(statuses.flatMap { status in
      status.snapshot.attention.compactMap { item -> String? in
        switch item.kind {
        case .decision: item.status == .pending ? nil : "\(status.macID)/\(item.id)"
        case .result: item.clearedAt == nil ? nil : "\(status.macID)/result-\(item.id)"
        }
      }
    })
    let started = Dictionary(statuses.flatMap { status in status.snapshot.tasks.map { ("\(status.macID)/\($0.id.lowercased())", $0.startedAt) } },
                             uniquingKeysWith: max)
    let day: Int64 = 86_400_000
    return shown.filter { alert in
      let id = alert.alertID.lowercased()
      let age = now - alert.shownAt
      if id.hasPrefix("stopped-") {
        // Named for the task and its run's start, so a later start is a new run.
        let run = id.dropFirst("stopped-".count)
        guard let dash = run.lastIndex(of: "-"), let start = Int64(run[run.index(after: dash)...]) else { return age > day }
        return age > day || started["\(alert.macID)/\(run[..<dash])"].map { $0 > start } ?? false
      }
      return settled.contains("\(alert.macID)/\(id)") || age > (id.hasPrefix("result-") ? day : SnapshotProjection.Attention.decisionWait + 60000)
    }.map(\.identifier)
  }

  /// Takes the handled alerts off this phone. Only this app may remove what iOS already shows, so the app and its notification
  /// extension call this whenever they hold their Macs' status.
  public static func clearHandled(statuses: [MacSnapshot], now: Date = .now) async {
    let center = UNUserNotificationCenter.current()
    let shown = await center.deliveredNotifications().compactMap { notification in
      alert(fromNotification: notification.request.content.userInfo).map {
        Shown(identifier: notification.request.identifier, macID: $0.macID, alertID: $0.alertID, shownAt: Int64(notification.date.timeIntervalSince1970 * 1000))
      }
    }
    let ids = handled(shown, statuses: statuses, now: Int64(now.timeIntervalSince1970 * 1000))
    if !ids.isEmpty {
      center.removeDeliveredNotifications(withIdentifiers: ids)
    }
  }
}

public extension CloudKitConnection {
  /// Saving the same alert again only updates it, which the subscription does not announce.
  func raiseAlert(_ alert: PhoneAlerts.Alert, macID: UUID, macName: String, accountScope: String) async throws {
    do {
      let account = try await boundAccount(accountScope)
      try await ensureZones([.shared], account: account)
      try await verifyAccount(account)
      try await modify(saving: [PhoneAlerts.record(macID: macID, macName: macName, alert: alert)], deleting: [], savePolicy: .allKeys)
      try await verifyAccount(account)
    } catch { throw safeError(error) }
  }

  /// A Mac's status and the alerts that name it, in one request, so a tapped alert finds the status it names.
  func publishStatus(_ status: CloudDocument, alerts: [PhoneAlerts.Alert], macID: UUID, macName: String, accountScope: String) async throws {
    try await replaceDocuments([status], accountScope: accountScope) {
      alerts.map { PhoneAlerts.record(macID: macID, macName: macName, alert: $0) }
    }
  }

  /// Applies Settings › Notifications: the subscription then fires only for the kinds still on, and none at all when every one is off.
  func refreshAlertSubscription(accountScope: String) async throws {
    subscriptions.forget(scope: accountScope, client: .phoneAlerts)
    try await ensureChangeSubscription(accountScope: accountScope, client: .phoneAlerts)
  }
}
