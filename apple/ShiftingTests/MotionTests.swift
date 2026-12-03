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

/// What always-moving parts cost while nothing else happens: how often the main thread wakes in a second. SwiftUI's repeating
/// animations and per-frame clocks wake it every frame, about 60 to 180 times a second, and on Home each wake laid the whole
/// screen out again; Core Animation plays them without waking it.
@MainActor
@Suite(.serialized)
struct MotionTests {
  final class Count {
    var value = 0
  }

  /// Main-thread wakes a second with `view` on screen, after it settles: from the quietest of ten 0.3 s windows, since other
  /// suites' tests run beside this one and wake it too. Something moving every frame wakes it at least 18 times in each window.
  private func wakes(_ view: some View, memory: HomeMemory = HomeMemory()) async throws -> Int {
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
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
    var quietest = Int.max
    for _ in 0 ..< 10 {
      let start = count.value
      try await Task.sleep(for: .milliseconds(300))
      quietest = min(quietest, count.value - start)
    }
    return quietest * 10 / 3
  }

  @Test func spinnersPulsesAndBarsCostNoFrames() async throws {
    let still = try await wakes(DesignIcon("activity", size: 16))
    let row = try #require(CatalogData.row(0, mac: CatalogData.mac(0)))
    let moving: [(String, AnyView)] = [
      ("spinner", AnyView(Spinner(size: 16, color: Slate.mutedForeground))),
      ("pulse", AnyView(Pulse(size: 16, color: Slate.warning))),
      ("dot", AnyView(PulsingDot(color: Slate.warning))),
      ("running row", AnyView(RunningRow(row: row) {})),
      ("hold bar", AnyView(DrainBar(start: .now, duration: 10, color: Slate.info))),
    ]
    for (name, view) in moving {
      // The running row's m:ss ticks once a second; nothing moves every frame.
      #expect(try await wakes(view) <= still + 15, "\(name)")
    }
  }

  /// Home with tasks running and the composer in a card: as quiet as a still screen but for its clocks. It woke about 150 times a
  /// second before.
  @Test func homeWithTasksRunningIsQuiet() async throws {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "motion-\(UUID())")), recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, board: .answered)
    let memory = HomeMemory()
    let card = "\(SampleData.studio.uuidString.lowercased())/decision:q1"
    memory.headCard = card
    memory.asking = HomeMemory.Asking(key: card)
    #expect(!Feed(store: store, sync: sync).home(memory: memory).rows.isEmpty)
    let home = AssistantHome().environment(store).environment(sync).environment(Shell()).environment(Overlays()).environment(Talk())
    #expect(try await wakes(home, memory: memory) <= 40)
  }
}
