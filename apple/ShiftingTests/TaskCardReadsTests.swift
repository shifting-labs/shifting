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
import SwiftUI
import Testing
import UIKit

@MainActor @Suite(.serialized)
struct TaskCardReadsTests {
  private struct Phone {
    let window: UIWindow
    let cloud: TasksCloud
    let store: AppStore
    let sync: CompanionSyncService
    let memory: HomeMemory
    let overlays: Overlays
    let mac: UUID

    /// Reads the Mac's status and its Home again: one ask goes to iCloud, the next picks up the answer.
    @MainActor func update() async {
      await sync.refresh(store: store)
      for _ in 0 ..< 2 {
        await sync.load(.assistantHome, macID: mac, store: store, forceRefresh: true)
      }
    }
  }

  /// Home's Tasks on a paired phone, with its one running task's card open and read.
  private func openCard() async throws -> Phone {
    let fixture = PRDetailFixture(now: .now)
    let defaults = try #require(UserDefaults(suiteName: "task-reads-\(UUID())"))
    let grant = try fixture.grant()
    struct Saved: Encodable { let scope: String; let pending: [PendingPairing]; let paired: [PairedMac] }
    try defaults.set(JSONEncoder().encode(Saved(scope: fixture.scope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
    let cloud = try TasksCloud(fixture: fixture, grant: grant)
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, viewsDirectory: nil, outboxFile: nil, failureLog: nil,
                                    makeCloud: { cloud }, identity: { fixture.phone }, publicIdentity: { try fixture.phone.publicIdentity })
    let memory = HomeMemory()
    let overlays = Overlays()
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let phone = Phone(window: UIWindow(windowScene: scene), cloud: cloud, store: store, sync: sync, memory: memory, overlays: overlays, mac: fixture.mac.id)
    await phone.update()
    let row = try #require(Feed(store: store, sync: sync).home(memory: memory).rows.first)
    memory.openTasks[row.id] = row
    phone.window.rootViewController = UIHostingController(rootView: TasksOnHome().environment(store).environment(sync).environment(overlays).environment(Shell())
      .environment(memory).environment(\.scenePhase, .active))
    phone.window.isHidden = false
    let query = ReadQuery.task(workspaceID: row.row.workspaceID, taskID: row.row.taskID)
    #expect(await until { sync.reads.state(query, macID: fixture.mac.id).data != nil }, "the open card read its task")
    return phone
  }

  private func until(_ done: () async -> Bool) async -> Bool {
    for _ in 0 ..< 150 {
      if await done() {
        return true
      }
      try? await Task.sleep(for: .milliseconds(100))
    }
    return false
  }

  /// Once its task finished, an open card goes, withdraws its read and asks iCloud for nothing more: no save, and no look for an
  /// answer. Words typed in it are kept, and the user is told where to send them.
  @Test func aFinishedTasksCardAsksForNoMoreReads() async throws {
    await OnScreen.take()
    defer { OnScreen.free() }
    let phone = try await openCard()
    defer {
      phone.window.isHidden = true
      phone.window.rootViewController = nil
    }
    let id = try #require(phone.memory.openTasks.keys.first)
    phone.memory.drafts[id] = "Keep the old column too"
    try await phone.cloud.end(.completed)
    await phone.update()
    #expect(await until { phone.memory.openTasks.isEmpty }, "the card is gone")
    #expect(await until { await phone.cloud.waitingTaskReads == 0 }, "its read is withdrawn")
    #expect(phone.memory.drafts[id] == "Keep the old column too" && phone.overlays.toast != nil)
    let asked = await phone.cloud.taskRequests
    #expect(asked > 0)
    try await Task.sleep(for: .seconds(2))
    #expect(await phone.cloud.taskRequests == asked)
  }
}

private struct TasksOnHome: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(HomeMemory.self) private var memory

  var body: some View {
    TasksSection(home: Feed(store: store, sync: sync).home(memory: memory),
                 actions: HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory))
  }
}

