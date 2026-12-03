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

/// The app's first screen, one scroll: the Up front window (Decide, Today, Finished), then the tasks at work. The areas and the
/// composer float at the bottom; the composer waits as a dashed bar while it sits in a card.
struct AssistantHome: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
  @Environment(Overlays.self) private var overlays
  @Environment(HomeMemory.self) private var memory
  @State private var destination: UUID?
  @State private var notificationsOff = false
  /// When a jump to a notification's card started waiting for its Mac to show it.
  @State private var waitingSince: Date?

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let home = feed.home(memory: memory)
    let actions = HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory)
    ScrollViewReader { scroller in
      ScrollView {
        // Not lazy: a tapped notification scrolls to a card, which a lazy stack may not have made yet; every list here is capped.
        VStack(alignment: .leading, spacing: 10) {
          notices
          if feed.isWaitingForMacs {
            LoadingCards().padding(.top, 8)
          } else if feed.macs.isEmpty {
            NoMacs()
          } else if home.firstRun, home.macs.count == 1, let mac = home.macs.first {
            FirstRun(mac: mac)
          } else if !home.loaded, !home.dimmed {
            // No Home read yet, as at a launch with none saved: nothing says there's nothing to decide until a Mac answers.
            LoadingCards().padding(.top, 8)
          } else {
            Group {
              UpFront(home: home, actions: actions)
              TasksSection(home: home, actions: actions)
            }
            .opacity(home.dimmed ? 0.55 : 1)
            .grayscale(home.dimmed ? 1 : 0)
          }
        }
        .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 16)
      }
      .scrollDismissesKeyboard(.interactively)
      .simultaneousGesture(TapGesture().onEnded { shell.shortcutsOpen = false })
      .foldsAreas(shell)
      .areaBar(background: SH.page) {
        TopBar {
          GlassButton(icon: "messages-square", label: "Chats") { shell.drawerOpen = true }
        } middle: {
          NowCapsule(home: home, actions: actions)
        } trailing: {
          MacButton(feed: feed)
        }
      }
      .safeAreaInset(edge: .bottom, spacing: 0) {
        if feed.isWaitingForMacs || feed.macs.isEmpty {
          // No Mac to ask yet, so no composer: the areas alone.
          AreaDockBar(area: .assistant) {}
        } else if memory.asking != nil {
          // Hiding the keyboard keeps the composer in its card; the bar brings it back here, and the areas with it.
          if !shell.keyboardVisible {
            DashedComposer { withAnimation(.easeOut(duration: 0.2)) { memory.asking = nil } }
          }
        } else if !shell.keyboardVisible || shell.editingField == HomeComposer.fieldID {
          HomeComposer(destination: currentDestination(feed), beside: AnyView(AreaDock(area: .assistant)))
        }
      }
      .onChange(of: shell.jump, initial: true) {
        waitingSince = nil
        land(home, with: scroller)
      }
      .onChange(of: home.cards.map(\.id)) { land(home, with: scroller) }
      .modifier(KeepsEditingFieldVisible(scroller: scroller))
    }
    .background(SH.page)
    .toolbar(.hidden, for: .navigationBar)
    .sheet(item: sheet) { ItemSheet(sheet: $0) }
    // The Home reads change any moment, so every 20 seconds; conversations and the catalog every minute.
    .modifier(ReadPolling(addresses: feed.macs.map { ReadAddress(macID: $0.id, query: .assistantHome) }, interval: .seconds(20)))
    .modifier(ReadPolling(addresses: feed.macs.flatMap { [ReadAddress(macID: $0.id, query: .conversations), ReadAddress(macID: $0.id, query: .catalog)] },
                          background: true))
    // The tab the user picked sticks until they leave Home; another area showing isn't leaving it.
    .onDisappear {
      guard shell.area == .assistant else { return }
      memory.tab = nil
      memory.headPick = nil
    }
    .task {
      let denied = await DecisionAlertPermission.isDenied()
      notificationsOff = denied && sync.isEnabled && !store.isPreview && !sync.paired.isEmpty
    }
    #if DEBUG
    .task { await HomeFixture.refresh(sync) }
    #endif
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

  private var sheet: Binding<HomeMemory.Sheet?> {
    Binding(get: { memory.sheet }, set: { memory.sheet = $0 })
  }

  private func currentDestination(_ feed: Feed) -> Binding<UUID?> {
    Binding(get: { destination.flatMap { id in feed.macs.contains { $0.id == id } ? id : nil } ?? feed.macs.first?.id }, set: { destination = $0 })
  }

  /// A tapped notification: opens Decide with its card at the head and lights it for 2 s once a Mac shows it, waiting at the top
  /// for up to a minute.
  private func land(_ home: HomeModel, with scroller: ScrollViewProxy) {
    guard let jump = shell.jump else { return }
    if let card = home.cards.first(where: { $0.card.id == jump }) {
      memory.tab = .decide
      memory.headCard = card.id
      Task { @MainActor in
        try? await Task.sleep(for: .milliseconds(60))
        withAnimation { scroller.scrollTo("upfront", anchor: .top) }
        memory.highlighted = card.id
      }
    } else if let since = waitingSince {
      guard Date.now.timeIntervalSince(since) > 60 else { return }
    } else {
      waitingSince = .now
      return
    }
    waitingSince = nil
    shell.jump = nil
  }
}

