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

/// The Settings pages a row opens.
enum SettingsRoute: Hashable {
  case mac(UUID), pair, account(HostingAccount.Provider), jira, chat, notifications, appearance, voice, recent, icloud, requests, usage
  /// A task host's: what moves to it, on the way to its first repository or from its page; adding a repository; a private one's risk screen.
  case whatMoves(UUID, adding: Bool), addRepository(UUID), addPrivate(UUID, repositoryID: Int64)
}

/// Light or dark for this iPhone's app, or the iPhone's own setting. Kept on this iPhone only.
enum Appearance: String, CaseIterable {
  case automatic, light, dark

  static let key = "appearance"

  /// The choice saved on this iPhone, read where SwiftUI's storage isn't.
  static var saved: Appearance {
    UserDefaults.standard.string(forKey: key).flatMap(Appearance.init) ?? .automatic
  }

  /// The look shown for this choice; in debug builds a UI test's `--ui-dark` or an Assistant fixture's look wins, so design captures
  /// don't depend on it.
  @MainActor var shown: Appearance {
    #if DEBUG
      if ProcessInfo.processInfo.arguments.contains("--ui-dark") {
        return .dark
      }
      if AssistantUIFixture.launchScenario != nil {
        return AssistantUIFixture.isDark ? .dark : .light
      }
    #endif
    return self
  }

  /// Gives a window this look, or leaves it to the iPhone. It is on the window before SwiftUI first draws in it and reaches all
  /// of it. `preferredColorScheme` reached it only after that draw, so a view that copied the look then began in the iPhone's:
  /// Home's tab, kept in a controller of its own, opened dark under Light and stayed so until something drew it again.
  @MainActor func put(on window: UIWindow) {
    window.overrideUserInterfaceStyle = switch self {
    case .automatic: .unspecified
    case .light: .light
    case .dark: .dark
    }
  }

  var title: String {
    switch self {
    case .automatic: String(localized: "Automatic")
    case .light: String(localized: "Light")
    case .dark: String(localized: "Dark")
    }
  }
}

