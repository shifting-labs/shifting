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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.agent.RunningTaskReader;
import io.github.shiftinglabs.shifting.app.calendar.ReminderService;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Snapshot;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Task;
import io.github.shiftinglabs.shifting.core.domain.Reminder;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCompanionSnapshotService
{
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final Instant STARTED = Instant.ofEpochMilli(1_800_000_000_000L);

    @Test
    void includesOnlyAllowedFieldsAndRetainsStatusWithoutHistoryPathsOrLogs()
            throws Exception
    {
        RunningTask source = new RunningTask("task-1", "workspace-1", "Review the change", "example/project", RunningTask.Kind.REVIEW, "review-1",
                RunningTask.Status.STOPPED, STARTED, Optional.of(STARTED.plusSeconds(60)), OptionalInt.of(42), Optional.of("private-branch-value"), "Claude",
                Optional.empty(), Optional.empty(), Optional.empty(), OptionalInt.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                false, Optional.empty(), Optional.empty(), Optional.empty());
        Snapshot snapshot = snapshot(ImmutableList.of(source));
        String json = MAPPER.writeValueAsString(snapshot);
        assertThat(json).contains("\"workspaceID\":\"workspace-1\"", "\"targetID\":\"review-1\"", "\"status\":\"STOPPED\"",
                "\"startedAt\":1800000000000", "\"pullRequestNumber\":42", "\"agent\":\"Claude\"");
        assertThat(json).doesNotContain("private-branch-value", "worktree", "history", "logs", "metrics", "macID");
        assertThat(snapshot.truncated()).isFalse();
    }

    @Test
    void carriesTheRemindersRingingOnThePhonesAndTellsTheTransportWhenThatChanges()
    {
        RunningTaskReader reader = mock(RunningTaskReader.class);
        when(reader.current()).thenReturn(ImmutableList.of());
        CompanionAttentionReader attention = mock(CompanionAttentionReader.class);
        when(attention.current()).thenReturn(new CompanionAttentionContract.Index(ImmutableList.of(), false));
        ReminderService reminders = mock(ReminderService.class);
        Reminder standup = new Reminder("r1", "Post standup notes", "Not shown on the phone", Optional.empty(), STARTED, 10, Reminder.Repeat.NEVER, false, true,
                Optional.empty(), Optional.empty());
        when(reminders.ringingOnPhone()).thenReturn(ImmutableList.of(standup));
        CompanionSnapshotService service = new CompanionSnapshotService(reader, MAPPER, attention, reminders);
        assertThat(service.current().reminders()).containsExactly(new CompanionHttpContract.Ringing("r1", "Post standup notes", STARTED.toEpochMilli(),
                STARTED.minusSeconds(600).toEpochMilli()));

        CompanionChanges changes = mock(CompanionChanges.class);
        CompanionReminderBell bell = new CompanionReminderBell(service, changes);
        bell.look();
        bell.look();
        verify(changes, times(1)).changed(CompanionChanges.Kind.TASKS);
        when(reminders.ringingOnPhone()).thenReturn(ImmutableList.of());
        bell.look();
        verify(changes, times(2)).changed(CompanionChanges.Kind.TASKS);
    }

    @Test
    void limitsCardCountAndKeepsAnOlderWaitingTaskAheadOfSettledCards()
    {
        List<RunningTask> rows = ImmutableList.<RunningTask>builder()
                .addAll(IntStream.range(0, 210).mapToObj(index -> task("task-" + index, "Result", "example/project", RunningTask.Status.COMPLETED)).collect(toImmutableList()))
                .add(task("old-waiting", "Needs input", "example/project", RunningTask.Status.WAITING))
                .build();
        Snapshot snapshot = snapshot(rows);
        assertThat(snapshot.tasks()).hasSize(200);
        assertThat(snapshot.tasks().getFirst().id()).isEqualTo("old-waiting");
        assertThat(snapshot.truncated()).isTrue();
    }

    @Test
    void boundsUtf8WithoutSplittingEmojiAndDropsOversizedIdentities()
    {
        Snapshot snapshot = snapshot(ImmutableList.of(
                task("🧭".repeat(65), "Hidden identity", "example/project", RunningTask.Status.RUNNING),
                task("valid", "🧭".repeat(501), "🧭".repeat(401), RunningTask.Status.RUNNING)));
        assertThat(snapshot.tasks()).hasSize(1);
        assertThat(snapshot.tasks().getFirst().title()).isEqualTo("🧭".repeat(500));
        assertThat(snapshot.tasks().getFirst().repository()).isEqualTo("🧭".repeat(400));
        assertThat(snapshot.tasks().getFirst().title().getBytes(StandardCharsets.UTF_8)).hasSize(2000);
        assertThat(snapshot.truncated()).isTrue();
    }

    @Test
    void actualEscapedJsonStaysBelowTransportBudget()
            throws Exception
    {
        List<RunningTask> rows = IntStream.range(0, 220)
                .mapToObj(index -> task("task-" + index, "\u0001".repeat(2000), "\u0002".repeat(1600), RunningTask.Status.RUNNING))
                .collect(toImmutableList());
        Snapshot snapshot = snapshot(rows);
        assertThat(MAPPER.writeValueAsBytes(snapshot).length).isLessThanOrEqualTo(240 * 1024);
        assertThat(snapshot.tasks()).isNotEmpty().hasSizeLessThan(200);
        assertThat(snapshot.truncated()).isTrue();
    }

    @Test
    void reservesAttentionMetadataInsideTheExistingWholeSnapshotBound()
            throws Exception
    {
        List<CompanionAttentionContract.Entry> entries = IntStream.range(0, 90).mapToObj(index -> {
            String id = UUID.randomUUID().toString();
            return new CompanionAttentionContract.Entry(id, "decision", "workspace", UUID.randomUUID().toString(), Optional.of(UUID.randomUUID().toString()),
                    Optional.of(id), "Needs a decision", STARTED.toEpochMilli(), 0, "pending", STARTED.plusSeconds(604800 + 300).toEpochMilli(),
                    Optional.of(STARTED.plusSeconds(300).toEpochMilli()), Optional.of("approval"), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        }).collect(toImmutableList());
        RunningTaskReader reader = mock(RunningTaskReader.class);
        when(reader.current()).thenReturn(IntStream.range(0, 200)
                .mapToObj(index -> task("task-" + index, "\u0001".repeat(2000), "\u0002".repeat(1600), RunningTask.Status.RUNNING)).collect(toImmutableList()));
        CompanionAttentionReader attention = mock(CompanionAttentionReader.class);
        when(attention.current()).thenReturn(new CompanionAttentionContract.Index(entries, true));
        Snapshot snapshot = new CompanionSnapshotService(reader, MAPPER, attention, mock(ReminderService.class)).current();
        assertThat(snapshot.attention()).containsExactlyElementsOf(entries);
        assertThat(snapshot.attentionTruncated()).isTrue();
        assertThat(snapshot.truncated()).isTrue();
        assertThat(MAPPER.writeValueAsBytes(snapshot)).hasSizeLessThanOrEqualTo(CompanionSnapshotService.MAX_BYTES);
    }

    @Test
    void fillsTheBudgetEncodingEachCardOnce()
            throws Exception
    {
        ObjectMapper mapper = spy(MAPPER);
        RunningTaskReader reader = mock(RunningTaskReader.class);
        when(reader.current()).thenReturn(IntStream.range(0, 100)
                .mapToObj(index -> task("task-%03d".formatted(index), "\u0001".repeat(2000), "example/project", RunningTask.Status.RUNNING)).collect(toImmutableList()));
        CompanionAttentionReader attention = mock(CompanionAttentionReader.class);
        when(attention.current()).thenReturn(new CompanionAttentionContract.Index(ImmutableList.of(), false));
        List<Task> cards = new CompanionSnapshotService(reader, mapper, attention, mock(ReminderService.class)).current().tasks();
        // Cards of one size: as many as fit are kept, and one more would not fit.
        List<Task> more = ImmutableList.<Task>builder().addAll(cards).add(cards.getLast()).build();
        int bound = CompanionSnapshotService.MAX_BYTES;
        assertThat(MAPPER.writeValueAsBytes(new Snapshot(1, cards, false, ImmutableList.of(), false, ImmutableList.of()))).hasSizeLessThanOrEqualTo(bound);
        assertThat(MAPPER.writeValueAsBytes(new Snapshot(1, more, false, ImmutableList.of(), false, ImmutableList.of()))).hasSizeGreaterThan(bound);
        verify(mapper, never()).writeValueAsBytes(argThat(value -> value instanceof Snapshot encoded && !encoded.tasks().isEmpty()));
    }

    private static Snapshot snapshot(List<RunningTask> rows)
    {
        RunningTaskReader reader = mock(RunningTaskReader.class);
        when(reader.current()).thenReturn(rows);
        CompanionAttentionReader attention = mock(CompanionAttentionReader.class);
        when(attention.current()).thenReturn(new CompanionAttentionContract.Index(ImmutableList.of(), false));
        return new CompanionSnapshotService(reader, MAPPER, attention, mock(ReminderService.class)).current();
    }

    private static RunningTask task(String id, String title, String repository, RunningTask.Status status)
    {
        return new RunningTask(id, "workspace", title, repository, RunningTask.Kind.TASK, "target", status, STARTED,
                Optional.empty(), OptionalInt.empty(), Optional.empty(), "Codex",
                Optional.empty(), Optional.empty(), Optional.empty(), OptionalInt.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                false, Optional.empty(), Optional.empty(), Optional.empty());
    }
}
