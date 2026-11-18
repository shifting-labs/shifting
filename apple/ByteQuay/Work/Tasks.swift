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

/// A task: state, Mac and agent, what it is doing, its decision or result, your request, and a composer to guide or follow up.
struct TaskScreen: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(Talk.self) private var talk
  let route: TaskRoute
  @Environment(\.dismiss) private var dismiss
  @State private var pane = TaskPane.task
  /// The related pull request chosen in the chips, as "owner/name#number"; the task's own until one is picked.
  @State private var picked: String?

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let mac = feed.mac(route.macID)
    if let task = store.tasks.first(where: { $0.macID == route.macID && $0.id == route.taskID }) {
      let run = feed.run(task)
      let look = TaskRow.look(task.status)
      let related = run.detail?.relatedPullRequests ?? []
      let pull = shownPullRequest(task, related: related)
      let detail = pull.flatMap(pullRequestDetail)
      // Chips only with more than one pull request, as the Mac's switcher.
      let chips = related.count { $0.number != nil } > 1 ? related : []
      ScrollViewReader { scroller in
        ScrollView {
          VStack(alignment: .leading, spacing: 14) {
            if let pull, pane == .pullRequest {
              if !chips.isEmpty {
                relatedChips(chips, task: task, pull: pull)
              }
              TaskPullRequestView(pull: pull, detail: detail, openCard: { open(pull, from: task) })
            } else {
              taskContent(task, run: run, look: look, mac: mac, feed: feed, pull: pull, detail: detail, chips: chips)
            }
          }
          .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 20)
        }
        .scrollDismissesKeyboard(.interactively)
        .modifier(KeepsEditingFieldVisible(scroller: scroller))
      }
      .safeAreaInset(edge: .top, spacing: 0) {
        VStack(spacing: 0) {
          NavHeader(title: "Task", subtitle: "\(mac.name) · \(task.repository)") {
            BackButton(label: route.fromPullRequest.map { "#\($0)" })
          } trailing: { EmptyView() }
          if pull != nil {
            TaskPaneSwitch(pane: $pane)
          }
        }
        .background(BQ.page)
      }
      .safeAreaInset(edge: .bottom, spacing: 0) { TaskComposer(task: task, mac: mac, run: run) }
      .background(BQ.page)
      .toolbar(.hidden, for: .navigationBar)
      .hidesTabBar()
      .modifier(ReadPolling(addresses: store.isPreview ? [] : (task.workspaceID.map { [ReadAddress(macID: task.macID, query: .task(workspaceID: $0, taskID: task.id))] } ?? [])
          + (pull.map { TaskPullRequestView.addresses($0, detail: detail, sync: sync) } ?? []),
        interval: .seconds(task.status == .running || task.status == .needsInput ? 20 : 60)))
    } else {
      VStack(spacing: 0) {
        NavHeader(title: "Task") { BackButton() } trailing: { EmptyView() }
        Text("This task is no longer on \(mac.name).").bqFont(17, 22).foregroundStyle(BQ.fg2).padding(.top, 80)
        Spacer()
      }
      .background(BQ.page).toolbar(.hidden, for: .navigationBar).hidesTabBar()
    }
  }

  /// Back to the pull request this task was opened from, or that pull request on top, naming this task on its back button.
  private func open(_ pull: PullRequestSummary, from task: TaskSummary) {
    if route.fromPullRequest == pull.number {
      dismiss()
    } else {
      shell.pullRequestOrigins[pull.scopedID] = task.id
      shell.show(pull)
    }
  }

  private func relatedChips(_ items: [ReadRelatedPullRequest], task: TaskSummary, pull: PullRequestSummary) -> some View {
    RelatedPullRequestChips(items: items, repository: task.repository, macID: task.macID,
                            selected: "\(pull.repository.lowercased())#\(pull.number)")
    { item in
      if item.number == nil {
        // As the Mac's switcher: a started task without a pull request yet opens.
        if let id = item.taskID {
          shell.show(TaskRoute(macID: task.macID, taskID: id))
        }
      } else {
        picked = RelatedPullRequestChips.key(item)
      }
    }
  }

  /// The chosen related pull request when this Mac watches its repository, else the task's own.
  private func shownPullRequest(_ task: TaskSummary, related: [ReadRelatedPullRequest]) -> PullRequestSummary? {
    if let picked, let item = related.first(where: { RelatedPullRequestChips.key($0) == picked }), let number = item.number,
       let repository = store.repositories.first(where: { $0.macID == task.macID && $0.name.caseInsensitiveCompare(item.repository) == .orderedSame }),
       let pull = sync.pullRequest(macID: task.macID, workspaceID: repository.id, number: number, title: item.title, store: store)
    {
      return pull
    }
    return pullRequest(task)
  }

  /// The pull request the task opened, or for a review the one it reviews; nil without one.
  private func pullRequest(_ task: TaskSummary) -> PullRequestSummary? {
    guard let number = task.pullRequestNumber, let workspaceID = task.workspaceID else { return nil }
    return sync.pullRequest(macID: task.macID, workspaceID: workspaceID, number: number, store: store)
  }

  private func pullRequestDetail(_ pull: PullRequestSummary) -> ReadPullRequestDetail? {
    if case let .pullRequest(value) = sync.reads.state(.pullRequest(workspaceID: pull.workspaceID, number: pull.number), macID: pull.macID).data {
      return value
    }
    return nil
  }

  @ViewBuilder private func taskContent(_ task: TaskSummary, run: Feed.Run, look: (icon: String, color: Color, label: String, tint: Color), mac: MacBadge, feed: Feed,
                                        pull: PullRequestSummary?, detail: ReadPullRequestDetail?, chips: [ReadRelatedPullRequest]) -> some View
  {
    Text(task.title).bqFont(22, 28, weight: .bold, relativeTo: .title2).foregroundStyle(BQ.fg)
    FlowRow(spacing: 10, lineSpacing: 6) {
      HStack(spacing: 5) {
        if task.status == .running {
          Spinner(size: 14)
        } else {
          DesignIcon(look.icon, size: 14)
        }
        let finished = run.detail?.latestResult.map { Date(milliseconds: $0.updatedAt) }
        Text(task.status == .stopped || task.status == .failed ? look.label : "\(look.label) · \(Feed.span(Double(task.runSeconds(finishedAt: finished))))")
      }
      .bqFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(look.color)
      .padding(.horizontal, 10).frame(minHeight: 28).background(look.tint, in: Capsule())
      HStack(spacing: 5) {
        MacLabel(mac: mac)
        Text(task.agent).padding(.leading, 4)
      }
      .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).frame(minHeight: 28)
    }
    if let pull {
      if !chips.isEmpty {
        relatedChips(chips, task: task, pull: pull)
      }
      TaskPullRequestCard(pull: pull, detail: detail) { open(pull, from: task) }
    }
    HStack(spacing: 8) {
      DesignIcon("activity", size: 16).foregroundStyle(BQ.fg2)
      Text(activity(task, run: run)).bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg)
    }
    if let turn = run.detail?.currentTurn, let steps = turn.activity, !steps.isEmpty {
      ActivityList(steps: steps, count: max(turn.activityCount ?? 0, steps.count), mac: mac)
    }
    if let decision = feed.decisions.first(where: { $0.task?.id == task.id && $0.mac.id == task.macID }) {
      DecisionCard(decision: decision)
    }
    if task.status == .completed, let result = run.detail?.latestResult {
      Self.resultCard(result)
    }
    if let original = run.detail?.originalRequest, let label = original.label {
      RequestCard(label: label, text: original.text)
    } else if let request = run.detail?.originalRequest?.text ?? Optional(task.currentRequest), !request.isEmpty {
      Text("Your request").textCase(.uppercase).bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.fg2).padding(.top, 4)
      Text(verbatim: request).bqFont(16, 22, relativeTo: .callout).foregroundStyle(BQ.fg).textSelection(.enabled)
        .padding(.horizontal, 14).padding(.vertical, 12).frame(maxWidth: .infinity, alignment: .leading)
        .background(BQ.raised, in: RoundedRectangle(cornerRadius: 14))
    }
    HStack(spacing: 6) {
      DesignIcon("history", size: 13)
      Text("History on Mac")
    }
    .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
  }

  private func activity(_ task: TaskSummary, run: Feed.Run) -> String {
    switch task.status {
    case .completed:
      run.detail?.latestResult.map { String(localized: "Finished \(Feed.clock(Date(milliseconds: $0.updatedAt)))") } ?? String(localized: "Finished")
    case .stopped: String(localized: "Stopped")
    case .failed: String(localized: "Failed")
    default: run.line
    }
  }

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

