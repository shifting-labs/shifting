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

/// Decision, Today, Running, Results and My work, each with its count or a one-line empty state.
struct HomeSections: View {
  @Environment(Shell.self) private var shell
  let feed: Feed
  /// Scrolls a card's row into the clear part of the screen.
  var reveal: (String) -> Void = { _ in }

  var body: some View {
    let decisions = feed.decisions
    let today = feed.today
    let running = feed.running
    let results = feed.results(keeping: shell.undo?.key)
    if today != nil || feed.todayExpected {
      TodayCard(today: today, reveal: reveal).id("section-today")
    }
    // A section shows only while it has a card.
    if !decisions.isEmpty {
      section("Decision", count: String(decisions.count)) {
        ForEach(decisions) { DecisionCard(decision: $0).id("decision-\($0.id.lowercased())") }
      }
    }
    if !running.isEmpty {
      section("Running", count: String(running.filter { $0.task.status == .running }.count)) {
        ForEach(running) { RunCard(run: $0) }
      }
    }
    if !results.isEmpty {
      section("Results", count: String(results.count)) {
        ForEach(results) { ResultCard(result: $0) }
      }
    }
    MyWorkSection(feed: feed)
  }

  private func section(_ title: String, count: String, @ViewBuilder cards: () -> some View) -> some View {
    VStack(alignment: .leading, spacing: 12) {
      HStack(alignment: .firstTextBaseline, spacing: 8) {
        Text(title).bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg)
        Text(count).bqFont(14, 19, relativeTo: .subheadline).monospacedDigit().foregroundStyle(BQ.fg2)
      }
      .padding(.horizontal, 4)
      .accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
      cards()
    }
    .padding(.top, 8)
    .id("section-\(title.lowercased())")
  }
}

/// A Mac's glyph and name, with a dot when it's asleep or needs an update, then what the card is about: the repository with its
/// owner's avatar and any pull request, the agent with its mark, and other text: one line when it fits, else two.
struct CardMeta: View {
  let mac: MacBadge
  var repository: String?
  var pullRequest: Int?
  var agent: String?
  var text = ""
  /// A chip in front, such as a decision's countdown or how long a task has run.
  var side: StatusChip?

  var body: some View {
    FlowRow(spacing: 10, lineSpacing: 4) {
      if let side {
        side
      }
      machine
      source
      rest
    }
    .bqFont(13, 18, relativeTo: .footnote)
    .foregroundStyle(BQ.fg2)
  }

  private var machine: some View {
    MacLabel(mac: mac).fixedSize()
  }

  @ViewBuilder private var source: some View {
    if let repository {
      HStack(spacing: 5) {
        Avatar(repository: repository, size: 14)
        Text(repository).lineLimit(1)
        if let pullRequest {
          DesignIcon("git-pull-request", size: 13)
          Text(verbatim: "#\(pullRequest)").fixedSize()
        }
      }
    }
  }

  @ViewBuilder private var rest: some View {
    if let agent {
      HStack(spacing: 4) {
        AgentMark(agent: agent, size: 13)
        Text(agent).lineLimit(1)
      }
      .fixedSize()
    }
    if !text.isEmpty {
      Text(text)
    }
  }
}

/// Sends a request to a Mac from a card; sample data only shows what would happen.
@MainActor
struct CardSender {
  let store: AppStore
  let sync: CompanionSyncService
  let overlays: Overlays

  @discardableResult
  func send(_ operation: RemoteOperation, to macID: UUID) async -> Bool {
    if store.isPreview {
      overlays.show(toast: String(localized: "Sample data · nothing was sent"))
      return false
    }
    return await sync.send(operation, macID: macID, store: store) != nil
  }
}

private struct UpdateLine: View {
  let mac: MacBadge

  var body: some View {
    HStack(spacing: 8) {
      DesignIcon("circle-arrow-up", size: 16)
      Text("Update ByteQuay on \(mac.name)")
    }
    .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.warn)
  }
}

