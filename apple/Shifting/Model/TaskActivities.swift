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
import ActivityKit
import Foundation
import Observation
import ShiftingSync

/// Puts a running task on the lock screen and in the Dynamic Island when you send it work from here or open its page, for a Mac on a
/// Remote server only: without one, nothing could keep it current while the app is closed. While the app is open, it keeps each one
/// current itself from the task status it reads. The rules live in ``plan(active:wanted:inputs:now:)``.
@MainActor
@Observable
final class TaskActivities {
  /// At most this many at once; the oldest ends to make room.
  static let limit = 3
  /// How long one stays on the lock screen after its task ended.
  nonisolated static let shownAfterEnd: TimeInterval = 15 * 60
  /// How long a task sent from here may take to show running in its Mac's status.
  static let sentWait: TimeInterval = 10 * 60

  struct Key: Hashable, Sendable {
    let macID: UUID
    let taskID: String
  }

  /// What the rules read: the tasks as the status says, the paired Macs, the Macs on a server and their names.
  struct Inputs: Equatable {
    var tasks: [TaskSummary] = []
    var paired: Set<UUID> = []
    var onServer: Set<UUID> = []
    var macNames: [UUID: String] = [:]
    /// The task hosts among them.
    var hosts: Set<UUID> = []
  }

  struct Followed: Equatable, Sendable {
    let key: Key
    let state: TaskActivityState
    /// The title it shows, which iOS never changes; nil where it doesn't matter.
    var title: String?
  }

  struct Plan: Equatable {
    var start: [Start] = []
    var update: [Followed] = []
    var end: [End] = []
    /// Tasks still waited for, with when to give up.
    var wanted: [Key: Date] = [:]

    struct Start: Equatable {
      let key: Key
      let title: String
      let macName: String
      let state: TaskActivityState
    }

    /// `now` takes it away at once, as for a Mac that's gone or to make room; the rest stay a while.
    struct End: Equatable, Sendable {
      let followed: Followed
      let now: Bool
    }
  }

  @ObservationIgnored private var inputs = Inputs()
  @ObservationIgnored private weak var server: CompanionServer?
  /// Activities whose token, task and end the server already follows, by ActivityKit's ID.
  @ObservationIgnored private var watched: Set<String> = []
  @ObservationIgnored private var wanted: [Key: Date] = [:]

  static func phase(_ status: TaskStatus) -> TaskActivityState.Phase {
    switch status {
    case .running: .working
    case .needsInput: .needsYou
    case .completed, .open: .done
    case .failed: .failed
    case .stopped: .stopped
    }
  }

