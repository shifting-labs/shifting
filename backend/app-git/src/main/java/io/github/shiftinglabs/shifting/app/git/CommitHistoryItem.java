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
package io.github.shiftinglabs.shifting.app.git;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** Complete local display model for one commit-history card. */
public record CommitHistoryItem(
        String sha,
        String title,
        String body,
        String author,
        Optional<String> authorAvatarUrl,
        String committer,
        Optional<String> committerAvatarUrl,
        String authoredAt,
        String committedAt,
        Optional<Integer> pullRequestNumber,
        Optional<String> pullRequestTitle)
{
    public CommitHistoryItem
    {
        requireNonNull(sha, "sha is null");
        requireNonNull(title, "title is null");
        requireNonNull(body, "body is null");
        requireNonNull(author, "author is null");
        requireNonNull(committer, "committer is null");
        requireNonNull(authoredAt, "authoredAt is null");
        requireNonNull(committedAt, "committedAt is null");
        requireNonNull(pullRequestNumber, "pullRequestNumber is null");
        checkText(sha, "sha");
        checkText(title, "title");
        checkText(author, "author");
        checkText(committer, "committer");
        checkText(authoredAt, "authoredAt");
        checkText(committedAt, "committedAt");
        checkOptionalText(authorAvatarUrl, "authorAvatarUrl");
        checkOptionalText(committerAvatarUrl, "committerAvatarUrl");
        pullRequestNumber.ifPresent(value -> checkArgument(value > 0, "pullRequestNumber is not positive"));
        checkOptionalText(pullRequestTitle, "pullRequestTitle");
    }
}
