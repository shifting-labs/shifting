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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import io.github.shiftinglabs.shifting.core.guide.GuideStore;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.GuideEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.GuideJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.WorkspaceJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.persistence.sqlite.store.StoreWrites.REVIEW;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteGuideStore
        implements GuideStore
{
    private final GuideJpaRepository guides;
    private final WorkspaceJpaRepository workspaces;

    public SqliteGuideStore(GuideJpaRepository guides, WorkspaceJpaRepository workspaces)
    {
        this.guides = requireNonNull(guides, "guides is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Entry> read(String workspaceId, String key)
    {
        return guides.findById(id(workspaceId, key)).map(GuideEntity::toDomain);
    }

    @Override
    @Transactional
    public Entry save(String workspaceId, String key, long expectedVersion, String document)
    {
        String id = id(workspaceId, key);
        Entry next = new Entry(expectedVersion + 1, document);
        if (expectedVersion == 0) {
            // The first scene may finish generating after the user has deleted the workspace.
            if (!workspaces.existsById(workspaceId)) {
                throw new ReviewConflictException("The guide's workspace no longer exists");
            }
            StoreWrites.insert(guides, id, "Guide", () -> new GuideEntity(id, workspaceId, next), REVIEW);
        }
        else if (guides.replace(id, expectedVersion, document) != 1) {
            throw new ReviewConflictException("The guide changed. Reload it before saving.");
        }
        return next;
    }

    private static String id(String workspaceId, String key)
    {
        checkText(workspaceId, "workspaceId");
        checkArgument(key.matches("[0-9a-f]{64}"), "Invalid guide key");
        return workspaceId + ":" + key;
    }
}
