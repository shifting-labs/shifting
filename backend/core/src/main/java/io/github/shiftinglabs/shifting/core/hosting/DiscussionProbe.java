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
import com.google.common.collect.ImmutableSet;

import java.util.Map;
import java.util.Set;

/**
 * {@code changed} names the {@link io.github.shiftinglabs.shifting.core.domain.StoredPrDetail} sections whose source did not validate;
 * {@code etags} are the validators to keep once those sections are read again.
 */
public record DiscussionProbe(Set<String> changed, Map<String, String> etags)
{
    public DiscussionProbe
    {
        changed = ImmutableSet.copyOf(changed);
        etags = ImmutableMap.copyOf(etags);
    }

    public boolean unchanged()
    {
        return changed.isEmpty();
    }
}
