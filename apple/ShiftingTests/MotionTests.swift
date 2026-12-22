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
import UIKit
import XCTest

/// What always-moving parts cost while nothing else happens: how often the main thread wakes in a second. SwiftUI's repeating
/// animations and per-frame clocks wake it every frame, about 60 to 180 times a second, and on Home each wake laid the whole
/// screen out again; Core Animation plays them without waking it. These are XCTest cases: Xcode runs them one at a time before any
/// Swift Testing test starts, while those run side by side and would wake the main thread too.
final class MotionTests: XCTestCase {
  final class Count {
    var value = 0
  }

  /// Main-thread wakes a second with `view` on screen, after it settles: from the quietest of ten 0.3 s windows, since the app
  /// around the tests can wake it too. Something moving every frame wakes it at least 18 times in each window.
  @MainActor
  private func wakes(_ view: some View, memory: HomeMemory = HomeMemory()) async throws -> Int {
    let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    window.rootViewController = UIHostingController(rootView: view.environment(memory))
    window.isHidden = false
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    try await Task.sleep(for: .milliseconds(700))
    let count = Count()
    let observer = CFRunLoopObserverCreateWithHandler(nil, CFRunLoopActivity.afterWaiting.rawValue, true, 0) { _, _ in
      MainActor.assumeIsolated { count.value += 1 }
    }
    CFRunLoopAddObserver(CFRunLoopGetMain(), observer, .commonModes)
    defer { CFRunLoopRemoveObserver(CFRunLoopGetMain(), observer, .commonModes) }
    var quietest = Double.infinity
    for _ in 0 ..< 10 {
      let start = count.value
      let began = ContinuousClock.now
      try await Task.sleep(for: .milliseconds(300))
      // Over the window's real length, which a busy machine can stretch well past 0.3 s.
      quietest = min(quietest, Double(count.value - start) / ((ContinuousClock.now - began) / .seconds(1)))
    }
    return Int(quietest)
  }

  @MainActor
  func testSpinnersPulsesAndBarsCostNoFrames() async throws {
    let still = try await wakes(DesignIcon("activity", size: 16))
    let row = try XCTUnwrap(CatalogData.row(0, mac: CatalogData.mac(0)))
    let moving: [(String, AnyView)] = [
      ("spinner", AnyView(Spinner(size: 16, color: Slate.mutedForeground))),
      ("pulse", AnyView(Pulse(size: 16, color: Slate.warning))),
      ("sweep", AnyView(Sweep { _ in Text(verbatim: "Run ./gradlew test") })),
      ("dot", AnyView(PulsingDot(color: Slate.warning))),
      ("running row", AnyView(RunningRow(row: row) {})),
      ("hold bar", AnyView(DrainBar(start: .now, duration: 10, color: Slate.info))),
    ]
    for (name, view) in moving {
      // The running row's m:ss ticks once a second; nothing moves every frame.
      let measured = try await wakes(view)
      XCTAssertLessThanOrEqual(measured, still + 15, name)
    }
  }

  /// Home with tasks running and the composer in a card: as quiet as a still screen but for its clocks. It woke about 150 times a
  /// second before.
  @MainActor
  func testHomeWithTasksRunningIsQuiet() async throws {
    let store = try AppStore(defaults: XCTUnwrap(UserDefaults(suiteName: "motion-\(UUID())")), recentFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, board: .answered)
    let memory = HomeMemory()
    let card = "\(SampleData.studio.uuidString.lowercased())/decision:q1"
    memory.headCard = card
    memory.asking = HomeMemory.Asking(key: card)
    XCTAssertFalse(Feed(store: store, sync: sync).home(memory: memory).rows.isEmpty)
    let home = AssistantHome().environment(store).environment(sync).environment(Chats(server: sync.server)).environment(Shell()).environment(Overlays()).environment(Talk())
    let measured = try await wakes(home, memory: memory)
    XCTAssertLessThanOrEqual(measured, 40)
  }
}
