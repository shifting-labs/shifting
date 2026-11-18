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

/// Today's plan as one row: the count and the next item to do. It opens to the items, each ticking off with its checkbox and
/// expanding to say more and offer one action. Without a plan yet it holds the row's place, so the cards below don't move.
struct TodayCard: View {
  let today: Feed.Today?
  var reveal: (String) -> Void = { _ in }
  @State private var expanded = false
  @State private var open: String?

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      if let today {
        Button { expanded.toggle() } label: { head(today) }
          .buttonStyle(.plain)
          .accessibilityLabel("Today, \(today.done)/\(today.items.count) done")
          .accessibilityValue(expanded ? "Expanded" : "Collapsed")
        if expanded {
          VStack(spacing: 0) {
            ForEach(today.items) { item in
              TodayRow(item: item, open: open == item.id) {
                open = open == item.id ? nil : item.id
                if open != nil {
                  // Once the row has grown, so its action lands above the composer.
                  Task { @MainActor in
                    try? await Task.sleep(for: .milliseconds(60))
                    reveal(item.id)
                  }
                }
              }
              .id(item.id)
            }
          }
          .padding(.horizontal, 14).padding(.bottom, 4)
        }
      } else {
        HStack(spacing: 10) {
          DesignIcon("calendar-days", size: 18).foregroundStyle(BQ.fg3)
          Capsule().fill(BQ.pill).frame(width: 120, height: 12)
        }
        .padding(.horizontal, 14).frame(minHeight: 52, alignment: .leading)
        .accessibilityElement().accessibilityLabel("Loading Today")
      }
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(BQ.surface, in: RoundedRectangle(cornerRadius: 18))
    .overlay { RoundedRectangle(cornerRadius: 18).strokeBorder(BQ.line, lineWidth: 1) }
    .clipShape(RoundedRectangle(cornerRadius: 18))
  }

  private func head(_ today: Feed.Today) -> some View {
    HStack(spacing: 10) {
      DesignIcon("calendar-days", size: 18).foregroundStyle(BQ.brandText)
      Text("Today").bqFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(BQ.fg)
      Text(verbatim: "\(today.done)/\(today.items.count)").bqFont(14, 19, relativeTo: .subheadline).monospacedDigit().foregroundStyle(BQ.fg2)
      // The next item to do, while closed.
      Text(expanded ? "" : today.items.first { !$0.done }?.item.title ?? "")
        .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2).lineLimit(1)
        .frame(maxWidth: .infinity, alignment: .leading)
      DesignIcon("chevron-right", size: 17).foregroundStyle(BQ.fg3).rotationEffect(.degrees(expanded ? 90 : 0))
        .animation(.easeOut(duration: 0.16), value: expanded)
    }
    .padding(.horizontal, 14).padding(.vertical, 8)
    .frame(minHeight: 52)
    .contentShape(Rectangle())
  }
}

