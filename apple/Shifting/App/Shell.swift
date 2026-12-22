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
import UIKit

enum Area: String, CaseIterable, Hashable {
  case assistant, chats, work, settings
}

extension EnvironmentValues {
  /// False inside a tab kept alive behind the one showing: it polls nothing and claims nothing until shown again.
  @Entry var isShownTab = true
  /// How many times the tab came back from behind another one, which `onOpen` tells apart from opening a view.
  @Entry var tabReturns = 0
}

extension View {
  /// `onAppear`, except when the view's tab shows again after another tab: a field that takes focus as it opens doesn't take it,
  /// and the keyboard, again on that return. Coming back from a page above it still counts, as it always has.
  func onOpen(_ action: @escaping () -> Void) -> some View {
    modifier(OnOpen(action: action))
  }
}

private struct OnOpen: ViewModifier {
  @Environment(\.tabReturns) private var returns
  @State private var seen: Int?
  let action: () -> Void

  func body(content: Content) -> some View {
    content.onAppear {
      if seen == nil || seen == returns {
        action()
      }
      seen = returns
    }
  }
}

extension View {
  /// Each screen of a tab: hidden from VoiceOver while another tab shows. Set on the tab's container, this never reaches the screens
  /// inside its navigation stack, so every screen sets it itself.
  func inTab() -> some View {
    modifier(InTab())
  }
}

private struct InTab: ViewModifier {
  @Environment(\.isShownTab) private var shown

  func body(content: Content) -> some View {
    content.accessibilityHidden(!shown)
  }
}

/// Which area is showing, the drawer, and what each area's stack has open.
@MainActor @Observable
final class Shell {
  var area = Area.assistant {
    didSet {
      if area != oldValue {
        returns[area, default: 0] += 1
        left?()
      }
    }
  }

  /// How many times each area has shown again after another one.
  private(set) var returns: [Area: Int] = [:]
  var drawerOpen = false
  /// The areas at the bottom of a home are unfolded; a home shows one button for them until it is tapped.
  var areasOpen = false
  var keyboardVisible = false
  /// The id of the inline field being typed in, which its screen scrolls fully above the keyboard.
  var editingField: String?
  /// The chat on screen, which the drawer highlights.
  var openChat: ChatRoute?
  var assistantPath = NavigationPath() {
    didSet { pathChanged(assistantPath, from: oldValue, in: .assistant) }
  }

  var chatsPath = NavigationPath() {
    didSet { pathChanged(chatsPath, from: oldValue, in: .chats) }
  }

  var workPath = NavigationPath() {
    didSet { pathChanged(workPath, from: oldValue, in: .work) }
  }

  var settingsPath = NavigationPath() {
    didSet { pathChanged(settingsPath, from: oldValue, in: .settings) }
  }

  /// Called as soon as another page or area shows in place of the one showing, before that has moved away.
  @ObservationIgnored var left: (() -> Void)?
  /// The Assistant composer's "@" shortcuts panel, which its @ button opens; a pick, the button again or a tap elsewhere closes it.
  var shortcutsOpen = false
  /// Opens an address outside the app, in its own app or the browser. Not `openURL`, which looks for a pull request's repository by
  /// name on every Mac: Home only uses this for what its own Mac doesn't watch, and another Mac may read it with another account.
  @ObservationIgnored var openOutside: @MainActor (URL) -> Void = { UIApplication.shared.open($0) }
  /// A Home card to scroll to and light up, such as `decision:‹id›`; Home clears it once there.
  var jump: String?
  /// A result just dismissed, which stays as "Dismissed · Undo" for five seconds.
  var undo: Undo? {
    didSet {
      undoTask?.cancel()
      guard let undo else { return }
      undoTask = Task { [weak self] in
        try? await Task.sleep(for: .seconds(5))
        guard !Task.isCancelled, self?.undo?.key == undo.key else { return }
        self?.undo = nil
      }
    }
  }

  @ObservationIgnored private var undoTask: Task<Void, Never>?

  /// An area kept behind the one showing can open or close pages unseen.
  private func pathChanged(_ path: NavigationPath, from before: NavigationPath, in area: Area) {
    if area == self.area, path != before {
      left?()
    }
  }

  struct Undo: Equatable {
    let title: String
    let key: String
  }

  /// Opens a task on top of the screen showing, so Back returns to it.
  func open(task: TaskSummary) {
    show(TaskRoute(macID: task.macID, taskID: task.id))
  }

  /// Opens a pull request on top of the screen showing, so Back returns to it.
  func open(pullRequest: PullRequestSummary) {
    show(pullRequest)
  }

