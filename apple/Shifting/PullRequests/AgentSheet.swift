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

/// The tasks linked to a pull request, as the design's PR page shows them: the Developer task that wrote it, and the Reviewer,
/// the Mac's private review of it.
enum AgentRole: Hashable {
  case developer, reviewer
}

/// A pull request's linked tasks, found in the Mac's task list: its review by kind or by the review's task id, the Developer
/// task by the pull request it opened, or as a Cloud host names it, which may be another Mac's.
struct LinkedTasks {
  var developer: TaskSummary?
  var reviewer: TaskSummary?
  /// The review's findings still open, from the review read's first page.
  var findings = 0
  /// Whether more pages of findings follow, which the count leaves out; the badge then reads "20+".
  var moreFindings = false
  var reviewing = false

  init(_ request: PullRequestSummary, tasks: [TaskSummary], review: ReadPRReview?, link: ReadPullRequestTaskLink? = nil) {
    let linked = tasks.filter { $0.macID == request.macID && $0.workspaceID == request.workspaceID && $0.pullRequestNumber == request.number }
    developer = link.flatMap { link in tasks.first { $0.macID == link.computerID ?? request.macID && $0.id.lowercased() == link.taskID.lowercased() } }
      ?? linked.first { $0.kind != .review }
    reviewer = review?.review.flatMap { summary in tasks.first { $0.macID == request.macID && $0.id == summary.taskID } } ?? linked.first { $0.kind == .review }
    findings = review?.findings.count { $0.state == "OPEN" } ?? 0
    moreFindings = review?.hasNext ?? false
    reviewing = review?.review?.active ?? (reviewer?.status == .running)
  }

  var isEmpty: Bool {
    developer == nil && reviewer == nil
  }

  func task(_ role: AgentRole) -> TaskSummary? {
    role == .developer ? developer : reviewer
  }
}

/// The Developer and Reviewer rows of a pull request: the role and its state, with a slow dot while it runs, and how many
/// findings are open. Each opens its conversation in a sheet.
struct LinkedTaskButtons: View {
  let linked: LinkedTasks
  let open: (AgentRole) -> Void

  var body: some View {
    SlateCard {
      if let developer = linked.developer {
        row("Developer", icon: "code-xml", tint: Slate.foreground, state: TaskRow.look(developer.status).label, live: developer.status == .running, count: nil) {
          open(.developer)
        }
      }
      if linked.reviewer != nil {
        let state = linked.reviewing ? String(localized: "Reviewing") : linked.findings > 0 ? String(localized: "Findings") : String(localized: "No findings")
        if linked.developer != nil {
          SlateDivider()
        }
        row("Reviewer", icon: "sparkles", tint: Slate.brandText, state: state, live: linked.reviewing,
            count: linked.findings > 0 ? "\(linked.findings)\(linked.moreFindings ? "+" : "")" : nil) { open(.reviewer) }
      }
    }
  }

  private func row(_ role: LocalizedStringKey, icon: String, tint: Color, state: String, live: Bool, count: String?, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      ListRow(icon: icon, tint: tint, tile: true, chevron: true) {
        VStack(alignment: .leading, spacing: 0) {
          Text(role)
          HStack(spacing: 6) {
            if live {
              PulsingDot(color: Slate.info)
            }
            Text(state).lineLimit(1)
          }
          .slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground)
        }
      } trailing: {
        if let count {
          SlateBadge(text: count, kind: .secondary)
        }
      }
    }
    .buttonStyle(.plain)
    .accessibilityElement(children: .combine)
    .accessibilityHint("Opens its conversation")
  }
}

/// A small dot that fades in and out slowly while something runs, as Core Animation plays it.
struct PulsingDot: View {
  let color: Color

  var body: some View {
    LayerLoop(kind: .dot, color: color).frame(width: 7, height: 7).accessibilityHidden(true)
  }
}

