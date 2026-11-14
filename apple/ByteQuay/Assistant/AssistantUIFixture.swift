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
#if DEBUG
  import ByteQuaySync
  import Foundation
  import SwiftUI

  /// Exercises connected decoding and views with signed in-memory records; no real cloud or execution is reachable.
  @MainActor
  final class AssistantUIFixture {
    enum Scenario: String, Sendable { case loaded, dense, empty, loading, failure, stale, offline, reply }
    let store: AppStore
    let sync: CompanionSyncService
    let isDark = ProcessInfo.processInfo.arguments.contains("--assistant-ui-dark")
    private let cloud: AssistantFixtureCloud
    private let phone: DeviceIdentity
    private let grant: PairingGrant
    private let scenario: Scenario
    private var prepared = false

    static var launchScenario: Scenario? {
      let arguments = ProcessInfo.processInfo.arguments
      guard let index = arguments.firstIndex(of: "--assistant-ui-fixture"), arguments.indices.contains(index + 1),
            let scenario = Scenario(rawValue: arguments[index + 1]) else { return nil }
      return scenario
    }

    static func requested() -> AssistantUIFixture? {
      guard let scenario = launchScenario else { return nil }
      do { return try AssistantUIFixture(scenario: scenario) }
      catch { preconditionFailure("Invalid Assistant UI fixture") }
    }

    private init(scenario: Scenario) throws {
      self.scenario = scenario
      let mac = DeviceIdentity()
      let phone = DeviceIdentity()
      self.phone = phone
      let now = Int64(Date.now.timeIntervalSince1970 * 1000)
      let scope = String(repeating: "a", count: 64)
      let grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: scope,
                                   macName: "Fixture Mac", macPublicKey: mac.publicIdentity.publicKey,
                                   phoneID: phone.id, phoneName: "Fixture iPhone", phonePublicKey: phone.publicIdentity.publicKey,
                                   issuedAt: now - 300_000, expiresAt: now + 86_400_000, revision: 1, status: .active)
      self.grant = grant
      let defaults = UserDefaults(suiteName: "ByteQuay.AssistantUIFixture")!
      defaults.removePersistentDomain(forName: "ByteQuay.AssistantUIFixture")
      struct Pairings: Encodable {
        let scope: String
        let pending: [PendingPairing]
        let paired: [PairedMac]
      }
      try defaults.set(JSONEncoder().encode(Pairings(scope: scope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
      let cloud = try AssistantFixtureCloud(mac: mac, grant: grant, scenario: scenario)
      self.cloud = cloud
      store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
      let outboxFile = scenario == .reply ? FileManager.default.temporaryDirectory.appending(path: "ByteQuayAssistantReplyFixture.json") : nil
      if let outboxFile, FileManager.default.fileExists(atPath: outboxFile.path) {
        try FileManager.default.removeItem(at: outboxFile)
      }
      sync = CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, outboxFile: outboxFile,
                                  makeCloud: { cloud }, identity: { phone }, publicIdentity: { try phone.publicIdentity })
    }

    func prepare() async {
      guard !prepared else { return }
      prepared = true
      for _ in 0 ..< 20 where !sync.accountVerified {
        await sync.refresh(store: store)
        if !sync.accountVerified {
          try? await Task.sleep(for: .milliseconds(50))
        }
      }
      if scenario == .stale || scenario == .offline {
        for _ in 0 ..< 20 where sync.reads.state(.assistantToday, macID: grant.macID).data == nil {
          await sync.reads.load(.assistantToday, grant: grant, phone: phone, via: cloud)
          if sync.reads.state(.assistantToday, macID: grant.macID).data == nil {
            try? await Task.sleep(for: .milliseconds(50))
          }
        }
        await cloud.failToday()
        if scenario == .offline {
          await cloud.goOffline(); await sync.refresh(store: store)
        }
        await sync.reads.load(.assistantToday, grant: grant, phone: phone, via: cloud, now: .now.addingTimeInterval(21))
      }
    }
  }

  struct AssistantUIFixtureBadge: View {
    var body: some View {
      Text("Assistant UI fixture · No remote execution")
        .font(.caption)
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
        .frame(maxWidth: .infinity)
        .padding(8)
        .background(.yellow.opacity(0.18))
        .accessibilityIdentifier("assistantUIFixture")
    }
  }

  private actor AssistantFixtureCloud: CompanionCloud {
    private let mac: DeviceIdentity
    private let grant: PairingGrant
    private let scenario: AssistantUIFixture.Scenario
    private var documents: [String: CloudDocument]
    private var todayFails = false
    private var offline = false
    private var repliedConversations: Set<String> = []

    init(mac: DeviceIdentity, grant: PairingGrant, scenario: AssistantUIFixture.Scenario) throws {
      self.mac = mac
      self.grant = grant
      self.scenario = scenario
      let now = Int64(Date.now.timeIntervalSince1970 * 1000)
      let snapshot = try MacSnapshot(source: SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0), macID: mac.id, accountScope: grant.accountScope, macName: grant.macName,
                                     publishedAt: now, expiresAt: now + 86_400_000,
                                     snapshot: SnapshotProjection(tasks: [], truncated: false))
      let grantDocument = try CloudDocument(key: CloudDocument.key(.pairingGrant, id: grant.grantID), kind: .pairingGrant, macID: mac.id,
                                            expiresAt: Date(timeIntervalSince1970: Double(grant.expiresAt) / 1000),
                                            payload: mac.sign(payload: grant.encoded(), purpose: .pairingGrant).encoded())
      let statusDocument = try CloudDocument(key: CloudDocument.key(.macSnapshot, id: mac.id), kind: .macSnapshot, macID: mac.id,
                                             expiresAt: Date(timeIntervalSince1970: Double(snapshot.expiresAt) / 1000), retainWhileActive: true,
                                             payload: mac.sign(payload: snapshot.encoded(), purpose: .macSnapshot).encoded())
      let checkpoint = try SourceCheckpoint(macID: mac.id, accountScope: grant.accountScope, source: snapshot.source, recent: [],
                                            publishedAt: now, expiresAt: now + SourceDeletion.retention)
      let checkpointDocument = try CloudDocument(key: CloudDocument.key(.sourceCheckpoint, id: mac.id), kind: .sourceCheckpoint, macID: mac.id,
                                                 expiresAt: Date(timeIntervalSince1970: Double(checkpoint.expiresAt) / 1000),
                                                 payload: mac.sign(payload: checkpoint.encoded(), purpose: .sourceCheckpoint).encoded())
      documents = [grantDocument.key: grantDocument, statusDocument.key: statusDocument, checkpointDocument.key: checkpointDocument]
    }

    func failToday() {
      todayFails = true
    }

    func goOffline() {
      offline = true
    }

    func accountScope() throws -> String {
      if offline {
        throw CloudKitConnectionError.connectionFailed
      }
      return grant.accountScope
    }

    func ensureChangeSubscription(accountScope _: String) {}
    func documentChanges(since _: Data?, limit _: Int, accountScope _: String) -> CloudDocumentPage? {
      CloudDocumentPage(documents: [], deletedKeys: [], cursor: Data(), moreComing: false)
    }

    func contentBytes(accountScope _: String) -> Int64? {
      4096
    }

    func cleanExpiredDocuments(accountScope _: String) -> Bool {
      false
    }

    func document(for key: String, accountScope _: String) throws -> CloudDocument? {
      if offline {
        throw CloudKitConnectionError.connectionFailed
      }
      return documents[key]
    }

    func removeDocument(_ key: String, accountScope _: String, matchingPayload: Data?) {
      if matchingPayload == nil || documents[key]?.payload == matchingPayload {
        documents.removeValue(forKey: key)
      }
    }

    func putDocument(_ document: CloudDocument, accountScope _: String) throws {
      if offline {
        throw CloudKitConnectionError.connectionFailed
      }
      // This scenario stores only a synthetic reply in memory; no command reaches a Mac or provider.
      if scenario == .reply, document.kind == .remoteRequest {
        let request = try SignedPayload.decode(document.payload).verifiedRequest(grant: grant, accountScope: grant.accountScope,
                                                                                 destinationMacID: mac.id, now: .now)
        guard case let .assistantMessage(id, text, _) = request.operation, text == "Fixture reply check." else { throw PairingError.invalidData }
        // Java stores UUIDs in this form, independently of the spelling the phone sent.
        repliedConversations.insert(id.lowercased())
        return
      }
      guard document.kind == .readInterest else { throw PairingError.invalidData }
      let signed = try SignedPayload.decode(document.payload)
      try signed.verify(publicKey: grant.phonePublicKey, purpose: .readInterest)
      let interest = try ReadInterest.decode(signed.payload)
      guard interest.phoneID == grant.phoneID, interest.grantID == grant.grantID,
            interest.destinationMacID == mac.id, interest.accountScope == grant.accountScope else { throw PairingError.wrongDevice }
      if interest.query == .assistantToday {
        if scenario == .failure || todayFails {
          throw CloudKitConnectionError.connectionFailed
        }
        if scenario == .loading {
          return
        }
      }
      let now = interest.createdAt
      let data = try response(interest.query, at: now).map { try JSONSerialization.data(withJSONObject: $0, options: [.sortedKeys]) }
      let projection = try ReadProjection(source: SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0), interest: interest, generatedAt: now, status: data == nil ? .unavailable : .ok, data: data)
      let value = try CloudDocument(key: CloudDocument.key(.readProjection, id: interest.cacheID), kind: .readProjection, macID: mac.id,
                                    expiresAt: Date(timeIntervalSince1970: Double(projection.expiresAt) / 1000),
                                    payload: mac.sign(payload: projection.encoded(), purpose: .readProjection).encoded())
      documents[value.key] = value
    }

    private func response(_ query: ReadQuery, at now: Int64) -> [String: Any]? {
      let base: [String: Any] = ["version": 1, "generatedAt": now, "truncated": false]
      func envelope(_ values: [String: Any]) -> [String: Any] {
        base.merging(values) { _, value in value }
      }
      let taskID = "10000000-0000-4000-8000-000000000002"
      let workItemID = "10000000-0000-4000-8000-000000000003"
      func reference(_ kind: String, title: String) -> [String: Any] {
        var value: [String: Any] = ["kind": kind, "workspaceID": "fixture-workspace", "hostingAccountID": 1, "hostingRepositoryID": 2, "title": title, "state": "OPEN"]
        if kind == "task" {
          value["taskID"] = taskID
        }
        if kind == "workItem" {
          value["workItemID"] = workItemID
        }
        if kind == "pullRequest" {
          value["number"] = 42
        }
        return value
      }
      switch query {
      case .catalog:
        return envelope(["workspaces": [["id": "fixture-workspace", "name": "Example project", "repository": "sample/app", "watched": true,
                                         "hostingAccountID": 1, "hostingRepositoryID": 2, "provider": "GITHUB", "serverHost": "github.com"]], "mac": ["model": "Mac Studio", "version": "0.6.0"], "circles": []])
      case .assistantToday:
        let empty = scenario == .empty
        var attention: [[String: Any]] = empty ? [] : [["id": "fixture-attention", "title": "Cache question", "message": "Review the task's exact question before answering.",
                                                        "state": "ANSWER_REQUIRED", "occurredAt": now - 30000, "reference": reference("task", title: "Improve repository cache"), "truncated": false]]
        if scenario == .dense {
          attention.append(["id": "fixture-running", "title": "Search task running", "message": "The Mac is checking keyboard navigation.",
                            "state": "PROGRESS", "occurredAt": now - 60000, "reference": reference("task", title: "Improve repository cache"), "truncated": false])
          attention += (1 ... 17).map { index in
            ["id": "fixture-result-\(index)", "title": "Completed result \(index)", "message": "The task result is ready to inspect.",
             "state": "RESULT_READY", "occurredAt": now - Int64(index * 60000), "reference": reference("task", title: "Improve repository cache"), "truncated": false]
          }
        }
        return envelope(["day": "2026-11-10", "state": "READY", "enabled": true, "agendaGeneratedAt": now,
                         "summary": empty ? "No items in this Mac's agenda." : "Review the cache question and prepare the search improvements.",
                         "items": empty ? [] : [["id": "fixture-today-work", "title": "Prepare search improvements", "action": "Review work item",
                                                 "reason": "The acceptance criteria are ready to review.", "status": "open", "reference": reference("workItem", title: "Improve search"), "truncated": false],
                                                ["id": "fixture-today-pr", "title": "Review pagination", "action": "Open pull request",
                                                 "reason": "The Mac included this PR in Today.", "status": "open", "reference": reference("pullRequest", title: "Keep filters on next page"), "truncated": false]],
                         "attention": attention])
      case .conversations:
        if scenario == .reply {
          return envelope(["conversations": repliedConversations.sorted().map { ["id": $0, "title": "Fixture conversation", "updatedAt": now, "expiresAt": now + 604_800_000] as [String: Any] }])
        }
        return envelope(["conversations": [["id": "10000000-0000-4000-8000-000000000001", "title": "Example conversation", "updatedAt": now, "expiresAt": now + 604_800_000]]])
      case let .messages(id, _):
        if scenario == .reply {
          guard repliedConversations.contains(id.lowercased()) else { return nil }
          return envelope(["conversation": ["id": id.lowercased(), "title": "Fixture conversation", "updatedAt": now, "expiresAt": now + 604_800_000],
                           "messages": [["id": "fixture-reply", "kind": "REPLY", "text": "This fixture reply belongs to your new conversation.",
                                         "at": now, "truncated": false, "references": []]]])
        }
        let conversation: [String: Any] = ["id": id, "title": "Example conversation", "updatedAt": now, "expiresAt": now + 604_800_000]
        guard id.lowercased() == "10000000-0000-4000-8000-000000000001" else { return envelope(["conversation": conversation, "messages": []]) }
        func message(_ id: String, kind: String, text: String, values: [String: Any] = [:]) -> [String: Any] {
          ["id": id, "kind": kind, "text": text, "at": now, "truncated": false, "references": []].merging(values) { _, value in value }
        }
        return envelope(["conversation": conversation, "messages": [
          message("fixture-user", kind: "USER", text: "What should I work on next?"),
          message("fixture-proposal", kind: "DRAFT", text: "Prepare a focused search task.", values: ["proposal": ["kind": "DRAFT", "body": "Improve keyboard navigation in search results and verify selection remains visible.", "repository": "sample/app", "workspaceID": "fixture-workspace", "workItemID": workItemID, "truncated": false], "references": [reference("workItem", title: "Improve search")]]),
          message("fixture-result", kind: "RECEIPT", text: "The Mac created the task.", values: ["result": ["operation": "START_TASK", "outcome": "DONE", "detail": "The stored task is ready to inspect."], "references": [reference("task", title: "Improve repository cache")]]),
          message("fixture-refused", kind: "RECEIPT", text: "The proposal was not executed.", values: ["result": ["operation": "START_TASK", "outcome": "REFUSED", "detail": "The source work item changed before admission."]]),
        ]])
      case let .task(workspaceID, requestedTask):
        return envelope(["workspaceID": workspaceID, "taskID": requestedTask, "title": "Improve repository cache", "repository": "sample/app", "agent": "Codex", "state": "OPEN", "taskVersion": 1,
                         "interactive": true, "followUpAvailability": "available", "updatedAt": now,
                         "originalRequest": ["turnID": "20000000-0000-4000-8000-000000000001", "text": "Reduce repeated lookups while retaining fresh repository state.", "truncated": false],
                         "latestResult": ["text": "The stored result is ready for review.", "updatedAt": now, "expiresAt": now + 86_400_000, "truncated": false],
                         "queuedInputs": [], "queueTruncated": false, "subagents": [], "subagentsTruncated": false, "decisions": [], "decisionsUnavailable": false])
      case let .workItem(workspaceID, requestedItem):
        return envelope(["workspaceID": workspaceID, "workItemID": requestedItem, "title": "Improve search", "kind": "DEVELOP", "state": "PLANNED", "priority": "NORMAL",
                         "revision": 1, "updatedAt": now, "acceptanceCriteria": "Keyboard selection remains visible while navigating search results.", "completionRule": "ACCEPTED_RESULT", "isEpic": false,
                         "sourceLabel": "Local work item", "sourceTitle": "", "sourceBody": "", "sourceTruncated": false, "author": NSNull(), "labels": [], "startAvailability": "sourceUnavailable",
                         "taskLinks": [], "pullRequestLinks": [], "contextLinks": [], "blockedBy": []])
      default: return nil
      }
    }
  }
#endif
