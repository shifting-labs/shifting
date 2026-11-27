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
package io.github.shiftinglabs.shifting.core.review;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;
import static java.util.function.Function.identity;

/**
 * The user's local pending review for one pull request: the review text and event they chose and
 * the inline items they added, manual or promoted from agent findings. It exists without any agent
 * review and outlives the pull request cache.
 *
 * <p>A finding about the whole pull request joins the review text instead of becoming an item. Its
 * id waits in {@code summaryFindingIds} until a submitted review carries its text, then moves to
 * {@code postedSummaryFindingIds}, so it is never offered again after the text is cleared.
 *
 * <p>{@code reviewPublication} is the send that carries the review text and event while its outcome
 * is unknown: reserved while it runs, uncertain once it failed without a refusal from the provider. Until
 * the user confirms whether that review landed, the text and event stay as sent and are never
 * submitted again.
 */
public record ReviewDraft(
        String id,
        String repo,
        int number,
        String body,
        String event,
        Optional<ReviewPublication> reviewPublication,
        List<ReviewDraftItem> items,
        List<String> summaryFindingIds,
        List<String> postedSummaryFindingIds,
        List<String> offeredFindingIds,
        Optional<Submission> lastSubmission,
        long version,
        Instant updatedAt)
{
    public static final String DEFAULT_EVENT = "COMMENT";

    public ReviewDraft
    {
        requireNonNull(id, "id is null");
        requireNonNull(repo, "repo is null");
        checkArgument(number > 0, "number is not positive");
        requireNonNull(body, "body is null");
        requireNonNull(event, "event is null");
        requireNonNull(reviewPublication, "reviewPublication is null");
        items = ImmutableList.copyOf(items);
        summaryFindingIds = ImmutableList.copyOf(summaryFindingIds);
        postedSummaryFindingIds = ImmutableList.copyOf(postedSummaryFindingIds);
        offeredFindingIds = ImmutableList.copyOf(offeredFindingIds);
        requireNonNull(lastSubmission, "lastSubmission is null");
        checkArgument(version >= 0, "version is negative");
        requireNonNull(updatedAt, "updatedAt is null");
    }

    public static ReviewDraft empty(String id, String repo, int number, Instant now)
    {
        return new ReviewDraft(id, repo.toLowerCase(Locale.ROOT), number, "", DEFAULT_EVENT, Optional.empty(), ImmutableList.of(),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), Optional.empty(), 0, now);
    }

    public ReviewDraft withVersion(long updatedVersion)
    {
        return new ReviewDraft(id, repo, number, body, event, reviewPublication, items, summaryFindingIds, postedSummaryFindingIds, offeredFindingIds,
                lastSubmission, updatedVersion, updatedAt);
    }

    public ReviewDraft withId(String updatedId)
    {
        return new ReviewDraft(updatedId, repo, number, body, event, reviewPublication, items, summaryFindingIds, postedSummaryFindingIds, offeredFindingIds,
                lastSubmission, version, updatedAt);
    }

    public ReviewDraft withItems(List<ReviewDraftItem> updatedItems, Instant now)
    {
        return new ReviewDraft(id, repo, number, body, event, reviewPublication, updatedItems, summaryFindingIds, postedSummaryFindingIds, offeredFindingIds,
                lastSubmission, version, now);
    }

    public ReviewDraft withReview(String updatedBody, String updatedEvent, Instant now)
    {
        return new ReviewDraft(id, repo, number, updatedBody, updatedEvent, reviewPublication, items, summaryFindingIds, postedSummaryFindingIds, offeredFindingIds,
                lastSubmission, version, now);
    }

    public ReviewDraft withReviewPublication(Optional<ReviewPublication> publication, Instant now)
    {
        return new ReviewDraft(id, repo, number, body, event, publication, items, summaryFindingIds, postedSummaryFindingIds, offeredFindingIds, lastSubmission, version, now);
    }

    public ReviewDraft withSummaryFindings(List<String> pending, List<String> posted, Instant now)
    {
        return new ReviewDraft(id, repo, number, body, event, reviewPublication, items, pending, posted, offeredFindingIds, lastSubmission, version, now);
    }

    /** Remember which findings already got a draft item, so removing one keeps it out of future automatic additions. */
    public ReviewDraft withOfferedFindings(List<String> offered, Instant now)
    {
        return new ReviewDraft(id, repo, number, body, event, reviewPublication, items, summaryFindingIds, postedSummaryFindingIds, offered, lastSubmission, version, now);
    }

    public ReviewDraft withSubmission(String headSha, Instant at)
    {
        return new ReviewDraft(id, repo, number, body, event, reviewPublication, items, summaryFindingIds, postedSummaryFindingIds, offeredFindingIds,
                Optional.of(new Submission(headSha, at)), version, updatedAt);
    }

    public Optional<Instant> submittedAt(String headSha)
    {
        if (lastSubmission.isPresent()) {
            return lastSubmission.filter(submission -> submission.headSha().equals(headSha)).map(Submission::at);
        }
        // Retained drafts only recorded individual publications. Post now owns its own attempt, while a submitted round shares one across its items.
        if (reviewPublication.isPresent() || !body.isBlank() || items.stream().anyMatch(item -> item.included() && !item.published())) {
            return Optional.empty();
        }
        ImmutableListMultimap<String, ReviewDraftItem> attempts = items.stream()
                .filter(item -> item.publication().isPresent())
                .collect(ImmutableListMultimap.toImmutableListMultimap(item -> item.publication().orElseThrow().attemptId(), identity()));
        return attempts.asMap().values().stream()
                .filter(attempt -> attempt.size() > 1 && attempt.stream().allMatch(item -> item.published() && item.publication().orElseThrow().remoteReviewId().isPresent()))
                .filter(attempt -> attempt.stream().anyMatch(item -> item.commitId().filter(headSha::equals).isPresent()))
                .flatMap(attempt -> attempt.stream().map(item -> item.publication().orElseThrow().at()))
                .max(Instant::compareTo);
    }

    public record Submission(String headSha, Instant at)
    {
        public Submission
        {
            requireNonNull(headSha, "headSha is null");
            requireNonNull(at, "at is null");
        }
    }
}
