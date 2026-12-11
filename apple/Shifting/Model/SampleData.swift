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
import Foundation
import ShiftingSync

/// "Explore with sample data": two Macs with the design's tasks, decisions, results, plan and chats. It goes through the same
/// snapshot and read paths as real data, so every screen shows it as it would show a Mac's.
enum SampleData {
  static let studio = UUID(uuidString: "00000000-0000-4000-8000-0000000000a1")!
  static let travel = UUID(uuidString: "00000000-0000-4000-8000-0000000000a2")!
  static let scope = String(repeating: "a", count: 64)
  /// A task host beside the Macs, for UI fixtures that show the Cloud host (`--ui-host`); the usual sample has none.
  static let host = UUID(uuidString: "00000000-0000-4000-8000-0000000000a3")!

  static var hostSample: Bool {
    #if DEBUG
      ProcessInfo.processInfo.arguments.contains("--ui-host")
    #else
      false
    #endif
  }

  static func isHost(_ id: UUID) -> Bool {
    hostSample && id == host
  }

  static func id(_ number: Int) -> String {
    String(format: "00000000-0000-4000-8000-%012d", number)
  }

  struct SampleTask {
    let id: String
    let mac: UUID
    let workspace: String
    let repo: String
    let agent: String
    let title: String
    let status: SnapshotProjection.Task.Status
    let minutes: Double
    let line: String
    let request: String
    /// The pull request it opened, or for a review the one it reviews.
    var pullRequest: Int?
    var kind = SnapshotProjection.Task.Kind.task
  }

  static let tasks: [SampleTask] = macTasks + (hostSample ? hostTasks : [])

  private static let hostTasks: [SampleTask] = [
    SampleTask(id: id(91), mac: host, workspace: "website", repo: "owner/website", agent: "Codex", title: "Fix the broken links on the pricing page", status: .running,
               minutes: 3, line: "Editing pricing.html", request: "Fix the broken links on the pricing page."),
    SampleTask(id: id(92), mac: host, workspace: "website", repo: "owner/website", agent: "Codex", title: "Run the tests before the release", status: .waiting,
               minutes: 2, line: "Waiting for your approval", request: "Run npm test before the release and tell me what fails."),
  ]

  private static let macTasks: [SampleTask] = [
    SampleTask(id: id(1), mac: studio, workspace: "app", repo: "sample/app", agent: "Claude",
               title: "Retry failed webhook deliveries with exponential backoff and keep the existing idempotency key", status: .running, minutes: 12,
               line: "Running the webhook tests", request: "Retry failed webhook deliveries up to five times with exponential backoff. Keep the existing idempotency key.",
               pullRequest: 147),
    SampleTask(id: id(2), mac: travel, workspace: "engine", repo: "sample/engine", agent: "Codex", title: "Upgrade the date library to 4.2", status: .waiting, minutes: 3,
               line: "Waiting for your approval", request: "Upgrade date-kit in sample/engine to 4.2 and keep the old rounding."),
    SampleTask(id: id(3), mac: studio, workspace: "docs", repo: "sample/docs", agent: "Claude", title: "Write the v3 migration guide", status: .waiting, minutes: 6,
               line: "Asked you a question", request: "Draft a migration guide for the v3 API with before-and-after examples."),
    SampleTask(id: id(4), mac: travel, workspace: "app", repo: "sample/app", agent: "Codex", title: "Fix the flaky date picker test", status: .completed, minutes: 48,
               line: "Finished", request: "Find out why the date picker test fails on CI around midnight and fix it."),
    SampleTask(id: id(5), mac: studio, workspace: "engine", repo: "sample/engine", agent: "Claude", title: "Speed up the search index rebuild", status: .completed, minutes: 60,
               line: "Finished", request: "Profile the search index rebuild and make it faster without changing results."),
    SampleTask(id: id(6), mac: travel, workspace: "mobile", repo: "sample/mobile", agent: "Codex", title: "Add offline caching to the order list", status: .running, minutes: 41,
               line: "Writing tests for cache expiry", request: "Cache the order list for offline use and expire entries after 24 hours.", pullRequest: 61),
    SampleTask(id: id(7), mac: studio, workspace: "app", repo: "sample/app", agent: "Claude", title: "Review sample/app #147", status: .completed, minutes: 9,
               line: "Finished", request: "Review #147.", pullRequest: 147, kind: .review),
  ]

  /// A time today, such as 8:53, or the same time `days` earlier; before that time of day, a minute ago, so it is never in the
  /// future and earlier times keep their order.
  static func at(_ hour: Int, _ minute: Int, daysAgo days: Int = 0, now: Date) -> Date {
    let calendar = Calendar.current
    let day = calendar.date(byAdding: .day, value: -days, to: now) ?? now
    return min(calendar.date(bySettingHour: hour, minute: minute, second: 0, of: day) ?? now, now.addingTimeInterval(-60))
  }

  static func ms(_ date: Date) -> Int64 {
    Int64(date.timeIntervalSince1970 * 1000)
  }

  // MARK: Snapshots

  /// UI fixtures can give Travel Mac a real-length name.
  static var travelName: String {
    #if DEBUG
      if ProcessInfo.processInfo.arguments.contains("--ui-long-macs") {
        return "Travel Mac in the upstairs office (MacBook Pro 14-inch)"
      }
    #endif
    return "Travel Mac"
  }

  #if DEBUG
    /// A design board the UI fixtures draw instead of the usual sample: its Macs with no tasks of their own, and its Home reads.
    nonisolated(unsafe) static var fixtureBoard: SampleHome.Board?

    private static func boardMacs(_ board: SampleHome.Board) -> [(UUID, String)] {
      board == .stress ? [(studio, SampleHome.studioName), (travel, SampleHome.travelName)] : [(studio, SampleHome.studioName)]
    }

    private static func homeReads(_ board: SampleHome.Board, now: Date) -> [(ReadAddress, ReadData)] {
      boardMacs(board).compactMap { mac, _ in
        guard let data = try? JSONSerialization.data(withJSONObject: SampleHome.home(board, travel: mac == travel, now: now)),
              let value = try? ReadData.decode(data, query: .assistantHome) else { return nil }
        return (ReadAddress(macID: mac, query: .assistantHome), value)
      }
    }

    static func snapshots(now: Date, board: SampleHome.Board?) -> [MacSnapshot] {
      guard let board, TalkFixture.state == nil else { return snapshots(now: now) }
      let millis = ms(now)
      return boardMacs(board).compactMap { mac, name in
        guard let projection = try? SnapshotProjection(tasks: [], truncated: false) else { return nil }
        return try? MacSnapshot(source: SourceRevision(epoch: mac, revision: 0), macID: mac, accountScope: scope, macName: name, publishedAt: millis,
                                expiresAt: millis + 8 * 86_400_000, snapshot: projection)
      }
    }

    static func reads(now: Date, board: SampleHome.Board?) -> [(ReadAddress, ReadData)] {
      guard let board, TalkFixture.state == nil else { return reads(now: now) }
      return homeReads(board, now: now) + decoded(SampleHome.itemReads(now: now) + (board == .answered ? [SampleHome.threadRead(now: now)] : []))
    }
  #endif

  static func snapshots(now: Date) -> [MacSnapshot] {
    #if DEBUG
      if TalkFixture.state != nil {
        return TalkFixture.snapshots(now: now)
      }
    #endif
    let millis = ms(now)
    let finished = [id(4): at(8, 53, now: now), id(5): at(7, 40, now: now)]
    return ([(studio, "Studio Mac"), (travel, travelName)] + (hostSample ? [(host, "Cloud host")] : [])).compactMap { mac, name in
      let rows = tasks.filter { $0.mac == mac }.compactMap { task in
        let start = ms((finished[task.id] ?? now).addingTimeInterval(-task.minutes * 60))
        return try? SnapshotProjection.Task(id: task.id, workspaceID: task.workspace, title: task.title, repository: task.repo, kind: task.kind, targetID: task.id,
                                            status: task.status, startedAt: start, expiresAt: nil, pullRequestNumber: task.pullRequest, agent: task.agent)
      }
      var attention: [SnapshotProjection.Attention] = []
      if mac == travel, let decision = decision(id(21), task: id(2), workspace: "engine", left: 252, ask: .approval, now: millis) {
        attention.append(decision)
      }
      if mac == studio, let decision = decision(id(22), task: id(3), workspace: "docs", left: 285, ask: .question, now: millis) {
        attention.append(decision)
      }
      if mac == host, let decision = decision(id(93), task: id(92), workspace: "website", left: 240, ask: .approval, now: millis) {
        attention.append(decision)
      }
      // The review behind #147's Reviewer stays off Home, which keeps the design's sample results.
      for task in tasks where task.mac == mac && task.status == .completed && task.kind != .review {
        let turn = id(Int(task.id.suffix(2))! + 40)
        if let item = try? SnapshotProjection.Attention(id: turn, kind: .result, workspaceID: task.workspace, taskID: task.id, turnID: turn, title: task.title,
                                                        occurredAt: ms(finished[task.id] ?? now), revision: 0, status: .available, expiresAt: millis + 7 * 86_400_000)
        {
          attention.append(item)
        }
      }
      guard let projection = try? SnapshotProjection(tasks: rows, truncated: false, attention: attention) else { return nil }
      return try? MacSnapshot(source: SourceRevision(epoch: mac, revision: 0), macID: mac, accountScope: scope, macName: name, publishedAt: millis,
                              expiresAt: millis + 8 * 86_400_000, snapshot: projection)
    }
  }

  private static func decision(_ id: String, task: String, workspace: String, left: Int64, ask: SnapshotProjection.Attention.Ask, now: Int64) -> SnapshotProjection.Attention? {
    let deadline = now + left * 1000
    let occurred = deadline - 300_000
    return try? SnapshotProjection.Attention(id: id, kind: .decision, workspaceID: workspace, taskID: task, turnID: SampleData.id(Int(task.suffix(2))! + 60),
                                             decisionID: id, title: "Decision", occurredAt: occurred, revision: 0, status: .pending,
                                             expiresAt: deadline + 7 * 86_400_000, deadline: deadline, ask: ask)
  }

