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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.CachedPrMetadata;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/**
 * What is happening on today's open pull request picks right now. A pick is written when the day fills, so what runs on it, what holds
 * it, and whether the user may rerun its checks are read when Today is, from stored checks, CI Autofix runs and agent turns.
 */
@Component
class PickLive
{
    // The newest CI Autofix runs are enough: an older run on an open pick is long settled.
    private static final int RUNS = 50;

    private final PullRequestStore pullRequests;
    private final PrDetailStore details;
    private final CiAutofixStore ciRuns;
    private final AgentTurnStore turns;
    private final AgentTaskStore tasks;
    private final TaskPullRequestOwnership ownership;

    PickLive(PullRequestStore pullRequests, PrDetailStore details, CiAutofixStore ciRuns, AgentTurnStore turns, AgentTaskStore tasks, TaskPullRequestOwnership ownership)
    {
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.details = requireNonNull(details, "details is null");
        this.ciRuns = requireNonNull(ciRuns, "ciRuns is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
    }

    /**
     * @param running what runs on it, such as its checks; empty when nothing does
     * @param note what holds it, such as a paused CI Autofix
     * @param openOnly whether its button can only open it: GitHub reruns checks only for a user with write access
     */
    record Live(Optional<String> running, Optional<String> note, boolean openOnly)
    {
        static final Live NONE = new Live(Optional.empty(), Optional.empty(), false);
    }

    /** The open pull request picks that have something running or holding them, by ref. */
    Map<String, Live> of(List<AgendaItem> open)
    {
        List<AgendaItem> pulls = open.stream().filter(item -> AgendaRefs.kind(item.ref()) == AgendaRefs.Kind.PR).toList();
        if (pulls.isEmpty()) {
            return ImmutableMap.of();
        }
        Map<String, CiAutofixRun> runs = new HashMap<>();
        for (CiAutofixRun run : ciRuns.listRecent(RUNS)) {
            runs.merge(AgendaRefs.pull(run.scope().pullRequest().repoFullName(), run.scope().pullRequest().number()), run,
                    (left, right) -> left.createdAt().isAfter(right.createdAt()) ? left : right);
        }
        Set<String> working = turns.listRecoverable().stream()
                .filter(turn -> turn.state() == TurnState.RUNNING)
                .map(AgentTurn::taskId)
                .distinct()
                .flatMap(taskId -> tasks.find(taskId).flatMap(ownership::linkedPullRequest).stream())
                .map(pr -> AgendaRefs.pull(pr.repo(), pr.number()))
                .collect(toImmutableSet());
        ImmutableMap.Builder<String, Live> live = ImmutableMap.builder();
        for (AgendaItem item : pulls) {
            Optional<PullRequest> pr = AgendaRefs.numbered(item.ref())
                    .flatMap(ref -> pullRequests.findIdByRepoAndNumber(ref.repo(), ref.number()))
                    .flatMap(pullRequests::findById);
            if (pr.isEmpty()) {
                continue;
            }
            Optional<CiAutofixRun> run = Optional.ofNullable(runs.get(item.ref()));
            Optional<String> running = pr.filter(value -> value.ciStatus() == PullRequestDetail.CiStatus.PENDING).map(ignored -> "Its checks are running.")
                    // A run waiting for its base to be fixed watches; it does not work.
                    .or(() -> run.filter(value -> value.status() == CiAutofixRun.Status.ACTIVE && value.baseFailureWarning().isEmpty())
                            .map(ignored -> "CI Autofix is working on it."))
                    .or(() -> Optional.of("A task is working on it.").filter(ignored -> working.contains(item.ref())));
            Optional<String> note = run.filter(value -> value.status() == CiAutofixRun.Status.PAUSED)
                    .map(value -> "CI Autofix is paused." + value.summary().map(summary -> " " + summary.split("(?<=\\.)\\s", 2)[0]).orElse(""));
            boolean openOnly = item.action() == AgendaItem.Action.RERUN
                    && details.findMetadata(pr.orElseThrow().id()).flatMap(CachedPrMetadata::viewerCanWrite).filter(Boolean::booleanValue).isEmpty();
            if (running.isPresent() || note.isPresent() || openOnly) {
                live.put(item.ref(), new Live(running, note, openOnly));
            }
        }
        return live.buildKeepingLast();
    }
}
