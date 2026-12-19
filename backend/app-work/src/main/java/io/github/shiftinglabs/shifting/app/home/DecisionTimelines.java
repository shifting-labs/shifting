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
package io.github.shiftinglabs.shifting.app.home;

import com.google.common.collect.HashMultimap;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.SetMultimap;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.home.DecisionHistory.Entry;
import io.github.shiftinglabs.shifting.core.domain.DecisionEvent;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.store.DecisionEventStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;

/** What Decide observed, enriched with retained task and review history when a card reads its context. */
@Service
public class DecisionTimelines
{
    private final DecisionEventStore events;
    private final DecisionHistory history;
    private final AgentTaskStore tasks;
    private final WorkspaceStore workspaces;
    private final PullRequestStore pulls;

    public DecisionTimelines(DecisionEventStore events, DecisionHistory history, AgentTaskStore tasks, WorkspaceStore workspaces, PullRequestStore pulls)
    {
        this.events = requireNonNull(events, "events is null");
        this.history = requireNonNull(history, "history is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.pulls = requireNonNull(pulls, "pulls is null");
    }

    public void record(List<DecisionEvent> observations)
    {
        checkArgument(observations.size() <= 100, "Too many events");
        for (DecisionEvent event : observations) {
            if (event.work().startsWith("task:")) {
                checkArgument(event.taskId().filter(id -> event.work().equals(AgendaRefs.task(id))).isPresent() && event.workspaceId().isPresent(), "Missing task identity");
                TaskId.valueOf(AgendaRefs.id(event.work()));
            }
            else {
                checkArgument(event.work().startsWith("pr:"), "Expected a pull request or task");
                AgendaRefs.Numbered pull = AgendaRefs.numbered(event.work()).orElseThrow(() -> new IllegalArgumentException("Missing pull request number"));
                checkArgument(pull.number() > 0 && pull.workspaceId().isPresent(), "Expected a scoped pull request");
                if (event.workspaceId().isPresent()) {
                    checkArgument(pull.workspaceId().equals(event.workspaceId()), "Wrong workspace");
                }
                else {
                    checkArgument(event.taskId().isEmpty() && event.reviewId().isEmpty(), "An account's pull request has no local task");
                    rowId(pull);
                }
            }
        }
        events.save(observations);
    }

    public List<Entry> timeline(String work)
    {
        List<DecisionEvent> saved = events.history(work);
        if (saved.isEmpty()) {
            return ImmutableList.of();
        }
        DecisionEvent latest = saved.getFirst();
        Set<String> taskIds = saved.stream().flatMap(event -> event.taskId().stream()).collect(toImmutableSet());
        Set<String> reviewIds = saved.stream().flatMap(event -> event.reviewId().stream()).collect(toImmutableSet());
        Map<String, Entry> entries = new LinkedHashMap<>();
        saved.forEach(event -> entries.put(event.id(), new Entry(event.id(), event.at(), event.label(), event.text(), event.taskId(), event.reviewId())));
        // A source answer or resolved approval carries more detail than the short notification that announced it.
        history.read(latest.work(), latest.workspaceId(), taskIds, reviewIds).forEach(entry -> entries.put(entry.id(), entry));
        return entries.values().stream().sorted(comparing(Entry::at).reversed().thenComparing(Entry::id)).collect(toImmutableList());
    }

    /** Between asks a card is still readable in Updates, until the task ends or the pull request closes. */
    public List<DecisionEvent> open()
    {
        List<DecisionEvent> latest = events.latest();
        SetMultimap<String, Integer> numbers = HashMultimap.create();
        Map<String, String> liveTasks = new HashMap<>();
        if (latest.stream().anyMatch(event -> event.work().startsWith("task:"))) {
            tasks.listLive().stream().filter(task -> !task.state().terminal() && task.archivedAt().isEmpty())
                    .forEach(task -> task.workspaceId().ifPresent(id -> liveTasks.put(AgendaRefs.task(task.id().toString()), id)));
        }
        // A long-lived workspace may have many old decisions. Resolve the cached rows once per workspace.
        latest.stream().filter(event -> event.work().startsWith("pr:")).forEach(event ->
                event.workspaceId().ifPresent(id -> numbers.put(id, AgendaRefs.numbered(event.work()).orElseThrow().number())));
        Map<String, Map<Integer, PullRequest>> watched = new HashMap<>();
        for (String workspace : numbers.keySet()) {
            workspaces.findHostingRepositoryId(workspace).ifPresent(id -> watched.put(workspace, pulls.findByHostingRepository(id, numbers.get(workspace))));
        }
        return latest.stream().filter(event -> {
            if (event.work().startsWith("task:")) {
                return event.workspaceId().filter(id -> id.equals(liveTasks.get(event.work()))).isPresent();
            }
            AgendaRefs.Numbered pull = AgendaRefs.numbered(event.work()).orElseThrow();
            Optional<PullRequest> row = event.workspaceId().isPresent()
                    ? event.workspaceId().map(watched::get).map(byNumber -> byNumber.get(pull.number()))
                    : pulls.findById(rowId(pull));
            return row.filter(pr -> pr.number() == pull.number() && pr.repo().equalsIgnoreCase(pull.repo()))
                    .filter(pr -> pr.closedAt() == null && pr.mergedAt() == null && !"closed".equalsIgnoreCase(pr.state()) && !"merged".equalsIgnoreCase(pr.state())).isPresent();
        }).collect(toImmutableList());
    }

    // Outside a workspace, the scope holds both the account and the local PR row, so even this list needs no hosting session.
    private static long rowId(AgendaRefs.Numbered pull)
    {
        String scope = pull.workspaceId().orElseThrow();
        checkArgument(scope.matches("account-[0-9]+-[0-9]+"), "Invalid account scope");
        return Long.parseLong(scope.substring(scope.lastIndexOf('-') + 1));
    }
}
