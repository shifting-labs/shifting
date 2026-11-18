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
package com.bytequay.core.domain;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.bytequay.core.domain.Checks.checkOptionalText;
import static com.bytequay.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * What a model wrote about the user's areas for one day: a short summary and plain names for the area keys it was given. Every count
 * the user sees comes from the activity ledger, never from here.
 *
 * @param names plain names by area key, such as "Storage plugins" for "acme/warehouse:plugin/storage"
 * @param explore at most two areas outside the user's own that the model proposed to explore, each with why
 */
public record AreaNaming(LocalDate day, Instant at, Optional<String> summary, Map<String, String> names, List<Explore> explore)
{
    public AreaNaming
    {
        requireNonNull(day, "day is null");
        requireNonNull(at, "at is null");
        checkOptionalText(summary, "summary", 300);
        names = ImmutableMap.copyOf(names);
        // A naming kept before proposals existed has none.
        explore = explore == null ? ImmutableList.of() : ImmutableList.copyOf(explore);
    }

    /**
     * @param why what links the area to the user's work, in at most 12 words
     */
    public record Explore(String area, String why)
    {
        public Explore
        {
            checkText(area, "area", 400);
            checkText(why, "why", 100);
        }
    }
}
