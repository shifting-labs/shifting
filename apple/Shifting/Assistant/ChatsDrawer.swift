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

/// Recent chats from every paired Mac, grouped by day, over a dimmed page.
struct ChatsDrawer: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
  @State private var shown = false

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    GeometryReader { proxy in
      // The footer sits 30 points above the screen's bottom edge, inside the home indicator's area.
      ZStack(alignment: .leading) {
        SH.scrim.opacity(shown ? 1 : 0).ignoresSafeArea().onTapGesture(perform: close)
          .accessibilityLabel("Close menu").accessibilityAddTraits(.isButton)
        VStack(alignment: .leading, spacing: 0) {
          HStack(spacing: 8) {
            Text("Shifting").slateText(.h4).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
            SlateIconButton(icon: "x", label: String(localized: "Close menu"), action: close)
          }
          .padding(.leading, 20).padding(.trailing, 8).padding(.bottom, 8).padding(.top, -SH.headerLift)
          Button {
            shell.select(.assistant)
            shell.assistantPath = NavigationPath()
            close()
          } label: {
            row(chosen: shell.area == .assistant && shell.openChat == nil) {
              DesignIcon("square-pen", size: 16)
              Text("New chat").frame(maxWidth: .infinity, alignment: .leading)
            }
          }
          .buttonStyle(.plain).padding(.horizontal, 8).padding(.bottom, 8)
          SlateDivider().padding(.horizontal, 8)
          ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
              let days = Self.days(chats(feed))
              if days.isEmpty {
                Text("No chats yet").slateText(.muted).foregroundStyle(Slate.mutedForeground).padding(.horizontal, 12).padding(.vertical, 16)
              }
              ForEach(days, id: \.title) { day in
                Text(day.title).slateCaption().padding(.horizontal, 12).padding(.top, 12).padding(.bottom, 4)
                ForEach(day.chats, id: \.route) { chat in
                  Button {
                    shell.select(.assistant)
                    shell.assistantPath = NavigationPath([chat.route])
                    close()
                  } label: {
                    row(chosen: shell.openChat == chat.route) {
                      Text(chat.title).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
                      DesignIcon(chat.mac.icon, size: 16).foregroundStyle(Slate.mutedForeground)
                    }
                  }
                  .buttonStyle(.plain)
                  .accessibilityLabel("\(chat.title), \(chat.mac.name)")
                }
              }
            }
            .padding(.horizontal, 8).padding(.vertical, 4)
          }
          FlowRow(spacing: 16, lineSpacing: 8) {
            ForEach(feed.macs) { mac in
              HStack(spacing: 4) {
                DesignIcon(mac.icon, size: 14)
                Text(mac.name)
                Circle().fill(mac.dot).frame(width: 8, height: 8)
              }
              .slateCaption()
            }
          }
          .padding(.horizontal, 20).padding(.top, 12)
          .frame(maxWidth: .infinity, alignment: .leading)
          .overlay(alignment: .top) { SlateDivider() }
        }
        .padding(.bottom, 30)
        .frame(width: proxy.size.width * 0.84)
        .frame(maxHeight: .infinity, alignment: .top)
        .background { Rectangle().fill(Slate.background).shadow(color: .black.opacity(0.18), radius: 15, x: 8).ignoresSafeArea() }
        .overlay(alignment: .trailing) { Rectangle().fill(Slate.border).frame(width: 1).ignoresSafeArea() }
        .ignoresSafeArea(.container, edges: .bottom)
        .offset(x: shown ? 0 : -proxy.size.width)
        .accessibilityAddTraits(.isModal)
      }
    }
    .environment(\.slate, true)
    .onAppear { withAnimation(.easeOut(duration: 0.22)) { shown = true } }
  }

  /// A row of the list, filled while it is the page showing.
  private func row(chosen: Bool, @ViewBuilder _ content: () -> some View) -> some View {
    HStack(spacing: 12) { content() }
      .slateText(.ui).foregroundStyle(Slate.foreground)
      .padding(.horizontal, 12).frame(minHeight: 44)
      .background(chosen ? Slate.accent : .clear, in: RoundedRectangle(cornerRadius: Slate.controlRadius))
      .contentShape(Rectangle())
  }

  private func close() {
    withAnimation(.easeIn(duration: 0.18)) { shown = false } completion: { shell.drawerOpen = false }
  }

  struct Chat {
    let route: ChatRoute
    let title: String
    let mac: MacBadge
    let updatedAt: Date
  }

  private func chats(_ feed: Feed) -> [Chat] {
    feed.macs.flatMap { mac -> [Chat] in
      guard case let .conversations(value) = sync.reads.state(.conversations, macID: mac.id).data else { return [] }
      return value.conversations.map {
        Chat(route: ChatRoute(macID: mac.id, conversationID: $0.id), title: $0.title, mac: mac, updatedAt: Date(milliseconds: $0.updatedAt))
      }
    }.sorted { $0.updatedAt > $1.updatedAt }
  }

  static func days(_ chats: [Chat], now: Date = .now) -> [(title: String, chats: [Chat])] {
    let calendar = Calendar.current
    let groups: [(String, (Date) -> Bool)] = [
      (String(localized: "Today"), { calendar.isDate($0, inSameDayAs: now) }),
      (String(localized: "Yesterday"), { calendar.isDateInYesterday($0) }),
      (String(localized: "Earlier"), { _ in true }),
    ]
    var remaining = chats
    return groups.compactMap { title, matches in
      let picked = remaining.filter { matches($0.updatedAt) }
      remaining.removeAll { matches($0.updatedAt) }
      return picked.isEmpty ? nil : (title, picked)
    }
  }
}
