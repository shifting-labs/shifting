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
@testable import Shifting
import ShiftingSync
import Testing

struct CompanionReadDataTests {
  private let conversationID = "d8d2cb88-1636-48bd-8221-e45d0d3fdf9e"

  @Test func catalogRetainsAccountScopedCirclesWithIdenticalNames() throws {
    let circle: [String: Any] = ["id": "same-circle", "hostingAccountID": 7, "provider": "GITHUB", "serverHost": "github.com", "name": "Reviewers",
                                 "repositories": ["example/project"], "memberLogins": ["alice"]]
    var other = circle
    other["hostingAccountID"] = 8
    let data = try json(["version": 1, "generatedAt": 1, "truncated": false, "workspaces": [], "mac": ["model": "Mac Studio", "version": "0.6.0"], "circles": [circle, other]])
    guard case let .catalog(value) = try ReadData.decode(data, query: .catalog) else { Issue.record("Expected catalog"); return }
    #expect(value.circles.map(\.hostingAccountID) == [7, 8])
    #expect(value.circles.first?.repositories == ["example/project"])
  }

  @Test func catalogNamesTheMacModelAndVersion() throws {
    var value: [String: Any] = ["version": 1, "generatedAt": 1, "truncated": false, "workspaces": [], "circles": [], "mac": ["model": "MacBook Pro", "version": "0.6.0"]]
    guard case let .catalog(catalog) = try ReadData.decode(json(value), query: .catalog) else { Issue.record("Expected catalog"); return }
    #expect(catalog.mac == ReadMacFacts(model: "MacBook Pro", version: "0.6.0"))
    value["mac"] = ["model": NSNull(), "version": "0.6.0"]
    guard case let .catalog(unknown) = try ReadData.decode(json(value), query: .catalog) else { Issue.record("Expected catalog"); return }
    #expect(unknown.mac.model == nil)
    value["mac"] = ["model": String(repeating: "x", count: 65), "version": "0.6.0"]
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: .catalog) }
    value["mac"] = nil
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: .catalog) }
  }

  @Test func catalogCarriesTheMacHostingLoginForMatchingAPhoneSignIn() throws {
    var workspace: [String: Any] = ["id": "workspace", "name": "Project", "repository": "example/project", "watched": true, "hostingAccountID": 7,
                                    "hostingRepositoryID": 70, "provider": "GITHUB", "serverHost": "github.com", "hostingLogin": "example-user"]
    let data = try json(["version": 1, "generatedAt": 1, "truncated": false, "workspaces": [workspace], "mac": ["model": "Mac Studio", "version": "0.6.0"], "circles": []])
    guard case let .catalog(value) = try ReadData.decode(data, query: .catalog) else { Issue.record("Expected catalog"); return }
    #expect(value.workspaces.first?.hostingLogin == "example-user")
    workspace["hostingLogin"] = String(repeating: "x", count: 300)
    #expect(throws: (any Error).self) {
      try ReadData.decode(json(["version": 1, "generatedAt": 1, "truncated": false, "workspaces": [workspace], "mac": ["model": "Mac Studio", "version": "0.6.0"], "circles": []]), query: .catalog)
    }
  }

  @Test func limitsBytesBeforeDecodingAndRequiresVersionAndQueryScope() throws {
    #expect(throws: (any Error).self) { try ReadData.decode(Data(repeating: 32, count: 128 * 1024 + 1), query: .catalog) }
    #expect(throws: (any Error).self) { try ReadData.decode(json(["version": 2, "generatedAt": 1, "truncated": false, "workspaces": [], "mac": ["model": "Mac Studio", "version": "0.6.0"], "circles": []]), query: .catalog) }
    let work = try json(["version": 1, "generatedAt": 1, "truncated": false, "workspaceID": "other", "workItems": []])
    #expect(throws: (any Error).self) { try ReadData.decode(work, query: .workItems(workspaceID: "selected")) }
    let page = try json(["version": 1, "generatedAt": 1, "truncated": false, "workspaceID": "selected", "hostingAccountID": 7,
                         "hostingRepositoryID": 70, "provider": "GITHUB", "serverHost": "github.com", "lastMetadataSyncAt": NSNull(),
                         "page": 2, "pageSize": 40, "pullRequests": [], "hasNext": false])
    #expect(throws: (any Error).self) { try ReadData.decode(page, query: .pullRequests(workspaceID: "selected", page: 1, pageSize: 40)) }
  }

  @Test func latestMessagesRetainRunningIdentityAndRespectTheRequestedLimit() throws {
    let message: [String: Any] = ["id": "reply-1", "kind": "REPLY", "text": "The result is ready", "at": 2, "truncated": false]
    var value: [String: Any] = ["version": 1, "generatedAt": 3, "truncated": true,
                                "conversation": ["id": conversationID, "title": "Current work", "updatedAt": 2, "expiresAt": 86_400_000, "runningReplyID": "running-user-message"],
                                "messages": [message]]
    guard case let .messages(read) = try ReadData.decode(json(value), query: .messages(conversationID: conversationID, limit: 1)) else {
      Issue.record("Expected latest messages"); return
    }
    #expect(read.conversation.runningReplyID == "running-user-message")
    #expect(read.messages.first?.kind == "REPLY")
    #expect(read.truncated)
    var second = message
    second["id"] = "reply-2"
    value["messages"] = [message, second]
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: .messages(conversationID: conversationID, limit: 1)) }
  }

  @Test func boundsUnicodeFieldsAndKeepsRecipientsSeparateFromReviewRequester() throws {
    let row: [String: Any] = ["id": 42, "number": 7, "repository": "example/project", "title": "Change", "author": "alice", "state": "open",
                              "draft": false, "updatedAt": 1, "origin": "REVIEW_REQUESTED", "requestedReviewers": ["bob"], "reviewRequester": "carol",
                              "ciStatus": NSNull(), "expectedHead": NSNull(), "truncated": false]
    var value: [String: Any] = ["version": 1, "generatedAt": 1, "truncated": false, "workspaceID": "selected", "hostingAccountID": 7,
                                "hostingRepositoryID": 70, "provider": "GITHUB", "serverHost": "github.com", "lastMetadataSyncAt": NSNull(),
                                "page": 1, "pageSize": 40, "pullRequests": [row], "hasNext": false]
    let query = ReadQuery.pullRequests(workspaceID: "selected", page: 1, pageSize: 40)
    guard case let .pullRequests(read) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected PR page"); return }
    #expect(read.pullRequests.first?.requestedReviewers == ["bob"])
    #expect(read.pullRequests.first?.reviewRequester == "carol")
    #expect(read.pullRequests.first?.expectedHead == nil)
    var oversized = row
    oversized["title"] = String(repeating: "🧭", count: 501)
    value["pullRequests"] = [oversized]
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
  }

  @Test func selectedPatchRequiresExactHeadAndOpaquePath() throws {
    let head = String(repeating: "a", count: 40)
    var value: [String: Any] = ["version": 1, "generatedAt": 2, "truncated": true, "workspaceID": "selected", "hostingAccountID": 8,
                                "hostingRepositoryID": 70, "number": 7, "expectedHead": head, "validatedAt": 1, "stale": false,
                                "path": "folder/../file name.java", "patch": "+changed", "unavailableReason": NSNull()]
    let query = ReadQuery.pullRequestPatch(workspaceID: "selected", number: 7, expectedHead: head, path: "folder/../file name.java")
    guard case let .pullRequestPatch(patch) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected patch"); return }
    #expect(patch.truncated)
    #expect(patch.path == "folder/../file name.java")
    value["path"] = "file name.java"
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    value["path"] = "folder/../file name.java"
    value["expectedHead"] = String(repeating: "b", count: 40)
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
  }

  @Test func taskDecisionMustMatchCurrentTaskTurnAndDeadline() throws {
    let taskID = "11111111-1111-4111-8111-111111111111"
    let turnID = "22222222-2222-4222-8222-222222222222"
    var decision: [String: Any] = ["decisionID": "33333333-3333-4333-8333-333333333333", "taskID": taskID, "turnID": turnID,
                                   "kind": "approval", "title": "Run command", "detail": "Complete authorization context", "requestedPermissions": ["command"],
                                   "scope": NSNull(), "sandboxed": true, "command": "true", "availableDecisions": ["allowOnce", "deny"],
                                   "sourceDeadline": 100, "questions": []]
    var value: [String: Any] = ["version": 1, "generatedAt": 2, "workspaceID": "selected", "taskID": taskID, "title": "Task", "repository": "example/project", "agent": "Codex",
                                "state": "OPEN", "taskVersion": 2, "interactive": true, "followUpAvailability": "running", "updatedAt": 1, "originalRequest": NSNull(),
                                "currentTurn": ["turnID": turnID, "state": "RUNNING", "createdAt": 1, "startedAt": 1, "elapsedMilliseconds": 1, "cancellationRequested": false, "request": NSNull(),
                                                "plan": NSNull(), "planTruncated": false, "subagents": NSNull(), "subagentsTruncated": false],
                                "latestResult": NSNull(), "queuedInputs": [], "queueTruncated": false, "subagents": [], "subagentsTruncated": false,
                                "decisions": [decision], "decisionsUnavailable": false, "truncated": false]
    let query = ReadQuery.task(workspaceID: "selected", taskID: taskID)
    guard case let .task(task) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected task"); return }
    #expect(task.decisions.first?.availableDecisions == ["allowOnce", "deny"])
    value["latestResult"] = ["turnID": NSNull(), "text": "Task completion summary", "readyForDelivery": NSNull(), "updatedAt": 1, "expiresAt": 86_400_000, "truncated": false,
                             "turns": 1]
    guard case let .task(summary) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected task summary"); return }
    #expect(summary.latestResult?.turnID == nil)
    #expect(summary.latestResult?.readyForDelivery == nil)
    #expect(summary.agent == "Codex" && summary.latestResult?.checks == nil && summary.latestResult?.commits == nil)
    // A Mac that doesn't send the Assistant's summary and next steps yet still reads.
    #expect(summary.latestResult?.summary == nil && summary.latestResult?.suggestions == nil)
    value["latestResult"] = ["turnID": NSNull(), "text": "Fixed", "readyForDelivery": NSNull(), "updatedAt": 1, "expiresAt": 86_400_000, "truncated": false,
                             "checks": ["passed": 3, "failed": 0, "total": 3], "lines": ["added": 42, "removed": 11], "commits": 1, "turns": 2,
                             "pullRequest": ["repository": "owner/repo", "number": 62, "title": "Fix the test"],
                             "findings": ["total": 3, "critical": 2, "high": 0, "medium": 1, "low": 0],
                             "summary": "Fixed the flaky test.", "suggestions": ["Update the PR description with the final numbers", "Leave it as is"]]
    guard case let .task(proved) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected task evidence"); return }
    #expect(proved.latestResult?.summary == "Fixed the flaky test."
      && proved.latestResult?.suggestions == ["Update the PR description with the final numbers", "Leave it as is"])
    #expect(proved.latestResult?.checks == .init(passed: 3, failed: 0, total: 3) && proved.latestResult?.lines == .init(added: 42, removed: 11)
      && proved.latestResult?.commits == 1 && proved.latestResult?.turns == 2 && proved.latestResult?.pullRequest?.number == 62
      && proved.latestResult?.findings?.critical == 2)
    for broken: [String: Any] in [["turns": -1], ["findings": ["total": 1, "critical": 2, "high": 0, "medium": 0, "low": 0]],
                                  ["pullRequest": ["repository": "", "number": 62, "title": "Fix"]], ["pullRequest": ["repository": "owner/repo", "number": 0, "title": "Fix"]],
                                  ["summary": ""], ["summary": String(repeating: "x", count: 513)], ["suggestions": ["Push", "Push"]], ["suggestions": ["a", "b", "c", "d"]],
                                  ["suggestions": [""]], ["suggestions": [String(repeating: "x", count: 257)]]]
    {
      var result = try #require(value["latestResult"] as? [String: Any])
      result.merge(broken) { _, new in new }
      var changed = value
      changed["latestResult"] = result
      #expect(throws: (any Error).self) { try ReadData.decode(json(changed), query: query) }
    }
    value["latestResult"] = ["turnID": NSNull(), "text": "Fixed", "readyForDelivery": NSNull(), "updatedAt": 1, "expiresAt": 86_400_000, "truncated": false,
                             "checks": ["passed": 3, "failed": 1, "total": 3], "turns": 1]
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    value["latestResult"] = NSNull()

    decision["turnID"] = "44444444-4444-4444-8444-444444444444"
    value["decisions"] = [decision]
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    decision["turnID"] = turnID
    decision["sourceDeadline"] = 2
    value["decisions"] = [decision]
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
  }

  @Test func liveSubagentsStayInsideCurrentTurnWithTypedBoundedLifecycle() throws {
    let taskID = "11111111-1111-4111-8111-111111111111"
    let child: [String: Any] = ["id": "reviewer", "parentID": NSNull(), "label": "Review the change", "state": "RUNNING", "observedAt": 1]
    let turn: [String: Any] = ["turnID": "22222222-2222-4222-8222-222222222222", "state": "RUNNING", "createdAt": 1, "startedAt": 1,
                               "elapsedMilliseconds": 1, "cancellationRequested": false, "request": NSNull(), "plan": NSNull(), "planTruncated": false,
                               "subagents": [child], "subagentsTruncated": false]
    var value: [String: Any] = ["version": 1, "generatedAt": 2, "workspaceID": "selected", "taskID": taskID, "title": "Task", "repository": "example/project", "agent": "Codex",
                                "state": "OPEN", "taskVersion": 2, "interactive": true, "followUpAvailability": "running", "updatedAt": 1,
                                "originalRequest": NSNull(), "currentTurn": turn, "latestResult": NSNull(), "queuedInputs": [], "queueTruncated": false,
                                "subagents": [], "subagentsTruncated": false, "decisions": [], "decisionsUnavailable": false, "truncated": false]
    let query = ReadQuery.task(workspaceID: "selected", taskID: taskID)
    guard case let .task(read) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected task"); return }
    #expect(read.currentTurn?.subagents?.first?.state == .running)
    #expect(read.subagents.isEmpty)
    for change in [["parentID": "reviewer"], ["state": "WAITING"], ["observedAt": -1], ["id": "bad id"], ["label": String(repeating: "🧭", count: 501)]] {
      var updated = child
      updated.merge(change) { _, new in new }
      var invalid = turn
      invalid["subagents"] = [updated]
      value["currentTurn"] = invalid
      #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    }
    for children in [[child, child], Array(repeating: child, count: 33)] {
      var invalid = turn
      invalid["subagents"] = children
      value["currentTurn"] = invalid
      #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    }
    var shortened = turn
    shortened["subagentsTruncated"] = true
    value["currentTurn"] = shortened
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    value["truncated"] = true
    guard case let .task(bounded) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected bounded task"); return }
    #expect(bounded.currentTurn?.subagentsTruncated == true)
    shortened["subagents"] = NSNull()
    value["currentTurn"] = shortened
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    value["currentTurn"] = NSNull()
    guard case let .task(idle) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected idle task"); return }
    #expect(idle.currentTurn == nil)
  }

  @Test func currentPlanKeepsTypedStatesAndRejectsHistoricalOrOversizedData() throws {
    let taskID = "11111111-1111-4111-8111-111111111111"
    let plan = [["text": "Inspect the change", "state": "COMPLETED"], ["text": "Check the result", "state": "IN_PROGRESS"],
                ["text": "Report the result", "state": "PENDING"]]
    let turn: [String: Any] = ["turnID": "22222222-2222-4222-8222-222222222222", "state": "RUNNING", "createdAt": 1, "startedAt": 1,
                               "elapsedMilliseconds": 1, "cancellationRequested": false, "request": NSNull(), "plan": plan, "planTruncated": false, "subagents": NSNull(), "subagentsTruncated": false]
    var value: [String: Any] = ["version": 1, "generatedAt": 2, "workspaceID": "selected", "taskID": taskID, "title": "Task", "repository": "example/project", "agent": "Codex",
                                "state": "OPEN", "taskVersion": 2, "interactive": true, "followUpAvailability": "running", "updatedAt": 1,
                                "originalRequest": NSNull(), "currentTurn": turn, "latestResult": NSNull(), "queuedInputs": [],
                                "queueTruncated": false, "subagents": [], "subagentsTruncated": false, "decisions": [], "decisionsUnavailable": false, "truncated": false]
    let query = ReadQuery.task(workspaceID: "selected", taskID: taskID)
    guard case let .task(read) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected task"); return }
    #expect(read.currentTurn?.plan?.map(\.state) == [.completed, .inProgress, .pending])
    for invalid in [Array(repeating: plan[0], count: 33), [["text": String(repeating: "🧭", count: 501), "state": "PENDING"]],
                    [["text": "Check", "state": "UNKNOWN"]]]
    {
      var changed = turn
      changed["plan"] = invalid
      value["currentTurn"] = changed
      #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    }
    var shortened = turn
    shortened["planTruncated"] = true
    value["currentTurn"] = shortened
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    value["truncated"] = true
    guard case let .task(bounded) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected task"); return }
    #expect(bounded.currentTurn?.planTruncated == true)
    shortened["plan"] = NSNull()
    value["currentTurn"] = shortened
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    value["currentTurn"] = turn
    value["state"] = "COMPLETED"
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    value["state"] = "OPEN"
    var finished = turn
    finished["state"] = "COMPLETED"
    value["currentTurn"] = finished
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    value["currentTurn"] = NSNull()
    value["plan"] = plan
    guard case let .task(idle) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected task"); return }
    #expect(idle.currentTurn == nil)
  }

  @Test func requestTextKeepsOriginAndConfirmedGuidanceSeparateAndDisclosesUtf8Bounds() throws {
    let taskID = "11111111-1111-4111-8111-111111111111"
    let original: [String: Any] = ["turnID": "33333333-3333-4333-8333-333333333333", "text": "Original request", "truncated": false]
    let request: [String: Any] = ["kind": "steer", "text": "Latest delivered guidance", "truncated": false]
    let turn: [String: Any] = ["turnID": "22222222-2222-4222-8222-222222222222", "state": "RUNNING", "createdAt": 1, "startedAt": 1,
                               "elapsedMilliseconds": 1, "cancellationRequested": false, "request": request, "plan": NSNull(), "planTruncated": false, "subagents": NSNull(), "subagentsTruncated": false]
    var value: [String: Any] = ["version": 1, "generatedAt": 2, "workspaceID": "selected", "taskID": taskID, "title": "Task", "repository": "example/project", "agent": "Codex",
                                "state": "OPEN", "taskVersion": 2, "interactive": true, "followUpAvailability": "running", "updatedAt": 1,
                                "originalRequest": original, "currentTurn": turn, "latestResult": NSNull(), "queuedInputs": [], "queueTruncated": false,
                                "subagents": [], "subagentsTruncated": false, "decisions": [], "decisionsUnavailable": false, "truncated": false]
    let query = ReadQuery.task(workspaceID: "selected", taskID: taskID)
    guard case let .task(read) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected task"); return }
    #expect(read.originalRequest?.turnID != read.currentTurn?.turnID)
    #expect(read.currentTurn?.request?.kind == .steer)
    #expect(ReadTaskCurrentRequest.Kind.turn.label == "Turn’s initial request")
    for invalid in [["kind": "unknown", "text": "Input", "truncated": false], ["kind": "turn", "text": String(repeating: "🧭", count: 4097), "truncated": false],
                    ["kind": "steer", "text": "Shortened", "truncated": true]] as [[String: Any]]
    {
      var changed = turn
      changed["request"] = invalid
      value["currentTurn"] = changed
      #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    }
    value["truncated"] = true
    #expect(throws: Never.self) { try ReadData.decode(json(value), query: query) }
    value["currentTurn"] = turn
    value["originalRequest"] = ["turnID": "bad", "text": "Input", "truncated": false]
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    value["originalRequest"] = NSNull()
    var unavailable = turn
    unavailable["request"] = NSNull()
    value["currentTurn"] = unavailable
    guard case let .task(missing) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected task"); return }
    #expect(missing.originalRequest == nil && missing.currentTurn?.request == nil)
  }

  @Test func openTaskPagesMatchTheirQueryAndBoundEachRow() throws {
    let query = ReadQuery.openTasks(page: 2, pageSize: 20, search: "storage")
    let row: [String: Any] = ["workspaceID": "app", "taskID": conversationID, "title": "Add Parquet stats to plugin/storage", "repository": "plugin/storage",
                              "agent": "Codex", "line": "Stopped after 2 of 3 steps", "at": 1]
    var value: [String: Any] = ["version": 1, "generatedAt": 2, "truncated": false, "page": 2, "pageSize": 20, "search": "storage", "tasks": [row], "total": 21,
                                "hasNext": false]
    guard case let .openTasks(page) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected open tasks"); return }
    #expect(page.tasks.map(\.line) == ["Stopped after 2 of 3 steps"])
    let summary = page.tasks[0].summary(macID: SampleData.studio)
    #expect(summary.workspaceID == "app" && summary.status == .open && summary.updatedAt == Date(milliseconds: 1))
    // Another search, page or count than asked, or a row that isn't a task, is refused.
    for (key, wrong) in [("search", NSNull()), ("page", 1), ("hasNext", true), ("total", 0)] as [(String, Any)] {
      var changed = value
      changed[key] = wrong
      #expect(throws: (any Error).self) { try ReadData.decode(json(changed), query: query) }
    }
    var bad = row
    bad["taskID"] = "task"
    value["tasks"] = [bad]
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    bad = row
    bad["line"] = String(repeating: "x", count: 301)
    value["tasks"] = [bad]
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
  }

  @Test func usageKeepsEveryAccountsLimitsAndBoundsTheTokenRows() throws {
    let query = ReadQuery.usage(zone: "Asia/Shanghai")
    let limit: [String: Any] = ["id": "seven_day", "label": "Weekly · all models", "usedPercent": 89.5, "startsAt": 1, "resetsAt": 604_800_001,
                                "readings": [["at": 2, "usedPercent": 88]]]
    let account: [String: Any] = ["id": "claude", "label": "Claude", "usage": ["plan": "max", "windows": [limit], "balances": [], "checkedAt": 3, "message": NSNull()]]
    let key: [String: Any] = ["id": "api-key-1", "label": "DeepSeek · ds-001",
                              "usage": ["plan": NSNull(), "windows": [], "balances": [["amount": -0.01, "currency": "USD"]], "checkedAt": 3, "message": NSNull()]]
    var tokens: [String: Any] = ["models": ["opus"], "days": [["date": "2026-12-06", "tokens": [5, 1]]], "hours": [["date": "2026-12-06", "tokens": Array(repeating: 0, count: 24)]]]
    var value: [String: Any] = ["version": 1, "generatedAt": 4, "truncated": false, "accounts": [account, key], "tokens": tokens, "modelNames": ["Opus 5.5"]]
    guard case let .usage(usage) = try ReadData.decode(json(value), query: query) else { Issue.record("Expected usage"); return }
    #expect(usage.accounts.map(\.isKey) == [false, true])
    #expect(usage.accounts[0].usage.windows[0].readings == [ReadUsageLimit.Reading(at: 2, usedPercent: 88)])
    #expect(usage.accounts[1].usage.balances[0].amount == -0.01)
    #expect(usage.modelNames == ["Opus 5.5"])
    // A day row needs a count per named model and one for the rest; an hour row needs all 24.
    tokens["days"] = [["date": "2026-12-06", "tokens": [5]]]
    value["tokens"] = tokens
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
    tokens["days"] = [["date": "2026-12-06", "tokens": [5, 1]]]
    tokens["hours"] = [["date": "2026-12-06", "tokens": [0]]]
    value["tokens"] = tokens
    #expect(throws: (any Error).self) { try ReadData.decode(json(value), query: query) }
  }

  private func json(_ object: [String: Any]) throws -> Data {
    try JSONSerialization.data(withJSONObject: object)
  }
}
