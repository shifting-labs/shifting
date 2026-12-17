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
package io.github.shiftinglabs.shifting.app.review;

import com.google.common.collect.HashMultiset;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Multiset;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient.ReviewHistory;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.review.ReviewDraft;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftItem;
import io.github.shiftinglabs.shifting.core.review.ReviewPublication;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.core.review.ReviewPublication.State.UNCERTAIN;
import static java.time.temporal.ChronoUnit.SECONDS;

/** Matches a lost response against submitted reviews. Absence alone never releases a send. */
record ReviewDelivery(Map<String, ReviewPublication> posted, boolean reviewPosted, boolean canRestore)
{
    private static final Set<String> SUBMITTED = ImmutableSet.of("APPROVED", "COMMENTED", "CHANGES_REQUESTED");

    static ReviewDelivery check(ReviewDraft draft, String login, ReviewHistory history, Instant now)
    {
        List<ReviewDraftItem> items = draft.items().stream().filter(ReviewDelivery::uncertain).collect(toImmutableList());
        Optional<ReviewPublication> summary = draft.reviewPublication().filter(value -> value.state() == UNCERTAIN);
        Stream<ReviewPublication> attempts = Stream.concat(summary.stream(), items.stream().flatMap(item -> item.publication().stream()));
        if (attempts.flatMap(value -> value.send().stream()).anyMatch(send -> !login.equalsIgnoreCase(send.login()))) {
            return new ReviewDelivery(ImmutableMap.of(), false, false);
        }

        List<PrReviewState> reviews = history.reviews().stream().filter(review -> login.equalsIgnoreCase(review.login())).collect(toImmutableList());
        List<Comment> comments = history.threads().stream()
                .flatMap(thread -> thread.payload().comments().stream().map(comment -> new Comment(thread.payload(), comment)))
                .collect(toImmutableList());
        Set<Long> used = draft.items().stream().filter(ReviewDraftItem::published).flatMap(item -> item.publication().stream())
                .flatMapToLong(value -> value.remoteCommentId().stream()).boxed().collect(toImmutableSet());
        boolean ambiguous = reviews.stream().anyMatch(review -> "PENDING".equals(review.state()));
        Map<String, ReviewPublication> posted = new HashMap<>();
        Multiset<Long> matches = HashMultiset.create();
        for (ReviewDraftItem item : items) {
            ReviewPublication publication = item.publication().orElseThrow();
            Optional<String> commit = item.replyToCommentId().isPresent() ? lastCommit(draft, publication) : item.commitId();
            Set<Long> ids = reviews.stream().filter(review -> submitted(review, publication, commit)).map(PrReviewState::remoteId).collect(toImmutableSet());
            List<PrTimelineComment> candidates = comments.stream()
                    .filter(comment -> login.equalsIgnoreCase(comment.value().actor()) && comment.matches(item))
                    .map(Comment::value)
                    .filter(comment -> comment.remoteId() != null && comment.remoteId() > 0 && !used.contains(comment.remoteId()) && ids.contains(comment.reviewId()))
                    .filter(comment -> duringSend(publication, comment.timestamp()))
                    .collect(toImmutableList());
            candidates.forEach(candidate -> matches.add(candidate.remoteId()));
            if (candidates.size() == 1) {
                PrTimelineComment comment = candidates.getFirst();
                posted.put(item.id(), new ReviewPublication(publication.attemptId(), ReviewPublication.State.PUBLISHED, OptionalLong.of(comment.reviewId()),
                        OptionalLong.of(comment.remoteId()), Optional.ofNullable(comment.htmlUrl()), now));
            }
            else {
                // A review and its threads may become visible on different reads. Never suggest resending a possible match.
                ambiguous |= !ids.isEmpty() || comments.stream().anyMatch(comment -> item.body().equals(comment.value().body())
                        && (publication.send().isEmpty() || login.equalsIgnoreCase(comment.value().actor())));
            }
        }
        // An identical pair of outgoing comments cannot both claim one remote comment.
        ambiguous |= posted.values().removeIf(publication -> matches.count(publication.remoteCommentId().orElseThrow()) != 1);

        boolean reviewPosted = false;
        if (summary.isPresent()) {
            ReviewPublication publication = summary.orElseThrow();
            Optional<String> commit = lastCommit(draft, publication);
            String state = switch (draft.event()) {
                case "APPROVE" -> "APPROVED";
                case "REQUEST_CHANGES" -> "CHANGES_REQUESTED";
                default -> "COMMENTED";
            };
            Instant start = publication.send().map(send -> send.startedAt().truncatedTo(SECONDS)).orElse(Instant.EPOCH);
            List<PrReviewState> possible = history.reviews().stream()
                    .filter(review -> publication.send().isEmpty() || login.equalsIgnoreCase(review.login()))
                    .filter(review -> state.equals(review.state()) && draft.body().equals(Objects.toString(review.body(), "")))
                    .filter(review -> review.submittedAt() == null || !review.submittedAt().isBefore(start))
                    .collect(toImmutableList());
            reviewPosted = possible.size() == 1 && submitted(possible.getFirst(), publication, commit);
            ambiguous |= !reviewPosted && !possible.isEmpty();
        }
        boolean remaining = items.size() > posted.size() || (summary.isPresent() && !reviewPosted);
        return new ReviewDelivery(ImmutableMap.copyOf(posted), reviewPosted, remaining && !ambiguous);
    }

