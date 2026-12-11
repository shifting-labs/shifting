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

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Check;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.PullRequestFacts;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.PullRequestTaskLink;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.PullRequests;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestPage;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.complete;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.fits;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;

/**
 * A task host's pull requests for its phones, from the host's own pull request data: a list as the last sync left it, and a page read
 * again from GitHub once its copy is a few seconds old. A page carries the task that opened it. Macs never get these reads; their phones
 * read GitHub themselves.
 */
@Service
public class CompanionPullRequestReader
{
    private static final Duration ENDED = Duration.ofDays(30);
    private static final Duration FRESH = Duration.ofSeconds(15);

    private final CompanionCatalogService catalog;
    private final WorkspaceStore workspaces;
    private final PullRequestService pulls;
    private final PullRequestTaskStore assignments;
    private final AgentTaskStore tasks;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionPullRequestReader(CompanionCatalogService catalog, WorkspaceStore workspaces, PullRequestService pulls, PullRequestTaskStore assignments,
            AgentTaskStore tasks, ObjectMapper mapper, Clock clock)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.assignments = requireNonNull(assignments, "assignments is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public PullRequests pullRequests(String workspaceId, int page, int pageSize)
    {
        checkArgument(page > 0 && page <= 10_000 && pageSize > 0 && pageSize <= 100, "Invalid pull request page");
        Workspace workspace = catalog.watchedWorkspace(workspaceId);
        WorkspaceHostingBinding binding = binding(workspaceId);
        PullRequestPage cached = pulls.listWorkspacePullRequests(workspaceId, page - 1, pageSize, "");
        Map<Long, String> heads = pulls.findCachedHeadShas(cached.pullRequests().stream().map(PullRequest::id).collect(toImmutableSet()));
        long now = clock.millis();
        List<CompanionReadContract.PullRequest> rows = new ArrayList<>();
        boolean truncated = false;
        for (PullRequest row : cached.pullRequests()) {
            String state = state(row.state(), row.mergedAt());
            Optional<Long> expiresAt = expires(state, Optional.ofNullable(row.mergedAt()).or(() -> Optional.ofNullable(row.closedAt())).orElse(row.updatedAt()));
            if (expiresAt.filter(value -> value <= now).isPresent()) {
                continue;
            }
            if (!identity(row.author()) || !complete(row.repo(), 1600)) {
                truncated = true;
                continue;
            }
            String title = text(row.title(), 2000);
            List<String> reviewers = row.requestedReviewers().stream().filter(CompanionReadBounds::identity).limit(200).collect(toImmutableList());
            boolean shortened = !title.equals(row.title()) || reviewers.size() != row.requestedReviewers().size();
            truncated |= shortened;
            rows.add(new CompanionReadContract.PullRequest(row.number(), row.number(), row.repo(), title, row.author(), state, row.draft(),
                    row.updatedAt().toEpochMilli(), expiresAt, row.origin().name(), reviewers, checks(row.ciStatus()), head(heads.get(row.id())), shortened,
                    Math.max(row.commentCount(), 0), row.labels().stream().limit(20).map(label -> text(label, 200)).collect(toImmutableList()),
                    Optional.ofNullable(row.reviewDecision()).map(value -> text(value, 32))));
            if (!fits(mapper, page(workspace, binding, page, pageSize, rows, cached.hasMore(), true, now))) {
                rows.removeLast();
                truncated = true;
                break;
            }
        }
        return page(workspace, binding, page, pageSize, rows, cached.hasMore(), truncated, now);
    }

    public CompanionReadContract.PullRequestDetail pullRequest(String workspaceId, int number)
    {
        checkArgument(number > 0, "Invalid pull request");
        Workspace workspace = catalog.watchedWorkspace(workspaceId);
        WorkspaceHostingBinding binding = binding(workspaceId);
        PullRequestRead route = pulls.prepareRead(workspaceId, workspace.monitoredRepository().fullName(), number);
        pulls.warmDetail(route, FRESH);
        PullRequestDetail detail = pulls.getPullRequestDetail(route);
        long now = clock.millis();
        String state = state(detail.state(), detail.mergedAt());
        Optional<String> head = head(detail.headSha());
        String title = text(detail.title(), 2000);
        String body = Optional.ofNullable(detail.body()).orElse("");
        List<String> requested = detail.reviewers().stream().filter(reviewer -> "PENDING".equals(reviewer.state())).map(PullRequestDetail.Reviewer::login)
                .filter(CompanionReadBounds::identity).collect(toImmutableList());
        List<Check> checks = detail.checkRuns().stream().limit(100).map(check -> new Check(Optional.ofNullable(check.remoteId()).filter(id -> id > 0),
                text(check.name(), 1000), Optional.ofNullable(check.status()).map(value -> text(value, 100)),
                Optional.ofNullable(check.conclusion()).map(value -> text(value, 100)),
                epoch(check.startedAt()), epoch(check.completedAt()))).collect(toImmutableList());
        // ponytail: a merge queue is asked of GitHub on every open page; cache it per base branch if pages open often.
        String merge = "open".equals(state) && detail.baseRef() != null && pulls.hasMergeQueue(route, detail.baseRef()) ? "queue" : "now";
        PullRequestFacts facts = new PullRequestFacts(Optional.of(detail.additions()), Optional.of(detail.deletions()), Optional.of(detail.approvalCount()),
                detail.labels().stream().limit(50).map(label -> text(label.name(), 200)).collect(toImmutableList()),
                Optional.ofNullable(detail.htmlUrl()).filter(url -> url.startsWith("https://") && url.length() <= 2048), merge, false,
                Optional.ofNullable(detail.mergeableState()).map(value -> text(value, 64)),
                detail.assignees().stream().filter(CompanionReadBounds::identity).limit(50).collect(toImmutableList()),
                Optional.ofNullable(detail.milestone()).map(value -> text(value, 256)));
        boolean truncated = !title.equals(detail.title()) || !complete(body, 16 * 1024) || requested.size() > 200;
        return new CompanionReadContract.PullRequestDetail(1, now, workspaceId, binding.accountId(), binding.monitoredRepositoryId(), workspace.provider().name(),
                workspace.server().host(), number, number, title, text(detail.author(), 256), state, detail.draft(), text(body, 16 * 1024), head,
                requested.stream().limit(200).collect(toImmutableList()), requested.size() <= 200, head.map(ignored -> detail.viewerCanWrite()), now, now, now, checks,
                detail.checkRuns().size() <= 100 && !detail.unavailableSections().contains(StoredPrDetail.CHECKS), false, truncated,
                Optional.ofNullable(detail.headRef()).map(value -> text(value, 1000)), Optional.ofNullable(detail.baseRef()).map(value -> text(value, 1000)),
                task(workspace, binding, number), true, expires(state, Optional.ofNullable(detail.mergedAt()).orElse(detail.updatedAt())), facts);
    }

    /** The task the pull request was opened from, by the assignment the task made; a review is not one. */
    private Optional<PullRequestTaskLink> task(Workspace workspace, WorkspaceHostingBinding binding, int number)
    {
        return assignments.find(workspace.id(), workspace.monitoredRepository().fullName(), number)
                .flatMap(assignment -> {
                    try {
                        return tasks.find(TaskId.valueOf(assignment.taskId()));
                    }
                    catch (IllegalArgumentException invalid) {
                        return Optional.empty();
                    }
                })
                .filter(task -> task.interactive() && task.workspaceId().filter(workspace.id()::equals).isPresent())
                .map(task -> new PullRequestTaskLink(workspace.id(), binding.accountId(), binding.monitoredRepositoryId(), number, task.id().toString(),
                        text(task.title(), 2000), task.state().name()));
    }

    private WorkspaceHostingBinding binding(String workspaceId)
    {
        return workspaces.findHostingBinding(workspaceId)
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.CONFLICT, "This repository has no hosting account on its computer"));
    }

    private static PullRequests page(Workspace workspace, WorkspaceHostingBinding binding, int page, int pageSize, List<CompanionReadContract.PullRequest> rows,
            boolean hasNext, boolean truncated, long now)
    {
        return new PullRequests(1, now, workspace.id(), binding.accountId(), binding.monitoredRepositoryId(), workspace.provider().name(), workspace.server().host(),
                workspace.lastMetadataSyncAt().map(Instant::toEpochMilli), page, pageSize, rows, hasNext, truncated);
    }

    private static String state(String state, Instant mergedAt)
    {
        return mergedAt != null ? "merged" : text(Optional.ofNullable(state).orElse("open"), 32).toLowerCase(Locale.ROOT);
    }

    /** Ended pull requests stay listed this long, as on the phone's own reads. */
    private static Optional<Long> expires(String state, Instant endedAt)
    {
        return "open".equals(state) ? Optional.empty() : Optional.of(endedAt.plus(ENDED).toEpochMilli());
    }

    private static Optional<String> checks(PullRequestDetail.CiStatus status)
    {
        return Optional.ofNullable(status).flatMap(value -> switch (value) {
            case PASSING -> Optional.of("Checks passing");
            case FAILING -> Optional.of("Checks failing");
            case PENDING -> Optional.of("Checks running");
            case NONE -> Optional.empty();
        });
    }

    private static Optional<String> head(String sha)
    {
        return Optional.ofNullable(sha).filter(value -> value.matches("[0-9a-fA-F]{40}|[0-9a-fA-F]{64}"));
    }

    private static Optional<Long> epoch(Instant value)
    {
        return Optional.ofNullable(value).map(Instant::toEpochMilli);
    }
}
