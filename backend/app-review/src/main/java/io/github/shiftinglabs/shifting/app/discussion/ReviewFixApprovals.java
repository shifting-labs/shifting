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
package io.github.shiftinglabs.shifting.app.discussion;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import io.github.shiftinglabs.shifting.core.discussion.ReviewFixApproval;
import io.github.shiftinglabs.shifting.core.discussion.ReviewFixStore;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.discussion.ReviewFixService.MAXIMUM_THREADS;
import static io.github.shiftinglabs.shifting.core.domain.StableIds.stableId;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/** Keeps permission to act on a review separate from the replies and the per-thread round limit. */
final class ReviewFixApprovals
{
    private static final Logger log = LoggerFactory.getLogger(ReviewFixApprovals.class);

    private final ReviewFixStore store;
    private final AgentRuleService rules;

    ReviewFixApprovals(ReviewFixStore store, AgentRuleService rules)
    {
        this.store = requireNonNull(store, "store is null");
        this.rules = requireNonNull(rules, "rules is null");
    }

    List<ReviewThreadItem> select(String taskId, PullRequest pr, List<ReviewThreadItem> candidates, Map<Long, Boolean> access, Instant now, boolean busy)
    {
        List<ReviewFixApproval> saved = store.approvals(taskId);
        Map<Long, ReviewFixApproval> byComment = forPullRequest(saved, pr);
        Map<String, Optional<RuleAuthorization>> permissions = new HashMap<>();
        ImmutableList.Builder<ReviewFixApproval> pending = ImmutableList.builder();
        List<ReviewThreadItem> allowed = new ArrayList<>();
        ImmutableListMultimap.Builder<RuleAuthorization, ReviewThreadItem> automatic = ImmutableListMultimap.builder();
        for (ReviewThreadItem thread : candidates) {
            String author = thread.latest().author();
            Boolean canPush = access.get(thread.latestCommentId());
            if (!thread.latest().bot() && (author.isBlank() || canPush == null)) {
                // A cached comment that is no longer the latest is not a new request for permission.
                continue;
            }
            Optional<ReviewFixApproval> previous = matching(byComment, thread);
            Optional<Boolean> decision = previous.flatMap(ReviewFixApproval::approved);
            if (decision.isPresent()) {
                if (decision.orElseThrow() && !busy && allowed.size() < MAXIMUM_THREADS) {
                    allowed.add(thread);
                }
                continue;
            }
            if (trusted(pr, thread, canPush)) {
                if (allowed.size() < MAXIMUM_THREADS) {
                    allowed.add(thread);
                }
                continue;
            }
            Optional<RuleAuthorization> permission = permissions.computeIfAbsent(author, name -> rules.authorizeReviewFix(pr.repo(), name));
            if (permission.isEmpty()) {
                pending.add(previous.orElseGet(() -> ReviewFixApproval.pending(taskId, pr.repo(), pr.number(), thread.latestCommentId(), author, fingerprint(thread), now)));
            }
            else if (!busy && allowed.size() < MAXIMUM_THREADS) {
                allowed.add(thread);
                automatic.put(permission.orElseThrow(), thread);
            }
        }

        List<ReviewFixApproval> waiting = pending.build();
        if (!ImmutableSet.copyOf(waiting).equals(saved.stream().filter(row -> row.approved().isEmpty()).collect(toImmutableSet()))) {
            store.replacePendingApprovals(taskId, waiting);
        }
        ImmutableListMultimap<RuleAuthorization, ReviewThreadItem> covered = automatic.build();
        for (RuleAuthorization rule : covered.keySet()) {
            List<ReviewThreadItem> batch = covered.get(rule);
            rules.reviewFixApproved(pr, batch.getFirst().latest().author(), batchId(taskId, pr, batch), rule);
        }
        return ImmutableList.copyOf(allowed);
    }

    /** A changed comment or a rule that was switched off must not inherit the permission of an unaccepted input. */
    boolean canRetry(String taskId, PullRequest pr, List<ReviewThreadItem> threads, Map<Long, Boolean> access)
    {
        Map<Long, ReviewFixApproval> saved = forPullRequest(store.approvals(taskId), pr);
        return threads.stream().allMatch(thread -> {
            if (!thread.awaitsAnswer(pr)) {
                return false;
            }
            Boolean canPush = access.get(thread.latestCommentId());
            if (trusted(pr, thread, canPush)) {
                return true;
            }
            return (thread.latest().bot() || Boolean.FALSE.equals(canPush)) && matching(saved, thread).flatMap(ReviewFixApproval::approved)
                    .orElseGet(() -> rules.authorizeReviewFix(pr.repo(), thread.latest().author()).isPresent());
        });
    }

