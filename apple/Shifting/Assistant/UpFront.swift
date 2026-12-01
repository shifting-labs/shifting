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

/// What the Up front window shows of each queue: the lines folded after an action, and the open items, the head first.
@MainActor
struct HomeQueues {
  let cards: [HomeModel.Card]
  let picks: [HomeModel.Item<HomePick>]
  /// Lingering holds, swiped ones still counting, and queued or failed answers, as one-line rows, in the order they were tapped.
  let cardLines: [FoldedLine]
  let pickLines: [FoldedLine]
  /// Decisions swiped away whose hold still counts: Decide still has them until it ends.
  let swiping: Int
  let done: Int
  let tomorrow: Int
  /// Held actions that failed, by key: their lines stay until they are cleared or sent again.
  let failed: Set<String>
  /// A pick's action just went, so the pick that took its place is still new.
  let sentPick: Bool

  /// `phase`: where a held action's answer stands once its Mac's newest read no longer lists its card or pick. `ended`: whether it
  /// failed on an earlier day.
  init(home: HomeModel, memory: HomeMemory, phase: (HomeHold) -> CardPhase = { _ in .idle }, ended: (HomeHold) -> Bool = { _ in false }) {
    // A tapped action counts down on its card; a swiped one folds into its row at once. A pick that has become a Decide card has that
    // card's id, and its line must not hide the card, nor the other way round.
    let held = memory.holds.filter { hold in
      (hold.phase != .holding || hold.swiped) && !ended(hold)
        && !(hold.isPick ? home.cards.contains { $0.id == hold.key } : home.picks.contains { $0.id == hold.key })
    }
    let lingering = Set(held.map(\.key))
    func waits(_ phase: CardPhase) -> Bool {
      switch phase {
      case .queued, .failed: true
      default: false
      }
    }
    var cards = home.cards.filter { !lingering.contains($0.id) && !waits($0.phase) }
    if let head = memory.headCard, let index = cards.firstIndex(where: { $0.id == head }) {
      cards.insert(cards.remove(at: index), at: 0)
    }
    var picks = home.picks.filter { !lingering.contains($0.id) && !waits($0.phase) }
    if let head = memory.headPick, let index = picks.firstIndex(where: { $0.id == head }) {
      picks.insert(picks.remove(at: index), at: 0)
    }
    self.cards = cards
    self.picks = picks
    // A line whose card or pick is gone still says when its action failed or waits; one on its way or taken says what was done.
    let lines = held.map { hold -> FoldedLine in
      if !hold.merges, let listed = hold.isPick ? home.picks.first(where: { $0.id == hold.key })?.phase : home.cards.first(where: { $0.id == hold.key })?.phase {
        return .held(hold, listed)
      }
      let gone = phase(hold)
      return .held(hold, waits(gone) ? gone : .idle)
    }
    cardLines = zip(held, lines).filter { !$0.0.isPick }.map(\.1)
      + home.cards.filter { waits($0.phase) && !lingering.contains($0.id) }.map { .waiting($0) }
    pickLines = zip(held, lines).filter(\.0.isPick).map(\.1)
      + home.picks.filter { waits($0.phase) && !lingering.contains($0.id) }.map { .waitingPick($0) }
    let failed = Set(lines.compactMap { line -> String? in
      if case let .held(hold, .failed) = line, hold.phase != .holding {
        return hold.key
      }
      return nil
    })
    self.failed = failed
    swiping = held.filter { $0.phase == .holding && !$0.isPick }.count
    // A pick whose action just went counts at once, before its Mac's next read does.
    let sentPicks = held.filter { $0.isPick && $0.phase != .holding && !failed.contains($0.key) }
    sentPick = !sentPicks.isEmpty
    let sent = sentPicks.filter { hold in !home.work.contains { $0.id == hold.key } }
    done = home.done + sent.filter { !["tomorrow", "less", "dismiss"].contains($0.option) }.count
    tomorrow = home.tomorrow + sent.filter { ["tomorrow", "less"].contains($0.option) }.count
  }
}

/// A folded row: a held action's past tense, or an answer waiting on its Mac or failed.
enum FoldedLine: Identifiable {
  /// A held action once sent, with where its answer stands: lingering, or waiting on its Mac, or failed.
  case held(HomeHold, CardPhase)
  case waiting(HomeModel.Card)
  case waitingPick(HomeModel.Item<HomePick>)

