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
package io.github.shiftinglabs.shifting.app.ci.e2e;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentMetricsService;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.app.ShiftingApplication;
import io.github.shiftinglabs.shifting.app.agent.runtime.CliLane;
import io.github.shiftinglabs.shifting.app.ci.CiAutofixService;
import io.github.shiftinglabs.shifting.app.ci.CiGitService;
import io.github.shiftinglabs.shifting.app.ci.CiMemoryService;
import io.github.shiftinglabs.shifting.app.ci.CiPushResult;
import io.github.shiftinglabs.shifting.app.ci.PushCiHeadCommand;
import io.github.shiftinglabs.shifting.app.ci.RoutedGitCommandRunner;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubAccountClient;
import io.github.shiftinglabs.shifting.app.scheduler.WorkflowMonitorJob;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.github.GhCliService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnectionService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.app.web.agent.AgentRequestFilter;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceCodeSyncResult;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceProvisioningService;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.domain.UserProfile;
import io.github.shiftinglabs.shifting.core.hosting.HostingIntegration;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.HostingCredentialStore;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.HostingRepositoryJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.PullRequestJpaRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.WebApplicationContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Execution(ExecutionMode.SAME_THREAD)
class TestCiAutofixRestartEndToEnd
{
    @TempDir
    private Path temporaryDirectory;

