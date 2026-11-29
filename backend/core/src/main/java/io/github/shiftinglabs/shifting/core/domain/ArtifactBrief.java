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

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * The pull request a conversation briefs: its page says what the pull request wants, where it stands and how it scores against the
 * user's rules. Each write saves the page's next version.
 *
 * @param repository the pull request's repository, such as "owner/repo"
 * @param verdict what the newest page concluded against the user's rules; empty when no rule was given
 */
public record ArtifactBrief(String repository, int number, Optional<Verdict> verdict)
{
    public ArtifactBrief
    {
        checkText(repository, "repository", 300);
        checkArgument(number > 0, "number is not positive");
        requireNonNull(verdict, "verdict is null");
    }

    public enum Verdict
    {
        GOOD, NOT_GOOD
    }

    public boolean of(String otherRepository, int otherNumber)
    {
        return number == otherNumber && repository.equalsIgnoreCase(otherRepository);
    }
}