private struct TodayRow: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  let item: Feed.TodayItem
  let open: Bool
  let toggle: () -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      HStack(alignment: .top, spacing: 2) {
        Button(action: tick) {
          RoundedRectangle(cornerRadius: 7)
            .strokeBorder(item.done ? BQ.brand : BQ.fg3, lineWidth: 1.5)
            .background(item.done ? BQ.brand : .clear, in: RoundedRectangle(cornerRadius: 7))
            .overlay {
              if item.done {
                DesignIcon("check", size: 15).foregroundStyle(.white)
              }
            }
            .frame(width: 22, height: 22)
            .frame(width: 44, height: 48)
        }
        .buttonStyle(.plain).padding(.leading, -11)
        .accessibilityLabel(item.item.title).accessibilityValue(item.done ? "Done" : "Not done")
        .accessibilityAddTraits(.isToggle)
        Button(action: toggle) {
          HStack(alignment: .top, spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
              Text(item.item.title).bqFont(16, 21, relativeTo: .callout)
                .foregroundStyle(item.done ? BQ.fg2 : BQ.fg).strikethrough(item.done, color: BQ.fg2)
              // The icon sits on the subtitle's first line, however many lines it wraps to.
              HStack(alignment: .firstTextBaseline, spacing: 5) {
                DesignIcon(item.kind.icon, size: 13).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 2 }
                Text(verbatim: "\(item.kind.label) · \(meta)").lineLimit(1).truncationMode(.middle)
              }
              .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            DesignIcon("chevron-right", size: 17).foregroundStyle(BQ.fg3).rotationEffect(.degrees(open ? 90 : 0)).padding(.top, 2)
              .animation(.easeOut(duration: 0.16), value: open)
          }
          .padding(.top, 12).padding(.bottom, 10)
          .frame(minHeight: 48)
          .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityHint(open ? "Collapses" : "Expands")
      }
      if open {
        VStack(alignment: .leading, spacing: 10) {
          if let detail = item.item.reference?.title, !detail.isEmpty {
            Text(detail).bqFont(15, 21, relativeTo: .subheadline).foregroundStyle(BQ.fg)
          }
          if !item.item.reason.isEmpty {
            Text(item.item.reason).bqFont(15, 21, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
          }
          action
        }
        .padding(.leading, 35).padding(.bottom, 14)
      }
    }
    .overlay(alignment: .top) { Rectangle().fill(BQ.sep).frame(height: 0.5) }
  }

  /// One short line under the title, as the design has it: where the item lives. The Mac's reason shows when the row opens.
  private var meta: String {
    let reference = item.item.reference
    let repository = reference.flatMap { store.repositoryName(macID: item.mac.id, workspaceID: $0.workspaceID) }
    let place = switch item.kind {
    case .pullRequest: [repository, reference?.number.map { "#\($0)" }].compactMap(\.self).joined(separator: " ")
    case .task: item.mac.name
    case .issue, .todo: repository ?? ""
    }
    return place.isEmpty ? item.mac.name : place
  }

  @ViewBuilder private var action: some View {
    switch item.kind {
    case .pullRequest:
      actionButton("Open pull request", icon: "git-pull-request", primary: false) {
        // That pull request, even when no list on this iPhone has it yet; the whole list only when its repository is unknown.
        if let reference = item.item.reference, let number = reference.number,
           let pull = sync.pullRequest(macID: item.mac.id, workspaceID: reference.workspaceID, number: number, title: reference.title,
                                       account: reference.hostingAccountID, store: store)
        {
          shell.open(pullRequest: pull)
        } else {
          shell.select(.work)
          shell.workPath = NavigationPath([PullRequestListRoute()])
        }
      }
    case .task:
      // The task page reads it from its Mac, so it opens before this iPhone's task list has it.
      actionButton("Open task", icon: "square-terminal", primary: false) {
        if let id = item.item.reference?.taskID {
          shell.show(TaskRoute(macID: item.mac.id, taskID: id))
        }
      }
    case .issue:
      actionButton("Open issue", icon: "circle-dot", primary: false) {
        guard let reference = item.item.reference else { return }
        if let id = reference.workItemID {
          shell.show(IssueRoute(macID: item.mac.id, workspaceID: reference.workspaceID, id: id))
        } else if let number = reference.number, let repository = store.repositoryName(macID: item.mac.id, workspaceID: reference.workspaceID) {
          shell.show(HostIssueRoute(macID: item.mac.id, workspaceID: reference.workspaceID, repository: repository, number: number))
        }
      }
    case .todo:
      // New task with the to-do written in, on its Mac and repository.
      actionButton("Start task", icon: "play", primary: true) {
        overlays.sheet {
          NewTaskSheet(macs: Feed(store: store, sync: sync).macs, mac: item.mac.id, repository: item.item.reference?.workspaceID, prompt: item.item.title)
        }
      }
    }
  }

  /// A done item's action is grayed out and does nothing; unticking it brings the action back.
  private func actionButton(_ title: String, icon: String, primary: Bool, perform: @escaping () -> Void) -> some View {
    Button(action: perform) { Label { Text(title) } icon: { DesignIcon(icon, size: 16) } }
      .buttonStyle(BQButtonStyle(kind: primary ? .primary : .secondary, height: 40, fill: false))
      .disabled(item.done)
  }

  private func tick() {
    let operation = RemoteOperation.markToday(day: item.day, item: item.item.id, done: !item.done)
    Task { await CardSender(store: store, sync: sync, overlays: overlays).send(operation, to: item.mac.id) }
  }
}

