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
package io.github.shiftinglabs.shifting.app.discussion;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentCompletionService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGate;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestReplacement;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestReplacementStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static java.time.temporal.ChronoUnit.DAYS;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestPullRequestEndWatcher
{
    private static final Instant CREATED = Instant.parse("2026-10-01T00:00:00Z");
    private static final Instant NOW = CREATED.plus(30, DAYS);
    private static final String REPO = "owner/repo";

    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final AgentCompletionService completions = mock(AgentCompletionService.class);
    private final AgentServingGate gate = mock(AgentServingGate.class, withSettings().mockMaker(MockMakers.INLINE));
    private final ReviewFixService reviewFixes = mock(ReviewFixService.class);
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final PullRequestReplacementStore replacements = mock(PullRequestReplacementStore.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final Set<TaskId> held = new HashSet<>();
    private final PullRequestTaskWatcher watcher = new PullRequestTaskWatcher(
            tasks,
            ownership,
            completions,
            gate,
            reviewFixes,
            pullRequests,
            replacements,
            details,
            held::contains,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp()
    {
        when(gate.isReady()).thenReturn(true);
    }

    @Test
    void archivesTasksWithoutPullRequestsAfterSevenDaysOfInactivity()
    {
        AgentTask due = lastActive(NOW.minus(7, DAYS));
        AgentTask recent = lastActive(NOW.minus(7, DAYS).plusSeconds(1));
        when(tasks.listLive()).thenReturn(ImmutableList.of(due, recent));

        watcher.pass(false);

        verify(completions).completeAndArchiveIdleTask(due.id(), due.version(), ImmutableSet.of());
        verifyNoMoreInteractions(completions);
    }

    @Test
    void keepsATaskThatWaitsForItsSplitToMerge()
    {
        AgentTask waiting = lastActive(NOW.minus(14, DAYS));
        held.add(waiting.id());
        when(tasks.listLive()).thenReturn(ImmutableList.of(waiting));
        when(ownership.pullRequests(waiting)).thenReturn(ImmutableList.of(pullRequest(15, "open")));

        watcher.pass(false);

        verifyNoMoreInteractions(completions);
    }

    @Test
    void archivesTasksAfterFourteenDaysIfAnyPullRequestIsOpen()
    {
        AgentTask due = lastActive(NOW.minus(14, DAYS));
        AgentTask recent = lastActive(NOW.minus(14, DAYS).plusSeconds(1));
        when(tasks.listLive()).thenReturn(ImmutableList.of(due, recent));
        when(ownership.pullRequests(due)).thenReturn(ImmutableList.of(pullRequest(15, "OPEN"), pullRequest(14, "merged", CREATED)));
        when(ownership.pullRequests(recent)).thenReturn(ImmutableList.of(pullRequest(16, "open")));
        String openHead = "a".repeat(40);
        String mergedHead = "b".repeat(40);
        when(details.findHeadShas(ImmutableSet.of(15L, 14L))).thenReturn(ImmutableMap.of(15L, openHead, 14L, mergedHead));

        watcher.pass(false);

        verify(completions).completeAndArchiveIdleTask(due.id(), due.version(), ImmutableSet.of(openHead, mergedHead));
        verifyNoMoreInteractions(completions);
    }

    @Test
    void waitsOneDayAfterEveryPullRequestEndsAndTheLastTaskActivity()
    {
        Instant cutoff = NOW.minus(1, DAYS);
        AgentTask due = lastActive(cutoff);
        AgentTask recentlyClosed = task(true);
        AgentTask recentInteraction = lastActive(cutoff.plusSeconds(1));
        when(tasks.listLive()).thenReturn(ImmutableList.of(due, recentlyClosed, recentInteraction));
        when(ownership.pullRequests(due)).thenReturn(ImmutableList.of(pullRequest(15, "MERGED", cutoff), pullRequest(14, "closed", CREATED)));
        when(ownership.pullRequests(recentlyClosed)).thenReturn(ImmutableList.of(pullRequest(22, "merged", CREATED), pullRequest(21, "closed", cutoff.plusSeconds(1))));
        when(ownership.pullRequests(recentInteraction)).thenReturn(ImmutableList.of(pullRequest(31, "merged", CREATED.minusSeconds(60))));

        watcher.pass(false);

        verifyArchive(due);
        verifyNoMoreInteractions(completions);
    }

    @Test
    void unfinishedReplacementKeepsAnIdleTaskOpenAfterTheOriginalPullRequestCloses()
    {
        AgentTask replacing = task(true);
        PullRequestReplacement operation = new PullRequestReplacement(replacing.id().toString(), "w1", 1, 1, new RepoRef("owner", "repo"), new RepoRef("owner", "repo"),
                12, "old-branch", "main", "b".repeat(40), "branch", "Task", "Body", true, false, Optional.empty(), false);
        when(replacements.find(replacing.id().toString())).thenReturn(Optional.of(operation));
        when(tasks.listLive()).thenReturn(ImmutableList.of(replacing));
        when(pullRequests.findIdByRepoAndNumber(REPO, 12)).thenReturn(Optional.of(12L));
        when(pullRequests.findById(12L)).thenReturn(Optional.of(pullRequest(12, "closed")));

        watcher.pass(false);
        watcher.pass(true);
        watcher.afterDetailRefresh(REPO, 12);

        verifyNoInteractions(completions, reviewFixes);

        when(replacements.find(replacing.id().toString())).thenReturn(Optional.of(operation.created(13).complete()));
        when(ownership.pullRequests(replacing)).thenReturn(ImmutableList.of(pullRequest(13, "merged", CREATED)));
        watcher.pass(false);

        verifyArchive(replacing);
    }

    @Test
    void leavesWorkflowArchivedAndRunningTasksAlone()
    {
        AgentTask workflow = task(false);
        AgentTask archived = task(true).withArchived(true, CREATED);
        AgentTask running = task(true).claimWorktreeMutation(WorktreeMutationClaim.localRun("run", CREATED), CREATED);
        when(tasks.listLive()).thenReturn(ImmutableList.of(workflow, archived, running));

        watcher.pass(true);

        verifyNoInteractions(ownership, completions);
    }

    @Test
    void defersWhenAPullRequestsStateCannotBeDetermined()
    {
        AgentTask missing = task(true);
        AgentTask unknown = task(true);
        when(tasks.listLive()).thenReturn(ImmutableList.of(missing, unknown));
        when(ownership.assignedPullRequests(missing)).thenReturn(Optional.of(ImmutableList.of()));
        when(ownership.pullRequests(unknown)).thenReturn(ImmutableList.of(pullRequest(19, "unknown")));

        watcher.pass(false);

        verifyNoInteractions(completions);
    }

    @Test
    void aTaskThatCannotCompleteYetStaysOpenAndTheOthersStillArchive()
    {
        AgentTask busy = task(true);
        AgentTask done = task(true);
        when(tasks.listLive()).thenReturn(ImmutableList.of(busy, done));
        doThrow(new AgentConflictException("Task worktree has tracked, staged, or untracked changes"))
                .when(completions).completeAndArchiveIdleTask(busy.id(), busy.version(), ImmutableSet.of());

        watcher.pass(false);

        verifyArchive(done);
    }

    @Test
    void reviewFixUsesRefreshedCommentsForOpenPullRequests()
    {
        AgentTask merged = task(true);
        AgentTask open = lastActive(NOW);
        when(tasks.listLive()).thenReturn(ImmutableList.of(merged, open));
        when(ownership.pullRequests(merged)).thenReturn(ImmutableList.of(pullRequest(40, "merged", CREATED)));
        when(ownership.pullRequests(open)).thenReturn(ImmutableList.of(pullRequest(41, "open")));

        watcher.pass(false);

        verifyArchive(merged);
        verifyNoInteractions(reviewFixes);

        watcher.pass(true);

        verify(reviewFixes).request(open);
        verifyNoMoreInteractions(reviewFixes);
    }

    @Test
    void checksForDueTasksOnDetailRefreshWhenThePullRequestHasEnded()
    {
        AgentTask merged = task(true);
        when(pullRequests.findIdByRepoAndNumber(REPO, 50)).thenReturn(Optional.of(50L));
        when(pullRequests.findIdByRepoAndNumber(REPO, 51)).thenReturn(Optional.of(51L));
        when(pullRequests.findById(51L)).thenReturn(Optional.of(pullRequest(51, "open")));

        watcher.afterDetailRefresh(REPO, 51);
        verifyNoInteractions(tasks, completions);

        PullRequest ended = pullRequest(50, "merged", CREATED);
        when(pullRequests.findById(50L)).thenReturn(Optional.of(ended));
        when(tasks.listLive()).thenReturn(ImmutableList.of(merged));
        when(ownership.pullRequests(merged)).thenReturn(ImmutableList.of(ended));

        watcher.afterDetailRefresh(REPO, 50);

        verifyArchive(merged);
        verifyNoInteractions(reviewFixes);
    }

    @Test
    void doesNothingBeforeTheAppServes()
    {
        when(gate.isReady()).thenReturn(false);

        watcher.pass(true);

        verifyNoInteractions(tasks, ownership, completions);
    }

    private void verifyArchive(AgentTask task)
    {
        verify(completions).completeAndArchiveIdleTask(eq(task.id()), eq(task.version()), anySet());
    }

    private static AgentTask lastActive(Instant at)
    {
        return task(true).withTitle("Updated task", TitleSource.USER, at).withVersion(1);
    }

    private static AgentTask task(boolean interactive)
    {
        TaskId id = TaskId.random();
        TaskWorktree worktree = new TaskWorktree(id, "w1", new RepositoryIdentity("owner", "repo"), Path.of("/managed/worktrees", id.toString()), "shifting/task/" + id,
                "a".repeat(40));
        return created(id, interactive, "Task", TitleSource.USER, AgentLaneId.CLAUDE_CLI, worktree, AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO),
                CREATED);
    }

    private static PullRequest pullRequest(int number, String state, Instant endedAt)
    {
        PullRequest open = pullRequest(number, state);
        return new PullRequest(open.id(), open.repo(), open.number(), open.title(), open.author(), open.htmlUrl(), open.createdAt(), open.updatedAt(), open.origin(),
                open.labels(), open.labelColors(), open.draft(), null, null, null, open.requestedReviewers(), null, 1, 1, 0, state, endedAt, endedAt, null, null,
                open.headPushedAt(), open.headRef(), null, null, null, null);
    }

    private static PullRequest pullRequest(int number, String state)
    {
        return new PullRequest(number, REPO, number, "Task", "me", "https://github.com/owner/repo/pull/" + number, CREATED, CREATED, PullRequest.Origin.AUTHORED,
                ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), null, 1, 1, 0, state, null, null, null, null, CREATED,
                "branch", null, null, null, null);
    }
}