  var id: String {
    switch self {
    case let .held(hold, _): hold.key
    case let .waiting(card): card.id
    case let .waitingPick(pick): pick.id
    }
  }
}

extension HomeMemory.Tab {
  static let order: [Self] = [.decide, .today, .finished]

  var index: Int {
    Self.order.firstIndex(of: self) ?? 0
  }

  static func at(_ index: Int) -> Self? {
    order.indices.contains(index) ? order[index] : nil
  }
}

/// Home's Up front window, first under the header: Decide, Today and Finished, with their counts. Decide and Today are queues, Decide
/// with two open cards and Today with one; Finished lists the last day. A swipe that starts off a card moves between the tabs: the
/// content and the tab's pill follow the finger, half the width or a flick switches, and either end gives a little and springs back.
struct UpFront: View {
  @Environment(HomeMemory.self) private var memory
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let home: HomeModel
  let actions: HomeActions
  /// How far the shown tab's content follows the finger; the tab beside it comes in from that side.
  @State private var pan: CGFloat = 0
  @State private var width: CGFloat = 0
  @State private var height: CGFloat = 0
  /// The open cards' frames: a swipe that starts on one moves the card instead.
  @State private var cardFrames: [String: CGRect] = [:]

  var body: some View {
    let queues = HomeQueues(home: home, memory: memory, phase: actions.phase, ended: actions.ended)
    let tab = shown(queues)
    let page = width + 16
    let beside = pan == 0 ? nil : HomeMemory.Tab.at(tab.index + (pan < 0 ? 1 : -1))
    VStack(alignment: .leading, spacing: 10) {
      tabs(queues, shown: tab, page: page)
      ZStack(alignment: .topLeading) {
        content(tab, queues: queues, main: true).offset(x: pan)
        if let beside {
          content(beside, queues: queues, main: false).offset(x: pan + (pan < 0 ? page : -page))
            .allowsHitTesting(false).accessibilityHidden(true)
        }
      }
    }
    .id("upfront")
    .onGeometryChange(for: CGSize.self) { $0.size } action: { size in
      let width = size.width
      self.width = width
      height = size.height
      #if DEBUG
        // A design capture poses the window mid-swipe.
        if let posed = HomeFixture.pan(page: width + 16) {
          pan = posed
        }
      #endif
    }
    .coordinateSpace(.named(Self.space))
    .modifier(tabSwipe(tab, page: page))
    .onChange(of: queues.cards.count + queues.swiping) { before, count in arrived(before: before, count: count, tab: tab, queues: queues) }
    .onChange(of: tab, initial: true) { _, tab in
      if tab == .decide {
        memory.seenDecisions = queues.cards.count
        memory.bannerSince = nil
      }
    }
    // A failed line whose answer turns out to have gone through lingers like any other.
    .onChange(of: queues.failed) { before, after in before.subtracting(after).forEach(actions.delivered) }
    .onChange(of: memory.holds.filter(actions.ended).map(\.key), initial: true) { _, ended in
      memory.holds.removeAll { ended.contains($0.key) && $0.phase != .holding }
    }
    .onChange(of: actions.countingListings()) { actions.recheck() }
    .onChange(of: isAskingPick) { _, asking in
      // The banner waits while the user asks about a pick, and starts its 10 s again when they leave it.
      guard memory.bannerSince != nil else { return }
      memory.bannerPaused = asking
      if !asking {
        memory.bannerSince = .now
      }
    }
  }

  static let space = "upfront"

  private func content(_ tab: HomeMemory.Tab, queues: HomeQueues, main: Bool) -> some View {
    VStack(alignment: .leading, spacing: 10) {
      switch tab {
      case .decide: decide(queues, main: main)
      case .today: today(queues, main: main)
      case .finished: FinishedTab(home: home, actions: actions)
      }
    }
    .frame(maxWidth: .infinity, alignment: .topLeading)
  }

  private var isAskingPick: Bool {
    memory.asking.map { key in home.picks.contains { $0.id == key.key } } ?? false
  }

  /// The user's tab, else Decide while anything waits there, or while the last answer settles, else Today.
  private func shown(_ queues: HomeQueues) -> HomeMemory.Tab {
    memory.tab ?? (queues.cards.isEmpty && queues.swiping == 0 && !memory.settling ? .today : .decide)
  }

