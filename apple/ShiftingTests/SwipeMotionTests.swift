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

@MainActor private enum Layouts {
  static var card = 0
  static var placed = 0
}

/// Around a card, counting how often SwiftUI lays the card out.
private struct Around: Layout {
  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
    MainActor.assumeIsolated { Layouts.card += 1 }
    return subviews[0].sizeThatFits(proposal)
  }

  func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
    MainActor.assumeIsolated { Layouts.placed += 1 }
    subviews[0].place(at: bounds.origin, proposal: proposal)
  }
}

@MainActor
struct SwipeMotionTests {
  /// A swipe moves the card without running or laying it out again. When the card read the drag itself, every frame ran the whole
  /// card again, about 100 ms of the phone's main thread for the first.
  @Test func aDragMovesTheCardWithoutLayingItOut() async throws {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "swipe-\(UUID())")), recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, board: .busy)
    let memory = HomeMemory(), shell = Shell(), overlays = Overlays()
    let card = try #require(Feed(store: store, sync: sync).home(memory: memory).cards.first)
    let drag = SwipeDrag(x: -10)
    let actions = HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory)
    await OnScreen.take()
    defer { OnScreen.free() }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    window.rootViewController = UIHostingController(rootView: Around { QueueCard(source: .decision(card), actions: actions, drag: drag) }
      .environment(store).environment(sync).environment(shell).environment(overlays).environment(memory).environment(Talk()))
    window.isHidden = false
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    try await Task.sleep(for: .milliseconds(500))
    Layouts.card = 0
    for x in stride(from: CGFloat(-20), through: -120, by: -10) {
      drag.x = x
      try await Task.sleep(for: .milliseconds(30))
    }
    #expect(Layouts.card == 0, "\(Layouts.card) layouts of the card in 11 frames of a swipe")
  }

  /// The first frame of a swipe only moves the card, as every later frame does. Bringing in the action's tiles behind it placed the
  /// card's parts again, a dropped frame as the swipe began on the phone.
  @Test func theFirstFrameOfASwipeOnlyMovesTheCard() async throws {
    let drag = SwipeDrag(x: 0)
    await OnScreen.take()
    defer { OnScreen.free() }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    window.rootViewController = UIHostingController(rootView: Around { Text(verbatim: "A card").frame(maxWidth: .infinity, minHeight: 200) }
      .modifier(SwipeMotion(drag: drag, tiles: (label: "Dismiss", icon: "x"), past: false, leaving: false, reduceMotion: false)))
    window.isHidden = false
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    try await Task.sleep(for: .milliseconds(300))
    Layouts.placed = 0
    drag.x = -10
    try await Task.sleep(for: .milliseconds(100))
    let first = Layouts.placed
    drag.x = -20
    try await Task.sleep(for: .milliseconds(100))
    let next = Layouts.placed - first
    #expect(first <= next, "the card placed \(first) times on the swipe's first frame, \(next) on the next")
  }
}
