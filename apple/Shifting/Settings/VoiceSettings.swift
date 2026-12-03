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
import SwiftUI

/// Settings › Voice: the dictation language, reading replies aloud, and how long dictated text waits before it sends.
struct VoiceSettings: View {
  @AppStorage(Talk.delayKey) private var delay = 3
  @AppStorage(Talk.readAloudKey) private var readAloud = false

  var body: some View {
    VStack(spacing: 0) {
      SlateHeader(title: String(localized: "Voice")) { SlateBackButton() } trailing: { Color.clear.frame(width: 44, height: 44) }
      ScrollView {
        VStack(alignment: .leading, spacing: 24) {
          GroupedSection {
            GroupedRow(title: String(localized: "Dictation language"), value: Self.language)
            Toggle(isOn: $readAloud) { Text("Read replies aloud").slateText(.ui).foregroundStyle(Slate.foreground) }
              .toggleStyle(SlateToggleStyle())
              .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52)
              .rowSeparator()
          }
          GroupedSection(header: String(localized: "Hold to talk")) {
            ForEach([(3, String(localized: "Send after 3 seconds")), (5, String(localized: "Send after 5 seconds")), (0, String(localized: "Review before sending"))], id: \.0) { value, label in
              Button { delay = value } label: {
                GroupedRow(title: label) { EmptyView() } trailing: {
                  if delay == value {
                    DesignIcon("check", size: 16).foregroundStyle(Slate.foreground)
                  }
                }
              }
              .buttonStyle(.plain)
              .accessibilityAddTraits(delay == value ? .isSelected : [])
            }
          }
        }
        .padding(.horizontal, 16).padding(.top, 16).padding(.bottom, 24)
      }
    }
    .background(Slate.background)
    .environment(\.slate, true)
    .toolbar(.hidden, for: .navigationBar)
  }

  /// The language on-device recognition uses, this iPhone's, as "English (US)".
  static var language: String {
    let locale = Locale.current
    guard let code = locale.language.languageCode?.identifier, let name = locale.localizedString(forLanguageCode: code) else {
      return String(localized: "System language")
    }
    return locale.region.map { "\(name) (\($0.identifier))" } ?? name
  }
}