/// Settings: the Macs, this iPhone's accounts and preferences, iCloud, and About.
struct SettingsHome: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(CloudConnectionService.self) private var connection
  @Environment(Shell.self) private var shell
  @Environment(Chats.self) private var chats
  @AppStorage(Talk.delayKey) private var delay = 3
  @AppStorage(Appearance.key) private var appearance = Appearance.automatic
  @State private var notificationsOn = true

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    ScrollView {
      VStack(alignment: .leading, spacing: 24) {
        Text("Settings").slateText(.h2).foregroundStyle(Slate.foreground).accessibilityAddTraits(.isHeader)
        if !notificationsOn, sync.isEnabled, !store.isPreview, !sync.paired.isEmpty {
          SlateNotice(icon: "bell-off", text: String(localized: "Notifications are off"), action: String(localized: "Turn on")) {
            if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
              UIApplication.shared.open(url)
            }
          }
        }
        let facts = LinkFacts(store: store, sync: sync)
        // A Mac on your server answers right away, so the slow-iCloud note is only for Macs that aren't.
        let slowMacs = facts.isDenied && feed.macs.contains { facts.route($0.id) != .server }
        if !feed.macs.isEmpty || store.isPreview {
          GroupedSection {
            link(.usage) {
              GroupedRow(title: String(localized: "Usage"), chevron: true) { IconTile(icon: "gauge") }
            }
            .accessibilityIdentifier("usage")
          }
        }
        VStack(alignment: .leading, spacing: 12) {
          Text("Computers").slateText(.h4).foregroundStyle(Slate.foreground).accessibilityAddTraits(.isHeader)
          // A task host has its own card above the Macs, one tap from its page.
          ForEach(feed.paired.filter(\.isHost)) { host in
            link(.mac(host.id)) {
              SlateCard {
                HStack(spacing: 12) {
                  CloudMark(size: 40)
                  VStack(alignment: .leading, spacing: 0) {
                    Text(host.name).slateText(.ui).foregroundStyle(Slate.foreground)
                    ReachLine(reach: .of(host, store: store, facts: facts), denied: facts.isDenied)
                  }
                  .frame(maxWidth: .infinity, alignment: .leading)
                  DesignIcon("chevron-right", size: 16).foregroundStyle(Slate.mutedForeground)
                }
                .padding(.horizontal, 16).padding(.vertical, 12).frame(minHeight: 64).contentShape(Rectangle())
                .accessibilityElement(children: .combine)
              }
            }
            .accessibilityIdentifier("cloudHost")
          }
          GroupedSection(footer: slowMacs ? String(localized: "Local Network is off for Shifting, so your Macs are reached through iCloud and taps take a few seconds. Turn it on in iOS Settings › Shifting › Local Network.") : nil) {
            ForEach(feed.paired.filter { !$0.isHost }) { mac in
              link(.mac(mac.id)) {
                HStack(spacing: 12) {
                  MacTile(icon: mac.icon)
                  VStack(alignment: .leading, spacing: 0) {
                    Text(mac.name).slateText(.ui).foregroundStyle(Slate.foreground)
                    ReachLine(reach: .of(mac, store: store, facts: facts), denied: facts.isDenied)
                  }
                  .frame(maxWidth: .infinity, alignment: .leading)
                  DesignIcon("chevron-right", size: 16).foregroundStyle(Slate.mutedForeground)
                }
                .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52).contentShape(Rectangle()).rowSeparator()
                .accessibilityElement(children: .combine)
              }
            }
            link(.pair) {
              GroupedRow(title: String(localized: "Pair a Mac"), chevron: true) { IconTile(icon: "plus") }
            }
            .accessibilityIdentifier("pairMac")
          }
        }
        if slowMacs {
          GroupedSection {
            Button { OpenSettingsButton.open() } label: {
              GroupedRow(title: String(localized: "Open Settings"), chevron: true) { IconTile(icon: "settings") }
            }
            .buttonStyle(.plain)
          }
        }
        GroupedSection(header: String(localized: "This iPhone"), big: true) {
          ForEach(HostingAccount.Provider.allCases, id: \.self) { provider in
            // Sample data shows the design's GitHub sign-in as alex; nothing is stored.
            let login = store.isPreview ? (provider == .github ? "alex" : nil) : sync.hosting.accounts.first { $0.provider == provider }?.login
            link(.account(provider)) {
              GroupedRow(title: provider.title, value: login ?? String(localized: "Sign in"), valueColor: login == nil ? Slate.brandText : Slate.mutedForeground,
                         chevron: true) { HostTile(provider: provider) }
            }
          }
          link(.jira) {
            let name = store.isPreview ? nil : sync.hosting.jiraAccounts.first?.name
            GroupedRow(title: "Jira", value: name ?? String(localized: "Sign in"), valueColor: name == nil ? Slate.brandText : Slate.mutedForeground, chevron: true) {
              IconTile(icon: "ticket")
            }
          }
          if chats.isIncluded {
            link(.chat) {
              GroupedRow(title: String(localized: "Chat"), value: chats.isOn ? String(localized: "On") : String(localized: "Off"), chevron: true) { IconTile(icon: "messages-square") }
            }
            .accessibilityIdentifier("settingsChat")
          }
          link(.notifications) {
            GroupedRow(title: String(localized: "Notifications"), value: notificationsOn ? String(localized: "On") : String(localized: "Off"), chevron: true) {
              IconTile(icon: "bell")
            }
          }
          link(.appearance) {
            GroupedRow(title: String(localized: "Appearance"), value: appearance.title, chevron: true) {
              IconTile(icon: appearance == .dark ? "moon" : "sun")
            }
          }
          .accessibilityIdentifier("settingsAppearance")
          link(.voice) {
            GroupedRow(title: String(localized: "Voice"), value: delay > 0 ? String(localized: "Sends after \(delay) s") : String(localized: "Review before sending"), chevron: true) {
              IconTile(icon: "audio-lines")
            }
          }
          .accessibilityIdentifier("settingsVoice")
          link(.recent) {
            GroupedRow(title: String(localized: "Recent history"), value: "\(store.filteredPullRequests(section: .recent).count) · \(String(localized: "\(store.recentDays) days"))", chevron: true) {
              IconTile(icon: "history")
            }
          }
        }
        GroupedSection(header: String(localized: "iCloud"), big: true) {
          link(.icloud) {
            GroupedRow(title: String(localized: "iCloud"), value: CloudStatus.label(sync: sync, connection: connection, preview: store.isPreview), chevron: true) {
              IconTile(icon: "cloud")
            }
          }
          .accessibilityIdentifier("settingsCloud")
          link(.requests) {
            let waiting = RequestsPage.waiting(sync)
            GroupedRow(title: String(localized: "Requests"), value: waiting > 0 ? String(localized: "\(waiting) waiting") : String(localized: "All delivered"),
                       valueColor: waiting > 0 ? Slate.warningText : Slate.mutedForeground, chevron: true) { IconTile(icon: "send") }
          }
        }
        GroupedSection(header: String(localized: "About"), big: true) {
          Link(destination: URL(string: "https://shifting-labs.github.io/shifting/privacy.html")!) {
            GroupedRow(title: String(localized: "Privacy policy")) { IconTile(icon: "hand") } trailing: {
              DesignIcon("arrow-up-right", size: 16).foregroundStyle(Slate.mutedForeground)
            }
          }
          .buttonStyle(.plain)
          Button {
            if store.isPreview {
              sync.exitSample(store: store)
            } else {
              sync.enterSample(store: store)
            }
          } label: {
            GroupedRow(title: store.isPreview ? String(localized: "Exit sample data") : String(localized: "Explore with sample data"), chevron: true) {
              IconTile(icon: "flask-conical")
            }
          }
          .buttonStyle(.plain)
        }
      }
      .padding(.horizontal, 16).padding(.bottom, 16)
    }
    .foldsAreas(shell)
    // An empty header keeps the title where Work's is.
    .areaBar(background: Slate.background) { TopBar {} middle: {} trailing: {} }
    .safeAreaInset(edge: .bottom, spacing: 0) { AreaDockBar(area: .settings, backdrop: Slate.background) {} }
    .background(Slate.background)
    .toolbar(.hidden, for: .navigationBar)
    .task { notificationsOn = await !DecisionAlertPermission.isDenied() }
    .modifier(ReadPolling(addresses: feed.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
  }

  private func link(_ route: SettingsRoute, @ViewBuilder label: () -> some View) -> some View {
    Button { shell.settingsPath.append(route) } label: { label() }.buttonStyle(.plain)
  }

  @ViewBuilder static func page(_ route: SettingsRoute) -> some View {
    switch route {
    case let .mac(id): ComputerPage(macID: id)
    case let .whatMoves(id, adding): WhatMovesPage(hostID: id, adding: adding)
    case let .addRepository(id): AddRepositoryPage(hostID: id)
    case let .addPrivate(id, repositoryID): AddPrivatePage(hostID: id, repositoryID: repositoryID)
    case .pair: PairPage()
    case let .account(provider): AccountPage(provider: provider)
    case .jira: JiraPage()
    case .chat: ChatSettingsPage()
    case .notifications: NotificationsPage()
    case .appearance: AppearancePage()
    case .voice: VoiceSettings()
    case .recent: RecentHistoryPage()
    case .icloud: CloudPage()
    case .requests: RequestsPage()
    case .usage: UsagePage()
    }
  }
}

