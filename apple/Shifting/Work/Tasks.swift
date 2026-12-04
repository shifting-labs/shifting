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

/// Tasks on the chosen Mac or every Mac, with + for a new one: search on top, which asks the Macs about every open task, then
/// Needs you, Running, Open and Done today, each gone when empty. Open is the open tasks the Macs' status leaves out, five at
/// first and 20 more a tap.
struct TaskList: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @State private var query = ""
  /// The words the Macs were asked about, a moment after typing stops.
  @State private var searched: String?
  /// Open's pages asked of each Mac; each "Show 20 more" asks for one more.
  @State private var pages = 1

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let macs = feed.macs.filter { store.selectedMacID == nil || $0.id == store.selectedMacID }
    let name = macs.count == 1 ? macs[0].name : String(localized: "your Macs")
    let words = query.trimmingCharacters(in: .whitespacesAndNewlines)
    let tasks = store.tasks.filter { task in
      macs.contains { $0.id == task.macID } && (words.isEmpty || "\(task.title) \(task.repository)".localizedCaseInsensitiveContains(words))
    }
    // The sample answers no searches; its pages are searched here instead.
    let open = OpenTaskPages(macs: macs.map(\.id), pages: pages, search: store.isPreview ? nil : searched, shown: Set(store.tasks.map(\.scopedID)),
                             matching: store.isPreview ? words : "")
    { address in
      if case let .openTasks(page) = sync.reads.state(address.query, macID: address.macID).data {
        page
      } else {
        nil
      }
    }
    let gap = store.isPreview ? nil : sync.macListGap(open.addresses)
    let groups = groups(tasks, open: open, feed: feed)
    VStack(spacing: 0) {
      NavHeader(title: "Tasks", subtitle: store.selectedMacID.map { feed.mac($0).name } ?? String(localized: "All Macs")) { BackButton() } trailing: {
        GlassButton(icon: "plus", label: "New task") { NewTaskSheet.present(overlays: overlays, feed: feed, store: store) }
      }
      HStack(spacing: 8) {
        DesignIcon("search", size: 17)
        TextField("Search tasks on \(name)", text: $query).shFont(16, 21).foregroundStyle(SH.fg).submitLabel(.search)
          .accessibilityLabel("Search tasks")
      }
      .foregroundStyle(SH.fg2).padding(.horizontal, 12).frame(minHeight: 40)
      .background(SH.pill, in: RoundedRectangle(cornerRadius: 12))
      .padding(.horizontal, 16).padding(.top, 2).padding(.bottom, 4)
      ScrollView {
        LazyVStack(alignment: .leading, spacing: 0) {
          if let message = gap?.message {
            NoticeRow(icon: "triangle-alert", text: message, action: String(localized: "Retry")) { Task { await reload(open.addresses) } }
              .padding(.top, 8)
          }
          ForEach(groups, id: \.title) { group in
            heading(group.title, count: group.count)
            ForEach(group.rows) { row in
              Button { shell.workPath.append(row.route) } label: { row.view }.buttonStyle(.plain)
            }
            if group.left > 0 {
              Button { pages += 1 } label: {
                Text("Show 20 more · \(group.left) left").shFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.brandText)
                  .padding(.horizontal, 2).frame(minHeight: 44)
              }
              .buttonStyle(.plain)
            }
          }
          if groups.isEmpty {
            if gap == .loading {
              LoadingCards().padding(.top, 8)
            } else if gap == nil {
              empty(words.isEmpty ? String(localized: "No open tasks on \(name)") : nil)
            }
          }
        }
        .padding(.horizontal, 16).padding(.bottom, 90)
      }
      .scrollDismissesKeyboard(.interactively)
      .refreshable { await reload(open.addresses) }
    }
    .background(SH.page)
    .toolbar(.hidden, for: .navigationBar)
    .modifier(ReadPolling(addresses: open.addresses))
    .task(id: words) {
      if !words.isEmpty {
        do { try await Task.sleep(for: .milliseconds(350)) } catch { return }
      }
      // Coming back from a task keeps the pages shown; new words start again from the first.
      let next = OpenTaskPages.search(words)
      if next != searched {
        searched = next
        pages = 1
      }
    }
  }

  private struct Group {
    let title: String
    let count: Int
    let rows: [Row]
    /// Open's tasks not shown yet.
    var left = 0
  }

  private struct Row: Identifiable {
    let id: String
    let route: TaskRoute
    let view: TaskRow
  }

  /// The drawn groups in their fixed order, without the empty ones.
  private func groups(_ tasks: [TaskSummary], open: OpenTaskPages, feed: Feed) -> [Group] {
    let decisions = feed.decisions
    let decision = { (task: TaskSummary) in decisions.first { $0.task?.id == task.id && $0.mac.id == task.macID } }
    let row = { (task: TaskSummary, view: TaskRow) in Row(id: task.scopedID, route: TaskRoute(macID: task.macID, taskID: task.id), view: view) }
    let needs = tasks.filter { $0.status == .needsInput }.sorted { (decision($0)?.deadline ?? .distantFuture) < (decision($1)?.deadline ?? .distantFuture) }.map { task in
      let asked = decision(task)
      let line = asked.map { $0.isQuestion ? $0.question?.text ?? String(localized: "Asked you a question") : String(localized: "Waiting for your approval") }
      return row(task, TaskRow(title: task.title, line: line ?? String(localized: "Waiting for you"), icon: asked?.isQuestion == true ? "message-circle-question" : "shield-question",
                               tint: (SH.warn, SH.warnTint), age: .since(asked.map { Date(milliseconds: $0.entry.occurredAt) } ?? task.startedAt ?? task.updatedAt)))
    }
    let running = tasks.filter { $0.status == .running }.map { task in
      row(task, TaskRow(title: task.title, line: feed.run(task).step ?? String(localized: "Running"), icon: "activity", tint: (SH.warn, Self.runTint),
                        age: .ticking(task.startedAt ?? task.updatedAt)))
    }
    let done = tasks.filter { [.completed, .failed, .stopped].contains($0.status) }.map { task -> (Date, Row) in
      let entry = store.attentionNow[task.macID]?.first { $0.kind == .result && $0.taskID == task.id }
      let result = entry.map { Feed.Result(run: feed.run(task), entry: $0) }
      // A finished task's own end isn't in the Mac's status; its result's time is, else the turn's start stands in.
      let finished = entry.map { Date(milliseconds: $0.occurredAt) } ?? task.startedAt ?? task.updatedAt
      let look: (icon: String, tint: (Color, Color), line: String) = switch task.status {
      case .failed: ("circle-x", (SH.bad, SH.badTint), String(localized: "Failed"))
      case .stopped: ("circle-stop", (SH.fg2, SH.pill), String(localized: "Stopped"))
      default: (result?.result?.pullRequest == nil ? "check" : "git-pull-request", (SH.ok, SH.okTint), String(localized: "Finished"))
      }
      let line = result?.line ?? ""
      return (finished, row(task, TaskRow(title: result?.title ?? task.title, line: line.isEmpty ? look.line : line, icon: look.icon, tint: look.tint,
                                          age: .since(finished))))
    }.sorted { $0.0 > $1.0 }.map(\.1)
    let limit = 5 + 20 * (pages - 1)
    let older = open.rows.prefix(limit).map { item in
      Row(id: "\(item.macID.uuidString)/\(item.task.taskID)", route: TaskRoute(macID: item.macID, taskID: item.task.taskID, task: item.task.summary(macID: item.macID)),
          view: TaskRow(title: item.task.title, line: item.task.line, icon: "circle-dashed", tint: (SH.fg2, SH.pill), age: .since(Date(milliseconds: item.task.at))))
    }
    return [Group(title: String(localized: "Needs you"), count: needs.count, rows: needs), Group(title: String(localized: "Running"), count: running.count, rows: running),
            Group(title: String(localized: "Open"), count: open.total, rows: older, left: max(0, open.total - older.count)),
            Group(title: String(localized: "Done today"), count: done.count, rows: done)].filter { !$0.rows.isEmpty }
  }

  private static let runTint = SH.color(0xFBF1D8, 0x544A30)

  private func heading(_ title: String, count: Int) -> some View {
    HStack(spacing: 6) {
      Text(title).foregroundStyle(SH.fg)
      Text(String(count)).fontWeight(.medium).foregroundStyle(SH.fg2).monospacedDigit()
    }
    .shFont(15, 20, weight: .semibold, relativeTo: .subheadline)
    .padding(.horizontal, 2).padding(.top, 10).padding(.bottom, 4)
    .accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
  }

  /// Nothing open: a green check and the Mac's name; a search that found nothing says only that.
  private func empty(_ text: String?) -> some View {
    VStack(spacing: 8) {
      if let text {
        DesignIcon("check", size: 22).foregroundStyle(SH.ok).frame(width: 44, height: 44).background(SH.okTint, in: RoundedRectangle(cornerRadius: 13))
        Text(text).shFont(17, 22, weight: .medium).foregroundStyle(SH.fg)
      } else {
        Text("No matches").shFont(17, 22).foregroundStyle(SH.fg2)
      }
    }
    .multilineTextAlignment(.center).frame(maxWidth: .infinity).padding(.top, 40)
  }

  private func reload(_ addresses: [ReadAddress]) async {
    sync.retrySignIns()
    for address in addresses {
      await sync.load(address.query, macID: address.macID, store: store, forceRefresh: true)
    }
  }
}