  static let facts: [UUID: ReadMacFacts] = [studio: ReadMacFacts(model: "Mac Studio", version: "2.8.0"), travel: ReadMacFacts(model: "MacBook Pro", version: "2.8.0"),
                                            host: ReadMacFacts(model: nil, version: "2.8.0")]

  // MARK: Reads

  /// Every read the sample Macs answer, decoded and checked like a Mac's.
  static func reads(now: Date) -> [(ReadAddress, ReadData)] {
    var reads: [(ReadAddress, [String: Any])] = []
    #if DEBUG
      if TalkFixture.state != nil {
        reads = TalkFixture.reads(now: now)
        return reads.compactMap { address, value in
          guard let data = try? JSONSerialization.data(withJSONObject: value), let decoded = try? ReadData.decode(data, query: address.query) else {
            assertionFailure("Task fixture read \(address.query) does not decode")
            return nil
          }
          return (address, decoded)
        }
      }
    #endif
    for task in tasks where task.kind != .review {
      reads.append((ReadAddress(macID: task.mac, query: .task(workspaceID: task.workspace, taskID: task.id)), taskDetail(task, now: now)))
    }
    reads.append((ReadAddress(macID: studio, query: .assistantHome), SampleHome.home(busy: true, now: now)))
    reads.append((ReadAddress(macID: travel, query: .assistantHome), SampleHome.home(busy: false, now: now)))
    reads += SampleHome.itemReads(now: now)
    reads += openTaskReads(now: now)
    for (mac, chats) in Dictionary(grouping: chats(now: now), by: \.mac) {
      reads.append((ReadAddress(macID: mac, query: .conversations), [
        "version": 1, "generatedAt": ms(now), "truncated": false,
        "conversations": chats.map { ["id": $0.id, "title": $0.title, "updatedAt": ms($0.at), "expiresAt": ms(now) + 30 * 86_400_000, "runningReplyID": NSNull()] },
      ]))
      for chat in chats {
        reads.append((ReadAddress(macID: mac, query: .messages(conversationID: chat.id, limit: 50)), [
          "version": 1, "generatedAt": ms(now), "truncated": false,
          "conversation": ["id": chat.id, "title": chat.title, "updatedAt": ms(chat.at), "expiresAt": ms(now) + 30 * 86_400_000, "runningReplyID": NSNull()],
          "messages": chat.messages.enumerated().map { index, message in
            ["id": "\(chat.id)-\(index)", "kind": message.user ? "USER" : "REPLY", "text": message.text, "at": ms(chat.at) - Int64((chat.messages.count - index) * 1000),
             "truncated": false, "navigation": NSNull(), "references": message.task.map { [reference(kind: "task", taskID: $0)] } ?? [],
             "proposal": NSNull(), "result": NSNull(), "report": NSNull()] as [String: Any]
          },
        ]))
      }
    }
    if hostSample {
      reads += hostReads(now: now)
    }
    return decoded(reads)
  }

  /// The Cloud host's repositories, as its page lists them, and what Add finds on GitHub and reads again when one is picked.
  private static func hostReads(now: Date) -> [(ReadAddress, [String: Any])] {
    let day: Int64 = 86_400_000
    let found: [(Int64, String, String, Bool, Int64?)] = [
      (11, "owner/website", "public", true, 2), (12, "owner/site-notes", "private", true, 0), (13, "example-org/site-docs", "public", false, 5),
      (14, "example-org/site-api", "private", false, 3), (15, "example-org/site-handbook", "internal", false, 21),
    ]
    var reads: [(ReadAddress, [String: Any])] = [
      (ReadAddress(macID: host, query: .repositories), ["version": 1, "generatedAt": ms(now), "truncated": false, "repositories": [
        ["workspaceID": "website", "fullName": "owner/website", "owner": "owner", "yours": true, "visibility": "public", "tasks": 2, "running": 0],
        ["workspaceID": "site-notes", "fullName": "owner/site-notes", "owner": "owner", "yours": true, "visibility": "private", "tasks": 3, "running": 0],
        ["workspaceID": "site-api", "fullName": "example-org/site-api", "owner": "example-org", "yours": false, "visibility": "private", "tasks": 1, "running": 1],
      ]]),
      (ReadAddress(macID: host, query: .repositorySearch(search: "")), ["version": 1, "generatedAt": ms(now), "truncated": false, "search": "",
                                                                        "repositories": found.map { id, name, visibility, yours, days in
                                                                          ["repositoryID": id, "fullName": name, "owner": String(name.split(separator: "/")[0]),
                                                                           "description": NSNull(), "visibility": visibility, "yours": yours,
                                                                           "workspaceID": id == 11 ? "website" : NSNull(),
                                                                           "pushedAt": days.map { ms(now) - $0 * day } ?? NSNull()] as [String: Any]
                                                                        }]),
    ]
    for (id, name, visibility, yours, _) in found {
      let owner = String(name.split(separator: "/")[0])
      let fork = visibility == "public" && !yours
      reads.append((ReadAddress(macID: host, query: .repositoryPreview(repositoryID: id)), [
        "version": 1, "generatedAt": ms(now), "repositoryID": id, "fullName": name, "owner": owner, "visibility": visibility, "yours": yours,
        "fork": fork ? "owner/\(name.split(separator: "/")[1])" : NSNull(), "forkRequired": fork, "workspaceID": id == 11 ? "website" : NSNull(),
      ]))
    }
    return reads
  }

  /// Tasks' Open group: open tasks idle for a day or more, with a real-length title, each with its page's read.
  static let openTasks: [(mac: UUID, workspace: String, title: String, line: String, hours: Int)] = [
    (studio, "engine", "Add Parquet stats to the storage reader", "Stopped after 2 of 3 steps", 26),
    (studio, "engine", "Migrate the storage plugin to the new reader and drop the legacy manifest cache", "Waiting for your follow-up", 72),
    (studio, "app", "Cache snapshot listings across readers", "Draft PR sample/app#58", 120),
    (studio, "engine", "Investigate slow catalog commits under load", "Idle since the last turn", 216),
    (studio, "docs", "Write the storage reader migration guide", "Idle since the last turn", 336),
    (studio, "app", "Tidy the retry budget settings page", "Open PR sample/app#152", 380),
    (studio, "app", "Add a dark mode toggle to the account page", "Idle since the last turn", 480),
    (studio, "app", "Profile the checkout page on slow networks", "Stopped", 552),
    (studio, "engine", "Split the webhook worker into its own module", "Failed", 720),
    (travel, "mobile", "Speed up the order list on older devices", "Waiting for your follow-up", 50),
    (travel, "engine", "Remove the legacy admin export", "Idle since the last turn", 150),
  ]

  private static func openTaskReads(now: Date) -> [(ReadAddress, [String: Any])] {
    let millis = ms(now)
    var reads: [(ReadAddress, [String: Any])] = []
    var pages: [UUID: [[String: Any]]] = [:]
    for (index, task) in openTasks.enumerated() {
      let taskID = id(200 + index)
      let at = millis - Int64(task.hours) * 3_600_000
      let agent = index % 2 == 0 ? "Claude" : "Codex"
      pages[task.mac, default: []].append(["workspaceID": task.workspace, "taskID": taskID, "title": task.title, "repository": "sample/\(task.workspace)",
                                           "agent": agent, "line": task.line, "at": at])
      reads.append((ReadAddress(macID: task.mac, query: .task(workspaceID: task.workspace, taskID: taskID)), [
        "version": 1, "generatedAt": millis, "workspaceID": task.workspace, "taskID": taskID, "title": task.title, "repository": "sample/\(task.workspace)",
        "agent": agent, "state": "OPEN", "taskVersion": 3, "interactive": true, "followUpAvailability": "available", "updatedAt": at,
        "originalRequest": ["turnID": id(300 + index), "text": task.title, "truncated": false], "currentTurn": NSNull(), "latestResult": NSNull(),
        "queuedInputs": [], "queueTruncated": false, "subagents": [], "subagentsTruncated": false, "decisions": [], "decisionsUnavailable": false, "truncated": false,
      ]))
    }
    for (mac, tasks) in pages {
      reads.append((ReadAddress(macID: mac, query: .openTasks(page: 1, pageSize: 20, search: nil)), [
        "version": 1, "generatedAt": millis, "truncated": false, "page": 1, "pageSize": 20, "search": NSNull(), "tasks": tasks, "total": tasks.count, "hasNext": false,
      ]))
    }
    return reads
  }

  private static func decoded(_ reads: [(ReadAddress, [String: Any])]) -> [(ReadAddress, ReadData)] {
    reads.compactMap { address, value in
      guard let data = try? JSONSerialization.data(withJSONObject: value), let decoded = try? ReadData.decode(data, query: address.query) else {
        assertionFailure("Sample read \(address.query) does not decode")
        return nil
      }
      return (address, decoded)
    }
  }

  private static func reference(kind: String, taskID: String) -> [String: Any] {
    let task = tasks.first { $0.id == taskID }
    return ["kind": kind, "workspaceID": task?.workspace ?? "app", "hostingAccountID": NSNull(), "hostingRepositoryID": NSNull(), "taskID": taskID,
            "workItemID": NSNull(), "number": NSNull(), "title": task?.title ?? "", "state": NSNull()]
  }

  /// The design's sample step logs, oldest first; the newest runs while its task does.
  private static let activity: [Int: [(kind: String, target: String, minutes: Int)]] = [
    1: [("read", "src/webhooks/deliver.ts", 13), ("read", "src/webhooks/retry.ts", 12), ("search", "idempotencyKey in src/", 11), ("edit", "src/webhooks/retry.ts", 9),
        ("edit", "test/webhooks/retry.test.ts", 6), ("run", "npm test -- webhooks", 0)],
    2: [("read", "package.json", 4), ("search", "date-kit imports", 3), ("run", "npm install date-kit@4.2.0", 0)],
    3: [("read", "docs/v2/webhooks.md", 8), ("read", "docs/v3/webhooks.md", 7)],
    6: [("read", "ios/Orders/OrderListView.swift", 38), ("read", "ios/Orders/OrderStore.swift", 35), ("edit", "ios/Orders/OrderListCache.swift", 24),
        ("run", "xcodebuild test -scheme Orders", 12), ("edit", "ios/OrdersTests/OrderListCacheTests.swift", 0)],
  ]

