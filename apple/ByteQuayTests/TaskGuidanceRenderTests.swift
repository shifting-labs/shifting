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
import SwiftUI
import XCTest

final class TaskGuidanceRenderTests: XCTestCase {
  @MainActor
  func testReferenceLoadingAndFailureUseOnlyTheCustomHeader() async throws {
    for largeText in [false, true] {
      let cloud = try GuidanceCloud()
      await cloud.holdCatalog()
      let grant = cloud.grant
      let phone = cloud.phone
      let suite = "Reference-render-\(UUID().uuidString)"
      let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
      defer { defaults.removePersistentDomain(forName: suite) }
      struct Saved: Encodable { let scope: String; let pending: [PendingPairing]; let paired: [PairedMac] }
      try defaults.set(JSONEncoder().encode(Saved(scope: grant.accountScope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
      let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
      let sync = CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, outboxFile: nil,
                                      makeCloud: { cloud }, identity: { phone }, publicIdentity: { try phone.publicIdentity })
      let refresh = await sync.refresh(store: store)
      XCTAssertEqual(refresh, .newData)
      let reference = ReadAssistantReference(kind: "task", workspaceID: "workspace", hostingAccountID: 1, hostingRepositoryID: 2,
                                             taskID: GuidanceCloud.taskID, workItemID: nil, number: nil, title: "Review pull request checks", state: "COMPLETED")
      let selection = AssistantReferenceSelection(reference: reference, grant: grant)
      let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
      let window = UIWindow(windowScene: scene)
      let controller = UIHostingController(rootView: NavigationStack(path: .constant(["reference"])) {
        Text("Assistant").navigationDestination(for: String.self) { _ in
          AssistantReferenceDestination(selection: selection)
        }
      }.environment(store).environment(sync).environment(\.scenePhase, .active).environment(\.dynamicTypeSize, largeText ? .accessibility3 : .large))
      window.overrideUserInterfaceStyle = largeText ? .dark : .light
      window.rootViewController = controller
      window.windowLevel = .alert + 1
      window.isHidden = false
      defer { window.isHidden = true; window.rootViewController = nil }
      controller.view.layoutIfNeeded()
      for _ in 0 ..< 100 where !sync.reads.state(.catalog, macID: grant.macID).isWaiting {
        try await Task.sleep(for: .milliseconds(50))
      }
      try await Task.sleep(for: .milliseconds(250))
      let navigation = try XCTUnwrap(navigationController(in: controller))
      XCTAssertEqual(navigation.viewControllers.count, 2, "Exercise a pushed destination, which can show a native Back button")
      XCTAssertTrue(sync.reads.state(.catalog, macID: grant.macID).isWaiting)
      XCTAssertNil(sync.reads.state(.catalog, macID: grant.macID).data)
      XCTAssertTrue(navigation.isNavigationBarHidden)
      captureBottom(window, controller: controller, name: largeText ? "Reference waiting dark large" : "Reference waiting light")

      await cloud.failCatalogRefresh()
      await sync.release(.catalog, macID: grant.macID)
      await sync.load(.catalog, macID: grant.macID, store: store)
      XCTAssertNotNil(sync.reads.state(.catalog, macID: grant.macID).message)
      XCTAssertNil(sync.reads.state(.catalog, macID: grant.macID).data)
      try await Task.sleep(for: .milliseconds(150))
      XCTAssertTrue(navigation.isNavigationBarHidden)
      captureBottom(window, controller: controller, name: largeText ? "Reference failed dark large" : "Reference failed light")
      XCTAssertTrue(sync.outbox.visibleEntries.isEmpty)
      sync.accountChanged(store: store)
    }
  }

  @MainActor
  func testLinkedTaskDraftSurvivesCatalogRefreshAndReplacementTurn() async throws {
    for largeText in [false, true] {
      let cloud = try GuidanceCloud()
      let grant = cloud.grant
      let phone = cloud.phone
      let suite = "Guidance-render-\(UUID().uuidString)"
      let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
      defer { defaults.removePersistentDomain(forName: suite) }
      struct Saved: Encodable { let scope: String; let pending: [PendingPairing]; let paired: [PairedMac] }
      try defaults.set(JSONEncoder().encode(Saved(scope: grant.accountScope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
      let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
      let sync = CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, outboxFile: nil,
                                      makeCloud: { cloud }, identity: { phone }, publicIdentity: { try phone.publicIdentity })
      let refresh = await sync.refresh(store: store)
      XCTAssertEqual(refresh, .newData, sync.message ?? "Expected the fixture snapshot to be accepted")
      XCTAssertTrue(sync.accountVerified)
      XCTAssertEqual(sync.paired.first { $0.id == grant.macID }?.sources?.source, cloud.source)
      await sync.load(.catalog, macID: grant.macID, store: store)
      let query = ReadQuery.task(workspaceID: "workspace", taskID: GuidanceCloud.taskID)
      await sync.load(query, macID: grant.macID, store: store)
      XCTAssertNotNil(sync.reads.state(query, macID: grant.macID).data)
      let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
      let window = UIWindow(windowScene: scene)
      let reference = ReadAssistantReference(kind: "task", workspaceID: "workspace", hostingAccountID: 1, hostingRepositoryID: 2,
                                             taskID: GuidanceCloud.taskID, workItemID: nil, number: nil, title: "Check request delivery", state: "RUNNING")
      let controller = UIHostingController(rootView: NavigationStack {
        AssistantReferenceDestination(selection: AssistantReferenceSelection(reference: reference, grant: grant))
      }.environment(store).environment(sync).environment(\.scenePhase, .active).environment(\.dynamicTypeSize, largeText ? .accessibility3 : .large))
      window.overrideUserInterfaceStyle = largeText ? .dark : .light
      window.rootViewController = controller
      window.windowLevel = .alert + 1
      window.isHidden = false
      defer { window.isHidden = true; window.rootViewController = nil }
      controller.view.layoutIfNeeded()
      try await Task.sleep(for: .milliseconds(250))
      let editor = try XCTUnwrap(find(UITextView.self, in: controller.view))
      let draft = "Check the retry boundary without repeating the earlier request."
      editor.text = draft
      editor.delegate?.textViewDidChange?(editor)
      try await Task.sleep(for: .milliseconds(100))
      captureBottom(window, controller: controller, name: largeText ? "Guidance dark large original" : "Guidance light original")
      await cloud.failCatalogRefresh()
      await sync.load(.catalog, macID: grant.macID, store: store, forceRefresh: true)
      XCTAssertTrue(sync.reads.state(.catalog, macID: grant.macID).isCached)
      try await Task.sleep(for: .milliseconds(150))
      XCTAssertTrue(find(UITextView.self, in: controller.view) === editor)
      XCTAssertEqual(editor.text, draft)
      await cloud.replaceTurn()
      await sync.release(query, macID: grant.macID)
      await sync.load(query, macID: grant.macID, store: store)
      guard case let .task(updated) = sync.reads.state(query, macID: grant.macID).data else { return XCTFail("Expected replacement task") }
      XCTAssertEqual(updated.currentTurn?.turnID, GuidanceCloud.nextTurnID)
      try await Task.sleep(for: .milliseconds(150))
      let preserved = try XCTUnwrap(find(UITextView.self, in: controller.view))
      XCTAssertEqual(preserved.text, draft)
      XCTAssertTrue(preserved.isEditable)
      preserved.text = draft + " Keep this note."
      preserved.delegate?.textViewDidChange?(preserved)
      try await Task.sleep(for: .milliseconds(100))
      captureBottom(window, controller: controller, name: largeText ? "Guidance dark large turn changed" : "Guidance light turn changed")
      XCTAssertTrue(sync.outbox.visibleEntries.isEmpty)
      sync.accountChanged(store: store)
    }
  }

  @MainActor
  private func find<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
    if let match = view as? T {
      return match
    }
    return view.subviews.lazy.compactMap { self.find(type, in: $0) }.first
  }

  @MainActor
  private func navigationController(in controller: UIViewController) -> UINavigationController? {
    if let navigation = controller as? UINavigationController {
      return navigation
    }
    return controller.children.lazy.compactMap { self.navigationController(in: $0) }.first
  }

  @MainActor
  private func captureBottom(_ window: UIWindow, controller: UIViewController, name: String) {
    controller.view.layoutIfNeeded()
    if let scroll = find(UIScrollView.self, in: controller.view) {
      scroll.setContentOffset(CGPoint(x: 0, y: max(0, scroll.contentSize.height - scroll.bounds.height + scroll.adjustedContentInset.bottom)), animated: false)
      controller.view.layoutIfNeeded()
    }
    let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
    let attachment = XCTAttachment(image: image)
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}

private actor GuidanceCloud: CompanionCloud {
  static let taskID = "11111111-1111-4111-8111-111111111111"
  static let nextTurnID = "33333333-3333-4333-8333-333333333333"
  let phone = DeviceIdentity()
  let mac = DeviceIdentity()
  let grant: PairingGrant
  let source: SourceRevision
  private var turnID = "22222222-2222-4222-8222-222222222222"
  private var catalogFails = false
  private var catalogPending = false
  private var documents: [String: CloudDocument] = [:]

  init() throws {
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    source = try SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0)
    grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: String(repeating: "a", count: 64), macName: "Fixture Mac",
                             macPublicKey: mac.publicIdentity.publicKey, phoneID: phone.id, phoneName: "Fixture iPhone", phonePublicKey: phone.publicIdentity.publicKey,
                             issuedAt: now, expiresAt: now + 86_400_000, revision: 1, status: .active)
    let signedGrant = try mac.sign(payload: grant.encoded(), purpose: .pairingGrant)
    let record = try CloudDocument(key: CloudDocument.key(.pairingGrant, id: grant.grantID), kind: .pairingGrant, macID: mac.id,
                                   expiresAt: Date(timeIntervalSince1970: Double(grant.expiresAt) / 1000), payload: signedGrant.encoded())
    documents[record.key] = record
    let checkpoint = try SourceCheckpoint(macID: mac.id, accountScope: grant.accountScope, source: source, recent: [],
                                          publishedAt: now, expiresAt: now + SourceDeletion.retention)
    let signedCheckpoint = try mac.sign(payload: checkpoint.encoded(), purpose: .sourceCheckpoint)
    let checkpointDocument = try CloudDocument(key: CloudDocument.key(.sourceCheckpoint, id: mac.id), kind: .sourceCheckpoint, macID: mac.id,
                                               expiresAt: Date(timeIntervalSince1970: Double(checkpoint.expiresAt) / 1000), payload: signedCheckpoint.encoded())
    documents[checkpointDocument.key] = checkpointDocument
    let snapshot = try MacSnapshot(source: source, macID: mac.id, accountScope: grant.accountScope, macName: "Fixture Mac", publishedAt: now,
                                   expiresAt: now + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))
    let signed = try mac.sign(payload: snapshot.encoded(), purpose: .macSnapshot)
    let status = try CloudDocument(key: CloudDocument.key(.macSnapshot, id: mac.id), kind: .macSnapshot, macID: mac.id,
                                   expiresAt: Date(timeIntervalSince1970: Double(snapshot.expiresAt) / 1000), payload: signed.encoded())
    documents[status.key] = status
  }

  func replaceTurn() {
    turnID = Self.nextTurnID
  }

  func failCatalogRefresh() {
    catalogPending = false
    catalogFails = true
  }

  func holdCatalog() {
    catalogPending = true
  }

  func accountScope() -> String {
    grant.accountScope
  }

  func ensureChangeSubscription(accountScope _: String) {}
  func document(for key: String, accountScope _: String) -> CloudDocument? {
    documents[key]
  }

  func contentBytes(accountScope _: String) -> Int64? {
    8192
  }

  func cleanExpiredDocuments(accountScope _: String) -> Bool {
    false
  }

  func removeDocument(_ key: String, accountScope _: String, matchingPayload _: Data?) {
    documents.removeValue(forKey: key)
  }

  func putDocument(_ document: CloudDocument, accountScope _: String) throws {
    guard document.kind == .readInterest else { throw PairingError.invalidData }
    let interest = try ReadInterest.decode(SignedPayload.decode(document.payload).payload)
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    if interest.query == .catalog {
      if catalogPending {
        return
      }
      let catalog: [String: Any] = ["version": 1, "generatedAt": now, "workspaces": [["id": "workspace", "name": "Project", "repository": "example/project", "watched": true,
                                                                                      "hostingAccountID": 1, "hostingRepositoryID": 2, "provider": "github", "serverHost": "github.com"]],
                                    "mac": ["model": "Mac Studio", "version": "0.6.0"], "circles": [], "truncated": false]
      let projection = try ReadProjection(source: source, interest: interest, generatedAt: now, status: catalogFails ? .failed : .ok,
                                          data: catalogFails ? nil : JSONSerialization.data(withJSONObject: catalog), message: catalogFails ? "Refresh unavailable" : nil)
      try save(projection, interest: interest)
      return
    }
    guard interest.query == .task(workspaceID: "workspace", taskID: Self.taskID) else { throw PairingError.invalidData }
    let turn: [String: Any] = ["turnID": turnID, "state": "RUNNING", "createdAt": now, "startedAt": now, "elapsedMilliseconds": 0, "cancellationRequested": false,
                               "request": ["kind": "turn", "text": "Check the current request.", "truncated": false], "plan": NSNull(), "planTruncated": false,
                               "subagents": NSNull(), "subagentsTruncated": false]
    let detail: [String: Any] = ["version": 1, "generatedAt": now, "workspaceID": "workspace", "taskID": Self.taskID, "title": "Check request delivery", "repository": "example/project", "agent": "Codex",
                                 "state": "OPEN", "taskVersion": 7, "interactive": true, "followUpAvailability": "running", "updatedAt": now, "currentTurn": turn,
                                 "latestResult": NSNull(), "queuedInputs": [], "queueTruncated": false, "subagents": [], "subagentsTruncated": false,
                                 "decisions": [], "decisionsUnavailable": false, "truncated": false]
    let projection = try ReadProjection(source: source, interest: interest, generatedAt: now, status: .ok, data: JSONSerialization.data(withJSONObject: detail))
    try save(projection, interest: interest)
  }

  private func save(_ projection: ReadProjection, interest: ReadInterest) throws {
    let signed = try mac.sign(payload: projection.encoded(), purpose: .readProjection)
    let result = try CloudDocument(key: CloudDocument.key(.readProjection, id: interest.cacheID), kind: .readProjection, macID: mac.id,
                                   expiresAt: Date(timeIntervalSince1970: Double(projection.expiresAt) / 1000), payload: signed.encoded())
    documents[result.key] = result
  }
}
