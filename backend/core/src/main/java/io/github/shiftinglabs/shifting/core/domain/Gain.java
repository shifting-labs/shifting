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
import static java.util.Objects.requireNonNull;

/**
 * Something finished work gave the user or others, sized by the effort behind it.
 *
 * @param subject the item, such as "acme/warehouse#12"
 * @param facts the change's own history, when it is stored: what the effort was made of
 * @param from the other person: who asked, for an ask; whose change it was, for a review that unblocked them
 */
public record Gain(Kind kind, Instant at, String subject, String title, Optional<String> repository, int effort, Optional<Facts> facts, Optional<String> from)
{
    public Gain
    {
        requireNonNull(kind, "kind is null");
        requireNonNull(at, "at is null");
        requireNonNull(subject, "subject is null");
        requireNonNull(title, "title is null");
        requireNonNull(repository, "repository is null");
        checkArgument(effort > 0, "effort must be positive: %s", effort);
        requireNonNull(facts, "facts is null");
        requireNonNull(from, "from is null");
    }

    public enum Kind
    {
        /** The user's own change merged. */
        SHIPPED,
        /** Someone else's change merged after the user's review, or the user merged it; or an agent went on after the user's answer. */
        UNBLOCKED,
        /** A lesson kept for agents, or the user's first action in an area. */
        LEARNED,
        /** A task, work item or issue finished. */
        CLOSED,
        /** Someone asked the user to review a change: it marks the area for its medal and earns nothing. */
        ASKED
    }

    /**
     * @param rounds the review rounds after the first for the user's change, or the rounds the user reviewed for someone else's
     * @param repairs failed checks fixed before the user's change merged, as the app saw them; none for a review
     */
    public record Facts(int changedLines, long daysOpen, int rounds, int repairs) {}
}
