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
package io.github.shiftinglabs.shifting.core.domain;

import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** One Mac database's deletion order, independent of deleted source rows. */
public record CompanionSourceRevision(UUID epoch, long revision)
{
    public CompanionSourceRevision
    {
        requireNonNull(epoch, "epoch is null");
        checkArgument(revision >= 0 && revision <= 9_007_199_254_740_991L, "Invalid source revision");
    }
}
