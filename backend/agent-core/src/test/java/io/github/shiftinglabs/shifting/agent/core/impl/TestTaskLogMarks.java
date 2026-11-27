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
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ActivityState;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.DeliveryKind;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.LifecyclePhase;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessageKind;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessagePhase;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.github.shiftinglabs.shifting.agent.core.AgentEventSource.root;
import static org.assertj.core.api.Assertions.assertThat;

class TestTaskLogMarks
{
    private static final Set<LogMark> WORDS = EnumSet.of(LogMark.USER, LogMark.ANSWER);

    @TempDir
    private Path temporaryDirectory;

    private FileAgentResourceService resources;
    private TaskId taskId;
    private TurnId first;
    private TurnId second;

    @BeforeEach
    void setUp()
    {
        resources = new FileAgentResourceService(temporaryDirectory.resolve("runtime"));
        taskId = TaskId.random();
        resources.allocate(taskId);
        first = TurnId.random();
        second = TurnId.random();
    }

    @Test
    void readsEachTurnsWordsAndFinalMessageFromItsPlaceInTheLog()
            throws IOException
    {
        FileTaskLogStore store = new FileTaskLogStore(resources);
        List<AgentEventEnvelope> log = firstTurn();
        store.append(log.get(0));
        log.subList(1, log.size()).forEach(store::appendWithoutFlush);

        assertThat(store.readMarked(taskId, WORDS)).extracting(AgentEventEnvelope::sequence).containsExactly(2L, 5L, 6L);
        assertThat(store.readMarked(taskId, EnumSet.allOf(LogMark.class))).extracting(AgentEventEnvelope::sequence).containsExactly(1L, 2L, 5L, 6L, 8L);
        assertThat(Files.readAllLines(markers())).hasSize(5);
        // A store without the index finds the same events by walking the log.
        InMemoryTaskLogStore walked = new InMemoryTaskLogStore();
        log.forEach(walked::append);
        assertThat(walked.readMarked(taskId, WORDS)).isEqualTo(store.readMarked(taskId, WORDS));

        // Keeping only the transcript keeps its index.
        resources.deleteExceptTranscript(taskId);
        assertThat(markers()).exists();
    }

    @Test
    void buildsAMissingIndexAndRepairsOneThatBrokeOrFellBehind()
            throws IOException
    {
        FileTaskLogStore store = new FileTaskLogStore(resources);
        firstTurn().forEach(store::append);
        List<AgentEventEnvelope> words = store.readMarked(taskId, WORDS);

        // A task logged before the index existed gets it on its first read.
        Files.delete(markers());
        assertThat(new FileTaskLogStore(resources).readMarked(taskId, WORDS)).isEqualTo(words);
        assertThat(Files.readAllLines(markers())).hasSize(5);

        // A half-written last line is dropped and the index written whole again.
        Files.writeString(markers(), "{\"seq\":9,\"ma", StandardOpenOption.APPEND);
        assertThat(new FileTaskLogStore(resources).readMarked(taskId, WORDS)).isEqualTo(words);
        assertThat(Files.readString(markers())).endsWith("\n");

        // A mark that no longer names its event makes the index be built again from the log.
        List<String> index = Files.readAllLines(markers());
        Matcher user = Pattern.compile("\"offset\":(\\d+),\"length\":(\\d+)").matcher(index.get(1));
        assertThat(user.find()).isTrue();
        long next = Long.parseLong(user.group(1)) + Long.parseLong(user.group(2)) + 1;
        index.set(1, user.replaceFirst("\"offset\":" + next + ",\"length\":" + user.group(2)));
        Files.write(markers(), index);
        assertThat(new FileTaskLogStore(resources).readMarked(taskId, WORDS)).isEqualTo(words);
        assertThat(Files.readAllLines(markers()).get(1)).isNotEqualTo(index.get(1));

        // Events written while the index is unchecked, as after a restart, are indexed by the next read.
        FileTaskLogStore restarted = new FileTaskLogStore(resources);
        secondTurn().forEach(restarted::append);
        assertThat(restarted.readMarked(taskId, WORDS)).extracting(AgentEventEnvelope::sequence).containsExactly(2L, 5L, 6L, 10L, 11L);
        assertThat(Files.readAllLines(markers())).hasSize(9);
    }

