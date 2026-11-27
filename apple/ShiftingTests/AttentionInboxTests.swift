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
@testable import Shifting
import ShiftingSync
import Foundation
import Testing

@MainActor
struct AttentionInboxTests {
  @Test func failedDeletionSaveCannotRestoreOldGenerationAfterRestart() throws {
    let f = InboxFixture()
    defer { try? FileManager.default.removeItem(at: f.file.deletingLastPathComponent()) }
    let inbox = AttentionInbox(file: f.file)
    inbox.activate(scope: f.scope, now: f.now)
    let item = try f.result()
    let original = try f.snapshot([item])
    inbox.merge(original, now: f.now)
    inbox.confirmSource(original.source, macID: f.mac)
    let before = AttentionInbox(file: f.file)
    before.activate(scope: f.scope, now: f.now)
    before.retainSources([f.mac: original.source])
    #expect(before.visible(now: f.now).count == 1)
    let oldBytes = try Data(contentsOf: f.file)
    try FileManager.default.removeItem(at: f.file)
    try FileManager.default.createDirectory(at: f.file, withIntermediateDirectories: false)
    let source = try SourceRevision(epoch: original.source.epoch, revision: 1)
    let marker = try SourceDeletion(macID: f.mac, accountScope: f.scope, deletionID: UUID(), source: source, kind: .task,
                                    sourceID: f.taskID, workspaceID: "workspace", deletedAt: f.ms, issuedAt: f.ms, expiresAt: f.ms + SourceDeletion.retention)
    inbox.remove(source: marker)
    inbox.confirmSource(source, macID: f.mac)
    #expect(inbox.visible(now: f.now).isEmpty)
    // Simulate the old protected file remaining after both writes failed.
    try FileManager.default.removeItem(at: f.file)
    try oldBytes.write(to: f.file)
    let restored = AttentionInbox(file: f.file)
    restored.activate(scope: f.scope, now: f.now)
    restored.retainSources([f.mac: source])
    #expect(restored.visible(now: f.now).isEmpty)
    let twice = AttentionInbox(file: f.file)
    twice.activate(scope: f.scope, now: f.now)
    twice.retainSources([f.mac: source])
    #expect(twice.visible(now: f.now).isEmpty)
  }

