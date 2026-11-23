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

/// The app's first screen, one scroll: where things stand, what needs the user, what is going on, what got done and what to start
/// now. A part with nothing in it is gone, header and all. The composer floats at the bottom.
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
    VStack(spacing: 0) {
      TopBar(area: .assistant) {
        GlassButton(icon: "messages-square", label: "Chats") { shell.drawerOpen = true }
      } trailing: {
        MacButton(home: home, feed: feed)
      }
      ScrollViewReader { scroller in
        ScrollView {
          // Not lazy: a tapped notification scrolls to a card, which a lazy stack may not have made yet; every list here is capped.
          VStack(alignment: .leading, spacing: 12) {
            notices
            if feed.isWaitingForMacs {
              LoadingCards().padding(.top, 8)
            } else if feed.macs.isEmpty {
              NoMacs()
            } else {
              @Bindable var memory = memory
              HomeBlocks(home: home, actions: actions, moreOpen: $memory.moreOpen, hidesStatus: memory.hidesStatus)
            }
          }
          .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 16)
        }
        .scrollDismissesKeyboard(.interactively)
        .simultaneousGesture(TapGesture().onEnded { shell.shortcutsOpen = false })
        .safeAreaInset(edge: .bottom, spacing: 0) {
          if !feed.isWaitingForMacs, !feed.macs.isEmpty, !shell.keyboardVisible || shell.editingField == HomeComposer.fieldID {
            HomeComposer(destination: currentDestination(feed))
              // 30 points above the screen's edge, as the design draws it; just above the keyboard while typing.
              .padding(.horizontal, 12).padding(.top, 14).padding(.bottom, shell.keyboardVisible ? 8 : -4)
              .background(LinearGradient(stops: [.init(color: BQ.page, location: 0.6), .init(color: BQ.page.opacity(0), location: 1)],
                                         startPoint: .bottom, endPoint: .top))
          }
        }
        .onChange(of: shell.jump, initial: true) {
          waitingSince = nil
          land(home, with: scroller)
        }
        .onChange(of: home.needs.map(\.id) + home.results.map(\.id)) { land(home, with: scroller) }
        .modifier(KeepsEditingFieldVisible(scroller: scroller))
      }
    }
    .background(BQ.page)
    .toolbar(.hidden, for: .navigationBar)
    // The Home reads change any moment, so every 20 seconds; conversations and the catalog every minute.
    .modifier(ReadPolling(addresses: feed.macs.map { ReadAddress(macID: $0.id, query: .assistantHome) }, interval: .seconds(20)))
    .modifier(ReadPolling(addresses: feed.macs.flatMap { [ReadAddress(macID: $0.id, query: .conversations), ReadAddress(macID: $0.id, query: .catalog)] },
                          background: true))
    .task {
      let denied = await DecisionAlertPermission.isDenied()
      notificationsOff = denied && sync.isEnabled && !store.isPreview && !sync.paired.isEmpty
    }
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

  /// A tapped notification: scrolls to its card and lights it for 2 s once a Mac shows it, waiting at the top for up to a minute.
  private func land(_ home: HomeModel, with scroller: ScrollViewProxy) {
    guard let jump = shell.jump else { return }
    let cards = home.needs + home.results
    if let card = cards.first(where: { $0.card.id == jump }) {
      if home.needs.prefix(3).allSatisfy({ $0.id != card.id }), home.needs.contains(where: { $0.id == card.id }) {
        memory.moreOpen = true
      }
      // The first card keeps its section's header above it.
      let target = home.needs.first?.id == card.id ? "needs-header" : home.results.first?.id == card.id ? "done-header" : card.id
      Task { @MainActor in
        // Once the expanded list has laid out.
        try? await Task.sleep(for: .milliseconds(60))
        withAnimation { scroller.scrollTo(target, anchor: .top) }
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

/// Sends a card's answers, opens what a card is about, and plays the answers out on sample data.
@MainActor
struct HomeActions {
  let store: AppStore
  let sync: CompanionSyncService
  let overlays: Overlays
  let shell: Shell
  let memory: HomeMemory

  func send(card: String, option: String, text: String? = nil, undo: Bool = false, mac: MacBadge) {
    Task { await deliver(card: card, option: option, text: text, undo: undo, mac: mac) }
  }

  /// A card's answer: the card leaves the page at once, and the toast above the composer follows the answer.
  func answer(_ item: HomeModel.Card, option: String, label: String, undoable: Bool, text: String? = nil) {
    memory.keep(item)
    memory.answer = HomeMemory.Answer(key: item.id, mac: item.mac.id, card: item.card.id, option: option, label: label, undoable: undoable)
    save(item.id, .answer(option: option)) { await deliver(card: item.card.id, option: option, text: text, mac: item.mac) }
  }

  /// The toast's Undo: the card comes back at once.
  func undo(_ answer: HomeMemory.Answer) {
    if memory.answer == answer {
      memory.answer = nil
    }
    let mac = Feed(store: store, sync: sync).mac(answer.mac)
    save(answer.key, .undo) { await deliver(card: answer.card, option: answer.option, undo: true, mac: mac) }
  }

  /// The toast's Cancel while its answer sends; when its Mac already has it, says so, and the toast's Undo follows.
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
    if await sync.withdraw(entry.id) {
      if memory.answer?.key == answer.key {
        memory.answer = nil
      }
    } else {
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

  private func deliver(card: String, option: String, text: String? = nil, undo: Bool = false, mac: MacBadge) async {
    if store.isPreview {
      play("\(mac.id.uuidString.lowercased())/\(card)", option: option, undo: undo, mac: mac)
    } else if await sync.send(.homeAction(card: card, option: option, text: text, undo: undo), macID: mac.id, store: store) == nil, let message = sync.message {
      overlays.show(toast: message)
    }
  }

  /// Sample data shows what would happen: queued while its Mac sleeps, else sending, then the Mac taking it.
  private func play(_ key: String, option: String, undo: Bool, mac: MacBadge) {
    guard !undo else {
      memory.previewPhases[key] = nil
      return
    }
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

  /// A queued answer's Cancel; when its Mac already has it, says so.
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

  func openTask(_ id: String, mac: MacBadge) {
    shell.show(TaskRoute(macID: mac.id, taskID: id))
  }

  /// The card's pull request, issue or task, on this iPhone.
  func open(_ subject: HomeSubject, mac: MacBadge) {
    switch subject.kind {
    case .task:
      if let id = subject.taskID {
        openTask(id, mac: mac)
      }
    case .pullRequest:
      if let workspace = subject.workspaceID, let number = subject.number,
         let pull = sync.pullRequest(macID: mac.id, workspaceID: workspace, number: number, store: store)
      {
        shell.open(pullRequest: pull)
      }
    case .issue:
      guard let workspace = subject.workspaceID else { return }
      if let id = subject.workItemID {
        shell.show(IssueRoute(macID: mac.id, workspaceID: workspace, id: id))
      } else if let number = subject.number, let repository = store.repositoryName(macID: mac.id, workspaceID: workspace) {
        shell.show(HostIssueRoute(macID: mac.id, workspaceID: workspace, repository: repository, number: number))
      }
    }
  }
}

/// The five parts in order, or All caught up, or the first run.
private struct HomeBlocks: View {
  let home: HomeModel
  let actions: HomeActions
  @Binding var moreOpen: Bool
  var hidesStatus = false

  var body: some View {
    if home.firstRun, home.macs.count == 1, let mac = home.macs.first {
      FirstRun(mac: mac)
    } else {
      if home.caughtUp {
        CaughtUp(home: home)
      } else if !hidesStatus {
        StatusBlock(home: home)
      }
      Group {
        needs
        if !home.rows.isEmpty {
          HomeHeader(title: "Going on")
          GoingOn(rows: home.rows, showsMac: home.showsMacNames, actions: actions)
        }
        if home.recap != nil || !home.results.isEmpty || !home.lines.isEmpty {
          HomeHeader(title: "Done").id("done-header")
          if let recap = home.recap {
            RecapCard(item: recap, actions: actions)
          }
          ForEach(home.results) { AssistantCard(item: $0, showsMac: home.showsMacNames, actions: actions).id($0.id) }
          if !home.lines.isEmpty {
            DoneLines(lines: home.lines)
          }
        }
        if home.focus != nil || !home.picks.isEmpty {
          HomeHeader(title: "Start now")
          if let focus = home.focus {
            FocusCard(item: focus, actions: actions)
          }
          if !home.picks.isEmpty {
            Picks(picks: home.picks, actions: actions)
          }
        }
      }
      .opacity(home.dimmed ? 0.55 : 1)
      .grayscale(home.dimmed ? 1 : 0)
    }
  }

  @ViewBuilder private var needs: some View {
    if !home.needs.isEmpty {
      HomeHeader(title: "Needs you").id("needs-header")
      ForEach(moreOpen ? home.needs : Array(home.needs.prefix(3))) { AssistantCard(item: $0, showsMac: home.showsMacNames, actions: actions).id($0.id) }
      if home.needs.count > 3 {
        Button { moreOpen.toggle() } label: {
          HStack(spacing: 6) {
            Text(moreOpen ? String(localized: "Show less") : String(localized: "+\(home.needs.count - 3) more")).monospacedDigit()
            DesignIcon("chevron-down", size: 15).rotationEffect(.degrees(moreOpen ? 180 : 0))
          }
          .bqFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.fg)
          .frame(maxWidth: .infinity, minHeight: 44)
          .background(BQ.pill, in: RoundedRectangle(cornerRadius: 14))
          .contentShape(RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(.plain)
        .accessibilityValue(moreOpen ? String(localized: "Expanded") : String(localized: "Collapsed"))
      }
    }
  }
}

private struct HomeHeader: View {
  let title: LocalizedStringKey

  var body: some View {
    Text(title).bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg)
      .padding(.horizontal, 4).padding(.top, 14)
      .accessibilityAddTraits(.isHeader)
  }
}

/// Today's picks as segments, done of total.
private struct Segments: View {
  let done: Int
  let total: Int
  var height: CGFloat = 6

  var body: some View {
    HStack(spacing: 4) {
      ForEach(0 ..< max(total, 0), id: \.self) { index in
        RoundedRectangle(cornerRadius: 3).fill(index < done ? BQ.fg : HomeInk.segmentOff).frame(height: height)
      }
    }
    .accessibilityElement().accessibilityLabel("\(done) of \(total) picks done today").accessibilityAddTraits(.isImage)
  }
}

/// Where we stand: today's picks, the counts with zeros hidden, the Mac when it isn't normal, and the assistant's summary.
private struct StatusBlock: View {
  let home: HomeModel

  var body: some View {
    VStack(alignment: .leading, spacing: 10) {
      if home.picksTotal > 0 {
        HStack(spacing: 12) {
          Segments(done: home.picksDone, total: home.picksTotal)
          Text(verbatim: "\(home.picksDone)/\(home.picksTotal)").bqFont(15, 20, weight: .medium, relativeTo: .subheadline).monospacedDigit().foregroundStyle(BQ.fg)
            .accessibilityHidden(true)
        }
      }
      TrailingWrap(spacing: 16, lineSpacing: 6) {
        FlowRow(spacing: 16, lineSpacing: 6) {
          count("hand", home.needs.count, .amber, String(localized: "\(home.needs.count) need you"))
          count("activity", home.rows.count, .amber, String(localized: "\(home.rows.count) running"))
          count("check", home.doneToday, .green, String(localized: "\(home.doneToday) done today"))
        }
        if let (mac, state) = home.macState, let chip = MacStateChip.make(mac: mac, state: state) {
          chip
        }
      }
      .frame(minHeight: 26)
      if let summary = home.summary {
        Text(summary).bqFont(15, 21, relativeTo: .subheadline).foregroundStyle(BQ.fg)
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 14)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(BQ.raised, in: RoundedRectangle(cornerRadius: 20))
  }

  @ViewBuilder private func count(_ icon: String, _ value: Int, _ hue: Hue, _ label: String) -> some View {
    if value > 0 {
      HStack(spacing: 5) {
        DesignIcon(icon, size: 16).foregroundStyle(hue.color)
        Text(verbatim: "\(value)").monospacedDigit()
      }
      .bqFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.fg)
      .accessibilityElement().accessibilityLabel(label)
    }
  }
}

/// The counts, then the Mac's chip at the end of their line, or at the end of the next one when it doesn't fit.
private struct TrailingWrap: Layout {
  var spacing: CGFloat
  var lineSpacing: CGFloat

  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
    let width = proposal.width ?? 10000
    let frames = arrange(width: width, subviews: subviews)
    return CGSize(width: width, height: frames.map(\.maxY).max() ?? 0)
  }

  func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
    for (index, frame) in arrange(width: proposal.width ?? bounds.width, subviews: subviews).enumerated() {
      subviews[index].place(at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY), proposal: ProposedViewSize(frame.size))
    }
  }

  private func arrange(width: CGFloat, subviews: Subviews) -> [CGRect] {
    guard let first = subviews.first else { return [] }
    let chip = subviews.count > 1 ? subviews[1].sizeThatFits(.unspecified) : nil
    let counts = first.sizeThatFits(ProposedViewSize(width: width, height: nil))
    guard let chip else { return [CGRect(origin: .zero, size: counts)] }
    if counts.width + spacing + chip.width <= width {
      let height = max(counts.height, chip.height)
      return [CGRect(x: 0, y: (height - counts.height) / 2, width: counts.width, height: counts.height),
              CGRect(x: width - chip.width, y: (height - chip.height) / 2, width: chip.width, height: chip.height)]
    }
    let chipWidth = min(chip.width, width)
    return [CGRect(origin: .zero, size: counts), CGRect(x: width - chipWidth, y: counts.height + lineSpacing, width: chipWidth, height: chip.height)]
  }
}

/// The Mac's state when it isn't the normal one: asleep, offline since a time, or how old this phone's data is.
private struct MacStateChip: View {
  let icon: String
  let text: String
  let hue: Hue

  static func make(mac: MacBadge, state: MacState) -> MacStateChip? {
    switch state {
    case .normal: nil
    case .asleep: MacStateChip(icon: "moon", text: String(localized: "\(mac.name) asleep"), hue: .amber)
    case let .offline(since): MacStateChip(icon: "wifi-off", text: String(localized: "\(mac.name) offline · \(Feed.clock(since))"), hue: .red)
    case let .stale(since): MacStateChip(icon: "clock", text: String(localized: "Updated \(Feed.span(Date.now.timeIntervalSince(since))) ago"), hue: .grey)
    }
  }

  var body: some View {
    HStack(spacing: 5) {
      DesignIcon(icon, size: 13)
      Text(text).lineLimit(1)
    }
    .bqFont(13, 17, weight: .medium, relativeTo: .footnote).foregroundStyle(hue.color)
    .padding(.horizontal, 10).frame(minHeight: 26)
    .background(hue.tint(0.17), in: Capsule())
    .fixedSize()
  }
}

/// The end of the day: a calm check, the full segments and the summary.
private struct CaughtUp: View {
  let home: HomeModel

  var body: some View {
    VStack(spacing: 12) {
      DesignIcon("check", size: 26).foregroundStyle(Hue.green.color)
        .frame(width: 52, height: 52).background(HomeInk.caughtTile, in: RoundedRectangle(cornerRadius: 16))
      Text("All caught up").bqFont(22, 28, weight: .medium, relativeTo: .title2).foregroundStyle(BQ.fg)
        .accessibilityAddTraits(.isHeader)
      Segments(done: home.picksTotal, total: home.picksTotal, height: 5).frame(width: 140)
      if let summary = home.summary {
        Text(summary).bqFont(15, 21, relativeTo: .subheadline).foregroundStyle(BQ.fg2).multilineTextAlignment(.center).frame(maxWidth: 280)
      }
    }
    .padding(.horizontal, 16).padding(.top, 30).padding(.bottom, 22)
    .frame(maxWidth: .infinity)
    .background(BQ.raised, in: RoundedRectangle(cornerRadius: 20))
  }
}

/// One Mac paired and nothing from it yet.
private struct FirstRun: View {
  let mac: MacBadge

  var body: some View {
    VStack(spacing: 10) {
      DesignIcon(mac.icon, size: 28).foregroundStyle(BQ.fg)
        .frame(width: 56, height: 56).background(BQ.pill, in: RoundedRectangle(cornerRadius: 17))
      Text(mac.name).bqFont(22, 28, weight: .medium, relativeTo: .title2).foregroundStyle(BQ.fg)
      HStack(spacing: 6) {
        Circle().fill(Hue.green.color).frame(width: 8, height: 8)
        Text("Connected")
      }
      .bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
    }
    .frame(maxWidth: .infinity)
    .padding(.top, 120).padding(.horizontal, 16)
  }
}

/// Running work as slim rows on a warm tint, longest running first. A row that looks stuck turns amber and offers its one action.
private struct GoingOn: View {
  let rows: [HomeModel.Row]
  let showsMac: Bool
  let actions: HomeActions

  var body: some View {
    VStack(spacing: 0) {
      ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
        // A row's half-point top border adds to its height, as the design's does.
        GoingOnRow(row: row, showsMac: showsMac, actions: actions)
          .padding(.top, index > 0 ? 0.5 : 0)
          .overlay(alignment: .top) {
            if index > 0 {
              Rectangle().fill(HomeInk.workingLine).frame(height: 0.5)
            }
          }
      }
    }
    .padding(1)
    .background(HomeInk.working, in: RoundedRectangle(cornerRadius: 18))
    .overlay { RoundedRectangle(cornerRadius: 18).strokeBorder(HomeInk.workingLine, lineWidth: 1) }
    .clipShape(RoundedRectangle(cornerRadius: 18))
  }
}

private struct GoingOnRow: View {
  let row: HomeModel.Row
  let showsMac: Bool
  let actions: HomeActions

  var body: some View {
    let stuck = row.row.stuck != nil
    let restarted = if case .sent = row.phase {
      true
    } else {
      false
    }
    let still = stuck && !restarted
    HStack(spacing: 12) {
      Button { actions.openTask(row.row.taskID, mac: row.mac) } label: {
        HStack(spacing: 12) {
          Group {
            if still {
              DesignIcon("hourglass", size: 16)
            } else {
              Pulse()
            }
          }
          .foregroundStyle(Hue.amber.color)
          .frame(width: 30, height: 30).background(Hue.amber.tint(still ? 0.24 : 0.17), in: RoundedRectangle(cornerRadius: 9))
          VStack(alignment: .leading, spacing: 1) {
            Text(row.row.title).bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg).lineLimit(1)
            Text(step).bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(still ? Hue.amber.color : BQ.fg2).lineLimit(1)
          }
          .frame(maxWidth: .infinity, alignment: .leading)
          if !stuck {
            Text(Feed.elapsed(Date(milliseconds: row.row.startedAt))).bqFont(13.5, 18, relativeTo: .footnote).monospacedDigit().foregroundStyle(BQ.fg2)
          }
        }
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityElement(children: .ignore)
      .accessibilityLabel("\(row.row.title), \(row.row.step ?? ""), \(Feed.elapsed(Date(milliseconds: row.row.startedAt)))")
      .accessibilityAddTraits(.isButton)
      if still, let action = row.row.stuck?.action {
        Button { actions.send(card: row.row.id, option: action.id, mac: row.mac) } label: {
          Text(action.label).bqFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.fg)
            .padding(.horizontal, 15).frame(minHeight: 46)
            .background(BQ.surface, in: Capsule()).overlay { Capsule().strokeBorder(HomeInk.stuckButtonLine, lineWidth: 1) }
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .disabled(row.phase != .idle)
        .fixedSize()
      }
    }
    // The design's row is at least 58 tall inside its 8-point padding (CSS content-box), so 74 in all.
    .frame(minHeight: 58)
    .padding(.horizontal, 12).padding(.vertical, 8)
    .background(still ? HomeInk.stuckRow : .clear)
    .accessibilityElement(children: .contain)
  }

  private var step: String {
    if case .sent = row.phase {
      return row.row.stuck?.action?.done ?? ""
    }
    let text = row.row.step ?? ""
    return showsMac ? "\(row.mac.name) · \(text)" : text
  }
}

/// The running tile's activity mark, fading in and out; still with Reduce Motion.
private struct Pulse: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var dim = false

  var body: some View {
    DesignIcon("activity", size: 16).opacity(dim ? 0.3 : 1)
      .onAppear {
        guard !reduceMotion else { return }
        withAnimation(.easeInOut(duration: 1.2).repeatForever(autoreverses: true)) { dim = true }
      }
  }
}

