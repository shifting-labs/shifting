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

/// The Assistant Home design's sample (round 3) as a Mac's Home read: the Decide queue, today's picks, the running tasks, Finished
/// and Your day, with the linked items' sheets and the running tasks' reads. Sample data shows the busy morning; the UI fixtures draw
/// each of the design's frames from it.
enum SampleHome {
  private typealias JSON = [String: Any]

  private static let minute: TimeInterval = 60
  private static let hour: TimeInterval = 3600
  private static let day: TimeInterval = 86400

  // MARK: Subjects

  private static func pull(_ ref: String, _ title: String?, author: String?, state: String = "open") -> JSON {
    ["kind": "pullRequest", "state": state, "ref": ref, "title": title ?? NSNull(), "author": author ?? NSNull(), "workspaceID": "app",
     "number": Int(ref.split(separator: "#").last ?? "41") ?? 41, "taskID": NSNull(), "workItemID": NSNull(), "ticket": NSNull()]
  }

  private static func issue(_ ref: String, _ title: String, author: String?) -> JSON {
    ["kind": "issue", "state": "open", "ref": ref, "title": title, "author": author ?? NSNull(), "workspaceID": "app",
     "number": Int(ref.split(separator: "#").last ?? "61") ?? 61, "taskID": NSNull(), "workItemID": NSNull(), "ticket": NSNull()]
  }

  private static func task(_ title: String, _ number: Int, state: String = "waiting") -> JSON {
    ["kind": "task", "state": state, "ref": title, "title": NSNull(), "author": NSNull(), "workspaceID": "app", "number": NSNull(),
     "taskID": SampleData.id(number), "workItemID": NSNull(), "ticket": NSNull()]
  }

  static let ticketCloud = "cloud-sample"

  private static func jira(_ key: String, _ title: String) -> JSON {
    ["kind": "jira", "state": "open", "ref": key, "title": title, "author": NSNull(), "workspaceID": "app", "number": NSNull(), "taskID": NSNull(),
     "workItemID": NSNull(), "ticket": ["cloudID": ticketCloud, "issueID": "100\(key.filter(\.isNumber))"]]
  }

  private static func note(_ name: String, _ title: String) -> JSON {
    ["kind": "note", "state": "working", "ref": name, "title": title, "author": NSNull(), "workspaceID": "app", "number": NSNull(), "taskID": NSNull(),
     "workItemID": "note-catalog", "ticket": NSNull()]
  }

  // MARK: Options

  private static func option(_ id: String, _ label: String, _ done: String, confirm: (String, String)? = nil, opens: Bool = false) -> JSON {
    ["id": id, "label": label, "done": done, "confirm": confirm.map { ["question": $0.0, "button": $0.1] } ?? NSNull(), "opens": opens]
  }

  private static var dismiss: JSON {
    option("dismiss", "Dismiss", "Dismissed")
  }

  private static var gotIt: JSON {
    option("dismiss", "Got it", "Got it")
  }

  private static var markRead: JSON {
    option("dismiss", "Mark read", "Marked read")
  }

  // MARK: Cards

  private static func card(_ id: String, _ kind: String, subject: JSON, links: [JSON] = [], task: Int? = nil, deadline: TimeInterval? = nil, wait: TimeInterval? = nil,
                           verdict: String, command: String? = nil, facts: [(String, String, String, Bool)] = [], options: [JSON] = [], dismiss: Any = dismiss,
                           context: [String] = [], asked: String? = nil, draft: String? = nil, findings: [JSON] = [],
                           pull: (commits: Int?, files: Int?, additions: Int, deletions: Int)? = nil, group: String? = nil, size: String? = nil, by: String? = nil, later: [JSON] = [],
                           parts: [JSON] = [], now: Date) -> JSON
  {
    let counts: Any = pull.map { ["commits": $0.commits.map { $0 as Any } ?? NSNull(), "files": $0.files.map { $0 as Any } ?? NSNull(), "additions": $0.additions,
                                  "deletions": $0.deletions] as JSON } ?? NSNull()
    return
      ["id": id, "kind": kind, "subject": subject, "links": links, "taskID": task.map { SampleData.id($0) } ?? NSNull(),
       "deadline": deadline.map { SampleData.ms(now.addingTimeInterval($0)) } ?? NSNull(),
       "since": (deadline.map { now.addingTimeInterval($0 - 900) } ?? wait.map { now.addingTimeInterval(-$0) }).map(SampleData.ms) ?? NSNull(),
       "verdict": verdict, "command": command ?? NSNull(), "facts": facts.map { ["icon": $0.0, "text": $0.1, "tone": $0.2, "mono": $0.3] }, "options": options,
       "dismiss": dismiss, "context": context, "asked": asked ?? NSNull(), "draft": draft ?? NSNull(), "reviewID": findings.isEmpty ? NSNull() : "review-612" as Any,
       "findings": findings, "thread": NSNull(), "pull": counts, "group": group ?? NSNull(), "size": size ?? NSNull(), "by": by ?? NSNull(), "later": later, "parts": parts]
  }

  private static func later(_ id: String, _ label: String, _ hint: String, _ done: String) -> JSON {
    ["id": id, "label": label, "hint": hint, "done": done]
  }

  private static func part(_ kind: String, _ label: String?, _ text: String, people: [String] = [], place: String? = nil) -> JSON {
    ["kind": kind, "label": label ?? NSNull(), "text": text, "people": people, "place": place ?? NSNull()]
  }

