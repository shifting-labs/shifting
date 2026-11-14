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
  var showsBackButton = false
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.scenePhase) private var phase
  @Environment(\.openURL) private var openURL
  @State private var alertsDenied = false

  private var recentCount: Int {
    store.pullRequests.filter { store.recentVisitDate(for: $0) != nil }.count
  }

  var body: some View {
    VStack(spacing: 0) {
      if showsBackButton {
        CompanionDetailHeader(title: "Settings")
      } else {
        CompanionRootHeader(title: "Settings", horizontalPadding: 20)
      }
      ScrollView {
        VStack(alignment: .leading, spacing: 8) {
          SettingsHeading("Macs")
          SettingsGroup {
            if store.macs.isEmpty, store.isPreview || sync.paired.isEmpty {
              SettingsRow(title: "No Macs connected", icon: "monitor", detail: "Pair a Mac to see your work", disclosure: false)
            }
            ForEach(store.isPreview ? store.macs : []) { mac in
              let count = store.repositories.filter { $0.macID == mac.id }.count
              NavigationLink { MacDetailView(mac: mac) } label: {
                SettingsRow(title: mac.name, icon: "monitor", color: CompanionStyle.teal,
                            detail: "Sample Mac · \(count == 1 ? "1 repository" : "\(count) repositories")", prominent: true)
              }
            }
            if !store.isPreview {
              ForEach(sync.accountVerified ? sync.paired : []) { entry in
                NavigationLink { PairedMacDetailView(macID: entry.id) } label: {
                  SettingsRow(title: entry.grant.macName, icon: "monitor", color: CompanionStyle.teal,
                              detail: sync.versionNotes[entry.id] ?? entry.statusText, prominent: true)
                }
              }
              if sync.accountVerified, !sync.pending.isEmpty {
                NavigationLink { PairingView() } label: {
                  SettingsRow(title: "Pending pairing requests", icon: "monitor", detail: "Check requests sent to your Macs")
                }
              }
            }
            NavigationLink { PairingView() } label: {
              HStack(spacing: 12) {
                DesignIcon("plus", size: 18)
                Text("Pair a Mac").designFont(17)
                Spacer()
              }
              .foregroundStyle(CompanionStyle.accent)
              .frame(minHeight: 44).padding(.horizontal, 14)
              .background(CompanionStyle.surface)
            }.accessibilityIdentifier("pairMac")
          }
          if !store.isPreview, sync.hasLinks, !sync.accountVerified {
            SettingsNote("Checking your iCloud account before showing paired Macs.")
            Button("Refresh connection") { Task { await sync.refresh(store: store) } }
              .disabled(sync.isRefreshing)
          }
          if !store.isPreview, alertsDenied, !sync.paired.isEmpty {
            SettingsNote("Notifications are off, so a Mac's questions can't reach you while ByteQuay is closed.")
            Button("Turn on notifications") {
              if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
                openURL(url)
              }
            }
            .padding(.horizontal, 4)
            .foregroundStyle(CompanionStyle.accent)
            .accessibilityIdentifier("turnOnNotifications")
          }
          SettingsHeading("Saved on each Mac")
          SettingsGroup {
            NavigationLink { WatchedRepositoriesView() } label: {
              let count = Set(store.repositories.map(\.macID)).count
              SettingsRow(title: "Watched repositories", icon: "eye",
                          detail: "\(store.repositories.count) on \(count) \(count == 1 ? "Mac" : "Macs")")
            }.accessibilityIdentifier("settingsRepositories")
            NavigationLink { CirclesView() } label: {
              SettingsRow(title: "Circles", icon: "users", detail: "\(store.circles.count) · saved on each Mac")
            }.accessibilityIdentifier("settingsCircles")
          }
          SettingsNote("Each Mac keeps its own repositories and Circles. Local visibility only changes this iPhone.")
          SettingsHeading("On this iPhone")
          SettingsGroup {
            NavigationLink { RecentHistoryView() } label: {
              SettingsRow(title: "Recent history", icon: "history", detail: "\(recentCount) · kept \(store.recentDays) days")
            }.accessibilityIdentifier("settingsRecent")
            NavigationLink { SyncedStorageView() } label: {
              SettingsRow(title: "Synced storage", icon: "hard-drive",
                          detail: !store.isPreview ? sync.contentBytes.map { "\(ByteCountFormatter.string(fromByteCount: $0, countStyle: .decimal)) used" } ?? "Usage not checked" : "Sample preview · Usage not checked")
            }
            NavigationLink { HostingAccountsView() } label: {
              SettingsRow(title: "GitHub and GitLab", icon: "git-pull-request",
                          detail: sync.hosting.accounts.isEmpty ? "Not signed in" : "\(sync.hosting.accounts.count) signed in")
            }.accessibilityIdentifier("settingsHosting")
            NavigationLink { VoiceSettingsView() } label: {
              SettingsRow(title: "Voice", icon: "mic", detail: "On-device dictation and playback")
            }.accessibilityIdentifier("settingsVoice")
          }
          SettingsHeading("Account")
          SettingsGroup {
            NavigationLink { CloudSettingsView() } label: {
              SettingsRow(title: "iCloud", icon: "smartphone", detail: store.isPreview ? "Sample preview" : "Connection settings")
            }.accessibilityIdentifier("settingsCloud")
            if !store.isPreview {
              NavigationLink { RequestOutboxView() } label: {
                SettingsRow(title: "Requests", icon: "history", detail: "Delivery status and outcomes")
              }
            }
            Link(destination: URL(string: "https://shifting-labs.github.io/bytequay/privacy.html")!) {
              SettingsRow(title: "Privacy policy", icon: "lock", detail: "ByteQuay collects nothing")
            }.accessibilityIdentifier("settingsPrivacy")
          }
          SettingsNote("Use the same iCloud account on your iPhone and Macs. Each Mac must separately allow remote access.")
          Button(store.isPreview ? "Exit preview" : "Explore with sample data") {
            if store.isPreview {
              sync.exitSample(store: store)
            } else {
              sync.enterSample(store: store)
            }
          }.padding(14)
        }
        .padding(.horizontal, 16)
        .padding(.top, 6)
        .padding(.bottom, 24)
      }
      .refreshable { await sync.refresh(store: store) }
    }
    .buttonStyle(.plain)
    .background(CompanionStyle.background)
    .toolbar(.hidden, for: .navigationBar)
    // Re-checked on return from iOS Settings, where the user turns them on.
    .task(id: phase) {
      guard phase == .active else { return }
      alertsDenied = await DecisionAlertPermission.isDenied()
    }
  }
}