/// A Settings page: the glass header over grouped content.
struct SettingsPage<Content: View>: View {
  let title: String
  @ViewBuilder var content: Content

  var body: some View {
    VStack(spacing: 0) {
      SlateHeader(title: title) { SlateBackButton() } trailing: { Color.clear.frame(width: 44, height: 44) }
      ScrollView {
        VStack(alignment: .leading, spacing: 24) { content }
          .padding(.horizontal, 16).padding(.top, 16).padding(.bottom, 24)
      }
    }
    .background(Slate.background)
    .toolbar(.hidden, for: .navigationBar)
  }
}

/// A computer's page, from Settings, a task or a card: the Cloud host's own, or a Mac's.
private struct ComputerPage: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let macID: UUID

  var body: some View {
    // From the pairing, which is here before the host's first status.
    if sync.isHost(macID) || store.isPreview && SampleData.isHost(macID) {
      HostPage(hostID: macID)
    } else {
      MacPage(macID: macID)
    }
  }
}

/// One paired Mac: its state, read-only repositories and Circles, model and version, and Forget.
private struct MacPage: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(\.dismiss) private var dismiss
  let macID: UUID

  var body: some View {
    let mac = Feed(store: store, sync: sync).mac(macID)
    let facts = store.macFacts[macID]
    let link = LinkFacts(store: store, sync: sync)
    let reach = MacReach.of(mac, store: store, facts: link)
    SettingsPage(title: mac.name) {
      MacHero(mac: mac, reach: reach)
      MacConnection(mac: mac, reach: reach, link: link)
      GroupedSection(header: String(localized: "Repositories"), footer: String(localized: "Edit on the Mac")) {
        let repositories = store.repositories.filter { $0.macID == macID }
        if repositories.isEmpty {
          GroupedRow(title: String(localized: "None watched"))
        }
        ForEach(repositories, id: \.scopedID) { repository in
          GroupedRow(title: repository.name, value: repository.provider == "GITLAB" ? "GitLab" : "GitHub") {
            IconTile(icon: "folder-git-2")
          }
        }
      }
      GroupedSection(header: String(localized: "Circles"), footer: String(localized: "Edit on the Mac")) {
        let circles = store.circles.filter { $0.macID == macID }
        if circles.isEmpty {
          GroupedRow(title: String(localized: "No Circles"))
        }
        ForEach(circles, id: \.scopedID) { circle in
          GroupedRow(title: circle.name, subtitle: String(localized: "\(circle.size) · \(circle.repositoryNames.isEmpty ? String(localized: "Any repository") : circle.repositoryNames.sorted().joined(separator: ", "))")) {
            IconTile(icon: "users")
          }
        }
      }
      GroupedSection(header: String(localized: "This Mac")) {
        GroupedRow(title: String(localized: "Model"), value: facts?.model ?? "—")
        GroupedRow(title: String(localized: "Version"), value: facts.map { "Shifting \($0.version)" } ?? "—")
      }
      GroupedSection {
        Button {
          overlays.alert(String(localized: "Forget \(mac.name) on this iPhone?"), message: String(localized: "Pair again with a new code."), actions: [
            .init(title: String(localized: "Forget"), destructive: true) {
              if !store.isPreview {
                sync.forget(macID, store: store)
              }
              dismiss()
            },
          ])
        } label: {
          Text("Forget on this iPhone").slateText(.ui).foregroundStyle(Slate.destructive).frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
            .padding(.horizontal, 16).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
      }
    }
  }
}

