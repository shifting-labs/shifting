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
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Finding;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Review;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.ReviewSummary;
import io.github.shiftinglabs.shifting.app.review.ReviewPublicationService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.domain.CachedPrMetadata;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewDraft;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import io.github.shiftinglabs.shifting.core.review.ReviewRunOverview;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.complete;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.fits;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.groupingBy;

/** A private review's findings for a pull request the Mac has cached at the phone's displayed head and hosting account. */
@Service
@Transactional(readOnly = true)
public class CompanionPullRequestReviewReader
{
    /** A question unanswered this long shows no "replying"; the latest 6 messages show, as on Home. */
    private static final Duration REPLY_WAIT = Duration.ofMinutes(10);
    private static final int MESSAGES = 6;

    private final CompanionCatalogService catalog;
    private final WorkspaceStore workspaces;
    private final WorkspaceHostingService hosting;
    private final PullRequestStore rows;
    private final PrDetailStore details;
    private final AgentReviewStore reviews;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final ReviewPublicationService publications;

    public CompanionPullRequestReviewReader(CompanionCatalogService catalog, WorkspaceStore workspaces, WorkspaceHostingService hosting,
            PullRequestStore rows, PrDetailStore details, AgentReviewStore reviews, ObjectMapper mapper, Clock clock, ReviewPublicationService publications)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.rows = requireNonNull(rows, "rows is null");
        this.details = requireNonNull(details, "details is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.publications = requireNonNull(publications, "publications is null");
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
        Optional<ReviewDraft> draft = stored.isEmpty() ? Optional.empty() : publications.findDraft(source.repositoryId(), number);
        Map<String, List<ReviewMessage>> threads = review.map(value -> reviews.listMessages(value.id()).stream().filter(message -> message.findingId().isPresent())
                .collect(groupingBy(message -> message.findingId().orElseThrow()))).orElse(ImmutableMap.of());
        Instant answered = clock.instant().minus(REPLY_WAIT);
        List<Finding> findings = new ArrayList<>();
        boolean truncated = false;
        for (ReviewFinding value : stored) {
            List<ReviewMessage> thread = threads.getOrDefault(value.id(), ImmutableList.of()).stream().sorted(Comparator.comparing(ReviewMessage::createdAt)).toList();
            Finding finding = finding(value, head, draft.flatMap(item -> drafted(item, value.id())), thread, answered);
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
        WorkspaceHostingBinding binding = workspaces.findHostingBinding(workspaceId).orElseThrow(CompanionPullRequestReviewReader::unavailable);
        HostingPullRequestSnapshot snapshot = hosting.cachedPullRequest(workspaceId, number)
                .orElseThrow(CompanionPullRequestReviewReader::uncached);
        if (snapshot.accountId() != binding.accountId() || snapshot.request().repositoryId() != binding.monitoredRepositoryId()
                || snapshot.request().number() != number || !snapshot.credentialScope().equals(CONNECTED_ACCOUNT)) {
            throw unavailable();
        }
        String cachedHead = Optional.ofNullable(snapshot.detail().headSha()).filter(value -> value.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"))
                .orElseThrow(CompanionPullRequestReviewReader::uncached);
        if (!head.equals(cachedHead)) {
            throw unavailable();
        }
        long id = rows.findByHostingRepository(binding.monitoredRepositoryId(), number).map(PullRequest::id).orElseThrow(CompanionPullRequestReviewReader::uncached);
        String credential = binding.accountId() + ":" + CONNECTED_ACCOUNT + ":" + binding.monitoredRepositoryId();
        CachedPrMetadata metadata = details.findMetadata(id).orElseThrow(CompanionPullRequestReviewReader::uncached);
        String metadataCredential = metadata.credentialScope().filter(value -> !value.isBlank()).orElseThrow(CompanionPullRequestReviewReader::uncached);
        if (!metadataCredential.equals(credential)) {
            throw unavailable();
        }
        String metadataHead = Optional.ofNullable(metadata.raw().headSha()).filter(value -> value.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"))
                .orElseThrow(CompanionPullRequestReviewReader::uncached);
        if (!head.equals(metadataHead)) {
            throw unavailable();
        }
        if (!Objects.equals(snapshot.detail().baseSha(), metadata.raw().baseSha()) && (snapshot.detail().baseSha() == null || metadata.raw().baseSha() == null)) {
            throw uncached();
        }
        if (!Objects.equals(snapshot.detail().baseSha(), metadata.raw().baseSha())) {
            throw unavailable();
        }
        return new Source(workspaceId, binding.accountId(), binding.monitoredRepositoryId(), id, number, head,
                workspace.monitoredRepository().fullName(), snapshot.validatedAt().toEpochMilli(), clock.millis());
    }

    /** Where a finding stands in the review draft: in it, being sent, sent, or sent with no answer; empty when it isn't there. */
    static Optional<String> drafted(ReviewDraft draft, String findingId)
    {
        if (draft.postedSummaryFindingIds().contains(findingId)) {
            return Optional.of("posted");
        }
        if (draft.summaryFindingIds().contains(findingId)) {
            return Optional.of("included");
        }
        return draft.items().stream().filter(item -> item.findingId().equals(Optional.of(findingId)))
                .map(item -> item.publication().map(publication -> switch (publication.state()) {
                    case RESERVED -> "sending";
                    case PUBLISHED -> "posted";
                    case UNCERTAIN -> "uncertain";
                }).orElse(item.included() ? "included" : "excluded"))
                .filter(state -> !state.equals("excluded"))
                .reduce((first, later) -> later);
    }

    private static Finding finding(ReviewFinding value, String head, Optional<String> draft, List<ReviewMessage> thread, Instant answered)
    {
        String title = text(value.title(), 2000);
        String body = text(value.body(), 8192);
        Optional<ReviewAnchor> anchor = value.anchor().filter(item -> path(item.path()));
        Optional<String> code = anchor.flatMap(item -> item.excerpt().stream().map(String::strip).filter(line -> !line.isEmpty()).findFirst()).map(line -> text(line, 512));
        // The latest questions and answers, as Home's review card keeps them.
        List<CompanionHomeContract.Message> messages = thread.stream().skip(Math.max(0, thread.size() - MESSAGES))
                .map(message -> new CompanionHomeContract.Message(message.author() == ReviewMessage.Author.USER, text(message.body(), 4000), message.createdAt().toEpochMilli()))
                .collect(toImmutableList());
        boolean replying = !thread.isEmpty() && thread.getLast().author() == ReviewMessage.Author.USER && thread.getLast().createdAt().isAfter(answered);
        return new Finding(value.id(), title, body, value.severity().map(severity -> text(severity, 32)), value.state().name(), value.validatedHeadSha(),
                value.outdated() || !head.equals(value.validatedHeadSha()), anchor.map(ReviewAnchor::path), anchor.map(ReviewAnchor::side), anchor.map(ReviewAnchor::startLine),
                anchor.map(ReviewAnchor::endLine), code, !title.equals(value.title()) || !body.equals(value.body()) || anchor.isEmpty() && value.anchor().isPresent(),
                value.revision(), value.version(), draft, messages, replying);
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

    private record Source(String workspace, long account, long repositoryId, long id, int number, String head, String repository, long validated, long now) {}
}
