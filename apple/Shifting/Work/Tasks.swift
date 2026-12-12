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
    let name = macs.count == 1 ? macs[0].name : macs.contains(where: \.isHost) ? String(localized: "your computers") : String(localized: "your Macs")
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
      SlateHeader(title: String(localized: "Tasks"), subtitle: store.selectedMacID.map { feed.mac($0).name } ?? feed.allComputers) {
        SlateBackButton()
      } trailing: {
        SlateIconButton(icon: "plus", label: String(localized: "New task")) { NewTaskSheet.present(overlays: overlays, feed: feed, store: store) }
      }
      SlateSearchField(text: $query, label: "Search tasks", prompt: String(localized: "Search tasks on \(name)"))
        .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 4)
      ScrollView {
        LazyVStack(alignment: .leading, spacing: 0) {
          if let message = gap?.message {
            SlateNotice(icon: "triangle-alert", text: message, action: String(localized: "Retry")) { Task { await reload(open.addresses) } }
              .padding(.horizontal, 16).padding(.top, 8)
          }
          ForEach(groups, id: \.title) { group in
            heading(group.title, count: group.count)
            SlateDivider()
            ForEach(group.rows) { row in
              Button { shell.workPath.append(row.route) } label: { row.view }.buttonStyle(.plain)
              SlateDivider()
            }
            if group.left > 0 {
              let page = OpenTaskPages.pageSize
              Button(group.left > page ? "Show \(page) more · \(group.left) left" : "Show \(group.left) more") { pages += 1 }
                .buttonStyle(SlateButtonStyle(kind: .ghost)).padding(.horizontal, 8).padding(.top, 4)
            }
          }
          if groups.isEmpty {
            if gap == .loading {
              LoadingCards().padding(.horizontal, 16).padding(.top, 8)
            } else if gap == nil {
              empty(words.isEmpty ? String(localized: "No open tasks on \(name)") : nil)
            }
          }
        }
        .padding(.bottom, 90)
      }
      .scrollDismissesKeyboard(.interactively)
      .refreshable { await reload(open.addresses) }
    }
    .background(Slate.background)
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
    // Each row names its computer: the Cloud host always, and a Mac once there is more than one.
    let named = { (macID: UUID) -> MacBadge? in
      let mac = feed.mac(macID)
      return mac.isHost || feed.macs.count > 1 ? mac : nil
    }
    let row = { (task: TaskSummary, view: TaskRow) in
      var view = view
      view.computer = named(task.macID)
      return Row(id: task.scopedID, route: TaskRoute(macID: task.macID, taskID: task.id), view: view)
    }
    let needs = tasks.filter { $0.status == .needsInput }.sorted { (decision($0)?.deadline ?? .distantFuture) < (decision($1)?.deadline ?? .distantFuture) }.map { task in
      let asked = decision(task)
      let line = asked.map { $0.isQuestion ? $0.question?.text ?? String(localized: "Asked you a question") : String(localized: "Waiting for your approval") }
      return row(task, TaskRow(title: task.title, line: line ?? String(localized: "Waiting for you"), icon: asked?.isQuestion == true ? "message-circle-question" : "shield-question",
                               tint: Slate.warningText, age: .since(asked.map { Date(milliseconds: $0.entry.occurredAt) } ?? task.startedAt ?? task.updatedAt)))
    }
    let running = tasks.filter { $0.status == .running }.map { task in
      row(task, TaskRow(title: task.title, line: feed.run(task).step ?? String(localized: "Running"), icon: "activity", tint: Slate.infoText,
                        age: .ticking(task.startedAt ?? task.updatedAt)))
    }
    let done = tasks.filter { [.completed, .failed, .stopped].contains($0.status) }.map { task -> (Date, Row) in
      let entry = store.attentionNow[task.macID]?.first { $0.kind == .result && $0.taskID == task.id }
      let result = entry.map { Feed.Result(run: feed.run(task), entry: $0) }
      // A finished task's own end isn't in the Mac's status; its result's time is, else the turn's start stands in.
      let finished = entry.map { Date(milliseconds: $0.occurredAt) } ?? task.startedAt ?? task.updatedAt
      let look: (icon: String, tint: Color, line: String) = switch task.status {
      case .failed: ("circle-x", Slate.destructive, String(localized: "Failed"))
      case .stopped: ("circle-stop", Slate.mutedForeground, String(localized: "Stopped"))
      default: (result?.result?.pullRequest == nil ? "check" : "git-pull-request", Slate.successText, String(localized: "Finished"))
      }
      let line = result?.line ?? ""
      return (finished, row(task, TaskRow(title: result?.title ?? task.title, line: line.isEmpty ? look.line : line, icon: look.icon, tint: look.tint,
                                          age: .since(finished))))
    }.sorted { $0.0 > $1.0 }.map(\.1)
    let limit = 5 + 20 * (pages - 1)
    let older = open.rows.prefix(limit).map { item in
      Row(id: "\(item.macID.uuidString)/\(item.task.taskID)", route: TaskRoute(macID: item.macID, taskID: item.task.taskID, task: item.task.summary(macID: item.macID)),
          view: TaskRow(title: item.task.title, line: item.task.line, icon: "circle-dashed", tint: Slate.mutedForeground, age: .since(Date(milliseconds: item.task.at)),
                        computer: named(item.macID)))
    }
    return [Group(title: String(localized: "Needs you"), count: needs.count, rows: needs), Group(title: String(localized: "Running"), count: running.count, rows: running),
            Group(title: String(localized: "Open"), count: open.total, rows: older, left: max(0, open.total - older.count)),
            Group(title: String(localized: "Done today"), count: done.count, rows: done)].filter { !$0.rows.isEmpty }
  }

  private func heading(_ title: String, count: Int) -> some View {
    HStack(alignment: .firstTextBaseline, spacing: 6) {
      Text(title).slateText(SlateText(size: 14, line: 20, weight: .semibold, relativeTo: .subheadline)).foregroundStyle(Slate.foreground)
      Text(String(count)).slateText(.ui).foregroundStyle(Slate.mutedForeground).monospacedDigit()
    }
    .padding(.horizontal, 16).padding(.top, 16).padding(.bottom, 8)
    .accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
  }

  /// Nothing open: a green check and the Mac's name; a search that found nothing says only that.
  private func empty(_ text: String?) -> some View {
    VStack {
      if let text {
        SlateEmpty(icon: "check", title: text, tint: Slate.successText) {}
      } else {
        SlateEmpty(icon: "search", title: String(localized: "No matches")) {}
      }
    }
    .padding(16)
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
  /// The icon's state color, in a quiet tile.
  let tint: Color
  let age: Age
  /// Where it runs, named ahead of its line: the Cloud host always, and a Mac once there is more than one computer.
  var computer: MacBadge?
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    // At the largest sizes one line holds a word or two, so the words wrap and the age goes under them.
    let stacked = typeSize.isAccessibilitySize
    let layout = stacked ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 12))
    HStack(spacing: 12) {
      DesignIcon(icon, size: 16).foregroundStyle(tint).slateTile(32)
      layout {
        VStack(alignment: .leading, spacing: 0) {
          Text(MarkdownView.title(title)).slateText(.ui).foregroundStyle(Slate.foreground).lineLimit(stacked ? 3 : 1)
          HStack(spacing: 0) {
            if let computer {
              ComputerName(mac: computer).fixedSize()
              Text(verbatim: " · ")
            }
            Text(line).lineLimit(stacked ? 2 : 1)
          }
          .slateCaption()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        Group {
          switch age {
          case let .since(date): Text(Feed.shortAge(date))
          case let .ticking(start): Ticker(start: start)
          }
        }
        .slateCaption()
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 56)
    .contentShape(Rectangle())
    .accessibilityElement(children: .combine)
  }

  static func look(_ status: TaskStatus) -> (icon: String, label: String) {
    switch status {
    case .needsInput: ("circle-alert", String(localized: "Needs you"))
    case .running: ("loader", String(localized: "Running"))
    case .completed: ("circle-check", String(localized: "Result"))
    case .failed: ("circle-x", String(localized: "Failed"))
    case .stopped: ("circle-stop", String(localized: "Stopped"))
    case .open: ("circle-dashed", String(localized: "Open"))
    }
  }
}