/// Where the composer was, while it sits in a card: a dashed bar that brings it back.
private struct DashedComposer: View {
  let back: () -> Void

  var body: some View {
    Button(action: back) {
      HStack(spacing: 8) {
        DesignIcon("arrow-up", size: 16)
        Text("The composer is in the card above")
      }
      .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2)
      .frame(maxWidth: .infinity, minHeight: 54)
      .background(SH.color(0xFFFFFF, 0.92, 0x1E2025, 0.92), in: Capsule())
      .overlay { Capsule().strokeBorder(SH.color(0xC4B5FD, 0x6D28D9), style: StrokeStyle(lineWidth: 1.5, dash: [5, 4])) }
      .contentShape(Capsule())
    }
    .buttonStyle(.plain)
    .padding(.horizontal, 12).padding(.top, 14).padding(.bottom, 8)
    .background(LinearGradient(stops: [.init(color: SH.page.opacity(0), location: 0), .init(color: SH.page, location: 0.4)], startPoint: .top, endPoint: .bottom))
  }
}

/// Sends a card's answers, opens what a card is about, holds every action 5 s before it leaves the phone, and plays the answers out
/// on sample data.
@MainActor
struct HomeActions {
  let store: AppStore
  let sync: CompanionSyncService
  let overlays: Overlays
  let shell: Shell
  let memory: HomeMemory
  /// Its cards sit in a conversation: an answer stays there as a receipt row.
  var inPlace = false

  // MARK: Holds

  /// Starts the 5 s hold on a card's or pick's action: its control counts down with Undo and the rest of the card dims; nothing
  /// leaves the phone until it ends. False when nothing started. `endsSwipe`: a card's own swipe chose it, which another swipe that has
  /// begun since doesn't undo.
  @discardableResult func hold(_ hold: HomeHold, endsSwipe: Bool = false) -> Bool {
    // A swipe's lift lands on whatever lies under the finger; it is never a tap there.
    guard memory.hold(hold.key)?.phase != .holding, endsSwipe || !memory.swipeMoved else { return false }
    var hold = hold
    hold.seen = listing(hold.mac)
    memory.holds.removeAll { $0.key == hold.key }
    memory.holds.append(hold)
    if memory.asking?.key == hold.key {
      memory.asking = nil
    }
    UIImpactFeedbackGenerator(style: .light).impactOccurred()
    guard !memory.frozen else { return true }
    Task { @MainActor in
      try? await Task.sleep(for: .seconds(HomeHold.holdFor))
      release(hold.key, startedAt: hold.startedAt)
    }
    return true
  }

  /// The counting control's Undo: the card is back exactly as it was, and nothing was sent.
  func undo(_ key: String) {
    memory.holds.removeAll { $0.key == key && $0.phase == .holding }
  }

  /// Every hold ends now, as the user leaves the app. Its Mac decides each, and keeps what became of it: a line saying one wasn't sent
  /// could go unread, or be lost if iOS closes the app.
  func releaseAll() {
    for hold in memory.holds where hold.phase == .holding {
      release(hold.key, startedAt: hold.startedAt, leaving: true)
    }
  }

