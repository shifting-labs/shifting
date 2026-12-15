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
package io.github.shiftinglabs.shifting.app.guide;

import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static java.util.Objects.requireNonNull;

public record GuideRequest(UUID requestId, long version, String action, Optional<String> chapter, Optional<String> question, Optional<String> thread, Optional<GuideMoment> moment)
{
    public GuideRequest
    {
        requireNonNull(requestId, "requestId is null");
        checkArgument(version >= 0, "version must be nonnegative");
        requireNonNull(action, "action is null");
        checkOptionalText(chapter, "chapter", 48);
        checkOptionalText(question, "question", 3000);
        checkOptionalText(thread, "thread", 36);
        requireNonNull(moment, "moment is null");
        checkArgument(action.equals("open") || action.equals("teach") || action.equals("ask"), "Unknown guide action");
        checkArgument(chapter.isPresent() == action.equals("teach"), "Only teach takes a chapter");
        checkArgument(question.isPresent() == action.equals("ask") && moment.isPresent() == question.isPresent(), "Ask requires a question and a moment");
        checkArgument(thread.isEmpty() || action.equals("ask"), "Only ask takes a thread");
    }
}