  /// Items of the Mac's waiting queue, one of each kind the design draws, in its Decide order: people, then the user's own work.
  static func queue(now: Date) -> [(key: String, card: [String: Any])] {
    let tomorrow = later("later:tomorrow", "Tomorrow", "next morning", "Set aside until tomorrow")
    let push = later("later:push", "Next push", "when new commits are pushed", "Set aside until the next push")
    let less = later("less", "Not interested", "out for a year", "Not interested")
    let after = later("later:time", "After 15:30", "this event ends", "Set aside until 15:30")
    let rr1 = card("pick:pr:owner/repo#142", "reviewRequest", subject: pull("owner/repo#142", "Cache table statistics across queries so repeated scans skip the metastore",
                                                                            author: "riley"),
                   wait: 7 * day, verdict: "riley asked for your review 7 days ago", options: [option("review", "Start review", "Review started")], dismiss: gotIt,
                   pull: (4, 12, 310, 42), group: "people", size: "M", by: "riley",
                   later: [tomorrow, push, later("later:checks", "Checks pass", "running now", "Set aside until checks pass"), after, less],
                   parts: [part("summary", nil, "Adds a cache of table statistics that lives for one query session. It is off by default; entries expire after 5 minutes or on a new snapshot."),
                           part("row", "Asked by", "", people: ["riley"]), part("row", "Approved by", "", people: ["sam"]), part("row", "Checks", "Running")], now: now)
    let ra1 = card("pick:pr:owner/repo#118", "reviewAgain", subject: pull("owner/repo#118", "Retry storage reads with jittered backoff", author: "jordan"), wait: 2 * day,
                   verdict: "jordan pushed 3 commits since your review", facts: [("git-commit-horizontal", "3 new commits", "neutral", false)],
                   options: [option("review", "Re-review", "Re-review started")], dismiss: gotIt, pull: (9, 4, 86, 12), group: "people", size: "S", by: "jordan", later: [tomorrow, push, less],
                   parts: [part("row", "Asked by", "", people: ["jordan"]), part("quote", nil, "Done: the backoff is capped at 30 s now.", people: ["jordan"], place: "RetryingReader.java:57"),
                           part("commit", "a1b2c3d", "Retry only on transient errors"), part("commit", "9f8e7d6", "Cap the backoff at 30 s"),
                           part("commit", "4c5d6e7", "Test the jitter range")], now: now)
    let as1 = card("pick:issue:owner/repo#70", "assigned", subject: issue("owner/repo#70", "Manifest reads time out on large tables", author: "morgan"), wait: 3 * day,
                   verdict: "morgan assigned it to you", options: [option("startTask", "Start a task", "Task started")], dismiss: gotIt, group: "people", by: "morgan",
                   later: [tomorrow, less], parts: [part("summary", nil, "Reads of tables with over 30k manifests time out after 60 s on the coordinator.")], now: now)
    let cr1 = card("pick:pr:owner/repo#94", "changesRequested", subject: pull("owner/repo#94", "Split the commit log by table", author: "alex"), wait: day,
                   verdict: "riley asked for 2 changes", options: [option("startTask", "Fix it", "Fix started"), option("open", "Reply", "Opened", opens: true)], dismiss: gotIt,
                   pull: (5, 7, 190, 64), group: "work", size: "M", by: "riley", later: [tomorrow, push, less],
                   parts: [part("quote", nil, "Split this by table before writing, or one slow table blocks the rest.", people: ["riley"], place: "CommitLog.java:140"),
                           part("row", "Changes asked by", "", people: ["riley"])], now: now)
    let cf1 = card("pick:pr:owner/repo#97", "checkFailed", subject: pull("owner/repo#97", "Add snapshot_id to the manifests table", author: "alex"), wait: 5 * hour,
                   verdict: "2 checks failed after your last push",
                   facts: [("circle-x", "integration-tests (ubuntu-latest, java 25)", "risk", true), ("circle-x", "lint", "risk", true)],
                   options: [option("rerun", "Rerun checks", "Rerunning checks"), option("startTask", "Fix it", "Fix started")], dismiss: NSNull(), pull: (6, 9, 214, 37),
                   group: "work", size: "M", later: [tomorrow, push, later("later:checks", "Checks pass", "failing now", "Set aside until checks pass"), less],
                   parts: [part("check", nil, "integration-tests (ubuntu-latest, java 25)"), part("check", nil, "lint"), part("row", "Checks", "Failing")], now: now)
    let mr1 = card("pick:pr:owner/repo#103", "markReady", subject: pull("owner/repo#103", "Speed up manifest reads on large tables", author: "alex", state: "draft"),
                   wait: 2 * day, verdict: "Checks pass and nobody has been asked to review yet", facts: [("circle-check", "checks pass", "ok", false)],
                   options: [option("markReady", "Mark ready", "Marked ready")], dismiss: NSNull(), pull: (6, 8, 402, 95), group: "work", size: "L", later: [tomorrow, push, less],
                   parts: [part("row", "Checks", "Pass")], now: now)
    let mg1 = card("pick:pr:owner/repo#88", "readyToMerge", subject: pull("owner/repo#88", "Document the S3-compatible storage setup", author: "alex"), wait: day,
                   verdict: "sam approved it and every check passes", facts: [("circle-check", "checks pass", "ok", false)],
                   options: [option("merge", "Merge", "Merged", opens: true)], dismiss: NSNull(), pull: (2, 3, 58, 4), group: "work", size: "S", by: "sam", later: [tomorrow, push, less],
                   parts: [part("row", "Approved by", "", people: ["sam"]), part("row", "Checks", "Pass")], now: now)
    return [("rr1", rr1), ("ra1", ra1), ("as1", as1), ("cr1", cr1), ("cf1", cf1), ("mr1", mr1), ("mg1", mg1)]
  }

  /// One queued item's card, decoded as the phone reads it.
  static func queued(_ key: String, now: Date) -> HomeCard? {
    guard let json = queue(now: now).first(where: { $0.key == key })?.card, let data = try? JSONSerialization.data(withJSONObject: json) else { return nil }
    return try? JSONDecoder().decode(HomeCard.self, from: data)
  }

