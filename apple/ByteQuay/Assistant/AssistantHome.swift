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
import ByteQuaySync
import SwiftUI

/// The app's first screen: the logo, Today, then Decision, Running, Results and My work, with the composer floating at the bottom.
struct AssistantHome: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
  @Environment(Overlays.self) private var overlays
  @State private var destination: UUID?
  @State private var notificationsOff = false
  /// When a jump to a question's card started waiting for the Mac's snapshot to show it.
  @State private var waitingSince: Date?
  /// The screen's bottom inset: the home indicator, or the keyboard while typing.
  @State private var bottomInset: CGFloat = 0

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    VStack(spacing: 0) {
      header
      ScrollViewReader { scroller in
        ScrollView {
          // Not lazy: a tapped alert scrolls to a card inside a section, which a lazy stack cannot find; every list here is capped.
          VStack(alignment: .leading, spacing: 14) {
            notices
            if feed.isWaitingForMacs {
              LoadingCards().padding(.top, 8)
            } else if feed.macs.isEmpty {
              NoMacs()
            } else {
              Logo().frame(maxWidth: .infinity).padding(.top, 10).padding(.bottom, 4)
              // An opened row scrolls clear of the composer, whose glass would take the tap meant for its button.
              HomeSections(feed: feed) { id in withAnimation { scroller.scrollTo(id, anchor: .center) } }
            }
          }
          .padding(.horizontal, 16)
          .padding(.bottom, 16)
        }
        .scrollDismissesKeyboard(.interactively)
        // A tap anywhere above the composer closes its "@" shortcuts.
        .simultaneousGesture(TapGesture().onEnded { shell.shortcutsOpen = false })
        // Floats above the tab bar, which sits 86 points above the screen's bottom edge, and above the keyboard while typing in
        // it; typing in a card's field, it steps aside.
        .safeAreaInset(edge: .bottom, spacing: 0) {
          if !feed.isWaitingForMacs, !feed.macs.isEmpty, !shell.keyboardVisible || shell.editingField == HomeComposer.fieldID {
            HomeComposer(destination: currentDestination(feed))
              .padding(.horizontal, 10).padding(.top, 10).padding(.bottom, shell.showsTabBar ? max(8, 94 - bottomInset) : 8)
              .background(LinearGradient(stops: [.init(color: BQ.page, location: 0.28), .init(color: BQ.page.opacity(0), location: 1)],
                                         startPoint: .bottom, endPoint: .top))
          }
        }
        .onChange(of: shell.jump, initial: true) {
          waitingSince = nil
          scroll(feed, with: scroller)
        }
        .onChange(of: feed.decisions.map(\.id)) { scroll(feed, with: scroller) }
        .modifier(KeepsEditingFieldVisible(scroller: scroller))
      }
    }
    .background(BQ.page)
    .onGeometryChange(for: CGFloat.self, of: \.safeAreaInsets.bottom) { bottomInset = $0 }
    .toolbar(.hidden, for: .navigationBar)
    // What can change any moment every 20 seconds, the rest every minute, and My work's pull requests every two, since GitHub is
    // asked each time.
    .modifier(ReadPolling(addresses: liveAddresses(feed), interval: .seconds(20)))
    .modifier(ReadPolling(addresses: addresses(feed), background: true))
    .modifier(ReadPolling(addresses: store.repositories.filter { $0.isVisible && store.canRead($0) }.map(PullRequestList.firstPage), interval: .seconds(120)))
    .task {
      let denied = await DecisionAlertPermission.isDenied()
      notificationsOff = denied && sync.isEnabled && !store.isPreview && !sync.paired.isEmpty
    }
  }

  private var header: some View {
    HStack(spacing: 8) {
      GlassButton(icon: "messages-square", label: "Chats") { shell.drawerOpen = true }
      VStack(spacing: 1) {
        Text("Assistant").bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg).accessibilityAddTraits(.isHeader)
        if let sync = Feed(store: store, sync: sync).syncLine {
          HStack(spacing: 6) {
            DesignIcon(sync.icon, size: 13)
            Text(sync.text)
          }
          .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
        }
      }
      .frame(maxWidth: .infinity)
      Color.clear.frame(width: 44, height: 44)
    }
    .padding(.horizontal, 12)
    .padding(.top, -BQ.headerLift)
    .padding(.bottom, 2)
  }

  @ViewBuilder private var notices: some View {
    ICloudNotice()
    if notificationsOff {
      NoticeRow(icon: "bell-off", text: String(localized: "Notifications are off"), tone: .warn, action: String(localized: "Turn on")) {
        if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
          UIApplication.shared.open(url)
        }
      }
    }
  }

  private func currentDestination(_ feed: Feed) -> Binding<UUID?> {
    Binding(get: { destination.flatMap { id in feed.macs.contains { $0.id == id } ? id : nil } ?? feed.macs.first?.id }, set: { destination = $0 })
  }

  /// Scrolls to a section, or to a question's card once the snapshot has it: until then at Decision, giving up after a minute.
  private func scroll(_ feed: Feed, with scroller: ScrollViewProxy) {
    guard let jump = shell.jump else { return }
    let found = !jump.hasPrefix("decision-") || feed.decisions.contains { jump == "decision-\($0.id.lowercased())" }
    if found {
      withAnimation { scroller.scrollTo(jump, anchor: .top) }
    } else if let since = waitingSince {
      guard Date.now.timeIntervalSince(since) > 60 else { return }
    } else {
      waitingSince = .now
      withAnimation { scroller.scrollTo("section-decision", anchor: .top) }
      return
    }
    waitingSince = nil
    shell.jump = nil
  }

  /// The task reads behind open decisions and running work.
  private func liveAddresses(_ feed: Feed) -> [ReadAddress] {
    unique(feed.decisions.map(\.read) + taskAddresses(feed.running.prefix(6).map(\.task)))
  }

  /// The Macs' Today and conversations, and the task reads behind results, less any already polled as live.
  private func addresses(_ feed: Feed) -> [ReadAddress] {
    let live = Set(liveAddresses(feed))
    // The repository lists say which pull requests My work reads.
    let today = feed.macs.flatMap {
      [ReadAddress(macID: $0.id, query: .assistantToday), ReadAddress(macID: $0.id, query: .conversations), ReadAddress(macID: $0.id, query: .catalog)]
    }
    return unique(today + taskAddresses(feed.results.prefix(6).map(\.run.task))).filter { !live.contains($0) }
  }

  private func taskAddresses(_ tasks: [TaskSummary]) -> [ReadAddress] {
    tasks.compactMap { task in task.workspaceID.map { ReadAddress(macID: task.macID, query: .task(workspaceID: $0, taskID: task.id)) } }
  }

  private func unique(_ addresses: [ReadAddress]) -> [ReadAddress] {
    Array(NSOrderedSet(array: addresses).array.compactMap { $0 as? ReadAddress })
  }
}

