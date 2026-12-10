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

import ShiftingSync
import SwiftUI

/// Sends a work item change to its Mac, says so, and reads the item again once the Mac has had a moment to make it.
@MainActor
private func change(_ operation: RemoteOperation, route: IssueRoute, toast: String, store: AppStore, sync: CompanionSyncService, overlays: Overlays) {
  Task {
    guard await CardSender(store: store, sync: sync, overlays: overlays).send(operation, to: route.macID) else { return }
    overlays.show(toast: toast)
    try? await Task.sleep(for: .seconds(2))
    await sync.load(.workItem(workspaceID: route.workspaceID, workItemID: route.id), macID: route.macID, store: store, forceRefresh: true)
  }
}

extension ReadWorkItemLink: Identifiable {
  var id: String {
    "\(kind.rawValue):\(key.lowercased())"
  }

  /// Merged in purple, open in green, a running task in blue; finished tasks and anything else stay neutral.
  var mark: (icon: String, tint: Color) {
    switch (kind, state) {
    case (.pullRequest, .merged): ("git-merge", Slate.mergedText)
    case (.pullRequest, .ended): ("git-pull-request-closed", Slate.mutedForeground)
    case (.pullRequest, _): ("git-pull-request", Slate.successText)
    case (.task, .working): ("activity", Slate.infoText)
    case (.task, _): ("square-terminal", Slate.foreground)
    }
  }

  func line(mac: String) -> String {
    kind == .pullRequest ? "\(key) · \(status)" : String(localized: "Task · \(mac) · \(status)")
  }
}

/// The pull requests and tasks a Mac's work item links, from any repository: how many are done, Link, and ✕ on each to unlink it.
struct LinkedWorkPanel: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  let route: IssueRoute
  let detail: ReadWorkItemDetail
  let links: [ReadWorkItemLink]
  let mac: MacBadge

  var body: some View {
    SlateCard {
      HStack(spacing: 8) {
        Text("Linked work").slateText(.ui).foregroundStyle(Slate.foreground).accessibilityAddTraits(.isHeader)
        Spacer(minLength: 0)
        if !links.isEmpty {
          Text("\(links.filter(\.isDone).count) of \(links.count) done").slateCaption()
        }
        Button {
          overlays.sheet { WorkLinkSheet(route: route, revision: detail.revision, linked: Set(links.map(\.id)), mac: mac) }
        } label: {
          HStack(spacing: 6) {
            DesignIcon("link", size: 16)
            Text("Link")
          }
        }
        .buttonStyle(SlateButtonStyle(kind: .ghost))
        .accessibilityLabel(String(localized: "Link a pull request or task"))
      }
      .padding(.leading, 16).padding(.trailing, 4)
      .slateCardHeader(divider: !links.isEmpty)
      ForEach(Array(links.enumerated()), id: \.element.id) { index, link in
        if index > 0 {
          SlateDivider()
        }
        ListRow(icon: link.mark.icon, tint: link.mark.tint, tile: true) {
          VStack(alignment: .leading, spacing: 0) {
            Text(link.title).lineLimit(1)
            Text(link.line(mac: mac.name)).slateCaption().lineLimit(1)
          }
        } trailing: {
          SlateIconButton(icon: "x", size: 16, color: Slate.mutedForeground, label: String(localized: "Unlink \(link.title)")) {
            change(.linkWorkItem(workspaceID: route.workspaceID, workItemID: route.id, expectedRevision: detail.revision, link: link.kind.rawValue, key: link.key,
                                 linked: false),
                   route: route, toast: String(localized: "Unlinking \(link.key)"), store: store, sync: sync, overlays: overlays)
          }
        }
        .padding(.trailing, -12)
      }
    }
  }
}

