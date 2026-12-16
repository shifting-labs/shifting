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
package io.github.shiftinglabs.shifting.app.workitem;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.service.epic.EpicNextWork;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestDetailRefreshed;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestsRefreshed;
import io.github.shiftinglabs.shifting.app.utils.ContextText;
import io.github.shiftinglabs.shifting.core.domain.GoalItem;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.PrCheckRunState;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * Follows the pull requests of open work: the work picks up a pull request its task published, a linked one still open is refreshed
 * whenever the lists are, and each change in its real status is recorded once on the work it concerns: a pull request open and waiting for
 * review, a review approving it or still requesting changes, checks failing on its head commit, and its merge. A merge concludes work done on
 * a merged delivery and has an Epic's next work picked for the user to start.
 */
@Component
public class GoalDeliveries
{
    private static final Logger log = LoggerFactory.getLogger(GoalDeliveries.class);
    private static final int MAX_REVIEW = 1_000;
    private static final int MAX_CHECKS = 5;
    // Conclusions that need the author; a cancelled or skipped run, or one waiting for approval, does not.
    private static final Set<String> FAILED = ImmutableSet.of("failure", "timed_out", "startup_failure");

    private final WorkspaceStore workspaces;
    private final ObjectProvider<WorkItemService> work;
    private final ObjectProvider<PullRequestRefreshService> refresh;
    private final PullRequestStore pullRequests;
    private final PrDetailStore details;
    private final ObjectProvider<EpicNextWork> next;
    private final ObjectProvider<WorkItemCloser> closer;
    private final ObjectProvider<IssueDevelopmentService> development;
    private final Executor executor;

    @Autowired
    public GoalDeliveries(WorkspaceStore workspaces, ObjectProvider<WorkItemService> work, ObjectProvider<PullRequestRefreshService> refresh, PullRequestStore pullRequests,
            PrDetailStore details, ObjectProvider<EpicNextWork> next, ObjectProvider<WorkItemCloser> closer, ObjectProvider<IssueDevelopmentService> development)
    {
        this(workspaces, work, refresh, pullRequests, details, next, closer, development,
                Executors.newSingleThreadExecutor(Thread.ofVirtual().name("goal-deliveries-", 0).factory()));
    }

    GoalDeliveries(WorkspaceStore workspaces, ObjectProvider<WorkItemService> work, ObjectProvider<PullRequestRefreshService> refresh, PullRequestStore pullRequests,
            PrDetailStore details, ObjectProvider<EpicNextWork> next, ObjectProvider<WorkItemCloser> closer, ObjectProvider<IssueDevelopmentService> development,
            Executor executor)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.work = requireNonNull(work, "work is null");
        this.refresh = requireNonNull(refresh, "refresh is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.details = requireNonNull(details, "details is null");
        this.next = requireNonNull(next, "next is null");
        this.closer = requireNonNull(closer, "closer is null");
        this.development = requireNonNull(development, "development is null");
        this.executor = requireNonNull(executor, "executor is null");
    }

    /** Merges that happened while Shifting was stopped are recorded once it starts. */
    @EventListener(ApplicationReadyEvent.class)
    public void restore()
    {
        executor.execute(() -> record(Optional.empty()));
    }

    /** A detail refresh may show the merge of a pull request that open work links. */
    @EventListener
    public void detailRefreshed(PullRequestDetailRefreshed event)
    {
        String key = GoalItem.numberedKey(event.repo(), event.number());
        executor.execute(() -> record(Optional.of(key)));
    }

    /** A list refresh says nothing about a linked pull request, so open work asks for each one it should follow. */
    @EventListener
    public void listsRefreshed(PullRequestsRefreshed event)
    {
        executor.execute(this::follow);
    }

    void follow()
    {
        for (WorkItemView item : open(Optional.empty())) {
            try {
                WorkItemView current = work.getObject().linkRelated(item.workspaceId(), item.id());
                for (GoalItemView link : current.links()) {
                    if (link.kind() == GoalItemKind.PULL_REQUEST && (link.state() == GoalItemState.WORKING
                            || link.state() == GoalItemState.UNKNOWN && published(current, link))) {
                        GoalReferenceReader.NumberedKey pull = GoalReferenceReader.NumberedKey.parse(link.key());
                        refresh.getObject().refreshDetail(pull.repo(), pull.number());
                    }
                }
            }
            catch (RuntimeException failure) {
                log.debug("Work {} could not follow its pull requests: {}", item.id(), failure.toString());
            }
        }
        record(Optional.empty());
        // Done work may have waited for a linked task to finish before its source could close.
        closer.getObject().closeReady();
    }

