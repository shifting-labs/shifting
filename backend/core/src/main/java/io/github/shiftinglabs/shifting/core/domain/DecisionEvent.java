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

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * A trigger or receipt on a Home card. The work identifies the timeline and the id identifies this event within it.
 * The source still decides whether the user can act.
 */
public record DecisionEvent(String work, Optional<String> workspaceId, Optional<String> taskId, Optional<String> reviewId,
        String id, String title, String label, String text, Instant at)
{
    public DecisionEvent
    {
        checkText(work, "work", 1024);
        checkOptionalText(workspaceId, "workspaceId");
        checkOptionalText(taskId, "taskId");
        checkOptionalText(reviewId, "reviewId");
        checkText(id, "id", 1500);
        checkArgument(requireNonNull(title, "title is null").length() <= 1000, "title exceeds 1000 characters");
        checkText(label, "label", 400);
        checkArgument(requireNonNull(text, "text is null").length() <= 65_536, "text exceeds 65536 characters");
        requireNonNull(at, "at is null");
    }
}