/// The day's recap: what shipped, was reviewed, unblocked or learned, and its one button.
private struct RecapCard: View {
  let item: HomeModel.Item<HomeRecap>
  let actions: HomeActions

  var body: some View {
    let recap = item.value
    let done = if case .sent = item.phase {
      true
    } else {
      false
    }
    VStack(alignment: .leading, spacing: 12) {
      HStack(spacing: 10) {
        DesignIcon("calendar-check", size: 16).foregroundStyle(BQ.fg)
          .frame(width: 30, height: 30).background(BQ.pill, in: RoundedRectangle(cornerRadius: 9))
        Text(recap.title).bqFont(16, 21, weight: .medium, relativeTo: .callout).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
        Text(Feed.clock(Date(milliseconds: recap.at))).bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
      }
      VStack(alignment: .leading, spacing: 8) {
        ForEach(Array(recap.lines.enumerated()), id: \.offset) { _, line in
          HStack(alignment: .firstTextBaseline, spacing: 10) {
            DesignIcon(line.kind.look.icon, size: 16).foregroundStyle(line.kind.look.hue.color).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 4 }
            Text(line.text).frame(maxWidth: .infinity, alignment: .leading)
          }
          .bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg)
        }
      }
      Button {
        actions.send(card: recap.id, option: recap.button.id, undo: done, mac: item.mac)
      } label: {
        HStack(spacing: 8) {
          DesignIcon(done ? "check" : "arrow-right", size: 17)
          Text(done ? recap.button.done : recap.button.label)
        }
        .bqFont(16, 21, weight: .medium, relativeTo: .callout).foregroundStyle(done ? BQ.fg : BQ.inverse)
        .padding(.horizontal, 14).frame(maxWidth: .infinity, minHeight: 48)
        .background(done ? BQ.pill : BQ.fg, in: RoundedRectangle(cornerRadius: 14))
        .contentShape(RoundedRectangle(cornerRadius: 14))
      }
      .buttonStyle(.plain)
      // Tapped again, it takes the carry back, where the Mac can.
      .disabled(done && !recap.button.undoable)
    }
    .padding(15)
    .background(BQ.surface, in: RoundedRectangle(cornerRadius: 20))
    .overlay { RoundedRectangle(cornerRadius: 20).strokeBorder(BQ.line, lineWidth: 1) }
  }
}

