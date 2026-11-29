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
  case mac(UUID), pair, account(HostingAccount.Provider), notifications, appearance, voice, recent, icloud, requests
}

/// Light or dark for this iPhone's app, or the iPhone's own setting. Kept on this iPhone only.
enum Appearance: String, CaseIterable {
  case automatic, light, dark

  static let key = "appearance"

  var scheme: ColorScheme? {
    switch self {
    case .automatic: nil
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
  @AppStorage(Talk.delayKey) private var delay = 3
  @AppStorage(Appearance.key) private var appearance = Appearance.automatic
  @State private var notificationsOn = true

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    ScrollView {
      VStack(alignment: .leading, spacing: 16) {
        Text("Settings").shFont(34, 41, weight: .bold, relativeTo: .largeTitle).foregroundStyle(SH.fg)
          .padding(.horizontal, 4).padding(.top, 6).accessibilityAddTraits(.isHeader)
        if !notificationsOn, sync.isEnabled, !store.isPreview, !sync.paired.isEmpty {
          NoticeRow(icon: "bell-off", text: String(localized: "Notifications are off"), tone: .warn, action: String(localized: "Turn on")) {
            if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
              UIApplication.shared.open(url)
            }
          }
        }
        let facts = LinkFacts(store: store, sync: sync)
        GroupedSection(header: String(localized: "Macs"),
                       footer: facts.isDenied && !feed.macs.isEmpty ? String(localized: "Local Network is off for Shifting, so your Macs are reached through iCloud and taps take a few seconds. Turn it on in iOS Settings › Shifting › Local Network.") : nil)
        {
          ForEach(feed.macs) { mac in
            link(.mac(mac.id)) {
              HStack(spacing: 12) {
                MacTile(icon: mac.icon)
                VStack(alignment: .leading, spacing: 1) {
                  Text(mac.name).shFont(17, 22).foregroundStyle(SH.fg)
                  ReachLine(reach: .of(mac, store: store, facts: facts), denied: facts.isDenied)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                DesignIcon("chevron-right", size: 17).foregroundStyle(SH.fg3)
              }
              .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 52).contentShape(Rectangle()).rowSeparator()
              .accessibilityElement(children: .combine)
            }
          }
          link(.pair) {
            GroupedRow(title: String(localized: "Pair a Mac")) { TintTile(icon: "plus", color: SH.info, tint: SH.infoTint) }
          }
          .accessibilityIdentifier("pairMac")
        }
        if facts.isDenied, !feed.macs.isEmpty {
          GroupedSection {
            Button { OpenSettingsButton.open() } label: {
              GroupedRow(title: String(localized: "Open Settings"), chevron: true) { TintTile(icon: "settings", color: SH.info, tint: SH.infoTint) }
            }
            .buttonStyle(.plain)
          }
        }
        GroupedSection(header: String(localized: "This iPhone")) {
          ForEach(HostingAccount.Provider.allCases, id: \.self) { provider in
            // Sample data shows the design's GitHub sign-in as alex; nothing is stored.
            let login = store.isPreview ? (provider == .github ? "alex" : nil) : sync.hosting.accounts.first { $0.provider == provider }?.login
            link(.account(provider)) {
              GroupedRow(title: provider.title, chevron: true) { IconTile(icon: "key-round", color: SH.color(0x24292F, 0x24292F)) } trailing: {
                Text(login ?? String(localized: "Sign in")).shFont(16, 21, relativeTo: .callout).foregroundStyle(login == nil ? SH.brandText : SH.fg2)
              }
            }
          }
          link(.notifications) {
            GroupedRow(title: String(localized: "Notifications"), value: notificationsOn ? String(localized: "On") : String(localized: "Off"), chevron: true) {
              IconTile(icon: "bell", color: SH.color(0xCF222E, 0xCF222E))
            }
          }
          link(.appearance) {
            GroupedRow(title: String(localized: "Appearance"), value: appearance.title, chevron: true) {
              IconTile(icon: appearance == .dark ? "moon" : "sun", color: SH.color(0x57606A, 0x57606A))
            }
          }
          .accessibilityIdentifier("settingsAppearance")
          link(.voice) {
            GroupedRow(title: String(localized: "Voice"), value: delay > 0 ? String(localized: "Sends after \(delay) s") : String(localized: "Review before sending"), chevron: true) {
              IconTile(icon: "audio-lines", color: SH.color(0xBC4C00, 0xBC4C00))
            }
          }
          .accessibilityIdentifier("settingsVoice")
          link(.recent) {
            GroupedRow(title: String(localized: "Recent history"), value: "\(store.filteredPullRequests(section: .recent).count) · \(String(localized: "\(store.recentDays) days"))", chevron: true) {
              IconTile(icon: "history", color: SH.color(0x57606A, 0x57606A))
            }
          }
        }
        GroupedSection(header: String(localized: "iCloud")) {
          link(.icloud) {
            GroupedRow(title: String(localized: "iCloud"), value: CloudStatus.label(sync: sync, connection: connection, preview: store.isPreview), chevron: true) {
              IconTile(icon: "cloud", color: SH.color(0x0969DA, 0x0969DA))
            }
          }
          .accessibilityIdentifier("settingsCloud")
          link(.requests) {
            let waiting = RequestsPage.waiting(sync)
            GroupedRow(title: String(localized: "Requests"), chevron: true) { IconTile(icon: "send", color: SH.color(0x1B7C83, 0x1B7C83)) } trailing: {
              Text(waiting > 0 ? String(localized: "\(waiting) waiting") : String(localized: "All delivered"))
                .shFont(16, 21, relativeTo: .callout).foregroundStyle(waiting > 0 ? SH.warn : SH.fg2)
            }
          }
        }
        GroupedSection(header: String(localized: "About")) {
          Link(destination: URL(string: "https://shifting-labs.github.io/shifting/privacy.html")!) {
            GroupedRow(title: String(localized: "Privacy policy")) { IconTile(icon: "hand", color: SH.color(0x57606A, 0x57606A)) } trailing: {
              DesignIcon("arrow-up-right", size: 17).foregroundStyle(SH.fg3)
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
              IconTile(icon: "flask-conical", color: SH.brand)
            }
          }
          .buttonStyle(.plain)
        }
      }
      .padding(.horizontal, 16).padding(.bottom, 24)
    }
    .areaBar(background: SH.grouped) { TopBar(area: .settings) { EmptyView() } trailing: { EmptyView() } }
    .background(SH.grouped)
    .toolbar(.hidden, for: .navigationBar)
    .task { notificationsOn = await !DecisionAlertPermission.isDenied() }
    .modifier(ReadPolling(addresses: feed.macs.map { ReadAddress(macID: $0.id, query: .catalog) }))
  }

