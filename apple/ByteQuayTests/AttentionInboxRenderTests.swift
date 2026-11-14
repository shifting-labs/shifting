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

final class AttentionInboxRenderTests: XCTestCase {
  @MainActor
  func testInboxShowsIndependentMacsAndDeadlineInLightAndDarkLargeText() async throws {
    let now = Date.now
    let ms = AttentionEntry.milliseconds(now)
    let f = InboxFixture()
    let result = try SnapshotProjection.Attention(id: f.resultID, kind: .result, workspaceID: "workspace", taskID: f.taskID, turnID: f.resultID,
                                                  title: "Repository checks are ready to read", occurredAt: ms, revision: 0, status: .available, expiresAt: ms + 86_400_000)
    let decision = try SnapshotProjection.Attention(id: f.decisionID, kind: .decision, workspaceID: "workspace", taskID: f.taskID,
                                                    turnID: f.resultID, decisionID: f.decisionID, title: "Review the exact action on its task", occurredAt: ms, revision: 0,
                                                    status: .pending, expiresAt: ms + 300_000 + 7 * 86_400_000, deadline: ms + 300_000, ask: .approval)
    let suite = "Inbox-render-\(UUID())"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false, defaults: defaults, cacheDirectory: nil, outboxFile: nil)
    store.activateAttention(scope: f.scope, macIDs: [f.mac, f.otherMac])
    try store.replaceConnectedSnapshots([f.snapshot([result], now: now), f.snapshot([decision], macID: f.otherMac, now: now)], now: now)
    XCTAssertEqual(store.attention.visible(unreadOnly: true).count, 2)
    let readResult = try XCTUnwrap(store.attention.visible().first { $0.macID == f.mac })
    store.attention.markRead(readResult)
    for (dark, unreadOnly) in [(false, true), (false, false), (true, true), (true, false)] {
      let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
      let window = UIWindow(windowScene: scene)
      let controller = UIHostingController(rootView: NavigationStack {
        ScrollView { AttentionInboxView(unreadOnly: unreadOnly).padding(16) }
          .background(CompanionStyle.background)
          .safeAreaInset(edge: .top, spacing: 0) { CompanionDetailHeader(title: "Inbox") }
          .toolbar(.hidden, for: .navigationBar)
      }.environment(store).environment(sync).environment(\.scenePhase, .active).environment(\.dynamicTypeSize, dark ? .accessibility3 : .large))
      window.overrideUserInterfaceStyle = dark ? .dark : .light
      window.rootViewController = controller
      window.windowLevel = .alert + 1
      window.isHidden = false
      defer { window.isHidden = true; window.rootViewController = nil }
      controller.view.layoutIfNeeded()
      try await Task.sleep(for: .milliseconds(250))
      let name = "Inbox \(unreadOnly ? "unread" : "all") \(dark ? "dark large" : "light")"
      capture(window, name: name)
      if dark, let scroll = find(UIScrollView.self, in: controller.view) {
        scroll.setContentOffset(CGPoint(x: 0, y: max(0, scroll.contentSize.height - scroll.bounds.height + scroll.adjustedContentInset.bottom)), animated: false)
        try await Task.sleep(for: .milliseconds(100))
        capture(window, name: "\(name) final row")
      }
      XCTAssertEqual(Set(store.attention.visible(unreadOnly: unreadOnly).map(\.macID)),
                     unreadOnly ? Set([f.otherMac]) : Set([f.mac, f.otherMac]))
      XCTAssertEqual(store.attention.visible(unreadOnly: true).count, 1)
      XCTAssertEqual(store.attention.visible(unreadOnly: false).count, 2)
      XCTAssertTrue(sync.outbox.visibleEntries.isEmpty)
    }
  }

  @MainActor
  private func find<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
    if let match = view as? T {
      return match
    }
    return view.subviews.lazy.compactMap { self.find(type, in: $0) }.first
  }

  @MainActor
  private func capture(_ window: UIWindow, name: String) {
    let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
    let attachment = XCTAttachment(image: image)
    attachment.name = name; attachment.lifetime = .keepAlways; add(attachment)
  }
}