/// A Mac with one task, behind an iCloud that counts what its task's read asks for.
private actor TasksCloud: CompanionCloud {
  private let fixture: PRDetailFixture
  private let grant: PairingGrant
  private let source: SourceRevision
  private let started: Int64
  private var documents: [String: CloudDocument] = [:]
  private var rows: [[String: Any]]
  private var published: Int64
  private var taskKeys: Set<String> = []
  /// Saves of the task's read, and looks for its answer.
  private(set) var taskRequests = 0

  init(fixture: PRDetailFixture, grant: PairingGrant) throws {
    self.fixture = fixture
    self.grant = grant
    source = try SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0)
    started = fixture.milliseconds - 60000
    published = fixture.milliseconds - 30000
    rows = [["id": "row:\(SampleData.id(41))", "taskID": SampleData.id(41), "workspaceID": "app", "title": "Backfill the new column", "step": "Running the tests",
             "startedAt": started, "stuck": NSNull(), "links": []]]
    let mac = fixture.mac
    let grantDocument = try CloudDocument(key: CloudDocument.key(.pairingGrant, id: grant.grantID), kind: .pairingGrant, macID: mac.id,
                                          expiresAt: Date(milliseconds: grant.expiresAt), payload: mac.sign(payload: grant.encoded(), purpose: .pairingGrant).encoded())
    let checkpoint = try SourceCheckpoint(macID: mac.id, accountScope: fixture.scope, source: source, recent: [], publishedAt: fixture.milliseconds,
                                          expiresAt: fixture.milliseconds + SourceDeletion.retention)
    let checkpointDocument = try CloudDocument(key: CloudDocument.key(.sourceCheckpoint, id: mac.id), kind: .sourceCheckpoint, macID: mac.id,
                                               expiresAt: Date(milliseconds: checkpoint.expiresAt),
                                               payload: mac.sign(payload: checkpoint.encoded(), purpose: .sourceCheckpoint).encoded())
    let status = try Self.status(.running, fixture: fixture, source: source, started: started, published: published)
    documents = [grantDocument.key: grantDocument, checkpointDocument.key: checkpointDocument, status.key: status]
  }

  /// Whether the phone still waits on, or keeps, its task's read.
  var waitingTaskReads: Int {
    documents.keys.count { taskKeys.contains($0) && documents[$0]?.kind == .readInterest }
  }

  /// The task ends: the Mac's next status says so, and its next Home read leaves it out.
  func end(_ status: SnapshotProjection.Task.Status) throws {
    rows = []
    published = Int64(Date.now.timeIntervalSince1970 * 1000)
    let document = try Self.status(status, fixture: fixture, source: source, started: started, published: published)
    documents[document.key] = document
  }

  private static func status(_ status: SnapshotProjection.Task.Status, fixture: PRDetailFixture, source: SourceRevision, started: Int64, published: Int64) throws -> CloudDocument {
    let task = try SnapshotProjection.Task(id: SampleData.id(41), workspaceID: "app", title: "Backfill the new column", repository: "owner/repo", kind: .task,
                                           targetID: SampleData.id(41), status: status, startedAt: started, agent: "Claude")
    let snapshot = try MacSnapshot(source: source, macID: fixture.mac.id, accountScope: fixture.scope, macName: "Studio Mac", publishedAt: published,
                                   expiresAt: published + 86_400_000, snapshot: SnapshotProjection(tasks: [task], truncated: false))
    return try CloudDocument(key: CloudDocument.key(.macSnapshot, id: fixture.mac.id), kind: .macSnapshot, macID: fixture.mac.id,
                             expiresAt: Date(milliseconds: snapshot.expiresAt),
                             payload: fixture.mac.sign(payload: snapshot.encoded(), purpose: .macSnapshot).encoded())
  }

  func accountScope() -> String {
    fixture.scope
  }

  func ensureChangeSubscription(accountScope _: String, macID _: UUID) {}

  func document(for key: String, macID _: UUID, accountScope _: String) -> CloudDocument? {
    if taskKeys.contains(key) {
      taskRequests += 1
    }
    return documents[key]
  }

  func contentBytes(accountScope _: String) -> Int64? {
    8192
  }

  func cleanExpiredDocuments(accountScope _: String) {}

  func removeDocument(_ key: String, macID _: UUID, accountScope _: String, matchingPayload: Data?) {
    if matchingPayload == nil || documents[key]?.payload == matchingPayload {
      documents[key] = nil
    }
  }

  func putDocument(_ document: CloudDocument, accountScope _: String) throws {
    guard document.kind == .readInterest else { throw PairingError.invalidData }
    let interest = try ReadInterest.decode(SignedPayload.decode(document.payload).payload)
    let now = Date.now
    var json: [String: Any]
    switch interest.query {
    case .assistantHome:
      json = SampleHome.home(.busy, travel: false, now: now)
      json["rows"] = rows
    case .task:
      json = SampleHome.taskRead(SampleHome.running[0], now: now)
      taskKeys.insert(document.key)
      try taskKeys.insert(CloudDocument.key(.readProjection, id: interest.cacheID))
      taskRequests += 1
    default: throw PairingError.invalidData
    }
    documents[document.key] = document
    let projection = try ReadProjection(source: source, interest: interest, generatedAt: Int64(now.timeIntervalSince1970 * 1000), status: .ok,
                                        data: JSONSerialization.data(withJSONObject: json))
    let key = try CloudDocument.key(.readProjection, id: interest.cacheID)
    documents[key] = try CloudDocument(key: key, kind: .readProjection, macID: fixture.mac.id, expiresAt: Date(milliseconds: projection.expiresAt),
                                       payload: fixture.mac.sign(payload: projection.encoded(), purpose: .readProjection).encoded())
  }
}
