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

import com.google.common.base.Ascii;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.review.ReviewDraft;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.oneLine;
import static java.util.Objects.requireNonNull;

/**
 * The inline review threads the user started on a pull request, read from its stored activity. They are the comments
 * a later review owes an answer to: was each one addressed, or is the author waiting for the user.
 */
final class ReviewOwnThreads
{
    static final int MAX_THREADS = 40;
    private static final int MAX_OPENING = 200;

    private ReviewOwnThreads() {}

    /**
     * @param line the line the provider last attached the thread to, which for an outdated thread is its original line
     * @param opening the start of the user's first comment, on one line
     * @param awaitingReply unresolved, and the last word is another person's
     * @param findingId the finding of this review whose posted text opened the thread; empty for a comment the user wrote
     */
    record Thread(
            String id,
            String path,
            Optional<Integer> line,
            boolean resolved,
            boolean outdated,
            int comments,
            String opening,
            String lastActor,
            Optional<Instant> lastAt,
            boolean awaitingReply,
            Optional<String> findingId)
    {
        Thread
        {
            requireNonNull(id, "id is null");
            requireNonNull(path, "path is null");
            requireNonNull(line, "line is null");
            requireNonNull(opening, "opening is null");
            requireNonNull(lastActor, "lastActor is null");
            requireNonNull(lastAt, "lastAt is null");
            requireNonNull(findingId, "findingId is null");
        }
    }

    /**
     * Every thread whose first comment is the user's: unresolved ones first, then the most recently active.
     *
     * @param posted the finding behind each comment Shifting posted from one, by the comment's remote id
     */
    static List<Thread> of(PullRequestDetail detail, String login, Map<Long, String> posted)
    {
        return detail.recentActivity().stream()
                .filter(item -> "review_thread".equals(item.eventType()) && item.remoteId() != null && item.payload() != null && !item.payload().comments().isEmpty())
                .filter(item -> login.equalsIgnoreCase(item.payload().comments().getFirst().actor()))
                .map(item -> thread(item.remoteId().toString(), item.payload(), login, Optional.ofNullable(posted.get(item.remoteId()))))
                .sorted(Comparator.comparing(Thread::resolved).thenComparing(thread -> thread.lastAt().orElse(Instant.EPOCH), Comparator.reverseOrder()))
                .collect(toImmutableList());
    }

    /** The finding behind each inline comment a pending review posted from one, by the comment's remote id. */
    static Map<Long, String> posted(Optional<ReviewDraft> draft)
    {
        return draft.map(ReviewDraft::items).orElse(ImmutableList.of()).stream()
                .filter(item -> item.findingId().isPresent() && item.publication().filter(publication -> publication.remoteCommentId().isPresent()).isPresent())
                .collect(toImmutableMap(item -> item.publication().orElseThrow().remoteCommentId().getAsLong(), item -> item.findingId().orElseThrow(), (first, second) -> first));
    }

    private static Thread thread(String id, PrTimelinePayload payload, String login, Optional<String> findingId)
    {
        PrTimelineComment last = payload.comments().getLast();
        String opening = oneLine(Optional.ofNullable(payload.comments().getFirst().body()).orElse(""));
        String lastActor = Optional.ofNullable(last.actor()).orElse("");
        return new Thread(
                id,
                Optional.ofNullable(payload.path()).orElse(""),
                Optional.ofNullable(payload.outdated() ? payload.originalLine() : payload.line()),
                payload.resolved(),
                payload.outdated(),
                payload.comments().size(),
                Ascii.truncate(opening, MAX_OPENING + 1, "…"),
                lastActor,
                Optional.ofNullable(last.timestamp()),
                !payload.resolved() && !last.actorBot() && !lastActor.isEmpty() && !lastActor.equalsIgnoreCase(login),
                findingId);
    }
}
