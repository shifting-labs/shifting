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

struct SettingsView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync

  private var recentCount: Int {
    store.pullRequests.filter { store.recentVisitDate(for: $0) != nil }.count
  }

  var body: some View {
    List {
      Section("Macs") {
        if store.macs.isEmpty, store.isPreview || sync.paired.isEmpty {
          Label("No Macs connected", systemImage: "desktopcomputer")
            .foregroundStyle(.secondary)
        }
        ForEach(store.isPreview ? store.macs : []) { mac in
          let repositoryCount = store.repositories.filter { $0.macID == mac.id }.count
          NavigationLink { MacDetailView(mac: mac) } label: {
            SettingsRow(title: mac.name, symbol: "desktopcomputer", color: .teal,
                        detail: "Sample Mac · \(repositoryCount == 1 ? "1 repository" : "\(repositoryCount) repositories")")
          }
        }
        if !store.isPreview {
          ForEach(sync.accountVerified ? sync.paired : []) { entry in
            NavigationLink { PairedMacDetailView(macID: entry.id) } label: {
              SettingsRow(title: entry.grant.macName,
                          symbol: entry.grant.status == .active ? "desktopcomputer" : "exclamationmark.circle", color: .teal,
                          detail: entry.grant.status == .active ? "Approved by Mac" : "Revoked by Mac")
            }
          }
          if sync.accountVerified, !sync.pending.isEmpty {
            NavigationLink("Pending pairing requests") { PairingView() }
          }
        }
        NavigationLink { PairingView() } label: {
          Label("Pair a Mac", systemImage: "plus")
            .foregroundStyle(CompanionStyle.accent)
            .accessibilityIdentifier("pairMac")
        }
      }
      if !store.isPreview, sync.hasLinks, !sync.accountVerified {
        Section {
          Text("Checking your iCloud account before showing paired Macs.")
          Button("Refresh connection") { Task { await sync.refresh(store: store) } }
            .disabled(sync.isRefreshing)
        }
      }
      Section {
        NavigationLink { WatchedRepositoriesView() } label: {
          SettingsRow(title: "Watched repositories", symbol: "eye",
                      detail: "\(store.repositories.count) on \(Set(store.repositories.map(\.macID)).count) Macs")
        }.accessibilityIdentifier("settingsRepositories")
        NavigationLink { CirclesView() } label: {
          SettingsRow(title: "Circles", symbol: "person.2", detail: "\(store.circles.count) · saved on each Mac")
        }.accessibilityIdentifier("settingsCircles")
      } header: {
        Text("Saved on each Mac")
      } footer: {
        Text("Each Mac keeps its own repositories and Circles. Local visibility only changes this iPhone.")
      }
      Section("On this iPhone") {
        if !store.isPreview {
          NavigationLink("Requests") { RequestOutboxView() }
        }
        NavigationLink { RecentHistoryView() } label: {
          SettingsRow(title: "Recent history", symbol: "clock.arrow.circlepath", detail: "\(recentCount) · kept \(store.recentDays) days")
        }.accessibilityIdentifier("settingsRecent")
        NavigationLink { SyncedStorageView() } label: {
          SettingsRow(title: "Synced storage", symbol: "externaldrive",
                      detail: !store.isPreview ? sync.contentBytes.map { "\(ByteCountFormatter.string(fromByteCount: $0, countStyle: .decimal)) of 750 MB" } ?? "Usage not checked" : "Sample preview · Usage not checked")
        }
        NavigationLink { VoiceSettingsView() } label: {
          SettingsRow(title: "Voice", symbol: "waveform", detail: "On-device dictation and playback")
        }.accessibilityIdentifier("settingsVoice")
      }
      CloudConnectionSection()
      Section {
        Text("Use the same iCloud account on your iPhone and Macs. Each Mac must separately allow remote access.")
          .font(.footnote).foregroundStyle(.secondary)
      }
      Section {
        if store.isPreview {
          Button("Exit preview") { store.exitPreview() }
        } else {
          Button("Explore with sample data") { store.enterPreview() }
        }
      }
    }
    .listSectionSpacing(24)
    .contentMargins(.horizontal, 16, for: .scrollContent)
    .navigationTitle("Settings")
    .toolbarTitleDisplayMode(.inlineLarge)
    .refreshable { await sync.refresh(store: store) }
  }
}

