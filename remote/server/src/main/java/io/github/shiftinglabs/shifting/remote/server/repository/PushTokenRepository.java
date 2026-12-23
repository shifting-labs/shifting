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

import io.github.shiftinglabs.shifting.remote.server.entity.PushTokenEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface PushTokenRepository
        extends JpaRepository<PushTokenEntity, String>
{
    /** Those of a person's phones that had chat on: the ones paired with their Macs, and the ones signed in themselves. None while they're suspended. */
    @Query("SELECT t FROM PushTokenEntity t WHERE t.chat = true AND t.expiresAt > :now AND " +
            "EXISTS (SELECT a FROM AccountEntity a WHERE a.id = :accountId AND a.suspendedAt IS NULL) AND (" +
            "t.phoneId IN (SELECT d.id FROM MacEntity d WHERE d.accountId = :accountId) OR " +
            "t.phoneId IN (SELECT m.phoneId FROM MemberEntity m JOIN MacEntity d ON d.id = m.macId WHERE d.accountId = :accountId AND m.expiresAt > :now))")
    List<PushTokenEntity> forChat(String accountId, long now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM PushTokenEntity t WHERE t.expiresAt <= :now")
    int deleteExpired(long now);
}
