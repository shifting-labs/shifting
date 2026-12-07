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
package io.github.shiftinglabs.shifting.app.discussion;

import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentCompletionService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGate;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestDetailRefreshed;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestsRefreshed;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestReplacementStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/**
 * Completes and archives idle interactive tasks using cached pull requests and the completion service's worktree checks.
 * Auto-Review fix reads refreshed comments before an open pull request's task is considered for archiving.
 */
@Component
public class PullRequestTaskWatcher
{
    private static final Logger log = LoggerFactory.getLogger(PullRequestTaskWatcher.class);
    private static final Set<String> ENDED = ImmutableSet.of("merged", "closed");
    private static final Duration WITHOUT_PULL_REQUEST = Duration.ofDays(7);
    private static final Duration WITH_OPEN_PULL_REQUEST = Duration.ofDays(14);
    private static final Duration WITH_ENDED_PULL_REQUESTS = Duration.ofDays(1);

    private final AgentTaskStore tasks;
    private final TaskPullRequestOwnership ownership;
    private final AgentCompletionService completions;
    private final AgentServingGate gate;
    private final ReviewFixService reviewFixes;
    private final PullRequestStore pullRequests;
    private final PullRequestReplacementStore replacements;
    private final PrDetailStore details;
    private final TaskArchiveHold hold;
    private final Clock clock;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("pull-request-followup-", 0).factory());

    public PullRequestTaskWatcher(
            AgentTaskStore tasks,
            TaskPullRequestOwnership ownership,
            AgentCompletionService completions,
            AgentServingGate gate,
            ReviewFixService reviewFixes,
            PullRequestStore pullRequests,
            PullRequestReplacementStore replacements,
            PrDetailStore details,
            TaskArchiveHold hold,
            Clock clock)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.completions = requireNonNull(completions, "completions is null");
        this.gate = requireNonNull(gate, "gate is null");
        this.reviewFixes = requireNonNull(reviewFixes, "reviewFixes is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.replacements = requireNonNull(replacements, "replacements is null");
        this.details = requireNonNull(details, "details is null");
        this.hold = requireNonNull(hold, "hold is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(initialDelayString = "PT1H", fixedDelayString = "PT1H")
    public void sweepIdleTasks()
    {
        executor.execute(() -> pass(false));
    }

    /** The event arrives on the scheduler or an HTTP thread, so the pass runs on the watcher's own thread. */
    @EventListener
    public void onPullRequestsRefreshed(PullRequestsRefreshed event)
    {
        executor.execute(() -> pass(true));
    }

    /** A detail refresh can be the first to observe the terminal state of a pull request. */
    @EventListener
    public void onDetailRefreshed(PullRequestDetailRefreshed event)
    {
        executor.execute(() -> afterDetailRefresh(event.repo(), event.number()));
    }

    void afterDetailRefresh(String repo, int number)
    {
        // ponytail: a whole completion pass for each ended refresh; narrow it to the tasks owning that pull request if passes show up in profiles.
        if (pullRequests.findIdByRepoAndNumber(repo, number).flatMap(pullRequests::findById).filter(PullRequestTaskWatcher::ended).isPresent()) {
            pass(false);
        }
    }

    void pass(boolean commentsRefreshed)
    {
        if (!gate.isReady()) {
            return;
        }
        Instant now = clock.instant();
        Instant earliest = now.minus(WITH_ENDED_PULL_REQUESTS);
        for (AgentTask task : tasks.listLive()) {
            if (!eligible(task) || (!commentsRefreshed && task.updatedAt().isAfter(earliest))) {
                continue;
            }
            try {
                if (replacements.find(task.id().toString()).filter(operation -> !operation.completed()).isPresent()) {
                    continue;
                }
                List<PullRequest> owned = ownership.pullRequests(task);
                boolean allEnded = !owned.isEmpty() && owned.stream().allMatch(PullRequestTaskWatcher::ended);
                if (commentsRefreshed && !allEnded) {
                    reviewFixes.request(task);
                }
                if (archiveDue(task, owned, allEnded, now) && !hold.holds(task.id())) {
                    Set<Long> ids = owned.stream().map(PullRequest::id).collect(toImmutableSet());
                    Set<String> publishedHeads = ids.isEmpty() ? ImmutableSet.of() : ImmutableSet.copyOf(details.findHeadShas(ids).values());
                    completions.completeAndArchiveIdleTask(task.id(), task.version(), publishedHeads);
                }
            }
            catch (RuntimeException refused) {
                log.info("Pull request follow-up on task {} was deferred: {}", task.id(), refused.toString());
            }
        }
    }

    private boolean archiveDue(AgentTask task, List<PullRequest> owned, boolean allEnded, Instant now)
    {
        if (owned.isEmpty()) {
            // An assigned request can be missing from the local cache.
            return !task.updatedAt().isAfter(now.minus(WITHOUT_PULL_REQUEST)) && ownership.assignedPullRequests(task).isEmpty();
        }
        if (owned.stream().anyMatch(TaskPullRequestOwnership::isOpen)) {
            return !task.updatedAt().isAfter(now.minus(WITH_OPEN_PULL_REQUEST));
        }
        Instant cutoff = now.minus(WITH_ENDED_PULL_REQUESTS);
        return allEnded && !task.updatedAt().isAfter(cutoff) && owned.stream().noneMatch(pullRequest -> endedAt(pullRequest).isAfter(cutoff));
    }

    private static Instant endedAt(PullRequest pullRequest)
    {
        return Optional.ofNullable(pullRequest.mergedAt()).or(() -> Optional.ofNullable(pullRequest.closedAt())).orElse(pullRequest.updatedAt());
    }

    private static boolean ended(PullRequest pullRequest)
    {
        return ENDED.contains(pullRequest.state().toLowerCase(Locale.ROOT));
    }

    private static boolean eligible(AgentTask task)
    {
        // A running turn may be mid-edit, so completion waits for the next refresh.
        return task.interactive() && task.archivedAt().isEmpty() && task.taskWorktree().isPresent()
                && task.worktreeRemovedAt().isEmpty() && task.worktreeMutationClaim().isEmpty();
    }

    @PreDestroy
    public void close()
    {
        executor.shutdownNow();
    }
}
