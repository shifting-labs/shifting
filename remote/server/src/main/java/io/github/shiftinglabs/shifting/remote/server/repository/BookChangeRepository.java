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

import io.github.shiftinglabs.shifting.remote.server.entity.BookChangeEntity;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface BookChangeRepository
        extends JpaRepository<BookChangeEntity, String>
{
    @Query("SELECT MAX(c.number) FROM BookChangeEntity c WHERE c.accountId = :accountId AND c.book = :book")
    Optional<Long> last(String accountId, String book);

    /** The last change by which somebody went, of those that came until then. */
    @Query("SELECT MAX(c.number) FROM BookChangeEntity c WHERE c.accountId = :accountId AND c.book = :book AND c.goes = true AND c.takenAt <= :until")
    Optional<Long> lastGoing(String accountId, String book, long until);

    List<BookChangeEntity> findByAccountIdAndBookAndNumberGreaterThanOrderByNumber(String accountId, String book, long number, Limit limit);

    long countByAccountId(String accountId);

    /** The account's books, the one begun last first. */
    @Query("SELECT c.book FROM BookChangeEntity c WHERE c.accountId = :accountId GROUP BY c.book ORDER BY MIN(c.takenAt) DESC")
    List<String> newest(String accountId, Limit limit);

    /** When the account's changes came, of all of its books, the last one first. */
    @Query("SELECT c.takenAt FROM BookChangeEntity c WHERE c.accountId = :accountId ORDER BY c.takenAt DESC")
    List<Long> times(String accountId, Pageable page);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM BookChangeEntity c WHERE c.accountId = :accountId AND c.takenAt <= :time")
    int deleteUntil(String accountId, long time);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM BookChangeEntity c WHERE c.accountId = :accountId")
    int deleteByAccount(String accountId);
}
