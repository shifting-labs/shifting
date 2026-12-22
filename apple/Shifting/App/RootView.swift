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
import ShiftingSync
import SwiftUI
import UIKit

/// The app: Assistant, Chats, Work and Settings, each with the areas as tabs in its header, and the drawer and every overlay above them.
struct RootView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Chats.self) private var chats
  @Environment(\.scenePhase) private var scenePhase
  @State private var shell: Shell
  @State private var overlays = Overlays()
  @State private var talk = Talk()
  @State private var memory = HomeMemory()
  @State private var activities = TaskActivities()
  /// Tabs opened so far; one is built on its first visit and kept from then on.
  @State private var visited: Set<Area> = []
  var background: CompanionBackgroundRefresh?
  var asksForAlerts = false

  init(shell: Shell = Shell(), background: CompanionBackgroundRefresh? = nil, asksForAlerts: Bool = false) {
    _shell = State(initialValue: shell)
    self.background = background
    self.asksForAlerts = asksForAlerts
  }

  var body: some View {
    @Bindable var shell = shell
    OverlayHost {
      ZStack(alignment: .bottom) {
        // Each tab stays alive once visited, so coming back is instant; a hidden one is out of the window (see `TabKeptAside`).
        ZStack {
          tab(.assistant) {
            NavigationStack(path: $shell.assistantPath) {
              HomeRoot().inTab().navigationDestination(for: ChatRoute.self) { ConversationView(route: $0).inTab() }
                .modifier(DetailPages())
            }
          }
          tab(.chats) {
            NavigationStack(path: $shell.chatsPath) {
              ChatsHome().inTab().modifier(DetailPages())
            }
          }
          tab(.work) {
            NavigationStack(path: $shell.workPath) {
              WorkHome().inTab()
                .navigationDestination(for: PullRequestListRoute.self) { PullRequestList(route: $0).inTab() }
                .navigationDestination(for: RepositoryRoute.self) { RepositoryPage(route: $0).inTab() }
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
        if shell.drawerOpen {
          ChatsDrawer().transition(.identity)
        }
      }
      .background(Slate.background)
    }
    .modifier(ApprovalSheets())
    .modifier(AsksFlow())
    .environment(shell)
    .environment(overlays)
    .environment(talk)
    .environment(memory)
    .environment(activities)
    // A tapped link to a pull request or issue opens on this iPhone, on the tab it names, when a Mac lists its repository or this
    // iPhone is signed in to its host; any other link leaves the app. "Open in browser" goes through `Shell.openOutside` instead.
    .environment(\.openURL, OpenURLAction { url in
      let macs = store.isPreview ? store.macs.map(\.id) : sync.paired.map(\.id).filter { sync.activeGrant($0) != nil }
      switch Feed(store: store, sync: sync).page(for: url, on: macs.first { $0 == store.selectedMacID } ?? macs.first) {
      case let (.pullRequest(pull), tab?)?: shell.show(PullRequestTabRoute(pullRequest: pull, tab: tab))
      case let (.pullRequest(pull), nil)?: shell.open(pullRequest: pull)
      case let (.issue(route), _)?: shell.show(route)
      default: return .systemAction
      }
      return .handled
    })
    .id("\(store.isPreview)-\(sync.navigationID)")
    // Sample data, an account change or a removed Mac starts over on the Assistant home; no route outlives its Mac.
    .onChange(of: "\(store.isPreview)-\(sync.navigationID)") {
      self.shell = Shell()
      overlays = Overlays()
      memory = HomeMemory()
      talk.end()
      watchLeaving()
    }
    .onAppear { watchLeaving() }
    .background(TapOutsideEndsEditing())
    .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in shell.keyboardVisible = true }
    .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in shell.keyboardVisible = false }
    // In server mode the Cloud host reads every repository with its own sign-in, so none waits on one here.
    .onChange(of: sync.usesServer ? nil : Set(sync.hosting.accounts.map(\.id)), initial: true) { _, accounts in
      store.phoneAccounts = accounts
    }
    .onChange(of: store.deletedTasks) { _, deleted in memory.forgetWords(tasks: deleted, macs: nil) }
    .onChange(of: Set(sync.paired.filter { $0.grant.status == .active }.map(\.id))) { _, macs in
      if !store.isPreview {
        memory.forgetWords(tasks: [], macs: macs)
      }
    }
    .modifier(FollowsTasks(activities: activities, shell: shell))
    .modifier(OpensChats(shell: shell, overlays: overlays))
    .onChange(of: store.openAlert, initial: true) { _, alert in
      if let alert {
        shell.open(alert: alert)
        store.openAlert = nil
      }
    }
    #if DEBUG
    .onAppear {
      UIScreenState.apply(to: shell, talk: talk, chats: chats)
      HomeFixture.apply(memory: memory, store: store, shell: shell)
      TalkFixture.apply(store: store, sync: sync, shell: shell, memory: memory)
      WiFiLinkFixture.apply(store: store)
      TaskActivities.fixture(store: store)
    }
    #endif
    // Leaving the app while an action holds sends it at once: the user meant it. Here rather than on Home, which doesn't see the
    // app leave while another tab shows.
    .onChange(of: scenePhase) { _, phase in
      if phase != .active {
        HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory).releaseAll()
        // The link is for the open app only. It closes here, not when the visit's refresh loop ends: a refresh can outlast
        // the app's stay in the background and end during the next visit.
        sync.link.leave()
        sync.server.stop()
        background?.leave()
        Task { await sync.endSession() }
      }
    }
    .task(id: scenePhase == .active && !store.isPreview) {
      guard scenePhase == .active, !store.isPreview else { return }
      sync.link.opening()
      while !Task.isCancelled {
        // First, so a Mac off the link saves fresh status for the refresh to find.
        await sync.markSession()
        let result = await sync.refresh(store: store)
        background?.didRefresh(result)
        // A refresh that ended after its visit leaves the link to the next one.
        guard !Task.isCancelled else { return }
        await sync.startLink(store: store)
        if asksForAlerts, !sync.paired.isEmpty {
          await DecisionAlertPermission.askIfNeeded()
        }
        // Pushes bring changes; this fallback covers a missed push. While every Mac is on the link, which brings their changes,
        // it runs every 5 minutes instead, and sooner once a link drops or something fails.
        let refreshed = ContinuousClock.now
        do {
          repeat {
            try await Task.sleep(for: .seconds(60))
          } while sync.refreshesLessOften && ContinuousClock.now - refreshed < .seconds(300)
        } catch { break }
      }
    }
    // The link starts once the account checks out, beside the rest of that refresh, whose iCloud legs take many seconds at
    // launch; so Home's first read can already go by the link.
    .task(id: scenePhase == .active && !store.isPreview && sync.accountVerified) {
      guard scenePhase == .active, !store.isPreview, sync.accountVerified else { return }
      await sync.startLink(store: store)
    }
  }

  /// What is said where the user then leaves doesn't send itself.
  private func watchLeaving() {
    overlays.closed = { [talk] in talk.left(.sheet) }
    shell.left = { [talk] in talk.left(.page) }
  }

  /// A tab, built on its first visit and kept, out of the window while another one shows.
  @ViewBuilder private func tab(_ area: Area, @ViewBuilder content: () -> some View) -> some View {
    let shown = shell.area == area
    if shown || visited.contains(area) {
      TabKeptAside(shown: shown, phase: scenePhase, content: content())
        .ignoresSafeArea()
        .allowsHitTesting(shown)
        .environment(\.isShownTab, shown)
        .environment(\.tabReturns, shell.returns[area] ?? 0)
        .onAppear { visited.insert(area) }
    }
  }
}

