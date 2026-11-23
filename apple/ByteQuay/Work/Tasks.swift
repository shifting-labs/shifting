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

/// Tasks on every Mac: Needs you, Running, Results and Stopped, with + for a new one.
struct TaskList: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let tasks = store.tasks.filter { store.selectedMacID == nil || $0.macID == store.selectedMacID }
    let decisions = feed.decisions
    let results = feed.results(keeping: shell.undo?.key).filter { store.selectedMacID == nil || $0.run.task.macID == store.selectedMacID }
    VStack(spacing: 0) {
      NavHeader(title: "Tasks", subtitle: store.selectedMacID.map { feed.mac($0).name } ?? String(localized: "All Macs")) { BackButton() } trailing: {
        GlassButton(icon: "plus", label: "New task") { NewTaskSheet.present(overlays: overlays, feed: feed, store: store) }
      }
      let decision = { (task: TaskSummary) in decisions.first { $0.task?.id == task.id && $0.mac.id == task.macID } }
      let deadline = { (task: TaskSummary) in decision(task)?.deadline }
      // A grouped List, so a result swipes left to Dismiss the way iOS lists do.
      List {
        section("Needs you", tasks.filter { $0.status == .needsInput }.sorted { (deadline($0) ?? .distantFuture) < (deadline($1) ?? .distantFuture) }) { task in
          TaskRow(task: task, mac: feed.mac(task.macID), line: decision(task).map { $0.isQuestion ? String(localized: "Asked you a question") : String(localized: "Waiting for your approval") },
                  deadline: deadline(task))
        }
        section("Running", tasks.filter { $0.status == .running }) { task in
          TaskRow(task: task, mac: feed.mac(task.macID), line: feed.run(task).step)
        }
        if !results.isEmpty {
          Section {
            ForEach(results) { result in
              ResultRow(result: result)
            }
          } header: {
            heading("Results", count: results.count)
          }
        }
        section("Stopped", tasks.filter { $0.status == .stopped || $0.status == .failed }) { task in
          TaskRow(task: task, mac: feed.mac(task.macID), line: task.status == .failed ? String(localized: "Failed") : String(localized: "Stopped"))
        }
        if tasks.isEmpty {
          Text("No tasks").bqFont(17, 22).foregroundStyle(BQ.fg2).frame(maxWidth: .infinity).padding(.top, 80).listRowBackground(Color.clear)
        }
        Color.clear.frame(height: 90).listRowBackground(Color.clear)
      }
      .listStyle(.insetGrouped)
      .listSectionSpacing(.compact)
      .scrollContentBackground(.hidden)
      .environment(\.defaultMinListRowHeight, 0)
    }
    .background(BQ.grouped)
    .toolbar(.hidden, for: .navigationBar)
  }

  @ViewBuilder private func section(_ title: LocalizedStringKey, _ tasks: [TaskSummary], row: @escaping (TaskSummary) -> TaskRow) -> some View {
    if !tasks.isEmpty {
      Section {
        ForEach(tasks, id: \.scopedID) { task in
          Button { shell.workPath.append(TaskRoute(macID: task.macID, taskID: task.id)) } label: { row(task) }
            .buttonStyle(.plain)
            .listRowInsets(EdgeInsets())
            .listRowBackground(BQ.page)
            .listRowSeparatorTint(BQ.sep)
        }
      } header: {
        heading(title, count: tasks.count)
      }
    }
  }

  private func heading(_ title: LocalizedStringKey, count: Int) -> some View {
    HStack(spacing: 6) {
      Text(title).textCase(.uppercase)
      Text(String(count))
    }
    .bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.fg2)
    .textCase(nil).padding(.top, 6)
    .accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
  }
}

/// A task: its state, title, what it is doing when the Mac says, the Mac and repository, and time left or taken.
struct TaskRow: View {
  let task: TaskSummary
  let mac: MacBadge
  var title: String?
  /// Its latest status or result summary; none when the Mac sends neither.
  let line: String?
  var deadline: Date?
  var finishedAt: Date?

