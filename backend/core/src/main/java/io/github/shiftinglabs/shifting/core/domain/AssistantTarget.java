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
 * What the user pointed at from the bar for one message: the item the Assistant may act on, the name the bar gave it, and what the page
 * showed of it that Shifting does not store, such as a pull request's code or a check's log. What it holds is data, never the user's words.
 *
 * @param ref the item it belongs to, such as {@code pr:owner/name#12} or {@code task:id}
 * @param label what the bar named it, such as "retry.ts · lines 40–44"
 * @param excerpt what the page showed: lines or a file of a pull request, or the end of a failing check's log
 */
public record AssistantTarget(String ref, String label, Optional<String> excerpt)
{
    public static final int MAXIMUM_LABEL = 200;
    public static final int MAXIMUM_EXCERPT = 8000;

    public AssistantTarget
    {
        checkText(ref, "ref");
        checkText(label, "label");
        checkArgument(label.length() <= MAXIMUM_LABEL, "label is at most %s characters", MAXIMUM_LABEL);
        requireNonNull(excerpt, "excerpt is null");
        checkArgument(excerpt.map(String::length).orElse(0) <= MAXIMUM_EXCERPT, "excerpt is at most %s characters", MAXIMUM_EXCERPT);
    }

    /** The target as a view shows it: the code stays with the message, out of every poll. */
    public AssistantTarget withoutExcerpt()
    {
        return new AssistantTarget(ref, label, Optional.empty());
    }
}
