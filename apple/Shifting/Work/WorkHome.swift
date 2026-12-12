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

/// Work: My work (pull requests, issues, tasks), the watched repositories and Recent, with the Mac filter, and New task beside
/// the areas at the bottom.
struct WorkHome: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
  @Environment(Overlays.self) private var overlays

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    ScrollView {
      VStack(alignment: .leading, spacing: 24) {
        VStack(alignment: .leading, spacing: 12) {
          Text("Work").slateText(.h2).foregroundStyle(Slate.foreground).accessibilityAddTraits(.isHeader)
          ConnectionLine(macs: store.selectedMacID.map { [feed.mac($0)] } ?? feed.macs)
        }
        ICloudNotice()
        ServerNotice()
        if feed.isWaitingForMacs {
          LoadingCards()
        } else if feed.macs.isEmpty {
          NoMacs()
        } else {
          content(feed)
        }
      }
      .padding(.horizontal, 16).padding(.bottom, 16)
    }
    .foldsAreas(shell)
    // The menu covers the whole title, or its first letter would show past the menu's corner.
    .areaBar(background: Slate.background) { TopBar {} middle: {} trailing: { MacFilterButton(menuTop: 40) } }
    .safeAreaInset(edge: .bottom, spacing: 0) {
      AreaDockBar(area: .work, backdrop: Slate.background) {
        if !feed.macs.isEmpty {
          SlateIconButton(icon: "plus", label: String(localized: "New task")) { NewTaskSheet.present(overlays: overlays, feed: feed, store: store) }.slateBar()
        }
      }
    }
    .background(Slate.background)
    .toolbar(.hidden, for: .navigationBar)
    .modifier(ReadPolling(addresses: feed.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
    .modifier(ReadPolling(addresses: Self.countReads(store, macs: feed.macs.map(\.id)), interval: .seconds(120)))
  }

  /// What My work counts, read here so a count is right before its list has been opened: yours and those asking for your
  /// review from each repository's first page, as Home does, the Macs' open work items, and how many tasks each has open.
  static func countReads(_ store: AppStore, macs: [UUID]) -> [ReadAddress] {
    store.repositories.filter { store.canRead($0) }.map(PullRequestList.firstPage) + IssueList.trackedReads(store)
      + macs.map { ReadAddress(macID: $0, query: .openTasks(page: 1, pageSize: OpenTaskPages.pageSize, search: nil)) }
  }

  /// The Macs' first Open page, as the Tasks page reads it, for how many tasks are open beyond the ones their status shows.
  private static func openTasks(_ macs: [UUID], store: AppStore, sync: CompanionSyncService) -> OpenTaskPages {
    OpenTaskPages(macs: macs, pages: 1, search: nil, shown: Set(store.tasks.map(\.scopedID))) { address in
      if case let .openTasks(page) = sync.reads.state(address.query, macID: address.macID).data {
        page
      } else {
        nil
      }
    }
  }

  @ViewBuilder private func content(_ feed: Feed) -> some View {
    let macs = Set(feed.macs.map(\.id)).filter { store.selectedMacID == nil || $0 == store.selectedMacID }
    let pulls = store.pullRequests.filter { macs.contains($0.macID) && $0.state == .open && ($0.isMine || $0.reviewRequested) }
    let pullReads = store.repositories.filter { macs.contains($0.macID) && store.canRead($0) }.map(PullRequestList.firstPage)
    let tasks = store.tasks.filter { macs.contains($0.macID) }
    let needs = tasks.filter { $0.status == .needsInput }.count
    // The Tasks page's Needs you, Running and Open: what is still open, not what finished today.
    let open = Self.openTasks(Array(macs), store: store, sync: sync)
    let active = tasks.filter { $0.status == .needsInput || $0.status == .running }.count + open.total
    if case let .signIn(macID, provider)? = sync.signInGap(store.repositories.filter { macs.contains($0.macID) && !store.canRead($0) }) {
      MacSignInNotice(macID: macID, provider: provider)
    }
    // A count still being read shows none rather than a number that is about to change; sample data is never read.
    let reading = { (addresses: [ReadAddress]) in !store.isPreview && sync.macListGap(addresses) == .loading }
    section("My work") {
      tile("Pull requests", icon: "git-pull-request", count: reading(pullReads) ? nil : pulls.count) {
        shell.workPath.append(PullRequestListRoute())
      }
      SlateDivider()
      let work = store.workItems.filter { macs.contains($0.macID) && !$0.isClosed }
      tile("Work items", icon: "notebook-pen", count: work.count, ready: work.filter(\.asksToClose).count) {
        shell.workPath.append(WorkListRoute.issues)
      }
      SlateDivider()
      tile("Tasks", icon: "square-terminal", count: reading(open.addresses) ? nil : active, needs: needs) {
        shell.workPath.append(WorkListRoute.tasks)
      }
    }
    let recent = Array(store.filteredPullRequests(section: .recent).filter { macs.contains($0.macID) }.prefix(4))
    if !recent.isEmpty {
      section("Recent") {
        ForEach(Array(recent.enumerated()), id: \.element.scopedID) { index, pull in
          if index > 0 {
            SlateDivider()
          }
          Button { shell.workPath.append(pull) } label: {
            PullRequestRow(pullRequest: pull, visit: store.recentVisit(for: pull))
          }
          .buttonStyle(.plain)
        }
      }
    }
    let repositories = store.repositories.filter { macs.contains($0.macID) && store.canRead($0) }
    if !repositories.isEmpty {
      section("Repositories") {
        ForEach(Array(repositories.enumerated()), id: \.element.scopedID) { index, repository in
          let mac = feed.mac(repository.macID)
          if index > 0 {
            SlateDivider()
          }
          Button { shell.workPath.append(RepositoryRoute(repository: repository.scopedID)) } label: {
            HStack(spacing: 12) {
              // Like the tiles above, it leaves the width to the words at the largest sizes.
              Avatar(repository: repository.name, size: 32).dynamicTypeSize(...DynamicTypeSize.xxxLarge)
              VStack(alignment: .leading, spacing: 0) {
                Text(repository.name).slateText(.ui).foregroundStyle(Slate.foreground)
                FlowRow(spacing: 4, lineSpacing: 0) {
                  Text("\(repository.provider == "GITLAB" ? "GitLab" : "GitHub") ·")
                  HStack(spacing: 4) {
                    DesignIcon(mac.icon, size: 14)
                    Text(mac.name)
                  }
                }
                .slateCaption()
              }
              .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
              DesignIcon("chevron-right", size: 16).foregroundStyle(Slate.mutedForeground)
            }
            .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52)
            .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .accessibilityElement(children: .combine)
        }
      }
    }
  }

  private func section(_ title: LocalizedStringKey, @ViewBuilder rows: () -> some View) -> some View {
    VStack(alignment: .leading, spacing: 12) {
      Text(title).slateText(.h4).foregroundStyle(Slate.foreground).accessibilityAddTraits(.isHeader)
      SlateCard { rows() }
    }
  }

  private func tile(_ title: String, icon: String, count: Int?, needs: Int = 0, ready: Int = 0, open: @escaping () -> Void) -> some View {
    Button(action: open) {
      ListRow(icon: icon, tint: Slate.foreground, tile: true, chevron: true) {
        Text(title)
      } trailing: {
        if needs > 0 {
          SlateBadge(text: String(needs), icon: "circle-alert", tint: Slate.warningText)
            .accessibilityElement(children: .ignore).accessibilityLabel("\(needs) need you")
        }
        if ready > 0 {
          SlateBadge(text: String(ready), icon: "circle-check", tint: Slate.successText)
            .accessibilityElement(children: .ignore).accessibilityLabel("\(ready) ready to close")
        }
        if let count {
          Text(String(count)).slateText(.muted).monospacedDigit().foregroundStyle(Slate.mutedForeground)
        }
      }
    }
    .buttonStyle(.plain)
  }
}

