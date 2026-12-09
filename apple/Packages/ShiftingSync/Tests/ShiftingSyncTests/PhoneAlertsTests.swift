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
import CryptoKit
import Foundation
@testable import ShiftingSync
import Testing

private let now: Int64 = 2_000_000_000_000
private let task = UUID().uuidString.lowercased()

private func decision(_ id: String = UUID().uuidString.lowercased(), at occurred: Int64, status: SnapshotProjection.Attention.Status = .pending,
                      ask: SnapshotProjection.Attention.Ask = .approval) throws -> SnapshotProjection.Attention
{
  let deadline = occurred + 5 * 60 * 1000
  return try SnapshotProjection.Attention(id: id, kind: .decision, workspaceID: "workspace", taskID: task, turnID: UUID().uuidString, decisionID: id,
                                          title: "Allow a command", occurredAt: occurred, revision: status == .pending ? 0 : occurred + 1, status: status,
                                          expiresAt: (status == .pending ? deadline : occurred + 1) + 7 * 86400 * 1000, deadline: deadline,
                                          ask: status == .pending ? ask : nil)
}

private func result(_ id: String = UUID().uuidString.lowercased(), clearedAt: Int64? = nil) throws -> SnapshotProjection.Attention {
  try SnapshotProjection.Attention(id: id, kind: .result, workspaceID: "workspace", taskID: id, title: "Done", occurredAt: now - 5000,
                                   revision: now - 5000, status: .available, expiresAt: now + 86_400_000, clearedAt: clearedAt)
}

private func run(_ status: SnapshotProjection.Task.Status, startedAt: Int64 = now - 60000) throws -> SnapshotProjection.Task {
  try SnapshotProjection.Task(id: task, workspaceID: "workspace", title: "Task", repository: "sample/app", kind: .task, targetID: task, status: status,
                              startedAt: startedAt, agent: "Codex")
}

@Test func onlyPendingDecisionsBeforeTheirDeadlineAlertAndNameTheirKind() throws {
  let waiting = try decision(at: now - 1000)
  let question = try decision(at: now - 2000, ask: .question)
  let projection = try SnapshotProjection(tasks: [], truncated: false, attention: [
    waiting, question, decision(at: now - 6 * 60 * 1000), decision(at: now - 1000, status: .resolved), result(),
  ])
  let alerts = PhoneAlerts.alerts(in: projection, previous: nil, now: now)
  #expect(alerts.map(\.id) == [waiting.id, question.id] && alerts.map(\.label) == ["Approval", "Question"])
  #expect(alerts.first?.expiresAt == waiting.deadline && alerts.allSatisfy { $0.kind == .decision })
}

@Test func aRingingReminderAlertsInItsOwnWordsWithDoneAndSnooze() throws {
  let id = UUID().uuidString
  let reminder = try SnapshotProjection.Reminder(id: id, title: "Post standup notes", at: now + 600_000, ringsAt: now - 1000)
  let projection = try SnapshotProjection(tasks: [], truncated: false, reminders: [reminder])
  let alerts = PhoneAlerts.alerts(in: projection, previous: nil, now: now)
  #expect(alerts.map(\.id) == ["reminder-\(id.lowercased())-\(now - 1000)"] && alerts.map(\.kind) == [.reminder] && alerts.map(\.label) == ["Reminder"])
  let content = try #require(AlertContent.make(alertID: alerts[0].id, snapshot: projection, now: now))
  #expect(content.verdict == "Post standup notes" && content.option?.id == "done" && content.secondary?.id == "snooze"
    && content.card == "reminder:\(id.lowercased()):\(now + 600_000)")
  // Snoozed, it rings again under a new id; the old one has no content left.
  #expect(AlertContent.make(alertID: "reminder-\(id.lowercased())-\(now - 9000)", snapshot: projection, now: now) == nil)
  #expect(throws: PairingError.self) { try SnapshotProjection.Reminder(id: "r1", title: "Post standup notes", at: now, ringsAt: now) }
  #expect(throws: PairingError.self) { try SnapshotProjection.Reminder(id: id, title: "Two\nlines", at: now, ringsAt: now) }
}

