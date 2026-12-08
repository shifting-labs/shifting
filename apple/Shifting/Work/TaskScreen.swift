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

/// A task as a conversation: each turn's request, its steps, the agent's final message and what it delivered, oldest first and
/// opened at the latest; the Home card it waits on or finished with at the end; a dock while it runs; the composer to steer or
/// follow up.
struct TaskScreen: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(HomeMemory.self) private var memory
  @Environment(TaskActivities.self) private var activities
  @Environment(\.dismiss) private var dismiss
  let route: TaskRoute
  /// The turns before which earlier pages were asked for, oldest last.
  @State private var earlier: [String] = []
  /// Failed sends whose banner was closed.
  @State private var closed: Set<UUID> = []
  /// How tall the banner, dock and composer float over the page's end.
  @State private var chrome: CGFloat = 98
  /// The running step's own row shows above the dock and composer.
  @State private var liveSeen = true

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let mac = feed.mac(route.macID)
    if let task = store.tasks.first(where: { $0.macID == route.macID && $0.id == route.taskID }) ?? route.task {
      let page = TaskPage(task: task, feed: feed, sync: sync, memory: memory, earlier: earlier)
      let items = items(page, task: task, mac: mac)
      // The dock's step line times the newest running step while that step's row is out of sight. An older Mac's step may have no
      // row here, and then the line stays.
      let listed = page.liveStep.map { step in items.contains { $0.id == step.id } } ?? false
      let away = listed && !liveSeen
      let dockStep = page.running && page.offline == nil && (away || !listed) ? page.liveStep : nil
      let bottom = ConversationColumn.end(chrome: chrome, dock: page.plan != nil || (dockStep != nil && !listed),
                                          banner: page.failed.contains { !closed.contains($0.id) } || Self.fixtureFailed(store) != nil)
      ScrollViewReader { scroller in
        ScrollView {
          VStack(alignment: .leading, spacing: 16) {
            if let gap = page.gap {
              PageGapView(gap: gap, mac: mac, addresses: page.addresses, gone: Self.gone(mac))
            }
            ConversationColumn(items: items, dimmed: page.offline != nil, viewChanges: { viewChanges(item: $0, page: page, task: task) }, bottom: bottom,
                               watch: listed ? page.liveStep.map { step in (id: step.id, covered: chrome, seen: { liveSeen = $0 }) } : nil)
          }
          .padding(.horizontal, 16).padding(.top, 8)
        }
        .modifier(OpensAtTheEnd())
        .scrollDismissesKeyboard(.interactively)
        .modifier(KeepsEditingFieldVisible(scroller: scroller))
        .showsTheEnd(scroller, loaded: !items.isEmpty, bottom: bottom)
      }
      .safeAreaInset(edge: .top, spacing: 0) {
        ConversationHeader(back: back, title: task.title) { status(page, task: task, mac: mac, feed: feed) } more: { more(task, page: page, mac: mac) }
          .background(Slate.background)
      }
      .overlay(alignment: .bottom) {
        VStack(spacing: 0) {
          if let failed = page.failed.first(where: { !closed.contains($0.id) }) {
            banner(failed.state(), reason: failed.receipt?.message, mac: mac) { retry(failed) } dismiss: { closed.insert(failed.id) }
          } else if let failed = Self.fixtureFailed(store) {
            banner(failed.state, reason: failed.reason, mac: mac) {} dismiss: {}
          }
          if page.plan != nil || dockStep != nil {
            LiveDock(plan: page.plan, step: dockStep, stuck: page.stuck != nil, open: Self.fixtureDockOpen(store))
              .padding(.horizontal, 12).padding(.bottom, 8)
          }
          TaskComposer(task: task, mac: mac, run: page.run, prompts: (running: String(localized: "Running · type to steer"), idle: String(localized: "Message the task")),
                       away: page.offline != nil, queues: true)
            .padding(.top, -14)
        }
        .padding(.top, 14)
        .background(LinearGradient(stops: [.init(color: Slate.background, location: 0.64), .init(color: Slate.background.opacity(0), location: 1)],
                                   startPoint: .bottom, endPoint: .top))
        // As it stands with the live row in sight: the step line that comes and goes as you scroll must not move the page's end.
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height in
          if !away {
            chrome = height
          }
        }
      }
      .background(Slate.background)
      .toolbar(.hidden, for: .navigationBar)
      .modifier(ReadPolling(addresses: store.isPreview ? [] : page.addresses, interval: page.interval))
      // Home's card for the task closes the page; Home reads it often enough, so here it is a background read.
      .modifier(ReadPolling(addresses: store.isPreview ? [] : [ReadAddress(macID: task.macID, query: .assistantHome)], interval: .seconds(60), background: true))
      .onAppear {
        if !store.isPreview {
          activities.opened(TaskActivities.Key(macID: task.macID, taskID: task.id))
        }
      }
    } else {
      VStack(spacing: 0) {
        SlateHeader(title: String(localized: "Task")) { SlateBackButton() } trailing: { Color.clear.frame(width: 44, height: 44) }
        SlateEmpty(icon: "square-terminal", title: Self.gone(mac)) {}.padding(16)
        Spacer()
      }
      .background(Slate.background).toolbar(.hidden, for: .navigationBar)
    }
  }

  private static func gone(_ mac: MacBadge) -> String {
    String(localized: "This task is no longer on \(mac.name).")
  }

  /// Where the back pill goes: the pull request it came from, else the area's home.
  private var back: String {
    if let number = route.fromPullRequest {
      return "#\(number)"
    }
    return shell.area == .work ? String(localized: "Work") : String(localized: "Home")
  }

  private func items(_ page: TaskPage, task: TaskSummary, mac: MacBadge) -> [TalkItem] {
    var items: [TalkItem] = []
    if page.hasEarlier {
      items.append(.earlier(loading: page.loadingEarlier) {
        if let oldest = page.turns.first?.turnID, !earlier.contains(oldest) {
          earlier.append(oldest)
        }
      })
    }
    for (index, piece) in page.pieces.enumerated() {
      switch piece {
      case let .bubble(text, generated): items.append(.bubble(id: "bubble-\(index)", text: text, generated: generated))
      case let .steps(turnID, steps):
        let turn = page.turns.first { $0.turnID == turnID }
        if let turn, turn.stepCount > steps.count {
          items.append(.earlierSteps(id: "earlier-\(turnID)", count: turn.stepCount - steps.count))
        }
        items += steps.map { .step(page.row($0, turnID: turnID)) }
        if turn?.state == .running, let at = page.stepsAt {
          items.append(.updated(id: "updated-\(turnID)", at: at))
        }
      case let .summary(turnID, text, tone): items.append(.summary(id: "summary-\(turnID)", text: text, tone: tone))
      case let .reply(turnID, markdown): items.append(.reply(id: "reply-\(turnID)", markdown: markdown))
      case let .meta(turnID, text):
        let answer = page.turns.first { $0.turnID == turnID }?.answer ?? ""
        items.append(.meta(id: "meta-\(turnID)", text: text, copy: answer, plain: true))
      case let .files(turnID, files, count): items.append(.files(id: "files-\(turnID)", files: files, count: count))
      case let .pullRequest(turnID, pull):
        let summary = page.pull
        let checks = summary?.checks.map { (passed: $0.passed, total: $0.total) }
          ?? page.detail?.latestResult?.checks.map { (passed: $0.passed, total: $0.total) }
        items.append(.pullRequest(id: "pr-\(turnID)", ref: "\(pull.repository)#\(pull.number)", title: pull.title, draft: summary?.draft ?? false, checks: checks) {
          if let summary {
            shell.show(summary)
          }
        })
      case let .quiet(icon, text): items.append(.quiet(id: "quiet-\(index)", icon: icon, text: text))
      }
    }
    let linked = LinkFacts(store: store, sync: sync).route(task.macID).isDirect
    for entry in page.queued {
      let offline = page.offline != nil || entry.state() == .localUnsent
      // On its way to the Mac's queue: by iCloud that takes seconds, so it says so.
      let travelling = !offline && entry.throughICloud(linked: linked)
      items.append(.queued(id: "queued-\(entry.id)", text: page.text(of: entry),
                           status: offline ? String(localized: "Queued · sends when \(mac.name) is back")
                             : travelling ? String(localized: "Queued · on its way through iCloud") : String(localized: "Queued · after this turn"),
                           icon: travelling ? "loader" : "clock", sendNow: nil)
      {
        Task { await sync.withdraw(entry.id) }
        })
    }
    if let workspace = task.workspaceID {
      for held in page.held {
        let turn = page.detail?.currentTurn?.turnID
        items.append(.queued(id: "held-\(held.inputID)", text: page.text(of: held.entry),
                             status: page.offline != nil ? String(localized: "Queued · sends when \(mac.name) is back") : String(localized: "Queued · after this turn"),
                             sendNow: page.offline != nil ? nil : turn.map { turn in {
                               send(.sendQueuedNow(workspaceID: workspace, taskID: task.id, queuedInputID: held.inputID, turnID: turn), to: task)
                             } }) {
            send(.removeQueued(workspaceID: workspace, taskID: task.id, queuedInputID: held.inputID), to: task)
          })
      }
    }
    for (index, fixture) in Self.fixtureQueued(store).enumerated() {
      items.append(.queued(id: "fixture-\(index)", text: fixture.text,
                           status: fixture.offline ? String(localized: "Queued · sends when \(mac.name) is back")
                             : fixture.iCloud ? String(localized: "Queued · on its way through iCloud") : String(localized: "Queued · after this turn"),
                           icon: fixture.iCloud ? "loader" : "clock", sendNow: fixture.offline || fixture.iCloud ? nil : {}) {})
    }
    if let decision = page.decision {
      items.append(.card(id: "decision-\(decision.id)", AnyView(TaskDecisionCard(decision: decision))))
    } else if let card = page.card {
      items.append(.card(id: card.id, AnyView(AssistantCard(item: card, actions: HomeActions(store: store, sync: sync, overlays: overlays, shell: shell,
                                                                                             memory: memory, inPlace: true)))))
    } else if let answer = memory.answer, answer.inPlace, answer.mac == task.macID {
      items.append(.card(id: "answered-\(answer.key)", AnyView(AnsweredReceipt(taskID: task.id, macID: task.macID, delivery: page.delivery))))
    } else if let fixture = Self.fixtureAnswer(store) {
      items.append(.card(id: "answered-fixture", AnyView(AnswerCard(icon: fixture.approval ? "shield-check" : "check",
                                                                    title: "\(fixture.approval ? "Allow once" : "Push now") · \(Feed.clock(fixture.delivery.sentAt))",
                                                                    detail: fixture.approval ? "Approval · owner/repo#58" : "Question · owner/repo#58",
                                                                    delivery: fixture.delivery, macName: mac.name,
                                                                    cancel: fixture.delivery.stage.rank < TaskDelivery.Stage.received.rank ? {} : nil))))
    }
    return items
  }

  @ViewBuilder private func status(_ page: TaskPage, task _: TaskSummary, mac: MacBadge, feed _: Feed) -> some View {
    let (icon, hue, text) = page.status
    CentredWrap(spacing: 8) {
      HStack(spacing: 4) {
        Group {
          if page.running, page.stuck == nil, page.offline == nil {
            Pulse(size: 12, color: hue.slate)
          } else {
            DesignIcon(icon, size: 12)
          }
        }
        .foregroundStyle(hue.slate)
        Text(text).lineLimit(1)
      }
      .fixedSize()
      if let pull = page.pull {
        // Opened from this pull request's page, it goes back there.
        Button { route.fromPullRequest == pull.number ? dismiss() : shell.show(pull) } label: {
          HStack(spacing: 4) {
            DesignIcon(pull.draft ? "git-pull-request-draft" : "git-pull-request", size: 12)
            Text(verbatim: "#\(pull.number)").foregroundStyle(Slate.foreground)
            if let checks = pull.checks, checks.total > 0 {
              DesignIcon("check", size: 12).foregroundStyle(Slate.successText)
              Text(verbatim: "\(checks.passed)/\(checks.total)").monospacedDigit()
            }
          }
          .padding(.horizontal, 6).frame(minHeight: 44).contentShape(Rectangle()).padding(.vertical, -14).padding(.horizontal, -6)
        }
        .buttonStyle(.plain)
        .fixedSize()
        .accessibilityLabel(pull.checks.map { String(localized: "Pull request \(pull.repository)#\(pull.number), \($0.passed) of \($0.total) checks pass") }
          ?? String(localized: "Pull request \(pull.repository)#\(pull.number)"))
      }
      ConnectionLine(macs: [mac], compact: true).fixedSize()
    }
    .slateCaption()
  }

  /// Why a send failed. One that may have run has no Retry, and says why in full.
  private func banner(_ state: OutboxEntry.State, reason: String?, mac: MacBadge, retry: @escaping () -> Void, dismiss: @escaping () -> Void) -> some View {
    SendBanner(text: state.failure(reason: reason, mac: mac), lines: state.neverRan ? 1 : nil, retry: state.neverRan ? retry : nil, dismiss: dismiss)
      .padding(.horizontal, 12).padding(.bottom, 8)
  }

  /// Its banner leaves at once, and comes back if it couldn't go out.
  private func retry(_ entry: OutboxEntry) {
    guard closed.insert(entry.id).inserted else { return }
    Task {
      if await !CardSender(store: store, sync: sync, overlays: overlays).sendAgain(entry) {
        closed.remove(entry.id)
      }
    }
  }

  private func send(_ operation: RemoteOperation, to task: TaskSummary) {
    Task { await CardSender(store: store, sync: sync, overlays: overlays).send(operation, to: task.macID) }
  }

  /// With a pull request, its Files tab; without one, the turn's file diff from the Mac's snapshots of the turn.
  private func viewChanges(item: String, page: TaskPage, task: TaskSummary) {
    if let pull = page.pull {
      shell.show(PullRequestTabRoute(pullRequest: pull, tab: .files))
      return
    }
    // A files card's id is "files-<turn>".
    let turnID = String(item.dropFirst("files-".count))
    guard let workspace = task.workspaceID, let turn = page.turns.first(where: { $0.turnID == turnID }), let open = turn.files.first?.path else { return }
    shell.show(TurnFileRoute(macID: task.macID, workspaceID: workspace, taskID: task.id, turnID: turnID, files: turn.files, path: open))
  }

  private func more(_ task: TaskSummary, page: TaskPage, mac: MacBadge) {
    var actions: [Overlays.Action] = []
    if let workspace = task.workspaceID {
      actions.append(.init(title: String(localized: "Open on Mac"), icon: "monitor") {
        Task { await CardSender(store: store, sync: sync, overlays: overlays).send(.openTask(workspaceID: workspace, taskID: task.id), to: task.macID) }
      })
    }
    if page.running, let turn = page.detail?.currentTurn {
      actions.append(.init(title: String(localized: "Stop"), destructive: true, icon: "circle-stop") {
        Task { await CardSender(store: store, sync: sync, overlays: overlays).send(.stop(target: .task(taskID: task.id, turnID: turn.turnID)), to: task.macID) }
      })
    }
    if let pull = page.pull, let link = URL(string: "https://\(pull.serverHost)/\(pull.repository)/\(pull.provider == "GITLAB" ? "-/merge_requests" : "pull")/\(pull.number)") {
      actions.append(.init(title: String(localized: "Copy link"), icon: "link") {
        UIPasteboard.general.url = link
        overlays.show(toast: String(localized: "Link copied"))
      })
    }
    overlays.alert("\(task.title) · \(mac.name)", actions: actions)
  }

  // MARK: Design fixtures

  private static func fixtureQueued(_ store: AppStore) -> [(text: String, offline: Bool, iCloud: Bool)] {
    #if DEBUG
      store.isPreview ? TalkFixture.queued : []
    #else
      []
    #endif
  }

  private static func fixtureFailed(_ store: AppStore) -> (state: OutboxEntry.State, reason: String?)? {
    #if DEBUG
      store.isPreview ? TalkFixture.failedSend : nil
    #else
      nil
    #endif
  }

  private static func fixtureAnswer(_ store: AppStore) -> (approval: Bool, delivery: TaskDelivery)? {
    #if DEBUG
      store.isPreview ? TalkFixture.answer(now: .now) : nil
    #else
      nil
    #endif
  }

  private static func fixtureDockOpen(_ store: AppStore) -> Bool {
    #if DEBUG
      store.isPreview && TalkFixture.dockOpen
    #else
      false
    #endif
  }
}