  /// What to start, update and end. A wanted task gets one once it's running or waits on you and its Mac is on a server; the
  /// activities' steps are the Mac's to set, so they stay.
  static func plan(active: [Followed], wanted: [Key: Date], inputs: Inputs, now: Date) -> Plan {
    let tasks = Dictionary(inputs.tasks.map { (Key(macID: $0.macID, taskID: $0.id), $0) }, uniquingKeysWith: { first, _ in first })
    var plan = Plan()
    var live: [Followed] = []
    var starting: [Plan.Start] = []
    for followed in active {
      guard inputs.paired.contains(followed.key.macID) else {
        plan.end.append(Plan.End(followed: followed, now: true))
        continue
      }
      guard let task = tasks[followed.key] else {
        live.append(followed)
        continue
      }
      let state = TaskActivityState(phase: phase(task.status), steps: followed.state.steps,
                                    startedAt: task.startedAt.map(milliseconds) ?? followed.state.startedAt)
      if state.phase.ends {
        plan.end.append(Plan.End(followed: Followed(key: followed.key, state: state), now: false))
      } else if let title = followed.title, title != task.title {
        // A task sent from here starts with its request's first words and gets its name from the Mac a few seconds later. iOS keeps
        // an activity's title, so one with the old title makes way for one with the new.
        plan.end.append(Plan.End(followed: followed, now: true))
        starting.append(Plan.Start(key: followed.key, title: task.title, macName: inputs.macNames[followed.key.macID] ?? "Mac", state: state))
      } else {
        live.append(Followed(key: followed.key, state: state))
        if state != followed.state {
          plan.update.append(Followed(key: followed.key, state: state))
        }
      }
    }
    for (key, until) in wanted.sorted(by: { $0.value < $1.value }) where !starting.contains(where: { $0.key == key }) {
      if let task = tasks[key], !phase(task.status).ends, inputs.onServer.contains(key.macID), !live.contains(where: { $0.key == key }) {
        starting.append(Plan.Start(key: key, title: task.title, macName: inputs.macNames[key.macID] ?? "Mac",
                                   state: TaskActivityState(phase: phase(task.status), steps: nil, startedAt: milliseconds(task.startedAt ?? now))))
      } else if until > now, !live.contains(where: { $0.key == key }) {
        plan.wanted[key] = until
      }
    }
    // The newest runs stay; a new one that would be the oldest doesn't start.
    let kept = Set((live.map { ($0.key, $0.state.startedAt) } + starting.map { ($0.key, $0.state.startedAt) }).sorted { $0.1 > $1.1 }.prefix(limit).map(\.0))
    for followed in live where !kept.contains(followed.key) {
      plan.update.removeAll { $0.key == followed.key }
      plan.end.append(Plan.End(followed: followed, now: true))
    }
    plan.start = starting.filter { kept.contains($0.key) }
    return plan
  }

  /// The tasks this phone sent work to whose Mac took it in the last ``sentWait``: a new task's ID comes with its receipt.
  static func sentTasks(_ entries: [OutboxEntry], now: Date) -> Set<Key> {
    Set(entries.compactMap { entry in
      guard let receipt = entry.receipt, receipt.status != .rejected, Double(receipt.acceptedAt) / 1000 > now.timeIntervalSince1970 - sentWait else { return nil }
      // ponytail: a review's receipt names the review, not its task; opening the review's task page starts one.
      if receipt.result?.kind == .task, let id = receipt.result?.id {
        return Key(macID: entry.request.destinationMacID, taskID: id)
      }
      if case let .continueTask(_, taskID, _, _) = entry.request.operation {
        return Key(macID: entry.request.destinationMacID, taskID: taskID)
      }
      return nil
    })
  }

  /// A task you opened the page of: it gets one now if it's running.
  func opened(_ key: Key) {
    want(key, until: .now)
  }

  /// A task you sent work to: it gets one once its Mac's status shows it running, within ``sentWait``.
  func sent(_ key: Key) {
    want(key, until: .now.addingTimeInterval(Self.sentWait))
  }

  /// `server` hears each activity's push token, which task it follows and when it ends.
  func update(_ inputs: Inputs, server: CompanionServer) {
    self.inputs = inputs
    self.server = server
    apply()
  }

  private func want(_ key: Key, until: Date) {
    wanted[key] = max(wanted[key] ?? .distantPast, until)
    apply()
  }

  private func apply() {
    guard ActivityAuthorizationInfo().areActivitiesEnabled else {
      wanted = [:]
      return
    }
    let plan = Self.plan(active: Self.live().map { Followed(key: Self.key($0), state: $0.content.state, title: $0.attributes.title) }, wanted: wanted,
                         inputs: inputs, now: .now)
    wanted = plan.wanted
    for start in plan.start {
      let attributes = TaskActivityAttributes(macID: start.key.macID, taskID: start.key.taskID, title: start.title, macName: start.macName,
                                              isHost: inputs.hosts.contains(start.key.macID))
      // Without a push token, in a build that can't have one, the app still keeps it current while it's open.
      let content = ActivityContent(state: start.state, staleDate: nil)
      _ = (try? Activity.request(attributes: attributes, content: content, pushType: .token)) ?? (try? Activity.request(attributes: attributes, content: content))
    }
    if !plan.update.isEmpty || !plan.end.isEmpty {
      Task.detached { await Self.carryOut(update: plan.update, end: plan.end) }
    }
    Self.live().forEach(watch)
  }