  /// The hold's end: the action leaves the phone, and the card folds into its past-tense line for 10 s. Home checks an action against
  /// newer reads only while it shows, so one is checked again here.
  func release(_ key: String, startedAt: Date, leaving: Bool = false) {
    guard let index = memory.holds.firstIndex(where: { $0.key == key && $0.phase == .holding && $0.startedAt == startedAt }),
          leaving || !stop(memory.holds[index]) else { return }
    let hold = memory.holds[index]
    // Answered in its conversation meanwhile, which shows that answer. A row's step, such as Restart, is taken as often as it's offered.
    if !hold.merges, !hold.item.hasPrefix("row:"), answered(hold.key, item: hold.item, on: Feed(store: store, sync: sync).mac(hold.mac)) {
      undo(key)
      overlays.show(toast: String(localized: "This card has changed"))
      return
    }
    let at = Date.now
    memory.holds[index].phase = .lingering(at: at)
    perform(hold)
    UINotificationFeedbackGenerator().notificationOccurred(.success)
    guard !memory.frozen else { return }
    Task { @MainActor in
      try? await Task.sleep(for: .seconds(HomeHold.lingerFor))
      fade(key, at: at)
    }
  }

  /// A lingering line goes at its time; one the user opened waits until it is folded again, and one its Mac hasn't said is done until
  /// it does (see `confirmed`). A failed one stays until it is cleared or sent again, whatever shows and even once its Mac drops
  /// its pick.
  func fade(_ key: String, at: Date) {
    guard let hold = memory.hold(key), hold.phase == .lingering(at: at), !hold.open else { return }
    switch phase(hold) {
    case .sending, .queued, .failed: return
    case .idle, .sent, nil: break
    }
    withAnimation(UIAccessibility.isReduceMotionEnabled ? nil : .easeOut(duration: 0.3)) {
      memory.holds.removeAll { $0.key == key }
    }
  }

  /// Its Mac said it's done, by the link or iCloud: its line lingers from now.
  func confirmed(_ key: String) {
    guard let index = memory.holds.firstIndex(where: { $0.key == key }), case .lingering = memory.holds[index].phase else { return }
    let at = Date.now
    memory.holds[index].phase = .lingering(at: at)
    guard !memory.frozen else { return }
    Task { @MainActor in
      try? await Task.sleep(for: .seconds(HomeHold.lingerFor))
      fade(key, at: at)
    }
  }

  /// Lines confirmed while Home was out of sight, after their time had run out, linger as it shows again.
  func confirmedMeanwhile(_ keys: Set<String>) {
    for hold in memory.holds where keys.contains(hold.key) && !hold.open {
      if case let .lingering(at) = hold.phase, Date.now.timeIntervalSince(at) >= HomeHold.lingerFor {
        confirmed(hold.key)
      }
    }
  }

  /// Opens or folds a held or lingering line; a line folded after its time goes.
  func toggle(_ key: String) {
    guard let index = memory.holds.firstIndex(where: { $0.key == key }) else { return }
    memory.holds[index].open.toggle()
    if !memory.holds[index].open, case let .lingering(at) = memory.holds[index].phase, Date.now.timeIntervalSince(at) >= HomeHold.lingerFor {
      fade(key, at: at)
    }
  }

  private func perform(_ hold: HomeHold) {
    let mac = Feed(store: store, sync: sync).mac(hold.mac)
    let key = "\(hold.mac.uuidString.lowercased())/\(hold.item)"
    if case let .card(card) = hold.subject {
      memory.keep(mac: hold.mac, card: card)
    }
    if hold.merges, case let .pick(pick) = hold.subject {
      Task { await merge(pick, mac: mac) }
      return
    }
    save(key, .answer(option: hold.option)) {
      await deliver(card: hold.item, option: hold.option, text: hold.text, findings: hold.findings, mac: mac, choice: Self.choice(hold))
    }
  }

  /// The words of what a hold chose, for the notice when it can't reach its Mac.
  private static func choice(_ hold: HomeHold) -> String? {
    switch hold.subject {
    case let .card(card): card.options.first { $0.id == hold.option }?.label ?? (card.dismiss.id == hold.option ? card.dismiss.label : nil)
    case let .pick(pick): pick.primary.id == hold.option ? pick.primary.label : nil
    }
  }

