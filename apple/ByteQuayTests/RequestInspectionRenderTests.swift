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

final class RequestInspectionRenderTests: XCTestCase {
  @MainActor
  func testUnknownAndReviewedInspectionInLightAndDarkLargeText() async throws {
    let fixture = PRDetailFixture(now: .now)
    let suite = "Inspection-render-\(UUID())"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    let directory = FileManager.default.temporaryDirectory.appending(path: suite)
    defer { defaults.removePersistentDomain(forName: suite) }
    defer { try? FileManager.default.removeItem(at: directory) }
    let store = AppStore(defaults: defaults, recentFile: nil)
    let sync = CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, outboxFile: directory.appending(path: "requests.json"))
    sync.outbox.activate(accountScope: fixture.scope)
    let target = PullRequestTarget(workspaceID: "workspace", hostingAccountID: "2", number: 12, expectedHead: fixture.head)
    let id = try sync.outbox.enqueue(.writePullRequest(action: .merge, target: target), grant: fixture.grant(), phone: fixture.phone,
                                     inspectionOrigin: .pullRequest(hostingRepositoryID: 9, pullRequestID: 12))
    let unsent = try XCTUnwrap(sync.outbox.visibleEntries.first)
    let receipt = try RequestReceipt(requestID: id, grantID: fixture.grantID, phoneID: fixture.phone.id, macID: fixture.mac.id, accountScope: fixture.scope,
                                     wireHash: RequestReceipt.hash(of: unsent.signedRequest), requestExpiresAt: Int64((unsent.request.expiresAt.timeIntervalSince1970 * 1000).rounded()),
                                     revision: 1, status: .uncertain, protectedOutcome: true, message: "The hosting response was lost. Inspect the PR before sending another request.",
                                     acceptedAt: fixture.milliseconds, updatedAt: fixture.milliseconds, expiresAt: fixture.milliseconds + 30 * 86_400_000)
    let entry = try OutboxEntry(signedRequest: unsent.signedRequest, macPublicKey: unsent.macPublicKey, phonePublicKey: unsent.phonePublicKey,
                                delivery: .cloudSubmitted, signedReceipt: fixture.mac.sign(payload: receipt.encoded(), purpose: .remoteReceipt), inspection: unsent.inspection)
    struct Saved: Encodable { let version = 1; let entries: [OutboxEntry] }
    try JSONEncoder().encode(Saved(entries: [entry])).write(to: directory.appending(path: "requests.json"), options: .atomic)
    let display = CompanionSyncService(isEnabled: false, defaults: defaults, cacheDirectory: nil, outboxFile: directory.appending(path: "requests.json"))
    display.outbox.activate(accountScope: fixture.scope)
    for dark in [false, true] {
      if dark {
        try display.outbox.markReviewed(entry)
      }
      try await render(NavigationStack { RequestInspectionView(requestID: id) }.environment(store).environment(display),
                       dark: dark, name: dark ? "Reviewed unknown request dark large" : "Unknown request light")
      XCTAssertEqual(display.outbox.visibleEntries.first?.receipt?.status, .uncertain)
      XCTAssertTrue(try XCTUnwrap(display.outbox.visibleEntries.first?.receipt?.protectedOutcome))
    }
  }

  @MainActor
  func testReadOnlyPRFactsInDarkLargeText() async throws {
    let fixture = PRDetailFixture()
    let detail = try fixture.detail()
    try await render(NavigationStack {
      ScrollView { RequestInspectionContent(data: .pullRequest(detail)).padding(16) }
        .navigationTitle("Inspect request")
    }, dark: true, name: "Read-only PR inspection dark large")
  }

  @MainActor
  private func render(_ view: some View, dark: Bool, name: String) async throws {
    let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    let controller = UIHostingController(rootView: view.environment(\.dynamicTypeSize, dark ? .accessibility3 : .large))
    window.overrideUserInterfaceStyle = dark ? .dark : .light
    window.rootViewController = controller
    window.windowLevel = .alert + 1
    window.isHidden = false
    defer { window.isHidden = true; window.rootViewController = nil }
    controller.view.layoutIfNeeded()
    try await Task.sleep(for: .milliseconds(200))
    capture(window, name: name)
    if dark, let scroll = scrollView(in: controller.view) {
      scroll.setContentOffset(CGPoint(x: 0, y: max(0, scroll.contentSize.height - scroll.bounds.height + scroll.adjustedContentInset.bottom)), animated: false)
      try await Task.sleep(for: .milliseconds(100))
      capture(window, name: "\(name) final details")
    }
  }

  @MainActor
  private func scrollView(in view: UIView) -> UIScrollView? {
    if let scroll = view as? UIScrollView {
      return scroll
    }
    return view.subviews.lazy.compactMap { self.scrollView(in: $0) }.first
  }

  @MainActor
  private func capture(_ window: UIWindow, name: String) {
    let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
    let attachment = XCTAttachment(image: image)
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
