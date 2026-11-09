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
@testable import ByteQuay
import ByteQuaySync
import Foundation
import Testing

@MainActor
struct CompanionSyncServiceTests {
  @Test func pairingRequiresMacApprovalAndNeverPersistsTheSecret() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    #expect(try await service.pair(code: fixture.invitation.encodedInvite(), phoneName: "Test iPhone", store: store))
    #expect(service.pending.count == 1 && service.pending[0].submitted)
    #expect(service.paired.isEmpty && store.tasks.isEmpty)
    let saved = try #require(fixture.defaults.data(forKey: "companionPairings"))
    #expect(!String(decoding: saved, as: UTF8.self).contains(fixture.invitation.secret.base64EncodedString()))
    let claim = try PairingClaimPayload.decode(service.pending[0].claim.payload)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    #expect(service.pending.isEmpty && service.paired.count == 1)
    #expect(store.tasks.count == 1 && store.tasks[0].macID == fixture.mac.id)
    #expect(store.tasks[0].id == "task-1")
    store.selectedMacID = UUID()
    #expect(store.visibleTasks.isEmpty)
    #expect(store.tasks[0].macID == fixture.mac.id)
  }

  @Test func missingSnapshotRevocationAndReplayNeverKeepFalseLiveStatus() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let accepted = try #require(service.paired.first?.lastPublishedAt)
    try await fixture.snapshot(publishedAt: accepted - 1, title: "Older replay")
    await service.refresh(store: store)
    #expect(store.tasks.first?.title == "Sample task")
    try await fixture.snapshot(publishedAt: accepted, title: "Conflicting replay")
    await service.refresh(store: store)
    #expect(store.tasks.first?.title == "Sample task")
    await fixture.cloud.remove(CloudDocument.key(.macSnapshot, id: fixture.mac.id))
    await service.refresh(store: store)
    #expect(store.tasks.isEmpty && service.snapshots.isEmpty)
    try await fixture.snapshot(publishedAt: accepted + 1, title: "New status")
    await service.refresh(store: store)
    #expect(store.tasks.first?.title == "New status")
    try await fixture.grant(claim: claim, status: .revoked, revision: 2)
    await service.refresh(store: store)
    #expect(service.paired.first?.grant.status == .revoked)
    #expect(store.tasks.isEmpty && service.snapshots.isEmpty)
    try await fixture.grant(claim: claim, status: .active, revision: 1)
    await service.refresh(store: store)
    #expect(store.tasks.isEmpty && service.paired.first?.grant.status == .revoked)
  }

  @Test func cacheRestoresOnlyAfterAccountVerificationAndClearsOnSwitch() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let restored = fixture.service()
    let restoredStore = fixture.store()
    #expect(!restored.accountVerified && restoredStore.tasks.isEmpty && restored.snapshots.isEmpty)
    await fixture.cloud.failReads(true)
    await restored.refresh(store: restoredStore)
    #expect(restored.accountVerified && restoredStore.tasks.count == 1)
    restored.accountChanged(store: restoredStore)
    #expect(!restored.accountVerified && restoredStore.tasks.isEmpty && restored.snapshots.isEmpty)
    await fixture.cloud.setScope(String(repeating: "b", count: 64))
    await restored.refresh(store: restoredStore)
    #expect(restored.paired.isEmpty && restored.pending.isEmpty && restoredStore.tasks.isEmpty)
    #expect(!FileManager.default.fileExists(atPath: fixture.cache.path))
  }

  @Test func lateAccountCompletionDoesNotRepopulateTheOldAccount() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await fixture.cloud.pauseNextRead()
    let refresh = Task { await service.refresh(store: store) }
    await fixture.cloud.waitForRead()
    service.accountChanged(store: store)
    await fixture.cloud.resumeRead()
    await refresh.value
    #expect(!service.accountVerified && service.snapshots.isEmpty && store.tasks.isEmpty && service.paired.isEmpty)
  }

  @Test func previewAndUnsignedBuildCannotCreateCloudOrDeviceIdentity() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let store = fixture.store()
    let disabled = CompanionSyncService(isEnabled: false, defaults: fixture.defaults, cacheDirectory: nil,
                                        makeCloud: { preconditionFailure("Unsigned builds must not create CloudKit") },
                                        identity: { preconditionFailure("Unsigned builds must not read Keychain") })
    #expect(await !disabled.pair(code: "anything", phoneName: "iPhone", store: store))
    await disabled.refresh(store: store)
    store.enterPreview()
    let service = fixture.service()
    #expect(try await !service.pair(code: fixture.invitation.encodedInvite(), phoneName: "iPhone", store: store))
    await service.refresh(store: store)
    #expect(await fixture.cloud.readCount == 0)
    #expect(service.paired.isEmpty && service.pending.isEmpty)
    #expect(fixture.defaults.data(forKey: "companionPairings") == nil)
    store.exitPreview()
    #expect(store.tasks.isEmpty)
  }

  @Test func cacheEnforcesDiskLimitAndScopeSeparation() throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let cache = CompanionSnapshotCache(directory: fixture.cache)
    for _ in 0 ..< 35 {
      cache.save(Data(repeating: 1, count: 350 * 1024), documentID: UUID(), scope: fixture.scope)
    }
    let folder = fixture.cache.appending(path: fixture.scope)
    let files = try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.fileSizeKey])
    let bytes = try files.reduce(0) { try $0 + $1.resourceValues(forKeys: [.fileSizeKey]).fileSize! }
    #expect(bytes <= CompanionSnapshotCache.byteLimit && files.count <= 32)
    let id = UUID()
    cache.save(Data([1, 2, 3]), documentID: id, scope: fixture.scope)
    #expect(cache.load(documentID: id, scope: String(repeating: "b", count: 64)) == nil)
    cache.remove(documentID: id, scope: fixture.scope)
    #expect(cache.load(documentID: id, scope: fixture.scope) == nil)
  }
}

