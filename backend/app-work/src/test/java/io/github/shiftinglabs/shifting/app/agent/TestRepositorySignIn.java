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
package io.github.shiftinglabs.shifting.app.agent;

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ActivityState;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.CommandActivity;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestRepositorySignIn
{
    private static final Instant NOW = Instant.parse("2026-12-21T09:00:00Z");

    @TempDir
    private Path checkout;
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final AgentTaskStartupProgress progress = new AgentTaskStartupProgress();
    private final List<CommandActivity> steps = new CopyOnWriteArrayList<>();

    @Test
    void signsInOnceThenAgainOnlyWhenTheSignInIsOld()
            throws Exception
    {
        RepositorySignIn signIn = signIn(NOW, Duration.ofSeconds(30));
        signIn.save("workspace", "echo run >> runs.txt; echo Open https://login.example/device", 12);

        signIn.beforeTurn(task(), () -> false, steps::add);
        signIn.beforeTurn(task(), () -> false, steps::add);

        assertThat(Files.readAllLines(checkout.resolve("runs.txt"))).hasSize(1);
        assertThat(steps).extracting(CommandActivity::state).containsExactly(ActivityState.STARTED, ActivityState.PROGRESS, ActivityState.COMPLETED);
        assertThat(steps.get(1).output()).contains("Open https://login.example/device\n");
        assertThat(steps.getLast().exitCode()).contains(0);
        assertThat(signIn.setting("workspace").orElseThrow().signedInAt()).contains(NOW);

        signIn(NOW.plus(Duration.ofHours(11)), Duration.ofSeconds(30)).beforeTurn(task(), () -> false, steps::add);
        assertThat(Files.readAllLines(checkout.resolve("runs.txt"))).hasSize(1);
        signIn(NOW.plus(Duration.ofHours(13)), Duration.ofSeconds(30)).beforeTurn(task(), () -> false, steps::add);
        assertThat(Files.readAllLines(checkout.resolve("runs.txt"))).hasSize(2);
    }

    @Test
    void failedSignInStopsTheTurnWithTheScriptsLastWordsAndRunsAgainNextTime()
            throws Exception
    {
        RepositorySignIn signIn = signIn(NOW, Duration.ofSeconds(30));
        signIn.save("workspace", "echo run >> runs.txt; echo 'token request refused'; exit 3", 12);

        assertThatThrownBy(() -> signIn.beforeTurn(task(), () -> false, steps::add))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("ended with status 3")
                .hasMessageContaining("token request refused");
        assertThat(steps.getLast().state()).isEqualTo(ActivityState.FAILED);
        assertThat(steps.getLast().exitCode()).contains(3);
        assertThat(signIn.setting("workspace").orElseThrow().signedInAt()).isEmpty();

        assertThatThrownBy(() -> signIn.beforeTurn(task(), () -> false, steps::add)).isInstanceOf(AgentConflictException.class);
        assertThat(Files.readAllLines(checkout.resolve("runs.txt"))).hasSize(2);
    }

    @Test
    void aSignInThatNeverFinishesOrIsStoppedEndsTheWait()
    {
        RepositorySignIn signIn = signIn(NOW, Duration.ofSeconds(1));
        signIn.save("workspace", "sleep 30", 12);

        long started = System.nanoTime();
        assertThatThrownBy(() -> signIn.beforeTurn(task(), () -> false, steps::add)).hasMessageContaining("did not finish");
        assertThatThrownBy(() -> signIn.beforeTurn(task(), () -> true, steps::add)).hasMessageContaining("was stopped");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(20));
    }

    @Test
    void turnsThatStartTogetherShareOneSignIn()
            throws Exception
    {
        RepositorySignIn signIn = signIn(NOW, Duration.ofSeconds(30));
        signIn.save("workspace", "echo run >> runs.txt; sleep 1", 12);

        CompletableFuture<?> first = CompletableFuture.runAsync(() -> signIn.beforeTurn(task(), () -> false, steps::add));
        CompletableFuture<?> second = CompletableFuture.runAsync(() -> signIn.beforeTurn(task(), () -> false, steps::add));
        CompletableFuture.allOf(first, second).get();

        assertThat(Files.readAllLines(checkout.resolve("runs.txt"))).hasSize(1);
    }

    @Test
    void firstMessageShowsTheSignInStepWhileItWaits()
    {
        RepositorySignIn signIn = signIn(NOW, Duration.ofSeconds(30));
        signIn.save("workspace", "true", 12);
        AgentTask task = task();
        progress.record(task.id(), AgentTaskStartupProgress.Phase.SESSION);
        List<Optional<AgentTaskStartupProgress.Phase>> seen = new CopyOnWriteArrayList<>();

        signIn.beforeTurn(task, () -> false, step -> seen.add(progress.current(task.id())));

        assertThat(seen.getFirst()).contains(AgentTaskStartupProgress.Phase.SIGN_IN);
        assertThat(progress.current(task.id())).contains(AgentTaskStartupProgress.Phase.SESSION);
    }

    @Test
    void aNewCommandSignsInAgainAndABlankOneTurnsItOff()
    {
        RepositorySignIn signIn = signIn(NOW, Duration.ofSeconds(30));
        signIn.save("workspace", "true", 12);
        signIn.runNow("workspace");
        signIn.save("workspace", "true", 24);
        assertThat(signIn.setting("workspace").orElseThrow().signedInAt()).contains(NOW);

        signIn.save("workspace", "exit 0", 24);
        assertThat(signIn.setting("workspace").orElseThrow().signedInAt()).isEmpty();

        signIn.save("workspace", " ", 24);
        assertThat(signIn.setting("workspace")).isEmpty();
        signIn.beforeTurn(task(), () -> false, steps::add);
        assertThat(steps).isEmpty();
        assertThatThrownBy(() -> signIn.save("workspace", "true", 0)).isInstanceOf(IllegalArgumentException.class);
    }

    private RepositorySignIn signIn(Instant now, Duration timeLimit)
    {
        RepoRef repository = new RepoRef("owner", "repo");
        Workspace workspace = new Workspace("workspace", "Repository", 1, repository, Optional.empty(), Optional.empty(), 1, repository,
                Workspace.Topology.DIRECT, "main", "https://github.com/owner/repo.git", Optional.empty(), Optional.empty(),
                checkout.toString(), Optional.empty(), Optional.empty(), 0, NOW, NOW, HostingServer.GITHUB_COM);
        WorkspaceStore workspaces = mock(WorkspaceStore.class);
        when(workspaces.findById("workspace")).thenReturn(Optional.of(workspace));
        return new RepositorySignIn(settings, workspaces, progress, () -> ImmutableMap.of("PATH", "/usr/bin:/bin", "SHELL", "/bin/sh"),
                Clock.fixed(now, ZoneOffset.UTC), timeLimit);
    }

    private static AgentTask task()
    {
        return created(TaskId.random(), Optional.of("workspace"), true, "Build the importer", new AgentLaneId("codex"),
                new RepositoryIdentity("owner", "repo"), Path.of("/tmp/sign-in-worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    }
}
