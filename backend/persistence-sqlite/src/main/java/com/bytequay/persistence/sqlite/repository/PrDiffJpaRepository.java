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
package com.bytequay.persistence.sqlite.repository;

import com.bytequay.persistence.sqlite.entity.PrDiffEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface PrDiffJpaRepository
        extends JpaRepository<PrDiffEntity, String>
{
    boolean existsByIdAndBaseShaAndHeadShaAndValidatedAtIsNotNull(String id, String baseSha, String headSha);

    @Query("SELECT e.validatedAt FROM PrDiffEntity e WHERE e.id = :id AND e.baseSha = :base AND e.headSha = :head")
    Optional<Instant> defaultValidatedAt(@Param("id") String id, @Param("base") String base, @Param("head") String head);

    @Query(value = """
            SELECT json_extract(f.value, '$.filename') AS path, json_extract(f.value, '$.status') AS status,
                   json_extract(f.value, '$.additions') AS additions, json_extract(f.value, '$.deletions') AS deletions,
                   json_type(f.value, '$.patch') = 'text' AS patchAvailable
            FROM pr_diff d, json_each(d.files) f
            WHERE d.id = :id AND d.base_sha = :base AND d.head_sha = :head AND d.validated_at IS NOT NULL
            ORDER BY CAST(f.key AS INTEGER) LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<FileSummary> defaultFiles(@Param("id") String id, @Param("base") String base, @Param("head") String head,
            @Param("offset") int offset, @Param("limit") int limit);

    interface FileSummary
    {
        String getPath();

        String getStatus();

        int getAdditions();

        int getDeletions();

        Integer getPatchAvailable();
    }

    @Query(value = """
            SELECT json_extract(f.value, '$.filename') AS path,
                   substr(json_extract(f.value, '$.patch'), 1, 65536) AS patch,
                   length(json_extract(f.value, '$.patch')) > 65536 AS truncated
            FROM pr_diff d, json_each(d.files) f
            WHERE d.id = :id AND d.base_sha = :base AND d.head_sha = :head AND d.validated_at IS NOT NULL
              AND json_extract(f.value, '$.filename') = :path LIMIT 1
            """, nativeQuery = true)
    Optional<Patch> defaultPatch(@Param("id") String id, @Param("base") String base, @Param("head") String head, @Param("path") String path);

    interface Patch
    {
        String getPath();

        String getPatch();

        Integer getTruncated();
    }

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM PrDiffEntity e WHERE e.prId IN :ids")
    void deleteByPrIdIn(@Param("ids") Set<Long> ids);
}