  /// A new decision while Today shows starts the banner; never a switch. The last decision answered says so, then Today opens.
  private func arrived(before: Int, count: Int, tab: HomeMemory.Tab, queues: HomeQueues) {
    // Decisions that arrive while Decide shows are seen, so its dot only marks ones that came while elsewhere.
    if tab == .decide {
      memory.seenDecisions = queues.cards.count
    }
    if count > before, tab == .today, memory.bannerSince == nil {
      memory.bannerSince = .now
      memory.bannerPaused = isAskingPick
    }
    if count == 0, before > 0, tab == .decide, !queues.cardLines.isEmpty {
      memory.settling = true
      Task { @MainActor in
        try? await Task.sleep(for: .seconds(1.4))
        memory.settling = false
        if memory.tab != .finished {
          memory.tab = nil
        }
      }
    }
  }

  // MARK: Tab swipe

  /// Never on a card, while the composer is in a card, or while a hold counts down; SidewaysSwipe keeps clear of the screen's left
  /// edge (iOS's back).
  private func tabSwipe(_ tab: HomeMemory.Tab, page: CGFloat) -> SidewaysSwipe {
    SidewaysSwipe { start in
      // The window sits 16 points in, so 4 points into it is 20 from the screen's edge.
      // The pan sees touches beyond the window too, such as on Tasks below it, which never switch the tabs.
      let blocked = memory.asking != nil || memory.holds.contains { $0.phase == .holding } || start.x < 4 || page <= 16
        || !CGRect(x: 0, y: 0, width: width, height: height).contains(start) || cardFrames.values.contains { $0.contains(start) }
      if !blocked {
        memory.swipeMoved = true
      }
      return !blocked
    } changed: { dx in
      let atEnd = (tab.index == 0 && dx > 0) || (tab.index == HomeMemory.Tab.order.count - 1 && dx < 0)
      pan = atEnd ? dx * 0.2 : max(-page, min(page, dx))
    } ended: { dx, velocity in
      Task { @MainActor in
        try? await Task.sleep(for: .milliseconds(100))
        memory.swipeMoved = false
      }
      let moved = -dx / page
      let flick = abs(velocity) > 500 && abs(moved) > 0.08 && (velocity < 0) == (dx < 0)
      guard abs(moved) > 0.5 || flick, let next = HomeMemory.Tab.at(tab.index + (moved > 0 ? 1 : -1)) else {
        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.2)) { pan = 0 }
        return
      }
      UIImpactFeedbackGenerator(style: .light).impactOccurred()
      if reduceMotion {
        land(next)
        return
      }
      // The tab beside slides the rest of the way in; then it is the shown one, where it already sits.
      withAnimation(.easeOut(duration: 0.2)) {
        pan = moved > 0 ? -page : page
      } completion: {
        land(next)
      }
    }
  }

  private func land(_ next: HomeMemory.Tab) {
    var instant = Transaction()
    instant.disablesAnimations = true
    withTransaction(instant) {
      memory.tab = next
      memory.bannerSince = next == .decide ? nil : memory.bannerSince
      pan = 0
    }
  }

  private func select(_ tab: HomeMemory.Tab) {
    withAnimation(reduceMotion ? nil : .easeOut(duration: 0.2)) {
      memory.tab = tab
      memory.bannerSince = tab == .decide ? nil : memory.bannerSince
    }
  }

  /// Keeps an open card's frame, so a swipe on it moves the card and not the window.
  private func swipesItself(_ view: some View, id: String, main: Bool) -> some View {
    view
      .onGeometryChange(for: CGRect.self) { $0.frame(in: .named(Self.space)) } action: { frame in
        if main {
          cardFrames[id] = frame
        }
      }
      .onDisappear { cardFrames[id] = nil }
  }

  // MARK: Tabs

  private func tabs(_ queues: HomeQueues, shown: HomeMemory.Tab, page: CGFloat) -> some View {
    let total = queues.done + queues.picks.count
    let rows: [(HomeMemory.Tab, String, String, Hue, String?)] = [
      (.decide, String(localized: "Decide"), "scale", .amber, queues.cards.isEmpty ? nil : "\(queues.cards.count)"),
      (.today, String(localized: "Today"), "sun", .blue, total == 0 ? nil : "\(queues.done)/\(total)"),
      (.finished, String(localized: "Finished"), "history", .green, home.decisions.isEmpty ? nil : "\(home.decisions.count)"),
    ]
    // The pill follows the finger; past either end it gives a little and narrows.
    let position = CGFloat(shown.index) - (page > 0 ? pan / page : 0)
    let atEnd = position < 0 || position > CGFloat(HomeMemory.Tab.order.count - 1)
    let narrow = atEnd ? min(10, abs(pan) * 10 / 24) : 0
    return HStack(spacing: 2) {
      ForEach(rows, id: \.0) { tab, label, icon, hue, count in
        let selected = tab == shown
        Button { select(tab) } label: {
          HStack(spacing: 5) {
            DesignIcon(icon, size: 16).foregroundStyle(hue.color)
            Text(label).lineLimit(1).fontWeight(selected ? .semibold : .medium)
            if let count {
              Text(count).fontWeight(.medium).foregroundStyle(SH.fg2).monospacedDigit().fixedSize()
            }
          }
          .shFont(14, 18, relativeTo: .subheadline).foregroundStyle(SH.fg)
          .padding(.horizontal, 4)
          .frame(maxWidth: .infinity, minHeight: 44)
          .overlay(alignment: .topTrailing) {
            if tab == .decide, !selected, queues.cards.count > memory.seenDecisions {
              Circle().fill(SH.color(0xBF8700, 0xEAC479)).frame(width: 7, height: 7).padding(.top, 7).padding(.trailing, 8)
                .accessibilityLabel("new")
            }
          }
          .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label + (count.map { ", \($0)" } ?? ""))
        .accessibilityAddTraits(selected ? [.isSelected, .isButton] : .isButton)
        .accessibilityActions {
          if let next = HomeMemory.Tab.at(shown.index + 1) {
            Button(String(localized: "Next tab")) { select(next) }
          }
          if let previous = HomeMemory.Tab.at(shown.index - 1) {
            Button(String(localized: "Previous tab")) { select(previous) }
          }
        }
      }
    }
    .background(alignment: .leading) {
      GeometryReader { geometry in
        let width = (geometry.size.width - 4) / 3
        RoundedRectangle(cornerRadius: 13).fill(HomeInk.selectedTab).shadow(color: .black.opacity(0.12), radius: 1.5, y: 1)
          .frame(width: max(0, width - narrow), height: geometry.size.height)
          .offset(x: position * (width + 2))
      }
    }
    .padding(3)
    .background(SH.pill, in: RoundedRectangle(cornerRadius: 16))
    // Three names with counts share the width; past this size they would no longer fit.
    .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    .accessibilityElement(children: .contain)
    .accessibilityLabel("Up front")
  }

  // MARK: Decide

  /// Decide shows the first two cards in full; the one after them peeks.
  static let shownCards = 2

  @ViewBuilder private func decide(_ queues: HomeQueues, main: Bool) -> some View {
    let count = queues.cards.count
    if count > 0 {
      QueueHead(text: count == 1 ? String(localized: "1 of 1") : String(localized: "1–2 of \(count)"))
    }
    ForEach(queues.cardLines) { FoldedRow(line: $0, actions: actions) }
    if count > 0 {
      ForEach(queues.cards.prefix(Self.shownCards)) { card in
        swipesItself(QueueCard(source: .decision(card), showsMac: home.showsMacNames, actions: actions), id: card.id, main: main)
      }
      if count > Self.shownCards {
        let next = queues.cards[Self.shownCards].card
        NextPeek(label: next.kind.label, icon: next.kind.icon, hue: next.kind.hue, text: next.verdict,
                 more: count > Self.shownCards + 1 ? "+\(count - Self.shownCards - 1)" : nil)
      }
    } else if queues.swiping == 0 {
      QueueNote(icon: "check", hue: .green, title: queues.cardLines.isEmpty && !memory.settling ? String(localized: "Nothing to decide right now.")
        : String(localized: "All decided. Today is next."))
    }
  }

  // MARK: Today

  @ViewBuilder private func today(_ queues: HomeQueues, main: Bool) -> some View {
    if let since = memory.bannerSince, let next = queues.cards.first {
      BackBanner(verdict: next.card.verdict, since: since, paused: memory.bannerPaused) {
        memory.bannerSince = nil
      } go: {
        select(.decide)
      } ended: {
        memory.tab = .decide
        memory.bannerSince = nil
      }
    }
    if let head = queues.picks.first {
      QueueHead(text: [String(localized: "1 of \(queues.picks.count)"), queues.done > 0 ? String(localized: "\(queues.done) done") : nil,
                       queues.tomorrow > 0 ? String(localized: "\(queues.tomorrow) tomorrow") : nil].compactMap(\.self).joined(separator: " · "))
      ForEach(queues.pickLines) { FoldedRow(line: $0, actions: actions) }
      // The pick that took the head after the one before it finished, tinted until the next action.
      let fresh = head.value.upNext && queues.sentPick
      swipesItself(QueueCard(source: .pick(head), fresh: fresh, showsMac: home.showsMacNames, actions: actions), id: head.id, main: main).id(head.id)
        .transition(reduceMotion ? .identity : .opacity.animation(.easeOut(duration: 0.4)))
      let peeks = Array(queues.picks.dropFirst().prefix(2))
      if !peeks.isEmpty {
        VStack(spacing: 0) {
          ForEach(peeks) { pick in
            Button {
              withAnimation(reduceMotion ? nil : .easeOut(duration: 0.2)) { memory.headPick = pick.id }
            } label: {
              PeekLine(label: pick.value.reason.label, icon: pick.value.reason.icon, hue: pick.value.reason.hue, text: pick.value.title,
                       trailing: pick.value.since.map { Feed.waited(Date(milliseconds: $0)) })
            }
            .buttonStyle(.plain)
            .accessibilityLabel("\(pick.value.reason.label): \(pick.value.title)")
          }
          if queues.picks.count > 3 {
            Text("+\(queues.picks.count - 3) more today · they move up as you finish")
              .shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
              .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 4).padding(.top, 2)
          }
        }
        .padding(.top, -4)
      }
    } else if queues.done + queues.tomorrow > 0 {
      ForEach(queues.pickLines) { FoldedRow(line: $0, actions: actions) }
      QueueHead(text: [queues.done > 0 ? String(localized: "\(queues.done) finished") : nil, queues.tomorrow > 0 ? String(localized: "\(queues.tomorrow) tomorrow") : nil]
        .compactMap(\.self).joined(separator: " · "))
      if let day = home.yourDay {
        YourDayCard(item: day, actions: actions)
      }
    } else {
      ForEach(queues.pickLines) { FoldedRow(line: $0, actions: actions) }
      QueueNote(icon: "sun", hue: .blue, title: String(localized: "Nothing to decide, nothing picked."), sub: String(localized: "A quiet day loses nothing."))
    }
  }
}

