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

import io.github.shiftinglabs.shifting.persistence.sqlite.entity.ActivityEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface ActivityJpaRepository
        extends JpaRepository<ActivityEntity, String>
{
    List<ActivityEntity> findByOccurredAtGreaterThanEqualOrderByOccurredAtAsc(Instant from);

    @Modifying
    @Query("DELETE FROM ActivityEntity e WHERE e.occurredAt < :cutoff")
    void deleteBefore(@Param("cutoff") Instant cutoff);

    @Modifying
    @Query("DELETE FROM ActivityEntity e WHERE e.id IN :ids")
    void deleteIds(@Param("ids") Collection<String> ids);
}
