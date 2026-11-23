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

/// The Assistant Home design's sample cards, running rows, finished lines and picks, as a Mac's Home read: sample data shows the
/// busy morning, and the UI fixtures draw each of the design's boards from it.
enum SampleHome {
  enum Board: String, CaseIterable {
    case busy, quiet, caught, landing, acted, asleep, offline, first, stressA, stressB
  }

  static let studioName = "Studio Mac"
  static let travelName = "Travel MacBook Pro"

  private typealias JSON = [String: Any]

  // MARK: Cards

  private struct Option {
    let label: String
    let done: String
    var undo = false
    var confirm: (String, String)?
    var opens = false

    func json(_ index: Int) -> JSON {
      ["id": "option.\(index)", "label": label, "done": done, "undoable": undo, "opens": opens,
       "confirm": confirm.map { ["question": $0.0, "button": $0.1] } ?? NSNull()]
    }
  }

  private struct Card {
    let kind: String
    let subject: (kind: String, state: String, ref: String)
    var title: String?
    var travel = false
    var timer: TimeInterval?
    var wait: TimeInterval = 0
    let verdict: String
    var command: String?
    var facts: [(icon: String, text: String, tone: String, mono: Bool)] = []
    let options: [Option]
    var context: [String] = []
    var draft: String?

    func json(id: String, now: Date) -> JSON {
      ["id": id, "kind": kind, "taskID": SampleData.id(900 + id.unicodeScalars.reduce(0) { $0 + Int($1.value) } % 90), "since": SampleData.ms(now.addingTimeInterval(-(timer.map { 300 - $0 } ?? wait))),
       "deadline": timer.map { SampleData.ms(now.addingTimeInterval($0)) } ?? NSNull(),
       "subject": SampleHome.subject(subject.kind, subject.state, subject.ref, title: title), "verdict": verdict, "command": command ?? NSNull(),
       "facts": facts.map { ["icon": $0.icon, "text": $0.text, "tone": $0.tone, "mono": $0.mono] },
       "options": options.enumerated().map { $1.json($0) }, "context": context, "draft": draft ?? NSNull(),
       "dismiss": ["review", "reply", "mention", "delivered"].contains(kind)
         ? ["id": "dismiss", "label": "Got it", "done": "Got it", "undoable": true, "opens": false, "confirm": NSNull()]
         : ["id": "dismiss", "label": "Dismiss", "done": "Dismissed", "undoable": true, "opens": false, "confirm": NSNull()]]
    }
  }

  private static func subject(_ kind: String, _ state: String, _ ref: String, title: String? = nil) -> JSON {
    ["kind": kind, "state": state, "ref": ref, "title": title ?? NSNull(), "workspaceID": "app", "number": kind == "task" ? NSNull() : 41 as Any, "taskID": NSNull(),
     "workItemID": NSNull()]
  }

  private static let minute: TimeInterval = 60
  private static let hour: TimeInterval = 3600
  private static let day: TimeInterval = 86400

