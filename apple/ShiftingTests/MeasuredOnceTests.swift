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
import ObjectiveC
@testable import Shifting
import SwiftUI
import Testing
import UIKit

@MainActor
struct MeasuredOnceTests {
  /// Text layouts while typing ten characters into a card's composer on Home: a long card asked in, with running tasks whose tiles
  /// animate every frame.
  private func layoutsWhileTyping() async throws -> Int {
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "typing-\(UUID())")), recentFile: nil)
    let sync = CompanionSyncService(isEnabled: false)
    sync.enterSample(store: store, board: .answered)
    let memory = HomeMemory()
    let card = "\(SampleData.studio.uuidString.lowercased())/decision:q1"
    memory.headCard = card
    memory.asking = HomeMemory.Asking(key: card)
    await OnScreen.take()
    defer { OnScreen.free() }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    let controller = UIHostingController(rootView: AssistantHome().environment(store).environment(sync).environment(Chats(server: sync.server)).environment(Shell()).environment(Overlays())
      .environment(memory).environment(Talk()))
    window.rootViewController = controller
    window.isHidden = false
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    #expect(await waitUntil { !TextLayouts.textViews(in: controller.view).isEmpty })
    let field = try #require(TextLayouts.textViews(in: controller.view).first)
    field.becomeFirstResponder()
    try await Task.sleep(for: .milliseconds(300))
    return try await TextLayouts.counting(in: controller.view) {
      for letter in "why so few" {
        field.insertText(String(letter))
        try await Task.sleep(for: .milliseconds(60))
      }
    }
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

/// Counts the text layouts of the UITextViews in a view, through TextKit's own entry, while `body` runs. Suites run side by side,
/// so only the view's own fields count, and the count stays installed: putting it back could undo another test's.
@MainActor
enum TextLayouts {
  private static var counts: [ObjectIdentifier: Int] = [:]
  private static var installed = false

  static func counting(in view: UIView, _ body: () async throws -> Void) async throws -> Int {
    if !installed {
      let selector = #selector(NSTextLayoutManager.ensureLayout(for:) as (NSTextLayoutManager) -> (CGRect) -> Void)
      let method = try #require(class_getInstanceMethod(NSTextLayoutManager.self, selector))
      typealias Layout = @convention(c) (NSTextLayoutManager, Selector, CGRect) -> Void
      let call = unsafeBitCast(method_getImplementation(method), to: Layout.self)
      let counted: @convention(block) (NSTextLayoutManager, CGRect) -> Void = { manager, bounds in
        MainActor.assumeIsolated { counts[ObjectIdentifier(manager), default: 0] += 1 }
        call(manager, selector, bounds)
      }
      method_setImplementation(method, imp_implementationWithBlock(counted))
      installed = true
    }
    let before = counts
    try await body()
    return textViews(in: view).compactMap(\.textLayoutManager).map(ObjectIdentifier.init)
      .reduce(0) { $0 + counts[$1, default: 0] - before[$1, default: 0] }
  }

  static func textViews(in view: UIView) -> [UITextView] {
    (view as? UITextView).map { [$0] } ?? view.subviews.flatMap(textViews)
  }
}
