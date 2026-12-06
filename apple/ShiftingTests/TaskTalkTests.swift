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

struct TaskTalkTests {
  private let taskID = "0b4e4d7c-0d5c-4c5e-9d0a-3b1a2f6e7d81"
  private let first = "6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b"
  private let second = "7a2d3b4c-5e6f-4a71-8b8c-9d0e1f2a3b4c"

  /// A Shifting tool's step reads as the line its result gave, as on the Mac, not the tool's name; one without a line keeps it.
  @Test func aToolThatSaidWhatItDidReadsAsThatLine() {
    func row(_ target: String) -> StepRowModel {
      StepRowModel(id: "1", kind: .tool, tool: "review_get_context", target: target, state: .done, startedAt: .now, duration: nil, added: nil, removed: nil)
    }
    let described = row("Read src/CatalogCache.java · lines 1–40")
    #expect(described.verb == "Read" && described.shownTarget == "src/CatalogCache.java · lines 1–40")
    let bare = row("")
    #expect(bare.verb == "review_get_context" && bare.shownTarget.isEmpty)
    #expect(ReadTaskActivityStep(kind: .tool, target: "Saved finding · Cache leak", state: .done, at: 0).title == "Saved finding · Cache leak")
  }

  /// A plan the agent left with no step in progress is on its first step not done; one it marked keeps its own.
  @Test func aRunningPlanIsAlwaysOnAStep() {
    func plan(_ states: [ReadTaskPlanStep.State]) -> [ReadTaskPlanStep] {
      states.enumerated().map { ReadTaskPlanStep(text: "\($0.offset)", state: $0.element) }
    }
    #expect(plan([.pending, .pending, .pending]).withCurrentStep.map(\.state) == [.inProgress, .pending, .pending])
    #expect(plan([.completed, .pending, .pending]).withCurrentStep.map(\.state) == [.completed, .inProgress, .pending])
    #expect(plan([.completed, .pending, .inProgress]).withCurrentStep.map(\.state) == [.completed, .pending, .inProgress])
    #expect(plan([.completed, .completed]).withCurrentStep.map(\.state) == [.completed, .completed])
  }