private struct SettingsHeading: View {
  let title: String
  init(_ title: String) {
    self.title = title
  }

  var body: some View {
    Text(title.uppercased()).designFont(13, weight: .semibold, relativeTo: .caption)
      .foregroundStyle(CompanionStyle.secondaryText)
      .frame(minHeight: 22, alignment: .leading)
      .padding(.horizontal, 4).padding(.top, 12).padding(.bottom, 2)
      .accessibilityAddTraits(.isHeader)
  }
}

private struct SettingsNote: View {
  let text: String
  init(_ text: String) {
    self.text = text
  }

  var body: some View {
    Text(text).designFont(13, relativeTo: .footnote)
      .foregroundStyle(CompanionStyle.secondaryText)
      .fixedSize(horizontal: false, vertical: true)
      .padding(.horizontal, 4).padding(.top, 4)
  }
}

private struct SettingsGroup<Content: View>: View {
  @ViewBuilder var content: Content
  var body: some View {
    VStack(spacing: 1) { content }
      .background(CompanionStyle.separator)
      .clipShape(RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(CompanionStyle.border) }
  }
}

private struct SettingsRow: View {
  let title: String
  let icon: String
  var color: Color = CompanionStyle.secondaryText
  let detail: String
  var prominent = false
  var disclosure = true
  var titleSize: CGFloat = 17
  var titleWeight: Font.Weight = .regular