    @Test
    void reconcilesAPushWhoseResponseWasLost()
            throws Exception
    {
        Path database = temporaryDirectory.resolve("restart.db");
        Path runtimeRoot = temporaryDirectory.resolve("runtime");
        Scripts scripts;
        CiAutofixE2eHarness.Fixture fixture;
        CiAutofixRunId runId;
        TaskId taskId;
        String turnId;
        String pushedSha;
        Path rawLog;
        String agentNote;
        String memoryBeforeRestart;
        List<Long> eventSequences;
        AgentMetrics metricsBeforeRestart;
        int branchWrites;

        try (ConfigurableApplicationContext first = openContext(
                database,
                runtimeRoot,
                "create",
                Optional.empty(),
                true)) {
            scripts = new Scripts(first.getBean(ScriptedPullRequestCi.class), first.getBean(ScriptedAgent.class));
            CiAutofixE2eHarness harness = harness(first, scripts);
            fixture = harness.createFixture("restart");
            E2eGitRepository repository = fixture.repository();
            harness.scriptPrimaryJourney(fixture);
            scripts.agent().enqueueCompleted(
                    repository.pullRequest(),
                    "Root cause: compilation missed a generated value. The fixup is ready.",
                    worktree -> repository.createPositionedFixup(worktree, "restart-fix.txt", "fixed\n"),
                    "restart-local-check",
                    Optional.of("compile"),
                    Optional.of("restart-fix.txt"));
            branchWrites = repository.headRefUpdates();

            CiAutofixE2eHarness.StartResult started = harness.start(fixture, "restart-start");
            runId = started.runId();
            CiAutofixRun uncertain = driveUntilRemoteContainsJournal(first, repository, runId, 8);
            taskId = TaskId.valueOf(uncertain.agentTaskId().orElseThrow());
            turnId = uncertain.attempts().getFirst().agentTurnId().orElseThrow();
            pushedSha = uncertain.pushJournal().orElseThrow().localHeadSha();
            Path runtimeDirectory = first.getBean(AgentResourceService.class).require(taskId).runtimeDirectory();
            rawLog = runtimeDirectory
                    .resolve(uncertain.attempts().getFirst().failures().getFirst().log().orElseThrow().path());
            agentNote = uncertain.attempts().getFirst().untrustedAgentNote().orElseThrow();
            memoryBeforeRestart = first.getBean(CiMemoryService.class).read(taskId, Optional.empty());
            eventSequences = first.getBean(AgentEventService.class).readAfter(taskId, 0, 100).stream()
                    .map(event -> event.sequence())
                    .collect(toImmutableList());
            metricsBeforeRestart = first.getBean(AgentMetricsService.class).taskTotals(taskId);

            verify(first.getBean("lostPushCiGitService", CiGitService.class)).push(any());
            assertThat(uncertain.pushJournal()).isPresent();
            assertThat(uncertain.attempts().getFirst().pushedSha()).isEmpty();
            assertThat(repository.remoteHead()).isEqualTo(pushedSha);
            assertThat(repository.headRefUpdates()).isEqualTo(branchWrites + 1);
            assertThat(first.getBean(PrDetailStore.class).find(fixture.prId()).orElseThrow().timeline()).isEmpty();
            assertThat(Files.readString(rawLog)).startsWith("Raw log: read_ci_raw_log(").endsWith(CiAutofixE2eHarness.RAW_COMPILE_LOG);
            assertThat(memoryBeforeRestart).contains("Backend compile", "restart-fix.txt");
            assertThat(eventSequences).isNotEmpty();
            assertThat(metricsBeforeRestart.inputTokens()).isPositive();
            assertThat(metricsBeforeRestart.outputTokens()).isPositive();
            assertThat(scripts.agent().turns()).hasSize(1);

            harness.scriptGreenCi(fixture, pushedSha);
        }

        try (ConfigurableApplicationContext second = openContext(
                database,
                runtimeRoot,
                "none",
                Optional.of(scripts),
                false)) {
            CiAutofixService service = second.getBean(CiAutofixService.class);
            WorkflowMonitorJob monitor = second.getBean(WorkflowMonitorJob.class);
            CiAutofixRun finished = driveUntilFinished(service, monitor, runId, 10);
            PrDetailStore details = second.getBean(PrDetailStore.class);
            AgentTaskService tasks = second.getBean(AgentTaskService.class);
            AgentEventService events = second.getBean(AgentEventService.class);
            AgentMetricsService metrics = second.getBean(AgentMetricsService.class);
            CiMemoryService memory = second.getBean(CiMemoryService.class);

            assertThat(finished.finishReason()).contains(CiAutofixRun.FinishReason.GREEN);
            assertThat(finished.pushJournal()).isEmpty();
            assertThat(finished.attempts()).singleElement().satisfies(attempt -> {
                assertThat(attempt.agentTurnId()).contains(turnId);
                assertThat(attempt.pushedSha()).contains(pushedSha);
                assertThat(attempt.timelineEventKey()).isPresent();
                assertThat(attempt.untrustedAgentNote()).contains(agentNote);
            });
            assertThat(finished.finalFixupCheck()).hasValueSatisfying(check -> {
                assertThat(check.headSha()).isEqualTo(pushedSha);
                assertThat(check.result()).isEqualTo(CiAutofixRun.CheckResult.VALID);
            });
            assertThat(tasks.get(taskId).state()).isEqualTo(TaskState.COMPLETED);
            assertThat(tasks.get(taskId).summary()).hasValueSatisfying(summary -> {
                assertThat(summary.finalResponse()).isEqualTo(agentNote);
                assertThat(summary.metrics()).isEqualTo(metricsBeforeRestart);
            });
            assertThat(scripts.agent().turns()).hasSize(1);
            assertThat(fixture.repository().remoteHead()).isEqualTo(pushedSha);
            assertThat(fixture.repository().headRefUpdates()).isEqualTo(branchWrites + 1);
            assertThat(fixture.repository().commitSubjects()).containsExactly("First change", "Target change", "fixup! Target change", "Last change");
            assertThat(Files.readString(rawLog)).startsWith("Raw log: read_ci_raw_log(").endsWith(CiAutofixE2eHarness.RAW_COMPILE_LOG);
            List<Long> recoveredEventSequences = events.readAfter(taskId, 0, 100).stream()
                    .map(event -> event.sequence())
                    .collect(toImmutableList());
            assertThat(recoveredEventSequences).startsWith(eventSequences.toArray(Long[]::new));
            assertThat(recoveredEventSequences).hasSize(eventSequences.size() + 1);
            assertThat(recoveredEventSequences.getLast()).isEqualTo(eventSequences.getLast() + 1);
            assertThat(metrics.taskTotals(taskId)).isEqualTo(metricsBeforeRestart);
            assertThat(memory.read(taskId, Optional.of("compile"))).contains("Backend compile", "restart-fix.txt", agentNote);

            List<String> timelineKeys = details.find(fixture.prId()).orElseThrow().timeline().stream()
                    .map(event -> event.localEventKey().orElseThrow())
                    .collect(toImmutableList());
            assertThat(timelineKeys).containsExactly(finished.attempts().getFirst().timelineEventKey().orElseThrow());
            var checkedAt = finished.finalFixupCheck().orElseThrow().checkedAt();
            monitor.monitorCiAutofix();
            monitor.monitorCiAutofix();
            CiAutofixRun unchanged = service.get(runId);

            assertThat(unchanged.finalFixupCheck().orElseThrow().checkedAt()).isEqualTo(checkedAt);
            assertThat(details.find(fixture.prId()).orElseThrow().timeline()).hasSize(1);
            assertThat(fixture.repository().headRefUpdates()).isEqualTo(branchWrites + 1);
            assertThat(scripts.agent().turns()).hasSize(1);
        }
    }

