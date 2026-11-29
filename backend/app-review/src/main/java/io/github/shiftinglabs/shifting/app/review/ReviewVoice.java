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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.StartedThread;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewDraft;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftItem;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * How the user writes review comments on a repository: comments they typed by hand there, given to a review as samples so
 * a finding's comment reads as theirs when it is posted under their name. They are read from the stored pull-request
 * activity, never from the hosting service, and only from the reviewed repository, so one repository's words never reach
 * a review of another.
 *
 * <p>A sample must be the user's own wording. A comment Shifting posted from a finding is the reviewer's wording unless
 * the user rewrote it before posting, and taking it would teach the reviewer its own voice back.
 */
@Component
class ReviewVoice
{
    static final int MAX_SAMPLES = 12;
    static final int MAX_WORDS = 25;
    private static final int MAX_LENGTH = 300;
    private static final int CANDIDATES = 200;

    private final PrDetailStore details;
    private final ReviewDraftStore drafts;
    private final AgentReviewStore reviews;

    ReviewVoice(PrDetailStore details, ReviewDraftStore drafts, AgentReviewStore reviews)
    {
        this.details = requireNonNull(details, "details is null");
        this.drafts = requireNonNull(drafts, "drafts is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
    }

    /** Up to twelve short comments the user typed on the repository's pull requests, the newest first, each one once. */
    List<String> samples(long repositoryId, String login)
    {
        List<StartedThread> threads = details.findReviewThreadsStartedBy(repositoryId, login, CANDIDATES).stream()
                .filter(thread -> !thread.thread().payload().comments().isEmpty())
                .collect(ImmutableList.toImmutableList());
        Map<Integer, Map<Long, ReviewDraftItem>> sent = new HashMap<>();
        Set<String> seen = new HashSet<>();
        ImmutableList.Builder<String> samples = ImmutableList.builder();
        for (StartedThread thread : threads) {
            PrTimelineComment opening = thread.thread().payload().comments().getFirst();
            String body = Optional.ofNullable(opening.body()).orElse("").strip();
            Optional<ReviewDraftItem> item = Optional.ofNullable(opening.remoteId())
                    .map(id -> sent.computeIfAbsent(thread.number(), number -> sent(drafts.find(repositoryId, number))).get(id));
            if (!typed(item, threads, thread, opening) || body.isEmpty() || body.length() > MAX_LENGTH
                    || ReviewCommentForm.labelled(body) || ReviewCommentForm.proseWords(body) > MAX_WORDS || !seen.add(body.toLowerCase(Locale.ROOT))) {
                continue;
            }
            samples.add(body);
            if (seen.size() == MAX_SAMPLES) {
                break;
            }
        }
        return samples.build();
    }

    /** The items a pending review sent as inline comments, by the comment's remote id. */
    private static Map<Long, ReviewDraftItem> sent(Optional<ReviewDraft> draft)
    {
        return draft.map(ReviewDraft::items).orElse(ImmutableList.of()).stream()
                .filter(item -> item.publication().filter(publication -> publication.remoteCommentId().isPresent()).isPresent())
                .collect(toImmutableMap(item -> item.publication().orElseThrow().remoteCommentId().getAsLong(), item -> item, (first, second) -> first));
    }

    private boolean typed(Optional<ReviewDraftItem> item, List<StartedThread> threads, StartedThread thread, PrTimelineComment opening)
    {
        if (item.isPresent()) {
            return item.orElseThrow().source() == ReviewDraftItem.Source.MANUAL || rewritten(item.orElseThrow());
        }
        // ponytail: nothing records where a comment sent before this database existed came from. Comments a person types on the hosting
        // service are created one by one, while a posted review creates all of its comments at one instant, so siblings born together are
        // taken for a posted review and left out. A review that posted a single finding slips through; keep the remote ids of posted
        // comments beyond the pending review if that ever shows.
        Instant at = opening.timestamp();
        return at == null || threads.stream().filter(other -> other != thread && other.number() == thread.number())
                .noneMatch(other -> at.equals(other.thread().payload().comments().getFirst().timestamp()));
    }

    /** Whether the user changed a finding's words before posting them; a finding revised since cannot say. */
    private boolean rewritten(ReviewDraftItem item)
    {
        return item.findingId().flatMap(reviews::findFinding)
                .filter(finding -> item.findingRevision().isPresent() && finding.revision() == item.findingRevision().getAsInt())
                .filter(finding -> !finding.body().strip().equals(item.body().strip()))
                .isPresent();
    }
}
