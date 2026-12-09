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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.review.ReviewCommit;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;
import io.github.shiftinglabs.shifting.core.review.ReviewTokens;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteAgentReviewStoreUpgrade
        extends AbstractTestSqliteStore
{
    private static final String DATABASE_URL = newDatabaseUrl("shifting-agent-review-upgrade-");
    private static final Instant NOW = Instant.parse("2026-11-01T00:00:00Z");
    private static final String HEAD_SHA = "3".repeat(40);

    @Autowired
    private SqliteAgentReviewStore store;

    @Autowired
    private EntityManager entities;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry)
    {
        createRunTableBeforeChosenCommits();
        registerSqliteProperties(registry, DATABASE_URL, "update");
    }

    @Test
    void persistsChosenCommitsScopeAfterSchemaUpdate()
    {
        ReviewRun run = new ReviewRun("run-commits", "review-1", 1, ReviewRun.Scope.COMMITS, "main", "0".repeat(40), "1".repeat(40), HEAD_SHA, Optional.empty(),
                Optional.empty(), ImmutableList.of(new ReviewCommit(HEAD_SHA, "Add the chosen commit", "octocat")), ImmutableList.of(), ImmutableList.of("turn-1"),
                ReviewRun.State.RUNNING, Optional.empty(), Optional.empty(), ImmutableList.of(ReviewStep.initial()), false, ImmutableMap.of(),
                ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW, NOW, Optional.empty());

        store.insertRun(run);
        entities.flush();
        entities.clear();

        assertThat(store.findRun(run.id())).contains(run);
    }

    @Test
    void readsARunThatKeptNoHelperTokensAsHavingUsedNone()
    {
        ReviewRun run = store.insertRun(new ReviewRun("run-before-tokens", "review-1", 3, ReviewRun.Scope.FULL, "main", "0".repeat(40), "1".repeat(40), HEAD_SHA,
                Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of("turn-4"), ReviewRun.State.RUNNING, Optional.empty(),
                Optional.empty(), ImmutableList.of(ReviewStep.initial()), false, ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW, NOW,
                Optional.empty()).withHelperTokensAdded(new ReviewTokens(10, 4, 2)));
        entities.flush();
        // What a released version stored: no column for the helper sessions' tokens.
        entities.createNativeQuery("update agent_review_run set helper_tokens_json = null where id = 'run-before-tokens'").executeUpdate();
        entities.clear();

        assertThat(store.findRun(run.id()).orElseThrow().helperTokens()).isEqualTo(ReviewTokens.NONE);
    }

    @Test
    void readsAndUpdatesARunThatOnlyExplainedTheChangeAndAQuestionOnItsCard()
    {
        ReviewRun run = store.insertRun(new ReviewRun("run-explained", "review-1", 2, ReviewRun.Scope.FULL, "main", "0".repeat(40), "1".repeat(40), HEAD_SHA,
                Optional.empty(), Optional.empty(), ImmutableList.of(new ReviewCommit(HEAD_SHA, "Reorder the steps", "octocat")), ImmutableList.of(),
                ImmutableList.of("turn-2"), ReviewRun.State.RUNNING, Optional.empty(), Optional.empty(),
                ImmutableList.of(new ReviewStep(1, ReviewStep.Kind.EXPLAIN, false, Optional.empty(), Optional.empty())), false, ImmutableMap.of(),
                ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW, NOW, Optional.empty()));
        store.insertMessage(new ReviewMessage("question", "review-1", Optional.empty(), ReviewMessage.Author.USER, "Why this order?", 2, run.id(),
                Optional.empty(), Optional.empty(), 0, NOW, Optional.empty()));
        entities.flush();
        // What a released version stored beside them.
        entities.createNativeQuery("update agent_review_run set summary_json = :json where id = 'run-explained'")
                .setParameter("json", "{\"revision\":2,\"purpose\":\"Reorder the steps\",\"commits\":[],\"combinedResult\":\"\",\"evidence\":null,\"criticalFindingIds\":[]}")
                .executeUpdate();
        entities.createNativeQuery("update agent_review_message set card_id = 'run-explained:purpose' where id = 'question'").executeUpdate();
        entities.clear();

        ReviewRun stored = store.findRun(run.id()).orElseThrow();
        assertThat(stored.explanationOnly()).isTrue();
        ReviewRun ended = store.updateRun(stored.ended(ReviewRun.State.INCOMPLETE, Optional.of("Nothing continues it"), NOW.plusSeconds(1)));
        ReviewMessage question = store.listMessages("review-1").getFirst();
        assertThat(question.findingId()).isEmpty();
        ReviewMessage delivered = store.updateMessage(new ReviewMessage(question.id(), question.reviewId(), question.findingId(), question.author(), question.body(),
                question.targetRevision(), question.runId(), Optional.of("turn-3"), Optional.empty(), question.version(), question.createdAt(), Optional.empty()));
        entities.flush();
        entities.clear();

        assertThat(store.findRun(run.id())).contains(ended.withVersion(ended.version()));
        assertThat(store.findRun(run.id()).orElseThrow().active()).isFalse();
        assertThat(store.findMessage("question").orElseThrow().turnId()).isEqualTo(delivered.turnId());
    }

    // The review tables as Hibernate created them for a released version: before reviews could cover chosen commits, and while a run kept the
    // reviewer's own explanation of the change and a question could be asked on one of its cards.
    private static void createRunTableBeforeChosenCommits()
    {
        try (var connection = DriverManager.getConnection(DATABASE_URL);
                var statement = connection.createStatement()) {
            statement.execute("""
                    create table agent_review_run (id varchar(255) not null, base_ref varchar(255) not null, base_sha varchar(255) not null,
                        commits_json TEXT not null, completion_repair_used boolean not null, coverage_json TEXT, created_at varchar(255) not null,
                        diff_json TEXT not null, ended_at varchar(255), evidence_json TEXT not null, head_sha varchar(255) not null, investigation_json TEXT,
                        merge_base_sha varchar(255) not null, operations_json TEXT not null, ordinal integer not null, outcome TEXT, prior_head_sha varchar(255),
                        review_id varchar(255) not null, scope varchar(255) not null check (scope in ('FULL','INCREMENTAL')),
                        state varchar(255) not null check (state in ('RUNNING','ACCEPTED','INCOMPLETE','STOPPED','FAILED')), steps_json TEXT,
                        summary_json TEXT, turn_ids_json TEXT not null, updated_at varchar(255) not null, version bigint not null,
                        worktree_tree_sha varchar(255), primary key (id))
                    """);
            statement.execute("""
                    create table agent_review_message (id varchar(255) not null, author varchar(255) not null check (author in ('USER','AGENT')),
                        body TEXT not null, card_id varchar(255), created_at varchar(255) not null, developer_task_id varchar(255), finding_id varchar(255),
                        queued_input_id varchar(255), review_id varchar(255) not null, run_id varchar(255) not null, target_revision integer not null,
                        turn_id varchar(255), version bigint not null, primary key (id))
                    """);
        }
        catch (SQLException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
}