    private ConfigurableApplicationContext openContext(Path database, Path runtimeRoot, String ddlMode, Optional<Scripts> scripts, boolean losePushResult)
    {
        SpringApplication application = new SpringApplicationBuilder(ShiftingApplication.class)
                .web(WebApplicationType.SERVLET)
                .initializers(new RestartInitializer(scripts, losePushResult))
                .build();
        application.setRegisterShutdownHook(false);
        return application.run(
                "--server.address=127.0.0.1",
                "--server.port=0",
                "--spring.datasource.url=jdbc:sqlite:" + database + "?foreign_keys=ON",
                "--spring.jpa.hibernate.ddl-auto=" + ddlMode,
                "--bytequay.agent.runtime-root=" + runtimeRoot,
                "--bytequay.workspace.root=" + runtimeRoot.resolveSibling("workspaces"),
                "--bytequay.agent.codex-enabled=false",
                "--bytequay.agent.claude-enabled=false",
                "--bytequay.agent.desktop-session-token=" + CiAutofixE2eHarness.SESSION,
                "--bytequay.scheduling.enabled=false",
                "--logging.file.name=" + temporaryDirectory.resolve("backend.log"),
                "--logging.level.io.github.shiftinglabs.shifting.app.ci.CiAutofixService=OFF",
                "--spring.main.banner-mode=off");
    }

    private static CiAutofixE2eHarness harness(ConfigurableApplicationContext context, Scripts scripts)
    {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                .addFilters(context.getBean(AgentRequestFilter.class))
                .build();
        return new CiAutofixE2eHarness(
                mvc,
                context.getBean(ObjectMapper.class),
                context.getBean(CiAutofixService.class),
                context.getBean(WorkflowMonitorJob.class),
                scripts.ci(),
                scripts.agent(),
                context.getBean(AgentTaskService.class),
                context.getBean(AgentTurnService.class),
                context.getBean(AgentEventService.class),
                context.getBean(AgentResourceService.class),
                context.getBean(PullRequestJpaRepository.class),
                context.getBean(HostingIdentityStore.class),
                context.getBean(HostingCredentialStore.class),
                context.getBean(HostingRepositoryJpaRepository.class),
                context.getBean(PrDetailStore.class),
                context.getBean(WorkspaceStore.class),
                context.getBean(WorkspacePaths.class),
                context.getBean(Clock.class));
    }

    private static CiAutofixRun driveUntilRemoteContainsJournal(ConfigurableApplicationContext context, E2eGitRepository repository, CiAutofixRunId runId, int maximumTicks)
    {
        CiAutofixService service = context.getBean(CiAutofixService.class);
        WorkflowMonitorJob monitor = context.getBean(WorkflowMonitorJob.class);
        CiAutofixRun run = service.get(runId);
        for (int tick = 0; tick < maximumTicks; tick++) {
            if (run.pushJournal().isPresent()
                    && repository.remoteHead().equals(run.pushJournal().orElseThrow().localHeadSha())) {
                return run;
            }
            monitor.monitorCiAutofix();
            run = service.get(runId);
        }
        throw new AssertionError("Push did not reach the remote with its journal retained: " + run);
    }

    private static CiAutofixRun driveUntilFinished(CiAutofixService service, WorkflowMonitorJob monitor, CiAutofixRunId runId, int maximumTicks)
    {
        CiAutofixRun run = service.get(runId);
        for (int tick = 0; tick < maximumTicks && run.status() != CiAutofixRun.Status.FINISHED; tick++) {
            monitor.monitorCiAutofix();
            run = service.get(runId);
        }
        assertThat(run.status()).isEqualTo(CiAutofixRun.Status.FINISHED);
        return run;
    }

    private record Scripts(ScriptedPullRequestCi ci, ScriptedAgent agent) {}

