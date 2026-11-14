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
        BQ.scrim.opacity(shown ? 1 : 0).ignoresSafeArea().onTapGesture(perform: close)
          .accessibilityLabel("Close menu").accessibilityAddTraits(.isButton)
        VStack(alignment: .leading, spacing: 0) {
          HStack(spacing: 10) {
            Text("ByteQuay").bqFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
            Button(action: close) {
              DesignIcon("x", size: 19).foregroundStyle(BQ.fg).frame(width: 44, height: 44).background(BQ.pill, in: Circle())
            }
            .buttonStyle(.plain).accessibilityLabel("Close menu")
          }
          .padding(.leading, 20).padding(.trailing, 12).padding(.bottom, 8).padding(.top, -BQ.headerLift)
          Button {
            shell.select(.assistant)
            shell.assistantPath = NavigationPath()
            close()
          } label: {
            HStack(spacing: 14) {
              DesignIcon("square-pen", size: 21)
              Text("New chat").bqFont(17, 22)
              Spacer()
            }
            .foregroundStyle(BQ.fg).padding(.horizontal, 12).frame(minHeight: 48)
            .background(shell.area == .assistant && shell.openChat == nil ? BQ.pill : .clear, in: RoundedRectangle(cornerRadius: 12))
            .contentShape(Rectangle())
          }
          .buttonStyle(.plain).padding(.horizontal, 10).padding(.bottom, 8)
          Rectangle().fill(BQ.sep).frame(height: 0.5).padding(.horizontal, 20)
          ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
              let days = Self.days(chats(feed))
              if days.isEmpty {
                Text("No chats yet").bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2).padding(.horizontal, 12).padding(.vertical, 16)
              }
              ForEach(days, id: \.title) { day in
                Text(day.title).bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.fg2)
                  .padding(.horizontal, 12).padding(.top, 12).padding(.bottom, 4)
                ForEach(day.chats, id: \.route) { chat in
                  Button {
                    shell.select(.assistant)
                    shell.assistantPath = NavigationPath([chat.route])
                    close()
                  } label: {
                    HStack(spacing: 10) {
                      Text(chat.title).bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
                      DesignIcon(chat.mac.icon, size: 15).foregroundStyle(chat.mac.color)
                    }
                    .padding(.horizontal, 12).frame(minHeight: 44)
                    .background(shell.openChat == chat.route ? BQ.pill : .clear, in: RoundedRectangle(cornerRadius: 12))
                    .contentShape(Rectangle())
                  }
                  .buttonStyle(.plain)
                  .accessibilityLabel("\(chat.title), \(chat.mac.name)")
                }
              }
            }
            .padding(.horizontal, 10).padding(.vertical, 8)
          }
          FlowRow(spacing: 14, lineSpacing: 6) {
            ForEach(feed.macs) { mac in
              HStack(spacing: 6) {
                DesignIcon(mac.icon, size: 15).foregroundStyle(mac.color)
                Text(mac.name)
                Circle().fill(mac.dot).frame(width: 7, height: 7)
              }
              .bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
            }
          }
          .padding(.horizontal, 22).padding(.top, 10)
          .frame(maxWidth: .infinity, alignment: .leading)
          .overlay(alignment: .top) { Rectangle().fill(BQ.sep).frame(height: 0.5) }
        }
        .padding(.bottom, 30)
        .frame(width: proxy.size.width * 0.84)
        .frame(maxHeight: .infinity, alignment: .top)
        .background { Rectangle().fill(BQ.page).shadow(color: .black.opacity(0.18), radius: 15, x: 8).ignoresSafeArea() }
        .ignoresSafeArea(.container, edges: .bottom)
        .offset(x: shown ? 0 : -proxy.size.width)
        .accessibilityAddTraits(.isModal)
      }
    }
    .onAppear { withAnimation(.easeOut(duration: 0.22)) { shown = true } }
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
        Chat(route: ChatRoute(macID: mac.id, conversationID: $0.id), title: $0.title, mac: mac, updatedAt: Date(timeIntervalSince1970: Double($0.updatedAt) / 1000))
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
