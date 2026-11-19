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
package com.bytequay.persistence.sqlite.store;

import com.bytequay.agent.core.AgentApproval;
import com.bytequay.agent.core.AgentAttention;
import com.bytequay.agent.core.AgentEventPayload.ApprovalOutcome;
import com.bytequay.agent.core.AgentMetrics;
import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTurn;
import com.bytequay.agent.core.AgentTurnSettings;
import com.bytequay.agent.core.ApprovalDecision;
import com.bytequay.agent.core.ApprovalId;
import com.bytequay.agent.core.ApprovalRequest;
import com.bytequay.agent.core.DevelopmentTurnOrigin;
import com.bytequay.agent.core.RepositoryIdentity;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TaskSummary;
import com.bytequay.agent.core.TurnId;
import com.bytequay.agent.core.TurnState;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.core.store.AgentAttentionStore;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.core.store.AgentTurnStore;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.agent.spi.DevelopmentResultReport;
import com.bytequay.agent.spi.ProviderAgentEventSource;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.bytequay.agent.spi.ProviderTurnRef;
import com.bytequay.core.domain.RuleAuthorization;
import com.bytequay.core.review.AgentReview;
import com.bytequay.core.review.AgentReviewStore;
import com.bytequay.core.review.ReviewRun;
import com.bytequay.core.review.ReviewStep;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static com.bytequay.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestSqliteAgentAttentionStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant NOW = Instant.parse("2026-09-01T00:00:00Z");

    @Autowired
    private AgentAttentionStore attention;
    @Autowired
    private AgentApprovalStore approvals;
    @Autowired
    private AgentTaskStore tasks;
    @Autowired
    private AgentTurnStore turns;
    @Autowired
    private AgentReviewStore reviews;
    @Autowired
    private EntityManager entityManager;

    @Test
    void pagesScopedDecisionHeadersWithoutLoadingApprovalBodies()
    {
        AgentTask watched = task("watched");
        AgentTask other = task("other");
        AgentApproval pending = approval(watched, NOW.minusSeconds(60));
        AgentApproval resolved = approval(watched, NOW.minusSeconds(10));
        approvals.insert(pending);
        approvals.insert(resolved);
        approvals.insert(approval(other, NOW));
        approvals.resolve(resolved.request().id(), new ApprovalDecision(resolved.request().id(), ApprovalDecision.Decision.ALLOW,
                Optional.empty(), false, NOW, false), ApprovalOutcome.ALLOWED);
        entityManager.flush();
        entityManager.createQuery("UPDATE AgentApprovalEntity SET requestJson = 'not JSON'").executeUpdate();
        entityManager.clear();
        assertThat(attention.decisions(ImmutableSet.of("watched"), NOW.minusSeconds(300), NOW.minusSeconds(3600), 1))
                .extracting(AgentAttention::id).containsExactly(pending.request().id().toString());
        assertThat(attention.decisions(ImmutableSet.of("watched"), NOW.minusSeconds(300), NOW.minusSeconds(3600), 201))
                .extracting(AgentAttention::outcome).containsExactly(Optional.empty(), Optional.of(ApprovalOutcome.ALLOWED));
        assertThat(attention.decisions(ImmutableSet.of(), NOW, NOW, 1)).isEmpty();
        assertThatThrownBy(() -> attention.decisions(ImmutableSet.of("watched"), NOW, NOW, 202)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void listsTheRequestsAPersonAllowedButNotARulesAllow()
    {
        AgentTask watched = task("watched");
        AgentApproval allowed = approval(watched, NOW.minusSeconds(60));
        AgentApproval denied = approval(watched, NOW.minusSeconds(50));
        AgentApproval earlier = approval(watched, NOW.minus(Duration.ofDays(2)));
        AgentApproval elsewhere = approval(task("other"), NOW.minusSeconds(40));
        AgentApproval pending = approval(watched, NOW.minusSeconds(30));
        ImmutableList.of(allowed, denied, earlier, elsewhere, pending).forEach(approvals::insert);
        resolve(allowed, ApprovalDecision.Decision.ALLOW, NOW.minusSeconds(20), ApprovalOutcome.ALLOWED);
        resolve(denied, ApprovalDecision.Decision.DENY, NOW.minusSeconds(20), ApprovalOutcome.DENIED);
        resolve(earlier, ApprovalDecision.Decision.ALLOW, NOW.minus(Duration.ofDays(2)), ApprovalOutcome.ALLOWED);
        resolve(elsewhere, ApprovalDecision.Decision.ALLOW, NOW.minusSeconds(20), ApprovalOutcome.ALLOWED);
        AgentApproval byRule = approval(watched, NOW.minusSeconds(10));
        approvals.insert(new AgentApproval(byRule.request(), Optional.of(new ApprovalDecision(byRule.request().id(), ApprovalDecision.Decision.ALLOW, Optional.empty(), false,
                ImmutableMap.of(), NOW.minusSeconds(10), false, Optional.of(new RuleAuthorization("rule-1", "Reads", 1)))), Optional.of(ApprovalOutcome.ALLOWED)));
        entityManager.flush();
        entityManager.clear();
        assertThat(attention.answered(ImmutableSet.of("watched"), NOW.minus(Duration.ofDays(1)))).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(allowed.request().id().toString());
            assertThat(row.taskId()).isEqualTo(watched.id());
            assertThat(row.title()).isEqualTo("Fixture task");
            assertThat(row.resolvedAt()).contains(NOW.minusSeconds(20));
        });
        assertThat(attention.answered(ImmutableSet.of(), NOW.minus(Duration.ofDays(1)))).isEmpty();
    }

    @Test
    void pagesLatestResultIdentitiesAndTerminalFallbackWithoutReadingAnyResultBody()
    {
        AgentTask watched = task("watched");
        AgentTask other = task("other");
        AgentTask fallback = task("watched");
        AgentTask expired = task("watched");
        AgentTurn older = result(watched, NOW.minusSeconds(30), Optional.empty());
        AgentTurn latest = result(watched, NOW.minusSeconds(10), Optional.empty());
        result(watched, NOW, Optional.of(new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.REFINE_SUMMARY, latest.id())));
        result(other, NOW, Optional.empty());
        AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
                ImmutableList.of(), Optional.empty(), Optional.empty());
        turns.insert(AgentTurn.accepted(TurnId.random(), watched.id(), "unfinished-result", settings, NOW.plusSeconds(1))
                .withDevelopmentResult(new DevelopmentResultReport(true, Optional.of("unfinished result"))));
        TaskSummary summary = new TaskSummary("private result", Optional.empty(), AgentMetrics.empty(), Optional.empty(), ImmutableList.of());
        tasks.update(fallback.complete(summary, NOW, NOW.plus(Duration.ofDays(30))));
        tasks.update(expired.complete(summary, NOW.minus(Duration.ofDays(9)), NOW.plus(Duration.ofDays(30))));
        entityManager.flush();
        entityManager.createNativeQuery("UPDATE agent_turn SET development_result = 'not JSON'").executeUpdate();
        entityManager.createQuery("UPDATE AgentTaskEntity SET summaryJson = 'not JSON' WHERE summaryJson IS NOT NULL").executeUpdate();
        entityManager.clear();
        assertThat(attention.results(ImmutableSet.of("watched"), NOW.minus(Duration.ofDays(7)), 201))
                .extracting(AgentAttention::id).containsExactly(fallback.id().toString(), latest.id().toString()).doesNotContain(older.id().toString());
        assertThat(attention.results(ImmutableSet.of("watched"), NOW.minus(Duration.ofDays(7)), 1)).hasSize(1);
        assertThat(attention.results(ImmutableSet.of(), NOW, 1)).isEmpty();
    }

    @Test
    void listsAReviewVerdictAsItsTasksLatestTurnWhenTheRunEnded()
    {
        AgentTask reviewed = task("watched");
        AgentTask pending = task("watched");
        finished(reviewed, NOW.minusSeconds(60));
        AgentTurn latest = finished(reviewed, NOW.minusSeconds(30));
        finished(pending, NOW.minusSeconds(20));
        AgentReview review = reviews.insertReview(review("reviewed", reviewed));
        ReviewRun run = reviews.insertRun(run("verdict", review.id(), latest));
        reviews.acceptRun(review.withLatestCompletedRun(run.id(), NOW), run.ended(ReviewRun.State.ACCEPTED, Optional.empty(), NOW.minusSeconds(5)));
        reviews.insertRun(run("unfinished", reviews.insertReview(review("pending", pending)).id(), latest));
        entityManager.flush();
        entityManager.clear();
        assertThat(attention.results(ImmutableSet.of("watched"), NOW.minus(Duration.ofDays(7)), 201)).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(latest.id().toString());
            assertThat(row.taskId()).isEqualTo(reviewed.id());
            assertThat(row.turnId()).contains(latest.id());
            assertThat(row.occurredAt()).isEqualTo(NOW.minusSeconds(5));
        });
        assertThat(attention.results(ImmutableSet.of("watched"), NOW, 201)).isEmpty();
    }

    private AgentTask task(String workspace)
    {
        AgentTask task = created(TaskId.random(), Optional.of(workspace), true, "Fixture task", AgentLaneId.CODEX_CLI,
                new RepositoryIdentity("example", "project"), Path.of("/tmp/fixture-task"), AgentPermissionPolicy.AUTO, NOW.minus(Duration.ofDays(10)));
        tasks.insert(task);
        return task;
    }

    private AgentApproval approval(AgentTask task, Instant requested)
    {
        ProviderApprovalRequest request = new ProviderApprovalRequest(ProviderApprovalRequest.Kind.OTHER, "Decision", "private approval body",
                ImmutableList.of(), ImmutableList.of(ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.DENY), false,
                new ProviderAgentEventSource(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()), requested);
        return AgentApproval.pending(new ApprovalRequest(ApprovalId.random(), task.id(), TurnId.random(), request, requested));
    }

    private void resolve(AgentApproval approval, ApprovalDecision.Decision decision, Instant at, ApprovalOutcome outcome)
    {
        approvals.resolve(approval.request().id(), new ApprovalDecision(approval.request().id(), decision, Optional.empty(), false, at, false), outcome);
    }

    private AgentTurn result(AgentTask task, Instant at, Optional<DevelopmentTurnOrigin> origin)
    {
        AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
                ImmutableList.of(), Optional.empty(), Optional.empty());
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), at.toString(), settings, at);
        if (origin.isPresent()) {
            turn = turn.withDevelopmentOrigin(origin.orElseThrow());
        }
        turn = turn.markDeliveryStarted(at).running(new ProviderTurnRef(at.toString()), Optional.empty())
                .withDevelopmentResult(new DevelopmentResultReport(true, Optional.of("private result body")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), at);
        turns.insert(turn);
        return turn;
    }

    private AgentTurn finished(AgentTask task, Instant at)
    {
        AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
                ImmutableList.of(), Optional.empty(), Optional.empty());
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), at.toString(), settings, at).markDeliveryStarted(at)
                .running(new ProviderTurnRef(at.toString()), Optional.empty()).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), at);
        turns.insert(turn);
        return turn;
    }

    private static AgentReview review(String id, AgentTask task)
    {
        return new AgentReview(id, task.workspaceId().orElseThrow(), "example/project", OptionalInt.of(7), OptionalLong.empty(), task.id().toString(), Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.empty(), Optional.empty(), 0, NOW, NOW, Optional.empty(), Optional.empty());
    }

    private static ReviewRun run(String id, String reviewId, AgentTurn turn)
    {
        String sha = "3".repeat(40);
        return new ReviewRun(id, reviewId, 1, ReviewRun.Scope.FULL, "main", "0".repeat(40), "1".repeat(40), sha, Optional.empty(), Optional.empty(),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(turn.id().toString()), ReviewRun.State.RUNNING, Optional.empty(), Optional.empty(),
                Optional.empty(), ImmutableList.of(ReviewStep.initial()), false, ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0,
                NOW.minusSeconds(40), NOW.minusSeconds(40), Optional.empty());
    }
}