  private static func finding(_ id: String, _ severity: String, _ place: String, _ title: String, _ body: String, suggestion: String? = nil,
                              messages: [(Bool, String)] = []) -> JSON
  {
    // The sample pull request changes another commit.py too, so only the whole path says which one a finding is in.
    let at = place.split(separator: ":")
    let anchor: JSON = ["path": "plugin/storage/\(at[0])", "side": "RIGHT", "line": Int(at.last ?? "") ?? 1, "head": SampleData.reviewedHead]
    return ["id": "finding-\(id)", "label": id, "severity": severity, "title": title, "body": body, "place": place, "anchor": anchor,
            "suggestion": suggestion ?? NSNull(), "revision": 1, "version": 3, "resolved": false, "postable": true,
            "messages": messages.map { ["mine": $0.0, "text": $0.1, "at": 1_800_000_000_000] }, "replying": false]
  }

  static let reviewFindings: [(String, String, String, String, String, String?)] = [
    ("F-1", "high", "commit.py:212", "Backoff can grow past the 20 s lock timeout",
     "After 5 retries the delay reaches 32 s, so the writer loses the lock before it retries.", "delay = min(base * 2 ** attempt, LOCK_TIMEOUT - 1)"),
    ("F-2", "medium", "config.py:48", "Retries ignore storage.retry.max", "The loop uses a hard-coded 8, so the setting has no effect.", nil),
    ("F-3", "low", "test_commit.py:90", "The test sleeps 5 s instead of polling", "A fixed sleep makes the suite slower and still flaky under load.", nil),
  ]

  private static let t41 = "Parallelize manifest reads in storage plugins"

  /// The design's cards by their key, in its Decide order.
  static func cards(now: Date) -> [(key: String, card: [String: Any])] {
    let stats = jira("STOR-88", "Manifest stats are missing for old tables")
    let q1 = card("decision:q1", "question", subject: task("Backfill manifest stats", 31), links: [pull("owner/repo#41", t41, author: "riley"), stats],
                  task: 31, deadline: 13 * minute, verdict: "Backfill **all 18 tables**, or only the `4` written this month?",
                  options: ["Only the 4 recent tables", "All 18 tables, about 20 minutes"].enumerated().map { option("choice.\($0.offset)", $0.element, "Sent: \($0.element)") },
                  context: ["The 14 older tables haven’t been written since March, so their stats can’t have drifted.", "The 4 recent tables take about 3 minutes; all 18 take about 20."],
                  asked: "Claude · Backfill manifest stats", now: now)
    let deny = option("deny", "Deny", "Denied", confirm: ("Claude stops before the migration and asks how to go on.", "Deny"))
    let ap1 = card("decision:ap1", "approval", subject: task("Migrate catalog schema", 32), links: [jira("STOR-131", "Add snapshot_id to the manifests table")], task: 32,
                   deadline: 552, verdict: "Run the schema migration on the staging catalog?",
                   command: "./mvnw flyway:migrate -Dflyway.url=jdbc:postgresql://staging-catalog:5432/catalog",
                   facts: [("globe", "network access", "warn", false), ("undo-2", "reversible", "neutral", false)], options: [option("allowOnce", "Approve", "Approved"), deny],
                   context: ["Adds one nullable column to the manifests table. No rows are rewritten.", "V42__rollback.sql removes it again."],
                   asked: "Claude · Migrate catalog schema", now: now)
    let ap2 = card("decision:ap2", "approval", subject: task("Migrate plugin/storage to the new reader", 33), task: 33, deadline: 100,
                   verdict: "Write to the shared Gradle cache outside the worktree?",
                   facts: [("shield-off", "outside the sandbox", "risk", false), ("folder", "~/.gradle/caches/modules-2", "neutral", true)],
                   options: [option("allowOnce", "Allow once", "Allowed once"), option("deny", "Deny", "Denied", confirm: ("The build runs without the cache, about 4 minutes slower.", "Deny"))],
                   context: ["Gradle wants to reuse the shared dependency cache instead of downloading 1.2 GB again."], now: now)
    let mn1 = card("pick:issue:owner/repo#61", "mention", subject: issue("owner/repo#61", "Manifest reads time out on large tables", author: "riley"), wait: 3 * hour,
                   verdict: "riley asks you to confirm the timeouts come from the reader, not the pool.",
                   options: [option("startTask", "Start a task to check", "Task started"), option("tomorrow", "Keep for tomorrow", "Kept for tomorrow")],
                   context: ["Mentioned by riley in a comment.", "The stack traces point at ManifestReader.readAll."], now: now)
    let rp1 = card("pick:pr:owner/repo#41", "reply", subject: pull("owner/repo#41", t41, author: "riley"), wait: 2 * hour,
                   verdict: "riley asks whether the reader pool is bounded. A reply is drafted.", options: [option("reply", "Post reply", "Reply posted")],
                   context: ["riley commented on ManifestReader.java:88, asking whether the pool can grow without a limit, and asks for two small edits and a test that fills the pool before merging.", "It can’t: the pool is created with storage.reader.threads."],
                   draft: "Yes, it’s capped at storage.reader.threads (default 8). I’ll add a test that checks the cap.", pull: (2, 4, 96, 12), now: now)
    let f1 = card("result:f1", "failed", subject: pull("owner/repo#52", "Read manifests through the new snapshot reader", author: "yuki"), wait: 6 * minute,
                  verdict: "Two integration tests time out on the new reader.", facts: [("circle-x", "2 of 9 checks failing", "risk", false), ("file-diff", "+420 −30", "neutral", true)],
                  options: [option("fixChecks", "Ask Claude to fix it", "Fix started"), option("rerunChecks", "Rerun failed checks", "Rerunning 2 checks")],
                  context: ["Both failures are ManifestReaderIT timeouts after 60 s.", "The same tests passed on your Mac in 41 s."], pull: (3, 6, 420, 30), now: now)
    let s1 = card("notice:s1", "stuck", subject: task("Add Parquet stats to plugin/storage", 34, state: "running"), task: 34, wait: 18 * minute,
                  verdict: "No output for 18 minutes; the Gradle daemon looks hung.",
                  options: [option("restart", "Restart the daemon", "Daemon restarted"), option("stop", "Stop the task", "Stopped", confirm: ("Stops the task. Its commits stay on the branch.", "Stop"))],
                  context: ["The last step was compiling plugin/storage; CPU has been idle since.", "A restart fixed the same hang last week."], now: now)
    let rv1 = card("result:rv1", "review", subject: pull("owner/repo#612", "Retry catalog commits on lock contention", author: "riley"),
                   links: [jira("STOR-140", "Commits fail under concurrent writers")], wait: 2 * hour, verdict: "**3 findings.** Suggestion: cap the `backoff` below the **lock timeout.",
                   facts: [("file-diff", "+212 −18", "neutral", true), ("circle-check", "12/12", "ok", false)], options: [option("postFindings", "Post as review comments", "Posted")],
                   findings: reviewFindings.map { finding($0.0, $0.1, $0.2, $0.3, $0.4, suggestion: $0.5) }, now: now)
    let od1 = card("result:od1", "outdated", subject: pull("owner/repo#618", "Cache snapshot listings across readers", author: "riley"), wait: 13 * hour,
                   verdict: "This review is out of date. The pull request changed after it ran.", facts: [("git-commit-horizontal", "4 commits since the review", "neutral", false)],
                   options: [option("rereview", "Re-review #618", "Re-review started")], pull: (nil, 9, 18420, 9311), now: now)
    let dr1 = card("result:dr1", "draft", subject: pull("owner/repo#58", t41, author: "yuki", state: "draft"), links: [task("Parallelize manifest reads", 35)], task: 35,
                   wait: 40 * minute, verdict: "The draft pull request is ready. Checks pass.",
                   facts: [("circle-check", "12/12", "ok", false), ("file-diff", "+180 −42", "neutral", true)], now: now)
    let dl1 = card("result:dl1", "delivered", subject: pull("owner/repo#41", t41, author: "yuki"), task: 36, wait: hour,
                   verdict: "Pushed 3 commits that answer riley’s comments.", facts: [("circle-check", "12/12", "ok", false)],
                   options: [option("requestReview:riley", "Ask riley to re-review", "Asked riley"), option("markReady", "Mark ready for review", "Marked ready")], dismiss: gotIt,
                   now: now)
    let fy1 = card("result:fy1", "fyi", subject: task("Update catalog docs", 37, state: "done"), links: [note("catalog-notes.md", "Docs to refresh after the migration")],
                   task: 37, wait: 2 * hour, verdict: "Updated the catalog docs. Nothing to review.", dismiss: markRead, now: now)
    return [("q1", q1), ("ap1", ap1), ("ap2", ap2), ("mn1", mn1), ("rp1", rp1), ("f1", f1), ("s1", s1), ("rv1", rv1), ("od1", od1), ("dr1", dr1), ("dl1", dl1), ("fy1", fy1)]
  }