    /**
     * Records each change in the real status of the work's pull requests once per work item, as a receipt: its merge, which may conclude the
     * work; while it is open, that it waits for review, each reviewer's latest verdict approving it or still requesting changes, and checks
     * failing on its head commit.
     *
     * @param pullRequest the one pull request a detail refresh read, or every linked one
     */
    void record(Optional<String> pullRequest)
    {
        for (WorkItemView item : open(pullRequest)) {
            boolean settled = false;
            for (GoalItemView link : item.links()) {
                if (link.kind() != GoalItemKind.PULL_REQUEST) {
                    continue;
                }
                boolean ended = link.state() == GoalItemState.MERGED || link.state() == GoalItemState.ENDED;
                if (!ended && !pullRequest.map(link.key()::equals).orElse(true)) {
                    continue;
                }
                if (ended && published(item, link)) {
                    try {
                        link.url().ifPresent(url -> development.getObject().pullRequestEnded(item.workspaceId(), item.id(), link.key(), url, link.state() == GoalItemState.MERGED));
                    }
                    catch (RuntimeException failure) {
                        log.warn("Could not post the outcome of {} on work {}", link.key(), item.id(), failure);
                    }
                }
                if (link.state() == GoalItemState.ENDED) {
                    recordOnce(item, "unmerged:" + link.key(), "Pull request " + link.label() + " closed without merging: " + link.title());
                    settled = true;
                }
                else if (link.state() == GoalItemState.MERGED) {
                    if (recordOnce(item, "merged:" + link.key(), "Pull request " + link.label() + " merged: " + link.title()) && item.epicId().isPresent()) {
                        next.getObject().merged(item, link.label());
                    }
                    settled = true;
                }
                else if (link.state() == GoalItemState.WORKING) {
                    recordOnce(item, "opened:" + link.key(), "Pull request " + link.label() + " opened: " + link.title());
                    Optional<StoredPrDetail> detail = stored(link.key());
                    for (PrReviewState review : verdicts(detail, "CHANGES_REQUESTED")) {
                        String said = review.body() == null || review.body().isBlank() ? "" : ": " + ContextText.excerpt(review.body(), MAX_REVIEW);
                        recordOnce(item, "changes:" + review.remoteId(), "@" + review.login() + " requested changes on " + link.label() + said);
                    }
                    for (PrReviewState review : verdicts(detail, "APPROVED")) {
                        recordOnce(item, "approved:" + review.remoteId(), "@" + review.login() + " approved " + link.label());
                    }
                    detail.filter(StoredPrDetail::checkRunsComplete).ifPresent(found -> {
                        List<String> failed = found.checkRuns().stream()
                                .filter(run -> run.conclusion() != null && FAILED.contains(run.conclusion().toLowerCase(Locale.ROOT)))
                                .map(PrCheckRunState::name).distinct().limit(MAX_CHECKS).collect(toImmutableList());
                        String head = found.raw() == null || found.raw().headSha() == null ? "" : found.raw().headSha();
                        if (!failed.isEmpty()) {
                            // Once per head commit: a new push may fail again, and that is news.
                            recordOnce(item, "checks:" + link.key() + "@" + head, "Checks failed on " + link.label() + ": " + String.join(", ", failed));
                        }
                    });
                }
            }
            // A single refresh can settle several PRs. Record their outcomes before completion stops tracking the work.
            if (settled) {
                deliver(item);
            }
        }
    }

    private static boolean published(WorkItemView item, GoalItemView link)
    {
        return item.history().stream().anyMatch(event -> event.operationId().startsWith("published:") && event.operationId().endsWith(":" + link.key()));
    }

    /** Whether this call recorded it. */
    private boolean recordOnce(WorkItemView item, String operation, String receipt)
    {
        if (item.history().stream().anyMatch(recorded -> recorded.operationId().equals(operation))) {
            return false;
        }
        try {
            work.getObject().receipt(item.workspaceId(), item.id(), operation, receipt);
            return true;
        }
        catch (RuntimeException failure) {
            log.warn("{} was not recorded on work {}", operation, item.id(), failure);
            return false;
        }
    }

    private void deliver(WorkItemView item)
    {
        try {
            work.getObject().deliver(item.workspaceId(), item.id());
            closer.getObject().closeIfReady(item.workspaceId(), item.id());
        }
        catch (RuntimeException failure) {
            log.warn("Work {} could not be checked for completion", item.id(), failure);
        }
    }

    /** A pull request's stored detail, when Shifting holds one. */
    private Optional<StoredPrDetail> stored(String key)
    {
        GoalReferenceReader.NumberedKey pull = GoalReferenceReader.NumberedKey.parse(key);
        return pullRequests.findIdByRepoAndNumber(pull.repo(), pull.number()).flatMap(details::find);
    }

    /** The reviews whose reviewer's latest verdict is this one, once the stored reviews are complete. */
    private static List<PrReviewState> verdicts(Optional<StoredPrDetail> detail, String verdict)
    {
        return detail.filter(StoredPrDetail::reviewsComplete)
                .map(found -> PrReviewState.latestVerdicts(found.reviews()).stream()
                        .filter(review -> verdict.equals(review.state()) && review.remoteId() != null)
                        .collect(toImmutableList()))
                .orElse(ImmutableList.of());
    }

    private List<WorkItemView> open(Optional<String> pullRequest)
    {
        WorkItemService service = work.getObject();
        return workspaces.findAll().stream().map(Workspace::id).flatMap(workspaceId -> pullRequest
                        .map(key -> service.openForPullRequest(workspaceId, key)).orElseGet(() -> service.list(workspaceId)).stream())
                .filter(item -> item.state() != WorkItem.State.DONE && item.state() != WorkItem.State.DROPPED)
                .collect(toImmutableList());
    }

    @PreDestroy
    public void close()
    {
        if (executor instanceof ExecutorService service) {
            service.shutdownNow();
        }
    }
}
