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

import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.guide.GuideStore;
import io.github.shiftinglabs.shifting.core.guide.GuideStore.Entry;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.WorkspaceEntity;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestSqliteGuideStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final String KEY = "a".repeat(64);

    @Autowired
    private GuideStore guides;

    @Autowired
    private SqliteWorkspaceStore workspaces;

    @Autowired
    private EntityManager entities;

    @Test
    void preservesTheSavedLessonWhenAnOlderAnswerArrives()
    {
        workspace("first", 1);
        assertThat(guides.read("first", KEY)).isEmpty();
        Entry opening = guides.save("first", KEY, 0, "{\"title\":\"Start\"}");
        assertThat(opening.version()).isEqualTo(1);
        Entry updated = guides.save("first", KEY, opening.version(), "{\"note\":\"Compare A → B\"}");
        assertThat(updated.version()).isEqualTo(2);
        entities.clear();

        assertThatThrownBy(() -> guides.save("first", KEY, opening.version(), "{}")).isInstanceOf(ReviewConflictException.class);
        assertThatThrownBy(() -> guides.save("first", KEY, 0, "{}")).isInstanceOf(ReviewConflictException.class);
        assertThat(guides.read("first", KEY)).contains(updated);
        assertThat(guides.read("first", "b".repeat(64))).isEmpty();
    }

    @Test
    void scopesPrivateGuidesAndPurgesOnlyTheDeletedWorkspace()
    {
        workspace("first", 1);
        workspace("second", 2);
        Entry first = guides.save("first", KEY, 0, "{\"title\":\"First\"}");
        assertThat(guides.read("second", KEY)).isEmpty();
        Entry second = guides.save("second", KEY, 0, "{\"title\":\"Second\"}");
        workspaces.setWatched("first", false);
        assertThat(guides.read("first", KEY)).contains(first);

        workspaces.delete("first");
        assertThat(guides.read("first", KEY)).isEmpty();
        assertThat(guides.read("second", KEY)).contains(second);
        assertThatThrownBy(() -> guides.save("first", KEY, first.version(), "{}")).isInstanceOf(ReviewConflictException.class);
        assertThatThrownBy(() -> guides.save("first", KEY, 0, "{}")).isInstanceOf(ReviewConflictException.class);
    }

    private void workspace(String id, long remoteId)
    {
        RepoRef repo = RepoRef.of("owner", id);
        entities.persist(WorkspaceEntity.fromDomain(new Workspace(id, id, remoteId, repo, Optional.empty(), Optional.empty(), remoteId, repo, Workspace.Topology.DIRECT,
                "main", "https://github.com/" + repo.fullName() + ".git", Optional.empty(), Optional.empty(), "/tmp/workspaces/" + id, Optional.empty(), Optional.empty(),
                0, Instant.EPOCH, Instant.EPOCH, HostingServer.GITHUB_COM)));
    }
}
