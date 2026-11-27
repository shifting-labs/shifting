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
package io.github.shiftinglabs.shifting.app.web.agent;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.discussion.ReviewFixReply;
import io.github.shiftinglabs.shifting.core.discussion.ReviewFixStore;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.IssueTask;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueTask;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.merge.AutoMerge;
import io.github.shiftinglabs.shifting.core.merge.AutoMergeStore;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import org.hibernate.BaseSessionEventListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = "spring.jpa.properties.hibernate.session.events.auto=io.github.shiftinglabs.shifting.app.web.agent.TestAgentTaskListQueries$QueryCounter")
class TestAgentTaskListQueries
        extends AbstractTestAgentHttpApi
{
    @Autowired
    private AgentController controller;

    @Autowired
    private AgentTaskStore taskStore;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void queryCountDoesNotGrowWithTheTaskPage(boolean finishedCi, @Autowired CiAutofixStore ci)
    {
        for (int index = 0; index < 100; index++) {
            AgentTask task = task("Task " + index, Instant.EPOCH.plusSeconds(index));
            taskStore.insert(task);
            if (finishedCi) {
                ci.insert(finishedCi(task, CiAutofixRunId.random(), task.createdAt()));
            }
        }
        int one = queries(1);
        int hundred = queries(100);
        System.out.printf("Task-list SQL statements (finished CI = %s): 1 task = %d, 100 tasks = %d%n", finishedCi, one, hundred);
        assertThat(one).isPositive();
        assertThat(hundred).isEqualTo(one);
    }

    private AgentTask task(String title, Instant now)
    {
        TaskId id = TaskId.random();
        TaskWorktree tree = new TaskWorktree(id, workspaceId, RepositoryIdentity.valueOf(REPOSITORY), repository.resolve(id.toString()), "bytequay/task/" + id, "a".repeat(40));
        return AgentTask.created(id, true, Optional.empty(), title, TitleSource.USER, AgentLaneId.CODEX_CLI, tree,
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), now);
    }

    @Test
    void populatedListMatchesTheIndividualTask(@Autowired AgentTurnStore turnStore, @Autowired IssueDevelopmentStore issues, @Autowired JiraIssueTaskStore jiraTasks,
            @Autowired ReviewFixStore fixes, @Autowired AutoMergeStore merges, @Autowired CiAutofixStore ci)
    {
        Instant now = Instant.now();
        AgentTask active = task("Shared source", now);
        String id = active.id().toString();
        TurnId turnId = TurnId.random();
        AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
                ImmutableList.of(), Optional.empty(), Optional.empty());
        AgentMetrics current = new AgentMetrics(120, 10, 30, Optional.of(new BigDecimal("0.25")), Duration.ofSeconds(3));
        taskStore.insert(active.claimWorktreeMutation(WorktreeMutationClaim.turn(turnId, now), now));
        turnStore.insert(AgentTurn.accepted(turnId, active.id(), "start", settings, now).withMetrics(current));

        long issueId = NEXT_REPOSITORY_ID.incrementAndGet();
        var hosted = new HostedIssueSource("github.com", issueId, REPOSITORY, 2, "https://github.com/" + REPOSITORY + "/issues/2", "Issue", "", now);
        issues.insertTask(new IssueTask(id, workspaceId, hosted, Optional.empty(), now));
        var ticket = new JiraIssueSource("connection", "cloud", id, "TEST-2", "https://jira.example/browse/TEST-2", "Ticket", "", now);
        jiraTasks.insert(new JiraIssueTask(id, workspaceId, ticket, "Jira instructions", now));
        fixes.insertIfAbsent(ReviewFixReply.requested(id, REPOSITORY, 2, 1, 3, "requested", now));
        String head = "b".repeat(40);
        merges.save(AutoMerge.waiting(id, head, "Waiting for checks"));
        CiAutofixRunId latest = CiAutofixRunId.random();
        ci.insert(finishedCi(active, CiAutofixRunId.random(), now.minusSeconds(1)));
        ci.insert(finishedCi(active, latest, now));
        ci.insert(finishedCi(active, CiAutofixRunId.random(), now));

        var row = controller.listTasks(workspaceId, 100).getFirst();
        assertThat(row).isEqualTo(controller.getTask(id, workspaceId));
        assertThat(row.metrics()).isEqualTo(current);
        assertThat(row.issueSource().orElseThrow().initialTurnId()).contains(turnId.toString());
        assertThat(row.jiraSource().orElseThrow().initialTurnId()).contains(turnId.toString());
        assertThat(row.reviewFix().orElseThrow().waiting()).isOne();
        assertThat(row.autoMerge().orElseThrow().state()).isEqualTo("WAITING");
        assertThat(row.developmentCi().orElseThrow().runId()).isEqualTo(latest.toString());
    }

    private CiAutofixRun finishedCi(AgentTask task, CiAutofixRunId runId, Instant created)
    {
        RepoRef repo = RepoRef.of("bytequay", "agent-e2e");
        String head = "b".repeat(40);
        var scope = new CiAutofixRun.Scope(new PullRequestRef(repo.owner(), repo.repo(), 2), repo, workspaceId, repo, "author",
                "branch-" + runId, "main", "codex", Optional.of(task.id().toString()));
        return CiAutofixRun.create(runId, "ci-" + runId, scope, head, head, head, new CiAutofixRun.Authorization(created), created)
                .finish(CiAutofixRun.FinishReason.CANCELLED, "Stopped", created);
    }

    private int queries(int limit)
    {
        AtomicInteger count = new AtomicInteger();
        QueryCounter.current.set(count);
        try {
            var rows = controller.listTasks(workspaceId, limit);
            assertThat(rows).hasSize(limit);
            assertThat(rows.getFirst().title()).isEqualTo("Task 99");
            return count.get();
        }
        finally {
            QueryCounter.current.remove();
        }
    }

    public static class QueryCounter
            extends BaseSessionEventListener
    {
        private static final ThreadLocal<AtomicInteger> current = new ThreadLocal<>();

        @Override
        public void jdbcPrepareStatementStart()
        {
            Optional.ofNullable(current.get()).ifPresent(AtomicInteger::incrementAndGet);
        }
    }
}
