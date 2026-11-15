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

/// One issue or work item on its Mac.
struct IssueRoute: Hashable {
  let macID: UUID
  let workspaceID: String
  let id: String
}

/// Issues from GitHub, GitLab and Jira, and the Macs' own work items: Open or Closed.
struct IssueList: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
  @State private var closed = false
  @State private var query = ""

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let words = query.trimmingCharacters(in: .whitespacesAndNewlines)
    let items = store.workItems
      .filter { item in
        feed.macs.contains { $0.id == item.macID } && (store.selectedMacID == nil || item.macID == store.selectedMacID) && item.isClosed == closed
          && (words.isEmpty || "\(item.title) \(item.repository) \(item.ref ?? "") \(item.author ?? "")".localizedCaseInsensitiveContains(words))
      }
      .sorted { ($0.updatedAt ?? .distantPast) > ($1.updatedAt ?? .distantPast) }
    VStack(spacing: 0) {
      NavHeader(title: "Issues", subtitle: store.selectedMacID.map { feed.mac($0).name } ?? String(localized: "All Macs")) { BackButton() } trailing: { EmptyView() }
      HStack(spacing: 8) {
        DesignIcon("search", size: 17)
        TextField("Search", text: $query).bqFont(17, 22).foregroundStyle(BQ.fg).submitLabel(.search)
          .accessibilityLabel("Search issues")
      }
      .foregroundStyle(BQ.fg2).padding(.horizontal, 12).frame(minHeight: 40)
      .background(BQ.pill, in: RoundedRectangle(cornerRadius: 12))
      .padding(.horizontal, 16).padding(.top, 2).padding(.bottom, 10)
      HStack(spacing: 8) {
        chip("Open", on: !closed) { closed = false }
        chip("Closed", on: closed) { closed = true }
        Spacer()
      }
      .padding(.horizontal, 16).padding(.top, 2).padding(.bottom, 10)
      .overlay(alignment: .bottom) { Rectangle().fill(BQ.sep).frame(height: 0.5) }
      ScrollView {
        LazyVStack(spacing: 0) {
          if items.isEmpty {
            Text(!words.isEmpty ? "No matches" : closed ? "No closed issues" : "No open issues").bqFont(17, 22).foregroundStyle(BQ.fg2).padding(.top, 80)
          }
          ForEach(items, id: \.scopedID) { item in
            Button {
              if let workspace = item.workspaceID {
                shell.workPath.append(IssueRoute(macID: item.macID, workspaceID: workspace, id: item.id))
              }
            } label: {
              IssueRow(item: item, mac: feed.mac(item.macID)).rowSeparator(inset: 0)
            }
            .buttonStyle(.plain)
          }
        }
        .padding(.top, 8).padding(.bottom, 120)
      }
      .scrollDismissesKeyboard(.interactively)
      .refreshable {
        for address in addresses {
          await sync.load(address.query, macID: address.macID, store: store, forceRefresh: true)
        }
      }
    }
    .background(BQ.page)
    .toolbar(.hidden, for: .navigationBar)
    .modifier(ReadPolling(addresses: addresses))
  }

  /// Each visible repository's issues and work items, which its Mac reads.
  private var addresses: [ReadAddress] {
    store.isPreview ? [] : store.repositories.filter(\.isVisible).map { ReadAddress(macID: $0.macID, query: .workItems(workspaceID: $0.id)) }
  }

  private func chip(_ title: LocalizedStringKey, on: Bool, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Text(title).bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(on ? BQ.inverse : BQ.fg)
        .padding(.horizontal, 14).frame(minHeight: 36).background(on ? BQ.fg : BQ.pill, in: Capsule())
    }
    .buttonStyle(.plain)
    .accessibilityAddTraits(on ? .isSelected : [])
  }
}

extension WorkItemSummary {
  /// The source's glyph: an issue on GitHub or GitLab, a Jira ticket, or the Mac's own work item.
  var sourceIcon: (name: String, color: Color, host: String) {
    switch source {
    case .github: ("circle-dot", isClosed ? BQ.merged : BQ.ok, "GitHub")
    case .gitlab: ("circle-dot", isClosed ? BQ.merged : BQ.ok, "GitLab")
    case .jira: ("ticket", isClosed ? BQ.merged : BQ.info, "Jira")
    case .local: ("file-text", BQ.fg2, String(localized: "Work item"))
    }
  }
}

/// A dense issue row: source, repository and reference, age, title, author, comments, labels, a linked task and the Mac.
struct IssueRow: View {
  let item: WorkItemSummary
  let mac: MacBadge

