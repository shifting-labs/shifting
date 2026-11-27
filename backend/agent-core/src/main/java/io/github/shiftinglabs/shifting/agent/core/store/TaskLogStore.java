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
package io.github.shiftinglabs.shifting.agent.core.store;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentHistoryPage;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.BlobRef;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.TaskId;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Predicate;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Persistence port for append-only task event history and external payloads.
 *
 * <p>Complete event envelopes are stored in sequence order in JSONL, while
 * bounded large payloads may be stored as task-relative blobs. This store does
 * not decide when a task has reached its retention deadline.
 */
public interface TaskLogStore
{
    /**
     * Appends and flushes one complete event envelope as a single JSONL record.
     *
     * @param envelope sequenced event to append
     * @throws io.github.shiftinglabs.shifting.agent.core.AgentStorageException when append or flush fails
     */
    void append(AgentEventEnvelope envelope);

    /**
     * Appends one display event without flushing it to disk. It reaches the operating system at once, so a backend
     * crash keeps it; the next flushed append makes it durable together with everything before it. Only an
     * operating-system crash before then can lose this unflushed tail.
     *
     * @param envelope sequenced display event to append
     * @throws io.github.shiftinglabs.shifting.agent.core.AgentStorageException when the append fails
     */
    default void appendWithoutFlush(AgentEventEnvelope envelope)
    {
        append(envelope);
    }

    /**
     * Reads a bounded page in ascending sequence order.
     *
     * <p>A partial final line left by a crash is ignored. Visited records are
     * validated; full-log validation is performed by {@link #lastSequence(TaskId)}.
     *
     * @param taskId task whose log is read
     * @param afterSequence exclusive lower sequence
     * @param limit positive maximum record count
     * @return ordered complete envelopes
     * @throws io.github.shiftinglabs.shifting.agent.core.AgentStorageException on non-tail corruption
     */
    List<AgentEventEnvelope> readAfter(TaskId taskId, long afterSequence, int limit);

    /**
     * Reads at most 1000 events and 2 MiB of serialized JSON in ascending order.
     *
     * <p>No cursor reads the latest page. A before or after cursor reads the adjacent
     * older or newer page. Cursors are committed JSONL byte boundaries; incomplete
     * tail bytes are ignored without modifying the file. Only visited records are validated.
     *
     * @param taskId task whose history is read
     * @param before exclusive end boundary for an older page
     * @param after inclusive start boundary for a newer page
     * @return bounded history and adjacent cursors
     * @throws io.github.shiftinglabs.shifting.agent.core.InvalidAgentRequestException when both cursors are supplied or a boundary is invalid
     */
    AgentHistoryPage readHistory(TaskId taskId, OptionalLong before, OptionalLong after);

    /**
     * Reads backwards from the newest complete record and returns the first one that matches.
     *
     * <p>At most {@code maxRecords} records are visited, so a summary of a long log stays cheap.
     * A log that was never written has no records.
     *
     * @param taskId task whose log is read
     * @param matches which record to return
     * @param maxRecords positive maximum number of records to visit
     * @return the newest matching record within the bound
     * @throws io.github.shiftinglabs.shifting.agent.core.AgentStorageException on non-tail corruption
     */
    Optional<AgentEventEnvelope> findLatest(TaskId taskId, Predicate<AgentEventEnvelope> matches, int maxRecords);

    /**
     * The task's events of the given marks, in log order: each turn's start and end, the user's messages and the final answers, on the
     * task's own thread. A store with an index reads them from their places in the log; this one walks the log.
     *
     * @param taskId task whose log is read
     * @param marks which marked events to return
     * @return the marked events in sequence order
     * @throws io.github.shiftinglabs.shifting.agent.core.AgentStorageException on corruption
     */
    default List<AgentEventEnvelope> readMarked(TaskId taskId, Set<LogMark> marks)
    {
        ImmutableList.Builder<AgentEventEnvelope> marked = ImmutableList.builder();
        long after = 0;
        while (true) {
            List<AgentEventEnvelope> page = readAfter(taskId, after, 1000);
            page.stream().filter(event -> LogMark.of(event).filter(marks::contains).isPresent()).forEach(marked::add);
            if (page.size() < 1000) {
                return marked.build();
            }
            after = page.getLast().sequence();
        }
    }

    /**
     * Returns the final complete record's sequence for restart recovery.
     *
     * @param taskId task whose log is inspected
     * @return zero for an empty log, otherwise the last complete sequence
     * @throws io.github.shiftinglabs.shifting.agent.core.AgentStorageException on non-tail corruption
     */
    long lastSequence(TaskId taskId);

    /**
     * Stores a bounded payload outside JSONL.
     *
     * @param taskId task that owns the payload
     * @param content payload bytes; ownership remains with the caller
     * @param mediaType payload media type
     * @return task-relative reference safe to persist in an event
     * @throws io.github.shiftinglabs.shifting.agent.core.AgentStorageException when storage fails
     */
    BlobRef writeBlob(TaskId taskId, ByteBuffer content, String mediaType);

    /**
     * Reads a bounded payload owned by a task.
     *
     * @param taskId task that owns the payload
     * @param blobRef task-relative payload reference
     * @return read-only payload bytes positioned at the start
     * @throws io.github.shiftinglabs.shifting.agent.core.AgentStorageException when the reference is unsafe, missing, or exceeds its bound
     */
    ByteBuffer readBlob(TaskId taskId, BlobRef blobRef);

    /** Stores text as a UTF-8 payload outside JSONL. */
    default BlobRef writeText(TaskId taskId, String text)
    {
        return writeBlob(taskId, ByteBuffer.wrap(text.getBytes(UTF_8)), "text/plain; charset=utf-8");
    }

    /**
     * Reads text that {@link #writeText} stored.
     *
     * @throws AgentStorageException when the payload cannot be read or is not valid UTF-8
     */
    default String readText(TaskId taskId, BlobRef blobRef)
    {
        try {
            return UTF_8.newDecoder().decode(readBlob(taskId, blobRef)).toString();
        }
        catch (CharacterCodingException e) {
            throw new AgentStorageException("Text blob is not valid UTF-8", e);
        }
    }
}