struct DecisionCard: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(Talk.self) private var talk
  let decision: Feed.Decision
  @State private var ownWords = false
  @State private var answer = ""
  @FocusState private var answerFocused: Bool

  /// Flips once, in the last minute, so the card redraws then and not every second; the chip ticks on its own.
  @State private var lastMinute = false

  var body: some View {
    let urgent = decision.reply == nil && (lastMinute || decision.deadline.timeIntervalSinceNow < 60)
    BQCard(tone: .decision, border: urgent ? BQ.gold : nil) {
      CardHead(icon: decision.isQuestion ? "circle-help" : "shield-question", color: BQ.warn, tone: .decision,
               kind: decision.isQuestion ? String(localized: "Question") : String(localized: "Approval"), title: MarkdownView.title(decision.title)) { openTask() }
      CardMeta(mac: decision.mac, repository: decision.task?.repository, agent: decision.task?.agent,
               side: decision.reply == nil ? StatusChip(icon: "timer", until: decision.deadline) : nil)
      if decision.mac.needsUpdate {
        UpdateLine(mac: decision.mac)
      } else if let reply = decision.reply {
        HStack { Delivery.of(reply, mac: decision.mac, done: doneLabel(reply)).chip; Spacer() }
      } else if decision.isQuestion {
        question
      } else {
        approval
      }
    }
    .accessibilityElement(children: .contain)
    .task(id: decision.deadline) {
      let wait = decision.deadline.timeIntervalSinceNow - 60
      if wait > 0 {
        do { try await Task.sleep(for: .seconds(wait)) } catch { return }
      }
      lastMinute = true
    }
  }

  @ViewBuilder private var question: some View {
    if let question = decision.question {
      VStack(spacing: 8) {
        ForEach(question.options, id: \.self) { option in
          Button(option) { reply(.question(answers: [question.id: option])) }.buttonStyle(ChoiceButtonStyle())
        }
      }
      if talk.target == talkTarget {
        TalkPanel(verb: "Answering", now: "Answer")
          .padding(EdgeInsets(top: 4, leading: 14, bottom: 4, trailing: 10))
          .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.brand, lineWidth: 1.5) }
      } else if ownWords {
        VStack(spacing: 8) {
          TextField("Your answer", text: $answer.sendingOnReturn(sendOwn), axis: .vertical).lineLimit(2 ... 5)
            .bqFont(16, 21, relativeTo: .callout).padding(.horizontal, 12).padding(.vertical, 10)
            .background(BQ.page, in: RoundedRectangle(cornerRadius: 14))
            .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.brand, lineWidth: 1.5) }
            .focused($answerFocused).submitLabel(.send)
          HStack {
            Button("Cancel") { ownWords = false }.buttonStyle(BQButtonStyle(fill: false))
            holdToTalk
            SendButton(text: answer, label: "Answer", action: sendOwn)
          }
        }
        .id(answerFieldID)
        // Left empty, it closes back to its button; with words in it, it stays open without the keyboard.
        .onChange(of: answerFocused) { _, now in
          if now {
            shell.editingField = answerFieldID
          } else if answer.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, talk.target != talkTarget {
            ownWords = false
          }
        }
      } else {
        HStack(spacing: 8) {
          Button { ownWords = true } label: {
            Label { Text("Answer in your own words") } icon: { DesignIcon("pencil-line", size: 16) }
          }
          .bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.brandText).frame(minHeight: 44).padding(.horizontal, 4)
          .buttonStyle(.plain)
          holdToTalk
        }
      }
    } else {
      LoadingLine()
    }
  }

  @ViewBuilder private var approval: some View {
    if let card = decision.card {
      if let command = card.command {
        Text(command).bqFont(14, 20, mono: true, relativeTo: .subheadline).foregroundStyle(BQ.fg)
          .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 12).padding(.vertical, 10)
          .background(BQ.raised, in: RoundedRectangle(cornerRadius: 12))
          .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(BQ.line, lineWidth: 1) }
      }
      VStack(alignment: .leading, spacing: 6) {
        if let repository = card.scope?.repository {
          fact("Where", repository, mono: false)
        }
        if let hosts = card.scope?.hosts, !hosts.isEmpty {
          fact("Network", hosts.joined(separator: ", "), mono: true)
        }
      }
      RatioRow(weights: [1, 1.4]) {
        Button("Deny") { reply(.approval(decision: .deny)) }.buttonStyle(BQButtonStyle())
        Button("Allow once") { reply(.approval(decision: .allowOnce)) }.buttonStyle(BQButtonStyle(kind: .primary))
      }
    } else {
      LoadingLine()
    }
  }

  private func fact(_ label: String, _ value: String, mono: Bool) -> some View {
    HStack(alignment: .firstTextBaseline, spacing: 8) {
      Text(label).bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2).frame(width: 72, alignment: .leading)
      Text(value).bqFont(mono ? 13 : 14, 19, mono: mono, relativeTo: .subheadline).foregroundStyle(BQ.fg)
    }
  }

  private func doneLabel(_ entry: OutboxEntry) -> String {
    guard case let .replyToDecision(_, _, _, _, answer) = entry.request.operation else { return String(localized: "Done") }
    return switch answer {
    case .approval(.allowOnce): String(localized: "Allowed once")
    case .approval(.deny): String(localized: "Denied")
    case let .question(answers): String(localized: "Answered · \(answers.values.first ?? "")")
    }
  }

  private var talkTarget: String {
    "answer:\(decision.id)"
  }

  private var answerFieldID: String {
    "field-answer-\(decision.id)"
  }

  private var holdToTalk: some View {
    HoldToTalkButton(target: talkTarget) { text in
      answer = text
      sendOwn()
    } edit: { text in
      answer = text
      ownWords = true
      answerFocused = true
    }
  }

  private func sendOwn() {
    let text = answer.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !text.isEmpty, let question = decision.question else { return }
    // Taken out as sent, so it can't go twice; back if sending fails.
    answer = ""
    reply(.question(answers: [question.id: text])) {
      if answer.isEmpty {
        answer = text
      }
    }
  }

  private func reply(_ answer: DecisionAnswer, failed: @escaping () -> Void = {}) {
    guard let operation = decision.request(answering: answer) else { return failed() }
    Task {
      if await CardSender(store: store, sync: sync, overlays: overlays).send(operation, to: decision.mac.id) {
        ownWords = false
      } else {
        failed()
      }
    }
  }

  private func openTask() {
    guard let task = decision.task else { return }
    shell.open(task: task)
  }
}

