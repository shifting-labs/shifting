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
package io.github.shiftinglabs.shifting.app.agent.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.AgentStatus;
import io.github.shiftinglabs.codej.Capabilities;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.codej.SessionRef;
import io.github.shiftinglabs.codej.Source;
import io.github.shiftinglabs.codej.TurnResult;
import io.github.shiftinglabs.codej.Usage;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentSetup;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskResources;
import io.github.shiftinglabs.shifting.agent.core.impl.FakeAgent;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.access.RepositoryAccess;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.settings.AntigravityAccount;
import io.github.shiftinglabs.shifting.app.service.settings.AntigravityAccounts;
import io.github.shiftinglabs.shifting.app.service.settings.ClaudeAccount;
import io.github.shiftinglabs.shifting.app.service.settings.ClaudeAccounts;
import io.github.shiftinglabs.shifting.app.service.settings.CodexAccount;
import io.github.shiftinglabs.shifting.app.service.settings.CodexAccounts;
import io.github.shiftinglabs.shifting.core.domain.ModelApiKey;
import io.github.shiftinglabs.shifting.core.store.ModelApiKeyStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestLaneAgents
{
    private static final AgentSetup MAVEN = new AgentSetup(ImmutableList.of("mvn *"), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), false);

    @TempDir
    private Path folder;

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final ClaudeAccounts claudeAccounts = new ClaudeAccounts(settings, mapper);
    private final CodexAccounts codexAccounts = new CodexAccounts(settings, mapper);
    private final AntigravityAccounts antigravityAccounts = new AntigravityAccounts(settings, mapper);
    private final ModelApiKeyStore keys = mock(ModelApiKeyStore.class);
    private final RepositoryAccess access = mock();
    private AgentProperties properties;
    private LaneAgents agents;

    @BeforeEach
    void properties()
    {
        // Missing CLIs: a check finds them missing at once, and nothing a test does runs a real one.
        properties = new AgentProperties(folder.resolve("runtime"), Duration.ZERO, "token", folder.resolve("no-codex").toString(), folder.resolve("codex-home"),
                folder.resolve("no-claude").toString(), folder.resolve("claude-home"));
    }

    @AfterEach
    void close()
    {
        agents.close();
    }

    @Test
    void aReadOnlyHelperChecksTheWorkspaceBeforeOpeningAProviderSession()
    {
        agents = agents(true, lane(AgentLaneId.CODEX_CLI));
        assertThatThrownBy(() -> agents.checkWorkspaceRead("workspace")).isInstanceOf(IllegalArgumentException.class).hasMessage(RepositoryAccess.DENIED);

        AgentTask task = created(TaskId.random(), Optional.of("workspace"), true, "Task", AgentLaneId.CODEX_CLI, RepositoryIdentity.valueOf("example/repo"),
                folder, AgentPermissionPolicy.AUTO, Instant.EPOCH);
        doThrow(new IllegalArgumentException(RepositoryAccess.DENIED)).when(access).checkTask(task, false);
        assertThatThrownBy(() -> agents.answerOnceInWorktree(task, "Read", ImmutableList.of(), Optional.empty(), "Describe it", Duration.ofMinutes(1), _ -> {}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(RepositoryAccess.DENIED);
    }

    @Test
    void aClaudeLaneHasAnAgentPerSetupAndACodexLaneOne()
    {
        agents = agents(true, lane(AgentLaneId.CODEX_CLI), lane(AgentLaneId.CLAUDE_CLI));
        Agent codex = agents.require(AgentLaneId.CODEX_CLI);
        assertThat(agents.require(AgentLaneId.CODEX_CLI, MAVEN)).isSameAs(codex);
        Agent claude = agents.require(AgentLaneId.CLAUDE_CLI);
        assertThat(agents.require(AgentLaneId.CLAUDE_CLI)).isSameAs(claude);
        assertThat(agents.require(AgentLaneId.CLAUDE_CLI, MAVEN)).isNotSameAs(claude);
        assertThat(codex.status().readiness()).isEqualTo(AgentStatus.Readiness.SIGN_IN_REQUIRED);
        assertThat(agents.label(AgentLaneId.CLAUDE_CLI)).isEqualTo("claude");
    }

    @Test
    void aLaneNoSettingConfiguresGetsNoAgent()
    {
        agents = agents(true);
        assertThatThrownBy(() -> agents.require(AgentLaneId.CODEX_CLI)).isInstanceOf(AgentUnavailableException.class).hasMessageContaining("not configured");
        assertThatThrownBy(() -> agents.label(new AgentLaneId("other"))).isInstanceOf(AgentUnavailableException.class);
    }

    @Test
    void anAccountLaneRechecksItsAccountOnEveryUse()
    {
        agents = agents(true);
        ClaudeAccount claude = claudeAccounts.add("Work", "work@example.com", Optional.empty());
        CodexAccount codex = codexAccounts.add("Personal", "me@example.com", Optional.empty());
        AntigravityAccount antigravity = antigravityAccounts.add("Side", Optional.empty());
        assertThat(agents.require(claude.laneId())).isSameAs(agents.require(claude.laneId()));
        assertThat(agents.require(codex.laneId())).isNotNull();
        assertThat(agents.require(antigravity.laneId())).isSameAs(agents.require(antigravity.laneId()));
        assertThat(agents.label(claude.laneId())).isEqualTo("Claude · Work");
        assertThat(agents.label(codex.laneId())).isEqualTo("Codex · Personal");
        assertThat(agents.label(antigravity.laneId())).isEqualTo("Antigravity · Side");

        claudeAccounts.remove(claude.id());
        assertThatThrownBy(() -> agents.require(claude.laneId())).isInstanceOf(AgentUnavailableException.class).hasMessageContaining("removed");
        assertThatThrownBy(() -> agents.label(claude.laneId())).isInstanceOf(AgentUnavailableException.class).hasMessageContaining("removed");
        antigravityAccounts.remove(antigravity.id());
        assertThatThrownBy(() -> agents.require(antigravity.laneId())).isInstanceOf(AgentUnavailableException.class).hasMessageContaining("removed");

        LaneAgents disabled = agents(false);
        try {
            assertThatThrownBy(() -> disabled.require(codex.laneId())).isInstanceOf(AgentUnavailableException.class).hasMessageContaining("Codex is disabled");
            AgentLaneId side = antigravityAccounts.add("Other", Optional.empty()).laneId();
            assertThatThrownBy(() -> disabled.require(side)).isInstanceOf(AgentUnavailableException.class).hasMessageContaining("Antigravity is disabled");
            assertThat(disabled.statuses()).isEmpty();
        }
        finally {
            disabled.close();
        }
    }

    @Test
    void aRepositoryAccountStaysInItsWorkspace()
    {
        agents = agents(true);
        ClaudeAccount claude = claudeAccounts.add("Work", "work@example.com", Optional.of("repository"));
        CodexAccount codex = codexAccounts.addGateway("Gateway", "https://llm.example.com/v1", Optional.of("repository"));
        agents.checkWorkspaceAccess(claude.laneId(), Optional.of("repository"));
        assertThatThrownBy(() -> agents.checkWorkspaceAccess(claude.laneId(), Optional.of("other"))).isInstanceOf(AgentUnavailableException.class);
        assertThatThrownBy(() -> agents.checkWorkspaceAccess(codex.laneId(), Optional.empty())).isInstanceOf(AgentUnavailableException.class);
        AntigravityAccount antigravity = antigravityAccounts.add("Side", Optional.of("repository"));
        agents.checkWorkspaceAccess(antigravity.laneId(), Optional.of("repository"));
        assertThatThrownBy(() -> agents.checkWorkspaceAccess(antigravity.laneId(), Optional.of("other"))).isInstanceOf(AgentUnavailableException.class);
    }

    @Test
    void aRemovedDeepSeekKeyNeverRebindsItsLane()
    {
        agents = agents(true);
        ModelApiKey key = new ModelApiKey("11111111-1111-4111-8111-111111111111", "personal", "DeepSeek", "masked", Instant.EPOCH);
        AgentLaneId lane = new AgentLaneId("deepseek-key-" + key.id());
        when(keys.findById(key.id())).thenReturn(Optional.of(key));
        assertThat(agents.require(lane)).isInstanceOf(DeepSeekAgent.class);
        assertThat(agents.label(lane)).isEqualTo("DeepSeek · personal");

        when(keys.findById(key.id())).thenReturn(Optional.empty());
        AgentProviderUnavailableException removed = catchThrowableOfType(() -> agents.require(lane), AgentProviderUnavailableException.class);
        assertThat(removed.status().laneId()).isEqualTo(lane);
        assertThat(removed.status().diagnostic()).contains("removed");
    }

    @Test
    void statusesListEveryLaneInOrderAndALaneThatCannotBeCheckedSaysSo()
    {
        ClaudeAccount claude = claudeAccounts.add("Work", "work@example.com", Optional.empty());
        CodexAccount codex = codexAccounts.add("Personal", "me@example.com", Optional.empty());
        ModelApiKey key = new ModelApiKey("11111111-1111-4111-8111-111111111111", "personal", "DeepSeek", "masked", Instant.EPOCH);
        when(keys.findAll()).thenReturn(ImmutableList.of(key, new ModelApiKey("22222222-2222-4222-8222-222222222222", "team", "OpenAI", "masked", Instant.EPOCH)));
        when(keys.findById(key.id())).thenReturn(Optional.of(key));
        AgentLaneId broken = new AgentLaneId("codex");
        agents = agents(true, new CliLane(broken, "Codex", _ -> {
            throw new IllegalStateException("raw provider output");
        }), lane(AgentLaneId.CLAUDE_CLI));

        List<AgentProviderStatus> statuses = agents.statuses();

        assertThat(statuses).extracting(AgentProviderStatus::laneId)
                .containsExactly(broken, AgentLaneId.CLAUDE_CLI, claude.laneId(), codex.laneId(), new AgentLaneId("deepseek-key-" + key.id()));
        assertThat(statuses.getFirst().readiness()).isEqualTo(AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE);
        assertThat(statuses.getFirst().diagnostic()).doesNotContain("raw provider output");
        // The account's own agent checked its CLI, which is missing here. Linux can miss the sandbox around it too, and says that first.
        assertThat(statuses.get(2).diagnostic()).containsAnyOf("no-claude", "/usr/bin/bwrap");
        assertThat(statuses.get(3).readiness()).isEqualTo(AgentProviderStatus.Readiness.CLI_MISSING);
    }

    @Test
    void checkingForLeftoverProcessesBuildsALaneAgentOnce()
    {
        // Building the first agent on the shared state folder is what stops an earlier run's processes.
        AtomicInteger built = new AtomicInteger();
        Path leftover = folder.resolve("worktree");
        agents = agents(true, new CliLane(AgentLaneId.CODEX_CLI, "Codex", _ -> {
            built.incrementAndGet();
            Agent agent = mock(Agent.class);
            when(agent.unconfirmedDirectories()).thenReturn(ImmutableSet.of(leftover));
            return agent;
        }));
        assertThat(agents.unconfirmedDirectories()).containsExactly(leftover);
        assertThat(agents.unconfirmedDirectories()).containsExactly(leftover);
        assertThat(built).hasValue(1);
    }

    @Test
    void processRecoveryOpensSdkStateBeforeBuildingTheManagedCodexLane()
    {
        properties = new AgentProperties(properties.runtimeRoot(), Duration.ZERO, "token", "", properties.codexHome(), properties.claudeExecutable(), properties.claudeHome());
        AtomicInteger built = new AtomicInteger();
        agents = agents(true, new CliLane(AgentLaneId.CODEX_CLI, "Codex", _ -> {
            built.incrementAndGet();
            return signedOut(AgentLaneId.CODEX_CLI);
        }));

        assertThat(agents.unconfirmedDirectories()).isEmpty();
        assertThat(properties.runtimeRoot().resolve("agent-sdk/processes")).isDirectory();
        assertThat(built).hasValue(0);

        assertThat(agents.statuses().getFirst().readiness()).isEqualTo(AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED);
        assertThat(built).hasValue(1);
    }

    @Test
    void aLaneStatusKeepsTheShapeSettingsShows()
    {
        agents = agents(true);
        Capabilities text = new Capabilities(true, false, ImmutableSet.of("text/plain"));
        AgentProviderStatus claude = LaneAgents.status(AgentLaneId.CLAUDE_CLI,
                new AgentStatus(AgentStatus.Readiness.READY, Optional.of("2.1.300"), "Signed in", Optional.empty(), text));
        assertThat(claude.readiness()).isEqualTo(AgentProviderStatus.Readiness.DEGRADED);
        assertThat(claude.capabilities()).isEqualTo(new AgentCapabilities(true, false, true, ImmutableSet.copyOf(AgentPermissionPolicy.values()), ImmutableSet.of("text/plain")));

        AgentProviderStatus failed = LaneAgents.status(AgentLaneId.CODEX_CLI,
                new AgentStatus(AgentStatus.Readiness.UNAVAILABLE, Optional.empty(), "HTTP 500: <html>gateway body</html>", Optional.empty(), text));
        assertThat(failed.readiness()).isEqualTo(AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE);
        assertThat(failed.diagnostic()).isEqualTo("Could not be checked. Try again.");

        AgentProviderStatus key = LaneAgents.status(new AgentLaneId("deepseek-key-1"),
                new AgentStatus(AgentStatus.Readiness.SIGN_IN_REQUIRED, Optional.of("0.164.0"), "DeepSeek key removed or unavailable", Optional.of("login"), text));
        assertThat(key.readiness()).isEqualTo(AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED);
        assertThat(key.capabilities().structuredPlans()).isFalse();
        assertThat(key.signInCommand()).contains("login");
    }

    @Test
    void capabilitiesComeFromTheLastStatusCheck()
    {
        FakeAgent codex = signedOut(AgentLaneId.CODEX_CLI);
        agents = agents(true, LaneFixtures.lane(AgentLaneId.CODEX_CLI, codex));
        assertThat(agents.capabilities(AgentLaneId.CODEX_CLI).steering()).isTrue();
        assertThat(agents.capabilities(AgentLaneId.CODEX_CLI).steering()).isTrue();
        assertThat(codex.statusChecks()).isEqualTo(1);
        assertThat(agents.status(AgentLaneId.CODEX_CLI).readiness()).isEqualTo(AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED);
        assertThat(codex.statusChecks()).isEqualTo(2);
    }

    @Test
    void aPassedCheckSparesARecentCheckButNotAStatusCheck()
    {
        FakeAgent claude = new FakeAgent("claude");
        agents = agents(true, LaneFixtures.lane(AgentLaneId.CLAUDE_CLI, claude));
        assertThat(agents.status(AgentLaneId.CLAUDE_CLI).available()).isTrue();
        assertThat(agents.recentStatus(AgentLaneId.CLAUDE_CLI).available()).isTrue();
        assertThat(claude.statusChecks()).isEqualTo(1);

        // A turn's check asks the CLI again, so a sign-out stops it.
        claude.status(AgentStatus.Readiness.SIGN_IN_REQUIRED, "Sign in to Claude");
        assertThat(agents.status(AgentLaneId.CLAUDE_CLI).readiness()).isEqualTo(AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED);
        assertThat(claude.statusChecks()).isEqualTo(2);
        // A failed check is never kept, so a sign-in applies to the next check.
        claude.status(AgentStatus.Readiness.READY, "Ready");
        assertThat(agents.recentStatus(AgentLaneId.CLAUDE_CLI).available()).isTrue();
        assertThat(claude.statusChecks()).isEqualTo(3);
    }

    @Test
    void anAnswerKeepsTheRootAgentsRunningTotalWhenItsTurnFails()
    {
        FakeAgent codex = new FakeAgent("codex");
        agents = agents(true, LaneFixtures.lane(AgentLaneId.CODEX_CLI, codex));
        codex.onStart(turn -> {
            turn.emit(new AgentEvent.UsageUpdate(Source.root(), new Usage(100, 40, 10, Optional.empty())));
            turn.emit(new AgentEvent.UsageUpdate(new Source(Optional.of("subagent"), Optional.empty(), Optional.empty()), new Usage(900, 0, 90, Optional.empty())));
            turn.emit(new AgentEvent.UsageUpdate(Source.root(), new Usage(250, 90, 30, Optional.empty())));
            turn.fail(TurnResult.Failure.TIME_LIMIT, "The model did not answer in time", false);
        });

        LaneAgents.Answer answer = agents.answer(AgentLaneId.CODEX_CLI, SessionOptions.in(folder).build(), Optional.empty(), "Read the change.", Duration.ofMinutes(1),
                _ -> {}, _ -> {});

        assertThat(answer.result()).isInstanceOf(TurnResult.Failed.class);
        assertThat(answer.usage()).isEqualTo(new Usage(250, 90, 30, Optional.empty()));
    }

    @Test
    void aOneTimeConversationGoesFromTheAgentsOwnFiles()
            throws InterruptedException
    {
        FakeAgent codex = new FakeAgent("codex");
        agents = agents(true, LaneFixtures.lane(AgentLaneId.CODEX_CLI, codex));
        AgentResourceService scratch = mock(AgentResourceService.class);
        when(scratch.allocate(any())).thenReturn(new TaskResources(folder, folder.resolve("events.jsonl"), folder.resolve("blobs")));
        LaneAgents helpers = LaneFixtures.lanes(properties, scratch, LaneFixtures.lane(AgentLaneId.CODEX_CLI, codex));
        try {
            codex.onStart(turn -> turn.complete("Read"));
            SessionRef read = helpers.answerInScratch(AgentLaneId.CODEX_CLI, "read", checkout -> SessionOptions.in(checkout).build(), "Read it.",
                    Duration.ofMinutes(1), _ -> {}).reference().orElseThrow();
            assertThat(codex.deleted().poll(10, TimeUnit.SECONDS)).isEqualTo(read);

            // One the agent never saved leaves nothing to delete.
            codex.saves(false);
            helpers.answerInScratch(AgentLaneId.CODEX_CLI, "unsaved", checkout -> SessionOptions.in(checkout).build(), "Read it.", Duration.ofMinutes(1), _ -> {});
            SessionRef last = new SessionRef("codex", "1:last");
            helpers.forget(AgentLaneId.CODEX_CLI, last);
            assertThat(codex.deleted().poll(10, TimeUnit.SECONDS)).isEqualTo(last);
        }
        finally {
            helpers.close();
        }
    }

    @Test
    void anAgentWithoutAWayToDeleteAConversationIsNotAsked()
            throws InterruptedException
    {
        FakeAgent antigravity = new FakeAgent("antigravity");
        FakeAgent codex = new FakeAgent("codex");
        agents = agents(true, LaneFixtures.lane(AgentLaneId.ANTIGRAVITY_CLI, antigravity), LaneFixtures.lane(AgentLaneId.CODEX_CLI, codex));
        agents.forget(AgentLaneId.ANTIGRAVITY_CLI, new SessionRef("antigravity", "1:a"));
        agents.forget(new AgentLaneId("removed"), new SessionRef("codex", "1:b"));
        // A lane that is gone fails alone; the next one still runs.
        agents.forget(AgentLaneId.CODEX_CLI, new SessionRef("codex", "1:c"));
        assertThat(codex.deleted().poll(10, TimeUnit.SECONDS)).isEqualTo(new SessionRef("codex", "1:c"));
        assertThat(antigravity.deleted()).isEmpty();
    }

    /** A lane that builds a new agent for each setup, as a Claude lane does. */
    private static CliLane lane(AgentLaneId lane)
    {
        return new CliLane(lane, lane.value(), _ -> signedOut(lane));
    }

    private static FakeAgent signedOut(AgentLaneId lane)
    {
        FakeAgent agent = new FakeAgent(lane.usesClaude() ? "claude" : "codex");
        agent.status(AgentStatus.Readiness.SIGN_IN_REQUIRED, "Sign in to " + lane);
        return agent;
    }

    private LaneAgents agents(boolean enabled, CliLane... lanes)
    {
        return new LaneAgents(ImmutableList.copyOf(lanes), claudeAccounts, codexAccounts, antigravityAccounts, keys, properties, mock(AgentResourceService.class),
                LaneFixtures.closedFiles(), access, mapper,
                enabled, enabled, enabled, "");
    }
}
