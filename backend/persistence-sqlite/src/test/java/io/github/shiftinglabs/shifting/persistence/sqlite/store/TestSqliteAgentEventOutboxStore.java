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
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentAttachmentReference;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry;
import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.BlobRef;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentEventOutboxStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentUnitOfWork;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.persistence.sqlite.NativeSql;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AgentEventOutboxJpaRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TestSqliteAgentEventOutboxStore
        extends AbstractTestSqliteStore
{
    private static final Instant NOW = Instant.parse("2026-09-01T00:00:00Z");

    @Autowired
    private AgentUnitOfWork unitOfWork;

    @Autowired
    private AgentEventOutboxStore store;

    @Autowired
    private AgentTaskStore tasks;

    @Autowired
    private AgentTurnStore turns;

    @Autowired
    private AgentEventOutboxJpaRepository repository;

    @Autowired
    private EntityManager entityManager;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry)
    {
        registerSqliteProperties(registry, newDatabaseUrl("bytequay-agent-event-outbox-") + "?foreign_keys=ON", "create-drop");
    }

    @BeforeEach
    void clearOutbox()
    {
        repository.deleteAll();
    }

    @Test
    void commitsAllOutboxWritesInOneUnitOfWork()
    {
        AgentEventOutboxEntry first = inlineEntry(EventId.random());
        AgentEventOutboxEntry second = blobEntry(EventId.random());

        String result = unitOfWork.execute(() -> {
            store.insert(first);
            store.insert(second);
            return "committed";
        });

        assertThat(result).isEqualTo("committed");
        assertThat(store.listPending(10))
                .extracting(AgentEventOutboxEntry::eventId)
                .containsExactly(first.eventId(), second.eventId());
        assertThat(store.find(second.eventId())).contains(second);
    }

    @Test
    void rollsBackAllOutboxWritesWhenWorkFails()
    {
        AgentEventOutboxEntry first = inlineEntry(EventId.random());
        AgentEventOutboxEntry second = inlineEntry(EventId.random());

        assertThatThrownBy(() -> unitOfWork.execute(() -> {
            store.insert(first);
            store.insert(second);
            throw new IllegalStateException("failed");
        }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("failed");

        assertThat(store.find(first.eventId())).isEmpty();
        assertThat(store.find(second.eventId())).isEmpty();
    }

    @Test
    void rollsBackTaskStateAndItsOutboxEventTogether()
    {
        TaskId taskId = TaskId.random();
        AgentTask task = created(
                taskId,
                Optional.empty(),
                false,
                "Transactional task",
                AgentLaneId.CODEX_CLI,
                new RepositoryIdentity("bytequay", "sample"),
                Path.of("/tmp/bytequay-transactional-task"),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO),
                NOW);
        AgentEventOutboxEntry event = new AgentEventOutboxEntry(
                EventId.random(),
                taskId,
                Optional.empty(),
                AgentEventSource.root(),
                new AgentEventOutboxPayload.Inline(new AgentEventPayload.Lifecycle(AgentEventPayload.LifecyclePhase.SESSION_OPENED, "Task created")),
                NOW,
                Optional.empty());

        assertThatThrownBy(() -> unitOfWork.execute(() -> {
            tasks.insert(task);
            store.insert(event);
            throw new IllegalStateException("failed");
        }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("failed");

        assertThat(tasks.find(taskId)).isEmpty();
        assertThat(store.find(event.eventId())).isEmpty();
    }

    @Test
    void rollsBackAcceptedTurnAndItsUserMessageTogether()
    {
        TaskId taskId = TaskId.random();
        AgentTask task = created(
                taskId,
                Optional.empty(),
                false,
                "Transactional turn task",
                AgentLaneId.CODEX_CLI,
                new RepositoryIdentity("bytequay", "sample"),
                Path.of("/tmp/bytequay-transactional-turn"),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO),
                NOW);
        tasks.insert(task);
        TurnId turnId = TurnId.random();
        AgentTurn turn = AgentTurn.accepted(
                turnId,
                taskId,
                "request-1",
                new AgentTurnSettings(
                        Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ofMinutes(5), ImmutableList.of(), Optional.empty(), Optional.empty()),
                NOW);
        AgentEventOutboxEntry event = new AgentEventOutboxEntry(
                EventId.random(),
                taskId,
                Optional.of(turnId),
                AgentEventSource.root(),
                new AgentEventOutboxPayload.UserMessageBlob(new BlobRef("blobs/message.txt", "text/plain", 7), ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN),
                NOW,
                Optional.empty());

        assertThatThrownBy(() -> unitOfWork.execute(() -> {
            turns.insert(turn);
            store.insert(event);
            throw new IllegalStateException("failed");
        }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("failed");

        assertThat(turns.find(turnId)).isEmpty();
        assertThat(store.find(event.eventId())).isEmpty();
    }

    @Test
    void listsPendingEntriesInInsertionOrder()
    {
        AgentEventOutboxEntry first = inlineEntry(EventId.random());
        AgentEventOutboxEntry second = blobEntry(EventId.random());
        AgentEventOutboxEntry third = inlineEntry(EventId.random());
        store.insert(first);
        store.insert(second);
        store.insert(third);

        assertThat(store.listPending(2))
                .extracting(AgentEventOutboxEntry::eventId)
                .containsExactly(first.eventId(), second.eventId());
        assertThat(store.listPending(second.taskId(), 2))
                .extracting(AgentEventOutboxEntry::eventId)
                .containsExactly(second.eventId());
    }

    @Test
    void findsPendingEntriesWithoutScanningAcknowledgedHistory()
    {
        TaskId task = TaskId.random();
        AgentEventOutboxEntry first = inlineEntry(EventId.random(), task);
        AgentEventOutboxEntry unrelated = inlineEntry(EventId.random());
        AgentEventOutboxEntry acknowledged = inlineEntry(EventId.random(), task);
        AgentEventOutboxEntry last = inlineEntry(EventId.random(), task);
        for (AgentEventOutboxEntry entry : ImmutableList.of(first, unrelated, acknowledged, last)) {
            store.insert(entry);
        }
        store.markAppended(acknowledged.eventId(), 1);

        assertThat(store.listPending(2)).extracting(AgentEventOutboxEntry::eventId).containsExactly(first.eventId(), unrelated.eventId());
        assertThat(store.listPendingExcluding(ImmutableSet.of(task), 1)).extracting(AgentEventOutboxEntry::eventId).containsExactly(unrelated.eventId());
        assertThat(store.listPending(task, 10)).extracting(AgentEventOutboxEntry::eventId).containsExactly(first.eventId(), last.eventId());
        assertThat(store.hasPending(task)).isTrue();
        assertIndexed("SELECT * FROM agent_event_outbox WHERE event_sequence IS NULL ORDER BY id LIMIT 100", "idx_agent_outbox_pending");
        assertIndexed("SELECT * FROM agent_event_outbox WHERE task_id = ? AND event_sequence IS NULL ORDER BY id LIMIT 100",
                "idx_agent_outbox_task_pending", task.toString());
        assertIndexed("SELECT id FROM agent_event_outbox WHERE task_id = ? AND event_sequence IS NULL LIMIT 1", "idx_agent_outbox_task_pending", task.toString());
        assertIndexed("DELETE FROM agent_event_outbox WHERE task_id = ?", "idx_agent_outbox_task_", task.toString());

        store.markAppended(first.eventId(), 2);
        store.markAppended(last.eventId(), 3);
        assertThat(store.listPending(task, 10)).isEmpty();
        assertThat(store.hasPending(task)).isFalse();
        assertThat(store.listPending(10)).extracting(AgentEventOutboxEntry::eventId).containsExactly(unrelated.eventId());
    }

    @Test
    void firstInputReadsAreIndexedBoundedAndIncludeAppendedEntries()
    {
        TaskId task = TaskId.random();
        TurnId firstTurn = TurnId.random();
        TurnId nextTurn = TurnId.random();
        BlobRef blob = new BlobRef("blobs/request.txt", "text/plain", 12);
        AgentEventOutboxEntry first = AgentEventOutboxEntry.pendingUserMessage(EventId.random(), task, firstTurn, blob,
                ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN, NOW);
        AgentEventOutboxEntry next = AgentEventOutboxEntry.pendingUserMessage(EventId.random(), task, nextTurn, blob,
                ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN, NOW.minusSeconds(1));
        store.insert(inlineEntry(EventId.random(), task));
        store.insert(first);
        store.markAppended(first.eventId(), 1);
        store.insert(blobEntry(EventId.random()));
        store.insert(next);
        assertThat(store.firstUserMessage(task).orElseThrow().eventId()).isEqualTo(first.eventId());
        assertThat(store.firstUserMessage(task, nextTurn).orElseThrow().eventId()).isEqualTo(next.eventId());
        assertThat(store.firstUserMessage(task, TurnId.random())).isEmpty();
        assertIndexed("SELECT * FROM agent_event_outbox WHERE task_id = ? AND payload_kind = 'USER_MESSAGE' ORDER BY id LIMIT 1",
                "idx_agent_outbox_task_input", task.toString());
        assertIndexed("SELECT * FROM agent_event_outbox WHERE task_id = ? AND turn_id = ? AND payload_kind = 'USER_MESSAGE' ORDER BY id LIMIT 1",
                "idx_agent_outbox_turn_input", task.toString(), firstTurn.toString());
    }

    private void assertIndexed(String sql, String index, Object... parameters)
    {
        List<String> plan = NativeSql.list(entityManager, "EXPLAIN QUERY PLAN " + sql, Tuple.class, parameters).stream()
                .map(row -> row.get("detail", String.class)).collect(toImmutableList());
        assertThat(plan).anyMatch(step -> step.contains(index));
        assertThat(plan).noneMatch(step -> step.contains("SCAN agent_event_outbox") || step.contains("TEMP B-TREE"));
    }

    @Test
    void rejectsDuplicateEventIdentity()
    {
        EventId eventId = EventId.random();
        store.insert(inlineEntry(eventId));

        assertThatThrownBy(() -> store.insert(blobEntry(eventId)))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining(eventId.toString());
    }

    @Test
    void marksAnEntryIdempotently()
    {
        AgentEventOutboxEntry entry = inlineEntry(EventId.random());
        store.insert(entry);

        assertThat(store.hasPending(entry.taskId())).isTrue();

        store.markAppended(entry.eventId(), 17);
        store.markAppended(entry.eventId(), 17);

        assertThat(store.listPending(10)).isEmpty();
        assertThat(store.hasPending(entry.taskId())).isFalse();
        assertThat(store.find(entry.eventId()))
                .get()
                .extracting(AgentEventOutboxEntry::sequence)
                .isEqualTo(Optional.of(17L));
        assertThatThrownBy(() -> store.markAppended(entry.eventId(), 18))
                .isInstanceOf(AgentConflictException.class);
    }

    @Test
    void rejectsUndrainableBlobAndRollsBackTheTaskMutation()
    {
        TaskId taskId = TaskId.random();
        AgentTask task = created(
                taskId,
                Optional.empty(),
                false,
                "Oversized event task",
                AgentLaneId.CODEX_CLI,
                new RepositoryIdentity("bytequay", "sample"),
                Path.of("/tmp/bytequay-oversized-event-task"),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO),
                NOW);
        AgentEventOutboxEntry event = new AgentEventOutboxEntry(
                EventId.random(),
                taskId,
                Optional.empty(),
                AgentEventSource.root(),
                new AgentEventOutboxPayload.UserMessageBlob(
                        new BlobRef("blobs/events/oversized-message.txt", "text/plain", AgentEventEnvelope.MAX_SERIALIZED_BYTES),
                        ImmutableList.of(),
                        AgentEventPayload.DeliveryKind.TURN),
                NOW,
                Optional.empty());

        assertThatThrownBy(() -> unitOfWork.execute(() -> {
            tasks.insert(task);
            store.insert(event);
            return null;
        }))
                .isInstanceOf(AgentStorageException.class)
                .hasMessageContaining("task-log size limit");

        assertThat(tasks.find(taskId)).isEmpty();
        assertThat(store.find(event.eventId())).isEmpty();
    }

    private static AgentEventOutboxEntry inlineEntry(EventId eventId)
    {
        return inlineEntry(eventId, TaskId.random());
    }

    private static AgentEventOutboxEntry inlineEntry(EventId eventId, TaskId taskId)
    {
        return new AgentEventOutboxEntry(
                eventId,
                taskId,
                Optional.of(TurnId.random()),
                AgentEventSource.root(),
                new AgentEventOutboxPayload.Inline(new AgentEventPayload.Lifecycle(AgentEventPayload.LifecyclePhase.TURN_STARTED, "Turn started")),
                NOW,
                Optional.empty());
    }

    private static AgentEventOutboxEntry blobEntry(EventId eventId)
    {
        return new AgentEventOutboxEntry(
                eventId,
                TaskId.random(),
                Optional.empty(),
                AgentEventSource.root(),
                new AgentEventOutboxPayload.UserMessageBlob(
                        new BlobRef("blobs/events/message.txt", "text/plain", 12),
                        ImmutableList.of(new AgentAttachmentReference("attachment-1", "image.png", "image/png")),
                        AgentEventPayload.DeliveryKind.QUEUED),
                NOW,
                Optional.empty());
    }
}
