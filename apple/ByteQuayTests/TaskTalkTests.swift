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
import Foundation
import Testing

struct TaskTalkTests {
  private let taskID = "0b4e4d7c-0d5c-4c5e-9d0a-3b1a2f6e7d81"
  private let first = "6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b"
  private let second = "7a2d3b4c-5e6f-4a71-8b8c-9d0e1f2a3b4c"

  /// A ByteQuay tool's step reads as the line its result gave, as on the Mac, not the tool's name; one without a line keeps it.
  @Test func aToolThatSaidWhatItDidReadsAsThatLine() {
    func row(_ target: String) -> StepRowModel {
      StepRowModel(id: "1", kind: .tool, tool: "review_get_context", target: target, state: .done, startedAt: .now, duration: nil, added: nil, removed: nil,
                   detail: nil)
    }
    let described = row("Read src/CatalogCache.java · lines 1–40")
    #expect(described.verb == "Read" && described.shownTarget == "src/CatalogCache.java · lines 1–40")
    let bare = row("")
    #expect(bare.verb == "review_get_context" && bare.shownTarget.isEmpty)
    #expect(ReadTaskActivityStep(kind: .tool, target: "Saved finding · Cache leak", state: .done, at: 0).title == "Saved finding · Cache leak")
  }

  @Test func aFinishedTurnFoldsItsStepsThenShowsItsMessageMetaAndFiles() throws {
    let turns = try decode([turn(first, state: "completed", steps: [step(1, "read"), step(2, "edit", added: 7, removed: 3), step(3, "run")], seconds: 252,
                                 files: [["path": "src/CatalogCache.java", "added": 7, "removed": 3], ["path": "src/ManifestReader.java", "added": 12, "removed": 0]])])
    let pieces = TalkPiece.of(turns.turns, result: nil)
    #expect(pieces == [
      .bubble(text: "Parallelize manifest reads.", generated: nil),
      .fold(turnID: first, text: "Completed · 3 steps · 2 files changed", tone: .done, turns.turns[0].steps),
      .reply(turnID: first, markdown: "Reads now run in parallel."),
      .meta(turnID: first, text: "4 min 12 s · 3 steps"),
      .files(turnID: first, turns.turns[0].files, count: 2),
    ])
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
      .fold(turnID: second, text: "Stopped · 2 steps · 1 file changed", tone: .stopped, turns.turns[1].steps),
      .quiet(icon: "circle-stop", text: "Stopped by you · \(Feed.clock(Date(milliseconds: 1_030_000)))"),
    ])
  }

  @Test func aShortenedAnswerSaysTheMacHasItAll() throws {
    var value = turn(first, state: "completed", steps: [], seconds: 100)
    value["truncated"] = true
    let pieces = TalkPiece.of(try decode([value]).turns, result: nil)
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