  var body: some View {
    HStack(spacing: 12) {
      DesignIcon(icon, size: prominent ? 22 : 18)
        .foregroundStyle(color)
        .frame(width: prominent ? 40 : 30, height: prominent ? 40 : 30)
        .background(CompanionStyle.background, in: RoundedRectangle(cornerRadius: 8))
      VStack(alignment: .leading, spacing: 0) {
        Text(title).designFont(titleSize, weight: prominent ? .semibold : titleWeight)
          .foregroundStyle(CompanionStyle.primaryText)
          .frame(minHeight: prominent ? 22 : 0, alignment: .leading)
        Text(detail).designFont(13.5, relativeTo: .caption)
          .foregroundStyle(CompanionStyle.secondaryText)
          .frame(minHeight: prominent ? 22 : 0, alignment: .leading)
      }
      .fixedSize(horizontal: false, vertical: true)
      .frame(maxWidth: .infinity, alignment: .leading)
      if disclosure {
        DesignIcon("chevron-right").foregroundStyle(CompanionStyle.secondaryText.opacity(0.65))
      }
    }
    .padding(.vertical, 12).padding(.horizontal, 14)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(CompanionStyle.surface)
    .contentShape(Rectangle())
  }
}

private struct SettingsPage<Content: View>: View {
  let title: String
  @ViewBuilder var content: Content
  var body: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 8) { content }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 16).padding(.top, 10).padding(.bottom, 24)
    }
    .safeAreaInset(edge: .top, spacing: 0) { CompanionDetailHeader(title: title) }
    .background(CompanionStyle.background)
    .foregroundStyle(CompanionStyle.primaryText)
    .buttonStyle(.plain)
    .toolbar(.hidden, for: .navigationBar)
  }
}

private struct MacDetailView: View {
  @Environment(AppStore.self) private var store
  let mac: CompanionMac

  var body: some View {
    SettingsPage(title: mac.name) {
      SettingsGroup {
        SettingsRow(title: mac.name, icon: "monitor", color: CompanionStyle.teal, detail: mac.accountLabel, prominent: true, disclosure: false)
        LabeledContent("Last contact", value: mac.lastContact.formatted(.relative(presentation: .numeric)))
          .designFont(15).padding(14).background(CompanionStyle.surface)
      }
      SettingsNote("Last contact does not guarantee that this Mac is awake. ByteQuay must be running to accept requests.")
      SettingsHeading("Repositories on this Mac")
      SettingsGroup {
        ForEach(store.repositories.filter { $0.macID == mac.id }, id: \.scopedID) { repository in
          SettingsRow(title: repository.name, icon: "folder-git-2", detail: repository.accountLabel, disclosure: false)
        }
      }
      SettingsNote("This is a sample Mac. Connect a Mac to manage remote access.")
    }
  }
}