  // MARK: Picks

  private static func pick(_ id: String, _ reason: String, subject: JSON, links: [JSON] = [], size: String, wait: TimeInterval, title: String, why: String,
                           primary: JSON, upNext: Bool = false, now: Date) -> JSON
  {
    ["id": "pick:\(id)", "reason": reason, "upNext": upNext, "subject": subject, "links": links, "size": size, "since": SampleData.ms(now.addingTimeInterval(-wait)),
     "title": title, "why": why, "primary": primary, "less": true, "thread": NSNull()]
  }

  static func picks(now: Date) -> [(key: String, pick: [String: Any])] {
    let p1 = pick("pr:p1", "asked", subject: pull("owner/repo#44", "Retry storage reads with jittered backoff", author: "riley"),
                  links: [jira("STOR-140", "Commits fail under concurrent writers")], size: "M", wait: 2 * day, title: "Retry storage reads with jittered backoff",
                  why: "riley pushed 3 commits since your review", primary: option("review", "Re-review", "Re-review started"), now: now)
    let p3 = pick("jira:p3", "focus", subject: jira("STOR-88", "Manifest stats are missing for old tables"), size: "L", wait: 4 * day,
                  title: "Manifest stats are missing for old tables", why: "your focus this week: storage reliability", primary: option("start", "Start", "Task started"), now: now)
    let p4 = pick("issue:p4", "explore", subject: issue("owner/repo#61", "Manifest reads time out on large tables", author: "morgan"), size: "XL", wait: 6 * day,
                  title: "Manifest reads time out on large tables", why: "reported twice; nobody has picked it up", primary: option("start", "Start", "Task started"), now: now)
    let p2 = pick("task:p2", "unfinished", subject: task("Add Parquet stats to plugin/storage", 34, state: "failed"), size: "S", wait: day,
                  title: "Add Parquet stats to plugin/storage", why: "stopped yesterday after 2 of 3 steps", primary: option("open", "Resume", "Opened", opens: true), now: now)
    let p5 = pick("pr:p5", "unfinished", subject: pull("owner/repo#36", "Cache manifest lists per snapshot", author: "yuki"), size: "S", wait: 3 * day,
                  title: "Cache manifest lists per snapshot", why: "riley approved it and checks pass", primary: option("merge", "Merge", "Merged", opens: true), now: now)
    return [("p1", p1), ("p3", p3), ("p4", p4), ("p2", p2), ("p5", p5)]
  }

  // MARK: Tasks

  struct RunningSample: Sendable {
    let number: Int
    let title: String
    let step: String
    let elapsed: TimeInterval
    /// The pull request it works on: ref, title and author.
    let pullRequest: (ref: String, title: String, author: String)?

    var links: [[String: Any]] {
      pullRequest.map { [SampleHome.pull($0.ref, $0.title, author: $0.author)] } ?? []
    }

    let plan: [(String, String)]
    let activity: [(String, String, String)]
    var stuck: TimeInterval?
  }