  private static func taskDetail(_ task: SampleTask, now: Date) -> [String: Any] {
    let millis = ms(now)
    let turn = id(Int(task.id.suffix(2))! + 60)
    let open = task.status != .completed
    var detail: [String: Any] = [
      "version": 1, "generatedAt": millis, "workspaceID": task.workspace, "taskID": task.id, "title": task.title, "repository": task.repo, "agent": task.agent,
      "state": open ? "OPEN" : "COMPLETED", "taskVersion": 1, "interactive": true, "followUpAvailability": open ? "running" : "terminal", "updatedAt": millis,
      "originalRequest": ["turnID": id(Int(task.id.suffix(2))! + 80), "text": task.request, "truncated": false],
      "currentTurn": NSNull(), "latestResult": NSNull(), "queuedInputs": [], "queueTruncated": false, "subagents": [], "subagentsTruncated": false,
      "decisions": [], "decisionsUnavailable": false, "truncated": false,
    ]
    if open {
      let steps = (activity[Int(task.id.suffix(2))!] ?? []).reversed().enumerated().map { index, step in
        ["kind": step.kind, "target": step.target, "state": index == 0 ? "running" : "done", "at": millis - Int64(step.minutes * 60000)] as [String: Any]
      }
      detail["currentTurn"] = ["turnID": turn, "state": "RUNNING", "createdAt": millis - Int64(task.minutes * 60000), "startedAt": millis - Int64(task.minutes * 60000),
                               "elapsedMilliseconds": Int64(task.minutes * 60000), "cancellationRequested": false, "request": NSNull(),
                               "plan": [["text": task.line, "state": "IN_PROGRESS"]], "planTruncated": false, "subagents": NSNull(), "subagentsTruncated": false,
                               "activity": steps, "activityCount": steps.count + (task.id == id(1) ? 9 : 0)]
    }
    if task.id == id(2) {
      detail["decisions"] = [["decisionID": id(21), "taskID": task.id, "turnID": turn, "kind": "approval", "title": "Run a command", "detail": "",
                              "requestedPermissions": ["command"], "scope": ["operation": "network-access", "hosts": ["registry.npmjs.org"], "repository": "sample/engine · codex/date-kit-4-2"],
                              "sandboxed": true, "command": "npm install date-kit@4.2.0 --save-exact", "availableDecisions": ["allowOnce", "deny"],
                              "sourceDeadline": millis + 252_000, "questions": []]]
    }
    if task.id == id(3) {
      detail["decisions"] = [["decisionID": id(22), "taskID": task.id, "turnID": turn, "kind": "question", "title": "Question", "detail": "",
                              "requestedPermissions": ["AskUserQuestion"], "scope": NSNull(), "sandboxed": true, "command": NSNull(), "availableDecisions": ["allowOnce", "deny"],
                              "sourceDeadline": millis + 285_000,
                              "questions": [["id": id(23), "text": "Which versions should the migration guide cover?", "header": "Versions", "multiSelect": false, "required": true,
                                             "options": [["label": "Only v3", "description": ""], ["label": "v2 and v3", "description": ""]]]]]]
    }
    if task.id == id(4) {
      detail["latestResult"] = result(turn: turn, at: at(8, 53, now: now), now: now, text: """
                                      Fixed: the test now uses a frozen clock
                                      The test read the real clock, so runs crossing midnight UTC compared two different days.
                                      DatePicker now reads “today” from an injected clock. A new test covers the day boundary.
                                      Committed on codex/date-picker-clock. Not pushed.
                                      """, checks: (3, 0, 3), lines: (42, 11), commits: 1, turns: 2, pullRequest: ("sample/app", 148, "Freeze the clock in the date picker test"), shortened: true,
                                      summary: "The date picker test now uses a frozen clock; committed, not pushed.",
                                      suggestions: ["Update the PR description with the final numbers", "Push the branch", "Leave it as is"])
    }
    if task.id == id(5) {
      detail["latestResult"] = result(turn: turn, at: at(7, 40, now: now), now: now, text: """
      Rebuild is 38% faster with identical output
      Batching the term writes removed most of the time spent in fsync.
      Output matches the old index byte for byte on the benchmark corpus.
      """, checks: (5, 0, 5), lines: (120, 64), commits: nil, turns: 1)
    }
    return detail
  }

  private static func result(turn: String, at: Date, now: Date, text: String, checks: (Int, Int, Int), lines: (Int, Int), commits: Int?, turns: Int,
                             pullRequest: (String, Int, String)? = nil, shortened: Bool = false, summary: String? = nil, suggestions: [String]? = nil) -> [String: Any]
  {
    var result: [String: Any] = [
      "turnID": turn, "text": text, "readyForDelivery": true, "updatedAt": ms(at), "expiresAt": ms(now) + 7 * 86_400_000, "truncated": shortened,
      "checks": ["passed": checks.0, "failed": checks.1, "total": checks.2], "lines": ["added": lines.0, "removed": lines.1], "commits": commits ?? NSNull(),
      "pullRequest": pullRequest.map { ["repository": $0.0, "number": $0.1, "title": $0.2] } ?? NSNull(), "turns": turns, "findings": NSNull(),
    ]
    // Absent, as from a Mac that doesn't send them yet, unless given.
    result["summary"] = summary
    result["suggestions"] = suggestions
    return result
  }

  static func day(_ date: Date) -> String {
    let format = DateFormatter()
    format.calendar = Calendar(identifier: .gregorian)
    format.locale = Locale(identifier: "en_US_POSIX")
    format.dateFormat = "yyyy-MM-dd"
    return format.string(from: date)
  }

  struct Chat {
    let id: String
    let mac: UUID
    let title: String
    let at: Date
    let messages: [(user: Bool, text: String, task: String?)]
  }

  static func chats(now: Date) -> [Chat] {
    [
      Chat(id: id(101), mac: studio, title: "Webhook retries", at: at(9, 32, now: now), messages: [
        (true, "What’s left on the webhook retry work?", nil),
        (false, "Claude is running the webhook tests on Studio Mac. The backoff change is committed; the test run is the last step.", id(1)),
      ]),
      Chat(id: id(102), mac: travel, title: "Date library upgrade", at: at(9, 18, now: now), messages: [
        (true, "Upgrade date-kit in sample/engine to 4.2 and keep the old rounding.", nil),
        (false, "Started on Travel Mac. Codex will pin date-kit 4.2.0 and keep half-even rounding.", id(2)),
      ]),
      Chat(id: id(103), mac: studio, title: "v3 migration guide", at: at(9, 5, now: now), messages: [
        (true, "Start the v3 migration guide for sample/docs.", nil),
        (false, "Started. Claude will draft it with before-and-after examples.", id(3)),
      ]),
      Chat(id: id(104), mac: travel, title: "Flaky date picker", at: at(16, 10, daysAgo: 1, now: now), messages: [
        (true, "Why does the date picker test fail at midnight?", nil),
        (false, "It read the real clock. Codex fixed it with an injected clock.", id(4)),
      ]),
      Chat(id: id(105), mac: studio, title: "Search index speed", at: at(15, 0, daysAgo: 1, now: now), messages: [
        (true, "Can the search index rebuild get faster?", nil),
        (false, "", id(5)),
      ]),
      Chat(id: id(106), mac: studio, title: "Release notes for 2.8", at: at(11, 0, daysAgo: 4, now: now), messages: [
        (true, "Draft release notes for 2.8 from the merged PRs.", nil),
        (false, "Here’s a draft grouped by Features, Fixes and Docs. 14 PRs are included.", nil),
      ]),
    ]
  }
}

// MARK: - Work: the design's pull requests, watched repositories, Circles and Recent visits.

extension SampleData {
  static let repositories: [WatchedRepository] = [
    repository("app", studio), repository("docs", studio), repository("engine", studio), repository("engine", travel), repository("mobile", travel, gitLab: true),
  ] + (hostSample ? [hosted("website", "owner/website"), hosted("site-notes", "owner/site-notes"), hosted("site-api", "example-org/site-api")] : [])

  private static func hosted(_ id: String, _ name: String) -> WatchedRepository {
    WatchedRepository(id: id, macID: host, name: name, provider: "GITHUB", accountLabel: "github.com · alex", serverHost: "github.com")
  }

  static let circles: [CircleSummary] = [
    circle("payments", studio, "Payments", ["sam", "riley"], ["sample/app", "sample/engine"]),
    circle("docs", studio, "Docs", ["jules"], []),
    circle("mobile", travel, "Mobile", ["jules", "riley"], ["sample/mobile"], gitLab: true),
  ]

  static func pullRequests(now: Date) -> [PullRequestSummary] {
    #if DEBUG
      if TalkFixture.state != nil {
        return TalkFixture.pullRequests(now: now)
      }
    #endif
    func pr(_ number: Int, _ mac: UUID, _ repo: String, _ title: String, by author: String, asked: Bool = false, state: PullRequestState = .open, draft: Bool = false,
            checks: (Int, Int, Int), comments: Int, at: Date, head: String) -> PullRequestSummary
    {
      let gitLab = repo == "mobile"
      return PullRequestSummary(id: String(number), macID: mac, workspaceID: repo, repository: "sample/\(repo)", hostingAccountID: "1",
                                provider: gitLab ? "GITLAB" : "GITHUB", serverHost: gitLab ? "gitlab.com" : "github.com", number: number, title: title, author: author,
                                reviewRequester: asked ? author : nil, requestedReviewers: asked ? ["alex"] : [], reviewRequested: asked, isMine: author == "alex", isWatched: true,
                                state: state, summary: "", checksSummary: "", headSHA: fullHead(head), updatedAt: at,
                                expiresAt: state == .open ? nil : now.addingTimeInterval(30 * 86400), draft: draft,
                                checks: CheckCounts(passed: checks.0, failed: checks.1, pending: checks.2), comments: comments,
                                labels: pullFacts[number]?.labels, reviewDecision: [142: "CHANGES_REQUESTED", 145: "APPROVED", 88: "APPROVED"][number])
    }
    let minutes = { (value: Double) in now.addingTimeInterval(-value * 60) }
    return [
      pr(142, studio, "app", "Cache tax rates per region so the cart stops calling the rates service on every update", by: "riley", asked: true,
         checks: (11, 0, 1), comments: 4, at: minutes(25), head: "4e1c9a2"),
      pr(88, travel, "engine", "Add idempotency keys to refunds", by: "sam", asked: true, checks: (9, 0, 0), comments: 1, at: minutes(40), head: "5c2a7e1"),
      pr(145, studio, "app", "Show the order number on the receipt page", by: "alex", checks: (12, 0, 0), comments: 2, at: minutes(8), head: "9b77d03"),
      pr(91, travel, "engine", "Bump date-kit to 4.2.0", by: "alex", draft: true, checks: (0, 0, 3), comments: 0, at: minutes(3), head: "e02d4b1"),
      pr(57, travel, "mobile", "Retry uploads on flaky networks", by: "jules", checks: (6, 0, 1), comments: 3, at: minutes(120), head: "77e0d4a"),
      pr(147, studio, "app", "Retry failed webhook deliveries with exponential backoff and keep the idempotency key on every attempt", by: "alex",
         checks: (9, 0, 3), comments: 2, at: minutes(14), head: "c47d1e2"),
      pr(61, travel, "mobile", "Cache the order list for offline use and expire entries after 24 hours", by: "alex", checks: (7, 1, 0), comments: 0,
         at: minutes(41), head: "6a1c3f0"),
      pr(150, studio, "docs", "Document the v3 webhooks", by: "sam", checks: (4, 1, 0), comments: 0, at: minutes(180), head: "0f6b2c9"),
      pr(139, studio, "app", "Fix rounding in refund totals", by: "alex", state: .merged, checks: (12, 0, 0), comments: 1, at: at(16, 0, daysAgo: 1, now: now), head: "d41e8b2"),
      pr(133, studio, "app", "Try a CSS-only cart drawer", by: "alex", state: .closed, checks: (10, 2, 0), comments: 5, at: at(11, 0, daysAgo: 4, now: now), head: "3b9f0e7"),
    ]
  }

