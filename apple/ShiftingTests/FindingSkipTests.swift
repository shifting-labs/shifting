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

@MainActor @Observable private final class Page {
  var updates = 0
}

/// The pull request page around its private review, drawn again with every piece of the page that arrives.
private struct ReviewOnPage: View {
  @Environment(Page.self) private var page
  let request: PullRequestSummary
  let read: ReadData
  let mac: MacBadge
  let patch: [String: String]

  var body: some View {
    // A page update hands the card a new Mac badge, as each refresh does.
    let mac = MacBadge(id: mac.id, name: mac.name, icon: mac.icon, colorIndex: 0, online: true, needsUpdate: false,
                       lastContact: mac.lastContact.addingTimeInterval(Double(page.updates)))
    ScrollView {
      PrivateReviewCard(request: request, head: "head", read: read, mac: mac, patch: { patch[$0] }, act: { _, _, _ in })
    }
  }
}

@MainActor
struct FindingSkipTests {
  /// A finding isn't drawn again when the page around it is but it hasn't changed: each piece of a pull request arriving drew every
  /// finding again, and measured its text field again, about 450 ms with 16 findings on the phone.
  /// SwiftUI asks `==` only once it has worked out how to compare the view type, on a slow background queue behind the app's own
  /// views; until then every update draws each finding again, for seconds after launch here. The scheme's tests work it out at once.
  @Test func anUnchangedFindingIsNotDrawnAgain() async throws {
    try #require(ProcessInfo.processInfo.environment["AG_ASYNC_LAYOUTS"] == "0", "Run with the Shifting scheme, which sets AG_ASYNC_LAYOUTS=0")
    let reads = SampleData.pullRequestReads(now: .now)
    let review = try #require(reads.compactMap { _, data -> ReadData? in
      if case let .pullRequestReview(value) = data, value.findings.count >= 3 {
        return data
      }
      return nil
    }.first)
    let (number, listed) = if case let .pullRequestReview(value) = review {
      (value.number, value.listed.count)
    } else {
      (0, 0)
    }
    let request = try #require(SampleData.pullRequests(now: .now).first { $0.number == number })
    let patch = Dictionary(reads.compactMap { _, data -> (String, String)? in
      if case let .pullRequestPatch(value) = data, value.number == number {
        return (value.path, value.patch ?? "")
      }
      return nil
    }) { first, _ in first }
    let mac = MacBadge(id: request.macID, name: "Studio", icon: "laptop", colorIndex: 0, online: true, needsUpdate: false, lastContact: .now)
    let page = Page()
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "findings-\(UUID())")), recentFile: nil)
    await OnScreen.take()
    defer { OnScreen.free() }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    window.rootViewController = UIHostingController(rootView: ReviewOnPage(request: request, read: review, mac: mac, patch: patch)
      .environment(page).environment(store).environment(CompanionSyncService(isEnabled: false)).environment(Talk()).environment(Overlays()).environment(Shell())
      .environment(HomeMemory()))
    window.isHidden = false
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    #expect(try await drawn(listed, in: window) == listed)
    page.updates += 1
    try await Task.sleep(for: .milliseconds(200))
    let layouts = try await TextLayouts.counting(in: window) {
      for _ in 0 ..< 10 {
        page.updates += 1
        try await Task.sleep(for: .milliseconds(60))
      }
    }
    // Drawn again, each finding's text field measured its text again, about 24 times an update here.
    #expect(layouts <= 10, "\(layouts) text layouts of the findings' fields for 10 updates of the page")
  }

  /// The findings are drawn a few at a time, a frame apart: all 16 at once, each with its text field, held the phone's main thread for
  /// about 340 ms as the review arrived.
  @Test func findingsAreDrawnAFewAtATime() async throws {
    let request = try #require(SampleData.pullRequests(now: .now).first)
    let findings = (0 ..< 16).map { index in
      ReadPRFinding(id: "f\(index)", title: "Finding \(index)", body: "Why it matters.", severity: "low", state: "OPEN",
                    validatedHead: String(repeating: "c", count: 40), outdated: false, path: "src/a.ts", side: "RIGHT", startLine: 3, endLine: 3,
                    truncated: false, code: "let x = 1")
    }
    let summary = ReadPRReviewSummary(id: "review", state: "done", taskID: UUID().uuidString, updatedAt: 1000, observedHead: nil, active: false,
                                      runState: nil)
    let review = ReadPRReview(version: 1, generatedAt: 1000, workspaceID: request.workspaceID, hostingAccountID: 1, hostingRepositoryID: 1,
                              number: request.number, expectedHead: "head", validatedAt: 1000, stale: false, page: 1, pageSize: 20, review: summary,
                              findings: findings, hasNext: false, truncated: false)
    let mac = MacBadge(id: request.macID, name: "Studio", icon: "laptop", colorIndex: 0, online: true, needsUpdate: false, lastContact: .now)
    await OnScreen.take()
    defer { OnScreen.free() }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    window.isHidden = false
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    window.rootViewController = UIHostingController(rootView: ScrollView {
      PrivateReviewCard(request: request, head: "head", read: .pullRequestReview(review), mac: mac, act: { _, _, _ in })
    }
    .environment(CompanionSyncService(isEnabled: false)).environment(Talk()).environment(Overlays()).environment(Shell()).environment(HomeMemory()))
    window.layoutIfNeeded()
    let first = TextLayouts.textViews(in: window).count
    #expect(first <= 2, "\(first) findings drawn in the first frame")
    let all = try await drawn(16, in: window)
    #expect(all == 16, "\(all) of 16 findings drawn")
  }

  /// The findings' fields drawn in `window` once `count` are, or after 5 seconds: a busy machine draws them a frame apart slowly.
  private func drawn(_ count: Int, in window: UIWindow) async throws -> Int {
    for _ in 0 ..< 100 where TextLayouts.textViews(in: window).count < count {
      try await Task.sleep(for: .milliseconds(50))
    }
    return TextLayouts.textViews(in: window).count
  }
}
