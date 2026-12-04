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
package io.github.shiftinglabs.shifting.app.service.pr;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.hash.Hashing;
import io.github.shiftinglabs.shifting.core.domain.GithubReviewState;
import io.github.shiftinglabs.shifting.core.domain.HandledAction;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrViewState;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.store.PrViewStateStore;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/** Review evidence and the rules that change a pull request's attention state. */
final class PullRequestAttention
{
    // Timeline events that stay in the pull request's history without bringing an acknowledged card back to Needs attention.
    private static final Set<String> QUIET_EVENTS = ImmutableSet.of(
            "committed", "head_ref_force_pushed", "labeled", "unlabeled", "review_dismissed", "convert_to_draft", "base_ref_changed", "base_ref_force_pushed",
            "automatic_base_change_succeeded", "automatic_base_change_failed", "auto_rebase_enabled", "head_ref_deleted", "head_ref_restored",
            "mentioned", "subscribed", "unsubscribed", "cross-referenced", "referenced");

    // The words both providers act on, then the issue as #1, owner/repo#1 or its address. Nine digits always fit an int.
    private static final Pattern CLOSES = Pattern.compile(
            "\\b(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?):?\\s+(?:https?://[^/\\s]+/)?([\\w./-]*?)(?:#|(?:/-)?/issues/)(\\d{1,9})\\b", Pattern.CASE_INSENSITIVE);

    private final PrViewStateStore viewStateStore;

    PullRequestAttention(PrViewStateStore viewStateStore)
    {
        this.viewStateStore = requireNonNull(viewStateStore, "viewStateStore is null");
    }

    /**
     * The latest timeline activity that ends an acknowledgment: anything but the quiet events, bot comments and reviews, and review
     * requests that do not name the viewer.
     */
    static Optional<Instant> attentionActivityAt(List<PrTimelineEvent> timeline, String viewer)
    {
        return timeline.stream().filter(event -> event.localEventKey().isEmpty()).flatMap(event -> switch (event.event()) {
            case "review_thread" -> event.payload().comments().stream().filter(comment -> !bot(comment.actor(), comment.actorBot())).map(PrTimelineComment::timestamp);
            case "commented", "reviewed" -> bot(event.actor(), event.payload().actorBot()) ? Stream.empty() : Stream.of(event.timestamp());
            case "review_requested", "review_request_removed" -> viewer.equalsIgnoreCase(event.payload().requestedReviewer()) ? Stream.of(event.timestamp()) : Stream.empty();
            default -> QUIET_EVENTS.contains(event.event()) ? Stream.empty() : Stream.of(event.timestamp());
        }).filter(Objects::nonNull).max(Comparator.naturalOrder());
    }

    /** The first of these issues of the pull request's own repository that its description says merging closes. */
    static Optional<Integer> closedIssue(String description, String repo, Set<Integer> issues)
    {
        return CLOSES.matcher(description).results()
                .filter(match -> match.group(1).isEmpty() || match.group(1).equalsIgnoreCase(repo))
                .map(match -> Integer.valueOf(match.group(2)))
                .filter(issues::contains)
                .findFirst();
    }

    private static boolean bot(String actor, boolean actorBot)
    {
        return actorBot || actor != null && actor.endsWith("[bot]");
    }

    static Map<String, String> activityFingerprints(StoredPrDetail detail)
    {
        PrRawDetail raw = detail.raw();
        // The commit count stays out: a pull request stored without one learns it on a later read, which is no activity, and a new head covers a real change.
        PrRawDetail canonicalRaw = new PrRawDetail(
                raw.title(), raw.htmlUrl(), raw.state(), raw.author(), raw.authorAvatarUrl(), raw.createdAt(), raw.updatedAt(), raw.mergedAt(), raw.body(),
                raw.labels().stream().sorted().collect(toImmutableList()), new TreeMap<>(raw.labelColors()),
                raw.assignees().stream().sorted().collect(toImmutableList()), raw.milestone(), raw.draft(), raw.mergeable(), raw.mergeableState(),
                raw.additions(), raw.deletions(), raw.changedFiles(), raw.requestedReviewerCount(),
                raw.requestedReviewers().stream().sorted().collect(toImmutableList()), raw.headSha(), raw.headRef(), raw.baseRef());
        ImmutableMap.Builder<String, String> fingerprints = ImmutableMap.builder();
        // Each successful source advances independently; a failed timeline fetch cannot hide a CI change.
        if (!mergeabilityPending(raw.state(), raw.mergeable(), raw.mergeableState())) {
            fingerprints.put("raw", fingerprint(textWithoutCommitCount(canonicalRaw)));
        }
        if (detail.reviewsComplete()) {
            fingerprints.put("reviews", fingerprint(detail.reviews().stream().map(Object::toString).sorted().collect(toImmutableList())));
        }
        if (detail.timelineComplete()) {
            fingerprints.put("timeline", fingerprint(detail.timeline().stream().map(PullRequestAttention::textWithoutStartSide).sorted().collect(toImmutableList())));
        }
        if (detail.checkRunsComplete()) {
            fingerprints.put("checks", fingerprint(detail.checkRuns().stream().map(Object::toString).sorted().collect(toImmutableList())));
        }
        return fingerprints.buildOrThrow();
    }