  /// Recent visits, oldest first: what this iPhone opened and did.
  static func recent(now: Date) -> [(number: Int, at: Date, action: RecentAction?)] {
    [(133, at(10, 0, daysAgo: 4, now: now), .closed), (88, at(18, 20, daysAgo: 1, now: now), nil),
     (139, at(8, 12, now: now), .merged), (142, at(9, 31, now: now), nil)]
  }

  private static func repository(_ id: String, _ mac: UUID, gitLab: Bool = false) -> WatchedRepository {
    WatchedRepository(id: id, macID: mac, name: "sample/\(id)", provider: gitLab ? "GITLAB" : "GITHUB", accountLabel: gitLab ? "gitlab.com · alex" : "github.com · alex",
                      serverHost: gitLab ? "gitlab.com" : "github.com")
  }

  private static func circle(_ id: String, _ mac: UUID, _ name: String, _ people: [String], _ repositories: Set<String>, gitLab: Bool = false) -> CircleSummary {
    CircleSummary(id: id, macID: mac, name: name, hostingAccountID: "1", provider: gitLab ? "GITLAB" : "GITHUB", serverHost: gitLab ? "gitlab.com" : "github.com",
                  accountLabel: gitLab ? "gitlab.com" : "github.com", members: people, repositoryNames: repositories)
  }
}

// MARK: - Pull request detail: description, checks, files, a diff, the timeline and commits, from the design.

extension SampleData {
  /// The design's short hashes, made full-length as hosts report them.
  static func fullHead(_ short: String) -> String {
    short + String(repeating: "0", count: 40 - short.count)
  }

  private static let checkNames = ["build", "typecheck", "unit-tests", "lint", "integration-tests", "e2e", "security-scan", "bundle-size", "docs", "coverage", "license", "deploy-preview"]

  /// A review bot's summary, as such bots write them: hidden state in comments, folded sections, tables with code, a badge
  /// image and small print.
  private static let botSummary = """
  <!-- This is an auto-generated comment: summarize by review-bot -->
  > [!NOTE]
  > ## Reviews paused
  >
  > This branch changed several times in a row, so automatic reviews are paused. Comment `@review-bot resume` to start them
  > again, or `@review-bot review` for one review now.

  <!-- walkthrough_start -->

  <details>
  <summary>📝 Walkthrough</summary>

  ## Walkthrough

  The cart now caches tax rates per region for 10 minutes and drops a region's entry when its rates change in admin. \
  Writes check the region code before saving.

  ## Changes

  | Cohort / File(s) | Summary |
  |---|---|
  | **Rate cache** <br> `src/tax/cache.ts`, `src/tax/rates.ts` | Adds `RateCache`, keyed by region code, with a 10 minute expiry and `invalidateRegion()`. |
  | **Tests** <br> `test/tax/cache.test.ts` | Covers expiry, invalidation and a missing region. |

  </details>

  <!-- walkthrough_end -->

  <details>
  <summary>🚥 Pre-merge checks | ✅ 2</summary>

  | Check name | Status | Explanation |
  | :--: | :-- | :-- |
  | Title check | ✅ Passed | The title names the change. |
  | Description check | ✅ Passed | The description says what changed and why. |

  </details>

  <img src="https://example.com/review-bot/badge.svg" alt="Review status" width="16"> Review completed for `4e1c9a2`.

  ---

  <sub>Comment `@review-bot help` for the list of commands.</sub>

  <!-- internal state start -->
  <!-- c2FtcGxlIHN0YXRlIHRoYXQgdGhlIGJvdCBrZWVwcyBmb3IgaXRzZWxm -->
  <!-- internal state end -->
  """

  private static let bodies = [
    142: "Tax rates are fetched on every cart update. This caches them per region for 10 minutes and drops a region’s entry when its rates are edited in admin.",
    145: "Shows the order number at the top of the receipt page and in the page title, so support can find orders from a screenshot.",
    88: """
    ### Purpose

    Refund requests now carry an **idempotency key**, so a retried request never refunds twice. See [the refunds guide](https://example.com/refunds).

    <!-- Describe how you tested it -->
    ### Changes

    - Store the key with each refund
    - Return the first result for a repeated key
      - Keys expire after 24 hours

    ### Tests

    - [x] Unit tests for repeated keys
    - [ ] Load test on staging

    ```kotlin
    refunds.create(order, key = request.idempotencyKey)
    ```
    """,
  ]

  private static let pullFacts: [Int: (base: String, head: String, commits: Int, lines: (Int, Int), approvals: Int, labels: [String])] = [
    142: ("main", "riley/tax-rate-cache", 3, (163, 8), 0, ["performance"]), 88: ("main", "sam/refund-idempotency", 2, (74, 12), 1, ["payments"]),
    145: ("main", "alex/receipt-order-number", 2, (48, 6), 1, []), 91: ("main", "codex/date-kit-4-2", 1, (9, 9), 0, []),
    57: ("main", "jules/upload-retry", 3, (96, 21), 1, ["network"]), 150: ("main", "sam/v3-webhooks", 1, (120, 3), 0, ["docs"]),
    61: ("main", "codex/order-list-cache", 2, (180, 12), 0, []), 147: ("main", "claude/webhook-retry", 4, (212, 37), 0, []),
    139: ("main", "alex/refund-rounding", 1, (9, 4), 1, []), 133: ("main", "alex/css-drawer", 3, (140, 62), 0, []),
  ]

  static func files(_ number: Int, repo: String) -> [(path: String, additions: Int, deletions: Int)] {
    switch number {
    case 142: [("src/tax/cache.ts", 84, 0), ("src/tax/rates.ts", 12, 7), ("src/admin/regions/save.ts", 6, 1), ("test/tax/cache.test.ts", 61, 0)]
    case 145: [("src/receipt/Header.tsx", 31, 4), ("src/receipt/strings.ts", 3, 0), ("test/receipt/Header.test.tsx", 14, 2)]
    case 61: [("ios/Orders/OrderListCache.swift", 120, 0), ("ios/OrdersTests/OrderListCacheTests.swift", 58, 0), ("ios/Orders/OrderList.swift", 2, 12)]
    default: [("src/\(repo)/index.ts", 7, 4), ("test/index.test.ts", 3, 2)]
    }
  }

  static let patches = [
    "src/tax/rates.ts": """
    @@ -12,9 +12,14 @@
     export async function ratesFor(region: Region) {
    -  const rates = await fetchRates(region.code)
    -  return rates.filter(r => r.active)
    +  const cached = taxRateCache.get(region.code)
    +  if (cached) return cached
    +
    +  const rates = (await fetchRates(region.code)).filter(r => r.active)
    +  taxRateCache.set(region.code, rates)
    +  return rates
     }
    """,
    "src/tax/cache.ts": """
    @@ -0,0 +1,9 @@
    +const TTL = Number(process.env.TAX_CACHE_TTL ?? 600_000)
    +
    +export class TaxRateCache {
    +  private entries = new Map<string, Entry>()
    +  get(region: string) {
    +    const e = this.entries.get(region)
    +    return e && e.at + TTL > Date.now() ? e.rates : undefined
    +  }
    +}
    """,
    "src/receipt/Header.tsx": """
    @@ -20,4 +20,6 @@
       return (
         <header>
    +      <p className="order-number">Order {order.number}</p>
    +      <CopyButton value={order.number} label="Copy order number" />
         </header>
    """,
  ]

  /// A sample permalink's lines: the added lines of its file's sample diff.
  static func codeLines(_ url: URL) -> [String]? {
    guard let path = patches.keys.first(where: { url.path().hasSuffix($0) }), let patch = patches[path], let range = PermalinkSnippet.range(url) else { return nil }
    let lines = patch.split(separator: "\n").filter { $0.hasPrefix("+") }.map { String($0.dropFirst()) }
    return PermalinkSnippet.cut(lines.joined(separator: "\n"), range: range)
  }

