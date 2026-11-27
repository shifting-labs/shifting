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

import com.google.common.collect.ImmutableList;

import java.util.List;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * The story of a finished body of work: an Artifacts page that Shifting drafted from what the user did, rather than one a
 * conversation's agent wrote.
 *
 * @param key what the story tells, so it is drafted once: "change:owner/repo#12", "epic:{id}" or "picked:{first item}@{day}"
 * @param items the finished items it tells, the first one leading
 */
public record Story(String key, Kind kind, List<Item> items, State state)
{
    public Story
    {
        checkText(key, "key", 300);
        requireNonNull(kind, "kind is null");
        items = ImmutableList.copyOf(items);
        checkArgument(!items.isEmpty(), "a story tells at least one item");
        requireNonNull(state, "state is null");
    }

    public enum Kind
    {
        /** One change large enough to keep its story. */
        CHANGE,
        /** An Epic that finished. */
        EPIC,
        /** Finished items the user picked. */
        PICKED
    }

    public enum State
    {
        DRAFT, KEPT, DISCARDED
    }

    /**
     * @param subject the item, such as "owner/repo#12", "task:{id}" or "work:{id}"
     */
    public record Item(String subject, String title)
    {
        public Item
        {
            checkText(subject, "subject", 300);
            requireNonNull(title, "title is null");
        }
    }

    public Story decided(boolean keep)
    {
        return new Story(key, kind, items, keep ? State.KEPT : State.DISCARDED);
    }
}
