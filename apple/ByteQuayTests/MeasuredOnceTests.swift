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
import ObjectiveC
import SwiftUI
import Testing
import UIKit

@MainActor
struct MeasuredOnceTests {
  /// Text layouts while typing ten characters into a card's composer on Home: a long card asked in, with running tasks whose tiles
  /// animate every frame.
  private func layoutsWhileTyping() async throws -> Int {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "typing-\(UUID())")), recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, board: .answered)
    let memory = HomeMemory()
    let card = "\(SampleData.studio.uuidString.lowercased())/decision:q1"
    memory.headCard = card
    memory.asking = HomeMemory.Asking(key: card)
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    let controller = UIHostingController(rootView: AssistantHome().environment(store).environment(sync).environment(Shell()).environment(Overlays())
      .environment(memory).environment(Talk()))
    window.rootViewController = controller
    window.isHidden = false
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    try await Task.sleep(for: .milliseconds(500))
    let field = try #require(Self.textViews(in: controller.view).first)
    field.becomeFirstResponder()
    try await Task.sleep(for: .milliseconds(300))
    return try await TextLayouts.counting {
      for letter in "why so few" {
        field.insertText(String(letter))
        try await Task.sleep(for: .milliseconds(60))
      }
    }
  }

  private static func textViews(in view: UIView) -> [UITextView] {
    (view as? UITextView).map { [$0] } ?? view.subviews.flatMap(textViews)
  }

  /// A multi-line field is a UITextView, and every size question lays out all its text again. Home asked it many times in each
  /// layout pass, alignment questions included, and a running task's animation runs a pass every frame, so typing in a card
  /// slowed with every letter.
  /// About 800 now, against about 20,000 before.
  @Test func typingInACardLaysItsTextOutRarely() async throws {
    let layouts = try await layoutsWhileTyping()
    #expect(layouts <= 2000, "\(layouts) text layouts for ten characters")
  }
}

/// Counts the text layouts every UITextView runs, through TextKit's own entry, while `body` runs.
@MainActor
enum TextLayouts {
  static var count = 0

  static func counting(_ body: () async throws -> Void) async throws -> Int {
    let selector = #selector(NSTextLayoutManager.ensureLayout(for:) as (NSTextLayoutManager) -> (CGRect) -> Void)
    let method = try #require(class_getInstanceMethod(NSTextLayoutManager.self, selector))
    typealias Layout = @convention(c) (NSTextLayoutManager, Selector, CGRect) -> Void
    let original = method_getImplementation(method)
    let call = unsafeBitCast(original, to: Layout.self)
    let counted: @convention(block) (NSTextLayoutManager, CGRect) -> Void = { manager, bounds in
      MainActor.assumeIsolated { count += 1 }
      call(manager, selector, bounds)
    }
    method_setImplementation(method, imp_implementationWithBlock(counted))
    defer { method_setImplementation(method, original) }
    count = 0
    try await body()
    return count
  }
}