@Test func aReminderLeavesThePhoneOnceAStatusPublishedAfterItRangNoLongerListsIt() throws {
  let studio = UUID()
  let rang = now - 120_000
  let ringing = try SnapshotProjection.Reminder(id: UUID().uuidString, title: "Post standup notes", at: rang, ringsAt: rang)
  let done = try SnapshotProjection.Reminder(id: UUID().uuidString, title: "Cut release notes", at: rang, ringsAt: rang)
  func status(published: Int64) throws -> MacSnapshot {
    try MacSnapshot(source: SourceRevision(epoch: UUID(), revision: 0), macID: studio, accountScope: String(repeating: "a", count: 64), macName: "Studio Mac",
                    publishedAt: published, expiresAt: published + 30 * 86_400_000,
                    snapshot: SnapshotProjection(tasks: [], truncated: false, reminders: [ringing]))
  }
  func shown(_ reminder: SnapshotProjection.Reminder, at time: Int64 = now - 100_000) -> PhoneAlerts.Shown {
    PhoneAlerts.Shown(identifier: "\(reminder.alertID)/\(time)", macID: studio, alertID: reminder.alertID, shownAt: time)
  }
  let alerts = [shown(ringing), shown(done)]
  #expect(try PhoneAlerts.handled(alerts, statuses: [status(published: now - 1000)], now: now) == [shown(done).identifier])
  // A status from before it rang, or from the minute after, says nothing about it yet.
  #expect(try PhoneAlerts.handled(alerts, statuses: [status(published: rang + 30000)], now: now).isEmpty)
  #expect(PhoneAlerts.handled([shown(done, at: now - 86_400_001)], statuses: [], now: now) == [shown(done, at: now - 86_400_001).identifier])
}

@Test func resultsAndStopsAlertOnlyWhenNewSinceThePreviousSnapshot() throws {
  let old = try result()
  let fresh = try result()
  let before = try SnapshotProjection(tasks: [run(.running)], truncated: false, attention: [old])
  let after = try SnapshotProjection(tasks: [run(.stopped)], truncated: false, attention: [old, fresh])
  #expect(PhoneAlerts.alerts(in: after, previous: nil, now: now).isEmpty)
  let alerts = PhoneAlerts.alerts(in: after, previous: before, now: now)
  #expect(alerts.map(\.kind) == [.result, .stopped] && alerts.map(\.label) == ["Delivered", "Stopped"])
  #expect(alerts.first?.id == "result-\(fresh.id)" && alerts.allSatisfy { $0.expiresAt == now + 86_400_000 })
  #expect(PhoneAlerts.alerts(in: after, previous: after, now: now).isEmpty)
  let failedAgain = try SnapshotProjection(tasks: [run(.failed, startedAt: now - 1000)], truncated: false, attention: [old, fresh])
  #expect(PhoneAlerts.alerts(in: failedAgain, previous: after, now: now).map(\.kind) == [.stopped])
}

@Test func eachAlertNamesTheTaskItsCardReads() throws {
  let waiting = try decision(at: now - 1000)
  let done = try result()
  let projection = try SnapshotProjection(tasks: [run(.stopped)], truncated: false, attention: [waiting, done])
  let alerts = try PhoneAlerts.alerts(in: projection, previous: SnapshotProjection(tasks: [], truncated: false, attention: []), now: now)
  #expect(alerts.map(\.kind) == [.decision, .result, .stopped])
  #expect(alerts.compactMap { PhoneAlerts.task(alertID: $0.id.uppercased(), in: projection)?.taskID } == [task, done.taskID, task])
  #expect(try PhoneAlerts.task(alertID: waiting.id, in: SnapshotProjection(tasks: [], truncated: false, attention: [])) == nil)
  #expect(PhoneAlerts.task(alertID: "result-\(waiting.id)", in: projection) == nil)
}

