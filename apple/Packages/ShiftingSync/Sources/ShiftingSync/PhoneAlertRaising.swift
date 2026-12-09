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
#if canImport(CryptoKit)
  import CryptoKit
#else
  import Crypto
#endif
import Foundation

/// Which alerts a Mac's status raises, which of them still need iCloud after the server pushed some, and how a phone opens a pushed
/// one. Portable, so a computer without iCloud raises them the same way.
public extension PhoneAlerts {
  struct Alert: Equatable, Sendable {
    /// One per event, so raising it again only updates its record, which the subscription does not announce.
    public let id: String
    public let kind: Kind
    /// Approval, Question, Delivered, Stopped or Reminder.
    public let label: String
    public let expiresAt: Int64
  }

  /// Pending decisions and ringing reminders every time, since an existing record is not announced again; results and stops only
  /// when they are new since `previous`. Without a previous snapshot only decisions and reminders alert, so a restart never repeats
  /// old news.
  static func alerts(in projection: SnapshotProjection, previous: SnapshotProjection?, now: Int64) -> [Alert] {
    let day: Int64 = 86_400_000
    var alerts: [Alert] = projection.attention.compactMap { item in
      guard item.kind == .decision, item.status == .pending, let deadline = item.deadline, deadline > now else { return nil }
      return Alert(id: item.id, kind: .decision, label: item.ask == .question ? "Question" : "Approval", expiresAt: deadline)
    }
    alerts += projection.reminders.map { Alert(id: $0.alertID, kind: .reminder, label: "Reminder", expiresAt: now + day) }
    guard let previous else { return alerts }
    let results = Set(previous.attention.filter { $0.kind == .result }.map(\.id))
    alerts += projection.attention.filter { $0.kind == .result && !results.contains($0.id) }
      .map { Alert(id: "result-\($0.id)", kind: .result, label: "Delivered", expiresAt: now + day) }
    let stopped = Set(previous.tasks.compactMap(stopKey))
    alerts += projection.tasks.compactMap(stopKey).filter { !stopped.contains($0) }
      .map { Alert(id: "stopped-\($0)", kind: .stopped, label: "Stopped", expiresAt: now + day) }
    return alerts
  }

  /// Which alerts a computer's statuses raise, one after another: a pending decision or a ringing reminder alerts once while it
  /// stays, and a new result or stop alerts once against the last status that went out. It starts with no status, so a restart
  /// never repeats old news.
  struct Raiser: Equatable, Sendable {
    /// Decisions and reminders that alerted and still stand.
    private var standing: Set<String> = []
    /// The status new results and stops are compared with.
    private var baseline: SnapshotProjection?

    public init() {}

    private init(standing: Set<String>, baseline: SnapshotProjection?) {
      self.standing = standing
      self.baseline = baseline
    }

    /// The alerts `projection` raises now, and the raiser to keep once they and the status went out.
    public func raising(_ projection: SnapshotProjection, now: Int64) -> (alerts: [Alert], next: Raiser) {
      let alerts = PhoneAlerts.alerts(in: projection, previous: baseline, now: now)
      let stands = Set(alerts.filter { $0.kind == .decision || $0.kind == .reminder }.map(\.id))
      let raising = alerts.filter { !standing.intersection(stands).contains($0.id) }
      return (raising, Raiser(standing: standing.intersection(stands).union(raising.map(\.id).filter(stands.contains)), baseline: projection))
    }
  }

  /// The task an alert's card reads, named as `alerts(in:previous:now:)` names its alert; nil until the snapshot holds it.
  static func task(alertID: String, in projection: SnapshotProjection) -> (workspaceID: String, taskID: String)? {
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

  /// A new alert a Remote server pushed to one phone, as Apple took it.
  struct Pushed: Hashable, Sendable {
    public let alertID: String
    public let phone: UUID

    public init(alertID: String, phone: UUID) {
      self.alertID = alertID
      self.phone = phone
    }
  }

  /// The new alerts that go as iCloud records once the pushes are done, so each phone gets one banner: an alert a phone wants and
  /// didn't get by push, or any alert for a phone that hasn't said which kinds it wants, which its own subscription then filters.
  /// With no phone on the server, all of them.
  static func forCloud(_ alerts: [Alert], kinds: [UUID: Set<Kind>?], pushed: Set<Pushed>) -> [Alert] {
    guard !kinds.isEmpty else { return alerts }
    return alerts.filter { alert in
      kinds.contains { phone, wanted in
        guard let wanted else { return true }
        return wanted.contains(alert.kind) && !pushed.contains(Pushed(alertID: alert.id, phone: phone))
      }
    }
  }

  /// A Remote server's push: its sealed alert, opened with one of this phone's sealing keys and checked against its Mac's key.
  /// Nil for any other notification, or one that doesn't check out.
  static func open(pushed userInfo: [AnyHashable: Any], keys: AlertKeys, sealing: [P256.KeyAgreement.PrivateKey], now: Int64) -> MacAlert? {
    guard let envelope = userInfo["envelope"] as? [String: Any], let id = (envelope["id"] as? String).flatMap(UUID.init(uuidString:)),
          let from = (envelope["from"] as? String).flatMap(UUID.init(uuidString:)), let mac = keys.macs.first(where: { $0.id == from }),
          let sealed = (envelope["sealed"] as? String).flatMap({ Data(base64Encoded: $0) }) else { return nil }
    let info = Sealing.envelopeInfo(from: from, to: keys.phoneID, id: id)
    guard let payload = sealing.lazy.compactMap({ try? Sealing.open(sealed, with: $0, info: info) }).first,
          case let .alert(signed) = try? LinkMessage.decode(payload) else { return nil }
    return try? MacAlert.open(signed, mac: mac, phoneID: keys.phoneID, now: now)
  }
}
