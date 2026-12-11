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

/// What moves to a task host, before its first repository goes there and from its page: each kind of data, where it's kept, who can
/// read it, how long it stays and how to delete it. Nothing moves before Continue.
struct WhatMovesPage: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
  let hostID: UUID
  /// On the way to its first repository, with Continue.
  let adding: Bool

  var body: some View {
    let host = HostPage.badge(hostID, store: store, sync: sync)
    let server = HostPage.server(hostID, sync: sync, store: store)
    SettingsPage(title: host.name) {
      VStack(spacing: 8) {
        CloudMark(size: 64)
        Text(host.name).slateText(.h4).foregroundStyle(Slate.foreground)
        Text("On your server · \(server)").slateText(.muted).foregroundStyle(Slate.mutedForeground).multilineTextAlignment(.center)
      }
      .frame(maxWidth: .infinity)
      Text("Nothing has moved yet. The host gets code only from the repositories you add to it, one at a time. Your Macs keep working as they do now.")
        .slateText(.muted).foregroundStyle(Slate.foreground)
      GroupedSection(header: String(localized: "What the host keeps"), footer: String(localized: "Kept on your server. Sign-ins and the token are encrypted there.")) {
        GroupedRow(title: String(localized: "Repositories you add"), subtitle: String(localized: "A copy from GitHub, with its history · until you remove it")) {
          IconTile(icon: "folder-git-2")
        }
        GroupedRow(title: String(localized: "Their tasks"), subtitle: String(localized: "Prompts, steps and results · until you remove the repository")) {
          IconTile(icon: "list-todo")
        }
        GroupedRow(title: String(localized: "Your Macs’ tasks"),
                   subtitle: String(localized: "Titles and repositories of the tasks behind pull requests, while your iPhones use the server · in memory only"))
        {
          IconTile(icon: "laptop")
        }
        GroupedRow(title: String(localized: "Agent sign-ins"), subtitle: String(localized: "Codex and Claude, signed in on the host · until you delete the host")) {
          IconTile(icon: "bot")
        }
        GroupedRow(title: String(localized: "A GitHub token"), subtitle: String(localized: "For the repositories you add · until you delete the host")) {
          IconTile(icon: "key-round")
        }
      }
      GroupedSection(header: String(localized: "Who can read it")) {
        GroupedRow(title: String(localized: "You, and your hosting provider"),
                   subtitle: String(localized: "Other people on \(server) can’t: the host answers only your own devices.")) { IconTile(icon: "user") }
      }
      GroupedSection(header: String(localized: "Deleting it")) {
        GroupedRow(title: String(localized: "Remove a repository"), subtitle: String(localized: "On the host’s page: its copy, worktrees and tasks go")) {
          IconTile(icon: "trash-2")
        }
        GroupedRow(title: String(localized: "Delete the host"), subtitle: String(localized: "Two commands on your server: everything above goes, sign-ins too")) {
          CloudMark(size: 32)
        }
      }
    }
    .safeAreaInset(edge: .bottom, spacing: 0) {
      if adding {
        BottomBar {
          Button {
            HostPage.sawWhatMoves(hostID)
            shell.replaceTop(with: SettingsRoute.addRepository(hostID))
          } label: { Text("Continue") }
            .buttonStyle(SlateButtonStyle(wide: true))
        }
      }
    }
  }
}

