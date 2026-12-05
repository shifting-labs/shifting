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
package io.github.shiftinglabs.shifting.agent.core.impl;

import com.google.common.collect.ImmutableList;
import com.google.common.math.LongMath;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventListener;
import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry;
import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.AssistantMessage;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessageKind;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessagePhase;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentHistoryPage;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.InvalidAgentRequestException;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.UnsequencedAgentEvent;
import io.github.shiftinglabs.shifting.agent.core.store.AgentEventOutboxStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static java.util.Objects.requireNonNull;

public final class DefaultAgentEventService
        implements AgentEventService, AutoCloseable
{
    private static final Logger log = LoggerFactory.getLogger(DefaultAgentEventService.class);
    private static final int PARTIAL_WINDOW_MILLIS = 100;
    private static final int MAX_PARTIAL_BYTES = 4096;
    private static final int REPLAY_PAGE_SIZE = 8;
    private static final AgentEventListener NO_LISTENER = taskId -> {};

    private final TaskLogStore logStore;
    private final AgentEventOutboxStore outboxStore;
    private final AgentTaskStore taskStore;
    private final Clock clock;
    private final Executor afterPartialWindow;
    private final AgentEventListener listener;
    private final ConcurrentMap<TaskId, TaskChannel> channels = new ConcurrentHashMap<>();
    private volatile boolean closing;

    public DefaultAgentEventService(TaskLogStore logStore, AgentEventOutboxStore outboxStore, AgentTaskStore taskStore, Clock clock)
    {
        this(logStore, outboxStore, taskStore, clock, NO_LISTENER);
    }

    public DefaultAgentEventService(TaskLogStore logStore, AgentEventOutboxStore outboxStore, AgentTaskStore taskStore, Clock clock, AgentEventListener listener)
    {
        this(logStore, outboxStore, taskStore, clock, CompletableFuture.delayedExecutor(PARTIAL_WINDOW_MILLIS, TimeUnit.MILLISECONDS, Thread::startVirtualThread), listener);
    }

    DefaultAgentEventService(TaskLogStore logStore, AgentEventOutboxStore outboxStore, AgentTaskStore taskStore, Clock clock, Executor afterPartialWindow)
    {
        this(logStore, outboxStore, taskStore, clock, afterPartialWindow, NO_LISTENER);
    }

    private DefaultAgentEventService(TaskLogStore logStore, AgentEventOutboxStore outboxStore, AgentTaskStore taskStore, Clock clock, Executor afterPartialWindow,
            AgentEventListener listener)
    {
        this.afterPartialWindow = requireNonNull(afterPartialWindow, "afterPartialWindow is null");
        this.listener = requireNonNull(listener, "listener is null");
        this.logStore = requireNonNull(logStore, "logStore is null");
        this.outboxStore = requireNonNull(outboxStore, "outboxStore is null");
        this.taskStore = requireNonNull(taskStore, "taskStore is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Override
    public void stream(TaskId taskId, TurnId turnId, AgentEventSource source, AgentEventPayload payload)
    {
        if (!(payload instanceof AssistantMessage message) || message.phase() != MessagePhase.PARTIAL) {
            AgentEventService.super.stream(taskId, turnId, source, payload);
            return;
        }
        requireNonNull(turnId, "turnId is null");
        requireNonNull(source, "source is null");
        int bytes = message.text().getBytes(StandardCharsets.UTF_8).length;
        if (bytes >= MAX_PARTIAL_BYTES) {
            AgentEventService.super.stream(taskId, turnId, source, payload);
            return;
        }
        TaskChannel channel = channel(taskId);
        channel.write(() -> {
            initializeForWrite(taskId, channel);
            Instant now = clock.instant();
            PartialMessage pending = channel.partial;
            if (pending == null || !pending.accepts(turnId, source, message.messageKind(), bytes, now)) {
                flushPartial(taskId, channel);
                pending = new PartialMessage(turnId, source, message.messageKind(), now);
                channel.partial = pending;
            }
            pending.text.append(message.text());
            pending.bytes += bytes;
            if (closing) {
                flushPartial(taskId, channel);
            }
            else if (!channel.flushScheduled) {
                channel.flushScheduled = true;
                afterPartialWindow.execute(() -> flushBuffered(taskId, channel));
            }
            return null;
        });
    }

    private void flushBuffered(TaskId taskId, TaskChannel channel)
    {
        try {
            channel.write(() -> {
                channel.flushScheduled = false;
                flushPartial(taskId, channel);
                return null;
            });
        }
        catch (RuntimeException failure) {
            // Keep the text. The next write, including terminal settlement, retries it before advancing.
            log.warn("Could not append streamed text for task {}", taskId, failure);
        }
    }

    @Override
    public void close()
    {
        closing = true;
        channels.forEach(this::flushBuffered);
    }

    private void flushPartial(TaskId taskId, TaskChannel channel)
    {
        PartialMessage pending = channel.partial;
        if (pending != null) {
            appendDisplay(channel, new UnsequencedAgentEvent(EventId.random(), taskId, Optional.of(pending.turn), pending.source,
                    new AssistantMessage(pending.kind, MessagePhase.PARTIAL, pending.text.toString())), pending.started);
            channel.partial = null;
        }
    }

    @Override
    public AgentEventEnvelope append(UnsequencedAgentEvent event)
    {
        requireNonNull(event, "event is null");
        TaskChannel channel = channel(event.taskId());
        return channel.write(() -> {
            initializeForWrite(event.taskId(), channel);
            flushPartial(event.taskId(), channel);
            Optional<Long> existingSequence = channel.sequenceOf(event.eventId());
            if (existingSequence.isPresent()) {
                return requirePersistedEnvelope(event, existingSequence.orElseThrow());
            }
            return appendDisplay(channel, event, clock.instant());
        });
    }

    private AgentEventEnvelope appendDisplay(TaskChannel channel, UnsequencedAgentEvent event, Instant occurredAt)
    {
        AgentEventEnvelope envelope = new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, event.eventId(), channel.lastSequence + 1,
                event.taskId(), event.turnId(), event.source(), occurredAt, event.payload());
        // A display event needs no flush of its own: the next state event's flush makes it durable too.
        logStore.appendWithoutFlush(envelope);
        channel.appended(envelope);
        return envelope;
    }

    @Override
    public AgentEventEnvelope drain(EventId eventId)
    {
        requireNonNull(eventId, "eventId is null");
        AgentEventOutboxEntry discovered = requireOutboxEntry(eventId);
        AgentTask task = taskStore.require(discovered.taskId());
        TaskChannel channel = channel(discovered.taskId());
        return channel.write(() -> {
            initializeForWrite(discovered.taskId(), channel);
            flushPartial(discovered.taskId(), channel);
            AgentEventOutboxEntry entry = requireOutboxEntry(eventId);
            if (!entry.taskId().equals(discovered.taskId())) {
                throw new AgentStorageException("Event outbox task identity changed: " + eventId);
            }
            AgentEventEnvelope envelope;
            if (entry.sequence().isPresent()) {
                envelope = requirePersistedEnvelope(entry, entry.sequence().orElseThrow());
            }
            else {
                Optional<Long> existingSequence = channel.sequenceOf(eventId);
                if (existingSequence.isPresent()) {
                    envelope = requirePersistedEnvelope(entry, existingSequence.orElseThrow());
                }
                else {
                    envelope = materialize(entry, channel.lastSequence + 1);
                    logStore.append(envelope);
                    channel.appended(envelope);
                }
                outboxStore.markAppended(eventId, envelope.sequence());
            }
            if (shouldComplete(task)) {
                channel.subscriptions.forEach(EventSubscription::complete);
                channel.notifySubscribers = true;
            }
            return envelope;
        });
    }

    @Override
    public List<AgentEventEnvelope> readAfter(TaskId taskId, long afterSequence, int limit)
    {
        requireNonNull(taskId, "taskId is null");
        validateCursor(afterSequence, limit);
        taskStore.require(taskId);
        return logStore.readAfter(taskId, afterSequence, limit);
    }

    @Override
    public List<AgentEventEnvelope> readMarked(TaskId taskId, Set<LogMark> marks)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(marks, "marks is null");
        taskStore.require(taskId);
        return logStore.readMarked(taskId, marks);
    }

    @Override
    public Flow.Publisher<AgentEventEnvelope> subscribe(TaskId taskId, long afterSequence)
    {
        requireNonNull(taskId, "taskId is null");
        if (afterSequence < 0) {
            throw new InvalidAgentRequestException("afterSequence must be non-negative");
        }
        taskStore.require(taskId);
        return subscriber -> {
            requireNonNull(subscriber, "subscriber is null");
            AgentTask task = taskStore.require(taskId);
            TaskChannel channel = channel(taskId);
            EventSubscription subscription;
            synchronized (channel) {
                subscription = new EventSubscription(subscriber, channel, taskId, afterSequence, channel.lastSequence, shouldComplete(task));
                channel.subscriptions.add(subscription);
            }
            subscriber.onSubscribe(subscription);
            subscription.start();
        };
    }

    @Override
    public AgentHistoryPage readHistory(TaskId taskId, OptionalLong before, OptionalLong after)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(before, "before is null");
        requireNonNull(after, "after is null");
        if ((before.isPresent() && after.isPresent()) || before.orElse(0) < 0 || after.orElse(0) < 0) {
            throw new InvalidAgentRequestException("Provide at most one non-negative history cursor");
        }
        taskStore.require(taskId);
        return logStore.readHistory(taskId, before, after);
    }

    private TaskChannel channel(TaskId taskId)
    {
        return channels.computeIfAbsent(taskId, id -> new TaskChannel(id, logStore.readHistory(id, OptionalLong.empty(), OptionalLong.empty()).latestSequence(), listener));
    }

    /** Reading a task must not scan old history; only a writer needs full validation and the deduplication index. */
    private void initializeForWrite(TaskId taskId, TaskChannel channel)
    {
        if (channel.writerInitialized) {
            return;
        }
        taskStore.require(taskId);
        // lastSequence first: it validates the prefix and repairs a torn tail before anything new can be appended.
        long lastSequence = logStore.lastSequence(taskId);
        channel.sequences.clear();
        long indexed = 0;
        OptionalLong after = OptionalLong.of(0);
        // Byte-bounded pages: an index of a long log reopens the file a handful of times, not once per few events.
        while (indexed < lastSequence) {
            AgentHistoryPage page = logStore.readHistory(taskId, OptionalLong.empty(), after);
            if (page.events().isEmpty()) {
                throw new AgentStorageException("Task log ended before its last sequence: " + taskId);
            }
            page.events().forEach(envelope -> channel.sequences.put(envelope.eventId(), envelope.sequence()));
            indexed = page.events().getLast().sequence();
            after = page.afterCursor();
        }
        channel.lastSequence = lastSequence;
        channel.writerInitialized = true;
    }

    private AgentEventOutboxEntry requireOutboxEntry(EventId eventId)
    {
        return outboxStore.find(eventId)
                .orElseThrow(() -> new AgentStorageException("Event is absent from the outbox: " + eventId));
    }

    private AgentEventEnvelope materialize(AgentEventOutboxEntry entry, long sequence)
    {
        AgentEventPayload payload = switch (entry.payload()) {
            case AgentEventOutboxPayload.Inline inline -> inline.payload();
            case AgentEventOutboxPayload.UserMessageBlob blob -> new AgentEventPayload.UserMessage(
                    logStore.readText(entry.taskId(), blob.textBlob()),
                    blob.attachments(),
                    blob.deliveryKind());
        };
        return new AgentEventEnvelope(
                AgentEventEnvelope.CURRENT_SCHEMA_VERSION,
                entry.eventId(),
                sequence,
                entry.taskId(),
                entry.turnId(),
                entry.source(),
                entry.occurredAt(),
                payload);
    }

    private AgentEventEnvelope requirePersistedEnvelope(AgentEventOutboxEntry entry, long sequence)
    {
        AgentEventEnvelope envelope = requirePersistedEnvelope(entry.taskId(), entry.eventId(), sequence);
        AgentEventEnvelope expected = materialize(entry, sequence);
        if (!envelope.equals(expected)) {
            throw new AgentStorageException("Outbox event does not match the task log: " + entry.eventId());
        }
        return envelope;
    }

    private AgentEventEnvelope requirePersistedEnvelope(UnsequencedAgentEvent event, long sequence)
    {
        AgentEventEnvelope envelope = requirePersistedEnvelope(event.taskId(), event.eventId(), sequence);
        if (!envelope.turnId().equals(event.turnId())
                || !envelope.source().equals(event.source())
                || !envelope.payload().equals(event.payload())) {
            throw new AgentStorageException("Event identity refers to different task-log content: " + event.eventId());
        }
        return envelope;
    }

    private AgentEventEnvelope requirePersistedEnvelope(TaskId taskId, EventId eventId, long sequence)
    {
        List<AgentEventEnvelope> events = logStore.readAfter(taskId, sequence - 1, 1);
        if (events.isEmpty()) {
            throw new AgentStorageException("Event sequence is absent from the task log: " + eventId);
        }
        AgentEventEnvelope envelope = events.getFirst();
        if (envelope.sequence() != sequence || !envelope.eventId().equals(eventId)) {
            throw new AgentStorageException("Event sequence does not match the task log: " + eventId);
        }
        return envelope;
    }

    private boolean shouldComplete(AgentTask task)
    {
        // The terminal event is committed with the terminal state, so a terminal task with nothing
        // pending already has that event in its log.
        return task.state().terminal() && !outboxStore.hasPending(task.id());
    }

    private static void validateCursor(long afterSequence, int limit)
    {
        if (afterSequence < 0 || limit <= 0) {
            throw new InvalidAgentRequestException("afterSequence must be non-negative and limit must be positive");
        }
    }

    private static final class PartialMessage
    {
        private final TurnId turn;
        private final AgentEventSource source;
        private final MessageKind kind;
        private final Instant started;
        private final StringBuilder text = new StringBuilder();
        private int bytes;

        private PartialMessage(TurnId turn, AgentEventSource source, MessageKind kind, Instant started)
        {
            this.turn = turn;
            this.source = source;
            this.kind = kind;
            this.started = started;
        }

        private boolean accepts(TurnId turnId, AgentEventSource nextSource, MessageKind nextKind, int nextBytes, Instant now)
        {
            return turn.equals(turnId) && source.equals(nextSource) && kind == nextKind
                    && bytes + nextBytes <= MAX_PARTIAL_BYTES && now.isBefore(started.plusMillis(PARTIAL_WINDOW_MILLIS));
        }
    }

    private static final class TaskChannel
    {
        private final TaskId taskId;
        private final AgentEventListener listener;
        private final List<EventSubscription> subscriptions = new ArrayList<>();
        // ponytail: writer-only identity metadata gives O(1) retries; a persistent ID index can bound it if material.
        private final Map<EventId, Long> sequences = new HashMap<>();
        /** Every sequence up to this one is in the log and was handed to the subscribers of its time. */
        private long lastSequence;
        private boolean writerInitialized;
        private PartialMessage partial;
        private boolean flushScheduled;
        private boolean notifySubscribers;

        private TaskChannel(TaskId taskId, long lastSequence, AgentEventListener listener)
        {
            this.taskId = taskId;
            this.lastSequence = lastSequence;
            this.listener = listener;
        }

        private Optional<Long> sequenceOf(EventId eventId)
        {
            return Optional.ofNullable(sequences.get(eventId));
        }

        private void appended(AgentEventEnvelope envelope)
        {
            lastSequence = envelope.sequence();
            sequences.put(envelope.eventId(), envelope.sequence());
            subscriptions.forEach(subscription -> subscription.appended(envelope));
            notifySubscribers = true;
        }

        /** Notify outside the lock, including when a later write or outbox mark failed after a successful append. */
        private <T> T write(Supplier<T> action)
        {
            List<EventSubscription> ready = ImmutableList.of();
            boolean changed = false;
            try {
                synchronized (this) {
                    try {
                        return action.get();
                    }
                    finally {
                        if (notifySubscribers) {
                            ready = ImmutableList.copyOf(subscriptions);
                            notifySubscribers = false;
                            changed = true;
                        }
                    }
                }
            }
            finally {
                ready.forEach(EventSubscription::drain);
                if (changed) {
                    try {
                        listener.appended(taskId);
                    }
                    catch (RuntimeException failure) {
                        log.warn("An event listener failed for task {}", taskId, failure);
                    }
                }
            }
        }

        private synchronized void remove(EventSubscription subscription)
        {
            subscriptions.remove(subscription);
        }
    }

    private final class EventSubscription
            implements Flow.Subscription
    {
        private final Flow.Subscriber<? super AgentEventEnvelope> subscriber;
        private final TaskChannel channel;
        private final TaskId taskId;
        private final ArrayDeque<AgentEventEnvelope> pending = new ArrayDeque<>();
        private long cursor;
        private long availableThrough;
        private long demand;
        private boolean started;
        private boolean terminal;
        private boolean cancelled;
        private boolean draining;

        private EventSubscription(Flow.Subscriber<? super AgentEventEnvelope> subscriber, TaskChannel channel, TaskId taskId, long cursor, long availableThrough, boolean terminal)
        {
            this.subscriber = subscriber;
            this.channel = channel;
            this.taskId = taskId;
            this.cursor = cursor;
            this.availableThrough = availableThrough;
            this.terminal = terminal;
        }

        private void start()
        {
            synchronized (this) {
                started = true;
            }
            drain();
        }

        @Override
        public void request(long requested)
        {
            if (requested <= 0) {
                cancel();
                subscriber.onError(new IllegalArgumentException("requested event count must be positive"));
                return;
            }
            synchronized (this) {
                demand = LongMath.saturatedAdd(demand, requested);
            }
            drain();
        }

        @Override
        public void cancel()
        {
            synchronized (this) {
                if (cancelled) {
                    return;
                }
                cancelled = true;
                pending.clear();
            }
            channel.remove(this);
        }

        /** Holds at most the one next event, so a stalled subscriber retains no more than a single payload. */
        private synchronized void appended(AgentEventEnvelope envelope)
        {
            if (cancelled) {
                return;
            }
            if (pending.isEmpty() && cursor == envelope.sequence() - 1) {
                pending.addLast(envelope);
            }
            availableThrough = envelope.sequence();
        }

        /** Ends the subscription once its durable watermark has been delivered. */
        private synchronized void complete()
        {
            terminal = true;
        }

        private void drain()
        {
            synchronized (this) {
                if (!started || draining || cancelled) {
                    return;
                }
                draining = true;
            }
            while (true) {
                AgentEventEnvelope next = null;
                boolean complete = false;
                RuntimeException failure = null;
                synchronized (this) {
                    if (cancelled) {
                        draining = false;
                        return;
                    }
                    if (demand > 0 && cursor < availableThrough) {
                        try {
                            if (pending.isEmpty()) {
                                int limit = (int) Math.min(REPLAY_PAGE_SIZE, Math.min(demand, availableThrough - cursor));
                                pending.addAll(logStore.readAfter(taskId, cursor, limit));
                            }
                            if (pending.isEmpty() || pending.getFirst().sequence() != cursor + 1) {
                                throw new AgentStorageException("Task log has a gap after sequence " + cursor + ": " + taskId);
                            }
                            next = pending.remove();
                            cursor = next.sequence();
                            demand--;
                        }
                        catch (RuntimeException readFailure) {
                            failure = readFailure;
                            cancelled = true;
                            draining = false;
                            pending.clear();
                        }
                    }
                    else {
                        complete = terminal && cursor >= availableThrough;
                        draining = false;
                        if (complete) {
                            cancelled = true;
                        }
                    }
                }
                if (failure != null) {
                    channel.remove(this);
                    try {
                        subscriber.onError(failure);
                    }
                    catch (RuntimeException ignored) {
                        // A broken subscriber must not make a persisted append fail.
                    }
                    return;
                }
                if (next != null) {
                    try {
                        subscriber.onNext(next);
                    }
                    catch (RuntimeException ignored) {
                        cancel();
                        return;
                    }
                    continue;
                }
                if (complete) {
                    channel.remove(this);
                    try {
                        subscriber.onComplete();
                    }
                    catch (RuntimeException ignored) {
                        // A broken subscriber must not make a persisted append fail.
                    }
                }
                return;
            }
        }
    }
}