  /// A task, pull request or issue page on top of the screen showing: Assistant, Chats and Work each keep them in their own stack,
  /// so Back returns to where they were opened; Settings hands them to Work.
  func show(_ route: some Hashable) {
    drawerOpen = false
    areasOpen = false
    switch area {
    case .assistant: assistantPath.append(route)
    case .chats: chatsPath.append(route)
    case .work: workPath.append(route)
    case .settings:
      area = .work
      workPath = NavigationPath([route])
    }
  }

  /// A page on top of the showing area's stack, Settings' too, as a step that leads to the next one opens it.
  func push(_ route: some Hashable) {
    switch area {
    case .assistant: assistantPath.append(route)
    case .chats: chatsPath.append(route)
    case .work: workPath.append(route)
    case .settings: settingsPath.append(route)
    }
  }

  /// The page on top of the showing area's stack, swapped for `route`.
  func replaceTop(with route: some Hashable) {
    back(1)
    push(route)
  }

  /// Takes up to `count` pages off the showing area's stack, as a finished step returns to where it began.
  func back(_ count: Int) {
    switch area {
    case .assistant: assistantPath.removeLast(min(count, assistantPath.count))
    case .chats: chatsPath.removeLast(min(count, chatsPath.count))
    case .work: workPath.removeLast(min(count, workPath.count))
    case .settings: settingsPath.removeLast(min(count, settingsPath.count))
    }
  }

  /// A tapped alert: the Assistant home at its card, a decision's or a delivered result's; a stopped task's opens Home itself.
  func open(alert: String) {
    area = .assistant
    drawerOpen = false
    assistantPath = NavigationPath()
    let id = alert.lowercased()
    jump = id.hasPrefix("stopped-") ? nil : id.hasPrefix("result-") ? "result:\(id.dropFirst("result-".count))" : "decision:\(id)"
  }

  /// A tapped chat notification or a group's link: its page over the list of chats.
  func open(chat route: ChatsRoute) {
    area = .chats
    drawerOpen = false
    areasOpen = false
    chatsPath = NavigationPath([route])
  }

  func select(_ next: Area) {
    if next == area {
      switch next {
      case .assistant: assistantPath = NavigationPath()
      case .chats: chatsPath = NavigationPath()
      case .work: workPath = NavigationPath()
      case .settings: settingsPath = NavigationPath()
      }
    }
    area = next
    drawerOpen = false
    areasOpen = false
  }
}

/// One of the four pull request lists, narrowed to a repository when a Work row opened it.
struct PullRequestListRoute: Hashable {
  var list = PRSection.reviewRequested
  /// A `WatchedRepository.scopedID`.
  var repository: String?
  /// A `CircleSummary.scopedID`.
  var circle: String?
}

/// A repository from the Work home: its pull requests, or its work items.
struct RepositoryRoute: Hashable {
  /// A `WatchedRepository.scopedID`.
  let repository: String
}

/// Work items or Tasks from the Work home.
enum WorkListRoute: Hashable {
  case issues, tasks
}

/// A task on one Mac.
struct TaskRoute: Hashable {
  let macID: UUID
  let taskID: String
  /// The pull request page it was opened from, which its back button names and its pull request card returns to.
  var fromPullRequest: Int?
  /// The task as Tasks' Open group read it, for one the Mac's status leaves out; its page reads the rest.
  var task: TaskSummary?
}

/// A conversation on one Mac: an existing one, or a new one its first message starts.
struct ChatRoute: Hashable, Identifiable {
  let macID: UUID
  let conversationID: String
  var id: String {
    "\(macID.uuidString)/\(conversationID)"
  }
}

/// A home's header: what the home puts in the middle, between a leading and a trailing round button. Each side is one round
/// button's square, empty or not, so the middle and what's below the header sit in the same place on every home.
struct TopBar<Leading: View, Middle: View, Trailing: View>: View {
  /// Home's middle holds its capsule over the connection line.
  var middleHeight: CGFloat = 45
  @ViewBuilder var leading: Leading
  @ViewBuilder var middle: Middle
  @ViewBuilder var trailing: Trailing

  var body: some View {
    // Top-aligned, so a taller middle keeps its first row level with the buttons.
    HStack(alignment: .top, spacing: 8) {
      // The design's round buttons are 44 points inside a half-point border, so 45 across. A clear square holds the place even
      // when a side is empty, which would otherwise take no room.
      Color.clear.frame(width: 45, height: 45).overlay { leading }
      Color.clear.frame(height: middleHeight).overlay { middle }
      Color.clear.frame(width: 45, height: 45).overlay { trailing }
    }
    .padding(.horizontal, 12).padding(.top, -Slate.headerLift).padding(.bottom, 4)
  }
}

