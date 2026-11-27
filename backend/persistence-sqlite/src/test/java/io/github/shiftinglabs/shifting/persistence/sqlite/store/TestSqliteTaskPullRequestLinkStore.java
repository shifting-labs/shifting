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

import io.github.shiftinglabs.shifting.core.domain.TaskPullRequestLink;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteTaskPullRequestLinkStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant NOW = Instant.parse("2026-11-15T00:00:00Z");

    @Autowired
    private SqliteTaskPullRequestLinkStore store;

    @Test
    void keepsEachTaskLinkOnceOldestFirstUntilRemoved()
    {
        TaskPullRequestLink first = new TaskPullRequestLink("task-1", "Owner/Repo", 42, NOW);
        TaskPullRequestLink second = new TaskPullRequestLink("task-1", "upstream/engine", 7, NOW.plusSeconds(60));
        store.add(second);
        store.add(first);
        store.add(new TaskPullRequestLink("task-1", "owner/repo", 42, NOW.plusSeconds(120)));
        store.add(new TaskPullRequestLink("task-2", "owner/repo", 42, NOW));

        assertThat(store.list("task-1")).containsExactly(first, second);
        assertThat(first.repo()).isEqualTo("owner/repo");

        store.remove("task-1", "OWNER/repo", 42);
        assertThat(store.list("task-1")).containsExactly(second);
        assertThat(store.list("task-2")).hasSize(1);
    }
}