/// Your pull requests, reviews asked of you, and tasks still going, as compact rows.
struct MyWorkSection: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
  let feed: Feed

  var body: some View {
    let groups = groups
    let count = store.pullRequests.filter { ($0.isMine && $0.state == .open) || ($0.reviewRequested && $0.state == .open) }.count
    // Like the other sections, it shows only while it has a row; Work › Pull requests says why one is missing.
    if !groups.isEmpty {
      VStack(alignment: .leading, spacing: 12) {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
          Text("My work").bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg)
          Text(String(count)).bqFont(14, 19, relativeTo: .subheadline).monospacedDigit().foregroundStyle(BQ.fg2)
        }
        .padding(.horizontal, 4).accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
        BQCard(strip: BQ.brand) {
          CardKicker(icon: "user", text: "My work", color: BQ.brandText)
          VStack(alignment: .leading, spacing: 12) {
            ForEach(groups, id: \.title) { group in
              VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 6) {
                  Text(group.title.uppercased())
                  Text(String(group.rows.count)).fontWeight(.medium)
                }
                .bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.fg2).kerning(0.3)
                ForEach(group.rows.prefix(4), id: \.id) { row in
                  Button(action: row.open) {
                    HStack(alignment: .top, spacing: 10) {
                      DesignIcon(row.icon, size: 17).foregroundStyle(row.color).padding(.top, 2)
                      VStack(alignment: .leading, spacing: 0) {
                        Text(row.title).bqFont(15.5, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.fg)
                        HStack(alignment: .firstTextBaseline, spacing: 5) {
                          if let repository = row.repository {
                            Avatar(repository: repository, size: 13).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 2 }
                          }
                          Text(row.subtitle)
                        }
                        .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
                      }
                      .frame(maxWidth: .infinity, alignment: .leading)
                      DesignIcon("chevron-right", size: 17).foregroundStyle(BQ.fg3)
                    }
                    .padding(.vertical, 8).frame(minHeight: 48).contentShape(Rectangle())
                  }
                  .buttonStyle(.plain)
                }
              }
            }
          }
        }
      }
      .padding(.top, 8)
      .id("section-my work")
    }
  }

  private struct Row {
    let id: String
    let icon: String
    let color: Color
    let title: String
    let subtitle: String
    var repository: String?
    let open: () -> Void
  }

  private var groups: [(title: String, rows: [Row])] {
    let pullRow = { (pull: PullRequestSummary) in
      Row(id: pull.scopedID, icon: pull.state == .merged ? "git-merge" : pull.state == .closed ? "git-pull-request-closed" : "git-pull-request",
          color: pull.state == .merged ? BQ.merged : pull.state == .closed ? BQ.bad : BQ.ok,
          title: pull.title, subtitle: ["\(pull.repository) #\(pull.number)", pull.checkLine].compactMap(\.self).joined(separator: " · "),
          repository: pull.repository) { shell.open(pullRequest: pull) }
    }
    let yours = store.pullRequests.filter { $0.isMine && $0.state == .open }.map(pullRow)
    let reviews = store.pullRequests.filter { $0.reviewRequested && $0.state == .open }.map(pullRow)
    let tasks = store.tasks.filter { $0.status == .running || $0.status == .needsInput }.map { task in
      Row(id: task.scopedID, icon: task.status == .needsInput ? "circle-alert" : "loader", color: task.status == .needsInput ? BQ.warn : BQ.info,
          title: task.title, subtitle: "\(feed.mac(task.macID).name) · \(feed.run(task).line)") { shell.open(task: task) }
    }
    return [("Your pull requests", yours), ("Reviews", reviews), ("Tasks", tasks)].filter { !$0.1.isEmpty }.map { (title: $0.0, rows: $0.1) }
  }
}