/// A home's name in the middle of its header, set like a pushed screen's title.
struct HeaderTitle: View {
  let text: LocalizedStringKey

  var body: some View {
    Text(text).slateText(.ui).lineLimit(1).foregroundStyle(Slate.foreground)
      .accessibilityAddTraits(.isHeader)
  }
}

extension View {
  /// A home's `TopBar` over this scroll view, on `background`: it slides away while scrolling down and comes back while
  /// scrolling up or at the top. A band of `background` stays under the status bar.
  func areaBar(background: Color, @ViewBuilder _ bar: () -> some View) -> some View {
    modifier(AreaBar(background: background, bar: bar()))
  }
}

private struct AreaBar<Bar: View>: ViewModifier {
  let background: Color
  let bar: Bar
  @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var height: CGFloat = 0
  @State private var hidden = false
  /// Where the current run of scrolling turned, for a 24-point dead band either way.
  @State private var turn: CGFloat = 0

  func body(content: Content) -> some View {
    // VoiceOver keeps the header, which it reaches by order, not by scrolling back.
    let shown = !hidden || voiceOver
    Group {
      // ponytail: iOS 17 can't follow the scroll, so its bar stays; drop this branch when the app needs iOS 18.
      if #available(iOS 18.0, *) {
        content.onScrollGeometryChange(for: CGFloat.self, of: Self.offset) { _, offset in follow(offset) }
      } else {
        content
      }
    }
    .contentMargins(.top, height, for: .scrollContent)
    .overlay(alignment: .top) {
      // The background reaches up under the status bar; moved up by the bar's height, it covers just the status bar.
      bar
        .opacity(shown ? 1 : 0)
        .background(background.ignoresSafeArea(edges: .top))
        .onGeometryChange(for: CGFloat.self, of: \.size.height) { height = $0 }
        .offset(y: shown ? 0 : -height)
        .allowsHitTesting(shown)
        .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: shown)
    }
  }

  /// The offset from the top, held inside the scrollable range so a bounce at either end isn't read as a turn.
  @available(iOS 18.0, *)
  private static func offset(_ geometry: ScrollGeometry) -> CGFloat {
    let insets = geometry.contentInsets.top + geometry.contentInsets.bottom
    return min(max(geometry.contentOffset.y + geometry.contentInsets.top, 0), max(geometry.contentSize.height + insets - geometry.containerSize.height, 0))
  }

  private func follow(_ offset: CGFloat) {
    if offset <= 0 {
      hidden = false
      turn = 0
    } else if hidden {
      turn = max(turn, offset)
      if turn - offset > 24 {
        hidden = false
        turn = offset
      }
    } else {
      turn = min(turn, offset)
      if offset - turn > 24 {
        hidden = true
        turn = offset
      }
    }
  }
}

