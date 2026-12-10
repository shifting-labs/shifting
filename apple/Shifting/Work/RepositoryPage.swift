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

import SwiftUI

/// A repository from the Work home: its pull requests and its work items, under one header.
struct RepositoryPage: View {
  enum Tab: Hashable { case pulls, work }

  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let route: RepositoryRoute
  @State private var tab = Tab.pulls

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let repository = store.repositories.first { $0.scopedID == route.repository }
    let host = repository?.provider == "GITLAB" ? "GitLab" : "GitHub"
    let line = repository.map { "\(host) · \(feed.mac($0.macID).name)" }
    VStack(spacing: 0) {
      SlateHeader(title: repository?.name ?? "", subtitle: line) { SlateBackButton() } trailing: {
        Color.clear.frame(width: 44, height: 44)
      }
      UnderlineTabs(tabs: [(Tab.pulls, "Pull requests"), (.work, "Work items")], chosen: $tab)
      switch tab {
      case .pulls: PullRequestList(route: PullRequestListRoute(list: .all, repository: route.repository), inRepository: true)
      case .work: IssueList(repository: route.repository)
      }
    }
    .background(Slate.background)
    .toolbar(.hidden, for: .navigationBar)
  }
}