/// The Macs' Open pages as one list, newest first, without the tasks their status already shows, with how many match in all.
struct OpenTaskPages {
  static let pageSize = 20
  private(set) var rows: [(macID: UUID, task: ReadOpenTask)] = []
  private(set) var total = 0
  /// What to keep asking: each Mac's first page, then each next one the page before says is there, up to `pages`. Every Mac
  /// gives its newest 20 a page, so the first 5 + 20 × (pages − 1) of the merged list are whole.
  private(set) var addresses: [ReadAddress] = []

  /// `matching` searches the pages here, for the sample, which answers no searches.
  init(macs: [UUID], pages: Int, search: String?, shown: Set<String>, matching words: String = "", read: (ReadAddress) -> ReadOpenTasks?) {
    for mac in macs {
      for number in 1 ... max(1, pages) {
        let address = ReadAddress(macID: mac, query: .openTasks(page: number, pageSize: Self.pageSize, search: search))
        addresses.append(address)
        guard let page = read(address) else { break }
        if number == 1 {
          total += page.total
        }
        rows += page.tasks.filter { !shown.contains("\(mac.uuidString)/\($0.taskID)") }.map { (mac, $0) }
        guard page.hasNext else { break }
      }
    }
    if !words.isEmpty {
      rows = rows.filter { "\($0.task.title) \($0.task.repository)".localizedCaseInsensitiveContains(words) }
      total = rows.count
    }
    rows.sort { $0.task.at > $1.task.at }
  }

