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
package io.github.shiftinglabs.shifting.app.backport;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import io.github.shiftinglabs.shifting.app.agent.RelatedWorkspaceWork;
import io.github.shiftinglabs.shifting.app.agent.TaskTurnWords;
import io.github.shiftinglabs.shifting.app.backport.BackportChainService.Request;
import io.github.shiftinglabs.shifting.app.cherrypick.CherryPickCommitPreview;
import io.github.shiftinglabs.shifting.app.cherrypick.CherryPickExecutionService;
import io.github.shiftinglabs.shifting.app.cherrypick.CherryPickPreview;
import io.github.shiftinglabs.shifting.app.cherrypick.CherryPickPreviewService;
import io.github.shiftinglabs.shifting.app.cherrypick.ConflictPreview;
import io.github.shiftinglabs.shifting.app.cherrypick.MergedPullRequestResolver;
import io.github.shiftinglabs.shifting.app.cherrypick.PreviewCherryPickRangeCommand;
import io.github.shiftinglabs.shifting.app.cherrypick.StartCherryPickExecutionCommand;
import io.github.shiftinglabs.shifting.app.cherrypick.WorkspacePullRequestService;
import io.github.shiftinglabs.shifting.app.ci.CiAutofixService;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingRead;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRelationships;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRemoteSourceService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.backport.BackportChain;
import io.github.shiftinglabs.shifting.core.backport.BackportChain.State;
import io.github.shiftinglabs.shifting.core.backport.BackportChainStore;
import io.github.shiftinglabs.shifting.core.backport.EarlyBackport;
import io.github.shiftinglabs.shifting.core.backport.EarlyBackportStore;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickExecution;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickExecution.FinishReason;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickExecution.Range;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickExecutionId;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickExecutionStore;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickItem;
import io.github.shiftinglabs.shifting.core.cherrypick.MergedPullRequestRange;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.domain.MergedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestContentReader;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestWriter;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockMakers;
import org.mockito.Mockito;

