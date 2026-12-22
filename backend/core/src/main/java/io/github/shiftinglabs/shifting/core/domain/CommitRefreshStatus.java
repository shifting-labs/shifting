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
import java.util.Optional;

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** Current commit-refresh state returned to the frontend. */
public record CommitRefreshStatus(String workspaceId, State state, Optional<Instant> lastAttemptAt, Optional<Instant> lastSucceededAt, Optional<String> error)
{
    public CommitRefreshStatus
    {
        checkText(workspaceId, "workspaceId");
        requireNonNull(state, "state is null");
        requireNonNull(lastAttemptAt, "lastAttemptAt is null");
        requireNonNull(lastSucceededAt, "lastSucceededAt is null");
        checkOptionalText(error, "error");
    }

    /** Whether neither a success nor an attempt is newer than {@code staleBefore}. */
    public boolean due(Instant staleBefore)
    {
        return lastSucceededAt.map(value -> value.isBefore(staleBefore)).orElse(true) && lastAttemptAt.map(value -> value.isBefore(staleBefore)).orElse(true);
    }

    public enum State
    {
        IDLE,
        FAILED
    }
}