  /// What a typed search asks the Macs: its words without control characters, at most 200 bytes; nil for none.
  static func search(_ text: String) -> String? {
    var words = String(String.UnicodeScalarView(text.unicodeScalars.filter { !CharacterSet.controlCharacters.contains($0) }))
    while words.utf8.count > 200 {
      words.removeLast()
    }
    words = words.trimmingCharacters(in: .whitespacesAndNewlines)
    return words.isEmpty ? nil : words
  }
}

/// A task in the list, 56 points: its state tile, title and state line on one line each, and its age, ticking while it runs.
struct TaskRow: View {
  enum Age {
    case since(Date)
    case ticking(Date)
  }

  let title: String
  let line: String
  let icon: String
  /// The tile's icon and wash.
  let tint: (Color, Color)
  let age: Age

  var body: some View {
    HStack(spacing: 10) {
      DesignIcon(icon, size: 16).foregroundStyle(tint.0).frame(width: 30, height: 30).background(tint.1, in: RoundedRectangle(cornerRadius: 9))
      VStack(alignment: .leading, spacing: 0) {
        Text(MarkdownView.title(title)).shFont(15.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg).lineLimit(1)
        Text(line).shFont(13.5, 18, relativeTo: .footnote).foregroundStyle(SH.fg2).lineLimit(1)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      Group {
        switch age {
        case let .since(date): Text(Feed.shortAge(date))
        case let .ticking(start): Ticker(start: start)
        }
      }
      .shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
    }
    .padding(.vertical, 6).frame(minHeight: 56)
    .contentShape(Rectangle())
    .accessibilityElement(children: .combine)
  }

  static func look(_ status: TaskStatus) -> (icon: String, color: Color, label: String, tint: Color) {
    switch status {
    case .needsInput: ("circle-alert", SH.warn, String(localized: "Needs you"), SH.warnTint)
    case .running: ("loader", SH.info, String(localized: "Running"), SH.infoTint)
    case .completed: ("circle-check", SH.ok, String(localized: "Result"), SH.okTint)
    case .failed: ("circle-x", SH.bad, String(localized: "Failed"), SH.badTint)
    case .stopped: ("circle-stop", SH.fg2, String(localized: "Stopped"), SH.pill)
    case .open: ("circle-dashed", SH.fg2, String(localized: "Open"), SH.pill)
    }
  }
}

extension TaskScreen {
  /// The agent's final message as the Mac shows it, in Markdown at reading weight, with the facts the Mac read.
  static func resultCard(_ result: ReadTaskLatestResult) -> some View {
    SHCard(strip: nil) {
      CardKicker(icon: "circle-check", text: "Result", color: SH.ok,
                 side: StatusChip(text: String(localized: "Finished \(Feed.clock(Date(milliseconds: result.updatedAt)))")))
      Facts(facts: (result.findings.map { [Feed.fact($0)] } ?? []) + (result.pullRequest.map { [Feed.fact($0)] } ?? []))
      MarkdownView(text: result.text, size: 16).foregroundStyle(SH.fg).textSelection(.enabled)
      if result.truncated {
        HStack(spacing: 6) {
          DesignIcon("scissors", size: 13)
          Text("Shortened · full result on the Mac")
        }
        .shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
      }
    }
  }
}

/// A sheet's prompt box: three lines with hold to talk in the corner; Return sends.
struct PromptField: View {
  @Environment(Talk.self) private var talk
  @Binding var text: String
  let target: String
  /// The repository a task would start in, and so its Mac; nil until it's known.
  var subject: String?
  let send: () -> Void