struct LoadingLine: View {
  var body: some View {
    HStack(spacing: 8) {
      Spinner(size: 16)
      Text("Loading")
    }
    .bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
  }
}

struct RunCard: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  let run: Feed.Run
  @State private var guiding = false

  var body: some View {
    let stopped = run.task.status != .running
    BQCard(tone: stopped ? .neutral : .running) {
      CardHead(icon: stopped ? "circle-pause" : "activity", color: stopped ? BQ.fg2 : BQ.info, tone: stopped ? .neutral : .running,
               kind: stopped ? String(localized: "Stopped") : String(localized: "Running"), title: MarkdownView.title(run.task.title), pulsing: !stopped)
      {
        shell.open(task: run.task)
      }
      CardMeta(mac: run.mac, repository: run.task.repository, agent: run.task.agent,
               side: StatusChip(icon: "clock", text: Feed.span(TimeInterval(run.task.elapsedSeconds))))
      // What it is doing now: the newest step the Mac logged, such as "Reading IndexWriter.java" or "Running mvn test".
      Text(stopped ? stoppedLine : run.step ?? run.line).bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2).lineLimit(2)
      if run.mac.needsUpdate {
        UpdateLine(mac: run.mac)
      } else if !stopped {
        if guiding {
          InlineField(kind: .guide, task: run.task, detail: run.detail) { guiding = false }
        } else {
          RatioRow(weights: [1, 1]) {
            Button { guiding = true } label: { Label { Text("Guide") } icon: { DesignIcon("navigation", size: 16) } }
              .buttonStyle(BQButtonStyle())
            Button { confirmStop() } label: { Label { Text("Stop") } icon: { DesignIcon("square", size: 16) } }
              .buttonStyle(BQButtonStyle(kind: .destructive))
          }
        }
      }
      if let latest = run.latest {
        HStack { Delivery.of(latest, mac: run.mac, done: done(latest)).chip; Spacer() }
      }
    }
  }

  private var stoppedLine: String {
    run.task.status == .failed ? String(localized: "Failed") : String(localized: "Stopped")
  }

  private func done(_ entry: OutboxEntry) -> String {
    switch entry.request.operation {
    case .stop: String(localized: "Stopped")
    case .steer: String(localized: "Guidance delivered")
    default: String(localized: "Done")
    }
  }

  private func confirmStop() {
    guard let turn = run.detail?.currentTurn else { return }
    let target = ExecutionTarget.task(taskID: run.task.id, turnID: turn.turnID)
    overlays.alert(String(localized: "Stop this task?"), message: "\(run.task.title) · \(run.mac.name)", actions: [
      .init(title: String(localized: "Stop"), destructive: true) {
        Task { await CardSender(store: store, sync: sync, overlays: overlays).send(.stop(target: target), to: run.mac.id) }
      },
    ])
  }
}

