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
package io.github.shiftinglabs.shifting.core.hosting;

import com.google.common.collect.ImmutableMap;

import java.time.LocalDate;
import java.util.Map;

import static java.util.Objects.requireNonNull;

/** A connected account's own contributions per local day, oldest first, with the profile they belong to. */
public record HostingContributions(String name, String avatarUrl, String profileUrl, Map<LocalDate, Integer> days)
{
    public HostingContributions
    {
        requireNonNull(name, "name is null");
        requireNonNull(avatarUrl, "avatarUrl is null");
        requireNonNull(profileUrl, "profileUrl is null");
        days = ImmutableMap.copyOf(days);
    }
}
