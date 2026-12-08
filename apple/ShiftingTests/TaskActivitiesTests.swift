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
import Foundation
@testable import Shifting
import ShiftingSync
import Testing

/// Which tasks get a Live Activity, how each follows its task, and the cap of three.
@MainActor
struct TaskActivitiesTests {
  private typealias Key = TaskActivities.Key
  private static let studio = UUID(uuidString: "00000000-0000-4000-8000-000000000001")!
  private static let travel = UUID(uuidString: "00000000-0000-4000-8000-000000000002")!
  private static let now = Date(timeIntervalSince1970: 1_800_000_000)

  private static func task(_ id: String, mac: UUID = studio, status: TaskStatus = .running, startedMinutesAgo: Double = 5) -> TaskSummary {
    TaskSummary(id: id, macID: mac, title: "Task \(id)", repository: "owner/repo", agent: "Claude", status: status, currentRequest: "", latestResult: nil,
                updatedAt: now, elapsedSeconds: 0, startedAt: now.addingTimeInterval(-startedMinutesAgo * 60))
  }

  private static func inputs(_ tasks: [TaskSummary], onServer: Set<UUID> = [studio]) -> TaskActivities.Inputs {
    TaskActivities.Inputs(tasks: tasks, paired: [studio, travel], onServer: onServer, macNames: [studio: "Studio Mac", travel: "Travel Mac"])
  }

  private static func followed(_ task: TaskSummary, phase: TaskActivityState.Phase = .working, steps: Int? = nil) -> TaskActivities.Followed {
    TaskActivities.Followed(key: Key(macID: task.macID, taskID: task.id),
                            state: TaskActivityState(phase: phase, steps: steps, startedAt: Int64(task.startedAt!.timeIntervalSince1970 * 1000)))
  }

  private static func key(_ task: TaskSummary) -> Key {
    Key(macID: task.macID, taskID: task.id)
  }

  @Test func aRunningTaskOnAServerMacStartsWithItsTitleMacAndStart() {
    let running = Self.task("a"), waiting = Self.task("b", status: .needsInput)
    let plan = TaskActivities.plan(active: [], wanted: [Self.key(running): Self.now, Self.key(waiting): Self.now], inputs: Self.inputs([running, waiting]), now: Self.now)
    #expect(plan.start.map(\.title).sorted() == ["Task a", "Task b"])
    #expect(plan.start.allSatisfy { $0.macName == "Studio Mac" && $0.state.steps == nil })
    #expect(plan.start.first { $0.key == Self.key(waiting) }?.state.phase == .needsYou)
    #expect(plan.start.first { $0.key == Self.key(running) }?.state == Self.followed(running).state)
    #expect(plan.wanted.isEmpty)
  }

  @Test func noneStartsForAMacOffTheServerOrATaskThatIsNotRunning() {
    let offServer = Self.task("a", mac: Self.travel), done = Self.task("b", status: .completed)
    let plan = TaskActivities.plan(active: [], wanted: [Self.key(offServer): Self.now, Self.key(done): Self.now], inputs: Self.inputs([offServer, done]), now: Self.now)
    #expect(plan.start.isEmpty)
    // An opened page waits no longer than now.
    #expect(plan.wanted.isEmpty)
  }

  @Test func aSentTaskWaitsForTheStatusToShowItRunningThenGivesUp() {
    let sent = Self.task("a")
    let until = Self.now.addingTimeInterval(TaskActivities.sentWait)
    let waiting = TaskActivities.plan(active: [], wanted: [Self.key(sent): until], inputs: Self.inputs([]), now: Self.now)
    #expect(waiting.start.isEmpty)
    #expect(waiting.wanted == [Self.key(sent): until])
    let shown = TaskActivities.plan(active: [], wanted: waiting.wanted, inputs: Self.inputs([sent]), now: Self.now.addingTimeInterval(30))
    #expect(shown.start.map(\.key) == [Self.key(sent)])
    let late = TaskActivities.plan(active: [], wanted: waiting.wanted, inputs: Self.inputs([]), now: until)
    #expect(late.wanted.isEmpty)
  }

  @Test func aFollowedTaskStartsNoSecondOne() {
    let running = Self.task("a")
    let plan = TaskActivities.plan(active: [Self.followed(running)], wanted: [Self.key(running): Self.now], inputs: Self.inputs([running]), now: Self.now)
    #expect(plan == TaskActivities.Plan())
  }