  /// Oldest first, as the review picker lists them.
  static func commits(_ number: Int, now: Date) -> [HostingCommit] {
    let ago = { (minutes: Double) in now.addingTimeInterval(-minutes * 60) }
    switch number {
    case 142:
      return [("b21f0c3", "Add TaxRateCache keyed by region", 120.0), ("c90a7e4", "Read tax rates through the cache", 60), ("4e1c9a2", "Invalidate a region when admin saves its rates", 31)]
        .map { HostingCommit(sha: fullHead($0.0), title: $0.1, author: "riley", at: ago($0.2)) }
    case 145:
      return [("5a1e9d0", "Show the order number in the receipt header", 60.0), ("9b77d03", "Add a copy button with an accessible label", 20)]
        .map { HostingCommit(sha: fullHead($0.0), title: $0.1, author: "alex", at: ago($0.2)) }
    default:
      guard let pull = pullRequests(now: now).first(where: { $0.number == number }) else { return [] }
      let titles = ["Initial change", "Add tests", "Address review comments"]
      let count = pullFacts[number]?.commits ?? 1
      return (0 ..< count).map { index in
        HostingCommit(sha: index == count - 1 ? pull.headSHA : fullHead(String(format: "%07x", 0x1000 + number * 97 + index)), title: titles[index % 3],
                      author: pull.author, at: ago(Double(count - index) * 60))
      }
    }
  }

  /// Failed, then running, then passed checks, timed like the design's.
  private static func sampleChecks(_ counts: CheckCounts?, generated: Int64) -> [ReadCheck] {
    guard let counts else { return [] }
    var runs: [(status: String, conclusion: String?, minutes: Double)] = []
    runs += Array(repeating: ("completed", "failure", 2.2), count: counts.failed)
    runs += Array(repeating: ("in_progress", nil, 3.0), count: counts.pending)
    for index in 0 ..< counts.passed {
      let minutes = 1 + Double(index % 4) + Double(10 + index * 7 % 50) / 60
      runs.append(("completed", "success", minutes))
    }
    var checks: [ReadCheck] = []
    for (index, run) in runs.enumerated() {
      let started = generated - Int64(run.minutes * 60000)
      checks.append(ReadCheck(id: Int64(index + 1), name: checkNames[index % checkNames.count], status: run.status, conclusion: run.conclusion,
                              startedAt: started, completedAt: run.status == "completed" ? generated : nil))
    }
    return checks
  }

  /// A sample check's job: four steps, the last one the check's own state, and the end of a test run's log.
  static func job(_ check: ReadCheck) -> HostingJob {
    let end = check.completedAt.map { Date(milliseconds: $0) } ?? .now
    let names = ["Set up job", "Check out code", "Install dependencies", "Run \(check.name)"]
    let steps = names.indices.map { index in
      let last = index == names.count - 1
      return HostingCheck(name: names[index], status: last ? check.status ?? "completed" : "completed", conclusion: last ? check.conclusion : "success",
                          startedAt: end.addingTimeInterval(Double(index - names.count) * 20), completedAt: last && check.completedAt == nil ? nil
                            : end.addingTimeInterval(Double(index + 1 - names.count) * 20))
    }
    let failed = check.conclusion == "failure"
    let log = failed
      ? "FAIL test/tax/cache.test.ts\n  ✕ drops a region's entry when its rates are saved (12 ms)\n\n    Expected: undefined\n    Received: 0.0825\n\nTests: 1 failed, 41 passed, 42 total\nError: Process completed with exit code 1."
      : "PASS test/tax/cache.test.ts\nPASS test/tax/rates.test.ts\n\nTests: 42 passed, 42 total\nTime: 3.1 s"
    return HostingJob(steps: steps, log: check.completedAt == nil ? "Running \(check.name)…" : log)
  }

  /// The pull requests Home's sample cards are about, so a card's Description opens: one long, one short, one with none.
  static func homePullRequestReads(now: Date) -> [(ReadAddress, ReadData)] {
    let generated = ms(now)
    let long = """
    ## Why

    Two integration tests read every manifest of a large table through the old reader and time out after 60 s. The new snapshot reader \
    lists manifests once per snapshot and reads them in parallel.

    ## What changed

    - Read manifests through `SnapshotReader`, eight at a time
    - Cap the pool with `storage.reader.threads`
    - Keep the old reader behind `storage.reader.legacy` for one release
    - A metric for manifests read and for reads that waited on the pool

    ```
    storage.reader.threads = 8
    storage.reader.legacy = false
    ```

    ## How I tested

    - [x] Unit tests for the pool's limit
    - [x] `ManifestReaderIT` against a table with 40,000 manifests

    ## Open questions

    Should the limit follow the number of cores, or stay a fixed setting that an operator can raise?
    """
    let pulls: [(number: Int, title: String, author: String, body: String, head: String, commits: Int, lines: (Int, Int), checks: CheckCounts)] = [
      (52, "Read manifests through the new snapshot reader", "yuki", long, "snapshot-reader", 3, (420, 30), CheckCounts(passed: 7, failed: 2, pending: 0)),
      (41, "Parallelize manifest reads in storage plugins", "riley", "Reads each plugin's manifests in parallel, up to `storage.reader.threads` at once.", "parallel-manifests",
       2, (96, 12), CheckCounts(passed: 9, failed: 0, pending: 0)),
      (618, "Cache snapshot listings across readers", "riley", "", "snapshot-cache", 47, (18420, 9311), CheckCounts(passed: 21, failed: 0, pending: 3)),
    ]
    return [studio, travel].flatMap { mac in
      reviewedPullRequestReads(mac: mac, generated: generated) + phonePullRequestReads(mac: mac, generated: generated) + pulls.map { pull in
        let detail = ReadPullRequestDetail(
          version: 1, generatedAt: generated, workspaceID: "app", hostingAccountID: 1, hostingRepositoryID: 1, provider: "GITHUB", serverHost: "github.com",
          id: Int64(pull.number), number: pull.number, title: pull.title, author: pull.author, state: "open", draft: false, body: pull.body, expectedHead: nil,
          requestedReviewers: [], requestedReviewersComplete: true, viewerCanWrite: true, validatedAt: generated, permissionsValidatedAt: generated,
          checksValidatedAt: generated, checks: sampleChecks(pull.checks, generated: generated), checksComplete: true, stale: false, truncated: false, headRef: pull.head,
          baseRef: "main", linkedTask: nil, privateReview: nil, linksComplete: true, cardExpiresAt: nil,
          facts: HostingPullRequestFacts(commits: pull.commits, additions: pull.lines.0, deletions: pull.lines.1)
        )
        return (ReadAddress(macID: mac, query: .pullRequest(workspaceID: "app", number: pull.number)), .pullRequest(detail))
      }
    }
  }

  /// The version of the review card's pull request its findings were checked against.
  static let reviewedHead = fullHead("c7d41e6")

  /// A pull request in a repository no sample Mac watches, on GitHub.com, where the sample is signed in.
  static let phonePull = (ref: "other/tools#78", title: "Cap the upload size")

  /// Its page, read as this iPhone reads one no Mac lists, for each sample Mac.
  private static func phonePullRequestReads(mac: UUID, generated: Int64) -> [(ReadAddress, ReadData)] {
    let workspaceID = "phone|GITHUB|github.com|other/tools"
    let detail = ReadPullRequestDetail(
      version: 1, generatedAt: generated, workspaceID: workspaceID, hostingAccountID: 0, hostingRepositoryID: 0, provider: "GITHUB", serverHost: "github.com",
      id: 78, number: 78, title: phonePull.title, author: "sam", state: "open", draft: false, body: "Refuses uploads over 2 GB before they start.",
      expectedHead: fullHead("a41f0c2"), requestedReviewers: ["alex"], requestedReviewersComplete: true, viewerCanWrite: true, validatedAt: generated,
      permissionsValidatedAt: generated, checksValidatedAt: generated, checks: sampleChecks(CheckCounts(passed: 4, failed: 0, pending: 0), generated: generated),
      checksComplete: true, stale: false, truncated: false, headRef: "upload-limit", baseRef: "main", linkedTask: nil, privateReview: nil, linksComplete: true,
      cardExpiresAt: nil, facts: HostingPullRequestFacts(commits: 1, additions: 18, deletions: 2)
    )
    return [(ReadAddress(macID: mac, query: .pullRequest(workspaceID: workspaceID, number: 78)), .pullRequest(detail))]
  }

  /// The review card's pull request with its changed files, so a finding's View in Changes opens its line: two files share a name.
  private static func reviewedPullRequestReads(mac: UUID, generated: Int64) -> [(ReadAddress, ReadData)] {
    let number = 612
    let head = reviewedHead
    // A hunk around `line`, whose last added line is `code` at that line.
    let hunk = { (line: Int, before: [String], code: String, after: String) in
      (["@@ -\(line - before.count),2 +\(line - before.count),\(before.count + 2) @@", " \(before[0])"] + before.dropFirst().map { "+\($0)" } + ["+\(code)", " \(after)"])
        .joined(separator: "\n")
    }
    // Long enough that line 212 is screens below the top.
    let delays = ["import time", "", "DEFAULT_DELAYS = {"] + (1 ... 60).map { "    \($0): \(Double($0) / 4)," }
    let changed = [
      ("plugin/catalog/commit.py", 24, 6, hunk(212, ["def release(lock):", "    if lock.expired():"], "        return", "    lock.release()")),
      ("plugin/storage/commit.py", 126, 11, hunk(100, delays, "}", "") + "\n"
        + hunk(212, ["for attempt in range(MAX_RETRIES):"], "    delay = base * 2 ** attempt", "    time.sleep(delay)")),
      ("plugin/storage/config.py", 9, 1, hunk(48, ["class RetryConfig:"], "    max_retries = 8", "    base_delay = 0.25")),
      ("plugin/storage/test_commit.py", 53, 0, hunk(90, ["def test_waits_for_the_lock(catalog):"], "    time.sleep(5)", "    assert catalog.committed()")),
    ]
    let detail = ReadPullRequestDetail(
      version: 1, generatedAt: generated, workspaceID: "app", hostingAccountID: 1, hostingRepositoryID: 1, provider: "GITHUB", serverHost: "github.com",
      id: Int64(number), number: number, title: "Retry catalog commits on lock contention", author: "riley", state: "open", draft: false,
      body: "Retries a commit while another writer holds the catalog lock. Uploads stay under [the upload cap](https://github.com/other/tools/pull/78/files).",
      expectedHead: head, requestedReviewers: [], requestedReviewersComplete: true,
      viewerCanWrite: true, validatedAt: generated, permissionsValidatedAt: generated, checksValidatedAt: generated,
      checks: sampleChecks(CheckCounts(passed: 12, failed: 0, pending: 0), generated: generated), checksComplete: true, stale: false, truncated: false,
      headRef: "retry-commits", baseRef: "main", linkedTask: nil, privateReview: nil, linksComplete: true, cardExpiresAt: nil,
      facts: HostingPullRequestFacts(commits: 2, additions: 212, deletions: 18)
    )
    let files = ReadPRFiles(version: 1, generatedAt: generated, workspaceID: "app", hostingAccountID: 1, hostingRepositoryID: 1, number: number, expectedHead: head,
                            validatedAt: generated, stale: false, page: 1, pageSize: 30,
                            files: changed.map { ReadPRFile(path: $0.0, status: "modified", additions: $0.1, deletions: $0.2, patchAvailable: true) },
                            hasNext: false, truncated: false)
    return [(ReadAddress(macID: mac, query: .pullRequest(workspaceID: "app", number: number)), .pullRequest(detail)),
            (ReadAddress(macID: mac, query: .pullRequestFiles(workspaceID: "app", number: number, expectedHead: head, page: 1, pageSize: 30)), .pullRequestFiles(files))]
      + changed.map { path, _, _, text in
        let patch = ReadPRPatch(version: 1, generatedAt: generated, workspaceID: "app", hostingAccountID: 1, hostingRepositoryID: 1, number: number, expectedHead: head,
                                validatedAt: generated, stale: false, path: path, patch: text, unavailableReason: nil, truncated: false)
        return (ReadAddress(macID: mac, query: .pullRequestPatch(workspaceID: "app", number: number, expectedHead: head, path: path)), .pullRequestPatch(patch))
      }
  }