    /**
     * Whether nobody has to be asked. A bot answers what the people before it in the thread wrote, so its comment is only as good as theirs,
     * whether or not GitHub lets the bot push.
     */
    private static boolean trusted(PullRequest pr, ReviewThreadItem thread, Boolean canPush)
    {
        return thread.latest().bot() ? thread.othersBefore().stream().allMatch(pr.author()::equalsIgnoreCase) : Boolean.TRUE.equals(canPush);
    }

    static Optional<ReviewFixRequest> pending(String taskId, PullRequest pr, List<ReviewThreadItem> candidates, List<ReviewFixApproval> saved)
    {
        Map<Long, ReviewFixApproval> waiting = forPullRequest(saved.stream().filter(row -> row.approved().isEmpty()).collect(toImmutableList()), pr);
        List<ReviewThreadItem> threads = candidates.stream().filter(thread -> matching(waiting, thread).isPresent()).collect(toImmutableList());
        if (threads.isEmpty()) {
            return Optional.empty();
        }
        ReviewFixApproval first = waiting.get(threads.getFirst().latestCommentId());
        List<ReviewThreadItem> batch = threads.stream().filter(thread -> thread.latest().author().equals(first.reviewer())).limit(MAXIMUM_THREADS).collect(toImmutableList());
        return Optional.of(new ReviewFixRequest(batchId(taskId, pr, batch), pr.repo(), pr.number(), first.reviewer(), first.requestedAt(), batch.stream()
                .map(thread -> new ReviewFixRequest.Comment(thread.latestCommentId(), thread.body(), thread.url(), thread.path(), thread.line()))
                .collect(toImmutableList())));
    }

    void decide(String taskId, PullRequest pr, List<ReviewThreadItem> candidates, String requestId, boolean approve, Instant now)
    {
        List<ReviewFixApproval> rows = store.approvals(taskId);
        ReviewFixRequest request = pending(taskId, pr, candidates, rows).filter(card -> card.requestId().equals(requestId))
                .orElseThrow(() -> new AgentConflictException("These review comments changed. Check the latest request."));
        Map<Long, ReviewFixApproval> saved = forPullRequest(rows, pr);
        store.saveApprovals(request.comments().stream().map(comment -> saved.get(comment.commentId()).decide(approve, now)).collect(toImmutableList()));
        // Once the decision is saved, a failure to count it must not tell the user that the approval failed.
        try {
            rules.reviewFixDecision(pr, request.author(), requestId, approve);
        }
        catch (RuntimeException failure) {
            log.warn("Could not count review fix decision {} toward a rule: {}", requestId, failure.toString());
        }
    }

    private static Map<Long, ReviewFixApproval> forPullRequest(List<ReviewFixApproval> rows, PullRequest pr)
    {
        return rows.stream().filter(row -> row.number() == pr.number() && row.repo().equalsIgnoreCase(pr.repo()))
                .collect(toImmutableMap(ReviewFixApproval::commentId, Function.identity()));
    }

    private static Optional<ReviewFixApproval> matching(Map<Long, ReviewFixApproval> saved, ReviewThreadItem thread)
    {
        return Optional.ofNullable(saved.get(thread.latestCommentId()))
                .filter(row -> row.reviewer().equals(thread.latest().author()) && row.fingerprint().equals(fingerprint(thread)));
    }

    private static String batchId(String taskId, PullRequest pr, List<ReviewThreadItem> batch)
    {
        return stableId(taskId + ":" + pr.id() + ":" + batch.stream().map(ReviewFixApprovals::fingerprint).collect(joining(":"))).toString();
    }

    private static String fingerprint(ReviewThreadItem thread)
    {
        // The agent's snapshot includes context but can truncate a long body. Bind both the prompt and all the text the user saw.
        return stableId(thread.rootCommentId() + ":" + thread.latestCommentId() + ":" + thread.latest().anchor().snapshot() + "\n" + thread.body()).toString();
    }
}