/// What the task page shows, worked out once per render from the task, its reads and this phone's requests.
@MainActor
struct TaskPage {
  let task: TaskSummary
  let run: Feed.Run
  let detail: ReadTaskDetail?
  let turns: [ReadTaskTurn]
  let hasEarlier: Bool
  let loadingEarlier: Bool
  let pieces: [TalkPiece]
  /// What the page says instead while none of its conversation has loaded or was saved.
  let gap: PageGap?
  let decision: Feed.Decision?
  let card: HomeModel.Card?
  /// A Going on row that says the task looks stuck.
  let stuck: HomeModel.Row?
  let pull: PullRequestSummary?
  let queued: [OutboxEntry]
  /// Messages the Mac holds as Run next, by their queued input, until they run or are taken back.
  let held: [(entry: OutboxEntry, inputID: String)]
  let failed: [OutboxEntry]
  /// Where the answer tapped on this page is on its way to the agent, until a step after it shows.
  let delivery: TaskDelivery?
  /// When the Mac made the newest turns' read, by its clock, which a running turn's rows say.
  let stepsAt: Date?
  /// When its Mac went offline.
  let offline: Date?
  let addresses: [ReadAddress]

  init(task: TaskSummary, feed: Feed, sync: CompanionSyncService, memory: HomeMemory, earlier: [String]) {
    self.task = task
    run = feed.run(task)
    detail = run.detail
    let workspace = task.workspaceID
    var pages: [ReadTaskTurns] = []
    var waiting = false
    var stepsAt: Date?
    for before in [nil] + earlier.map(Optional.some) {
      guard let workspace else { break }
      if case let .taskTurns(page) = sync.reads.state(.taskTurns(workspaceID: workspace, taskID: task.id, before: before), macID: task.macID).data {
        pages.append(page)
        if before == nil {
          stepsAt = Date(milliseconds: page.generatedAt)
        }
      } else if before != nil {
        waiting = true
      }
    }
    self.stepsAt = stepsAt
    var seen = Set<String>()
    turns = pages.flatMap(\.turns).filter { seen.insert($0.turnID).inserted }.sorted { $0.startedAt < $1.startedAt }
    // The oldest page asked for says whether more come before it.
    hasEarlier = (earlier.isEmpty ? pages.first?.earlier : pages.last?.earlier) ?? false || waiting
    loadingEarlier = waiting
    // Without turns, or with none that has anything to show yet, the task's details tell what they know.
    let told = TalkPiece.of(turns, result: detail?.latestResult)
    pieces = told.isEmpty ? detail.map(TalkPiece.fallback) ?? [] : told
    decision = feed.decisions.first { $0.task?.id == task.id && $0.mac.id == task.macID }
    let home = feed.home(memory: memory)
    card = home.cards.first { $0.mac.id == task.macID && ($0.card.taskID ?? $0.card.subject.taskID) == task.id }
    stuck = home.rows.first { $0.mac.id == task.macID && $0.row.taskID == task.id && $0.row.stuck != nil }
    pull = task.pullRequestNumber.flatMap { number in workspace.flatMap { sync.pullRequest(macID: task.macID, workspaceID: $0, number: number, store: feed.store) } }
    let entries = sync.outbox.visibleEntries.filter { entry in
      guard entry.request.destinationMacID == task.macID else { return false }
      return switch entry.request.operation {
      case let .steer(.task(taskID, _), _): taskID == task.id
      case let .continueTask(_, taskID, _, _), let .queueTask(_, taskID, _, _): taskID == task.id
      case let .sendQueuedNow(_, taskID, _, _), let .removeQueued(_, taskID, _): taskID == task.id
      default: false
      }
    }
    queued = entries.filter { entry in
      guard [.localUnsent, .deliveryUnconfirmed, .cloudSubmitted].contains(entry.state()) else { return false }
      return switch entry.request.operation {
      case .steer, .continueTask, .queueTask: true
      default: false
      }
    }
    // Taken back or sent now from here: it leaves at once, unless the Mac refused.
    let settling = Set(entries.compactMap { entry -> String? in
      guard ![.rejected, .expiredUnsent].contains(entry.state()) else { return nil }
      return switch entry.request.operation {
      case let .sendQueuedNow(_, _, input, _), let .removeQueued(_, _, input): input.lowercased()
      default: nil
      }
    })
    let held = Set((detail?.queuedInputs ?? []).filter { ["QUEUED", "PAUSED"].contains($0.state) }.map { $0.id.lowercased() })
    self.held = entries.compactMap { entry in
      guard case .queueTask = entry.request.operation, entry.state() == .completed, let result = entry.receipt?.result, result.kind == .queued,
            held.contains(result.id.lowercased()), !settling.contains(result.id.lowercased()) else { return nil }
      return (entry, result.id)
    }
    // A send that failed in the last ten minutes and wasn't sent again; an older one no longer needs a banner.
    failed = entries.filter {
      [.rejected, .expiredUnsent, .uncertain, .outcomeUnknown].contains($0.state()) && feed.now.timeIntervalSince($0.request.createdAt) < 600
        && !feed.store.clearedAnswers.contains($0.id)
    }
    .reversed()
    let mac = feed.mac(task.macID)
    if let answer = memory.answer, answer.inPlace, answer.mac == task.macID, let kept = memory.kept[answer.key],
       (kept.card.taskID ?? kept.card.subject.taskID) == task.id, let entry = feed.latestAnswer(mac: mac, card: answer.card)
    {
      delivery = TaskDelivery(entry, linked: LinkFacts(store: feed.store, sync: sync).route(task.macID).isDirect, turns: turns, now: feed.now)
    } else {
      delivery = nil
    }
    if case let .offline(since) = feed.macState(mac) {
      offline = since
    } else {
      offline = nil
    }
    var addresses: [ReadAddress] = []
    if let workspace {
      addresses = [.init(macID: task.macID, query: .task(workspaceID: workspace, taskID: task.id)),
                   .init(macID: task.macID, query: .taskTurns(workspaceID: workspace, taskID: task.id, before: nil))]
        + earlier.map { .init(macID: task.macID, query: .taskTurns(workspaceID: workspace, taskID: task.id, before: $0)) }
    }
    self.addresses = addresses
    // The task's details or its newest turns can fill the page.
    gap = pieces.isEmpty ? feed.pageGap(Array(addresses.prefix(2)), mac: mac) : nil
  }

