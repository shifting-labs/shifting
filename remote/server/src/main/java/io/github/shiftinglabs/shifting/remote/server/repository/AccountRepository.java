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

import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AccountRepository
        extends JpaRepository<AccountEntity, String>
{
    Optional<AccountEntity> findByEmail(String email);

    /** The account that someone's account at Google or GitHub opened before. */
    @Query("SELECT a FROM AccountEntity a JOIN ProviderAccountEntity p ON p.accountId = a.id WHERE p.id = :id")
    Optional<AccountEntity> findByProviderAccount(String id);

    Optional<AccountEntity> findByGithubId(long githubId);

    List<AccountEntity> findByGithubIdIn(Collection<Long> githubIds);

    List<AccountEntity> findByEmailIn(Collection<String> emails);

    List<AccountEntity> findTop50ByGithubLoginStartingWithIgnoreCaseOrderByGithubLogin(String prefix);

    List<AccountEntity> findByAdminTrueOrderByJoinedAt();

    boolean existsByAdminTrue();

    long countByAdminTrue();

    List<AccountEntity> findAllByOrderByJoinedAtDesc(Limit most);

    /** SQLite's own number for this connection: it changes when another one, such as a command's, wrote to the database. */
    @Query(value = "PRAGMA data_version", nativeQuery = true)
    long dataVersion();

    /** Moves SQLite's log into the database file and leaves it empty. Not for inside a transaction. */
    @Query(value = "PRAGMA wal_checkpoint(TRUNCATE)", nativeQuery = true)
    List<Object[]> emptyLog();
}
