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
@testable import Shifting
import Testing

struct PatchLinesTests {
  @Test func numbersEachLineFromItsHunkAndSkipsNoNewlineMarkers() {
    let lines = PatchView.lines("""
    @@ -12,3 +12,4 @@ func rates()
     keep
    -old
    +new
    +added
    \\ No newline at end of file
    @@ -40,1 +41,1 @@
    -gone
    """)
    #expect(lines.map(\.kind) == [.hunk, .context, .removed, .added, .added, .hunk, .removed])
    #expect(lines.map(\.number) == [nil, 12, 13, 13, 14, nil, 40])
    #expect(lines[1].text == "keep" && lines[3].text == "new")
  }

  /// A thread sits on its side's line: the new file's for RIGHT, a removed line for LEFT; one whose line is gone sits apart. A
  /// finding opens on its own side too, as both can have its number; a line the diff doesn't show opens nowhere else.
  @Test func reviewThreadsSitOnTheirLine() {
    let lines = PatchView.lines("@@ -12,2 +12,2 @@\n keep\n-old\n+new")
    func thread(_ line: Int?, _ side: String?) -> ReadPRThread {
      ReadPRThread(path: "a.swift", line: line, side: side, resolved: false, outdated: line == nil, comments: [], truncated: false)
    }
    let placed = PatchView.place([thread(13, "RIGHT"), thread(13, "LEFT"), thread(12, nil), thread(nil, "RIGHT"), thread(99, "RIGHT")], in: lines)
    #expect(placed.byLine[3]?.count == 1 && placed.byLine[2]?.count == 1 && placed.byLine[1]?.count == 1)
    #expect(placed.elsewhere.count == 2)
    #expect(PatchView.index(of: 13, side: "LEFT", in: lines, threads: [3]) == 2)
    #expect(PatchView.index(of: 13, side: "RIGHT", in: lines, threads: [2]) == 3)
    #expect(PatchView.index(of: 12, side: "LEFT", in: lines, threads: []) == nil)
    // A review comment's line opens where its thread is, else in the new file.
    #expect(PatchView.index(of: 13, side: nil, in: lines, threads: [2]) == 2)
    #expect(PatchView.index(of: 13, side: nil, in: lines, threads: []) == 3)
  }

  /// Above a review comment, GitHub shows the last 4 lines of its hunk, numbered as in the file.
  @Test func aReviewCommentShowsItsHunksLastLines() {
    let lines = PatchView.tail("@@ -12,4 +12,5 @@\n one\n-two\n+three\n+four\n five")
    #expect(lines.map(\.text) == ["two", "three", "four", "five"] && lines.map(\.number) == [13, 13, 14, 15])
  }

  /// A comment's place is its file name and line; a folder goes in front only when another file has the same name. A finding opens
  /// by its whole path, and only in the version it was checked against: in one pushed since, its lines may have moved, so Files stays.
  @Test @MainActor func aCommentsPlaceIsItsFileNameAndLine() {
    let paths = ["plugin/storage/src/StorageClient.java", "plugin/cache/src/Cache.java", "plugin/cache/test/StorageClient.java"]
    #expect(PullRequestScreen.place("plugin/cache/src/Cache.java", line: 143, among: paths) == "Cache.java:143")
    #expect(PullRequestScreen.place("plugin/storage/src/StorageClient.java", line: 1078, among: paths) == "src/StorageClient.java:1078")
    #expect(PullRequestScreen.place("README.md", line: nil, among: paths) == "README.md")
    let pull = PRDetailFixture().request()
    let (reviewed, pushed) = (String(repeating: "a", count: 40), String(repeating: "b", count: 40))
    let files = [("plugin/catalog/commit.py", 24), ("plugin/storage/commit.py", 126)].map {
      ReadPRFile(path: $0.0, status: "modified", additions: $0.1, deletions: 1, patchAvailable: true)
    }
    for (file, side) in zip(files, ["LEFT", "RIGHT"]) {
      let finding = HomeFinding.Anchor(path: file.path, side: side, line: 212, head: reviewed)
      #expect(PatchRoute(finding, in: pull, at: reviewed, files: files)
        == PatchRoute(pullRequest: pull, head: reviewed, path: file.path, additions: file.additions, deletions: 1, line: 212, side: side))
      #expect(PatchRoute(finding, in: pull, at: pushed, files: files) == nil)
      // The files may not be read yet; the place doesn't need them.
      #expect(PatchRoute(finding, in: pull, at: reviewed, files: [])?.path == file.path)
    }
  }
}