  private static let cards: [String: Card] = {
    let t41 = "Parallelize manifest reads in storage plugins"
    let t52 = "Read manifests through the new snapshot reader"
    let tomorrow = Option(label: "Keep for tomorrow", done: "Kept for tomorrow", undo: true)
    let a1 = Card(kind: "approval", subject: ("task", "waiting", "Parallelize manifest reads"), timer: 45, verdict: "Claude wants to run the catalog tests before pushing.",
                  command: "./mvnw test -pl :catalog -Dtest=ManifestReaderTest", facts: [("globe", "network access", "warn", false)],
                  options: [Option(label: "Allow once", done: "Allowed once"), Option(label: "Allow for this task", done: "Allowed for this task", undo: true),
                            Option(label: "Deny", done: "Denied")],
                  context: ["The catalog fixture downloads a sample table, so the tests need the network.", "Last run of this command took 2 min 40 s and passed.",
                            "Allowing once keeps the sandbox rule unchanged."])
    let a2 = Card(kind: "approval", subject: ("task", "waiting", "Migrate plugin/storage to the new reader"), timer: 210,
                  verdict: "Claude wants to write to the shared Gradle cache outside the worktree.",
                  facts: [("shield-off", "outside the sandbox", "risk", false), ("folder", "~/.gradle/caches/modules-2", "neutral", true)],
                  options: [Option(label: "Allow once", done: "Allowed once"), Option(label: "Deny", done: "Denied")],
                  context: ["Gradle wants to reuse the shared dependency cache instead of downloading 1.2 GB again.", "Nothing outside the cache folder is touched."])
    let q1 = Card(kind: "question", subject: ("pullRequest", "open", "owner/repo#41"), title: t41, wait: 25 * minute,
                  verdict: "riley asks: keep the retry limit at 3, or use the config default of 5?",
                  options: [Option(label: "Keep 3", done: "Answered: keep 3"), Option(label: "Use the default of 5", done: "Answered: default of 5")],
                  context: ["riley wants it consistent with plugin/cache, which uses 3.", "The default of 5 came from an older client and isn’t used elsewhere."])
    let s1 = Card(kind: "stuck", subject: ("task", "running", "Add Parquet stats to plugin/storage"), wait: 18 * minute,
                  verdict: "No output for 18 minutes; the Gradle daemon looks hung.",
                  options: [Option(label: "Restart the daemon", done: "Restarting the daemon"), Option(label: "Stop the task", done: "Stopped")],
                  context: ["The last step was compiling plugin/storage; CPU has been idle since.", "This happened once last week and a restart fixed it."])
    let forcePush = ("Force-push rewrites 3 commits on plugin/storage. riley has them checked out.", "Force-push")
    let n1 = Card(kind: "needs", subject: ("pullRequest", "open", "owner/repo#41"), title: t41, wait: hour,
                  verdict: "14 commits behind main; it can’t merge until the branch is updated.", facts: [("git-branch", "shared branch plugin/storage", "risk", false)],
                  options: [Option(label: "Merge main into the branch", done: "Merging main"), Option(label: "Rebase and force-push", done: "Force-pushed", confirm: forcePush)],
                  context: ["riley also pushes to plugin/storage, so a rewrite would break their checkout."])
    let f1 = Card(kind: "failed", subject: ("pullRequest", "open", "owner/repo#52"), title: t52, wait: 6 * minute, verdict: "Two integration tests time out on the new reader.",
                  facts: [("circle-x", "2 checks failing", "risk", false), ("file-diff", "+420 −30 · 9 files", "neutral", false)],
                  options: [Option(label: "Ask Claude to fix it", done: "Fix task started"), Option(label: "Rerun failed checks", done: "Rerunning 2 checks")],
                  context: ["Both failures are ManifestReaderIT timeouts after 60 s.", "The same tests passed on your Mac in 41 s."])
    let r1 = Card(kind: "review", subject: ("pullRequest", "open", "owner/repo#47"), title: "Retry storage writes with a shared budget", wait: 2 * day,
                  verdict: "riley asks for your review before Friday; it replaces the per-call retry loop.",
                  facts: [("file-diff", "+212 −18 · 6 files", "neutral", false), ("circle-check", "12/12", "ok", false), ("user-check", "1 approved", "neutral", false)],
                  options: [Option(label: "Start review", done: "Review started"), tomorrow],
                  context: ["Asked by riley, who wrote it.", "You reviewed the first version; this round answers your 3 comments.", "Small and green: about 15 minutes."])
    let rp1 = Card(kind: "reply", subject: ("pullRequest", "open", "owner/repo#41"), title: t41, wait: hour, verdict: "riley asks whether the retry limit should be configurable.",
                   options: [Option(label: "Post reply", done: "Reply posted", undo: true), Option(label: "Resolve the thread", done: "Thread resolved", undo: true), tomorrow],
                   draft: "Yes, I’ll read it from storage.retry.max and keep 3 as the default.")
    let m1 = Card(kind: "mention", subject: ("issue", "open", "owner/repo#61"), title: "Manifest reads time out on large tables", wait: 3 * hour,
                  verdict: "riley asks you to confirm the timeouts come from the reader, not the pool.",
                  options: [Option(label: "Start a task", done: "Task started"), tomorrow],
                  context: ["Mentioned by riley in a comment.", "The stack traces point at ManifestReader.readAll."])
    let d1 = Card(kind: "delivered", subject: ("pullRequest", "draft", "owner/repo#58"), title: "Cache snapshot listings across readers", wait: 12 * minute,
                  verdict: "The draft is ready: checks pass and nothing is left to fix.",
                  facts: [("circle-check", "12/12", "ok", false), ("file-diff", "+180 −42 · 6 files", "neutral", false)],
                  options: [Option(label: "Mark ready for review", done: "Marked ready", undo: true), Option(label: "Ask riley to review", done: "Asked riley", undo: true)],
                  context: ["Parallel manifest reads cut the large-table benchmark from 9.1 s to 3.4 s."])
    let d2 = Card(kind: "delivered", subject: ("pullRequest", "open", "owner/repo#52"), title: t52, wait: 30 * minute, verdict: "Claude’s review found 3 issues; one leaks a file handle.",
                  facts: [("octagon-alert", "1 high", "risk", false), ("triangle-alert", "2 medium", "warn", false)],
                  options: [Option(label: "Post as review comments", done: "Review posted", undo: true), Option(label: "Fix the 3 findings", done: "Fix task started")],
                  context: ["High: the reader leaks a file handle when a manifest is missing."])
    let long = "an-owner-with-a-long-name/repository-with-a-long-name#"
    let longTitle = "Parallelize manifest reads in storage plugins and reuse the cached snapshot listing across every reader in the catalog service"
    let a1L = Card(kind: "approval", subject: ("task", "waiting", "Parallelize manifest reads in storage plugins and reuse snapshot listings"), travel: true, timer: 45,
                   verdict: "Claude wants to run the full integration suite against the staging catalog before pushing.",
                   command: "./gradlew :plugin:storage:integrationTest --tests 'io.example.storage.manifest.*ReaderIT' -Pcatalog.url=https://catalog.staging.example.internal:8443 --info --stacktrace",
                   facts: [("globe", "network: catalog.staging.example.internal", "warn", false), ("clock", "about 12 min", "neutral", false)],
                   options: [Option(label: "Allow this command until the task ends", done: "Allowed for this task"),
                             Option(label: "Allow once, ask again next time", done: "Allowed once"), Option(label: "Deny and run unit tests offline", done: "Denied")],
                   context: a1.context)
    let a2L = Card(kind: "approval", subject: ("task", "waiting", "Migrate plugin/storage to the new manifest reader"), timer: 210,
                   verdict: "Claude wants to delete and rebuild the shared build cache outside the worktree folder.",
                   facts: [("shield-off", "outside the sandbox", "risk", false), ("trash-2", "deletes 1.4 GB", "risk", false),
                           ("folder", "~/Library/Caches/example-build/plugin-storage/manifest-reader/v2/snapshots", "neutral", true)],
                   options: [Option(label: "Deny and use a fresh worktree cache", done: "Denied"),
                             Option(label: "Allow the delete once", done: "Allowed once",
                                    confirm: ("This deletes 1.4 GB in ~/Library/Caches/example-build, shared with 3 other projects.", "Delete and rebuild")),
                             Option(label: "Pause the task until I’m back", done: "Paused", undo: true)],
                   context: a2.context)
    let q1L = Card(kind: "question", subject: ("pullRequest", "open", "\(long)12345"), title: longTitle, travel: true, wait: 2 * day,
                   verdict: "Should the reader keep retrying on 503s from storage, or fail fast and report it upstream?",
                   facts: [("git-branch", "targets release/2026.11", "warn", false)],
                   options: [Option(label: "Retry with backoff, 3 times total", done: "Answered: retry 3 times"),
                             Option(label: "Fail fast and report upstream", done: "Answered: fail fast"), Option(label: "Make it a setting, default retry", done: "Answered: setting")],
                   context: q1.context)
    let n1L = Card(kind: "needs", subject: ("pullRequest", "open", "\(long)12346"), title: longTitle, wait: 5 * hour, verdict: n1.verdict,
                   facts: [("git-branch", "shared branch plugin/storage-manifest-reader", "risk", false), ("circle-x", "1 check failing", "risk", false),
                           ("git-commit-horizontal", "3 pushed commits", "neutral", false)],
                   options: [Option(label: "Merge main into the branch", done: "Merging main"), Option(label: "Rebase and force-push", done: "Force-pushed", confirm: forcePush), tomorrow],
                   context: n1.context)
    let f1L = Card(kind: "failed", subject: ("pullRequest", "open", "\(long)12347"),
                   title: "Read manifests through the new snapshot reader and drop the legacy listing path from every storage plugin", travel: true, wait: 6 * minute,
                   verdict: "ManifestReaderIT times out, and lint rejects two new public methods.",
                   facts: [("circle-x", "3 checks failing", "risk", false), ("git-branch", "pushes to release/2026.11", "risk", false),
                           ("file-diff", "+1,420 −386 · 38 files", "neutral", false)],
                   options: [Option(label: "Ask Claude to fix both failures", done: "Fix task started"), Option(label: "Rerun the timed-out job only", done: "Rerunning 1 check"), tomorrow],
                   context: f1.context)
    let s1L = Card(kind: "stuck", subject: ("task", "running", "Add Parquet column statistics to plugin/storage manifest writer"), travel: true, wait: 47 * minute,
                   verdict: "No output for 47 minutes; a test is waiting on a port another process holds.", facts: [("plug", "port 8443 held by another process", "warn", false)],
                   options: [Option(label: "Stop the other process and continue", done: "Stopped the process"), Option(label: "Restart from the last step", done: "Restarting"),
                             Option(label: "Stop the task", done: "Stopped")],
                   context: s1.context)
    let r1L = Card(kind: "review", subject: ("pullRequest", "open", "\(long)12350"),
                   title: "Retry storage writes with a shared budget and move the per-call retry loop into the storage client", wait: 4 * day,
                   verdict: "riley asks for your review before Friday’s release branch is cut.",
                   facts: [("circle-x", "1 check failing", "risk", false), ("git-pull-request-closed", "changes requested", "warn", false),
                           ("file-diff", "+4,210 −3,980 · 41 files", "neutral", false)],
                   options: [Option(label: "Start review", done: "Review started"), Option(label: "Ask riley to split it in two", done: "Asked riley to split"), tomorrow],
                   context: r1.context)
    // A re-review: the design badges it "Re-review", which the Mac can't send yet without breaking older phones; it reads "Review requested".
    let rr1L = Card(kind: "review", subject: ("pullRequest", "open", "\(long)12352"),
                    title: "Retry storage reads with jittered backoff and a per-table budget configured from the catalog", travel: true, wait: 12 * day,
                    verdict: "riley answered all 14 of your comments and asks for another look.",
                    facts: [("git-commit-horizontal", "9 commits since your review", "neutral", false), ("circle-check", "24/24", "ok", false),
                            ("user-check", "2 approved", "neutral", false)],
                    options: [Option(label: "Re-review the new commits", done: "Re-review started"),
                              Option(label: "Approve without re-reading", done: "Approved", confirm: ("Approves #12352 without reading 9 new commits.", "Approve")), tomorrow],
                    context: ["Asked by riley, who wrote it.", "Your 14 comments are all marked resolved."])
    let rp1L = Card(kind: "reply", subject: ("pullRequest", "open", "\(long)12345"), title: longTitle, travel: true, wait: hour,
                    verdict: "riley asks whether retries should be set per table or for the whole plugin.", options: rp1.options,
                    draft: "Per plugin for now. I’ll read it from storage.retry.max with 3 as the default, and open a follow-up issue for per-table overrides if the catalog team needs them. Does that work for the release?")
    let m1L = Card(kind: "mention", subject: ("issue", "open", "\(long)12399"),
                   title: "Manifest reads time out on very large partitioned tables after the snapshot migration finished overnight", wait: 6 * hour,
                   verdict: "riley asks you to confirm the overnight timeouts come from the reader, not the pool.", options: m1.options, context: m1.context)
    let d1L = Card(kind: "delivered", subject: ("pullRequest", "draft", "\(long)12358"), title: longTitle, travel: true, wait: 12 * minute,
                   verdict: "The draft is ready: checks pass and the large-table benchmark is 2.7× faster.",
                   facts: [("circle-check", "24/24", "ok", false), ("file-diff", "+1,180 −642 · 27 files", "neutral", false), ("gauge", "9.1 s → 3.4 s", "neutral", false)],
                   options: [Option(label: "Mark ready and ask riley to review", done: "Marked ready · asked riley", undo: true),
                             Option(label: "Split the benchmark into its own PR", done: "Split task started"),
                             Option(label: "Keep as draft until tomorrow", done: "Kept as draft", undo: true)],
                   context: d1.context)
    return ["a1": a1, "a2": a2, "q1": q1, "s1": s1, "n1": n1, "f1": f1, "r1": r1, "rp1": rp1, "m1": m1, "d1": d1, "d2": d2,
            "a1L": a1L, "a2L": a2L, "q1L": q1L, "n1L": n1L, "f1L": f1L, "s1L": s1L, "r1L": r1L, "rr1L": rr1L, "rp1L": rp1L, "m1L": m1L, "d1L": d1L]
  }()