  var running: Bool {
    task.status == .running && detail?.currentTurn != nil && decision == nil
  }

  /// How often the page reads again. Polling keeps the pace it starts with, so this comes from the Mac's status, which is known
  /// before the task's details arrive.
  var interval: Duration {
    .seconds(task.status == .running || task.status == .needsInput ? 20 : 60)
  }

  /// The running turn's plan, which the dock shows over the composer.
  var plan: [ReadTaskPlanStep]? {
    guard running, offline == nil, let plan = detail?.currentTurn?.plan, !plan.isEmpty else { return nil }
    return plan.withCurrentStep
  }

  /// The running turn's newest step, which the dock times while its row is out of sight.
  var liveStep: StepRowModel? {
    guard let turn = turns.last(where: { $0.state == .running }), let step = turn.steps.last(where: { $0.state == .running }) ?? turn.steps.last else {
      return detail?.currentTurn?.activity?.first.map { step in
        row(ReadTaskStepRow(id: 1, kind: step.rowKind, tool: nil, target: step.target, state: step.state.rowState, at: step.at, durationMs: nil, added: nil, removed: nil),
            turnID: detail?.currentTurn?.turnID ?? "")
      }
    }
    return row(step, turnID: turn.turnID)
  }

  func row(_ step: ReadTaskStepRow, turnID: String) -> StepRowModel {
    let live = turns.last { $0.state == .running }?.steps.last { $0.state == .running }
    return StepRowModel(id: "\(turnID)/\(step.id)", kind: step.kind, tool: step.tool, target: step.target, state: step.state, still: offline != nil,
                        stuck: stuck != nil && live?.id == step.id && step.state == .running, startedAt: Date(milliseconds: step.at),
                        duration: step.durationMs.map { Double($0) / 1000 }, added: step.added, removed: step.removed)
  }

