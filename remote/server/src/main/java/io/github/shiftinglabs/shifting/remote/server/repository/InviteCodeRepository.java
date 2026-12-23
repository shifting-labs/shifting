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
package io.github.shiftinglabs.shifting.remote.server.repository;

import io.github.shiftinglabs.shifting.remote.server.entity.InviteCodeEntity;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface InviteCodeRepository
        extends JpaRepository<InviteCodeEntity, String>
{
    List<InviteCodeEntity> findAllByOrderByMadeAt();

    List<InviteCodeEntity> findByUsedAtIsNullOrderByMadeAtDescCodeAsc(Limit most);

    List<InviteCodeEntity> findByUsedAtIsNotNullOrderByUsedAtDesc(Limit most);

    int countByUsedAtIsNull();

    int countByUsedAtIsNotNull();

    /** The code someone's account was made with; there's one at most. */
    Optional<InviteCodeEntity> findFirstByUsedByOrderByUsedAtDesc(String email);

    /** Of the codes this person made or came with, those whose two people haven't met in chat. */
    @Query("SELECT e FROM InviteCodeEntity e WHERE e.usedAt IS NOT NULL AND e.met = false AND e.madeBy IS NOT NULL AND (e.madeBy = :accountId OR e.usedBy = :email) " +
            "ORDER BY e.usedAt")
    List<InviteCodeEntity> notMet(String accountId, String email);

    void deleteByUsedBy(String email);

    /** Someone who made codes is gone; the codes stay. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE InviteCodeEntity e SET e.madeBy = NULL WHERE e.madeBy = :accountId")
    int forgetMaker(String accountId);

    /** Someone's email changed. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE InviteCodeEntity e SET e.usedBy = :after WHERE e.usedBy = :before")
    int changeEmail(String before, String after);
}
