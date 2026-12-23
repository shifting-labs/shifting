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

import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import io.github.shiftinglabs.shifting.remote.server.entity.JoinRequestEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface JoinRequestRepository
        extends JpaRepository<JoinRequestEntity, String>
{
    List<JoinRequestEntity> findByEmailAndStateAndExpiresAtGreaterThanOrderByAskedAt(String email, Request.State state, long now);

    List<JoinRequestEntity> findByEmailAndStateOrderByAskedAt(String email, Request.State state);

    long countByEmailAndStateAndExpiresAtGreaterThan(String email, Request.State state, long now);

    long countByStateAndExpiresAtGreaterThan(Request.State state, long now);

    long countByAddressAndAskedAtGreaterThan(String address, long since);

    void deleteByEmail(String email);

    /** But for a removed phone's, which keeps it out until it's paired again. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM JoinRequestEntity j WHERE j.expiresAt < :before AND NOT (j.state = REMOVED AND j.kind = PHONE)")
    int deleteExpiredBefore(long before);

    /** Someone's email changed. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE JoinRequestEntity e SET e.email = :after WHERE e.email = :before")
    int changeEmail(String before, String after);
}