@MainActor
private struct SyncFixture {
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let scope = String(repeating: "a", count: 64)
  let now = Int64(Date.now.timeIntervalSince1970 * 1000)
  let suite = "ByteQuaySyncTests.\(UUID())"
  let defaults: UserDefaults
  let cache = FileManager.default.temporaryDirectory.appending(path: "companion-cache-\(UUID())")
  let cloud: TestCompanionCloud
  let invitation: PairingInvitation

  init() throws {
    defaults = try #require(UserDefaults(suiteName: suite))
    cloud = TestCompanionCloud(scope: scope)
    invitation = try PairingInvitation.create(mac: mac.publicIdentity, name: "Test Mac", accountScope: scope, now: now)
  }

  func service() -> CompanionSyncService {
    let cloud = cloud
    let phone = phone
    return CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: cache, makeCloud: { cloud }, identity: { phone })
  }

  func store() -> AppStore {
    AppStore(defaults: defaults)
  }

  func clean() {
    defaults.removePersistentDomain(forName: suite)
    try? FileManager.default.removeItem(at: cache)
  }

  func pair(_ service: CompanionSyncService, store: AppStore) async throws -> PairingClaimPayload {
    #expect(try await service.pair(code: invitation.encodedInvite(), phoneName: "Test iPhone", store: store))
    return try PairingClaimPayload.decode(#require(service.pending.first).claim.payload)
  }

  func publish(claim: PairingClaimPayload) async throws {
    try await grant(claim: claim)
    try await snapshot(publishedAt: now, title: "Sample task")
  }

  func grant(claim: PairingClaimPayload, status: PairingGrantStatus = .active, revision: Int64 = 1) async throws {
    let value = try PairingGrant(grantID: claim.invitationID, claimID: claim.claimID, macID: mac.id, accountScope: scope,
                                 macName: "Test Mac", macPublicKey: mac.publicIdentity.publicKey, phoneID: phone.id, phoneName: "Test iPhone",
                                 phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now, expiresAt: now + 86_400_000, revision: revision, status: status)
    let signed = try mac.sign(payload: value.encoded(), purpose: .pairingGrant)
    let document = try CloudDocument(key: CloudDocument.key(.pairingGrant, id: value.grantID), kind: .pairingGrant, macID: mac.id,
                                     expiresAt: Date(timeIntervalSince1970: Double(value.expiresAt) / 1000), payload: signed.encoded())
    await cloud.set(document)
  }

  func snapshot(publishedAt: Int64, title: String) async throws {
    let task = try SnapshotProjection.Task(id: "task-1", workspaceID: "workspace-1", title: title, repository: "sample/app",
                                           kind: .task, targetID: "target-1", status: .running, startedAt: now - 1000)
    let value = try MacSnapshot(macID: mac.id, accountScope: scope, macName: "Test Mac", publishedAt: publishedAt,
                                expiresAt: publishedAt + 86_400_000, snapshot: SnapshotProjection(tasks: [task], truncated: false))
    let signed = try mac.sign(payload: value.encoded(), purpose: .macSnapshot)
    let document = try CloudDocument(key: CloudDocument.key(.macSnapshot, id: mac.id), kind: .macSnapshot, macID: mac.id,
                                     expiresAt: Date(timeIntervalSince1970: Double(value.expiresAt) / 1000), retainWhileActive: true, payload: signed.encoded())
    await cloud.set(document)
  }
}

private actor TestCompanionCloud: CompanionCloud {
  var scope: String
  private var documents: [String: CloudDocument] = [:]
  private var failing = false
  private var pause = false
  private var blocked: CheckedContinuation<Void, Never>?
  private var waiter: CheckedContinuation<Void, Never>?
  private(set) var readCount = 0

  init(scope: String) {
    self.scope = scope
  }

  func accountScope() -> String {
    scope
  }

  func setScope(_ value: String) {
    scope = value
  }

  func failReads(_ value: Bool) {
    failing = value
  }

  func set(_ document: CloudDocument) {
    documents[document.key] = document
  }

  func remove(_ key: String) {
    documents.removeValue(forKey: key)
  }

  func pauseNextRead() {
    pause = true
  }

  func waitForRead() async {
    if blocked != nil {
      return
    }
    await withCheckedContinuation { waiter = $0 }
  }

  func resumeRead() {
    blocked?.resume(); blocked = nil
  }

  func document(for key: String, accountScope _: String) async throws -> CloudDocument? {
    readCount += 1
    let value = documents[key]
    if pause {
      pause = false
      await withCheckedContinuation { blocked = $0; waiter?.resume(); waiter = nil }
    }
    if failing {
      throw CloudKitConnectionError.connectionFailed
    }
    return value
  }

  func putDocument(_ document: CloudDocument, accountScope _: String) -> Int64 {
    documents[document.key] = document; return 4096
  }

  func removeDocument(_: String, accountScope _: String, matchingPayload _: Data?) async throws -> Int64 {
    0
  }

  func contentBytes(accountScope _: String) -> Int64 {
    4096
  }
}
