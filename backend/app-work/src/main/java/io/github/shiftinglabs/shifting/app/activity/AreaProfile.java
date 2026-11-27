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
import io.github.shiftinglabs.shifting.core.domain.Activity;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * The areas the user worked in lately, the largest share first.
 *
 * @param summary at most 20 words on the user's recent work, written once a day; empty until then or when the writing failed
 * @param explore the areas the day's naming proposed to explore, by area key, each with why
 */
public record AreaProfile(Optional<String> summary, List<Area> areas, Map<String, String> explore)
{
    private static final int KNOWN_ACTIONS = 20;
    private static final int KNOWN_AREAS = 2;

    public AreaProfile
    {
        requireNonNull(summary, "summary is null");
        areas = ImmutableList.copyOf(areas);
        explore = ImmutableMap.copyOf(explore);
    }

    /** Whether it knows enough to explore from: two areas and 20 actions in its window. Less is a cold start. */
    public boolean known()
    {
        int actions = areas.stream().flatMap(area -> area.counts().values().stream()).mapToInt(Integer::intValue).sum();
        return areas.size() >= KNOWN_AREAS && actions >= KNOWN_ACTIONS;
    }

    /**
     * One area and how it stands.
     *
     * @param folder the part of the repository, such as "plugin/storage"; empty when the work could not be placed inside the repository
     * @param name a plain name for it, such as "Storage plugins", once the day's naming gave one
     * @param share this area's part of all recent work, from 0 to 1
     * @param counts how many times the user did each thing here in the window
     * @param titles the titles of the items the user worked on here, the newest first
     */
    public record Area(String repository, Optional<String> folder, Optional<String> name, double share, Trend trend, Map<Activity.Verb, Integer> counts,
            List<String> titles)
    {
        public Area
        {
            requireNonNull(repository, "repository is null");
            requireNonNull(folder, "folder is null");
            requireNonNull(name, "name is null");
            checkArgument(share >= 0 && share <= 1, "share must be between 0 and 1: %s", share);
            requireNonNull(trend, "trend is null");
            counts = ImmutableMap.copyOf(counts);
            titles = ImmutableList.copyOf(titles);
        }

        /** The repository, and the folder when there is one, such as "acme/warehouse:plugin/storage". */
        public String key()
        {
            return folder.map(value -> repository + ":" + value).orElse(repository);
        }
    }

    /** The last seven days against the seven before. */
    public enum Trend
    {
        NEW,
        RISING,
        STEADY,
        FADING
    }
}