  static func pullRequestReads(now: Date) -> [(ReadAddress, ReadData)] {
    let generated = ms(now)
    return pullRequests(now: now).flatMap { pull -> [(ReadAddress, ReadData)] in
      guard let fact = pullFacts[pull.number] else { return [] }
      let gitLab = pull.provider == "GITLAB"
      let checks = sampleChecks(pull.checks, generated: generated)
      var facts = HostingPullRequestFacts(commits: fact.commits, additions: fact.lines.0, deletions: fact.lines.1, approvals: fact.approvals, labels: fact.labels,
                                          url: "https://\(pull.serverHost)/\(pull.repository)/\(gitLab ? "-/merge_requests" : "pull")/\(pull.number)",
                                          merge: pull.repository == "sample/app" ? .queue : gitLab ? .automatic : .now, mergePending: pull.number == 57)
      facts.openedAt = now.addingTimeInterval(-Double(pull.number == 142 ? 172_800 : 3600))
      facts.association = "MEMBER"
      if pull.number == 142 {
        facts.reviewers = [HostingReviewer(login: "jules", state: "CHANGES_REQUESTED"), HostingReviewer(login: "sam", state: "COMMENTED")]
        facts.assignees = ["riley"]
        facts.milestone = "Spring release"
        facts.mergeState = "blocked"
        facts.reviewDecision = "CHANGES_REQUESTED"
        facts.linked = [HostingLink(number: 131, title: "Cart recalculates tax on every update", closed: false)]
      }
      let detail = ReadPullRequestDetail(
        version: 1, generatedAt: generated, workspaceID: pull.workspaceID, hostingAccountID: 1, hostingRepositoryID: 1, provider: pull.provider, serverHost: pull.serverHost,
        id: Int64(pull.number), number: pull.number, title: pull.title, author: pull.author, state: pull.state.rawValue, draft: pull.draft, body: bodies[pull.number] ?? "",
        expectedHead: pull.headSHA, requestedReviewers: pull.requestedReviewers, requestedReviewersComplete: true, viewerCanWrite: true, validatedAt: generated,
        permissionsValidatedAt: generated, checksValidatedAt: generated, checks: checks, checksComplete: true, stale: false, truncated: false,
        headRef: fact.head, baseRef: fact.base, linkedTask: nil, privateReview: nil, linksComplete: true, cardExpiresAt: pull.expiresAt.map(ms),
        facts: facts
      )
      let head = pull.headSHA
      // A line comment's hunk: the patch down to the line it is on.
      let hunk = { (lines: Int) in patches["src/tax/rates.ts"].map { $0.split(separator: "\n").prefix(lines).joined(separator: "\n") } }
      let event = { (id: Int, kind: String, who: String, minutes: Double, body: String, path: String?) in
        ReadPREvent(id: Int64(id), event: kind, actor: who, at: generated - Int64(minutes * 60000), body: path == nil ? body : "",
                    thread: path.map { ReadPRThread(path: $0, line: $0 == "src/tax/rates.ts" ? 16 : nil, side: nil, resolved: false, outdated: false,
                                                    comments: [ReadPRComment(id: nil, actor: who, at: nil, body: body, truncated: false)], truncated: false,
                                                    hunk: $0 == "src/tax/rates.ts" ? hunk(8) : nil, id: "sample-thread-\(id)", canResolve: true) },
                    truncated: false, subject: ["commented", "review_comment"].contains(kind) ? "sample-\(pull.number)-\(id)" : nil,
                    reactions: kind == "commented" ? [HostingReaction(content: "THUMBS_UP", count: 2, mine: false), HostingReaction(content: "ROCKET", count: 1, mine: true)] : [],
                    association: kind == "commented" ? "MEMBER" : nil)
      }
      var events = [event(1, "committed", pull.author, 120, String(fact.commits), nil)]
      switch pull.number {
      case 142:
        // A review with what was written on it, heading its resolved line comment.
        var review = event(5, "changes_requested", "jules", 39, "A couple of small things before this lands.", nil)
        review.subject = "sample-review-142"
        review.review = "sample-review-142"
        let nit = ReadPREvent(id: 6, event: "review_comment", actor: "jules", at: generated - 39 * 60000, body: "",
                              thread: ReadPRThread(path: "src/tax/rates.ts", line: 14, side: "RIGHT", resolved: true, outdated: false,
                                                   comments: [ReadPRComment(id: nil, actor: "jules", at: nil, body: "Nit: `hit` reads shorter here.\n\n```suggestion\n  const hit = taxRateCache.get(region.code)\n  if (hit) return hit\n```", truncated: false),
                                                              ReadPRComment(id: nil, actor: "riley", at: nil, body: "Done.", truncated: false)],
                                                   truncated: false, hunk: hunk(6), id: "sample-thread-6", canResolve: true, originalStartLine: 13),
                              truncated: false, subject: "sample-142-6", reactions: [], review: "sample-review-142")
        var bot = event(7, "commented", "review-bot", 44, botSummary, nil)
        bot.association = "NONE"
        bot.bot = true
        // An open thread with four replies, which folds its middle ones, and one on code the change has since moved.
        let say = { (who: String, minutes: Double, body: String) in ReadPRComment(id: nil, actor: who, at: generated - Int64(minutes * 60000), body: body, truncated: false) }
        let long = ReadPREvent(id: 10, event: "review_comment", actor: "jules", at: generated - 39 * 60000, body: "",
                               thread: ReadPRThread(path: "src/tax/rates.ts", line: 19, side: "RIGHT", resolved: false, outdated: false,
                                                    comments: [say("jules", 39, "This retries the rates service forever when it is down. Can we give up after a few tries?"),
                                                               say("riley", 37, "Would 3 tries be enough, or should it follow the cart's timeout?"),
                                                               say("jules", 36, "Follow the timeout. 2 s is what the cart allows."),
                                                               say("riley", 34, "Then 3 tries with backoff fit inside 2 s. Pushing that."),
                                                               say("riley", 30, "Capped at 3 tries in 4e1c9a2.")],
                                                    truncated: false, hunk: hunk(12), id: "sample-thread-10", canResolve: true),
                               truncated: false, subject: "sample-142-10", reactions: [HostingReaction(content: "THUMBS_UP", count: 1, mine: false)], review: "sample-review-142")
        let moved = ReadPREvent(id: 11, event: "review_comment", actor: "jules", at: generated - 39 * 60000, body: "",
                                thread: ReadPRThread(path: "src/tax/rates.ts", line: nil, side: "RIGHT", resolved: false, outdated: true,
                                                     comments: [say("jules", 39, "Why a module-level cache here? Two carts would share it.")],
                                                     truncated: false, hunk: hunk(7), id: "sample-thread-11", canResolve: true, originalLine: 14),
                                truncated: false, subject: "sample-142-11", reactions: [], review: "sample-review-142")
        var embed = event(12, "commented", "riley", 26, """
        The fallback now uses the same expiry as the cache:
        https://github.com/sample/app/blob/4e1c9a2b7d3f5e6a8c9d0e1f2a3b4c5d6e7f8a9b/src/tax/cache.ts#L5-L8
        """, nil)
        embed.association = "MEMBER"
        events += [bot, event(2, "review_comment", "sam", 40, "Should inactive rates be cached too, for the admin view?", "src/tax/rates.ts"), review, nit, long, moved,
                   event(3, "commented", "riley", 31, "Yes — saving a region now calls `invalidateRegion()`, added in https://github.com/sample/app/commit/4e1c9a2b7d3f5e6a8c9d0e1f2a3b4c5d6e7f8a9b.", nil),
                   event(8, "commented", "jules", 28, """
                   Does this mean exactly one of the region or the default must be set?
                   If so, check it as https://github.com/sample/app/blob/4e1c9a2b7d3f5e6a8c9d0e1f2a3b4c5d6e7f8a9b/src/tax/rates.ts#L14 does, \
                   like https://github.com/other/lib/blob/9b77d03e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c/src/main/java/org/example/lib/RegionConfig.java#L40-L52.
                   Background: https://docs.example.com/guides/caching/regional-tax-rates/expiry-and-invalidation?version=4&section=regions
                   """, nil),
                   embed, event(4, "review_requested", "riley", 25, "", nil)]
      case 145: events += [event(2, "approved", "jules", 20, "", nil), event(3, "commented", "jules", 20, "Looks good. Nice catch on the page title.", nil)]
      case 88:
        // A big review: three line comments, folded to its line until tapped.
        var approval = event(2, "approved", "riley", 35, "Ship it once the retry path logs the key.", nil)
        approval.subject = "sample-review-88"
        approval.review = "sample-review-88"
        let notes = ["Log the idempotency key here.", "This retry should reuse the stored key.", "Nit: name this refundKey."].enumerated().map { index, text in
          var note = event(4 + index, "review_comment", "riley", 35, text, "src/refunds/refund.ts")
          note.review = "sample-review-88"
          return note
        }
        events += [approval] + notes + [event(3, "review_requested", "sam", 40, "", nil)]
      default: break
      }
      if pull.state == .merged || pull.state == .closed {
        events.append(event(9, pull.state == .merged ? "merged" : "closed", "alex", now.timeIntervalSince(pull.updatedAt) / 60, "", nil))
      }
      // Review threads beside the code: an open one with a reply, a resolved one, and one on code the diff no longer has.
      let say = { (who: String, minutes: Double, body: String) in ReadPRComment(id: nil, actor: who, at: generated - Int64(minutes * 60000), body: body, truncated: false) }
      let threads = pull.number != 142 ? [] : [
        ReadPRThread(path: "src/tax/rates.ts", line: 16, side: "RIGHT", resolved: false, outdated: false,
                     comments: [say("sam", 40, "Should inactive rates be cached too, for the admin view?"), say("riley", 33, "No — admin reads straight from the service.")],
                     truncated: false),
        ReadPRThread(path: "src/tax/rates.ts", line: 14, side: "RIGHT", resolved: true, outdated: false,
                     comments: [say("jules", 38, "Nit: this early return could share a line with the lookup."), say("riley", 34, "Done.")], truncated: false),
        ReadPRThread(path: "src/tax/rates.ts", line: nil, side: "RIGHT", resolved: false, outdated: true,
                     comments: [say("sam", 90, "This filtered the active rates twice.")], truncated: false),
      ]
      // PR 142 runs to a second page of both, so Load more and the full Files list show.
      let changed = files(pull.number, repo: String(pull.repository.dropFirst("sample/".count)))
      let paged = pull.number == 142
      let eventPages = paged ? [Array(events.dropLast()), [events.last!]] : [events]
      let filePages = paged ? [Array(changed.dropLast()), [changed.last!]] : [changed]
      var reads: [(ReadAddress, ReadData)] = [
        (ReadAddress(macID: pull.macID, query: .pullRequest(workspaceID: pull.workspaceID, number: pull.number)), .pullRequest(detail)),
      ]
      for (index, page) in eventPages.enumerated() {
        var discussion = ReadPRDiscussion(version: 1, generatedAt: generated, workspaceID: pull.workspaceID, hostingAccountID: 1, hostingRepositoryID: 1, number: pull.number,
                                          expectedHead: head, validatedAt: generated, stale: false, page: index + 1, pageSize: 20, events: page,
                                          hasNext: index + 1 < eventPages.count, truncated: false)
        discussion.threads = index == 0 ? threads : nil
        reads.append((ReadAddress(macID: pull.macID, query: .pullRequestDiscussion(workspaceID: pull.workspaceID, number: pull.number, expectedHead: head, page: index + 1, pageSize: 20)),
                      .pullRequestDiscussion(discussion)))
      }
      for (index, page) in filePages.enumerated() {
        let fileRead = ReadPRFiles(version: 1, generatedAt: generated, workspaceID: pull.workspaceID, hostingAccountID: 1, hostingRepositoryID: 1, number: pull.number,
                                   expectedHead: head, validatedAt: generated, stale: false, page: index + 1, pageSize: 30,
                                   files: page.map { ReadPRFile(path: $0.path, status: $0.deletions == 0 ? "added" : "modified", additions: $0.additions, deletions: $0.deletions, patchAvailable: true) },
                                   hasNext: index + 1 < filePages.count, truncated: false)
        reads.append((ReadAddress(macID: pull.macID, query: .pullRequestFiles(workspaceID: pull.workspaceID, number: pull.number, expectedHead: head, page: index + 1, pageSize: 30)),
                      .pullRequestFiles(fileRead)))
      }
      if pull.number == 142 {
        // A finished private review: four findings, one with a long title, a long path and a long line of code.
        let findings = [
          ("high", "Cached rates never expire when the TTL setting is missing, so a region keeps its old rates until the next deploy",
           "A missing `TAX_CACHE_TTL` reads as `NaN`, and `e.at + NaN > Date.now()` is false, so nothing is ever cached and every call reaches the service.",
           "src/tax/cache.ts", 7, "    return e && e.at + TTL > Date.now() ? e.rates : undefined"),
          ("medium", "The cache is keyed by region code only", "Two currencies in one region share an entry, so a cart can read rates for the other currency.",
           "src/tax/rates.ts", 15, "  const cached = taxRateCache.get(region.code)"),
          ("low", "Saving a region doesn't drop its cached rates", "An admin edit shows only after the entry expires.", "src/admin/regions/save.ts", 2, nil),
          ("low", "The test sleeps instead of moving the clock", "A fixed sleep slows the suite and still flakes under load; use fake timers.",
           "test/tax/cache.test.ts", 12, "    await new Promise(resolve => setTimeout(resolve, 600_000)) // wait for the cache entry to expire before reading again"),
        ].enumerated().map { index, finding in
          // The first waits in your review with a question answered; the third was posted, which resolves it on the Mac.
          ReadPRFinding(id: "finding-142-\(index + 1)", title: finding.1, body: finding.2, severity: finding.0, state: index == 2 ? "RESOLVED" : "OPEN",
                        validatedHead: head, outdated: false, path: finding.3, side: "RIGHT", startLine: finding.4, endLine: finding.4, truncated: false,
                        code: finding.5, revision: 1, version: 1, draft: index == 0 ? "included" : index == 2 ? "posted" : nil,
                        messages: index == 0 ? [ReadPRFindingMessage(mine: true, text: "Would failing fast here break the cart's retry?", at: generated - 300_000),
                                                ReadPRFindingMessage(mine: false, text: "No. The cart already retries the whole update, so a miss just reads the rates again.",
                                                                     at: generated - 240_000)] : nil)
        }
        let review = ReadPRReview(version: 1, generatedAt: generated, workspaceID: pull.workspaceID, hostingAccountID: 1, hostingRepositoryID: 1,
                                  number: pull.number, expectedHead: head, validatedAt: generated, stale: false, page: 1, pageSize: 20,
                                  review: ReadPRReviewSummary(id: "review-142", state: "OPEN", taskID: id(8), updatedAt: generated, observedHead: head,
                                                              active: false, runState: nil),
                                  findings: findings, hasNext: false, truncated: false)
        reads.append((ReadAddress(macID: pull.macID, query: .pullRequestReview(workspaceID: pull.workspaceID, number: pull.number, expectedHead: head, page: 1,
                                                                               pageSize: 20)), .pullRequestReview(review)))
      }
      if pull.number == 147 {
        // Its Reviewer finished with three findings still open.
        let findings = [("Cap the total backoff below the provider's 30 seconds", "const delay = Math.min(base * 2 ** attempt, limit)"),
                        ("Keep the idempotency key on the final retry", "headers: { ...headers, 'Idempotency-Key': undefined }"),
                        ("Log the delivery ID when giving up", nil)].enumerated().map { index, finding in
          ReadPRFinding(id: "finding-\(index + 1)", title: finding.0, body: finding.0 + ".", severity: index == 0 ? "high" : "medium", state: "OPEN",
                        validatedHead: head, outdated: false, path: "src/webhooks/retry.ts", side: "RIGHT", startLine: 31 + index * 9, endLine: 31 + index * 9,
                        truncated: false, code: finding.1)
        }
        let review = ReadPRReview(version: 1, generatedAt: generated, workspaceID: pull.workspaceID, hostingAccountID: 1, hostingRepositoryID: 1,
                                  number: pull.number, expectedHead: head, validatedAt: generated, stale: false, page: 1, pageSize: 20,
                                  review: ReadPRReviewSummary(id: "review-147", state: "OPEN", taskID: id(7), updatedAt: generated, observedHead: head,
                                                              active: false, runState: nil),
                                  findings: findings, hasNext: false, truncated: false)
        reads.append((ReadAddress(macID: pull.macID, query: .pullRequestReview(workspaceID: pull.workspaceID, number: pull.number, expectedHead: head, page: 1,
                                                                               pageSize: 20)), .pullRequestReview(review)))
      }
      for file in changed {
        let patch = ReadPRPatch(version: 1, generatedAt: generated, workspaceID: pull.workspaceID, hostingAccountID: 1, hostingRepositoryID: 1, number: pull.number,
                                expectedHead: head, validatedAt: generated, stale: false, path: file.path,
                                patch: patches[file.path] ?? "@@ -1,2 +1,3 @@\n context\n+added line\n-removed line", unavailableReason: nil, truncated: false)
        reads.append((ReadAddress(macID: pull.macID, query: .pullRequestPatch(workspaceID: pull.workspaceID, number: pull.number, expectedHead: head, path: file.path)), .pullRequestPatch(patch)))
      }
      return reads
    }
  }
}

