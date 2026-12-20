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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.ClosingPullRequest;
import io.github.shiftinglabs.shifting.core.domain.IssueStanding;
import io.github.shiftinglabs.shifting.core.domain.IssueStatus;
import io.github.shiftinglabs.shifting.core.domain.LinkedIssue;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssueDetail;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteRepositoryIssueDetailStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant NOW = Instant.parse("2026-08-24T00:00:00Z");

    @Autowired
    private SqliteRepositoryIssueDetailStore store;

    @Autowired
    private EntityManager entities;

    @Test
    void storesIssueDetailsByRepositoryAndIssueNumber()
    {
        PrTimelineEvent event = new PrTimelineEvent(7L, "commented", "alice", NOW, "Hello", Optional.empty());
        IssueStatus todo = new IssueStatus("Todo", "planned");
        IssueStanding standing = new IssueStanding(todo, ImmutableList.of(todo, IssueStatus.DONE), Optional.of("1.8"),
                Optional.of(new LinkedIssue("owner/repo", 3, "Parent", "https://example.com/3", todo)), ImmutableList.of(),
                ImmutableList.of(new ClosingPullRequest("owner/repo", 12, "Fix", "https://example.com/12", "draft")));
        RepositoryIssueDetail first = new RepositoryIssueDetail(100, 42, ImmutableList.of(event), "Task", ImmutableList.of("Task", "Bug"), Optional.of(NOW), Optional.of(standing));
        RepositoryIssueDetail second = new RepositoryIssueDetail(200, 42, ImmutableList.of(), null, ImmutableList.of("Task"), Optional.of(NOW.plusSeconds(1)), Optional.empty());

        store.save(first);
        store.save(second);
        entities.flush();
        entities.clear();

        assertThat(store.find(100, 42)).contains(first);
        assertThat(store.find(200, 42)).contains(second);
        assertThat(store.find(100, 43)).isEmpty();

        RepositoryIssueDetail updated = new RepositoryIssueDetail(100, 42, ImmutableList.of(), null, ImmutableList.of("Bug"), Optional.empty(), Optional.empty());
        store.save(updated);
        entities.flush();
        entities.clear();
        assertThat(store.find(100, 42)).contains(updated);
        assertThat(store.find(200, 42)).contains(second);
        assertThat(entities.createQuery("SELECT count(d) FROM RepositoryIssueDetailEntity d", Long.class).getSingleResult()).isEqualTo(2);
    }
}