extension TaskScreen {
  /// The agent's final message as the Mac shows it, in Markdown at reading weight, with the facts the Mac read.
  static func resultCard(_ result: ReadTaskLatestResult) -> some View {
    SlateCard {
      HStack(spacing: 8) {
        DesignIcon("circle-check", size: 16).foregroundStyle(Slate.successText)
        Text("Result").slateText(.ui).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
        Text(String(localized: "Finished \(Feed.clock(Date(milliseconds: result.updatedAt)))")).slateCaption()
      }
      .padding(.horizontal, 16).frame(minHeight: 52)
      .slateCardHeader()
      VStack(alignment: .leading, spacing: 12) {
        Facts(facts: (result.findings.map { [Feed.fact($0)] } ?? []) + (result.pullRequest.map { [Feed.fact($0)] } ?? []))
        MarkdownView(text: result.text, size: 16).foregroundStyle(Slate.foreground).textSelection(.enabled)
        if result.truncated {
          HStack(spacing: 4) {
            DesignIcon("scissors", size: 12)
            Text("Shortened · full result on the Mac")
          }
          .slateCaption()
        }
      }
      .padding(16)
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
  var placeholder: LocalizedStringKey = "What should the agent do?"
  let send: () -> Void

  var body: some View {
    let box = RoundedRectangle(cornerRadius: Slate.controlRadius)
    VStack(spacing: 12) {
      if talk.target == target {
        TalkPanel(verb: "Starting", now: "Start")
          .padding(EdgeInsets(top: 4, leading: 12, bottom: 4, trailing: 6))
          .frame(maxWidth: .infinity, minHeight: 88, alignment: .topLeading)
          .overlay { box.strokeBorder(Slate.ring, lineWidth: 1) }
          .background { box.fill(Slate.popover) }
          // Slate's focus ring while it listens: the ring color at half strength, 3 points outside the border.
          .background { box.inset(by: -3).fill(Slate.ring.opacity(0.5)) }
      } else {
        SendsOnReturn(owner: target, text: $text, send: send) { text in
          TextField(placeholder, text: text, prompt: Text(placeholder).foregroundStyle(Slate.mutedForeground), axis: .vertical)
            .lineLimit(3, reservesSpace: true).slateText(.muted).foregroundStyle(Slate.foreground)
            .padding(.horizontal, 12).padding(.vertical, 8)
            .overlay { box.strokeBorder(Slate.input, lineWidth: 1) }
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
      HStack(spacing: 4) {
        Text("Activity")
        Text(String(count)).fontWeight(.regular)
      }
      .slateText(.caption).foregroundStyle(Slate.mutedForeground)
      SlateCard {
        ForEach(steps.indices, id: \.self) { index in
          let step = steps[index]
          let now = step.state == .running
          if index > 0 {
            SlateDivider()
          }
          HStack(spacing: 12) {
            DesignIcon(now ? "activity" : step.icon, size: 16).foregroundStyle(now ? Slate.infoText : step.state == .failed ? Slate.destructive : Slate.foreground)
              .slateTile(32)
            VStack(alignment: .leading, spacing: 0) {
              Text(step.verb).slateText(.caption).foregroundStyle(now ? Slate.infoText : Slate.mutedForeground)
              Text(verbatim: step.target).font(SlateText.muted.monospaced.font).foregroundStyle(Slate.foreground).lineLimit(2)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Text(now ? String(localized: "now") : Feed.shortAge(Date(milliseconds: step.at))).slateCaption()
          }
          .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52)
          .accessibilityElement(children: .combine)
        }
        if count > steps.count {
          SlateDivider()
          Text("\(count - steps.count) earlier steps on \(mac.name)").slateCaption()
            .padding(.horizontal, 16).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        }
      }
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
             sendDictated: { send(task, guiding: guiding, dictated: $0) }) { send(task, guiding: guiding) }
  }

  private var wordsID: String {
    HomeModel.Row.id(mac: task.macID, taskID: task.id)
  }

  /// Sends the typed words, or dictated ones alone: those leave what was typed as it is.
  private func send(_ task: TaskSummary, guiding: Bool, dictated: String? = nil) {
    let text = (dictated ?? memory.words(wordsID).wrappedValue).trimmingCharacters(in: .whitespacesAndNewlines)
    guard !text.isEmpty else { return }
    // Taken out as sent, so it can't go twice; back if sending fails.
    if dictated == nil {
      memory.words(wordsID).wrappedValue = ""
    }
    Task {
      guard var operation = await InlineField.operation(guiding ? .guide : .continue, task: task, text: text, store: store, sync: sync) else {
        overlays.show(toast: String(localized: "Refresh the task, then try again"))
        memory.putBack(text, wordsID)
        return
      }
      // The guidance check above proved the read fresh, perhaps by reading again; the queue holds the words at the task version it read.
      if queues, guiding, case .steer = operation, let workspace = task.workspaceID,
         case let .task(detail) = sync.reads.state(.task(workspaceID: workspace, taskID: task.id), macID: task.macID).data
      {
        operation = .queueTask(workspaceID: workspace, taskID: task.id, expectedTaskVersion: detail.taskVersion, text: text)
      }
      _ = await CardSender(store: store, sync: sync, overlays: overlays).send(operation, words: text, task: wordsID, memory: memory, to: task.macID)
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
    let repositories = store.repositories.filter { $0.macID == mac }
    let chosen = repositories.first { $0.id == repository } ?? repositories.first
    let chosenMac = macs.first { $0.id == mac }
    let name = chosenMac?.name ?? ""
    VStack(alignment: .leading, spacing: 12) {
      SheetTitle(text: String(localized: "New task"))
      FlowRow(spacing: 8, lineSpacing: 8) {
        ForEach(macs) { badge in
          MacChip(mac: badge, selected: badge.id == mac) {
            mac = badge.id
            repository = nil
          }
        }
      }
      FlowRow(spacing: 8, lineSpacing: 8) {
        ForEach(repositories, id: \.scopedID) { repo in
          let on = repo.id == chosen?.id
          Button { repository = repo.id } label: {
            Text(repo.name).slateText(.caption.weight(.regular).monospaced)
          }
          .buttonStyle(SlateButtonStyle(kind: on ? .secondary : .outline))
          .accessibilityAddTraits(on ? .isSelected : [])
        }
      }
      PromptField(text: $prompt, target: "newtask", subject: chosen?.scopedID) { start(chosen, name: name) }
      Button { start(chosen, name: name) } label: {
        Label { Text("Start on \(name)") } icon: { DesignIcon(chosenMac?.isHost == true ? "cloud" : "play", size: 16) }
      }
      .buttonStyle(SlateButtonStyle(wide: true))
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