/// Assistant · Chats · Work · Settings in the bar at the bottom of a home, folded into one button that shows the area's icon. A
/// tap unfolds them into a menu with their names, the selected one checked; picking one, or a tap on the page, folds them again.
/// Only a tap changes the area, so a sideways swipe on a home is only ever its own tabs'.
struct AreaDock: View {
  @Environment(Shell.self) private var shell
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Chats.self) private var chats
  @Environment(\.isShownTab) private var shown
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let area: Area

  private static let areas: [(area: Area, title: LocalizedStringKey, name: String, icon: String)] = [
    (.assistant, "Assistant", String(localized: "Assistant"), "sparkles"), (.chats, "Chats", String(localized: "Chats"), "messages-square"),
    (.work, "Work", String(localized: "Work"), "briefcase"), (.settings, "Settings", String(localized: "Settings"), "settings"),
  ]

  private var areas: [(area: Area, title: LocalizedStringKey, name: String, icon: String)] {
    chats.isIncluded ? Self.areas : Self.areas.filter { $0.area != .chats }
  }

  /// A task runs on a Mac, or a request is on its way to one: the Assistant's icon carries a dot, on every area.
  private var busy: Bool {
    store.tasks.contains { $0.status == .running } || !store.isPreview && RequestsPage.waiting(sync) > 0
  }

  var body: some View {
    Group {
      if shell.areasOpen {
        unfolded.transition(reduceMotion ? .identity : .opacity.combined(with: .scale(scale: 0.6, anchor: .bottomLeading)))
      } else {
        folded.transition(reduceMotion ? .identity : .opacity)
      }
    }
    // Each area kept alive behind the one showing has its own copy, which must not answer for it.
    .accessibilityHidden(!shown)
  }

  /// One button with this area's icon; the dot shows on it from any area.
  private var folded: some View {
    let here = Self.areas.first { $0.area == area } ?? Self.areas[0]
    let waiting = chats.state.waiting
    return Button { fold(false) } label: {
      DesignIcon(here.icon, size: 20).overlay(alignment: .topTrailing) { dot(on: Slate.secondary, shown: busy && waiting == 0) }
    }
    .buttonStyle(SlateButtonStyle(kind: .secondary, icon: true))
    .accessibilityLabel("Areas")
    .accessibilityValue([here.name, busy ? String(localized: "something is running") : nil, waiting > 0 ? UnreadCount.spoken(waiting) : nil].compactMap(\.self).joined(separator: ", "))
    .accessibilityHint(chats.isIncluded ? Text("Shows Assistant, Chats, Work and Settings") : Text("Shows Assistant, Work and Settings"))
    .accessibilityIdentifier(shown ? "areas" : "")
    // VoiceOver switches straight from the button, with no need to unfold it first.
    .accessibilityActions {
      ForEach(areas, id: \.area) { entry in
        Button(entry.title) { shell.select(entry.area) }
      }
    }
    // The button's value says it. It stays small, so large text doesn't put it over the icon.
    .overlay(alignment: .topTrailing) { UnreadCount(waiting).dynamicTypeSize(...DynamicTypeSize.xLarge).offset(x: 4, y: -4).allowsHitTesting(false).accessibilityHidden(true) }
  }

  private var unfolded: some View {
    VStack(spacing: 0) {
      ForEach(areas, id: \.area) { entry in
        tab(entry.area, entry.title, icon: entry.icon)
      }
    }
    .accessibilityElement(children: .contain)
    .accessibilityLabel("Areas")
    .accessibilityIdentifier(shown ? "tabBar" : "")
  }

  private func tab(_ tab: Area, _ title: LocalizedStringKey, icon: String) -> some View {
    let selected = tab == area
    return Button {
      // The area showing only folds the menu again; another one replaces the whole screen, fold and all.
      if selected {
        fold(true)
      }
      shell.select(tab)
    } label: {
      HStack(spacing: 12) {
        DesignIcon(icon, size: 16).overlay(alignment: .topTrailing) { dot(on: Slate.popover, shown: tab == .assistant && busy) }
        Text(title).frame(maxWidth: .infinity, alignment: .leading)
        if tab == .chats {
          UnreadCount(chats.state.waiting)
        }
        if selected {
          DesignIcon("check", size: 16)
        }
      }
      .slateText(selected ? .ui : .muted).foregroundStyle(Slate.foreground)
      .padding(.horizontal, 12).frame(minHeight: 44).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel(title)
    .accessibilityValue(tab == .assistant && busy ? String(localized: "Something is running") : tab == .chats && chats.state.waiting > 0 ? UnreadCount.spoken(chats.state.waiting) : "")
    .accessibilityAddTraits(selected ? [.isSelected, .isButton] : .isButton)
    .accessibilityIdentifier(shown ? "tab-\(tab.rawValue)" : "")
  }

  @ViewBuilder private func dot(on ground: Color, shown: Bool) -> some View {
    if shown {
      Circle().fill(Slate.info).frame(width: 8, height: 8)
        .overlay { Circle().stroke(ground, lineWidth: 2) }
        .offset(x: 4, y: -3)
    }
  }

  private func fold(_ folded: Bool) {
    withAnimation(reduceMotion ? nil : .easeOut(duration: 0.2)) { shell.areasOpen = !folded }
  }
}

extension View {
  /// A tap on a home's page folds the areas again.
  func foldsAreas(_ shell: Shell) -> some View {
    simultaneousGesture(TapGesture().onEnded {
      if shell.areasOpen {
        withAnimation(.easeOut(duration: 0.2)) { shell.areasOpen = false }
      }
    })
  }
}

/// The dock of a home with no composer: the areas at the left, folded or not, where the composer's bar has them, and the home's own
/// button at the right. It leaves while the keyboard shows.
struct AreaDockBar<Action: View>: View {
  @Environment(Shell.self) private var shell
  let area: Area
  /// The page behind it, which its gradient fades into.
  var backdrop = Slate.background
  @ViewBuilder var action: Action

  var body: some View {
    if !shell.keyboardVisible {
      HStack(alignment: .bottom, spacing: 8) {
        AreaDock(area: area).slateBar().frame(maxWidth: .infinity, alignment: .leading)
        action
      }
      // 28 points above the screen's edge, as Home's composer sits.
      .padding(.horizontal, 12).padding(.top, 16).padding(.bottom, 28 - Composer.homeIndicator)
      .background(LinearGradient(stops: [.init(color: backdrop, location: 0.6), .init(color: backdrop.opacity(0), location: 1)], startPoint: .bottom, endPoint: .top))
    }
  }
}
