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
package io.github.shiftinglabs.shifting.app.repository.github;

import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Optional;

/** The data of a pull request's review-thread GraphQL query. */
public record GitHubReviewThreadsResponse(Optional<Repository> repository)
{
    public Optional<ReviewThreads> reviewThreads()
    {
        return repository.flatMap(Repository::pullRequest).flatMap(PullRequest::reviewThreads);
    }

    public record Repository(Optional<PullRequest> pullRequest) {}

    public record PullRequest(Optional<ReviewThreads> reviewThreads) {}

    public record ReviewThreads(List<Thread> nodes, Optional<PageInfo> pageInfo)
    {
        public ReviewThreads
        {
            nodes = Optional.ofNullable(nodes).map(ImmutableList::copyOf).orElse(ImmutableList.of());
        }
    }

    public record Thread(
            Optional<String> id,
            boolean isResolved,
            boolean isOutdated,
            Optional<String> path,
            Optional<Integer> line,
            Optional<Integer> originalLine,
            Optional<Integer> startLine,
            Optional<Integer> originalStartLine,
            Optional<String> diffSide,
            Optional<String> startDiffSide,
            Optional<Comments> comments) {}

    public record Comments(List<Comment> nodes)
    {
        public Comments
        {
            nodes = Optional.ofNullable(nodes).map(ImmutableList::copyOf).orElse(ImmutableList.of());
        }
    }

    public record Comment(Optional<Long> databaseId, Optional<Review> pullRequestReview) {}

    public record Review(boolean authorCanPushToRepository) {}

    public record PageInfo(boolean hasNextPage, Optional<String> endCursor) {}
}
