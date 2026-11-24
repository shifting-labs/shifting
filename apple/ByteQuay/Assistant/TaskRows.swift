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

/// Tasks under the Up front window: "Tasks n", then one slim row per task at work; a row opens its running card in place. Gone
/// when nothing runs.
struct TasksSection: View {
  @Environment(HomeMemory.self) private var memory
  let home: HomeModel
  let actions: HomeActions

  var body: some View {
    let running = Set(home.rows.map(\.row.taskID))
    // A task that failed with its card open stays here until the card is closed; then its Failed card waits in Decide.
    let ended = memory.openTasks.values.filter { !running.contains($0.row.taskID) }.sorted { $0.row.startedAt < $1.row.startedAt }
    if !home.rows.isEmpty || !ended.isEmpty {
      HStack(spacing: 6) {
        Text("Tasks").bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg)
        Text("\(home.rows.count)").bqFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.fg2).monospacedDigit()
      }
      .padding(.horizontal, 2).padding(.top, 12)
      .accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
      ForEach(home.rows) { row in
        if memory.openTasks[row.row.taskID] != nil {
          RunningCard(row: row, failure: nil, actions: actions)
        } else {
          RunningRow(row: row) { withAnimation(.easeOut(duration: 0.2)) { memory.openTasks[row.row.taskID] = row } }
        }
      }
      ForEach(ended) { row in
        RunningCard(row: row, failure: home.cards.first { $0.mac.id == row.mac.id && $0.card.kind == .failed && $0.card.taskID == row.row.taskID }, actions: actions)
      }
    }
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
        Pulse(size: 16).foregroundStyle(Hue.amber.color)
          .frame(width: 30, height: 30).background(BQ.color(0xF2E6C6, 0x544A30), in: RoundedRectangle(cornerRadius: 9))
        VStack(alignment: .leading, spacing: 0) {
          Text(row.row.title).bqFont(15.5, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg).lineLimit(1).truncationMode(.tail)
          if let step = row.row.step {
            Text(step).bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).lineLimit(1).truncationMode(.tail)
          }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        Ticker(start: Date(milliseconds: row.row.startedAt)).bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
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
    TimelineView(.periodic(from: .now, by: 1)) { context in
      let seconds = max(0, Int((memory.frozenAt ?? context.date).timeIntervalSince(start)))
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
    GeometryReader { box in
      if still {
        Rectangle().fill(Hue.amber.color.opacity(0.35)).frame(height: 2)
      } else {
        TimelineView(.animation) { context in
          let phase = context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.8) / 1.8
          let eased = 0.5 - cos(phase * .pi * 2) / 2
          Rectangle().fill(Hue.amber.color).frame(width: box.size.width * 0.35, height: 2)
            .offset(x: box.size.width * 0.35 * (-1.1 + 4 * eased))
        }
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
  /// The task's Failed card, once it failed with this card open.
  let failure: HomeModel.Card?
  let actions: HomeActions
  @State private var message = ""
  @State private var sent: String?
  @State private var confirmingStop: Bool

  init(row: HomeModel.Row, failure: HomeModel.Card?, actions: HomeActions, confirmingStop: Bool = false) {
    self.row = row
    self.failure = failure
    self.actions = actions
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
    VStack(alignment: .leading, spacing: 8) {
      HStack(spacing: 6) {
        KindDot(label: failed ? String(localized: "Failed") : stuck ? String(localized: "Looks stuck") : String(localized: "Running"),
                icon: failed ? "circle-x" : stuck ? "hourglass" : "activity", hue: failed ? .red : .amber)
        SubjectKey(subject: subject) { actions.openTask(row.row.taskID, mac: row.mac) }.frame(maxWidth: .infinity, alignment: .leading)
        if failed {
          Text(Feed.waited(failure?.card.since.map { Date(milliseconds: $0) } ?? .now)).bqFont(13, 17, relativeTo: .footnote).foregroundStyle(BQ.fg2)
        } else {
          Ticker(start: Date(milliseconds: row.row.startedAt)).bqFont(13, 17, relativeTo: .footnote).foregroundStyle(Hue.amber.color)
        }
        Button { withAnimation(.easeOut(duration: 0.2)) { memory.openTasks[row.row.taskID] = nil } } label: {
          DesignIcon("chevron-up", size: 17).foregroundStyle(BQ.fg2).frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(-10).padding(.leading, 4)
        .accessibilityLabel("Close")
      }
      .frame(minHeight: 24)
      Text(stepLine(plan: plan, now: now, failed: failed, stuck: stuck)).bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg).lineLimit(2)
        .frame(maxWidth: .infinity, alignment: .leading)
      LinkChips(links: row.row.links) { actions.open($0, mac: row.mac) }
      if !plan.isEmpty {
        VStack(spacing: 0) {
          ForEach(Array(plan.enumerated()), id: \.offset) { index, step in
            let state = stepState(step, index: index, now: now, failed: failed, stuck: stuck)
            HStack(spacing: 8) {
              DesignIcon(state.icon, size: 15).foregroundStyle(state.hue.color)
              Text(step.text).bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(step.state == .pending && !state.current ? BQ.fg2 : BQ.fg)
                .lineLimit(1).truncationMode(.tail).frame(maxWidth: .infinity, alignment: .leading)
              if let note = state.note {
                Text(note).bqFont(12.5, 16, relativeTo: .caption).foregroundStyle(state.hue.color).fixedSize()
              }
            }
            .frame(minHeight: 28)
          }
        }
      }
      if let lines = latest(task), !lines.isEmpty {
        VStack(alignment: .leading, spacing: 1) {
          Text("Latest output").bqFont(12, 16, relativeTo: .caption).foregroundStyle(BQ.fg2).padding(.bottom, 3)
          ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
            Text(line.0).bqFont(12.5, 18, mono: true, relativeTo: .caption).foregroundStyle(line.1 ? Hue.red.color : BQ.fg)
              .frame(maxWidth: .infinity, alignment: .leading)
          }
        }
        .padding(.horizontal, 10).padding(.top, 7).padding(.bottom, 8)
        .background(BQ.raised, in: RoundedRectangle(cornerRadius: 10))
      }
      footer(task: task, failed: failed, stuck: stuck, plan: plan, now: now)
    }
    .modifier(QueueCardFrame(stuck: stuck, working: !failed && !stuck, failed: failed))
    .modifier(ReadPolling(addresses: [ReadAddress(macID: row.mac.id, query: .task(workspaceID: row.row.workspaceID, taskID: row.row.taskID))], interval: .seconds(10)))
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
      return ("circle-dot", .amber, nil, true)
    }
    return step.state == .completed ? ("circle-check", .green, nil, false) : ("circle", .grey, nil, false)
  }

  /// The newest steps the agent took, three of them, the failed one in red.
  private func latest(_ task: ReadTaskDetail?) -> [(String, Bool)]? {
    task?.currentTurn?.activity.map { Array($0.suffix(3)).map { ($0.title, $0.state == .failed) } }
  }

  @ViewBuilder private func footer(task: ReadTaskDetail?, failed: Bool, stuck: Bool, plan _: [ReadTaskPlanStep], now: Int?) -> some View {
    let turn = task?.currentTurn?.turnID
    VStack(spacing: 6) {
      if !failed {
        HStack(spacing: 6) {
          TextField("Message the agent…", text: $message).bqFont(15, 20, relativeTo: .subheadline).submitLabel(.send).onSubmit { steer(turn) }
          if !message.trimmingCharacters(in: .whitespaces).isEmpty {
            Button { steer(turn) } label: {
              DesignIcon("arrow-up", size: 17).foregroundStyle(BQ.inverse).frame(width: 36, height: 36).background(BQ.fg, in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Send to the agent")
          }
        }
        .padding(.leading, 14).padding(.trailing, 4).frame(minHeight: 44)
        .background(BQ.surface, in: Capsule())
        .overlay { Capsule().strokeBorder(HomeInk.workingLine, lineWidth: 1) }
        if let sent {
          HStack(spacing: 6) {
            DesignIcon("check", size: 14).foregroundStyle(Hue.green.color)
            Text("Sent to the agent · \(sent) · now").lineLimit(1).truncationMode(.tail)
          }
          .bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).padding(.horizontal, 4)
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
        HStack(spacing: 6) {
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
            FooterButton(button: FooterButton.Model(control: "bstop", label: String(localized: "Stop"), icon: nil, aria: String(localized: "Stop"), kind: .destructive,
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
        Button { actions.openTask(row.row.taskID, mac: row.mac) } label: {
          Text("View conversation").bqFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2).padding(.horizontal, 8).frame(minHeight: 44).contentShape(Rectangle())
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
            memory.openTasks[row.row.taskID] = nil
          } label: {
            Text(failure.card.dismiss.label).bqFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2).padding(.horizontal, 8).frame(minHeight: 44)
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