struct WatchedRepositoriesView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @State private var selectedRepository: WatchedRepository?
  @State private var browsedRepository: WatchedRepository?
  @State private var macID: UUID?

  var body: some View {
    SettingsPage(title: "Watched repositories") {
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 6) {
          macFilter(nil, title: "All Macs", icon: "layout-grid")
          ForEach(store.macs) { mac in macFilter(mac.id, title: mac.name, icon: "monitor") }
        }.padding(.bottom, 4)
      }
      if store.repositories.isEmpty {
        ContentUnavailableView("No repositories received", systemImage: "shippingbox", description: Text("Connect a Mac to see its watched repositories."))
      }
      ForEach(store.macs.filter { macID == nil || $0.id == macID }) { mac in
        VStack(alignment: .leading, spacing: 8) {
          HStack(spacing: 8) {
            DesignIcon("monitor").foregroundStyle(CompanionStyle.teal)
            Text(mac.name).designFont(16, weight: .semibold)
          }.padding(.horizontal, 4).padding(.top, 12)
          if !store.isPreview {
            ReadStatusView(state: sync.reads.state(.catalog, macID: mac.id))
          }
          SettingsGroup {
            ForEach(store.repositories.filter { $0.macID == mac.id }, id: \.scopedID) { repository in
              Button { selectedRepository = repository } label: {
                HStack(alignment: .top, spacing: 12) {
                  DesignIcon("folder-git-2").foregroundStyle(CompanionStyle.secondaryText).padding(.top, 2)
                  VStack(alignment: .leading, spacing: 4) {
                    Text(repository.name).designFont(16, weight: .semibold)
                    Text(repository.accountLabel).designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
                    if !repository.isVisible {
                      Text("Hidden on this iPhone").designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
                    }
                  }.frame(maxWidth: .infinity, alignment: .leading)
                  DesignIcon("chevron-right").foregroundStyle(CompanionStyle.secondaryText.opacity(0.65))
                }
                .padding(.vertical, 12).padding(.horizontal, 14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(CompanionStyle.surface).contentShape(Rectangle())
              }.accessibilityIdentifier("watchedRepository-\(repository.scopedID)")
            }
          }
        }
      }
      SettingsNote("Watching changes the selected Mac’s ByteQuay workspace. “Show on this iPhone” only changes what this iPhone lists.")
      SettingsNote("Manage watched repositories in ByteQuay on the owning Mac.")
      if store.isPreview {
        SettingsNote("Preview visibility choices reset when you exit.")
      }
    }
    .sheet(item: $selectedRepository) { repository in
      WatchedRepositorySheet(repository: repository) {
        store.selectedMacID = repository.macID
        selectedRepository = nil
        browsedRepository = repository
      }
    }
    .navigationDestination(item: $browsedRepository) { repository in
      PullRequestsView(workspaceID: repository.id, section: .watched, repository: repository.name, includingHiddenRepositoryScopedID: repository.scopedID, showsBackButton: true)
    }
    .modifier(ReadPolling(addresses: store.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
    .modifier(ReadRefresh(addresses: store.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
  }

  private func macFilter(_ id: UUID?, title: String, icon: String) -> some View {
    Button { macID = id } label: {
      HStack(spacing: 6) { DesignIcon(icon, size: 14); Text(title).designFont(14, weight: .semibold, relativeTo: .subheadline) }
        .padding(.horizontal, 12).frame(minHeight: 36)
        .foregroundStyle(macID == id ? CompanionStyle.surface : CompanionStyle.primaryText)
        .background(macID == id ? CompanionStyle.primaryText : CompanionStyle.surface, in: Capsule())
        .overlay { Capsule().strokeBorder(macID == id ? .clear : CompanionStyle.border) }
    }.accessibilityAddTraits(macID == id ? .isSelected : [])
  }
}

private struct WatchedRepositorySheet: View {
  @Environment(AppStore.self) private var store
  @Environment(\.dismiss) private var dismiss
  @Environment(\.dynamicTypeSize) private var textSize
  let repository: WatchedRepository
  let browse: () -> Void

  var body: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 12) {
        Text(repository.name).designFont(22, weight: .bold, relativeTo: .title2)
          .padding(.trailing, 52).frame(maxWidth: .infinity, alignment: .leading)
          .overlay(alignment: .topTrailing) {
            Button("Done") { dismiss() }.designFont(14, weight: .semibold).foregroundStyle(CompanionStyle.accent)
              .frame(minWidth: 44, minHeight: 44).offset(y: -9)
          }
        OriginLabel(macID: repository.macID)
        Text(repository.accountLabel).designFont(13.5, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
        Toggle(isOn: Binding(
          get: { store.repositories.first { $0.scopedID == repository.scopedID }?.isVisible ?? false },
          set: { store.setRepositoryVisible($0, id: repository.id, macID: repository.macID) }
        )) {
          VStack(alignment: .leading, spacing: 4) {
            Text("Show on this iPhone").designFont(16)
            Text("Only changes what this iPhone lists under Watched. \(store.macName(repository.macID)) keeps watching either way.")
              .designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
          }
        }
        .tint(.green).padding(14)
        .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
        .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(CompanionStyle.border) }
        .accessibilityIdentifier("repositoryVisibility")
        Button(action: browse) {
          HStack(spacing: 8) {
            DesignIcon("git-pull-request")
            Text("Browse its pull requests").designFont(16, weight: .semibold)
          }.frame(maxWidth: .infinity, minHeight: 50)
        }
        .buttonStyle(.plain)
        .background(CompanionStyle.surface, in: Capsule())
        .overlay { Capsule().strokeBorder(CompanionStyle.border) }
        .accessibilityIdentifier("browseRepositoryPullRequests")
        SettingsNote("Manage watched repositories in ByteQuay on \(store.macName(repository.macID)).")
      }.padding(.horizontal, 18).padding(.top, 22).padding(.bottom, 24)
    }
    .background(CompanionStyle.surface)
    .presentationBackground(CompanionStyle.surface)
    .presentationCornerRadius(36)
    .presentationDetents(textSize.isAccessibilitySize ? [.large] : [.height(390), .large])
    .presentationDragIndicator(.visible)
  }
}