/// "1 of 4 · 1 done": where the queue stands.
struct QueueHead: View {
  let text: String

  var body: some View {
    Text(text).shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2).monospacedDigit()
      .padding(.horizontal, 2).padding(.top, 2)
      .frame(maxWidth: .infinity, alignment: .leading)
  }
}

/// An empty queue's note: a tinted tile, a line, and a quieter one.
struct QueueNote: View {
  let icon: String
  let hue: Hue
  let title: String
  var sub: String?

  var body: some View {
    VStack(spacing: 8) {
      DesignIcon(icon, size: 22).foregroundStyle(hue.color)
        .frame(width: 44, height: 44).background(hue.tint(0.17), in: RoundedRectangle(cornerRadius: 13))
      Text(title).shFont(17, 22, weight: .medium, relativeTo: .headline).foregroundStyle(SH.fg).multilineTextAlignment(.center)
      if let sub {
        Text(sub).shFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2).multilineTextAlignment(.center)
      }
    }
    .frame(maxWidth: .infinity)
    .padding(.horizontal, 16).padding(.top, 28).padding(.bottom, 24)
    .accessibilityElement(children: .combine)
  }
}

/// The next card under the open ones: "↳ Next", its kind, its verdict on one line, and how many more wait.
struct NextPeek: View {
  let label: String
  let icon: String
  let hue: Hue
  let text: String
  let more: String?

