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

import io.github.shiftinglabs.shifting.persistence.sqlite.entity.GuideEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface GuideJpaRepository
        extends JpaRepository<GuideEntity, String>
{
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GuideEntity g SET g.document = :document, g.version = g.version + 1 WHERE g.id = :id AND g.version = :expectedVersion")
    int replace(String id, long expectedVersion, String document);
}
