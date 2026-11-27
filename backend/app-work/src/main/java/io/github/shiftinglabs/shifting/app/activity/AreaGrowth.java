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
package io.github.shiftinglabs.shifting.app.activity;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.Gain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * One area's long history: how much finished work strengthened it, as a mastery total that never fades, and the firsts and round
 * numbers it passed. A level names the total, and Go-to also others asking; nothing counts down to the next one.
 *
 * @param area the repository, and the folder when there is one, such as "acme/warehouse:plugin/storage"
 * @param mastery the efforts of all its gains, and two more for its first merged change
 * @param askers the people who asked the user for a review there in the 90 days before it was read
 * @param usualSize the median size of the changes the user finished there in those 90 days
 * @param months the effort gained in each month, such as "2026-11"
 */
public record AreaGrowth(String area, Level level, int mastery, int askers, Optional<AgendaItem.Size> usualSize, Map<Gain.Kind, Integer> counts,
        Map<String, Integer> months, Instant first, Instant last, List<Milestone> milestones)
{
    public AreaGrowth
    {
        requireNonNull(area, "area is null");
        requireNonNull(level, "level is null");
        requireNonNull(usualSize, "usualSize is null");
        counts = ImmutableMap.copyOf(counts);
        months = ImmutableMap.copyOf(months);
        requireNonNull(first, "first is null");
        requireNonNull(last, "last is null");
        milestones = ImmutableList.copyOf(milestones);
    }

    public enum Level
    {
        NEW,
        CONTRIBUTOR,
        REGULAR,
        GO_TO
    }

    /**
     * @param kind "first-gain", "first-merge", a level such as "regular", "unblocked-10" and "unblocked-50", "asked" for the first review
     *     request there, or "story" for a change of effort 9 or more
     * @param subject the item that reached it
     */
    public record Milestone(String kind, Instant at, String subject) {}
}
