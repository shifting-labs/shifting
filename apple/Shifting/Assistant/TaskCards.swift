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

/// A Mac's glyph and name, with a dot when it's asleep or needs an update, then what the card is about: the repository with its
/// owner's avatar and any pull request, the agent with its mark, and other text: one line when it fits, else two.
struct CardMeta: View {
  let mac: MacBadge
  var repository: String?
  var pullRequest: Int?
  var agent: String?
  var text = ""
  /// A badge in front, such as how long a task has run.
  var side: SlateBadge?

  var body: some View {
    FlowRow(spacing: 12, lineSpacing: 4) {
      if let side {
        side
      }
      HStack(spacing: 4) {
        DesignIcon(mac.icon, size: 12)
        Text(mac.name).lineLimit(1)
        if !mac.online || mac.needsUpdate {
          Circle().fill(mac.dot).frame(width: 8, height: 8)
        }
      }
      .fixedSize()
      if let repository {
        HStack(spacing: 4) {
          Avatar(repository: repository, size: 16)
          Text(repository).lineLimit(1)
          if let pullRequest {
            DesignIcon("git-pull-request", size: 12)
            Text(verbatim: "#\(pullRequest)").fixedSize()
          }
        }
      }
      if let agent {
        HStack(spacing: 4) {
          AgentMark(agent: agent, size: 12)
          Text(agent).lineLimit(1)
        }
        .fixedSize()
      }
      if !text.isEmpty {
        Text(text)
      }
    }
    .slateCaption()
  }
}

/// Sends a request to a Mac from a card; sample data only shows what would happen.
@MainActor
struct CardSender {
  /// Failed requests on their way again, so that a second tap, also from a page that reopened, sends nothing.
  private static var again: Set<UUID> = []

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

  /// Sends a failed request as a new one, once, and sets it aside; one that may have run stays as it is.
  func sendAgain(_ entry: OutboxEntry) async -> Bool {
    guard entry.state().neverRan, !store.clearedAnswers.contains(entry.id), Self.again.insert(entry.id).inserted else { return false }
    defer { Self.again.remove(entry.id) }
    guard await send(entry.request.operation, to: entry.request.destinationMacID) else { return false }
    store.clearAnswer(entry.id)
    return true
  }
}

extension OutboxEntry.State {
  /// Its Mac refused it, or it never left this phone: the only failures that a new request can't run twice.
  var neverRan: Bool {
    self == .rejected || self == .expiredUnsent
  }

  /// Its Mac hasn't answered, and could still take it.
  var canArrive: Bool {
    [.localUnsent, .deliveryUnconfirmed, .cloudSubmitted].contains(self)
  }

  /// Why a request failed. One that may have run never says "Not sent".
  func failure(reason: String?, mac: MacBadge) -> String {
    switch self {
    case .rejected: reason.map { String(localized: "Not sent · \($0)") } ?? String(localized: "Not sent")
    case .uncertain: reason ?? String(localized: "Not confirmed")
    case .outcomeUnknown: String(localized: "Not confirmed · \(mac.name) didn’t respond")
    default: String(localized: "Not sent · \(mac.name) didn’t respond")
    }
  }
}

private struct UpdateLine: View {
  let mac: MacBadge

  var body: some View {
    HStack(spacing: 8) {
      DesignIcon("circle-arrow-up", size: 16)
      Text("Update Shifting on \(mac.name)")
    }
    .slateText(.muted).foregroundStyle(Slate.warningText)
  }
}

/// A chat's task card's first line: its kind's tile, the kind and the title, opening the task.
private struct TaskCardHead: View {
  @Environment(\.dynamicTypeSize) private var typeSize
  let icon: String
  let tint: Color
  let kind: String
  let title: String
  let open: () -> Void

  var body: some View {
    // At the largest sizes the title takes its own lines under the kind, as beside it it would wrap a letter at a time.
    let large = typeSize.isAccessibilitySize
    let layout = large ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 8))
    Button(action: open) {
      layout {
        HStack(spacing: 8) {
          DesignIcon(icon, size: 14).foregroundStyle(tint).slateTile()
          Text(large ? kind : "\(kind) ·").slateCaption().fixedSize()
        }
        HStack(spacing: 8) {
          Text(MarkdownView.slate(MarkdownView.title(title), .ui)).slateText(.ui).foregroundStyle(Slate.foreground).lineLimit(large ? nil : 2)
            .multilineTextAlignment(.leading)
          DesignIcon("chevron-right", size: 12).foregroundStyle(Slate.mutedForeground)
          Spacer(minLength: 0)
        }
      }
      .frame(minHeight: 44).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel("\(kind), \(title)")
    .accessibilityHint("Opens the task")
    .accessibilityAddTraits(.isButton)
  }
}

