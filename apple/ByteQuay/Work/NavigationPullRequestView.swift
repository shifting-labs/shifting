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

/// A signed display message can offer navigation only to the phone that sent its known original request.
struct NavigationPullRequestView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let target: ReadNavigationTarget
  let macID: UUID
  @State private var visible = false
  private var query: ReadQuery {
    .pullRequest(workspaceID: target.workspaceID ?? "", number: target.number ?? 0)
  }

  private var request: PullRequestSummary? {
    guard case let .pullRequest(detail) = sync.reads.state(query, macID: macID).data,
          case let .catalog(catalog) = sync.reads.state(.catalog, macID: macID).data else { return nil }
    return Self.summary(target: target, macID: macID, detail: detail, catalog: catalog)
  }

  /// A target that names no hosting account, such as a task's own pull request, is bound by its workspace's catalog entry alone.
  static func summary(target: ReadNavigationTarget, macID: UUID, detail: ReadPullRequestDetail, catalog: ReadCatalog) -> PullRequestSummary? {
    guard let workspaceID = target.workspaceID, detail.workspaceID == workspaceID, detail.number == target.number,
          target.hostingAccountID.map({ $0 == detail.hostingAccountID }) ?? true,
          target.hostingRepositoryID.map({ $0 == detail.hostingRepositoryID }) ?? true,
          let id = detail.id,
          let workspace = catalog.workspaces.first(where: { $0.id == workspaceID && $0.hostingAccountID == detail.hostingAccountID && $0.hostingRepositoryID == detail.hostingRepositoryID }) else { return nil }
    return PullRequestSummary(id: String(id), macID: macID, workspaceID: workspaceID, repository: workspace.repository,
                              hostingAccountID: String(detail.hostingAccountID), provider: detail.provider, serverHost: detail.serverHost, number: detail.number,
                              title: detail.title, author: detail.author, reviewRequester: nil, requestedReviewers: detail.requestedReviewers,
                              reviewRequested: false, isMine: false, isWatched: workspace.watched, state: PullRequestState(rawValue: detail.state.lowercased()) ?? .unknown,
                              summary: detail.body, checksSummary: "Open to refresh", headSHA: detail.expectedHead ?? "", updatedAt: Date(timeIntervalSince1970: Double(detail.validatedAt) / 1000),
                              expiresAt: detail.cardExpiresAt.map { Date(timeIntervalSince1970: Double($0) / 1000) })
  }

  var body: some View {
    Group {
      if let request {
        ConnectedPullRequestDetail(request: request, polls: false)
          .onAppear { store.rememberOpenedPullRequest(request) }
          .onChange(of: request) { _, value in store.rememberOpenedPullRequest(value) }
      } else {
        VStack(spacing: 0) {
          CompanionDetailHeader(title: "Pull request #\(target.number ?? 0)", subtitle: store.macName(macID))
          ScrollView {
            VStack(alignment: .leading, spacing: 16) {
              ReadStatusView(state: sync.reads.state(query, macID: macID))
              ReadStatusView(state: sync.reads.state(.catalog, macID: macID))
              Text("The exact repository and hosting account must be available on this Mac before opening the PR.").font(.footnote).foregroundStyle(.secondary)
            }.padding(16)
          }
        }
      }
    }
    .modifier(ReadPolling(addresses: visible ? [ReadAddress(macID: macID, query: query), ReadAddress(macID: macID, query: .catalog)] : []))
    .onAppear { visible = true }
    .onDisappear { visible = false }
  }
}
