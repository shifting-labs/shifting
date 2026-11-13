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
@testable import ByteQuaySync
import CloudKit
import Foundation
import Testing

private let now: Int64 = 2_000_000_000_000

@Test func onlyPendingDecisionsBeforeTheirDeadlineRaiseAnAlert() throws {
  let task = UUID().uuidString.lowercased()
  func decision(_ id: String = UUID().uuidString.lowercased(), at occurred: Int64, status: SnapshotProjection.Attention.Status = .pending) throws -> SnapshotProjection.Attention {
    let deadline = occurred + 5 * 60 * 1000
    return try SnapshotProjection.Attention(id: id, kind: .decision, workspaceID: "workspace", taskID: task, turnID: UUID().uuidString, decisionID: id,
                                            title: "Allow a command", occurredAt: occurred, revision: status == .pending ? 0 : occurred + 1, status: status,
                                            expiresAt: (status == .pending ? deadline : occurred + 1) + 7 * 86400 * 1000, deadline: deadline)
  }
  let waiting = try decision(at: now - 1000)
  let result = try SnapshotProjection.Attention(id: task, kind: .result, workspaceID: "workspace", taskID: task, title: "Done", occurredAt: now - 5000,
                                                revision: now - 5000, status: .available, expiresAt: now + 86_400_000)
  let projection = try SnapshotProjection(tasks: [], truncated: false, attention: [
    waiting, decision(at: now - 6 * 60 * 1000), decision(at: now - 1000, status: .resolved), result,
  ])
  let pending = DecisionAlerts.pending(in: projection, now: now)
  #expect(pending.map(\.id) == [waiting.id] && pending.first?.deadline == waiting.deadline)
}

@Test func alertRecordsCarryNoContentNameTheirMacAndExpireWithTheDecision() {
  let mac = UUID()
  let decision = UUID().uuidString.lowercased()
  let deadline = Date(timeIntervalSince1970: Double(now) / 1000)
  let record = DecisionAlerts.record(macID: mac, decisionID: decision, expiresAt: deadline)
  #expect(record.recordType == "ByteQuayAlert" && Set(record.allKeys()) == ["expiresAt"])
  #expect(record.recordID == DecisionAlerts.id(macID: mac, decisionID: decision.uppercased()))
  #expect(DecisionAlerts.macID(subscriptionID: "io.github.shifting-labs.bytequay.iphone.decision-alerts.v1", recordName: record.recordID.recordName) == mac)
  #expect(DecisionAlerts.macID(subscriptionID: "io.github.shifting-labs.bytequay.iphone.documents.v1", recordName: record.recordID.recordName) == nil)
  #expect(DecisionAlerts.macID(subscriptionID: "io.github.shifting-labs.bytequay.iphone.decision-alerts.v1", recordName: "presence-\(mac.uuidString.lowercased())") == nil)
  #expect(DecisionAlerts.macID(fromNotification: ["aps": ["alert": "A Mac needs your decision."]]) == nil)
  var sweep = CloudSweep()
  #expect(sweep.read([record], now: deadline.addingTimeInterval(-1)).isEmpty)
  var later = CloudSweep()
  #expect(later.read([record], now: deadline) == [record.recordID])
}