  /// The catalog's eleven kinds, in the design's order, with its labels.
  static let catalog: [(id: String, label: String)] = [("a1", "Approval"), ("a2", "Approval · outside sandbox"), ("q1", "Question"), ("n1", "Needs you · confirm inline"),
                                                       ("f1", "Failed"), ("s1", "Looks stuck"), ("r1", "Ask · review requested"), ("rp1", "Ask · reply with draft · no context"),
                                                       ("m1", "Ask · mention"), ("d1", "Result · delivered"), ("d2", "Result · findings")]

  static func cardID(_ key: String) -> String {
    "sample:\(key)"
  }

  /// One sample card as the Mac sends it.
  static func card(_ key: String, now: Date) -> HomeCard? {
    guard let card = cards[key], let data = try? JSONSerialization.data(withJSONObject: card.json(id: cardID(key), now: now)) else { return nil }
    return try? JSONDecoder().decode(HomeCard.self, from: data)
  }

  // MARK: Rows

  private static let rows: [String: (title: String, step: String, elapsed: TimeInterval, stuck: Bool, travel: Bool)] = [
    "r1": ("Add retry budget to plugin/storage", "Editing StorageClient.java", 8 * minute, false, false),
    "r2": ("Review owner/repo#52", "Reading 14 changed files", 3 * minute, false, false),
    "r3": ("Fix flaky ManifestCacheTest", "Running tests · 2 of 6", 21 * minute, false, false),
    "st": ("Rebuild search index for plugin/catalog", "No output for 22 min", 54 * minute, true, false),
    "r1L": ("Parallelize manifest reads in storage plugins and reuse the cached snapshot listing",
            "Running ./gradlew :plugin:storage:integrationTest --tests ManifestReaderIT", 102 * minute, false, true),
    "stL": ("Rebuild the search index for plugin/catalog after the schema migration", "No output for 47 min · waiting on port 8443", 125 * minute, true, false),
  ]

