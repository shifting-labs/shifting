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
package io.github.shiftinglabs.shifting.app.agent;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessageKind;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessagePhase;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.agent.RelatedPullRequests.Item;
import io.github.shiftinglabs.shifting.app.agent.RelatedPullRequests.Ref;
import io.github.shiftinglabs.shifting.app.agent.RelatedPullRequests.Relation;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.TaskPullRequestLink;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.TaskPullRequestLinkStore;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestRelatedPullRequests
{
    @Test
    void readsUrlsQualifiedAndBareReferencesButNotPathsOrHeadings()
    {
        assertThat(RelatedPullRequests.references(
                "See https://github.com/upstream/engine/pull/47755, owner/repo#12 and #912; not a/b/c#3, ##4 or issue#5", "acme/engine-internal"))
                .containsExactly(new Ref("upstream/engine", 47755), new Ref("owner/repo", 12), new Ref("acme/engine-internal", 912));
    }

    @Test
    void listsThisTaskThenTheTasksItStartedThenTheTaskThatStartedIt()
    {
        AgentTaskService tasks = mock(AgentTaskService.class);
        RelatedWorkspaceWork work = mock(RelatedWorkspaceWork.class);
        TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
        TaskLogStore logs = mock(TaskLogStore.class);
        TaskId taskId = TaskId.random();
        AgentTask task = created(taskId, Optional.of("internal"), true, "Backport", AgentLaneId.CODEX_CLI, new RepositoryIdentity("acme", "engine-internal"),
                Path.of("/tmp/internal"), new AgentTaskDefaults(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO), Instant.EPOCH);
        when(tasks.getInteractive("internal", taskId)).thenReturn(task);
        when(ownership.repository("internal")).thenReturn(RepoRef.of("acme", "engine-internal"));
        when(ownership.linkedPullRequest(any())).thenReturn(Optional.empty());
        var upstreamPr = new RelatedWorkspaceWork.LinkedPullRequest(48210, "Cover the empty probe side", "open", true, Optional.empty(), Optional.empty());
        when(work.list("internal")).thenReturn(ImmutableList.of(
                view(taskId.toString(), "upstream/engine", "target-1", "UPSTREAM", Optional.of(upstreamPr)),
                view(taskId.toString(), "acme/engine-analytics", "target-2", "DOWNSTREAM", Optional.empty()),
                view("someone-else", "acme/other", "target-3", "DEPENDENCY", Optional.empty()),
                // A suggestion nobody started has no task to list.
                view(taskId.toString(), "acme/engine-internal", "target-4", "SUGGESTED")));
        var sourcePr = new RelatedWorkspaceWork.LinkedPullRequest(912, "Backport the fix", "open", false, Optional.empty(), Optional.empty());
        RelatedWorkspaceWork.View incoming = view("source-task", "acme/engine-internal", taskId.toString(), "UPSTREAM", Optional.empty());
        when(work.incoming("internal", taskId.toString())).thenReturn(Optional.of(new RelatedWorkspaceWork.View(incoming.sourceWorkspaceId(), "acme/engine-source",
                incoming.sourceTaskId(), "Backport the fix", incoming.sourceTurnId(), incoming.targetTaskId(), incoming.targetWorkspaceId(), incoming.targetTitle(),
                incoming.repository(), incoming.kind(), incoming.purpose(), incoming.question(), incoming.revision(), incoming.commit(), incoming.state(),
                incoming.turnId(), incoming.result(), incoming.limitation(), incoming.createdAt(), false, Optional.of("UPSTREAM"), Optional.of(sourcePr), Optional.empty(),
                incoming.linkId(), false, false, Optional.empty())));
        when(logs.lastSequence(taskId)).thenReturn(0L);

        var items = new RelatedPullRequests(tasks, work, ownership, mock(PullRequestStore.class), mock(PullRequestService.class), logs,
                mock(TaskPullRequestLinkStore.class), Clock.systemUTC())
                .list("internal", taskId.toString());

        assertThat(items).extracting(Item::relation).containsExactly(Relation.STARTED_FROM_HERE, Relation.STARTED_FROM_HERE, Relation.STARTED_THIS);
        assertThat(items.get(0).pullRequest()).contains(upstreamPr);
        assertThat(items.get(1).pullRequest()).isEmpty();
        assertThat(items.get(1).task()).map(RelatedPullRequests.TaskRef::state).contains("RUNNING");
        // The task that started this one sits downstream of it when this one is upstream of that.
        assertThat(items.get(2).direction()).contains("DOWNSTREAM");
        assertThat(items.get(2).pullRequest()).contains(sourcePr);
    }

    @Test
    void listsLinksLastSkippingOnesAlreadyListedAndKeepsUnstoredOnesByNumber()
    {
        AgentTaskService tasks = mock(AgentTaskService.class);
        RelatedWorkspaceWork work = mock(RelatedWorkspaceWork.class);
        TaskLogStore logs = mock(TaskLogStore.class);
        TaskPullRequestLinkStore links = mock(TaskPullRequestLinkStore.class);
        TaskId taskId = TaskId.random();
        AgentTask task = created(taskId, Optional.of("internal"), true, "Backport", AgentLaneId.CODEX_CLI, new RepositoryIdentity("acme", "engine-internal"),
                Path.of("/tmp/internal"), new AgentTaskDefaults(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO), Instant.EPOCH);
        when(tasks.getInteractive("internal", taskId)).thenReturn(task);
        when(work.list("internal")).thenReturn(ImmutableList.of(
                view(taskId.toString(), "upstream/engine", "target-1", "UPSTREAM", Optional.of(
                        new RelatedWorkspaceWork.LinkedPullRequest(48210, "Cover the empty probe side", "open", true, Optional.empty(), Optional.empty())))));
        when(work.incoming("internal", taskId.toString())).thenReturn(Optional.empty());
        when(links.list(taskId.toString())).thenReturn(ImmutableList.of(
                new TaskPullRequestLink(taskId.toString(), "upstream/engine", 48210, Instant.EPOCH),
                new TaskPullRequestLink(taskId.toString(), "acme/engine-internal", 905, Instant.EPOCH)));

        TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
        when(ownership.repository("internal")).thenReturn(RepoRef.of("acme", "engine-internal"));
        var items = new RelatedPullRequests(tasks, work, ownership, mock(PullRequestStore.class), mock(PullRequestService.class), logs, links,
                Clock.systemUTC()).list("internal", taskId.toString());

        assertThat(items).extracting(Item::relation).containsExactly(Relation.STARTED_FROM_HERE, Relation.LINKED);
        assertThat(items.get(1).pullRequest()).map(RelatedWorkspaceWork.LinkedPullRequest::title).contains("acme/engine-internal#905");
        assertThat(items.get(1).pullRequest()).map(RelatedWorkspaceWork.LinkedPullRequest::state).contains("unknown");
    }

    @Test
    void readsTheUsersBareMentionsInTheWorkspaceRepositoryNotTheForkOrTheAgentsAnswers()
    {
        AgentTaskService tasks = mock(AgentTaskService.class);
        RelatedWorkspaceWork work = mock(RelatedWorkspaceWork.class);
        TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
        PullRequestStore store = mock(PullRequestStore.class);
        TaskLogStore logs = mock(TaskLogStore.class);
        TaskId taskId = TaskId.random();
        AgentTask task = created(taskId, Optional.of("internal"), true, "Fix", AgentLaneId.CODEX_CLI, new RepositoryIdentity("someone", "engine"),
                Path.of("/tmp/internal"), new AgentTaskDefaults(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO), Instant.EPOCH);
        when(tasks.getInteractive("internal", taskId)).thenReturn(task);
        when(ownership.repository("internal")).thenReturn(RepoRef.of("upstream", "engine"));
        when(work.list("internal")).thenReturn(ImmutableList.of());
        when(work.incoming("internal", taskId.toString())).thenReturn(Optional.empty());
        when(logs.lastSequence(taskId)).thenReturn(2L);
        when(logs.readMarked(eq(taskId), any())).thenAnswer(marked(ImmutableList.of(
                event(taskId, 1, new AgentEventPayload.UserMessage("Build on #77", ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN)),
                event(taskId, 2, new AgentEventPayload.AssistantMessage(MessageKind.ANSWER, MessagePhase.FINAL, "Skipped the issue that has open PR #78")))));

        new RelatedPullRequests(tasks, work, ownership, store, mock(PullRequestService.class), logs, mock(TaskPullRequestLinkStore.class), Clock.systemUTC())
                .list("internal", taskId.toString());

        verify(store).findIdByRepoAndNumber("upstream/engine", 77);
        verify(store, never()).findIdByRepoAndNumber("upstream/engine", 78);
    }

    private static AgentEventEnvelope event(TaskId taskId, long sequence, AgentEventPayload payload)
    {
        return new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), sequence, taskId, Optional.empty(), AgentEventSource.root(),
                Instant.EPOCH, payload);
    }

    private static RelatedWorkspaceWork.View view(String sourceTaskId, String repository, String targetTaskId, String direction,
            Optional<RelatedWorkspaceWork.LinkedPullRequest> pullRequest)
    {
        return new RelatedWorkspaceWork.View("internal", "acme/engine-internal", sourceTaskId, "Source", "turn", targetTaskId, "target-workspace",
                "Target", repository, "FORK", "FIX", "Question", "default branch", Optional.empty(), "RUNNING", Optional.empty(), Optional.empty(),
                Optional.empty(), Instant.EPOCH, false, Optional.of(direction), Optional.empty(), pullRequest, targetTaskId, false, false, Optional.empty());
    }

    private static RelatedWorkspaceWork.View view(String sourceTaskId, String repository, String linkId, String state)
    {
        return new RelatedWorkspaceWork.View("internal", "acme/engine-internal", sourceTaskId, "Source", "turn", null, "internal",
                "Not started", repository, "SAME", "FIX", "Question", "default branch", Optional.empty(), state, Optional.empty(), Optional.empty(),
                Optional.empty(), Instant.EPOCH, false, Optional.empty(), Optional.empty(), Optional.empty(), linkId, false, false, Optional.empty());
    }

    private static Answer<List<AgentEventEnvelope>> marked(List<AgentEventEnvelope> log)
    {
        return call -> {
            Set<LogMark> marks = call.getArgument(1);
            return log.stream().filter(event -> LogMark.of(event).filter(marks::contains).isPresent()).toList();
        };
    }
}
