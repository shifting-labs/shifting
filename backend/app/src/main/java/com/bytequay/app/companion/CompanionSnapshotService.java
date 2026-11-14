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
package com.bytequay.app.companion;

import com.bytequay.app.agent.RunningTask;
import com.bytequay.app.agent.RunningTaskReader;
import com.bytequay.app.companion.CompanionHttpContract.Snapshot;
import com.bytequay.app.companion.CompanionHttpContract.Task;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Comparator.comparing;
import static java.util.Comparator.comparingInt;
import static java.util.Comparator.reverseOrder;
import static java.util.Objects.requireNonNull;

/** Allowlisted lifecycle cards only; reading this projection never opens task history, checkout files, or provider logs. */
@Service
public class CompanionSnapshotService
{
    // Leave room for the Mac's identity and signature inside the transport's 256 KiB payload bound.
    static final int MAX_BYTES = 240 * 1024;
    private static final int MAX_TASKS = 200;

    private final RunningTaskReader tasks;
    private final ObjectMapper mapper;
    private final CompanionAttentionReader attention;

    public CompanionSnapshotService(RunningTaskReader tasks, ObjectMapper mapper, CompanionAttentionReader attention)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.attention = requireNonNull(attention, "attention is null");
    }

    public Snapshot current()
    {
        CompanionAttentionContract.Index index = attention.current();
        List<Task> selected = new ArrayList<>();
        boolean truncated = false;
        List<RunningTask> ordered = tasks.current().stream().sorted(comparingInt(CompanionSnapshotService::priority)
                .thenComparing(comparing(RunningTask::startedAt, reverseOrder())).thenComparing(RunningTask::id)).collect(toImmutableList());
        for (RunningTask task : ordered) {
            if (selected.size() == MAX_TASKS || !identity(task.id()) || !identity(task.workspaceId()) || !identity(task.targetId())) {
                truncated = true;
                continue;
            }
            String title = bounded(task.title(), 2000);
            String repository = bounded(task.repository(), 1600);
            truncated |= !title.equals(task.title()) || !repository.equals(task.repository());
            selected.add(new Task(task.id(), task.workspaceId(), title, repository, task.kind().name(), task.targetId(), task.status().name(),
                    task.startedAt().toEpochMilli(), task.expiresAt().map(value -> value.toEpochMilli()),
                    task.pullRequestNumber().isPresent() ? Optional.of(task.pullRequestNumber().getAsInt()) : Optional.empty(), task.agent()));
            // false is one byte longer than true; reserve the larger envelope while selecting cards.
            if (encodedSize(new Snapshot(1, selected, false, index.entries(), false)) > MAX_BYTES) {
                selected.removeLast();
                truncated = true;
            }
        }
        return new Snapshot(1, selected, truncated, index.entries(), index.truncated());
    }

    private int encodedSize(Snapshot snapshot)
    {
        try {
            return mapper.writeValueAsBytes(snapshot).length;
        }
        catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Could not encode companion task status", impossible);
        }
    }

    private static int priority(RunningTask task)
    {
        return switch (task.status()) {
            case WAITING, BLOCKED -> 0;
            case RUNNING -> 1;
            case COMPLETED, FAILED, STOPPED -> 2;
        };
    }

    static boolean identity(String value)
    {
        return value != null && !value.isBlank() && StandardCharsets.UTF_8.newEncoder().canEncode(value)
                && value.getBytes(StandardCharsets.UTF_8).length <= 256 && value.codePoints().noneMatch(Character::isISOControl);
    }

    static String bounded(String value, int maximumBytes)
    {
        int bytes = 0;
        int end = 0;
        while (end < value.length()) {
            int point = value.codePointAt(end);
            int count = point <= 0x7F ? 1 : point <= 0x7FF ? 2 : point <= 0xFFFF ? 3 : 4;
            if (bytes + count > maximumBytes || point >= Character.MIN_SURROGATE && point <= Character.MAX_SURROGATE) {
                break;
            }
            bytes += count;
            end += Character.charCount(point);
        }
        return value.substring(0, end);
    }
}
