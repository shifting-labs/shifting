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
package io.github.shiftinglabs.shifting.app.brief;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskRequests;
import io.github.shiftinglabs.shifting.app.review.ReviewCodeService;
import io.github.shiftinglabs.shifting.core.domain.DiffCommit;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.review.LocalRun;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;

class TestBriefFacts
{
    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");
    private static final String HEAD = "3f2a91c0aa".repeat(4);
    private static final String BASE = "0a1b2c3d4e".repeat(4);
    private static final DiffFile FILE = new DiffFile("src/upload/Uploader.java", "modified", 40, 2, "@@ -30,2 +30,40 @@\n+retry();");
    private static final AgentTask TASK = created(TaskId.random(), Optional.of("ws1"), true, "Retry failed uploads", new AgentLaneId("claude"),
            new RepositoryIdentity("owner", "repo"), Path.of("/tmp/brief-task"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW.minusSeconds(2 * 86_400));

    @Test
    void tellsTheWriterThePullRequestItsRulesWhatHappenedAndItsPatches()
    {
        PrTimelineComment reply = new PrTimelineComment(2L, "alice", null, false, NOW, "Reusing it would pull in the sync client.", null, null, null, ImmutableList.of());
        List<PullRequestDetail.ActivityItem> activity = ImmutableList.of(
                new PullRequestDetail.ActivityItem("alice", "committed", NOW.minusSeconds(4 * 86_400), null, null,
                        PrTimelinePayload.builder().commitSha("3f2a91c0aa").commitMessage("Retry failed uploads\n\nWith backoff.").build()),
                new PullRequestDetail.ActivityItem("bob", "reviewed", NOW.minusSeconds(2 * 86_400), "Looks right to me.", null,
                        PrTimelinePayload.builder().state("APPROVED").build()),
                new PullRequestDetail.ActivityItem("carol", "review_thread", NOW.minusSeconds(86_400), "Why not reuse the sync retry?", null,
                        PrTimelinePayload.builder().path("src/upload/Uploader.java").line(41).comments(ImmutableList.of(reply)).build()),
                new PullRequestDetail.ActivityItem("bob", "labeled", NOW, null, null, PrTimelinePayload.builder().label("storage").build()));
        String prompt = BriefFacts.prompt(Optional.of(detail(activity)), Optional.empty(), ImmutableList.of(FILE), ImmutableList.of(), Optional.of(ImmutableList.of()),
                ImmutableList.of("No copied code", "Changes under storage/ need a maintainer"), NOW, ZoneOffset.UTC);

        assertThat(prompt).contains(
                "Today is Nov 29, 2026.",
                "Pull request owner/repo#128: Retry failed uploads with backoff",
                "State: open, draft. By alice, opened Nov 25, 2026, last updated Nov 29, 2026.",
                "Branches: main <- retry-uploads at 3f2a91c.",
                "Size: +40 -2 in 1 files.",
                "Checks overall: passing. Approvals: 1.",
                "Reviewers: bob (approved)",
                "1. No copied code\n2. Changes under storage/ need a maintainer\n",
                "Description:\nUploads fail on the first timeout.",
                "- Nov 25, 2026: alice committed 3f2a91c: Retry failed uploads\n",
                "- Nov 27, 2026: bob reviewed (approved): Looks right to me.\n",
                "- Nov 28, 2026: carol started a review thread on src/upload/Uploader.java:41, still open: Why not reuse the sync retry?\n"
                        + "    alice: Reusing it would pull in the sync client.\n",
                "- Nov 29, 2026: bob labeled storage\n",
                "Shifting's own agent review of this work, which only the user has seen:\nIt finished with no open findings.\n",
                "--- src/upload/Uploader.java (modified, +40 -2)\n@@ -30,2 +30,40 @@\n+retry();\n");
    }

    @Test
    void saysWhatItLeavesOutAndThatNoRuleMeansNoVerdict()
    {
        List<DiffFile> files = Stream.concat(Stream.of(new DiffFile("image.png", "added", 0, 0, null)),
                IntStream.range(0, 14).mapToObj(index -> new DiffFile("big/File" + index + ".java", "modified", 900, 0, "+".repeat(20_000)))).collect(toImmutableList());
        List<PullRequestDetail.ActivityItem> many = IntStream.range(0, 130)
                .mapToObj(index -> new PullRequestDetail.ActivityItem("bob", "commented", NOW, "comment " + index, null, null)).collect(toImmutableList());

        String prompt = BriefFacts.prompt(Optional.of(detail(many)), Optional.empty(), files, ImmutableList.of("three files could not be read"), Optional.empty(),
                ImmutableList.of(), NOW, ZoneOffset.UTC);

        assertThat(prompt).contains("The user gave no rules, so the page gives no verdict.", "(10 earlier events are not shown.)", "bob commented: comment 129",
                "(the rest of this patch is cut)", "--- image.png (added, +0 -0)\n(no patch stored: a binary, renamed or very large file)",
                "Missing from the stored changes: three files could not be read");
        assertThat(prompt).doesNotContain("comment 9\n", "Shifting's own agent review", "--- big/File12.java");
        // A file whose patch no longer fits is still named.
        assertThat(prompt).contains("--- big/File11.java", "Patches not shown for 2 more files: big/File12.java (+900 -0), big/File13.java (+900 -0)\n");
    }

    @Test
    void tellsTheWriterATasksWorkWhatWasAskedOfItAndWhatItsWorkingCopyHolds()
    {
        ReviewCodeService.Changes changes = new ReviewCodeService.Changes("retry-uploads", HEAD, BASE, "main", ReviewCodeService.ChangeScope.ALL, Optional.empty(),
                Optional.empty(), ImmutableList.of(new DiffCommit(HEAD, BASE, "Retry failed uploads\n\nWith backoff.", "agent", NOW.minusSeconds(86_400))), ImmutableList.of(FILE),
                ImmutableList.of(), ImmutableList.of("src/upload/Backoff.java"), ImmutableList.of("notes.txt"), false);
        LocalRun run = new LocalRun("run-1", TASK.id().toString(), "ws1", 1, LocalRun.Initiator.USER, LocalRun.Scope.CLASS,
                Optional.of("upload/src/test/java/demo/TestUploader.java"), Optional.of("demo.TestUploader"), Optional.empty(), Optional.of("upload"), "./mvnw -pl upload test",
                Optional.of(HEAD), ImmutableList.of(), Optional.of("fingerprint"), LocalRun.Status.RUNNING, NOW, Optional.empty(), OptionalInt.empty(), Optional.empty(), false,
                OptionalLong.empty(), ImmutableList.of(), Optional.empty(), Optional.of("launch"), false, 0)
                .finished(LocalRun.Status.PASSED, NOW, OptionalInt.of(0), Optional.of(new LocalRun.Counts(12, 0, 0, 0)), ImmutableList.of(), false, OptionalLong.of(0));
        List<TaskRequests.Request> requests = ImmutableList.of(
                new TaskRequests.Request("turn-1", NOW.minusSeconds(2 * 86_400), "Make uploads retry on a timeout.", Optional.of("Uploads now retry three times.")),
                new TaskRequests.Request("turn-2", NOW, "Cap the longest wait.", Optional.empty()));
        BriefTasks.Work work = new BriefTasks.Work(TASK, "owner/repo", true, requests, Optional.of(changes), ImmutableList.of(run));

        String prompt = BriefFacts.prompt(Optional.empty(), Optional.of(work), changes.files(), ImmutableList.of(), Optional.empty(), ImmutableList.of(), NOW, ZoneOffset.UTC);

        assertThat(prompt).contains(
                "Agent task in owner/repo: Retry failed uploads\n",
                "State: open, and the agent is working now. Started Nov 27, 2026, last updated Nov 27, 2026. It has no pull request yet.\n",
                "Branch: retry-uploads at 3f2a91c, compared with main (0a1b2c3).\n",
                "- Nov 27, 2026: Make uploads retry on a timeout.\n    The agent answered: Uploads now retry three times.\n- Nov 29, 2026: Cap the longest wait.\n",
                "Commits on the branch:\n- Nov 28, 2026, 3f2a91c: Retry failed uploads\n",
                "Not committed: 1 changed (src/upload/Backoff.java), 1 new (notes.txt).\n",
                "Runs in the working copy, newest first:\n- by the user: ./mvnw -pl upload test: passed (12 tests, 0 failures, 0 errors)\n",
                "--- src/upload/Uploader.java (modified, +40 -2)\n");
        assertThat(prompt).doesNotContain("Pull request owner", "Description:", "Shifting's own agent review");
    }

    @Test
    void tellsAPullRequestsTaskWhatWasAskedAndLeavesItsWorkingCopyOut()
    {
        BriefTasks.Work work = new BriefTasks.Work(TASK, "owner/repo", false, ImmutableList.of(), Optional.empty(), ImmutableList.of());

        String prompt = BriefFacts.prompt(Optional.of(detail(ImmutableList.of())), Optional.of(work), ImmutableList.of(), ImmutableList.of(), Optional.empty(), ImmutableList.of(),
                NOW, ZoneOffset.UTC);

        assertThat(prompt).contains(
                "Pull request owner/repo#128: Retry failed uploads with backoff",
                "An agent task developed it: \"Retry failed uploads\". The task is open, and the agent is idle.\n",
                "(none is kept: the task's conversation is no longer stored, or the user has not written yet)\n",
                "(no changed files are stored)\n");
        assertThat(prompt).doesNotContain("Agent task in", "Commits on the branch", "Not committed", "Runs in the working copy");
    }

    private static PullRequestDetail detail(List<PullRequestDetail.ActivityItem> activity)
    {
        return new PullRequestDetail(12, "owner/repo", 128, "Retry failed uploads with backoff", "https://example.com/owner/repo/pull/128", "open", true, null, null, "alice", "",
                NOW.minusSeconds(4 * 86_400), NOW, null, "main", "retry-uploads", "3f2a91c0aa11", "Uploads fail on the first timeout.", ImmutableList.of(), ImmutableList.of(),
                null,
                ImmutableList.of(new PullRequestDetail.Reviewer("bob", "", "APPROVED")), 40, 2, 1, 1, PullRequestDetail.CiStatus.PASSING, activity, ImmutableList.of(),
                ImmutableList.of(), false);
    }
}
