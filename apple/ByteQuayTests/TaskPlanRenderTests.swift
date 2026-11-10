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
import SwiftUI
import XCTest

final class TaskPlanRenderTests: XCTestCase {
  @MainActor
  func testCurrentAndCachedPlanLightAndDarkLargeText() async throws {
    for largeText in [false, true] {
      let turn = ReadTaskCurrentTurn(turnID: UUID().uuidString, state: "RUNNING", createdAt: 1, startedAt: 1, elapsedMilliseconds: 1000,
                                     cancellationRequested: false, request: ReadTaskCurrentRequest(kind: .steer, text: "Check the queue retry without repeating a delivered message.", truncated: true), plan: [ReadTaskPlanStep(text: "Inspect the current change", state: .completed),
                                                                                                                                                                                                                ReadTaskPlanStep(text: "Check the result with the focused tests", state: .inProgress),
                                                                                                                                                                                                                ReadTaskPlanStep(text: "Summarize the outcome", state: .pending)], planTruncated: true, subagents: [
                                       ReadTaskCurrentSubagent(id: "reviewer", parentID: nil, label: "Review the change for correctness", state: .running, observedAt: 2),
                                       ReadTaskCurrentSubagent(id: "checks", parentID: "reviewer", label: "Verify the scoped test results", state: .completed, observedAt: 2),
                                       ReadTaskCurrentSubagent(id: "interrupted", parentID: nil, label: "Inspect interrupted work", state: .unknown, observedAt: 2),
                                     ], subagentsTruncated: true)
      let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
      let window = UIWindow(windowScene: scene)
      let controller = UIHostingController(rootView: NavigationStack {
        ScrollView {
          VStack(spacing: 16) {
            TaskRequestView(original: ReadTaskOriginalRequest(turnID: UUID().uuidString, text: "Keep the request tied to its task and show confirmed guidance.", truncated: false),
                            turn: turn, isStale: largeText)
            TaskPlanView(turn: turn, isStale: largeText)
            TaskSubagentsView(turn: turn, isStale: largeText)
          }.padding(16)
        }
        .background(CompanionStyle.background).navigationTitle("Task").navigationBarTitleDisplayMode(.inline)
      }.environment(\.dynamicTypeSize, largeText ? .accessibility3 : .large))
      window.overrideUserInterfaceStyle = largeText ? .dark : .light
      window.rootViewController = controller
      window.windowLevel = .alert + 1
      window.isHidden = false
      defer { window.isHidden = true; window.rootViewController = nil }
      controller.view.layoutIfNeeded()
      try await Task.sleep(for: .milliseconds(250))
      controller.view.layoutIfNeeded()
      let name = largeText ? "Task plan dark large cached" : "Task plan light current"
      capture(window, name: name)
      if largeText {
        let scroll = try XCTUnwrap(scrollView(in: controller.view))
        scroll.setContentOffset(CGPoint(x: 0, y: max(0, scroll.contentSize.height - scroll.bounds.height + scroll.adjustedContentInset.bottom)), animated: false)
        try await Task.sleep(for: .milliseconds(100))
        capture(window, name: "\(name) omissions")
      }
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
    let renderer = UIGraphicsImageRenderer(bounds: window.bounds)
    let image = renderer.image { _ in window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
    let attachment = XCTAttachment(image: image)
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}
