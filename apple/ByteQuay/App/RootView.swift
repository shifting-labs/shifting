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

/// The app: Assistant, Work and Settings under a floating tab bar, with the drawer and every overlay above them.
struct RootView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.scenePhase) private var scenePhase
  @State private var shell = Shell()
  @State private var overlays = Overlays()
  @State private var talk = Talk()
  /// Tabs opened so far; one is built on its first visit and kept from then on.
  @State private var visited: Set<Area> = []
  var background: CompanionBackgroundRefresh?
  var asksForAlerts = false

  var body: some View {
    @Bindable var shell = shell
    OverlayHost {
      ZStack(alignment: .bottom) {
        // Each tab stays alive once visited, so coming back is instant; a hidden one pauses its polling (see `isShownTab`).
        ZStack {
          tab(.assistant) {
            NavigationStack(path: $shell.assistantPath) {
              AssistantHome().inTab().navigationDestination(for: ChatRoute.self) { ConversationView(route: $0).inTab() }
                .modifier(DetailPages())
            }
          }
          tab(.work) {
            NavigationStack(path: $shell.workPath) {
              WorkHome().inTab()
                .navigationDestination(for: PullRequestListRoute.self) { PullRequestList(route: $0).inTab() }
                .navigationDestination(for: WorkListRoute.self) { list in
                  switch list {
                  case .issues: IssueList().inTab()
                  case .tasks: TaskList().inTab()
                  }
                }
                .modifier(DetailPages())
            }
          }
          tab(.settings) {
            NavigationStack(path: $shell.settingsPath) {
              SettingsHome().inTab().navigationDestination(for: SettingsRoute.self) { SettingsHome.page($0).inTab() }
            }
          }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        if shell.showsTabBar {
          FloatingTabBar()
            .padding(.bottom, 24)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
            .ignoresSafeArea(.container, edges: .bottom)
            .transition(.move(edge: .bottom).combined(with: .opacity))
        }
        if shell.drawerOpen {
          ChatsDrawer().transition(.identity)
        }
      }
      .animation(.easeOut(duration: 0.14), value: shell.showsTabBar)
      .background(BQ.page)
    }
    .environment(shell)
    .environment(overlays)
    .environment(talk)
    // A tapped link to a pull request in a repository a Mac knows opens on this iPhone; any other link opens in the browser.
    .environment(\.openURL, OpenURLAction { url in
      guard let pull = pullRequest(at: url) else { return .systemAction }
      shell.open(pullRequest: pull)
      return .handled
    })
    .id("\(store.isPreview)-\(sync.navigationID)")
    // Sample data, an account change or a removed Mac starts over on the Assistant home; no route outlives its Mac.
    .onChange(of: "\(store.isPreview)-\(sync.navigationID)") {
      self.shell = Shell()
      overlays = Overlays()
      talk.end()
    }
    .background(TapOutsideEndsEditing())
    .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in shell.keyboardVisible = true }
    .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in shell.keyboardVisible = false }
    .onChange(of: sync.hosting.accounts, initial: true) { _, accounts in
      store.phoneAccounts = Set(accounts.map(\.id))
    }
    .onChange(of: store.openAlert, initial: true) { _, alert in
      if let alert {
        shell.open(alert: alert)
        store.openAlert = nil
      }
    }
    #if DEBUG
    .onAppear { UIScreenState.apply(to: shell, talk: talk) }
    #endif
    .task(id: scenePhase == .active && !store.isPreview) {
      guard scenePhase == .active, !store.isPreview else { return }
      while !Task.isCancelled {
        let result = await sync.refresh(store: store)
        background?.didRefresh(result)
        if asksForAlerts, !sync.paired.isEmpty {
          await DecisionAlertPermission.askIfNeeded()
        }
        // Pushes bring changes; this fallback covers a missed push.
        do { try await Task.sleep(for: .seconds(60)) } catch { return }
      }
    }
  }

  /// The pull request a link points to, when one of the Macs' repositories is on that host: the row already listed, else one
  /// the page fills in as it reads the host.
  private func pullRequest(at url: URL) -> PullRequestSummary? {
    guard let link = Self.pullRequestLink(url) else { return nil }
    let matches = store.repositories.filter {
      let host = $0.serverHost.isEmpty ? ($0.provider == "GITLAB" ? "gitlab.com" : "github.com") : $0.serverHost
      return host.caseInsensitiveCompare(link.host) == .orderedSame && $0.name.caseInsensitiveCompare(link.repository) == .orderedSame
    }
    guard let repository = matches.first(where: store.canRead) ?? matches.first else { return nil }
    if let listed = store.pullRequests.first(where: { $0.macID == repository.macID && $0.workspaceID == repository.id && $0.number == link.number }) {
      return listed
    }
    var account: Int64?
    if case let .catalog(catalog) = sync.reads.state(.catalog, macID: repository.macID).data {
      account = catalog.workspaces.first { $0.id == repository.id }?.hostingAccountID
    }
    return PullRequestSummary(id: String(link.number), macID: repository.macID, workspaceID: repository.id, repository: repository.name,
                              hostingAccountID: account.map(String.init) ?? "", provider: repository.provider, serverHost: repository.serverHost,
                              number: link.number, title: "", author: "", reviewRequester: nil, requestedReviewers: [], reviewRequested: false, isMine: false,
                              isWatched: true, state: .unknown, summary: "", checksSummary: "", headSHA: "", updatedAt: .now)
  }

  /// A GitHub pull request (`/owner/name/pull/12`, with any tab after it) or a GitLab merge request
  /// (`/group/name/-/merge_requests/12`).
  static func pullRequestLink(_ url: URL) -> (host: String, repository: String, number: Int)? {
    guard ["http", "https"].contains(url.scheme?.lowercased()), let host = url.host()?.lowercased() else { return nil }
    let parts = url.pathComponents.filter { $0 != "/" }
    if parts.count >= 4, parts[2] == "pull", let number = Int(parts[3]), number > 0 {
      return (host.hasPrefix("www.") ? String(host.dropFirst(4)) : host, "\(parts[0])/\(parts[1])", number)
    }
    if let dash = parts.firstIndex(of: "-"), dash >= 2, parts.count > dash + 2, parts[dash + 1] == "merge_requests", let number = Int(parts[dash + 2]), number > 0 {
      return (host, parts[..<dash].joined(separator: "/"), number)
    }
    return nil
  }

  /// A tab, built on its first visit and kept, hidden and paused while another one shows.
  @ViewBuilder private func tab(_ area: Area, @ViewBuilder content: () -> some View) -> some View {
    let shown = shell.area == area
    if shown || visited.contains(area) {
      content()
        .opacity(shown ? 1 : 0)
        .allowsHitTesting(shown)
        .accessibilityHidden(!shown)
        .environment(\.isShownTab, shown)
        .onAppear { visited.insert(area) }
    }
  }
}

