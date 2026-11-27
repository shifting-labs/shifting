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
package io.github.shiftinglabs.shifting.app.story;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.Story;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * What a story tells, gathered from stored data only: its finished items and the dated moments of the work, from the start through the
 * user's guidance, decisions, questions, lessons, reviews and fixes to the merges. Text the user or an agent wrote is clipped, and is data
 * for the writer, never instructions.
 *
 * @param title what the work is called until the writer names it: the leading item's title, or the Epic's
 * @param repository the repository with most of the items, where the story is kept
 * @param moments oldest first
 */
public record StoryFacts(Story.Kind kind, String title, String repository, List<Item> items, List<Moment> moments)
{
    public StoryFacts
    {
        requireNonNull(kind, "kind is null");
        checkText(title, "title");
        checkText(repository, "repository");
        items = ImmutableList.copyOf(items);
        checkArgument(!items.isEmpty(), "a story tells at least one item");
        moments = moments.stream().sorted(Comparator.comparing(Moment::at)).collect(toImmutableList());
    }

    /**
     * One finished item.
     *
     * @param subject such as "owner/repo#12"
     * @param effort its effort, 1 to 14
     * @param facts a merged change's history, when it is stored
     * @param unblocked whose change the user's review let merge
     */
    public record Item(String subject, String title, Instant finished, int effort, Optional<Gain.Facts> facts, Optional<String> unblocked)
    {
        public Item
        {
            checkText(subject, "subject");
            requireNonNull(title, "title is null");
            requireNonNull(finished, "finished is null");
            requireNonNull(facts, "facts is null");
            requireNonNull(unblocked, "unblocked is null");
        }
    }

    /**
     * One dated moment of the work.
     *
     * @param text what happened, in a line
     * @param detail what came of it, such as the answer to a question; empty when the line says it all
     */
    public record Moment(Instant at, Kind kind, String text, Optional<String> detail)
    {
        public Moment
        {
            requireNonNull(at, "at is null");
            requireNonNull(kind, "kind is null");
            checkText(text, "text");
            requireNonNull(detail, "detail is null");
        }
    }

    public enum Kind
    {
        /** The work began: a task started or a change opened. */
        STARTED,
        /** What the user told an agent to do, or said was unclear. */
        GUIDED,
        /** The user's answer to an agent's question. */
        DECIDED,
        /** A question the user asked, with what they learned from the answer. */
        ASKED,
        /** A lesson or memory kept. */
        LEARNED,
        /** A review, the user's or an agent's. */
        REVIEWED,
        /** A failed check or a review finding fixed. */
        FIXED,
        /** A change merged. */
        MERGED
    }
}
