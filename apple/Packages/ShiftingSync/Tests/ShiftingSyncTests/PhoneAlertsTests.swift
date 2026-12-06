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

@Test func enabledKindsStartWithDecisionsAndResults() throws {
  let defaults = try #require(UserDefaults(suiteName: "alerts-\(UUID())"))
  #expect(PhoneAlerts.enabledKinds(defaults) == [.decision, .result])
  PhoneAlerts.setEnabledKinds([.stopped], defaults: defaults)
  #expect(PhoneAlerts.enabledKinds(defaults) == [.stopped])
  PhoneAlerts.setEnabledKinds([], defaults: defaults)
  #expect(PhoneAlerts.enabledKinds(defaults).isEmpty)
}
