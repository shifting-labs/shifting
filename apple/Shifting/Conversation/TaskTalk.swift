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

/// A task's conversation as the design lays it out, worked out from the Mac's reads before any view draws it: each turn's request,
/// its steps (rows while it runs or after it failed, one summary line once it finished), the final message, the meta line, and the one
/// thing it delivered.
enum TalkPiece: Equatable {
  case bubble(text: String, generated: String?)
  case steps(turnID: String, [ReadTaskStepRow])
  case summary(turnID: String, text: String, tone: Tone)
  case reply(turnID: String, markdown: String)
  case meta(turnID: String, text: String)
  case files(turnID: String, [ReadTaskTurn.File], count: Int)
  case pullRequest(turnID: String, ReadTaskLatestResult.PullRequest)
  case quiet(icon: String, text: String)

  enum Tone: Equatable {
    case done, stopped, failed
  }

  /// How many of its newest steps a running or failed turn shows.
  static let newestSteps = 10

  /// The pieces of these turns, oldest first. `result` is the task's latest result, whose turn carries the pull request it opened.
  static func of(_ turns: [ReadTaskTurn], result: ReadTaskLatestResult?) -> [TalkPiece] {
    turns.flatMap { turn -> [TalkPiece] in
      var pieces: [TalkPiece] = []
      if let request = turn.request {
        pieces.append(request.label.map { .bubble(text: "\($0.action) · \($0.topic)", generated: generatedIcon($0.action)) }
          ?? .bubble(text: request.text, generated: nil))
      }
      switch turn.state {
      // A running turn's newest steps show what it does now; a failed one's say where it failed. An older Mac sends more.
      case .running, .failed:
        if !turn.steps.isEmpty {
          pieces.append(.steps(turnID: turn.turnID, turn.steps.suffix(newestSteps)))
        }
      // From the counts, since the Mac sends these turns without step rows.
      case .completed, .stopped:
        let stopped = turn.state == .stopped
        if let text = summary(stopped ? String(localized: "Stopped") : String(localized: "Completed"), turn) {
          pieces.append(.summary(turnID: turn.turnID, text: text, tone: stopped ? .stopped : .done))
        }
      }
      if let answer = turn.answer, !answer.isEmpty {
        pieces.append(.reply(turnID: turn.turnID, markdown: answer))
      }
      if turn.state == .stopped {
        let at = turn.endedAt.map { Feed.clock(Date(milliseconds: $0)) }
        let text = switch (turn.stoppedByYou, at) {
        case let (true, at?): String(localized: "Stopped by you · \(at)")
        case (true, nil): String(localized: "Stopped by you")
        case let (false, at?): String(localized: "Stopped · \(at)")
        case (false, nil): String(localized: "Stopped")
        }
        pieces.append(.quiet(icon: "circle-stop", text: text))
      } else if turn.state != .running, let ended = turn.endedAt {
        pieces.append(.meta(turnID: turn.turnID, text: "\(Talk.duration(Double(ended - turn.startedAt) / 1000)) · \(steps(turn.stepCount))"))
      }
      if turn.truncated, turn.answer?.isEmpty == false {
        pieces.append(.quiet(icon: "scissors", text: String(localized: "Shortened · full result on the Mac")))
      }
      // Only a turn that completed delivered something.
      if turn.state == .completed {
        if let pull = result?.pullRequest, result?.turnID == turn.turnID {
          pieces.append(.pullRequest(turnID: turn.turnID, pull))
        } else if !turn.files.isEmpty {
          pieces.append(.files(turnID: turn.turnID, turn.files, count: turn.fileCount))
        }
      }
      return pieces
    }
  }

  /// "Completed · 5 steps · 2 files changed", zeros left out; nil for a turn with neither.
  static func summary(_ state: String, _ turn: ReadTaskTurn) -> String? {
    guard turn.stepCount > 0 || turn.fileCount > 0 else { return nil }
    var parts = [state]
    if turn.stepCount > 0 {
      parts.append(steps(turn.stepCount))
    }
    if turn.fileCount > 0 {
      parts.append(turn.fileCount == 1 ? String(localized: "1 file changed") : String(localized: "\(turn.fileCount) files changed"))
    }
    return parts.joined(separator: " · ")
  }

  static func steps(_ count: Int) -> String {
    count == 1 ? String(localized: "1 step") : String(localized: "\(count) steps")
  }

  /// The accent icon for a request the Mac generated: a merge for a conflict fix, an eye for a review.
  static func generatedIcon(_ action: String) -> String {
    let lowered = action.lowercased()
    if lowered.contains("conflict") || lowered.contains("rebase") {
      return "git-merge"
    }
    if lowered.contains("address") {
      return "message-square"
    }
    return lowered.contains("review") ? "eye" : "sparkles"
  }

  /// A Mac without turns: the first request, the running turn's newest steps, and the latest result's words.
  static func fallback(_ detail: ReadTaskDetail) -> [TalkPiece] {
    var pieces: [TalkPiece] = []
    if let original = detail.originalRequest {
      pieces.append(original.label.map { .bubble(text: "\($0.action) · \($0.topic)", generated: generatedIcon($0.action)) }
        ?? .bubble(text: original.text, generated: nil))
    }
    if let turn = detail.currentTurn, let activity = turn.activity, !activity.isEmpty {
      pieces.append(.steps(turnID: turn.turnID, activity.prefix(newestSteps).reversed().enumerated().map { index, step in
        ReadTaskStepRow(id: Int64(index + 1), kind: step.rowKind, tool: nil, target: step.target, state: step.state.rowState, at: step.at, durationMs: nil,
                        added: nil, removed: nil)
      }))
    } else if let result = detail.latestResult, !result.text.isEmpty {
      pieces.append(.reply(turnID: result.turnID ?? "result", markdown: result.text))
      if let pull = result.pullRequest {
        pieces.append(.pullRequest(turnID: result.turnID ?? "result", pull))
      }
    }
    return pieces
  }
}

extension ReadTaskActivityStep {
  var rowKind: ReadTaskStepRow.Kind {
    switch kind {
    case .read: .read
    case .list: .list
    case .search: .search
    case .edit: .edit
    case .add: .create
    case .delete: .delete
    case .rename: .rename
    case .run: .run
    case .tool: .tool
    }
  }
}

extension ReadTaskActivityStep.State {
  var rowState: ReadTaskStepRow.State {
    switch self {
    case .running: .running
    case .done: .done
    case .failed: .failed
    }
  }
}