/// Pair a Mac: the six-digit code from the Mac, typed on a keypad; it pairs once the sixth digit is in.
struct PairPage: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.dismiss) private var dismiss
  @State private var code = ""
  @State private var chosen: UUID?
  @State private var failed: String?
  /// Grants on this iPhone when the page opened.
  @State private var grantsBefore: Set<UUID> = []
  /// The sixth digit's pairing, which waits for the Mac's approval while this page shows.
  @State private var pairing: Task<Void, Never>?

  #if DEBUG
    /// A UI fixture's Mac, shown as just paired with the Local Network explainer on sample data.
    static var fixtureExplainer: String?
  #endif

  var body: some View {
    let newMac = sync.newlyPaired(since: grantsBefore)
    let explainer = newMac.flatMap { sync.link.isAsked ? nil : $0.grant.macName } ?? fixtureExplainer
    VStack(spacing: 0) {
      SlateHeader(title: explainer.map { String(localized: "Paired with \($0)") } ?? String(localized: "Pair a Mac")) { SlateBackButton() } trailing: {
        Color.clear.frame(width: 44, height: 44)
      }
      if let explainer {
        ScrollView {
          LinkExplainer(macName: explainer) { allowed in
            if allowed, !store.isPreview {
              sync.link.allow()
              Task { await sync.startLink(store: store) }
            }
            dismiss()
          }
        }
      } else if !sync.isEnabled || store.isPreview {
        Text(store.isPreview ? "Exit sample data to pair a Mac." : "iCloud pairing is not available in this build.")
          .slateText(.muted).foregroundStyle(Slate.mutedForeground).multilineTextAlignment(.center).padding(.top, 60).padding(.horizontal, 24)
        Spacer()
      } else if let newMac {
        VStack(spacing: 12) {
          DesignIcon("circle-check", size: 32).foregroundStyle(Slate.successText).slateTile(64)
          Text("\(newMac.grant.macName) paired").slateText(.h4).foregroundStyle(Slate.foreground)
          if let model = store.macFacts[newMac.id]?.model {
            Text(model).slateText(.muted).foregroundStyle(Slate.mutedForeground)
          }
          Button("Done") { dismiss() }.buttonStyle(SlateButtonStyle(wide: true)).frame(width: 176)
          // Its repositories show here only with a sign-in, which this iPhone doesn't keep from an earlier pairing.
          if case let .signIn(macID, provider)? = sync.signInGap(store.repositories.filter { $0.macID == newMac.id && !store.canRead($0) }) {
            MacSignInNotice(macID: macID, provider: provider).padding(.horizontal, 16).padding(.top, 12)
          }
        }
        .padding(.top, 40)
        Spacer()
      } else {
        VStack(spacing: 16) {
          DesignIcon("monitor-smartphone", size: 32).foregroundStyle(Slate.foreground).slateTile(64)
          Text("Enter the code shown on your Mac").slateText(.ui).foregroundStyle(Slate.foreground)
          HStack(spacing: 8) {
            ForEach(0 ..< 6, id: \.self) { index in
              let character = index < code.count ? String(code[code.index(code.startIndex, offsetBy: index)]) : ""
              let now = failed == nil && index == code.count && !sync.isPairing
              let box = RoundedRectangle(cornerRadius: Slate.controlRadius)
              Text(character).slateText(SlateText(size: 24, line: 32, weight: .semibold, mono: true, relativeTo: .title2)).foregroundStyle(Slate.foreground)
                .frame(width: 44, height: 54)
                .overlay { box.strokeBorder(failed != nil ? Slate.destructive : now ? Slate.ring : Slate.input, lineWidth: 1) }
                .background { box.fill(Slate.background) }
                // Slate's focus ring: the ring color at half strength, 3 points outside the border.
                .background { box.inset(by: -3).fill(now ? Slate.ring.opacity(0.5) : .clear) }
            }
          }
          .accessibilityElement().accessibilityLabel("Six-digit pairing code").accessibilityValue(code.isEmpty ? String(localized: "Empty") : code)
          .accessibilityIdentifier("pairingCode")
          if sync.pairingMacs.count > 1 {
            FlowRow(spacing: 8, lineSpacing: 8) {
              ForEach(sync.pairingMacs) { mac in
                Button(mac.name) { chosen = mac.id }
                  .buttonStyle(SlateButtonStyle(kind: chosen == mac.id ? .default : .outline))
              }
            }
          }
          if sync.isPairing || sync.isDiscoveringMacs {
            HStack(spacing: 8) {
              Spinner(size: 16, color: Slate.mutedForeground)
              Text(sync.isPairing ? "Pairing…" : "Finding your Macs…")
            }
            .slateText(.muted).foregroundStyle(Slate.mutedForeground).frame(minHeight: 44)
          } else if let failed = failed ?? sync.pairingDiscoveryFailure {
            Label { Text(failed) } icon: { DesignIcon("circle-x", size: 16) }
              .slateText(.muted).foregroundStyle(Slate.destructive).multilineTextAlignment(.center)
            if CloudKitConnectionError.isFixedInSettings(failed) {
              OpenSettingsButton()
            }
          }
        }
        .padding(.top, 32).padding(.horizontal, 16)
        Spacer()
        keypad
      }
    }
    .background(Slate.background)
    .toolbar(.hidden, for: .navigationBar)
    .task {
      grantsBefore = Set(sync.paired.map(\.grant.grantID))
      guard sync.isEnabled, !store.isPreview else { return }
      await sync.discoverPairingMacs(store: store)
    }
    .onDisappear { pairing?.cancel() }
  }

  private var keypad: some View {
    let keys = ["1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "delete"]
    return LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 3), spacing: 8) {
      ForEach(keys, id: \.self) { key in
        if key.isEmpty {
          Color.clear.frame(height: 48)
        } else {
          Button { press(key) } label: {
            Group {
              if key == "delete" {
                DesignIcon("delete", size: 20)
              } else {
                Text(key).slateText(SlateText(size: 24, line: 32, relativeTo: .title2))
              }
            }
            .frame(maxWidth: .infinity, minHeight: 48)
          }
          .buttonStyle(SlateButtonStyle(kind: key == "delete" ? .ghost : .outline, wide: true))
          .accessibilityLabel(key == "delete" ? String(localized: "Delete") : key)
          .disabled(sync.isPairing)
        }
      }
    }
    .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    .padding(.horizontal, 8).padding(.top, 8).padding(.bottom, 4)
    .background(Slate.muted)
    .overlay(alignment: .top) { SlateDivider() }
  }

  private var fixtureExplainer: String? {
    #if DEBUG
      store.isPreview ? Self.fixtureExplainer : nil
    #else
      nil
    #endif
  }

  private func press(_ key: String) {
    failed = nil
    if key == "delete" {
      code = String(code.dropLast())
      return
    }
    guard code.count < 6 else { return }
    code += key
    guard code.count == 6 else { return }
    let entered = code
    pairing = Task {
      // A code made after this screen opened, or an iCloud sign-in since, needs another look for Macs first.
      while sync.isDiscoveringMacs, !Task.isCancelled {
        try? await Task.sleep(for: .milliseconds(100))
      }
      if sync.pairingMacs.isEmpty {
        await sync.discoverPairingMacs(store: store)
      }
      let macs = sync.pairingMacs
      guard let mac = chosen ?? (macs.count == 1 ? macs.first?.id : nil) else {
        failed = sync.pairingDiscoveryFailure
          ?? (macs.isEmpty ? String(localized: "No Mac has a code waiting. Create one on your Mac, then try again.") : String(localized: "Choose the Mac that shows this code."))
        return
      }
      // Pairing… lasts until the Mac approves: the paired page shows first, and its Mac's status follows, even after Done.
      if await sync.pair(code: entered, macID: mac, phoneName: UIDevice.current.name, store: store, approvalLooks: .seconds(2)),
         sync.newlyPaired(since: grantsBefore) != nil
      {
        Task { await sync.refresh(store: store, asked: true) }
      } else {
        code = ""
        // Left the page: the claim stays, and a later refresh still takes the Mac's approval.
        guard !Task.isCancelled else { return }
        failed = sync.message ?? String(localized: "That code didn’t work. Check it on your Mac.")
      }
    }
  }
}