  var body: some View {
    let icon = item.sourceIcon
    HStack(alignment: .top, spacing: 12) {
      DesignIcon(icon.name, size: 20).foregroundStyle(icon.color).frame(width: 22).padding(.top, 1)
      VStack(alignment: .leading, spacing: 2) {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
          Text(verbatim: "\(item.repository) \(item.ref ?? String(localized: "Work item"))").lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
          if let updated = item.updatedAt {
            Text(Feed.shortAge(updated))
          }
        }
        .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
        Text(item.title).bqFont(17, 22, weight: .semibold).foregroundStyle(BQ.fg)
        FlowRow(spacing: 10, lineSpacing: 4) {
          if let author = item.author {
            Text(author)
          }
          if let comments = item.comments, comments > 0 {
            HStack(spacing: 4) {
              DesignIcon("message-square", size: 14)
              Text(String(comments))
            }
          }
          ForEach(item.labels, id: \.self) { label in
            Text(label).bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg).padding(.horizontal, 8).padding(.vertical, 1)
              .overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
          }
          if !item.taskIDs.isEmpty {
            HStack(spacing: 4) {
              DesignIcon("square-terminal", size: 13)
              Text("Task")
            }
            .bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.info)
            .padding(.horizontal, 8).padding(.vertical, 1).background(BQ.infoTint, in: Capsule())
          }
          DesignIcon(mac.icon, size: 14).foregroundStyle(mac.color)
        }
        .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2).padding(.top, 3)
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 12)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(BQ.page)
    .contentShape(Rectangle())
    .accessibilityElement(children: .ignore)
    .accessibilityLabel("\(item.isClosed ? String(localized: "Closed") : String(localized: "Open")) \(icon.host) \(item.ref ?? ""): \(item.title)")
    .accessibilityValue(mac.name)
  }
}

/// An issue: title, state and source, author, description and labels, a task it started, and Start task.
struct IssueScreen: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  let route: IssueRoute

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let mac = feed.mac(route.macID)
    let summary = store.workItems.first { $0.macID == route.macID && $0.id == route.id }
    let state = sync.reads.state(query, macID: route.macID)
    let detail: ReadWorkItemDetail? = if case let .workItem(value) = state.data {
      value
    } else {
      nil
    }
    VStack(spacing: 0) {
      NavHeader(title: detail?.title ?? summary?.title ?? "", subtitle: [summary?.repository, summary?.ref].compactMap(\.self).joined(separator: " ")) { BackButton() } trailing: {
        EmptyView()
      }
      ScrollView {
        VStack(alignment: .leading, spacing: 14) {
          if let detail {
            content(detail, summary: summary, mac: mac)
          } else if let message = state.message, !state.isWaiting {
            Text(message).bqFont(17, 22).foregroundStyle(BQ.fg2).frame(maxWidth: .infinity).padding(.top, 80)
          } else {
            LoadingCards()
          }
        }
        .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 130)
      }
    }
    .background(BQ.page)
    .toolbar(.hidden, for: .navigationBar)
    .hidesTabBar()
    .overlay(alignment: .bottom) {
      if let detail, detail.startAvailability == .available {
        Button { overlays.sheet { StartTaskSheet(route: route, title: detail.title, repository: summary?.repository ?? "", mac: mac) } } label: {
          Label { Text("Start task") } icon: { DesignIcon("play", size: 17) }
            .bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(.white)
            .frame(maxWidth: .infinity, minHeight: 48).background(BQ.brand, in: Capsule())
        }
        .buttonStyle(.plain)
        .padding(.horizontal, 16).padding(.bottom, 28)
        .frame(maxHeight: .infinity, alignment: .bottom)
        .ignoresSafeArea(.container, edges: .bottom)
      }
    }
    .modifier(ReadPolling(addresses: store.isPreview ? [] : [ReadAddress(macID: route.macID, query: query)]))
  }

  private var query: ReadQuery {
    .workItem(workspaceID: route.workspaceID, workItemID: route.id)
  }

  @ViewBuilder private func content(_ detail: ReadWorkItemDetail, summary: WorkItemSummary?, mac: MacBadge) -> some View {
    let closed = ["DONE", "DROPPED"].contains(detail.state)
    Text(detail.title).bqFont(24, 30, weight: .bold, relativeTo: .title2).foregroundStyle(BQ.fg)
    FlowRow(spacing: 8, lineSpacing: 8) {
      HStack(spacing: 6) {
        DesignIcon(summary?.sourceIcon.name ?? "circle-dot", size: 15)
        Text(closed ? "Closed" : "Open")
      }
      .bqFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(closed ? BQ.merged : BQ.ok)
      .padding(.horizontal, 12).frame(minHeight: 30).background(closed ? BQ.mergedTint : BQ.okTint, in: Capsule())
      Text([summary?.sourceIcon.host, [summary?.repository, summary?.ref].compactMap(\.self).joined(separator: " ")].compactMap(\.self).joined(separator: " · "))
        .bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2).frame(minHeight: 30)
    }
    HStack(spacing: 10) {
      let author = detail.author ?? String(localized: "Unknown")
      Avatar(repository: summary?.repository ?? "", login: author, size: 36)
      VStack(alignment: .leading, spacing: 0) {
        (Text(author).fontWeight(.bold) + Text(" · \(Feed.shortAge(Date(milliseconds: detail.updatedAt)))").foregroundColor(BQ.fg2))
          .bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg)
        MacLabel(mac: mac).bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
      }
    }
    Text("Description").bqFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(BQ.fg).padding(.top, 4)
    let paragraphs = detail.sourceBody.components(separatedBy: "\n\n").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
    if paragraphs.isEmpty {
      Text("No description.").bqFont(17, 24).foregroundStyle(BQ.fg)
    }
    ForEach(paragraphs.indices, id: \.self) { index in
      Text(verbatim: paragraphs[index]).bqFont(17, 24).foregroundStyle(BQ.fg).textSelection(.enabled)
    }
    if !detail.labels.isEmpty {
      FlowRow(spacing: 6, lineSpacing: 6) {
        ForEach(detail.labels, id: \.self) { label in
          Text(label).bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.fg)
            .padding(.horizontal, 10).padding(.vertical, 3).overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
        }
      }
    }
    ForEach(detail.taskLinks, id: \.taskID) { link in
      Button {
        if let task = store.tasks.first(where: { $0.macID == route.macID && $0.id == link.taskID }) {
          shell.open(task: task)
        }
      } label: {
        HStack(spacing: 12) {
          DesignIcon("square-terminal", size: 18).foregroundStyle(BQ.info)
          VStack(alignment: .leading, spacing: 1) {
            Text(link.title).bqFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(BQ.fg)
            Text("\(mac.name) · \(link.state.capitalized)").bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
          }
          .frame(maxWidth: .infinity, alignment: .leading)
          DesignIcon("chevron-right", size: 17).foregroundStyle(BQ.fg3)
        }
        .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 52)
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
    }
    HStack(spacing: 6) {
      DesignIcon("monitor", size: 13)
      Text("Comment on the Mac")
    }
    .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
  }
}

