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

import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatReportEntity;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

/** Those without a verdict wait for an admin. */
public interface ChatReportRepository
        extends JpaRepository<ChatReportEntity, String>
{
    Optional<ChatReportEntity> findByMessageIdAndVerdictNull(String messageId);

    Optional<ChatReportEntity> findByAboutIdAndMessageIdNullAndVerdictNull(String aboutId);

    List<ChatReportEntity> findByAboutId(String aboutId);

    List<ChatReportEntity> findByAboutIdNotAndVerdictNullOrderByReportedAtDesc(String adminId, Limit most);

    List<ChatReportEntity> findByAboutIdNotAndVerdictNotNullOrderByJudgedAtDesc(String adminId);

    List<ChatReportEntity> findByJudgedAtLessThan(long before);

    @Query("SELECT r FROM ChatReportEntity r JOIN r.by b WHERE b.accountId = :accountId ORDER BY b.at DESC")
    List<ChatReportEntity> reportedBy(String accountId);

    @Query("SELECT COUNT(r) FROM ChatReportEntity r JOIN r.by b WHERE b.accountId = :accountId AND b.at > :after")
    long countReportedBy(String accountId, long after);

    @Query("SELECT DISTINCT r FROM ChatReportEntity r JOIN r.lines l WHERE l.fromId = :accountId")
    List<ChatReportEntity> quoting(String accountId);
}