    private record RestartInitializer(Optional<Scripts> scripts, boolean losePushResult)
            implements ApplicationContextInitializer<GenericApplicationContext>
    {
        @Override
        public void initialize(GenericApplicationContext context)
        {
            context.registerBean("restartGitCommandRunner", GitCommandRunner.class, RoutedGitCommandRunner::new, bean -> bean.setPrimary(true));
            context.registerBean(ScriptedPullRequestCi.class, () -> scripts.map(Scripts::ci).orElseGet(ScriptedPullRequestCi::new));
            context.registerBean(
                    "restartHostingIntegrations",
                    HostingIntegrations.class,
                    () -> ScriptedPullRequestCi.integrations(context.getBeanProvider(HostingIntegration.class), context.getBean(HostingIdentityStore.class),
                            context.getBean(ScriptedPullRequestCi.class)),
                    bean -> bean.setPrimary(true));
            context.registerBean(
                    "restartWorkspaceHostingService",
                    WorkspaceHostingService.class,
                    () -> {
                        WorkspaceHostingService hosting = spy(context.getBean("workspaceHostingService", WorkspaceHostingService.class));
                        doAnswer(invocation -> CiAutofixE2eHarness.route(context.getBean(WorkspaceStore.class), context.getBean(HostingIdentityStore.class),
                                invocation.getArgument(0))).when(hosting).captureRead(anyString());
                        doAnswer(invocation -> CiAutofixE2eHarness.route(context.getBean(WorkspaceStore.class), context.getBean(HostingIdentityStore.class),
                                invocation.getArgument(0))).when(hosting).storedRead(anyString());
                        return hosting;
                    },
                    bean -> bean.setPrimary(true));
            context.registerBean(
                    ScriptedAgent.class,
                    () -> scripts.map(Scripts::agent)
                            .orElseGet(ScriptedAgent::new));
            context.registerBean(
                    "scriptedLane",
                    CliLane.class,
                    () -> context.getBean(ScriptedAgent.class).lane());
            context.registerBean(
                    "restartCredentialService",
                    CredentialService.class,
                    () -> new CredentialService(
                            context.getBean(AppSettingsStore.class),
                            context.getBean(GhCliService.class),
                            context.getBean(GitHubAccountClient.class),
                            context.getBean(HostingConnectionService.class),
                            context.getBean(WorkspaceStore.class))
                    {
                        @Override
                        public String resolveGitHubToken()
                        {
                            return "test-token";
                        }
                    },
                    bean -> bean.setPrimary(true));
            context.registerBean(
                    "restartGitHubAccountClient",
                    GitHubAccountClient.class,
                    () -> new GitHubAccountClient(
                            context.getBean("gitHubRestClient", RestClient.class),
                            context.getBean("gitHubGraphQLRestClient", RestClient.class))
                    {
                        @Override
                        public UserProfile fetchUserProfile(String pat)
                        {
                            return new UserProfile("author", "Author", "", "", 0, 0, 0, "", "", "", "");
                        }
                    },
                    bean -> bean.setPrimary(true));
            context.registerBean(
                    "restartWorkspaceProvisioningService",
                    WorkspaceProvisioningService.class,
                    () -> {
                        WorkspaceProvisioningService provisioning = mock(WorkspaceProvisioningService.class);
                        when(provisioning.synchronizeCode(anyString())).thenReturn(WorkspaceCodeSyncResult.success(ImmutableSet.of()));
                        return provisioning;
                    },
                    bean -> bean.setPrimary(true));
            if (losePushResult) {
                context.registerBean("lostPushCiGitService", CiGitService.class, () -> {
                    CiGitService git = spy(context.getBean("ciGitService", CiGitService.class));
                    AtomicInteger pushCalls = new AtomicInteger();
                    doAnswer(invocation -> {
                        int calls = pushCalls.incrementAndGet();
                        PushCiHeadCommand command = invocation.getArgument(0);
                        CiPushResult result = (CiPushResult) invocation.callRealMethod();
                        checkState(result.outcome() == CiPushResult.Outcome.PUSHED, "test push did not succeed: %s", result);
                        String remoteHead = E2eGitRepository.routedGit(command.worktree(), "ls-remote", command.remote(),
                                "refs/heads/" + command.remoteHeadRef()).split("\\s+", 2)[0];
                        checkState(remoteHead.equals(command.journal().localHeadSha()), "remote did not receive the journaled SHA");
                        return calls == 1 ? CiPushResult.failed(CiPushResult.Outcome.UNCERTAIN, "test discarded the successful push result") : result;
                    }).when(git).push(any());
                    return git;
                }, bean -> bean.setPrimary(true));
            }
        }
    }
}