  /// A pick's Merge, with this iPhone's own sign-in, after reading the pull request again as its page does; without a sign-in or a
  /// fresh read, it opens the pull request, where the user merges it.
  private func merge(_ pick: HomePick, mac: MacBadge) async {
    // The hold already ended, so a swipe now on the way is no reason to do nothing.
    let link = link(pick.subject, mac: mac)
    guard case let .pullRequest(pull) = link, let grant = sync.activeGrant(mac.id) else {
      open(link, of: pick.subject, mac: mac)
      return
    }
    let query = ReadQuery.pullRequest(workspaceID: pull.workspaceID, number: pull.number)
    await sync.load(query, macID: mac.id, store: store, forceRefresh: true)
    guard let context = try? PullRequestActionContext(read: sync.reads.state(query, macID: mac.id), request: pull, grant: grant, requiresWrite: true) else {
      open(link, of: pick.subject, mac: mac)
      return
    }
    switch await sync.write(.merge, context: context, store: store) {
    case .success: break
    case let .failure(.refused(reason)): overlays.show(toast: reason)
    case .failure(.unknown): overlays.show(toast: String(localized: "The result is unknown; this pull request was read again"))
    }
  }

  // MARK: Sending

  /// Sends at once, with no hold: a question asked in a card, a finding resolved, the day rated.
  func send(card: String, option: String, text: String? = nil, mac: MacBadge) {
    guard !memory.swipeMoved else { return }
    Task { await deliver(card: card, option: option, text: text, findings: nil, mac: mac) }
  }

  /// An answer given in a conversation, which stays there as its receipt row. A card already answered here takes no second one.
  func answer(_ item: HomeModel.Card, option: String, label: String, text: String? = nil) {
    guard !answered(item.id, item: item.card.id, on: item.mac) else { return }
    // An earlier answer's line must not speak for this one.
    memory.holds.removeAll { $0.key == item.id && $0.phase != .holding }
    memory.keep(item)
    memory.answer = HomeMemory.Answer(key: item.id, mac: item.mac.id, card: item.card.id, option: option, label: label, inPlace: inPlace)
    save(item.id, .answer(option: option)) {
      // Own words that aren't saved stay with their question, as do newer ones.
      if await deliver(card: item.card.id, option: option, text: text, findings: nil, mac: item.mac),
         memory.typed[item.id]?.trimmingCharacters(in: .whitespacesAndNewlines) == text
      {
        memory.typed[item.id] = nil
      }
    }
  }

  /// A conversation receipt's Cancel while its answer sends; when its Mac already has it, says so.
  func cancel(_ answer: HomeMemory.Answer) async {
    if store.isPreview {
      memory.previewPhases[answer.key] = nil
      memory.answer = nil
      return
    }
    let feed = Feed(store: store, sync: sync)
    let mac = feed.mac(answer.mac)
    guard memory.answer == answer, let entry = feed.latestAnswer(mac: mac, card: answer.card) else { return }
    memory.answer?.cancelling = true
    if await !(sync.withdraw(entry.id)) {
      overlays.show(toast: String(localized: "Couldn’t take it back. \(mac.name) may already have it."))
    }
  }

  /// Until a tap's request is saved, its card already shows what the tap did.
  private func save(_ key: String, _ saving: HomeMemory.Saving, _ deliver: @escaping @MainActor () async -> Void) {
    memory.saving[key] = saving
    Task {
      await deliver()
      if memory.saving[key] == saving {
        memory.saving[key] = nil
      }
    }
  }

  @discardableResult private func deliver(card: String, option: String, text: String?, findings: [String]?, mac: MacBadge, choice: String? = nil) async -> Bool {
    if store.isPreview {
      play("\(mac.id.uuidString.lowercased())/\(card)", option: option, mac: mac)
    } else if await sync.send(.homeAction(card: card, option: option, text: text, findings: findings ?? []), macID: mac.id, store: store, choice: choice) == nil {
      if let message = sync.message {
        overlays.show(toast: message)
      }
      return false
    }
    return true
  }

