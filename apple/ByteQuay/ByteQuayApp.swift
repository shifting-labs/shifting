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
import CloudKit
import SwiftUI

@main
struct ByteQuayApp: App {
  @UIApplicationDelegateAdaptor(CompanionAppDelegate.self) private var delegate

  var body: some Scene {
    WindowGroup {
      VStack(spacing: 0) {
        #if DEBUG
          if delegate.assistantFixture != nil, !CompanionStyle.isDesignCapture {
            AssistantUIFixtureBadge()
          }
        #endif
        RootView(background: delegate.background, asksForAlerts: delegate.asksForDecisionAlerts)
      }
      .environment(delegate.store)
      .environment(delegate.sync)
      .environment(delegate.connection)
      .tint(BQ.brand)
      .foregroundStyle(BQ.fg)
      #if DEBUG
        .preferredColorScheme(ProcessInfo.processInfo.arguments.contains("--ui-dark") ? .dark : delegate.assistantFixture.map { $0.isDark ? .dark : .light })
        .task { await delegate.assistantFixture?.prepare() }
      #endif
        .onChange(of: delegate.store.isPreview) { _, preview in
          if preview {
            delegate.background.cancel()
            delegate.sync.cancelRefresh()
          }
        }
    }
  }
}
