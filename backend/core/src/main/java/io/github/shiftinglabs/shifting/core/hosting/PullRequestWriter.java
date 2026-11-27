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
package io.github.shiftinglabs.shifting.core.hosting;

import io.github.shiftinglabs.shifting.core.domain.CreatedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.InlineReviewComment;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;

import java.util.List;
import java.util.Optional;

/** Provider operations performed only after an application-authorized write. */
public interface PullRequestWriter
{
    /** Returns the note, or a command result with no remote ID when no note was created. */
    PrTimelineEvent comment(HostingTarget target, int number, String body);

    /** Returns the thread, or a command result with no remote ID when no note was created. */
    PrTimelineEvent createReviewComment(HostingTarget target, int number, InlineReviewComment comment);

    /** Returns the reply as the host stored it, or empty when it made no comment, such as a GitLab quick action. */
    Optional<PrTimelineComment> replyToReviewComment(HostingTarget target, int number, long commentId, String body);

    void editComment(HostingTarget target, int number, CommentTarget comment, long commentId, String body);

    /** The comment ID is absent when the reaction is on the request itself. */
    boolean toggleReaction(HostingTarget target, int number, CommentTarget comment, Long commentId, Reaction reaction, Boolean viewerHasReacted);

    void updateTitle(HostingTarget target, int number, String title);

    void updateDescription(HostingTarget target, int number, String description);

    void close(HostingTarget target, int number);

    /** Rechecks authority at the HTTP boundary, after provider preparation and request capacity waits. */
    void close(HostingTarget target, int number, WriteAuthorization authorization);

    /** Publishes only an empty approval at the observed head, with a final authority check before the mutation. */
    SubmittedReview approve(HostingTarget target, int number, String commitId, WriteAuthorization authorization);

    /** Reopens a closed request that was not merged. */
    void reopen(HostingTarget target, int number);

    void markReady(HostingTarget target, int number);

    /** Turns an open request back into a draft. */
    void markDraft(HostingTarget target, int number);

    /**
     * Brings an open request's branch up to date with its base, from the head commit {@code headSha} the caller saw: by merging the base in,
     * or by rebasing onto it. The host finishes it in the background.
     */
    void updateBranch(HostingTarget target, int number, String headSha, boolean rebase);

    void updateMetadata(HostingTarget target, int number, Optional<List<String>> assignees, Optional<List<String>> labels);

    void updateReviewer(HostingTarget target, int number, String login, boolean requested);

    void resolveThread(HostingTarget target, int number, long commentId, boolean resolved);

    SubmittedReview submitReview(HostingTarget target, int number, ReviewVerdict verdict, String body, List<InlineReviewComment> comments, String commitId);

    /** Resolves the default before an automatic merge records that it might have sent a write. */
    default String defaultMergeStrategy(HostingTarget target, int number)
    {
        return "default";
    }

    MergeResult merge(HostingTarget target, int number, MergeStrategy strategy, String headSha);

    MergeResult merge(HostingTarget target, int number, MergeStrategy strategy, String headSha, WriteAuthorization authorization);

    void rerunFailedChecks(HostingTarget target, int number);

    void removeFromMergeQueue(HostingTarget target, int number, boolean autoMerge);

    boolean hasMergeQueue(HostingTarget target, String baseRef);

    /**
     * Points a new {@code branch} of {@code repository}, the target repository or a fork of it, at commit {@code sha}. A branch already at that
     * commit is kept, so a retry succeeds; one at another commit is refused.
     */
    void createBranch(HostingTarget target, RepoRef repository, String branch, String sha);

    /** Opens a request from {@code branch} of {@code headRepository}, the target repository itself or a fork of it. */
    CreatedPullRequest create(HostingTarget target, RepoRef headRepository, String branch, String base, String title, String body, boolean draft);
}
