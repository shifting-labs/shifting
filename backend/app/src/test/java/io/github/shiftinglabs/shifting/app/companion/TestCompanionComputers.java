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
package io.github.shiftinglabs.shifting.app.companion;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.companion.CompanionComputerContract.ComputerStatus;
import io.github.shiftinglabs.shifting.app.companion.CompanionComputerContract.Task;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestCompanionComputers
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final String MAC = "11111111-1111-4111-8111-111111111111";

    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final PullRequestTaskStore assignments = mock(PullRequestTaskStore.class);
    private final AtomicLong now = new AtomicLong(NOW.toEpochMilli());
    private final CompanionComputers computers = new CompanionComputers(workspaces, tasks, assignments, new Clock()
    {
        @Override
        public ZoneId getZone()
        {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone)
        {
            return this;
        }

        @Override
        public Instant instant()
        {
            return Instant.ofEpochMilli(now.get());
        }
    });

    @Test
    void aMacSaysWhichOfItsTasksOpenedAPullRequestAndInWhichRepository()
    {
        AgentTask opened = task(true, "Fix uploads");
        AgentTask review = task(false, "Review");
        AgentTask unopened = task(true, "Explore");
        when(workspaces.findAll()).thenReturn(ImmutableList.of(TestCompanionCatalogService.workspace("workspace", "Project")));
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(opened, review, unopened));
        when(assignments.findAssignedNumbers(eq("workspace"), anySet())).thenReturn(ImmutableMap.of(opened.id().toString(), 41));

        ComputerStatus status = computers.status();

        assertThat(status.repositories()).singleElement().satisfies(repository -> {
            assertThat(repository.workspaceId()).isEqualTo("workspace");
            assertThat(repository.repository()).isEqualTo("example/project");
        });
        assertThat(status.tasks()).containsExactly(new Task(opened.id().toString(), "workspace", "Fix uploads", "OPEN", 41));
    }

    @Test
    void aHostKeepsWhatEachMacSaidUntilItGoesQuiet()
    {
        computers.keep(MAC, new ComputerStatus(1, ImmutableList.of(new CompanionComputerContract.Repository("mac-workspace", "example/project", "GITHUB",
                "github.com")), ImmutableList.of(new Task("22222222-2222-4222-8222-222222222222", "mac-workspace", "Fix uploads", "OPEN", 41))));
        assertThat(computers.task("GitHub.com", "Example/Project", 41)).hasValueSatisfying(found -> assertThat(found.computerId()).isEqualTo(MAC));
        assertThat(computers.task("github.com", "example/project", 42)).isEmpty();
        assertThat(computers.task("gitlab.com", "example/project", 41)).isEmpty();
        now.addAndGet(CompanionComputers.KEPT.toMillis() + 1);
        assertThat(computers.task("github.com", "example/project", 41)).isEqualTo(Optional.empty());
        assertThatThrownBy(() -> computers.keep("mac", new ComputerStatus(1, ImmutableList.of(), ImmutableList.of()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Task("task", "workspace", "Title", "RUNNING", 1)).isInstanceOf(IllegalArgumentException.class);
    }

    private static AgentTask task(boolean interactive, String title)
    {
        return created(TaskId.random(), Optional.of("workspace"), interactive, title, AgentLaneId.CODEX_CLI, RepositoryIdentity.valueOf("example/project"),
                Path.of("/tmp/project"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    }
}