  var body: some View {
    VStack(spacing: 8) {
      if talk.target == target {
        TalkPanel(verb: "Starting", now: "Start")
          .padding(EdgeInsets(top: 4, leading: 14, bottom: 4, trailing: 14))
          .frame(maxWidth: .infinity, minHeight: 94, alignment: .topLeading)
          .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.brand, lineWidth: 1.5) }
      } else {
        SendsOnReturn(owner: target, text: $text, send: send) { text in
          TextField("What should the agent do?", text: text, axis: .vertical)
            .lineLimit(3, reservesSpace: true).shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg)
            .padding(.horizontal, 14).padding(.vertical, 12)
            .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
            .submitLabel(.send).accessibilityLabel("Prompt")
            .measuredOnce()
        }
      }
      HoldToTalkButton(target: target, typed: $text) { words in
        text = words
        send()
      } edit: { text = $0 }
    }
    // What is said is for this sheet and its repository, also words to review first, so a task can't start once either has changed.
    .onDisappear { talk.end(target, gone: true) }
    .onChange(of: subject) { before, _ in
      if before != nil {
        talk.end(target, gone: true)
      }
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
      .shFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(SH.fg2).kerning(0.3)
      VStack(spacing: 0) {
        ForEach(steps.indices, id: \.self) { index in
          let step = steps[index]
          let now = step.state == .running
          HStack(alignment: .center, spacing: 12) {
            DesignIcon(now ? "activity" : step.icon, size: 16).foregroundStyle(now ? SH.info : step.state == .failed ? SH.bad : SH.fg2)
              .frame(width: 30, height: 30).background(now ? SH.infoTint : SH.pill, in: RoundedRectangle(cornerRadius: 8))
            VStack(alignment: .leading, spacing: 1) {
              Text(step.verb).shFont(13, 17, weight: .semibold, relativeTo: .footnote).foregroundStyle(now ? SH.info : SH.fg2)
              Text(verbatim: step.target).shFont(14, 19, mono: true, relativeTo: .subheadline).foregroundStyle(SH.fg).lineLimit(2)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Text(now ? String(localized: "now") : Feed.shortAge(Date(milliseconds: step.at))).shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
          }
          .padding(.horizontal, 14).padding(.vertical, 10)
          .overlay(alignment: .top) {
            if index > 0 {
              Rectangle().fill(SH.sep).frame(height: 0.5).padding(.leading, 56)
            }
          }
          .accessibilityElement(children: .combine)
        }
        if count > steps.count {
          Text("\(count - steps.count) earlier steps on \(mac.name)").shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
            .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 14).padding(.vertical, 10)
            .overlay(alignment: .top) { Rectangle().fill(SH.sep).frame(height: 0.5) }
        }
      }
      .background(SH.page, in: RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
    }
    .padding(.top, 4)
  }
}