  /// The header's state: its icon and colour, and words such as "Running 4 min" or "Done · 12 min".
  var status: (icon: String, hue: Hue, text: String) {
    if let offline {
      return ("wifi-off", .red, String(localized: "Offline · \(Feed.clock(offline))"))
    }
    if let stuck = stuck?.row.stuck {
      return ("hourglass", .amber, String(localized: "Looks stuck · \(Talk.span(Date.now.timeIntervalSince(Date(milliseconds: stuck.since))))"))
    }
    if let decision {
      return ("hand", .accent, String(localized: "Waiting on you · \(Talk.span(Date.now.timeIntervalSince(Date(milliseconds: decision.entry.occurredAt))))"))
    }
    let finished = detail?.latestResult.map { Date(milliseconds: $0.updatedAt) }
    let span = Talk.span(Double(task.runSeconds(finishedAt: finished)))
    return switch task.status {
    case .running, .needsInput:
      ("activity", .blue, String(localized: "Running \(detail?.currentTurn.map { Talk.span(Double($0.elapsedMilliseconds) / 1000) } ?? span)"))
    case .completed: ("circle-check", .green, String(localized: "Done · \(span)"))
    case .failed: ("circle-x", .red, String(localized: "Failed · \(span)"))
    case .stopped: ("circle-stop", .grey, String(localized: "Stopped · \(span)"))
    case .open: ("circle-dashed", .grey, String(localized: "Idle · \(Talk.span(Date.now.timeIntervalSince(task.updatedAt)))"))
    }
  }

