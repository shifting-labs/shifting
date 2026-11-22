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
import Foundation
import Testing

@Test func snapshotVerificationPinsMacAccountPurposeAndTime() throws {
  let mac = DeviceIdentity()
  let identity = try mac.publicIdentity
  let snapshot = try statusSnapshot(mac: mac.id)
  let signed = try mac.sign(payload: snapshot.encoded(), purpose: .macSnapshot)
  #expect(try signed.verifiedSnapshot(mac: identity, accountScope: snapshot.accountScope, now: 1_000_000) == snapshot)
  #expect(throws: PairingError.wrongAccount) {
    try signed.verifiedSnapshot(mac: identity, accountScope: String(repeating: "b", count: 64), now: 1_000_000)
  }
  #expect(throws: PairingError.wrongDevice) {
    try signed.verifiedSnapshot(mac: DevicePublicIdentity(id: UUID(), publicKey: identity.publicKey), accountScope: snapshot.accountScope, now: 1_000_000)
  }
  #expect(throws: PairingError.invalidSignature) {
    try signed.verifiedSnapshot(mac: DeviceIdentity().publicIdentity, accountScope: snapshot.accountScope, now: 1_000_000)
  }
  let otherPurpose = try mac.sign(payload: snapshot.encoded(), purpose: .pairingGrant)
  #expect(throws: PairingError.invalidSignature) {
    try otherPurpose.verifiedSnapshot(mac: identity, accountScope: snapshot.accountScope, now: 1_000_000)
  }
  #expect(throws: PairingError.expired) {
    try signed.verifiedSnapshot(mac: identity, accountScope: snapshot.accountScope, now: snapshot.expiresAt)
  }
  #expect(throws: PairingError.notYetValid) {
    try signed.verifiedSnapshot(mac: identity, accountScope: snapshot.accountScope, now: snapshot.publishedAt - 30001)
  }
}

@Test func snapshotsRejectHiddenHistoryAndUnsupportedVersions() throws {
  let snapshot = try statusSnapshot(mac: UUID())
  let encoded = try snapshot.encoded()
  #expect(try MacSnapshot.decode(encoded) == snapshot)
  var object = try #require(JSONSerialization.jsonObject(with: encoded) as? [String: Any])
  var projection = try #require(object["snapshot"] as? [String: Any])
  projection["logs"] = ["read sample.java"]
  object["snapshot"] = projection
  #expect(throws: PairingError.invalidData) {
    try MacSnapshot.decode(JSONSerialization.data(withJSONObject: object, options: [.sortedKeys, .withoutEscapingSlashes]))
  }
  object = try #require(JSONSerialization.jsonObject(with: encoded) as? [String: Any])
  object["version"] = 2
  #expect(throws: PairingError.unsupportedVersion) { try MacSnapshot.decode(JSONSerialization.data(withJSONObject: object)) }
  let duplicate = Data(("{\"version\":1," + String(decoding: encoded, as: UTF8.self).dropFirst()).utf8)
  #expect(throws: PairingError.invalidData) { try MacSnapshot.decode(duplicate) }
}

@Test func taskSnapshotsBoundActualUTF8AndSerializedBytes() throws {
  #expect(throws: PairingError.invalidData) { try statusTask(id: String(repeating: "é", count: 129)) }
  #expect(throws: PairingError.invalidData) { try statusTask(title: String(repeating: "😀", count: 501)) }
  #expect(throws: PairingError.invalidData) { try statusTask(repository: String(repeating: "é", count: 801)) }
  #expect(throws: PairingError.invalidData) { try statusTask(id: "task\nidentifier") }
  let tasks = try (0 ..< 200).map { try statusTask(id: "task-\($0)") }
  #expect(try SnapshotProjection(tasks: tasks, truncated: false).tasks.count == 200)
  #expect(throws: PairingError.invalidData) {
    try SnapshotProjection(tasks: tasks + [statusTask(id: "task-extra")], truncated: true)
  }
  #expect(throws: PairingError.invalidData) { try SnapshotProjection(tasks: [tasks[0], tasks[0]], truncated: false) }
  let oversized = try (0 ..< 200).map { try statusTask(id: "task-\($0)", title: String(repeating: "😀", count: 500)) }
  #expect(throws: PairingError.invalidData) { try SnapshotProjection(tasks: oversized, truncated: true) }
}

@Test func taskStateAndExpiryArePreservedWithoutInferringApproval() throws {
  let statuses: [SnapshotProjection.Task.Status] = [.running, .waiting, .blocked, .completed, .failed, .stopped]
  let tasks = try statuses.map { status in
    try SnapshotProjection.Task(id: status.rawValue, workspaceID: "workspace", title: "Task", repository: "example/project",
                                kind: .task, targetID: "task", status: status, startedAt: 900_000, agent: "Codex")
  }
  let snapshot = try MacSnapshot(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: UUID(), accountScope: String(repeating: "a", count: 64), macName: "Mac",
                                 publishedAt: 1_000_000, expiresAt: 2_000_000, snapshot: SnapshotProjection(tasks: tasks, truncated: true))
  #expect(try MacSnapshot.decode(snapshot.encoded()).snapshot.tasks.map(\.status) == statuses)
  #expect(throws: PairingError.invalidData) {
    try SnapshotProjection.Task(id: "task", workspaceID: "workspace", title: "Task", repository: "example/project",
                                kind: .task, targetID: "task", status: .completed, startedAt: 1000, expiresAt: 999, agent: "Codex")
  }
  #expect(throws: PairingError.invalidData) {
    try MacSnapshot(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: UUID(), accountScope: snapshot.accountScope, macName: "Mac", publishedAt: 1000,
                    expiresAt: 2000, snapshot: snapshot.snapshot)
  }
}

private func statusTask(id: String = "task", title: String = "Example task", repository: String = "example/project") throws -> SnapshotProjection.Task {
  try SnapshotProjection.Task(id: id, workspaceID: "workspace", title: title, repository: repository,
                              kind: .task, targetID: "task", status: .running, startedAt: 900_000, agent: "Codex")
}

/// A status republished on the way to sleep says since when; an awake one carries nothing, as before.
@Test func aSleepingMacSaysSoInItsStatus() throws {
  let awake = try statusSnapshot(mac: UUID())
  #expect(try !String(decoding: awake.encoded(), as: UTF8.self).contains("sleepingSince"))
  let asleep = try MacSnapshot(source: awake.source, macID: awake.macID, accountScope: awake.accountScope, macName: awake.macName,
                               publishedAt: awake.publishedAt, expiresAt: awake.expiresAt, snapshot: awake.snapshot, sleepingSince: awake.publishedAt)
  #expect(try MacSnapshot.decode(asleep.encoded()).sleepingSince == awake.publishedAt)
  #expect(throws: PairingError.invalidData) {
    try MacSnapshot(source: awake.source, macID: awake.macID, accountScope: awake.accountScope, macName: awake.macName,
                    publishedAt: awake.publishedAt, expiresAt: awake.expiresAt, snapshot: awake.snapshot, sleepingSince: awake.publishedAt + 1)
  }
}

private func statusSnapshot(mac: UUID) throws -> MacSnapshot {
  try MacSnapshot(source: SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0), macID: mac, accountScope: String(repeating: "a", count: 64), macName: "Example Mac",
                  publishedAt: 1_000_000, expiresAt: 2_000_000, snapshot: SnapshotProjection(tasks: [statusTask()], truncated: false))
}
