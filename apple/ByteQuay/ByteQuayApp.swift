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
          if delegate.assistantFixture != nil {
            AssistantUIFixtureBadge()
          }
        #endif
        CompanionView(background: delegate.background)
      }
      .environment(delegate.store)
      .environment(delegate.sync)
      .environment(delegate.connection)
      .tint(CompanionStyle.accent)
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
  @State private var tab = CompanionTab.assistant

  var body: some View {
    VStack(spacing: 0) {
      if store.isPreview {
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
        NavigationStack { AssistantView() }
          .tabItem { Label("Assistant", systemImage: "bubble.left") }
          .tag(CompanionTab.assistant)
        NavigationStack { WorkView() }
          .tabItem { Label("Work", systemImage: "checklist") }
          .tag(CompanionTab.work)
        NavigationStack { PullRequestsView() }
          .tabItem { Label("Pull requests", systemImage: "arrow.triangle.pull") }
          .tag(CompanionTab.pullRequests)
        NavigationStack { SettingsView() }
          .tabItem { Label("Settings", systemImage: "gearshape") }
          .tag(CompanionTab.settings)
      }
      .id("\(store.isPreview)-\(sync.navigationID)")
    }
    .background(CompanionStyle.background)
    .environment(connection)
    .environment(sync)
    .task(id: scenePhase == .active && !store.isPreview) {
      guard scenePhase == .active, !store.isPreview else { return }
      while !Task.isCancelled {
        let result = await sync.refresh(store: store)
        background?.didRefresh(result)
        do { try await Task.sleep(for: .seconds(15)) } catch { return }
      }
    }
  }
}

enum CompanionTab: Hashable {
  case assistant, work, pullRequests, settings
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
