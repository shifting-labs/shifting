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
package com.bytequay.app.activity;

import com.bytequay.core.domain.Activity;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** The areas the user worked in lately, the largest share first. */
public record AreaProfile(List<Area> areas)
{
    public AreaProfile
    {
        areas = ImmutableList.copyOf(areas);
    }

    /**
     * One area and how it stands.
     *
     * @param folder the part of the repository, such as "plugin/storage"; empty when the work could not be placed inside the repository
     * @param share this area's part of all recent work, from 0 to 1
     * @param counts how many times the user did each thing here in the window
     */
    public record Area(String repository, Optional<String> folder, double share, Trend trend, Map<Activity.Verb, Integer> counts)
    {
        public Area
        {
            requireNonNull(repository, "repository is null");
            requireNonNull(folder, "folder is null");
            checkArgument(share >= 0 && share <= 1, "share must be between 0 and 1: %s", share);
            requireNonNull(trend, "trend is null");
            counts = ImmutableMap.copyOf(counts);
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