/// When the item's issue or ticket closes: Off, Ask first or Automatic, a ticket's status, the comment, and what the rule waits on; Close or Move
/// and Not now once its work is done and the rule asks first, Try again after a failed close.
struct ClosePanel: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  let route: IssueRoute
  let detail: ReadWorkItemDetail
  /// A ticket's key or an issue's #number.
  let source: String
  let jira: Bool
  @Environment(\.dynamicTypeSize) private var textSize
  @State private var editing = false
  @State private var status = ""

  private enum Mode: String, CaseIterable {
    case off, ask = "ASK", auto = "AUTO"

    var label: String {
      switch self {
      case .off: String(localized: "Off")
      case .ask: String(localized: "Ask first")
      case .auto: String(localized: "Automatic")
      }
    }
  }

  var body: some View {
    let closing = detail.closing
    let mode = closing.map { Mode(rawValue: $0.mode.rawValue) ?? .ask } ?? .off
    let target = closing?.status ?? String(localized: "Done")
    SlateCard {
      Text("When to close \(source)").slateText(.ui).foregroundStyle(Slate.foreground).padding(.horizontal, 16).slateCardHeader()
        .accessibilityAddTraits(.isHeader)
      VStack(alignment: .leading, spacing: 12) {
        Text("When every linked pull request merges and every task finishes").slateText(.muted).foregroundStyle(Slate.foreground)
        // Side by side, or stacked once the words are too large to share a row.
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
        layout {
          ForEach(Mode.allCases, id: \.self) { choice in
            Button(choice.label) {
              guard choice != mode else { return }
              save(mode: choice, status: closing?.status, comment: closing?.comment ?? true)
            }
            .buttonStyle(SlateButtonStyle(kind: choice == mode ? .secondary : .outline, wide: true))
            .accessibilityAddTraits(choice == mode ? .isSelected : [])
          }
        }
      }
      .padding(16)
      if let closing {
        if jira {
          SlateDivider()
          Button {
            status = closing.status ?? ""
            editing = true
          } label: {
            HStack(spacing: 8) {
              Text("Move it to").slateText(.ui).frame(maxWidth: .infinity, alignment: .leading)
              Text(target).slateText(.muted).foregroundStyle(Slate.mutedForeground)
              DesignIcon("chevron-right", size: 16).foregroundStyle(Slate.mutedForeground)
            }
            .foregroundStyle(Slate.foreground).padding(.horizontal, 16).frame(minHeight: 52).contentShape(Rectangle())
          }
          .buttonStyle(.plain)
        }
        SlateDivider()
        Toggle(isOn: Binding(get: { closing.comment }, set: { save(mode: mode, status: closing.status, comment: $0) })) {
          Text("Comment with the links").slateText(.ui).foregroundStyle(Slate.foreground)
        }
        .toggleStyle(SlateToggleStyle())
        .padding(.horizontal, 16).frame(minHeight: 52)
        SlateDivider()
        foot(closing, target: target)
      }
    }
    .alert(String(localized: "Move \(source) to"), isPresented: $editing) {
      TextField(String(localized: "Done"), text: $status)
      Button(String(localized: "Save")) {
        let words = status.trimmingCharacters(in: .whitespacesAndNewlines)
        save(mode: mode, status: words.isEmpty ? nil : String(words.prefix(256)), comment: closing?.comment ?? true)
      }
      Button(String(localized: "Cancel"), role: .cancel) {}
    } message: {
      Text("Empty moves it to the first done status.")
    }
  }

  private func foot(_ closing: ReadWorkItemClosing, target: String) -> some View {
    VStack(alignment: .leading, spacing: 12) {
      switch closing.stage {
      case .waiting:
        Text(closing.detail).slateCaption()
      case .ready:
        Label { Text(closing.detail) } icon: { DesignIcon("circle-check", size: 14).foregroundStyle(Slate.successText) }
          .slateText(.muted).foregroundStyle(Slate.foreground)
        if closing.mode == .ask {
          VStack(spacing: 8) {
            Button(jira ? String(localized: "Move \(source) to \(target)") : String(localized: "Close \(source)")) { answer(close: true) }
              .buttonStyle(SlateButtonStyle(wide: true))
            if !closing.dismissed {
              Button(String(localized: "Not now")) { answer(close: false) }
                .buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
            }
          }
        }
      case .closed:
        Label { Text(closing.detail) } icon: { DesignIcon("circle-check", size: 14).foregroundStyle(Slate.successText) }
          .slateText(.muted).foregroundStyle(Slate.foreground)
      case .failed:
        Label { Text(closing.detail) } icon: { DesignIcon("circle-x", size: 14) }
          .slateText(.muted).foregroundStyle(Slate.destructive)
        Button { answer(close: true) } label: {
          Label { Text("Try again") } icon: { DesignIcon("refresh-cw", size: 16) }
        }
        .buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
      }
    }
    .padding(16)
    .frame(maxWidth: .infinity, alignment: .leading)
  }

  private func save(mode: Mode, status: String?, comment: Bool) {
    change(.setWorkItemCloseRule(workspaceID: route.workspaceID, workItemID: route.id, expectedRevision: detail.revision,
                                 mode: mode == .off ? nil : mode.rawValue, status: jira ? status : nil, comment: comment),
           route: route, toast: String(localized: "Saving when it closes"), store: store, sync: sync, overlays: overlays)
  }

  private func answer(close: Bool) {
    change(.answerWorkItemClose(workspaceID: route.workspaceID, workItemID: route.id, close: close), route: route,
           toast: close ? String(localized: "Closing \(source)") : String(localized: "Not now"), store: store, sync: sync, overlays: overlays)
  }
}