@Test func alertRecordsNameOnlyTheMacAndKindAndExpire() {
  let mac = UUID()
  let alert = PhoneAlerts.Alert(id: UUID().uuidString.lowercased(), kind: .decision, label: "Approval", expiresAt: now)
  let record = PhoneAlerts.record(macID: mac, macName: "Travel Mac", alert: alert)
  #expect(record.recordType == "ShiftingAlert" && Set(record.allKeys()) == ["expiresAt", "kind", "title"])
  #expect(record["title"] as? String == "Travel Mac · Approval" && record["kind"] as? String == "decision")
  #expect(record.recordID == PhoneAlerts.id(macID: mac, alertID: alert.id.uppercased()))
  #expect(PhoneAlerts.macID(subscriptionID: "io.github.shifting-labs.shifting.iphone.decision-alerts.v1", recordName: record.recordID.recordName) == mac)
  #expect(PhoneAlerts.macID(subscriptionID: "io.github.shifting-labs.shifting.iphone.documents.v1", recordName: record.recordID.recordName) == nil)
  #expect(PhoneAlerts.macID(subscriptionID: "io.github.shifting-labs.shifting.iphone.decision-alerts.v1", recordName: "presence-\(mac.uuidString.lowercased())") == nil)
  #expect(PhoneAlerts.macID(fromNotification: ["aps": ["alert": "Travel Mac · Approval"]]) == nil)
  #expect(PhoneAlerts.alertID(recordName: record.recordID.recordName) == alert.id)
  #expect(PhoneAlerts.alertID(recordName: PhoneAlerts.id(macID: mac, alertID: "stopped-task-1700000000000").recordName) == "stopped-task-1700000000000")
  #expect(PhoneAlerts.alertID(recordName: "alert-\(mac.uuidString.lowercased())-") == nil)
  let deadline = Date(timeIntervalSince1970: Double(now) / 1000)
  #expect(CloudSweep.plan([record], now: deadline.addingTimeInterval(-1)).expired.isEmpty)
  #expect(CloudSweep.plan([record], now: deadline).expired == [record.recordID])
}

@Test func handledDecisionsLeaveThePhoneByTheirOwnMacsStatusOrByAge() throws {
  let studio = UUID()
  let travel = UUID()
  let open = try decision(at: now - 1000)
  let settled = try [SnapshotProjection.Attention.Status.resolved, .denied, .cancelled, .expired].map { try decision(at: now - 2000, status: $0) }
  let status = try MacSnapshot(source: SourceRevision(epoch: UUID(), revision: 0), macID: studio, accountScope: String(repeating: "a", count: 64),
                               macName: "Studio Mac", publishedAt: now - 500, expiresAt: now - 500 + 30 * 86_400_000,
                               snapshot: SnapshotProjection(tasks: [], truncated: false, attention: [open] + settled))
  let timedOut = now - SnapshotProjection.Attention.decisionWait - 60001
  func shown(_ id: String, mac: UUID = studio, at time: Int64 = now - 1000) -> PhoneAlerts.Shown {
    PhoneAlerts.Shown(identifier: "\(mac)/\(id)/\(time)", macID: mac, alertID: id, shownAt: time)
  }
  let unlisted = UUID().uuidString.lowercased()
  let alerts = [shown(open.id)] + settled.map { shown($0.id) } + [
    shown(settled[0].id.uppercased()), shown(settled[0].id, mac: travel), shown(unlisted), shown(unlisted, at: timedOut),
    shown("result-\(unlisted)", at: timedOut), shown("stopped-task-1700000000000", at: timedOut),
  ]
  // A settled decision leaves by its own Mac's status alone; a missing one only once no decision could still wait.
  #expect(PhoneAlerts.handled(alerts, statuses: [status], now: now)
    == settled.map { shown($0.id).identifier } + [shown(settled[0].id.uppercased()).identifier, shown(unlisted, at: timedOut).identifier])
  #expect(PhoneAlerts.handled(alerts, statuses: [], now: now) == [shown(unlisted, at: timedOut).identifier])
}