  var body: some View {
    let look = Self.look(task.status)
    HStack(alignment: .top, spacing: 12) {
      Group {
        if task.status == .running {
          Spinner(size: 18)
        } else {
          DesignIcon(look.icon, size: 18)
        }
      }
      .foregroundStyle(look.color).padding(.top, 2)
      VStack(alignment: .leading, spacing: 2) {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
          Text(MarkdownView.title(title ?? task.title)).bqTitle().foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
          if let deadline {
            TimelineView(.periodic(from: .now, by: 1)) { context in
              let left = deadline.timeIntervalSince(context.date)
              Text(Feed.countdown(left)).monospacedDigit().foregroundStyle(left < 60 ? BQ.warn : BQ.fg2).bqFont(14, 19, relativeTo: .subheadline)
            }
          } else {
            Text(Feed.span(Double(task.runSeconds(finishedAt: finishedAt)))).bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
          }
        }
        if let line, !line.isEmpty {
          Text(line).bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
        }
        HStack(spacing: 5) {
          MacLabel(mac: mac)
          Text(task.repository).padding(.leading, 4)
        }
        .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).padding(.top, 2)
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 12)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(BQ.page)
    .contentShape(Rectangle())
    .accessibilityElement(children: .combine)
  }

  static func look(_ status: TaskStatus) -> (icon: String, color: Color, label: String, tint: Color) {
    switch status {
    case .needsInput: ("circle-alert", BQ.warn, String(localized: "Needs you"), BQ.warnTint)
    case .running: ("loader", BQ.info, String(localized: "Running"), BQ.infoTint)
    case .completed: ("circle-check", BQ.ok, String(localized: "Result"), BQ.okTint)
    case .failed: ("circle-x", BQ.bad, String(localized: "Failed"), BQ.badTint)
    case .stopped: ("circle-stop", BQ.fg2, String(localized: "Stopped"), BQ.pill)
    }
  }
}

/// A result in Tasks; swiping left dismisses it, which leaves "Dismissed · Undo" for five seconds.
private struct ResultRow: View {
  @Environment(AppStore.self) private var store
  @Environment(Shell.self) private var shell
  let result: Feed.Result

  var body: some View {
    let key = Feed.resultKey(macID: result.run.mac.id, id: result.id)
    Group {
      if shell.undo?.key == key {
        HStack(spacing: 10) {
          DesignIcon("archive", size: 16).foregroundStyle(BQ.fg2)
          Text("Dismissed · \(result.title)").bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2).lineLimit(1)
            .frame(maxWidth: .infinity, alignment: .leading)
          Button("Undo") {
            store.undismissResult(key)
            shell.undo = nil
          }
          .buttonStyle(.plain)
          .bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.brandText).frame(minHeight: 44)
        }
        .padding(.horizontal, 16).frame(minHeight: 56)
      } else {
        Button { shell.workPath.append(TaskRoute(macID: result.run.task.macID, taskID: result.run.task.id)) } label: {
          TaskRow(task: result.run.task, mac: result.run.mac, title: result.title, line: result.line.isEmpty ? nil : result.line,
                  finishedAt: result.result.map { Date(milliseconds: $0.updatedAt) })
        }
        .buttonStyle(.plain)
        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
          Button("Dismiss", role: .destructive) {
            store.dismissResult(key)
            shell.undo = Shell.Undo(title: result.title, key: key)
          }
        }
      }
    }
    .listRowInsets(EdgeInsets())
    .listRowBackground(BQ.page)
    .listRowSeparatorTint(BQ.sep)
  }
}

extension TaskScreen {
  /// The agent's final message as the Mac shows it, in Markdown at reading weight, with the facts the Mac read.
  static func resultCard(_ result: ReadTaskLatestResult) -> some View {
    BQCard(strip: nil) {
      CardKicker(icon: "circle-check", text: "Result", color: BQ.ok,
                 side: StatusChip(text: String(localized: "Finished \(Feed.clock(Date(milliseconds: result.updatedAt)))")))
      Facts(facts: (result.findings.map { [Feed.fact($0)] } ?? []) + (result.pullRequest.map { [Feed.fact($0)] } ?? []))
      MarkdownView(text: result.text, size: 16).foregroundStyle(BQ.fg).textSelection(.enabled)
      if result.truncated {
        HStack(spacing: 6) {
          DesignIcon("scissors", size: 13)
          Text("Shortened · full result on the Mac")
        }
        .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
      }
    }
  }
}