  var body: some View {
    HStack(spacing: 7) {
      DesignIcon("corner-down-right", size: 14).foregroundStyle(SH.fg2)
      Text("Next").shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2).fixedSize()
      SmallPill(label: label, icon: icon, hue: hue)
      Text(text).shFont(14, 19, relativeTo: .subheadline).foregroundStyle(SH.fg).lineLimit(1).truncationMode(.tail)
        .frame(maxWidth: .infinity, alignment: .leading)
      if let more {
        Text(more).shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2).monospacedDigit().fixedSize()
      }
    }
    .padding(.horizontal, 4).frame(minHeight: 44)
    .padding(.top, -4)
    // One line of fixed pieces; past this size they would push the whole page wider than the screen.
    .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    .accessibilityElement(children: .combine)
  }
}

/// A peeked pick under the head: one line, a tap makes it the head.
struct PeekLine: View {
  let label: String
  let icon: String
  let hue: Hue
  let text: String
  let trailing: String?

  var body: some View {
    HStack(spacing: 7) {
      DesignIcon("corner-down-right", size: 14).foregroundStyle(SH.fg2)
      SmallPill(label: label, icon: icon, hue: hue)
      Text(text).shFont(14, 19, relativeTo: .subheadline).foregroundStyle(SH.fg).lineLimit(1).truncationMode(.tail)
        .frame(maxWidth: .infinity, alignment: .leading)
      if let trailing {
        Text(trailing).shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2).fixedSize()
      }
    }
    .padding(.horizontal, 4).frame(minHeight: 44)
    .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    .contentShape(Rectangle())
  }
}