struct CirclesView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync

  var body: some View {
    SettingsPage(title: "Circles") {
      SettingsNote("Private groups of people on one hosting account. They aren’t hosting teams, and nobody is notified.")
      if store.circles.isEmpty {
        ContentUnavailableView("No Circles received", systemImage: "person.2", description: Text("Connect a Mac to see its private groups of people."))
      }
      ForEach(store.macs) { mac in
        HStack(spacing: 8) {
          DesignIcon("monitor").foregroundStyle(CompanionStyle.teal)
          Text(mac.name).designFont(16, weight: .semibold)
        }.padding(.horizontal, 4).padding(.top, 12)
        if !store.isPreview {
          ReadStatusView(state: sync.reads.state(.catalog, macID: mac.id))
        }
        SettingsGroup {
          ForEach(store.circles.filter { $0.macID == mac.id }, id: \.scopedID) { circle in
            NavigationLink { CircleDetailView(circle: circle) } label: {
              SettingsRow(title: circle.name, icon: "users", color: CompanionStyle.teal,
                          detail: "\(circle.members.count == 1 ? "1 person" : "\(circle.members.count) people") · \(circle.repositoryNames.isEmpty ? "Any repository" : circle.repositoryNames.sorted().joined(separator: ", "))\n\(circle.accountLabel)", titleSize: 16, titleWeight: .semibold)
            }
          }
        }
      }
      SettingsNote("Circles filter PRs by their author or the person who requested your review. Each circle keeps its own account and repository scope.")
    }
    .modifier(ReadPolling(addresses: store.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
    .modifier(ReadRefresh(addresses: store.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
  }
}

private struct CircleDetailView: View {
  @Environment(AppStore.self) private var store
  let circle: CircleSummary
  @State private var showPullRequests = false

  var body: some View {
    SettingsPage(title: "Circle") {
      SettingsHeading("Name")
      Text(circle.name).designFont(17).frame(maxWidth: .infinity, alignment: .leading).padding(14)
        .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 12))
        .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(CompanionStyle.border) }
      SettingsNote("\(store.macName(circle.macID)) · \(circle.accountLabel)")
      SettingsNote("This Circle is saved on \(store.macName(circle.macID)) only. Your other Macs keep their own Circles.")
      SettingsHeading("People")
      SettingsGroup {
        ForEach(circle.members, id: \.self) { member in
          HStack(spacing: 12) {
            Text(String(member.prefix(1)).uppercased()).font(.system(size: 12, weight: .semibold))
              .foregroundStyle(CompanionStyle.teal).frame(width: 30, height: 30)
              .background(CompanionStyle.teal.opacity(0.08), in: Circle()).accessibilityHidden(true)
            Text(member).designFont(16)
            Spacer()
          }.padding(.vertical, 12).padding(.horizontal, 14).background(CompanionStyle.surface)
        }
      }
      SettingsHeading("Repositories")
      SettingsGroup {
        if circle.repositoryNames.isEmpty {
          Text("Any repository").designFont(16).frame(maxWidth: .infinity, alignment: .leading).padding(14).background(CompanionStyle.surface)
        } else {
          ForEach(circle.repositoryNames.sorted(), id: \.self) { name in
            Text(name).designFont(16).frame(maxWidth: .infinity, alignment: .leading).padding(14).background(CompanionStyle.surface)
          }
        }
      }
      SettingsNote("Adding a repository to a circle’s scope does not watch it or create a team on GitHub.")
      Button {
        store.selectedMacID = circle.macID
        showPullRequests = true
      } label: {
        Text("Show in Pull requests").designFont(16, weight: .semibold)
          .frame(maxWidth: .infinity, minHeight: 50)
          .background(CompanionStyle.surface, in: Capsule())
          .overlay { Capsule().strokeBorder(CompanionStyle.border) }
      }.accessibilityIdentifier("showCirclePullRequests")
      SettingsNote("Manage Circle membership on the Mac where it is saved.")
    }
    .navigationDestination(isPresented: $showPullRequests) {
      PullRequestsView(section: .watched, circle: .circle(circle.scopedID), showsBackButton: true)
    }
  }
}