@Test func clearedResultsAndRerunStopsLeaveThePhoneByTheirOwnMacsStatusOrAfterADay() throws {
  let studio = UUID()
  let travel = UUID()
  let seen = try result(clearedAt: now - 1000)
  let open = try result()
  let status = try MacSnapshot(source: SourceRevision(epoch: UUID(), revision: 0), macID: studio, accountScope: String(repeating: "a", count: 64),
                               macName: "Studio Mac", publishedAt: now - 500, expiresAt: now - 500 + 30 * 86_400_000,
                               snapshot: SnapshotProjection(tasks: [run(.running, startedAt: now - 1000)], truncated: false, attention: [seen, open]))
  let dayOld = now - 86_400_001
  func shown(_ id: String, mac: UUID = studio, at time: Int64 = now - 1000) -> PhoneAlerts.Shown {
    PhoneAlerts.Shown(identifier: "\(mac)/\(id)/\(time)", macID: mac, alertID: id, shownAt: time)
  }
  let earlierRun = "stopped-\(task)-\(now - 60000)"
  let unlisted = "stopped-\(UUID().uuidString.lowercased())-\(now - 60000)"
  let alerts = [
    shown("result-\(seen.id)"), shown("result-\(open.id)"), shown("result-\(seen.id)", mac: travel), shown("result-\(open.id)", at: dayOld),
    shown(earlierRun), shown("stopped-\(task)-\(now - 1000)"), shown(unlisted), shown(unlisted, at: dayOld), shown("stopped-unnamed", at: dayOld),
  ]
  let aged = [shown("result-\(open.id)", at: dayOld), shown(unlisted, at: dayOld), shown("stopped-unnamed", at: dayOld)].map(\.identifier)
  // A result its own Mac lists as cleared leaves, and a stop whose task started again; the rest only after a day.
  #expect(Set(PhoneAlerts.handled(alerts, statuses: [status], now: now)) == Set([shown("result-\(seen.id)").identifier, shown(earlierRun).identifier] + aged))
  #expect(PhoneAlerts.handled(alerts, statuses: [], now: now) == aged)
}

@Test func enabledKindsStartWithDecisionsResultsAndReminders() throws {
  let defaults = try #require(UserDefaults(suiteName: "alerts-\(UUID())"))
  #expect(PhoneAlerts.enabledKinds(defaults) == [.decision, .result, .reminder])
  PhoneAlerts.setEnabledKinds([.stopped], defaults: defaults)
  #expect(PhoneAlerts.enabledKinds(defaults) == [.stopped])
  PhoneAlerts.setEnabledKinds([], defaults: defaults)
  #expect(PhoneAlerts.enabledKinds(defaults).isEmpty)
}

/// What a Remote server pushes: its payload around one `alert` frame sealed for a phone.
private func pushed(_ signed: SignedPayload, from mac: UUID, to phone: UUID, sealingKey: P256.KeyAgreement.PublicKey, id: UUID = UUID()) throws
  -> [AnyHashable: Any]
{
  let sealed = try Sealing.seal(LinkMessage.alert(signed).encoded(), to: sealingKey, info: Sealing.envelopeInfo(from: mac, to: phone, id: id))
  return ["aps": ["alert": ["body": "Shifting"], "mutable-content": 1],
          "envelope": ["id": id.uuidString, "from": mac.uuidString, "sealed": sealed.base64EncodedString()]]
}

