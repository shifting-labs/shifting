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
import Testing

@MainActor
struct PageGapTests {
  private let mac = UUID()
  private let taskID = "0b4e4d7c-0d5c-4c5e-9d0a-3b1a2f6e7d81"
  private let turnID = "6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b"
  private let failed = ReadViewState(message: "Not refreshed")

  /// Before the first read is asked and while one is on its way, even when another that can fill the page failed.
  @Test func aReadOnItsWayIsLoading() {
    #expect(PageGap([ReadViewState()]) == .loading)
    #expect(PageGap([ReadViewState(isWaiting: true), ReadViewState(isWaiting: true)]) == .loading)
    #expect(PageGap([failed, ReadViewState(isWaiting: true)]) == .loading)
  }

  @Test func readsThatFailedSayWhyOnceNoneIsOnItsWay() throws {
    #expect(PageGap([failed, failed]) == .failed("Not refreshed"))
    #expect(try PageGap([ReadViewState(data: turns([])), failed]) == .failed("Not refreshed"))
  }

  /// No one answers while the Mac is away, so nothing spins; a read that failed still says why.
  @Test func anAwayMacShowsInsteadOfASpinner() {
    let away = MacReach.offline(lastSeen: .distantPast)
    #expect(PageGap([ReadViewState(isWaiting: true)], away: away) == .away(away))
    #expect(PageGap([failed], away: away) == .failed("Not refreshed"))
  }

  /// What loaded or was saved stays as it is while it is read again, and when that fails.
  @Test func anAnsweredReadHasNoGapWhateverItsRefreshDoes() throws {
    let data = try turns([])
    for state in [ReadViewState(data: data), ReadViewState(data: data, isWaiting: true), ReadViewState(data: data, message: "Not refreshed", isCached: true)] {
      #expect(PageGap([state]) == nil)
    }
    #expect(PageGap([]) == nil)
  }

  /// A Mac without the task says so, also while it is asked again; one that said so before this visit is asked first.
  @Test func somethingTheMacNoLongerHasIsGone() {
    #expect(PageGap([ReadViewState(isUnavailable: true), ReadViewState(isUnavailable: true)]) == .gone)
    #expect(PageGap([ReadViewState(isWaiting: true, isUnavailable: true)]) == .gone)
    #expect(PageGap([ReadViewState(isWaiting: true, isUnavailable: true, isCached: true)]) == .loading)
    #expect(PageGap([ReadViewState(isUnavailable: true, message: "Not refreshed", isCached: true)]) == .gone)
  }

  /// The task page: its gap shows only until some of its conversation has loaded or was saved, and it goes with neither a
  /// refresh nor one that failed. A running task is read every 20 seconds from the start, not only once its details arrive.
  @Test func aTaskPageHasAGapOnlyWithoutItsConversation() throws {
    let sync = CompanionSyncService(isEnabled: false)
    #expect(try page(sync).gap == .loading)
    #expect(try page(sync).interval == .seconds(20))
    adopt(sync, detail: failed, turns: failed)
    #expect(try page(sync).gap == .failed("Not refreshed"))
    // One read on its way may still fill it.
    adopt(sync, detail: failed, turns: ReadViewState(isWaiting: true))
    #expect(try page(sync).gap == .loading)
    adopt(sync, detail: ReadViewState(isUnavailable: true), turns: ReadViewState(isUnavailable: true))
    #expect(try page(sync).gap == .gone)
    // Either read fills it, also from a saved copy, and then the other's failure or wait stays quiet.
    let request: [String: Any] = ["text": "Parallelize manifest reads.", "label": NSNull()]
    for (message, waiting) in [("Not refreshed", false), (nil, true)] {
      try adopt(sync, detail: ReadViewState(isWaiting: waiting, message: message),
                turns: ReadViewState(data: turns([turn(request: request)]), generatedAt: .now, isWaiting: waiting, message: message, isCached: true))
      #expect(try page(sync).pieces.count == 1 && page(sync).gap == nil)
      try adopt(sync, detail: ReadViewState(data: detail(asked: true), generatedAt: .now, isWaiting: waiting, message: message, isCached: true),
                turns: ReadViewState(isWaiting: waiting, message: message))
      #expect(try page(sync).pieces.count == 1 && page(sync).gap == nil)
    }
    // Without a workspace nothing is read.
    #expect(try page(sync, workspace: nil).gap == nil)
  }