/// A sheet's prompt box: three lines with hold to talk in the corner; Return sends.
struct PromptField: View {
  @Environment(Talk.self) private var talk
  @Binding var text: String
  let target: String
  let send: () -> Void

  var body: some View {
    VStack(spacing: 8) {
      if talk.target == target {
        TalkPanel(verb: "Starting", now: "Start")
          .padding(EdgeInsets(top: 4, leading: 14, bottom: 4, trailing: 14))
          .frame(maxWidth: .infinity, minHeight: 94, alignment: .topLeading)
          .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.brand, lineWidth: 1.5) }
      } else {
        TextField("What should the agent do?", text: $text.sendingOnReturn(send), axis: .vertical)
          .lineLimit(3, reservesSpace: true).bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg)
          .padding(.horizontal, 14).padding(.vertical, 12)
          .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
          .submitLabel(.send).accessibilityLabel("Prompt")
      }
      HoldToTalkButton(target: target) { words in
        text = words
        send()
      } edit: { text = $0 }
    }
  }
}

/// The running turn's newest steps, as the Mac names them: what the agent is reading, editing or running now, then what it did.
struct ActivityList: View {
  let steps: [ReadTaskActivityStep]
  let count: Int
  let mac: MacBadge

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      HStack(spacing: 6) {
        Text("Activity").textCase(.uppercase)
        Text(String(count)).fontWeight(.medium)
      }
      .bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.fg2).kerning(0.3)
      VStack(spacing: 0) {
        ForEach(steps.indices, id: \.self) { index in
          let step = steps[index]
          let now = step.state == .running
          HStack(alignment: .center, spacing: 12) {
            DesignIcon(now ? "activity" : step.icon, size: 16).foregroundStyle(now ? BQ.info : step.state == .failed ? BQ.bad : BQ.fg2)
              .frame(width: 30, height: 30).background(now ? BQ.infoTint : BQ.pill, in: RoundedRectangle(cornerRadius: 8))
            VStack(alignment: .leading, spacing: 1) {
              Text(step.verb).bqFont(13, 17, weight: .semibold, relativeTo: .footnote).foregroundStyle(now ? BQ.info : BQ.fg2)
              Text(verbatim: step.target).bqFont(14, 19, mono: true, relativeTo: .subheadline).foregroundStyle(BQ.fg).lineLimit(2)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Text(now ? String(localized: "now") : Feed.shortAge(Date(milliseconds: step.at))).bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
          }
          .padding(.horizontal, 14).padding(.vertical, 10)
          .overlay(alignment: .top) {
            if index > 0 {
              Rectangle().fill(BQ.sep).frame(height: 0.5).padding(.leading, 56)
            }
          }
          .accessibilityElement(children: .combine)
        }
        if count > steps.count {
          Text("\(count - steps.count) earlier steps on \(mac.name)").bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
            .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 14).padding(.vertical, 10)
            .overlay(alignment: .top) { Rectangle().fill(BQ.sep).frame(height: 0.5) }
        }
      }
      .background(BQ.page, in: RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
    }
    .padding(.top, 4)
  }
}