  @Test func itFollowsItsTaskAndKeepsTheMacsStepCount() {
    let waiting = Self.task("a", status: .needsInput)
    let plan = TaskActivities.plan(active: [Self.followed(waiting, steps: 7)], wanted: [:], inputs: Self.inputs([waiting]), now: Self.now)
    #expect(plan.update == [Self.followed(waiting, phase: .needsYou, steps: 7)])
    #expect(plan.end.isEmpty)
  }

  @Test(arguments: [(TaskStatus.completed, TaskActivityState.Phase.done), (.open, .done), (.failed, .failed), (.stopped, .stopped)])
  func aTaskThatEndedEndsItsOneWhichStaysAWhile(status: TaskStatus, phase: TaskActivityState.Phase) {
    let ended = Self.task("a", status: status)
    let plan = TaskActivities.plan(active: [Self.followed(ended, steps: 3)], wanted: [:], inputs: Self.inputs([ended]), now: Self.now)
    #expect(plan.end == [TaskActivities.Plan.End(followed: Self.followed(ended, phase: phase, steps: 3), now: false)])
    #expect(plan.update.isEmpty)
  }

  @Test func aTaskTheMacRenamedGetsANewOneWithItsNameAndState() {
    let renamed = Self.task("a", status: .needsInput)
    var shown = Self.followed(renamed, steps: 6)
    shown.title = "Read the five largest files in this"
    let plan = TaskActivities.plan(active: [shown], wanted: [Self.key(renamed): Self.now], inputs: Self.inputs([renamed]), now: Self.now)
    #expect(plan.end == [TaskActivities.Plan.End(followed: shown, now: true)])
    #expect(plan.start == [TaskActivities.Plan.Start(key: Self.key(renamed), title: "Task a", macName: "Studio Mac",
                                                     state: Self.followed(renamed, phase: .needsYou, steps: 6).state)])
    #expect(plan.update.isEmpty && plan.wanted.isEmpty)
    // The same title, or one that ended, changes nothing of the kind.
    shown.title = "Task a"
    #expect(TaskActivities.plan(active: [shown], wanted: [:], inputs: Self.inputs([renamed]), now: Self.now).start.isEmpty)
    let ended = Self.task("a", status: .completed)
    shown.title = "Old title"
    #expect(TaskActivities.plan(active: [shown], wanted: [:], inputs: Self.inputs([ended]), now: Self.now).start.isEmpty)
  }

  @Test func aTaskMissingFromTheStatusKeepsItsOneAndAnUnpairedMacsGoesAtOnce() {
    let missing = Self.task("a"), gone = Self.task("b", mac: UUID())
    let plan = TaskActivities.plan(active: [Self.followed(missing), Self.followed(gone)], wanted: [:], inputs: Self.inputs([]), now: Self.now)
    #expect(plan.end == [TaskActivities.Plan.End(followed: Self.followed(gone), now: true)])
    #expect(plan.update.isEmpty)
  }

  @Test func atMostThreeTheOldestRunEndsToMakeRoom() {
    let old = Self.task("a", startedMinutesAgo: 50), middle = Self.task("b", startedMinutesAgo: 40), recent = Self.task("c", startedMinutesAgo: 30)
    let new = Self.task("d", startedMinutesAgo: 1)
    let active = [old, middle, recent].map { Self.followed($0) }
    let plan = TaskActivities.plan(active: active, wanted: [Self.key(new): Self.now], inputs: Self.inputs([old, middle, recent, new]), now: Self.now)
    #expect(plan.start.map(\.key) == [Self.key(new)])
    #expect(plan.end == [TaskActivities.Plan.End(followed: Self.followed(old), now: true)])
    // A run older than all three doesn't push one out.
    let older = Self.task("e", startedMinutesAgo: 90)
    let none = TaskActivities.plan(active: active, wanted: [Self.key(older): Self.now], inputs: Self.inputs([old, middle, recent, older]), now: Self.now)
    #expect(none == TaskActivities.Plan())
  }

  @Test func aTapOpensTheTaskItsLinkNames() throws {
    let link = try #require(TaskLink.url(macID: Self.studio, taskID: "task-41"))
    #expect(link.absoluteString == "shifting://task?mac=00000000-0000-4000-8000-000000000001&task=task-41")
    #expect(TaskLink.task(in: link)?.macID == Self.studio)
    #expect(TaskLink.task(in: link)?.taskID == "task-41")
    #expect(try TaskLink.task(in: #require(URL(string: "shifting://task?mac=nope&task=a"))) == nil)
    #expect(try TaskLink.task(in: #require(URL(string: "https://example.com/task?mac=00000000-0000-4000-8000-000000000001&task=a"))) == nil)
  }
}