/// GitHub or GitLab on this iPhone: a personal access token for reading pull requests and acting on them.
private struct AccountPage: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let provider: HostingAccount.Provider
  @State private var token = ""
  @State private var server = ""
  @State private var checking = false
  @State private var failed: String?
  @State private var asking: UUID?

  var body: some View {
    let account = sync.hosting.accounts.first { $0.provider == provider }
    let macs = Feed(store: store, sync: sync).macs.filter { sync.activeGrant($0.id) != nil }
    SettingsPage(title: provider.title) {
      if let account {
        GroupedSection {
          GroupedRow(title: String(localized: "Signed in as"), value: account.login)
          GroupedRow(title: String(localized: "Server"), value: account.serverHost)
          if let mac = account.macID.flatMap({ id in sync.paired.first { $0.id == id } }) {
            GroupedRow(title: String(localized: "From"), value: mac.grant.macName)
          }
        }
        GroupedSection {
          Button { sync.signOut(account) } label: {
            Text("Sign out").slateText(.ui).foregroundStyle(Slate.destructive).frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
              .padding(.horizontal, 16).contentShape(Rectangle())
          }
          .buttonStyle(.plain)
        }
      } else {
        if !macs.isEmpty {
          GroupedSection(footer: String(localized: "The Mac sends only its \(provider.title) sign-in, encrypted so only this iPhone can read it. It’s deleted here when you forget the Mac or the Mac removes this iPhone.")) {
            ForEach(macs) { mac in
              Button { Task { await useSignIn(from: mac.id) } } label: {
                HStack(spacing: 12) {
                  IconTile(icon: mac.icon)
                  Text("Use \(mac.name)'s sign-in").slateText(.ui).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
                  if asking == mac.id {
                    Spinner(size: 16, color: Slate.mutedForeground)
                  }
                }
                .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52).contentShape(Rectangle()).rowSeparator()
              }
              .buttonStyle(.plain)
              .disabled(asking != nil)
            }
          }
          if let note = sync.signInNotes[provider.rawValue] {
            Text(note).slateText(.muted).foregroundStyle(Slate.mutedForeground).padding(.horizontal, 4)
          }
        }
        GroupedSection(header: String(localized: "Personal access token"), footer: String(localized: "Scopes: \(provider == .github ? "repo, read:org" : "api, read_user")")) {
          SecureField("Token", text: $token).slateText(.muted).foregroundStyle(Slate.foreground)
            .padding(.horizontal, 12).frame(minHeight: 44)
            .overlay { RoundedRectangle(cornerRadius: Slate.controlRadius).strokeBorder(Slate.input, lineWidth: 1) }
            .padding(.horizontal, 16).padding(.vertical, 8).rowSeparator()
            .textInputAutocapitalization(.never).autocorrectionDisabled()
          HStack {
            Text("Server").slateText(.ui).foregroundStyle(Slate.foreground)
            TextField(provider.defaultHost, text: $server).slateText(.muted).multilineTextAlignment(.trailing).foregroundStyle(Slate.foreground)
              .textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
          }
          .padding(.horizontal, 16).frame(minHeight: 52).rowSeparator()
        }
        if let failed {
          Label { Text(failed) } icon: { DesignIcon("circle-x", size: 16) }.slateText(.muted).foregroundStyle(Slate.destructive).padding(.horizontal, 4)
        }
        Button { Task { await signIn() } } label: {
          HStack(spacing: 8) {
            if checking {
              Spinner(size: 16, color: Slate.primaryForeground)
            }
            Text(checking ? "Checking…" : "Sign in")
          }
        }
        .buttonStyle(SlateButtonStyle(wide: true))
        .disabled(token.isEmpty || checking)
      }
    }
  }

  private func useSignIn(from macID: UUID) async {
    asking = macID
    defer { asking = nil }
    await sync.useSignIn(from: macID, provider: provider, store: store)
  }

  private func signIn() async {
    checking = true
    failed = nil
    defer { checking = false }
    do {
      _ = try await sync.hosting.add(provider: provider, serverHost: server.isEmpty ? provider.defaultHost : server, token: token)
      token = ""
    } catch {
      failed = String(localized: "Token rejected · check its scopes")
    }
  }
}