struct ResultCard: View {
  @Environment(AppStore.self) private var store
  @Environment(Shell.self) private var shell
  let result: Feed.Result
  @State private var continuing = false

  var body: some View {
    let key = Feed.resultKey(macID: result.run.mac.id, id: result.id)
    if shell.undo?.key == key {
      BQCard(tone: .neutral) {
        HStack(spacing: 10) {
          DesignIcon("archive", size: 16).foregroundStyle(BQ.fg2)
          Text("Dismissed · \(result.title)").bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2).lineLimit(1)
            .frame(maxWidth: .infinity, alignment: .leading)
          Button("Undo") {
            store.undismissResult(key)
            shell.undo = nil
          }
          .buttonStyle(BQButtonStyle(kind: .tinted, height: 36, fill: false))
        }
        .frame(minHeight: 28)
      }
    } else {
      card
    }
  }

  /// The design's result card, carrying facts rather than the agent's own words: a review's pull request and findings, or a
  /// task's state, turns, time and any pull request it opened.
  private var card: some View {
    BQCard(tone: .result) {
      // The card itself opens the task; Continue and dismiss are its only buttons.
      Button { shell.open(task: result.run.task) } label: {
        VStack(alignment: .leading, spacing: 10) {
          CardHead(icon: "badge-check", color: BQ.ok, tone: .result, kind: String(localized: "Result"), title: MarkdownView.title(result.title))
          if let summary = result.run.detail?.latestResult?.summary {
            Text(summary).bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2).lineLimit(2)
          }
          CardMeta(mac: result.run.mac, repository: result.subject.repository, pullRequest: result.subject.pullRequest, agent: result.run.task.agent,
                   side: StatusChip(icon: "clock", text: Feed.clock(Date(milliseconds: result.entry.occurredAt))))
          Facts(facts: result.facts)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityHint("Opens the task")
      if continuing {
        InlineField(kind: .continue, task: result.run.task, detail: result.run.detail) { continuing = false }
      } else {
        HStack(spacing: 8) {
          Button { continuing = true } label: {
            Label { Text("Continue").lineLimit(1).minimumScaleFactor(0.8) } icon: { DesignIcon("corner-down-right", size: 16) }
          }
          .buttonStyle(BQButtonStyle())
          .accessibilityLabel("Continue this work")
          Button { dismiss() } label: { DesignIcon("x", size: 18).foregroundStyle(BQ.fg2).frame(width: 44, height: 44) }
            .buttonStyle(.plain).background(BQ.raised, in: Circle()).overlay { Circle().strokeBorder(BQ.line, lineWidth: 1) }
            .accessibilityLabel("Dismiss")
        }
      }
      if let latest = result.run.latest {
        HStack { Delivery.of(latest, mac: result.run.mac, done: String(localized: "Follow-up delivered")).chip; Spacer() }
      }
    }
  }

  private func dismiss() {
    let key = Feed.resultKey(macID: result.run.mac.id, id: result.id)
    store.dismissResult(key)
    shell.undo = Shell.Undo(title: result.title, key: key)
  }
}

