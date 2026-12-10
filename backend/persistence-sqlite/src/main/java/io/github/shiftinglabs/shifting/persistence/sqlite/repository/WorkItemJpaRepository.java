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
package io.github.shiftinglabs.shifting.persistence.sqlite.repository;

import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.WorkItemEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface WorkItemJpaRepository
        extends JpaRepository<WorkItemEntity, String>
{
    List<WorkItemEntity> findByWorkspaceId(String workspaceId);

    @Query(value = """
            SELECT w.* FROM work_item w
            WHERE w.workspace_id = :workspaceId AND json_extract(w.value, '$.state') NOT IN ('DONE', 'DROPPED')
                AND EXISTS (SELECT 1 FROM json_each(w.value, '$.links') link
                    WHERE json_extract(link.value, '$.reference.kind') = 'PULL_REQUEST'
                        AND json_extract(link.value, '$.reference.key') = :pullRequestKey COLLATE NOCASE)
            """, nativeQuery = true)
    List<WorkItemEntity> findOpenForPullRequest(@Param("workspaceId") String workspaceId, @Param("pullRequestKey") String pullRequestKey);

    @Query(value = """
            SELECT w.* FROM work_item w
            WHERE EXISTS (SELECT 1 FROM json_each(w.value, '$.links') link
                WHERE json_extract(link.value, '$.reference.kind') = 'PULL_REQUEST'
                    AND substr(lower(json_extract(link.value, '$.reference.key')), 1, length(:keyPrefix)) = :keyPrefix)
            """, nativeQuery = true)
    List<WorkItemEntity> findLinkingRepository(@Param("keyPrefix") String keyPrefix);

    @Query(value = "SELECT * FROM work_item WHERE workspace_id = :workspaceId ORDER BY json_extract(value, '$.updatedAt') DESC, id LIMIT :limit", nativeQuery = true)
    List<WorkItemEntity> findRecent(@Param("workspaceId") String workspaceId, @Param("limit") int limit);

    @Query(value = "SELECT EXISTS(SELECT 1 FROM work_item WHERE workspace_id = :workspaceId AND json_extract(value, '$.epicId') = :epicId)", nativeQuery = true)
    int hasEpicMember(@Param("workspaceId") String workspaceId, @Param("epicId") String epicId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE WorkItemEntity w SET w.value = :value, w.revision = :next WHERE w.id = :id AND w.revision = :expected")
    int replace(@Param("id") String id, @Param("value") WorkItem value, @Param("next") long next, @Param("expected") long expected);
}