    /**
     * GitHub reports an open pull request's mergeability as not yet worked out (no answer, or "unknown") on the first read after it
     * has to work it out again, such as after commits land on the base branch, and that read starts the work. A fingerprint holding
     * that answer changed and changed back on the next read, marking the pull request active twice for nothing. GitHub always reports
     * a state; GitLab reports none while a request is, say, unapproved, which is no answer to wait for.
     */
    static boolean mergeabilityPending(String state, Boolean mergeable, String mergeableState)
    {
        return "open".equals(state) && mergeableState != null && (mergeable == null || "unknown".equals(mergeableState));
    }

    /**
     * Stored rows hold a hash over a detail's text with no commit count in it, so the count is left out of the text and those rows
     * keep reading as unchanged.
     */
    private static String textWithoutCommitCount(PrRawDetail canonical)
    {
        String text = canonical.toString();
        String count = ", commits=Optional.empty]";
        checkState(text.endsWith(count), "The detail's text does not end with an empty commit count");
        return text.substring(0, text.length() - count.length()) + "]";
    }

    /**
     * Stored rows hold a hash over threads' text with no start side in it, so the side is left out of the text and those rows keep
     * reading as unchanged. A thread stored without one learns it on a later read, which is no activity.
     */
    private static String textWithoutStartSide(PrTimelineEvent event)
    {
        String text = new PrTimelineEvent(event.remoteId(), event.event(), event.actor(), event.timestamp(), event.body(),
                event.payload().toBuilder().startSide(null).build(), event.localEventKey()).toString();
        // Only the end of the text: a comment's words can hold the same characters.
        String after = "], localEventKey=" + event.localEventKey() + "]";
        String side = ", startSide=null" + after;
        checkState(text.endsWith(side), "The event's text does not end with an empty start side");
        return text.substring(0, text.length() - side.length()) + after;
    }

    private static String fingerprint(Object value)
    {
        return Hashing.sha256().hashString(value.toString(), StandardCharsets.UTF_8).toString();
    }

    /** Like GitHub's page, a review from someone the timeline shows cannot push neither approves nor blocks the pull request. */
    static Optional<String> reviewDecision(List<PrReviewState> reviews, List<PrTimelineEvent> timeline)
    {
        Set<Long> readOnly = timeline.stream()
                .filter(event -> "reviewed".equals(event.event()) && event.remoteId() != null && Boolean.FALSE.equals(event.payload().authorCanPush()))
                .map(PrTimelineEvent::remoteId)
                .collect(toImmutableSet());
        Set<String> verdicts = PrReviewState.latestVerdicts(reviews).stream()
                .filter(review -> !readOnly.contains(review.remoteId()))
                .map(PrReviewState::state)
                .collect(toImmutableSet());
        if (verdicts.contains("CHANGES_REQUESTED")) {
            return Optional.of("CHANGES_REQUESTED");
        }
        return verdicts.contains("APPROVED") ? Optional.of("APPROVED") : Optional.empty();
    }

    /**
     * If the user has submitted a review on this PR outside the app (via the
     * embedded github.com window, a browser tab, or the GitHub mobile app),
     * mirror that state into {@code pr_view_state.handled_action} so the PR
     * shows up correctly in the Handled bucket. A later remote review advances
     * the baseline; an equal or newer local action remains authoritative.
     */
    void reconcileHandledActionFromReviews(long prId, List<PrReviewState> reviews, String currentLogin, PrViewState existing)
    {
        PrReviewState review = latestHandledReview(reviews, currentLogin);
        if (review == null) {
            return;
        }
        // A review already recorded stays cleared once the PR needs review again; re-applying it made every refresh write the action and
        // clear it again, and each write rebuilt the attention list. Only a newer review counts.
        if (existing != null && (existing.handledAction() != null || existing.reviewedAt() != null)
                && (review.submittedAt() == null || existing.reviewedAt() == null || !review.submittedAt().isAfter(existing.reviewedAt()))) {
            return;
        }
        viewStateStore.markReviewed(prId, handledAction(review), review.commitId(), Optional.ofNullable(review.submittedAt()).orElse(Instant.now()));
    }