struct LoadingLine: View {
  @Environment(\.slate) private var slate

  var body: some View {
    HStack(spacing: 8) {
      Spinner(size: 16, color: slate ? Slate.mutedForeground : SH.fg2)
      Text("Loading")
    }
    .slateText(.muted, if: slate, else: 15, 20, relativeTo: .subheadline).foregroundStyle(slate ? Slate.mutedForeground : SH.fg2)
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
    SlateCard {
      VStack(alignment: .leading, spacing: 12) {
        TaskCardHead(icon: stopped ? "circle-pause" : "activity", tint: stopped ? Slate.mutedForeground : Slate.infoText,
                     kind: stopped ? String(localized: "Stopped") : String(localized: "Running"), title: run.task.title) { shell.open(task: run.task) }
        CardMeta(mac: run.mac, repository: run.task.repository, agent: run.task.agent,
                 side: SlateBadge(text: Feed.span(TimeInterval(run.task.elapsedSeconds)), icon: "clock"))
        // What it is doing now: the newest step the Mac logged, such as "Reading IndexWriter.java" or "Running mvn test".
        Text(stopped ? stoppedLine : run.step ?? run.line).slateText(.muted).foregroundStyle(Slate.mutedForeground).lineLimit(2)
        if run.mac.needsUpdate {
          UpdateLine(mac: run.mac)
        } else if !stopped {
          if guiding {
            InlineField(kind: .guide, task: run.task, detail: run.detail) { guiding = false }
          } else {
            HStack(spacing: 8) {
              Button { guiding = true } label: {
                HStack(spacing: 8) {
                  DesignIcon("navigation", size: 16)
                  Text("Guide")
                }
              }
              .buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
              Button { confirmStop() } label: {
                HStack(spacing: 8) {
                  DesignIcon("square", size: 16)
                  Text("Stop")
                }
              }
              .buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
            }
          }
        }
        if let latest = run.latest {
          HStack { Delivery.of(latest, mac: run.mac, done: done(latest)).badge; Spacer() }
        }
      }
      .padding(16)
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
      SlateCard {
        HStack(spacing: 8) {
          DesignIcon("archive", size: 16).foregroundStyle(Slate.mutedForeground)
          Text("Dismissed · \(result.title)").slateText(.muted).foregroundStyle(Slate.mutedForeground).lineLimit(1)
            .frame(maxWidth: .infinity, alignment: .leading)
          Button("Undo") {
            store.undismissResult(key)
            shell.undo = nil
          }
          .buttonStyle(SlateButtonStyle(kind: .outline))
        }
        .padding(.leading, 16).padding(.trailing, 8).padding(.vertical, 8)
      }
    } else {
      card
    }
  }

