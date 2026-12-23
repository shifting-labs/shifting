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

import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatGroupMemberEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ChatGroupMemberRepository
        extends JpaRepository<ChatGroupMemberEntity, String>
{
    List<ChatGroupMemberEntity> findByAccountIdOrderByJoinedAt(String accountId);

    /** Who came first is first, and of those who came at once an admin. */
    List<ChatGroupMemberEntity> findByGroupIdOrderByJoinedAtAscAdminDescIdAsc(String groupId);

    long countByGroupId(String groupId);

    int countByAccountId(String accountId);

    /** Whether two people are in a group together. */
    @Query("SELECT COUNT(a) > 0 FROM ChatGroupMemberEntity a JOIN ChatGroupMemberEntity b ON b.groupId = a.groupId WHERE a.accountId = :one AND b.accountId = :other")
    boolean together(String one, String other);
}
