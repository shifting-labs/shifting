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

/// A page in Chats: Back names where it goes, some have their title large under it, and groups of rows are quiet boxes.
struct ChatsPage<Content: View>: View {
  let title: String
  var large = false
  /// Where Back goes, for a page outside the Chats area.
  var back: String?
  @ViewBuilder var content: Content

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      if large {
        ChatBack(label: back).dynamicTypeSize(...DynamicTypeSize.xxxLarge).padding(.horizontal, 4).padding(.top, -Slate.headerLift)
        Text(title).slateText(.h2).foregroundStyle(Slate.foreground).accessibilityAddTraits(.isHeader).padding(.horizontal, 16).padding(.bottom, 4)
      } else {
        ChatHeader(title: title) {}
      }
      ScrollView {
        VStack(alignment: .leading, spacing: 16) { content }
          .padding(.horizontal, 16).padding(.top, large ? 8 : 16).padding(.bottom, 24)
      }
    }
    .environment(\.quietSections, true)
    .background(Slate.background)
    .toolbar(.hidden, for: .navigationBar)
  }
}

/// A chat's header: Back, a title in the page's middle, and a button.
struct ChatHeader<Trailing: View>: View {
  let title: String
  var subtitle: String?
  @ViewBuilder var trailing: Trailing

  var body: some View {
    SlateHeader(title: title, subtitle: subtitle) { ChatBack() } trailing: {
      // As wide as Back, which keeps the title in the middle.
      ZStack(alignment: .trailing) {
        ChatBack().hidden()
        trailing
      }
    }
  }
}

/// Back, which says "Chats" on a page the list opened.
private struct ChatBack: View {
  @Environment(Shell.self) private var shell
  var label: String?
  /// Said once: a page pushed over this one doesn't change where it goes.
  @State private var fromList: Bool?

  var body: some View {
    SlateBackButton(label: label ?? (fromList ?? (shell.chatsPath.count == 1) ? String(localized: "Chats") : nil))
      .fixedSize().onAppear { fromList = fromList ?? (shell.chatsPath.count == 1) }
  }
}

/// A group's face: people in a circle.
struct ChatGroupFace: View {
  var icon = "users"
  let size: CGFloat
  @ScaledMetric private var scale: CGFloat = 1

  var body: some View {
    DesignIcon(icon, size: size / 2.25).foregroundStyle(Slate.foreground).frame(width: size * scale, height: size * scale).background(Slate.muted, in: Circle())
  }
}
