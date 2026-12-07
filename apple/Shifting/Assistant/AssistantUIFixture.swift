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
  import Foundation
  import notify
  import ShiftingSync
  import SwiftUI

  /// Exercises connected decoding and views with signed in-memory records; no real cloud or execution is reachable.
  @MainActor
  final class AssistantUIFixture {
    enum Scenario: String, Sendable {
      case loaded, dense, empty, loading, failure, stale, offline, reply
      /// Its conversation has the card of a running task, with Guide, or of a finished one, with Continue, which send as on a real
      /// phone. `--assistant-ui-sends slow` makes each take 10 seconds, or until `--ui-clock` ends that, and `fails` makes it fail
      /// then. With `--assistant-ui-release <name>` each takes until a UI test sets the state of the Darwin notification `name`
      /// instead. With `--assistant-ui-asleep` its Mac is asleep.
      case guide, `continue`
      /// Its conversation has the question of a waiting task, which takes own words. With `--assistant-ui-late` its Mac is past today,
      /// so an answer given today is late.
      case question
      /// Home, a conversation and New task, with two repositories.
      case fields

      var hasTask: Bool {
        self == .guide || self == .continue || self == .question
      }

      /// Its requests are saved as on a real phone, and go no further than this fixture's iCloud, so nothing runs or starts.
      var sends: Bool {
        hasTask || self == .fields
      }
    }

    nonisolated static let taskID = "10000000-0000-4000-8000-000000000002"
    nonisolated static let decisionID = "10000000-0000-4000-8000-000000000004"
    let store: AppStore
    let sync: CompanionSyncService
    static let isDark = ProcessInfo.processInfo.arguments.contains("--assistant-ui-dark")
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
      if scenario.sends {
        // Nothing reaches a network: no pictures from a server, and no look for Macs, even if this simulator agreed to that before.
        URLProtocol.registerClass(NoNetwork.self)
        var arguments = UserDefaults.standard.volatileDomain(forName: UserDefaults.argumentDomain)
        arguments[CompanionLink.askedKey] = false
        UserDefaults.standard.setVolatileDomain(arguments, forName: UserDefaults.argumentDomain)
      }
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
      let defaults = UserDefaults(suiteName: "Shifting.AssistantUIFixture")!
      defaults.removePersistentDomain(forName: "Shifting.AssistantUIFixture")
      struct Pairings: Encodable {
        let scope: String
        let pending: [PendingPairing]
        let paired: [PairedMac]
      }
      try defaults.set(JSONEncoder().encode(Pairings(scope: scope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
      let cloud = try AssistantFixtureCloud(mac: mac, grant: grant, scenario: scenario, sends: HomeFixture.argument("--assistant-ui-sends"),
                                            release: HomeFixture.argument("--assistant-ui-release"))
      self.cloud = cloud
      store = AppStore(defaults: defaults, recentFile: nil)
      let outboxFile = scenario == .reply || scenario.sends ? FileManager.default.temporaryDirectory.appending(path: "ShiftingAssistantReplyFixture.json") : nil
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
        for _ in 0 ..< 20 where sync.reads.state(.assistantHome, macID: grant.macID).data == nil {
          await sync.reads.load(.assistantHome, grant: grant, phone: phone, via: cloud)
          if sync.reads.state(.assistantHome, macID: grant.macID).data == nil {
            try? await Task.sleep(for: .milliseconds(50))
          }
        }
        await cloud.failToday()
        if scenario == .offline {
          await cloud.goOffline(); await sync.refresh(store: store)
        }
        await sync.reads.load(.assistantHome, grant: grant, phone: phone, via: cloud, now: .now.addingTimeInterval(21))
      }
      // Guide and Continue send on a read from the last minute, which a chat doesn't ask for, so it's kept that new.
      let task = ReadQuery.task(workspaceID: "fixture-workspace", taskID: Self.taskID)
      while scenario.hasTask, !Task.isCancelled {
        await sync.reads.load(task, grant: grant, phone: phone, via: cloud, forceRefresh: true)
        try? await Task.sleep(for: sync.reads.state(task, macID: grant.macID).data == nil ? .milliseconds(200) : .seconds(10))
      }
    }
  }

  /// Refuses everything the shared session is asked for.
  private final class NoNetwork: URLProtocol {
    override static func canInit(with _: URLRequest) -> Bool {
      true
    }

    override static func canonicalRequest(for request: URLRequest) -> URLRequest {
      request
    }

    override func startLoading() {
      client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
    }

    override func stopLoading() {}
  }

  struct AssistantUIFixtureBadge: View {
    @Environment(CompanionSyncService.self) private var sync

    var body: some View {
      Text("Assistant UI fixture · No remote execution")
        .font(.caption)
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
        .frame(maxWidth: .infinity)
        .padding(8)
        .background(.yellow.opacity(0.18))
        .accessibilityIdentifier("assistantUIFixture")
        .accessibilityValue(sent)
    }

    /// The words of each request saved to send, the oldest first; one without words is named, so none goes uncounted.
    private var sent: String {
      sync.outbox.visibleEntries.reversed().map { entry in
        switch entry.request.operation {
        case let .steer(_, text), let .continueTask(_, _, _, text), let .queueTask(_, _, _, text), let .assistantMessage(_, text, _), let .startTask(_, text): text
        case let .homeAction(_, option, text, _): text ?? option
        default: "another request"
        }
      }.joined(separator: " | ")
    }
  }

  private actor AssistantFixtureCloud: CompanionCloud {
    private let mac: DeviceIdentity
    private let grant: PairingGrant
    private let scenario: AssistantUIFixture.Scenario
    private let sends: String?
    /// Registered from launch, so a release set before a send waits is kept.
    private let release: Int32?
    /// Its task's read was asked for, so what comes after is a send's or a refresh's.
    private var taskRead = false
    private var documents: [String: CloudDocument]
    private var todayFails = false
    private var offline = false
    private var repliedConversations: Set<String> = []
    private var replyReads = 0

    init(mac: DeviceIdentity, grant: PairingGrant, scenario: AssistantUIFixture.Scenario, sends: String?, release: String?) throws {
      self.mac = mac
      self.grant = grant
      self.scenario = scenario
      self.sends = sends
      self.release = release.map { name in
        var token: Int32 = 0
        notify_register_check(name, &token)
        return token
      }
      let now = Int64(Date.now.timeIntervalSince1970 * 1000)
      let id = AssistantUIFixture.taskID
      let tasks = try !scenario.hasTask ? [] : [
        SnapshotProjection.Task(id: id, workspaceID: "fixture-workspace", title: "Improve repository cache", repository: "sample/app", kind: .task, targetID: id,
                                status: scenario == .guide ? .running : scenario == .question ? .waiting : .completed, startedAt: now - 60000, agent: "Codex"),
      ]
      let results = try scenario != .continue ? [] : [
        SnapshotProjection.Attention(id: id, kind: .result, workspaceID: "fixture-workspace", taskID: id, title: "Improve repository cache", occurredAt: now - 30000,
                                     revision: now - 30000, status: .available, expiresAt: now + 3_600_000),
      ]
      let questions = try scenario != .question ? [] : [
        SnapshotProjection.Attention(id: AssistantUIFixture.decisionID, kind: .decision, workspaceID: "fixture-workspace", taskID: id,
                                     turnID: "20000000-0000-4000-8000-000000000002", decisionID: AssistantUIFixture.decisionID, title: "Decision",
                                     occurredAt: now - 30000, revision: 0, status: .pending, expiresAt: now + 270_000 + 7 * 86_400_000, deadline: now + 270_000, ask: .question),
      ]
      let snapshot = try MacSnapshot(source: SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0), macID: mac.id, accountScope: grant.accountScope, macName: grant.macName,
                                     // As long as a real Mac's: a pending question's row lasts 7 days past its deadline, and none may outlast its status.
                                     publishedAt: now, expiresAt: now + 30 * 86_400_000,
                                     snapshot: SnapshotProjection(tasks: tasks, truncated: false, attention: results + questions),
                                     sleepingSince: ProcessInfo.processInfo.arguments.contains("--assistant-ui-asleep") ? now : nil)
      let grantDocument = try CloudDocument(key: CloudDocument.key(.pairingGrant, id: grant.grantID), kind: .pairingGrant, macID: mac.id,
                                            expiresAt: Date(milliseconds: grant.expiresAt),
                                            payload: mac.sign(payload: grant.encoded(), purpose: .pairingGrant).encoded())
      let statusDocument = try CloudDocument(key: CloudDocument.key(.macSnapshot, id: mac.id), kind: .macSnapshot, macID: mac.id,
                                             expiresAt: Date(milliseconds: snapshot.expiresAt), retainWhileActive: true,
                                             payload: mac.sign(payload: snapshot.encoded(), purpose: .macSnapshot).encoded())
      let checkpoint = try SourceCheckpoint(macID: mac.id, accountScope: grant.accountScope, source: snapshot.source, recent: [],
                                            publishedAt: now, expiresAt: now + SourceDeletion.retention)
      let checkpointDocument = try CloudDocument(key: CloudDocument.key(.sourceCheckpoint, id: mac.id), kind: .sourceCheckpoint, macID: mac.id,
                                                 expiresAt: Date(milliseconds: checkpoint.expiresAt),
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

    func ensureChangeSubscription(accountScope _: String, macID _: UUID) {}
    func documentHints(of _: CloudDocument.Kind, limit _: Int, accountScope _: String) -> [CloudDocumentChange] {
      []
    }

    func contentBytes(accountScope _: String) -> Int64? {
      4096
    }

    func cleanExpiredDocuments(accountScope _: String) {}

    /// A refresh reads its Mac's documents together, and a send reads the checkpoint alone, so `fails` fails only a send.
    func documents(for keys: [String], macID: UUID, accountScope: String) async throws -> [String: CloudDocument] {
      var found: [String: CloudDocument] = [:]
      for key in keys {
        if sends == "fails", !offline {
          found[key] = documents[key]
        } else {
          found[key] = try await document(for: key, macID: macID, accountScope: accountScope)
        }
      }
      return found
    }

    func document(for key: String, macID _: UUID, accountScope _: String) async throws -> CloudDocument? {
      if offline {
        throw CloudKitConnectionError.connectionFailed
      }
      // A send checks this before its request is saved.
      if taskRead, sends != nil, key == CloudDocument.key(.sourceCheckpoint, id: mac.id) {
        try await onItsWay()
        if sends == "fails" {
          throw CloudKitConnectionError.connectionFailed
        }
      }
      return documents[key]
    }

    /// A send on its way, for 10 seconds, until `--ui-clock` ends it, or until its release.
    private func onItsWay() async throws {
      guard let release else {
        try await UITestClock.sleep(for: .seconds(10))
        return
      }
      var state: UInt64 = 0
      while notify_get_state(release, &state) == NOTIFY_STATUS_OK, state == 0 {
        try await Task.sleep(for: .milliseconds(100))
      }
    }

    func removeDocument(_ key: String, macID _: UUID, accountScope _: String, matchingPayload: Data?) {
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
      if scenario.sends, document.kind == .remoteRequest {
        _ = try SignedPayload.decode(document.payload).verifiedRequest(grant: grant, accountScope: grant.accountScope, destinationMacID: mac.id, now: .now)
        return
      }
      guard document.kind == .readInterest else { throw PairingError.invalidData }
      let signed = try SignedPayload.decode(document.payload)
      try signed.verify(publicKey: grant.phonePublicKey, purpose: .readInterest)
      let interest = try ReadInterest.decode(signed.payload)
      guard interest.phoneID == grant.phoneID, interest.grantID == grant.grantID,
            interest.destinationMacID == mac.id, interest.accountScope == grant.accountScope else { throw PairingError.wrongDevice }
      if interest.query == .assistantHome {
        if scenario == .failure || todayFails {
          throw CloudKitConnectionError.connectionFailed
        }
        if scenario == .loading {
          return
        }
      }
      // Its Mac hasn't sent its repository list.
      if interest.query == .catalog, ProcessInfo.processInfo.arguments.contains("--assistant-ui-no-catalog") {
        return
      }
      let now = interest.createdAt
      let data = try response(interest.query, at: now).map { try JSONSerialization.data(withJSONObject: $0, options: [.sortedKeys]) }
      let projection = try ReadProjection(source: SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0), interest: interest, generatedAt: now, status: data == nil ? .unavailable : .ok, data: data)
      let value = try CloudDocument(key: CloudDocument.key(.readProjection, id: interest.cacheID), kind: .readProjection, macID: mac.id,
                                    expiresAt: Date(milliseconds: projection.expiresAt),
                                    payload: mac.sign(payload: projection.encoded(), purpose: .readProjection).encoded())
      documents[value.key] = value
    }

    private func response(_ query: ReadQuery, at now: Int64) -> [String: Any]? {
      let base: [String: Any] = ["version": 1, "generatedAt": now, "truncated": false]
      func envelope(_ values: [String: Any]) -> [String: Any] {
        base.merging(values) { _, value in value }
      }
      let taskID = AssistantUIFixture.taskID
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
        func workspace(_ id: String, _ repository: String, _ number: Int) -> [String: Any] {
          ["id": id, "name": "Example project", "repository": repository, "watched": true, "hostingAccountID": 1, "hostingRepositoryID": number,
           "provider": "GITHUB", "serverHost": "github.com"]
        }
        let others = scenario == .fields ? [workspace("fixture-other", "sample/other", 3)] : []
        return envelope(["workspaces": [workspace("fixture-workspace", "sample/app", 2)] + others, "mac": ["model": "Mac Studio", "version": "0.6.0"], "circles": []])
      case .assistantHome:
        // The design's boards: the busy morning, its long-text stress test when dense, the first run when empty.
        let board: SampleHome.Board = scenario == .empty || scenario.hasTask ? .first : scenario == .dense ? .stress : .busy
        var home = SampleHome.home(board, travel: false, now: Date(milliseconds: now)).merging(["generatedAt": now]) { _, new in new }
        if scenario == .question, var card = SampleHome.cards(now: Date(milliseconds: now)).first(where: { $0.key == "q1" })?.card {
          card["id"] = "decision:\(AssistantUIFixture.decisionID)"
          card["taskID"] = AssistantUIFixture.taskID
          home["cards"] = [card]
        }
        if ProcessInfo.processInfo.arguments.contains("--assistant-ui-late") {
          // Two days on in UTC is past today in every time zone.
          home["day"] = Date(milliseconds: now + 2 * 86_400_000).formatted(.iso8601.year().month().day())
        }
        return home
      case .conversations:
        if scenario == .reply {
          return envelope(["conversations": repliedConversations.sorted().map { ["id": $0, "title": "Fixture conversation", "updatedAt": now, "expiresAt": now + 604_800_000] as [String: Any] }])
        }
        return envelope(["conversations": [["id": "10000000-0000-4000-8000-000000000001", "title": "Example conversation", "updatedAt": now, "expiresAt": now + 604_800_000]]])
      case let .messages(id, _):
        if scenario == .reply {
          guard repliedConversations.contains(id.lowercased()) else { return nil }
          // As a Mac does, its first answer has the message, whose id names the reply that runs; the next has the reply.
          replyReads += 1
          let asked: [String: Any] = ["id": "fixture-asked", "kind": "USER", "text": "Fixture reply check.", "at": now, "truncated": false, "references": []]
          let reply: [String: Any] = ["id": "fixture-reply", "kind": "REPLY", "text": "This fixture reply belongs to your new conversation.",
                                      "at": now, "truncated": false, "references": []]
          return envelope(["conversation": ["id": id.lowercased(), "title": "Fixture conversation", "updatedAt": now, "expiresAt": now + 604_800_000,
                                            "runningReplyID": replyReads == 1 ? "fixture-asked" : NSNull()],
                           "messages": replyReads == 1 ? [asked] : [asked, reply]])
        }
        // `--assistant-ui-replying`: a reply runs, which words then guide.
        let replying = ProcessInfo.processInfo.arguments.contains("--assistant-ui-replying")
        let conversation: [String: Any] = ["id": id, "title": "Example conversation", "updatedAt": now, "expiresAt": now + 604_800_000,
                                           "runningReplyID": replying ? "fixture-user" : NSNull()]
        guard id.lowercased() == "10000000-0000-4000-8000-000000000001" else { return envelope(["conversation": conversation, "messages": []]) }
        func message(_ id: String, kind: String, text: String, values: [String: Any] = [:]) -> [String: Any] {
          ["id": id, "kind": kind, "text": text, "at": now, "truncated": false, "references": []].merging(values) { _, value in value }
        }
        return envelope(["conversation": conversation, "messages": [
          message("fixture-user", kind: "USER", text: "What should I work on next?"),
          message("fixture-proposal", kind: "DRAFT", text: "Prepare a focused search task.", values: ["proposal": ["kind": "DRAFT", "body": "Improve keyboard navigation in search results and verify selection remains visible.", "repository": "sample/app", "workspaceID": "fixture-workspace", "workItemID": workItemID, "truncated": false], "references": [reference("workItem", title: "Improve search")]]),
          message("fixture-result", kind: "RECEIPT", text: "The Mac created the task.", values: ["result": ["operation": "START_TASK", "outcome": "DONE", "detail": "The stored task is ready to inspect."], "references": [reference("task", title: "Improve repository cache")]]),
          message("fixture-refused", kind: "RECEIPT", text: "The proposal was not executed.", values: ["result": ["operation": "START_TASK", "outcome": "REFUSED", "detail": "The source work item changed before admission."]]),
          message("fixture-pulls", kind: "REPLY", text: "Two pull requests are ready.", values: ["references": [
            reference("pullRequest", title: "Cache manifest lists"),
            reference("pullRequest", title: "Retry the upload").merging(["workspaceID": "elsewhere", "number": 43]) { _, new in new },
          ]]),
        ]])
      case let .task(workspaceID, requestedTask) where scenario.hasTask:
        taskRead = true
        let turn: [String: Any] = ["turnID": "20000000-0000-4000-8000-000000000002", "state": "RUNNING", "createdAt": now - 60000, "startedAt": now - 60000,
                                   "elapsedMilliseconds": 60000, "cancellationRequested": false, "planTruncated": false, "subagentsTruncated": false]
        let result: [String: Any] = ["text": "The stored result is ready for review.", "updatedAt": now, "expiresAt": now + 86_400_000, "truncated": false, "turns": 1,
                                     "suggestions": ["Add tests", "Update the docs"]]
        return envelope(["workspaceID": workspaceID, "taskID": requestedTask, "title": "Improve repository cache", "repository": "sample/app", "agent": "Codex", "state": "OPEN",
                         "taskVersion": 1, "interactive": true, "followUpAvailability": scenario == .continue ? "available" : "running", "updatedAt": now,
                         "currentTurn": scenario == .continue ? NSNull() : turn as Any, "latestResult": scenario == .continue ? result as Any : NSNull(),
                         "queuedInputs": [], "queueTruncated": false, "subagents": [], "subagentsTruncated": false, "decisions": [], "decisionsUnavailable": false])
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