/// "Show work from": all Macs or one, as a ghost button with the chosen Mac's icon, or the grid for all of them.
struct MacFilterButton: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  /// Where its menu starts on the page.
  var menuTop: CGFloat = 48

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let mac = store.selectedMacID.map { feed.mac($0) }
    let label = mac?.name ?? feed.allComputers
    SlateIconButton(icon: mac?.icon ?? "layout-grid", label: String(localized: "Show work from \(label)")) { open(feed) }
  }

  private func open(_ feed: Feed) {
    let all = MenuList.Option(id: "all", icon: "layout-grid", label: feed.allComputers, checked: store.selectedMacID == nil) { pick(nil) }
    let macs = feed.macs.map { mac in
      MenuList.Option(id: mac.id.uuidString, icon: mac.icon, label: mac.name, sub: mac.isHost ? String(localized: "On your server") : mac.online ? nil : mac.label(),
                      warns: mac.needsUpdate, checked: store.selectedMacID == mac.id, mark: mac.isHost) { pick(mac.id) }
    }
    overlays.popover(.top, top: menuTop) { MenuList(title: String(localized: "Show work from"), options: [all] + macs) }
  }

  private func pick(_ macID: UUID?) {
    store.selectedMacID = macID
    overlays.dismiss()
  }
}
