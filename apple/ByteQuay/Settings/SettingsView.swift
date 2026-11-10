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

  var body: some View {
    List {
      Section("Macs") {
        if store.macs.isEmpty, store.isPreview || sync.paired.isEmpty {
          Label("No Macs connected", systemImage: "desktopcomputer")
            .foregroundStyle(.secondary)
        }
        ForEach(store.isPreview ? store.macs : []) { mac in
          NavigationLink { MacDetailView(mac: mac) } label: {
            HStack(spacing: 12) {
              Image(systemName: "desktopcomputer").foregroundStyle(.teal)
              VStack(alignment: .leading, spacing: 4) {
                Text(mac.name).font(.headline)
                Text(mac.accountLabel).font(.caption).foregroundStyle(.secondary)
                Text("Sample Mac · Last contact \(mac.lastContact.formatted(.relative(presentation: .numeric)))")
                  .font(.caption).foregroundStyle(.secondary)
              }
            }
          }
        }
        if !store.isPreview {
          ForEach(sync.accountVerified ? sync.paired : []) { entry in
            NavigationLink { PairedMacDetailView(macID: entry.id) } label: {
              Label(entry.grant.macName, systemImage: entry.grant.status == .active ? "desktopcomputer" : "exclamationmark.circle")
            }
          }
          if sync.accountVerified, !sync.pending.isEmpty {
            NavigationLink("Pending pairing requests") { PairingView() }
          }
        }
        NavigationLink { PairingView() } label: {
          Label("Add a Mac", systemImage: "plus")
        }
      }
      if !store.isPreview, sync.hasLinks, !sync.accountVerified {
        Section {
          Text("Checking your iCloud account before showing paired Macs.")
          Button("Refresh connection") { Task { await sync.refresh(store: store) } }
            .disabled(sync.isRefreshing)
        }
      }
      Section("Saved on each Mac") {
        NavigationLink { WatchedRepositoriesView() } label: {
          Label("Watched repositories", systemImage: "shippingbox")
        }
        NavigationLink { CirclesView() } label: {
          Label("Circles", systemImage: "person.2")
        }
      }
      Section("On this iPhone") {
        if !store.isPreview {
          NavigationLink("Requests") { RequestOutboxView() }
        }
        NavigationLink { RecentHistoryView() } label: {
          Label("Recent history", systemImage: "clock.arrow.circlepath")
        }
        NavigationLink { SyncedStorageView() } label: {
          Label("Synced storage", systemImage: "externaldrive")
        }
        NavigationLink { VoiceSettingsView() } label: {
          Label("Voice", systemImage: "waveform")
        }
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
    .navigationTitle("Settings")
    .refreshable { await sync.refresh(store: store) }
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
            VStack(alignment: .leading, spacing: 8) {
              Text(repository.name).font(.headline)
              Text(repository.accountLabel).font(.caption).foregroundStyle(.secondary)
              Toggle("Show on this iPhone", isOn: Binding(
                get: { store.repositories.first { $0.scopedID == repository.scopedID }?.isVisible ?? false },
                set: { store.setRepositoryVisible($0, id: repository.id, macID: repository.macID) }
              ))
              .font(.subheadline)
            }
            .padding(.vertical, 4)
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
    .navigationTitle("Watched repositories")
    .modifier(ReadPolling(addresses: store.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
    .modifier(ReadRefresh(addresses: store.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
    .navigationBarTitleDisplayMode(.inline)
  }
}

struct CirclesView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync

  var body: some View {
    List {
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
                Text(circle.name).font(.headline)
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
    .navigationTitle("Circles")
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
        ForEach(circle.members, id: \.self) { Label($0, systemImage: "person.crop.circle") }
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
