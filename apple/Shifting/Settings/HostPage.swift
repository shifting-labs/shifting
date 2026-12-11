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
import UIKit

/// A task host's page: how this iPhone reaches it, the repositories it has with Add and Remove, what it keeps, its version, and the
/// commands that delete it. The host itself lists its repositories, with GitHub's visibility and their tasks; until its answer is here,
/// the names from its catalog show alone, and none can be removed.
struct HostPage: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  let hostID: UUID
  @State private var seenWhatMoves = true

  /// Deletes the host and its volume, and leaves the message server and its data alone.
  static let deleteCommands = "docker compose rm -sf host\ndocker volume rm shifting-host-data"

  var body: some View {
    let host = Self.badge(hostID, store: store, sync: sync)
    let link = LinkFacts(store: store, sync: sync)
    let reach = MacReach.of(host, store: store, facts: link)
    SettingsPage(title: host.name) {
      MacHero(mac: host, reach: reach)
      MacConnection(mac: host, reach: reach, link: link)
      GroupedSection(footer: String(localized: "Your iPhones read GitHub.com and your Macs’ work through this host, and send changes to it. Off, each iPhone reads GitHub itself and reaches your Macs through iCloud. Every iPhone and Mac follows the last choice.")) {
        Toggle(isOn: Binding(get: { sync.flow?.server == true }, set: { on in
          Task { on ? await sync.useServer(store: store) : await sync.chooseFlow(server: false, store: store) }
        })) {
          Text("Use your server for everything").slateText(.ui).foregroundStyle(Slate.foreground)
        }
        .toggleStyle(SlateToggleStyle())
        .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52)
        .accessibilityIdentifier("useServer")
      }
      GroupedSection(header: String(localized: "Repositories"),
                     footer: String(localized: "Removing one deletes its copy, worktrees and tasks on the host. While a task runs there, it waits for the task to end."))
      {
        ForEach(rows) { row in
          GroupedRow(title: row.name, subtitle: row.line) {
            IconTile(icon: row.icon)
          } trailing: {
            SlateIconButton(icon: "trash-2", size: 16, color: Slate.mutedForeground, label: String(localized: "Remove \(row.name)")) { remove(row, host: host) }
              .disabled(!row.removable).opacity(row.removable ? 1 : 0.4)
              .padding(.vertical, -8).padding(.trailing, -12)
          }
        }
        NavigationLink(value: seenWhatMoves ? SettingsRoute.addRepository(hostID) : SettingsRoute.whatMoves(hostID, adding: true)) {
          GroupedRow(title: String(localized: "Add a repository"), chevron: true) { IconTile(icon: "plus") }
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("addRepository")
      }
      GroupedSection {
        NavigationLink(value: SettingsRoute.whatMoves(hostID, adding: false)) {
          GroupedRow(title: String(localized: "What the host keeps"), chevron: true) { IconTile(icon: "shield-check") }
        }
        .buttonStyle(.plain)
      }
      GroupedSection(header: String(localized: "This host")) {
        GroupedRow(title: String(localized: "Version"), value: store.macFacts[hostID].map { "Shifting \($0.version)" } ?? "—")
      }
      GroupedSection(header: String(localized: "Delete the host"),
                     footer: String(localized: "Run these on your server. They delete the host’s repositories, tasks and sign-ins. The server keeps running for your Macs."))
      {
        HStack(alignment: .top, spacing: 8) {
          Text(verbatim: Self.deleteCommands).slateText(.diff).foregroundStyle(Slate.foreground).textSelection(.enabled)
            .frame(maxWidth: .infinity, alignment: .leading)
          SlateIconButton(icon: "copy", size: 16, color: Slate.mutedForeground, label: String(localized: "Copy the commands")) {
            UIPasteboard.general.string = Self.deleteCommands
            overlays.show(toast: String(localized: "Copied"))
          }
          .padding(.vertical, -8)
        }
        .padding(.leading, 16).padding(.trailing, 8).padding(.vertical, 12)
      }
    }
    .onAppear { seenWhatMoves = Self.seenWhatMoves(hostID) }
    .modifier(ReadPolling(addresses: [ReadAddress(macID: hostID, query: .repositories)], interval: .seconds(20)))
  }

  private struct Row: Identifiable {
    let id: String
    let name: String
    let line: String?
    let icon: String
    let tasks: Int
    /// Known to have no task running, so the host can delete it now.
    let removable: Bool
  }

  private var rows: [Row] {
    guard case let .repositories(list)? = sync.reads.state(.repositories, macID: hostID).data else {
      return store.repositories.filter { $0.macID == hostID }.map { Row(id: $0.id, name: $0.name, line: nil, icon: "folder-git-2", tasks: 0, removable: false) }
    }
    return list.repositories.map { repository in
      let running = switch repository.running {
      case 0: nil as String?
      case 1: String(localized: "1 task running")
      default: String(localized: "\(repository.running) tasks running")
      }
      let line = [Self.visibility(repository.visibility), repository.yours ? nil : repository.owner, running].compactMap(\.self).joined(separator: " · ")
      return Row(id: repository.workspaceID, name: repository.fullName, line: line.isEmpty ? nil : line, icon: Self.icon(repository.visibility),
                 tasks: repository.tasks, removable: repository.running == 0)
    }
  }

  private func remove(_ row: Row, host: MacBadge) {
    let what = switch row.tasks {
    case 0: String(localized: "Deletes its copy and worktrees on the host. The repository on GitHub stays.")
    case 1: String(localized: "Deletes its copy, worktrees and its task on the host. The repository on GitHub stays.")
    default: String(localized: "Deletes its copy, worktrees and \(row.tasks) tasks on the host. The repository on GitHub stays.")
    }
    overlays.alert(String(localized: "Remove \(row.name) from the \(host.name)?"), message: what, actions: [
      .init(title: String(localized: "Remove"), destructive: true) {
        Task {
          if await CardSender(store: store, sync: sync, overlays: overlays).send(.removeRepository(workspaceID: row.id, repository: row.name), to: hostID) {
            overlays.show(toast: String(localized: "Removing \(row.name)"))
          }
        }
      },
    ])
  }

  nonisolated static func visibility(_ value: String) -> String? {
    switch value {
    case "public": String(localized: "Public")
    case "private": String(localized: "Private")
    case "internal": String(localized: "Internal")
    default: nil
    }
  }

  nonisolated static func icon(_ visibility: String) -> String {
    switch visibility {
    case "public": "globe"
    case "private", "internal": "lock"
    default: "folder-git-2"
    }
  }

  /// The server a host is on, as its address names it, without the usual port; the sample's is the design's.
  @MainActor static func server(_ hostID: UUID, sync: CompanionSyncService, store: AppStore) -> String {
    if store.isPreview {
      return "shifting.example.com"
    }
    guard let host = sync.serverAddresses[hostID]?.host else { return String(localized: "your server") }
    return host.hasSuffix(":443") ? String(host.dropLast(4)) : host
  }

  /// The host as its pages draw it, also before its first status is here: its name then comes from its grant.
  @MainActor static func badge(_ hostID: UUID, store: AppStore, sync: CompanionSyncService) -> MacBadge {
    let mac = Feed(store: store, sync: sync).mac(hostID)
    guard !mac.isHost else { return mac }
    return MacBadge(id: hostID, name: sync.paired.first { $0.id == hostID }?.grant.macName ?? mac.name, icon: "cloud", colorIndex: mac.colorIndex,
                    online: mac.online, needsUpdate: mac.needsUpdate, lastContact: mac.lastContact, isHost: true)
  }

  /// This iPhone showed what moves to the host, which comes once before its first repository.
  static func seenWhatMoves(_ hostID: UUID) -> Bool {
    UserDefaults.standard.bool(forKey: "whatMovesSeen.\(hostID.uuidString)")
  }

  static func sawWhatMoves(_ hostID: UUID) {
    UserDefaults.standard.set(true, forKey: "whatMovesSeen.\(hostID.uuidString)")
  }
}