struct RecentHistoryView: View {
  @Environment(AppStore.self) private var store
  @State private var confirmClear = false

  var body: some View {
    SettingsPage(title: "Recent history") {
      SettingsGroup {
        VStack(alignment: .leading, spacing: 10) {
          HStack(spacing: 8) { DesignIcon("smartphone"); Text("On this iPhone · \(store.pullRequests.filter { store.recentVisitDate(for: $0) != nil }.count) entries").designFont(15) }
          Text("Pull requests you open or act on here, newest interaction first. Browsing on your Macs isn’t synced into it.")
            .designFont(14).foregroundStyle(CompanionStyle.secondaryText)
        }.padding(14).frame(maxWidth: .infinity, alignment: .leading).background(CompanionStyle.surface)
      }
      SettingsHeading("Keep history for")
      HStack(spacing: 2) {
        ForEach([7, 14, 30, 90], id: \.self) { days in
          Button { store.recentDays = days } label: {
            Text("\(days) days").designFont(13.5, weight: store.recentDays == days ? .semibold : .regular, relativeTo: .subheadline)
              .frame(maxWidth: .infinity, minHeight: 34)
              .background(store.recentDays == days ? CompanionStyle.surface : .clear, in: RoundedRectangle(cornerRadius: 8))
          }.accessibilityAddTraits(store.recentDays == days ? .isSelected : [])
        }
      }.padding(2).background(CompanionStyle.field, in: RoundedRectangle(cornerRadius: 10))
      Button("Clear history", role: .destructive) { confirmClear = true }
        .designFont(17).frame(maxWidth: .infinity, minHeight: 50)
        .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
        .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(CompanionStyle.border) }
        .padding(.top, 16)
        .accessibilityIdentifier("clearRecentHistory")
      SettingsNote("Clearing removes history entries from this iPhone only. Pull requests, reviews and tasks aren’t changed.")
    }
    .confirmationDialog("Clear recent history on this iPhone?", isPresented: $confirmClear, titleVisibility: .visible) {
      Button("Clear history", role: .destructive) { store.clearRecent() }
    }
  }
}

private struct HostingAccountsView: View {
  @Environment(CompanionSyncService.self) private var sync
  @State private var provider = HostingAccount.Provider.github
  @State private var server = HostingAccount.Provider.github.defaultHost
  @State private var token = ""
  @State private var adding = false
  @State private var message: String?

