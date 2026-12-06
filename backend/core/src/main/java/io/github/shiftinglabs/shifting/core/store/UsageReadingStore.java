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

import io.github.shiftinglabs.shifting.core.domain.UsageReading;

import java.time.Instant;
import java.util.List;

public interface UsageReadingStore
{
    /** Adds the readings and drops every reading, of any account, taken before {@code keepSince}. */
    void save(List<UsageReading> readings, Instant keepSince);

    /** The account's readings taken at or after {@code since}, oldest first. */
    List<UsageReading> forAccount(String accountId, Instant since);
}