/// Adding a repository to a task host: GitHub's repositories as the host's own sign-in finds them. Picking one reads it again; a public
/// one opens a sheet, which says when Add creates your fork, and a private or internal one its risk screen.
struct AddRepositoryPage: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  let hostID: UUID
  @State private var text = ""
  @State private var search = ""
  @State private var opening: Int64?

  var body: some View {
    let state = sync.reads.state(.repositorySearch(search: search), macID: hostID)
    SettingsPage(title: String(localized: "Add a repository")) {
      SlateSearchField(text: $text, label: "Search GitHub", prompt: String(localized: "Search GitHub"))
      if case let .repositorySearch(found)? = state.data {
        if found.repositories.isEmpty {
          SlateEmpty(icon: "search", title: String(localized: "No matches")) {}
        } else {
          GroupedSection(header: String(localized: "On GitHub")) {
            ForEach(found.repositories, id: \.repositoryID) { repository in
              Button { open(repository) } label: {
                GroupedRow(title: repository.fullName, subtitle: Self.line(repository),
                           value: repository.workspaceID == nil ? nil : String(localized: "Added"))
                {
                  IconTile(icon: HostPage.icon(repository.visibility))
                } trailing: {
                  if opening == repository.repositoryID {
                    ProgressView()
                  }
                }
              }
              .buttonStyle(.plain)
              .disabled(repository.workspaceID != nil || opening != nil)
            }
          }
        }
      } else if let message = state.message {
        Text(message).slateText(.muted).foregroundStyle(Slate.mutedForeground)
      } else {
        ProgressView().frame(maxWidth: .infinity).padding(.top, 24)
      }
    }
    .task(id: text) {
      try? await Task.sleep(for: .milliseconds(400))
      guard !Task.isCancelled else { return }
      search = OpenTaskPages.search(text) ?? ""
    }
    .modifier(ReadPolling(addresses: [ReadAddress(macID: hostID, query: .repositorySearch(search: search))], interval: .seconds(300)))
  }

  /// "Private · example-org · updated 3 days ago": its visibility, its owner when that isn't you, and its last push.
  nonisolated static func line(_ repository: ReadFoundRepository, now: Date = .now) -> String {
    [HostPage.visibility(repository.visibility), repository.yours ? nil : repository.owner, repository.pushedAt.map { updated(Date(milliseconds: $0), now: now) }]
      .compactMap(\.self).joined(separator: " · ")
  }

  /// "updated today", "updated yesterday", "updated 5 days ago", "updated 3 weeks ago": by calendar days, as GitHub's lists say it.
  nonisolated static func updated(_ date: Date, now: Date) -> String {
    let calendar = Calendar.current
    let days = calendar.dateComponents([.day], from: calendar.startOfDay(for: date), to: calendar.startOfDay(for: now)).day ?? 0
    guard days > 0 else { return String(localized: "updated today") }
    let formatter = RelativeDateTimeFormatter()
    formatter.unitsStyle = .full
    formatter.dateTimeStyle = .named
    let phrase = switch days {
    case ..<7: formatter.localizedString(from: DateComponents(day: -days))
    case ..<30: formatter.localizedString(from: DateComponents(weekOfMonth: -(days / 7)))
    default: formatter.localizedString(for: date, relativeTo: now)
    }
    return String(localized: "updated \(phrase)")
  }

  private func open(_ repository: ReadFoundRepository) {
    let address = ReadAddress(macID: hostID, query: .repositoryPreview(repositoryID: repository.repositoryID))
    opening = repository.repositoryID
    Task {
      if !store.isPreview {
        await sync.loadAnswers([address], store: store, forceRefresh: true, until: ContinuousClock.now.advanced(by: .seconds(15)))
      }
      opening = nil
      guard case let .repositoryPreview(preview)? = sync.reads.state(address.query, macID: hostID).data else {
        overlays.show(toast: String(localized: "\(repository.fullName) can’t be read on GitHub now"))
        return
      }
      if preview.visibility == "public" {
        overlays.sheet { AddPublicSheet(hostID: hostID, preview: preview) }
      } else {
        shell.push(SettingsRoute.addPrivate(hostID, repositoryID: preview.repositoryID))
      }
    }
  }
}

/// A public repository's sheet: one line and one tap; and, when it isn't yours, the fork Add creates for the host to push to.
struct AddPublicSheet: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  let hostID: UUID
  let preview: ReadRepositoryPreview

  var body: some View {
    let host = HostPage.badge(hostID, store: store, sync: sync)
    VStack(alignment: .leading, spacing: 16) {
      HStack(spacing: 12) {
        IconTile(icon: "globe")
        Text(preview.fullName).slateText(SlateText(size: 18, line: 28, weight: .semibold, relativeTo: .headline)).foregroundStyle(Slate.foreground)
          .lineLimit(1).truncationMode(.middle).frame(maxWidth: .infinity, alignment: .leading)
        SlateBadge(text: String(localized: "Public"), icon: "globe")
      }
      Text("The code is public; the host gets a copy from GitHub.").slateText(.muted).foregroundStyle(Slate.foreground)
      if preview.forkRequired, let fork = preview.fork {
        GroupedSection {
          GroupedRow(title: String(localized: "Creates your fork \(fork)"),
                     subtitle: String(localized: "On GitHub. The host pushes its branches there and opens pull requests to \(preview.owner)."))
          {
            IconTile(icon: "git-branch")
          }
        }
      }
      Button { add() } label: {
        Label { Text("Add to \(host.name)") } icon: { DesignIcon("cloud", size: 16) }
      }
      .buttonStyle(SlateButtonStyle(wide: true))
    }
  }

  private func add() {
    overlays.dismiss()
    Task {
      let operation = RemoteOperation.addRepository(repositoryID: preview.repositoryID, fullName: preview.fullName, confirm: nil, createFork: preview.forkRequired)
      if await CardSender(store: store, sync: sync, overlays: overlays).send(operation, to: hostID) {
        overlays.show(toast: String(localized: "Adding \(preview.fullName)"))
        shell.back(1)
      }
    }
  }
}