  static var running: [RunningSample] {
    [
      RunningSample(number: 41, title: "Fix deprecation warnings", step: "Rewriting call sites", elapsed: 252, pullRequest: ("owner/repo#64", "Drop deprecated reader APIs", "yuki"),
                    plan: [("Read the deprecation report", "COMPLETED"), ("Fix deprecation warnings", "IN_PROGRESS"), ("Run the catalog tests", "PENDING")],
                    activity: [("read", "plugin/storage/ManifestReader.java", "done"), ("edit", "plugin/storage/SnapshotScan.java", "done"), ("run", "./gradlew :plugin:storage:compileJava", "running")]),
      RunningSample(number: 42, title: "Review owner/repo#52", step: "Reading 14 changed files", elapsed: 183,
                    pullRequest: ("owner/repo#52", "Read manifests through the new snapshot reader", "riley"),
                    plan: [("Read the changed files", "IN_PROGRESS"), ("Write findings", "PENDING")], activity: [("read", "plugin/storage/ManifestReader.java", "running")]),
      RunningSample(number: 43, title: "Fix flaky ManifestCacheTest", step: "Running tests · 2 of 6", elapsed: 1261, pullRequest: nil,
                    plan: [("Find the race", "COMPLETED"), ("Add a latch", "COMPLETED"), ("Run the tests 6 times", "IN_PROGRESS")],
                    activity: [("run", "./gradlew test --tests ManifestCacheTest", "running")]),
    ]
  }

  private static func row(_ sample: RunningSample, now: Date) -> JSON {
    ["id": "row:\(SampleData.id(sample.number))", "taskID": SampleData.id(sample.number), "workspaceID": "app", "title": sample.title, "step": sample.step,
     "startedAt": SampleData.ms(now.addingTimeInterval(-sample.elapsed)),
     "stuck": sample.stuck.map { ["since": SampleData.ms(now.addingTimeInterval(-$0)), "action": option("restart", "Restart", "Restarted")] } ?? NSNull(),
     "links": sample.links]
  }

  /// A running task's read for its open card: the plan as a timeline and its newest steps.
  static func taskRead(_ sample: RunningSample, now: Date) -> [String: Any] {
    let millis = SampleData.ms(now)
    return ["version": 1, "generatedAt": millis, "workspaceID": "app", "taskID": SampleData.id(sample.number), "title": sample.title, "repository": "owner/repo",
            "agent": "Claude", "state": "OPEN", "taskVersion": 1, "interactive": true, "followUpAvailability": "running", "updatedAt": millis,
            "originalRequest": NSNull(), "latestResult": NSNull(), "queuedInputs": [], "queueTruncated": false, "subagents": [], "subagentsTruncated": false,
            "decisions": [], "decisionsUnavailable": false, "truncated": false,
            "currentTurn": ["turnID": SampleData.id(sample.number + 20), "state": "RUNNING", "createdAt": millis - Int64(sample.elapsed * 1000),
                            "startedAt": millis - Int64(sample.elapsed * 1000), "elapsedMilliseconds": Int64(sample.elapsed * 1000), "cancellationRequested": false,
                            "request": NSNull(), "plan": sample.plan.map { ["text": $0.0, "state": $0.1] }, "planTruncated": false, "subagents": NSNull(),
                            "subagentsTruncated": false, "activity": sample.activity.map { ["kind": $0.0, "target": $0.1, "state": $0.2, "at": millis] },
                            "activityCount": sample.activity.count]]
  }

  // MARK: Finished and Your day

  private static func handled(_ pick: String, _ kind: String, _ outcome: String, subject: JSON, title: String, at: Date, where place: String?) -> JSON {
    ["id": "pick:\(pick)", "kind": kind, "outcome": outcome, "subject": subject, "title": title, "at": SampleData.ms(at), "where": place ?? NSNull()]
  }

  private static func work(now: Date) -> [JSON] {
    [handled("pr:p5", "done", "Merged", subject: pull("owner/repo#36", "Cache manifest lists per snapshot", author: "yuki", state: "merged"),
             title: "Cache manifest lists per snapshot", at: SampleData.at(10, 12, now: now), where: "phone"),
     handled("pr:p1", "done", "Re-review started", subject: pull("owner/repo#44", "Retry storage reads with jittered backoff", author: "riley"),
             title: "Retry storage reads with jittered backoff", at: SampleData.at(9, 58, now: now), where: "phone"),
     handled("task:p2", "tomorrow", "Tomorrow", subject: task("Add Parquet stats to plugin/storage", 34), title: "Add Parquet stats to plugin/storage",
             at: SampleData.at(9, 40, now: now), where: nil),
     handled("issue:p6", "done", "Closed", subject: issue("owner/repo#57", "Snapshot listing returns stale entries", author: "riley"),
             title: "Snapshot listing returns stale entries", at: SampleData.at(9, 2, now: now), where: nil),
     handled("pr:p7", "less", "Fewer picks like this", subject: pull("owner/repo#29", "Bump the parquet reader", author: "morgan"), title: "Bump the parquet reader",
             at: SampleData.at(8, 50, now: now), where: "mac")]
  }

  private static func decisions(now: Date) -> [JSON] {
    func decided(_ id: String, _ card: String, _ outcome: String, option: String?, tone: String, verdict: String, key: String, options: [String], chosen: Int?, place: String,
                 at: Date) -> JSON
    {
      ["id": id, "card": card, "outcome": outcome, "option": option ?? NSNull(), "tone": tone, "verdict": verdict, "key": key, "options": options,
       "chosen": chosen ?? NSNull(), "where": place, "at": SampleData.ms(at), "failed": NSNull()]
    }
    return [decided("d1", "decision:q1", "Sent: Only the 4 recent tables", option: "choice.0", tone: "success",
                    verdict: "Backfill all 18 tables, or only the 4 written this month?", key: "Backfill manifest stats",
                    options: ["Only the 4 recent tables", "All 18 tables, about 20 minutes"], chosen: 0, place: "phone", at: SampleData.at(9, 41, now: now)),
            decided("d2", "approval:ap1", "Approved", option: nil, tone: "success", verdict: "Run the schema migration on the staging catalog?", key: "Migrate catalog schema",
                    options: ["Approve", "Deny"], chosen: 0, place: "mac", at: SampleData.at(9, 20, now: now)),
            decided("d3", "finished:rv1", "Posted 3 comments", option: "postFindings", tone: "success", verdict: "3 findings. Suggestion: cap the backoff below the lock timeout.",
                    key: "repo#612", options: [], chosen: nil, place: "mac", at: SampleData.at(18, 2, daysAgo: 1, now: now)),
            decided("d4", "result:fy1", "Marked read", option: "dismiss", tone: "neutral", verdict: "Updated the catalog docs. Nothing to review.", key: "Update catalog docs",
                    options: [], chosen: nil, place: "phone", at: SampleData.at(17, 40, daysAgo: 1, now: now))]
  }