/// The animated mark: a light sweeps across it and its strokes glow in turn three times when it first shows, then it rests; still
/// with Reduce Motion.
struct Logo: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.isShownTab) private var shown
  @State private var visible = true
  @State private var resting = false

  var body: some View {
    let still = reduceMotion || resting
    // 30 frames a second is plenty for a slow glow, and it stops while scrolled away or behind another tab.
    TimelineView(.animation(minimumInterval: 1.0 / 30, paused: still || !visible || !shown)) { context in
      let time = still ? 0 : context.date.timeIntervalSinceReferenceDate
      ZStack {
        RoundedRectangle(cornerRadius: 17)
          .fill(LinearGradient(stops: [.init(color: Color(red: 0x7C / 255, green: 0x3A / 255, blue: 0xED / 255), location: 0),
                                       .init(color: Color(red: 0x9A / 255, green: 0x2E / 255, blue: 0xBE / 255), location: 0.52),
                                       .init(color: Color(red: 0xB9 / 255, green: 0x2C / 255, blue: 0x90 / 255), location: 1)],
                               startPoint: UnitPoint(x: 0.158, y: -0.092), endPoint: UnitPoint(x: 0.842, y: 1.092)))
        Circle().stroke(.white, lineWidth: 2.3).frame(width: 48.3, height: 48.3)
        Canvas { context, size in
          let scale = size.width / 100
          for (index, stroke) in [(37.1, 43.2, Color.white), (47, 53, Color(red: 0xFA / 255, green: 0xCC / 255, blue: 0x15 / 255)), (56.8, 62.9, Color.white)].enumerated() {
            var path = Path()
            path.move(to: CGPoint(x: stroke.0 * scale, y: 37.9 * scale))
            path.addLine(to: CGPoint(x: stroke.1 * scale, y: 62.1 * scale))
            context.stroke(path, with: .color(stroke.2.opacity(still ? 1 : Logo.glow(time - Double(index) * 0.3))),
                           style: StrokeStyle(lineWidth: 3.8 * scale, lineCap: .round))
          }
        }
        if !still {
          LinearGradient(stops: [.init(color: .white.opacity(0), location: 0.3), .init(color: .white.opacity(0.55), location: 0.48), .init(color: .white.opacity(0), location: 0.64)],
                         startPoint: .leading, endPoint: .trailing)
            .rotationEffect(.degrees(15))
            .offset(x: Logo.sheen(time) * 76)
        }
      }
      .frame(width: 76, height: 76)
      .clipShape(RoundedRectangle(cornerRadius: 17))
      .drawingGroup()
      .shadow(color: Color(red: 124 / 255, green: 58 / 255, blue: 237 / 255).opacity(0.35), radius: 15, y: 10)
    }
    .background {
      if #available(iOS 18, *) {
        Color.clear.onScrollVisibilityChange { visible = $0 }
      }
    }
    // Three sweeps of three seconds.
    .task {
      do { try await Task.sleep(for: .seconds(9)) } catch { return }
      resting = true
    }
    .accessibilityElement().accessibilityLabel("ByteQuay").accessibilityAddTraits(.isImage)
  }

  /// Opacity 0.45 → 1 at 40% → 0.45 over 1.8 s.
  static func glow(_ time: Double) -> Double {
    let phase = (time.truncatingRemainder(dividingBy: 1.8) + 1.8).truncatingRemainder(dividingBy: 1.8) / 1.8
    let rise = phase < 0.4 ? phase / 0.4 : (1 - phase) / 0.6
    return 0.45 + 0.55 * (0.5 - 0.5 * cos(.pi * rise))
  }

  /// The sweep crosses from −130% to 130% in the first 55% of each 3 s, then rests.
  static func sheen(_ time: Double) -> Double {
    let phase = time.truncatingRemainder(dividingBy: 3) / 3
    let progress = min(1, phase / 0.55)
    return -1.3 + 2.6 * (0.5 - 0.5 * cos(.pi * progress))
  }
}

