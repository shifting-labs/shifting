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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.agent.RunningTaskReader;
import io.github.shiftinglabs.shifting.app.calendar.ReminderService;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Ringing;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Snapshot;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Task;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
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
    // A handful ring at once; this many keeps the snapshot's bound safe whatever their titles.
    private static final int MAX_REMINDERS = 20;

    private final RunningTaskReader tasks;
    private final ObjectMapper mapper;
    private final CompanionAttentionReader attention;
    private final ReminderService reminders;

    public CompanionSnapshotService(RunningTaskReader tasks, ObjectMapper mapper, CompanionAttentionReader attention, ReminderService reminders)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.attention = requireNonNull(attention, "attention is null");
        this.reminders = requireNonNull(reminders, "reminders is null");
    }

    /** The reminders ringing on the phones, the earliest first. */
    List<Ringing> ringing()
    {
        return reminders.ringingOnPhone().stream().limit(MAX_REMINDERS)
                .map(reminder -> new Ringing(reminder.id(), CompanionReadBounds.text(reminder.title(), 256), reminder.at().toEpochMilli(), reminder.ringsAt().toEpochMilli()))
                .collect(toImmutableList());
    }

    public Snapshot current()
    {
        CompanionAttentionContract.Index index = attention.current();
        List<Ringing> ringing = ringing();
        List<Task> selected = new ArrayList<>();
        boolean truncated = false;
        // false is one byte longer than true; reserve the larger envelope while selecting cards. A card adds its own bytes and, after the first,
        // a comma; encoding the whole snapshot again for each card made selection quadratic in them.
        int size = encodedSize(new Snapshot(1, ImmutableList.of(), false, index.entries(), false, ringing));
        List<RunningTask> ordered = tasks.current().stream().sorted(comparingInt(CompanionSnapshotService::priority)
                .thenComparing(comparing(RunningTask::startedAt, reverseOrder())).thenComparing(RunningTask::id)).collect(toImmutableList());
        for (RunningTask task : ordered) {
            if (selected.size() == MAX_TASKS || !identity(task.id()) || !identity(task.workspaceId()) || !identity(task.targetId())) {
                truncated = true;
                continue;
            }
            String title = CompanionReadBounds.text(task.title(), 2000);
            String repository = CompanionReadBounds.text(task.repository(), 1600);
            truncated |= !title.equals(task.title()) || !repository.equals(task.repository());
            Task card = new Task(task.id(), task.workspaceId(), title, repository, task.kind().name(), task.targetId(), task.status().name(),
                    task.startedAt().toEpochMilli(), task.expiresAt().map(value -> value.toEpochMilli()),
                    task.pullRequestNumber().isPresent() ? Optional.of(task.pullRequestNumber().getAsInt()) : Optional.empty(), task.agent());
            int added = encodedSize(card) + (selected.isEmpty() ? 0 : 1);
            if (size + added > MAX_BYTES) {
                truncated = true;
                continue;
            }
            selected.add(card);
            size += added;
        }
        return new Snapshot(1, selected, truncated, index.entries(), index.truncated(), ringing);
    }

    private int encodedSize(Object value)
    {
        try {
            return mapper.writeValueAsBytes(value).length;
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
}