@MainActor
struct MergeBlockedTests {
  /// GitHub's merge state with its review decision, or GitLab's merge status, reads as one reason; a clean branch has none.
  /// Merge waits only on a merge already set off; approving here doesn't count.
  @Test func mergeStatesReadAsOneReason() {
    let blocked = { (state: String?, decision: String?, counts: CheckCounts?) in
      PullRequestScreen.blocked(HostingPullRequestFacts(mergeState: state, reviewDecision: decision), counts: counts)
    }
    #expect(blocked("blocked", "REVIEW_REQUIRED", nil) == "A review is required")
    #expect(blocked("blocked", nil, CheckCounts(passed: 3, failed: 1, pending: 0)) == "Some checks failed")
    #expect(blocked("dirty", nil, nil) == "This branch has conflicts")
    #expect(blocked("not_approved", nil, nil) == "Approval is required")
    #expect(blocked("clean", nil, nil) == nil && blocked(nil, nil, nil) == nil)

    let clean = HostingPullRequestFacts(mergeState: "clean", reviewDecision: "APPROVED")
    #expect(!PullRequestScreen.mergeWaiting(.reviewed(.approve), facts: clean))
    #expect(!PullRequestScreen.mergeWaiting(nil, facts: nil))
    #expect(PullRequestScreen.mergeWaiting(.mergeQueued, facts: clean) && PullRequestScreen.mergeWaiting(.autoMergeEnabled, facts: clean))
    #expect(PullRequestScreen.mergeWaiting(.reviewed(.approve), facts: HostingPullRequestFacts(mergePending: true)))
  }
}

@MainActor
struct LinkedTasksTests {
  /// The Developer is the task that opened the pull request, the Reviewer its review; open findings count, with "+" past a page.
  @Test func developerReviewerAndOpenFindings() throws {
    let pull = try #require(SampleData.pullRequests(now: .now).first { $0.number == 142 })
    let task = { (id: String, kind: TaskKind) in
      TaskSummary(id: id, macID: pull.macID, title: id, repository: pull.repository, agent: "Codex", status: .running, currentRequest: "", latestResult: nil,
                  updatedAt: .now, elapsedSeconds: 0, workspaceID: pull.workspaceID, pullRequestNumber: 142, kind: kind)
    }
    let finding = { (state: String) in
      ReadPRFinding(id: "finding-\(state)", title: "A finding", body: "", severity: nil, state: state, validatedHead: pull.headSHA, outdated: false, path: nil,
                    side: nil, startLine: nil, endLine: nil, truncated: false)
    }
    let review = ReadPRReview(version: 1, generatedAt: 1, workspaceID: pull.workspaceID, hostingAccountID: 1, hostingRepositoryID: 1, number: 142,
                              expectedHead: pull.headSHA, validatedAt: 1, stale: false, page: 1, pageSize: 20,
                              review: ReadPRReviewSummary(id: "review", state: "OPEN", taskID: "reviewer", updatedAt: 1, observedHead: nil, active: false, runState: nil),
                              findings: [finding("OPEN"), finding("RESOLVED"), finding("OPEN")], hasNext: true, truncated: false)
    let linked = LinkedTasks(pull, tasks: [task("reviewer", .review), task("developer", .task)], review: review)
    #expect(linked.developer?.id == "developer" && linked.reviewer?.id == "reviewer")
    #expect(linked.findings == 2 && linked.moreFindings && !linked.reviewing)
    #expect(LinkedTasks(pull, tasks: [], review: nil).isEmpty)
  }
}