private struct SettingsRow: View {
  let title: String
  let symbol: String
  var color: Color = .secondary
  let detail: String

  var body: some View {
    HStack(spacing: 12) {
      Image(systemName: symbol)
        .font(.system(size: 17))
        .foregroundStyle(color)
        .frame(width: 32, height: 32)
        .background(CompanionStyle.background, in: RoundedRectangle(cornerRadius: 8))
        .accessibilityHidden(true)
      VStack(alignment: .leading, spacing: 3) {
        Text(title).foregroundStyle(.primary)
        Text(detail).font(.caption).foregroundStyle(.secondary)
      }
      .fixedSize(horizontal: false, vertical: true)
    }
    .padding(.vertical, 3)
    .frame(minHeight: 44)
  }
}

private struct MacDetailView: View {
  @Environment(AppStore.self) private var store
  let mac: CompanionMac

  var body: some View {
    List {
      Section {
        Label(mac.name, systemImage: "desktopcomputer").font(.headline)
        LabeledContent("Account", value: mac.accountLabel)
        LabeledContent("Last contact", value: mac.lastContact.formatted(.relative(presentation: .numeric)))
        Text("Last contact does not guarantee that this Mac is awake. ByteQuay must be running to accept requests.")
          .font(.footnote).foregroundStyle(.secondary)
      }
      Section("Repositories on this Mac") {
        ForEach(store.repositories.filter { $0.macID == mac.id }, id: \.scopedID) { repository in
          Label(repository.name, systemImage: "shippingbox")
        }
      }
      Section {
        Text("This is a sample Mac. Pairing, renaming, and revocation will become available with remote access.")
          .foregroundStyle(.secondary)
      }
    }
    .navigationTitle(mac.name)
    .navigationBarTitleDisplayMode(.inline)
  }
}