struct NoMacs: View {
  @Environment(Shell.self) private var shell

  var body: some View {
    VStack(spacing: 14) {
      DesignIcon("monitor-smartphone", size: 44).foregroundStyle(BQ.fg2)
      Text("No Macs yet").bqFont(20, 25, weight: .semibold, relativeTo: .title3).foregroundStyle(BQ.fg)
      Button { shell.select(.settings) } label: {
        Label { Text("Pair a Mac") } icon: { DesignIcon("plus", size: 16) }
      }
      .buttonStyle(BQButtonStyle(kind: .primary, fill: false))
    }
    .frame(maxWidth: .infinity)
    .padding(.top, 80).padding(.horizontal, 24)
  }
}

struct LoadingCards: View {
  var body: some View {
    VStack(spacing: 12) {
      ForEach([0.28, 0.35, 0.42], id: \.self) { first in
        VStack(alignment: .leading, spacing: 10) {
          bar(first, 12)
          bar(0.88 - first / 3, 16)
          bar(0.52, 12)
        }
        .padding(16)
        .background(BQ.surface, in: RoundedRectangle(cornerRadius: 16))
        .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(BQ.line, lineWidth: 1) }
      }
    }
    .accessibilityElement().accessibilityLabel("Loading")
  }

  private func bar(_ width: CGFloat, _ height: CGFloat) -> some View {
    GeometryReader { proxy in Capsule().fill(BQ.pill).frame(width: proxy.size.width * width) }.frame(height: height)
  }
}
