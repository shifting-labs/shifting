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
struct LaunchAppearanceTests {
  /// The window has the chosen look before SwiftUI first draws in it, so Home's tab, kept in a hosting controller of its own, starts
  /// in it. Taken from `preferredColorScheme`, the look came only after that draw: with Light chosen on a dark iPhone, Home opened
  /// dark. It is read at the first draw, so nothing that would put it right later can hide it. Light and Dark both, so one of them
  /// is always the other way from this simulator.
  @Test(arguments: [Appearance.light, .dark, .automatic])
  func homeStartsInTheChosenLook(_ choice: Appearance) async throws {
    await OnScreen.take()
    defer { OnScreen.free() }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let saved = UserDefaults.standard.string(forKey: Appearance.key)
    let key = scene.keyWindow
    UserDefaults.standard.set(choice.rawValue, forKey: Appearance.key)
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "look-\(UUID())")), recentFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, board: .answered)
    let window = UIWindow(windowScene: scene)
    window.rootViewController = UIHostingController(rootView: RootView().environment(store).environment(sync).environment(Chats(server: sync.server))
      .environment(CloudConnectionService(isEnabled: false, probeID: UUID())))
    defer {
      window.isHidden = true
      window.rootViewController = nil
      UserDefaults.standard.set(saved, forKey: Appearance.key)
      key?.makeKey()
    }

    // As the app's window at launch: it becomes key, then SwiftUI draws in it.
    window.makeKeyAndVisible()
    window.layoutIfNeeded()

    let home = try #require(Self.controllers(window.rootViewController).first { $0.parent.map { "\(type(of: $0))" == "TabHolder" } ?? false })
    let expected: UIUserInterfaceStyle = switch choice {
    case .automatic: scene.screen.traitCollection.userInterfaceStyle
    case .light: .light
    case .dark: .dark
    }
    #expect(home.traitCollection.userInterfaceStyle == expected)
  }

  private static func controllers(_ controller: UIViewController?) -> [UIViewController] {
    controller.map { [$0] + $0.children.flatMap(controllers) } ?? []
  }
}
