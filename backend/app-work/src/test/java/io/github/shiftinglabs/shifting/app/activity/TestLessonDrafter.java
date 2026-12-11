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
package io.github.shiftinglabs.shifting.app.activity;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.memory.InMemoryMemoryStore;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.Note;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.PullDiscussion;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.ReviewThread;
import io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import io.github.shiftinglabs.shifting.core.store.LessonDraftStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TestLessonDrafter
{
    private static final Instant NOW = Instant.parse("2026-11-18T10:00:00Z");
    private static final Instant START = Instant.parse("2026-11-18T00:00:00Z");
    private static final Map<String, String> REPOSITORIES = ImmutableMap.of("owner/repository", "ws1");

    private final InMemoryMemoryStore memories = new InMemoryMemoryStore();
    private final LessonDrafter drafter = new LessonDrafter(mock(GainStore.class), mock(LessonDraftStore.class), mock(WorkspaceStore.class), memories,
            mock(CredentialService.class), mock(GitHubHarvestClient.class), mock(ModelSettingsService.class), mock(LaneAgents.class), mock(TextOnlyHelper.class),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void picksTodaysHardestFinishOfCardSizeWithoutALesson()
    {
        ImmutableList<GainRecord> records = ImmutableList.of(
                record(Gain.Kind.SHIPPED, "owner/repository#1", "2026-11-17T20:00:00Z", 12),
                record(Gain.Kind.SHIPPED, "owner/repository#12", "2026-11-18T09:00:00Z", 6),
                record(Gain.Kind.UNBLOCKED, "owner/repository#14", "2026-11-18T08:00:00Z", 8),
                record(Gain.Kind.SHIPPED, "other/repository#3", "2026-11-18T08:30:00Z", 9),
                record(Gain.Kind.CLOSED, "work:7", "2026-11-18T07:00:00Z", 1),
                record(Gain.Kind.SHIPPED, "owner/repository#15", "2026-11-18T09:30:00Z", 3),
                record(Gain.Kind.SHIPPED, "owner/repository#99999999999", "2026-11-18T09:40:00Z", 20));
        // A review comment from #14 is already a memory, so #14 has its lesson.
        memories.save(new Memory("m1", "ws1", Memory.Kind.RULE, "Readers", "Close every reader.", ImmutableList.of(), ImmutableList.of(MemorySource.pullRequest(
                "https://github.com/owner/repository/pull/14#discussion_r1", "Close it.", NOW, new MemorySource.PullRequestPart(14, MemorySource.Part.REVIEW_COMMENT,
                        "r1", "riley", true, true, false, false))), new Memory.Origin(false, "Saved by an agent", Optional.of("task1")), 1, Optional.empty(), 0, 0,
                ImmutableList.of(), NOW, NOW));

        assertThat(drafter.hardest(records, START, REPOSITORIES).map(record -> record.gain().subject())).contains("owner/repository#12");
        assertThat(drafter.hardest(records.subList(2, 6), START, REPOSITORIES)).isEmpty();
    }

    @Test
    void keepsOneShortSentenceAndNothingElse()
    {
        assertThat(LessonDrafter.lesson("\"Read snapshot ids from committed metadata, not the staged copy.\"\n"))
                .contains("Read snapshot ids from committed metadata, not the staged copy.");
        assertThat(LessonDrafter.lesson("```\nClose every reader you open.\n```")).contains("Close every reader you open.");
        assertThat(LessonDrafter.lesson("NONE")).isEmpty();
        assertThat(LessonDrafter.lesson("None.")).isEmpty();
        assertThat(LessonDrafter.lesson("Sure.")).isEmpty();
        assertThat(LessonDrafter.lesson("None of the storage readers may stay open.")).contains("None of the storage readers may stay open.");
        assertThat(LessonDrafter.lesson("word ".repeat(40))).isEmpty();
    }

    @Test
    void givesTheModelTheChangeItsFactsAndWhatPeopleWroteInReview()
    {
        Note riley = note("riley", false, "Read the id from committed metadata;\n the staged copy can change.");
        Note bot = note("ci-bot", true, "Coverage 81%");
        PullDiscussion discussion = new PullDiscussion(12, "Cache snapshot reads", "https://github.com/owner/repository/pull/12", true, NOW, Optional.empty(),
                ImmutableList.of(),
                ImmutableList.of(new ReviewThread("t1", true, false, Optional.of("plugin/storage/Reader.java"), Optional.empty(), ImmutableList.of(riley, bot))),
                ImmutableList.of(note("sam", false, "Looks good once the reader closes.")),
                IntStream.range(0, 20).mapToObj(index -> note("sam", false, "Comment " + index)).collect(ImmutableList.toImmutableList()));

        String facts = LessonDrafter.facts(record(Gain.Kind.SHIPPED, "owner/repository#12", "2026-11-18T09:00:00Z", 6), Optional.of(discussion));

        assertThat(facts).startsWith("""
                Change: "Change owner/repository#12" in owner/repository, area plugin/storage, which the user wrote and merged.
                Effort: 340 changed lines, 11 days open, 2 review rounds after the first, 1 failed checks fixed.
                Review discussion:
                - plugin/storage/Reader.java: Read the id from committed metadata; the staged copy can change.
                - Looks good once the reader closes.
                - Comment 0""");
        assertThat(facts).doesNotContain("Coverage").contains("Comment 9").doesNotContain("Comment 10");
        assertThat(LessonDrafter.facts(record(Gain.Kind.UNBLOCKED, "owner/repository#14", "2026-11-18T09:00:00Z", 6), Optional.empty()))
                .contains("which the user reviewed before it merged").endsWith("No review discussion.");
    }

    private static GainRecord record(Gain.Kind kind, String subject, String at, int effort)
    {
        return new GainRecord("owner/repository:plugin/storage", new Gain(kind, Instant.parse(at), subject, "Change " + subject, Optional.of("owner/repository"), effort,
                Optional.of(new Gain.Facts(340, 11, 2, 1)), Optional.empty()));
    }

    private static Note note(String author, boolean bot, String body)
    {
        return new Note("n-" + body.hashCode(), author, bot, false, body, "https://github.com/owner/repository/pull/12", NOW);
    }
}
