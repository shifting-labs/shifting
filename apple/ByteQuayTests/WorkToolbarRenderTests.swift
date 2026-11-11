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
@testable import ByteQuay
import ByteQuaySync
import SwiftUI
import XCTest

final class WorkToolbarRenderTests: XCTestCase {
  @MainActor
  func testLongSelectedMacKeepsWorkToolbarControlsVisible() async throws {
    let suite = "Work-toolbar-\(UUID())"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false, defaults: defaults, cacheDirectory: nil, outboxFile: nil)
    let macID = UUID()
    let name = "ByteQuay Controls fixture Mac"
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let snapshot = try MacSnapshot(source: SourceRevision(epoch: macID, revision: 0), macID: macID, accountScope: String(repeating: "a", count: 64), macName: name,
                                   publishedAt: now, expiresAt: now + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))
    store.replaceConnectedSnapshots([snapshot])
    store.selectedMacID = macID
    for (width, largeText, assistant): (CGFloat, Bool, Bool) in [(430, false, false), (375, false, false), (375, true, false), (375, false, true)] {
      let picker = UIHostingController(rootView: MacScopePicker().environment(store)
        .environment(\.dynamicTypeSize, largeText ? .accessibility3 : .large))
      let pickerSize = picker.sizeThatFits(in: CGSize(width: 1000, height: 1000))
      XCTAssertLessThanOrEqual(pickerSize.width, 160, "The selected name must leave room for task and refresh controls")
      XCTAssertGreaterThanOrEqual(pickerSize.height, 44)
      let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
      let window = UIWindow(windowScene: scene)
      window.frame = CGRect(x: 0, y: 0, width: width, height: 812)
      let controller = UIHostingController(rootView: NavigationStack {
        if assistant {
          AssistantView()
        } else {
          WorkView()
        }
      }.environment(store).environment(sync).environment(\.scenePhase, .active))
      controller.traitOverrides.preferredContentSizeCategory = largeText ? .accessibilityExtraLarge : .large
      window.overrideUserInterfaceStyle = largeText ? .dark : .light
      window.rootViewController = controller
      window.windowLevel = .alert + 1
      window.isHidden = false
      defer { window.isHidden = true; window.rootViewController = nil }
      controller.view.layoutIfNeeded()
      try await Task.sleep(for: .milliseconds(350))
      controller.view.layoutIfNeeded()
      let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
      let attachment = XCTAttachment(image: image)
      attachment.name = "\(assistant ? "Assistant" : "Work") toolbar \(Int(width)) \(largeText ? "dark large" : "light")"
      attachment.lifetime = .keepAlways
      add(attachment)
      let bar = try XCTUnwrap(navigationBar(in: controller.view))
      XCTAssertEqual(bar.topItem?.title, assistant ? "Assistant" : "Work")
      if !assistant {
        XCTAssertTrue(bar.prefersLargeTitles)
      }
      XCTAssertEqual(store.selectedMacID, macID)
      XCTAssertEqual(store.macName(macID), name)
    }
  }

  @MainActor
  private func navigationBar(in view: UIView) -> UINavigationBar? {
    if let bar = view as? UINavigationBar {
      return bar
    }
    return view.subviews.lazy.compactMap { self.navigationBar(in: $0) }.first
  }
}
