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
import ByteQuaySync
import Foundation

struct RequestPresentation {
  let title: String
  let detail: String

  init(entry: OutboxEntry, now: Date = .now) {
    switch entry.state(now: now) {
    case .localUnsent:
      title = String(localized: "Saved on this iPhone")
      detail = String(localized: "Waiting to send this request to iCloud.")
    case .deliveryUnconfirmed:
      title = String(localized: "Delivery unconfirmed")
      detail = String(localized: "The save response was lost. Retrying delivers the same request; it does not create another action.")
    case .cloudSubmitted:
      title = String(localized: "In iCloud · Waiting for Mac")
      detail = String(localized: "The destination Mac has not acknowledged this request yet.")
    case .accepted:
      title = String(localized: "Accepted by Mac")
      detail = String(localized: "The Mac is handling this request. Its result is not confirmed yet.")
    case .completed:
      switch entry.receipt?.result?.outcome {
      case .merged:
        title = String(localized: "Pull request merged")
        detail = String(localized: "The hosting service confirmed the merge.")
      case .mergeQueued:
        title = String(localized: "Merge queued")
        detail = String(localized: "The hosting service accepted the queue request. Check the PR for its current merge status.")
      case .autoMergeEnabled:
        title = String(localized: "Automatic merge enabled")
        detail = String(localized: "The hosting service is waiting for merge requirements. Queue entry and merge are not yet confirmed.")
      case .closed:
        title = String(localized: "Pull request closed")
        detail = String(localized: "The hosting service confirmed the close action.")
      case .approved:
        title = String(localized: "Pull request approved")
        detail = String(localized: "The approval was published to the hosting service.")
      case nil:
        title = String(localized: "Dispatched by Mac")
        detail = String(localized: "The Mac handled the command. Follow the task, review, or Assistant for its result.")
      }
    case .rejected:
      title = String(localized: "Rejected by Mac")
      detail = String(localized: "Read the Mac's reason and refresh the source before sending a new request.")
    case .uncertain:
      title = String(localized: "Outcome unknown")
      detail = String(localized: "The action may have happened. Check its result on the owning Mac or PR before sending another request.")
    case .expiredUnsent:
      title = String(localized: "Expired before sending")
      detail = String(localized: "This request stayed on this iPhone and was not sent. Review the current source before starting again.")
    case .outcomeUnknown:
      title = String(localized: "Delivery expired · Outcome unknown")
      detail = String(localized: "Delivery was attempted but no Mac result arrived. The deadline does not prove the action failed; check before sending another request.")
    }
  }
}

extension OutboxEntry {
  var originalInput: String? {
    switch request.operation {
    case let .assistantMessage(_, text, _), let .startTask(_, text), let .continueTask(_, _, _, text), let .steer(_, text): text
    default: nil
    }
  }

  var originalPullRequestNumber: Int64? {
    switch request.operation {
    case let .startReview(target), let .writePullRequest(_, target): target.number
    default: nil
    }
  }

  var statusTitle: String {
    RequestPresentation(entry: self).title
  }

  func pullRequest(in requests: [PullRequestSummary]) -> PullRequestSummary? {
    // The receipt names the Mac's own row for the pull request; the phone keys pull requests by workspace and number.
    guard case let .writePullRequest(_, target) = request.operation, let result = receipt?.result, result.kind == .pullRequest else { return nil }
    return requests.first { row in
      row.macID == request.destinationMacID && row.workspaceID == target.workspaceID && row.hostingAccountID == target.hostingAccountID
        && Int64(row.number) == target.number
    }
  }
}

extension OutboxEntry {
  var title: String {
    switch request.operation {
    case .assistantMessage: "Assistant message"
    case .startTask: "Start task"
    case .startWorkItem: "Start work item task"
    case .continueTask: "Task follow-up"
    case .startReview: "Start private review"
    case let .writePullRequest(action, _): "\(action.rawValue.capitalized) pull request"
    case .stop: "Stop turn"
    case .steer: "Steer turn"
    case .replyToDecision: "Decision response"
    }
  }
}
