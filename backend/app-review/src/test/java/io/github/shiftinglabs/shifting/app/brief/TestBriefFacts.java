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
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;

class TestBriefFacts
{
    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");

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
        String prompt = BriefFacts.prompt(detail(activity), ImmutableList.of(new DiffFile("src/upload/Uploader.java", "modified", 40, 2, "@@ -30,2 +30,40 @@\n+retry();")),
                ImmutableList.of(), Optional.of(ImmutableList.of()),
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
                "Shifting's own agent review of this pull request, which only the user has seen:\nIt finished with no open findings.\n",
                "--- src/upload/Uploader.java (modified, +40 -2)\n@@ -30,2 +30,40 @@\n+retry();\n");
    }

    @Test
    void saysWhatItLeavesOutAndThatNoRuleMeansNoVerdict()
    {
        List<DiffFile> files = Stream.concat(Stream.of(new DiffFile("image.png", "added", 0, 0, null)),
                IntStream.range(0, 14).mapToObj(index -> new DiffFile("big/File" + index + ".java", "modified", 900, 0, "+".repeat(20_000)))).collect(toImmutableList());
        List<PullRequestDetail.ActivityItem> many = IntStream.range(0, 130)
                .mapToObj(index -> new PullRequestDetail.ActivityItem("bob", "commented", NOW, "comment " + index, null, null)).collect(toImmutableList());

        String prompt = BriefFacts.prompt(detail(many), files, ImmutableList.of("three files could not be read"), Optional.empty(), ImmutableList.of(), NOW, ZoneOffset.UTC);

        assertThat(prompt).contains("The user gave no rules, so the page gives no verdict.", "(10 earlier events are not shown.)", "bob commented: comment 129",
                "(the rest of this patch is cut)", "--- image.png (added, +0 -0)\n(no patch stored: a binary, renamed or very large file)",
                "Missing from the stored changes: three files could not be read");
        assertThat(prompt).doesNotContain("comment 9\n", "Shifting's own agent review", "--- big/File12.java");
        // A file whose patch no longer fits is still named.
        assertThat(prompt).contains("--- big/File11.java", "Patches not shown for 2 more files: big/File12.java (+900 -0), big/File13.java (+900 -0)\n");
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