/// A tab in its own hosting controller, taken out of the window while another tab shows. In the window, a hidden tab ran its views
/// and laid them out again with every change it draws, such as each page of a pull request list arriving on Work redrawing the
/// hidden Assistant home; out of it, nothing runs until the tab shows again, when it catches up once. Its views see it disappear
/// and appear again, as tabs do in UIKit; `onOpen` tells that return apart from an opening.
private struct TabKeptAside<Content: View>: UIViewControllerRepresentable {
  let shown: Bool
  /// Given rather than taken from the copied environment: iOS doesn't update a tab when only the scene phase changes, so a tab
  /// made at launch, while the app is inactive, would stay inactive and its views would never read.
  let phase: ScenePhase
  let content: Content

  func makeUIViewController(context: Context) -> TabHolder {
    TabHolder(host: UIHostingController(rootView: hosted(context)))
  }

  func updateUIViewController(_ holder: TabHolder, context: Context) {
    // A hidden tab takes the environment (scene phase, colors, ...) when it shows again.
    if shown {
      holder.host.rootView = hosted(context)
    }
    holder.show(shown)
  }

  private func hosted(_ context: Context) -> AnyView {
    AnyView(content.environment(\.self, context.environment).environment(\.scenePhase, phase))
  }
}

private final class TabHolder: UIViewController {
  let host: UIHostingController<AnyView>

