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
package io.github.shiftinglabs.shifting.app.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.context.ContextBaseline;
import io.github.shiftinglabs.shifting.app.context.ContextBuild;
import io.github.shiftinglabs.shifting.app.context.ContextBuildRequest;
import io.github.shiftinglabs.shifting.app.context.ContextBuildService;
import io.github.shiftinglabs.shifting.app.context.ContextBuildView;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalLong;

import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.NOW;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.rule;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestMemoryGuides
{
    private static final String WORKSPACE = "workspace";
    private static final RepoRef REPOSITORY = RepoRef.of("owner", "repository");
    private static final ContextBuildView VIEW = new ContextBuildView(3, true, Optional.empty());
    private final GitCommandRunner git = new GitCommandRunner();
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new Jdk8Module()).registerModule(new JavaTimeModule());
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final InMemoryMemoryStore store = new InMemoryMemoryStore();
    private final MemoryService memories = new MemoryService(store, new InMemoryAppSettingsStore(), mapper, clock);
    private final WorkspaceStore workspaceStore = mock(WorkspaceStore.class);
    private final WorkspaceRepositoryService workspaces = mock(WorkspaceRepositoryService.class);
    private final ContextBuildService builds = mock(ContextBuildService.class);
    private final MemoryLearning learning = mock(MemoryLearning.class);
    private final MemoryGuides guides = new MemoryGuides(workspaceStore, workspaces, builds, memories, learning, git, new InMemoryAppSettingsStore(), mapper, clock);

    @TempDir
    private Path repository;

    @BeforeEach
    void setUp()
    {
        git.run(repository, "init", "-q");
        when(workspaces.requireReadyRepository(WORKSPACE)).thenReturn(new WorkspaceRepositoryContext(WORKSPACE, repository, 1, REPOSITORY, OptionalLong.empty(), REPOSITORY,
                "origin", "origin", "main", ImmutableList.of()));
        when(builds.guides(eq(WORKSPACE), any(), any(), any())).thenReturn(VIEW);
        when(builds.get(WORKSPACE)).thenReturn(VIEW);
        when(learning.underCap()).thenReturn(true);
    }

    @Test
    void ranksAgentInstructionsThenContributorDocsThenRootConfig()
    {
        assertThat(MemoryGuides.rank("AGENTS.md")).hasValue(0);
        assertThat(MemoryGuides.rank("plugin/storage/CLAUDE.md")).hasValue(0);
        assertThat(MemoryGuides.rank(".github/copilot-instructions.md")).hasValue(0);
        assertThat(MemoryGuides.rank(".github/instructions/python.instructions.md")).hasValue(0);
        assertThat(MemoryGuides.rank(".cursor/rules/tests.mdc")).hasValue(0);
        assertThat(MemoryGuides.rank("CONTRIBUTING.md")).hasValue(1);
        assertThat(MemoryGuides.rank(".github/DEVELOPMENT.md")).hasValue(1);
        assertThat(MemoryGuides.rank("doc/developers/contributing.rst")).hasValue(1);
        assertThat(MemoryGuides.rank("doc/source/development/testing.rst")).hasValue(1);
        assertThat(MemoryGuides.rank("pyproject.toml")).hasValue(2);
        assertThat(MemoryGuides.rank(".pre-commit-config.yaml")).hasValue(2);
        assertThat(MemoryGuides.rank("README.md")).isEmpty();
        assertThat(MemoryGuides.rank("src/CONTRIBUTING.md")).isEmpty();
        assertThat(MemoryGuides.rank("plugin/pyproject.toml")).isEmpty();
        assertThat(MemoryGuides.rank("docs/src/main/sphinx/develop/connectors.md")).isEmpty();
        assertThat(MemoryGuides.rank("docs/guide with space/CONTRIBUTING.md")).isEmpty();
    }

    @Test
    void readsOnlyGuidesThatAreNewOrChangedAndReplacesWhatEarlierReadsSavedFromThem()
            throws IOException
    {
        write("README.md", "Welcome.\n");
        write("CONTRIBUTING.md", "Add a changelog fragment.\n");
        write("AGENTS.md", "Run pytest -q.\n");
        String first = commit();
        MemoryGuides.Read read = guides.start(WORKSPACE, new ContextBuildRequest("key", 3));
        assertThat(read).isEqualTo(new MemoryGuides.Read(true, 2, 0, VIEW));
        ContextBuild.Guides work = started(first);
        assertThat(work.files()).extracting(ContextBuild.GuideFile::path).containsExactly("AGENTS.md", "CONTRIBUTING.md");
        assertThat(guides.state(WORKSPACE).last()).hasValueSatisfying(last -> assertThat(last.outcome()).isEqualTo(MemoryGuides.LastRead.Outcome.RUNNING));
        store.save(guide("m1", "CONTRIBUTING.md", first));
        store.save(guide("m2", "AGENTS.md", first));
        guides.finish(build(first, work, "m1", "m2"), true);
        assertThat(guides.state(WORKSPACE).read()).containsOnlyKeys("AGENTS.md", "CONTRIBUTING.md");

        assertThat(guides.start(WORKSPACE, new ContextBuildRequest("again", 4)).started()).isFalse();
        assertThat(guides.state(WORKSPACE).last()).hasValueSatisfying(last -> assertThat(last.outcome()).isEqualTo(MemoryGuides.LastRead.Outcome.NOTHING));

        write("CONTRIBUTING.md", "Add a changelog fragment under changes/.\n");
        String second = commit();
        store.save(guide("m3", "CONTRIBUTING.md", first).edited("Changelog fragments", "Mine now.", NOW));
        assertThat(guides.unread(WORKSPACE, repository, second)).containsExactly("CONTRIBUTING.md");
        guides.start(WORKSPACE, new ContextBuildRequest("changed", 5));
        ContextBuild.Guides changed = started(second);
        assertThat(changed.files()).extracting(ContextBuild.GuideFile::path).containsExactly("CONTRIBUTING.md");
        store.save(guide("m4", "CONTRIBUTING.md", second));
        guides.finish(build(second, changed, "m4"), true);

        assertThat(memories.list(WORKSPACE)).extracting(Memory::id).containsExactlyInAnyOrder("m2", "m3", "m4");
        assertThat(guides.state(WORKSPACE).last()).hasValueSatisfying(last -> {
            assertThat(last.saved()).containsExactly("m4");
            assertThat(last.removed()).isEqualTo(1);
        });
    }

    @Test
    void aFailedReadKeepsWhatWasThereAndAGoneGuideTakesItsMemories()
            throws IOException
    {
        write("CONTRIBUTING.md", "Add a changelog fragment.\n");
        write("tox.ini", "[tox]\n");
        String first = commit();
        guides.start(WORKSPACE, new ContextBuildRequest("key", 3));
        ContextBuild.Guides work = started(first);
        store.save(guide("m1", "CONTRIBUTING.md", first));
        store.save(guide("m2", "tox.ini", first));
        guides.finish(build(first, work, "m1", "m2"), true);

        write("CONTRIBUTING.md", "Add a changelog fragment under changes/.\n");
        Files.delete(repository.resolve("tox.ini"));
        String second = commit();
        MemoryGuides.Read read = guides.start(WORKSPACE, new ContextBuildRequest("next", 4));
        assertThat(read.removed()).isEqualTo(1);
        guides.finish(build(second, started(second), "m3"), false);

        assertThat(memories.list(WORKSPACE)).extracting(Memory::id).containsExactly("m1");
        assertThat(guides.state(WORKSPACE).read()).containsOnlyKeys("CONTRIBUTING.md");
        assertThat(guides.unread(WORKSPACE, repository, second)).containsExactly("CONTRIBUTING.md");
        assertThat(guides.state(WORKSPACE).last()).hasValueSatisfying(last -> assertThat(last.outcome()).isEqualTo(MemoryGuides.LastRead.Outcome.FAILED));
    }

    @Test
    void readsTheGuidesOfANewWorkspaceOnceOnItsOwnWhileAgentsUseMemory()
            throws IOException
    {
        write("CONTRIBUTING.md", "Add a changelog fragment.\n");
        commit();
        when(workspaceStore.findAll()).thenReturn(ImmutableList.of(workspace("old", NOW.minus(Duration.ofDays(8)), true), workspace("unsynced", NOW, false)));
        guides.readNewWorkspaces();
        verify(builds, never()).guides(any(), any(), any(), any());

        when(workspaceStore.findAll()).thenReturn(ImmutableList.of(workspace(WORKSPACE, NOW.minus(Duration.ofDays(1)), true)));
        memories.saveSwitches(WORKSPACE, new MemorySwitches(false, false));
        guides.readNewWorkspaces();
        verify(builds, never()).guides(any(), any(), any(), any());

        memories.saveSwitches(WORKSPACE, new MemorySwitches(true, false));
        when(learning.underCap()).thenReturn(false);
        guides.readNewWorkspaces();
        verify(builds, never()).guides(any(), any(), any(), any());

        when(learning.underCap()).thenReturn(true);
        guides.readNewWorkspaces();
        verify(builds).guides(eq(WORKSPACE), any(), any(), any());
        verify(learning).count(WORKSPACE, VIEW);
        guides.readNewWorkspaces();
        verify(builds).guides(eq(WORKSPACE), any(), any(), any());
    }

    @Test
    void knowsTheGuideFileOfOnlyTheMemoriesAGuidesReadSaved()
    {
        assertThat(MemoryGuides.guidePath(guide("m1", "doc/developers/contributing.rst", "a".repeat(40)), "owner/repository")).hasValue("doc/developers/contributing.rst");
        assertThat(MemoryGuides.guidePath(guide("m1", "CONTRIBUTING.md", "a".repeat(40)), "other/repository")).isEmpty();
        assertThat(MemoryGuides.guidePath(rule("m2", WORKSPACE, "A learned rule", ImmutableList.of(), 12), "owner/repository")).isEmpty();
    }

    private ContextBuild.Guides started(String head)
    {
        ArgumentCaptor<ContextBuild.Guides> work = ArgumentCaptor.forClass(ContextBuild.Guides.class);
        verify(builds, atLeastOnce()).guides(eq(WORKSPACE), any(), eq(head), work.capture());
        return work.getValue();
    }

    private static ContextBuild build(String head, ContextBuild.Guides work, String... saved)
    {
        ImmutableMap.Builder<String, String> attempts = ImmutableMap.builder();
        for (String id : saved) {
            attempts.put(MemoryHarvestTools.GUIDE_SAVED + id, "1");
        }
        return new ContextBuild(4, "key", "sha256:" + "0".repeat(64), WORKSPACE, "11111111-1111-4111-8111-111111111111", new RepositoryIdentity("owner", "repository"), 1,
                REPOSITORY, head, "shifting/guides", "claude", AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW,
                new ContextBuild.Capture(attempts.build(), ImmutableList.of(), ImmutableList.of()), work);
    }

    private static Memory guide(String id, String path, String commit)
    {
        MemorySource source = MemorySource.page(MemoryGuides.address("owner/repository", commit, path), "Add a changelog fragment.", NOW, Optional.of("Changelog"));
        return new Memory(id, WORKSPACE, Memory.Kind.SPEC, "Changelog fragments", "Add one.", ImmutableList.of(), ImmutableList.of(source),
                new Memory.Origin(false, MemoryGuides.ORIGIN, Optional.of("task")), 1, Optional.empty(), 0, 0, ImmutableList.of(), NOW, NOW);
    }

    private Workspace workspace(String id, Instant createdAt, boolean synced)
    {
        return new Workspace(id, id, 1, REPOSITORY, Optional.empty(), Optional.empty(), 1, REPOSITORY, Workspace.Topology.DIRECT, "main", "https://github.com/owner/repository.git",
                Optional.empty(), Optional.empty(), repository.toString(), synced ? Optional.of(createdAt) : Optional.empty(), Optional.empty(), 0, createdAt, createdAt,
                HostingServer.GITHUB_COM);
    }

    private String commit()
    {
        git.run(repository, "add", "-A");
        assertThat(git.run(repository, ImmutableList.of("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-q", "-m", "Change")).successful()).isTrue();
        String head = git.run(repository, "rev-parse", "HEAD").output().strip();
        when(builds.baseline(WORKSPACE)).thenReturn(Optional.of(new ContextBaseline("main", head)));
        return head;
    }

    private void write(String path, String content)
            throws IOException
    {
        Path file = repository.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
