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

/// The tasks linked to a pull request, as the design's PR page shows them: the Developer task that wrote it, and the Reviewer,
/// the Mac's private review of it.
enum AgentRole: Hashable {
  case developer, reviewer
}

/// A pull request's linked tasks, found in the Mac's task list: its review by kind or by the review's task id, the Developer
/// task by the pull request it opened.
struct LinkedTasks {
  var developer: TaskSummary?
  var reviewer: TaskSummary?
  /// The review's findings still open, from the review read's first page.
  var findings = 0
  /// Whether more pages of findings follow, which the count leaves out; the badge then reads "20+".
  var moreFindings = false
  var reviewing = false

  init(_ request: PullRequestSummary, tasks: [TaskSummary], review: ReadPRReview?) {
    let linked = tasks.filter { $0.macID == request.macID && $0.workspaceID == request.workspaceID && $0.pullRequestNumber == request.number }
    developer = linked.first { $0.kind != .review }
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

/// The Developer and Reviewer buttons under a pull request's author: a tinted tile, the role, and its state, with a slow dot
/// while it runs; the Reviewer counts its open findings.
struct LinkedTaskButtons: View {
  let linked: LinkedTasks
  let open: (AgentRole) -> Void

  var body: some View {
    HStack(spacing: 8) {
      if let developer = linked.developer {
        let look = TaskRow.look(developer.status)
        button("Developer", icon: "code-xml", tint: look.tint, color: look.color, state: look.label, live: developer.status == .running, count: nil) {
          open(.developer)
        }
      }
      if linked.reviewer != nil {
        let state = linked.reviewing ? String(localized: "Reviewing") : linked.findings > 0 ? String(localized: "Findings") : String(localized: "No findings")
        button("Reviewer", icon: "sparkles", tint: BQ.brandTint, color: BQ.brandText, state: state, live: linked.reviewing,
               count: linked.findings > 0 ? "\(linked.findings)\(linked.moreFindings ? "+" : "")" : nil) { open(.reviewer) }
      }
    }
  }

  private func button(_ role: LocalizedStringKey, icon: String, tint: Color, color: Color, state: String, live: Bool, count: String?,
                      action: @escaping () -> Void) -> some View
  {
    Button(action: action) {
      HStack(spacing: 10) {
        DesignIcon(icon, size: 19).foregroundStyle(color)
          .frame(width: 38, height: 38).background(tint, in: RoundedRectangle(cornerRadius: 11))
        VStack(alignment: .leading, spacing: 1) {
          Text(role).bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg).lineLimit(1)
          HStack(spacing: 6) {
            if live {
              PulsingDot(color: color)
            }
            Text(state).lineLimit(1)
          }
          .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(live ? color : BQ.fg2)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        if let count {
          Text(count).bqFont(13, 24, weight: .bold, relativeTo: .footnote).monospacedDigit().foregroundStyle(color)
            .padding(.horizontal, 7).frame(minWidth: 24, minHeight: 24).background(tint, in: Capsule())
        }
      }
      .padding(EdgeInsets(top: 8, leading: 8, bottom: 8, trailing: 10)).frame(maxWidth: .infinity, minHeight: 56)
      .background(BQ.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(BQ.line, lineWidth: 1) }
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityElement(children: .combine)
    .accessibilityHint("Opens its conversation")
  }
}

/// A small dot that fades in and out slowly while something runs.
struct PulsingDot: View {
  let color: Color
  @State private var dim = false

  var body: some View {
    Circle().fill(color).frame(width: 7, height: 7).opacity(dim ? 0.25 : 1)
      .onAppear {
        withAnimation(.easeInOut(duration: 1).repeatForever(autoreverses: true)) { dim = true }
      }
      .accessibilityHidden(true)
  }
}

/// A linked task's conversation in a sheet over the pull request, without a scrim: half the screen or nearly all of it. It shows
/// the task's state and Mac, what it is doing, its question to answer in place, its result and newest steps, with the task's own
/// composer pinned below; a Developer | Reviewer switch when both exist.
struct AgentSheet: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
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
      Button { withAnimation(.easeOut(duration: 0.24)) { full.toggle() } } label: {
        Capsule().fill(BQ.line).frame(width: 36, height: 5).frame(maxWidth: .infinity).padding(.top, 8).padding(.bottom, 4).contentShape(Rectangle())
      }
      .buttonStyle(.plain).accessibilityLabel(full ? "Half height" : "Full height")
      .gesture(DragGesture(minimumDistance: 12).onEnded { value in
        withAnimation(.easeOut(duration: 0.24)) {
          if value.translation.height < -40 {
            full = true
          } else if value.translation.height > 40 {
            if full {
              full = false
            } else {
              role = nil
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
        TaskComposer(task: task, mac: mac, run: run)
          .disabled(!mac.online).opacity(mac.online ? 1 : 0.4)
          .modifier(ReadPolling(addresses: store.isPreview ? [] : task.workspaceID.map { [ReadAddress(macID: task.macID, query: .task(workspaceID: $0, taskID: task.id))] } ?? [],
                                interval: .seconds(task.status == .running || task.status == .needsInput ? 20 : 60)))
      } else {
        Spacer()
      }
    }
    .frame(height: max(320, height - (full ? 54 : height * 0.4)))
    .background(BQ.surface, in: UnevenRoundedRectangle(topLeadingRadius: 28, topTrailingRadius: 28))
    .shadow(color: .black.opacity(0.2), radius: 15, y: -8)
    .frame(maxHeight: .infinity, alignment: .bottom)
    .ignoresSafeArea(.container, edges: .bottom)
    .transition(.move(edge: .bottom))
    .accessibilityElement(children: .contain)
    .accessibilityLabel(role == .reviewer ? "Reviewer conversation" : "Developer conversation")
  }

  private func header(_ task: TaskSummary?) -> some View {
    HStack(spacing: 8) {
      if linked.developer != nil, linked.reviewer != nil {
        HStack(spacing: 0) {
          segment("Developer", .developer)
          segment("Reviewer", .reviewer)
        }
        .padding(2).background(BQ.pill, in: RoundedRectangle(cornerRadius: 10))
        .frame(maxWidth: .infinity)
      } else {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
          Text(role == .reviewer ? "Reviewer" : "Developer").bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg)
          Text(verbatim: "#\(request.number)").bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
      }
      if let task {
        circle("maximize-2", label: "Open task page") { openTask(task) }
      }
      circle(full ? "chevrons-down" : "chevrons-up", label: full ? "Half height" : "Full height") {
        withAnimation(.easeOut(duration: 0.24)) { full.toggle() }
      }
      circle("x", label: "Close") { withAnimation(.easeOut(duration: 0.24)) { role = nil } }
    }
    .padding(.leading, 16).padding(.trailing, 12).padding(.top, 2).padding(.bottom, 8)
  }

  private func segment(_ title: LocalizedStringKey, _ value: AgentRole) -> some View {
    let on = role == value
    return Button { role = value } label: {
      Text(title).bqFont(14.5, 19, weight: on ? .semibold : .regular, relativeTo: .subheadline).foregroundStyle(on ? BQ.fg : BQ.fg2).lineLimit(1)
        .frame(maxWidth: .infinity, minHeight: 34)
        .background(on ? BQ.surface : .clear, in: RoundedRectangle(cornerRadius: 8))
        .shadow(color: .black.opacity(on ? 0.12 : 0), radius: 2, y: 1)
        .contentShape(Rectangle())
    }
    .buttonStyle(.plain).accessibilityAddTraits(on ? [.isSelected, .isButton] : .isButton)
  }

  private func circle(_ icon: String, label: LocalizedStringKey, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      DesignIcon(icon, size: 18).foregroundStyle(BQ.fg).frame(width: 36, height: 36).background(BQ.pill, in: Circle())
    }
    .buttonStyle(.plain).accessibilityLabel(label)
  }

  @ViewBuilder private func content(_ task: TaskSummary, run: Feed.Run, mac: MacBadge, feed: Feed) -> some View {
    let look = TaskRow.look(task.status)
    VStack(alignment: .leading, spacing: 12) {
      HStack(alignment: .top, spacing: 10) {
        Text(String(task.agent.prefix(1)).uppercased()).bqFont(14, 18, weight: .bold, relativeTo: .footnote).foregroundStyle(.white)
          .frame(width: 32, height: 32).background(Self.agentColor(task.agent), in: Circle()).accessibilityHidden(true)
        Text(task.title).bqFont(17, 23, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
      }
      FlowRow(spacing: 8, lineSpacing: 6) {
        let finished = run.detail?.latestResult.map { Date(milliseconds: $0.updatedAt) }
        HStack(spacing: 6) {
          if task.status == .running {
            PulsingDot(color: .white)
          } else {
            DesignIcon(look.icon, size: 15)
          }
          Text(verbatim: "\(look.label) · \(Feed.span(Double(task.runSeconds(finishedAt: finished))))")
        }
        .bqFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(.white)
        .padding(.horizontal, 12).frame(minHeight: 30).background(look.color, in: Capsule())
        HStack(spacing: 6) {
          DesignIcon(mac.icon, size: 15).foregroundStyle(mac.color)
          Text(mac.name)
          if !mac.online {
            Circle().fill(BQ.fg3).frame(width: 7, height: 7)
          }
        }
        .bqFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg)
        .padding(.leading, 10).padding(.trailing, 12).frame(minHeight: 30).background(BQ.pill, in: Capsule())
        Text(task.agent).bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2).frame(minHeight: 30)
      }
      if !mac.online {
        HStack(spacing: 8) {
          DesignIcon("wifi-off", size: 16)
          Text("\(mac.name) offline")
        }
        .bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
        .padding(.horizontal, 12).frame(maxWidth: .infinity, minHeight: 40, alignment: .leading)
        .background(BQ.pill, in: RoundedRectangle(cornerRadius: 12))
      }
      HStack(alignment: .top, spacing: 8) {
        DesignIcon("activity", size: 16).foregroundStyle(BQ.fg2).padding(.top, 2)
        Text(task.status == .stopped ? String(localized: "Stopped") : task.status == .failed ? String(localized: "Failed") : run.line)
          .bqFont(15.5, 21, relativeTo: .callout).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
      }
      if let decision = feed.decisions.first(where: { $0.task?.id == task.id && $0.mac.id == task.macID }) {
        TaskDecisionCard(decision: decision)
      }
      if task.status == .completed, let result = run.detail?.latestResult {
        TaskScreen.resultCard(result)
      }
      if let turn = run.detail?.currentTurn, let steps = turn.activity, !steps.isEmpty {
        let count = max(turn.activityCount ?? 0, steps.count)
        ActivityList(steps: Array(steps.prefix(4)), count: count, mac: mac)
        if count > 4 {
          Text(count - 4 == 1 ? String(localized: "1 earlier step") : String(localized: "\(count - 4) earlier steps"))
            .bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
        }
      }
    }
  }

  static func agentColor(_ agent: String) -> Color {
    switch agent.lowercased() {
    case "claude": BQ.color(0xD97757, 0xD97757)
    case "codex": BQ.color(0x1F2328, 0x57606A)
    default: BQ.color(0x6E7781, 0x6E7681)
    }
  }
}