  /// A turn the Mac has nothing to show for yet reads as the task's details tell it: its first request and its newest steps,
  /// which open no details, since they aren't the turn's own rows.
  @Test func aTurnWithNothingToShowYetReadsFromTheTask() throws {
    let sync = CompanionSyncService(isEnabled: false)
    for turns in try [turns([]), turns([turn(request: nil)])] {
      try adopt(sync, detail: ReadViewState(data: detail(asked: true, active: true), generatedAt: .now), turns: ReadViewState(data: turns, generatedAt: .now))
      let page = try page(sync)
      #expect(page.gap == nil)
      #expect(page.pieces.first == .bubble(text: "Parallelize manifest reads.", generated: nil))
      guard case let .steps(turn, steps) = page.pieces.last else { Issue.record("Expected the newest steps"); return }
      #expect(turn == turnID && steps.map(\.target) == ["src/Reader.java"])
      #expect(page.row(steps[0], turnID: turn).detail == nil)
    }
    // Both answered with nothing at all: no spinner.
    try adopt(sync, detail: ReadViewState(data: detail(asked: false), generatedAt: .now), turns: ReadViewState(data: turns([]), generatedAt: .now))
    #expect(try page(sync).pieces.isEmpty && page(sync).gap == nil)
  }

  private func page(_ sync: CompanionSyncService, workspace: String? = "workspace") throws -> TaskPage {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "gap-\(UUID())")), recentFile: nil, attentionFile: nil)
    let task = TaskSummary(id: taskID, macID: mac, title: "Task", repository: "owner/repo", agent: "Codex", status: .running, currentRequest: "", latestResult: nil,
                           updatedAt: .now, elapsedSeconds: 420, workspaceID: workspace)
    return TaskPage(task: task, feed: Feed(store: store, sync: sync), sync: sync, memory: HomeMemory(), earlier: [])
  }

  private func adopt(_ sync: CompanionSyncService, detail: ReadViewState, turns: ReadViewState) {
    sync.reads.adopt(detail, query: .task(workspaceID: "workspace", taskID: taskID), macID: mac)
    sync.reads.adopt(turns, query: .taskTurns(workspaceID: "workspace", taskID: taskID, before: nil), macID: mac)
  }

  private func turn(request: [String: Any]?) -> [String: Any] {
    ["turnID": turnID, "state": "running", "startedAt": 1, "endedAt": NSNull(), "request": request ?? NSNull() as Any, "steps": [], "stepCount": 0,
     "answer": NSNull(), "files": [], "fileCount": 0, "truncated": false, "stoppedByYou": false]
  }

  private func turns(_ turns: [[String: Any]]) throws -> ReadData {
    try ReadData.decode(JSONSerialization.data(withJSONObject: ["version": 1, "generatedAt": 1, "workspaceID": "workspace", "taskID": taskID, "turns": turns,
                                                                "earlier": false, "truncated": false]),
                        query: .taskTurns(workspaceID: "workspace", taskID: taskID, before: nil))
  }

  private func detail(asked: Bool, active: Bool = false) throws -> ReadData {
    let current: [String: Any] = ["turnID": turnID, "state": "RUNNING", "createdAt": 1, "startedAt": 1, "elapsedMilliseconds": 1, "cancellationRequested": false,
                                  "request": NSNull(), "plan": NSNull(), "planTruncated": false, "subagents": NSNull(), "subagentsTruncated": false,
                                  "activity": [["kind": "read", "target": "src/Reader.java", "state": "running", "at": 1]], "activityCount": 1]
    let original: [String: Any] = ["turnID": turnID, "text": "Parallelize manifest reads.", "truncated": false, "label": NSNull()]
    return try ReadData.decode(JSONSerialization.data(withJSONObject: [
      "version": 1, "generatedAt": 1, "workspaceID": "workspace", "taskID": taskID, "title": "Task", "repository": "owner/repo", "agent": "Codex", "state": "OPEN",
      "taskVersion": 1, "interactive": true, "followUpAvailability": active ? "running" : "available", "updatedAt": 1,
      "originalRequest": asked ? original : NSNull() as Any, "currentTurn": active ? current : NSNull() as Any, "latestResult": NSNull(), "queuedInputs": [],
      "queueTruncated": false, "subagents": [], "subagentsTruncated": false, "decisions": [], "decisionsUnavailable": false, "truncated": false,
    ] as [String: Any]), query: .task(workspaceID: "workspace", taskID: taskID))
  }
}