@Test func aPushedAlertOpensOnlyFromItsOwnMacAndForThisPhone() throws {
  let mac = DeviceIdentity(), other = DeviceIdentity()
  let phone = UUID()
  let sealing = P256.KeyAgreement.PrivateKey()
  let keys = try AlertKeys(accountScope: String(repeating: "a", count: 64), phoneID: phone,
                           macs: [.init(id: mac.id, publicKey: mac.publicIdentity.publicKey), .init(id: other.id, publicKey: other.publicIdentity.publicKey)])
  let content = AlertContent(verdict: "Run the migration on staging?", command: "make migrate", facts: [], option: .init(id: "allowOnce", label: "Allow once"),
                             card: "decision:d1", secondary: nil)
  let alert = MacAlert(macID: mac.id, phoneID: phone, alertID: "d1", kind: .decision, label: "Approval", macName: "Studio Mac", content: content,
                       expiresAt: now + 60000)
  let userInfo = try pushed(alert.signed(by: mac), from: mac.id, to: phone, sealingKey: sealing.publicKey)
  #expect(PhoneAlerts.open(pushed: userInfo, keys: keys, sealing: [P256.KeyAgreement.PrivateKey(), sealing], now: now) == alert)

  // Not with another key, nor sealed to another phone, nor once it expired.
  #expect(PhoneAlerts.open(pushed: userInfo, keys: keys, sealing: [P256.KeyAgreement.PrivateKey()], now: now) == nil)
  #expect(try PhoneAlerts.open(pushed: pushed(alert.signed(by: mac), from: mac.id, to: UUID(), sealingKey: sealing.publicKey), keys: keys,
                               sealing: [sealing], now: now) == nil)
  #expect(PhoneAlerts.open(pushed: userInfo, keys: keys, sealing: [sealing], now: alert.expiresAt) == nil)
  // The server can't pass another Mac's alert off as this one's, nor one meant for another phone.
  #expect(try PhoneAlerts.open(pushed: pushed(alert.signed(by: other), from: mac.id, to: phone, sealingKey: sealing.publicKey), keys: keys,
                               sealing: [sealing], now: now) == nil)
  let elsewhere = MacAlert(macID: mac.id, phoneID: UUID(), alertID: "d1", kind: .decision, label: "Approval", macName: "Studio Mac", content: content,
                           expiresAt: now + 60000)
  #expect(try PhoneAlerts.open(pushed: pushed(elsewhere.signed(by: mac), from: mac.id, to: phone, sealingKey: sealing.publicKey), keys: keys,
                               sealing: [sealing], now: now) == nil)
  // Opened, a notification names its Mac and alert, for a tap and for clearing it once handled.
  #expect(PhoneAlerts.alert(fromNotification: [PhoneAlerts.pushedKey: ["mac": mac.id.uuidString, "id": "d1"]])?.macID == mac.id)
}

@Test func iCloudCarriesWhatAPhoneWantsAndDidntGetByPush() {
  let decision = PhoneAlerts.Alert(id: "d1", kind: .decision, label: "Approval", expiresAt: now + 60000)
  let result = PhoneAlerts.Alert(id: "result-r1", kind: .result, label: "Delivered", expiresAt: now + 60000)
  let (first, second) = (UUID(), UUID())
  let pushedBoth: Set<PhoneAlerts.Pushed> = [.init(alertID: "d1", phone: first), .init(alertID: "d1", phone: second)]
  // Pushed to every phone that wants it: no record. A phone that turned results off needs none for them.
  #expect(PhoneAlerts.forCloud([decision, result], kinds: [first: [.decision, .result], second: [.decision]],
                               pushed: pushedBoth.union([.init(alertID: "result-r1", phone: first)])).isEmpty)
  // One phone's push failed, or one hasn't said what it wants: a record, as today.
  #expect(PhoneAlerts.forCloud([decision], kinds: [first: [.decision], second: [.decision]], pushed: [.init(alertID: "d1", phone: first)]) == [decision])
  #expect(PhoneAlerts.forCloud([decision], kinds: [first: [.decision], second: nil], pushed: pushedBoth) == [decision])
  // No phone on the server: every alert goes to iCloud.
  #expect(PhoneAlerts.forCloud([decision, result], kinds: [:], pushed: []) == [decision, result])
}

@Test func aPhonesAlertKindsOpenOnlyWithItsOwnKey() throws {
  let phone = DeviceIdentity(), other = DeviceIdentity()
  let kinds = AlertKinds(phoneID: phone.id, kinds: [.result, .decision], issuedAt: now)
  #expect(kinds.kinds == [.decision, .result])
  #expect(try AlertKinds.open(kinds.signed(by: phone), phoneID: phone.id, publicKey: phone.publicIdentity.publicKey) == kinds)
  #expect(throws: (any Error).self) { try AlertKinds.open(kinds.signed(by: other), phoneID: phone.id, publicKey: phone.publicIdentity.publicKey) }
  #expect(throws: (any Error).self) { try AlertKinds.open(kinds.signed(by: phone), phoneID: other.id, publicKey: phone.publicIdentity.publicKey) }
}
#endif