struct WatchedRepositoriesView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @State private var selectedRepository: WatchedRepository?

  var body: some View {
    List {
      if store.repositories.isEmpty {
        ContentUnavailableView("No repositories received", systemImage: "shippingbox", description: Text("Connect a Mac to see its watched repositories."))
      }
      ForEach(store.macs) { mac in
        Section(mac.name) {
          if !store.isPreview {
            ReadStatusView(state: sync.reads.state(.catalog, macID: mac.id))
          }
          ForEach(store.repositories.filter { $0.macID == mac.id }, id: \.scopedID) { repository in
            Button { selectedRepository = repository } label: {
              HStack(alignment: .top, spacing: 10) {
                Image(systemName: "folder").foregroundStyle(.secondary).padding(.top, 2)
                VStack(alignment: .leading, spacing: 4) {
                  Text(repository.name).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                  Text(repository.accountLabel).font(.caption).foregroundStyle(.secondary)
                  if !repository.isVisible {
                    Label("Hidden on this iPhone", systemImage: "eye.slash").font(.caption).foregroundStyle(.secondary)
                  }
                }
                Spacer(minLength: 4)
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
              }
              .frame(minHeight: 44)
              .padding(.vertical, 4)
              .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("watchedRepository-\(repository.scopedID)")
          }
        }
      }
      Section {
        Text("Visibility changes only this iPhone's lists. Watching or unwatching a repository changes the owning Mac and requires a separate action.")
          .font(.footnote).foregroundStyle(.secondary)
        if store.isPreview {
          Text("Preview visibility choices reset when you exit.")
            .font(.footnote).foregroundStyle(.secondary)
        }
      }
    }
    .listSectionSpacing(24)
    .contentMargins(.horizontal, 16, for: .scrollContent)
    .sheet(item: $selectedRepository) { repository in
      WatchedRepositorySheet(repository: repository)
    }
    .navigationTitle("Watched repositories")
    .modifier(ReadPolling(addresses: store.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
    .modifier(ReadRefresh(addresses: store.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
    .navigationBarTitleDisplayMode(.inline)
  }
}

private struct WatchedRepositorySheet: View {
  @Environment(AppStore.self) private var store
  @Environment(\.dismiss) private var dismiss
  @Environment(\.dynamicTypeSize) private var textSize
  let repository: WatchedRepository

  var body: some View {
    NavigationStack {
      List {
        Section {
          Text(repository.name).font(.title2.weight(.semibold))
          OriginLabel(macID: repository.macID)
          Text(repository.accountLabel).font(.subheadline).foregroundStyle(.secondary)
        }
        Section {
          Toggle("Show on this iPhone", isOn: Binding(
            get: { store.repositories.first { $0.scopedID == repository.scopedID }?.isVisible ?? false },
            set: { store.setRepositoryVisible($0, id: repository.id, macID: repository.macID) }
          ))
          .accessibilityIdentifier("repositoryVisibility")
        } footer: {
          Text("Only changes what this iPhone lists. The Mac keeps watching either way.")
        }
        Section {
          Text("Manage watched repositories in ByteQuay on \(store.macName(repository.macID)).")
            .font(.footnote).foregroundStyle(.secondary)
        }
      }
      .navigationTitle("Watched repository")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
    }
    .presentationDetents(textSize.isAccessibilitySize ? [.large] : [.medium, .large])
    .presentationDragIndicator(.visible)
  }
}

struct CirclesView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync

  var body: some View {
    List {
      Section {
        Text("Private groups of people on one hosting account. They aren’t hosting teams, and nobody is notified.")
          .font(.footnote).foregroundStyle(.secondary)
      }
      .listRowBackground(Color.clear)
      if store.circles.isEmpty {
        ContentUnavailableView("No Circles received", systemImage: "person.2", description: Text("Connect a Mac to see its private groups of people."))
      }
      ForEach(store.macs) { mac in
        Section(mac.name) {
          if !store.isPreview {
            ReadStatusView(state: sync.reads.state(.catalog, macID: mac.id))
          }
          ForEach(store.circles.filter { $0.macID == mac.id }, id: \.scopedID) { circle in
            NavigationLink { CircleDetailView(circle: circle) } label: {
              VStack(alignment: .leading, spacing: 5) {
                Label(circle.name, systemImage: "person.2").font(.subheadline.weight(.semibold))
                Text("\(circle.members.count == 1 ? "1 person" : "\(circle.members.count) people") · \(circle.repositoryNames.isEmpty ? "Any repository" : "Selected repositories")")
                  .font(.caption).foregroundStyle(.secondary)
                Text(circle.accountLabel).font(.caption).foregroundStyle(.secondary)
              }
              .padding(.vertical, 4)
            }
          }
        }
      }
      Section {
        Text("Circles filter PRs by their author or the person who requested your review. Each circle keeps its own account and repository scope.")
          .font(.footnote).foregroundStyle(.secondary)
      }
    }
    .listSectionSpacing(24)
    .contentMargins(.horizontal, 16, for: .scrollContent)
    .navigationTitle("Circles")
    .navigationBarTitleDisplayMode(.inline)
    .modifier(ReadPolling(addresses: store.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
    .modifier(ReadRefresh(addresses: store.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
  }
}

private struct CircleDetailView: View {
  @Environment(AppStore.self) private var store
  let circle: CircleSummary

  var body: some View {
    List {
      Section {
        LabeledContent("Saved on", value: store.macName(circle.macID))
        LabeledContent("Account", value: circle.accountLabel)
      }
      Section("People") {
        ForEach(circle.members, id: \.self) { member in
          HStack(spacing: 12) {
            Text(String(member.prefix(1)).uppercased())
              .font(.system(size: 12, weight: .semibold)).foregroundStyle(CompanionStyle.accent)
              .frame(width: 32, height: 32)
              .background(CompanionStyle.accent.opacity(0.08), in: Circle())
              .accessibilityHidden(true)
            Text(member)
          }.frame(minHeight: 44)
        }
      }
      Section("Repository scope") {
        if circle.repositoryNames.isEmpty {
          Text("Any repository")
        } else {
          ForEach(circle.repositoryNames.sorted(), id: \.self) { Text($0) }
        }
        Text("Adding a repository to a circle's scope does not watch it or create a team on GitHub.")
          .font(.footnote).foregroundStyle(.secondary)
      }
      Section {
        Text("Use the Circle filter in Pull requests to see matching work. Manage Circle membership on the Mac where it is saved.")
          .font(.footnote).foregroundStyle(.secondary)
      }
    }
    .navigationTitle(circle.name)
    .navigationBarTitleDisplayMode(.inline)
  }
}

struct RecentHistoryView: View {
  @Environment(AppStore.self) private var store
  @State private var confirmClear = false

  var body: some View {
    @Bindable var store = store
    Form {
      Section {
        Picker("Keep recent history", selection: $store.recentDays) {
          ForEach([7, 14, 30, 90], id: \.self) { Text("\($0) days").tag($0) }
        }
      } footer: {
        Text("This iPhone only. Your browsing history is never synced from your Macs.")
      }
      Section {
        Button("Clear recent history", role: .destructive) { confirmClear = true }
      } footer: {
        Text("Clears this list without changing any pull requests or work on your Macs.")
      }
    }
    .navigationTitle("Recent history")
    .navigationBarTitleDisplayMode(.inline)
    .confirmationDialog("Clear recent history on this iPhone?", isPresented: $confirmClear, titleVisibility: .visible) {
      Button("Clear history", role: .destructive) { store.clearRecent() }
    }
  }
}

private struct SyncedStorageView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  var body: some View {
    List {
      Section {
        if !store.isPreview, let bytes = sync.contentBytes {
          LabeledContent("App-owned content", value: ByteCountFormatter.string(fromByteCount: bytes, countStyle: .decimal))
        } else {
          Label(store.isPreview ? "Sample preview · Usage not checked" : "Usage not checked yet", systemImage: "icloud")
        }
        Text("The storage budget is shared across all your Macs and phones.")
          .foregroundStyle(.secondary)
      }
      Section("Storage limits") {
        LabeledContent("Total budget", value: "1 GB")
        LabeledContent("Synced content", value: "\(BudgetPolicy.contentLimitBytes / 1_000_000) MB maximum")
        Text("Space is reserved for iCloud overhead. Apple's reported usage can differ from the content count.")
          .font(.footnote).foregroundStyle(.secondary)
      }
      Section("Retention") {
        LabeledContent("Pairing requests", value: "5 minutes")
        LabeledContent("Mac status snapshots", value: "Up to 30 days")
        LabeledContent("Requested cloud views", value: "15 minutes")
        LabeledContent("Cached views on iPhone", value: "24 hours · 8 MiB maximum")
        LabeledContent("Status cache on iPhone", value: "8 MiB maximum")
        LabeledContent("Recent navigation cards", value: "4 MiB maximum")
        LabeledContent("Request outbox", value: "8 MiB maximum")
        Text("Status replaces the previous copy from each Mac. Expired data is removed when ByteQuay next connects; forgetting a Mac clears its local cache.")
          .font(.footnote).foregroundStyle(.secondary)
      }
      Section {
        Text("Full task histories, tool logs, and voice recordings are never synced. Pending input, unresolved decisions, and uncertain action outcomes are protected from cleanup.")
          .font(.footnote).foregroundStyle(.secondary)
      }
    }
    .navigationTitle("Synced storage")
    .navigationBarTitleDisplayMode(.inline)
  }
}

private struct VoiceSettingsView: View {
  var body: some View {
    List {
      Section {
        Label("Speak to your Assistant", systemImage: "waveform")
        Text("Choose a connected Mac in Assistant, then tap the microphone to dictate into an unsent draft.")
          .foregroundStyle(.secondary)
      }
      Section("Voice privacy") {
        Text("Supported languages are transcribed on your iPhone. Speech Recognition and Microphone permissions are requested only when you tap the microphone. If on-device recognition is unavailable, you can type instead.")
        Text("Recordings and partial transcripts are not stored in iCloud.")
      }
    }
    .navigationTitle("Voice")
    .navigationBarTitleDisplayMode(.inline)
  }
}