/// The design's evidence chips: an icon and short text each, wrapping onto new lines.
struct Facts: View {
  let facts: [Feed.Fact]

  var body: some View {
    if !facts.isEmpty {
      FlowRow(spacing: 14, lineSpacing: 6) {
        ForEach(facts, id: \.self) { fact in
          HStack(spacing: 5) {
            DesignIcon(fact.icon, size: 15)
            Text(fact.text)
          }
          .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(fact.tone.foreground)
        }
      }
    }
  }
}

/// Lays its children out left to right, wrapping onto new lines.
struct FlowRow: Layout {
  var spacing: CGFloat = 8
  var lineSpacing: CGFloat = 8

  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
    let width = proposal.width ?? .infinity
    return Self.arrange(subviews.map { Self.size(of: $0, within: width) }, width: width, spacing: spacing, lineSpacing: lineSpacing).size
  }

  /// Breaks lines at the width it was measured at, never the placed bounds, which can come out a hair narrower; otherwise an
  /// item that measured on the line could wrap below the row's measured height and be cut off.
  func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
    let width = proposal.width ?? bounds.width
    let sizes = subviews.map { Self.size(of: $0, within: width) }
    let origins = Self.arrange(sizes, width: width, spacing: spacing, lineSpacing: lineSpacing).origins
    for (index, view) in subviews.enumerated() {
      view.place(at: CGPoint(x: bounds.minX + origins[index].x, y: bounds.minY + origins[index].y), proposal: ProposedViewSize(sizes[index]))
    }
  }

  /// Where each item goes from the row's top left, lines broken at `width`, and the size they take. The size's width is the
  /// same sum the break test compares, so arranging again at that width keeps every line.
  static func arrange(_ sizes: [CGSize], width: CGFloat, spacing: CGFloat, lineSpacing: CGFloat) -> (origins: [CGPoint], size: CGSize) {
    var origins: [CGPoint] = []
    var x: CGFloat = 0, y: CGFloat = 0, line: CGFloat = 0, widest: CGFloat = 0
    for size in sizes {
      if x > 0, x + size.width > width {
        y += line + lineSpacing
        x = 0
        line = 0
      }
      origins.append(CGPoint(x: x, y: y))
      widest = max(widest, x + size.width)
      x += size.width + spacing
      line = max(line, size.height)
    }
    return (origins, CGSize(width: min(widest, width), height: y + line))
  }

  /// Its natural size, or wrapped to the row's width when wider, so a long item never runs off the edge.
  private static func size(of view: LayoutSubview, within width: CGFloat) -> CGSize {
    let natural = view.sizeThatFits(.unspecified)
    return natural.width > width ? view.sizeThatFits(ProposedViewSize(width: width, height: nil)) : natural
  }
}

/// Once the keyboard is up, scrolls the inline field being typed in so it sits whole above it, Cancel and Send included.
struct KeepsEditingFieldVisible: ViewModifier {
  @Environment(Shell.self) private var shell
  let scroller: ScrollViewProxy

  func body(content: Content) -> some View {
    content.onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidShowNotification)) { _ in
      if let field = shell.editingField {
        withAnimation(.easeOut(duration: 0.2)) { scroller.scrollTo(field, anchor: .bottom) }
      }
    }
  }
}

/// The field that opens inside a card to guide a running task or continue a finished one.
struct InlineField: View {
  enum Kind { case guide, `continue` }

