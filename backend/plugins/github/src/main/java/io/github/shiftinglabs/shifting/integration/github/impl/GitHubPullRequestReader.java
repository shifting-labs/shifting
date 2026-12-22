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
package io.github.shiftinglabs.shifting.integration.github.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.HostingTransport;
import io.github.shiftinglabs.shifting.core.hosting.HostingUrls;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestFetch;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestListPage;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestReader;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.core.domain.PrRawDetail.UNKNOWN_COUNT;
import static io.github.shiftinglabs.shifting.core.domain.PullRequest.Origin.OTHER;
import static io.github.shiftinglabs.shifting.core.hosting.HostingFailure.Kind.INVALID_RESPONSE;
import static java.util.Objects.requireNonNull;

public final class GitHubPullRequestReader
        implements PullRequestReader
{
    private final GitHubHttpClient http;

    public GitHubPullRequestReader(HostingTransport transport, ObjectMapper mapper)
    {
        this.http = new GitHubHttpClient(transport, mapper);
    }

    @Override
    public PullRequestFetch fetch(HostingTarget target, int number, Optional<String> validator)
    {
        requireNonNull(target, "target is null");
        checkArgument(number > 0, "number must be positive");
        GitHubHttpClient.Response<GitHubPullRequestResponse> response = http.get(
                target.access(), GitHubHttpClient.repositoryPath(target.repository().fullPath()) + "/pulls/" + number, GitHubPullRequestResponse.class, validator);
        if (response.body().isEmpty()) {
            return new PullRequestFetch(Optional.empty(), response.validator());
        }
        GitHubPullRequestResponse item = response.body().orElseThrow();
        if (item.number() != number) {
            throw new HostingFailure(INVALID_RESPONSE, "GitHub returned another pull request");
        }
        return toPullRequest(target, item, response.validator());
    }

    @Override
    public PullRequestListPage list(HostingTarget target, boolean openOnly, int page, int pageSize)
    {
        requireNonNull(target, "target is null");
        checkArgument(page > 0, "page must be positive");
        checkArgument(pageSize > 0 && pageSize <= 100, "pageSize must be between 1 and 100");
        String path = GitHubHttpClient.repositoryPath(target.repository().fullPath()) + "/pulls?state=" + (openOnly ? "open" : "all") +
                "&sort=updated&direction=desc&per_page=" + pageSize + "&page=" + page;
        GitHubHttpClient.Response<GitHubPullRequestResponse[]> response = http.get(target.access(), path, GitHubPullRequestResponse[].class, Optional.empty());
        List<FetchedPullRequest> items = Arrays.stream(response.body().orElseThrow())
                .map(item -> toPullRequest(target, item, Optional.empty()).pullRequest().orElseThrow()).collect(toImmutableList());
        return new PullRequestListPage(items, response.hasNext());
    }

    private static PullRequestFetch toPullRequest(HostingTarget target, GitHubPullRequestResponse item, Optional<String> validator)
    {
        try {
            if (item.id() <= 0 || item.number() <= 0 || item.base() == null || item.base().repo() == null || item.base().repo().id() <= 0 ||
                    !Long.toString(item.base().repo().id()).equals(target.repository().remoteId())) {
                throw new HostingFailure(INVALID_RESPONSE, "GitHub returned invalid pull request metadata");
            }
            checkText(item.title(), "title");
            requireNonNull(item.createdAt(), "createdAt is null");
            requireNonNull(item.updatedAt(), "updatedAt is null");
            requireNonNull(item.draft(), "draft is null");
            String state = switch (item.state()) {
                case "open", "closed" -> item.mergedAt() == null ? item.state() : "merged";
                default -> throw new HostingFailure(INVALID_RESPONSE, "GitHub returned an invalid pull request state");
            };
            String url = HostingUrls.requireWithinBase(URI.create(checkText(item.htmlUrl(), "htmlUrl")), target.access().server().webBaseUrl()).toASCIIString();
            List<String> reviewers = Optional.ofNullable(item.requestedReviewers()).orElse(ImmutableList.of()).stream()
                    .map(GitHubPullRequestResponse.User::login).filter(Objects::nonNull).collect(toImmutableList());
            PrRawDetail detail = toPrRawDetail(target.repository().fullPath(), item, reviewers, state, url);
            // Name requested teams too: a member asked through one is not named, so without them this read would look like the request ended.
            FetchedPullRequest summary = new FetchedPullRequest(
                    item.id(), target.repository().fullPath(), item.number(), detail.title(), detail.author(), detail.htmlUrl(), detail.createdAt(), detail.updatedAt(),
                    OTHER, detail.labels(), detail.labelColors(), detail.draft(), detail.state(), item.closedAt(), detail.mergedAt(), detail.requestedReviewers(),
                    detail.mergeable(), detail.mergeableState(), detail.headRef());
            return new PullRequestFetch(Optional.of(summary), validator, Optional.of(detail));
        }
        catch (IllegalArgumentException | NullPointerException e) {
            throw new HostingFailure(INVALID_RESPONSE, "GitHub returned invalid pull request metadata");
        }
    }

    private static PrRawDetail toPrRawDetail(String fullPath, GitHubPullRequestResponse response, List<String> reviewers, String state, String url)
    {
        List<GitHubPullRequestResponse.Label> remoteLabels = Optional.ofNullable(response.labels()).orElse(ImmutableList.of());
        List<String> labels = remoteLabels.stream().map(GitHubPullRequestResponse.Label::name).collect(toImmutableList());
        Map<String, String> labelColors = remoteLabels.stream()
                .filter(label -> label.name() != null && label.color() != null)
                .collect(toImmutableMap(GitHubPullRequestResponse.Label::name, GitHubPullRequestResponse.Label::color, (left, right) -> left));
        List<String> assignees = Optional.ofNullable(response.assignees()).orElse(ImmutableList.of()).stream()
                .map(GitHubPullRequestResponse.User::login)
                .filter(Objects::nonNull)
                .collect(toImmutableList());
        // A requested team is named owner/slug, as the timeline names it; removing it addresses team_reviewers.
        List<String> reviewerLogins = Stream.concat(
                        reviewers.stream(),
                        Optional.ofNullable(response.requestedTeams()).orElse(ImmutableList.of()).stream().map(GitHubPullRequestResponse.Team::slug)
                                .filter(Objects::nonNull).map(slug -> fullPath.substring(0, fullPath.indexOf('/')) + "/" + slug))
                .collect(toImmutableList());
        int reviewerCount = response.requestedReviewers() == null || response.requestedTeams() == null ? UNKNOWN_COUNT : reviewerLogins.size();
        Optional<GitHubPullRequestResponse.Head> head = Optional.ofNullable(response.head());
        Optional<GitHubPullRequestResponse.User> author = Optional.ofNullable(response.user());
        return new PrRawDetail(
                response.title(),
                url,
                state,
                author.map(GitHubPullRequestResponse.User::login).orElse(null),
                author.map(GitHubPullRequestResponse.User::avatarUrl).orElse(null),
                response.createdAt(),
                response.updatedAt(),
                response.mergedAt(),
                response.body(),
                labels,
                labelColors,
                assignees,
                Optional.ofNullable(response.milestone()).map(GitHubPullRequestResponse.Milestone::title).orElse(null),
                response.draft(),
                response.mergeable(),
                response.mergeableState(),
                countOrUnknown(response.additions()),
                countOrUnknown(response.deletions()),
                countOrUnknown(response.changedFiles()),
                reviewerCount,
                reviewerLogins,
                head.map(GitHubPullRequestResponse.Head::sha).orElse(null),
                head.map(GitHubPullRequestResponse.Head::ref).orElse(null),
                response.base().ref(),
                response.base().sha(),
                Optional.ofNullable(response.commits()).filter(count -> count >= 0));
    }

    private static int countOrUnknown(Integer value)
    {
        return value == null || value < 0 ? UNKNOWN_COUNT : value;
    }
}