  var body: some View {
    SettingsPage(title: "GitHub and GitLab") {
      if !sync.hosting.accounts.isEmpty {
        SettingsGroup {
          ForEach(sync.hosting.accounts) { account in
            HStack(spacing: 12) {
              VStack(alignment: .leading, spacing: 2) {
                Text(account.login).designFont(16)
                Text("\(account.provider.title) · \(account.serverHost)").designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
              }
              Spacer(minLength: 0)
              Button("Remove", role: .destructive) { sync.hosting.remove(account) }
                .designFont(15).accessibilityIdentifier("removeHostingAccount")
            }
            .padding(.horizontal, 14).frame(minHeight: 56).background(CompanionStyle.surface)
          }
        }
      }
      SettingsHeading("Add an account")
      SettingsGroup {
        VStack(alignment: .leading, spacing: 12) {
          Picker("Service", selection: $provider) {
            ForEach(HostingAccount.Provider.allCases, id: \.self) { Text($0.title).tag($0) }
          }
          .pickerStyle(.segmented)
          TextField("Server", text: $server).textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
            .accessibilityIdentifier("hostingServer")
          SecureField("Personal access token", text: $token).textInputAutocapitalization(.never).autocorrectionDisabled()
            .accessibilityIdentifier("hostingToken")
          Button(adding ? "Checking…" : "Add account") { Task { await add() } }
            .disabled(adding || token.isEmpty).accessibilityIdentifier("addHostingAccount")
          if let message {
            Text(message).designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
          }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).background(CompanionStyle.surface)
      }
      .onChange(of: provider) { previous, next in
        if server == previous.defaultHost {
          server = next.defaultHost
        }
      }
      SettingsNote("This iPhone reads and acts on pull requests with its own sign-in, so they work while your Macs sleep. Approve, merge, and close need a token that can write pull requests: on GitHub, Pull requests read and write; on GitLab, the api scope. The token stays in this iPhone's Keychain. Sign in as the account a Mac uses so its repositories match.")
    }
  }

  private func add() async {
    adding = true
    defer { adding = false }
    do {
      try await sync.hosting.add(provider: provider, serverHost: server, token: token)
      token = ""
      message = nil
    } catch {
      message = (error as? HostingAccountError ?? .unreachable).localizedDescription
    }
  }
}

private struct CloudSettingsView: View {
  var body: some View {
    List { CloudConnectionSection() }
      .safeAreaInset(edge: .top, spacing: 0) { CompanionDetailHeader(title: "iCloud") }
      .toolbar(.hidden, for: .navigationBar)
      .scrollContentBackground(.hidden)
      .background(CompanionStyle.background)
  }
}

private struct SyncedStorageView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.dynamicTypeSize) private var textSize
  @State private var showsRetention = false

  private var contentBytes: Int64? {
    store.isPreview ? nil : sync.contentBytes
  }

  private var checkLimit: String {
    "\(CloudSweep.safetyLimitBytes / 1_000_000) MB"
  }

  var body: some View {
    SettingsPage(title: "Synced storage") {
      SettingsGroup {
        VStack(alignment: .leading, spacing: 10) {
          let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 10))
          layout {
            Text("Used by ByteQuay").designFont(16)
            if !textSize.isAccessibilitySize {
              Spacer(minLength: 0)
            }
            Text(contentBytes.map { ByteCountFormatter.string(fromByteCount: $0, countStyle: .decimal) }
              ?? (store.isPreview ? "Sample preview · Usage not checked" : "Usage not checked yet"))
              .designFont(15).monospacedDigit().foregroundStyle(CompanionStyle.secondaryText)
              .accessibilityIdentifier("storageUsage")
          }
          if let bytes = contentBytes {
            GeometryReader { geometry in
              Capsule().fill(CompanionStyle.field)
                .overlay(alignment: .leading) {
                  Capsule().fill(CompanionStyle.accent)
                    .frame(width: geometry.size.width * CGFloat(min(1, max(0, Double(bytes) / Double(CloudSweep.safetyLimitBytes)))))
                }
            }
            .frame(height: 6)
            .accessibilityElement()
            .accessibilityLabel("Synced content usage")
            .accessibilityValue("\(ByteCountFormatter.string(fromByteCount: bytes, countStyle: .decimal)) of the \(checkLimit) cleanup check")
            .accessibilityIdentifier("storageUsageProgress")
          }
          Text("Measured by the daily cleanup on each device. Normal use takes a few megabytes of your iCloud storage.")
            .designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
          if let bytes = contentBytes, bytes > CloudSweep.safetyLimitBytes {
            Text("More than \(checkLimit) was found, which points to a problem. ByteQuay removed copies it can rebuild.")
              .designFont(13, relativeTo: .footnote).accessibilityIdentifier("storageWarning")
          }
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading).padding(14)
        .background(CompanionStyle.surface)
      }
      .padding(.top, 4)
      SettingsHeading("Storage limits")
      SettingsGroup {
        detailRow("Largest record", value: "384 KB")
        detailRow("Cleanup check", value: checkLimit)
      }
      SettingsNote("Your iCloud plan is the only hard limit. When it is full, new requests stay on this iPhone, marked not sent.")
      SettingsHeading("Retention")
      SettingsGroup {
        Button { showsRetention.toggle() } label: {
          HStack(spacing: 12) {
            Text("Retention and local caches").designFont(16)
            Spacer(minLength: 0)
            DesignIcon("chevron-down").rotationEffect(.degrees(showsRetention ? 180 : 0))
              .foregroundStyle(CompanionStyle.secondaryText)
          }
          .frame(minHeight: 22).padding(.vertical, 12).padding(.horizontal, 14)
          .background(CompanionStyle.surface).contentShape(Rectangle())
        }
        .accessibilityIdentifier("storageRetention")
        .accessibilityValue(showsRetention ? "Expanded" : "Collapsed")
        if showsRetention {
          detailRow("Pairing requests", value: "5 minutes")
          detailRow("Mac status snapshots", value: "Up to 30 days")
          detailRow("Requested cloud views", value: "15 minutes")
          detailRow("Cached views on iPhone", value: "24 hours · 8 MiB maximum")
          detailRow("Status cache on iPhone", value: "8 MiB maximum")
          detailRow("Recent navigation cards", value: "4 MiB maximum")
          detailRow("Request outbox", value: "8 MiB maximum")
        }
      }
      SettingsNote("Status replaces the previous copy from each Mac. Each device clears expired data daily; forgetting a Mac clears its local cache.")
      SettingsNote("Full task histories, tool logs, and voice recordings are never synced. Pending input, unresolved decisions, and uncertain action outcomes are protected from cleanup.")
    }
  }

  private func detailRow(_ title: String, value: String) -> some View {
    let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 12))
    return layout {
      Text(title).designFont(16)
      if !textSize.isAccessibilitySize {
        Spacer(minLength: 0)
      }
      Text(value).designFont(15).foregroundStyle(CompanionStyle.secondaryText)
    }
    .fixedSize(horizontal: false, vertical: true)
    .frame(maxWidth: .infinity, minHeight: 22, alignment: .leading)
    .padding(.vertical, 12).padding(.horizontal, 14).background(CompanionStyle.surface)
  }
}