/// A 20-point pill: icon and label in the kind's colour.
struct SmallPill: View {
  let label: String
  let icon: String
  let hue: Hue

  var body: some View {
    HStack(spacing: 4) {
      DesignIcon(icon, size: 12)
      Text(label).lineLimit(1)
    }
    .shFont(12, 16, weight: .medium, relativeTo: .caption).foregroundStyle(hue.color)
    .padding(.horizontal, 7).frame(minHeight: 20)
    .background(hue.tint(0.17), in: Capsule())
    .fixedSize()
  }
}

/// A new decision while Today shows: its verdict, "back to Decide in 7s", Stay here and Go now, and an amber bar draining 10 s;
/// it waits while the user asks about a pick.
struct BackBanner: View {
  @Environment(HomeMemory.self) private var memory
  let verdict: String
  let since: Date
  let paused: Bool
  let stay: () -> Void
  let go: () -> Void
  let ended: () -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: 6) {
      HStack(spacing: 6) {
        DesignIcon("scale", size: 14).foregroundStyle(Hue.amber.color)
        Text("New decision waiting").fontWeight(.medium)
        Spacer(minLength: 0)
        TimelineView(.periodic(from: since, by: 1)) { context in
          let left = max(0, Int((10 - (memory.frozenAt ?? context.date).timeIntervalSince(since)).rounded(.up)))
          Text(paused ? String(localized: "paused while you ask") : String(localized: "back to Decide in \(left)s")).foregroundStyle(SH.fg2).monospacedDigit()
            .task(id: left) {
              if left == 0, !paused, !memory.frozen {
                ended()
              }
            }
        }
      }
      .shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg)
      Text(verdict).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg).lineLimit(2)
        .frame(maxWidth: .infinity, alignment: .leading)
      HStack(spacing: 6) {
        Spacer(minLength: 0)
        Button(action: stay) {
          Text("Stay here").padding(.horizontal, 14).frame(minHeight: 44)
            .background(SH.surface, in: Capsule()).overlay { Capsule().strokeBorder(SH.color(0xE3D6B0, 0x5B5036), lineWidth: 1) }
        }
        Button(action: go) {
          Text("Go now").foregroundStyle(SH.inverse).padding(.horizontal, 16).frame(minHeight: 44).background(SH.fg, in: Capsule())
        }
      }
      .buttonStyle(.plain)
      .shFont(14.5, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.fg)
    }
    .padding(.horizontal, 12).padding(.vertical, 10)
    .background(SH.color(0xFBF3DF, 0x3D3524), in: RoundedRectangle(cornerRadius: 16))
    .overlay(alignment: .bottom) {
      if paused {
        Rectangle().fill(Hue.amber.color).frame(height: 3)
      } else {
        DrainBar(start: since, duration: 10, color: Hue.amber.color)
      }
    }
    .clipShape(RoundedRectangle(cornerRadius: 16))
    .accessibilityElement(children: .contain)
  }
}
