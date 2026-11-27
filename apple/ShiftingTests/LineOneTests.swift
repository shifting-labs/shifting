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

@MainActor @Observable private final class Ticks {
  var count = 0
  var chip = "3m"
  var chipWidth: CGFloat = 0
}

@MainActor private enum Measures {
  static var subject = 0
}

/// The subject, counting how often it is measured.
private struct Counted: Layout {
  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
    MainActor.assumeIsolated { Measures.subject += 1 }
    return subviews[0].sizeThatFits(proposal)
  }

  func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
    subviews[0].place(at: bounds.origin, proposal: proposal)
  }
}

/// A card's first line as Home draws it: kind, subject, wait.
private struct Card: View {
  @Environment(Ticks.self) private var ticks

  var body: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 10) {
        Text("Update \(ticks.count)")
        LineOne(spacing: 6, lineSpacing: 4, subjectBasis: 60) {
          Text("Mention").fixedSize()
          Counted { KeyText(key: "owner/repository-with-a-long-name#12350") }.frame(maxWidth: .infinity, alignment: .leading)
          Text(ticks.chip).fixedSize().onGeometryChange(for: CGFloat.self) { $0.size.width } action: { ticks.chipWidth = $0 }
        }
      }
      .padding(16)
    }
  }
}

@MainActor
struct LineOneTests {
  private func show(_ ticks: Ticks) throws -> (UIWindow, UIHostingController<some View>) {
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    let host = UIHostingController(rootView: Card().environment(ticks))
    window.rootViewController = host
    window.isHidden = false
    return (window, host)
  }

  /// SwiftUI asks the line's size at several widths in each pass, narrow ones too. Measuring the pieces at each width made the
  /// subject try every shorter form of its ref each time, most of a Home update's work on the phone: 20 measures for these 10
  /// updates, against 7 now.
  @Test func anUpdateMeasuresTheSubjectOnce() async throws {
    let ticks = Ticks()
    await OnScreen.take()
    defer { OnScreen.free() }
    let (window, _) = try show(ticks)
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    try await Task.sleep(for: .milliseconds(300))
    Measures.subject = 0
    for _ in 0 ..< 10 {
      ticks.count += 1
      ticks.chip = "\(ticks.count)m"
      try await Task.sleep(for: .milliseconds(50))
    }
    #expect(Measures.subject <= 10, "\(Measures.subject) measures of the subject for 10 updates")
  }

  /// The pieces are measured once per change, so one whose text grows still gets its new width.
  @Test func aPieceThatGrowsKeepsItsWholeText() async throws {
    let ticks = Ticks()
    await OnScreen.take()
    defer { OnScreen.free() }
    let (window, _) = try show(ticks)
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    try await Task.sleep(for: .milliseconds(300))
    let before = ticks.chipWidth
    ticks.chip = "3 days 14 hours"
    try await Task.sleep(for: .milliseconds(300))
    let after = ticks.chipWidth
    #expect(before > 0 && after > before * 3, "chip \(before) → \(after)")
  }
}
