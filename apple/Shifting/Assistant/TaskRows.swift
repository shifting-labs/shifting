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

/// Tasks under the Up front window: "Tasks n", then one slim row per task at work; a row opens its running card in place. Gone
/// when nothing runs.
struct TasksSection: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(HomeMemory.self) private var memory
  let home: HomeModel
  let actions: HomeActions

  var body: some View {
    let list = HomeTaskList(home: home, openTasks: memory.openTasks, reads: reads, tasks: store.tasks)
    VStack(alignment: .leading, spacing: 10) {
      if !list.items.isEmpty {
        HStack(spacing: 6) {
          Text("Tasks").shFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(SH.fg)
          Text("\(list.running)").shFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.fg2).monospacedDigit()
        }
        .padding(.horizontal, 2).padding(.top, 12)
        .accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
        // One list, so a card keeps its place and what was typed in it as its task's state changes.
        ForEach(list.items) { item in
          if item.open {
            RunningCard(row: item.row, failed: item.failed, failure: item.failure, actions: actions)
          } else {
            RunningRow(row: item.row) { withAnimation(.easeOut(duration: 0.2)) { memory.openTasks[item.id] = item.row } }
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

/// One running task in 58 points on the working tint: the pulsing tile, its title and current step, a ticking m:ss, and an amber
/// line sliding under it.
struct RunningRow: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(HomeMemory.self) private var memory
  let row: HomeModel.Row
  let open: () -> Void

  var body: some View {
    Button(action: open) {
      HStack(spacing: 10) {
        Pulse(size: 16, color: Hue.amber.color)
          .frame(width: 30, height: 30).background(SH.color(0xF2E6C6, 0x544A30), in: RoundedRectangle(cornerRadius: 9))
        VStack(alignment: .leading, spacing: 0) {
          Text(row.row.title).shFont(15.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg).lineLimit(1).truncationMode(.tail)
          if let step = row.row.step {
            Text(step).shFont(13.5, 18, relativeTo: .footnote).foregroundStyle(SH.fg2).lineLimit(1).truncationMode(.tail)
          }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        Ticker(start: Date(milliseconds: row.row.startedAt)).shFont(13.5, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
      }
      .padding(.horizontal, 12).padding(.vertical, 8).frame(minHeight: 58)
      .background(HomeInk.working, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(HomeInk.workingLine, lineWidth: 1) }
      .overlay(alignment: .bottomLeading) { Slider(still: reduceMotion || memory.frozen) }
      .clipShape(RoundedRectangle(cornerRadius: 16))
      .contentShape(RoundedRectangle(cornerRadius: 16))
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
      let seconds = max(0, Int((memory.frozenAt ?? date).timeIntervalSince(start)))
      Text(verbatim: seconds >= 3600 ? String(format: "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60) : String(format: "%d:%02d", seconds / 60, seconds % 60))
        .monospacedDigit()
    }
    .accessibilityHidden(true)
  }
}

/// The 2-point amber line sliding along a running row's bottom; a still, faint full line with Reduce Motion.
private struct Slider: View {
  let still: Bool

  var body: some View {
    Group {
      if still {
        Rectangle().fill(Hue.amber.color.opacity(0.35))
      } else {
        // Core Animation slides it: a per-frame clock here laid all of Home out again on every frame a task ran.
        LayerLoop(kind: .slide, color: Hue.amber.color)
      }
    }
    .frame(height: 2)
    .accessibilityHidden(true)
  }
}

/// A running task opened in place: Running, its key, how long it has run and a close chevron; the step it is on, its linked items,
/// its plan as a timeline, the latest lines, then Message the agent, Stop and View conversation. Failed while open it turns red and
/// offers Retry; looking stuck, amber with Restart.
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
  @State private var sent: String?
  /// The turn Stop was tapped for, while it asks to confirm. Confirming stops that turn or nothing, never one that started since.
  @State private var stopping: String?

  init(row: HomeModel.Row, failed: Bool, failure: HomeModel.Card?, actions: HomeActions, stopping: String? = nil) {
    self.row = row
    self.failed = failed
    self.failure = failure
    self.actions = actions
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
    let plan = task?.currentTurn?.plan ?? []
    let now = plan.firstIndex { $0.state == .inProgress }
    let stuck = row.row.stuck != nil && !failed
    let subject = HomeSubject(kind: .task, state: failed ? .failed : .running, ref: row.row.title, title: nil, author: nil, workspaceID: row.row.workspaceID, number: nil,
                              taskID: row.row.taskID, workItemID: nil, ticket: nil)
    VStack(alignment: .leading, spacing: 8) {
      HStack(spacing: 6) {
        KindDot(label: failed ? String(localized: "Failed") : stuck ? String(localized: "Looks stuck") : String(localized: "Running"),
                icon: failed ? "circle-x" : stuck ? "hourglass" : "activity", hue: failed ? .red : .amber)
        SubjectKey(subject: subject) { actions.openTask(row.row.taskID, mac: row.mac) }.frame(maxWidth: .infinity, alignment: .leading)
        if failed {
          Text(Feed.waited(failure?.card.since.map { Date(milliseconds: $0) } ?? .now)).shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2)
        } else {
          Ticker(start: Date(milliseconds: row.row.startedAt)).shFont(13, 17, relativeTo: .footnote).foregroundStyle(Hue.amber.color)
        }
        Button { withAnimation(.easeOut(duration: 0.2)) { memory.openTasks[row.id] = nil } } label: {
          DesignIcon("chevron-up", size: 17).foregroundStyle(SH.fg2).frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(-10).padding(.leading, 4)
        .accessibilityLabel("Close")
      }
      .frame(minHeight: 24)
      Text(stepLine(plan: plan, now: now, stuck: stuck)).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg).lineLimit(2)
        .frame(maxWidth: .infinity, alignment: .leading)
      LinkChips(links: row.row.links) { actions.open($0, mac: row.mac) }
      if !plan.isEmpty {
        VStack(spacing: 0) {
          ForEach(Array(plan.enumerated()), id: \.offset) { index, step in
            let state = stepState(step, index: index, now: now, stuck: stuck)
            HStack(spacing: 8) {
              DesignIcon(state.icon, size: 15).foregroundStyle(state.hue.color)
              Text(step.text).shFont(14, 19, relativeTo: .subheadline).foregroundStyle(step.state == .pending && !state.current ? SH.fg2 : SH.fg)
                .lineLimit(1).truncationMode(.tail).frame(maxWidth: .infinity, alignment: .leading)
              if let note = state.note {
                Text(note).shFont(12.5, 16, relativeTo: .caption).foregroundStyle(state.hue.color).fixedSize()
              }
            }
            .frame(minHeight: 28)
          }
        }
      }
      if let lines = latest(task), !lines.isEmpty {
        VStack(alignment: .leading, spacing: 1) {
          Text("Latest output").shFont(12, 16, relativeTo: .caption).foregroundStyle(SH.fg2).padding(.bottom, 3)
          ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
            Text(line.0).shFont(12.5, 18, mono: true, relativeTo: .caption).foregroundStyle(line.1 ? Hue.red.color : SH.fg)
              .frame(maxWidth: .infinity, alignment: .leading)
          }
        }
        .padding(.horizontal, 10).padding(.top, 7).padding(.bottom, 8)
        .background(SH.raised, in: RoundedRectangle(cornerRadius: 10))
      }
      footer(task: task, stuck: stuck, now: now)
    }
    .modifier(QueueCardFrame(stuck: stuck, working: !failed && !stuck, failed: failed))
    // A failed task has no current turn left to read, and a newer read would drop the step it failed on.
    .modifier(ReadPolling(addresses: failed ? [] : [ReadAddress(macID: row.mac.id, query: .task(workspaceID: row.row.workspaceID, taskID: row.row.taskID))],
                          interval: .seconds(10)))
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
      return ("circle-dot", .amber, nil, true)
    }
    return step.state == .completed ? ("circle-check", .green, nil, false) : ("circle", .grey, nil, false)
  }

  /// The newest steps the agent took, three of them, the failed one in red.
  private func latest(_ task: ReadTaskDetail?) -> [(String, Bool)]? {
    task?.currentTurn?.activity.map { Array($0.suffix(3)).map { ($0.title, $0.state == .failed) } }
  }

  @ViewBuilder private func footer(task: ReadTaskDetail?, stuck: Bool, now: Int?) -> some View {
    let turn = Self.turn(of: task, in: row.row, isPreview: store.isPreview)
    VStack(spacing: 6) {
      if !failed {
        HStack(spacing: 6) {
          TextField("Message the agent…", text: message).shFont(15, 20, relativeTo: .subheadline).submitLabel(.send).onSubmit { steer(turn) }
          if !message.wrappedValue.trimmingCharacters(in: .whitespaces).isEmpty {
            Button { steer(turn) } label: {
              DesignIcon("arrow-up", size: 17).foregroundStyle(SH.inverse).frame(width: 36, height: 36).background(SH.fg, in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Send to the agent")
          }
        }
        .padding(.leading, 14).padding(.trailing, 4).frame(minHeight: 44)
        .background(SH.surface, in: Capsule())
        .overlay { Capsule().strokeBorder(HomeInk.workingLine, lineWidth: 1) }
        if let sent {
          HStack(spacing: 6) {
            DesignIcon("check", size: 14).foregroundStyle(Hue.green.color)
            Text("Sent to the agent · \(sent) · now").lineLimit(1).truncationMode(.tail)
          }
          .shFont(13.5, 18, relativeTo: .footnote).foregroundStyle(SH.fg2).padding(.horizontal, 4)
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
        HStack(spacing: 6) {
          FooterButton(button: FooterButton.Model(control: "bstop", label: String(localized: "Stop"), icon: nil, aria: String(localized: "Stop"), kind: .destructive,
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
        Button { actions.openTask(row.row.taskID, mac: row.mac) } label: {
          Text("View conversation").shFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2).padding(.horizontal, 8).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        Spacer(minLength: 0)
        if failed, let failure {
          // Dismiss here holds like any other, and the card closes with its task's Failed card.
          Button {
            let look = HomeHold.look("dismiss")
            actions.hold(HomeHold(key: failure.id, mac: failure.mac.id, subject: .card(failure.card), option: failure.card.dismiss.id, control: "dismiss",
                                  present: HomeHold.present(failure.card.dismiss), past: failure.card.dismiss.done, icon: look.icon, hue: look.hue, text: nil, findings: nil,
                                  startedAt: .now))
            memory.openTasks[row.id] = nil
          } label: {
            Text(failure.card.dismiss.label).shFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2).padding(.horizontal, 8).frame(minHeight: 44)
              .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
        }
      }
      .padding(.horizontal, -8).padding(.top, -2).padding(.bottom, -4)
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
