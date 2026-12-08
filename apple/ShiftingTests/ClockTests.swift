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
  static var around = 0
  static var sizes: [String: CGSize] = [:]
}

/// The layout around a clock, counting how often SwiftUI asks it for its size.
private struct Around: Layout {
  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
    MainActor.assumeIsolated { Layouts.around += 1 }
    return subviews[0].sizeThatFits(proposal)
  }

  func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
    subviews[0].place(at: bounds.origin, proposal: proposal)
  }
}

@MainActor @Suite(.serialized)
struct ClockTests {
  private func show(_ view: some View) throws -> (UIWindow, UIView) {
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    let host = UIHostingController(rootView: view.environment(HomeMemory()))
    window.rootViewController = host
    window.isHidden = false
    return (window, host.view)
  }

  /// A running task's clock ticks without SwiftUI laying out anything around it. A ticking text made SwiftUI lay all of Home out
  /// again every second, about 35 ms of the phone's main thread with three tasks running.
  @Test func aTickLaysNothingOutAroundTheClock() async throws {
    await OnScreen.take()
    defer { OnScreen.free() }
    let (window, _) = try show(VStack {
      Around { HStack { Text("Running tests"); Ticker(start: .now.addingTimeInterval(-5)).slateText(.caption) } }
    })
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    try await Task.sleep(for: .milliseconds(400))
    Layouts.around = 0
    try await Task.sleep(for: .milliseconds(2300))
    #expect(Layouts.around == 0, "\(Layouts.around) layouts around the clock in two ticks")
  }

  /// The clock takes the place its text took in the row, at the default size and the largest.
  @Test(arguments: [DynamicTypeSize.large, .accessibility3]) func theClockTakesItsTextsPlace(size: DynamicTypeSize) async throws {
    await OnScreen.take()
    defer { OnScreen.free() }
    // The last size's run left its sizes here.
    Layouts.sizes = [:]
    let (window, _) = try show(VStack {
      Text(verbatim: "18:29").monospacedDigit().slateText(.caption).fixedSize()
        .onGeometryChange(for: CGSize.self) { $0.size } action: { Layouts.sizes["text"] = $0 }
      Clock(from: .now) { _ in Text(verbatim: "18:29").monospacedDigit().slateText(.caption).fixedSize() }
        .onGeometryChange(for: CGSize.self) { $0.size } action: { Layouts.sizes["clock"] = $0 }
    }
    .dynamicTypeSize(size))
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    // Within a pixel: the clock's own controller comes out in whole pixels, and its text is centred in it.
    func fit(_ text: CGSize, _ clock: CGSize) -> Bool {
      abs(text.width - clock.width) <= 0.34 && abs(text.height - clock.height) <= 0.34
    }
    _ = await waitUntil {
      guard let text = Layouts.sizes["text"], let clock = Layouts.sizes["clock"] else { return false }
      return fit(text, clock)
    }
    let text = try #require(Layouts.sizes["text"]), clock = try #require(Layouts.sizes["clock"])
    #expect(fit(text, clock), "text \(text), clock \(clock)")
  }
}