/// The task's composer. It owns the draft, so typing redraws only this bar, not the result and request above it. While a turn
/// runs, an empty field stops it and words guide it; otherwise words follow up.
struct TaskComposer: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  let task: TaskSummary
  let mac: MacBadge
  let run: Feed.Run
  var backdrop = BQ.page
  /// The words in the empty field while the task runs, and once it is idle.
  var prompts = (running: String(localized: "Guide this task"), idle: String(localized: "Follow up"))
  /// Its Mac is offline: nothing to stop from here, and what is typed waits on this iPhone.
  var away = false
  /// While the task runs, Send queues the words to run after this turn, as the Mac's Run next does, instead of steering it.
  var queues = false
  @State private var draft = ""

  var body: some View {
    let guiding = task.status == .running
    Composer(id: "task:\(task.scopedID)", prompt: guiding && !away ? prompts.running : prompts.idle, draft: $draft,
             stop: guiding && !away && run.detail?.currentTurn != nil ? (label: "Stop", action: { stop(task, run: run, mac: mac) }) : nil,
             backdrop: backdrop) { send(task, guiding: guiding) }
  }

  private func send(_ task: TaskSummary, guiding: Bool) {
    let text = draft.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !text.isEmpty else { return }
    guard var operation = InlineField.operation(guiding ? .guide : .continue, task: task, text: text, store: store, sync: sync) else {
      overlays.show(toast: String(localized: "Refresh the task, then try again"))
      return
    }
    // The guidance check above proved the read fresh; the queue holds the words at the task version it read.
    if queues, guiding, case .steer = operation, let workspace = task.workspaceID, let version = run.detail?.taskVersion {
      operation = .queueTask(workspaceID: workspace, taskID: task.id, expectedTaskVersion: version, text: text)
    }
    // Taken out as sent, so it can't go twice; back if sending fails.
    draft = ""
    Task {
      if await !CardSender(store: store, sync: sync, overlays: overlays).send(operation, to: task.macID), draft.isEmpty {
        draft = text
      }
    }
  }

  private func stop(_ task: TaskSummary, run: Feed.Run, mac: MacBadge) {
    guard let turn = run.detail?.currentTurn else { return }
    overlays.alert(String(localized: "Stop this task?"), message: "\(task.title) · \(mac.name)", actions: [
      .init(title: String(localized: "Stop"), destructive: true) {
        Task { await CardSender(store: store, sync: sync, overlays: overlays).send(.stop(target: .task(taskID: task.id, turnID: turn.turnID)), to: task.macID) }
      },
    ])
  }
}

/// New task: the Mac, one of its watched repositories, and what the agent should do.
struct NewTaskSheet: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  let macs: [MacBadge]
  @State var mac: UUID
  @State var repository: String?
  @State var prompt = ""

  static func present(overlays: Overlays, feed: Feed, store: AppStore) {
    guard let first = store.selectedMacID ?? feed.macs.first?.id else { return }
    overlays.sheet { NewTaskSheet(macs: feed.macs, mac: first) }
  }

  var body: some View {
    let repositories = store.repositories.filter { $0.macID == mac && $0.isVisible }
    let chosen = repositories.first { $0.id == repository } ?? repositories.first
    let name = macs.first { $0.id == mac }?.name ?? ""
    VStack(alignment: .leading, spacing: 12) {
      Text("New task").bqFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(BQ.fg)
      FlowRow(spacing: 8, lineSpacing: 8) {
        ForEach(macs) { badge in
          MacChip(mac: badge, selected: badge.id == mac) {
            mac = badge.id
            repository = nil
          }
        }
      }
      FlowRow(spacing: 6, lineSpacing: 6) {
        ForEach(repositories, id: \.scopedID) { repo in
          let on = repo.id == chosen?.id
          Button { repository = repo.id } label: {
            Text(repo.name).bqFont(13.5, 18, mono: true, relativeTo: .footnote).foregroundStyle(on ? BQ.inverse : BQ.fg)
              .padding(.horizontal, 12).frame(minHeight: 36).background(on ? BQ.fg : BQ.pill, in: Capsule())
          }
          .buttonStyle(.plain)
          .accessibilityAddTraits(on ? .isSelected : [])
        }
      }
      PromptField(text: $prompt, target: "newtask") { start(chosen, name: name) }
      Button { start(chosen, name: name) } label: {
        Label { Text("Start on \(name)") } icon: { DesignIcon("play", size: 17) }
          .bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(.white)
          .frame(maxWidth: .infinity, minHeight: 52).background(BQ.brand, in: Capsule())
      }
      .buttonStyle(.plain)
      .disabled(chosen == nil || prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
    }
  }

  private func start(_ repository: WatchedRepository?, name: String) {
    let text = prompt.trimmingCharacters(in: .whitespacesAndNewlines)
    guard let repository, !text.isEmpty, text.utf8.count <= RemoteRequest.maximumTextBytes else { return }
    // A second Return or tap finds nothing to start again.
    prompt = ""
    overlays.dismiss()
    Task {
      if await CardSender(store: store, sync: sync, overlays: overlays).send(.startTask(workspaceID: repository.id, prompt: text), to: repository.macID) {
        overlays.show(toast: String(localized: "Sent to \(name)"))
      }
    }
  }
}
