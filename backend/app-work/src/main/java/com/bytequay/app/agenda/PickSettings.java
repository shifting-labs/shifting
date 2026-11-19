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
package com.bytequay.app.agenda;

import com.google.common.collect.ImmutableList;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * What the user told the picks, from "How picks are chosen": areas pinned or muted by area key, whether focus and explore picks are made
 * at all, and the items marked "less like this", each of which lowers its area for 14 days.
 *
 * @param forgetBefore feedback older than this is forgotten: a reset sets it, so ignored explore picks no longer rest their areas
 * @param seen the items the user cleared with Got it, each until something newer happens on it
 */
public record PickSettings(List<String> pinned, List<String> muted, boolean personalized, List<Less> less, Optional<Instant> forgetBefore, List<Seen> seen)
{
    public static final PickSettings DEFAULT = new PickSettings(ImmutableList.of(), ImmutableList.of(), true, ImmutableList.of(), Optional.empty(),
            ImmutableList.of());

    public PickSettings
    {
        pinned = pinned == null ? ImmutableList.of() : ImmutableList.copyOf(pinned);
        muted = muted == null ? ImmutableList.of() : ImmutableList.copyOf(muted);
        less = less == null ? ImmutableList.of() : ImmutableList.copyOf(less);
        forgetBefore = forgetBefore == null ? Optional.empty() : forgetBefore;
        // Settings saved before Got it existed have none.
        seen = seen == null ? ImmutableList.of() : ImmutableList.copyOf(seen);
    }

    /** When the user last cleared the item with Got it. */
    public Optional<Instant> seen(String ref)
    {
        return seen.stream().filter(entry -> entry.ref().equals(ref)).map(Seen::at).max(Comparator.naturalOrder());
    }

    /** One item cleared with Got it: no reward and no penalty, only quiet until something newer happens on it. */
    public record Seen(String ref, Instant at)
    {
        public Seen
        {
            requireNonNull(ref, "ref is null");
            requireNonNull(at, "at is null");
        }
    }

    /** One item marked "less like this", kept so the sheet can show it with an Undo. */
    public record Less(String ref, String title, Optional<String> area, Instant at)
    {
        public Less
        {
            requireNonNull(ref, "ref is null");
            requireNonNull(title, "title is null");
            requireNonNull(area, "area is null");
            requireNonNull(at, "at is null");
        }
    }
}
