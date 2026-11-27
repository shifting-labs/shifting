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
package io.github.shiftinglabs.shifting.core.store;

import io.github.shiftinglabs.shifting.core.domain.Activity;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface ActivityStore
{
    /** Adds the activities, replacing any saved under the same key. */
    void saveAll(List<Activity> activities);

    /** Activities at or after {@code from}, oldest first. */
    List<Activity> since(Instant from);

    void deleteBefore(Instant cutoff);

    /** Removes the activities saved under these keys; a key with none saved is skipped. */
    void delete(Collection<String> keys);
}
