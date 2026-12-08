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

/// Where a task stands, by its Mac's newest word on it: the Home read, which lists the tasks at work, or the signed status, which
/// often gets here first. A status from before the task's last known turn says nothing of it.
enum TaskStanding: Equatable {
  /// At work since its current turn started.
  case running(since: Date)
  /// Its Failed card is here, or comes with its Mac's next Home read.
  case failed
  /// Finished, stopped, or asking something, which is a Decide card.
  case left
  /// Nothing here says whether it still runs: its Mac's Home read is missing or may be cut short, and no status covers this turn.
  case unknown

  /// `row` is the task's row as last read; `hasFailedCard`, whether its Failed card waits for the user.
  init(of row: HomeRow, read: ReadAssistantHome?, status: TaskSummary?, hasFailedCard: Bool) {
    let listed = read?.rows.first { $0.id == row.id }
    let turn = Date(milliseconds: (listed ?? row).startedAt)
    // When Home last said whether it runs; one that may be cut short says nothing of a task it leaves out.
    let told = read.flatMap { listed != nil || !$0.mayLackRows ? Date(milliseconds: $0.generatedAt) : nil }
    let newer = status.flatMap { ($0.startedAt ?? .distantPast) >= turn && $0.updatedAt > told ?? .distantPast ? $0 : nil }
    self = switch newer?.status {
    case .running: .running(since: newer?.startedAt ?? turn)
    case nil where listed != nil: .running(since: turn)
    case _ where hasFailedCard: .failed
    // Home is from before it failed, so its Failed card isn't here yet.
    case .failed where listed != nil: .failed
    case .failed where read == nil, nil where told == nil: .unknown
    default: .left
    }
  }
}

private extension ReadAssistantHome {
  /// Its Mac lists 20 running tasks at most, and drops more to fit its size limit, but only once the history and picks are gone.
  var mayLackRows: Bool {
    rows.count >= 20 || !cards.isEmpty && decisions.isEmpty && work.isEmpty && picks.isEmpty
  }
}

extension HomeModel.Row {
  /// A task's `id`, which also names its open card and the words typed there.
  static func id(mac: UUID, taskID: String) -> String {
    "\(mac.uuidString.lowercased())/row:\(taskID)"
  }

  /// The same task in the turn that started at `since`; another turn's step and stuck mark aren't this one's.
  fileprivate func inTurn(_ since: Date) -> Self {
    guard since != Date(milliseconds: row.startedAt) else { return self }
    return Self(mac: mac, row: HomeRow(id: row.id, taskID: row.taskID, workspaceID: row.workspaceID, title: row.title, step: nil,
                                       startedAt: Int64((since.timeIntervalSince1970 * 1000).rounded()), stuck: nil, links: row.links), phase: phase)
  }
}

extension HomeMemory {
  /// The words typed to a task and not sent yet, by its row's `id`: its card on Home, its page and a pull request's agent sheet share
  /// them, and no other task or Mac has them.
  func words(_ id: String) -> Binding<String> {
    Binding(get: { self.drafts[id] ?? "" }, set: { self.drafts[id] = $0.isEmpty ? nil : $0 })
  }

  /// Puts back words whose send failed, before any typed since.
  func putBack(_ words: String, _ id: String) {
    drafts[id] = [words, drafts[id] ?? ""].filter { !$0.isEmpty }.joined(separator: " ")
  }

  /// Drops the words for deleted tasks and, unless `macs` is nil, for Macs not among them.
  func forgetWords(tasks: Set<String>, macs: Set<UUID>?) {
    let kept = macs.map { macs in macs.map { $0.uuidString.lowercased() + "/" } }
    drafts = drafts.filter { id, _ in
      !tasks.contains(id.lowercased()) && (kept?.contains(where: id.lowercased().hasPrefix) ?? true)
    }
    typed = typed.filter { id, _ in kept?.contains(where: id.lowercased().hasPrefix) ?? true }
  }
}

extension CardSender {
  /// Sends words to a task. If that fails they go back to its draft, unless its Mac or the task itself has gone meanwhile.
  func send(_ operation: RemoteOperation, words: String, task id: String, memory: HomeMemory, to macID: UUID) async -> Bool {
    if await send(operation, to: macID) {
      return true
    }
    if store.isPreview || sync.paired.contains(where: { $0.id == macID && $0.grant.status == .active }) && !store.deletedTasks.contains(id.lowercased()) {
      memory.putBack(words, id)
    }
    return false
  }
}