/// A private or internal repository's risk screen: what goes to the host, where, and what agents can do there; Add waits for the switch
/// that names this repository. One someone else owns adds that its owner's rules may not allow copying it.
struct AddPrivatePage: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  let hostID: UUID
  let repositoryID: Int64
  @State private var confirmed = false

  var body: some View {
    let host = HostPage.badge(hostID, store: store, sync: sync)
    let server = HostPage.server(hostID, sync: sync, store: store)
    let preview: ReadRepositoryPreview? = if case let .repositoryPreview(value)? = sync.reads.state(.repositoryPreview(repositoryID: repositoryID), macID: hostID).data {
      value
    } else {
      nil
    }
    SettingsPage(title: String(localized: "Add a repository")) {
      if let preview {
        let kind = HostPage.visibility(preview.visibility) ?? ""
        VStack(spacing: 8) {
          DesignIcon("lock", size: 32).foregroundStyle(Slate.foreground).slateTile(64)
          Text(preview.fullName).slateText(.h4).foregroundStyle(Slate.foreground).multilineTextAlignment(.center)
          SlateBadge(text: preview.yours ? kind : "\(kind) · \(preview.owner)", icon: "lock", tint: Slate.warningText)
        }
        .frame(maxWidth: .infinity)
        SlateNotice(icon: "triangle-alert", text: preview.visibility == "internal"
          ? String(localized: "\(preview.fullName) is internal. Its code leaves GitHub for your server.")
          : String(localized: "\(preview.fullName) is private. Its code leaves GitHub for your server."))
        if !preview.yours {
          SlateNotice(icon: "users",
                      text: String(localized: "This repository belongs to \(preview.owner). Check that \(preview.owner) allows copying its code to \(server)."))
        }
        GroupedSection(header: String(localized: "What goes to the host"), footer: String(localized: "Changes you haven’t pushed stay on your Mac: the host clones from GitHub.")) {
          GroupedRow(title: String(localized: "The full code"), subtitle: String(localized: "Every file, cloned on the host")) { IconTile(icon: "code-xml") }
          GroupedRow(title: String(localized: "Its whole history"), subtitle: String(localized: "Every commit, and what they changed")) { IconTile(icon: "history") }
          GroupedRow(title: String(localized: "Any secrets in it"), subtitle: String(localized: "Keys or passwords ever committed, deleted ones too")) {
            IconTile(icon: "key-round", color: Slate.warningText)
          }
        }
        GroupedSection(header: String(localized: "Where it goes")) {
          GroupedRow(title: String(localized: "The \(host.name), on \(server)"),
                     subtitle: String(localized: "You and your hosting provider can read it. Other people on the server can’t.")) { CloudMark(size: 32) }
        }
        GroupedSection(header: String(localized: "What agents can do there")) {
          GroupedRow(title: String(localized: "Push branches and open pull requests"), subtitle: String(localized: "With your approval, as on a Mac")) {
            IconTile(icon: "git-pull-request")
          }
        }
        GroupedSection(header: String(localized: "Confirm")) {
          Toggle(isOn: $confirmed) { Text("Copy \(preview.fullName) to the host").slateText(.ui).foregroundStyle(Slate.foreground) }
            .toggleStyle(SlateToggleStyle()).padding(.horizontal, 16).frame(minHeight: 52)
        }
      } else {
        ProgressView().frame(maxWidth: .infinity).padding(.top, 24)
      }
    }
    .safeAreaInset(edge: .bottom, spacing: 0) {
      if let preview {
        BottomBar {
          Button { add(preview) } label: {
            Label { Text("Add to \(host.name)") } icon: { DesignIcon("cloud", size: 16) }
          }
          .buttonStyle(SlateButtonStyle(wide: true))
          .disabled(!confirmed)
        }
      }
    }
  }

  private func add(_ preview: ReadRepositoryPreview) {
    Task {
      let operation = RemoteOperation.addRepository(repositoryID: preview.repositoryID, fullName: preview.fullName, confirm: preview.fullName,
                                                    createFork: preview.forkRequired)
      if await CardSender(store: store, sync: sync, overlays: overlays).send(operation, to: hostID) {
        overlays.show(toast: String(localized: "Adding \(preview.fullName)"))
        shell.back(2)
      }
    }
  }
}

/// A page's one action, pinned under its scroll above the home indicator.
private struct BottomBar<Content: View>: View {
  @ViewBuilder var content: Content

  var body: some View {
    VStack(spacing: 8) { content }
      .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 12)
      .background(Slate.background)
      .overlay(alignment: .top) { SlateDivider() }
  }
}
