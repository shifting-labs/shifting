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
package io.github.shiftinglabs.shifting.core.guide;

import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;

/** Private pull request guides. The teaching service owns the document format and the scoped key. */
public interface GuideStore
{
    Optional<Entry> read(String workspaceId, String key);

    /**
     * Creates a guide at version one when expectedVersion is zero, or replaces the version the caller read.
     *
     * @throws ReviewConflictException if another writer won or the workspace was removed
     */
    Entry save(String workspaceId, String key, long expectedVersion, String document);

    record Entry(long version, String document)
    {
        public Entry
        {
            checkArgument(version > 0, "version must be positive");
            checkText(document, "document");
        }
    }
}
