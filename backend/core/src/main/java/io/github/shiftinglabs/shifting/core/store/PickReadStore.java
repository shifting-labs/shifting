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

import io.github.shiftinglabs.shifting.core.domain.PickRead;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;

public interface PickReadStore
{
    /** Saves a read, replacing the subject's earlier one. */
    void save(PickRead read);

    /** The reads of the subjects that have one, by subject. */
    Map<String, PickRead> find(Collection<String> subjects);

    /** How many reads were made after {@code since}, for the daily cap. */
    long countAfter(Instant since);

    void deleteBefore(Instant cutoff);
}