  private static func row(_ key: String, now: Date) -> JSON {
    let row = rows[key]!
    return ["id": "row:\(key)", "taskID": SampleData.id(800 + Array(rows.keys).sorted().firstIndex(of: key)!), "title": row.title, "step": row.step,
            "startedAt": SampleData.ms(now.addingTimeInterval(-row.elapsed)),
            "stuck": row.stuck ? ["since": SampleData.ms(now.addingTimeInterval(-22 * minute)),
                                  "action": ["id": "restart", "label": "Restart", "done": "Restarting…", "confirm": NSNull(), "undoable": false, "opens": false]] as JSON
              : NSNull()]
  }

  // MARK: Boards

  private struct Pick {
    let kind: String
    var subject: (String, String)?
    let title: String
    let why: String
    var upNext = false
  }

  private static let busyPicks = [
    Pick(kind: "Issue", subject: ("issue", "open"), title: "Manifest reads time out on large tables", why: "reported twice this week"),
    Pick(kind: "PR", subject: ("pullRequest", "open"), title: "Add retry budget to the storage client", why: "waiting on your reply 2d"),
    Pick(kind: "Task", subject: ("task", "done"), title: "Remove the old reader flag", why: "unblocked by #36"),
    Pick(kind: "", title: "Open a PR for “Parallelize manifest reads”", why: "the task finished", upNext: true),
  ]

