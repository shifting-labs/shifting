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
#if DEBUG
  import ShiftingSync
  import SwiftUI

  /// `--ui-home <frame>` draws one of the Assistant Home design's phone frames on sample data; `--ui-cards <board>` draws one of its
  /// catalog boards (decide, hold, today, finished, tasks, taskEnds, stress). Times read 09:41 like the design's; `--ui-frozen`
  /// holds every clock and bar still for screenshots.
  enum HomeFixture {
    static func argument(_ name: String) -> String? {
      let arguments = ProcessInfo.processInfo.arguments
      return arguments.firstIndex(of: name).flatMap { arguments.indices.contains($0 + 1) ? arguments[$0 + 1] : nil }
    }

    static var frame: String? {
      argument("--ui-home")
    }

    /// The sample a frame draws.
    static var board: SampleHome.Board? {
      guard let frame else { return nil }
      return switch frame {
      case "clear", "caught": .clear
      case "quiet": .quiet
      case "first": .first
      case "ask3", "swGone", "swArea", "swPage": .review
      case "ask1", "ask4", "sw4": .question
      case "ask5", "ask6": .answered
      case "sw1", "sw2", "sw3", "sw6", "sw7", "sw8", "swOverlap", "swTaken": .swipe
      case "sw5": .calm
      case "stress": .stress
      default: SampleHome.Board(rawValue: frame) ?? .busy
      }
    }

    static var catalog: String? {
      argument("--ui-cards")
    }

    /// The card a swipe frame holds mid-drag, by its id on the Mac, and how far.
    static var swiped: String? {
      switch frame {
      case "sw1", "sw2": "pick:issue:owner/repo#61"
      case "sw4": "decision:q1"
      case "sw5": "pick:pr:p1"
      default: nil
      }
    }

    static var swipe: CGFloat {
      switch frame {
      case "sw1": -110
      case "sw2": 160
      case "sw4": -26
      case "sw5": -150
      default: 0
      }
    }

    /// How far a tab-swipe frame holds the window: 42 % of the way to Today, or the rubber band past Finished.
    static func pan(page: CGFloat) -> CGFloat? {
      switch frame {
      case "sw6": -0.42 * page
      case "sw8": -24
      default: nil
      }
    }

    /// `--ui-refresh` reads Home again each second, as a busy Mac's does under the user's finger.
    @MainActor static func refresh(_ sync: CompanionSyncService) async {
      guard ProcessInfo.processInfo.arguments.contains("--ui-refresh") else { return }
      while await (try? Task.sleep(for: .seconds(1))) != nil {
        for (address, data) in SampleData.reads(now: .now, board: board) where address.query == .assistantHome {
          sync.reads.adopt(ReadViewState(data: data, generatedAt: .distantFuture), query: address.query, macID: address.macID)
        }
      }
    }

    static let studio = SampleData.studio.uuidString.lowercased()

    @MainActor static func apply(memory: HomeMemory, store: AppStore, shell: Shell) {
      memory.frozen = ProcessInfo.processInfo.arguments.contains("--ui-frozen")
      guard let frame else { return }
      let now = Date.now
      switch frame {
      case "ask1":
        memory.headCard = "\(studio)/decision:q1"
        memory.asking = HomeMemory.Asking(key: "\(studio)/decision:q1", typed: "Why only the recent ones?")
      case "ask2":
        memory.tab = .today
        memory.asking = HomeMemory.Asking(key: "\(studio)/pick:pr:p1")
      case "ask3":
        memory.asking = HomeMemory.Asking(key: "\(studio)/result:rv1", finding: "finding-F-1")
      case "ask4":
        memory.headCard = "\(studio)/decision:q1"
        memory.asking = HomeMemory.Asking(key: "\(studio)/decision:q1")
        memory.pendingAsks["\(studio)/decision:q1"] = [HomeMemory.Pending(text: "Why only the recent ones?", at: now)]
      case "ask5":
        memory.headCard = "\(studio)/decision:q1"
        memory.asking = HomeMemory.Asking(key: "\(studio)/decision:q1")
      case "ask6":
        memory.headCard = "\(studio)/decision:q1"
      case "sheetJira":
        memory.sheet = HomeMemory.Sheet(mac: SampleData.studio, subject: CatalogData.jira)
      case "sheetNote":
        memory.sheet = HomeMemory.Sheet(mac: SampleData.studio, subject: CatalogData.note)
      case "refused", "refusedAgain", "unanswered":
        // A saved Tomorrow that failed: refused after the sample's Home was made, refused before it, or never answered.
        memory.tab = .today
        let key = "\(studio)/pick:pr:p1"
        memory.previewPhases[key] = .failed(option: "tomorrow", message: frame == "refused" ? "That pick is no longer on today's list"
          : frame == "refusedAgain" ? "This card has changed" : nil)
        memory.previewTravel[key] = AnswerTravel(iCloud: true, sentAt: now, deliveredAt: frame == "refused" ? now : now.addingTimeInterval(-60))
      case "todayBanner":
        memory.tab = .today
        // After Decide's first appear, which clears the banner.
        Task { @MainActor in memory.bannerSince = now.addingTimeInterval(-3) }
      case "finished", "sw8":
        memory.tab = .finished
      case "sw5", "sw7":
        memory.tab = .today
      case "swGone", "swArea", "swPage":
        // A second into a swipe, the card under the finger goes, as one answered on its Mac does; or another area or a page shows.
        Task { @MainActor in
          while !memory.swipeMoved {
            try? await Task.sleep(for: .milliseconds(50))
          }
          try? await Task.sleep(for: .seconds(1))
          switch frame {
          case "swArea": shell.select(.work)
          case "swPage": shell.show(TaskRoute(macID: SampleData.studio, taskID: SampleData.id(1)))
          default: memory.tab = .finished
          }
        }
      case "swOverlap", "swTaken":
        // After a card's swipe ends and before it has flown out, another swipe begins; or the card's own ✕ is held already.
        Task { @MainActor in
          while !memory.swipeMoved {
            try? await Task.sleep(for: .milliseconds(5))
          }
          while memory.swipeMoved {
            try? await Task.sleep(for: .milliseconds(5))
          }
          if frame == "swOverlap" {
            memory.swipeMoved = true
            try? await Task.sleep(for: .seconds(1))
            memory.swipeMoved = false
          } else if let mention = SampleHome.card("mn1", now: now), let dismiss = mention.dismiss {
            memory.holds = [HomeHold(key: "\(studio)/\(mention.id)", mac: SampleData.studio, subject: .card(mention), option: "dismiss", control: "dismiss",
                                     present: HomeHold.present(dismiss), past: dismiss.done, icon: "eye-off", hue: .grey, text: nil, findings: nil,
                                     startedAt: .now)]
          }
        }
      case "sw3":
        // Let go past the threshold: the Mention's row counts down with 4 s left, and the next card is the head.
        if let mention = SampleHome.card("mn1", now: now), let dismiss = mention.dismiss {
          memory.holds = [HomeHold(key: "\(studio)/\(mention.id)", mac: SampleData.studio, subject: .card(mention), option: "dismiss", control: HomeHold.swipe,
                                   present: HomeHold.present(dismiss), past: dismiss.done, icon: "eye-off", hue: .grey, text: nil, findings: nil,
                                   startedAt: now.addingTimeInterval(-1))]
        }
      case "taskOpen":
        memory.tab = .today
        if let row = CatalogData.row(0, mac: CatalogData.mac(0)) {
          memory.openTasks[row.id] = row
          // Its View conversation opens the task's page, which reads the task from the store.
          store.showFixtureTask(TaskSummary(id: row.row.taskID, macID: row.mac.id, title: row.row.title, repository: "owner/repo", agent: "Claude",
                                            status: .running, currentRequest: "", latestResult: nil, updatedAt: now, elapsedSeconds: 0,
                                            workspaceID: row.row.workspaceID))
        }
      default:
        break
      }
    }
  }

  /// The design's sample, decoded as a phone reads it, for the catalogs.
  @MainActor
  enum CatalogData {
    static var jira: HomeSubject {
      decode(["kind": "jira", "state": "open", "ref": "STOR-88", "title": "Manifest stats are missing for old tables", "author": NSNull(), "workspaceID": "app",
              "number": NSNull(), "taskID": NSNull(), "workItemID": NSNull(), "ticket": ["cloudID": SampleHome.ticketCloud, "issueID": "10088"]])!
    }

    static var note: HomeSubject {
      decode(["kind": "note", "state": "working", "ref": "catalog-notes.md", "title": "Docs to refresh after the migration", "author": NSNull(), "workspaceID": "app",
              "number": NSNull(), "taskID": NSNull(), "workItemID": "note-catalog", "ticket": NSNull()])!
    }

    static func decode<Value: Decodable>(_ json: [String: Any]) -> Value? {
      (try? JSONSerialization.data(withJSONObject: json)).flatMap { try? JSONDecoder().decode(Value.self, from: $0) }
    }

    static func mac(_ index: Int) -> MacBadge {
      MacBadge(id: index == 0 ? SampleData.studio : UUID(uuidString: String(format: "00000000-0000-4000-8000-%012d", 7000 + index))!, name: SampleHome.studioName,
               icon: "laptop", colorIndex: 0, online: true, needsUpdate: false, lastContact: .now)
    }

    static func card(_ key: String, mac: MacBadge, long: Bool = false, phase: CardPhase = .idle) -> HomeModel.Card? {
      SampleHome.card(key, now: .now, long: long).map { HomeModel.Card(mac: mac, card: $0, answer: nil, phase: phase) }
    }

    static func pick(_ key: String, mac: MacBadge, long: Bool = false) -> HomeModel.Item<HomePick>? {
      guard let json = SampleHome.picks(now: .now, long: long).first(where: { $0.key == key })?.pick, let pick: HomePick = decode(json) else { return nil }
      return HomeModel.Item(mac: mac, id: "\(mac.id.uuidString.lowercased())/\(pick.id)", value: pick)
    }

    static func row(_ index: Int, mac: MacBadge, stuck: Bool = false) -> HomeModel.Row? {
      let sample = SampleHome.running[index]
      var json: [String: Any] = ["id": "row:\(SampleData.id(sample.number))", "taskID": SampleData.id(sample.number), "workspaceID": "app", "title": sample.title,
                                 "step": sample.step, "startedAt": SampleData.ms(Date.now.addingTimeInterval(-sample.elapsed)), "stuck": NSNull(), "links": sample.links]
      if stuck {
        json["stuck"] = ["since": SampleData.ms(Date.now.addingTimeInterval(-18 * 60)),
                         "action": ["id": "restart", "label": "Restart", "done": "Restarted", "confirm": NSNull(), "opens": false]]
      }
      return decode(json).map { HomeModel.Row(mac: mac, row: $0, phase: .idle) }
    }

    /// A Home from the sample board, with the given cards and picks.
    static func home(cards: [HomeModel.Card], picks: [HomeModel.Item<HomePick>], done: Int, tomorrow: Int, board: SampleHome.Board = .busy, mac: MacBadge) -> HomeModel {
      let read: ReadAssistantHome? = decode(SampleHome.home(board, travel: false, now: .now))
      return HomeModel(macs: [mac], cards: cards, picks: picks, done: done, tomorrow: tomorrow,
                       yourDay: read?.yourDay.map { HomeModel.Item(mac: mac, id: "\(mac.id.uuidString.lowercased())/\($0.id)", value: $0) }, rows: [],
                       work: (read?.work ?? []).map { HomeModel.Item(mac: mac, id: "\(mac.id.uuidString.lowercased())/\($0.id)", value: $0) },
                       decisions: (read?.decisions ?? []).map { HomeModel.Item(mac: mac, id: "\(mac.id.uuidString.lowercased())/\($0.id)", value: $0) },
                       dimmed: false, loaded: true)
    }
  }

  /// One of the design's catalog boards: every card kind in queue order, the hold states, Today's windows, Finished, the Tasks states,
  /// and the long-text stress cards.
  struct CardCatalog: View {
    @Environment(AppStore.self) private var store
    @Environment(CompanionSyncService.self) private var sync
    @Environment(Overlays.self) private var overlays
    @Environment(Shell.self) private var shell
    @Environment(HomeMemory.self) private var memory
    let key: String

    var body: some View {
      let actions = HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory)
      ScrollView {
        VStack(alignment: .leading, spacing: 10) {
          switch key {
          case "decide": decide(actions)
          case "queue": queue(actions)
          case "hold": hold(actions)
          case "sending": sending(actions)
          case "today": today()
          case "finished": CatalogWindow(caption: "Decisions row expanded", setup: { $0.tab = .finished }) {
              CatalogData.home(cards: [], picks: [], done: 1, tomorrow: 1, board: .busy, mac: CatalogData.mac(0))
            }
          case "tasks": tasks()
          case "taskEnds": EndingTasks(actions: actions)
          case "stress": stress(actions)
          case "notice": notices()
          default: EmptyView()
          }
        }
        .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 18)
      }
      .background(Slate.background)
      .onAppear(perform: setUp)
    }

    private func caption(_ text: String) -> some View {
      Text(text).slateCaption().padding(.top, 12)
    }

    /// Every card kind in queue order, with Context opened and the reply's draft in its composer.
    static let decideGroups: [(String?, String)] = [("1 · Waiting on you · timed, least time left first", "ap2"), (nil, "ap1"), (nil, "q1"),
                                                    ("Context opened · Asked by + full text", "q1"), ("1 · Waiting on you · another person", "mn1"), (nil, "rp1"),
                                                    ("Reply · Edit puts the draft in the card’s composer", "rp1"), ("2 · Results to decide", "f1"), (nil, "s1"),
                                                    (nil, "rv1"), (nil, "od1"), (nil, "dr1"), ("3 · Next steps", "dl1"), ("4 · FYI", "fy1"),
                                                    ("Pull request · description opened, long", "f1"), ("Pull request · description opened, none", "od1")]

    private func decide(_ actions: HomeActions) -> some View {
      ForEach(Array(Self.decideGroups.enumerated()), id: \.offset) { index, entry in
        if let text = entry.0 {
          caption(text)
        }
        if let card = CatalogData.card(entry.1, mac: CatalogData.mac(index + 1)) {
          QueueCard(source: .decision(card), actions: actions, contextOpen: entry.0?.hasPrefix("Context opened") == true,
                    pullOpen: entry.0?.hasPrefix("Pull request · description opened") == true)
        }
      }
    }

    /// Each item of the waiting queue as its card draws it: Context opened on the first two, then Later's sheet.
    static let queueKeys = ["rr1", "ra1", "as1", "cr1", "cf1", "mr1", "mg1"]

    @ViewBuilder private func queue(_ actions: HomeActions) -> some View {
      ForEach(Array(Self.queueKeys.enumerated()), id: \.offset) { index, key in
        if let card = SampleHome.queued(key, now: .now) {
          QueueCard(source: .decision(HomeModel.Card(mac: CatalogData.mac(index + 1), card: card, answer: nil, phase: .idle)), actions: actions,
                    contextOpen: index < 2)
        }
      }
      caption("Later")
      if let card = SampleHome.queued("rr1", now: .now) {
        LaterSheet(card: card) { _ in }.frame(height: 420).background(Slate.background)
          .overlay { RoundedRectangle(cornerRadius: Slate.cardRadius).strokeBorder(Slate.border, lineWidth: 1) }
      }
    }

    /// The iCloud notice for each kind the design draws, and a long reason.
    @ViewBuilder private func notices() -> some View {
      let studio = SampleHome.studioName
      let rows: [(String, String, String)] = [
        ("Send failed", OutboxError.unavailable.localizedDescription, "\(studio) didn’t get “Only the 4 recent tables”. Your choice is kept."),
        ("Refresh failed", "", "Showing what \(studio) sent at 9:41."),
        ("Signed out", CloudKitConnectionError.signInNeeded.localizedDescription, "iCloud signed this iPhone out, so nothing new can arrive."),
        ("Mac needs an update", studio + CompanionSyncService.olderMac, studio + CompanionSyncService.olderMac),
        ("iCloud asked to wait · retries by itself", CloudKitConnectionError.temporarilyUnavailable.localizedDescription,
         "Too many updates at once. It tries again by itself at 9:47."),
        ("iCloud storage full", CloudKitConnectionError.storageFull.localizedDescription, "New requests can’t sync until there’s space on your iCloud account."),
        ("Can’t reach iCloud", CloudKitConnectionError.connectionFailed.localizedDescription,
         "This iPhone is offline or iCloud isn’t answering. Your taps wait here and send when it’s back."),
        ("Pairing problem", "\(studio) isn't confirming this iPhone.", "The pairing keys don’t match, maybe after a reset on the Mac."),
        ("Date and time wrong", PairingError.notYetValid.localizedDescription, "\(studio) rejects requests when the clock is more than 5 minutes out."),
        ("iPhone locked after a restart · clears on unlock", PairingError.keychainUnavailable.localizedDescription,
         "iCloud data stays encrypted until this iPhone is unlocked after a restart."),
        ("Long reason at 375 pt", "", "iCloud says the Shifting storage is full on the account signed in on Travel Mac in the upstairs office (MacBook Pro 14-inch). "
          + "Free up iCloud storage or remove old synced conversations on that Mac."),
      ]
      ForEach(rows, id: \.0) { caption, message, reason in
        self.caption(caption)
        SyncNoticeRow(kind: SyncNotice(message), reason: reason) {} close: {}
      }
    }

    @ViewBuilder private func hold(_ actions: HomeActions) -> some View {
      caption("Destructive · confirm before the hold")
      if let card = CatalogData.card("ap1", mac: CatalogData.mac(21)) {
        QueueCard(source: .decision(card), actions: actions, confirming: "deny")
      }
      caption("Sending · Undo 3s")
      if let card = CatalogData.card("q1", mac: CatalogData.mac(22)) {
        QueueCard(source: .decision(card), actions: actions)
      }
      ForEach(Array(foldedLines.enumerated()), id: \.offset) { _, entry in
        caption(entry.0)
        FoldedRow(line: entry.1, actions: actions)
      }
      caption("Start refused · the Mac’s reason")
      if let card = CatalogData.card("f1", mac: CatalogData.mac(32), phase: .failed(option: "fixChecks", message: "The development model on \(SampleHome.studioName) isn’t ready.")) {
        FoldedRow(line: .waiting(card), actions: actions)
      }
      caption("Start waits · Mac away")
      if let card = CatalogData.card("od1", mac: CatalogData.mac(33), phase: .queued(option: "rereview")) {
        FoldedRow(line: .waiting(card), actions: actions)
      }
      caption("Pick · Merging")
      if let pick = CatalogData.pick("p5", mac: CatalogData.mac(27)) {
        QueueCard(source: .pick(pick), actions: actions)
      }
      caption("Pick · Merged")
      if let line = foldedPick {
        FoldedRow(line: line, actions: actions)
      }
    }

    /// The Wi-Fi link design's sending rows: an answer on the link, through iCloud, slow, and waiting on an asleep Mac.
    @ViewBuilder private func sending(_ actions: HomeActions) -> some View {
      let shown = ["Sent · lingering", "iCloud · on its way", "iCloud · delivered", "iCloud · slow (after 30 s)", "Mac asleep when the hold ends"]
      ForEach(Array(foldedLines.filter { shown.contains($0.0) }.enumerated()), id: \.offset) { _, entry in
        caption(entry.0)
        FoldedRow(line: entry.1, actions: actions)
      }
    }

    private var foldedLines: [(String, FoldedLine)] {
      let now = Date.now
      var lines: [(String, FoldedLine)] = []
      if let hold = memory.hold("\(CatalogData.mac(23).id.uuidString.lowercased())/decision:q1") {
        lines.append(("Sent · lingering", .held(hold, .idle)))
      }
      if let hold = memory.hold("\(CatalogData.mac(29).id.uuidString.lowercased())/decision:q1") {
        lines.append(("iCloud · on its way", .held(hold, .sending(option: "choice.0"))))
      }
      if let hold = memory.hold("\(CatalogData.mac(30).id.uuidString.lowercased())/decision:q1") {
        lines.append(("iCloud · delivered", .held(hold, .sent(option: "choice.0", at: now))))
      }
      if let hold = memory.hold("\(CatalogData.mac(31).id.uuidString.lowercased())/decision:q1") {
        lines.append(("iCloud · slow (after 30 s)", .held(hold, .sending(option: "choice.0"))))
      }
      if let hold = memory.hold("\(CatalogData.mac(24).id.uuidString.lowercased())/decision:ap1") {
        lines.append(("Expanded", .held(hold, .idle)))
      }
      if let hold = memory.hold("\(CatalogData.mac(25).id.uuidString.lowercased())/decision:q1") {
        lines.append(("Mac asleep when the hold ends", .held(hold, .queued(option: "choice.0"))))
      }
      if let hold = memory.hold("\(CatalogData.mac(26).id.uuidString.lowercased())/decision:ap1") {
        lines.append(("Send failed", .held(hold, .failed(option: "allowOnce", message: nil))))
      }
      _ = now
      return lines
    }

    private var foldedPick: FoldedLine? {
      memory.hold("\(CatalogData.mac(28).id.uuidString.lowercased())/pick:pr:p5").map { .held($0, .idle) }
    }

    @ViewBuilder private func today() -> some View {
      let mac = CatalogData.mac(0)
      let picks = ["p1", "p3", "p4", "p2"].compactMap { CatalogData.pick($0, mac: mac) }
      let cards = ["q1", "ap1", "mn1", "rv1", "dr1", "fy1"].compactMap { CatalogData.card($0, mac: mac) }
      CatalogWindow(caption: "Head card and peeks", setup: { $0.tab = .today }) {
        CatalogData.home(cards: cards, picks: picks, done: 1, tomorrow: 1, mac: mac)
      }
      CatalogWindow(caption: "Re-review started · Up next fades in", setup: { memory in
        memory.tab = .today
        if let pick = CatalogData.pick("p1", mac: mac) {
          memory.holds = [Self.held(key: pick.id, mac: mac, subject: .pick(pick.value), option: "review", past: "Re-review started", icon: "play", hue: .blue, linger: 10)]
        }
      }) {
        var upNext = SampleHome.picks(now: .now).first { $0.key == "p1" }!.pick
        upNext["id"] = "pick:pr:p1n"
        upNext["upNext"] = true
        upNext["title"] = "Retry storage writes with a shared budget"
        upNext["why"] = "riley asked for your review before Friday"
        upNext["primary"] = ["id": "review", "label": "Start review", "done": "Review started", "confirm": NSNull(), "opens": false]
        let next: HomePick? = CatalogData.decode(upNext)
        return CatalogData.home(cards: cards, picks: [next.map { HomeModel.Item(mac: mac, id: "\(mac.id.uuidString.lowercased())/\($0.id)", value: $0) }].compactMap(\.self)
          + picks.dropFirst(), done: 1, tomorrow: 1, mac: mac)
      }
      CatalogWindow(caption: "New decision waiting · counting", setup: { memory in
        memory.tab = .today
        memory.bannerSince = Date.now.addingTimeInterval(-3)
      }) {
        CatalogData.home(cards: cards, picks: picks, done: 1, tomorrow: 1, mac: mac)
      }
      CatalogWindow(caption: "New decision waiting · paused while you ask", setup: { memory in
        memory.tab = .today
        memory.bannerSince = .now
        memory.bannerPaused = true
        memory.asking = HomeMemory.Asking(key: "\(mac.id.uuidString.lowercased())/pick:pr:p1")
      }) {
        CatalogData.home(cards: cards, picks: picks, done: 1, tomorrow: 1, mac: mac)
      }
      CatalogWindow(caption: "All caught up", setup: { $0.tab = .today }) {
        CatalogData.home(cards: [], picks: [], done: 3, tomorrow: 2, board: .clear, mac: mac)
      }
      CatalogWindow(caption: "Quiet day", setup: { $0.tab = .today }) {
        CatalogData.home(cards: [], picks: [], done: 0, tomorrow: 0, board: .quiet, mac: mac)
      }
    }

    @ViewBuilder private func tasks() -> some View {
      let mac = CatalogData.mac(0)
      caption("Rows")
      TaskCatalog(rows: (0 ..< 3).compactMap { CatalogData.row($0, mac: mac) }, open: [], failure: nil)
      caption("Open running card")
      TaskCatalog(rows: [CatalogData.row(0, mac: CatalogData.mac(31))].compactMap(\.self), open: [0], failure: nil)
      caption("Stop · confirm first")
      TaskCatalog(rows: [CatalogData.row(0, mac: CatalogData.mac(32))].compactMap(\.self), open: [0], failure: nil, stopping: SampleData.id(61))
      caption("Failed while open · moves to Decide when closed")
      if let row = CatalogData.row(0, mac: CatalogData.mac(33)), let card = CatalogData.card("f1", mac: CatalogData.mac(33)) {
        TaskCatalog(rows: [row], open: [0], failure: card)
      }
      caption("Looks stuck")
      TaskCatalog(rows: [CatalogData.row(2, mac: CatalogData.mac(34), stuck: true)].compactMap(\.self), open: [0], failure: nil)
    }

    @ViewBuilder private func stress(_ actions: HomeActions) -> some View {
      ForEach(Array(["q1", "ap1", "rv1"].enumerated()), id: \.offset) { index, key in
        caption(["Question", "Approval · under 2 min", "Review"][index])
        if let card = CatalogData.card(key, mac: CatalogData.mac(41 + index), long: true) {
          QueueCard(source: .decision(card), actions: actions)
        }
      }
      caption("Pick")
      if let pick = CatalogData.pick("p1", mac: CatalogData.mac(45), long: true) {
        QueueCard(source: .pick(pick), actions: actions)
      }
    }

    static func held(key: String, mac: MacBadge, subject: HomeHold.Subject, option: String, present: String? = nil, past: String, icon: String, hue: Hue,
                     linger: TimeInterval? = nil, left: TimeInterval = 3, open: Bool = false) -> HomeHold
    {
      var hold = HomeHold(key: key, mac: mac.id, subject: subject, option: option, control: option == "merge" ? "bprimary" : "o\(option)", present: present ?? past, past: past,
                          icon: icon, hue: hue, text: nil, findings: nil, startedAt: Date.now.addingTimeInterval(-(HomeHold.holdFor - left)))
      if let linger {
        hold.phase = .lingering(at: Date.now.addingTimeInterval(-(HomeHold.lingerFor - linger)))
      }
      hold.open = open
      return hold
    }

    /// The hold board's states, held still.
    private func setUp() {
      if key == "tasks" {
        // The open cards sit on stand-in Macs, so each needs the sample's task reads too.
        for index in 31 ... 34 {
          for sample in SampleHome.running {
            let query = ReadQuery.task(workspaceID: "app", taskID: SampleData.id(sample.number))
            if let data = try? JSONSerialization.data(withJSONObject: SampleHome.taskRead(sample, now: .now)), let read = try? ReadData.decode(data, query: query) {
              sync.reads.adopt(ReadViewState(data: read, generatedAt: .distantFuture), query: query, macID: CatalogData.mac(index).id)
            }
          }
        }
      }
      if key == "decide" {
        // The cards drawn with their description open read it from their own sample Mac.
        for (index, entry) in Self.decideGroups.enumerated() where entry.0?.hasPrefix("Pull request · description opened") == true {
          for (address, data) in SampleData.homePullRequestReads(now: .now) where address.macID == SampleData.studio {
            sync.reads.adopt(ReadViewState(data: data, generatedAt: .distantFuture), query: address.query, macID: CatalogData.mac(index + 1).id)
          }
        }
      }
      if key == "decide", let index = Self.decideGroups.firstIndex(where: { $0.0?.hasPrefix("Reply · Edit") == true }),
         let reply = SampleHome.card("rp1", now: .now)
      {
        memory.frozen = ProcessInfo.processInfo.arguments.contains("--ui-frozen")
        memory.asking = HomeMemory.Asking(key: "\(CatalogData.mac(index + 1).id.uuidString.lowercased())/\(reply.id)", typed: reply.draft, editing: true)
      }
      guard key == "hold" || key == "sending" else { return }
      memory.frozen = true
      var holds: [HomeHold] = []
      func id(_ mac: Int, _ card: String) -> String {
        "\(CatalogData.mac(mac).id.uuidString.lowercased())/\(card)"
      }
      if let q1 = SampleHome.card("q1", now: .now), let ap1 = SampleHome.card("ap1", now: .now),
         let p5 = CatalogData.pick("p5", mac: CatalogData.mac(27))
      {
        holds.append(Self.held(key: id(22, "decision:q1"), mac: CatalogData.mac(22), subject: .card(q1), option: "choice.0", past: "Sent: Only the 4 recent tables",
                               icon: "check", hue: .green))
        holds.append(Self.held(key: id(23, "decision:q1"), mac: CatalogData.mac(23), subject: .card(q1), option: "choice.0", past: "Sent: Only the 4 recent tables",
                               icon: "check", hue: .green, linger: 8))
        holds.append(Self.held(key: id(24, "decision:ap1"), mac: CatalogData.mac(24), subject: .card(ap1), option: "allowOnce", past: "Approved", icon: "shield-check",
                               hue: .green, linger: 10, open: true))
        holds.append(Self.held(key: id(25, "decision:q1"), mac: CatalogData.mac(25), subject: .card(q1), option: "choice.0", past: "Sent: Only the 4 recent tables",
                               icon: "check", hue: .green, linger: 10))
        holds.append(Self.held(key: id(26, "decision:ap1"), mac: CatalogData.mac(26), subject: .card(ap1), option: "allowOnce", past: "Approved", icon: "shield-check",
                               hue: .green, linger: 10))
        holds.append(Self.held(key: id(27, "pick:pr:p5"), mac: CatalogData.mac(27), subject: .pick(p5.value), option: "merge", past: "Merged", icon: "git-merge",
                               hue: .purple, left: 4))
        holds.append(Self.held(key: id(28, "pick:pr:p5"), mac: CatalogData.mac(28), subject: .pick(p5.value), option: "merge", past: "Merged", icon: "git-merge",
                               hue: .purple, linger: 10))
        // Through iCloud: on its way, then delivered after 11 s, and slow after 30 s.
        for (index, (sent, took)) in [(4.0, nil), (11.0, 11.0), (35.0, nil)].enumerated() {
          let mac = 29 + index
          holds.append(Self.held(key: id(mac, "decision:q1"), mac: CatalogData.mac(mac), subject: .card(q1), option: "choice.0", present: "Sending: Only the 4 recent tables",
                                 past: "Sent: Only the 4 recent tables", icon: "check", hue: .green, linger: took == nil ? 10 : 8))
          memory.previewTravel[id(mac, "decision:q1")] = AnswerTravel(iCloud: true, sentAt: Date.now.addingTimeInterval(-sent), deliveredAt: took.map { _ in .now },
                                                                      took: took)
        }
      }
      memory.holds = holds
    }
  }

  /// A window of its own: its own memory, so each catalog window keeps its own tab, banner and asking.
  private struct CatalogWindow: View {
    @Environment(AppStore.self) private var store
    @Environment(CompanionSyncService.self) private var sync
    @Environment(Overlays.self) private var overlays
    @Environment(Shell.self) private var shell
    let caption: String
    let setup: (HomeMemory) -> Void
    let home: () -> HomeModel
    @State private var memory = HomeMemory()
    @State private var ready = false

    init(caption: String, setup: @escaping (HomeMemory) -> Void, home: @escaping () -> HomeModel) {
      self.caption = caption
      self.setup = setup
      self.home = home
    }

    var body: some View {
      VStack(alignment: .leading, spacing: 16) {
        Text(caption).slateCaption().padding(.top, 12)
        if ready {
          UpFront(home: home(), actions: HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory))
        }
      }
      .environment(memory)
      .onAppear {
        memory.frozen = ProcessInfo.processInfo.arguments.contains("--ui-frozen")
        setup(memory)
        ready = true
      }
    }
  }

  /// Home's own Tasks on the sample, whose first task changes at a tap, as its Mac's next Home or task read would say.
  private struct EndingTasks: View {
    @Environment(AppStore.self) private var store
    @Environment(CompanionSyncService.self) private var sync
    @Environment(HomeMemory.self) private var memory
    let actions: HomeActions

    var body: some View {
      HStack {
        Button("Finish") { end(failed: false) }
        Button("Fail") { end(failed: true) }
        Button("Run again") { read { _ in } }
        Button("Next turn") { turn(SampleData.id(99)) }
        Button("No read") { turn(nil) }
      }
      .font(.footnote).frame(minHeight: 44)
      // The catalogs' own sample has no tasks.
      .onAppear { read { _ in } }
      TasksSection(home: Feed(store: store, sync: sync).home(memory: memory), actions: actions)
    }

    private func end(failed: Bool) {
      let task = SampleData.id(41)
      read { home in
        home["rows"] = (home["rows"] as? [[String: Any]])?.filter { $0["taskID"] as? String != task }
        if failed, var cards = home["cards"] as? [[String: Any]], var card = cards.first {
          card.merge(["id": "notice:failed:\(task)", "kind": "failed", "taskID": task, "verdict": "The last turn failed: the catalog tests stopped.", "facts": [], "links": [],
                      "command": NSNull(), "deadline": NSNull(), "since": SampleData.ms(.now),
                      "options": [["id": "retry", "label": "Retry", "done": "Retried", "confirm": NSNull(), "opens": false]]] as [String: Any]) { $1 }
          cards.append(card)
          home["cards"] = cards
        }
      }
    }

    /// The task's own read, in this turn or missing, as while it loads.
    private func turn(_ id: String?) {
      let query = ReadQuery.task(workspaceID: "app", taskID: SampleData.id(41))
      var state = ReadViewState()
      if let id {
        var task = SampleHome.taskRead(SampleHome.running[0], now: .now)
        task["currentTurn"] = (task["currentTurn"] as? [String: Any])?.merging(["turnID": id]) { $1 }
        state.data = (try? JSONSerialization.data(withJSONObject: task)).flatMap { try? ReadData.decode($0, query: query) }
        state.generatedAt = .distantFuture
      }
      sync.reads.adopt(state, query: query, macID: SampleData.studio)
    }

    private func read(_ change: (inout [String: Any]) -> Void) {
      var home = SampleHome.home(.busy, travel: false, now: .now)
      change(&home)
      guard let json = try? JSONSerialization.data(withJSONObject: home), let data = try? ReadData.decode(json, query: .assistantHome) else {
        assertionFailure("The ending task's Home read does not decode")
        return
      }
      sync.reads.adopt(ReadViewState(data: data, generatedAt: .distantFuture), query: .assistantHome, macID: SampleData.studio)
    }
  }

  /// The Tasks section's states: rows, an open running card, its Stop confirm, failed while open, and looking stuck.
  private struct TaskCatalog: View {
    @Environment(AppStore.self) private var store
    @Environment(CompanionSyncService.self) private var sync
    @Environment(Overlays.self) private var overlays
    @Environment(Shell.self) private var shell
    let rows: [HomeModel.Row]
    let open: Set<Int>
    let failure: HomeModel.Card?
    var stopping: String?
    @State private var memory = HomeMemory()

    var body: some View {
      let actions = HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory)
      SlateCard {
        ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
          if index > 0 {
            SlateDivider()
          }
          if open.contains(index) {
            RunningCard(row: row, failed: failure != nil, failure: failure, actions: actions, stopping: stopping)
          } else {
            RunningRow(row: row) {}
          }
        }
      }
      .environment(memory)
      .onAppear { memory.frozen = ProcessInfo.processInfo.arguments.contains("--ui-frozen") }
    }
  }
#endif