    private static PrReviewState latestHandledReview(List<PrReviewState> reviews, String currentLogin)
    {
        if (currentLogin == null || reviews == null || reviews.isEmpty()) {
            return null;
        }
        PrReviewState derived = null;
        for (PrReviewState r : reviews) {
            if (r == null || !currentLogin.equalsIgnoreCase(r.login())) {
                continue;
            }
            if (GithubReviewState.APPROVED.equals(r.state())
                    || GithubReviewState.CHANGES_REQUESTED.equals(r.state())
                    || GithubReviewState.COMMENTED.equals(r.state())) {
                derived = r;
            }
            else if ("DISMISSED".equals(r.state())) {
                // A later DISMISSED resets the derived state — if nothing
                // else follows, the user effectively has no stance.
                derived = null;
            }
        }
        return derived;
    }

    private static HandledAction handledAction(PrReviewState review)
    {
        if (GithubReviewState.APPROVED.equals(review.state())) {
            return HandledAction.APPROVED;
        }
        if (GithubReviewState.CHANGES_REQUESTED.equals(review.state())) {
            return HandledAction.CHANGES_REQUESTED;
        }
        return HandledAction.COMMENTED;
    }

    static boolean needsReviewAgain(PullRequest pullRequest, StoredPrDetail detail, String currentLogin, PrViewState viewState)
    {
        if (viewState == null || viewState.handledAction() == null || viewState.reviewedAt() == null) {
            return false;
        }
        if (currentLogin != null && detail.raw().requestedReviewers().stream()
                .anyMatch(currentLogin::equalsIgnoreCase)
                && detail.timeline().stream().anyMatch(event -> "review_requested".equals(event.event())
                        && currentLogin.equalsIgnoreCase(event.payload().requestedReviewer())
                        && event.timestamp() != null && event.timestamp().isAfter(viewState.reviewedAt()))) {
            return true;
        }
        if (latestReviewState(detail.reviews(), currentLogin).map("DISMISSED"::equalsIgnoreCase).orElse(false)) {
            return true;
        }
        // Approval keeps routine updates quiet until someone explicitly asks for review again or dismisses it.
        if (viewState.handledAction() == HandledAction.APPROVED) {
            return false;
        }
        String currentHeadSha = detail.raw().headSha();
        if (viewState.reviewedHeadSha() != null && currentHeadSha != null
                && !viewState.reviewedHeadSha().equals(currentHeadSha)) {
            return true;
        }
        if (viewState.reviewedHeadSha() == null) {
            Instant latestPush = PullRequestDetailMapper.latestPushAt(detail.timeline());
            if (latestPush != null && latestPush.isAfter(viewState.reviewedAt())) {
                return true;
            }
        }
        return currentLogin != null && pullRequest.author() != null
                && hasAuthorReplyAfter(detail.timeline(), currentLogin, pullRequest.author(), viewState.reviewedAt());
    }

    private static boolean hasAuthorReplyAfter(List<PrTimelineEvent> timeline, String currentLogin, String author, Instant reviewedAt)
    {
        return timeline.stream()
                .filter(item -> "review_thread".equals(item.event()))
                .filter(item -> item.payload().comments().stream().anyMatch(comment -> comment.inReplyToId() == null
                        && currentLogin.equalsIgnoreCase(comment.actor())))
                .flatMap(item -> item.payload().comments().stream())
                .anyMatch(comment -> comment.inReplyToId() != null
                        && author.equalsIgnoreCase(comment.actor())
                        && comment.timestamp() != null
                        && comment.timestamp().isAfter(reviewedAt));
    }

    private static Optional<String> latestReviewState(List<PrReviewState> reviews, String currentLogin)
    {
        if (currentLogin == null) {
            return Optional.empty();
        }
        String state = null;
        for (PrReviewState review : reviews) {
            if (review != null && currentLogin.equalsIgnoreCase(review.login())) {
                state = review.state();
            }
        }
        return Optional.ofNullable(state);
    }
}
