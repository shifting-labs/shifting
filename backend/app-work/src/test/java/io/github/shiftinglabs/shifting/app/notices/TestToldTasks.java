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
package io.github.shiftinglabs.shifting.app.notices;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantAssessment;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import io.github.shiftinglabs.shifting.core.store.AssistantFollowStore;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestToldTasks
{
    private static final Instant NOW = Instant.parse("2026-11-25T09:00:00Z");

    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AssistantFollowStore follows = mock(AssistantFollowStore.class);
    private final Clock clock = mock(Clock.class);
    private final ToldTasks told = new ToldTasks(settings, tasks, follows, clock);

    {
        clockAt(NOW);
    }

    @Test
    void tellsFromTheClickUntilTheStop()
    {
        AgentTask nightly = task("Run the nightly tests", "repo");
        String task = nightly.id().toString();
        told.change(nightly.id(), true);
        assertThat(told.wanted(task)).isTrue();
        // What stayed quiet before the click stays so.
        assertThat(told.tells(task, NOW)).isFalse();
        assertThat(told.tells(task, NOW.plusSeconds(60))).isTrue();

        told.change(nightly.id(), false);
        assertThat(told.wanted(task)).isFalse();
        assertThat(told.tells(task, NOW.plusSeconds(60))).isFalse();
    }

    @Test
    void forgetsATaskThatIsGone()
    {
        AgentTask gone = task("Run the nightly tests", "repo");
        told.change(gone.id(), true);
        when(tasks.find(gone.id())).thenReturn(Optional.empty());
        AgentTask next = task("Check the release notes", "repo");
        told.change(next.id(), true);
        assertThat(settings.keys("")).containsExactly("assistant.tell-me:" + next.id());
        assertThatThrownBy(() -> told.change(gone.id(), true)).isInstanceOf(IllegalArgumentException.class).hasMessage("That task is gone");
    }

    @Test
    void remembersWhatTheyAskedToHearInTheSameRepository()
    {
        AgentTask nightly = task("Run the nightly tests", "repo");
        reads(nightly, read("turn-1", -60, "Every nightly test passed.", "Nothing is left for you.", AssistantAssessment.State.QUIET),
                read("turn-1", -30, "Every nightly test passed again.", "Checks end the same way.", AssistantAssessment.State.QUIET),
                // What finished after the click is not what they clicked on.
                read("turn-2", 90, "One test failed.", "It fails on main too.", AssistantAssessment.State.QUIET));
        AgentTask other = task("Run the nightly tests elsewhere", "other");
        reads(other, read("turn-3", -60, "Every test passed.", "Nothing is left for you.", AssistantAssessment.State.QUIET));
        AgentTask next = task("Run the weekly tests", "repo");
        assertThat(told.alike(next)).isEmpty();

        told.change(nightly.id(), true);
        told.change(other.id(), true);
        assertThat(told.alike(next)).isEqualTo("- “Run the nightly tests”: Every nightly test passed again. It stayed quiet because: Checks end the same way.\n");
        // The task itself is told by its own mark, and one they stopped hearing about learns nothing.
        assertThat(told.alike(nightly)).isEmpty();
        told.change(next.id(), false);
        assertThat(told.alike(next)).isEmpty();

        // A month old, or stopped there too, it teaches nothing more.
        AgentTask weekly = task("Run the weekly tests again", "repo");
        assertThat(told.alike(weekly)).isNotEmpty();
        clockAt(NOW.plus(Duration.ofDays(31)));
        assertThat(told.alike(weekly)).isEmpty();
        clockAt(NOW);
        told.change(nightly.id(), false);
        assertThat(told.alike(weekly)).isEmpty();
    }

    @Test
    void aLaterReadThatFailedKeepsTheReasonOfTheOneBefore()
    {
        AssistantAssessment first = read("turn-1", -60, "Every nightly test passed.", "Nothing is left for you.", AssistantAssessment.State.QUIET);
        AssistantReport failed = new AssistantReport(AssistantReport.State.RESULT_READY, "finished:turn-1", first.report().target(), Optional.of("turn-1"), Optional.empty(),
                ImmutableList.of(), ImmutableList.of(), Optional.empty()).delivered(AssistantReport.Delivery.PASSIVE, "The Assistant could not assess this result.");
        AssistantAssessment second = new AssistantAssessment("read:failed", Optional.empty(), "task", "fingerprint", NOW.minusSeconds(30), "Result ready", failed, "", true,
                false, AssistantAssessment.State.QUIET);

        assertThat(ToldTasks.quietFinish(ImmutableList.of(first, second), NOW)).contains(first);
        assertThat(ToldTasks.quietFinish(ImmutableList.of(second), NOW)).isEmpty();
    }

    private void clockAt(Instant now)
    {
        when(clock.instant()).thenReturn(now);
        when(clock.millis()).thenReturn(now.toEpochMilli());
    }

    private AgentTask task(String title, String repository)
    {
        AgentTask task = created(TaskId.random(), Optional.of("workspace"), true, title, new AgentLaneId("codex"), new RepositoryIdentity("owner", repository),
                Path.of("/tmp/told-worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        return task;
    }

    private void reads(AgentTask task, AssistantAssessment... reads)
    {
        when(follows.assessments(task.id().toString())).thenReturn(ImmutableList.copyOf(reads));
    }

    private static AssistantAssessment read(String turn, long seconds, String summary, String why, AssistantAssessment.State state)
    {
        AssistantReport report = new AssistantReport(AssistantReport.State.RESULT_READY, "finished:" + turn, AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", "task"),
                Optional.of(turn), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty()).assessed(summary)
                .delivered(AssistantReport.Delivery.PASSIVE, why);
        return new AssistantAssessment("read:" + turn + seconds, Optional.empty(), "task", "fingerprint", NOW.plusSeconds(seconds), "Result ready", report, "", true, false, state);
    }
}