// MARK: - Issues: the design's work items and their details.

extension SampleData {
  private struct Issue {
    let id: String
    let mac: UUID
    let workspace: String
    let source: ReadWorkItem.Source
    let ref: String
    let title: String
    let author: String
    let hours: Double
    let comments: Int
    let labels: [String]
    let body: String
    var closed = false
  }

  private static let issues = [
    Issue(id: "item-160", mac: studio, workspace: "app", source: .github, ref: "#160", title: "Show an estimated delivery date in the cart", author: "jules", hours: 48,
          comments: 3, labels: ["feature"],
          body: "Shoppers ask when an order arrives before they check out. Show “Arrives by …” under the cart total, based on the selected shipping method."),
    Issue(id: "item-31", mac: travel, workspace: "mobile", source: .gitlab, ref: "#31",
          title: "Crash when the order list is empty on first launch after a fresh install on older devices", author: "riley", hours: 5, comments: 6, labels: ["bug", "crash"],
          body: "Opening Orders before the first sync crashes on iOS 17 devices. The stack trace points at OrderListView.sections."),
    Issue(id: "item-219", mac: studio, workspace: "app", source: .jira, ref: "SHOP-219", title: "Localize the order confirmation email", author: "sam", hours: 96,
          comments: 1, labels: ["i18n"], body: "The confirmation email is English-only. Use the shopper’s storefront locale for the subject, body and currency."),
    Issue(id: "item-export", mac: travel, workspace: "engine", source: .local, ref: "Work item", title: "Remove the legacy admin export", author: "alex", hours: 168,
          comments: 0, labels: [], body: "The CSV export in admin has been unused since 2.6. Remove it and its tests."),
    Issue(id: "item-44", mac: studio, workspace: "docs", source: .github, ref: "#44", title: "Broken anchors in the API reference", author: "riley", hours: 100,
          comments: 2, labels: ["docs"], body: "Fixed by #148.", closed: true),
  ]