/// What Tasks draws: the tasks at work, and one that failed while its card was open. A task no word covers isn't drawn, so nothing
/// claims that it runs or that it ended, but its open card is remembered.
struct HomeTaskList {
  struct Item: Identifiable {
    let row: HomeModel.Row
    let open: Bool
    let failed: Bool
    let failure: HomeModel.Card?
    var id: String {
      row.id
    }
  }

  /// An open card's row as last read, and where its task stands.
  struct Open: Equatable {
    let row: HomeRow
    let standing: TaskStanding

    var isRunning: Bool {
      if case .running = standing {
        return true
      }
      return false
    }
  }

  /// The longest running first.
  let items: [Item]
  let open: [String: Open]

  init(home: HomeModel, openTasks: [String: HomeModel.Row], reads: [UUID: ReadAssistantHome], tasks: [TaskSummary]) {
    var items: [Item] = []
    var open: [String: Open] = [:]
    let listed = Set(home.rows.map(\.id))
    for known in home.rows + openTasks.values.filter({ !listed.contains($0.id) }) {
      let isOpen = openTasks[known.id] != nil
      // Once answered, even by an answer that still waits or wasn't sent, a Failed card is a line in Decide.
      let failure = isOpen ? home.cards.first {
        $0.mac.id == known.mac.id && $0.card.kind == .failed && $0.card.taskID == known.row.taskID && $0.phase == .idle
      } : nil
      let standing = TaskStanding(of: known.row, read: reads[known.mac.id],
                                  status: tasks.first { $0.macID == known.mac.id && $0.id == known.row.taskID }, hasFailedCard: failure != nil)
      var row = known
      if case let .running(since) = standing {
        row = known.inTurn(since)
        items.append(Item(row: row, open: isOpen, failed: false, failure: nil))
      } else if isOpen, standing == .failed {
        items.append(Item(row: row, open: true, failed: true, failure: failure))
      }
      if isOpen {
        open[row.id] = Open(row: row.row, standing: standing)
      }
    }
    self.items = items.sorted { $0.row.row.startedAt < $1.row.row.startedAt }
    self.open = open
  }

  /// How many tasks are at work.
  var running: Int {
    items.count { !$0.failed }
  }

  /// The open cards to remember, each with its row as last read. One whose task left is forgotten, so it doesn't open by itself when
  /// the task runs again; so is one that comes back from out of sight in another turn.
  func remembered(_ openTasks: [String: HomeModel.Row], before: [String: Open]) -> [String: HomeModel.Row] {
    openTasks.reduce(into: [:]) { kept, entry in
      guard let now = open[entry.key], now.standing != .left,
            !(before[entry.key]?.standing == .unknown && now.isRunning && now.row.startedAt != entry.value.row.startedAt) else { return }
      kept[entry.key] = HomeModel.Row(mac: entry.value.mac, row: now.row, phase: entry.value.phase)
    }
  }
}