  func text(of entry: OutboxEntry) -> String {
    switch entry.request.operation {
    case let .steer(_, text), let .continueTask(_, _, _, text), let .queueTask(_, _, _, text): text
    default: ""
    }
  }
}

/// Where an answer stands on its way to the agent, from this iPhone's outbox: its save, the link or iCloud, and the Mac's two
/// receipts, accepted once the Mac has it and completed once the Mac handed it to the agent.
struct TaskDelivery: Equatable {
  enum Stage: Equatable {
    /// Saved on this iPhone and not out yet, as while its Mac is away.
    case onPhone
    /// Leaving this iPhone: by the link, or by iCloud when `iCloud`.
    case sending(iCloud: Bool)
    /// iCloud has it; the Mac hasn't fetched it yet.
    case inICloud
    /// The Mac's server has it, and iCloud too, while the Mac isn't connected.
    case onServer
    /// The Mac has it and is handing it to the agent.
    case received
    /// The agent has it, and no step after it has reached this iPhone yet.
    case working

    /// Its place on the way; the page never shows an earlier one after a later.
    var rank: Int {
      switch self {
      case .onPhone: 0
      case .sending: 1
      case .inICloud, .onServer: 2
      case .received: 3
      case .working: 4
      }
    }
  }

  let stage: Stage
  /// The tap, by this iPhone's clock.
  let sentAt: Date
  /// When the Mac had it, and when it handed it to the agent, by the Mac's clock.
  let receivedAt: Date?
  let workingAt: Date?

