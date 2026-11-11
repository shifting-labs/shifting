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
import ByteQuaySync
import SwiftUI
import XCTest

final class VoicePlaybackRenderTests: XCTestCase {
  @MainActor
  func testReplyPlaybackAndReplacementInLightAndLargeDark() async throws {
    for largeText in [false, true] {
      let driver = PlaybackDriverStub()
      let service = VoicePlaybackService(driver: driver)
      let fixture = PlaybackRenderState()
      let suite = "Playback-render-\(UUID().uuidString)"
      let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
      defer { defaults.removePersistentDomain(forName: suite) }
      let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
      let now = Int64(Date.now.timeIntervalSince1970 * 1000)
      let snapshot = try MacSnapshot(source: SourceRevision(epoch: XCTUnwrap(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: fixture.macID, accountScope: String(repeating: "a", count: 64), macName: "Fixture Mac", publishedAt: now,
                                     expiresAt: now + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))
      store.replaceConnectedSnapshots([snapshot])
      let sync = CompanionSyncService(isEnabled: false, defaults: defaults, cacheDirectory: nil, outboxFile: nil)
      let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
      let window = UIWindow(windowScene: scene)
      let controller = UIHostingController(rootView: NavigationStack {
        PlaybackRenderView(state: fixture, playback: service)
      }.environment(store).environment(sync).environment(\.dynamicTypeSize, largeText ? .accessibility3 : .large))
      window.overrideUserInterfaceStyle = largeText ? .dark : .light
      window.rootViewController = controller
      window.windowLevel = .alert + 1
      window.isHidden = false
      defer { window.isHidden = true; window.rootViewController = nil }
      controller.view.layoutIfNeeded()
      try await Task.sleep(for: .milliseconds(150))
      XCTAssertTrue(driver.texts.isEmpty)
      capture(window, name: largeText ? "Play reply dark large" : "Play reply light")
      try service.play(XCTUnwrap(VoicePlaybackService.Reply(message: fixture.message, macID: fixture.macID, conversationID: "conversation")))
      try await Task.sleep(for: .milliseconds(100))
      XCTAssertTrue(service.isSpeaking)
      capture(window, name: largeText ? "Stop playback dark large" : "Stop playback light")
      fixture.message = playbackMessage(text: "The reply changed. Playback must stop until Play is chosen again.")
      try await Task.sleep(for: .milliseconds(100))
      XCTAssertFalse(service.isSpeaking)
      XCTAssertNil(service.reply)
      try service.play(XCTUnwrap(VoicePlaybackService.Reply(message: fixture.message, macID: fixture.macID, conversationID: "conversation")))
      fixture.showReply = false
      try await Task.sleep(for: .milliseconds(100))
      XCTAssertFalse(service.isSpeaking)
      XCTAssertNil(service.reply)
      XCTAssertEqual(driver.texts.count, 2)
    }
  }

  @MainActor
  private func capture(_ window: UIWindow, name: String) {
    window.layoutIfNeeded()
    let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
    let attachment = XCTAttachment(image: image)
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}

@MainActor
@Observable
private final class PlaybackRenderState {
  let macID = UUID()
  var message = playbackMessage()
  var showReply = true
}

private struct PlaybackRenderView: View {
  let state: PlaybackRenderState
  let playback: VoicePlaybackService

  var body: some View {
    ScrollView {
      if state.showReply {
        AssistantMessageView(message: state.message, macID: state.macID, conversationID: "conversation", canNavigate: false, sourceGrant: nil,
                             playback: playback, beforePlayback: {})
          .padding()
      }
    }.navigationTitle("Assistant")
  }
}