extension HomeRecap.Line.Kind {
  var look: (icon: String, hue: Hue) {
    switch self {
    case .shipped: ("rocket", .green)
    case .reviewed: ("eye", .blue)
    case .unblocked: ("lock-open", .blue)
    case .learned: ("lightbulb", .amber)
    case .closed: ("archive", .grey)
    }
  }
}

extension HomeLine.Kind {
  var look: (icon: String, hue: Hue) {
    switch self {
    case .shipped: ("rocket", .green)
    case .unblocked: ("lock-open", .blue)
    case .learned: ("lightbulb", .amber)
    case .closed: ("archive", .grey)
    case .fyi: ("message-circle", .grey)
    }
  }
}

/// What finished, one line each with its fact, the largest effort first and FYI lines last.
private struct DoneLines: View {
  let lines: [HomeModel.Item<HomeLine>]

  var body: some View {
    VStack(spacing: 0) {
      ForEach(Array(lines.enumerated()), id: \.element.id) { index, item in
        let line = item.value
        HStack(alignment: .top, spacing: 12) {
          DesignIcon(line.kind.look.icon, size: 18).foregroundStyle(line.kind.look.hue.color).padding(.top, 2)
          VStack(alignment: .leading, spacing: 2) {
            Text(line.text).bqFont(16, 21, relativeTo: .callout).foregroundStyle(line.kind == .fyi ? BQ.fg2 : BQ.fg).lineLimit(2)
            if let fact = line.fact {
              Text(fact).bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
            }
          }
          .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, 14).padding(.vertical, 11)
        .frame(minHeight: 52, alignment: .top)
        // The design's half-point border adds height once a line with its fact outgrows the 52-point minimum.
        .padding(.top, index > 0 && line.fact != nil ? 0.5 : 0)
        .overlay(alignment: .top) {
          if index > 0 {
            Rectangle().fill(BQ.sep).frame(height: 0.5)
          }
        }
        .accessibilityElement(children: .combine)
      }
    }
    .padding(1)
    .background(BQ.surface, in: RoundedRectangle(cornerRadius: 18))
    .overlay { RoundedRectangle(cornerRadius: 18).strokeBorder(BQ.line, lineWidth: 1) }
    .clipShape(RoundedRectangle(cornerRadius: 18))
  }
}