/// A linked task's conversation in a sheet over the pull request, without a scrim: half the screen or nearly all of it. It shows
/// the task's state and Mac, what it is doing, its question to answer in place, its result and newest steps, with the task's own
/// composer pinned below; a Developer | Reviewer switch when both exist.
struct AgentSheet: View {
  @Environment(\.dynamicTypeSize) private var typeSize
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
  @Environment(Talk.self) private var talk
  let request: PullRequestSummary
  let linked: LinkedTasks
  @Binding var role: AgentRole?
  /// The page's height, which the detents divide.
  let height: CGFloat
  /// Opens the task page, or goes back to it when the pull request was opened from it.
  let openTask: (TaskSummary) -> Void
  @State private var full = false

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let shown = role.flatMap(linked.task)
    VStack(spacing: 0) {
      // The header's own button does this at 44 points, so the grabber is for fingers only: a tap or a drag.
      Capsule().fill(Slate.input).frame(width: 36, height: 5).frame(maxWidth: .infinity).padding(.top, 8).padding(.bottom, 4).contentShape(Rectangle())
        .onTapGesture { withAnimation(.easeOut(duration: 0.24)) { full.toggle() } }
        .accessibilityHidden(true)
        .gesture(DragGesture(minimumDistance: 12).onEnded { value in
          withAnimation(.easeOut(duration: 0.24)) {
            if value.translation.height < -40 {
              full = true
            } else if value.translation.height > 40 {
              if full {
                full = false
              } else {
                show(nil)
              }
            }
          }
        })
      header(shown)
      if let task = shown {
        let mac = feed.mac(task.macID)
        let run = feed.run(task)
        ScrollView {
          content(task, run: run, mac: mac, feed: feed)
            .padding(.horizontal, 16).padding(.top, 4).padding(.bottom, 16)
        }
        SlateDivider()
        TaskComposer(task: task, mac: mac, run: run)
          // The sheet reaches the screen's edge, so its composer gets back the home indicator's room.
          .padding(.bottom, shell.keyboardVisible ? 0 : Composer.homeIndicator)
          .disabled(!mac.online).opacity(mac.online ? 1 : 0.4)
          .modifier(ReadPolling(addresses: store.isPreview ? [] : task.workspaceID.map { [ReadAddress(macID: task.macID, query: .task(workspaceID: $0, taskID: task.id))] } ?? [],
                                interval: .seconds(task.status == .running || task.status == .needsInput ? 20 : 60)))
          // Each task's own field: a hold in one must not go on in the other's.
          .id(task.scopedID)
          .environment(\.talkPlace, .agent)
      } else {
        Spacer()
      }
    }
    .frame(height: max(320, height - (full ? 54 : height * 0.4)))
    .background {
      let shape = UnevenRoundedRectangle(topLeadingRadius: Slate.cardRadius, topTrailingRadius: Slate.cardRadius)
      shape.fill(Slate.popover).shadow(color: .black.opacity(0.12), radius: 12, y: -8).overlay { shape.stroke(Slate.border, lineWidth: 1) }
    }
    .frame(maxHeight: .infinity, alignment: .bottom)
    .ignoresSafeArea(.container, edges: .bottom)
    .transition(.move(edge: .bottom))
    .accessibilityElement(children: .contain)
    .accessibilityLabel(role == .reviewer ? "Reviewer conversation" : "Developer conversation")
  }

  /// Which task shows, then the sheet's buttons; at the largest sizes the buttons take a row of their own above it.
  private func header(_ task: TaskSummary?) -> some View {
    Group {
      if typeSize.isAccessibilitySize {
        VStack(alignment: .leading, spacing: 4) {
          HStack(spacing: 4) {
            Spacer(minLength: 0)
            buttons(task)
          }
          which
        }
      } else {
        HStack(spacing: 4) {
          which
          buttons(task)
        }
      }
    }
    .padding(.leading, 16).padding(.trailing, 8).padding(.bottom, 8)
  }

  @ViewBuilder private var which: some View {
    if linked.developer != nil, linked.reviewer != nil {
      FlowRow(spacing: 8, lineSpacing: 8) {
        segment("Developer", .developer)
        segment("Reviewer", .reviewer)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    } else {
      HStack(alignment: .firstTextBaseline, spacing: 4) {
        Text(role == .reviewer ? "Reviewer" : "Developer").foregroundStyle(Slate.foreground)
        Text(verbatim: "#\(request.number)").foregroundStyle(Slate.mutedForeground)
      }
      .slateText(.ui)
      .frame(maxWidth: .infinity, alignment: .leading)
    }
  }

  @ViewBuilder private func buttons(_ task: TaskSummary?) -> some View {
    if let task {
      SlateIconButton(icon: "maximize-2", size: 16, label: String(localized: "Open task page")) { openTask(task) }
    }
    SlateIconButton(icon: full ? "chevrons-down" : "chevrons-up", size: 16, label: full ? String(localized: "Half height") : String(localized: "Full height")) {
      withAnimation(.easeOut(duration: 0.24)) { full.toggle() }
    }
    SlateIconButton(icon: "x", size: 16, label: String(localized: "Close")) { withAnimation(.easeOut(duration: 0.24)) { show(nil) } }
  }

  private func segment(_ title: LocalizedStringKey, _ value: AgentRole) -> some View {
    let on = role == value
    return Button(title) { show(value) }
      .buttonStyle(SlateButtonStyle(kind: on ? .secondary : .ghost)).fixedSize()
      .accessibilityAddTraits(on ? .isSelected : [])
  }

  /// Another role, or none, which closes the sheet; it fades away over a moment, so what is said here ends first.
  private func show(_ next: AgentRole?) {
    if next != role {
      talk.left(.agent)
    }
    role = next
  }

  @ViewBuilder private func content(_ task: TaskSummary, run: Feed.Run, mac: MacBadge, feed: Feed) -> some View {
    let look = TaskRow.look(task.status)
    VStack(alignment: .leading, spacing: 12) {
      Text(task.title).slateText(.h4).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
      FlowRow(spacing: 8, lineSpacing: 8) {
        let finished = run.detail?.latestResult.map { Date(milliseconds: $0.updatedAt) }
        badge {
          if task.status == .running {
            PulsingDot(color: Slate.info)
          } else {
            DesignIcon(look.icon, size: 12).foregroundStyle(Self.tint(task.status))
          }
          Text(verbatim: "\(look.label) · \(Feed.span(Double(task.runSeconds(finishedAt: finished))))")
        }
        badge {
          DesignIcon(mac.icon, size: 12)
          Text(mac.name)
          if !mac.online {
            Circle().fill(Slate.mutedForeground).frame(width: 6, height: 6)
          }
        }
        Text(task.agent).slateCaption().frame(minHeight: 22)
      }
      if !mac.online {
        SlateNotice(icon: "wifi-off", text: String(localized: "\(mac.name) offline"))
      }
      HStack(alignment: .top, spacing: 8) {
        DesignIcon("activity", size: 16).foregroundStyle(Slate.mutedForeground).padding(.top, 2)
        Text(task.status == .stopped ? String(localized: "Stopped") : task.status == .failed ? String(localized: "Failed") : run.line)
          .slateText(.muted).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
      }
      if let decision = feed.decisions.first(where: { $0.task?.id == task.id && $0.mac.id == task.macID }) {
        TaskDecisionCard(decision: decision)
      }
      if task.status == .completed, let result = run.detail?.latestResult {
        TaskScreen.resultCard(result)
      }
      if let turn = run.detail?.currentTurn, let steps = turn.activity, !steps.isEmpty {
        ActivityList(steps: Array(steps.prefix(4)), count: max(turn.activityCount ?? 0, steps.count), mac: mac)
      }
    }
  }

  /// A task's state or Mac as Slate's outline badge, here with a live dot where the badge has only icons.
  private func badge(@ViewBuilder _ content: () -> some View) -> some View {
    HStack(spacing: 4) { content() }
      .slateText(.caption).foregroundStyle(Slate.foreground)
      .padding(.horizontal, 8).padding(.vertical, 2).frame(minHeight: 22)
      .overlay { Capsule().strokeBorder(Slate.border, lineWidth: 1) }
  }

  /// A task state's color on a page that has moved to Slate.
  static func tint(_ status: TaskStatus) -> Color {
    switch status {
    case .needsInput: Slate.warningText
    case .running: Slate.infoText
    case .completed: Slate.successText
    case .failed: Slate.destructive
    case .stopped, .open: Slate.mutedForeground
    }
  }
}
