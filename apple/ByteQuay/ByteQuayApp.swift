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
import CloudKit
import SwiftUI

@main
struct ByteQuayApp: App {
  @UIApplicationDelegateAdaptor(CompanionAppDelegate.self) private var delegate

  var body: some Scene {
    WindowGroup {
      VStack(spacing: 0) {
        #if DEBUG
          if delegate.assistantFixture != nil, !CompanionStyle.isDesignCapture {
            AssistantUIFixtureBadge()
          }
        #endif
        CompanionView(background: delegate.background, asksForDecisionAlerts: delegate.asksForDecisionAlerts)
      }
      .environment(delegate.store)
      .environment(delegate.sync)
      .environment(delegate.connection)
      .tint(CompanionStyle.accent)
      .foregroundStyle(CompanionStyle.primaryText)
      #if DEBUG
        .preferredColorScheme(ProcessInfo.processInfo.arguments.contains("--ui-dark") ? .dark : delegate.assistantFixture.map { $0.isDark ? .dark : .light })
        .task { await delegate.assistantFixture?.prepare() }
      #endif
        .onChange(of: delegate.store.isPreview) { _, preview in
          if preview {
            delegate.background.cancel()
            delegate.sync.cancelRefresh()
          }
        }
    }
  }
}

struct CompanionView: View {
  @Environment(AppStore.self) private var store
  @Environment(\.scenePhase) private var scenePhase
  @Environment(\.dynamicTypeSize) private var textSize
  @Environment(CompanionSyncService.self) private var sync
  @Environment(CloudConnectionService.self) private var connection
  var background: CompanionBackgroundRefresh?
  var asksForDecisionAlerts = false
  @State private var tab = CompanionTab.assistant

  var body: some View {
    VStack(spacing: 0) {
      if store.isPreview, !CompanionStyle.isDesignCapture {
        HStack {
          Label(textSize.isAccessibilitySize ? "Preview" : "Preview · Sample data", systemImage: "eye")
            .font(.caption)
            .lineLimit(nil)
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityLabel("Preview · Sample data")
          Spacer()
          Button("Exit") { store.exitPreview() }
            .font(.caption.weight(.semibold))
            .accessibilityIdentifier("exitPreview")
            .frame(minWidth: 44, minHeight: 44)
        }
        .padding(.horizontal)
        .padding(.vertical, textSize.isAccessibilitySize ? 8 : 0)
        .background(CompanionStyle.accent.opacity(0.08))
      }
      TabView(selection: $tab) {
        NavigationStack { AssistantView().modifier(CompanionTabBarInset(selection: $tab)) }
          .tabItem { Label("Assistant", systemImage: "bubble.left") }
          .toolbar(.hidden, for: .tabBar)
          .tag(CompanionTab.assistant)
        NavigationStack { WorkView().modifier(CompanionTabBarInset(selection: $tab)) }
          .tabItem { Label("Work", systemImage: "checklist") }
          .toolbar(.hidden, for: .tabBar)
          .tag(CompanionTab.work)
        NavigationStack { PullRequestsView().modifier(CompanionTabBarInset(selection: $tab)) }
          .tabItem { Label("Pull requests", systemImage: "arrow.triangle.pull") }
          .toolbar(.hidden, for: .tabBar)
          .tag(CompanionTab.pullRequests)
        NavigationStack { SettingsView().modifier(CompanionTabBarInset(selection: $tab)) }
          .tabItem { Label("Settings", systemImage: "gearshape") }
          .toolbar(.hidden, for: .tabBar)
          .tag(CompanionTab.settings)
      }
      .id("\(store.isPreview)-\(sync.navigationID)")
      .onChange(of: store.openInbox, initial: true) { _, open in
        if open {
          tab = .work
        }
      }
    }
    .background(CompanionStyle.background)
    .environment(connection)
    .environment(sync)
    .task(id: scenePhase == .active && !store.isPreview) {
      guard scenePhase == .active, !store.isPreview else { return }
      while !Task.isCancelled {
        let result = await sync.refresh(store: store)
        background?.didRefresh(result)
        if asksForDecisionAlerts, !sync.paired.isEmpty {
          await DecisionAlertPermission.askIfNeeded()
        }
        // Pushes bring changes; this fallback covers a missed push. Lengthen it once push delivery is verified on devices.
        do { try await Task.sleep(for: .seconds(60)) } catch { return }
      }
    }
  }
}

enum CompanionTab: String, Hashable, CaseIterable {
  case assistant, work, pullRequests, settings
}

private struct CompanionTabBarInset: ViewModifier {
  @Binding var selection: CompanionTab
  @State private var keyboardVisible = false

  func body(content: Content) -> some View {
    content
      .safeAreaInset(edge: .bottom, spacing: 0) {
        if !keyboardVisible {
          CompanionTabBar(selection: $selection)
            .padding(.horizontal, 14)
            .padding(.bottom, -10)
        }
      }
      .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in keyboardVisible = true }
      .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in keyboardVisible = false }
  }
}

private struct CompanionTabBar: View {
  @Binding var selection: CompanionTab

  var body: some View {
    HStack(spacing: 0) {
      tab(.assistant, title: "Assistant", icon: "message-circle")
      tab(.work, title: "Work", icon: "list-checks")
      tab(.pullRequests, title: "Pull requests", icon: "git-pull-request")
      tab(.settings, title: "Settings", icon: "settings")
    }
    .padding(4)
    .frame(height: 73)
    .background(CompanionStyle.surface.opacity(0.86), in: Capsule())
    .background(.ultraThinMaterial, in: Capsule())
    .overlay { Capsule().strokeBorder(CompanionStyle.border, lineWidth: 0.5) }
    .shadow(color: .black.opacity(0.12), radius: 12, y: 6)
    .accessibilityElement(children: .contain)
    .accessibilityIdentifier("companionTabBar")
  }

  private func tab(_ value: CompanionTab, title: String, icon: String) -> some View {
    Button { selection = value } label: {
      VStack(spacing: 2) {
        DesignIcon(icon, size: 23)
        Text(title).font(.system(size: 10.5, weight: .semibold))
          .lineLimit(1)
      }
      .foregroundStyle(selection == value ? CompanionStyle.accent : CompanionStyle.primaryText)
      .frame(maxWidth: .infinity, maxHeight: .infinity)
      .background(selection == value ? CompanionStyle.accent.opacity(0.10) : .clear, in: Capsule())
      .contentShape(Capsule())
    }
    .buttonStyle(.plain)
    .accessibilityLabel(title)
    .accessibilityAddTraits(selection == value ? .isSelected : [])
    .accessibilityIdentifier("tab-\(value.rawValue)")
  }
}

#Preview("Unpaired") {
  CompanionView().environment(AppStore()).environment(CompanionSyncService(isEnabled: false))
    .environment(CloudConnectionService()).tint(CompanionStyle.accent)
}

#Preview("Sample work") {
  let store = AppStore()
  store.enterPreview()
  return CompanionView().environment(store).environment(CompanionSyncService(isEnabled: false))
    .environment(CloudConnectionService()).tint(CompanionStyle.accent)
}

#Preview("Dark · Large text") {
  let store = AppStore()
  store.enterPreview()
  return CompanionView()
    .environment(store)
    .environment(CompanionSyncService(isEnabled: false))
    .environment(CloudConnectionService())
    .tint(CompanionStyle.accent)
    .preferredColorScheme(.dark)
    .environment(\.dynamicTypeSize, .accessibility2)
}
