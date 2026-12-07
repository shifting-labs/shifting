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
#if DEBUG
  import Foundation

  /// The Wi-Fi link design's states on sample data, from `--ui-link <state>`; Home's wait for Travel Mac through iCloud from
  /// `--ui-wait <step>`, and its lists saved hours ago from `--ui-saved`.
  enum WiFiLinkFixture {
    @MainActor static func apply(store: AppStore) {
      guard store.isPreview else { return }
      let steps: [String: HomeWait.Step] = ["checking": .checking, "sending": .sending, "waiting": .waiting, "reading": .reading, "asleep": .asleep,
                                            "late": .late, "failed": .failed]
      if let step = HomeFixture.argument("--ui-wait").flatMap({ steps[$0] }) {
        store.previewWaits[SampleData.travel] = step
      }
      store.previewSavedHome = ProcessInfo.processInfo.arguments.contains("--ui-saved")
      guard let state = HomeFixture.argument("--ui-link") else { return }
      var link = PreviewLink()
      switch state {
      case "icloud":
        link.routes = [:]
        link.isOnWiFi = false
        link.found = []
      case "asleep":
        link.routes = [:]
        store.previewMacStates[SampleData.studio] = .asleep
      case "offline":
        store.previewMacStates[SampleData.travel] = .offline(since: SampleData.at(7, 40, now: .now))
      case "denied":
        link = PreviewLink(routes: [:], isDenied: true, found: [])
      case "looking": link.routes = [SampleData.studio: .looking]
      case "reconnecting": link.routes = [SampleData.studio: .reconnecting]
      case "explainer": PairPage.fixtureExplainer = "Studio Mac"
      default: break
      }
      store.previewLink = link
    }
  }
#endif