/// Link work: pull requests and tasks in every repository on the item's Mac, searched there; Link sends one and closes the sheet.
struct WorkLinkSheet: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  let route: IssueRoute
  let revision: Int64
  let linked: Set<String>
  let mac: MacBadge
  @State private var query = ""
  @State private var search = ""

  var body: some View {
    let read = ReadQuery.workLinkCandidates(search: search)
    let state = sync.reads.state(read, macID: route.macID)
    VStack(alignment: .leading, spacing: 12) {
      SheetTitle(text: String(localized: "Link work"))
      SlateSearchField(text: $query, label: "Search pull requests and tasks", prompt: String(localized: "Pull requests and tasks, any repository"))
      if case let .workLinkCandidates(found) = state.data {
        let rows = found.candidates.filter { !linked.contains($0.id) }
        if rows.isEmpty {
          Text(search.isEmpty ? String(localized: "Nothing to link") : String(localized: "No matches")).slateText(.muted).foregroundStyle(Slate.mutedForeground)
            .frame(maxWidth: .infinity, minHeight: 52)
        } else {
          SlateCard {
            ForEach(Array(rows.prefix(8).enumerated()), id: \.element.id) { index, link in
              if index > 0 {
                SlateDivider()
              }
              ListRow(icon: link.mark.icon, tint: link.mark.tint, tile: true) {
                VStack(alignment: .leading, spacing: 0) {
                  Text(link.title).lineLimit(1)
                  Text(link.line(mac: mac.name)).slateCaption().lineLimit(1)
                }
              } trailing: {
                Button(String(localized: "Link")) { attach(link) }
                  .buttonStyle(SlateButtonStyle(kind: .outline))
                  .accessibilityLabel(String(localized: "Link \(link.title)"))
              }
            }
          }
        }
      } else if let message = state.message, !state.isWaiting {
        Text(message).slateText(.muted).foregroundStyle(Slate.mutedForeground).frame(maxWidth: .infinity, minHeight: 52)
      } else {
        ListLoadingRows()
      }
      Button(String(localized: "Done")) { overlays.dismiss() }
        .buttonStyle(SlateButtonStyle(kind: .secondary, wide: true))
    }
    .modifier(ReadPolling(addresses: store.isPreview ? [] : [ReadAddress(macID: route.macID, query: read)]))
    .task(id: query) {
      let words = query.trimmingCharacters(in: .whitespacesAndNewlines)
      guard words != search else { return }
      do { try await Task.sleep(for: .milliseconds(350)) } catch { return }
      search = String(words.prefix(200))
    }
  }

  // ponytail: one link per sheet, as the next would need the revision this one makes; reopen Link for another.
  private func attach(_ link: ReadWorkItemLink) {
    overlays.dismiss()
    change(.linkWorkItem(workspaceID: route.workspaceID, workItemID: route.id, expectedRevision: revision, link: link.kind.rawValue, key: link.key, linked: true),
           route: route, toast: String(localized: "Linking \(link.key)"), store: store, sync: sync, overlays: overlays)
  }
}
