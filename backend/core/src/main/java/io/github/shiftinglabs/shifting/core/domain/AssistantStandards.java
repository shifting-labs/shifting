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
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;

/**
 * Where the pull request rules the assistant offered apply, the rules a brief checks before it says Good or Not good; the rules themselves
 * are the item's text, one a line, and only the user's click saves them.
 *
 * @param workspaceId the watched repository they apply to alone; empty for every repository
 * @param repository that repository's full name, as the card names it
 */
public record AssistantStandards(Optional<String> workspaceId, Optional<String> repository)
{
    public AssistantStandards
    {
        checkOptionalText(workspaceId, "workspaceId");
        checkOptionalText(repository, "repository");
        checkArgument(workspaceId.isPresent() == repository.isPresent(), "a repository comes with its workspace");
    }
}
