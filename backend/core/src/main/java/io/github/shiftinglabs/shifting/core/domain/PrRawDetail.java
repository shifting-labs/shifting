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
package io.github.shiftinglabs.shifting.core.domain;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Normalized request metadata returned by a hosting adapter, before local snapshot aggregation.
 *
 * @param requestedReviewers logins known to have a pending review request; a negative count means this state is unavailable.
 * @param headRef branch name on the head side.
 * @param commits how many commits the request has; empty when its host gave no count.
 */
public record PrRawDetail(
        String title,
        String htmlUrl,
        String state,
        String author,
        String authorAvatarUrl,
        Instant createdAt,
        Instant updatedAt,
        Instant mergedAt,
        String body,
        List<String> labels,
        Map<String, String> labelColors,
        List<String> assignees,
        String milestone,
        boolean draft,
        Boolean mergeable,
        String mergeableState,
        int additions,
        int deletions,
        int changedFiles,
        int requestedReviewerCount,
        List<String> requestedReviewers,
        String headSha,
        String headRef,
        String baseRef,
        String baseSha,
        Optional<Integer> commits)
{
    /** An unavailable count, including a remote count that was truncated instead of measured exactly. */
    public static final int UNKNOWN_COUNT = -1;

    public PrRawDetail
    {
        author = author == null ? FetchedPullRequest.GHOST_AUTHOR : author;
        labels = ImmutableList.copyOf(labels);
        assignees = ImmutableList.copyOf(assignees);
        requestedReviewers = ImmutableList.copyOf(requestedReviewers);
        labelColors = labelColors == null ? ImmutableMap.of() : ImmutableMap.copyOf(labelColors);
        requireNonNull(commits, "commits is null");
    }

    public PrRawDetail(
            String title, String htmlUrl, String state, String author, String authorAvatarUrl, Instant createdAt, Instant updatedAt, Instant mergedAt,
            String body, List<String> labels, Map<String, String> labelColors, List<String> assignees, String milestone, boolean draft, Boolean mergeable,
            String mergeableState, int additions, int deletions, int changedFiles, int requestedReviewerCount, List<String> requestedReviewers,
            String headSha, String headRef, String baseRef, String baseSha)
    {
        this(title, htmlUrl, state, author, authorAvatarUrl, createdAt, updatedAt, mergedAt, body, labels, labelColors, assignees, milestone, draft,
                mergeable, mergeableState, additions, deletions, changedFiles, requestedReviewerCount, requestedReviewers, headSha, headRef, baseRef, baseSha, Optional.empty());
    }

    public PrRawDetail(
            String title, String htmlUrl, String state, String author, String authorAvatarUrl, Instant createdAt, Instant updatedAt, Instant mergedAt,
            String body, List<String> labels, Map<String, String> labelColors, List<String> assignees, String milestone, boolean draft, Boolean mergeable,
            String mergeableState, int additions, int deletions, int changedFiles, int requestedReviewerCount, List<String> requestedReviewers,
            String headSha, String headRef, String baseRef)
    {
        this(title, htmlUrl, state, author, authorAvatarUrl, createdAt, updatedAt, mergedAt, body, labels, labelColors, assignees, milestone, draft,
                mergeable, mergeableState, additions, deletions, changedFiles, requestedReviewerCount, requestedReviewers, headSha, headRef, baseRef, null);
    }

    public PrRawDetail withTitle(String latestTitle)
    {
        return new PrRawDetail(
                requireNonNull(latestTitle, "title is null"), htmlUrl, state, author, authorAvatarUrl, createdAt, updatedAt, mergedAt,
                body, labels, labelColors, assignees, milestone, draft, mergeable, mergeableState, additions, deletions,
                changedFiles, requestedReviewerCount, requestedReviewers, headSha, headRef, baseRef, baseSha, commits);
    }
}
