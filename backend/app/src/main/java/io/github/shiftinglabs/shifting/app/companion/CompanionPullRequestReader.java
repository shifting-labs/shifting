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
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.ChangedFile;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Check;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.DiscussionComment;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.DiscussionEvent;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.DiscussionThread;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.PullRequestDiscussion;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.PullRequestFacts;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.PullRequestFiles;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.PullRequestPatch;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.PullRequestTaskLink;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.PullRequests;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.pr.UnsavedPullRequests;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestPage;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestListPage;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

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
    private final PullRequestRefreshService refresh;
    private final PullRequestTaskStore assignments;
    private final AgentTaskStore tasks;
    private final CompanionComputers computers;
    private final UnsavedPullRequests unsaved;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionPullRequestReader(CompanionCatalogService catalog, WorkspaceStore workspaces, PullRequestService pulls, PullRequestRefreshService refresh,
            PullRequestTaskStore assignments, AgentTaskStore tasks, CompanionComputers computers, UnsavedPullRequests unsaved, ObjectMapper mapper, Clock clock)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.refresh = requireNonNull(refresh, "refresh is null");
        this.assignments = requireNonNull(assignments, "assignments is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.computers = requireNonNull(computers, "computers is null");
        this.unsaved = requireNonNull(unsaved, "unsaved is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public PullRequests pullRequests(String workspaceId, int page, int pageSize)
    {
        checkArgument(page > 0 && page <= 10_000 && pageSize > 0 && pageSize <= 100, "Invalid pull request page");
        Source source = source(workspaceId);
        List<Listed> listed = new ArrayList<>();
        boolean hasNext;
        if (source.named().isPresent()) {
            PullRequestListPage read = unsaved.list(source.named().get(), page, pageSize);
            for (FetchedPullRequest row : read.items()) {
                listed.add(new Listed(row.number(), row.repo(), row.title(), row.author(), state(row.state(), row.mergedAt()), row.draft(), row.updatedAt(),
                        Optional.ofNullable(row.mergedAt()).or(() -> Optional.ofNullable(row.closedAt())).orElse(row.updatedAt()), row.origin().name(),
                        row.requestedReviewers(), Optional.empty(), Optional.empty(), Optional.empty(), row.labels(), Optional.empty()));
            }
            hasNext = read.hasNext();
        }
        else {
            PullRequestPage cached = pulls.listWorkspacePullRequests(workspaceId, page - 1, pageSize, "");
            Map<Long, String> heads = pulls.findCachedHeadShas(cached.pullRequests().stream().map(PullRequest::id).collect(toImmutableSet()));
            for (PullRequest row : cached.pullRequests()) {
                listed.add(new Listed(row.number(), row.repo(), row.title(), row.author(), state(row.state(), row.mergedAt()), row.draft(), row.updatedAt(),
                        Optional.ofNullable(row.mergedAt()).or(() -> Optional.ofNullable(row.closedAt())).orElse(row.updatedAt()), row.origin().name(),
                        row.requestedReviewers(), checks(row.ciStatus()), head(heads.get(row.id())), Optional.of(Math.max(row.commentCount(), 0)), row.labels(),
                        Optional.ofNullable(row.reviewDecision()).map(value -> text(value, 32))));
            }
            hasNext = cached.hasMore();
        }
        long now = clock.millis();
        List<CompanionReadContract.PullRequest> rows = new ArrayList<>();
        boolean truncated = false;
        for (Listed row : listed) {
            Optional<Long> expiresAt = expires(row.state(), row.endedAt());
            if (expiresAt.filter(value -> value <= now).isPresent()) {
                continue;
            }
            if (!identity(row.author()) || !complete(row.repository(), 1600)) {
                truncated = true;
                continue;
            }
            String title = text(row.title(), 2000);
            List<String> reviewers = row.reviewers().stream().filter(CompanionReadBounds::identity).limit(200).collect(toImmutableList());
            boolean shortened = !title.equals(row.title()) || reviewers.size() != row.reviewers().size();
            truncated |= shortened;
            rows.add(new CompanionReadContract.PullRequest(row.number(), row.number(), row.repository(), title, row.author(), row.state(), row.draft(),
                    row.updatedAt().toEpochMilli(), expiresAt, row.origin(), reviewers, row.ciStatus(), row.head(), shortened, row.comments(),
                    row.labels().stream().limit(20).map(label -> text(label, 200)).collect(toImmutableList()), row.reviewDecision()));
            if (!fits(mapper, page(source, page, pageSize, rows, hasNext, true, now))) {
                rows.removeLast();
                truncated = true;
                break;
            }
        }
        return page(source, page, pageSize, rows, hasNext, truncated, now);
    }

    public CompanionReadContract.PullRequestDetail pullRequest(String workspaceId, int number)
    {
        checkArgument(number > 0, "Invalid pull request");
        Source source = source(workspaceId);
        PullRequestDetail detail = detail(source, number);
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
        String merge = "open".equals(state) && detail.baseRef() != null && mergeQueue(source, number, detail.baseRef()) ? "queue" : "now";
        PullRequestFacts facts = new PullRequestFacts(Optional.of(detail.additions()), Optional.of(detail.deletions()), Optional.of(detail.approvalCount()),
                detail.labels().stream().limit(50).map(label -> text(label.name(), 200)).collect(toImmutableList()),
                Optional.ofNullable(detail.htmlUrl()).filter(url -> url.startsWith("https://") && url.length() <= 2048), merge, false,
                Optional.ofNullable(detail.mergeableState()).map(value -> text(value, 64)),
                detail.assignees().stream().filter(CompanionReadBounds::identity).limit(50).collect(toImmutableList()),
                Optional.ofNullable(detail.milestone()).map(value -> text(value, 256)));
        boolean truncated = !title.equals(detail.title()) || !complete(body, 16 * 1024) || requested.size() > 200;
        return new CompanionReadContract.PullRequestDetail(1, now, workspaceId, source.accountId(), source.repositoryId(), source.provider(),
                source.serverHost(), number, number, title, text(detail.author(), 256), state, detail.draft(), text(body, 16 * 1024), head,
                requested.stream().limit(200).collect(toImmutableList()), requested.size() <= 200, head.map(ignored -> detail.viewerCanWrite()), now, now, now, checks,
                detail.checkRuns().size() <= 100 && !detail.unavailableSections().contains(StoredPrDetail.CHECKS), false, truncated,
                Optional.ofNullable(detail.headRef()).map(value -> text(value, 1000)), Optional.ofNullable(detail.baseRef()).map(value -> text(value, 1000)),
                task(source, number), true, expires(state, Optional.ofNullable(detail.mergedAt()).orElse(detail.updatedAt())), facts);
    }

    /**
     * A page of the conversation, in the order the pull request's page shows it. A review is named by its verdict and carries its own ID as
     * the subject it reviews; a line comment's thread comes as {@code review_comment}.
     */
    public PullRequestDiscussion discussion(String workspaceId, int number, String expectedHead, int page, int pageSize)
    {
        checkArgument(number > 0 && head(expectedHead).isPresent() && page > 0 && page <= 10_000 && pageSize > 0 && pageSize <= 50, "Invalid pull request section");
        Source source = source(workspaceId);
        List<PullRequestDetail.ActivityItem> activity = detail(source, number).recentActivity();
        long now = clock.millis();
        int from = (page - 1) * pageSize;
        List<DiscussionEvent> events = new ArrayList<>();
        boolean truncated = false;
        for (int index = from; index < Math.min(from + pageSize, activity.size()); index++) {
            DiscussionEvent event = event(activity.get(index), index + 1);
            events.add(event);
            truncated |= event.truncated();
        }
        boolean hasNext = from + pageSize < activity.size();
        List<DiscussionThread> threads = new ArrayList<>();
        if (page == 1) {
            for (PullRequestDetail.ActivityItem item : activity) {
                if (threads.size() == 100) {
                    truncated = true;
                    break;
                }
                if ("review_thread".equals(item.eventType())) {
                    thread(item.payload()).ifPresent(threads::add);
                }
            }
        }
        // Long comments and diff hunks can outgrow one answer: the threads go first, then events from the end.
        while (!fits(mapper, discussion(source, number, expectedHead, page, pageSize, events, hasNext, truncated, threads, now))) {
            truncated = true;
            if (!threads.isEmpty()) {
                threads.removeLast();
            }
            else {
                events.removeLast();
            }
        }
        return discussion(source, number, expectedHead, page, pageSize, events, hasNext, truncated, threads, now);
    }

    public PullRequestFiles files(String workspaceId, int number, String expectedHead, int page, int pageSize)
    {
        checkArgument(head(expectedHead).isPresent() && page > 0 && page <= 10_000 && pageSize > 0 && pageSize <= 50, "Invalid pull request section");
        Source source = source(workspaceId);
        List<DiffFile> changed = changed(source, number, expectedHead);
        int from = (page - 1) * pageSize;
        List<ChangedFile> files = new ArrayList<>();
        boolean truncated = false;
        for (DiffFile file : changed.subList(Math.min(from, changed.size()), Math.min(from + pageSize, changed.size()))) {
            if (!CompanionReadBounds.path(file.filename())) {
                truncated = true;
                continue;
            }
            files.add(new ChangedFile(file.filename(), text(file.status(), 32), Math.max(file.additions(), 0), Math.max(file.deletions(), 0), file.patch() != null));
        }
        long now = clock.millis();
        return new PullRequestFiles(1, now, workspaceId, source.accountId(), source.repositoryId(), number, expectedHead, now, false, page, pageSize, files,
                from + pageSize < changed.size(), truncated);
    }

    public PullRequestPatch patch(String workspaceId, int number, String expectedHead, String path)
    {
        checkArgument(head(expectedHead).isPresent() && CompanionReadBounds.path(path), "Invalid pull request file");
        Source source = source(workspaceId);
        Optional<DiffFile> file = changed(source, number, expectedHead).stream().filter(value -> value.filename().equals(path)).findFirst();
        Optional<String> patch = file.map(DiffFile::patch).map(value -> text(value, 64 * 1024));
        Optional<String> reason = patch.isPresent() ? Optional.empty() : Optional.of(file.isEmpty() ? "This file is not in the pull request's changed files."
                : "The server leaves this file's diff out, such as for a large or binary file.");
        long now = clock.millis();
        return new PullRequestPatch(1, now, workspaceId, source.accountId(), source.repositoryId(), number, expectedHead, now, false, path, patch, reason,
                patch.isPresent() && !patch.orElseThrow().equals(file.orElseThrow().patch()));
    }

    /**
     * The changed files at the head the phone shows: a named repository's from GitHub now, the host's own from its copy, read again from
     * GitHub when that copy is of another head or none.
     */
    private List<DiffFile> changed(Source source, int number, String head)
    {
        if (source.named().isPresent()) {
            return unsaved.files(source.named().get(), number, head).orElseThrow(CompanionPullRequestReader::changed);
        }
        PullRequestRead route = route(source.workspaceId(), number);
        try {
            return pulls.getValidatedPullRequestDiffFiles(route, head);
        }
        catch (ResponseStatusException notValidated) {
            pulls.warmDetail(route, FRESH);
            refresh.refreshDiffFiles(route, null, null);
            try {
                return pulls.getValidatedPullRequestDiffFiles(route, head);
            }
            catch (ResponseStatusException moved) {
                throw changed();
            }
        }
    }

    private static CompanionReadUnavailable changed()
    {
        return new CompanionReadUnavailable(HttpStatus.CONFLICT, "The pull request changed. Refresh its details to see the current files.");
    }

    /**
     * Where a read's pull requests come from: one of this host's repositories, from its own data, or one the request names, read from
     * GitHub with this host's sign-in and kept nowhere. A phone names a Mac's repository that way, so the host answers it while every
     * Mac sleeps and copies none of it.
     */
    private Source source(String workspaceId)
    {
        Optional<String> named = UnsavedPullRequests.named(workspaceId);
        if (named.isPresent()) {
            UnsavedPullRequests.Repository repository;
            try {
                repository = unsaved.repository(named.get());
            }
            catch (HostingFailure failure) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "The Cloud host's GitHub sign-in can't see " + named.get() + ".", failure);
            }
            return new Source(workspaceId, repository.accountId(), repository.remoteId(), "GITHUB", "github.com", repository.target().repository().fullPath(),
                    Optional.empty(), Optional.empty(), Optional.of(repository));
        }
        if (workspaceId.startsWith("phone|")) {
            throw new CompanionReadUnavailable(HttpStatus.CONFLICT, "The Cloud host reads repositories on GitHub.com only.");
        }
        Workspace workspace = catalog.watchedWorkspace(workspaceId);
        WorkspaceHostingBinding binding = binding(workspaceId);
        return new Source(workspaceId, binding.accountId(), binding.monitoredRepositoryId(), workspace.provider().name(), workspace.server().host(),
                workspace.monitoredRepository().fullName(), workspace.lastMetadataSyncAt().map(Instant::toEpochMilli), Optional.of(workspace), Optional.empty());
    }

    private PullRequestDetail detail(Source source, int number)
    {
        if (source.named().isPresent()) {
            return unsaved.detail(source.named().get(), number);
        }
        PullRequestRead route = route(source.workspaceId(), number);
        pulls.warmDetail(route, FRESH);
        return pulls.getPullRequestDetail(route);
    }

    private boolean mergeQueue(Source source, int number, String baseRef)
    {
        return source.named().map(repository -> unsaved.hasMergeQueue(repository, baseRef))
                .orElseGet(() -> pulls.hasMergeQueue(route(source.workspaceId(), number), baseRef));
    }

    private PullRequestRead route(String workspaceId, int number)
    {
        checkArgument(number > 0, "Invalid pull request");
        return pulls.prepareRead(workspaceId, catalog.watchedWorkspace(workspaceId).monitoredRepository().fullName(), number);
    }

    private static DiscussionEvent event(PullRequestDetail.ActivityItem item, long id)
    {
        PrTimelinePayload payload = Optional.ofNullable(item.payload()).orElseGet(PrTimelinePayload::empty);
        String body = switch (item.eventType()) {
            // One event a commit; the phone's line counts them.
            case "committed" -> "1";
            case "review_requested" -> Optional.ofNullable(payload.requestedReviewer()).orElse("");
            default -> Optional.ofNullable(item.body()).orElse("");
        };
        String name = switch (item.eventType()) {
            case "reviewed" -> switch (Optional.ofNullable(payload.state()).orElse("").toUpperCase(Locale.ROOT)) {
                case "APPROVED" -> "approved";
                case "CHANGES_REQUESTED" -> "changes_requested";
                default -> "commented";
            };
            case "review_thread" -> "review_comment";
            default -> text(item.eventType(), 100);
        };
        Optional<String> review = "reviewed".equals(item.eventType()) ? Optional.ofNullable(item.remoteId()).map(String::valueOf) : Optional.empty();
        String shown = text(body, 4096);
        return new DiscussionEvent(id, name, Optional.ofNullable(item.actor()).map(actor -> text(actor, 256)), epoch(item.timestamp()), shown,
                "review_thread".equals(item.eventType()) ? thread(payload) : Optional.empty(), !shown.equals(body), review, review,
                Optional.of(payload.actorBot()).filter(Boolean::booleanValue),
                Optional.ofNullable(payload.htmlUrl()).filter(url -> url.startsWith("https://") && url.length() <= 2048));
    }

    private static Optional<DiscussionThread> thread(PrTimelinePayload payload)
    {
        if (payload == null || !CompanionReadBounds.path(payload.path())) {
            return Optional.empty();
        }
        List<DiscussionComment> comments = payload.comments().stream().limit(50).map(CompanionPullRequestReader::comment).collect(toImmutableList());
        Optional<String> hunk = Optional.ofNullable(payload.diffHunk()).filter(value -> complete(value, 64 * 1024));
        Optional<String> side = Optional.ofNullable(payload.side()).filter(value -> value.equals("LEFT") || value.equals("RIGHT"));
        return Optional.of(new DiscussionThread(payload.path(), line(payload.line()), side,
                payload.resolved(), payload.outdated(), comments, payload.comments().size() > 50 || comments.stream().anyMatch(DiscussionComment::truncated), hunk,
                line(payload.originalLine()), line(payload.originalStartLine())));
    }

    private static DiscussionComment comment(PrTimelineComment comment)
    {
        String body = Optional.ofNullable(comment.body()).orElse("");
        String shown = text(body, 2048);
        return new DiscussionComment(Optional.ofNullable(comment.remoteId()).filter(id -> id > 0), text(Optional.ofNullable(comment.actor()).orElse("ghost"), 256),
                epoch(comment.timestamp()), shown, !shown.equals(body), Optional.of(comment.actorBot()).filter(Boolean::booleanValue));
    }

    private static Optional<Integer> line(Integer line)
    {
        return Optional.ofNullable(line).filter(value -> value > 0);
    }

    private static PullRequestDiscussion discussion(Source source, int number, String expectedHead, int page, int pageSize, List<DiscussionEvent> events,
            boolean hasNext, boolean truncated, List<DiscussionThread> threads, long now)
    {
        return new PullRequestDiscussion(1, now, source.workspaceId(), source.accountId(), source.repositoryId(), number, expectedHead, now, false, page, pageSize,
                events, hasNext, truncated, page == 1 ? Optional.of(threads) : Optional.empty());
    }

    /**
     * The task the pull request was opened from, by the assignment the task made, a review not being one: this host's own, else one a
     * Mac of the account said it has.
     */
    private Optional<PullRequestTaskLink> task(Source source, int number)
    {
        return source.workspace().flatMap(workspace -> hostTask(workspace, source, number)).or(() -> computers.task(source.serverHost(), source.fullName(), number)
                .map(found -> new PullRequestTaskLink(source.workspaceId(), source.accountId(), source.repositoryId(), number, found.task().taskId(),
                        found.task().title(), found.task().state(), Optional.of(found.computerId()))));
    }

    private Optional<PullRequestTaskLink> hostTask(Workspace workspace, Source source, int number)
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
                .map(task -> new PullRequestTaskLink(workspace.id(), source.accountId(), source.repositoryId(), number, task.id().toString(),
                        text(task.title(), 2000), task.state().name(), Optional.empty()));
    }

    private WorkspaceHostingBinding binding(String workspaceId)
    {
        return workspaces.findHostingBinding(workspaceId)
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.CONFLICT, "This repository has no hosting account on its computer"));
    }

    private static PullRequests page(Source source, int page, int pageSize, List<CompanionReadContract.PullRequest> rows, boolean hasNext, boolean truncated,
            long now)
    {
        return new PullRequests(1, now, source.workspaceId(), source.accountId(), source.repositoryId(), source.provider(), source.serverHost(),
                source.lastMetadataSyncAt(), page, pageSize, rows, hasNext, truncated);
    }

    private record Source(String workspaceId, long accountId, long repositoryId, String provider, String serverHost, String fullName,
            Optional<Long> lastMetadataSyncAt, Optional<Workspace> workspace, Optional<UnsavedPullRequests.Repository> named) {}

    /** One row of a list, from either source, before it is bounded. */
    private record Listed(int number, String repository, String title, String author, String state, boolean draft, Instant updatedAt, Instant endedAt,
            String origin, List<String> reviewers, Optional<String> ciStatus, Optional<String> head, Optional<Integer> comments, List<String> labels,
            Optional<String> reviewDecision) {}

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