private struct VoiceSettingsView: View {
  @Environment(\.dynamicTypeSize) private var textSize

  private var dictationLanguage: String {
    let language = Locale.current.identifier.components(separatedBy: "@")[0]
    return Locale.current.localizedString(forIdentifier: language) ?? String(localized: "System language")
  }

  var body: some View {
    SettingsPage(title: "Voice") {
      SettingsGroup {
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 12))
        layout {
          Text("Dictation language").designFont(17)
          if !textSize.isAccessibilitySize {
            Spacer(minLength: 0)
          }
          Text(dictationLanguage).designFont(15).foregroundStyle(CompanionStyle.secondaryText)
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, minHeight: 22, alignment: .leading)
        .padding(.vertical, 12).padding(.horizontal, 14).background(CompanionStyle.surface)
        instruction("Speak to your Assistant", detail: "Choose a connected Mac in Assistant, then tap the microphone to dictate into an unsent draft.")
        instruction("Read replies aloud", detail: "Tap Listen on an Assistant reply. Uses this iPhone’s voice; replies do not play automatically.")
      }
      .padding(.top, 4)
      SettingsHeading("Voice privacy")
      SettingsNote("Supported languages are transcribed on your iPhone. Speech Recognition and Microphone permissions are requested only when you tap the microphone. If on-device recognition is unavailable, you can type instead.")
      SettingsNote("Recordings and partial transcripts are not stored in iCloud.")
    }
  }

  private func instruction(_ title: String, detail: String) -> some View {
    VStack(alignment: .leading, spacing: 2) {
      Text(title).designFont(17)
      Text(detail).designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
    }
    .fixedSize(horizontal: false, vertical: true)
    .frame(maxWidth: .infinity, alignment: .leading)
    .padding(.vertical, 12).padding(.horizontal, 14).background(CompanionStyle.surface)
  }
}
