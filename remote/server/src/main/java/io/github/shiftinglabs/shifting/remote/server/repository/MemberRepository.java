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

import io.github.shiftinglabs.shifting.remote.server.entity.MemberEntity;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface MemberRepository
        extends JpaRepository<MemberEntity, String>
{
    List<MemberEntity> findByPhoneIdAndExpiresAtGreaterThan(String phoneId, long now);

    List<MemberEntity> findByMacIdInAndExpiresAtGreaterThan(Collection<String> macIds, long now);

    long countByMacId(String macId);

    /** Every phone these computers noted, their notes run out or not. */
    @Query("SELECT DISTINCT m.phoneId FROM MemberEntity m WHERE m.macId IN :macIds")
    List<String> phonesOf(Collection<String> macIds);

    @Query("SELECT DISTINCT m.phoneId FROM MemberEntity m")
    List<String> phoneIds();

    /** Phones whose last note ran out. */
    @Query("SELECT m.phoneId FROM MemberEntity m GROUP BY m.phoneId HAVING MAX(m.expiresAt) <= :now")
    List<String> ended(long now, Limit limit);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM MemberEntity m WHERE m.macId = :deviceId OR m.phoneId = :deviceId")
    int deleteNaming(String deviceId);
}