  private func link(_ route: SettingsRoute, @ViewBuilder label: () -> some View) -> some View {
    Button { shell.settingsPath.append(route) } label: { label() }.buttonStyle(.plain)
  }

  @ViewBuilder static func page(_ route: SettingsRoute) -> some View {
    switch route {
    case let .mac(id): MacPage(macID: id)
    case .pair: PairPage()
    case let .account(provider): AccountPage(provider: provider)
    case .notifications: NotificationsPage()
    case .appearance: AppearancePage()
    case .voice: VoiceSettings()
    case .recent: RecentHistoryPage()
    case .icloud: CloudPage()
    case .requests: RequestsPage()
    }
  }
}

/// A Settings page: the glass header over grouped content.
private struct SettingsPage<Content: View>: View {
  let title: String
  @ViewBuilder var content: Content

  var body: some View {
    VStack(spacing: 0) {
      NavHeader(title: title) { BackButton() } trailing: { EmptyView() }
      ScrollView {
        VStack(alignment: .leading, spacing: 16) { content }
          .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 24)
      }
    }
    .background(SH.grouped)
    .toolbar(.hidden, for: .navigationBar)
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
            DesignIcon("folder-git-2", size: 18).foregroundStyle(SH.fg2).frame(width: 30, height: 30).background(SH.raised, in: RoundedRectangle(cornerRadius: 8))
          }
        }
      }
      GroupedSection(header: String(localized: "Circles"), footer: String(localized: "Edit on the Mac")) {
        let circles = store.circles.filter { $0.macID == macID }
        if circles.isEmpty {
          GroupedRow(title: String(localized: "No Circles"))
        }
        ForEach(circles, id: \.scopedID) { circle in
          GroupedRow(title: circle.name, subtitle: String(localized: "\(circle.members.count) people · \(circle.repositoryNames.isEmpty ? String(localized: "Any repository") : circle.repositoryNames.sorted().joined(separator: ", "))")) {
            DesignIcon("users", size: 18).foregroundStyle(SH.fg2).frame(width: 30, height: 30)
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
          Text("Forget on this iPhone").shFont(17, 22).foregroundStyle(SH.bad).frame(maxWidth: .infinity, minHeight: 52, alignment: .leading).padding(.horizontal, 16)
            .contentShape(Rectangle())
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
  /// Grants on this iPhone when the page opened. A grant, not a Mac: pairing a Mac again gives it a new grant under the same Mac ID.
  @State private var grantsBefore: Set<UUID> = []

  #if DEBUG
    /// A UI fixture's Mac, shown as just paired with the Local Network explainer on sample data.
    static var fixtureExplainer: String?
  #endif

  var body: some View {
    let newMac = sync.paired.first { !grantsBefore.contains($0.grant.grantID) && $0.grant.status == .active }
    let explainer = newMac.flatMap { sync.link.isAsked ? nil : $0.grant.macName } ?? fixtureExplainer
    VStack(spacing: 0) {
      NavHeader(title: explainer.map { String(localized: "Paired with \($0)") } ?? String(localized: "Pair a Mac")) { BackButton() } trailing: { EmptyView() }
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
          .shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg2).multilineTextAlignment(.center).padding(.top, 60).padding(.horizontal, 24)
        Spacer()
      } else if let newMac {
        VStack(spacing: 14) {
          DesignIcon("circle-check", size: 52).foregroundStyle(SH.ok)
          Text("\(newMac.grant.macName) paired").shFont(22, 28, weight: .bold, relativeTo: .title2)
          if let model = store.macFacts[newMac.id]?.model {
            Text(model).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2)
          }
          Button("Done") { dismiss() }.buttonStyle(SHButtonStyle(kind: .primary, fill: false)).frame(width: 175)
        }
        .padding(.top, 40)
        Spacer()
      } else {
        VStack(spacing: 14) {
          DesignIcon("monitor-smartphone", size: 38).foregroundStyle(SH.fg2)
          Text("Enter the code shown on your Mac").shFont(17, 22, relativeTo: .headline).foregroundStyle(SH.fg)
          HStack(spacing: 8) {
            ForEach(0 ..< 6, id: \.self) { index in
              let character = index < code.count ? String(code[code.index(code.startIndex, offsetBy: index)]) : ""
              Text(character).shFont(24, 30, weight: .semibold, mono: true, relativeTo: .title2).foregroundStyle(SH.fg)
                .frame(width: 44, height: 54).background(SH.surface, in: RoundedRectangle(cornerRadius: 10))
                .overlay {
                  RoundedRectangle(cornerRadius: 10)
                    .strokeBorder(failed != nil ? SH.bad : index == code.count && !sync.isPairing ? SH.brand : SH.line, lineWidth: index == code.count ? 2 : 1)
                }
            }
          }
          .accessibilityElement().accessibilityLabel("Six-digit pairing code").accessibilityValue(code.isEmpty ? String(localized: "Empty") : code)
          .accessibilityIdentifier("pairingCode")
          if sync.pairingMacs.count > 1 {
            FlowRow(spacing: 8, lineSpacing: 8) {
              ForEach(sync.pairingMacs) { mac in
                Button(mac.name) { chosen = mac.id }
                  .buttonStyle(SHButtonStyle(kind: chosen == mac.id ? .primary : .outline, height: 36, fill: false))
              }
            }
          }
          if sync.isPairing || sync.isDiscoveringMacs {
            HStack(spacing: 8) {
              Spinner(size: 16, color: SH.fg2)
              Text(sync.isPairing ? "Pairing…" : "Finding your Macs…")
            }
            .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2)
          } else if let failed = failed ?? sync.pairingDiscoveryFailure {
            Label { Text(failed) } icon: { DesignIcon("circle-x", size: 15) }
              .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.bad).multilineTextAlignment(.center)
            if CloudKitConnectionError.isFixedInSettings(failed) {
              OpenSettingsButton()
            }
          }
        }
        .padding(.top, 24).padding(.horizontal, 24)
        Spacer()
        keypad
      }
    }
    .background(explainer == nil ? SH.page : SH.grouped)
    .toolbar(.hidden, for: .navigationBar)
    .task {
      grantsBefore = Set(sync.paired.map(\.grant.grantID))
      guard sync.isEnabled, !store.isPreview else { return }
      await sync.discoverPairingMacs(store: store)
    }
  }

  private var keypad: some View {
    let keys = ["1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "delete"]
    return LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 3), spacing: 7) {
      ForEach(keys, id: \.self) { key in
        if key.isEmpty {
          Color.clear.frame(height: 47)
        } else {
          Button { press(key) } label: {
            Group {
              if key == "delete" {
                DesignIcon("delete", size: 22)
              } else {
                Text(key).font(.system(size: 25))
              }
            }
            .foregroundStyle(SH.fg).frame(maxWidth: .infinity, minHeight: 47)
            .background(key == "delete" ? .clear : SH.surface, in: RoundedRectangle(cornerRadius: 8))
            .shadow(color: .black.opacity(key == "delete" ? 0 : 0.15), radius: 0, y: 1)
          }
          .buttonStyle(.plain)
          .accessibilityLabel(key == "delete" ? String(localized: "Delete") : key)
          .disabled(sync.isPairing)
        }
      }
    }
    .padding(.horizontal, 6).padding(.top, 8).padding(.bottom, 4)
    .background(SH.grouped)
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
    Task {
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
      if await sync.pair(code: entered, macID: mac, phoneName: UIDevice.current.name, store: store) {
        await sync.refresh(store: store, asked: true)
      } else {
        failed = sync.message ?? String(localized: "That code didn’t work. Check it on your Mac.")
        code = ""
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
            Text("Sign out").shFont(17, 22).foregroundStyle(SH.bad).frame(maxWidth: .infinity, minHeight: 52, alignment: .leading).padding(.horizontal, 16)
              .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
        }
      } else {
        if !macs.isEmpty {
          GroupedSection(footer: String(localized: "The Mac sends only its \(provider.title) sign-in, encrypted so only this iPhone can read it. Forgetting the Mac deletes it here.")) {
            ForEach(macs) { mac in
              Button { Task { await useSignIn(from: mac.id) } } label: {
                HStack(spacing: 12) {
                  DesignIcon(mac.icon, size: 18).foregroundStyle(mac.color).frame(width: 30, height: 30).background(SH.raised, in: RoundedRectangle(cornerRadius: 8))
                  Text("Use \(mac.name)'s sign-in").shFont(17, 22).foregroundStyle(SH.brandText).frame(maxWidth: .infinity, alignment: .leading)
                  if asking == mac.id {
                    Spinner(size: 16, color: .primary)
                  }
                }
                .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 52).contentShape(Rectangle()).rowSeparator()
              }
              .buttonStyle(.plain)
              .disabled(asking != nil)
            }
          }
          if let note = sync.signInNote {
            Text(note).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2).padding(.horizontal, 12)
          }
        }
        GroupedSection(header: String(localized: "Personal access token"), footer: String(localized: "Scopes: \(provider == .github ? "repo, read:org" : "api, read_user")")) {
          SecureField("Token", text: $token).shFont(17, 22).padding(.horizontal, 16).frame(minHeight: 52).rowSeparator()
            .textInputAutocapitalization(.never).autocorrectionDisabled()
          HStack {
            Text("Server").shFont(17, 22).foregroundStyle(SH.fg)
            TextField(provider.defaultHost, text: $server).shFont(17, 22).multilineTextAlignment(.trailing).foregroundStyle(SH.fg)
              .textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
          }
          .padding(.horizontal, 16).frame(minHeight: 52).rowSeparator()
        }
        if let failed {
          Label { Text(failed) } icon: { DesignIcon("circle-x", size: 15) }.shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.bad).padding(.horizontal, 12)
        }
        Button { Task { await signIn() } } label: {
          HStack(spacing: 8) {
            if checking {
              Spinner(size: 16, color: token.isEmpty ? SH.fg3 : .white)
            }
            Text(checking ? "Checking…" : "Sign in")
          }
          .shFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(token.isEmpty ? SH.fg3 : .white)
          .frame(maxWidth: .infinity, minHeight: 48).background(token.isEmpty ? SH.pill : SH.brand, in: Capsule())
        }
        .buttonStyle(.plain)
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