  init(stage: Stage, sentAt: Date, receivedAt: Date? = nil, workingAt: Date? = nil) {
    self.stage = stage
    self.sentAt = sentAt
    self.receivedAt = receivedAt
    self.workingAt = workingAt
  }

  /// Nil once it failed, which the page's banner says; once a step after it, or the end of its turn, has reached this iPhone; and
  /// ten minutes after the tap, as for a failed send's banner.
  init?(_ entry: OutboxEntry, linked: Bool, turns: [ReadTaskTurn], now: Date = .now) {
    guard now.timeIntervalSince(entry.request.createdAt) < 600 else { return nil }
    switch entry.state(now: now) {
    case .localUnsent: stage = .onPhone
    case .deliveryUnconfirmed: stage = .sending(iCloud: entry.throughICloud(linked: linked))
    case .cloudSubmitted: stage = entry.onServer ? .onServer : .inICloud
    case .accepted, .working: stage = .received
    case .completed:
      let handed = entry.receipt?.updatedAt ?? 0
      guard !turns.contains(where: { turn in turn.steps.contains { $0.at >= handed } || (turn.endedAt ?? 0) >= handed }) else { return nil }
      stage = .working
    case .rejected, .uncertain, .expiredUnsent, .outcomeUnknown: return nil
    }
    sentAt = entry.request.createdAt
    receivedAt = entry.receipt.map { Date(milliseconds: $0.acceptedAt) }
    workingAt = entry.receipt.flatMap { $0.status == .completed ? Date(milliseconds: $0.updatedAt) : nil }
  }
}