/// The task's composer. Only it reads the task's words, so typing redraws only this bar, not the result and request above it. While
/// a turn runs, an empty field stops it and words guide it; otherwise words follow up.
struct TaskComposer: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(HomeMemory.self) private var memory
  let task: TaskSummary
  let mac: MacBadge
  let run: Feed.Run
  var backdrop = SH.page
  /// The words in the empty field while the task runs, and once it is idle.
  var prompts = (running: String(localized: "Guide this task"), idle: String(localized: "Follow up"))
  /// Its Mac is offline: nothing to stop from here, and what is typed waits on this iPhone.
  var away = false
  /// While the task runs, Send queues the words to run after this turn, as the Mac's Run next does, instead of steering it.
  var queues = false

  var body: some View {
    let guiding = task.status == .running
    Composer(id: "task:\(task.scopedID)", prompt: guiding && !away ? prompts.running : prompts.idle, draft: memory.words(wordsID),
             stop: guiding && !away && run.detail?.currentTurn != nil ? (label: "Stop", action: { stop(task, run: run, mac: mac) }) : nil,
             backdrop: backdrop, sendDictated: { send(task, guiding: guiding, dictated: $0) }) { send(task, guiding: guiding) }
  }

  private var wordsID: String {
    HomeModel.Row.id(mac: task.macID, taskID: task.id)
  }

  /// Sends the typed words, or dictated ones alone: those leave what was typed as it is.
  private func send(_ task: TaskSummary, guiding: Bool, dictated: String? = nil) {
    let text = (dictated ?? memory.words(wordsID).wrappedValue).trimmingCharacters(in: .whitespacesAndNewlines)
    guard !text.isEmpty else { return }
    guard var operation = InlineField.operation(guiding ? .guide : .continue, task: task, text: text, store: store, sync: sync) else {
      overlays.show(toast: String(localized: "Refresh the task, then try again"))
      if dictated != nil {
        memory.putBack(text, wordsID)
      }
      return
    }
    // The guidance check above proved the read fresh; the queue holds the words at the task version it read.
    if queues, guiding, case .steer = operation, let workspace = task.workspaceID, let version = run.detail?.taskVersion {
      operation = .queueTask(workspaceID: workspace, taskID: task.id, expectedTaskVersion: version, text: text)
    }
    // Taken out as sent, so it can't go twice; back if sending fails.
    if dictated == nil {
      memory.words(wordsID).wrappedValue = ""
    }
    Task { _ = await CardSender(store: store, sync: sync, overlays: overlays).send(operation, words: text, task: wordsID, memory: memory, to: task.macID) }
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
      Text("New task").shFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(SH.fg)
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
            Text(repo.name).shFont(13.5, 18, mono: true, relativeTo: .footnote).foregroundStyle(on ? SH.inverse : SH.fg)
              .padding(.horizontal, 12).frame(minHeight: 36).background(on ? SH.fg : SH.pill, in: Capsule())
          }
          .buttonStyle(.plain)
          .accessibilityAddTraits(on ? .isSelected : [])
        }
      }
      PromptField(text: $prompt, target: "newtask", subject: chosen?.scopedID) { start(chosen, name: name) }
      Button { start(chosen, name: name) } label: {
        Label { Text("Start on \(name)") } icon: { DesignIcon("play", size: 17) }
          .shFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(.white)
          .frame(maxWidth: .infinity, minHeight: 52).background(SH.brand, in: Capsule())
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