/// Which alerts reach this iPhone: decisions, results and stopped tasks.
private struct NotificationsPage: View {
  @Environment(CompanionSyncService.self) private var sync
  @State private var kinds = PhoneAlerts.enabledKinds()

  var body: some View {
    SettingsPage(title: String(localized: "Notifications")) {
      GroupedSection(header: String(localized: "Notify me about")) {
        toggle(.decision, String(localized: "Decisions"))
        toggle(.result, String(localized: "Results"))
        toggle(.stopped, String(localized: "Stopped tasks"))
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
    })) { Text(title).shFont(17, 22).foregroundStyle(SH.fg) }
      .tint(SH.switchOn).padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 52).rowSeparator()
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
                DesignIcon("check", size: 19).foregroundStyle(SH.brandText)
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
                DesignIcon("check", size: 19).foregroundStyle(SH.brandText)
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
          Text("Clear history").shFont(17, 22).foregroundStyle(count == 0 ? SH.fg3 : SH.bad).frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
            .padding(.horizontal, 16).contentShape(Rectangle())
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
          Text("Check connection").shFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(SH.brandText).frame(maxWidth: .infinity, minHeight: 44)
        }
        .buttonStyle(.plain)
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
        Text("No requests from this iPhone").shFont(17, 22).foregroundStyle(SH.fg2).frame(maxWidth: .infinity).padding(.top, 60)
      } else {
        GroupedSection {
          ForEach(Array(entries), id: \.id) { entry in
            let line = Self.line(entry, mac: feed.mac(entry.request.destinationMacID), linked: facts.route(entry.request.destinationMacID) == .link)
            HStack(spacing: 10) {
              Group {
                if line.spinning {
                  Spinner(size: 15, icon: line.icon, color: line.tone.foreground)
                } else {
                  DesignIcon(line.icon, size: 15)
                }
              }
              .foregroundStyle(line.tone.foreground).frame(width: 28, height: 28).background(line.tone.background, in: RoundedRectangle(cornerRadius: 8))
              VStack(alignment: .leading, spacing: 0) {
                Text(entry.title).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg)
                HStack(spacing: 4) {
                  if line.cloud {
                    DesignIcon("cloud", size: 13)
                  }
                  Text(line.text)
                }
                .shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2)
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