  init(host: UIHostingController<AnyView>) {
    self.host = host
    super.init(nibName: nil, bundle: nil)
    host.view.backgroundColor = .clear
  }

  @available(*, unavailable)
  required init?(coder _: NSCoder) {
    fatalError("init(coder:) has not been implemented")
  }

  func show(_ shown: Bool) {
    view.isHidden = !shown
    if shown, host.parent == nil {
      addChild(host)
      host.view.frame = view.bounds
      host.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
      view.addSubview(host.view)
      host.didMove(toParent: self)
    } else if !shown, host.parent != nil {
      host.willMove(toParent: nil)
      host.view.removeFromSuperview()
      host.removeFromParent()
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
      .navigationDestination(for: PullRequestTabRoute.self) { route in
        PullRequestScreen(request: route.pullRequest, tab: route.tab, finding: route.finding).onAppear { store.rememberOpenedPullRequest(route.pullRequest) }.inTab()
      }
      .navigationDestination(for: PatchRoute.self) { PatchView(route: $0).inTab() }
      .navigationDestination(for: TurnFileRoute.self) { TurnFilePage(route: $0).inTab() }
      .navigationDestination(for: IssueRoute.self) { IssueScreen(route: $0).inTab() }
      .navigationDestination(for: HostIssueRoute.self) { HostIssueScreen(route: $0).inTab() }
      .navigationDestination(for: ChatsRoute.self) { ChatsHome.page($0).inTab() }
      // The Connection sheet's Macs and a pull request's Sign in open a Settings page on top, so Back returns to them.
      .navigationDestination(for: SettingsRoute.self) { SettingsHome.page($0).inTab() }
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

    @MainActor static func apply(to shell: Shell, talk: Talk, chats: Chats) {
      let arguments = ProcessInfo.processInfo.arguments
      if let index = arguments.firstIndex(of: "--ui-talk"), arguments.indices.contains(index + 1) {
        talk.preview(ChatRoute(macID: SampleData.studio, conversationID: SampleData.id(101)).id, arguments[index + 1])
      }
      switch requested {
      case "drawer": shell.drawerOpen = true
      case "chats": shell.area = .chats
      case let screen? where screen.hasPrefix("chats-"): ChatSample.open(screen, in: shell, chats)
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
      case "issues", "issue", "tasks", "task", "task-needs", "task-result", "task-pr", "task-from-pr":
        shell.area = .work
        var path = NavigationPath()
        path.append(requested?.hasPrefix("issue") == true ? WorkListRoute.issues : WorkListRoute.tasks)
        switch requested {
        case "issue": path.append(IssueRoute(macID: SampleData.studio, workspaceID: "app", id: "item-160"))
        case "task": path.append(TaskRoute(macID: SampleData.studio, taskID: SampleData.id(1)))
        case "task-needs": path.append(TaskRoute(macID: SampleData.travel, taskID: SampleData.id(2)))
        case "task-result": path.append(TaskRoute(macID: SampleData.travel, taskID: SampleData.id(4)))
        case "task-pr": path.append(TaskRoute(macID: SampleData.travel, taskID: SampleData.id(6)))
        case "task-from-pr": path.append(TaskRoute(macID: SampleData.studio, taskID: SampleData.id(1), fromPullRequest: 147))
        default: break
        }
        shell.workPath = path
      case "prs", "prs-yours", "prs-recent", "prs-circle":
        shell.area = .work
        let list: PRSection = switch requested {
        case "prs-yours": .yours
        case "prs-recent": .recent
        case "prs-circle": .all
        default: .reviewRequested
        }
        let circle = requested == "prs-circle" ? SampleData.circles.first?.scopedID : nil
        shell.workPath = NavigationPath([PullRequestListRoute(list: list, circle: circle)])
      case "settings": shell.area = .settings
      case "host", "host-moves", "host-add", "host-private", "host-org":
        // The Cloud host's pages, with --ui-host: its own, what moves, Add, and the risk screens of a private and an organization's repository.
        shell.area = .settings
        let host = SampleData.host
        var path = NavigationPath([SettingsRoute.mac(host)])
        switch requested {
        case "host-moves": path.append(SettingsRoute.whatMoves(host, adding: true))
        case "host-add": path.append(SettingsRoute.addRepository(host))
        case "host-private", "host-org":
          path.append(SettingsRoute.addRepository(host))
          path.append(SettingsRoute.addPrivate(host, repositoryID: requested == "host-org" ? 14 : 12))
        default: break
        }
        shell.settingsPath = path
      case "host-task":
        shell.area = .work
        var path = NavigationPath([WorkListRoute.tasks])
        path.append(TaskRoute(macID: SampleData.host, taskID: SampleData.id(91)))
        shell.workPath = path
      case "mac", "mac-travel", "pair", "notifications", "appearance", "recent", "icloud", "requests", "account", "voice", "usage":
        shell.area = .settings
        let routes: [String: SettingsRoute] = ["mac": .mac(SampleData.studio), "mac-travel": .mac(SampleData.travel), "pair": .pair, "notifications": .notifications, "appearance": .appearance,
                                               "recent": .recent, "icloud": .icloud, "requests": .requests, "account": .account(.gitlab), "voice": .voice, "usage": .usage]
        shell.settingsPath = NavigationPath([routes[requested ?? ""] ?? .pair])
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

/// Keeps the tasks' Live Activities current while the app is open, and opens the task of a tapped one.
private struct FollowsTasks: ViewModifier {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let activities: TaskActivities
  let shell: Shell

  private var inputs: TaskActivities.Inputs {
    TaskActivities.Inputs(tasks: store.tasks, paired: Set(sync.paired.map(\.id)), onServer: Set(sync.serverAddresses.keys),
                          macNames: Dictionary(store.macs.map { ($0.id, $0.name) }, uniquingKeysWith: { first, _ in first }),
                          hosts: Set(sync.paired.filter(\.grant.isHost).map(\.id)))
  }

  func body(content: Content) -> some View {
    content
      .onOpenURL { url in
        if let task = TaskLink.task(in: url) {
          shell.show(TaskRoute(macID: task.macID, taskID: task.taskID))
        }
      }
      .onChange(of: inputs, initial: true) { _, inputs in
        if !store.isPreview {
          activities.update(inputs, server: sync.server)
        }
      }
      .onChange(of: TaskActivities.sentTasks(sync.outbox.visibleEntries, now: .now)) { old, new in
        if !store.isPreview {
          new.subtracting(old).forEach(activities.sent)
        }
      }
  }
}