/// The task's composer. It owns the draft, so typing redraws only this bar, not the result and request above it.
struct TaskComposer: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(Talk.self) private var talk
  let task: TaskSummary
  let mac: MacBadge
  let run: Feed.Run
  @State private var draft = ""
  @FocusState private var focused: Bool

  var body: some View {
    let guiding = task.status == .running
    let target = "task:\(task.scopedID)"
    return VStack(alignment: .leading, spacing: 0) {
      VStack(alignment: .leading, spacing: 0) {
        if talk.target == target {
          TalkPanel(verb: "Sending", now: "Send")
        } else {
          TextField(guiding ? "Guide this task" : "Follow up", text: $draft.sendingOnReturn { send(task, guiding: guiding) }, axis: .vertical)
            .composerLines().bqFont(17, 22).foregroundStyle(BQ.fg)
            .padding(.top, 8).padding(.trailing, 6).padding(.bottom, 4)
            .focused($focused).submitLabel(.send)
        }
      }
      .contentShape(Rectangle())
      // Holding the message talks, as Hold to talk does; a tap types.
      .modifier(TalkHold(target: target, delay: .milliseconds(450), active: !focused && (talk.target != target || talk.isRecording),
                         tap: { focused = true }, send: { text in
                           draft = text
                           send(task, guiding: guiding)
                         }, edit: { text in
                           draft = text
                           focused = true
                         }))
      HStack(spacing: 6) {
        MacPill(mac: mac, locked: true) {}
        if guiding, run.detail?.currentTurn != nil {
          Button { stop(task, run: run, mac: mac) } label: {
            HStack(spacing: 5) {
              RoundedRectangle(cornerRadius: 2).strokeBorder(BQ.bad, lineWidth: 1.5).frame(width: 12, height: 12)
              Text("Stop")
            }
            .bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.bad)
            .padding(.horizontal, 12).frame(minHeight: 36).overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
          }
          .buttonStyle(.plain)
        }
        HoldToTalkButton(target: target) { text in
          draft = text
          send(task, guiding: guiding)
        } edit: { text in
          draft = text
          focused = true
        }
        SendButton(text: draft) { send(task, guiding: guiding) }
      }
      .frame(minHeight: 44)
    }
    .padding(EdgeInsets(top: 6, leading: 14, bottom: 6, trailing: 6))
    .background(BQ.surface, in: RoundedRectangle(cornerRadius: 26))
    .overlay { RoundedRectangle(cornerRadius: 26).strokeBorder(BQ.line, lineWidth: 1) }
    .shadow(color: .black.opacity(0.08), radius: 10, y: 4)
    .padding(.horizontal, 10).padding(.top, 10)
    .padding(.bottom, shell.keyboardVisible ? 8 : -8)
    .background(LinearGradient(stops: [.init(color: BQ.page.opacity(0), location: 0), .init(color: BQ.page, location: 0.28)], startPoint: .top, endPoint: .bottom))
  }

  private func send(_ task: TaskSummary, guiding: Bool) {
    let text = draft.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !text.isEmpty else { return }
    guard let operation = InlineField.operation(guiding ? .guide : .continue, task: task, text: text, store: store, sync: sync) else {
      overlays.show(toast: String(localized: "Refresh the task, then try again"))
      return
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

/// A request the Mac generated, as the Mac's own request card shows it: what it asks for and on what, with the full prompt a
/// tap away.
struct RequestCard: View {
  let label: ReadTaskOriginalRequest.Label
  let text: String
  @State private var open = false

  var body: some View {
    VStack(alignment: .leading, spacing: 10) {
      Button { withAnimation(.snappy(duration: 0.2)) { open.toggle() } } label: {
        HStack(spacing: 8) {
          DesignIcon(label.action == "Fix conflicts" ? "git-merge" : "list-checks", size: 16).foregroundStyle(BQ.fg2)
          Text(label.action).bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg).fixedSize()
          Text(label.topic).font(.system(size: 13, design: .monospaced)).foregroundStyle(BQ.fg2).lineLimit(1).truncationMode(.tail)
            .frame(maxWidth: .infinity, alignment: .leading)
          DesignIcon("chevron-down", size: 15).foregroundStyle(BQ.fg2).rotationEffect(.degrees(open ? 180 : 0))
        }
        .frame(minHeight: 28).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel("\(label.action), \(label.topic)")
      .accessibilityHint(open ? "Hides the full request" : "Shows the full request")
      if open {
        Text(verbatim: text).bqFont(14, 20, relativeTo: .footnote).foregroundStyle(BQ.fg).textSelection(.enabled)
      }
    }
    .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading)
    .background(BQ.raised, in: RoundedRectangle(cornerRadius: 14))
    .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
  }
}
