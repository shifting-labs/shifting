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

/// Work: My work (pull requests, issues, tasks), the watched repositories and Recent, with the Mac filter and New task.
struct WorkHome: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
  @Environment(Overlays.self) private var overlays

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    ScrollView {
      VStack(alignment: .leading, spacing: 8) {
        Text("Work").shFont(34, 41, weight: .bold, relativeTo: .largeTitle).foregroundStyle(SH.fg)
          .padding(.horizontal, 4).padding(.top, 6).accessibilityAddTraits(.isHeader)
        if let line = feed.syncLine {
          HStack(spacing: 6) {
            DesignIcon(line.icon, size: 13)
            Text(line.text)
          }
          .shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2).padding(.horizontal, 4)
        }
        ICloudNotice()
        if feed.isWaitingForMacs {
          LoadingCards().padding(.top, 8)
        } else if feed.macs.isEmpty {
          NoMacs()
        } else {
          content(feed)
        }
      }
      .padding(.horizontal, 16).padding(.bottom, 88)
    }
    .areaBar(background: SH.grouped) { TopBar(area: .work) { EmptyView() } trailing: { MacFilterButton() } }
    .background(SH.grouped)
    .toolbar(.hidden, for: .navigationBar)
    .overlay(alignment: .bottomTrailing) {
      if !feed.macs.isEmpty, !shell.keyboardVisible {
        Button { NewTaskSheet.present(overlays: overlays, feed: feed, store: store) } label: {
          HStack(spacing: 8) {
            DesignIcon("plus", size: 19)
            Text("New task")
          }
          .shFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(SH.fg)
          .padding(.leading, 14).padding(.trailing, 18).frame(minHeight: 48)
          .glass(in: Capsule())
        }
        .buttonStyle(.plain)
        .padding(.trailing, 16).padding(.bottom, 16)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
      }
    }
    .modifier(ReadPolling(addresses: feed.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
    .modifier(ReadPolling(addresses: Self.countReads(store), interval: .seconds(120)))
  }

  /// What My work counts, read here so a count is right before its list has been opened: yours and those asking for your
  /// review from each repository's first page, as Home does, and the Macs' open work items.
  static func countReads(_ store: AppStore) -> [ReadAddress] {
    store.repositories.filter { $0.isVisible && store.canRead($0) }.map(PullRequestList.firstPage) + IssueList.trackedReads(store)
  }

  @ViewBuilder private func content(_ feed: Feed) -> some View {
    let macs = Set(feed.macs.map(\.id)).filter { store.selectedMacID == nil || $0 == store.selectedMacID }
    let pulls = store.pullRequests.filter { macs.contains($0.macID) && $0.state == .open && ($0.isMine || $0.reviewRequested) }
    let tasks = store.tasks.filter { macs.contains($0.macID) }
    let needs = tasks.filter { $0.status == .needsInput }.count
    heading("My work")
    GroupedSection {
      tile("Pull requests", icon: "git-pull-request", color: SH.color(0x7C3AED, 0x7C3AED), count: pulls.count) {
        shell.workPath.append(PullRequestListRoute())
      }
      tile("Issues", icon: "circle-dot", color: SH.color(0x1F883D, 0x1F883D), count: store.workItems.filter { macs.contains($0.macID) && !$0.isClosed }.count) {
        shell.workPath.append(WorkListRoute.issues)
      }
      tile("Tasks", icon: "square-terminal", color: SH.color(0x0969DA, 0x0969DA), count: tasks.count, badge: needs) {
        shell.workPath.append(WorkListRoute.tasks)
      }
    }
    let recent = Array(store.filteredPullRequests(section: .recent).filter { macs.contains($0.macID) }.prefix(4))
    if !recent.isEmpty {
      heading("Recent")
      VStack(spacing: 0) {
        ForEach(recent, id: \.scopedID) { pull in
          Button { shell.workPath.append(pull) } label: {
            PullRequestRow(pullRequest: pull, visit: store.recentVisit(for: pull)).rowSeparator(inset: 0)
          }
          .buttonStyle(.plain)
        }
      }
      .clipShape(RoundedRectangle(cornerRadius: 14))
    }
    let repositories = store.repositories.filter { macs.contains($0.macID) && $0.isVisible && store.canRead($0) }
    if !repositories.isEmpty {
      heading("Repositories")
      GroupedSection {
        ForEach(repositories, id: \.scopedID) { repository in
          let mac = feed.mac(repository.macID)
          Button { shell.workPath.append(PullRequestListRoute(list: .all, repository: repository.scopedID)) } label: {
            HStack(spacing: 12) {
              Avatar(repository: repository.name, size: 30)
              VStack(alignment: .leading, spacing: 1) {
                Text(repository.name).shFont(17, 22).foregroundStyle(SH.fg)
                HStack(spacing: 6) {
                  Text("\(repository.provider == "GITLAB" ? "GitLab" : "GitHub") ·")
                  DesignIcon(mac.icon, size: 14).foregroundStyle(mac.color).padding(.trailing, -1)
                  Text(mac.name)
                }
                .shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
              }
              .frame(maxWidth: .infinity, alignment: .leading)
              DesignIcon("chevron-right", size: 17).foregroundStyle(SH.fg3)
            }
            .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 52)
            .contentShape(Rectangle()).rowSeparator()
          }
          .buttonStyle(.plain)
          .accessibilityElement(children: .combine)
        }
      }
    }
  }

  private func heading(_ title: LocalizedStringKey) -> some View {
    Text(title).shFont(22, 28, weight: .bold, relativeTo: .title2).foregroundStyle(SH.fg)
      .padding(.horizontal, 4).padding(.top, 16).padding(.bottom, 2).accessibilityAddTraits(.isHeader)
  }

  private func tile(_ title: String, icon: String, color: Color, count: Int, badge: Int = 0, open: @escaping () -> Void) -> some View {
    Button(action: open) {
      GroupedRow(title: title, chevron: true) { IconTile(icon: icon, color: color) } trailing: {
        if badge > 0 {
          Text(String(badge)).shFont(13, 22, weight: .bold, relativeTo: .footnote).foregroundStyle(SH.warn)
            .padding(.horizontal, 7).frame(minWidth: 22, minHeight: 22).background(SH.warnTint, in: Capsule())
            .accessibilityLabel("\(badge) need you")
        }
        Text(String(count)).shFont(17, 22).monospacedDigit().foregroundStyle(SH.fg2)
      }
    }
    .buttonStyle(.plain)
  }
}