/// Jira on this iPhone: the accounts a Mac handed over, for reading tickets and picking a new ticket's site. There is no token to
/// type here; a ticket made from the phone is made by that Mac with its own sign-in.
private struct JiraPage: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @State private var asking: UUID?

  var body: some View {
    let macs = Feed(store: store, sync: sync).macs.filter { sync.activeGrant($0.id) != nil }
    SettingsPage(title: "Jira") {
      ForEach(sync.hosting.jiraAccounts) { account in
        GroupedSection {
          GroupedRow(title: String(localized: "Signed in as"), value: account.name)
          GroupedRow(title: String(localized: "Sites"), value: account.sites.map(\.name).formatted())
          if let mac = sync.paired.first(where: { $0.id == account.macID }) {
            GroupedRow(title: String(localized: "From"), value: mac.grant.macName)
          }
          Button { sync.hosting.remove(account) } label: {
            Text("Sign out").slateText(.ui).foregroundStyle(Slate.destructive).frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
              .padding(.horizontal, 16).contentShape(Rectangle())
          }
          .buttonStyle(.plain)
        }
      }
      if macs.isEmpty {
        Text("Pair a Mac that's signed in to Jira, then use its sign-in here.").slateText(.muted).foregroundStyle(Slate.mutedForeground).padding(.horizontal, 4)
      } else {
        GroupedSection(footer: String(localized: "The Mac sends only its Jira sign-ins, encrypted so only this iPhone can read them. They’re deleted here when you forget the Mac or the Mac removes this iPhone.")) {
          ForEach(macs) { mac in
            Button { Task { await useSignIn(from: mac.id) } } label: {
              HStack(spacing: 12) {
                IconTile(icon: mac.icon)
                Text("Use \(mac.name)'s sign-in").slateText(.ui).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
                if asking == mac.id {
                  Spinner(size: 16, color: Slate.mutedForeground)
                }
              }
              .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52).contentShape(Rectangle()).rowSeparator()
            }
            .buttonStyle(.plain)
            .disabled(asking != nil)
          }
        }
        if let note = sync.signInNotes["JIRA"] {
          Text(note).slateText(.muted).foregroundStyle(Slate.mutedForeground).padding(.horizontal, 4)
        }
      }
    }
  }

  private func useSignIn(from macID: UUID) async {
    asking = macID
    defer { asking = nil }
    await sync.useJiraSignIn(from: macID, store: store)
  }
}