  @Test func aFinishedTurnShowsItsSummaryThenItsMessageMetaAndFiles() throws {
    let turns = try decode([turn(first, state: "completed", steps: [step(1, "read"), step(2, "edit", added: 7, removed: 3), step(3, "run")], seconds: 252,
                                 files: [["path": "src/CatalogCache.java", "added": 7, "removed": 3], ["path": "src/ManifestReader.java", "added": 12, "removed": 0]])])
    let pieces = TalkPiece.of(turns.turns, result: nil)
    #expect(pieces == [
      .bubble(text: "Parallelize manifest reads.", generated: nil),
      .summary(turnID: first, text: "Completed · 3 steps · 2 files changed", tone: .done),
      .reply(turnID: first, markdown: "Reads now run in parallel."),
      .meta(turnID: first, text: "4 min 12 s · 3 steps"),
      .files(turnID: first, turns.turns[0].files, count: 2),
    ])
  }

  /// A running turn's newest steps say what it does now, and a failed one's where it failed, also from a Mac that sends more.
  @Test(arguments: ["running", "failed"])
  func aRunningOrFailedTurnShowsItsNewestSteps(state: String) throws {
    let turns = try decode([turn(first, state: state, steps: (1 ... 20).map { step($0, "read") }, answer: nil, seconds: 64, stepCount: 34)])
    guard case let .steps(_, steps) = TalkPiece.of(turns.turns, result: nil)[1] else { Issue.record("Expected steps"); return }
    #expect(steps.map(\.id) == Array(11 ... 20) && steps.count == TalkPiece.newestSteps)
  }

  /// Before any turn arrives, the task's own details, which list its newest steps first, show as many.
  @Test func theTasksOwnStepsAreAsFew() {
    let activity = (1 ... 12).map { ReadTaskActivityStep(kind: .read, target: "src/Step\($0).java", state: .done, at: Int64(13 - $0)) }
    let turn = ReadTaskCurrentTurn(turnID: first, state: "RUNNING", createdAt: 1, startedAt: 1, elapsedMilliseconds: 1, cancellationRequested: false, request: nil,
                                   plan: nil, planTruncated: false, subagents: nil, subagentsTruncated: false, activity: activity, activityCount: 12)
    let detail = ReadTaskDetail(version: 1, generatedAt: 1, workspaceID: "workspace", taskID: taskID, title: "Task", repository: "owner/repo", agent: "Codex",
                                state: "OPEN", taskVersion: 1, interactive: true, followUpAvailability: .running, updatedAt: 1, originalRequest: nil,
                                currentTurn: turn, latestResult: nil, queuedInputs: [], queueTruncated: false, subagents: [], subagentsTruncated: false,
                                decisions: [], decisionsUnavailable: false, truncated: false)
    guard case let .steps(_, steps) = TalkPiece.fallback(detail).last else { Issue.record("Expected steps"); return }
    #expect(steps.map(\.target) == (1 ... 10).reversed().map { "src/Step\($0).java" })
  }

  /// The Mac sends a finished or stopped turn no step rows: its line and its time come from the counts, with zeros left out.
  @Test func aTurnWithoutStepRowsKeepsItsSummary() throws {
    let files = [["path": "src/CatalogCache.java", "added": 7, "removed": 3]]
    let turns = try decode([turn(first, state: "completed", steps: [], answer: nil, seconds: 252, stepCount: 34),
                            turn(second, state: "stopped", steps: [], answer: nil, seconds: 30, files: files, stepCount: 2)])
    #expect(TalkPiece.of(turns.turns, result: nil) == [
      .bubble(text: "Parallelize manifest reads.", generated: nil),
      .summary(turnID: first, text: "Completed · 34 steps", tone: .done),
      .meta(turnID: first, text: "4 min 12 s · 34 steps"),
      .bubble(text: "Parallelize manifest reads.", generated: nil),
      .summary(turnID: second, text: "Stopped · 2 steps · 1 file changed", tone: .stopped),
      .quiet(icon: "circle-stop", text: "Stopped by you · \(Feed.clock(Date(milliseconds: 1_030_000)))"),
    ])
    let changed = try decode([turn(first, state: "completed", steps: [], files: files, stepCount: 0), turn(second, state: "completed", steps: [], stepCount: 0)])
    let summaries = TalkPiece.of(changed.turns, result: nil).filter {
      if case .summary = $0 {
        true
      } else {
        false
      }
    }
    #expect(summaries == [.summary(turnID: first, text: "Completed · 1 file changed", tone: .done)])
  }

  @Test func aRunningTurnShowsItsRowsAndNothingItHasNotFinished() throws {
    let turns = try decode([turn(first, state: "running", steps: [step(1, "read"), step(2, "run", state: "running")], answer: nil,
                                 files: [["path": "src/CatalogCache.java", "added": 7, "removed": 3]])])
    let pieces = TalkPiece.of(turns.turns, result: nil)
    #expect(pieces == [.bubble(text: "Parallelize manifest reads.", generated: nil), .steps(turnID: first, turns.turns[0].steps)])
  }

  @Test func aFailedTurnKeepsItsRowsAndAStoppedOneSaysSoQuietly() throws {
    let turns = try decode([turn(first, state: "failed", steps: [step(1, "run", state: "failed")], seconds: 64, files: [["path": "a.java", "added": 1, "removed": 0]]),
                            turn(second, state: "stopped", steps: [step(2, "read"), step(3, "create", added: 48, removed: 0)], answer: nil, seconds: 30,
                                 files: [["path": "b.java", "added": 48, "removed": 0]])])
    let pieces = TalkPiece.of(turns.turns, result: nil)
    #expect(pieces == [
      .bubble(text: "Parallelize manifest reads.", generated: nil),
      .steps(turnID: first, turns.turns[0].steps),
      .reply(turnID: first, markdown: "Reads now run in parallel."),
      .meta(turnID: first, text: "1 min 04 s · 1 step"),
      .bubble(text: "Parallelize manifest reads.", generated: nil),
      .summary(turnID: second, text: "Stopped · 2 steps · 1 file changed", tone: .stopped),
      .quiet(icon: "circle-stop", text: "Stopped by you · \(Feed.clock(Date(milliseconds: 1_030_000)))"),
    ])
  }

  @Test func aShortenedAnswerSaysTheMacHasItAll() throws {
    var value = turn(first, state: "completed", steps: [], seconds: 100)
    value["truncated"] = true
    let pieces = try TalkPiece.of(decode([value]).turns, result: nil)
    #expect(pieces.last == .quiet(icon: "scissors", text: "Shortened · full result on the Mac"))
  }

  @Test func thePullRequestATurnOpenedIsItsOneCard() throws {
    let turns = try decode([turn(first, state: "completed", steps: [step(1, "run")], seconds: 125, files: [["path": "pom.xml", "added": 6, "removed": 0]])])
    let pull = ReadTaskLatestResult.PullRequest(repository: "owner/repo", number: 58, title: "Parallelize manifest reads in storage plugins")
    let result = ReadTaskLatestResult(turnID: first, text: "", readyForDelivery: true, updatedAt: 1, expiresAt: 2, truncated: false, checks: nil, lines: nil, commits: nil,
                                      pullRequest: pull, turns: 1, findings: nil)
    #expect(TalkPiece.of(turns.turns, result: result).last == .pullRequest(turnID: first, pull))
  }

  @Test func aRequestTheMacMadeShowsItsLabelWithAnIcon() throws {
    var value = turn(first, state: "completed", steps: [], seconds: 100)
    value["request"] = ["text": "# Merge conflict fix request", "label": ["action": "Fix conflicts", "topic": "owner/repo#12 · onto main"]]
    let turns = try decode([value])
    #expect(TalkPiece.of(turns.turns, result: nil).first == .bubble(text: "Fix conflicts · owner/repo#12 · onto main", generated: "git-merge"))
    #expect(TalkPiece.generatedIcon("Review pull request") == "eye")
  }

  @Test func turnsAreBoundedAndTheirCountsNeverFallBelowTheRows() throws {
    #expect(throws: (any Error).self) { try decode([turn(first, state: "completed", steps: [step(1, "run")], stepCount: 0)]) }
    #expect(throws: (any Error).self) { try decode([turn(first, state: "completed", steps: [step(1, "secret")])]) }
    #expect(throws: (any Error).self) { try decode([turn(first, state: "completed", steps: []), turn(first, state: "completed", steps: [])]) }
  }

  @Test func timesReadAsTheDesignWritesThem() {
    #expect(Talk.timer(19) == "0:19")
    #expect(Talk.timer(6123) == "1:42:03")
    #expect(Talk.duration(41) == "41 s")
    #expect(Talk.duration(64) == "1 min 04 s")
    #expect(Talk.duration(6120) == "1 h 42 min")
    #expect(Talk.span(48) == "48 s")
    #expect(Talk.span(720) == "12 min")
    #expect(Talk.span(7800) == "2 h 10 min")
    // A step's own length, to a tenth under ten seconds; and how old the newest rows are.
    #expect(Talk.stepDuration(0.4) == "0.4 s")
    #expect(Talk.stepDuration(1) == "1 s")
    #expect(Talk.stepDuration(41) == "41 s")
    #expect(Talk.updated(3) == "Updated just now")
    #expect(Talk.updated(12) == "Updated 12 s ago")
    #expect(Talk.updated(75) == "Updated 1 min ago")
  }

  private func step(_ id: Int, _ kind: String, state: String = "done", added: Int? = nil, removed: Int? = nil) -> [String: Any] {
    ["id": id, "kind": kind, "tool": NSNull(), "target": "src/Step\(id).java", "state": state, "at": 1_000_000 + id, "durationMs": NSNull(),
     "added": added ?? NSNull() as Any, "removed": removed ?? NSNull() as Any]
  }

  private func turn(_ id: String, state: String, steps: [[String: Any]], answer: String? = "Reads now run in parallel.", seconds: Int64 = 0,
                    files: [[String: Any]] = [], stepCount: Int? = nil) -> [String: Any]
  {
    ["turnID": id, "state": state, "startedAt": 1_000_000, "endedAt": state == "running" ? NSNull() as Any : 1_000_000 + seconds * 1000,
     "request": ["text": "Parallelize manifest reads.", "label": NSNull()], "steps": steps, "stepCount": stepCount ?? steps.count, "answer": answer ?? NSNull() as Any,
     "files": files, "fileCount": files.count, "truncated": false, "stoppedByYou": state == "stopped"]
  }

  private func decode(_ turns: [[String: Any]]) throws -> ReadTaskTurns {
    let data = try JSONSerialization.data(withJSONObject: ["version": 1, "generatedAt": 1, "workspaceID": "workspace", "taskID": taskID, "turns": turns, "earlier": false,
                                                           "truncated": false])
    guard case let .taskTurns(value) = try ReadData.decode(data, query: .taskTurns(workspaceID: "workspace", taskID: taskID, before: nil)) else {
      throw CocoaError(.coderInvalidValue)
    }
    return value
  }
}