/// "Show work from": all Macs or one, as a round glass button with the chosen Mac's icon, or the grid for all of them.
struct MacFilterButton: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let mac = store.selectedMacID.map { feed.mac($0) }
    let label = mac?.name ?? String(localized: "All Macs")
    Button { open(feed) } label: {
      DesignIcon(mac?.icon ?? "layout-grid", size: 19).foregroundStyle(mac?.color ?? SH.fg2)
        .frame(width: 44, height: 44).glass(in: Circle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel("Show work from \(label)")
  }

  private func open(_ feed: Feed) {
    let all = MenuList.Option(id: "all", icon: "layout-grid", label: String(localized: "All Macs"), checked: store.selectedMacID == nil) { pick(nil) }
    let macs = feed.macs.map { mac in
      MenuList.Option(id: mac.id.uuidString, icon: mac.icon, color: mac.color, label: mac.name, sub: mac.online ? nil : mac.label(),
                      subColor: mac.needsUpdate ? SH.warn : SH.fg2, checked: store.selectedMacID == mac.id) { pick(mac.id) }
    }
    overlays.popover(.top, top: 42) { MenuList(title: String(localized: "Show work from"), options: [all] + macs) }
  }

  private func pick(_ macID: UUID?) {
    store.selectedMacID = macID
    overlays.dismiss()
  }
}
