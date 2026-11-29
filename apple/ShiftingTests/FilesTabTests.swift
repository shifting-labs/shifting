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
struct FilesTabTests {
  /// A pull request's changed files are drawn a screenful with the tab, then more each frame: all 300 at once held the main thread
  /// for about 0.8 s in the simulator before the tab showed anything.
  @Test func changedFilesAreDrawnAScreenfulAtATime() async throws {
    let suite = "FilesTab-\(UUID().uuidString)"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store)
    let request = try #require(SampleData.pullRequests(now: .now).first { $0.number == 142 })
    let files = (0 ..< 300).map { ReadPRFile(path: "src/module\($0 / 20)/file\($0).ts", status: "modified", additions: 1, deletions: 1, patchAvailable: true) }
    let page = ReadPRFiles(version: 1, generatedAt: 1000, workspaceID: request.workspaceID, hostingAccountID: 1, hostingRepositoryID: 1, number: request.number,
                           expectedHead: request.headSHA, validatedAt: 1000, stale: false, page: 1, pageSize: 30, files: files, hasNext: false, truncated: false)
    sync.reads.adopt(ReadViewState(data: .pullRequestFiles(page), generatedAt: .distantFuture),
                     query: PullRequestScreen.filesQuery(request, head: request.headSHA, page: 1), macID: request.macID)
    await OnScreen.take()
    defer { OnScreen.free() }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    window.isHidden = false
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    window.rootViewController = UIHostingController(rootView: NavigationStack { PullRequestScreen(request: request, tab: .files) }
      .environment(store).environment(sync).environment(Overlays()).environment(Shell()).environment(Talk()).environment(HomeMemory()))
    window.layoutIfNeeded()
    // Rows are 52 points high.
    let first = height(in: window)
    #expect(first < 100 * 52, "\(Int(first)) points of page in the first frame")
    for _ in 0 ..< 100 where height(in: window) < 300 * 52 {
      try await Task.sleep(for: .milliseconds(50))
    }
    #expect(height(in: window) >= 300 * 52, "\(Int(height(in: window))) points of page once drawn")
  }

  /// The page's height: its tallest scroll view's content.
  private func height(in view: UIView) -> CGFloat {
    let own = (view as? UIScrollView)?.contentSize.height ?? 0
    return view.subviews.map { height(in: $0) }.reduce(own, max)
  }
}