  // MARK: Reads

  /// A Mac's Home read: the busy morning, or a Mac paired with nothing from it yet.
  static func home(busy: Bool, now: Date) -> [String: Any] {
    let today = DateFormatter()
    today.locale = Locale(identifier: "en_US_POSIX")
    today.dateFormat = "yyyy-MM-dd"
    var read: [String: Any] = ["version": 2, "generatedAt": SampleData.ms(now), "day": today.string(from: now), "cards": [JSON](), "picks": [JSON](), "done": 0,
                               "tomorrow": 0, "yourDay": NSNull(), "rows": [JSON](), "work": [JSON](), "decisions": [JSON]()]
    guard busy else { return read }
    read["cards"] = cards(now: now).filter { ["q1", "ap1", "mn1", "rp1", "rv1", "dr1", "fy1"].contains($0.key) }.map(\.card)
    read["picks"] = picks(now: now).filter { ["p1", "p3", "p4", "p2"].contains($0.key) }.map(\.pick)
    read["rows"] = running.map { row($0, now: now) }
    read["done"] = 1
    read["tomorrow"] = 1
    read["work"] = work(now: now)
    read["decisions"] = decisions(now: now)
    return read
  }

  /// The reads a board's linked items and open cards ask for: the tickets and the note for the item sheet, the running tasks.
  static func itemReads(now: Date) -> [(ReadAddress, [String: Any])] {
    let millis = SampleData.ms(now)
    var reads: [(ReadAddress, [String: Any])] = []
    for (key, title) in [("STOR-88", "Manifest stats are missing for old tables"), ("STOR-131", "Add snapshot_id to the manifests table"),
                         ("STOR-140", "Commits fail under concurrent writers")]
    {
      let issueID = "100\(key.filter(\.isNumber))"
      reads.append((ReadAddress(macID: SampleData.studio, query: .jiraTicket(cloudID: ticketCloud, issueID: issueID)), [
        "version": 1, "generatedAt": millis, "cloudID": ticketCloud, "issueID": issueID, "key": key, "url": "https://example.atlassian.net/browse/\(key)", "title": title,
        "status": "In progress", "category": "indeterminate", "reporter": ["name": "riley"], "assignee": ["name": "yuki"], "priority": "High",
        "description": "Tables written before the March migration have no column stats in their manifests, so the planner falls back to full scans.",
        "comments": [["author": "riley", "body": "Seen on the 14 archive tables too.", "at": millis - 2 * 86_400_000],
                     ["author": "yuki", "body": "Backfill is running; only tables written after March need it.", "at": millis - 86_400_000]],
        "updatedAt": millis - 3_600_000,
      ]))
    }
    reads.append((ReadAddress(macID: SampleData.studio, query: .workItem(workspaceID: "app", workItemID: "note-catalog")), [
      "version": 1, "generatedAt": millis, "workspaceID": "app", "workItemID": "note-catalog", "title": "Docs to refresh after the migration", "kind": "DEVELOP",
      "state": "WORKING", "priority": "NORMAL", "revision": 3, "updatedAt": millis - 7_200_000,
      "acceptanceCriteria": "Everything in the catalog docs that still describes the old listing path.", "completionRule": "ACCEPTED_RESULT", "isEpic": false,
      "source": NSNull(), "sourceLabel": "", "sourceTitle": "", "sourceBody": "", "sourceTruncated": false, "author": "yuki", "labels": [],
      "startAvailability": "existingTask", "taskLinks": [["taskID": SampleData.id(37), "title": "Update catalog docs", "state": "COMPLETED"]],
      "pullRequestLinks": [["hostingAccountID": 1, "hostingRepositoryID": 1, "number": 41, "title": t41],
                           ["hostingAccountID": 1, "hostingRepositoryID": 1, "number": 58, "title": "Cache snapshot listings across readers"]],
      "contextLinks": [], "epicID": NSNull(), "blockedBy": [], "truncated": false,
    ]))
    for sample in running {
      reads.append((ReadAddress(macID: SampleData.studio, query: .task(workspaceID: "app", taskID: SampleData.id(sample.number))), taskRead(sample, now: now)))
    }
    return reads
  }
}