/// The task, pull request and issue pages either tab can open, so Back returns to where they were opened from.
private struct DetailPages: ViewModifier {
  @Environment(AppStore.self) private var store

  func body(content: Content) -> some View {
    content
      .navigationDestination(for: TaskRoute.self) { TaskScreen(route: $0).inTab() }
      .navigationDestination(for: PullRequestSummary.self) { pull in
        PullRequestScreen(request: pull).onAppear { store.rememberOpenedPullRequest(pull) }.inTab()
      }
      .navigationDestination(for: PatchRoute.self) { PatchView(route: $0).inTab() }
      .navigationDestination(for: IssueRoute.self) { IssueScreen(route: $0).inTab() }
      .navigationDestination(for: HostIssueRoute.self) { HostIssueScreen(route: $0).inTab() }
  }
}

/// The design hides the system bar on every screen; this keeps the edge swipe that goes back.
extension UINavigationController: @retroactive UIGestureRecognizerDelegate {
  override open func viewDidLoad() {
    super.viewDidLoad()
    interactivePopGestureRecognizer?.delegate = self
  }

  public func gestureRecognizerShouldBegin(_: UIGestureRecognizer) -> Bool {
    viewControllers.count > 1
  }
}

#if DEBUG
  /// `--ui-screen <name>` opens one state for screenshots: drawer, chat, or a Work or Settings area.
  enum UIScreenState {
    static var requested: String? {
      let arguments = ProcessInfo.processInfo.arguments
      return arguments.firstIndex(of: "--ui-screen").flatMap { arguments.indices.contains($0 + 1) ? arguments[$0 + 1] : nil }
    }

    @MainActor static func apply(to shell: Shell, talk: Talk) {
      let arguments = ProcessInfo.processInfo.arguments
      if let index = arguments.firstIndex(of: "--ui-talk"), arguments.indices.contains(index + 1) {
        talk.preview(ChatRoute(macID: SampleData.studio, conversationID: SampleData.id(101)).id, arguments[index + 1])
      }
      switch requested {
      case "drawer": shell.drawerOpen = true
      case "chat": shell.assistantPath.append(ChatRoute(macID: SampleData.studio, conversationID: SampleData.id(101)))
      case "work": shell.area = .work
      case let screen? where screen.hasPrefix("alert-"):
        // alert-‹id›: a tapped alert, as the notification would open it.
        shell.open(alert: String(screen.dropFirst("alert-".count)))
      case let screen? where screen.hasPrefix("pr-") || screen == "patch":
        // pr-142, pr-checks, pr-files, patch: the design's pull request states on sample data.
        shell.area = .work
        let number = Int(screen.dropFirst(3)) ?? 142
        guard let pull = SampleData.pullRequests(now: .now).first(where: { $0.number == number }) else { break }
        PullRequestScreen.firstTab = screen == "pr-checks" ? .checks : screen == "pr-files" ? .files : .conversation
        var path = NavigationPath([PullRequestListRoute()])
        path.append(pull)
        if screen == "patch" {
          path.append(PatchRoute(pullRequest: pull, head: pull.headSHA, path: "src/tax/rates.ts", additions: 12, deletions: 7))
        }
        shell.workPath = path
      case "issues", "issue", "tasks", "task", "task-needs", "task-result":
        shell.area = .work
        var path = NavigationPath()
        path.append(requested?.hasPrefix("issue") == true ? WorkListRoute.issues : WorkListRoute.tasks)
        switch requested {
        case "issue": path.append(IssueRoute(macID: SampleData.studio, workspaceID: "app", id: "item-160"))
        case "task": path.append(TaskRoute(macID: SampleData.studio, taskID: SampleData.id(1)))
        case "task-needs": path.append(TaskRoute(macID: SampleData.travel, taskID: SampleData.id(2)))
        case "task-result": path.append(TaskRoute(macID: SampleData.travel, taskID: SampleData.id(4)))
        default: break
        }
        shell.workPath = path
      case "prs", "prs-yours", "prs-recent", "prs-circle":
        shell.area = .work
        let list: PRSection = switch requested {
        case "prs-yours": .yours
        case "prs-recent": .recent
        case "prs-circle": .watched
        default: .reviewRequested
        }
        let circle = requested == "prs-circle" ? SampleData.circles.first?.scopedID : nil
        shell.workPath = NavigationPath([PullRequestListRoute(list: list, circle: circle)])
      case "settings": shell.area = .settings
      case "mac", "pair", "notifications", "recent", "icloud", "requests", "account", "voice":
        shell.area = .settings
        let routes: [String: SettingsRoute] = ["mac": .mac(SampleData.studio), "pair": .pair, "notifications": .notifications, "recent": .recent,
                                               "icloud": .icloud, "requests": .requests, "account": .account(.gitlab), "voice": .voice]
        shell.settingsPath = NavigationPath([routes[requested ?? ""] ?? .pair])
      case let section? where section.hasPrefix("section-"): shell.jump = section
      default: break
      }
    }
  }
#endif

/// A tap anywhere outside a text field hides the keyboard, without taking the tap from the button or card it lands on.
private struct TapOutsideEndsEditing: UIViewRepresentable {
  func makeUIView(context _: Context) -> UIView {
    Installer()
  }

  func updateUIView(_: UIView, context _: Context) {}

  private final class Installer: UIView, UIGestureRecognizerDelegate {
    private let tap = UITapGestureRecognizer()

    override func didMoveToWindow() {
      super.didMoveToWindow()
      guard let window, tap.view !== window else { return }
      tap.addTarget(self, action: #selector(tapped(_:)))
      tap.cancelsTouchesInView = false
      tap.delegate = self
      window.addGestureRecognizer(tap)
    }

    @objc private func tapped(_ tap: UITapGestureRecognizer) {
      tap.view?.endEditing(true)
    }

    func gestureRecognizer(_: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
      var view = touch.view
      while let current = view {
        if current is UITextView || current is UITextField {
          return false
        }
        view = current.superview
      }
      return true
    }

    func gestureRecognizer(_: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith _: UIGestureRecognizer) -> Bool {
      true
    }
  }
}