  /// What the design's ticket and issue link, from several repositories, and where their close rules stand.
  private static let links: [String: [ReadWorkItemLink]] = [
    "item-219": [
      ReadWorkItemLink(kind: .pullRequest, key: "sample/app#412", title: "Use the storefront locale in order emails", state: .merged, status: "Merged"),
      ReadWorkItemLink(kind: .pullRequest, key: "sample/engine#233", title: "Format currency by the shopper’s locale", state: .merged, status: "Merged"),
      ReadWorkItemLink(kind: .pullRequest, key: "sample/email-templates#18", title: "Spanish and German confirmation templates", state: .working,
                       status: "Checks running"),
      ReadWorkItemLink(kind: .task, key: "00000000-0000-0000-0000-000000000219", title: "Translate the remaining templates", state: .working, status: "Running"),
    ],
    "item-160": [ReadWorkItemLink(kind: .pullRequest, key: "sample/app#405", title: "Estimate delivery from the warehouse queue", state: .merged, status: "Merged")],
  ]
  private static let closings: [String: ReadWorkItemClosing] = [
    "item-219": ReadWorkItemClosing(mode: .ask, status: nil, comment: true, source: "SHOP-219", stage: .waiting,
                                    detail: "Waiting on sample/email-templates#18 and 1 task", dismissed: false),
    "item-160": ReadWorkItemClosing(mode: .ask, status: nil, comment: true, source: "#160", stage: .ready,
                                    detail: "Every linked pull request merged and the task finished", dismissed: false),
  ]

  static func workItems(now: Date) -> [WorkItemSummary] {
    issues.map { issue in
      let pulls = (links[issue.id] ?? []).filter { $0.kind == .pullRequest }
      return WorkItemSummary(id: issue.id, macID: issue.mac, title: issue.title, repository: "sample/\(issue.workspace)", summary: "", sourceLabel: issue.ref,
                             statusLabel: issue.closed ? "DONE" : "PLANNED", source: issue.source, ref: issue.source == .local ? nil : issue.ref,
                             author: issue.source == .local ? nil : issue.author, labels: issue.labels, comments: issue.comments, workspaceID: issue.workspace,
                             updatedAt: now.addingTimeInterval(-issue.hours * 3600), pullRequests: pulls.count, pullRequestsMerged: pulls.filter(\.isDone).count,
                             repositories: Set(pulls.map { $0.key.split(separator: "#").first ?? "" }).count,
                             asksToClose: closings[issue.id].map { $0.stage == .ready || $0.stage == .failed } ?? false)
    }
  }

  static func workItemReads(now: Date) -> [(ReadAddress, ReadData)] {
    let generated = ms(now)
    return issues.enumerated().map { index, issue in
      let source: WorkItemSource = switch issue.source {
      case .github, .gitlab: .issue(issueID: Int64(1000 + index), number: Int(issue.ref.dropFirst()) ?? 1, updatedAt: generated)
      case .jira: .jira(connectionID: "sample", cloudID: "sample", issueID: issue.ref, updatedAt: generated)
      case .local: .local
      }
      let label = switch issue.source {
      case .github: "GitHub issue \(issue.ref)"
      case .gitlab: "GitLab issue \(issue.ref)"
      case .jira: "Jira \(issue.ref)"
      case .local: "Work item"
      }
      let detail = ReadWorkItemDetail(
        version: 1, generatedAt: generated, workspaceID: issue.workspace, workItemID: issue.id, title: issue.title, kind: "DEVELOP",
        state: issue.closed ? "DONE" : "PLANNED", priority: "NORMAL", revision: 1, updatedAt: generated - Int64(issue.hours * 3_600_000),
        // A local item's words are its own context; a sourced one's are its issue or ticket's.
        acceptanceCriteria: issue.source == .local ? issue.body : "", completionRule: "ACCEPTED_RESULT", isEpic: false, source: source, sourceLabel: label,
        sourceTitle: issue.title, sourceBody: issue.source == .local ? "" : issue.body, sourceTruncated: false,
        author: issue.source == .local ? nil : issue.author, labels: issue.labels, startAvailability: issue.closed ? .terminal : .available, taskLinks: [], pullRequestLinks: [], contextLinks: [],
        epicID: nil, blockedBy: [], truncated: false, links: links[issue.id] ?? [], closing: closings[issue.id]
      )
      return (ReadAddress(macID: issue.mac, query: .workItem(workspaceID: issue.workspace, workItemID: issue.id)), .workItem(detail))
    } + [(ReadAddress(macID: studio, query: .workLinkCandidates(search: "")), .workLinkCandidates(ReadWorkLinkCandidates(
      version: 1, generatedAt: generated, search: "", candidates: [
        ReadWorkItemLink(kind: .pullRequest, key: "sample/email-templates#21", title: "Spanish and German refund templates", state: .working, status: "Open"),
        ReadWorkItemLink(kind: .pullRequest, key: "sample/mobile#44", title: "Read the locale from the storefront session", state: .working, status: "Draft"),
        ReadWorkItemLink(kind: .pullRequest, key: "sample/engine#229", title: "Send order emails through the queue", state: .merged, status: "Merged"),
        ReadWorkItemLink(kind: .task, key: "00000000-0000-0000-0000-000000000221", title: "Check the receipts for missing strings", state: .ended, status: "Finished"),
      ], truncated: false
    )))] + [studio, travel].flatMap { mac in draftReads(mac: mac, generated: generated) }
  }

  /// The New work item sheet's conversation in sample data: the design's drafted ticket.
  static let draftConversation = "00000000-0000-4000-8000-0000000000d1"

  private static func draftReads(mac: UUID, generated: Int64) -> [(ReadAddress, ReadData)] {
    let draft = ReadWorkDraft(version: 1, generatedAt: generated, conversationID: draftConversation, state: .ready,
                              messages: [.init(role: "user", text: "Spanish copy for the refund emails. It needs the app and the templates repo."),
                                         .init(role: "agent", text: "Here is a draft for a ticket.")],
                              draft: .init(title: "Spanish copy for refund emails",
                                           description: "Translate the refund email subject and body, and show amounts in the shopper’s currency.",
                                           destination: "JIRA", repositories: ["sample/app", "sample/email-templates"]),
                              error: nil, workspaceID: nil, workItemID: nil)
    let site = ReadJiraSites.Site(connectionID: "sample", cloudID: "sample-cloud", name: "sample.atlassian.net")
    return [(ReadAddress(macID: mac, query: .workDraft(conversationID: draftConversation)), .workDraft(draft)),
            (ReadAddress(macID: mac, query: .jiraSites), .jiraSites(ReadJiraSites(version: 1, generatedAt: generated, sites: [site]))),
            (ReadAddress(macID: mac, query: .jiraIssueTypes(connectionID: "sample", cloudID: "sample-cloud", project: "SHOP")),
             .jiraIssueTypes(ReadJiraTypes(version: 1, generatedAt: generated, connectionID: "sample", cloudID: "sample-cloud", project: "SHOP",
                                           types: [.init(id: "10001", name: "Task"), .init(id: "10002", name: "Bug")])))]
  }
}

extension SampleData {
  /// The first Mac's Usage page: the Mac popover's own example, with one limit running out before its reset.
  static func usage(now: Date) -> ReadUsage {
    let millis = Double(ms(now))
    let hour = 3_600_000.0
    func limit(_ id: String, _ label: String, _ used: Double, since: Double, until: Double) -> ReadUsageLimit {
      ReadUsageLimit(id: id, label: label, usedPercent: used, startsAt: Int64(millis - since * hour), resetsAt: Int64(millis + until * hour),
                     readings: [0.5, 0.75].map { ReadUsageLimit.Reading(at: Int64(millis - since * hour * (1 - $0)), usedPercent: used * $0 * $0) })
    }
    func account(_ id: String, _ label: String, plan: String?, _ windows: [ReadUsageLimit], balances: [ReadUsageAccount.Balance] = [],
                 message: String? = nil) -> ReadUsageAccount
    {
      ReadUsageAccount(id: id, label: label, usage: .init(plan: plan, windows: windows, balances: balances, checkedAt: Int64(millis), message: message))
    }
    let day = Date.ISO8601FormatStyle(timeZone: .current).year().month().day()
    let date = { (back: Int) in (Calendar.current.date(byAdding: .day, value: -back, to: now) ?? now).formatted(day) }
    let days = (0 ..< 30).map { index in
      let back = 29 - index
      let total = Int64(max(0, 30 - back) * 600_000 + (back % 3 == 0 ? 0 : 900_000))
      return ReadTokenUsage.Row(date: date(back), tokens: [total * 5 / 10, total * 3 / 10, total * 15 / 100, total / 20])
    }
    let hours = (0 ..< 7).map { index in
      ReadTokenUsage.Row(date: date(6 - index), tokens: (0 ..< 24).map { hour in (9 ... 18).contains(hour) ? Int64((hour * 7 + index * 13) % 11 + 1) * 90000 : 0 })
    }
    return ReadUsage(version: 1, generatedAt: ms(now), accounts: [
      account("codex", "Codex", plan: "pro", [limit("five_hour", "5-hour", 22, since: 2, until: 3), limit("weekly", "Weekly", 15, since: 50, until: 118)]),
      account("claude", "Claude", plan: "max", [limit("five_hour", "5-hour", 34, since: 2.6, until: 2.4),
                                                limit("seven_day", "Weekly · all models", 89, since: 122, until: 46),
                                                limit("seven_day_opus", "Weekly · Opus", 60, since: 122, until: 46)]),
      account("claude-account-work", "Claude · Work", plan: nil, [], message: "This account does not expose usage limits."),
      account("api-key-sample", "DeepSeek · ds-001", plan: nil, [], balances: [.init(amount: 12.3456, currency: "USD")]),
    ], tokens: ReadTokenUsage(models: ["opus", "gpt-5.6-codex", "sonnet"], days: days, hours: hours), modelNames: ["Opus 5.5", "GPT-5.6-Codex", "Sonnet 5.5"],
    truncated: false)
  }
}
