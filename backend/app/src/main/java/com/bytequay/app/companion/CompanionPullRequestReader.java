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

import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.app.companion.CompanionReadContract.Check;
import com.bytequay.app.companion.CompanionReadContract.PullRequestDetail;
import com.bytequay.app.companion.CompanionReadContract.PullRequestReviewLink;
import com.bytequay.app.companion.CompanionReadContract.PullRequestTaskLink;
import com.bytequay.app.workspace.WorkspaceHostingService;
import com.bytequay.core.domain.CachedPrMetadata;
import com.bytequay.core.domain.PrCheckRunState;
import com.bytequay.core.domain.PrDetailFreshness;
import com.bytequay.core.domain.PrRawDetail;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.domain.StoredPrDetail;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.hosting.HostingPullRequestSnapshot;
import com.bytequay.core.hosting.WorkspaceHostingBinding;
import com.bytequay.core.review.AgentReview;
import com.bytequay.core.review.AgentReviewStore;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.PullRequestStore;
import com.bytequay.core.store.PullRequestTaskStore;
import com.bytequay.core.store.WorkspaceStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.bytequay.app.companion.CompanionReadBounds.fits;
import static com.bytequay.app.companion.CompanionReadBounds.identity;
import static com.bytequay.app.companion.CompanionReadBounds.text;
import static com.bytequay.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** An explicit selected-detail read. Only the exact account's cached head can identify a later user action. */
@Service
public class CompanionPullRequestReader
{
    private final CompanionCatalogService catalog;
    private final WorkspaceStore workspaces;
    private final WorkspaceHostingService hosting;
    private final PullRequestStore rows;
    private final PrDetailStore details;
    private final PullRequestTaskStore assignments;
    private final AgentTaskStore tasks;
    private final AgentReviewStore reviews;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionPullRequestReader(CompanionCatalogService catalog, WorkspaceStore workspaces, WorkspaceHostingService hosting,
            PullRequestStore rows, PrDetailStore details, PullRequestTaskStore assignments, AgentTaskStore tasks, AgentReviewStore reviews, ObjectMapper mapper, Clock clock)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.rows = requireNonNull(rows, "rows is null");
        this.details = requireNonNull(details, "details is null");
        this.assignments = requireNonNull(assignments, "assignments is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public PullRequestDetail detail(String workspaceId, int number)
    {
        checkArgument(identity(workspaceId) && number > 0, "Invalid selected pull request");
        Workspace workspace = catalog.watchedWorkspace(workspaceId);
        WorkspaceHostingBinding binding = workspaces.findHostingBinding(workspaceId)
                .orElseThrow(() -> missing("This watched repository has no hosting account binding"));
        HostingPullRequestSnapshot snapshot = hosting.cachedPullRequest(workspaceId, number)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Pull request detail is not cached"));
        if (snapshot.accountId() != binding.accountId() || snapshot.request().repositoryId() != binding.monitoredRepositoryId()
                || !snapshot.credentialScope().equals(CONNECTED_ACCOUNT) || snapshot.request().number() != number) {
            throw missing("Pull request detail is not cached for this hosting account");
        }
        PrRawDetail raw = snapshot.detail();
        Optional<String> head = Optional.ofNullable(raw.headSha()).filter(value -> value.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"));
        Optional<Long> id = rows.findByHostingRepository(binding.monitoredRepositoryId(), number).map(PullRequest::id);
        String scope = binding.accountId() + ":" + CONNECTED_ACCOUNT + ":" + binding.monitoredRepositoryId();
        Optional<CachedPrMetadata> metadata = id.flatMap(details::findMetadata)
                .filter(value -> value.credentialScope().filter(scope::equals).isPresent()
                        && head.isPresent() && head.equals(Optional.ofNullable(value.raw().headSha())));
        PrDetailFreshness freshness = metadata.isPresent() ? id.map(details::findFreshness).orElseGet(PrDetailFreshness::unknown) : PrDetailFreshness.unknown();
        List<PrCheckRunState> cachedChecks = metadata.isPresent()
                ? details.findCheckRuns(ImmutableSet.of(id.orElseThrow())).getOrDefault(id.orElseThrow(), ImmutableList.of()) : ImmutableList.of();
        List<Check> checks = new ArrayList<>();
        List<String> reviewers = raw.requestedReviewers().stream().filter(CompanionReadBounds::identity).limit(200).collect(toImmutableList());
        String title = text(Optional.ofNullable(raw.title()).orElse(snapshot.pullRequest().title()), 2000);
        String body = text(Optional.ofNullable(raw.body()).orElse(""), 16 * 1024);
        boolean shortened = !title.equals(raw.title()) || !body.equals(Optional.ofNullable(raw.body()).orElse("")) || reviewers.size() != raw.requestedReviewers().size();
        boolean reviewersComplete = raw.requestedReviewerCount() >= 0 && reviewers.size() == raw.requestedReviewerCount()
                && reviewers.size() == raw.requestedReviewers().size();
        boolean checksComplete = metadata.filter(value -> !value.unavailableSections().contains(StoredPrDetail.CHECKS)).isPresent()
                && freshness.checksAt().isPresent();
        Links links = metadata.isPresent() ? links(workspace, binding, number, id.orElseThrow()) : new Links(Optional.empty(), Optional.empty(), false, false);
        shortened |= links.shortened() || !ref(raw.headRef()).equals(Optional.ofNullable(raw.headRef()).filter(value -> !value.isBlank()))
                || !ref(raw.baseRef()).equals(Optional.ofNullable(raw.baseRef()).filter(value -> !value.isBlank()));
        long now = clock.millis();
        for (PrCheckRunState check : cachedChecks) {
            if (checks.size() == 100) {
                shortened = true;
                checksComplete = false;
                break;
            }
            Check value = new Check(Optional.ofNullable(check.remoteId()), text(check.name(), 1000),
                    Optional.ofNullable(check.status()).map(status -> text(status, 100)), Optional.ofNullable(check.conclusion()).map(status -> text(status, 100)),
                    epoch(check.startedAt()), epoch(check.completedAt()));
            shortened |= !value.name().equals(check.name()) || !value.status().equals(Optional.ofNullable(check.status()))
                    || !value.conclusion().equals(Optional.ofNullable(check.conclusion()));
            checks.add(value);
            if (!fits(mapper, projection(workspace, binding, snapshot, id, title, body, head, reviewers, reviewersComplete, metadata, freshness,
                    checks, checksComplete, links, false, now))) {
                checks.removeLast();
                shortened = true;
                checksComplete = false;
            }
        }
        PullRequestDetail result = projection(workspace, binding, snapshot, id, title, body, head, reviewers, reviewersComplete, metadata, freshness,
                checks, checksComplete, links, shortened, now);
        if (!fits(mapper, result) && (links.task().isPresent() || links.review().isPresent())) {
            result = projection(workspace, binding, snapshot, id, title, body, head, reviewers, reviewersComplete, metadata, freshness,
                    checks, checksComplete, new Links(Optional.empty(), Optional.empty(), false, false), true, now);
        }
        if (!fits(mapper, result)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Pull request metadata exceeds the companion display limit");
        }
        Workspace current = catalog.watchedWorkspace(workspaceId);
        if (!workspaces.findHostingBinding(workspaceId).filter(binding::equals).isPresent() || !current.server().equals(workspace.server())
                || !current.monitoredRepository().equals(workspace.monitoredRepository())) {
            throw missing("The pull request's workspace or hosting account changed; refresh it before opening linked work");
        }
        return result;
    }

    /** Only explicit current assignments are links. Generated-branch guesses and older conversations are outside this projection. */
    private Links links(Workspace workspace, WorkspaceHostingBinding binding, int number, long pullRequestId)
    {
        String repository = workspace.monitoredRepository().fullName();
        var assignment = assignments.find(workspace.id(), repository, number);
        Optional<AgentTask> assignedTask = assignment.filter(value -> value.workspaceId().equals(workspace.id()) && value.repo().equalsIgnoreCase(repository)
                        && value.number() == number)
                .flatMap(value -> ownedTask(workspace.id(), value.taskId()).filter(AgentTask::interactive));
        Optional<PullRequestTaskLink> task = assignedTask.map(value -> new PullRequestTaskLink(workspace.id(), binding.accountId(), binding.monitoredRepositoryId(), number,
                        value.id().toString(), text(value.title(), 2000), value.state().name()));
        var source = reviews.findOpenReview(workspace.id(), repository, number);
        Optional<PullRequestReviewLink> review = source.filter(value -> value.workspaceId().equals(workspace.id()) && value.repo().equalsIgnoreCase(repository)
                        && value.number().isPresent() && value.number().getAsInt() == number && value.pullRequestId().isPresent()
                        && value.pullRequestId().getAsLong() == pullRequestId && value.state() == AgentReview.State.OPEN && value.replay().isEmpty()
                        && identity(value.id()) && value.observedHeadSha().stream().allMatch(CompanionPullRequestReader::sha))
                .filter(value -> ownedTask(workspace.id(), value.taskId()).isPresent())
                .map(value -> new PullRequestReviewLink(workspace.id(), binding.accountId(), binding.monitoredRepositoryId(), number, value.id(),
                        CompanionRequestContract.uuid(value.taskId()), value.state().name(), value.observedHeadSha(), value.updatedAt().toEpochMilli()));
        boolean shortened = assignedTask.filter(value -> !text(value.title(), 2000).equals(value.title())).isPresent();
        return new Links(task, review, assignment.isPresent() == task.isPresent() && source.isPresent() == review.isPresent(), shortened);
    }

    private Optional<AgentTask> ownedTask(String workspaceId, String id)
    {
        try {
            return tasks.find(TaskId.valueOf(CompanionRequestContract.uuid(id))).filter(value -> value.workspaceId().filter(workspaceId::equals).isPresent());
        }
        catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private static Optional<String> ref(String value)
    {
        return Optional.ofNullable(value).filter(label -> !label.isBlank()).map(label -> text(label, 1000));
    }

    private static boolean sha(String value)
    {
        return value.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})");
    }

    private record Links(Optional<PullRequestTaskLink> task, Optional<PullRequestReviewLink> review, boolean complete, boolean shortened) {}

    private static PullRequestDetail projection(Workspace workspace, WorkspaceHostingBinding binding, HostingPullRequestSnapshot snapshot, Optional<Long> id,
            String title, String body, Optional<String> head, List<String> reviewers, boolean reviewersComplete, Optional<CachedPrMetadata> metadata,
            PrDetailFreshness freshness, List<Check> checks, boolean checksComplete, Links links, boolean truncated, long now)
    {
        PrRawDetail raw = snapshot.detail();
        String state = raw.mergedAt() != null ? "merged" : text(Optional.ofNullable(raw.state()).orElse("unknown"), 32);
        boolean terminal = "closed".equalsIgnoreCase(state) || "merged".equalsIgnoreCase(state);
        Instant endedAt = raw.mergedAt() != null ? raw.mergedAt() : snapshot.pullRequest().closedAt();
        Optional<Long> cardExpiresAt = terminal ? Optional.ofNullable(endedAt).map(value -> value.plus(Duration.ofDays(30)).toEpochMilli()) : Optional.empty();
        return new PullRequestDetail(1, now, workspace.id(), binding.accountId(), binding.monitoredRepositoryId(), workspace.provider().name(), workspace.server().host(),
                id, snapshot.request().number(), title, text(raw.author(), 256), state, raw.draft(), body,
                head, reviewers, reviewersComplete, metadata.flatMap(CachedPrMetadata::viewerCanWrite), snapshot.validatedAt().toEpochMilli(),
                freshness.metadataAt().map(Instant::toEpochMilli), freshness.checksAt().map(Instant::toEpochMilli), checks, checksComplete,
                ref(raw.headRef()), ref(raw.baseRef()), links.task(), links.review(), links.complete(),
                snapshot.validatedAt().isBefore(Instant.ofEpochMilli(now).minusSeconds(60)), truncated || terminal && cardExpiresAt.isEmpty(), cardExpiresAt);
    }

    private static Optional<Long> epoch(Instant value)
    {
        return Optional.ofNullable(value).map(Instant::toEpochMilli);
    }

    private static CompanionReadUnavailable missing(String message)
    {
        return new CompanionReadUnavailable(HttpStatus.CONFLICT, message);
    }
}
