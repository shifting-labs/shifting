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
@testable import Shifting
import SwiftUI
import Testing
import UIKit

@MainActor
struct HiddenTabTests {
  /// The app on sample data in a window, Home showing.
  private func showApp(_ shell: Shell) async throws -> (UIWindow, AppStore, CompanionSyncService) {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "tabs-\(UUID())")), recentFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, board: .answered)
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    window.rootViewController = UIHostingController(rootView: RootView(shell: shell).environment(store).environment(sync).environment(Chats(server: sync.server))
      .environment(CloudConnectionService(isEnabled: false, probeID: UUID())))
    window.isHidden = false
    try await Task.sleep(for: .milliseconds(800))
    return (window, store, sync)
  }

  private static func scrollViews(in view: UIView) -> [UIScrollView] {
    ((view as? UIScrollView).map { [$0] } ?? []) + view.subviews.flatMap(scrollViews)
  }

  /// A tab kept behind another stays out of the window, so nothing it draws runs or lays out until it shows again. Kept in the
  /// window at no opacity, the Assistant home was drawn and laid out again with each page of a pull request list on Work: 13
  /// times, about a second on the phone.
  @Test func aHiddenTabLeavesTheWindowAndComesBack() async throws {
    let shell = Shell()
    await OnScreen.take()
    defer { OnScreen.free() }
    let (window, _, _) = try await showApp(shell)
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    // Home's scroll views; a hidden SwiftUI view keeps them in the window.
    #expect(await waitUntil { !Self.scrollViews(in: window).isEmpty }, "Home's scroll views")
    let home = Self.scrollViews(in: window)
    shell.select(.work)
    #expect(await waitUntil { home.allSatisfy { $0.window == nil } }, "Home is still in the window")
    shell.select(.assistant)
    #expect(await waitUntil { home.allSatisfy { $0.window === window } }, "Home came back as it was")
  }
}
