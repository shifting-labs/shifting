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

import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CommitDayEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface CommitDayJpaRepository
        extends JpaRepository<CommitDayEntity, String>
{
    @Query("SELECT e FROM CommitDayEntity e WHERE e.day >= :first AND e.day <= :last ORDER BY e.day")
    List<CommitDayEntity> between(@Param("first") String first, @Param("last") String last);

    @Modifying
    @Query("DELETE FROM CommitDayEntity e WHERE e.day < :day")
    void deleteBefore(@Param("day") String day);
}