  private static func pick(_ pick: Pick, _ index: Int) -> JSON {
    ["id": "pick:\(index)", "kind": pick.kind, "subject": pick.subject.map { subject($0.0, $0.1, pick.title) } ?? NSNull(), "title": pick.title, "why": pick.why,
     "upNext": pick.upNext]
  }

  private static func focus(kind: String, subject: (String, String, String), wait: TimeInterval, title: String, why: String, button: String, icon: String, now: Date) -> JSON {
    ["id": "focus", "kind": kind, "subject": SampleHome.subject(subject.0, subject.1, subject.2), "since": SampleData.ms(now.addingTimeInterval(-wait)), "title": title, "why": why,
     "icon": icon, "button": ["id": "start", "label": button, "done": "\(button) started", "confirm": NSNull(), "undoable": false, "opens": false]]
  }

  private static func line(_ kind: String, _ text: String, _ fact: String?) -> JSON {
    ["kind": kind, "text": text, "fact": fact ?? NSNull(), "subject": NSNull()]
  }

  /// A board's Home read for one Mac: the cards and rows that are that Mac's, the rest on the first Mac.
  static func home(_ board: Board, travel: Bool, now: Date) -> [String: Any] {
    let busyStatus = (done: 1, total: 5, doneToday: 2, summary: "Storage reader work is close: one review left, then the manifest change can ship.")
    let reReview = focus(kind: "Re-review", subject: ("pullRequest", "open", "owner/repo#44"), wait: 2 * day, title: "Retry storage reads with jittered backoff",
                         why: "riley pushed fixes for your 3 comments", button: "Re-review", icon: "eye", now: now)
    let shippedLine = [line("shipped", "Merged owner/repo#36 · Cache manifest lists per snapshot", "11 days, 3 review rounds")]
    var status = busyStatus
    var cardKeys: [String] = []
    var rowKeys: [String] = []
    var lines: [JSON] = []
    var focusValue: JSON?
    var picks = busyPicks
    var recap: JSON?
    switch board {
    case .busy, .landing, .acted, .asleep:
      cardKeys = ["a1", "a2", "q1", "s1", "d1"]
      rowKeys = ["r1", "r2", "r3"]
      lines = shippedLine
      focusValue = reReview
    case .quiet:
      status = (4, 5, 4, "The storage reader shipped and #61 is unblocked. One task is still running.")
      rowKeys = ["r1"]
      lines = [line("shipped", "Merged owner/repo#58 · Parallelize manifest reads", "6 days, 2 review rounds"),
               line("unblocked", "owner/repo#61 can move: #36 is merged", "waited 9 days"),
               line("learned", "Manifest reads are I/O bound, not CPU bound", "from 3 benchmark runs"),
               line("closed", "Closed owner/repo#29 as a duplicate of #61", "no work lost"), line("fyi", "riley thanked you on owner/repo#58", nil)]
      focusValue = focus(kind: "Start", subject: ("issue", "open", "owner/repo#61"), wait: 3 * day, title: "Manifest reads time out on large tables",
                         why: "unblocked by #36; reported twice this week", button: "Start task", icon: "play", now: now)
      picks = [Pick(kind: "", title: "Ask riley to review owner/repo#47", why: "after your re-review of #44", upNext: true)]
    case .caught:
      status = (5, 5, 0, "Shipped the storage reader and cleared every review.")
      lines = [line("fyi", "riley thanked you on owner/repo#58", nil)]
      picks = []
      recap = ["id": "recap", "title": "Today", "at": SampleData.ms(SampleData.at(17, 40, now: now)),
               "lines": [["kind": "shipped", "text": "Shipped #58 and #36 in plugin/storage"], ["kind": "reviewed", "text": "Reviewed 3 PRs; 6 threads resolved"],
                         ["kind": "unblocked", "text": "Unblocked #61"], ["kind": "learned", "text": "Manifest reads are I/O bound, not CPU bound"]],
               "button": ["id": "tomorrow", "label": "Carry #61 to tomorrow", "done": "Carried to tomorrow", "confirm": NSNull(), "undoable": true, "opens": false]]
    case .offline:
      cardKeys = ["a2", "q1", "d1"]
      rowKeys = ["r1", "st"]
      lines = shippedLine
      focusValue = reReview
      picks = Array(busyPicks.prefix(2))
    case .first:
      status = (0, 0, 0, "")
      picks = []
    case .stressA:
      cardKeys = ["a1L", "a2L", "q1L", "n1L", "f1L", "s1L"]
      picks = []
      status = (0, 0, 0, "")
    case .stressB:
      cardKeys = ["r1L", "rr1L", "rp1L", "m1L", "d1L"]
      rowKeys = ["r1L", "stL"]
      lines = [line("shipped", "Merged owner/repository-with-a-long-name#12301 · Parallelize manifest reads in storage plugins and reuse snapshot listings",
                    "23 days, 7 review rounds, 2 reverts"),
               line("fyi", "riley mentioned you on owner/repository-with-a-long-name#12290 while thanking the catalog team", nil)]
      focusValue = focus(kind: "Re-review", subject: ("pullRequest", "open", "owner/repository-with-a-long-name#12345"), wait: 12 * day,
                         title: "Parallelize manifest reads in storage plugins and reuse the cached snapshot listing across all readers",
                         why: "riley pushed 9 commits answering all 14 of your comments from last week", button: "Re-review", icon: "eye", now: now)
      picks = [Pick(kind: "Issue", subject: ("issue", "open"), title: "Manifest reads time out on very large partitioned tables after the snapshot migration",
                    why: "reported 4 times this week by different teams"),
               Pick(kind: "", title: "Open a PR for “Add Parquet column statistics to the manifest writer”", why: "the task finished with all tests passing", upNext: true)]
      status = (0, 0, 0, "")
    }
    let mine = { (key: String) in (cards[key]?.travel ?? false) == travel }
    let rowMine = { (key: String) in (rows[key]?.travel ?? false) == travel }
    let first = !travel
    return ["version": 1, "generatedAt": SampleData.ms(now), "day": SampleData.day(now), "summary": first && !status.summary.isEmpty ? status.summary : NSNull(),
            "picksDone": first ? status.done : 0, "picksTotal": first ? status.total : 0, "doneToday": first ? status.doneToday : 0,
            "cards": cardKeys.filter(mine).compactMap { cards[$0]?.json(id: cardID($0), now: now) }, "rows": rowKeys.filter(rowMine).map { row($0, now: now) },
            "recap": first ? recap ?? NSNull() : NSNull(), "lines": first ? lines : [], "focus": first ? focusValue ?? NSNull() : NSNull(),
            "picks": first ? picks.enumerated().map { pick($1, $0) } : []]
  }

  /// The answers a board shows as already given, by card key, and the card a notification opened.
  static func phases(_ board: Board, at time: Date) -> (phases: [String: CardPhase], highlighted: String?, expanded: Bool) {
    switch board {
    case .landing: ([:], "a1", false)
    case .acted: (["a1": .sent(option: "option.0", at: time), "q1": .sending(option: "option.0"), "s1": .failed(option: "option.0", message: nil),
                   "d1": .sent(option: "option.0", at: time)], nil, true)
    case .asleep: (["a1": .queued(option: "option.0")], nil, false)
    case .offline: (["a2": .queued(option: "option.0")], nil, false)
    case .stressA, .stressB: ([:], nil, true)
    default: ([:], nil, false)
    }
  }
}
