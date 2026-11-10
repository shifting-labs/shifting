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

import com.bytequay.app.companion.CompanionPullRequestDetailContract.Comment;
import com.bytequay.app.companion.CompanionPullRequestDetailContract.Discussion;
import com.bytequay.app.companion.CompanionPullRequestDetailContract.Event;
import com.bytequay.app.companion.CompanionPullRequestDetailContract.File;
import com.bytequay.app.companion.CompanionPullRequestDetailContract.Files;
import com.bytequay.app.companion.CompanionPullRequestDetailContract.Finding;
import com.bytequay.app.companion.CompanionPullRequestDetailContract.Patch;
import com.bytequay.app.companion.CompanionPullRequestDetailContract.Review;
import com.bytequay.app.companion.CompanionPullRequestDetailContract.ReviewSummary;
import com.bytequay.app.companion.CompanionPullRequestDetailContract.Thread;
import com.bytequay.app.workspace.WorkspaceHostingService;
import com.bytequay.core.domain.CachedPrMetadata;
import com.bytequay.core.domain.PrDetailFreshness;
import com.bytequay.core.domain.PrDiffFileSummary;
import com.bytequay.core.domain.PrDiffPatch;
import com.bytequay.core.domain.PrTimelineEntry;
import com.bytequay.core.domain.PrTimelineEvent;
import com.bytequay.core.domain.PrTimelinePayload;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.hosting.HostingPullRequestSnapshot;
import com.bytequay.core.hosting.WorkspaceHostingBinding;
import com.bytequay.core.review.AgentReview;
import com.bytequay.core.review.AgentReviewStore;
import com.bytequay.core.review.ReviewAnchor;
import com.bytequay.core.review.ReviewFinding;
import com.bytequay.core.review.ReviewRunOverview;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.PrDiffStore;
import com.bytequay.core.store.PullRequestStore;
import com.bytequay.core.store.WorkspaceStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static com.bytequay.app.companion.CompanionReadBounds.complete;
import static com.bytequay.app.companion.CompanionReadBounds.fits;
import static com.bytequay.app.companion.CompanionReadBounds.identity;
import static com.bytequay.app.companion.CompanionReadBounds.text;
import static com.bytequay.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** One cache snapshot per selected request; neither paging nor a provider filename authorizes filesystem access. */
@Service
@Transactional(readOnly = true)
public class CompanionPullRequestDetailReader
{
    private final CompanionCatalogService catalog;
    private final WorkspaceStore workspaces;
    private final WorkspaceHostingService hosting;
    private final PullRequestStore rows;
    private final PrDetailStore details;
    private final PrDiffStore diffs;
    private final AgentReviewStore reviews;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionPullRequestDetailReader(CompanionCatalogService catalog, WorkspaceStore workspaces, WorkspaceHostingService hosting,
            PullRequestStore rows, PrDetailStore details, PrDiffStore diffs, AgentReviewStore reviews, ObjectMapper mapper, Clock clock)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.rows = requireNonNull(rows, "rows is null");
        this.details = requireNonNull(details, "details is null");
        this.diffs = requireNonNull(diffs, "diffs is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Discussion discussion(String workspaceId, int number, String head, int page, int pageSize)
    {
        page(page, pageSize);
        Source source = source(workspaceId, number, head);
        PrDetailFreshness freshness = details.findFreshness(source.id());
        Optional<Long> validated = freshness.discussionAt().map(Instant::toEpochMilli);
        if (validated.isEmpty()) {
            throw uncached();
        }
        List<PrTimelineEntry> stored = details.timelinePage(source.id(), page - 1, pageSize);
        List<Event> events = new ArrayList<>();
        boolean truncated = false;
        for (PrTimelineEntry entry : stored) {
            Event event = event(entry);
            events.add(event);
            truncated |= event.truncated();
            if (!fits(mapper, discussion(source, validated, page, pageSize, events, true, true))) {
                events.removeLast();
                truncated = true;
                break;
            }
        }
        return discussion(source, validated, page, pageSize, events, stored.size() == pageSize, truncated);
    }

    public Files files(String workspaceId, int number, String head, int page, int pageSize)
    {
        page(page, pageSize);
        Source source = diffSource(workspaceId, number, head);
        List<PrDiffFileSummary> stored = diffs.defaultFiles(source.id(), source.base(), head, (page - 1) * pageSize, pageSize + 1);
        List<File> files = new ArrayList<>();
        boolean truncated = false;
        for (PrDiffFileSummary file : stored.stream().limit(pageSize).toList()) {
            if (!path(file.path()) || !complete(file.status(), 32)) {
                truncated = true;
                continue;
            }
            files.add(new File(file.path(), file.status(), file.additions(), file.deletions(), file.patchAvailable()));
            if (!fits(mapper, files(source, page, pageSize, files, true, true))) {
                files.removeLast();
                truncated = true;
                break;
            }
        }
        return files(source, page, pageSize, files, stored.size() > pageSize, truncated);
    }

    public Patch patch(String workspaceId, int number, String head, String path)
    {
        checkArgument(path(path), "Invalid selected diff path");
        Source source = diffSource(workspaceId, number, head);
        PrDiffPatch stored = diffs.defaultPatch(source.id(), source.base(), head, path).orElseThrow(CompanionPullRequestDetailReader::unavailable);
        Optional<String> value = stored.patch().map(patch -> text(patch, 64 * 1024));
        boolean truncated = stored.truncated() || !value.equals(stored.patch());
        Patch result = patch(source, path, value, truncated);
        // JSON escaping can enlarge a patch beyond the transport budget even after its UTF-8 bound.
        while (!fits(mapper, result) && value.isPresent() && !value.orElseThrow().isEmpty()) {
            value = value.map(patch -> text(patch, patch.getBytes(java.nio.charset.StandardCharsets.UTF_8).length / 2));
            result = patch(source, path, value, true);
        }
        return result;
    }

    public Review review(String workspaceId, int number, String head, int page, int pageSize)
    {
        page(page, pageSize);
        Source source = source(workspaceId, number, head);
        Optional<AgentReview> review = reviews.findOpenReview(workspaceId, source.repository(), number)
                .filter(value -> value.pullRequestId().isPresent() && value.pullRequestId().getAsLong() == source.id());
        Optional<ReviewSummary> summary = review.map(value -> {
            Optional<ReviewRunOverview> run = Optional.ofNullable(reviews.summarizeRuns(ImmutableSet.of(value.id())).get(value.id()));
            return new ReviewSummary(value.id(), value.state().name(), value.taskId(), value.updatedAt().toEpochMilli(), value.observedHeadSha(),
                    run.map(ReviewRunOverview::active).orElse(false), run.map(item -> item.state().name()));
        });
        List<ReviewFinding> stored = review.map(value -> reviews.pageFindings(value.id(), page - 1, pageSize)).orElse(ImmutableList.of());
        List<Finding> findings = new ArrayList<>();
        boolean truncated = false;
        for (ReviewFinding value : stored) {
            Finding finding = finding(value, head);
            findings.add(finding);
            truncated |= finding.truncated();
            if (!fits(mapper, review(source, page, pageSize, summary, findings, true, true))) {
                findings.removeLast();
                truncated = true;
                break;
            }
        }
        return review(source, page, pageSize, summary, findings, stored.size() == pageSize, truncated);
    }

    private Source source(String workspaceId, int number, String head)
    {
        checkArgument(identity(workspaceId) && number > 0 && head != null && head.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"), "Invalid selected pull request");
        Workspace workspace = catalog.watchedWorkspace(workspaceId);
        WorkspaceHostingBinding binding = workspaces.findHostingBinding(workspaceId).orElseThrow(CompanionPullRequestDetailReader::unavailable);
        HostingPullRequestSnapshot snapshot = hosting.cachedPullRequest(workspaceId, number)
                .orElseThrow(CompanionPullRequestDetailReader::uncached);
        if (snapshot.accountId() != binding.accountId() || snapshot.request().repositoryId() != binding.monitoredRepositoryId()
                || snapshot.request().number() != number || !snapshot.credentialScope().equals(CONNECTED_ACCOUNT)) {
            throw unavailable();
        }
        String cachedHead = Optional.ofNullable(snapshot.detail().headSha()).filter(value -> value.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"))
                .orElseThrow(CompanionPullRequestDetailReader::uncached);
        if (!head.equals(cachedHead)) {
            throw unavailable();
        }
        long id = rows.findByHostingRepository(binding.monitoredRepositoryId(), number).map(PullRequest::id).orElseThrow(CompanionPullRequestDetailReader::uncached);
        String credential = binding.accountId() + ":" + CONNECTED_ACCOUNT + ":" + binding.monitoredRepositoryId();
        CachedPrMetadata metadata = details.findMetadata(id).orElseThrow(CompanionPullRequestDetailReader::uncached);
        String metadataCredential = metadata.credentialScope().filter(value -> !value.isBlank()).orElseThrow(CompanionPullRequestDetailReader::uncached);
        if (!metadataCredential.equals(credential)) {
            throw unavailable();
        }
        String metadataHead = Optional.ofNullable(metadata.raw().headSha()).filter(value -> value.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"))
                .orElseThrow(CompanionPullRequestDetailReader::uncached);
        if (!head.equals(metadataHead)) {
            throw unavailable();
        }
        if (!Objects.equals(snapshot.detail().baseSha(), metadata.raw().baseSha()) && (snapshot.detail().baseSha() == null || metadata.raw().baseSha() == null)) {
            throw uncached();
        }
        if (!Objects.equals(snapshot.detail().baseSha(), metadata.raw().baseSha())) {
            throw unavailable();
        }
        return new Source(workspaceId, binding.accountId(), binding.monitoredRepositoryId(), id, number, head, metadata.raw().baseSha(),
                workspace.monitoredRepository().fullName(), snapshot.validatedAt().toEpochMilli(), clock.millis());
    }

    private Source diffSource(String workspaceId, int number, String head)
    {
        Source source = source(workspaceId, number, head);
        if (source.base() == null) {
            throw uncached();
        }
        long validated = diffs.defaultValidatedAt(source.id(), source.base(), head).map(Instant::toEpochMilli)
                .orElseThrow(CompanionPullRequestDetailReader::uncached);
        return new Source(source.workspace(), source.account(), source.repositoryId(), source.id(), source.number(), source.head(), source.base(),
                source.repository(), Math.min(validated, source.validated()), source.now());
    }

    private static Event event(PrTimelineEntry entry)
    {
        PrTimelineEvent value = entry.event();
        PrTimelinePayload payload = value.payload();
        String body = text(Optional.ofNullable(value.body()).orElse(""), 4096);
        Optional<Thread> thread = Optional.empty();
        boolean truncated = !body.equals(Optional.ofNullable(value.body()).orElse(""));
        if (payload.path() != null && path(payload.path())) {
            List<Comment> comments = payload.comments().stream().limit(10).map(comment -> {
                String content = text(Optional.ofNullable(comment.body()).orElse(""), 2048);
                return new Comment(Optional.ofNullable(comment.remoteId()), text(Optional.ofNullable(comment.actor()).orElse("unknown"), 256),
                        epoch(comment.timestamp()), content, !content.equals(Optional.ofNullable(comment.body()).orElse("")));
            }).collect(toImmutableList());
            boolean shortened = comments.size() != payload.comments().size() || comments.stream().anyMatch(Comment::truncated);
            thread = Optional.of(new Thread(payload.path(), Optional.ofNullable(payload.line()).filter(line -> line > 0),
                    Optional.ofNullable(payload.side()).filter(side -> side.equals("LEFT") || side.equals("RIGHT")), payload.resolved(), payload.outdated(), comments, shortened));
            truncated |= shortened;
        }
        return new Event(entry.id(), text(Optional.ofNullable(value.event()).orElse("unknown"), 100),
                Optional.ofNullable(value.actor()).map(actor -> text(actor, 256)), epoch(value.timestamp()), body, thread, truncated);
    }

    private static Finding finding(ReviewFinding value, String head)
    {
        String title = text(value.title(), 2000);
        String body = text(value.body(), 8192);
        Optional<ReviewAnchor> anchor = value.anchor().filter(item -> path(item.path()));
        return new Finding(value.id(), title, body, value.severity().map(severity -> text(severity, 32)), value.state().name(), value.validatedHeadSha(),
                value.outdated() || !head.equals(value.validatedHeadSha()), anchor.map(ReviewAnchor::path), anchor.map(ReviewAnchor::side), anchor.map(ReviewAnchor::startLine),
                anchor.map(ReviewAnchor::endLine), !title.equals(value.title()) || !body.equals(value.body()) || anchor.isEmpty() && value.anchor().isPresent());
    }

    private static Discussion discussion(Source s, Optional<Long> validated, int page, int size, List<Event> events, boolean hasNext, boolean truncated)
    {
        return new Discussion(1, s.now(), s.workspace(), s.account(), s.repositoryId(), s.number(), s.head(), validated, stale(s, validated),
                page, size, ImmutableList.copyOf(events), hasNext, truncated);
    }

    private static Files files(Source s, int page, int size, List<File> files, boolean hasNext, boolean truncated)
    {
        return new Files(1, s.now(), s.workspace(), s.account(), s.repositoryId(), s.number(), s.head(), Optional.of(s.validated()), stale(s, Optional.of(s.validated())),
                page, size, ImmutableList.copyOf(files), hasNext, truncated);
    }

    private static Patch patch(Source s, String path, Optional<String> patch, boolean truncated)
    {
        return new Patch(1, s.now(), s.workspace(), s.account(), s.repositoryId(), s.number(), s.head(), Optional.of(s.validated()), stale(s, Optional.of(s.validated())),
                path, patch, patch.isEmpty() ? Optional.of("A text patch is not available for this file.") : Optional.empty(), truncated);
    }

    private static Review review(Source s, int page, int size, Optional<ReviewSummary> review, List<Finding> findings, boolean hasNext, boolean truncated)
    {
        return new Review(1, s.now(), s.workspace(), s.account(), s.repositoryId(), s.number(), s.head(), Optional.of(s.validated()), stale(s, Optional.of(s.validated())),
                page, size, review, ImmutableList.copyOf(findings), hasNext, truncated);
    }

    private static boolean stale(Source source, Optional<Long> validated)
    {
        return validated.isEmpty() || validated.orElseThrow() < source.now() - 60_000 || source.validated() < source.now() - 60_000;
    }

    private static Optional<Long> epoch(Instant value)
    {
        return Optional.ofNullable(value).map(Instant::toEpochMilli);
    }

    private static void page(int page, int size)
    {
        checkArgument(page > 0 && page <= 10000 && size > 0 && size <= 50, "Invalid pull request page");
    }

    private static boolean path(String path)
    {
        return path != null && !path.isBlank() && complete(path, 2048) && path.codePoints().noneMatch(Character::isISOControl);
    }

    private static CompanionReadUnavailable unavailable()
    {
        return new CompanionReadUnavailable(HttpStatus.CONFLICT, "The selected pull request section is not available at this head and hosting account");
    }

    private static ResponseStatusException uncached()
    {
        return new ResponseStatusException(HttpStatus.CONFLICT, "The selected pull request section is not cached");
    }

    private record Source(String workspace, long account, long repositoryId, long id, int number, String head, String base, String repository, long validated, long now) {}
}