/// Which alerts reach this iPhone: decisions, results, stopped tasks and reminders.
private struct NotificationsPage: View {
  @Environment(CompanionSyncService.self) private var sync
  @State private var kinds = PhoneAlerts.enabledKinds()

  var body: some View {
    SettingsPage(title: String(localized: "Notifications")) {
      GroupedSection(header: String(localized: "Notify me about")) {
        toggle(.decision, String(localized: "Decisions"))
        toggle(.result, String(localized: "Results"))
        toggle(.stopped, String(localized: "Stopped tasks"))
        toggle(.reminder, String(localized: "Reminders"))
      }
    }
  }

  private func toggle(_ kind: PhoneAlerts.Kind, _ title: String) -> some View {
    Toggle(isOn: Binding(get: { kinds.contains(kind) }, set: { on in
      if on {
        kinds.insert(kind)
      } else {
        kinds.remove(kind)
      }
      let saved = kinds
      Task { await sync.setAlertKinds(saved) }
    })) { Text(title).slateText(.ui).foregroundStyle(Slate.foreground) }
      .toggleStyle(SlateToggleStyle()).padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52).rowSeparator()
  }
}

/// Appearance: Automatic follows the iPhone; Light or Dark keeps the app in that look.
private struct AppearancePage: View {
  @AppStorage(Appearance.key) private var appearance = Appearance.automatic

  var body: some View {
    SettingsPage(title: String(localized: "Appearance")) {
      GroupedSection {
        ForEach(Appearance.allCases, id: \.self) { choice in
          Button { appearance = choice } label: {
            GroupedRow(title: choice.title) { EmptyView() } trailing: {
              if appearance == choice {
                DesignIcon("check", size: 16).foregroundStyle(Slate.foreground)
              }
            }
          }
          .buttonStyle(.plain)
          .accessibilityAddTraits(appearance == choice ? .isSelected : [])
        }
      }
    }
  }
}

/// Recent pull requests on this iPhone: how long they stay, and Clear.
private struct RecentHistoryPage: View {
  @Environment(AppStore.self) private var store
  @Environment(Overlays.self) private var overlays

  var body: some View {
    @Bindable var store = store
    let count = store.filteredPullRequests(section: .recent).count
    SettingsPage(title: String(localized: "Recent history")) {
      GroupedSection {
        GroupedRow(title: String(localized: "On this iPhone"), value: count == 1 ? String(localized: "1 pull request") : String(localized: "\(count) pull requests"))
      }
      GroupedSection(header: String(localized: "Keep for")) {
        ForEach(AppStore.recentDayChoices, id: \.self) { days in
          Button { store.recentDays = days } label: {
            GroupedRow(title: String(localized: "\(days) days")) { EmptyView() } trailing: {
              if store.recentDays == days {
                DesignIcon("check", size: 16).foregroundStyle(Slate.foreground)
              }
            }
          }
          .buttonStyle(.plain)
          .accessibilityAddTraits(store.recentDays == days ? .isSelected : [])
        }
      }
      GroupedSection {
        Button {
          overlays.alert(String(localized: "Clear recent history?"), message: String(localized: "Only this iPhone’s list is cleared."), actions: [
            .init(title: String(localized: "Clear history"), destructive: true) {
              store.clearRecent()
              overlays.show(toast: String(localized: "History cleared"))
            },
          ])
        } label: {
          Text("Clear history").slateText(.ui).foregroundStyle(Slate.destructive).opacity(count == 0 ? 0.5 : 1)
            .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading).padding(.horizontal, 16).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(count == 0)
        .accessibilityIdentifier("clearRecentHistory")
      }
    }
  }
}

/// The iCloud status line Settings shows.
enum CloudStatus {
  @MainActor static func label(sync: CompanionSyncService, connection: CloudConnectionService, preview: Bool) -> String {
    if preview {
      return String(localized: "Sample data")
    }
    if !connection.isEnabled {
      return String(localized: "Not available")
    }
    if sync.isOffline {
      return String(localized: "Offline")
    }
    if CloudKitConnectionError.isFixedInSettings(sync.message) {
      return String(localized: "Sign in needed")
    }
    switch connection.state {
    case .unchecked: return sync.accountVerified ? String(localized: "Connected") : String(localized: "Not checked")
    case .checking: return String(localized: "Checking…")
    case .verified: return String(localized: "Connected")
    case .failed: return String(localized: "Not connected")
    }
  }
}

