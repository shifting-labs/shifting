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

import io.github.shiftinglabs.shifting.remote.server.entity.WaitingEnvelopeEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface WaitingEnvelopeRepository
        extends JpaRepository<WaitingEnvelopeEntity, String>
{
    @Query("SELECT e FROM WaitingEnvelopeEntity e WHERE e.recipient = :recipient AND e.position > :after AND e.expiresAt > :now AND e.keptAt > :keptAfter " +
            "ORDER BY e.position LIMIT 1")
    Optional<WaitingEnvelopeEntity> next(String recipient, long after, long now, long keptAfter);

    Optional<WaitingEnvelopeEntity> findFirstByRecipientAndSenderAndCollapse(String recipient, String sender, String collapse);

    /** From the index alone, as {@link #bytesFor}; counting the entities would read every envelope. */
    @Query("SELECT COUNT(*) FROM WaitingEnvelopeEntity e WHERE e.recipient = :recipient")
    long countFor(String recipient);

    @Query("SELECT COALESCE(SUM(e.size), 0) FROM WaitingEnvelopeEntity e WHERE e.recipient = :recipient")
    long bytesFor(String recipient);

    @Query("SELECT COALESCE(MAX(e.position), 0) FROM WaitingEnvelopeEntity e")
    long lastPosition();

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM WaitingEnvelopeEntity e WHERE e.recipient = :recipient AND e.id = :id")
    int deleteFor(String recipient, String id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM WaitingEnvelopeEntity e WHERE e.recipient = :deviceId OR e.sender = :deviceId")
    int deleteNaming(String deviceId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM WaitingEnvelopeEntity e WHERE e.expiresAt <= :now OR e.keptAt <= :keptBefore")
    int deleteOver(long now, long keptBefore);
}
