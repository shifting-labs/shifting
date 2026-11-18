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

enum Area: String, CaseIterable, Hashable {
  case assistant, work, settings
}

extension EnvironmentValues {
  /// False inside a tab kept alive behind the one showing: it polls nothing and claims nothing until shown again.
  @Entry var isShownTab = true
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

/// Which area is showing, the drawer, and whether the floating tab bar has room.
@MainActor @Observable
final class Shell {
  var area = Area.assistant
  var drawerOpen = false
  var keyboardVisible = false
  /// The id of the inline field being typed in, which its screen scrolls fully above the keyboard.
  var editingField: String?
  /// The chat on screen, which the drawer highlights.
  var openChat: ChatRoute?
  var assistantPath = NavigationPath()
  var workPath = NavigationPath()
  var settingsPath = NavigationPath()
  /// Pull requests opened from a task's card, by `scopedID`, with that task's id: the page names it on its back button and
  /// returns to it rather than opening it again.
  var pullRequestOrigins: [String: String] = [:]
  /// The Assistant composer's "@" shortcuts panel, which its @ button opens; a pick, the button again or a tap elsewhere closes it.
  var shortcutsOpen = false
  /// A home section or card to scroll to, such as `section-decision` or `decision-‹id›`; the home clears it once there.
  var jump: String?
  /// Detail screens with their own bottom bar, such as a pull request's actions.
  private(set) var barOwners = 0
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

  /// A task, pull request or issue page on top of the screen showing: Assistant and Work each keep them in their own stack,
  /// so Back returns to where they were opened; Settings hands them to Work.
  func show(_ route: some Hashable) {
    drawerOpen = false
    switch area {
    case .assistant: assistantPath.append(route)
    case .work: workPath.append(route)
    case .settings:
      area = .work
      workPath = NavigationPath([route])
    }
  }

  /// A tapped alert: the Assistant home at its question's card, or at Results or Running for a result or a stopped task.
  func open(alert: String) {
    area = .assistant
    drawerOpen = false
    assistantPath = NavigationPath()
    jump = alert.hasPrefix("result-") ? "section-results" : alert.hasPrefix("stopped-") ? "section-running" : "decision-\(alert.lowercased())"
  }

  var showsTabBar: Bool {
    !keyboardVisible && !drawerOpen && barOwners == 0
  }

  func select(_ next: Area) {
    if next == area {
      switch next {
      case .assistant: assistantPath = NavigationPath()
      case .work: workPath = NavigationPath()
      case .settings: settingsPath = NavigationPath()
      }
    }
    area = next
    drawerOpen = false
  }

  func claimBar() {
    barOwners += 1
  }

  func releaseBar() {
    barOwners = max(0, barOwners - 1)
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

/// Issues or Tasks from the Work home.
enum WorkListRoute: Hashable {
  case issues, tasks
}

/// A task on one Mac.
struct TaskRoute: Hashable {
  let macID: UUID
  let taskID: String
  /// The pull request page it was opened from, which its back button names and its pull request card returns to.
  var fromPullRequest: Int?
}

/// A conversation on one Mac: an existing one, or a new one its first message starts.
struct ChatRoute: Hashable, Identifiable {
  let macID: UUID
  let conversationID: String
  var id: String {
    "\(macID.uuidString)/\(conversationID)"
  }
}

extension View {
  /// For a screen with its own bottom bar: the floating tab bar steps aside while it shows.
  func hidesTabBar() -> some View {
    modifier(HidesTabBar())
  }
}

private struct HidesTabBar: ViewModifier {
  @Environment(Shell.self) private var shell
  @Environment(\.isShownTab) private var shown
  @State private var claimed = false

  /// A screen in a hidden tab gives the bar back, so the tab showing can have it.
  func body(content: Content) -> some View {
    content
      .onAppear { claim(shown) }
      .onDisappear { claim(false) }
      .onChange(of: shown) { _, now in claim(now) }
  }

  private func claim(_ wanted: Bool) {
    guard wanted != claimed else { return }
    claimed = wanted
    if wanted {
      shell.claimBar()
    } else {
      shell.releaseBar()
    }
  }
}

/// The floating capsule: Assistant · Work · Settings, with the pending decisions on Assistant.
struct FloatingTabBar: View {
  @Environment(Shell.self) private var shell
  @Environment(AppStore.self) private var store

  /// Counted here, so a new decision redraws only the bar.
  private var decisions: Int {
    let now = Date.now
    return store.attentionNow.values.reduce(0) { $0 + $1.count { Feed.isPending($0, now: now) } }
  }

  var body: some View {
    HStack(spacing: 0) {
      tab(.assistant, "Assistant", "message-circle")
      tab(.work, "Work", "layers")
      tab(.settings, "Settings", "settings")
    }
    .padding(4)
    .frame(height: 62)
    .glass(in: Capsule())
    .padding(.horizontal, 16)
    .accessibilityElement(children: .contain)
    .accessibilityIdentifier("tabBar")
  }

  private func tab(_ area: Area, _ title: String, _ icon: String) -> some View {
    let selected = shell.area == area
    return Button { shell.select(area) } label: {
      VStack(spacing: 2) {
        DesignIcon(icon, size: 22)
        Text(title).font(.system(size: 11, weight: .semibold)).lineLimit(1)
      }
      .foregroundStyle(selected ? BQ.brandText : BQ.fg)
      .frame(maxWidth: .infinity, maxHeight: .infinity)
      .background(selected ? BQ.pill : .clear, in: RoundedRectangle(cornerRadius: 27))
      .overlay(alignment: .top) {
        if area == .assistant, decisions > 0 {
          Text(String(decisions)).font(.system(size: 11, weight: .bold)).foregroundStyle(BQ.warn)
            .padding(.horizontal, 5).frame(minWidth: 18, minHeight: 18).background(BQ.warnTint, in: Capsule())
            .offset(x: 16, y: 5)
        }
      }
      .contentShape(RoundedRectangle(cornerRadius: 27))
    }
    .buttonStyle(.plain)
    .accessibilityLabel(area == .assistant && decisions > 0 ? String(localized: "\(title), \(decisions) decisions") : title)
    .accessibilityAddTraits(selected ? .isSelected : [])
    .accessibilityIdentifier("tab-\(area.rawValue)")
  }
}
