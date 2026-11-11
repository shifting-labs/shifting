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
import SwiftUI

struct RequestInspectionView: View {
  @Environment(CompanionSyncService.self) private var sync
  let requestID: UUID
  @State private var error: String?

  private var entry: OutboxEntry? {
    sync.outbox.visibleEntries.first { $0.id == requestID }
  }

  private var addresses: [ReadAddress] {
    guard let entry, entry.permitsInspection(using: sync.activeGrant(entry.request.destinationMacID)), let query = entry.inspectionQuery else { return [] }
    return [ReadAddress(macID: entry.request.destinationMacID, query: query)]
  }

  var body: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 16) {
        if let entry {
          let presentation = RequestPresentation(entry: entry)
          Text(entry.title).font(.title2.weight(.semibold))
          OriginLabel(macID: entry.request.destinationMacID)
          Surface {
            Text(presentation.title).font(.headline)
            Text(presentation.detail)
            if let number = entry.originalPullRequestNumber {
              Text("Pull request #\(number)").font(.subheadline)
            }
            if let receipt = entry.receipt {
              Text(receipt.message).font(.subheadline)
            }
            Text("Requested \(entry.request.createdAt.formatted())").font(.caption).foregroundStyle(.secondary)
          }
          Text("This view only reads current source details. It does not establish what this request did or send the action again.")
            .font(.footnote).foregroundStyle(.secondary)
          if let input = entry.originalInput {
            Surface {
              Text("Original input").font(.headline)
              Text(String(input.prefix(2000))).textSelection(.enabled)
              if input.count > 2000 {
                Text("Original input shortened here.").font(.caption).foregroundStyle(.secondary)
              }
            }
          }
          if let address = addresses.first {
            let read = sync.reads.state(address.query, macID: address.macID)
            ReadStatusView(state: read)
            if let data = entry.inspectionData(in: read) {
              RequestInspectionContent(data: data)
            } else if read.data != nil {
              Text("The received details do not match this request's original source. Check its outcome on the owning Mac.")
                .foregroundStyle(.orange)
            }
          } else {
            Text(entry.inspectionQuery == nil
              ? "The exact source was not saved with this request. Check its outcome on the owning Mac; no replacement source has been chosen."
              : "The original Mac pairing is unavailable. Reconnect it to inspect this request's source.")
              .foregroundStyle(.secondary)
          }
          if entry.canReview() {
            Surface {
              if let reviewed = entry.reviewedAt() {
                Label("Reviewed on this iPhone", systemImage: "eye")
                Text(reviewed.formatted()).font(.caption).foregroundStyle(.secondary)
              } else {
                Button("Mark as reviewed") {
                  do { try sync.outbox.markReviewed(entry); error = nil }
                  catch { self.error = (error as? OutboxError)?.localizedDescription ?? "The review note could not be saved." }
                }
              }
              Text("The outcome remains unknown. This local note does not complete, resend, or remove the request.")
                .font(.footnote).foregroundStyle(.secondary)
              if let error {
                Text(error).font(.footnote).foregroundStyle(.orange)
              }
            }
          }
        } else {
          Text("This request is not available in the current iCloud account.").foregroundStyle(.secondary)
        }
      }.padding(16)
    }
    .background(CompanionStyle.background)
    .safeAreaInset(edge: .top, spacing: 0) { CompanionDetailHeader(title: "Inspect request") }
    .toolbar(.hidden, for: .navigationBar)
    .modifier(ReadPolling(addresses: addresses))
    .modifier(ReadRefresh(addresses: addresses))
  }
}

/// Deliberately renders facts rather than the source screen's execution controls.
struct RequestInspectionContent: View {
  let data: ReadData

  var body: some View {
    Surface {
      switch data {
      case let .pullRequest(value):
        Text(value.title).font(.headline)
        LabeledContent("Current PR status", value: value.state.capitalized)
        Text(value.body).textSelection(.enabled)
        if let review = value.privateReview {
          LabeledContent("Current private review", value: review.state.capitalized)
        }
        if value.truncated || !value.linksComplete {
          shortened
        }
      case let .task(value):
        Text(value.title).font(.headline)
        LabeledContent("Current task status", value: value.state.capitalized)
        if let turn = value.currentTurn {
          LabeledContent("Current turn", value: turn.state.capitalized)
        }
        if let result = value.latestResult {
          Text("Latest result").font(.subheadline.weight(.semibold))
          Text(result.text).textSelection(.enabled)
          if result.truncated {
            shortened
          }
        }
        if !value.decisions.isEmpty {
          Text("A decision is waiting on the task. This inspection view cannot answer it.").font(.footnote)
        }
        if value.truncated {
          shortened
        }
      case let .messages(value):
        Text(value.conversation.title).font(.headline)
        Text("Recent conversation messages may include later work.").font(.footnote).foregroundStyle(.secondary)
        ForEach(value.messages.suffix(10), id: \.id) { message in
          Text(message.text).textSelection(.enabled)
          if message.truncated {
            shortened
          }
        }
        if value.truncated || value.messages.count > 10 {
          shortened
        }
      case let .workItem(value):
        Text(value.title).font(.headline)
        LabeledContent("Current work item status", value: value.state.capitalized)
        Text(value.acceptanceCriteria).textSelection(.enabled)
        ForEach(value.taskLinks, id: \.taskID) { task in
          Text("\(task.title) · \(task.state.capitalized)")
        }
        if value.truncated {
          shortened
        }
      case let .taskResults(value):
        Text("Current workspace results").font(.headline)
        Text("These results do not identify which task, if any, this request started.").font(.footnote).foregroundStyle(.secondary)
        if value.results.isEmpty {
          Text("No recent result was returned. This does not prove the request was not executed.")
        }
        ForEach(value.results.prefix(10), id: \.taskID) { result in
          Text("\(result.title) · \(result.state.capitalized)")
          if let text = result.text {
            Text(text).textSelection(.enabled)
          }
          if result.truncated {
            shortened
          }
        }
        if value.truncated || value.results.count > 10 {
          shortened
        }
      default:
        Text("Inspect the request's source on its owning Mac.")
      }
    }
  }

  private var shortened: some View {
    Text("Some details are omitted here. The owning Mac has the full view.").font(.caption).foregroundStyle(.secondary)
  }
}