/// iCloud: whether this iPhone reaches its private database, what Shifting stores there, and requests.
private struct CloudPage: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(CloudConnectionService.self) private var connection
  @Environment(Shell.self) private var shell

  var body: some View {
    SettingsPage(title: String(localized: "iCloud")) {
      ICloudNotice()
      GroupedSection(footer: store.isPreview ? String(localized: "Exit sample data to check your iCloud connection. Sample data is never uploaded.") : nil) {
        GroupedRow(title: String(localized: "Status"), value: CloudStatus.label(sync: sync, connection: connection, preview: store.isPreview))
        if let bytes = store.isPreview ? nil : sync.contentBytes {
          GroupedRow(title: String(localized: "Storage"), value: ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file))
        }
        Button { shell.settingsPath.append(SettingsRoute.requests) } label: {
          let waiting = RequestsPage.waiting(sync)
          GroupedRow(title: String(localized: "Requests"), value: waiting > 0 ? String(localized: "\(waiting) waiting") : String(localized: "All delivered"), chevron: true)
        }
        .buttonStyle(.plain)
      }
      if !store.isPreview {
        Button { Task { await connection.check() } } label: {
          Text("Check connection")
        }
        .buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
        .disabled(!connection.isEnabled)
        .accessibilityIdentifier("checkCloudConnection")
      }
    }
  }
}

/// Requests from this iPhone and where each one is: waiting, delivered, done or failed.
struct RequestsPage: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync

  /// A request's state as one line: done or delivered with how long it took, waiting through iCloud while it travels there,
  /// otherwise its state with the Mac and when it was sent.
  nonisolated static func line(_ entry: OutboxEntry, mac: MacBadge, linked: Bool, now: Date = .now) -> (icon: String, tone: Tone, text: String, spinning: Bool, cloud: Bool) {
    let delivery = Delivery.of(entry, mac: mac, now: now)
    switch entry.state(now: now) {
    case .completed:
      return (delivery.icon, delivery.tone, entry.took(done: true).map { String(localized: "Done on \(mac.name) · \(OutboxEntry.took($0))") } ?? delivery.label, false, false)
    case .accepted:
      let took = entry.took().map(OutboxEntry.took) ?? ""
      return (delivery.icon, delivery.tone, entry.throughICloud(linked: linked) ? String(localized: "Delivered through iCloud · \(took)") : String(localized: "Delivered to \(mac.name) · \(took)"),
              false, false)
    case .working:
      let took = entry.took().map(OutboxEntry.took) ?? ""
      return ("loader", .info, String(localized: "Working on \(mac.name) · \(took)"), true, false)
    case .cloudSubmitted where mac.online, .deliveryUnconfirmed where entry.throughICloud(linked: linked) && mac.online:
      return ("loader", .info, String(localized: "Waiting · through iCloud"), true, true)
    default:
      let label = delivery.label.contains(mac.name) ? delivery.label : "\(delivery.label) · \(mac.name)"
      return (delivery.icon, delivery.tone, "\(label) · \(Feed.clock(entry.request.createdAt, now: now))", false, false)
    }
  }

  /// Saved here or on its way, not yet accepted by its Mac.
  static func waiting(_ sync: CompanionSyncService) -> Int {
    sync.outbox.visibleEntries.count { [.localUnsent, .deliveryUnconfirmed, .cloudSubmitted].contains($0.state()) }
  }

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let facts = LinkFacts(store: store, sync: sync)
    let entries = sync.outbox.visibleEntries.reversed()
    SettingsPage(title: String(localized: "Requests")) {
      if entries.isEmpty {
        SlateEmpty(icon: "send", title: String(localized: "No requests from this iPhone")) {}
      } else {
        GroupedSection {
          ForEach(Array(entries), id: \.id) { entry in
            let line = Self.line(entry, mac: feed.mac(entry.request.destinationMacID), linked: facts.route(entry.request.destinationMacID).isDirect)
            HStack(spacing: 10) {
              TintTile(icon: line.icon, color: line.tone == .neutral ? Slate.foreground : line.tone.slate, spinning: line.spinning)
              VStack(alignment: .leading, spacing: 0) {
                Text(entry.title).slateText(.ui).foregroundStyle(Slate.foreground)
                HStack(spacing: 4) {
                  if line.cloud {
                    DesignIcon("cloud", size: 12)
                  }
                  Text(line.text)
                }
                .slateCaption()
              }
              .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52).rowSeparator()
            .accessibilityElement(children: .combine)
            .contextMenu {
              if entry.state() == .localUnsent || entry.state() == .deliveryUnconfirmed {
                Button("Retry the same request") { Task { await sync.retryRequest(entry.id, store: store) } }
              }
              if entry.state() == .localUnsent {
                Button("Discard unsent request", role: .destructive) { try? sync.outbox.discardUnsent(entry.id) }
              }
            }
          }
        }
      }
    }
  }
}
