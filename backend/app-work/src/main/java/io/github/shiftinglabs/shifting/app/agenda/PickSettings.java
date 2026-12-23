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
package io.github.shiftinglabs.shifting.app.agenda;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.google.common.collect.ImmutableList;
import lombok.With;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * What the user told the picks, from "Aims and picks": the areas they want to get better at, areas muted by area key, whether focus and
 * explore picks are made at all, and the items marked "less like this", each of which lowers its area for 14 days.
 *
 * @param forgetBefore feedback older than this is forgotten: a reset sets it, so ignored explore picks no longer rest their areas
 * @param seen the items the user cleared with Got it, each until something newer happens on it
 * @param held the items of the queue the user held until a time or a fact, the newest hold of each
 * @param dismissed the pull requests the user marked Not interested, which stay out of the queue and the picks for a year
 */
// Settings a released version saved hold the pinned areas that aims replaced.
@JsonIgnoreProperties(ignoreUnknown = true)
@With
public record PickSettings(List<Aim> aims, List<String> muted, boolean personalized, List<Less> less, Optional<Instant> forgetBefore, List<Seen> seen,
        List<Hold> held, List<Dismissed> dismissed)
{
    public static final PickSettings DEFAULT = new PickSettings(ImmutableList.of(), ImmutableList.of(), true, ImmutableList.of(), Optional.empty(),
            ImmutableList.of(), ImmutableList.of(), ImmutableList.of());

    public PickSettings
    {
        // Settings saved before aims have none.
        aims = aims == null ? ImmutableList.of() : ImmutableList.copyOf(aims);
        muted = muted == null ? ImmutableList.of() : ImmutableList.copyOf(muted);
        less = less == null ? ImmutableList.of() : ImmutableList.copyOf(less);
        forgetBefore = forgetBefore == null ? Optional.empty() : forgetBefore;
        // Settings saved before Got it, holds, or Not interested have none.
        seen = seen == null ? ImmutableList.of() : ImmutableList.copyOf(seen);
        held = held == null ? ImmutableList.of() : ImmutableList.copyOf(held);
        dismissed = dismissed == null ? ImmutableList.of() : ImmutableList.copyOf(dismissed);
    }

    /** The aim an area belongs to. */
    public Optional<Aim> aim(Optional<String> area)
    {
        return aims.stream().filter(aim -> aim.holds(area)).findFirst();
    }

    /** Whether the user marked the item Not interested. */
    public boolean dismissed(String ref)
    {
        return dismissed.stream().anyMatch(entry -> entry.ref().equals(ref));
    }

    /** When the user last cleared the item with Got it. */
    public Optional<Instant> seen(String ref)
    {
        return seen.stream().filter(entry -> entry.ref().equals(ref)).map(Seen::at).max(Comparator.naturalOrder());
    }

    /** Whether the user's Got it on the item covers what happened there at that time. */
    public boolean cleared(String ref, Instant at)
    {
        return seen(ref).filter(seen -> !at.isAfter(seen)).isPresent();
    }

    /** The user's newest hold of the item, whether or not its condition has happened. */
    public Optional<Hold> held(String ref)
    {
        return held.stream().filter(entry -> entry.ref().equals(ref)).max(Comparator.comparing(Hold::at));
    }

    /**
     * One item of the queue held aside: until a time, such as the next morning or the end of a calendar event; until the next push to its
     * pull request; or until its checks pass. Its wait still counts from when it became the user's.
     *
     * @param until the time a {@link Kind#TIME} hold ends; the other kinds end on a fact
     * @param pullRef the pull request a notice waits for, when the notice is held until its next push
     */
    public record Hold(String ref, Kind kind, Optional<Instant> until, Instant at, Optional<String> pullRef)
    {
        public enum Kind
        {
            TIME, PUSH, CHECKS
        }

        public Hold
        {
            requireNonNull(ref, "ref is null");
            requireNonNull(kind, "kind is null");
            requireNonNull(until, "until is null");
            requireNonNull(at, "at is null");
            requireNonNull(pullRef, "pullRef is null");
            checkArgument(until.isPresent() == (kind == Kind.TIME), "only a hold until a time has one");
        }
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

    /** One pull request marked Not interested: it stays out for a year, and nothing learns from it, since someone else may still wait on it. */
    public record Dismissed(String ref, Instant at)
    {
        public Dismissed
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
