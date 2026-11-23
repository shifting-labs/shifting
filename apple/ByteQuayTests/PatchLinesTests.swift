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
@testable import ByteQuay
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

  /// A thread sits on its side's line: the new file's for RIGHT, a removed line for LEFT; one whose line is gone sits apart.
  @Test func reviewThreadsSitOnTheirLine() {
    let lines = PatchView.lines("@@ -12,2 +12,2 @@\n keep\n-old\n+new")
    func thread(_ line: Int?, _ side: String?) -> ReadPRThread {
      ReadPRThread(path: "a.swift", line: line, side: side, resolved: false, outdated: line == nil, comments: [], truncated: false)
    }
    let placed = PatchView.place([thread(13, "RIGHT"), thread(13, "LEFT"), thread(12, nil), thread(nil, "RIGHT"), thread(99, "RIGHT")], in: lines)
    #expect(placed.byLine[3]?.count == 1 && placed.byLine[2]?.count == 1 && placed.byLine[1]?.count == 1)
    #expect(placed.elsewhere.count == 2)
  }

  /// Above a review comment, GitHub shows the last 4 lines of its hunk, numbered as in the file.
  @Test func aReviewCommentShowsItsHunksLastLines() {
    let lines = PatchView.tail("@@ -12,4 +12,5 @@\n one\n-two\n+three\n+four\n five")
    #expect(lines.map(\.text) == ["two", "three", "four", "five"] && lines.map(\.number) == [13, 13, 14, 15])
  }

  /// A comment's place is its file name and line; a folder goes in front only when another file has the same name.
  @Test @MainActor func aCommentsPlaceIsItsFileNameAndLine() {
    let paths = ["plugin/storage/src/StorageClient.java", "plugin/cache/src/Cache.java", "plugin/cache/test/StorageClient.java"]
    #expect(PullRequestScreen.place("plugin/cache/src/Cache.java", line: 143, among: paths) == "Cache.java:143")
    #expect(PullRequestScreen.place("plugin/storage/src/StorageClient.java", line: 1078, among: paths) == "src/StorageClient.java:1078")
    #expect(PullRequestScreen.place("README.md", line: nil, among: paths) == "README.md")
  }
}

@MainActor
struct MergeBlockedTests {
  /// GitHub's merge state with its review decision, or GitLab's merge status, reads as one reason; a clean branch has none.
  @Test func mergeStatesReadAsOneReason() {
    let blocked = { (state: String?, decision: String?, counts: CheckCounts?) in
      PullRequestScreen.blocked(HostingPullRequestFacts(mergeState: state, reviewDecision: decision), counts: counts)
    }
    #expect(blocked("blocked", "REVIEW_REQUIRED", nil) == "A review is required")
    #expect(blocked("blocked", nil, CheckCounts(passed: 3, failed: 1, pending: 0)) == "Some checks failed")
    #expect(blocked("dirty", nil, nil) == "This branch has conflicts")
    #expect(blocked("not_approved", nil, nil) == "Approval is required")
    #expect(blocked("clean", nil, nil) == nil && blocked(nil, nil, nil) == nil)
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