/// The pick to start now: what kind, what it's about and how long it waited, its title and why, and the recommended action.
private struct FocusCard: View {
  let item: HomeModel.Item<HomeFocus>
  let actions: HomeActions

  var body: some View {
    let focus = item.value
    VStack(alignment: .leading, spacing: 10) {
      LineOne(spacing: 8, lineSpacing: 6) {
        KindBadge(label: focus.kind, icon: "target")
        SubjectRef(subject: focus.subject)
        HStack(spacing: 4) {
          DesignIcon("clock", size: 13)
          Text(Feed.waited(Date(milliseconds: focus.since))).monospacedDigit()
        }
        .bqFont(13, 17, relativeTo: .footnote).foregroundStyle(BQ.fg2).fixedSize()
      }
      Text(focus.title).bqFont(17, 23, weight: .medium, relativeTo: .body).foregroundStyle(BQ.fg).lineLimit(2)
        .frame(maxWidth: .infinity, alignment: .leading)
      Text(focus.why).bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      switch item.phase {
      case .sending:
        HStack(spacing: 8) {
          Spinner(size: 17, icon: "loader-circle")
          Text("Starting")
        }
        .bqFont(16, 21, weight: .medium, relativeTo: .callout).foregroundStyle(BQ.inverse)
        .frame(maxWidth: .infinity, minHeight: 48).background(BQ.fg, in: RoundedRectangle(cornerRadius: 14)).opacity(0.7)
        .padding(.top, 2)
      case let .sent(_, at):
        HStack(spacing: 8) {
          DesignIcon("check", size: 17).foregroundStyle(Hue.green.color)
          Text("\(focus.button.done) · \(Feed.clock(at))")
        }
        .bqFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.fg).frame(minHeight: 44)
        .accessibilityElement(children: .combine)
      default:
        Button {
          if focus.button.opens {
            actions.open(focus.subject, mac: item.mac)
          } else {
            actions.send(card: focus.id, option: focus.button.id, mac: item.mac)
          }
        } label: {
          HStack(spacing: 8) {
            DesignIcon(DesignIcon.bundled(focus.icon), size: 17)
            Text(focus.button.label)
          }
          .bqFont(16, 21, weight: .medium, relativeTo: .callout).foregroundStyle(BQ.inverse)
          .frame(maxWidth: .infinity, minHeight: 48).background(BQ.fg, in: RoundedRectangle(cornerRadius: 14))
          .contentShape(RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(.plain)
        .padding(.top, 2)
      }
    }
    .padding(15)
    .background(BQ.surface, in: RoundedRectangle(cornerRadius: 20))
    .overlay { RoundedRectangle(cornerRadius: 20).strokeBorder(BQ.line, lineWidth: 1) }
    .background { RoundedRectangle(cornerRadius: 20).fill(BQ.surface).shadow(color: .black.opacity(0.05), radius: 1.5, y: 1) }
    .contextMenu { tick(id: focus.id) }
  }

  @ViewBuilder private func tick(id: String) -> some View {
    if case .sent = item.phase {
      Button("Not done") { actions.send(card: id, option: "done", undo: true, mac: item.mac) }
    } else {
      Button("Mark done") { actions.send(card: id, option: "done", mac: item.mac) }
    }
  }
}

/// The other picks in the Mac's order; a finished one shows its Up next. Each opens what it is about; press and hold to tick it off.
private struct Picks: View {
  let picks: [HomeModel.Item<HomePick>]
  let actions: HomeActions

