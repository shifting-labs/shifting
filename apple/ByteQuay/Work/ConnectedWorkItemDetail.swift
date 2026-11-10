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

struct ConnectedWorkItemDetail: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let macID: UUID
  let workspaceID: String
  let workItemID: String
  @State private var sending = false
  @State private var queued = false
  @State private var changed = false

  private var address: ReadAddress {
    ReadAddress(macID: macID, query: .workItem(workspaceID: workspaceID, workItemID: workItemID))
  }

  private var state: ReadViewState {
    sync.reads.state(address.query, macID: macID)
  }

  private var detail: ReadWorkItemDetail? {
    if case let .workItem(value) = state.data {
      return value
    }
    return nil
  }

  private var startContext: WorkItemStart? {
    guard let grant = sync.activeGrant(macID) else { return nil }
    return try? WorkItemStart(read: state, address: address, grant: grant)
  }

  var body: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 16) {
        Text(detail?.title ?? "Work item").font(.title2.weight(.bold))
        if let repository = store.repositories.first(where: { $0.macID == macID && $0.id == workspaceID }) {
          Text(repository.name).font(.caption).foregroundStyle(.secondary)
        }
        OriginLabel(macID: macID)
        ReadStatusView(state: state)
        if let detail {
          WorkStatusCard(color: CompanionStyle.accent) {
            LabeledContent("Status", value: detail.state.capitalized)
            LabeledContent("Priority", value: detail.priority.capitalized)
            LabeledContent("Type", value: detail.isEpic ? "Epic" : detail.kind.capitalized)
            LabeledContent("Completion", value: detail.completionRule == "MERGED_DELIVERY" ? "Merged delivery" : "Accepted result")
          }
          WorkSectionHeading(title: "ACCEPTANCE CRITERIA")
          Surface {
            Text(detail.acceptanceCriteria.isEmpty ? "No acceptance criteria provided." : detail.acceptanceCriteria).textSelection(.enabled)
            if detail.truncated {
              Text("Some text or links were shortened for iPhone. The Mac keeps the full context.").font(.caption).foregroundStyle(.secondary)
            }
          }
          if detail.source != .local || !detail.sourceBody.isEmpty {
            Surface {
              Text(detail.sourceLabel.isEmpty ? "Source" : detail.sourceLabel).font(.headline)
              if !detail.sourceTitle.isEmpty {
                Text(detail.sourceTitle).font(.subheadline.weight(.semibold))
              }
              if !detail.sourceBody.isEmpty {
                Text(detail.sourceBody).textSelection(.enabled)
              }
              if detail.sourceTruncated {
                Text("Source text shortened for iPhone.").font(.caption).foregroundStyle(.secondary)
              }
            }
          }
          Surface {
            let captured = startContext
            Text(detail.startAvailability.explanation).font(.footnote).foregroundStyle(.secondary)
            if detail.startAvailability == .available {
              Button(detail.startTitle) { start(captured) }
                .buttonStyle(.borderedProminent).disabled(captured == nil || sending || queued)
              if captured == nil {
                Text("Wait for a fresh update from this Mac before starting.").font(.caption).foregroundStyle(.secondary)
              }
            }
            if changed {
              Text("The item, its source, or pairing changed. Review the current details before starting.").font(.footnote).foregroundStyle(.orange)
            }
            if queued {
              Text("Saved on this iPhone. Follow Request status for the Mac's acknowledgement.").font(.footnote)
            }
            NavigationLink("Request status") { RequestOutboxView(macID: macID) }
            if let message = sync.message {
              Text(message).font(.footnote).foregroundStyle(.secondary)
            }
          }
          if !detail.taskLinks.isEmpty {
            Surface {
              Text("Linked tasks").font(.headline)
              ForEach(detail.taskLinks, id: \.taskID) { link in
                NavigationLink {
                  ConnectedTaskDetail(taskID: link.taskID, macID: macID, workspaceID: workspaceID)
                } label: {
                  VStack(alignment: .leading, spacing: 4) {
                    Text(link.title)
                    Text(link.state == "OPEN" ? "Open task" : "Finalized task · \(link.state.capitalized)").font(.caption).foregroundStyle(.secondary)
                  }
                }
              }
            }
          }
          if !detail.pullRequestLinks.isEmpty {
            Surface {
              Text("Linked pull requests").font(.headline)
              ForEach(detail.pullRequestLinks) { link in
                NavigationLink("#\(link.number) · \(link.title)") {
                  NavigationPullRequestView(target: ReadNavigationTarget(kind: "pullRequest", page: nil, workspaceID: workspaceID, section: nil, taskID: nil,
                                                                         hostingAccountID: link.hostingAccountID, hostingRepositoryID: link.hostingRepositoryID, number: link.number), macID: macID)
                }
              }
            }
          }
          if detail.epicID != nil || !detail.contextLinks.isEmpty || !detail.blockedBy.isEmpty {
            Surface {
              Text("Related work").font(.headline)
              if let epicID = detail.localEpicID {
                itemLink("Parent Epic", id: epicID)
              } else if detail.epicID != nil {
                Text("View the source Epic on your Mac.").font(.footnote).foregroundStyle(.secondary)
              }
              ForEach(detail.contextLinks, id: \.workItemID) { link in itemLink(link.title, id: link.workItemID) }
              ForEach(detail.blockedBy, id: \.self) { id in itemLink("Blocking work item", id: id) }
            }
          }
        }
      }.padding(16)
    }
    .background(CompanionStyle.background)
    .navigationTitle("Work item").navigationBarTitleDisplayMode(.inline)
    .modifier(ReadPolling(addresses: [address]))
    .modifier(ReadRefresh(addresses: [address]))
  }

  private func itemLink(_ title: String, id: String) -> some View {
    NavigationLink(title) { ConnectedWorkItemDetail(macID: macID, workspaceID: workspaceID, workItemID: id) }
  }

  private func start(_ captured: WorkItemStart?) {
    guard !sending, !queued else { return }
    guard let captured, captured.matches(read: state, address: address, grant: sync.activeGrant(macID)) else { changed = true; return }
    sending = true
    changed = false
    Task {
      guard captured.matches(read: state, address: address, grant: sync.activeGrant(macID)) else { changed = true; sending = false; return }
      queued = await sync.send(captured.operation, macID: captured.macID, store: store) != nil
      sending = false
    }
  }
}
