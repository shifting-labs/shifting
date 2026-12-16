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

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;

/**
 * What happens to a work item's issue or ticket once the work is done and its linked tasks have finished.
 *
 * @param status the Jira status to move a ticket to; empty takes its workflow's one done status. An issue is closed.
 * @param comment whether to comment with the linked pull requests first
 * @param includeUnmerged also offer or perform the close if all linked pull requests closed without merging
 */
public record CloseRule(Mode mode, Optional<String> status, boolean comment, boolean includeUnmerged)
{
    public CloseRule(Mode mode, Optional<String> status, boolean comment)
    {
        this(mode, status, comment, false);
    }

    public CloseRule
    {
        requireNonNull(mode, "mode is null");
        status = requireNonNullElse(status, Optional.empty());
        checkOptionalText(status, "status");
    }

    public enum Mode
    {
        /** A card asks the user before anything is written. */
        ASK,
        /** The user handed the decision over: the source closes without asking. */
        AUTO
    }
}
