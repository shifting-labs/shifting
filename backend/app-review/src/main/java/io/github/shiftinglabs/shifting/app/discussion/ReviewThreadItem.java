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
import io.github.shiftinglabs.shifting.core.domain.PullRequest;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * An unresolved review thread: the comment that opened it, which replies address, and its latest comment.
 *
 * @param body the latest comment's text, shown beside a reply the user checks before it posts
 * @param outdated a later push changed the lines it comments on
 * @param line the line of {@code path} it is on, in the pull request's own code; empty for a comment on the whole file
 * @param code that line's text, as the reviewer saw it
 * @param othersBefore the people who wrote in the thread before its latest comment and whom the stored detail does not show as able to push
 */
public record ReviewThreadItem(long rootCommentId, ReviewCommentItem latest, String body, Optional<String> url, boolean outdated, Optional<String> path, Optional<Integer> line,
        Optional<String> code, List<String> othersBefore)
{
    public ReviewThreadItem
    {
        checkArgument(rootCommentId > 0, "rootCommentId must be positive");
        requireNonNull(latest, "latest is null");
        requireNonNull(body, "body is null");
        requireNonNull(url, "url is null");
        requireNonNull(path, "path is null");
        requireNonNull(line, "line is null");
        requireNonNull(code, "code is null");
        othersBefore = ImmutableList.copyOf(othersBefore);
    }

    /**
     * Whether someone other than the pull request's author has the last word on code that stands as they saw it. Shifting's own replies come
     * from the author's account, and an outdated thread is about code a later push changed, which is left to the user.
     */
    boolean awaitsAnswer(PullRequest pr)
    {
        return !outdated && !latest.author().equalsIgnoreCase(pr.author());
    }

    public long latestCommentId()
    {
        return Long.parseLong(latest.anchor().key().substring("review_comment:".length()));
    }
}