  @Test func readFlagsAndRoutesKeepIdenticalSourcesOnTheirOriginalMac() throws {
    let f = InboxFixture()
    let inbox = AttentionInbox(file: nil)
    inbox.activate(scope: f.scope, now: f.now)
    let item = try f.result()
    let firstSnapshot = try f.snapshot([item])
    let secondSnapshot = try f.snapshot([item], macID: f.otherMac)
    let firstSigned = try f.macIdentity.sign(payload: firstSnapshot.encoded(), purpose: .macSnapshot)
    let secondSigned = try f.otherIdentity.sign(payload: secondSnapshot.encoded(), purpose: .macSnapshot)
    #expect(throws: (any Error).self) {
      try firstSigned.verifiedSnapshot(mac: f.otherIdentity.publicIdentity, accountScope: f.scope, now: f.ms)
    }
    try inbox.merge(firstSigned.verifiedSnapshot(mac: f.macIdentity.publicIdentity, accountScope: f.scope, now: f.ms), now: f.now)
    try inbox.merge(secondSigned.verifiedSnapshot(mac: f.otherIdentity.publicIdentity, accountScope: f.scope, now: f.ms), now: f.now)
    let rows = inbox.visible(now: f.now)
    #expect(rows.count == 2 && Set(rows.map(\.id)).count == 2)
    let first = try #require(rows.first { $0.macID == f.mac })
    inbox.markRead(first, now: f.now)
    #expect(inbox.visible(unreadOnly: true, now: f.now).map(\.macID) == [f.otherMac])
    #expect(first.macID == f.mac && first.workspaceID == "workspace" && first.taskID == item.taskID)
    try inbox.merge(f.snapshot([item]), now: f.now)
    #expect(inbox.visible(macID: f.mac, unreadOnly: true, now: f.now).isEmpty)
    let sameIDDecision = try f.decision(id: item.id)
    try inbox.merge(f.snapshot([sameIDDecision]), now: f.now)
    #expect(inbox.visible(macID: f.mac, unreadOnly: true, now: f.now).count == 1)
  }

  @Test func twoSignedMacsKeepCachedReadStateThroughOfflineRefreshAndRevocation() throws {
    let f = InboxFixture()
    let suite = "Inbox-signed-\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    defer { try? FileManager.default.removeItem(at: f.file.deletingLastPathComponent()) }
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: f.file)
    let item = try f.result()
    let signedFirst = try f.macIdentity.sign(payload: f.snapshot([item]).encoded(), purpose: .macSnapshot)
    let signedSecond = try f.otherIdentity.sign(payload: f.snapshot([item], macID: f.otherMac).encoded(), purpose: .macSnapshot)
    let second = try signedSecond.verifiedSnapshot(mac: f.otherIdentity.publicIdentity, accountScope: f.scope, now: f.ms)
    try store.activateAttention(scope: f.scope, macIDs: [f.mac, f.otherMac], sources: [f.mac: f.snapshot([]).source, f.otherMac: f.snapshot([]).source])
    try store.replaceConnectedSnapshots([signedFirst.verifiedSnapshot(mac: f.macIdentity.publicIdentity, accountScope: f.scope, now: f.ms), second], now: f.now)
    try store.attention.markRead(#require(store.attention.visible(macID: f.mac, now: f.now).first), now: f.now)

    let restored = AppStore(defaults: defaults, recentFile: nil, attentionFile: f.file)
    #expect(restored.attention.visible(now: f.now).isEmpty)
    try restored.activateAttention(scope: f.scope, macIDs: [f.mac, f.otherMac], sources: [f.mac: f.snapshot([]).source, f.otherMac: f.snapshot([]).source])
    restored.replaceConnectedSnapshots([], now: f.now)
    #expect(restored.attention.visible(unreadOnly: true, now: f.now).map(\.macID) == [f.otherMac])
    let later = f.now.addingTimeInterval(1)
    let newer = try f.result(id: UUID().uuidString, occurredAt: f.ms + 1000)
    let nextSigned = try f.macIdentity.sign(payload: f.snapshot([newer], now: later).encoded(), purpose: .macSnapshot)
    try restored.replaceConnectedSnapshots([nextSigned.verifiedSnapshot(mac: f.macIdentity.publicIdentity, accountScope: f.scope, now: f.ms + 1000), second], now: later)
    #expect(restored.attention.visible(macID: f.mac, unreadOnly: true, now: later).map(\.sourceID) == [newer.id])
    restored.removeSavedData(macID: f.mac)
    #expect(restored.attention.visible(now: later).map(\.macID) == [f.otherMac])
    #expect(restored.attention.visible(now: later).first?.macID == f.otherMac)
  }

  @Test func missingAndTruncatedSnapshotsPreservePendingAndExpiredIsNotAnAnswer() throws {
    let f = InboxFixture()
    let inbox = AttentionInbox(file: nil)
    inbox.activate(scope: f.scope, now: f.now)
    let decision = try f.decision()
    try inbox.merge(f.snapshot([decision]), now: f.now)
    try inbox.merge(f.snapshot([], truncated: true), now: f.now)
    #expect(inbox.isTruncated())
    #expect(inbox.visible(now: f.now).count == 1)
    try inbox.merge(f.snapshot([]), now: f.now)
    #expect(!inbox.isTruncated())
    let later = f.now.addingTimeInterval(301)
    let row = try #require(inbox.visible(now: later).first)
    #expect(row.status(at: later) == "Deadline passed")
    #expect(row.display?.item.status == .pending)
    inbox.prune(now: Date(timeIntervalSince1970: Double(decision.expiresAt) / 1000))
    #expect(inbox.visible(now: later).isEmpty)
  }

  @Test func hiddenReadWatermarksSurviveRestartAndRenewalWithoutRestoringOldTitles() throws {
    let f = InboxFixture()
    let file = f.file
    defer { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
    let inbox = AttentionInbox(file: file)
    inbox.activate(scope: f.scope, now: f.now)
    let item = try f.result()
    try inbox.merge(f.snapshot([item]), now: f.now)
    try inbox.markRead(#require(inbox.visible(now: f.now).first), now: f.now)
    let later = f.now.addingTimeInterval(8 * 86400)
    inbox.prune(now: later)
    #expect(inbox.visible(now: later).isEmpty)
    #expect(try !String(decoding: Data(contentsOf: file), as: UTF8.self).contains(item.title))
    let restored = AttentionInbox(file: file)
    #expect(restored.visible(now: later).isEmpty)
    restored.activate(scope: f.scope, now: later)
    let renewed = try f.result(expiresAt: AttentionEntry.milliseconds(later) + 29 * 86_400_000)
    try restored.merge(f.snapshot([renewed], now: later), now: later)
    #expect(restored.visible(now: later).isEmpty)
    let newResult = try f.result(id: UUID().uuidString, occurredAt: AttentionEntry.milliseconds(later), expiresAt: AttentionEntry.milliseconds(later) + 29 * 86_400_000)
    try restored.merge(f.snapshot([newResult], now: later), now: later)
    #expect(restored.visible(unreadOnly: true, now: later).map(\.sourceID) == [newResult.id])
    #expect(restored.visible(now: later).count == 1)
  }

  @Test func resolutionRevisionIsUnreadAndAnOldSelectionCannotMarkItRead() throws {
    let f = InboxFixture()
    let inbox = AttentionInbox(file: nil)
    inbox.activate(scope: f.scope, now: f.now)
    try inbox.merge(f.snapshot([f.decision()]), now: f.now)
    let old = try #require(inbox.visible(now: f.now).first)
    inbox.markRead(old, now: f.now)
    let resolvedAt = f.ms + 60000
    let resolved = try f.decision(status: .resolved, revision: resolvedAt)
    try inbox.merge(f.snapshot([resolved], now: f.now.addingTimeInterval(60)), now: f.now.addingTimeInterval(60))
    inbox.markRead(old, now: f.now.addingTimeInterval(60))
    #expect(inbox.visible(unreadOnly: true, now: f.now.addingTimeInterval(60)).first?.display?.item.status == .resolved)
    #expect(inbox.visible(now: f.now.addingTimeInterval(7 * 86400 + 30)).count == 1)
    #expect(inbox.visible(now: f.now.addingTimeInterval(7 * 86400 + 61)).isEmpty)
  }

  @Test func fullInboxKeepsPendingAndReadWatermarksAndReportsOmissions() throws {
    let f = InboxFixture()
    let inbox = AttentionInbox(file: nil)
    inbox.activate(scope: f.scope, now: f.now)
    for _ in 0 ..< 4 {
      let batch = try (0 ..< 128).map { _ in try f.result(id: UUID().uuidString, taskID: UUID().uuidString) }
      try inbox.merge(f.snapshot(batch), now: f.now)
    }
    let original = inbox.visible(now: f.now)
    #expect(original.count == AttentionInbox.maximumPerMac)
    try inbox.markRead(#require(original.first), now: f.now)
    try inbox.merge(f.snapshot([f.decision()]), now: f.now)
    #expect(inbox.isTruncated(macID: f.mac))
    #expect(inbox.visible(now: f.now).count == AttentionInbox.maximumPerMac)
    #expect(inbox.visible(now: f.now).contains { $0.id == original.first?.id && $0.readAt != nil })
    try inbox.merge(f.snapshot([f.decision()], macID: f.otherMac), now: f.now)
    #expect(inbox.visible(macID: f.otherMac, now: f.now).count == 1)
  }

  @Test func lastAvailableSlotPrefersPendingDecisionAndWarningClearsAfterRecovery() throws {
    let f = InboxFixture()
    let inbox = AttentionInbox(file: nil)
    inbox.activate(scope: f.scope, now: f.now)
    for count in [128, 128, 128, 127] {
      let rows = try (0 ..< count).map { _ in try f.result(id: UUID().uuidString, taskID: UUID().uuidString) }
      try inbox.merge(f.snapshot(rows), now: f.now)
    }
    let pending = try f.decision()
    let newerResult = try f.result(id: UUID().uuidString, taskID: UUID().uuidString, occurredAt: f.ms + 1)
    try inbox.merge(f.snapshot([newerResult, pending]), now: f.now)
    #expect(inbox.visible(now: f.now).contains { $0.sourceID == pending.id })
    #expect(!inbox.visible(now: f.now).contains { $0.sourceID == newerResult.id })
    #expect(inbox.isTruncated(macID: f.mac))
    #expect(!inbox.isTruncated(macID: f.otherMac))
    let later = f.now.addingTimeInterval(30 * 86400)
    let fresh = try f.result(id: UUID().uuidString, occurredAt: AttentionEntry.milliseconds(later), expiresAt: AttentionEntry.milliseconds(later) + 86_400_000)
    try inbox.merge(f.snapshot([fresh], now: later), now: later)
    #expect(!inbox.isTruncated())
    #expect(inbox.visible(now: later).map(\.sourceID) == [fresh.id])
  }

  /// An item an older app saved in a form this one no longer reads is dropped; the rest stay, and later updates still save.
  @Test func anItemThatNoLongerReadsIsDroppedAndTheInboxKeepsSaving() throws {
    let f = InboxFixture()
    let file = f.file
    defer { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
    let inbox = AttentionInbox(file: file)
    inbox.activate(scope: f.scope, now: f.now)
    try inbox.merge(f.snapshot([f.result(), f.decision()]), now: f.now)
    #expect(inbox.visible(now: f.now).count == 2)
    var saved = try #require(JSONSerialization.jsonObject(with: Data(contentsOf: file)) as? [String: Any])
    var entries = try #require(saved["entries"] as? [[String: Any]])
    entries[0]["kind"] = "a kind since removed"
    saved["entries"] = entries
    try JSONSerialization.data(withJSONObject: saved).write(to: file)

    let restored = AttentionInbox(file: file)
    restored.activate(scope: f.scope, now: f.now)
    #expect(restored.visible(now: f.now).count == 1 && restored.message == nil)
    let rewritten = try #require(JSONSerialization.jsonObject(with: Data(contentsOf: file)) as? [String: Any])
    #expect((rewritten["entries"] as? [Any])?.count == 1)
    try restored.merge(f.snapshot([f.result(), f.decision()]), now: f.now)
    #expect(restored.visible(now: f.now).count == 2 && restored.message == nil)
  }

  @Test func storageFailurePreservesReadStateAndCorruptDataCannotBeOverwritten() throws {
    let f = InboxFixture()
    let file = f.file
    defer { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
    let inbox = AttentionInbox(file: file)
    inbox.activate(scope: f.scope, now: f.now)
    try inbox.merge(f.snapshot([f.result()]), now: f.now)
    let row = try #require(inbox.visible(now: f.now).first)
    try FileManager.default.removeItem(at: file)
    try FileManager.default.createDirectory(at: file, withIntermediateDirectories: false)
    inbox.markRead(row, now: f.now)
    #expect(inbox.visible(unreadOnly: true, now: f.now).count == 1)
    #expect(inbox.message != nil)
    inbox.remove(macID: f.mac)
    #expect(inbox.visible(now: f.now).isEmpty)
    try FileManager.default.removeItem(at: file)
    let corrupted = Data("not saved inbox data".utf8)
    try corrupted.write(to: file)
    let restored = AttentionInbox(file: file)
    restored.activate(scope: f.scope, now: f.now)
    try restored.merge(f.snapshot([f.result()]), now: f.now)
    #expect(restored.visible(now: f.now).isEmpty && restored.message != nil)
    #expect(try Data(contentsOf: file) == corrupted)
  }

  @Test func accountSwitchAndRevocationClearOnlyTheirOwnReferences() throws {
    let f = InboxFixture()
    let inbox = AttentionInbox(file: nil)
    inbox.activate(scope: f.scope, now: f.now)
    try inbox.merge(f.snapshot([f.result()]), now: f.now)
    try inbox.merge(f.snapshot([f.result()], macID: f.otherMac), now: f.now)
    let original = try #require(inbox.visible(now: f.now).first { $0.macID == f.mac })
    inbox.remove(macID: f.mac)
    #expect(inbox.visible(now: f.now).map(\.macID) == [f.otherMac])
    inbox.suspend()
    #expect(inbox.visible(now: f.now).isEmpty)
    let otherScope = String(repeating: "b", count: 64)
    inbox.activate(scope: otherScope, now: f.now)
    try inbox.merge(f.snapshot([f.result()], scope: otherScope), now: f.now)
    inbox.markRead(original, now: f.now)
    #expect(inbox.visible(unreadOnly: true, now: f.now).count == 1)
    try inbox.merge(f.snapshot([f.decision()]), now: f.now)
    #expect(inbox.visible(now: f.now).count == 1)
  }

  @Test func storeDoesNotTreatSnapshotOmissionAsResolutionOrExposePreviewMetadata() throws {
    let f = InboxFixture()
    let defaults = try #require(UserDefaults(suiteName: "Inbox-store-\(UUID())"))
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    try store.replaceConnectedSnapshots([f.snapshot([f.result()])], now: f.now)
    #expect(store.attention.visible(now: f.now).isEmpty)
    store.activateAttention(scope: f.scope, macIDs: [f.mac])
    try store.replaceConnectedSnapshots([f.snapshot([f.result()])], now: f.now)
    store.replaceConnectedSnapshots([], now: f.now)
    #expect(store.macs.isEmpty && store.attention.visible(now: f.now).count == 1)
    store.enterPreview()
    try store.replaceConnectedSnapshots([f.snapshot([f.decision()])], now: f.now)
    #expect(store.attention.visible(now: f.now).count == 1)
    store.exitPreview()
    store.removeSavedData(macID: f.mac)
    #expect(store.attention.visible(now: f.now).isEmpty)
  }
}

struct InboxFixture {
  let now = Date(timeIntervalSince1970: 2_000_000_000)
  let scope = String(repeating: "a", count: 64)
  let macIdentity = DeviceIdentity()
  let otherIdentity = DeviceIdentity()
  var mac: UUID {
    macIdentity.id
  }

  var otherMac: UUID {
    otherIdentity.id
  }

  let resultID = UUID().uuidString
  let decisionID = UUID().uuidString
  let taskID = UUID().uuidString
  let file = FileManager.default.temporaryDirectory.appending(path: "Inbox-\(UUID())/inbox.json")
  var ms: Int64 {
    AttentionEntry.milliseconds(now)
  }

  func result(id: String? = nil, taskID: String? = nil, occurredAt: Int64? = nil, expiresAt: Int64? = nil) throws -> SnapshotProjection.Attention {
    let id = id ?? resultID
    return try SnapshotProjection.Attention(id: id, kind: .result, workspaceID: "workspace", taskID: taskID ?? self.taskID,
                                            turnID: id, title: "Check repository results", occurredAt: occurredAt ?? ms, revision: 0, status: .available, expiresAt: expiresAt ?? ms + 29 * 86_400_000)
  }

  func decision(id: String? = nil, status: SnapshotProjection.Attention.Status = .pending, revision: Int64 = 0) throws -> SnapshotProjection.Attention {
    let id = id ?? decisionID
    return try SnapshotProjection.Attention(id: id, kind: .decision, workspaceID: "workspace", taskID: taskID,
                                            turnID: resultID, decisionID: id, title: "Review the requested action", occurredAt: ms, revision: revision, status: status,
                                            expiresAt: (revision == 0 ? ms + 300_000 : revision) + 7 * 86_400_000, deadline: ms + 300_000,
                                            ask: status == .pending ? .approval : nil)
  }

  func snapshot(_ items: [SnapshotProjection.Attention], macID: UUID? = nil, scope: String? = nil, truncated: Bool = false, now: Date? = nil) throws -> MacSnapshot {
    let published = AttentionEntry.milliseconds(now ?? self.now)
    return try MacSnapshot(source: SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0), macID: macID ?? mac, accountScope: scope ?? self.scope, macName: macID == otherMac ? "Studio Mac" : "Travel Mac", publishedAt: published,
                           expiresAt: published + 30 * 86_400_000,
                           snapshot: SnapshotProjection(tasks: [], truncated: false, attention: items, attentionTruncated: truncated))
  }
}
