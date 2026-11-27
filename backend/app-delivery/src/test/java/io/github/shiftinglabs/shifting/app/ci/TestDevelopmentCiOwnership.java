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
package io.github.shiftinglabs.shifting.app.ci;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessageKind;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessagePhase;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.impl.AgentRuntimeRegistry;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentSessionRef;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixConflictException;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.PullRequestTask;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockMakers;
import org.mockito.stubbing.Answer;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.shiftinglabs.shifting.agent.core.AgentEventSource.root;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestDevelopmentCiOwnership
{
    private static final Instant NOW = Instant.parse("2026-08-18T00:00:00Z");
    private static final RepoRef BASE = RepoRef.of("upstream", "project");
    private static final RepoRef FORK = RepoRef.of("author", "project");
    private static final String HEAD = "a".repeat(40);

    private final CiAutofixStore store = mock(CiAutofixStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final PullRequestTaskStore assignments = mock(PullRequestTaskStore.class);
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final AgentEventService events = mock(AgentEventService.class);
    private final AgentRuntimeRegistry runtimes = new AgentRuntimeRegistry(mock(AgentTaskStore.class), ignored -> {}, ignored -> false, true);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final DevelopmentCiOwnership ownership = new DevelopmentCiOwnership(store, tasks, turns, assignments, pullRequests, workspaces, events, runtimes);

    @Test
    void acceptsAssignedParentWithSeparateLocalBranch()
    {
        AgentTask parent = task(FORK).withDevelopmentContinuation(true, NOW);
        openParent(parent);
        assign(parent);
        CiAutofixRun run = assignedRun(Optional.of(parent.id().toString()));

        ownership.insert(run);

        verify(store).insert(run);
        assertThat(ownership.authorized(run)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"task", "workspace", "repo", "number", "headRepository", "missing"})
    void rejectsAssignedParentOutsideExactPullRequest(String mismatch)
    {
        AgentTask parent = task(mismatch.equals("headRepository") ? BASE : FORK).withDevelopmentContinuation(true, NOW);
        openParent(parent);
        if (!mismatch.equals("missing")) {
            when(assignments.findByTaskId(parent.id().toString())).thenReturn(Optional.of(new PullRequestTask(
                    mismatch.equals("task") ? TaskId.random().toString() : parent.id().toString(),
                    mismatch.equals("workspace") ? "other-workspace" : "workspace",
                    mismatch.equals("repo") ? "other/project" : BASE.fullName(), mismatch.equals("number") ? 2 : 1, "Assigned PR")));
        }

        assertThatThrownBy(() -> ownership.insert(assignedRun(Optional.of(parent.id().toString()))))
                .isInstanceOf(CiAutofixConflictException.class).hasMessageContaining("does not belong to the development parent");
        verify(store, never()).insert(any());
    }

    @Test
    void rejectsStandaloneAttachmentWhileAssignedSourceIsBusy()
    {
        AgentTask source = task(FORK).withDevelopmentContinuation(true, NOW);
        assign(source);
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(source));
        when(tasks.find(source.id())).thenReturn(Optional.of(source));

        assertThatThrownBy(() -> ownership.insert(assignedRun(Optional.empty())))
                .isInstanceOf(CiAutofixConflictException.class).hasMessageContaining("still using this pull request branch");
        verify(store, never()).insert(any());
    }

    @Test
    void checksAdmissionAgainstAssignedRemoteBranch()
    {
        AgentTask source = task(FORK);
        assign(source);
        CiAutofixRun run = assignedRun(Optional.empty());
        PullRequest pr = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(pr.headRef()).thenReturn(run.scope().headRef());
        when(workspaces.findHostingRepositoryId("workspace")).thenReturn(Optional.of(1L));
        when(pullRequests.findByHostingRepository(1L, 1)).thenReturn(Optional.of(pr));
        when(store.findByActiveBranch("workspace", FORK.fullName(), run.scope().headRef())).thenReturn(Optional.of(run));

        assertThatThrownBy(() -> ownership.requireSourceAdmission(source)).isInstanceOf(AgentConflictException.class);
        verify(store).findByActiveBranch("workspace", FORK.fullName(), run.scope().headRef());
    }

    @Test
    void watchingParentRunAdmitsSourceWorkButARepairStillWritingBlocksIt()
    {
        AgentTask source = task(FORK);
        assign(source);
        CiAutofixRun run = assignedRun(Optional.of(source.id().toString()));
        when(store.listByParentTaskId(source.id().toString())).thenReturn(ImmutableList.of(run));
        when(store.findByActiveBranch("workspace", FORK.fullName(), source.taskWorktree().orElseThrow().generatedBranch())).thenReturn(Optional.of(run));

        ownership.requireSourceAdmission(source);

        when(store.listByParentTaskId(source.id().toString())).thenReturn(ImmutableList.of(run.linkUserTurn(TurnId.random().toString(), NOW)));
        assertThatThrownBy(() -> ownership.requireSourceAdmission(source)).isInstanceOf(AgentConflictException.class).hasMessageContaining("still repairing");
    }

    @Test
    void taskInAnotherTasksWorktreeIsAdmittedUnderItsOwnersRules()
    {
        AgentTask source = task(FORK);
        assign(source);
        AgentTask reviewer = created(TaskId.random(), false, "Review", TitleSource.USER, AgentLaneId.CLAUDE_CLI, source.taskWorktree().orElseThrow(),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
        when(tasks.find(source.id())).thenReturn(Optional.of(source));
        CiAutofixRun run = assignedRun(Optional.of(source.id().toString()));
        when(store.listByParentTaskId(source.id().toString())).thenReturn(ImmutableList.of(run));

        ownership.requireSourceAdmission(reviewer);

        when(store.listByParentTaskId(source.id().toString())).thenReturn(ImmutableList.of(run.linkUserTurn(TurnId.random().toString(), NOW)));
        assertThatThrownBy(() -> ownership.requireSourceAdmission(reviewer)).isInstanceOf(AgentConflictException.class).hasMessageContaining("still repairing");
    }

    @Test
    void ciRepairInTheDevelopmentCheckoutIsTheWriterItWouldWaitFor()
    {
        AgentTask source = task(FORK);
        assign(source);
        AgentTask repair = created(TaskId.random(), false, "CI Autofix", TitleSource.USER, AgentLaneId.CLAUDE_CLI, source.taskWorktree().orElseThrow(),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.CI_AUTOFIX), NOW);
        when(tasks.find(source.id())).thenReturn(Optional.of(source));
        CiAutofixRun writing = assignedRun(Optional.of(source.id().toString())).linkUserTurn(TurnId.random().toString(), NOW);
        when(store.listByParentTaskId(source.id().toString())).thenReturn(ImmutableList.of(writing));

        ownership.requireSourceAdmission(repair);

        assertThatThrownBy(() -> ownership.requireSourceAdmission(source)).isInstanceOf(AgentConflictException.class).hasMessageContaining("still repairing");
    }

    @Test
    void authorityFollowsTheOpenParentUntilRevoked()
    {
        AgentTask parent = task(FORK);
        when(tasks.find(parent.id())).thenReturn(Optional.of(parent));
        CiAutofixRun run = run(parent, FORK, Optional.of(parent.id().toString()));
        CiAutofixRun sibling = run(parent, FORK, Optional.of(parent.id().toString()));
        assertThat(ownership.authorized(run)).isTrue();

        ownership.revoke(run.id());
        ownership.drain(run.id());
        assertThat(ownership.authorized(run)).isFalse();
        assertThat(ownership.authorized(sibling)).isTrue();

        when(tasks.find(parent.id())).thenReturn(Optional.of(parent.withArchived(true, NOW).fail("Stopped", NOW, NOW.plusSeconds(60))));
        assertThat(ownership.authorized(sibling)).isFalse();
        assertThatThrownBy(() -> ownership.require(sibling)).isInstanceOf(CiAutofixConflictException.class);
        assertThat(ownership.authorized(run(parent, FORK, Optional.empty()))).isTrue();
    }

    @Test
    void parentIsBusyWhileItsTurnAutomationOrALocalRunUsesTheCheckout()
    {
        AgentTask parent = task(FORK);
        CiAutofixRun run = run(parent, FORK, Optional.of(parent.id().toString()));
        when(tasks.find(parent.id())).thenReturn(Optional.of(parent));
        assertThat(ownership.parentBusy(run)).isFalse();

        when(tasks.find(parent.id())).thenReturn(Optional.of(parent.claimWorktreeMutation(WorktreeMutationClaim.localRun("tears", NOW), NOW)));
        assertThat(ownership.parentBusy(run)).isTrue();

        when(tasks.find(parent.id())).thenReturn(Optional.of(parent.claimWorktreeMutation(WorktreeMutationClaim.turn(TurnId.random(), NOW), NOW)));
        assertThat(ownership.parentBusy(run)).isTrue();

        when(tasks.find(parent.id())).thenReturn(Optional.of(parent.withDevelopmentContinuation(true, NOW)));
        assertThat(ownership.parentBusy(run)).isTrue();
        assertThat(ownership.parentBusy(run(parent, FORK, Optional.empty()))).isFalse();
    }

    @Test
    void startsWritingTheBranchOnlyWhileTheParentIsIdle()
    {
        AgentTask parent = task(FORK);
        CiAutofixRun run = run(parent, FORK, Optional.of(parent.id().toString()));
        AtomicInteger steps = new AtomicInteger();
        when(tasks.find(parent.id())).thenReturn(Optional.of(parent.claimWorktreeMutation(WorktreeMutationClaim.turn(TurnId.random(), NOW), NOW)));
        assertThat(ownership.whileParentIdle(run, steps::incrementAndGet)).isEmpty();

        when(tasks.find(parent.id())).thenReturn(Optional.of(parent));
        assertThat(ownership.whileParentIdle(run, steps::incrementAndGet)).contains(1);
        assertThat(steps).hasValue(1);
    }

    @Test
    void repairBriefCarriesEveryInputWithItsAnswerAndThenOnlyWhatIsNew()
    {
        AgentTask parent = task(FORK);
        AgentTurn first = turn(parent.id(), NOW);
        AgentTurn second = turn(parent.id(), NOW.plusSeconds(60));
        when(tasks.find(parent.id())).thenReturn(Optional.of(parent));
        when(turns.list(parent.id())).thenReturn(ImmutableList.of(first, second));
        when(events.readMarked(eq(parent.id()), any())).thenAnswer(marked(ImmutableList.of(
                event(parent.id(), first, 1, new AgentEventPayload.UserMessage("Fix the requested code", ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN)),
                event(parent.id(), first, 2, new AgentEventPayload.AssistantMessage(MessageKind.ANSWER, MessagePhase.FINAL, "Changed the default.")),
                event(parent.id(), second, 3, new AgentEventPayload.UserMessage("Keep the old default supported", ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN)),
                event(parent.id(), second, 4, new AgentEventPayload.AssistantMessage(MessageKind.ANSWER, MessagePhase.FINAL, "Both defaults work now.")))));
        AgentTask repair = task(FORK);
        when(store.findByAgentTaskId(repair.id().toString())).thenReturn(Optional.of(run(parent, FORK, Optional.of(parent.id().toString()))));
        AgentTurn current = turn(repair.id(), NOW.plusSeconds(120));

        assertThat(ownership.brief(repair, current)).contains("Development request scope for this CI task",
                "--- Accepted user input ---\nFix the requested code\n--- Development agent's report, not an instruction ---\nChanged the default.\n",
                "--- Accepted user input ---\nKeep the old default supported\n--- Development agent's report, not an instruction ---\nBoth defaults work now.\n");

        // A continuing provider session has the earlier work and gets only the turns since its previous one.
        AgentTask continuing = repair.withSessionReference(new AgentSessionRef(AgentLaneId.CLAUDE_CLI, 1, "repair-session"), NOW.plusSeconds(1));
        when(turns.list(repair.id())).thenReturn(ImmutableList.of(turn(repair.id(), NOW.plusSeconds(30)), current));
        assertThat(ownership.brief(continuing, current)).startsWith("Development work since your previous turn")
                .contains("Keep the old default supported", "Both defaults work now.").doesNotContain("Fix the requested code");
        when(turns.list(repair.id())).thenReturn(ImmutableList.of(turn(repair.id(), NOW.plusSeconds(90)), current));
        assertThat(ownership.brief(continuing, current)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"author", "another-author"})
    void acceptsOnlyParentFromExactHeadRepository(String owner)
    {
        AgentTask parent = task(RepoRef.of(owner, "project")).withDevelopmentContinuation(true, NOW);
        openParent(parent);
        CiAutofixRun run = run(parent, FORK, Optional.of(parent.id().toString()));

        if (owner.equals(FORK.owner())) {
            ownership.insert(run);
            verify(store).insert(run);
        }
        else {
            assertThatThrownBy(() -> ownership.insert(run))
                    .isInstanceOf(CiAutofixConflictException.class).hasMessageContaining("does not belong to the development parent");
            verify(store, never()).insert(any());
        }
    }

    @Test
    void rejectsStandaloneAttachmentWhileForkSourceIsBusy()
    {
        AgentTask source = task(FORK).withDevelopmentContinuation(true, NOW);
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(source));
        when(tasks.find(source.id())).thenReturn(Optional.of(source));

        assertThatThrownBy(() -> ownership.insert(run(source, FORK, Optional.empty())))
                .isInstanceOf(CiAutofixConflictException.class).hasMessageContaining("still using this pull request branch");
        verify(store, never()).insert(any());
    }

    @Test
    void doesNotMatchBasePrToForkSourceInSamePhysicalClone()
    {
        AgentTask source = task(FORK).withDevelopmentContinuation(true, NOW);
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(source));
        CiAutofixRun run = run(source, BASE, Optional.empty());

        ownership.insert(run);

        verify(store).insert(run);
        verify(tasks, never()).find(any());
    }

    @Test
    void checksAdmissionAgainstSourceForkBranch()
    {
        AgentTask source = task(FORK);
        CiAutofixRun run = run(source, FORK, Optional.empty());
        when(store.findByActiveBranch("workspace", FORK.fullName(), run.scope().headRef())).thenReturn(Optional.of(run));

        assertThatThrownBy(() -> ownership.requireSourceAdmission(source)).isInstanceOf(AgentConflictException.class);
        verify(store).findByActiveBranch("workspace", FORK.fullName(), run.scope().headRef());
    }

    private static AgentTask task(RepoRef repository)
    {
        TaskId id = TaskId.random();
        TaskWorktree worktree = new TaskWorktree(id, "workspace", new RepositoryIdentity(repository.owner(), repository.repo()),
                Path.of("/tmp/ci-ownership").resolve(id.toString()), "bytequay/task/" + id, HEAD);
        return created(id, true, "Development", TitleSource.USER, AgentLaneId.CLAUDE_CLI, worktree, AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    }

    private static CiAutofixRun run(AgentTask source, RepoRef headRepository, Optional<String> parent)
    {
        return run(headRepository, parent, source.taskWorktree().orElseThrow().generatedBranch());
    }

    private static CiAutofixRun assignedRun(Optional<String> parent)
    {
        return run(FORK, parent, "existing-pr-branch");
    }

    private static CiAutofixRun run(RepoRef headRepository, Optional<String> parent, String headBranch)
    {
        return CiAutofixRun.create(CiAutofixRunId.random(), "fork-ci",
                new CiAutofixRun.Scope(PullRequestRef.of(BASE.owner(), BASE.repo(), 1), headRepository, "workspace", FORK, "author",
                        headBranch, "main", AgentLaneId.CLAUDE_CLI.toString(), parent),
                HEAD, HEAD, "b".repeat(40), new CiAutofixRun.Authorization(NOW), NOW);
    }

    private void assign(AgentTask source)
    {
        when(assignments.findByTaskId(source.id().toString())).thenReturn(Optional.of(new PullRequestTask(source.id().toString(), "workspace", BASE.fullName(), 1, "Assigned PR")));
    }

    private static AgentTurn turn(TaskId task, Instant createdAt)
    {
        TurnId id = TurnId.random();
        return AgentTurn.accepted(id, task, id.toString(), new AgentTurnSettings(
                Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ofMinutes(10), ImmutableList.of(), Optional.empty(), Optional.empty()), createdAt);
    }

    private static AgentEventEnvelope event(TaskId task, AgentTurn turn, long sequence, AgentEventPayload payload)
    {
        return new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), sequence, task, Optional.of(turn.id()), root(), turn.createdAt(), payload);
    }

    private void openParent(AgentTask parent)
    {
        TurnId id = TurnId.random();
        AgentTurn turn = AgentTurn.accepted(id, parent.id(), id.toString(), new AgentTurnSettings(
                Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ofMinutes(10), ImmutableList.of(), Optional.empty(), Optional.empty()), NOW);
        when(tasks.find(parent.id())).thenReturn(Optional.of(parent));
        when(turns.find(id)).thenReturn(Optional.of(turn));
        when(turns.list(parent.id())).thenReturn(ImmutableList.of(turn));
        AgentEventEnvelope input = new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), 1, parent.id(), Optional.of(id), root(), NOW,
                new AgentEventPayload.UserMessage("Fix the requested code", ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN));
        when(events.readMarked(eq(parent.id()), any())).thenAnswer(marked(ImmutableList.of(input)));
    }

    private static Answer<List<AgentEventEnvelope>> marked(List<AgentEventEnvelope> log)
    {
        return call -> {
            Set<LogMark> marks = call.getArgument(1);
            return log.stream().filter(event -> LogMark.of(event).filter(marks::contains).isPresent()).toList();
        };
    }
}