#if DEBUG
  extension SampleHome {
    enum Board: String, CaseIterable {
      /// A morning with decisions, picks and tasks.
      case busy
      /// Nothing open: three finished, two kept for tomorrow.
      case clear
      /// Nothing to decide and nothing picked.
      case quiet
      /// One Mac paired, nothing from it yet.
      case first
      /// The review card first, for asking a finding.
      case review
      /// The busy morning after asking about the first decision: its thread with the Assistant.
      case answered
      /// Long keys, titles and chips on two Macs.
      case stress
      /// The swipe frames: Decide from the Mention, no tasks.
      case swipe
      /// The question frames: Decide from the Question, no tasks.
      case question
      /// The busy morning without tasks, for a pick's swipe.
      case calm
      /// The busy morning with 24 decisions waiting: every sample card, and each again later.
      case crowded
      /// The busy morning with two picks to open: one in a repository its Mac watches, one in a repository it doesn't.
      case links
    }

    static let studioName = "Studio Mac"
    static let travelName = "Travel MacBook Pro"

    private static let long = "an-owner-with-a-long-name/repository-with-a-long-name"

    static func home(_ board: Board, travel: Bool, now: Date) -> [String: Any] {
      var read = home(busy: false, now: now)
      switch board {
      case .busy, .answered, .swipe, .question, .calm, .crowded, .links:
        guard !travel else { break }
        read = home(busy: true, now: now)
        let shown: [String]? = switch board {
        case .swipe: ["mn1", "f1", "rv1", "dr1", "fy1"]
        case .question, .answered: ["q1", "mn1", "rv1", "dr1", "fy1"]
        default: nil
        }
        if let shown {
          read["cards"] = cards(now: now).filter { shown.contains($0.key) }.map { sample in
            var card = sample.card
            if board == .answered, sample.key == "q1" {
              card["thread"] = q1Thread
            }
            return card
          }
        }
        if board == .crowded {
          let all = cards(now: now).map(\.card)
          read["cards"] = all + all.map { card in
            var again = card
            again["id"] = "\(card["id"] ?? "")-again"
            if let deadline = card["deadline"] as? Int64 {
              again["deadline"] = deadline + 3_600_000
            }
            return again
          }
        }
        if board == .links {
          read["picks"] = linkPicks(now: now)
        }
        if [.swipe, .question, .calm].contains(board) {
          read["rows"] = [JSON]()
        }
      case .review:
        read = home(busy: true, now: now)
        read["cards"] = cards(now: now).filter { ["rv1", "dr1", "fy1"].contains($0.key) }.map { sample in
          // The first finding, asked and answered by the reviewer.
          var card = sample.card
          if sample.key == "rv1", var findings = card["findings"] as? [JSON], !findings.isEmpty {
            findings[0]["messages"] = [["mine": true, "text": "Is 20 s the lock timeout everywhere?", "at": SampleData.ms(now.addingTimeInterval(-60))],
                                       ["mine": false, "at": SampleData.ms(now.addingTimeInterval(-60)),
                                        "text": "Yes. LOCK_TIMEOUT is 20 s in both the writer and the catalog service, so capping at 19 s keeps every retry inside the lock."]]
            card["findings"] = findings
          }
          return card
        }
      case .clear:
        read["done"] = 3
        read["tomorrow"] = 2
        read["yourDay"] = yourDay(now: now)
        read["work"] = work(now: now)
        read["decisions"] = decisions(now: now) + decisions(now: now).map { var row = $0; row["id"] = "\($0["id"] ?? "")-again"; return row }
      case .quiet:
        // A task still runs, so this isn't the first run.
        if !travel {
          read["rows"] = [row(running[0], now: now)]
        }
      case .first:
        break
      case .stress:
        read["cards"] = travel ? cards(now: now).filter { $0.key == "s1" }.map(\.card)
          : cards(now: now, long: true).filter { ["q1", "ap1", "rv1"].contains($0.key) }.map(\.card)
        if !travel {
          read["picks"] = picks(now: now, long: true).filter { $0.key == "p1" }.map(\.pick)
          read["rows"] = [row(running[0], now: now)]
        }
      }
      return read
    }

    /// The design's cards; `long` gives the question, the approval and the review real-length keys, titles, commands and chips.
    static func cards(now: Date, long: Bool) -> [(key: String, card: [String: Any])] {
      guard long else { return cards(now: now) }
      let backfill = "Backfill manifest statistics for every partitioned table in the staging catalog"
      let q1 = card("decision:q1", "question", subject: task(backfill, 31),
                    links: [pull(Self.long + "#12345", "Parallelize manifest reads in storage plugins and reuse the cached snapshot listing", author: "riley"),
                            jira("STORAGE-12088", "Manifest statistics are missing for every table written before the March migration"),
                            note("backfill-plan-for-partitioned-tables.md", "Order and timing of the backfill runs")],
                    task: 31, deadline: 13 * minute, verdict: "Backfill all 18 partitioned tables now, or only the 4 written this month and leave the rest for tonight?",
                    facts: [("clock", "about 20 min for all 18", "neutral", false), ("database", "writes to staging only", "neutral", false), ("undo-2", "reversible", "neutral", false)],
                    options: ["Only the 4 tables written this month", "All 18 tables now, about 20 minutes", "The 4 now and the other 14 tonight"].enumerated()
                      .map { option("choice.\($0.offset)", $0.element, "Sent: \($0.element)") },
                    context: ["The 14 older tables haven’t been written since March, so their stats can’t have drifted.", "The 4 recent tables take about 3 minutes; all 18 take about 20."],
                    asked: "Claude · \(backfill)", now: now)
      let migrate = "Migrate the catalog schema and backfill snapshot ids for partitioned tables"
      let ap1 = card("decision:ap1", "approval", subject: task(migrate, 32), links: [jira("STOR-131", "Add snapshot_id to the manifests table")], task: 32, deadline: 72,
                     verdict: "Run the schema migration and the snapshot-id backfill on the staging catalog now?",
                     command: "./mvnw -pl :catalog-migrations flyway:migrate -Dflyway.url=jdbc:postgresql://staging-catalog.example.internal:5432/catalog -Dflyway.schemas=catalog,catalog_archive -Dflyway.target=42 -Dbackfill.partitioned=true",
                     facts: [("globe", "network: staging-catalog.example.internal", "warn", false), ("database", "rewrites 1.2 M rows", "risk", false), ("undo-2", "reversible", "neutral", false)],
                     options: [option("allowOnce", "Approve", "Approved"), option("deny", "Deny", "Denied", confirm: ("Claude stops before the migration and asks how to go on.", "Deny"))],
                     context: ["Adds one nullable column to the manifests table. No rows are rewritten.", "V42__rollback.sql removes it again."], asked: "Claude · \(migrate)", now: now)
      var found = reviewFindings.map { finding($0.0, $0.1, $0.2, $0.3, $0.4, suggestion: $0.5) }
      found[0]["title"] = "Exponential backoff can grow past the 20 s catalog lock timeout after the fifth retry in every writer"
      found[0]["place"] = "plugin/storage/src/main/python/example/storage/catalog/commit.py:212"
      let rv1 = card("result:rv1", "review",
                     subject: pull(Self.long + "#12350", "Retry catalog commits on lock contention and move the per-call retry loop into the shared storage client", author: "riley"),
                     links: [jira("STOR-140", "Commits fail under concurrent writers")], wait: 4 * day, verdict: "**3 findings.** Suggestion: cap the `backoff` below the **lock timeout.",
                     facts: [("circle-x", "1 of 24 checks failing", "risk", false), ("git-pull-request-closed", "changes requested", "warn", false),
                             ("file-diff", "+4,210 −3,980 · 41 files", "neutral", true)],
                     options: [option("postFindings", "Post as review comments", "Posted")], findings: found, now: now)
      let stress = ["q1": q1, "ap1": ap1, "rv1": rv1]
      return cards(now: now).map { (key: $0.key, card: stress[$0.key] ?? $0.card) }
    }

    /// One design card, decoded as the phone reads it, for the catalogs.
    static func card(_ key: String, now: Date, long: Bool = false) -> HomeCard? {
      guard let json = cards(now: now, long: long).first(where: { $0.key == key })?.card, let data = try? JSONSerialization.data(withJSONObject: json) else { return nil }
      return try? JSONDecoder().decode(HomeCard.self, from: data)
    }

    static func picks(now: Date, long: Bool) -> [(key: String, pick: [String: Any])] {
      guard long else { return picks(now: now) }
      let title = "Retry storage reads with jittered backoff and a per-table budget configured from the catalog service"
      let p1 = pick("pr:p1", "asked", subject: pull(Self.long + "#12352", title, author: "riley"),
                    links: [jira("STORAGE-12140", "Commits fail under concurrent writers on partitioned tables")], size: "XL", wait: 12 * day, title: title,
                    why: "riley pushed 9 commits that answer all 14 of your comments from last week", primary: option("review", "Re-review", "Re-review started"), now: now)
      return picks(now: now).map { (key: $0.key, pick: $0.key == "p1" ? p1 : $0.pick) }
    }

    /// The second's and third's Mac watches no repository with them, so it sends the pages their picks, keys and chips open. The second
    /// and its issue are on GitHub.com, where the sample is signed in, so they open in the app; the third's host has no sign-in here.
    private static func linkPicks(now: Date) -> [JSON] {
      var phone = pull(SampleData.phonePull.ref, SampleData.phonePull.title, author: "sam")
      phone["workspaceID"] = NSNull()
      phone["url"] = "https://github.com/other/tools/pull/78"
      var phoneIssue = issue("other/tools#79", "Uploads over 2 GB fail", author: "sam")
      phoneIssue["workspaceID"] = NSNull()
      phoneIssue["url"] = "https://github.com/other/tools/issues/79"
      var outside = pull("other/repo#77", "Bound the retry queue", author: "yuki")
      outside["workspaceID"] = NSNull()
      outside["url"] = "https://github.example.com/other/repo/pull/77"
      let open = option("open", "Open", "Opened", opens: true)
      return [pick("pr:watched", "focus", subject: pull("owner/repo#612", "Retry catalog commits on lock contention", author: "riley"), size: "M", wait: day,
                   title: "Retry catalog commits on lock contention", why: "your focus this week: storage reliability", primary: open, now: now),
              pick("pr:phone", "explore", subject: phone, links: [phoneIssue], size: "S", wait: day, title: SampleData.phonePull.title,
                   why: "sam asked for your review", primary: open, now: now),
              pick("pr:outside", "explore", subject: outside, links: [outside], size: "S", wait: day, title: "Bound the retry queue",
                   why: "yuki asked for a second look", primary: open, now: now)]
    }

    private static func yourDay(now: Date) -> JSON {
      let today = DateFormatter()
      today.locale = Locale(identifier: "en_US_POSIX")
      today.dateFormat = "yyyy-MM-dd"
      return ["id": "day:\(today.string(from: now))", "day": today.string(from: now), "verdict": "Shipped the storage reader and cleared every review.",
              "finished": [["kind": "shipped", "text": "Merged Cache manifest lists per snapshot", "key": "owner/repo#36"],
                           ["kind": "unblocked", "text": "Re-reviewed Retry storage reads with jittered backoff", "key": "owner/repo#44"],
                           ["kind": "closed", "text": "Posted 3 comments on Retry catalog commits", "key": "owner/repo#612"]],
              "open": [["kind": "tomorrow", "text": "Add Parquet stats to plugin/storage", "key": NSNull()],
                       ["kind": "tomorrow", "text": "Manifest reads time out", "key": "owner/repo#61"]],
              "worth": NSNull()]
    }

    /// The first decision's conversation with the Assistant, on the answered board.
    static let q1Thread = SampleData.id(901)

    /// The question asked about the first decision, and the Assistant's answer.
    static func threadRead(now: Date) -> (ReadAddress, [String: Any]) {
      let millis = SampleData.ms(now)
      let message = { (id: String, kind: String, text: String) -> [String: Any] in
        ["id": id, "kind": kind, "text": text, "at": millis - 60000, "truncated": false, "navigation": NSNull(), "references": [], "proposal": NSNull(),
         "result": NSNull(), "report": NSNull()]
      }
      return (ReadAddress(macID: SampleData.studio, query: .messages(conversationID: q1Thread, limit: 30)), [
        "version": 1, "generatedAt": millis, "truncated": false,
        "conversation": ["id": q1Thread, "title": "Backfill manifest stats", "updatedAt": millis, "expiresAt": millis + 30 * 86_400_000, "runningReplyID": NSNull()],
        "messages": [message("q1-ask", "USER", "Why only the recent ones?"),
                     message("q1-answer", "REPLY",
                             "Only 4 tables were written this month. The other 14 still carry the stats from their last write, so backfilling them changes nothing; [#61](pr:sample/mobile#61) has the numbers.")],
      ])
    }
  }
#endif