  /// The design's result card, carrying facts rather than the agent's own words: a review's pull request and findings, or a
  /// task's state, turns, time and any pull request it opened.
  private var card: some View {
    SlateCard {
      VStack(alignment: .leading, spacing: 12) {
        // The head opens the task; Continue and dismiss are the card's only other buttons.
        TaskCardHead(icon: "badge-check", tint: Slate.successText, kind: String(localized: "Result"), title: result.title) { shell.open(task: result.run.task) }
        if let summary = result.run.detail?.latestResult?.summary {
          Text(summary).slateText(.muted).foregroundStyle(Slate.mutedForeground).lineLimit(2)
        }
        CardMeta(mac: result.run.mac, repository: result.subject.repository, pullRequest: result.subject.pullRequest, agent: result.run.task.agent,
                 side: SlateBadge(text: Feed.clock(Date(milliseconds: result.entry.occurredAt)), icon: "clock"))
        Facts(facts: result.facts)
        if continuing {
          InlineField(kind: .continue, task: result.run.task, detail: result.run.detail) { continuing = false }
        } else {
          HStack(spacing: 4) {
            Button { continuing = true } label: {
              HStack(spacing: 8) {
                DesignIcon("corner-down-right", size: 16)
                Text("Continue").lineLimit(1)
              }
            }
            .buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
            .accessibilityLabel("Continue this work")
            SlateIconButton(icon: "x", color: Slate.mutedForeground, label: String(localized: "Dismiss")) { dismiss() }
          }
        }
        if let latest = result.run.latest {
          HStack { Delivery.of(latest, mac: result.run.mac, done: String(localized: "Follow-up delivered")).badge; Spacer() }
        }
      }
      .padding(16)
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
  @Environment(\.slate) private var slate
  let facts: [Feed.Fact]

  var body: some View {
    if slate, !facts.isEmpty {
      FlowRow(spacing: 12, lineSpacing: 4) {
        ForEach(facts, id: \.self) { fact in
          HStack(spacing: 4) {
            DesignIcon(fact.icon, size: 12).foregroundStyle(fact.tone.slate)
            Text(fact.text)
          }
        }
      }
      .slateCaption()
    } else if !facts.isEmpty {
      FlowRow(spacing: 14, lineSpacing: 6) {
        ForEach(facts, id: \.self) { fact in
          HStack(spacing: 5) {
            DesignIcon(fact.icon, size: 15)
            Text(fact.text)
          }
          .shFont(14, 19, relativeTo: .subheadline).foregroundStyle(fact.tone.foreground)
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
/// A field's box on a Slate page; elsewhere the field sits bare in its box.
private struct FieldBox: ViewModifier {
  let on: Bool

  func body(content: Content) -> some View {
    if on {
      content.padding(.horizontal, 12).padding(.vertical, 12).slateField()
    } else {
      content
    }
  }
}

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
  @Environment(\.slate) private var slate
  let kind: Kind
  let task: TaskSummary
  let detail: ReadTaskDetail?
  let close: () -> Void
  @State private var text = ""
  @FocusState private var focused: Bool

  var body: some View {
    // One box for both looks, so its suggestions, field and sending stay one piece of code; only its style follows the page.
    let shape = RoundedRectangle(cornerRadius: slate ? Slate.insetRadius : 14)
    VStack(alignment: .leading, spacing: slate ? 8 : 6) {
      HStack(spacing: slate ? 4 : 6) {
        DesignIcon(kind == .guide ? "navigation" : "corner-down-right", size: slate ? 12 : 14)
        Text(kind == .guide ? "Guide" : "Continue")
      }
      .slateText(.caption, if: slate, else: 13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(slate ? Slate.mutedForeground : SH.brandText)
      .padding(.horizontal, slate ? 4 : 0).padding(.top, slate ? 4 : 0)
      if talk.target == task.scopedID {
        TalkPanel(verb: "Sending", now: "Send")
      } else {
        // The Assistant's next steps for this task, the recommended one first; a tap sends that text as if typed.
        ForEach(Array(suggestions.enumerated()), id: \.element) { index, suggestion in
          pick(recommended: index == 0) {
            Button { send(suggestion) } label: {
              Text(suggestion).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 10)
            }
          }
          .accessibilityValue(index == 0 ? String(localized: "Recommended") : "")
          .accessibilityHint("Sends this")
        }
        TextField(kind == .guide ? "Guide this task" : "Continue this work", text: $text.sendingOnReturn { send() },
                  prompt: slate ? Text(kind == .guide ? "Guide this task" : "Continue this work").foregroundStyle(Slate.mutedForeground) : nil, axis: .vertical)
          .lineLimit(2 ... 6)
          .slateText(.muted, if: slate, else: 16, 21, relativeTo: .callout).foregroundStyle(slate ? Slate.foreground : SH.fg)
          .focused($focused).submitLabel(.send)
          .modifier(FieldBox(on: slate))
          .measuredOnce()
      }
      HStack(spacing: 8) {
        if slate {
          Button("Cancel", action: cancel).buttonStyle(SlateButtonStyle(kind: .ghost))
        } else {
          Button("Cancel", action: cancel).buttonStyle(SHButtonStyle(kind: .outline, height: 40, fill: false))
        }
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
    .padding(slate ? EdgeInsets(top: 8, leading: 8, bottom: 8, trailing: 8) : EdgeInsets(top: 8, leading: 12, bottom: 8, trailing: 8))
    .background(slate ? Slate.muted.opacity(0.4) : .clear, in: shape)
    .overlay { shape.strokeBorder(slate ? Slate.border : SH.brand, lineWidth: slate ? 1 : 1.5) }
    .id(fieldID)
    // With suggestions, the keyboard waits for a tap in the field, so it doesn't cover them.
    .onOpen { focused = suggestions.isEmpty }
    // Left empty, it closes back to its button; with words in it, it stays open without the keyboard.
    .onChange(of: focused) { _, now in
      if now {
        shell.editingField = fieldID
      } else if text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, talk.target != task.scopedID {
        close()
      }
    }
  }

  /// A suggestion's button: filled when recommended, else outlined, on Slate; the deeper brand color off it.
  @ViewBuilder private func pick(recommended: Bool, @ViewBuilder _ button: () -> some View) -> some View {
    if slate {
      button().buttonStyle(SlateButtonStyle(kind: recommended ? .default : .outline, wide: true))
    } else {
      button().buttonStyle(ChoiceButtonStyle(selected: recommended))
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

  private func cancel() {
    // Its words would still send after the countdown.
    if talk.target == task.scopedID {
      talk.end()
    }
    close()
  }
}