    @Test
    void dropsMarksForAnEndTheLogLost()
            throws IOException
    {
        FileTaskLogStore store = new FileTaskLogStore(resources);
        firstTurn().forEach(store::append);
        secondTurn().forEach(store::append);
        assertThat(Files.readAllLines(markers())).hasSize(9);

        // An operating-system crash can lose an unflushed tail of the log while the index kept its marks.
        long firstTurnEnd = 0;
        List<String> lines = Files.readAllLines(resources.require(taskId).eventsFile());
        for (int line = 0; line < 8; line++) {
            firstTurnEnd += lines.get(line).getBytes(StandardCharsets.UTF_8).length + 1;
        }
        try (FileChannel events = FileChannel.open(resources.require(taskId).eventsFile(), StandardOpenOption.WRITE)) {
            events.truncate(firstTurnEnd);
        }

        assertThat(new FileTaskLogStore(resources).readMarked(taskId, WORDS)).extracting(AgentEventEnvelope::sequence).containsExactly(2L, 5L, 6L);
        assertThat(Files.readAllLines(markers())).hasSize(5);
    }

    private Path markers()
    {
        return resources.require(taskId).markersFile();
    }

    /** A turn as it is logged: started, the user's words, work, a steer, the answer, a subagent's own answer, ended. */
    private List<AgentEventEnvelope> firstTurn()
    {
        AgentEventSource subagent = new AgentEventSource(Optional.of("thread-2"), Optional.of("thread-1"), Optional.of("root/reviewer"), Optional.empty(), Optional.empty(),
                Optional.empty());
        return ImmutableList.of(
                envelope(1, first, root(), new AgentEventPayload.Lifecycle(LifecyclePhase.TURN_STARTED, "Turn started")),
                envelope(2, first, root(), new AgentEventPayload.UserMessage("Fix the flaky retry test", ImmutableList.of(), DeliveryKind.TURN)),
                envelope(3, first, root(), new AgentEventPayload.ToolActivity("Read", ActivityState.COMPLETED, "read a file", Optional.empty(), Optional.empty())),
                envelope(4, first, root(), new AgentEventPayload.AssistantMessage(MessageKind.COMMENTARY, MessagePhase.FINAL, "Looking at the retry loop")),
                envelope(5, first, root(), new AgentEventPayload.UserMessage("Keep the old timeout", ImmutableList.of(), DeliveryKind.STEER)),
                envelope(6, first, root(), new AgentEventPayload.AssistantMessage(MessageKind.ANSWER, MessagePhase.FINAL, "The test waits for the retry now.")),
                envelope(7, first, subagent, new AgentEventPayload.AssistantMessage(MessageKind.ANSWER, MessagePhase.FINAL, "Reviewed: no findings.")),
                envelope(8, first, root(), new AgentEventPayload.Lifecycle(LifecyclePhase.TURN_COMPLETED, "Turn completed")));
    }

    private List<AgentEventEnvelope> secondTurn()
    {
        return ImmutableList.of(
                envelope(9, second, root(), new AgentEventPayload.Lifecycle(LifecyclePhase.TURN_STARTED, "Turn started")),
                envelope(10, second, root(), new AgentEventPayload.UserMessage("Now rebase onto main", ImmutableList.of(), DeliveryKind.QUEUED)),
                envelope(11, second, root(), new AgentEventPayload.AssistantMessage(MessageKind.ANSWER, MessagePhase.FINAL, "Rebased.")),
                envelope(12, second, root(), new AgentEventPayload.Lifecycle(LifecyclePhase.INTERRUPTED, "Interrupted")));
    }

    private AgentEventEnvelope envelope(long sequence, TurnId turn, AgentEventSource source, AgentEventPayload payload)
    {
        return new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), sequence, taskId, Optional.of(turn), source,
                Instant.parse("2026-11-20T09:00:00Z").plusSeconds(sequence), payload);
    }
}