  /// Sample data shows what would happen: queued while its Mac sleeps, else sending, then the Mac taking it.
  private func play(_ key: String, option: String, mac: MacBadge) {
    // A question, a resolved finding or a rating changes no card.
    guard !(option == "ask" || option.hasPrefix("finding.") || option.hasPrefix("worth.")) else { return }
    guard !macState(mac).isAway else {
      memory.previewPhases[key] = .queued(option: option)
      return
    }
    memory.previewPhases[key] = .sending(option: option)
    Task { @MainActor in
      try? await Task.sleep(for: .milliseconds(1100))
      guard memory.previewPhases[key] == .sending(option: option) else { return }
      memory.previewPhases[key] = .sent(option: option, at: .now)
    }
  }

  /// A queued or failed answer's Cancel; when its Mac already has it, says so.
  func cancel(_ item: HomeModel.Card) async {
    if store.isPreview {
      memory.previewPhases[item.id] = nil
      return
    }
    guard let answer = item.answer else { return }
    if await !(sync.withdraw(answer.id)) {
      overlays.show(toast: String(localized: "Couldn’t take it back. \(item.mac.name) may already have it."))
    }
  }

  func macState(_ mac: MacBadge) -> MacState {
    Feed(store: store, sync: sync).macState(mac)
  }

  // MARK: Opening

  func openTask(_ id: String, mac: MacBadge) {
    guard !memory.swipeMoved else { return }
    shell.show(TaskRoute(macID: mac.id, taskID: id))
  }

  /// A finding's View in Changes: its pull request's Files, where the page opens the finding's file at its line once it reads that
  /// version. What has no page here, such as a review of a task with no pull request, opens as its card does.
  func viewInChanges(_ finding: HomeFinding, of subject: HomeSubject, mac: MacBadge) {
    guard !memory.swipeMoved else { return }
    let link = link(subject, mac: mac)
    if case let .pullRequest(pull) = link {
      shell.show(PullRequestTabRoute(pullRequest: pull, tab: .files, finding: finding.anchor))
    } else {
      open(link, of: subject, mac: mac)
    }
  }

  /// The subject's own page on this iPhone: its pull request, issue or task; a Jira ticket or local note opens the item sheet; what its
  /// Mac watches no repository with opens in the browser. What can't open says why.
  func open(_ subject: HomeSubject, mac: MacBadge) {
    guard !memory.swipeMoved else { return }
    open(link(subject, mac: mac), of: subject, mac: mac)
  }

  private func link(_ subject: HomeSubject, mac: MacBadge) -> HomeLink {
    Feed(store: store, sync: sync).link(subject, on: mac.id)
  }

  private func open(_ link: HomeLink, of subject: HomeSubject, mac: MacBadge) {
    switch link {
    case let .task(route): shell.show(route)
    case let .pullRequest(pull): shell.open(pullRequest: pull)
    case let .workItem(route): shell.show(route)
    case let .issue(route): shell.show(route)
    case .sheet: memory.sheet = HomeMemory.Sheet(mac: mac.id, subject: subject)
    case let .web(url): openOutside(url)
    case let .waiting(reason): overlays.show(toast: reason)
    case .unavailable: overlays.show(toast: String(localized: "Its Mac couldn’t show this item."))
    }
  }

  private func openOutside(_ url: URL) {
    #if DEBUG
      // A UI test reads the address instead of leaving the app for a real page.
      if ProcessInfo.processInfo.arguments.contains("--ui-links") {
        overlays.show(toast: url.absoluteString, for: .seconds(10))
        return
      }
    #endif
    shell.openOutside(url)
  }
}

/// One Mac paired and nothing from it yet.
private struct FirstRun: View {
  let mac: MacBadge

  var body: some View {
    VStack(spacing: 10) {
      DesignIcon(mac.icon, size: 28).foregroundStyle(SH.fg)
        .frame(width: 56, height: 56).background(SH.pill, in: RoundedRectangle(cornerRadius: 17))
      Text(mac.name).shFont(22, 28, weight: .medium, relativeTo: .title2).foregroundStyle(SH.fg)
      HStack(spacing: 6) {
        Circle().fill(Hue.green.color).frame(width: 8, height: 8)
        Text("Connected")
      }
      .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2)
    }
    .frame(maxWidth: .infinity)
    .padding(.top, 120).padding(.horizontal, 16)
  }
}

