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
package io.github.shiftinglabs.shifting.remote.server.chat.repository;

import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface ChatRequestRepository
        extends JpaRepository<ChatRequestEntity, String>
{
    List<ChatRequestEntity> findByToIdAndStateAndAskedAtGreaterThanOrderByAskedAtDesc(String toId, ChatRequestEntity.State state, long after);

    List<ChatRequestEntity> findByFromIdAndStateInAndAskedAtGreaterThanOrderByAskedAtDesc(String fromId, Collection<ChatRequestEntity.State> states, long after);

    List<ChatRequestEntity> findByFromIdAndToIdAndStateInAndAskedAtGreaterThan(String fromId, String toId, Collection<ChatRequestEntity.State> states, long after);

    long countByFromIdAndAskedAtGreaterThan(String fromId, long after);

    long countByFromIdAndToIdAndAskedAtGreaterThan(String fromId, String toId, long after);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM ChatRequestEntity r WHERE r.fromId = :accountId OR r.toId = :accountId")
    int deleteNaming(String accountId);
}