    static boolean uncertain(ReviewDraftItem item)
    {
        return item.publication().filter(value -> value.state() == UNCERTAIN).isPresent();
    }

    // A verdict always rides the viewed head. A plain comment and any replies ride the last batch of inline comments.
    private static Optional<String> lastCommit(ReviewDraft draft, ReviewPublication publication)
    {
        Optional<String> head = publication.send().flatMap(ReviewPublication.Send::headSha);
        if (!draft.event().equals("COMMENT") || head.isEmpty()) {
            return head;
        }
        List<String> commits = draft.items().stream()
                .filter(item -> item.replyToCommentId().isEmpty() && item.publication().filter(value -> value.attemptId().equals(publication.attemptId())).isPresent())
                .flatMap(item -> item.commitId().stream()).distinct().collect(toImmutableList());
        return commits.isEmpty() || commits.contains(head.orElseThrow()) ? head : Optional.of(commits.getLast());
    }

    private static boolean submitted(PrReviewState review, ReviewPublication publication, Optional<String> commit)
    {
        return review.remoteId() != null && review.remoteId() > 0 && SUBMITTED.contains(review.state())
                && commit.filter(value -> value.equals(review.commitId())).isPresent() && duringSend(publication, review.submittedAt());
    }

    private static boolean duringSend(ReviewPublication publication, Instant timestamp)
    {
        // GitHub reports whole seconds. Older drafts kept only the failure time, not the account or the start of the write.
        return timestamp != null && publication.send().filter(send -> !timestamp.isBefore(send.startedAt().truncatedTo(SECONDS))
                && !timestamp.isAfter(publication.at().plusSeconds(1))).isPresent();
    }

    private record Comment(PrTimelinePayload thread, PrTimelineComment value)
    {
        private boolean matches(ReviewDraftItem item)
        {
            if (!item.body().equals(value.body())) {
                return false;
            }
            if (item.replyToCommentId().isPresent()) {
                return Objects.equals(value.inReplyToId(), item.replyToCommentId().getAsLong());
            }
            Integer line = thread.originalLine() == null ? thread.line() : thread.originalLine();
            Integer start = thread.originalLine() == null ? thread.startLine() : thread.originalStartLine();
            return value.inReplyToId() == null && item.path().equals(thread.path()) && item.side().equals(thread.side()) && Objects.equals(line, item.line())
                    && (item.startLine().isEmpty() ? start == null : Objects.equals(start, item.startLine().getAsInt()) && item.side().equals(thread.startSide()));
        }
    }
}
