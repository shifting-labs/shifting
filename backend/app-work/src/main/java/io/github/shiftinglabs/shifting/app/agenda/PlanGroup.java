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

import com.google.common.collect.ImmutableList;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * One longer piece of work that Today shows beside its picks: what is behind, what today adds, and what comes after.
 *
 * @param key the Epic's ref, or "aim:" and the area of an aim
 * @param aim whether it is an aim, whose parts are things to know, rather than an Epic, whose parts are pieces to finish
 * @param last what was finished last, besides today's picks
 * @param picks the refs of today's picks in it, in the day's order
 * @param next what comes after today's picks
 */
public record PlanGroup(String key, String title, boolean aim, List<Part> parts, Optional<String> last, List<String> picks, Optional<String> next)
{
    public PlanGroup
    {
        requireNonNull(key, "key is null");
        requireNonNull(title, "title is null");
        parts = ImmutableList.copyOf(parts);
        requireNonNull(last, "last is null");
        picks = ImmutableList.copyOf(picks);
        requireNonNull(next, "next is null");
    }

    /**
     * @param level 0 for what is still ahead; 3 for a finished piece, and 1 to 3 for a part by how well the user knows it
     * @param done when a piece was finished
     * @param merged the user's own changes that touched a part
     * @param reviews the changes of others there that the user reviewed
     * @param today whether one of today's picks works on it
     * @param fresh whether today's picks finished the piece, or are all the user knows of the part
     */
    public record Part(String name, int level, Optional<Instant> done, int merged, int reviews, boolean today, boolean fresh)
    {
        static final int WELL_KNOWN = 3;

        public Part
        {
            requireNonNull(name, "name is null");
            requireNonNull(done, "done is null");
        }
    }
}