/// The running tile's activity mark, fading in and out, as Core Animation plays it; still with Reduce Motion.
struct Pulse: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @ScaledMetric private var scale: CGFloat = 1
  var size: CGFloat = 16
  let color: Color

  var body: some View {
    if reduceMotion {
      DesignIcon("activity", size: size).foregroundStyle(color)
    } else {
      LayerLoop(kind: .pulse(icon: "activity"), color: color).frame(width: size * min(scale, 1.6), height: size * min(scale, 1.6)).accessibilityHidden(true)
    }
  }
}

/// The header's Mac button: its glyph with a dot, green when normal, amber asleep, red offline. It opens the Mac's settings.
private struct MacButton: View {
  @Environment(Shell.self) private var shell
  let feed: Feed

  var body: some View {
    if let mac = feed.macs.first(where: { feed.macState($0) != .normal }) ?? feed.macs.first {
      let state = feed.macState(mac)
      let dot: Hue = switch state {
      case .asleep: .amber
      case .offline: .red
      case .normal, .stale: .green
      }
      Button {
        shell.select(.settings)
        shell.settingsPath = NavigationPath([SettingsRoute.mac(mac.id)])
      } label: {
        DesignIcon(mac.icon, size: 20).foregroundStyle(SH.fg)
          .frame(width: 44, height: 44)
          .glass(in: Circle())
          .overlay(alignment: .bottomTrailing) {
            Circle().fill(dot.color).frame(width: 9, height: 9)
              .overlay { Circle().stroke(SH.surface, lineWidth: 2) }
              .padding(.trailing, 9).padding(.bottom, 10)
          }
      }
      .buttonStyle(.plain)
      .accessibilityLabel(mac.name)
    } else {
      Color.clear.frame(width: 44, height: 44)
    }
  }
}

extension Feed {
  /// "25m", "3h", "12d": how long something has waited, as Home's cards say it.
  nonisolated static func waited(_ since: Date, now: Date = .now) -> String {
    let minutes = max(0, Int(now.timeIntervalSince(since) / 60))
    return switch minutes {
    case ..<60: String(localized: "\(minutes)m")
    case ..<(24 * 60): String(localized: "\(minutes / 60)h")
    default: String(localized: "\(minutes / (24 * 60))d")
    }
  }

  /// "8m", "1h 42m": how long a task has run.
  nonisolated static func elapsed(_ start: Date, now: Date = .now) -> String {
    let minutes = max(0, Int(now.timeIntervalSince(start) / 60))
    if minutes < 60 {
      return String(localized: "\(minutes)m")
    }
    return minutes % 60 == 0 ? String(localized: "\(minutes / 60)h") : String(format: "%dh %02dm", minutes / 60, minutes % 60)
  }
}

struct NoMacs: View {
  @Environment(Shell.self) private var shell

  var body: some View {
    VStack(spacing: 14) {
      DesignIcon("monitor-smartphone", size: 44).foregroundStyle(SH.fg2)
      Text("No Macs yet").shFont(20, 25, weight: .semibold, relativeTo: .title3).foregroundStyle(SH.fg)
      Button { shell.select(.settings) } label: {
        Label { Text("Pair a Mac") } icon: { DesignIcon("plus", size: 16) }
      }
      .buttonStyle(SHButtonStyle(kind: .primary, fill: false))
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
        .background(SH.surface, in: RoundedRectangle(cornerRadius: 16))
        .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(SH.line, lineWidth: 1) }
      }
    }
    .accessibilityElement().accessibilityLabel("Loading")
  }

  private func bar(_ width: CGFloat, _ height: CGFloat) -> some View {
    GeometryReader { proxy in Capsule().fill(SH.pill).frame(width: proxy.size.width * width) }.frame(height: height)
  }
}

/// The Assistant tab's first screen: Home, or a debug build's card catalog.
struct HomeRoot: View {
  var body: some View {
    #if DEBUG
      if let key = HomeFixture.catalog {
        CardCatalog(key: key)
      } else if TalkFixture.state == "steps" {
        TalkCatalog()
      } else if TalkFixture.state == "changes" {
        NavigationStack { TurnFilePage(route: TalkFixture.changes) }
      } else {
        AssistantHome()
      }
    #else
      AssistantHome()
    #endif
  }
}