/// Tasks under the Up front window: "Tasks n", then a card with one row per task at work; a row opens in place. Gone when nothing
/// runs.
struct TasksSection: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(HomeMemory.self) private var memory
  let home: HomeModel
  let actions: HomeActions
  /// Scrolls Home to a view's id, as a row opens into its card.
  var reveal: (String) -> Void = { _ in }

  var body: some View {
    let list = HomeTaskList(home: home, openTasks: memory.openTasks, reads: reads, tasks: store.tasks)
    VStack(alignment: .leading, spacing: 16) {
      if !list.items.isEmpty {
        HStack(spacing: 8) {
          Text("Tasks").slateText(.h4).foregroundStyle(Slate.foreground)
          Text("\(list.running)").slateText(.muted).foregroundStyle(Slate.mutedForeground).monospacedDigit()
        }
        .padding(.top, 8)
        .accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
        // One list, so a card keeps its place and what was typed in it as its task's state changes.
        SlateCard {
          ForEach(Array(list.items.enumerated()), id: \.element.id) { index, item in
            if index > 0 {
              SlateDivider()
            }
            if item.open {
              RunningCard(row: item.row, failed: item.failed, failure: item.failure, actions: actions) { reveal("task:\(item.id)") }.id("task:\(item.id)")
            } else {
              RunningRow(row: item.row) {
                withAnimation(.easeOut(duration: 0.2)) { memory.openTasks[item.id] = item.row }
                reveal("task:\(item.id)")
              }
            }
          }
        }
      }
    }
    .onChange(of: list.open, initial: true) { before, now in
      // The message field goes with the running card. Its words are kept, for the card or the task's page.
      if now.contains(where: { before[$0.key]?.isRunning == true && !$0.value.isRunning && hasWords($0.key) }) {
        overlays.show(toast: String(localized: "This task changed. Open it to send a message."))
      }
      memory.openTasks = list.remembered(memory.openTasks, before: before)
    }
  }

  private var reads: [UUID: ReadAssistantHome] {
    Set(home.rows.map(\.mac.id) + memory.openTasks.values.map(\.mac.id)).reduce(into: [:]) { reads, mac in
      if case let .assistantHome(read) = sync.reads.state(.assistantHome, macID: mac).data {
        reads[mac] = read
      }
    }
  }

  private func hasWords(_ id: String) -> Bool {
    memory.drafts[id]?.contains { !$0.isWhitespace } ?? false
  }
}

/// One running task: its pulsing tile, its title and current step, and a ticking m:ss.
struct RunningRow: View {
  let row: HomeModel.Row
  let open: () -> Void

  var body: some View {
    Button(action: open) {
      TileRow {
        Pulse(size: 14, color: Slate.infoText)
      } words: {
        Text(row.row.title).lineLimit(1).truncationMode(.tail)
        if let step = row.row.step {
          Text(step).slateCaption().lineLimit(1).truncationMode(.tail)
        }
      } trailing: {
        Ticker(start: Date(milliseconds: row.row.startedAt)).slateCaption()
      }
      .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52)
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel("\(row.row.title), \(row.row.step ?? ""), running")
  }
}

/// "4:12", counting up from `start` each second.
struct Ticker: View {
  @Environment(HomeMemory.self) private var memory
  let start: Date

  var body: some View {
    Clock(from: .now) { date in
      Text(verbatim: Talk.timer((memory.frozenAt ?? date).timeIntervalSince(start))).monospacedDigit()
    }
    .accessibilityHidden(true)
  }
}