  /// The activity's Mac hears which task it follows, and its server how Apple reaches it, for as long as it lasts: also one found
  /// running when the app opens again.
  private func watch(_ activity: Activity<TaskActivityAttributes>) {
    guard let server, watched.insert(activity.id).inserted else { return }
    let attributes = activity.attributes, id = activity.id, activityID = attributes.activityID
    server.follow(activity: activityID, task: attributes.taskID, on: attributes.macID,
                  until: .now.addingTimeInterval(TimeInterval(ActivityFollow.maximumLifetime / 1000)))
    Task.detached { [weak self] in
      guard let activity = Self.activity(id) else { return }
      for await token in activity.pushTokenUpdates {
        await self?.server?.activityToken(token, for: activityID)
      }
    }
    Task.detached { [weak self] in
      guard let activity = Self.activity(id) else { return }
      for await state in activity.activityStateUpdates where state == .ended || state == .dismissed {
        await self?.server?.activityEnded(activityID)
        return
      }
    }
  }

  /// An activity can't be handed to another task, so each finds its own again by ID.
  private nonisolated static func activity(_ id: String) -> Activity<TaskActivityAttributes>? {
    Activity<TaskActivityAttributes>.activities.first { $0.id == id }
  }

  private nonisolated static func live() -> [Activity<TaskActivityAttributes>] {
    Activity<TaskActivityAttributes>.activities.filter { $0.activityState == .active || $0.activityState == .stale }
  }

  private nonisolated static func key(_ activity: Activity<TaskActivityAttributes>) -> Key {
    Key(macID: activity.attributes.macID, taskID: activity.attributes.taskID)
  }

  /// An activity can't be handed to another task, so this finds each one again where it updates or ends it.
  private nonisolated static func carryOut(update: [Followed], end: [Plan.End]) async {
    let byKey = Dictionary(live().map { (key($0), $0) }, uniquingKeysWith: { first, _ in first })
    for followed in update {
      await byKey[followed.key]?.update(ActivityContent(state: followed.state, staleDate: nil))
    }
    for ended in end {
      let policy: ActivityUIDismissalPolicy = ended.now ? .immediate : .after(.now.addingTimeInterval(shownAfterEnd))
      await byKey[ended.followed.key]?.end(ActivityContent(state: ended.followed.state, staleDate: nil), dismissalPolicy: policy)
    }
  }

  private static func milliseconds(_ date: Date) -> Int64 {
    Int64((date.timeIntervalSince1970 * 1000).rounded())
  }
}

#if DEBUG
  extension TaskActivities {
    /// `--ui-live-activity` with sample data shows up to three of the sample's running tasks, to look at in the simulator: one
    /// with 12 steps, one with 5 and one the Mac doesn't count yet.
    static func fixture(store: AppStore) {
      guard store.isPreview, ProcessInfo.processInfo.arguments.contains("--ui-live-activity") else { return }
      let earlier = Set(Activity<TaskActivityAttributes>.activities.map(\.id))
      Task.detached {
        for activity in Activity<TaskActivityAttributes>.activities where earlier.contains(activity.id) {
          await activity.end(nil, dismissalPolicy: .immediate)
        }
      }
      let running = store.tasks.filter { !phase($0.status).ends }.sorted { $0.status == .needsInput && $1.status != .needsInput }
      for (task, steps) in zip(running.prefix(3), [12, 5, nil]) {
        let attributes = TaskActivityAttributes(macID: task.macID, taskID: task.id, title: task.title,
                                                macName: store.macs.first { $0.id == task.macID }?.name ?? "Mac")
        let state = TaskActivityState(phase: phase(task.status), steps: steps, startedAt: milliseconds(task.startedAt ?? .now))
        _ = try? Activity.request(attributes: attributes, content: ActivityContent(state: state, staleDate: nil))
      }
    }
  }
#endif
