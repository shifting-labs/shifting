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
import Foundation
import Testing

@MainActor
struct PullRequestConversationTests {
  private func event(_ id: Int64, _ kind: String, review: String? = nil, subject: String? = nil, path: String? = nil) -> ReadPREvent {
    ReadPREvent(id: id, event: kind, actor: "riley", at: id * 60000, body: kind == "commented" && review == nil ? "Looks good." : "",
                thread: path.map { ReadPRThread(path: $0, line: 3, side: "RIGHT", resolved: false, outdated: false, comments: [], truncated: false) },
                truncated: false, subject: subject, review: review)
  }

  /// A review's line comments follow it as their own entries, and only once; events 32 points apart, sections 8 from the rail's
  /// lines, back-to-back line comments touching.
  @Test func reviewsHeadTheirLineCommentsAndRowsKeepTheDrawnSpacing() {
    let events = [event(1, "committed"), event(2, "changes_requested", review: "r", subject: "r"), event(3, "review_comment", review: "r", path: "a.ts"),
                  event(4, "review_comment", review: "r", path: "b.ts"), event(5, "commented"), event(6, "merged")]
    let rows = PullRequestTimeline.rows(events)
    #expect(rows.map(\.id) == [1, 2, 3, 4, 5, 6])
    #expect(rows.map(\.isLine) == [true, true, false, false, false, true] && rows.map(\.isThread) == [false, false, true, true, false, false])
    #expect(PullRequestTimeline.top(rows[1], after: rows[0]) == 2 && PullRequestTimeline.bottom(rows[1], before: rows[2]) == 2)
    #expect(PullRequestTimeline.bottom(rows[2], before: rows[3]) == 0 && PullRequestTimeline.top(rows[3], after: rows[2]) == 0)
    #expect(PullRequestTimeline.top(rows[4], after: rows[3]) == 10 && PullRequestTimeline.top(rows[5], after: rows[4]) == 10)
  }

  /// A finding shows the last 4 lines of its file's diff down to its line; without the diff, its one line of code.
  @Test func aFindingShowsTheLastFourLinesDownToItsLine() {
    let patch = "@@ -10,4 +10,6 @@\n keep\n-old\n+new one\n+new two\n+new three\n tail"
    let finding = { (code: String?) in
      ReadPRFinding(id: "f", title: "Title", body: "Body", severity: "high", state: "OPEN", validatedHead: String(repeating: "c", count: 40), outdated: false,
                    path: "a.ts", side: "RIGHT", startLine: 12, endLine: 12, truncated: false, code: code)
    }
    let lines = PrivateReviewCard.hunk(finding(nil), patch: patch)
    #expect(lines.map(\.text) == ["keep", "old", "new one", "new two"] && lines.last?.number == 12)
    #expect(PrivateReviewCard.hunk(finding("let x = 1"), patch: nil) == [PatchView.Line(kind: .added, number: 12, text: "let x = 1")])
    #expect(PrivateReviewCard.hunk(finding(nil), patch: nil).isEmpty)
    // Removed lines count the old file's lines, so another hunk's removed line can carry a small number; only the finding's own
    // hunk, up to its line, shows.
    let twoHunks = "@@ -1,2 +1,3 @@\n a\n+b\n c\n@@ -2,2 +30,1 @@\n-gone\n kept"
    let early = ReadPRFinding(id: "f", title: "Title", body: "Body", severity: "low", state: "OPEN", validatedHead: String(repeating: "c", count: 40),
                              outdated: false, path: "a.ts", side: "RIGHT", startLine: 2, endLine: 2, truncated: false)
    #expect(PrivateReviewCard.hunk(early, patch: twoHunks).map(\.text) == ["a", "b"])
  }

  /// A description that starts with its own "Description" heading drops it, since the page already heads the section.
  @Test func aDescriptionDropsItsOwnDescriptionHeading() {
    #expect(PullRequestScreen.withoutHeading("## Description\n\nReads the manifests in parallel.") == "Reads the manifests in parallel.")
    #expect(PullRequestScreen.withoutHeading("# description:\nText") == "Text")
    #expect(PullRequestScreen.withoutHeading("## Summary\nText") == "## Summary\nText")
    #expect(PullRequestScreen.withoutHeading("Description of the change") == "Description of the change")
  }

  /// The timeline starts with the pull request being opened, a line on the rail.
  @Test func theTimelineStartsWithTheOpenedLine() {
    let opened = ReadPREvent(id: -2, event: "opened", actor: "riley", at: 0, body: "", thread: nil, truncated: false)
    let rows = PullRequestTimeline.rows([opened, event(1, "commented")])
    #expect(rows.map(\.id) == [-2, 1] && rows.first?.isLine == true)
  }

  /// The card lists open findings and posted ones, which the Mac resolves once sent; a finding's place in your review comes from the
  /// Mac's draft.
  @Test func theCardListsOpenAndPostedFindingsWithTheirDraftState() {
    let finding = { (id: String, state: String, draft: String?) in
      ReadPRFinding(id: id, title: "Title", body: "Body", severity: "low", state: state, validatedHead: String(repeating: "c", count: 40), outdated: false,
                    path: "a.ts", side: "RIGHT", startLine: 3, endLine: 3, truncated: false, revision: 1, version: 1, draft: draft)
    }
    let findings = [finding("open", "OPEN", "included"), finding("posted", "RESOLVED", "posted"), finding("dismissed", "RESOLVED", nil),
                    finding("withdrawn", "WITHDRAWN", nil)]
    let review = ReadPRReview(version: 1, generatedAt: 1000, workspaceID: "workspace", hostingAccountID: 1, hostingRepositoryID: 1, number: 41,
                              expectedHead: String(repeating: "c", count: 40), validatedAt: 1000, stale: false, page: 1, pageSize: 20, review: nil,
                              findings: findings, hasNext: false, truncated: false)
    #expect(review.listed.map(\.id) == ["open", "posted"])
    #expect(FindingState.of(findings[0], readAt: 1000, entries: []) == FindingState(inReview: true))
    #expect(FindingState.of(findings[1], readAt: 1000, entries: []) == FindingState(posted: true))
  }
}
