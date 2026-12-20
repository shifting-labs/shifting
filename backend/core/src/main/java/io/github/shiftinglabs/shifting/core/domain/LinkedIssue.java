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

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** Another issue its hosting server ties to one, as its parent or as a sub-issue. */
public record LinkedIssue(String repository, int number, String title, String url, IssueStatus status)
{
    public LinkedIssue
    {
        checkText(repository, "repository");
        checkArgument(number > 0, "number must be positive");
        requireNonNull(title, "title is null");
        checkText(url, "url");
        requireNonNull(status, "status is null");
    }
}
