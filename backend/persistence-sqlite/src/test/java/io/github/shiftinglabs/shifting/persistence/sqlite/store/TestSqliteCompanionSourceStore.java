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
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.core.domain.AssistantConversation;
import io.github.shiftinglabs.shifting.core.domain.CompanionSourceDeletion;
import io.github.shiftinglabs.shifting.core.store.CompanionSourceStore.Publication;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.transaction.TestTransaction;

import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.core.domain.CompanionSourceDeletion.RETENTION_MILLIS;
import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteCompanionSourceStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final String ACCOUNT = "a".repeat(64);
    private static final String OTHER_ACCOUNT = "b".repeat(64);

    @Autowired
    private SqliteCompanionSourceStore store;
    @Autowired
    private SqliteCompanionSources sources;
    @Autowired
    private SqliteAgentTaskStore tasks;
    @Autowired
    private SqliteAssistantStore conversations;
    @Autowired
    private EntityManager entities;

    @Test
    void actualTaskDeletionPreservesOnlyIdentityAndDoesNotRepeat()
    {
        var before = store.current();
        TaskId id = TaskId.random();
        tasks.insert(created(id, Optional.of("fixture-workspace"), true, "Private result must not enter the journal", AgentLaneId.CODEX_CLI,
                new RepositoryIdentity("example", "project"), Path.of("/tmp/fixture-task"), AgentPermissionPolicy.AUTO, Instant.now()));
        tasks.delete(id);
        tasks.delete(id);
        var markers = store.awaitingPublication(ACCOUNT, Instant.now().toEpochMilli(), 32);
        assertThat(markers).hasSize(1);
        var marker = markers.getFirst();
        assertThat(marker.kind()).isEqualTo(CompanionSourceDeletion.Kind.TASK);
        assertThat(marker.sourceId()).isEqualTo(id.toString());
        assertThat(marker.source().epoch()).isEqualTo(before.epoch());
        assertThat(marker.source().revision()).isEqualTo(before.revision() + 1);
        assertThat(tasks.find(id)).isEmpty();
    }

    @Test
    void conversationRetentionRecordsEachActuallyRemovedSource()
    {
        String old = UUID.randomUUID().toString();
        String recent = UUID.randomUUID().toString();
        Instant now = Instant.now();
        conversations.save(AssistantConversation.start(old, "Old conversation", now.minusSeconds(86400)));
        conversations.save(AssistantConversation.start(recent, "Current conversation", now));
        conversations.deleteBefore(now.minusSeconds(3600), LocalDate.MIN);
        assertThat(store.awaitingPublication(ACCOUNT, now.toEpochMilli() + 1000, 32)).singleElement().satisfies(marker -> {
            assertThat(marker.kind()).isEqualTo(CompanionSourceDeletion.Kind.CONVERSATION);
            assertThat(marker.sourceId()).isEqualTo(old);
            assertThat(marker.workspaceId()).isEmpty();
        });
        assertThat(conversations.find(old)).isEmpty();
        assertThat(conversations.find(recent)).isPresent();
    }

    @Test
    void deletionAndSequenceRollBackWithTheSourceTransaction()
    {
        String id = UUID.randomUUID().toString();
        Instant now = Instant.now();
        conversations.save(AssistantConversation.start(id, "Retained after rollback", now));
        var before = store.current();
        TestTransaction.flagForCommit();
        TestTransaction.end();
        TestTransaction.start();
        conversations.deleteBefore(now.plusSeconds(1), LocalDate.MIN);
        assertThat(store.current().revision()).isEqualTo(before.revision() + 1);
        assertThat(conversations.find(id)).isEmpty();
        TestTransaction.flagForRollback();
        TestTransaction.end();
        TestTransaction.start();
        assertThat(conversations.find(id)).isPresent();
        assertThat(store.current()).isEqualTo(before);
        assertThat(store.awaitingPublication(ACCOUNT, now.toEpochMilli() + 1000, 32)).isEmpty();
        conversations.deleteBefore(now.plusSeconds(1), LocalDate.MIN);
        var markers = store.awaitingPublication(ACCOUNT, now.toEpochMilli() + 1000, 32);
        store.acknowledge(ACCOUNT, markers.stream().map(TestSqliteCompanionSourceStore::publication).collect(toImmutableList()), now.toEpochMilli() + 1001);
        // The marker's lease starts when the deletion ran, which on a slow runner is over a second after now; outlast it so nothing leaks.
        store.prune(Math.max(Instant.now().toEpochMilli(), now.toEpochMilli() + 1001) + RETENTION_MILLIS);
        TestTransaction.flagForCommit();
        TestTransaction.end();
        TestTransaction.start();
    }

    @Test
    void lostAcknowledgementKeepsExactLeaseUntilTheMarkerIsARetentionOld()
    {
        record();
        long now = Instant.now().toEpochMilli();
        var first = store.awaitingPublication(ACCOUNT, now, 32);
        assertThat(store.awaitingPublication(ACCOUNT, now + 1000, 32)).isEqualTo(first);
        assertThat(store.checkpoint(ACCOUNT)).isEmpty();
        store.prune(now + RETENTION_MILLIS / 2);
        assertThat(store.awaitingPublication(ACCOUNT, now + RETENTION_MILLIS / 2, 32)).hasSize(1);
        assertThat(store.acknowledge(ACCOUNT, first.stream().map(TestSqliteCompanionSourceStore::publication).collect(toImmutableList()), now + RETENTION_MILLIS * 2)).isZero();
        store.prune(now + RETENTION_MILLIS * 2);
        assertThat(store.awaitingPublication(ACCOUNT, now + RETENTION_MILLIS * 2, 32)).isEmpty();
        assertThat(store.checkpoint(ACCOUNT)).isPresent();
    }

    @Test
    void aMacWithoutAPhoneKeepsOnlyAMonthOfMarkers()
    {
        record();
        record();
        entities.createQuery("UPDATE CompanionSourceDeletionEntity SET deletedAt = deletedAt - :age").setParameter("age", RETENTION_MILLIS + 1000).executeUpdate();
        record();
        assertThat(store.awaitingPublication(ACCOUNT, Instant.now().toEpochMilli(), 32)).hasSize(1);
    }

    @Test
    void onlyExactConfirmedPublicationAdvancesCheckpointAndRetainsThirtyDays()
    {
        record();
        long now = Instant.now().toEpochMilli();
        var marker = store.awaitingPublication(ACCOUNT, now, 32).getFirst();
        assertThat(store.acknowledge(OTHER_ACCOUNT, ImmutableList.of(publication(marker)), now)).isZero();
        assertThat(store.acknowledge(ACCOUNT, ImmutableList.of(new Publication(marker.id(), marker.source().revision() + 1, marker.issuedAt(), marker.expiresAt())), now))
                .isZero();
        assertThat(store.acknowledge(ACCOUNT, ImmutableList.of(publication(marker)), now + 10)).isEqualTo(1);
        assertThat(store.checkpoint(ACCOUNT).orElseThrow().recent()).containsExactly(marker);
        store.prune(now + RETENTION_MILLIS);
        assertThat(store.checkpoint(ACCOUNT).orElseThrow().recent()).containsExactly(marker);
        store.prune(now + RETENTION_MILLIS + 10);
        assertThat(store.checkpoint(ACCOUNT).orElseThrow().recent()).isEmpty();
        assertThat(store.current()).isEqualTo(marker.source());
    }

    @Test
    void newAccountRequiresItsOwnPublicationAndCheckpointIsBounded()
    {
        for (int i = 0; i < 35; i++) {
            record();
        }
        long now = Instant.now().toEpochMilli();
        var first = store.awaitingPublication(ACCOUNT, now, 32);
        assertThat(first).hasSize(32);
        store.acknowledge(ACCOUNT, first.stream().map(TestSqliteCompanionSourceStore::publication).collect(toImmutableList()), now + 1);
        assertThat(store.checkpoint(ACCOUNT)).isEmpty();
        var last = store.awaitingPublication(ACCOUNT, now + 2, 32);
        assertThat(last).hasSize(3);
        store.acknowledge(ACCOUNT, last.stream().map(TestSqliteCompanionSourceStore::publication).collect(toImmutableList()), now + 3);
        assertThat(store.checkpoint(ACCOUNT).orElseThrow().recent()).hasSize(32);
        assertThat(store.checkpoint(OTHER_ACCOUNT)).isEmpty();
        assertThat(store.awaitingPublication(OTHER_ACCOUNT, now + 4, 32)).hasSize(32);
    }

    private void record()
    {
        sources.record(CompanionSourceDeletion.Kind.TASK, UUID.randomUUID().toString(), Optional.of("fixture-workspace"));
    }

    private static Publication publication(CompanionSourceDeletion value)
    {
        return new Publication(value.id(), value.source().revision(), value.issuedAt(), value.expiresAt());
    }
}