/// Start task: the issue, its Mac, and the first message, prefilled from the title and editable.
private struct StartTaskSheet: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  let route: IssueRoute
  let title: String
  let repository: String
  let mac: MacBadge
  @State private var prompt: String

  init(route: IssueRoute, title: String, repository: String, mac: MacBadge) {
    self.route = route
    self.title = title
    self.repository = repository
    self.mac = mac
    _prompt = State(initialValue: "\(title).")
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      Text("Start task").bqFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(BQ.fg)
      Text("\(repository) · \(title)").bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      HStack {
        MacChip(mac: mac, selected: true) {}
        Spacer()
      }
      PromptField(text: $prompt, target: "start", send: send)
      Button(action: send) {
        Label { Text("Start on \(mac.name)") } icon: { DesignIcon("play", size: 17) }
          .bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(.white)
          .frame(maxWidth: .infinity, minHeight: 52).background(BQ.brand, in: Capsule())
      }
      .buttonStyle(.plain)
      .disabled(prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
    }
  }

  private func send() {
    let text = prompt.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !text.isEmpty, text.utf8.count <= RemoteRequest.maximumTextBytes else { return }
    // ponytail: the untouched prefill sends no prompt, so the Mac writes the item's usual, fuller first message.
    let edited = text == "\(title)." ? nil : text
    let query = ReadQuery.workItem(workspaceID: route.workspaceID, workItemID: route.id)
    let address = ReadAddress(macID: route.macID, query: query)
    let start = sync.activeGrant(route.macID).flatMap {
      try? WorkItemStart(read: sync.reads.state(query, macID: route.macID), address: address, grant: $0, prompt: edited)
    }
    overlays.dismiss()
    guard let start else {
      if store.isPreview {
        overlays.show(toast: String(localized: "Sample data · nothing was sent"))
      } else {
        overlays.show(toast: String(localized: "Refresh the issue, then try again"))
      }
      return
    }
    Task {
      if await CardSender(store: store, sync: sync, overlays: overlays).send(start.operation, to: start.macID) {
        overlays.show(toast: String(localized: "Sent to \(mac.name)"))
      }
    }
  }
}

/// A Mac to send to, as a radio chip: its glyph and name, outlined in brand when chosen.
struct MacChip: View {
  let mac: MacBadge
  let selected: Bool
  let pick: () -> Void

  var body: some View {
    Button(action: pick) {
      HStack(spacing: 7) {
        DesignIcon(mac.icon, size: 17).foregroundStyle(mac.color)
        Text(mac.name)
        if !mac.online {
          Circle().fill(mac.dot).frame(width: 7, height: 7)
        }
      }
      .bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg)
      .padding(.leading, 10).padding(.trailing, 14).frame(minHeight: 44)
      .background(selected ? BQ.brandTint : .clear, in: Capsule())
      .overlay { Capsule().strokeBorder(selected ? BQ.brand : BQ.line, lineWidth: 1.5) }
    }
    .buttonStyle(.plain)
    .accessibilityAddTraits(selected ? .isSelected : [])
  }
}