  /// Guidance for a running turn or a follow-up for a finished one, bound to the task version this iPhone read last.
  static func operation(_ kind: Kind, task: TaskSummary, text: String, store: AppStore, sync: CompanionSyncService) -> RemoteOperation? {
    guard let workspace = task.workspaceID else { return nil }
    if store.isPreview {
      return .steer(target: .task(taskID: task.id, turnID: task.id), text: text)
    }
    let address = ReadAddress(macID: task.macID, query: .task(workspaceID: workspace, taskID: task.id))
    let read = sync.reads.state(address.query, macID: task.macID)
    guard let grant = sync.activeGrant(task.macID) else { return nil }
    return kind == .guide
      ? try? TaskGuidance(read: read, address: address, grant: grant).operation(text: text, read: read, address: address, grant: grant)
      : try? TaskFollowUp(read: read, address: address, grant: grant).operation(text: text, read: read, address: address, grant: grant)
  }

  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Talk.self) private var talk
  @Environment(Shell.self) private var shell
  let kind: Kind
  let task: TaskSummary
  let detail: ReadTaskDetail?
  let close: () -> Void
  @State private var text = ""
  @FocusState private var focused: Bool

  var body: some View {
    VStack(alignment: .leading, spacing: 6) {
      HStack(spacing: 6) {
        DesignIcon(kind == .guide ? "navigation" : "corner-down-right", size: 14)
        Text(kind == .guide ? "Guide" : "Continue")
      }
      .bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.brandText)
      if talk.target == task.scopedID {
        TalkPanel(verb: "Sending", now: "Send")
      } else {
        // The Assistant's next steps for this task, the recommended one first in the deeper brand color; a tap sends that text
        // as if typed.
        ForEach(Array(suggestions.enumerated()), id: \.element) { index, suggestion in
          Button { send(suggestion) } label: {
            Text(suggestion).frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 10)
          }
          .buttonStyle(ChoiceButtonStyle(selected: index == 0))
          .accessibilityValue(index == 0 ? String(localized: "Recommended") : "")
          .accessibilityHint("Sends this")
        }
        TextField(kind == .guide ? "Guide this task" : "Continue this work", text: $text.sendingOnReturn { send() }, axis: .vertical).lineLimit(2 ... 6)
          .bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg)
          .focused($focused).submitLabel(.send)
      }
      HStack(spacing: 8) {
        Button("Cancel", action: close).buttonStyle(BQButtonStyle(kind: .outline, height: 40, fill: false))
        HoldToTalkButton(target: task.scopedID) { value in
          text = value
          send()
        } edit: { value in
          text = value
          focused = true
        }
        SendButton(text: text) { send() }
      }
    }
    .padding(EdgeInsets(top: 8, leading: 12, bottom: 8, trailing: 8))
    .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.brand, lineWidth: 1.5) }
    .id(fieldID)
    // With suggestions, the keyboard waits for a tap in the field, so it doesn't cover them.
    .onAppear { focused = suggestions.isEmpty }
    // Left empty, it closes back to its button; with words in it, it stays open without the keyboard.
    .onChange(of: focused) { _, now in
      if now {
        shell.editingField = fieldID
      } else if text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, talk.target != task.scopedID {
        close()
      }
    }
  }

  private var fieldID: String {
    "field-\(kind == .guide ? "guide" : "continue")-\(task.scopedID)"
  }

  private var suggestions: [String] {
    kind == .continue ? detail?.latestResult?.suggestions ?? [] : []
  }

  /// Sends the field's text, or a tapped suggestion the same way.
  private func send(_ chosen: String? = nil) {
    let value = (chosen ?? text).trimmingCharacters(in: .whitespacesAndNewlines)
    guard !value.isEmpty else { return }
    guard let operation = Self.operation(kind, task: task, text: value, store: store, sync: sync) else {
      overlays.show(toast: String(localized: "Refresh the task, then try again"))
      return
    }
    // Taken out as sent, so it can't go twice; back if sending fails.
    text = ""
    Task {
      if await CardSender(store: store, sync: sync, overlays: overlays).send(operation, to: task.macID) {
        close()
      } else if text.isEmpty {
        text = value
      }
    }
  }
}
