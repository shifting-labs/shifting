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

/// Tasks under the Up front window: "Tasks n", then a card with one row per task at work; a row opens in place. Gone when nothing
/// runs.
struct TasksSection: View {
  @Environment(HomeMemory.self) private var memory
  let home: HomeModel
  let actions: HomeActions
  /// Scrolls Home to a view's id, as a row opens into its card.
  var reveal: (String) -> Void = { _ in }

  var body: some View {
    let running = Set(home.rows.map(\.row.taskID))
    // A task that failed with its card open stays here until the card is closed; then its Failed card waits in Decide.
    let ended = memory.openTasks.values.filter { !running.contains($0.row.taskID) }.sorted { $0.row.startedAt < $1.row.startedAt }
    if !home.rows.isEmpty || !ended.isEmpty {
      HStack(spacing: 8) {
        Text("Tasks").slateText(.h4).foregroundStyle(Slate.foreground)
        Text("\(home.rows.count)").slateText(.muted).foregroundStyle(Slate.mutedForeground).monospacedDigit()
      }
      .padding(.top, 8)
      .accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
      SlateCard {
        ForEach(Array(home.rows.enumerated()), id: \.element.id) { index, row in
          if index > 0 {
            SlateDivider()
          }
          if memory.openTasks[row.row.taskID] != nil {
            RunningCard(row: row, failure: nil, actions: actions) { reveal("task:\(row.row.taskID)") }.id("task:\(row.row.taskID)")
          } else {
            RunningRow(row: row) {
              withAnimation(.easeOut(duration: 0.2)) { memory.openTasks[row.row.taskID] = row }
              reveal("task:\(row.row.taskID)")
            }
          }
        }
        ForEach(Array(ended.enumerated()), id: \.element.id) { index, row in
          if index > 0 || !home.rows.isEmpty {
            SlateDivider()
          }
          RunningCard(row: row, failure: home.cards.first { $0.mac.id == row.mac.id && $0.card.kind == .failed && $0.card.taskID == row.row.taskID }, actions: actions)
        }
      }
    }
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
      let seconds = max(0, Int((memory.frozenAt ?? date).timeIntervalSince(start)))
      Text(verbatim: seconds >= 3600 ? String(format: "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60) : String(format: "%d:%02d", seconds / 60, seconds % 60))
        .monospacedDigit()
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
  /// The task's Failed card, once it failed with this card open.
  let failure: HomeModel.Card?
  let actions: HomeActions
  /// The Mac's steps and output came after the card opened, so the card grew.
  let loaded: () -> Void
  @State private var message = ""
  @State private var sent: String?
  @State private var confirmingStop: Bool

  init(row: HomeModel.Row, failure: HomeModel.Card?, actions: HomeActions, confirmingStop: Bool = false, loaded: @escaping () -> Void = {}) {
    self.row = row
    self.failure = failure
    self.actions = actions
    self.loaded = loaded
    _confirmingStop = State(initialValue: confirmingStop)
  }

  private var task: ReadTaskDetail? {
    if case let .task(detail) = sync.reads.state(.task(workspaceID: row.row.workspaceID, taskID: row.row.taskID), macID: row.mac.id).data {
      return detail
    }
    return nil
  }

  var body: some View {
    let task = task
    let plan = task?.currentTurn?.plan ?? []
    let now = plan.firstIndex { $0.state == .inProgress }
    let failed = failure != nil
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
          withAnimation(.easeOut(duration: 0.2)) { memory.openTasks[row.row.taskID] = nil }
        }
        .padding(.vertical, -10).padding(.leading, -8).padding(.trailing, -14)
      }
      .frame(minHeight: 24)
      Text(stepLine(plan: plan, now: now, failed: failed, stuck: stuck)).slateText(.muted).foregroundStyle(Slate.foreground).lineLimit(2)
        .frame(maxWidth: .infinity, alignment: .leading)
      LinkChips(links: row.row.links) { actions.open($0, mac: row.mac) }
      if !plan.isEmpty {
        VStack(spacing: 0) {
          ForEach(Array(plan.enumerated()), id: \.offset) { index, step in
            let state = stepState(step, index: index, now: now, failed: failed, stuck: stuck)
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
      footer(task: task, failed: failed, stuck: stuck, plan: plan, now: now)
    }
    .padding(16)
    .accessibilityElement(children: .contain)
    .modifier(ReadPolling(addresses: [ReadAddress(macID: row.mac.id, query: .task(workspaceID: row.row.workspaceID, taskID: row.row.taskID))], interval: .seconds(10)))
    // A read keeps its data through later refreshes, so this happens once.
    .onChange(of: task == nil) { _, missing in
      if !missing {
        loaded()
      }
    }
  }

  private func stepLine(plan: [ReadTaskPlanStep], now: Int?, failed _: Bool, stuck: Bool) -> String {
    if let failure {
      return failure.card.verdict
    }
    let position = now.map { String(localized: "step \($0 + 1) of \(plan.count)") }
    if stuck, let since = row.row.stuck?.since {
      return [String(localized: "No output for \(Feed.waited(Date(milliseconds: since)))"), position].compactMap(\.self).joined(separator: " · ")
    }
    let doing = now.map { plan[$0].text } ?? row.row.step ?? String(localized: "Working")
    return [doing, position].compactMap(\.self).joined(separator: " · ")
  }

  private func stepState(_ step: ReadTaskPlanStep, index: Int, now: Int?, failed: Bool, stuck: Bool) -> (icon: String, hue: Hue, note: String?, current: Bool) {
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

  @ViewBuilder private func footer(task: ReadTaskDetail?, failed: Bool, stuck: Bool, plan _: [ReadTaskPlanStep], now: Int?) -> some View {
    let turn = task?.currentTurn?.turnID
    VStack(spacing: 12) {
      if !failed {
        HStack(spacing: 8) {
          TextField("Message the agent…", text: $message, prompt: Text("Message the agent…").foregroundStyle(Slate.mutedForeground))
            .slateText(.muted).foregroundStyle(Slate.foreground).submitLabel(.send).onSubmit { steer(turn) }
          if !message.trimmingCharacters(in: .whitespaces).isEmpty {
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
      if confirmingStop {
        ConfirmBox(confirm: HomeOption.Confirm(question: String(localized: "Stops the task after the current command. Changes so far stay on the branch."),
                                               button: String(localized: "Stop")), cancel: { confirmingStop = false })
        {
          confirmingStop = false
          if let turn {
            Task { await CardSender(store: store, sync: sync, overlays: overlays).send(.stop(target: .task(taskID: row.row.taskID, turnID: turn)), to: row.mac.id) }
          }
        }
      } else {
        HStack(spacing: 8) {
          if failed, let failure, let retry = failure.card.options.first(where: { $0.id == "retry" }) ?? failure.card.options.first {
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
          } else {
            FooterButton(button: FooterButton.Model(control: "bstop", label: String(localized: "Stop"), icon: nil, aria: String(localized: "Stop"), kind: .secondary,
                                                    disabled: turn == nil) { confirmingStop = true }, hold: nil) { confirmingStop = true }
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
            memory.openTasks[row.row.taskID] = nil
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

  private func steer(_ turn: String?) {
    let words = message.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !words.isEmpty, let turn else { return }
    message = ""
    // The steer names the turn and task version this iPhone read last, as the task page's own guidance does.
    let address = ReadAddress(macID: row.mac.id, query: .task(workspaceID: row.row.workspaceID, taskID: row.row.taskID))
    let read = sync.reads.state(address.query, macID: row.mac.id)
    let operation = store.isPreview ? RemoteOperation.steer(target: .task(taskID: row.row.taskID, turnID: turn), text: words)
      : sync.activeGrant(row.mac.id).flatMap { grant in try? TaskGuidance(read: read, address: address, grant: grant).operation(text: words, read: read, address: address, grant: grant) }
    guard let operation else {
      overlays.show(toast: String(localized: "This task changed. Open it to send a message."))
      return
    }
    Task {
      if await CardSender(store: store, sync: sync, overlays: overlays).send(operation, to: row.mac.id) {
        sent = words
      } else {
        message = words
      }
    }
  }
}