/// A running task opened in its place in the tasks' card: Running, its key, how long it has run and a close chevron; the step it is
/// on, its linked items, its plan as a timeline, the latest lines, then Message the agent, Stop and View conversation. Failed while
/// open it offers Retry; looking stuck, Restart.
struct RunningCard: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(HomeMemory.self) private var memory
  let row: HomeModel.Row
  /// The task failed with this card open.
  let failed: Bool
  /// Its Failed card, once its Mac's Home read brings it.
  let failure: HomeModel.Card?
  let actions: HomeActions
  /// The card grew just after it opened, as its parts drew and its Mac's steps and output came, so Home shows it whole again.
  let grew: () -> Void
  /// When it opened: later growth, such as a new step, leaves the page where the person has it.
  @State private var openedAt = Date.now
  @State private var height: CGFloat = 0
  @State private var sent: String?
  /// The turn Stop was tapped for, while it asks to confirm. Confirming stops that turn or nothing, never one that started since.
  @State private var stopping: String?

  init(row: HomeModel.Row, failed: Bool, failure: HomeModel.Card?, actions: HomeActions, stopping: String? = nil, grew: @escaping () -> Void = {}) {
    self.row = row
    self.failed = failed
    self.failure = failure
    self.actions = actions
    self.grew = grew
    _stopping = State(initialValue: stopping)
  }

  /// The task's words, which outlive the card.
  private var message: Binding<String> {
    memory.words(row.id)
  }

  private var task: ReadTaskDetail? {
    if case let .task(detail) = sync.reads.state(.task(workspaceID: row.row.workspaceID, taskID: row.row.taskID), macID: row.mac.id).data {
      return detail
    }
    return nil
  }

  /// The turn Stop and a message name. A read from before the row's turn started still has the last one, and stopping that can stop
  /// the turn its Mac went on with. Sample rows and reads don't share their times.
  nonisolated static func turn(of task: ReadTaskDetail?, in row: HomeRow, isPreview: Bool) -> String? {
    task?.currentTurn.flatMap { isPreview || $0.createdAt >= row.startedAt ? $0.turnID : nil }
  }

  var body: some View {
    let task = task
    let plan = (task?.currentTurn?.plan ?? []).withCurrentStep
    let now = plan.firstIndex { $0.state == .inProgress }
    let stuck = row.row.stuck != nil && !failed
    let subject = HomeSubject(kind: .task, state: failed ? .failed : .running, ref: row.row.title, title: nil, author: nil, workspaceID: row.row.workspaceID, number: nil,
                              taskID: row.row.taskID, workItemID: nil, ticket: nil)
    VStack(alignment: .leading, spacing: 12) {
      HStack(spacing: 8) {
        KindTile(label: failed ? String(localized: "Failed") : stuck ? String(localized: "Looks stuck") : String(localized: "Running"),
                 icon: failed ? "circle-x" : stuck ? "hourglass" : "activity", tint: failed ? Slate.destructive : stuck ? Slate.warningText : Slate.infoText)
        SubjectKey(subject: subject) { actions.openTask(row.row.taskID, mac: row.mac) }.frame(maxWidth: .infinity, alignment: .leading)
        if failed {
          Text(Feed.waited(failure?.card.since.map { Date(milliseconds: $0) } ?? .now)).slateCaption()
        } else {
          Ticker(start: Date(milliseconds: row.row.startedAt)).slateCaption()
        }
        SlateIconButton(icon: "chevron-up", size: 16, color: Slate.mutedForeground, label: String(localized: "Close")) {
          withAnimation(.easeOut(duration: 0.2)) { memory.openTasks[row.id] = nil }
        }
        .padding(.vertical, -10).padding(.leading, -8).padding(.trailing, -14)
      }
      .frame(minHeight: 24)
      Text(stepLine(plan: plan, now: now, stuck: stuck)).slateText(.muted).foregroundStyle(Slate.foreground).lineLimit(2)
        .frame(maxWidth: .infinity, alignment: .leading)
      LinkChips(links: row.row.links) { actions.open($0, mac: row.mac) }
      if !plan.isEmpty {
        VStack(spacing: 0) {
          ForEach(Array(plan.enumerated()), id: \.offset) { index, step in
            let state = stepState(step, index: index, now: now, stuck: stuck)
            HStack(spacing: 8) {
              DesignIcon(state.icon, size: 16).foregroundStyle(state.hue.slate)
              Text(step.text).slateText(.muted).foregroundStyle(step.state == .pending && !state.current ? Slate.mutedForeground : Slate.foreground)
                .lineLimit(1).truncationMode(.tail).frame(maxWidth: .infinity, alignment: .leading)
              if let note = state.note {
                Text(note).slateText(.caption.weight(.regular)).foregroundStyle(state.hue.slate).fixedSize()
              }
            }
            .frame(minHeight: 28)
          }
        }
      }
      if let lines = latest(task), !lines.isEmpty {
        VStack(alignment: .leading, spacing: 0) {
          Text("Latest output").slateText(.caption.weight(.regular)).foregroundStyle(Slate.foreground).padding(.bottom, 4)
          ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
            HStack(alignment: .top, spacing: 4) {
              // Red words on the muted fill would read too faintly.
              if line.1 {
                DesignIcon("circle-x", size: 12).foregroundStyle(Slate.destructive).padding(.top, 4)
              }
              Text(line.0).slateText(.diff).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
            }
          }
        }
        .padding(.horizontal, 12).padding(.vertical, 8)
        .background(Slate.muted, in: RoundedRectangle(cornerRadius: Slate.insetRadius))
      }
      footer(task: task, stuck: stuck, now: now)
    }
    .padding(16)
    .accessibilityElement(children: .contain)
    // A failed task has no current turn left to read, and a newer read would drop the step it failed on.
    .modifier(ReadPolling(addresses: failed ? [] : [ReadAddress(macID: row.mac.id, query: .task(workspaceID: row.row.workspaceID, taskID: row.row.taskID))],
                          interval: .seconds(10)))
    // A read keeps its data through later refreshes, so this happens once.
    .onChange(of: task == nil) { _, missing in
      if !missing {
        grew()
      }
    }
    // Home scrolls to a card a moment after it opens; a slow phone can still be drawing it then.
    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { now in
      if now > height, Date.now.timeIntervalSince(openedAt) < 5 {
        grew()
      }
      height = now
    }
  }

  private func stepLine(plan: [ReadTaskPlanStep], now: Int?, stuck: Bool) -> String {
    if let failure {
      return failure.card.verdict
    }
    let position = now.map { String(localized: "step \($0 + 1) of \(plan.count)") }
    if stuck, let since = row.row.stuck?.since {
      return [String(localized: "No output for \(Feed.waited(Date(milliseconds: since)))"), position].compactMap(\.self).joined(separator: " · ")
    }
    let doing = now.map { plan[$0].text } ?? row.row.step ?? (failed ? String(localized: "Failed") : String(localized: "Working"))
    return [doing, position].compactMap(\.self).joined(separator: " · ")
  }

  private func stepState(_ step: ReadTaskPlanStep, index: Int, now: Int?, stuck: Bool) -> (icon: String, hue: Hue, note: String?, current: Bool) {
    if index == now {
      if failed {
        return ("circle-x", .red, nil, true)
      }
      if stuck, let since = row.row.stuck?.since {
        return ("hourglass", .amber, String(localized: "no output \(Feed.waited(Date(milliseconds: since)))"), true)
      }
      return ("circle-dot", .blue, nil, true)
    }
    return step.state == .completed ? ("circle-check", .green, nil, false) : ("circle", .grey, nil, false)
  }

  /// The newest steps the agent took, three of them, and whether each failed.
  private func latest(_ task: ReadTaskDetail?) -> [(String, Bool)]? {
    task?.currentTurn?.activity.map { Array($0.suffix(3)).map { ($0.title, $0.state == .failed) } }
  }

  @ViewBuilder private func footer(task: ReadTaskDetail?, stuck: Bool, now: Int?) -> some View {
    let turn = Self.turn(of: task, in: row.row, isPreview: store.isPreview)
    VStack(spacing: 12) {
      if !failed {
        HStack(spacing: 8) {
          TextField("Message the agent…", text: message, prompt: Text("Message the agent…").foregroundStyle(Slate.mutedForeground))
            .slateText(.muted).foregroundStyle(Slate.foreground).submitLabel(.send).onSubmit { steer(turn) }
          if !message.wrappedValue.trimmingCharacters(in: .whitespaces).isEmpty {
            SlateSendButton(label: "Send to the agent") { steer(turn) }
          }
        }
        .padding(.leading, 12).padding(.trailing, 6)
        .slateField()
        if let sent {
          HStack(spacing: 4) {
            DesignIcon("check", size: 12).foregroundStyle(Slate.successText)
            Text("Sent to the agent · \(sent) · now").lineLimit(1).truncationMode(.tail)
          }
          .slateCaption()
          .frame(maxWidth: .infinity, alignment: .leading)
        }
      }
      if failed {
        // A failed task has nothing to stop, even when its card offers nothing to retry.
        if let failure, let retry = failure.card.options.first(where: { $0.id == "retry" }) ?? failure.card.options.first {
          let label = retry.id == "retry" && now != nil ? String(localized: "Retry step \((now ?? 0) + 1)") : retry.label
          FooterButton(button: FooterButton.Model(control: "bretry", label: label, icon: nil, aria: label, kind: .primary) {
            let look = HomeHold.look(retry.id)
            actions.hold(HomeHold(key: failure.id, mac: failure.mac.id, subject: .card(failure.card), option: retry.id, control: "bretry", present: label,
                                  past: retry.done, icon: look.icon, hue: look.hue, text: nil, findings: nil, startedAt: .now))
          }, hold: memory.hold(failure.id).flatMap { $0.phase == .holding ? $0 : nil }) {
            if memory.hold(failure.id)?.phase == .holding {
              actions.undo(failure.id)
            }
          }
        }
      } else if let turn, stopping == turn {
        ConfirmBox(confirm: HomeOption.Confirm(question: String(localized: "Stops the task after the current command. Changes so far stay on the branch."),
                                               button: String(localized: "Stop")), cancel: { stopping = nil })
        {
          stopping = nil
          Task { await CardSender(store: store, sync: sync, overlays: overlays).send(.stop(target: .task(taskID: row.row.taskID, turnID: turn)), to: row.mac.id) }
        }
      } else {
        HStack(spacing: 8) {
          FooterButton(button: FooterButton.Model(control: "bstop", label: String(localized: "Stop"), icon: nil, aria: String(localized: "Stop"), kind: .secondary,
                                                  disabled: turn == nil) { stopping = turn }, hold: nil) { stopping = turn }
          if stuck, let restart = row.row.stuck?.action {
            FooterButton(button: FooterButton.Model(control: "brestart", label: restart.label, icon: nil, aria: restart.label, kind: .primary) {}, hold: rowHold) {
              if rowHold != nil {
                actions.undo(row.id)
              } else {
                actions.hold(HomeHold(key: row.id, mac: row.mac.id, subject: .card(stuckCard(restart)), option: restart.id, control: "brestart",
                                      present: String(localized: "Restarting"), past: restart.done, icon: "rotate-cw", hue: .blue, text: nil, findings: nil, startedAt: .now))
              }
            }
          }
        }
      }
      HStack {
        QuietButton(label: String(localized: "View conversation")) { actions.openTask(row.row.taskID, mac: row.mac) }
        Spacer(minLength: 0)
        if failed, let failure {
          // Dismiss here holds like any other, and the card closes with its task's Failed card.
          QuietButton(label: failure.card.dismiss.label) {
            let look = HomeHold.look("dismiss")
            actions.hold(HomeHold(key: failure.id, mac: failure.mac.id, subject: .card(failure.card), option: failure.card.dismiss.id, control: "dismiss",
                                  present: HomeHold.present(failure.card.dismiss), past: failure.card.dismiss.done, icon: look.icon, hue: look.hue, text: nil, findings: nil,
                                  startedAt: .now))
            memory.openTasks[row.id] = nil
          }
        }
      }
      .padding(.horizontal, -16).padding(.top, -4).padding(.bottom, -8)
    }
  }

  private var rowHold: HomeHold? {
    memory.hold(row.id).flatMap { $0.phase == .holding ? $0 : nil }
  }

  /// A stuck row's Restart, held as a card of its own so its folded line can say what it was.
  private func stuckCard(_ restart: HomeOption) -> HomeCard {
    HomeCard(id: row.row.id, kind: .stuck, subject: HomeSubject(kind: .task, state: .running, ref: row.row.title, title: nil, author: nil, workspaceID: row.row.workspaceID,
                                                                number: nil, taskID: row.row.taskID, workItemID: nil, ticket: nil),
             links: row.row.links, taskID: row.row.taskID, deadline: nil, since: row.row.stuck?.since, verdict: row.row.step ?? row.row.title, command: nil, facts: [],
             options: [restart], dismiss: restart, context: [], asked: nil, draft: nil, reviewID: nil, findings: [], thread: nil)
  }

  /// Takes the words out of the field only once they can be sent; otherwise they stay, with the reason. A send that fails puts them
  /// back, before anything typed since.
  private func steer(_ turn: String?) {
    let words = message.wrappedValue.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !words.isEmpty else { return }
    // The steer names the turn and task version this iPhone read last, as the task page's own guidance does.
    let address = ReadAddress(macID: row.mac.id, query: .task(workspaceID: row.row.workspaceID, taskID: row.row.taskID))
    let read = sync.reads.state(address.query, macID: row.mac.id)
    guard let turn, let operation = store.isPreview ? RemoteOperation.steer(target: .task(taskID: row.row.taskID, turnID: turn), text: words)
      : sync.activeGrant(row.mac.id).flatMap({ grant in try? TaskGuidance(read: read, address: address, grant: grant).operation(text: words, read: read, address: address, grant: grant) })
    else {
      overlays.show(toast: read.data == nil ? read.message ?? String(localized: "Loading") : String(localized: "This task changed. Open it to send a message."))
      return
    }
    message.wrappedValue = ""
    Task {
      if await CardSender(store: store, sync: sync, overlays: overlays).send(operation, words: words, task: row.id, memory: memory, to: row.mac.id) {
        sent = words
      }
    }
  }
}
