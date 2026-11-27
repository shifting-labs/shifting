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

import java.time.Instant;
import java.util.Locale;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** A pull request the user linked to a task by hand; it lives only in ByteQuay and is never written to GitHub. */
public record TaskPullRequestLink(String taskId, String repo, int number, Instant linkedAt)
{
    public TaskPullRequestLink
    {
        requireNonNull(repo, "repo is null");
        requireNonNull(linkedAt, "linkedAt is null");
        checkText(taskId, "taskId");
        checkArgument(repo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+") && number > 0, "invalid pull request");
        repo = repo.toLowerCase(Locale.ROOT);
    }
}