import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.google.common.base.Preconditions.checkState;
import static io.github.shiftinglabs.shifting.agent.core.AgentEventSource.root;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrationFixtures.integrations;
import static io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrationFixtures.pullRequests;
import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITHUB;
import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITLAB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestBackportChainService
{
    private static final Instant NOW = Instant.EPOCH;
    private static final TaskId COPYING = TaskId.random();
    private static final String BASE = "a".repeat(40);
    private static final String P4_SHA = "b".repeat(40);
    private static final String P3_SHA = "c".repeat(40);
    private static final String TARGET = "d".repeat(40);
    private final BackportChainStore chains = mock(BackportChainStore.class);
    private final EarlyBackportStore early = mock(EarlyBackportStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final RelatedWorkspaceWork related = mock(RelatedWorkspaceWork.class);
    private final TaskLogStore turnLogs = mock(TaskLogStore.class);
    private final WorkspaceRelationships relationships = mock(WorkspaceRelationships.class);
    private final WorkspaceRepositoryService repositories = mock(WorkspaceRepositoryService.class);
    private final WorkspaceRemoteSourceService remotes = mock(WorkspaceRemoteSourceService.class);
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final PullRequestContentReader prs = mock(PullRequestContentReader.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final Map<String, WorkspaceHostingRead> hostingReads = new ConcurrentHashMap<>();
    private final GitCommandRunner git = mock(GitCommandRunner.class);
    private final BackportDrafts drafts = mock(BackportDrafts.class);
    private final MergedPullRequestResolver landed = mock(MergedPullRequestResolver.class);
    private final CherryPickPreviewService previews = mock(CherryPickPreviewService.class);
    private final CherryPickExecutionService executions = mock(CherryPickExecutionService.class);
    private final CherryPickExecutionStore executionStore = mock(CherryPickExecutionStore.class);
    private final WorkspacePullRequestService delivery = mock(WorkspacePullRequestService.class);
    private final CiAutofixStore ciStore = mock(CiAutofixStore.class);
    private final CiAutofixService ci = mock(CiAutofixService.class);
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final PullRequestTaskService pullRequestTasks = mock(PullRequestTaskService.class);
    private final AgentEventService events = mock(AgentEventService.class);
    private final Map<String, BackportChain> saved = new ConcurrentHashMap<>();
    private final Map<String, CherryPickExecution> children = new ConcurrentHashMap<>();
    private final Map<String, Workspace> workspaceData = new ConcurrentHashMap<>();
    private final Map<Integer, PullRequestIdentity> remote = new ConcurrentHashMap<>();
    private AgentTask source;
    private AgentTask opened;
    private AgentTurn turn;

    @BeforeEach
    void setUp()
    {
        var id = TaskId.random();
        source = created(id, true, "Fix the build", TitleSource.USER, AgentLaneId.CODEX_CLI,
                new TaskWorktree(id, "p4", new RepositoryIdentity("test", "p4"), Path.of("/tmp", id.toString()), "shifting/task/" + id, BASE),
                new AgentTaskDefaults(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO), NOW);
        var openedId = TaskId.random();
        opened = created(openedId, true, "Backport: Fix", TitleSource.USER, AgentLaneId.CODEX_CLI,
                new TaskWorktree(openedId, "p3", new RepositoryIdentity("test", "p3"), Path.of("/tmp", openedId.toString()), "shifting/task/" + openedId, BASE),
                new AgentTaskDefaults(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO), NOW);
        when(pullRequestTasks.assign(anyString(), anyString(), anyInt(), anyBoolean(), any())).thenReturn(opened);
        turn = AgentTurn.accepted(TurnId.random(), id, "human", new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO,
                Duration.ofMinutes(5), ImmutableList.of(), Optional.empty(), Optional.empty()), NOW);
        when(related.eligible(source.id().toString())).thenReturn(Optional.of(source));
        when(tasks.find(source.id())).thenReturn(Optional.of(source));
        when(turns.findActive(source.id())).thenReturn(Optional.of(turn));
        when(chains.find(anyString())).thenAnswer(call -> Optional.ofNullable(saved.get(call.getArgument(0))));
        when(chains.list()).thenAnswer(_ -> ImmutableList.copyOf(saved.values()));
        when(chains.createOrGet(any())).thenAnswer(call -> {
            BackportChain value = call.getArgument(0);
            return saved.computeIfAbsent(value.id(), _ -> value);
        });
        when(chains.save(any())).thenAnswer(call -> {
            BackportChain value = call.getArgument(0);
            return saved.compute(value.id(), (_, old) -> {
                checkState(old.version() == value.version(), "version changed");
                return value.withVersion(value.version() + 1);
            });
        });
        for (int number = 2; number <= 4; number++) {
            var workspace = workspace(number);
            workspaceData.put(workspace.id(), workspace);
            WorkspaceHostingRead read = selected(number, "fixture-token");
            when(hosting.captureRead(workspace.id())).thenReturn(read);
            hostingReads.put(workspace.id(), read);
            when(relationships.list(workspace.id())).thenReturn(ImmutableList.of(
                    new WorkspaceRelationships.Relationship("p" + (number + 1), WorkspaceRelationships.Kind.FORK, "Fork", false)));
            when(repositories.requireReadyRepository(workspace.id())).thenReturn(new WorkspaceRepositoryContext(workspace.id(), Path.of("/tmp", workspace.id()),
                    number, workspace.selectedRepository(), OptionalLong.empty(), workspace.monitoredRepository(), "origin", "origin", "main", ImmutableList.of()));
        }
        when(workspaces.findById(anyString())).thenAnswer(call -> Optional.ofNullable(workspaceData.get(call.getArgument(0))));
        when(workspaces.isWatched(anyString())).thenAnswer(call -> workspaceData.containsKey(call.getArgument(0)));
        when(workspaces.findAllRetained()).thenAnswer(_ -> ImmutableList.copyOf(workspaceData.values()));
        when(models.agentModel(eq(AgentModelType.DEVELOPMENT), any())).thenReturn(new AgentModelSetting(
                AgentModelType.DEVELOPMENT, true, "codex", "Codex", "model", "Model", Optional.of("high")));
        remote.put(4, identity(4, PullRequestIdentity.State.OPEN, source.taskWorktree().orElseThrow().generatedBranch()));
        when(prs.identitiesByHead(any(), any(), anyString())).thenAnswer(_ -> ImmutableList.of(remote.get(4)));
        when(prs.identity(any(), anyInt())).thenAnswer(call -> remote.get(call.<Integer>getArgument(1)));
        when(landed.resolve(anyString(), anyString(), any())).thenAnswer(call -> {
            PullRequestRef pr = call.getArgument(2);
            String sha = pr.number() == 4 ? P4_SHA : P3_SHA;
            return new MergedPullRequestRange(pr, pr.number(), "main", NOW, sha, ImmutableList.of(sha), BASE, ImmutableList.of(sha));
        });
        when(executionStore.findByIdempotencyKey(anyString())).thenAnswer(call -> Optional.ofNullable(children.get(call.getArgument(0))));
        when(remotes.list(anyString())).thenReturn(ImmutableList.of(
                new WorkspaceRemoteSourceService.WorkspaceRemote("p4", workspace(4).originCloneUrl()),
                new WorkspaceRemoteSourceService.WorkspaceRemote("p3", workspace(3).originCloneUrl())));
        when(previews.preview(any(), any())).thenAnswer(call -> {
            PreviewCherryPickRangeCommand request = call.getArgument(0);
            return new CherryPickPreview("preview:" + request.workspaceId(), request.workspaceId(), workspaceData.get(request.workspaceId()).monitoredRepository(),
                    RepoRef.of("test", request.sourceRemote()), request.sourceRemote(), request.targetRemote(), request.targetBranch(), "origin-main",
                    request.sourceBaseRef(), request.sourceTipRef(), BASE,
                    ImmutableList.of(commit(request.sourceTipRef())), ImmutableList.of(), NOW, NOW.plusSeconds(300));
        });
        when(drafts.create(any(), anyInt(), any(), any())).thenAnswer(call -> draft(((CherryPickPreview) call.getArgument(3)).sourceTipSha()));
        when(executions.start(any(), anyString(), any(), any())).thenAnswer(call -> {
            StartCherryPickExecutionCommand command = call.getArgument(0);
            String workspace = call.getArgument(1);
            var child = execution(command.idempotencyKey(), workspace, command.expectedSourceTipSha(), false);
            children.put(command.idempotencyKey(), child);
            return child;
        });
        when(delivery.deliverChain(anyString(), anyInt(), any(Boolean.class))).thenAnswer(call -> {
            BackportChain chain = saved.get(call.getArgument(0));
            int index = call.getArgument(1);
            assertThat(chain.hops().get(index).publicationAttempted()).isTrue();
            var hop = chain.hops().get(index);
            int number = hop.route().repositoryId() == 3 ? 3 : 2;
            var execution = children.get(chain.executionKey(index));
            remote.put(number, identity(number, PullRequestIdentity.State.OPEN, execution.workspace().workBranch()));
            return number;
        });
    }

    @Test
    void discoveryIdentifiesTheCurrentWorkspaceWithoutStartingWork()
    {
        var catalogue = ImmutableList.of(new WorkspaceRelationships.BackportWorkspace("p4", "OSS", "test/p4", ImmutableList.of()));
        when(relationships.backportWorkspaces()).thenReturn(catalogue);
        var discovery = service().discover(source.id().toString(), turn.id());
        assertThat(discovery.currentWorkspaceId()).isEqualTo("p4");
        assertThat(discovery.workspaces()).isEqualTo(catalogue);
        assertThat(saved).isEmpty();
        verify(executions, never()).start(any(), anyString(), any(), any());
    }

    @Test
    void aPullRequestThatIsCopiedBeforeItsMergeIsNotCopiedAgainAfterIt()
    {
        EarlyBackport copy = new EarlyBackport("early", "p4", "test/p4", 4, Optional.empty(), "p3", TaskId.random().toString(), BASE, false, Optional.empty(), Optional.empty(),
                EarlyBackport.State.ACTIVE, Optional.empty(), 0, NOW, NOW);
        when(early.list()).thenReturn(ImmutableList.of(copy));
        BackportChainService.StartRequest request = new BackportChainService.StartRequest("p4", 4, ImmutableList.of("p3"), ImmutableList.of(-1));
        assertThatThrownBy(() -> service().start("p4", request)).hasMessageContaining("test/p3 copies this pull request already");
        assertThat(saved).isEmpty();

        when(early.list()).thenReturn(ImmutableList.of(copy.stopped(Optional.empty(), NOW)));
        assertThat(service().start("p4", request).hops()).hasSize(1);
    }

    @Test
    void existingContributorPrStartsSiblingBackportsWithoutWaitingForEachOther()
    {
        when(relationships.list("p2")).thenReturn(ImmutableList.of(new WorkspaceRelationships.Relationship("p4", WorkspaceRelationships.Kind.FORK, "Direct fork", true)));
        var pr = identity(4, PullRequestIdentity.State.OPEN, "contributor-fix");
        remote.put(4, new PullRequestIdentity(pr.pullRequest(), pr.url(), RepoRef.of("contributor", "fork"), pr.headBranch(),
                pr.headSha(), pr.baseRepository(), pr.baseBranch(), pr.baseSha(), pr.state(), false, "contributor"));
        var service = service();
        var request = new Request("parallel", Optional.empty(), Optional.empty(), ImmutableList.of("p3", "p2"),
                Optional.of(new BackportChainService.SourcePullRequest("p4", 4)), Optional.of(ImmutableList.of(-1, -1)));
        var chain = service.save(source.id().toString(), turn.id(), request);
        assertThat(chain.sourceTaskId()).isEmpty();
        assertThat(chain.sourcePullRequest()).contains(pr.pullRequest());
        service.advance(chain.id());
        assertThat(children).isEmpty();
        merge(4);
        for (int tick = 0; tick < 8; tick++) {
            service.advance(chain.id());
        }
        assertThat(children).hasSize(2);
        assertThat(current(chain).hops()).allSatisfy(hop -> {
            assertThat(hop.landedSource().orElseThrow().mergeSha()).isEqualTo(P4_SHA);
            assertThat(hop.completed()).isFalse();
            assertThat(hop.pullRequest()).isPresent();
        });
        assertThat(service.save(source.id().toString(), turn.id(), request)).isEqualTo(current(chain));
        assertThatThrownBy(() -> service.save(source.id().toString(), turn.id(),
                new Request("parallel", Optional.empty(), Optional.empty(),
                request.destinations(), request.sourcePullRequest(), Optional.empty()))).hasMessageContaining("saved request changed");
        merge(2);
        service.advance(chain.id());
        assertThat(current(chain).hops().get(1).completed()).isTrue();
        assertThat(current(chain).state()).isEqualTo(State.ACTIVE);
        merge(3);
        service.advance(chain.id());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.COMPLETED);
        verify(executions, times(2)).start(any(), anyString(), any(), any());
        verify(drafts, times(2)).create(any(), anyInt(), any(), any());
        assertThat(current(chain).hops()).allSatisfy(hop -> assertThat(hop.plan().orElseThrow().draft()).isEqualTo(draft(P4_SHA)));
    }

    @Test
    void startedInCommitsWithoutAConversationWaitsForEachMergeAndShowsInEveryRepository()
    {
        var service = service();
        var request = new BackportChainService.StartRequest("p4", 4, ImmutableList.of("p3", "p2"), ImmutableList.of(-1, 0));
        var chain = service.start("p2", request);
        assertThat(chain.requestingTaskId()).isEmpty();
        assertThat(chain.sourceTaskId()).isEmpty();
        assertThat(chain.workspaceId()).isEqualTo("p2");
        assertThat(chain.sourcePullRequest()).contains(PullRequestRef.of("test", "p4", 4));
        assertThat(chain.acceptances()).singleElement().satisfies(acceptance -> assertThat(acceptance.turnId()).isEmpty());
        assertThat(service.start("p2", request)).isEqualTo(chain);
        assertThat(saved).hasSize(1);
        for (String workspace : ImmutableList.of("p2", "p3", "p4")) {
            assertThat(service.list(workspace)).extracting(BackportChain::id).containsExactly(chain.id());
        }
        assertThat(service.view(chain).title()).isEqualTo("Backport test/p4#4");

        service.advance(chain.id());
        assertThat(children).isEmpty();
        merge(4);
        for (int tick = 0; tick < 4; tick++) {
            service.advance(chain.id());
        }
        assertThat(children).hasSize(1);
        assertThat(current(chain).hops().getFirst().pullRequest()).isPresent();
        assertThat(current(chain).hops().get(1).executionId()).isEmpty();
    }

    @Test
    void startInCommitsChecksTheSourcePullRequestAndEveryForkHop()
    {
        var service = service();
        remote.put(4, identity(4, PullRequestIdentity.State.CLOSED, "closed-fix"));
        assertThatThrownBy(() -> service.start("p3", new BackportChainService.StartRequest("p4", 4, ImmutableList.of("p3"), ImmutableList.of(-1))))
                .hasMessageContaining("closed without merging");
        remote.put(4, identity(4, PullRequestIdentity.State.OPEN, "open-fix"));
        when(relationships.list("p3")).thenReturn(ImmutableList.of());
        assertThatThrownBy(() -> service.start("p3", new BackportChainService.StartRequest("p4", 4, ImmutableList.of("p3"), ImmutableList.of(-1))))
                .hasMessageContaining("list its source as a Fork");
        assertThatThrownBy(() -> new BackportChainService.StartRequest("p4", 4, ImmutableList.of("p3", "p2"), ImmutableList.of(-1)))
                .hasMessageContaining("each with its source hop");
        assertThat(saved).isEmpty();
    }

    @Test
    void rejectsForwardDependenciesAndChangedSourcePrBeforeDispatch()
    {
        var service = service();
        var external = Optional.of(new BackportChainService.SourcePullRequest("p4", 4));
        assertThatThrownBy(() -> service.save(source.id().toString(), turn.id(),
                new Request("cycle", Optional.empty(), Optional.empty(),
                ImmutableList.of("p3", "p2"), external, Optional.of(ImmutableList.of(1, 0))))).hasMessageContaining("earlier hop");
        assertThat(saved).isEmpty();
        var request = new Request("existing", Optional.empty(), Optional.empty(), ImmutableList.of("p3", "p2"), external, Optional.empty());
        var chain = service.save(source.id().toString(), turn.id(), request);
        assertThatThrownBy(() -> service.save(source.id().toString(), turn.id(),
                new Request("existing", Optional.empty(), Optional.empty(),
                request.destinations(), Optional.of(new BackportChainService.SourcePullRequest("p4", 99)), Optional.empty())))
                .hasMessageContaining("source PR changed");
        when(relationships.list("p3")).thenReturn(ImmutableList.of());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.BLOCKED);
        verify(executions, never()).start(any(), anyString(), any(), any());
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void waitsForEveryMergeAndUsesP3LandedChangesForP2(boolean alreadyMerged)
    {
        var service = service();
        if (alreadyMerged) {
            merge(4);
        }
        var chain = save(service, "p3", "p2");
        service.advance(chain.id()); // binds the source's actual PR
        if (!alreadyMerged) {
            service.advance(chain.id());
            assertThat(children).isEmpty();
            merge(4);
        }
        service.advance(chain.id()); // saves landed source
        service.advance(chain.id()); // starts child
        service.advance(chain.id()); // publishes
        for (int tick = 0; tick < 3; tick++) {
            service.advance(chain.id());
        }
        assertThat(children).hasSize(1);
        merge(3);
        service.advance(chain.id());
        service.advance(chain.id()); // resolves the P3 merge afresh
        assertThat(current(chain).hops().get(1).landedSource().orElseThrow().mergeSha()).isEqualTo(P3_SHA);
        service.advance(chain.id());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.ACTIVE);
        merge(2);
        service.advance(chain.id());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.COMPLETED);
        assertThat(children.values()).anySatisfy(child -> {
            assertThat(child.workspace().workspaceId()).isEqualTo("p2");
            assertThat(child.range().sourceTipSha()).isEqualTo(P3_SHA);
        });
        verify(delivery, times(2)).deliverChain(anyString(), anyInt(), eq(false));
        // Each comes from the one it brings over.
        verify(ownership).cameFrom("p3", 3, "p4", 4);
        verify(ownership).cameFrom("p2", 2, "p3", 3);
    }

    @Test
    void aTasksOwnPullRequestIsTheSourceWhateverItsBranchIsCalled()
    {
        remote.put(4, identity(4, PullRequestIdentity.State.OPEN, "someone-elses-branch"));
        when(prs.identitiesByHead(any(), any(), anyString())).thenReturn(ImmutableList.of());
        PullRequest linked = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(linked.number()).thenReturn(4);
        when(linked.state()).thenReturn("closed");
        when(ownership.linkedPullRequest(source)).thenReturn(Optional.of(linked));
        var service = service();

        // One that was closed is not what the user wants to bring over, so it waits for the next one of the task's branch.
        assertThat(save(service, "p3").sourcePullRequest()).isEmpty();

        saved.clear();
        when(linked.state()).thenReturn("open");
        var chain = save(service, "p3");
        assertThat(chain.sourcePullRequest()).contains(remote.get(4).pullRequest());
        assertThat(chain.sourceBranch()).isEqualTo("someone-elses-branch");
    }

    @ParameterizedTest
    @CsvSource({"p3,false", "p3,true", "p2,false", "p2,true"})
    void directRoutesCanBeRequestedBeforePublicationOrAfterMerge(String destination, boolean alreadyMerged)
    {
        when(relationships.list(destination)).thenReturn(ImmutableList.of(new WorkspaceRelationships.Relationship("p4", WorkspaceRelationships.Kind.FORK, "Direct fork", false)));
        var service = service();
        if (alreadyMerged) {
            merge(4);
        }
        else {
            when(prs.identitiesByHead(any(), any(), anyString())).thenReturn(ImmutableList.of());
        }
        var chain = save(service, destination);
        service.advance(chain.id());
        if (!alreadyMerged) {
            assertThat(current(chain).sourcePullRequest()).isEmpty();
            assertThat(children).isEmpty();
            merge(4);
            when(prs.identitiesByHead(any(), any(), anyString())).thenReturn(ImmutableList.of(remote.get(4)));
        }
        for (int tick = 0; tick < 5; tick++) {
            service.advance(chain.id());
        }
        assertThat(current(chain).state()).isEqualTo(State.ACTIVE);
        assertThat(current(chain).hops().getFirst().pullRequest()).isPresent();
        merge(destination.equals("p3") ? 3 : 2);
        service.advance(chain.id());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.COMPLETED);
        assertThat(children).hasSize(1);
        verify(delivery).deliverChain(chain.id(), 0, false);
    }

    @Test
    void p2UsesOnlyItsLinkedP4FixAndNeverItsInvestigationOrOwnPr()
    {
        var id = TaskId.random();
        var owner = created(id, true, "Private request", TitleSource.USER, AgentLaneId.CODEX_CLI,
                new TaskWorktree(id, "p2", new RepositoryIdentity("test", "p2"), Path.of("/tmp", id.toString()), "shifting/task/" + id, BASE),
                source.defaults(), NOW);
        var accepted = AgentTurn.accepted(TurnId.random(), id, "user", turn.settings().orElseThrow(), NOW);
        when(related.eligible(id.toString())).thenReturn(Optional.of(owner));
        when(turns.findActive(id)).thenReturn(Optional.of(accepted));
        when(related.list("p2")).thenReturn(ImmutableList.of(linked(owner, accepted, "INVESTIGATE")));
        var service = service();
        var request = new Request("linked-fix", Optional.of(source.id().toString()), Optional.empty(), ImmutableList.of("p3", "p2"), Optional.empty(), Optional.empty());
        assertThatThrownBy(() -> service.save(id.toString(), accepted.id(), request)).hasMessageContaining("linked fix");
        assertThat(saved).isEmpty();
        when(related.list("p2")).thenReturn(ImmutableList.of(linked(owner, accepted, "FIX")));
        var chain = service.save(id.toString(), accepted.id(), request);
        assertThat(chain.workspaceId()).isEqualTo("p2");
        assertThat(chain.source().workspaceId()).isEqualTo("p4");
        assertThat(chain.sourceBranch()).isEqualTo(source.taskWorktree().orElseThrow().generatedBranch());
        service.advance(chain.id());
        assertThat(current(chain).sourcePullRequest()).contains(remote.get(4).pullRequest());
        // Every repository on the route lists the chain, not only the one that asked for it.
        assertThat(service.list("p4")).extracting(BackportChain::id).containsExactly(chain.id());
        verify(relationships).requireRelated("p2", "p4");
        verify(relationships, never()).requireRelated("p4", "p2");
        merge(4);
        for (int tick = 0; tick < 3; tick++) {
            service.advance(chain.id());
        }
        assertThat(children).hasSize(1);
        merge(3);
        for (int tick = 0; tick < 4; tick++) {
            service.advance(chain.id());
        }
        assertThat(current(chain).hops().get(1).landedSource().orElseThrow().mergeSha()).isEqualTo(P3_SHA);
        merge(2);
        service.advance(chain.id());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.COMPLETED);
        assertThat(children).hasSize(2);
    }

    private RelatedWorkspaceWork.View linked(AgentTask owner, AgentTurn accepted, String purpose)
    {
        return new RelatedWorkspaceWork.View("p2", "test/p2", owner.id().toString(), owner.title(), accepted.id().toString(), source.id().toString(),
                "p4", source.title(), "test/p4", "FORK", purpose, "Check upstream", "main", Optional.of(P4_SHA), "FINISHED",
                Optional.empty(), Optional.of("Finding and reproduction"), Optional.empty(), NOW, false,
                Optional.of("UPSTREAM"), Optional.empty(), Optional.empty(), source.id().toString(), false, false, Optional.empty());
    }

    @Test
    void namesADestinationRepositoryAmongWorkspacesOfEveryProvider()
    {
        var repo = RepoRef.of("test", "p3");
        workspaceData.put("project", new Workspace("project", "Project", 30, repo, Optional.empty(), Optional.empty(), 30, repo, Workspace.Topology.DIRECT, "main",
                "https://gitlab.example.com/test/p3.git", Optional.empty(), Optional.empty(), "/tmp/project", Optional.of(NOW), Optional.empty(), 0, NOW, NOW,
                new HostingServer(GITLAB, URI.create("https://gitlab.example.com"), URI.create("https://gitlab.example.com/api/v4"))));

        assertThatThrownBy(() -> save(service(), "test/p3")).hasMessageContaining("unambiguous owner/repository");
    }

    @Test
    void frozenRouteReplayAppendAndRootAuthority()
    {
        var service = service();
        var chain = save(service, "test/p3");
        assertThat(save(service, "test/p3")).isEqualTo(chain);
        assertThatThrownBy(() -> save(service, "p2")).hasMessageContaining("saved request changed");
        var appended = service.save(source.id().toString(), turn.id(),
                new Request("append", Optional.of(source.id().toString()), Optional.of(chain.id()), ImmutableList.of("p2"), Optional.empty(), Optional.empty()));
        assertThat(appended.hops()).hasSize(2);
        assertThat(appended.hops().getFirst()).isEqualTo(chain.hops().getFirst());
        assertThatThrownBy(() -> service.save(source.id().toString(), TurnId.random(),
                new Request("wrong", Optional.of(source.id().toString()), Optional.empty(), ImmutableList.of("p3"), Optional.empty(), Optional.empty())))
                .hasMessageContaining("no longer active");
        when(relationships.list("p3")).thenReturn(ImmutableList.of(new WorkspaceRelationships.Relationship("p4", WorkspaceRelationships.Kind.DEPENDENCY, "Library", false)));
        assertThatThrownBy(() -> service.save(source.id().toString(), turn.id(),
                new Request("dependency", Optional.of(source.id().toString()), Optional.empty(), ImmutableList.of("p3"), Optional.empty(), Optional.empty())))
                .hasMessageContaining("Fork");
    }

    @Test
    void adoptsPersistedChildAfterLostStartResponseAndRestart()
    {
        var service = service();
        var chain = save(service, "p3");
        merge(4);
        service.advance(chain.id());
        service.advance(chain.id());
        doAnswer(call -> {
            StartCherryPickExecutionCommand command = call.getArgument(0);
            children.put(command.idempotencyKey(), execution(command.idempotencyKey(), "p3", P4_SHA, false));
            throw new IllegalStateException("response lost after child insertion");
        }).when(executions).start(any(), anyString(), any(), any());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.BLOCKED);
        var restarted = service();
        restarted.resume("p4", chain.id());
        restarted.advance(chain.id());
        assertThat(current(chain).hops().getFirst().executionId()).isPresent();
        verify(executions).start(any(), anyString(), any(), any());
    }

    @Test
    void uncertainPublicationNeverReplaysItsWrite()
    {
        var service = service();
        var chain = ready(service, "p3");
        doThrow(new IllegalStateException("lost PR response")).when(delivery).deliverChain(chain.id(), 0, false);
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.BLOCKED);
        var restarted = service();
        restarted.resume("p4", chain.id());
        restarted.advance(chain.id());
        verify(delivery).deliverChain(chain.id(), 0, true);
        verify(delivery).deliverChain(chain.id(), 0, false);
    }

    @Test
    void removedRelationshipPreservesChildrenAndBlocksPublication()
    {
        var service = service();
        var chain = ready(service, "p3");
        when(relationships.list("p3")).thenReturn(ImmutableList.of());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.BLOCKED);
        assertThat(children).hasSize(1);
        verify(delivery, never()).deliverChain(anyString(), anyInt(), any(Boolean.class));
        assertThatThrownBy(() -> service.resume("p4", chain.id())).hasMessageContaining("Fork");
    }

    @Test
    void concurrentTicksAndStopDoNotDispatchAfterRevocation()
            throws Exception
    {
        var service = service();
        var chain = ready(service, "p3");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        doAnswer(_ -> {
            entered.countDown();
            checkState(finish.await(5, TimeUnit.SECONDS), "test did not release delivery");
            throw new IllegalStateException("publication result unknown");
        }).when(delivery).deliverChain(chain.id(), 0, false);
        var advancing = CompletableFuture.runAsync(() -> service.advance(chain.id()));
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        service.advance(chain.id()); // concurrent monitor tick must not duplicate dispatch
        var stopping = CompletableFuture.supplyAsync(() -> service.stop("p4", chain.id()));
        finish.countDown();
        advancing.get(5, TimeUnit.SECONDS);
        assertThat(stopping.get(5, TimeUnit.SECONDS).state()).isEqualTo(State.STOPPING);
        service.advance(chain.id());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.STOPPED);
        verify(delivery).deliverChain(chain.id(), 0, false);
    }

    @Test
    void finalNoOpCreatesNoPrAndIntermediateNoOpNeedsDestinationSelection()
    {
        var service = service();
        var chain = ready(service, "p3");
        children.put(chain.executionKey(0), execution(chain.executionKey(0), "p3", P4_SHA, true));
        // Preserve the same child identity for a legitimate no-op result.
        var child = children.get(chain.executionKey(0));
        saved.put(chain.id(), current(chain).withHop(0, current(chain).hops().getFirst().withExecution(child.id().toString()), NOW));
        service.advance(chain.id());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.COMPLETED);
        assertThat(current(chain).hops().getFirst().noOp()).isTrue();
        verify(delivery, never()).deliverChain(anyString(), anyInt(), any(Boolean.class));
        var appended = service.save(source.id().toString(), turn.id(),
                new Request("after-noop", Optional.of(source.id().toString()), Optional.of(chain.id()), ImmutableList.of("p2"), Optional.empty(), Optional.empty()));
        service.advance(appended.id());
        assertThat(current(chain).state()).isEqualTo(State.BLOCKED);
        assertThat(current(chain).reason()).get().asString().contains("Select landed commits");
    }

    @Test
    void aHopAfterADestinationThatHadTheChangePublishesTheCommitsTheUserChose()
    {
        var service = service();
        var chain = ready(service, "p3", "p2");
        var present = execution(chain.executionKey(0), "p3", P4_SHA, true);
        children.put(chain.executionKey(0), present);
        saved.put(chain.id(), current(chain).withHop(0, current(chain).hops().getFirst().withExecution(present.id().toString()), NOW));
        service.advance(chain.id());
        assertThat(current(chain).reason()).get().asString().contains("Already present in this destination");

        when(previews.preview(any())).thenReturn(new CherryPickPreview("manual", "p2", workspace(2).monitoredRepository(), RepoRef.of("test", "p3"),
                "p3", "origin", "main", "origin-main", BASE, P3_SHA, BASE, ImmutableList.of(commit(P3_SHA)), ImmutableList.of(), NOW, NOW.plusSeconds(300)));
        when(git.run(any(), eq("merge-base"), eq("--is-ancestor"), eq(P3_SHA), anyString())).thenReturn(new GitCommandRunner.Result(0, "", false));
        service.selectSource("p4", chain.id(), new BackportChainService.SelectSource(current(chain).version(), 1, P3_SHA, P3_SHA));
        service.resume("p4", chain.id());
        service.advance(chain.id());
        service.advance(chain.id());

        assertThat(current(chain).reason()).isEmpty();
        assertThat(current(chain).state()).isEqualTo(State.ACTIVE);
        assertThat(current(chain).hops().get(1).pullRequest()).contains(PullRequestRef.of("test", "p2", 2));
    }

    @Test
    void copyingThatAsksTheUserWaitsForThemAndGoesOnByItself()
    {
        var service = service();
        var chain = ready(service, "p3");
        var finished = children.get(chain.executionKey(0));
        var paused = mock(CherryPickExecution.class, withSettings().mockMaker(MockMakers.INLINE).defaultAnswer(call -> call.getMethod().getName().equals("status")
                ? CherryPickExecution.Status.PAUSED : call.getMethod().invoke(finished, call.getArguments())));
        children.put(chain.executionKey(0), paused);
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.ACTIVE);
        assertThat(service.view(current(chain)).progress().getFirst().status()).isEqualTo("PAUSED");

        children.put(chain.executionKey(0), finished);
        service.advance(chain.id());
        assertThat(current(chain).hops().getFirst().pullRequest()).isPresent();
    }

    @Test
    void aPublishedPullRequestGetsOneTaskThatOwnsItsCiRepairs()
    {
        var service = service();
        var chain = ready(service, "p3");
        when(events.readMarked(COPYING, EnumSet.of(LogMark.ANSWER))).thenReturn(ImmutableList.of(answer(COPYING, "Kept the old helper"), answer(COPYING, "Renamed the call")));
        service.advance(chain.id());
        assertThat(current(chain).hops().getFirst().taskId()).isEmpty();
        Mockito.verifyNoInteractions(ci);

        service.advance(chain.id());
        service.advance(chain.id());

        var hop = current(chain).hops().getFirst();
        assertThat(hop.taskId()).contains(opened.id().toString());
        assertThat(hop.report()).contains("Kept the old helper\n\nRenamed the call");
        verify(pullRequestTasks).assign("p3", "test/p3", 3, false,
                Optional.of(new PullRequestTaskService.Launch("codex", "model", Optional.of("high"), Optional.of(AutomationLevel.CI_FIX), hop.report())));
        verify(ci).startDevelopment(argThat(command -> command.pullRequestNumber() == 3 && command.workspaceId().equals("p3")
                && command.idempotencyKey().equals("development-ci:" + opened.id() + ":3:" + remote.get(3).headSha())), eq(opened.id()), eq(remote.get(3)), eq(NOW));
        verify(ci, never()).release(any(), anyString());
        assertThat(current(chain).state()).isEqualTo(State.ACTIVE);
    }

    @Test
    void aTaskThatCannotOpenIsTriedAgainWithoutAnotherPullRequest()
    {
        var service = service();
        var chain = ready(service, "p3");
        service.advance(chain.id());
        doThrow(new IllegalStateException("The pull request changed while its task was starting; try again")).doReturn(opened)
                .when(pullRequestTasks).assign(anyString(), anyString(), anyInt(), anyBoolean(), any());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.BLOCKED);
        assertThat(current(chain).reason()).get().asString().contains("try again");

        service.resume("p4", chain.id());
        service.advance(chain.id());

        assertThat(current(chain).hops().getFirst().taskId()).contains(opened.id().toString());
        verify(delivery).deliverChain(chain.id(), 0, false);
    }

    @Test
    void aConversationThatIsGoneDoesNotKeepThePullRequestFromItsTask()
    {
        var service = service();
        var chain = ready(service, "p3");
        when(events.readMarked(any(), any())).thenThrow(new IllegalStateException("Task resources are gone"));
        service.advance(chain.id());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.ACTIVE);
        assertThat(current(chain).hops().getFirst().taskId()).contains(opened.id().toString());
        assertThat(current(chain).hops().getFirst().report()).isEmpty();
    }

    @Test
    void ciTheUserStoppedOrThatNeedsThemHoldsNoBackportUp()
    {
        var service = service();
        var chain = ready(service, "p3");
        service.advance(chain.id());
        service.advance(chain.id());
        var stopped = run(chain, Optional.of(opened.id().toString())).finish(CiAutofixRun.FinishReason.CANCELLED, "CI Autofix stopped by user", NOW);
        when(ciStore.listByParentTaskId(opened.id().toString())).thenReturn(ImmutableList.of(stopped));
        service.advance(chain.id());

        assertThat(current(chain).state()).isEqualTo(State.ACTIVE);
        assertThat(service.view(current(chain)).progress().getFirst().ci()).contains(stopped);
        verify(ci, times(1)).startDevelopment(any(), any(), any(), any());
        merge(3);
        service.advance(chain.id());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.COMPLETED);
    }

    @Test
    void aRunFromAReleasedVersionLetsGoOfTheBranchBeforeTheTaskTakesIt()
    {
        var service = service();
        var chain = ready(service, "p3");
        service.advance(chain.id());
        var detached = run(chain, Optional.empty());
        when(ciStore.findByIdempotencyKey("cherry-pick-delivery-ci:" + children.get(chain.executionKey(0)).id())).thenReturn(Optional.of(detached));
        service.advance(chain.id());

        var order = Mockito.inOrder(ci);
        order.verify(ci).release(eq(detached.id()), anyString());
        order.verify(ci).startDevelopment(any(), eq(opened.id()), any(), any());
    }

    @Test
    void stopEndsTheRepairsOfAnUnmergedPullRequestOnly()
    {
        var service = service();
        var chain = ready(service, "p3");
        service.advance(chain.id());
        service.advance(chain.id());
        when(pullRequestTasks.find("p3", "test/p3", 3)).thenReturn(Optional.of(opened));
        service.stop("p4", chain.id());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.STOPPED);
        verify(ci).stopDevelopment(opened.id());

        saved.compute(chain.id(), (_, value) -> value.withHop(0, value.hops().getFirst().finish(false), NOW).withState(State.STOPPING, Optional.empty(), NOW));
        service.advance(chain.id());
        verify(ci, times(1)).stopDevelopment(any());
    }

    private static CiAutofixRun run(BackportChain chain, Optional<String> parent)
    {
        var repo = RepoRef.of("test", "p3");
        return CiAutofixRun.create(CiAutofixRunId.random(), "run:" + chain.id(),
                new CiAutofixRun.Scope(PullRequestRef.of("test", "p3", 3), repo, "p3", repo, "test", "backport-p3", "main", "codex", parent),
                TARGET, TARGET, BASE, new CiAutofixRun.Authorization(NOW), NOW);
    }

    private static AgentEventEnvelope answer(TaskId task, String text)
    {
        return new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), 1, task, Optional.of(TurnId.random()), root(), NOW,
                new AgentEventPayload.AssistantMessage(AgentEventPayload.MessageKind.ANSWER, AgentEventPayload.MessagePhase.FINAL, text));
    }

    @Test
    void explicitLandedSelectionRequiresCurrentVersionAndResume()
    {
        var service = service();
        var chain = save(service, "p3");
        merge(4);
        doThrow(new IllegalStateException("Select commits for ambiguous history")).when(landed).resolve(anyString(), anyString(), any());
        service.advance(chain.id());
        service.advance(chain.id());
        assertThat(current(chain).sourceMerged()).isTrue();
        var request = new BackportChainService.SelectSource(current(chain).version(), 0, P4_SHA, P4_SHA);
        when(prs.merged(any(), anyInt())).thenReturn(new MergedPullRequest(remote.get(4), 4, NOW, P4_SHA, ImmutableList.of(P4_SHA)));
        when(previews.preview(any())).thenReturn(new CherryPickPreview("manual", "p3", workspace(3).monitoredRepository(), RepoRef.of("test", "p4"),
                "p4", "origin", "main", "origin-main", BASE, P4_SHA, BASE, ImmutableList.of(commit(P4_SHA)), ImmutableList.of(), NOW, NOW.plusSeconds(300)));
        when(git.run(any(), eq("merge-base"), eq("--is-ancestor"), eq(P4_SHA), anyString())).thenReturn(new GitCommandRunner.Result(1, "", false));
        assertThatThrownBy(() -> service.selectSource("p4", chain.id(), request)).hasMessageContaining("not landed");
        when(git.run(any(), eq("merge-base"), eq("--is-ancestor"), eq(P4_SHA), anyString())).thenReturn(new GitCommandRunner.Result(0, "", false));
        var selected = service.selectSource("p4", chain.id(), request);
        assertThat(selected.state()).isEqualTo(State.BLOCKED);
        assertThat(children).isEmpty();
        assertThat(selected.hops().getFirst().selection().orElseThrow().commits()).containsExactly(P4_SHA);
        assertThatThrownBy(() -> service.selectSource("p4", chain.id(), request)).hasMessageContaining("reload");
        service.resume("p4", chain.id());
        service.advance(chain.id());
        assertThat(children).hasSize(1);
    }

    @Test
    void resumeGivesAStepThatHasNotStartedTheDestinationsCurrentAgent()
    {
        var service = service();
        var chain = save(service, "p3");
        assertThat(current(chain).hops().getFirst().laneId()).isEqualTo("codex");
        service.stop("p4", chain.id());
        service.advance(chain.id());
        assertThat(current(chain).state()).isEqualTo(State.STOPPED);
        useClaudeForDevelopment();

        service.resume("p4", chain.id());

        var hop = current(chain).hops().getFirst();
        assertThat(hop.laneId()).isEqualTo("claude");
        assertThat(hop.model()).contains("sonnet");
        assertThat(hop.effort()).isEmpty();
    }

    @Test
    void resumeKeepsTheAgentOfAStepThatStarted()
    {
        var service = service();
        var chain = ready(service, "p3");
        assertThat(current(chain).hops().getFirst().executionId()).isPresent();
        service.stop("p4", chain.id());
        service.advance(chain.id());
        useClaudeForDevelopment();

        service.resume("p4", chain.id());

        assertThat(current(chain).hops().getFirst().laneId()).isEqualTo("codex");
    }

    private void useClaudeForDevelopment()
    {
        when(models.agentModel(eq(AgentModelType.DEVELOPMENT), any())).thenReturn(new AgentModelSetting(
                AgentModelType.DEVELOPMENT, true, "claude", "Claude Code", "sonnet", "Sonnet", Optional.empty()));
    }

    @Test
    void closedSourceAndUnavailableDestinationBlockWithoutStartingWork()
    {
        var service = service();
        var chain = save(service, "p3");
        remote.put(4, identity(4, PullRequestIdentity.State.CLOSED, chain.sourceBranch()));
        service.advance(chain.id());
        assertThat(current(chain).reason()).get().asString().contains("closed without merging");
        assertThat(children).isEmpty();
        workspaceData.remove("p3");
        assertThatThrownBy(() -> service.resume("p4", chain.id())).hasMessageContaining("unavailable");
    }

    private BackportChain ready(BackportChainService service, String... destinations)
    {
        var chain = save(service, destinations);
        merge(4);
        service.advance(chain.id());
        service.advance(chain.id());
        service.advance(chain.id());
        return chain;
    }

    private BackportChain save(BackportChainService service, String... destinations)
    {
        return service.save(source.id().toString(), turn.id(),
                new Request("route", Optional.of(source.id().toString()), Optional.empty(), ImmutableList.copyOf(destinations), Optional.empty(), Optional.empty()));
    }

    private BackportChain current(BackportChain chain)
    {
        return saved.get(chain.id());
    }

    @Test
    void waitingOnAnOpenPullRequestAsksTheHostingServiceAgainOnlyWhenItsStoredRowChanges()
    {
        var service = service();
        var chain = service.start("p3", new BackportChainService.StartRequest("p4", 4, ImmutableList.of("p3"), ImmutableList.of(-1)));
        when(workspaces.findHostingRepositoryId("p4")).thenReturn(Optional.of(40L));
        when(pullRequests.findByHostingRepository(40L, 4)).thenReturn(Optional.of(row(4, "open")));
        service.advance(chain.id());
        service.advance(chain.id());
        verify(prs, times(2)).identity(any(), eq(4));

        merge(4);
        when(pullRequests.findByHostingRepository(40L, 4)).thenReturn(Optional.of(row(4, "merged")));
        service.advance(chain.id());
        verify(prs, times(3)).identity(any(), eq(4));
        assertThat(current(chain).hops().getFirst().landedSource()).isPresent();
    }

    private static PullRequest row(int number, String state)
    {
        return new PullRequest(40, "test/p" + number, number, "Fix", "test", "https://github.com/test/p" + number + "/pull/" + number, NOW, NOW,
                PullRequest.Origin.OTHER, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), PullRequestDetail.CiStatus.NONE,
                0, 0, 0, state, null, null, null, null, null, null, null, null, null, null);
    }

    private void merge(int number)
    {
        var pr = remote.get(number);
        remote.put(number, new PullRequestIdentity(pr.pullRequest(), pr.url(), pr.headRepository(), pr.headBranch(), pr.headSha(),
                pr.baseRepository(), pr.baseBranch(), pr.baseSha(), PullRequestIdentity.State.MERGED, pr.draft(), pr.author()));
    }

    @Test
    void sourceIdentityUsesTheCapturedWorkspaceAccount()
    {
        WorkspaceHostingRead selected = selected(4, "workspace-account-token");
        when(hosting.captureRead("p4")).thenReturn(selected);

        service().start("p3", new BackportChainService.StartRequest("p4", 4, ImmutableList.of("p3"), ImmutableList.of(-1)));

        verify(prs).identity(argThat(target -> target.access().token().equals("workspace-account-token")
                && target.repository().fullPath().equals("test/p4")), eq(4));
    }

    @Test
    void anotherRepositoryBindingCannotReadTheSavedSource()
    {
        when(hosting.captureRead("p4")).thenReturn(hostingReads.get("p2"));

        assertThatThrownBy(() -> service().start("p3", new BackportChainService.StartRequest("p4", 4, ImmutableList.of("p3"), ImmutableList.of(-1))))
                .isInstanceOfSatisfying(HostingFailure.class, failure -> assertThat(failure.kind()).isEqualTo(HostingFailure.Kind.REVISION_CONFLICT));
        verify(prs, never()).identity(any(), anyInt());
        assertThat(saved).isEmpty();
    }

    private static WorkspaceHostingRead selected(int number, String token)
    {
        HostingInstance instance = new HostingInstance(1, GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com"));
        HostingReadSession session = new HostingReadSession(1, "source-" + number, new HostingAccess(instance, token));
        String path = "test/p" + number;
        HostingRepository repository = new HostingRepository(number, 1, Integer.toString(number), path, URI.create("https://github.com/" + path),
                URI.create("https://github.com/" + path + ".git"), Optional.empty(), Optional.of("main"));
        return new WorkspaceHostingRead(session, repository, "test");
    }

    @Test
    void aTurnThatARuleStartedSavesNoChain()
    {
        var byRule = AgentTurn.accepted(TurnId.random(), source.id(), "rule:issue-rule:issue:41:github.com", new AgentTurnSettings(Optional.empty(), Optional.empty(),
                AgentPermissionPolicy.AUTO, Duration.ofMinutes(5), ImmutableList.of(), Optional.empty(), Optional.empty()), NOW);
        when(turns.findActive(source.id())).thenReturn(Optional.of(byRule));
        assertThatThrownBy(() -> service().save(source.id().toString(), byRule.id(), new Request("x", Optional.empty(), Optional.empty(), ImmutableList.of("p3", "p2"),
                Optional.of(new BackportChainService.SourcePullRequest("p4", 4)), Optional.of(ImmutableList.of(-1, -1))))).hasMessageContaining("automated turn");
    }

    private BackportChainService service()
    {
        return new BackportChainService(chains, workspaces, tasks, turns, related, relationships, repositories, remotes, models,
                integrations(pullRequests(GITHUB, prs, mock(PullRequestWriter.class)), pullRequests(GITLAB, mock(PullRequestContentReader.class),
                        mock(PullRequestWriter.class))), hosting, landed, previews, executions, executionStore, delivery, ciStore, ci,
                Clock.fixed(NOW, ZoneOffset.UTC), git, drafts, pullRequests, ownership, pullRequestTasks, events, early,
                new TaskTurnWords(turns, mock(), turnLogs, mock(), mock(), mock(), mock()));
    }

    private static Workspace workspace(int number)
    {
        var repo = RepoRef.of("test", "p" + number);
        return new Workspace("p" + number, "Project " + number, number, repo, Optional.empty(), Optional.empty(), number, repo, Workspace.Topology.DIRECT,
                "main", "https://github.com/" + repo.fullName() + ".git", Optional.empty(), Optional.empty(), "/tmp/p" + number,
                Optional.of(NOW), Optional.empty(), 0, NOW, NOW, HostingServer.GITHUB_COM);
    }

    private static PullRequestIdentity identity(int number, PullRequestIdentity.State state, String branch)
    {
        var repo = RepoRef.of("test", "p" + number);
        return new PullRequestIdentity(PullRequestRef.of("test", "p" + number, number), "https://github.com/" + repo.fullName() + "/pull/" + number,
                repo, branch, TARGET, repo, "main", BASE, state, false, "test");
    }

    private static CherryPickCommitPreview commit(String sha)
    {
        return new CherryPickCommitPreview(1, sha, BASE, "Fix", "test", NOW, ImmutableList.of("file"),
                false, Optional.empty(), false, ConflictPreview.clean(), Optional.empty());
    }

    private static CherryPickExecution execution(String key, String workspace, String sourceSha, boolean empty)
    {
        var repo = RepoRef.of("test", workspace);
        var item = CherryPickItem.planned(1, sourceSha, BASE, "Fix", Optional.empty(), CherryPickItem.Disposition.TO_CHERRY_PICK);
        var result = CherryPickExecution.create(CherryPickExecutionId.random(), key,
                new CherryPickExecution.Workspace(workspace, repo, repo, sourceSha.equals(P4_SHA) ? "p4" : "p3", "origin", "main", "origin-main",
                        "backport-" + workspace, Path.of("/tmp", workspace, "work"), "codex",
                        Optional.of(RepoRef.of("test", sourceSha.equals(P4_SHA) ? "p4" : "p3")), Optional.of("model"), Optional.of("high")),
                Optional.of(draft(sourceSha)),
                new Range(BASE, sourceSha, BASE), ImmutableList.of(item), false, NOW);
        result = result.withAgentTask(COPYING.toString(), NOW);
        result = empty ? result.recordEmptySkipped(sourceSha, NOW) : result.recordApplied(sourceSha, TARGET, NOW);
        return result.finish(FinishReason.COMPLETED, empty ? "Already present" : "Complete", NOW);
    }

    private static CherryPickExecution.PullRequestDraft draft(String sourceSha)
    {
        return new CherryPickExecution.PullRequestDraft("Backport: Fix projection", "# Description\n\nSource change: " + sourceSha);
    }
}
