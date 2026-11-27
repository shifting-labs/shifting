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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventJson;
import io.github.shiftinglabs.shifting.agent.core.AgentEventTooLargeException;
import io.github.shiftinglabs.shifting.agent.core.AgentHistoryPage;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.BlobRef;
import io.github.shiftinglabs.shifting.agent.core.InvalidAgentRequestException;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskResources;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Predicate;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.lang.Math.toIntExact;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.util.Objects.requireNonNull;

public final class FileTaskLogStore
        implements TaskLogStore
{
    private static final int DEFAULT_MAX_BLOB_BYTES = 10 * 1024 * 1024;
    private static final int HISTORY_MAX_EVENTS = 1000;
    private static final int HISTORY_MAX_BYTES = AgentEventEnvelope.MAX_SERIALIZED_BYTES;
    private static final int READ_BLOCK_BYTES = 8192;
    private static final Logger log = LoggerFactory.getLogger(FileTaskLogStore.class);
    private static final ObjectMapper MARKS = new ObjectMapper();

    private final AgentResourceService resourceService;
    private final int maxEventBytes;
    private final int maxBlobBytes;
    private final DirectorySync directorySync;
    private final ConcurrentMap<TaskId, Object> taskLocks = new ConcurrentHashMap<>();
    private final ConcurrentMap<TaskId, Long> lastSequences = new ConcurrentHashMap<>();
    // How far each task's index is known to cover its events file in this run, as an end offset; absent until a read checks it.
    private final ConcurrentMap<TaskId, Long> markedThrough = new ConcurrentHashMap<>();

    public FileTaskLogStore(AgentResourceService resourceService)
    {
        this(resourceService, AgentEventEnvelope.MAX_SERIALIZED_BYTES, DEFAULT_MAX_BLOB_BYTES);
    }

    public FileTaskLogStore(AgentResourceService resourceService, int maxEventBytes, int maxBlobBytes)
    {
        this(resourceService, maxEventBytes, maxBlobBytes, FileTaskLogStore::forceDirectory);
    }

    FileTaskLogStore(AgentResourceService resourceService, int maxEventBytes, int maxBlobBytes, DirectorySync directorySync)
    {
        this.resourceService = requireNonNull(resourceService, "resourceService is null");
        checkArgument(maxEventBytes > 0 && maxBlobBytes > 0, "Log size limits must be positive");
        this.maxEventBytes = maxEventBytes;
        this.maxBlobBytes = maxBlobBytes;
        this.directorySync = requireNonNull(directorySync, "directorySync is null");
    }

    @Override
    public void append(AgentEventEnvelope envelope)
    {
        appendAll(ImmutableList.of(requireNonNull(envelope, "envelope is null")));
    }

    /** A display event costs a write, not a disk flush: flushing each one serialized a turn's streamed output behind the disk. */
    @Override
    public void appendWithoutFlush(AgentEventEnvelope envelope)
    {
        append(ImmutableList.of(requireNonNull(envelope, "envelope is null")), false);
    }

    /**
     * Appends a contiguous batch of records for one task under a single durable
     * sync. Tests that build long fixture logs use this instead of paying one
     * fsync per record through {@link #append}.
     */
    void appendAll(List<AgentEventEnvelope> envelopes)
    {
        append(envelopes, true);
    }

    private void append(List<AgentEventEnvelope> envelopes, boolean flush)
    {
        requireNonNull(envelopes, "envelopes is null");
        if (envelopes.isEmpty()) {
            return;
        }
        TaskId taskId = requireNonNull(envelopes.getFirst(), "envelope is null").taskId();
        ByteArrayOutputStream batch = new ByteArrayOutputStream();
        int[] lengths = new int[envelopes.size()];
        for (int index = 0; index < envelopes.size(); index++) {
            AgentEventEnvelope envelope = requireNonNull(envelopes.get(index), "envelope is null");
            checkArgument(taskId.equals(envelope.taskId()), "Batch spans multiple tasks");
            byte[] json = serialize(envelope);
            if (json.length > maxEventBytes) {
                throw new AgentEventTooLargeException();
            }
            lengths[index] = json.length;
            batch.write(json, 0, json.length);
            batch.write('\n');
        }

        synchronized (lock(taskId)) {
            Long cachedSequence = lastSequences.get(taskId);
            long lastSequence = cachedSequence == null ? recoverTail(taskId) : cachedSequence;
            lastSequences.putIfAbsent(taskId, lastSequence);
            for (AgentEventEnvelope envelope : envelopes) {
                if (envelope.sequence() != lastSequence + 1) {
                    throw new AgentStorageException("Expected event sequence " + (lastSequence + 1) + " but received " + envelope.sequence());
                }
                lastSequence = envelope.sequence();
            }
            TaskResources resources = resourceService.require(taskId);
            Path eventsFile = resources.eventsFile();
            long originalSize = -1;
            ByteBuffer lines = ByteBuffer.wrap(batch.toByteArray());
            try (FileChannel channel = FileChannel.open(eventsFile, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
                originalSize = channel.size();
                while (lines.hasRemaining()) {
                    channel.write(lines);
                }
                if (flush) {
                    channel.force(true);
                }
                lastSequences.put(taskId, lastSequence);
            }
            catch (IOException e) {
                lastSequences.remove(taskId);
                rollbackAppend(eventsFile, originalSize, e);
                throw new AgentStorageException("Cannot append task event", e);
            }
            mark(taskId, resources.markersFile(), envelopes, lengths, originalSize, flush);
        }
    }

    /**
     * Indexes a written batch's marked events. Only an index known to cover the log up to where the batch begins is extended; any other
     * is checked and caught up by the next read, so a mark this cannot write is never lost for good.
     */
    private void mark(TaskId taskId, Path markersFile, List<AgentEventEnvelope> envelopes, int[] lengths, long start, boolean flush)
    {
        Long through = markedThrough.get(taskId);
        if (through == null ? start != 0 : through != start) {
            return;
        }
        List<IndexedMark> marks = new ArrayList<>();
        long offset = start;
        for (int index = 0; index < envelopes.size(); index++) {
            long at = offset;
            int length = lengths[index];
            AgentEventEnvelope envelope = envelopes.get(index);
            LogMark.of(envelope).ifPresent(mark -> marks.add(new IndexedMark(envelope.sequence(), mark, at, length)));
            offset += length + 1L;
        }
        try {
            // A log that starts now starts its index, over anything a reused task folder kept.
            if (start == 0) {
                replaceIndex(markersFile, marks);
            }
            else if (!marks.isEmpty()) {
                appendIndex(markersFile, marks, flush);
            }
            markedThrough.put(taskId, offset);
        }
        catch (IOException | RuntimeException failure) {
            markedThrough.remove(taskId);
            log.warn("Could not index the log of task {}; its next read catches up", taskId, failure);
        }
    }

    @Override
    public List<AgentEventEnvelope> readMarked(TaskId taskId, Set<LogMark> marks)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(marks, "marks is null");
        synchronized (lock(taskId)) {
            TaskResources resources = resourceService.require(taskId);
            if (!Files.exists(resources.eventsFile(), NOFOLLOW_LINKS)) {
                return ImmutableList.of();
            }
            try (FileChannel events = FileChannel.open(resources.eventsFile(), StandardOpenOption.READ)) {
                long end = completeEnd(events);
                Optional<List<AgentEventEnvelope>> read = readAt(taskId, events, indexed(taskId, resources.markersFile(), events, end), marks);
                if (read.isPresent()) {
                    return read.get();
                }
                // A mark that no longer names its event: build the index again from the log, once.
                markedThrough.remove(taskId);
                Files.deleteIfExists(resources.markersFile());
                return readAt(taskId, events, indexed(taskId, resources.markersFile(), events, end), marks)
                        .orElseThrow(() -> new AgentStorageException("The task log's index does not match the log"));
            }
            catch (IOException e) {
                throw new AgentStorageException("Cannot read the task log's index", e);
            }
        }
    }

    /** The events at the marks asked for, each checked against its sequence; empty when a mark does not name its event. */
    private Optional<List<AgentEventEnvelope>> readAt(TaskId taskId, FileChannel events, List<IndexedMark> index, Set<LogMark> marks)
            throws IOException
    {
        ImmutableList.Builder<AgentEventEnvelope> read = ImmutableList.builder();
        for (IndexedMark mark : index) {
            if (marks.contains(mark.mark())) {
                Optional<AgentEventEnvelope> event = eventAt(taskId, events, mark);
                if (event.isEmpty()) {
                    return Optional.empty();
                }
                read.add(event.get());
            }
        }
        return Optional.of(read.build());
    }

    private Optional<AgentEventEnvelope> eventAt(TaskId taskId, FileChannel events, IndexedMark mark)
            throws IOException
    {
        try {
            AgentEventEnvelope event = record(events, taskId, mark.offset(), mark.offset() + mark.length() + 1).envelope();
            return event.sequence() == mark.seq() ? Optional.of(event) : Optional.empty();
        }
        catch (AgentStorageException wrongPlace) {
            return Optional.empty();
        }
    }

    /**
     * The index covering the log up to its complete end. Checked once a run: a half-written last line, and marks past the end or not
     * naming their events, are dropped; the log after the last good mark is indexed; a missing or unreadable index is built from the
     * whole log.
     */
    private List<IndexedMark> indexed(TaskId taskId, Path markersFile, FileChannel events, long end)
            throws IOException
    {
        Optional<SavedIndex> saved = readIndex(markersFile);
        Long through = markedThrough.get(taskId);
        if (through != null && through == end && saved.isPresent() && saved.get().whole()) {
            return saved.get().marks();
        }
        List<IndexedMark> good = saved.isPresent() ? good(taskId, events, saved.get().marks(), end) : ImmutableList.of();
        long from = good.isEmpty() ? 0 : good.getLast().offset() + good.getLast().length() + 1;
        List<IndexedMark> added = scan(taskId, events, from, end);
        List<IndexedMark> all = ImmutableList.<IndexedMark>builder().addAll(good).addAll(added).build();
        if (saved.isEmpty() || !saved.get().whole() || good.size() < saved.get().marks().size()) {
            replaceIndex(markersFile, all);
        }
        else if (!added.isEmpty()) {
            appendIndex(markersFile, added, true);
        }
        markedThrough.put(taskId, end);
        return all;
    }

    /** The saved marks that lie within the log in order and still name their events; none when the last kept one does not. */
    private List<IndexedMark> good(TaskId taskId, FileChannel events, List<IndexedMark> marks, long end)
            throws IOException
    {
        List<IndexedMark> kept = new ArrayList<>();
        long next = 0;
        for (IndexedMark mark : marks) {
            long after = mark.offset() + mark.length() + 1;
            if (mark.offset() < next || after > end) {
                break;
            }
            kept.add(mark);
            next = after;
        }
        // ponytail: only the last kept mark is read back, since the log only grows; every read checks each mark it uses anyway.
        return kept.isEmpty() || eventAt(taskId, events, kept.getLast()).isPresent() ? kept : ImmutableList.of();
    }

    /** The marks of the log's events from {@code from} to {@code end}. */
    private List<IndexedMark> scan(TaskId taskId, FileChannel events, long from, long end)
            throws IOException
    {
        List<IndexedMark> marks = new ArrayList<>();
        for (long position = from; position < end; ) {
            StoredRecord record = nextRecord(events, taskId, position, end);
            AgentEventEnvelope event = record.envelope();
            LogMark.of(event).ifPresent(mark -> marks.add(new IndexedMark(event.sequence(), mark, record.start(), record.byteSize())));
            position = record.end();
        }
        return marks;
    }

    /** The saved index, a half-written last line left out; empty when there is none or a line cannot be read. */
    private static Optional<SavedIndex> readIndex(Path markersFile)
    {
        if (!Files.exists(markersFile, NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        try {
            byte[] bytes = Files.readAllBytes(markersFile);
            List<IndexedMark> marks = new ArrayList<>();
            int start = 0;
            for (int index = 0; index < bytes.length; index++) {
                if (bytes[index] == '\n') {
                    marks.add(MARKS.readValue(bytes, start, index - start, IndexedMark.class));
                    start = index + 1;
                }
            }
            return Optional.of(new SavedIndex(marks, start == bytes.length));
        }
        catch (IOException | RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    private static void replaceIndex(Path markersFile, List<IndexedMark> marks)
            throws IOException
    {
        Path written = markersFile.resolveSibling(markersFile.getFileName() + ".new");
        Files.write(written, lines(marks));
        FileAgentResourceService.setOwnerFilePermissions(written);
        Files.move(written, markersFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void appendIndex(Path markersFile, List<IndexedMark> marks, boolean flush)
            throws IOException
    {
        try (FileChannel channel = FileChannel.open(markersFile, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
            ByteBuffer bytes = ByteBuffer.wrap(lines(marks));
            while (bytes.hasRemaining()) {
                channel.write(bytes);
            }
            if (flush) {
                channel.force(true);
            }
        }
    }

    private static byte[] lines(List<IndexedMark> marks)
            throws IOException
    {
        ByteArrayOutputStream lines = new ByteArrayOutputStream();
        for (IndexedMark mark : marks) {
            lines.write(MARKS.writeValueAsBytes(mark));
            lines.write('\n');
        }
        return lines.toByteArray();
    }

    /** One marked event of the log: its sequence, what it marks, and where its line sits in the events file. */
    record IndexedMark(long seq, LogMark mark, long offset, int length) {}

    private record SavedIndex(List<IndexedMark> marks, boolean whole) {}

    @Override
    public List<AgentEventEnvelope> readAfter(TaskId taskId, long afterSequence, int limit)
    {
        requireNonNull(taskId, "taskId is null");
        checkArgument(afterSequence >= 0 && limit > 0, "afterSequence must be non-negative and limit must be positive");
        synchronized (lock(taskId)) {
            return readCompleteRecords(taskId, afterSequence, limit);
        }
    }

    @Override
    public AgentHistoryPage readHistory(TaskId taskId, OptionalLong before, OptionalLong after)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(before, "before is null");
        requireNonNull(after, "after is null");
        if (before.isPresent() && after.isPresent()) {
            throw new InvalidAgentRequestException("Use either before or after, not both");
        }
        synchronized (lock(taskId)) {
            Path eventsFile = resourceService.require(taskId).eventsFile();
            try (FileChannel channel = FileChannel.open(eventsFile, StandardOpenOption.READ)) {
                long completeEnd = completeEnd(channel);
                long cursor = before.orElse(after.orElse(completeEnd));
                validateHistoryCursor(channel, cursor, completeEnd);
                long latestSequence = completeEnd == 0 ? 0 : previousRecord(channel, taskId, completeEnd).envelope().sequence();
                ArrayDeque<AgentEventEnvelope> events = new ArrayDeque<>();
                long start = cursor;
                long end = cursor;
                int bytes = 0;
                long expected = after.isPresent() && cursor > 0 ? previousRecord(channel, taskId, cursor).envelope().sequence() + 1 : 1;
                while (events.size() < HISTORY_MAX_EVENTS && (after.isPresent() ? end < completeEnd : start > 0)) {
                    StoredRecord record = after.isPresent() ? nextRecord(channel, taskId, end, completeEnd) : previousRecord(channel, taskId, start);
                    if (record.byteSize() > HISTORY_MAX_BYTES) {
                        throw new AgentStorageException("Task log record exceeds the history page size limit");
                    }
                    if (bytes + record.byteSize() > HISTORY_MAX_BYTES) {
                        break;
                    }
                    if (after.isPresent()) {
                        validateSequence(taskId, record.envelope(), expected++);
                        events.addLast(record.envelope());
                        end = record.end();
                    }
                    else {
                        if (!events.isEmpty()) {
                            validateSequence(taskId, record.envelope(), events.getFirst().sequence() - 1);
                        }
                        if (record.start() == 0) {
                            validateSequence(taskId, record.envelope(), 1);
                        }
                        events.addFirst(record.envelope());
                        start = record.start();
                    }
                    bytes += record.byteSize();
                }
                return new AgentHistoryPage(
                        ImmutableList.copyOf(events),
                        start > 0 ? OptionalLong.of(start) : OptionalLong.empty(),
                        end < completeEnd ? OptionalLong.of(end) : OptionalLong.empty(),
                        latestSequence);
            }
            catch (IOException e) {
                throw new AgentStorageException("Cannot read task history", e);
            }
        }
    }

    @Override
    public Optional<AgentEventEnvelope> findLatest(TaskId taskId, Predicate<AgentEventEnvelope> matches, int maxRecords)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(matches, "matches is null");
        checkArgument(maxRecords > 0, "maxRecords is not positive");
        synchronized (lock(taskId)) {
            Path eventsFile = resourceService.require(taskId).eventsFile();
            if (!Files.exists(eventsFile, NOFOLLOW_LINKS)) {
                return Optional.empty();
            }
            try (FileChannel channel = FileChannel.open(eventsFile, StandardOpenOption.READ)) {
                long end = completeEnd(channel);
                for (int visited = 0; end > 0 && visited < maxRecords; visited++) {
                    StoredRecord record = previousRecord(channel, taskId, end);
                    if (matches.test(record.envelope())) {
                        return Optional.of(record.envelope());
                    }
                    end = record.start();
                }
                return Optional.empty();
            }
            catch (IOException e) {
                throw new AgentStorageException("Cannot read task history", e);
            }
        }
    }

    @Override
    public long lastSequence(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        synchronized (lock(taskId)) {
            long sequence = recoverTail(taskId);
            lastSequences.put(taskId, sequence);
            return sequence;
        }
    }

    @Override
    public BlobRef writeBlob(TaskId taskId, ByteBuffer content, String mediaType)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(content, "content is null");
        checkText(mediaType, "mediaType");
        ByteBuffer bytes = content.asReadOnlyBuffer();
        int size = bytes.remaining();
        if (size > maxBlobBytes) {
            throw new AgentStorageException("Blob exceeds the configured size limit");
        }

        synchronized (lock(taskId)) {
            Path blobsDirectory = resourceService.require(taskId).blobsDirectory();
            String contentId = UUID.randomUUID().toString();
            Path blob = blobsDirectory.resolve(contentId).normalize();
            if (!blob.getParent().equals(blobsDirectory)) {
                throw new AgentStorageException("Blob path escapes the task resource directory");
            }
            try {
                try (FileChannel channel = FileChannel.open(blob, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    while (bytes.hasRemaining()) {
                        channel.write(bytes);
                    }
                    FileAgentResourceService.setOwnerFilePermissions(blob);
                    channel.force(true);
                }
                directorySync.force(blobsDirectory);
                return new BlobRef("blobs/" + contentId, mediaType, size);
            }
            catch (IOException e) {
                try {
                    Files.deleteIfExists(blob);
                }
                catch (IOException suppressed) {
                    e.addSuppressed(suppressed);
                }
                throw new AgentStorageException("Cannot write task blob", e);
            }
        }
    }

    private static void forceDirectory(Path directory)
            throws IOException
    {
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ, NOFOLLOW_LINKS)) {
            channel.force(true);
        }
    }

    @FunctionalInterface
    interface DirectorySync
    {
        void force(Path directory)
                throws IOException;
    }

    @Override
    public ByteBuffer readBlob(TaskId taskId, BlobRef blobRef)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(blobRef, "blobRef is null");
        if (blobRef.size() > maxBlobBytes) {
            throw new AgentStorageException("Blob exceeds the configured size limit");
        }

        synchronized (lock(taskId)) {
            TaskResources resources = resourceService.require(taskId);
            Path blob = resources.runtimeDirectory().resolve(blobRef.relativePath()).normalize();
            if (!resources.blobsDirectory().equals(blob.getParent()) || !Files.isRegularFile(blob, NOFOLLOW_LINKS)) {
                throw new AgentStorageException("Task blob reference is missing or unsafe");
            }
            try (FileChannel channel = FileChannel.open(blob, StandardOpenOption.READ, NOFOLLOW_LINKS)) {
                long size = channel.size();
                if (size != blobRef.size() || size > maxBlobBytes) {
                    throw new AgentStorageException("Task blob size does not match its reference");
                }
                ByteBuffer content = ByteBuffer.allocate(toIntExact(size));
                while (content.hasRemaining()) {
                    if (channel.read(content) < 0) {
                        throw new AgentStorageException("Task blob size does not match its reference");
                    }
                }
                if (channel.read(ByteBuffer.allocate(1)) >= 0) {
                    throw new AgentStorageException("Task blob size does not match its reference");
                }
                return content.flip().asReadOnlyBuffer();
            }
            catch (IOException e) {
                throw new AgentStorageException("Cannot read task blob", e);
            }
        }
    }

    private Object lock(TaskId taskId)
    {
        return taskLocks.computeIfAbsent(taskId, ignored -> new Object());
    }

    private long readLastSequence(TaskId taskId)
    {
        Path eventsFile = resourceService.require(taskId).eventsFile();
        long sequence = 0;
        try (InputStream input = Files.newInputStream(eventsFile)) {
            byte[] block = new byte[READ_BLOCK_BYTES];
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            int length;
            while ((length = input.read(block)) != -1) {
                int start = 0;
                for (int index = 0; index < length; index++) {
                    if (block[index] == '\n') {
                        appendLineBytes(line, block, start, index - start);
                        validateSequence(taskId, deserialize(line.toByteArray()), ++sequence);
                        line.reset();
                        start = index + 1;
                    }
                }
                appendLineBytes(line, block, start, length - start);
            }
            return sequence;
        }
        catch (IOException e) {
            throw new AgentStorageException("Cannot validate task log", e);
        }
    }

    private static void rollbackAppend(Path eventsFile, long originalSize, IOException failure)
    {
        if (originalSize < 0) {
            return;
        }
        try (FileChannel channel = FileChannel.open(eventsFile, StandardOpenOption.WRITE)) {
            channel.truncate(originalSize);
            channel.force(true);
        }
        catch (IOException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
    }

    private long recoverTail(TaskId taskId)
    {
        Path eventsFile = resourceService.require(taskId).eventsFile();
        try (FileChannel channel = FileChannel.open(
                eventsFile,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE)) {
            long size = channel.size();
            if (size > 0) {
                ByteBuffer byteBuffer = ByteBuffer.allocate(1);
                channel.read(byteBuffer, size - 1);
                if (byteBuffer.flip().get() != '\n') {
                    long lastNewline = findLastNewline(channel, size - 2);
                    channel.truncate(lastNewline + 1);
                    channel.force(true);
                }
            }
        }
        catch (IOException e) {
            throw new AgentStorageException("Cannot recover task log tail", e);
        }
        return readLastSequence(taskId);
    }

    private static long findLastNewline(FileChannel channel, long position)
            throws IOException
    {
        return findLastNewline(channel, position, 0);
    }

    private static long findLastNewline(FileChannel channel, long position, long lowerBound)
            throws IOException
    {
        ByteBuffer block = ByteBuffer.allocate(READ_BLOCK_BYTES);
        long end = position + 1;
        while (end > lowerBound) {
            long start = Math.max(lowerBound, end - READ_BLOCK_BYTES);
            block.clear().limit(toIntExact(end - start));
            readFully(channel, block, start);
            for (int index = block.limit() - 1; index >= 0; index--) {
                if (block.get(index) == '\n') {
                    return start + index;
                }
            }
            end = start;
        }
        return -1;
    }

    private List<AgentEventEnvelope> readCompleteRecords(TaskId taskId, long afterSequence, int limit)
    {
        Path eventsFile = resourceService.require(taskId).eventsFile();
        ImmutableList.Builder<AgentEventEnvelope> result = ImmutableList.builderWithExpectedSize(Math.min(limit, 100));
        try (FileChannel channel = FileChannel.open(eventsFile, StandardOpenOption.READ)) {
            long end = completeEnd(channel);
            long position = afterSequence == 0 ? 0 : findAfter(channel, taskId, afterSequence, limit, end);
            long expectedSequence = afterSequence;
            while (position < end && limit-- > 0) {
                StoredRecord record = nextRecord(channel, taskId, position, end);
                validateSequence(taskId, record.envelope(), ++expectedSequence);
                result.add(record.envelope());
                position = record.end();
            }
            return result.build();
        }
        catch (IOException e) {
            throw new AgentStorageException("Cannot read task log", e);
        }
    }

    private long findAfter(FileChannel channel, TaskId taskId, long sequence, int limit, long end)
            throws IOException
    {
        if (end == 0) {
            return 0;
        }
        StoredRecord last = previousRecord(channel, taskId, end);
        if (sequence >= last.envelope().sequence()) {
            return end;
        }
        // Live subscriptions are normally at the tail; do not probe old output to deliver a new event.
        if (last.envelope().sequence() - sequence <= limit) {
            while (last.envelope().sequence() > sequence + 1 && last.start() > 0) {
                StoredRecord previous = previousRecord(channel, taskId, last.start());
                validateSequence(taskId, previous.envelope(), last.envelope().sequence() - 1);
                last = previous;
            }
            return last.start();
        }
        long low = 0;
        long high = end;
        while (low < high) {
            long middle = low + (high - low) / 2;
            long start = recordStart(channel, middle);
            StoredRecord record = nextRecord(channel, taskId, start, end);
            if (record.envelope().sequence() <= sequence) {
                low = record.end();
            }
            else {
                high = start;
            }
        }
        return low;
    }

    private long recordStart(FileChannel channel, long position)
            throws IOException
    {
        long lowerBound = Math.max(0, position - maxEventBytes - 1L);
        long newline = findLastNewline(channel, position - 1, lowerBound);
        if (newline < 0 && lowerBound > 0) {
            throw new AgentStorageException("Task log record exceeds the configured size limit");
        }
        return newline + 1;
    }

    private StoredRecord previousRecord(FileChannel channel, TaskId taskId, long end)
            throws IOException
    {
        return record(channel, taskId, recordStart(channel, end - 1), end);
    }

    private StoredRecord nextRecord(FileChannel channel, TaskId taskId, long start, long completeEnd)
            throws IOException
    {
        ByteBuffer block = ByteBuffer.allocate(READ_BLOCK_BYTES);
        long limit = Math.min(completeEnd, start + maxEventBytes + 1L);
        for (long position = start; position < limit; position += block.limit()) {
            block.clear().limit(toIntExact(Math.min(READ_BLOCK_BYTES, limit - position)));
            readFully(channel, block, position);
            for (int index = 0; index < block.limit(); index++) {
                if (block.get(index) == '\n') {
                    return record(channel, taskId, start, position + index + 1);
                }
            }
        }
        throw new AgentStorageException("Task log record exceeds the configured size limit");
    }

    private StoredRecord record(FileChannel channel, TaskId taskId, long start, long end)
            throws IOException
    {
        long size = end - start - 1;
        if (size < 0 || size > maxEventBytes) {
            throw new AgentStorageException("Task log record exceeds the configured size limit");
        }
        ByteBuffer bytes = ByteBuffer.allocate(toIntExact(size));
        readFully(channel, bytes, start);
        AgentEventEnvelope envelope = deserialize(bytes.array());
        if (!envelope.taskId().equals(taskId)) {
            throw new AgentStorageException("Task log sequence is corrupt");
        }
        return new StoredRecord(start, end, envelope);
    }

    private static long completeEnd(FileChannel channel)
            throws IOException
    {
        long size = channel.size();
        return size == 0 ? 0 : findLastNewline(channel, size - 1) + 1;
    }

    private static void validateHistoryCursor(FileChannel channel, long cursor, long completeEnd)
            throws IOException
    {
        if (cursor < 0 || cursor > completeEnd) {
            throw new InvalidAgentRequestException("History cursor is outside the complete task log");
        }
        if (cursor > 0) {
            ByteBuffer preceding = ByteBuffer.allocate(1);
            readFully(channel, preceding, cursor - 1);
            if (preceding.get(0) != '\n') {
                throw new InvalidAgentRequestException("History cursor is not a complete event boundary");
            }
        }
    }

    private static void readFully(FileChannel channel, ByteBuffer bytes, long position)
            throws IOException
    {
        while (bytes.hasRemaining()) {
            if (channel.read(bytes, position + bytes.position()) < 0) {
                throw new IOException("Task log changed during a read");
            }
        }
    }

    private record StoredRecord(long start, long end, AgentEventEnvelope envelope)
    {
        private int byteSize()
        {
            return toIntExact(end - start - 1);
        }
    }

    private static void validateSequence(TaskId taskId, AgentEventEnvelope envelope, long expectedSequence)
    {
        if (!envelope.taskId().equals(taskId) || envelope.sequence() != expectedSequence) {
            throw new AgentStorageException("Task log sequence is corrupt");
        }
    }

    private void appendLineBytes(ByteArrayOutputStream line, byte[] block, int start, int length)
    {
        if (length > maxEventBytes - line.size()) {
            throw new AgentStorageException("Task log record exceeds the configured size limit");
        }
        line.write(block, start, length);
    }

    private static byte[] serialize(AgentEventEnvelope envelope)
    {
        try {
            return AgentEventJson.write(envelope);
        }
        catch (JsonProcessingException e) {
            throw new AgentStorageException("Cannot serialize task event", e);
        }
    }

    private static AgentEventEnvelope deserialize(byte[] line)
    {
        try {
            return AgentEventJson.read(line);
        }
        catch (IOException | RuntimeException e) {
            throw new AgentStorageException("Task log contains a corrupt record", e);
        }
    }
}
