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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.CachedPrMetadata;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestPickLive
{
    private static final Instant NOW = Instant.parse("2026-11-19T09:00:00Z");

    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final CiAutofixStore ciRuns = mock(CiAutofixStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final PickLive live = new PickLive(pullRequests, details, ciRuns, turns, tasks, ownership);

    @Test
    void aRerunTheUserCannotMakeOnlyOpensAndAPausedCiAutofixSaysWhatItWaitsFor()
    {
        stored(7, PullRequestDetail.CiStatus.FAILING);
        writes(7, false);
        CiAutofixRun paused = run(7).pause(CiAutofixRun.PauseReason.RERUN_UNAVAILABLE,
                "Ask someone with write access to rerun the failed job. CI Autofix ends when CI passes.", NOW.plusSeconds(60));
        when(ciRuns.listRecent(anyInt())).thenReturn(ImmutableList.of(paused));

        assertThat(live.of(ImmutableList.of(item(7, AgendaItem.Action.RERUN)))).containsExactly(entry("pr:owner/repo#7",
                new PickLive.Live(Optional.empty(), Optional.of("CI Autofix is paused. Ask someone with write access to rerun the failed job."), true)));

        // With write access the button can rerun the checks itself.
        writes(7, true);
        assertThat(live.of(ImmutableList.of(item(7, AgendaItem.Action.RERUN))).get("pr:owner/repo#7").openOnly()).isFalse();
    }

    @Test
    void runsWhileItsChecksCiAutofixOrATaskWorkOnIt()
    {
        stored(7, PullRequestDetail.CiStatus.PENDING);
        stored(8, PullRequestDetail.CiStatus.FAILING);
        stored(9, PullRequestDetail.CiStatus.FAILING);
        stored(10, PullRequestDetail.CiStatus.FAILING);
        when(ciRuns.listRecent(anyInt())).thenReturn(ImmutableList.of(run(8)));
        TaskId taskId = TaskId.random();
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.state()).thenReturn(TurnState.RUNNING);
        when(turn.taskId()).thenReturn(taskId);
        when(turns.listRecoverable()).thenReturn(ImmutableList.of(turn));
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(tasks.find(taskId)).thenReturn(Optional.of(task));
        PullRequest linked = pr(9, PullRequestDetail.CiStatus.FAILING);
        when(ownership.linkedPullRequest(task)).thenReturn(Optional.of(linked));

        Map<String, PickLive.Live> found = live.of(ImmutableList.of(item(7, AgendaItem.Action.REVIEW), item(8, AgendaItem.Action.REVIEW),
                item(9, AgendaItem.Action.REVIEW), item(10, AgendaItem.Action.REVIEW), new AgendaItem("work:w1", AgendaItem.Reason.UNFINISHED,
                        AgendaItem.Action.START, "Work", "", Optional.empty(), Optional.empty(), AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "w1"),
                        Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty())));

        assertThat(found).containsOnlyKeys("pr:owner/repo#7", "pr:owner/repo#8", "pr:owner/repo#9");
        assertThat(found.get("pr:owner/repo#7").running()).contains("Its checks are running.");
        assertThat(found.get("pr:owner/repo#8").running()).contains("CI Autofix is working on it.");
        assertThat(found.get("pr:owner/repo#9").running()).contains("A task is working on it.");
    }

    private void stored(int number, PullRequestDetail.CiStatus checks)
    {
        PullRequest pr = pr(number, checks);
        when(pullRequests.findIdByRepoAndNumber("owner/repo", number)).thenReturn(Optional.of((long) number));
        when(pullRequests.findById(number)).thenReturn(Optional.of(pr));
    }

    private void writes(long id, boolean canWrite)
    {
        CachedPrMetadata metadata = new CachedPrMetadata(mock(PrRawDetail.class, withSettings().mockMaker(MockMakers.INLINE)), Optional.empty(), Optional.of(canWrite),
                ImmutableList.of());
        when(details.findMetadata(id)).thenReturn(Optional.of(metadata));
    }

    private static PullRequest pr(int number, PullRequestDetail.CiStatus checks)
    {
        PullRequest pr = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(pr.id()).thenReturn((long) number);
        when(pr.repo()).thenReturn("owner/repo");
        when(pr.number()).thenReturn(number);
        when(pr.ciStatus()).thenReturn(checks);
        return pr;
    }

    private static CiAutofixRun run(int number)
    {
        String head = "b".repeat(40);
        return CiAutofixRun.create(CiAutofixRunId.random(), "development-ci-" + number,
                new CiAutofixRun.Scope(PullRequestRef.of("owner", "repo", number), RepoRef.of("owner", "repo"), "workspace", RepoRef.of("owner", "repo"), "owner",
                        "feature", "main", "claude", Optional.empty()),
                head, head, "a".repeat(40), new CiAutofixRun.Authorization(NOW), NOW);
    }

    private static AgendaItem item(int number, AgendaItem.Action action)
    {
        return new AgendaItem("pr:owner/repo#" + number, AgendaItem.Reason.UNFINISHED, action, "Change " + number, "", Optional.empty(), Optional.of("ws1"),
                AgendaTarget.pull(number, "owner/repo", number, Optional.of("ws1")), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty());
    }
}
