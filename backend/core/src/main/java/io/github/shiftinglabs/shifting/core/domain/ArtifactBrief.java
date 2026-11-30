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

import java.util.Optional;
import java.util.OptionalInt;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static java.util.Objects.requireNonNull;

/**
 * The work a conversation briefs: an agent task's, a pull request, or both once the task has opened one. Its page says what the work
 * wants, where it stands and how it scores against the user's rules. Each write saves the page's next version, so a brief written for
 * a task stays the work's brief when a pull request follows.
 *
 * @param taskId the agent task that did the work, when one did
 * @param repository the pull request's repository, such as "owner/repo"; present with {@code number}, once the work has a pull request
 * @param verdict what the newest page concluded against the user's rules; empty when no rule was given
 */
public record ArtifactBrief(Optional<String> taskId, Optional<String> repository, OptionalInt number, Optional<Verdict> verdict)
{
    public ArtifactBrief
    {
        checkOptionalText(taskId, "taskId", 64);
        checkOptionalText(repository, "repository", 300);
        requireNonNull(number, "number is null");
        checkArgument(repository.isPresent() == number.isPresent(), "a pull request has a repository and a number");
        checkArgument(number.isEmpty() || number.getAsInt() > 0, "number is not positive");
        checkArgument(taskId.isPresent() || repository.isPresent(), "a brief is of a task or a pull request");
        requireNonNull(verdict, "verdict is null");
    }

    public enum Verdict
    {
        GOOD, NOT_GOOD
    }

    /** Whether both name the same pull request. */
    public boolean samePullRequest(ArtifactBrief other)
    {
        return number.isPresent() && number.equals(other.number) && repository.orElseThrow().equalsIgnoreCase(other.repository.orElseThrow());
    }

    /** Whether both name the same task. */
    public boolean sameTask(ArtifactBrief other)
    {
        return taskId.isPresent() && taskId.equals(other.taskId);
    }

    /** This brief as written over an earlier one of the same work: what it names itself, and what only the earlier one named. */
    public ArtifactBrief over(ArtifactBrief earlier)
    {
        return new ArtifactBrief(taskId.or(earlier::taskId), repository.or(earlier::repository), number.isPresent() ? number : earlier.number, verdict);
    }
}
