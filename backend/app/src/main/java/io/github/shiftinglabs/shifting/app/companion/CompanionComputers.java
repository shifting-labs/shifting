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

import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.companion.CompanionComputerContract.ComputerStatus;
import io.github.shiftinglabs.shifting.app.companion.CompanionComputerContract.Repository;
import io.github.shiftinglabs.shifting.app.companion.CompanionComputerContract.Task;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;

/**
 * The account's computers as each knows the others: a Mac says which of its tasks opened which pull request, and a task host keeps what
 * each Mac last said, in memory. A Mac says it again every few minutes, so a host that restarted forgets it only briefly.
 */
@Service
public class CompanionComputers
{
    /** Older than this, a Mac's word is dropped: it stopped sending, as when its phones went back to iCloud. */
    static final Duration KEPT = Duration.ofMinutes(15);

    private record Held(ComputerStatus status, long at) {}

    /** What a Mac said its task is. */
    public record ComputerTask(String computerId, Task task) {}

    private final WorkspaceStore workspaces;
    private final AgentTaskStore tasks;
    private final PullRequestTaskStore assignments;
    private final Clock clock;
    private final Map<String, Held> held = new ConcurrentHashMap<>();

    public CompanionComputers(WorkspaceStore workspaces, AgentTaskStore tasks, PullRequestTaskStore assignments, Clock clock)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.assignments = requireNonNull(assignments, "assignments is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** This computer's watched repositories and the tasks that opened a pull request in them, up to the contract's caps. */
    public ComputerStatus status()
    {
        List<Repository> repositories = new ArrayList<>();
        List<Task> opened = new ArrayList<>();
        for (Workspace workspace : workspaces.findAll()) {
            String repository = workspace.monitoredRepository().fullName();
            if (repositories.size() == CompanionComputerContract.MAX_REPOSITORIES || !identity(workspace.id()) || !identity(repository)
                    || !identity(workspace.server().host())) {
                continue;
            }
            repositories.add(new Repository(workspace.id(), repository, workspace.provider().name(), workspace.server().host()));
            List<AgentTask> interactive = tasks.listByWorkspace(workspace.id()).stream().filter(AgentTask::interactive).toList();
            Map<String, Integer> numbers = assignments.findAssignedNumbers(workspace.id(), interactive.stream().map(task -> task.id().toString()).collect(toImmutableSet()));
            for (AgentTask task : interactive) {
                Optional.ofNullable(numbers.get(task.id().toString())).filter(number -> number > 0).ifPresent(number -> opened.add(
                        new Task(task.id().toString(), workspace.id(), text(task.title(), 2000), task.state().name(), number)));
            }
        }
        return new ComputerStatus(1, repositories, opened.stream().limit(CompanionComputerContract.MAX_TASKS).toList());
    }

    /** What a computer of the account said; the server checked that it is one. */
    public void keep(String computerId, ComputerStatus status)
    {
        held.put(CompanionRequestContract.uuid(computerId), new Held(requireNonNull(status, "status is null"), clock.millis()));
    }

    /** The task on another computer that opened this pull request, named by its repository's server, full name and number. */
    public Optional<ComputerTask> task(String serverHost, String repository, int number)
    {
        long since = clock.millis() - KEPT.toMillis();
        held.values().removeIf(entry -> entry.at() < since);
        return held.entrySet().stream()
                .sorted(Comparator.comparing(entry -> -entry.getValue().at()))
                .flatMap(entry -> entry.getValue().status().repositories().stream()
                        .filter(found -> found.serverHost().equalsIgnoreCase(serverHost) && found.repository().equalsIgnoreCase(repository))
                        .flatMap(found -> entry.getValue().status().tasks().stream()
                                .filter(task -> task.workspaceId().equals(found.workspaceId()) && task.pullRequestNumber() == number))
                        .map(task -> new ComputerTask(entry.getKey(), task)))
                .findFirst();
    }
}