  var body: some View {
    VStack(spacing: 0) {
      ForEach(Array(picks.enumerated()), id: \.element.id) { index, item in
        let pick = item.value
        let look = pick.upNext ? ("corner-down-right", Hue.accent) : pick.subject?.look ?? ("list-todo", .grey)
        let ticked = if case .sent = item.phase {
          true
        } else {
          false
        }
        Button {
          if let subject = pick.subject {
            actions.open(subject, mac: item.mac)
          }
        } label: {
          HStack(spacing: 12) {
            DesignIcon(ticked ? "circle-check" : look.0, size: 18).foregroundStyle(ticked ? Hue.green.color : look.1.color)
            VStack(alignment: .leading, spacing: 1) {
              Text(pick.title).bqFont(16, 21, relativeTo: .callout).foregroundStyle(ticked ? BQ.fg2 : BQ.fg).strikethrough(ticked, color: BQ.fg2).lineLimit(1)
              Text(pick.upNext ? String(localized: "Up next · \(pick.why)") : "\(pick.kind) · \(pick.why)")
                .bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(pick.upNext ? Hue.accent.color : BQ.fg2).lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            DesignIcon("chevron-right", size: 17).foregroundStyle(BQ.fg3)
          }
          .padding(.leading, 14).padding(.trailing, 10).padding(.vertical, 8)
          .frame(minHeight: 58)
          .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .overlay(alignment: .top) {
          if index > 0 {
            Rectangle().fill(BQ.sep).frame(height: 0.5)
          }
        }
        .accessibilityLabel(pick.upNext ? String(localized: "Up next: \(pick.title)") : "\(pick.kind): \(pick.title). \(pick.why)")
        .contextMenu {
          if !pick.upNext {
            if ticked {
              Button("Not done") { actions.send(card: pick.id, option: "done", undo: true, mac: item.mac) }
            } else {
              Button("Mark done") { actions.send(card: pick.id, option: "done", mac: item.mac) }
            }
          }
        }
      }
    }
    .padding(1)
    .background(BQ.surface, in: RoundedRectangle(cornerRadius: 18))
    .overlay { RoundedRectangle(cornerRadius: 18).strokeBorder(BQ.line, lineWidth: 1) }
    .clipShape(RoundedRectangle(cornerRadius: 18))
  }
}

/// The header's Mac button: its glyph with a dot, green when normal, amber asleep, red offline. It opens the Mac's settings.
private struct MacButton: View {
  @Environment(Shell.self) private var shell
  let home: HomeModel
  let feed: Feed

  var body: some View {
    if let mac = home.macState?.mac ?? home.macs.first {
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
        DesignIcon(mac.icon, size: 20).foregroundStyle(BQ.fg)
          .frame(width: 44, height: 44)
          .glass(in: Circle())
          .overlay(alignment: .bottomTrailing) {
            Circle().fill(dot.color).frame(width: 9, height: 9)
              .overlay { Circle().stroke(BQ.surface, lineWidth: 2) }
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

/// The Assistant tab's first screen: Home, or a debug build's card catalog.
struct HomeRoot: View {
  var body: some View {
    #if DEBUG
      if let key = HomeFixture.catalog {
        CardCatalog(key: key)
      } else {
        AssistantHome()
      }
    #else
      AssistantHome()
    #endif
  }
}
