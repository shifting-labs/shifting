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
import com.google.common.util.concurrent.Striped;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import io.github.shiftinglabs.shifting.app.agent.RelatedWorkspaceWork;
import io.github.shiftinglabs.shifting.app.agent.TaskTurnWords;
import io.github.shiftinglabs.shifting.app.agent.runtime.ReviewFixTurns;
import io.github.shiftinglabs.shifting.app.cherrypick.CherryPickCommitPreview;
import io.github.shiftinglabs.shifting.app.cherrypick.CherryPickExecutionService;
import io.github.shiftinglabs.shifting.app.cherrypick.CherryPickPreviewService;
import io.github.shiftinglabs.shifting.app.cherrypick.MergedPullRequestResolver;
import io.github.shiftinglabs.shifting.app.cherrypick.PreviewCherryPickRangeCommand;
import io.github.shiftinglabs.shifting.app.cherrypick.StartCherryPickExecutionCommand;
import io.github.shiftinglabs.shifting.app.cherrypick.WorkspacePullRequestService;
import io.github.shiftinglabs.shifting.app.ci.CiAutofixService;
import io.github.shiftinglabs.shifting.app.ci.StartCiAutofixCommand;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceException;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingRead;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRelationships;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRemoteSourceService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.backport.BackportChain;
import io.github.shiftinglabs.shifting.core.backport.BackportChain.Acceptance;
import io.github.shiftinglabs.shifting.core.backport.BackportChain.Hop;
import io.github.shiftinglabs.shifting.core.backport.BackportChain.Route;
import io.github.shiftinglabs.shifting.core.backport.BackportChain.State;
import io.github.shiftinglabs.shifting.core.backport.BackportChainStore;
import io.github.shiftinglabs.shifting.core.backport.EarlyBackport;
import io.github.shiftinglabs.shifting.core.backport.EarlyBackportStore;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickExecution;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickExecutionStore;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickItem;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.UserWords;
import io.github.shiftinglabs.shifting.core.hosting.HostingCapabilities;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestContentReader;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Lock;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.cut;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.ellipsize;
import static io.github.shiftinglabs.shifting.app.utils.Locks.withLock;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkSha;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.core.domain.StableIds.stableId;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;

/** One bounded transition per tick. Existing execution, publication and CI services do the work. */
@Service
public class BackportChainService
{
    private static final Logger log = LoggerFactory.getLogger(BackportChainService.class);
    // How long a pull request read open is trusted while its stored row stays open; a stalled repository sync delays a merge by at most this.
    private static final Duration RECHECK = Duration.ofMinutes(10);
    private static final Pattern BACKPORT = UserWords.asking("@?back-?port\\b|cherry-?pick\\b|port\\b|(?:save|set up|plan|start|create|make|do)\\b[^.!?;]*\\bback-?ports?\\b");

    private final BackportChainStore chains;
    private final EarlyBackportStore early;
    private final TaskTurnWords words;
    private final WorkspaceStore workspaces;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final RelatedWorkspaceWork related;
    private final WorkspaceRelationships relationships;
    private final WorkspaceRepositoryService repositories;
    private final WorkspaceRemoteSourceService remotes;
    private final ModelSettingsService models;
    private final HostingIntegrations integrations;
    private final WorkspaceHostingService hosting;
    private final MergedPullRequestResolver landed;
    private final CherryPickPreviewService previews;
    private final CherryPickExecutionService executions;
    private final CherryPickExecutionStore executionStore;
    private final WorkspacePullRequestService delivery;
    private final CiAutofixStore ciStore;
    private final CiAutofixService ciAutofix;
    private final Clock clock;
    private final GitCommandRunner git;
    private final BackportDrafts drafts;
    private final PullRequestStore pullRequests;
    private final TaskPullRequestOwnership ownership;
    private final PullRequestTaskService pullRequestTasks;
    private final AgentEventService events;
    // ponytail: in memory, so a restart asks the hosting service about each waiting pull request once more.
    private final Map<PullRequestRef, Instant> readOpen = new ConcurrentHashMap<>();
    private final Striped<Lock> locks = Striped.lock(64);
    private final Striped<Lock> requests = Striped.lock(64);

    public BackportChainService(BackportChainStore chains, WorkspaceStore workspaces, AgentTaskStore tasks, AgentTurnStore turns,
            RelatedWorkspaceWork related, WorkspaceRelationships relationships, WorkspaceRepositoryService repositories,
            WorkspaceRemoteSourceService remotes, ModelSettingsService models, HostingIntegrations integrations,
            WorkspaceHostingService hosting, MergedPullRequestResolver landed, CherryPickPreviewService previews,
            CherryPickExecutionService executions, CherryPickExecutionStore executionStore, WorkspacePullRequestService delivery,
            CiAutofixStore ciStore, CiAutofixService ciAutofix, Clock clock, GitCommandRunner git, BackportDrafts drafts, PullRequestStore pullRequests,
            TaskPullRequestOwnership ownership, PullRequestTaskService pullRequestTasks, AgentEventService events, EarlyBackportStore early, TaskTurnWords words)
    {
        this.words = requireNonNull(words, "words is null");
        this.early = requireNonNull(early, "early is null");
        this.chains = requireNonNull(chains, "chains is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.related = requireNonNull(related, "related is null");
        this.relationships = requireNonNull(relationships, "relationships is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.remotes = requireNonNull(remotes, "remotes is null");
        this.models = requireNonNull(models, "models is null");
        this.integrations = requireNonNull(integrations, "integrations is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.landed = requireNonNull(landed, "landed is null");
        this.previews = requireNonNull(previews, "previews is null");
        this.executions = requireNonNull(executions, "executions is null");
        this.executionStore = requireNonNull(executionStore, "executionStore is null");
        this.delivery = requireNonNull(delivery, "delivery is null");
        this.ciStore = requireNonNull(ciStore, "ciStore is null");
        this.ciAutofix = requireNonNull(ciAutofix, "ciAutofix is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.git = requireNonNull(git, "git is null");
        this.drafts = requireNonNull(drafts, "drafts is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.pullRequestTasks = requireNonNull(pullRequestTasks, "pullRequestTasks is null");
        this.events = requireNonNull(events, "events is null");
    }

    public record SourcePullRequest(String workspaceId, int number)
    {
        public SourcePullRequest
        {
            checkText(workspaceId, "workspaceId", 100);
            checkArgument(number > 0, "Choose a positive PR number");
        }
    }

    public record Request(String operationKey, Optional<String> sourceTaskId, Optional<String> chainId, List<String> destinations,
            Optional<SourcePullRequest> sourcePullRequest, Optional<List<Integer>> sourceHops)
    {
        public Request
        {
            checkText(operationKey, "operationKey", 100);
            checkOptionalText(sourceTaskId, "sourceTaskId", 100);
            requireNonNull(sourcePullRequest, "sourcePullRequest is null");
            checkArgument(sourceTaskId.isPresent() != sourcePullRequest.isPresent(), "Choose a source conversation or an existing PR");
            sourceHops = requireNonNull(sourceHops, "sourceHops is null").map(ImmutableList::copyOf);
            checkOptionalText(chainId, "chainId", 100);
            destinations = ImmutableList.copyOf(destinations);
            checkArgument(!destinations.isEmpty() && destinations.size() <= 20, "Choose 1 to 20 destinations");
            destinations.forEach(value -> checkText(value, "destination", 100));
            checkArgument(sourceHops.isEmpty() || sourceHops.orElseThrow().size() == destinations.size(), "Each destination needs a source hop");
        }
    }

    /** A backport chosen in Commits: one pull request of the source workspace and each destination's source hop. */
    public record StartRequest(String sourceWorkspaceId, int number, List<String> destinations, List<Integer> sourceHops)
    {
        public StartRequest
        {
            checkText(sourceWorkspaceId, "sourceWorkspaceId", 100);
            checkArgument(number > 0, "Choose a positive PR number");
            destinations = ImmutableList.copyOf(destinations);
            sourceHops = ImmutableList.copyOf(sourceHops);
            checkArgument(!destinations.isEmpty() && destinations.size() <= 20 && destinations.size() == sourceHops.size(),
                    "Choose 1 to 20 destinations, each with its source hop");
            destinations.forEach(value -> checkText(value, "destination", 100));
        }
    }

    public record BackportDiscovery(String currentWorkspaceId, List<WorkspaceRelationships.BackportWorkspace> workspaces)
    {
        public BackportDiscovery
        {
            workspaces = ImmutableList.copyOf(workspaces);
        }
    }

    public BackportDiscovery discover(String taskId, TurnId turnId)
    {
        var task = requireTurn(taskId, turnId);
        return new BackportDiscovery(task.workspaceId().orElseThrow(), relationships.backportWorkspaces());
    }

    public BackportChain save(String taskId, TurnId turnId, Request request)
    {
        Lock requestLock = requests.get(taskId + ":" + request.operationKey());
        return withLock(requestLock, () -> {
            return saveAccepted(taskId, turnId, request);
        });
    }

    private BackportChain saveAccepted(String taskId, TurnId turnId, Request request)
    {
        AgentTask owner = requireTurn(taskId, turnId);
        String id = request.chainId().orElseGet(() -> stableId(taskId + ":" + request.operationKey()).toString());
        checkArgument(chains.list().stream().filter(chain -> chain.requestingTaskId().equals(Optional.of(taskId)))
                        .filter(chain -> chain.acceptances().stream().anyMatch(acceptance -> acceptance.operationKey().equals(request.operationKey())))
                        .allMatch(chain -> chain.id().equals(id)),
                "This operationKey already belongs to another chain");
        Lock lock = locks.get(id);
        return withLock(lock, () -> {
            requireTurn(taskId, turnId);
            Optional<BackportChain> previous = chains.find(id);
            int offset = previous.map(chain -> chain.hops().size()).orElse(0);
            var parentIndices = request.sourceHops().orElseGet(() -> IntStream.range(0, request.destinations().size())
                    .mapToObj(index -> offset + index - 1).collect(toImmutableList()));
            if (previous.isPresent()) {
                var chain = previous.orElseThrow();
                checkArgument(chain.requestingTaskId().equals(Optional.of(taskId)) && chain.sourceTaskId().equals(request.sourceTaskId()), "Another conversation owns this chain");
                request.sourcePullRequest().ifPresent(value -> checkArgument(chain.source().workspaceId().equals(resolveDestination(value.workspaceId()))
                        && chain.sourcePullRequest().map(PullRequestRef::number).equals(Optional.of(value.number())), "The source PR changed"));
                var accepted = chain.acceptances().stream().filter(value -> value.operationKey().equals(request.operationKey())).findFirst();
                if (accepted.isPresent()) {
                    // Retry defaults are relative to the original extension, not the chain's current length.
                    int start = 0;
                    for (Acceptance acceptance : chain.acceptances()) {
                        if (acceptance.operationKey().equals(request.operationKey())) {
                            break;
                        }
                        start += acceptance.destinations().size();
                    }
                    int first = start;
                    var replayParents = request.sourceHops().orElseGet(() -> IntStream.range(0, request.destinations().size())
                            .mapToObj(index -> first + index - 1).collect(toImmutableList()));
                    checkArgument(accepted.orElseThrow().destinations().equals(request.destinations()) && accepted.orElseThrow().sourceHops().equals(replayParents),
                            "The saved request changed; choose a new operationKey");
                    return chain;
                }
                checkArgument(request.chainId().isPresent(), "The saved request changed");
                validate(chain);
            }
            Optional<AgentTask> source = request.sourceTaskId().map(value -> tasks.find(TaskId.valueOf(value))
                    .orElseThrow(() -> new IllegalArgumentException("Source conversation is unavailable")));
            source.filter(value -> !value.id().equals(owner.id())).ifPresent(value -> {
                checkArgument(related.list(owner.workspaceId().orElseThrow()).stream().anyMatch(link ->
                                taskId.equals(link.sourceTaskId()) && value.id().toString().equals(link.targetTaskId()) && link.purpose().equals("FIX")),
                        "Choose this conversation or its linked fix conversation");
                relationships.requireRelated(owner.workspaceId().orElseThrow(), value.workspaceId().orElseThrow());
            });
            Route sourceRoute = route(source.map(value -> value.workspaceId().orElseThrow())
                    .orElseGet(() -> resolveDestination(request.sourcePullRequest().orElseThrow().workspaceId())));
            // Without one that is open or merged, the chain waits for a pull request on the conversation's own branch.
            Optional<PullRequestRef> sourcePr = request.sourcePullRequest().map(SourcePullRequest::number)
                    .or(() -> source.flatMap(ownership::linkedPullRequest).filter(pr -> !"closed".equalsIgnoreCase(pr.state())).map(PullRequest::number))
                    .map(number -> PullRequestRef.of(sourceRoute.repository().owner(), sourceRoute.repository().repo(), number));
            Optional<PullRequestIdentity> identity = sourcePr.map(pr -> identity(sourceRoute, pr));
            identity.ifPresent(pr -> {
                checkArgument(pr.pullRequest().equals(sourcePr.orElseThrow()) && pr.baseRepository().equals(sourceRoute.repository())
                        && pr.baseBranch().equals(sourceRoute.branch()), "Source PR does not match the selected workspace and branch");
                checkArgument(pr.state() != PullRequestIdentity.State.CLOSED, "Source PR was closed without merging");
            });
            List<Route> earlier = previous.map(chain -> chain.hops().stream().map(Hop::route).collect(toImmutableList())).orElse(ImmutableList.of());
            List<Hop> next = newHops(sourceRoute, earlier, request.destinations(), parentIndices);
            requireNoCopy(sourceRoute, sourcePr, next);
            Acceptance authority = new Acceptance(request.operationKey(), Optional.of(turnId.toString()), request.destinations(), parentIndices);
            if (previous.isPresent()) {
                return chains.save(previous.orElseThrow().append(authority, next, clock.instant()));
            }
            String branch = identity.map(PullRequestIdentity::headBranch).orElseGet(() -> source.orElseThrow().taskWorktree()
                    .orElseThrow(() -> new IllegalArgumentException("Source has no managed branch")).generatedBranch());
            return chains.createOrGet(new BackportChain(id, owner.workspaceId().orElseThrow(), Optional.of(taskId), request.sourceTaskId(), branch,
                    sourceRoute, sourcePr, false, ImmutableList.of(authority), next, State.ACTIVE, Optional.empty(), 0, clock.instant(), clock.instant()));
        });
    }

    /**
     * A click in Commits grants what an accepted @backport turn grants, for exactly this pull request and route: each local
     * cherry-pick, PR publication and the existing CI repair. Repeating the same click returns the same chain.
     */
    public BackportChain start(String workspaceId, StartRequest request)
    {
        checkArgument(workspaces.findById(workspaceId).isPresent(), "Workspace is unavailable");
        String id = stableId("commits:" + workspaceId + ":" + request).toString();
        Lock lock = locks.get(id);
        return withLock(lock, () -> {
            Optional<BackportChain> existing = chains.find(id);
            if (existing.isPresent()) {
                return existing.orElseThrow();
            }
            Route sourceRoute = route(request.sourceWorkspaceId());
            PullRequestRef sourcePr = PullRequestRef.of(sourceRoute.repository().owner(), sourceRoute.repository().repo(), request.number());
            PullRequestIdentity pr = identity(sourceRoute, sourcePr);
            checkArgument(pr.pullRequest().equals(sourcePr) && pr.baseRepository().equals(sourceRoute.repository()) && pr.baseBranch().equals(sourceRoute.branch()),
                    "Backports start from a pull request into %s %s", sourceRoute.repository().fullName(), sourceRoute.branch());
            checkArgument(pr.state() != PullRequestIdentity.State.CLOSED, "Source PR was closed without merging");
            List<Hop> hops = newHops(sourceRoute, ImmutableList.of(), request.destinations(), request.sourceHops());
            requireNoCopy(sourceRoute, Optional.of(sourcePr), hops);
            Acceptance authority = new Acceptance("commits", Optional.empty(), request.destinations(), request.sourceHops());
            return chains.createOrGet(new BackportChain(id, workspaceId, Optional.empty(), Optional.empty(), pr.headBranch(), sourceRoute, Optional.of(sourcePr), false,
                    ImmutableList.of(authority), hops, State.ACTIVE, Optional.empty(), 0, clock.instant(), clock.instant()));
        });
    }

    /** A copy that runs before the merge brings what lands there, too. */
    private void requireNoCopy(Route source, Optional<PullRequestRef> pullRequest, List<Hop> hops)
    {
        hops.stream().filter(hop -> hop.sourceHop() < 0).forEach(hop -> checkArgument(early.list().stream().noneMatch(copy -> copy.state() == EarlyBackport.State.ACTIVE
                        && copy.sourceWorkspaceId().equals(source.workspaceId()) && pullRequest.filter(pr -> pr.number() == copy.number()).isPresent()
                        && copy.targetWorkspaceId().equals(hop.route().workspaceId())),
                "%s copies this pull request already, before its merge; stop that first", hop.route().repository().fullName()));
    }

    private List<Hop> newHops(Route source, List<Route> earlier, List<String> destinations, List<Integer> parents)
    {
        var routes = new ArrayList<>(earlier);
        var next = ImmutableList.<Hop>builder();
        for (int index = 0; index < destinations.size(); index++) {
            int parent = parents.get(index);
            checkArgument(parent >= -1 && parent < routes.size(), "Each hop must use the source PR or an earlier hop");
            Route from = parent < 0 ? source : routes.get(parent);
            Route to = route(resolveDestination(destinations.get(index)));
            requireHop(from, to);
            var model = models.agentModel(AgentModelType.DEVELOPMENT, Optional.of(to.workspaceId()));
            next.add(new Hop(parent, to, model.configId(), Optional.of(model.model()), model.effort(),
                    Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), false, Optional.empty(), false, false, Optional.empty(), Optional.empty()));
            routes.add(to);
        }
        return next.build();
    }

    public List<BackportChain> list(String workspaceId)
    {
        checkArgument(workspaces.findById(workspaceId).isPresent(), "Workspace is unavailable");
        return chains.list().stream().filter(chain -> chain.involves(workspaceId)).collect(toImmutableList());
    }

    public record View(BackportChain chain, String title, String requestingRepository, boolean archived, List<HopStatus> progress) {}

    /**
     * How far a destination has come.
     *
     * @param position the commit being copied, counted from one
     * @param conflicts how many copied commits had a conflict
     * @param ci the newest CI run of the pull request's task
     */
    public record HopStatus(String status, Optional<String> summary, Optional<Integer> position, int commits, int conflicts, Optional<CiAutofixRun> ci) {}

    public View view(BackportChain chain)
    {
        var owner = chain.requestingTaskId().flatMap(id -> tasks.find(TaskId.valueOf(id)));
        var progress = ImmutableList.<HopStatus>builder();
        for (int index = 0; index < chain.hops().size(); index++) {
            var hop = chain.hops().get(index);
            var execution = executionStore.findByIdempotencyKey(chain.executionKey(index));
            var run = hop.taskId().flatMap(id -> ciStore.listByParentTaskId(id).stream().max(comparing(CiAutofixRun::createdAt)));
            List<CherryPickItem> items = execution.map(CherryPickExecution::items).orElse(ImmutableList.of());
            String status = hop.completed() ? hop.noOp() ? "ALREADY_PRESENT" : "MERGED"
                    : hop.pullRequest().isPresent() ? "WAITING_FOR_MERGE"
                    : execution.map(value -> value.status().name()).orElse((hop.landedSource().isPresent() || hop.selection().isPresent()) ? "STARTING" : "WAITING");
            progress.add(new HopStatus(status, run.flatMap(CiAutofixRun::summary).or(() -> execution.flatMap(CherryPickExecution::summary)),
                    execution.flatMap(CherryPickExecution::cursor).map(CherryPickItem::position), items.size(),
                    (int) items.stream().filter(item -> !item.conflictPaths().isEmpty()).count(), run));
        }
        String title = chain.requestingTaskId().isEmpty()
                ? "Backport " + chain.sourcePullRequest().map(PullRequestRef::fullName).orElse(chain.source().repository().fullName())
                : owner.map(AgentTask::title).orElse("Unavailable conversation");
        return new View(chain, title,
                workspaces.findById(chain.workspaceId()).map(workspace -> workspace.monitoredRepository().fullName()).orElse(chain.workspaceId()),
                owner.flatMap(AgentTask::archivedAt).isPresent(), progress.build());
    }

    public BackportChain read(String taskId, TurnId turnId, String id)
    {
        requireTurn(taskId, turnId);
        var chain = require(id);
        checkArgument(chain.requestingTaskId().equals(Optional.of(taskId)), "Another conversation owns this chain");
        return chain;
    }

    public record SelectSource(long version, int hopIndex, String oldest, String newest)
    {
        public SelectSource
        {
            checkArgument(version >= 0, "Invalid chain version");
            checkSha(oldest, "oldest");
            checkSha(newest, "newest");
        }
    }

    /** The existing commit picker supplies explicit user selection; selecting never publishes or starts a child. */
    public BackportChain selectSource(String workspaceId, String id, SelectSource selection)
    {
        Lock lock = locks.get(id);
        return withLock(lock, () -> {
            var chain = owned(workspaceId, id);
            checkState(chain.version() == selection.version() && chain.state() == State.BLOCKED, "Chain changed; reload before selecting commits");
            validate(chain);
            int index = selection.hopIndex();
            checkArgument(index >= 0 && index < chain.hops().size() && chain.ready(index), "Choose a waiting hop whose source is ready");
            var hop = chain.hops().get(index);
            checkState(hop.executionId().isEmpty() && executionStore.findByIdempotencyKey(chain.executionKey(index)).isEmpty(),
                    "This cherry-pick already started; inspect its retained execution");
            Route source = chain.sourceRoute(index);
            var sourcePr = chain.sourcePr(index);
            if (sourcePr.isPresent()) {
                var fresh = read(source, (contents, target) -> contents.merged(target, sourcePr.orElseThrow().number()));
                checkState(fresh.identity().baseRepository().equals(source.repository()) && fresh.identity().baseBranch().equals(source.branch()), "Source PR routing changed");
            }
            else {
                checkState(hop.sourceHop() >= 0 && chain.hops().get(hop.sourceHop()).noOp(), "Wait for the source PR to merge");
            }
            String remote = sourceRemote(chain, hop.route(), source);
            var local = repositories.requireReadyRepository(hop.route().workspaceId());
            var preview = previews.preview(new PreviewCherryPickRangeCommand(local.repository(), local.workspaceId(), OptionalLong.of(source.repositoryId()),
                    remote, selection.oldest() + "^", selection.newest(), hop.route().remote(), hop.route().branch()));
            var ancestry = git.run(local.repository(), "merge-base", "--is-ancestor", preview.sourceTipSha(), "refs/remotes/" + remote + "/" + source.branch());
            checkState(ancestry.successful() && !ancestry.truncated(), "Selected commits are not landed on the source branch; synchronize it first");
            var selected = new BackportChain.Selection(preview.sourceBaseSha(), preview.sourceTipSha(),
                    preview.commits().stream().map(CherryPickCommitPreview::sourceSha).collect(toImmutableList()), clock.instant());
            return chains.save(chain.withHop(index, hop.withSelection(selected), clock.instant()).withState(State.BLOCKED,
                    Optional.of("Selected " + selected.commits().size() + " landed commits. Resume to continue the saved route."), clock.instant()));
        });
    }

    public BackportChain stop(String workspaceId, String id)
    {
        // Revoke before waiting for an in-flight push or child dispatch. Each later action reads this flag again.
        for (int attempt = 0; attempt < 8; attempt++) {
            var chain = owned(workspaceId, id);
            if (chain.state() == State.COMPLETED || chain.state() == State.STOPPED || chain.state() == State.STOPPING) {
                return chain;
            }
            try {
                return chains.save(chain.withState(State.STOPPING, Optional.of("Stopping chain-owned work; branches and PRs are kept."), clock.instant()));
            }
            catch (RuntimeException failure) {
                if (require(id).version() == chain.version()) {
                    throw failure;
                }
            }
        }
        throw new IllegalStateException("Chain changed while stopping; retry Stop");
    }

    public BackportChain resume(String workspaceId, String id)
    {
        Lock lock = locks.get(id);
        return withLock(lock, () -> {
            var chain = owned(workspaceId, id);
            checkArgument(chain.state() == State.BLOCKED || chain.state() == State.STOPPED, "This chain is not paused");
            validate(chain);
            var resumed = chain;
            for (int index = 0; index < chain.hops().size(); index++) {
                Hop hop = chain.hops().get(index);
                if (hop.executionId().isEmpty() && !hop.completed()) {
                    // A step that has not started takes the destination's current agent, so changing it and resuming takes effect.
                    var model = models.agentModel(AgentModelType.DEVELOPMENT, Optional.of(hop.route().workspaceId()));
                    resumed = resumed.withHop(index, hop.withAgent(model.configId(), Optional.of(model.model()), model.effort()), clock.instant());
                }
            }
            return chains.save(resumed.withState(State.ACTIVE, Optional.empty(), clock.instant()));
        });
    }

    public void advance(String id)
    {
        Lock lock = locks.get(id);
        if (!lock.tryLock()) {
            return;
        }
        try {
            BackportChain chain = require(id);
            if (chain.state() == State.STOPPING) {
                cancelChildren(chain);
                chains.save(chain.withState(State.STOPPED, Optional.of("Stopped. Existing work and PRs are kept."), clock.instant()));
                return;
            }
            if (chain.state() != State.ACTIVE) {
                return;
            }
            try {
                validate(chain);
                advance(chain);
                var current = require(id);
                if (current.version() == chain.version()) {
                    chains.save(current.withState(current.state(), current.reason(), clock.instant()));
                }
            }
            catch (RuntimeException failure) {
                var current = require(id);
                if (current.state() == State.ACTIVE) {
                    String message = Optional.ofNullable(failure.getMessage()).orElse("Backport needs attention");
                    try {
                        chains.save(current.withState(State.BLOCKED, Optional.of(cut(message, 2000)), clock.instant()));
                    }
                    catch (RuntimeException conflict) {
                        if (require(id).state() == State.ACTIVE) {
                            throw conflict;
                        }
                        // Stop can win after the read above; leave its durable revocation intact.
                    }
                }
            }
        }
        finally {
            lock.unlock();
        }
    }

    /** Takes the first step any ready hop has now; one that still waits lets the next hop try. */
    private void advance(BackportChain chain)
    {
        if (chain.sourcePullRequest().isEmpty()) {
            findSource(chain);
            return;
        }
        for (int index = 0; index < chain.hops().size(); index++) {
            if (chain.ready(index) && advanceHop(chain, index)) {
                return;
            }
        }
        if (chain.hops().stream().allMatch(Hop::completed)) {
            chains.save(chain.withState(State.COMPLETED, Optional.empty(), clock.instant()));
        }
    }

    /** Keeps the pull request the source conversation published; until there is one, the conversation must still be able to publish it. */
    private void findSource(BackportChain chain)
    {
        Route route = chain.source();
        var matches = read(route, (contents, target) -> contents.identitiesByHead(target, route.pushRepository(), chain.sourceBranch()));
        checkState(matches.size() <= 1, "Several PRs match the source conversation; choose its intended published PR first");
        if (matches.isEmpty()) {
            TaskId source = TaskId.valueOf(chain.sourceTaskId().orElseThrow());
            checkState(tasks.find(source).isPresent(), "Source conversation is unavailable");
            var sourceTurns = turns.list(source);
            if (!sourceTurns.isEmpty()) {
                var latest = sourceTurns.getLast();
                checkState(latest.state() == TurnState.ACCEPTED || latest.state() == TurnState.RUNNING
                                || latest.state() == TurnState.COMPLETED,
                        "The source conversation stopped before publishing. Continue there, then resume this chain.");
            }
            return;
        }
        var pr = matches.getFirst();
        verifyPr(route, chain.sourceBranch(), pr);
        checkState(pr.state() != PullRequestIdentity.State.CLOSED, "Source PR was closed without merging");
        chains.save(chain.withSource(pr.pullRequest(), clock.instant()));
    }

    /** Takes a ready hop's next step; false while it waits for something else. */
    private boolean advanceHop(BackportChain chain, int index)
    {
        Hop hop = chain.hops().get(index);
        if (hop.landedSource().isEmpty() && hop.selection().isEmpty()) {
            return takeSource(chain, index);
        }
        var saved = executionStore.findByIdempotencyKey(chain.executionKey(index));
        if (hop.executionId().isEmpty()) {
            saved.ifPresentOrElse(execution -> adopt(chain, index, execution), () -> startCherryPick(chain, index));
            return true;
        }
        var execution = saved.orElseThrow(() -> new IllegalStateException("Backport execution is unavailable"));
        verifyExecution(chain, index, execution);
        // One that paused asks the user in its own conversation, and goes on with the answer.
        if (execution.status() != CherryPickExecution.Status.FINISHED) {
            return false;
        }
        checkState(execution.finishReason().orElseThrow() == CherryPickExecution.FinishReason.COMPLETED,
                execution.summary().orElse("Cherry-pick stopped; inspect its retained work"));
        if (execution.items().stream().noneMatch(item -> item.result() == CherryPickItem.Result.APPLIED)) {
            finishAsAlreadyPresent(chain, index);
            return true;
        }
        if (hop.pullRequest().isEmpty()) {
            publish(chain, index);
            return true;
        }
        return followPublished(chain, index, execution);
    }

    /** Keeps the commits the hop's source pull request landed, once it has merged. */
    private boolean takeSource(BackportChain chain, int index)
    {
        Hop hop = chain.hops().get(index);
        Route source = chain.sourceRoute(index);
        PullRequestRef pullRequest = chain.sourcePr(index)
                .orElseThrow(() -> new IllegalStateException("Select landed commits in the previous destination to continue after its no-op."));
        boolean merged = merged(source, pullRequest, "Source PR was closed without merging", pr -> {
            if (hop.sourceHop() < 0 && chain.sourceTaskId().isEmpty()) {
                checkState(pr.pullRequest().equals(pullRequest) && pr.baseRepository().equals(source.repository())
                        && pr.baseBranch().equals(source.branch()), "Source PR routing changed");
                return;
            }
            String branch = hop.sourceHop() < 0 ? chain.sourceBranch() : executionStore.findByIdempotencyKey(chain.executionKey(hop.sourceHop()))
                    .orElseThrow(() -> new IllegalStateException("Previous execution is unavailable")).workspace().workBranch();
            verifyPr(source, branch, pr);
        });
        if (!merged) {
            return false;
        }
        var current = hop.sourceHop() < 0 && !chain.sourceMerged() ? chains.save(chain.withSourceMerged(clock.instant())) : chain;
        chains.save(current.withHop(index, hop.withSource(landed.resolve(source.workspaceId(), source.remote(), pullRequest)), clock.instant()));
        return true;
    }

    /** Takes up a cherry-pick an earlier tick started, whose answer was lost before the chain could keep it. */
    private void adopt(BackportChain chain, int index, CherryPickExecution execution)
    {
        verifyExecution(chain, index, execution);
        chains.save(chain.withHop(index, chain.hops().get(index).withExecution(execution.id().toString()), clock.instant()));
    }

    private void startCherryPick(BackportChain chain, int index)
    {
        Hop hop = chain.hops().get(index);
        Route source = chain.sourceRoute(index);
        String remote = sourceRemote(chain, hop.route(), source);
        var local = repositories.requireReadyRepository(hop.route().workspaceId());
        var command = new PreviewCherryPickRangeCommand(local.repository(), local.workspaceId(), OptionalLong.of(source.repositoryId()),
                remote, hop.sourceBaseSha(), hop.sourceTipSha(), hop.route().remote(), hop.route().branch());
        var preview = hop.selection().isPresent() ? previews.preview(command) : previews.preview(command, hop.landedSource().orElseThrow());
        checkState(preview.commits().stream().map(CherryPickCommitPreview::sourceSha).collect(toImmutableList())
                .equals(hop.sourceCommits()), "The selected source changed");
        var plan = new BackportChain.Plan(preview.targetSha(), drafts.create(chain, index, local.repository(), preview));
        var planned = chains.save(chain.withHop(index, hop.withPlan(plan), clock.instant()));
        requireActive(planned.id());
        validate(planned);
        var execution = executions.start(new StartCherryPickExecutionCommand(preview.previewId(), preview.sourceBaseSha(),
                preview.sourceTipSha(), preview.targetSha(), ImmutableList.of(), hop.laneId(), hop.model(), hop.effort(), planned.executionKey(index),
                plan.draft(), false),
                local.workspaceId(), local.repository(), new RepositoryIdentity(local.selectedRepository().owner(), local.selectedRepository().repo()));
        chains.save(planned.withHop(index, planned.hops().get(index).withExecution(execution.id().toString()), clock.instant()));
    }

    /** Ends a hop whose every commit was in its destination before. With no pull request to copy from, a hop after it needs the user's choice. */
    private void finishAsAlreadyPresent(BackportChain chain, int index)
    {
        var finished = chain.withHop(index, chain.hops().get(index).finish(true), clock.instant());
        if (chain.hops().stream().anyMatch(value -> value.sourceHop() == index)) {
            finished = finished.withState(State.BLOCKED, Optional.of("Already present in this destination. Select its landed commits to continue to the next repository."),
                    clock.instant());
        }
        chains.save(finished);
    }

    private void publish(BackportChain chain, int index)
    {
        Hop hop = chain.hops().get(index);
        boolean uncertain = hop.publicationAttempted();
        if (!uncertain) {
            chains.save(chain.withHop(index, hop.publishing(), clock.instant()));
        }
        int published = delivery.deliverChain(chain.id(), index, uncertain);
        // A hop after a destination that had the change already copies the commits the user chose, and no pull request.
        chain.sourcePr(index).ifPresent(source -> ownership.cameFrom(hop.route().workspaceId(), published, chain.sourceRoute(index).workspaceId(), source.number()));
        var current = require(chain.id());
        chains.save(current.withHop(index, current.hops().get(index).withPullRequest(
                PullRequestRef.of(hop.route().repository().owner(), hop.route().repository().repo(), published)), clock.instant()));
    }

    /** Ends the hop once its own pull request has merged. Until then the pull request's task has it: its repairs, the user's messages and what needs them. */
    private boolean followPublished(BackportChain chain, int index, CherryPickExecution execution)
    {
        Hop hop = chain.hops().get(index);
        if (merged(hop.route(), hop.pullRequest().orElseThrow(), "Backport PR was closed without merging",
                pr -> verifyPr(hop.route(), execution.workspace().workBranch(), pr))) {
            chains.save(chain.withHop(index, hop.finish(false), clock.instant()));
            return true;
        }
        if (hop.taskId().isEmpty()) {
            openTask(chain, index, execution);
            return true;
        }
        return false;
    }

    /**
     * Gives the published pull request its one task, with the CI repairs the chain was granted. Every step finds what an earlier try left, so a
     * failure before the hop is saved only repeats them.
     */
    private void openTask(BackportChain chain, int index, CherryPickExecution execution)
    {
        Hop hop = chain.hops().get(index);
        String workspaceId = hop.route().workspaceId();
        PullRequestRef published = hop.pullRequest().orElseThrow();
        Optional<String> report = report(execution);
        stopDetachedCi(execution);
        AgentTask task = pullRequestTasks.assign(workspaceId, hop.route().repository().fullName(), published.number(), false, hop.model()
                .map(model -> new PullRequestTaskService.Launch(hop.laneId(), model, hop.effort(), Optional.of(AutomationLevel.CI_FIX), report)));
        requireActive(chain.id());
        PullRequestIdentity pr = identity(hop.route(), published);
        AgentLaneId lane = task.defaults().developmentAutomation().flatMap(DevelopmentAutomation::ciLaneId).orElse(task.laneId());
        ciAutofix.startDevelopment(new StartCiAutofixCommand(workspaceId, published.number(), lane, "development-ci:" + task.id() + ":" + published.number() + ":" + pr.headSha()),
                task.id(), pr, clock.instant());
        chains.save(chain.withHop(index, hop.withTask(task.id().toString(), report), clock.instant()));
    }

    /** What the agent said in each turn it solved a conflict in; none when every commit applied cleanly, or its conversation is gone. */
    private Optional<String> report(CherryPickExecution execution)
    {
        Map<TurnId, String> answers = new LinkedHashMap<>();
        try {
            execution.agentTaskId().map(TaskId::valueOf).map(id -> events.readMarked(id, EnumSet.of(LogMark.ANSWER))).orElse(ImmutableList.of())
                    .forEach(event -> event.rootAnswer().ifPresent(answer -> answers.put(event.turnId().orElseThrow(), answer.strip())));
        }
        catch (RuntimeException failure) {
            log.warn("Cannot read what the agent of execution {} said", execution.id(), failure);
        }
        String said = String.join("\n\n", answers.values()).strip();
        return said.isEmpty() ? Optional.empty() : Optional.of(ellipsize(said, Hop.MAXIMUM_REPORT));
    }

    /** Released versions watched a backport's checks with a run no task owned, which keeps every task off the branch. */
    private void stopDetachedCi(CherryPickExecution execution)
    {
        ciStore.findByIdempotencyKey("cherry-pick-delivery-ci:" + execution.id()).ifPresent(run -> ciAutofix.release(run.id(), "The pull request's own task took over its checks"));
    }

    /**
     * Whether {@code pullRequest} has merged, which the hosting service is asked unless it was open a moment ago.
     *
     * @param closed why the chain stops when it was closed instead
     * @param verify refuses a pull request that is not the one the chain waits for
     */
    private boolean merged(Route route, PullRequestRef pullRequest, String closed, Consumer<PullRequestIdentity> verify)
    {
        if (stillOpen(route, pullRequest)) {
            return false;
        }
        var pr = identity(route, pullRequest);
        verify.accept(pr);
        checkState(pr.state() != PullRequestIdentity.State.CLOSED, closed);
        if (pr.state() != PullRequestIdentity.State.MERGED) {
            readOpen.put(pullRequest, clock.instant());
            return false;
        }
        // Siblings that copy the same pull request read it afresh rather than trust the stored row the sync has not updated yet.
        readOpen.remove(pullRequest);
        return true;
    }

    /**
     * Whether the hosting service said {@code pullRequest} was open within {@link #RECHECK} and its stored row, which the repository sync
     * updates, still says so. Chains advance every few seconds, and asking the hosting service each time would spend its rate limit on waiting.
     */
    private boolean stillOpen(Route route, PullRequestRef pullRequest)
    {
        return Optional.ofNullable(readOpen.get(pullRequest)).filter(read -> read.isAfter(clock.instant().minus(RECHECK))).isPresent()
                && workspaces.findHostingRepositoryId(route.workspaceId()).flatMap(id -> pullRequests.findByHostingRepository(id, pullRequest.number()))
                        .filter(row -> row.state().equals("open")).isPresent();
    }

    private PullRequestIdentity identity(Route route, PullRequestRef pullRequest)
    {
        return read(route, (contents, target) -> contents.identity(target, pullRequest.number()));
    }

    private <T> T read(Route route, BiFunction<PullRequestContentReader, HostingTarget, T> remote)
    {
        WorkspaceHostingRead selected = hosting.captureRead(route.workspaceId());
        if (!selected.repository().remoteId().equals(Long.toString(route.repositoryId()))) {
            throw new HostingFailure(HostingFailure.Kind.REVISION_CONFLICT, "Backport workspace repository changed; refresh the accepted route");
        }
        return remote.apply(integrations.of(selected.target()).contents(), selected.target());
    }

    private String sourceRemote(BackportChain chain, Route target, Route source)
    {
        var current = remotes.list(target.workspaceId());
        var found = current.stream().filter(remote -> remote.url().equalsIgnoreCase(source.sourceUrl())
                || remote.url().equalsIgnoreCase(source.sourceUrl() + ".git") || (remote.url() + ".git").equalsIgnoreCase(source.sourceUrl())).findFirst();
        if (found.isPresent()) {
            return found.orElseThrow().name();
        }
        String name = "backport-" + source.repositoryId();
        checkState(current.stream().noneMatch(remote -> remote.name().equals(name)), "Backport remote names another repository");
        checkState(require(chain.id()).state() == chain.state(), "Chain state changed");
        requireHop(source, target);
        remotes.add(target.workspaceId(), name, source.sourceUrl());
        return name;
    }

    private void verifyExecution(BackportChain chain, int index, CherryPickExecution execution)
    {
        var hop = chain.hops().get(index);
        checkState(execution.startIdempotencyKey().equals(chain.executionKey(index))
                        && execution.workspace().workspaceId().equals(hop.route().workspaceId())
                        && execution.workspace().repository().equals(hop.route().repository())
                        && execution.workspace().physicalRepository().equals(hop.route().pushRepository())
                        && execution.workspace().targetBranch().equals(hop.route().branch())
                        && execution.workspace().laneId().equals(hop.laneId())
                        && execution.workspace().model().equals(hop.model()) && execution.workspace().effort().equals(hop.effort())
                        && execution.workspace().targetRemote().equals(hop.route().remote())
                        && execution.workspace().sourceRepository().equals(Optional.of(chain.sourceRoute(index).repository()))
                        && execution.range().initialTargetSha().equals(hop.plan().orElseThrow().targetSha())
                        && execution.pullRequestDraft().equals(hop.plan().map(BackportChain.Plan::draft))
                        && execution.items().stream().noneMatch(item -> item.disposition() == CherryPickItem.Disposition.USER_SKIPPED)
                        && execution.range().sourceBaseSha().equals(hop.sourceBaseSha())
                        && execution.range().sourceTipSha().equals(hop.sourceTipSha())
                        && execution.items().stream().map(CherryPickItem::sourceSha).collect(toImmutableList()).equals(hop.sourceCommits()),
                "Saved execution differs from the accepted backport");
        checkState(hop.executionId().isEmpty() || hop.executionId().orElseThrow().equals(execution.id().toString()), "Backport execution identity changed");
    }

    private static void verifyPr(Route route, String branch, PullRequestIdentity pr)
    {
        checkState(pr.baseRepository().equals(route.repository()) && pr.baseBranch().equals(route.branch())
                        && pr.headRepository().equals(route.pushRepository()) && pr.headBranch().equals(branch),
                "Published PR does not match the conversation or accepted route");
    }

    private void cancelChildren(BackportChain chain)
    {
        for (int index = 0; index < chain.hops().size(); index++) {
            executionStore.findByIdempotencyKey(chain.executionKey(index)).ifPresent(execution -> {
                if (execution.status() != CherryPickExecution.Status.FINISHED) {
                    executions.cancel(execution.id(), execution.workspace().workspaceId());
                }
                stopDetachedCi(execution);
            });
            Hop hop = chain.hops().get(index);
            if (!hop.completed()) {
                // The task may exist without the hop naming it, when Stop came while it was being opened.
                hop.pullRequest().flatMap(pr -> pullRequestTasks.find(hop.route().workspaceId(), hop.route().repository().fullName(), pr.number()))
                        .ifPresent(task -> ciAutofix.stopDevelopment(task.id()));
            }
        }
    }

    private AgentTask requireTurn(String taskId, TurnId turnId)
    {
        var task = related.eligible(taskId).orElseThrow(() -> new IllegalArgumentException("Requesting conversation is unavailable"));
        var turn = turns.findActive(task.id()).filter(value -> value.id().equals(turnId) && value.cancellationRequestedAt().isEmpty())
                .orElseThrow(() -> new IllegalArgumentException("The requesting turn is no longer active"));
        checkArgument(turn.developmentOrigin().isEmpty() && !turn.idempotencyKey().equals("related-work:" + taskId) && !ReviewFixTurns.isFixTurn(turn)
                        && !words.beganWithOthersWords(turn),
                "An automated turn cannot authorize a chain");
        // A chain publishes in other repositories. A task that may not even publish its own work often works on what somebody else wrote.
        checkArgument(task.defaults().developmentAutomation().filter(automation -> !automation.level().includes(AutomationLevel.DRAFT_PR)).isEmpty()
                        || words.said(task.id()).stream().anyMatch(said -> UserWords.asksFor(said, BACKPORT)),
                "The user has not asked for a backport in this task. Ask them, and save it once they say so");
        return task;
    }

    private void requireActive(String id)
    {
        checkState(require(id).state() == State.ACTIVE, "Chain is stopped or blocked");
    }

    private void validate(BackportChain chain)
    {
        checkState(workspaces.findById(chain.workspaceId()).isPresent(), "Requesting workspace is unavailable");
        checkState(chain.source().equals(route(chain.source().workspaceId())), "Source workspace routing changed");
        for (int index = 0; index < chain.hops().size(); index++) {
            requireHop(chain.sourceRoute(index), chain.hops().get(index).route());
        }
    }

    private void requireHop(Route source, Route destination)
    {
        checkState(source.equals(route(source.workspaceId())) && destination.equals(route(destination.workspaceId())), "Workspace routing changed");
        relationships.requireRelated(destination.workspaceId(), source.workspaceId());
        checkArgument(relationships.list(destination.workspaceId()).stream()
                        .anyMatch(link -> link.workspaceId().equals(source.workspaceId()) && link.kind() == WorkspaceRelationships.Kind.FORK),
                "Each destination must list its source as a Fork");
        relationships.requireTransferAllowed(source.repository(), destination.repository());
    }

    private String resolveDestination(String selector)
    {
        if (workspaces.findById(selector).isPresent()) {
            return selector;
        }
        var matches = workspaces.findAllRetained().stream()
                .filter(workspace -> integrations.of(workspace.server()).capabilities().forkWorkflows())
                .filter(workspace -> workspace.monitoredRepository().fullName().equalsIgnoreCase(selector) && workspaces.isWatched(workspace.id()))
                .collect(toImmutableList());
        checkArgument(matches.size() == 1, "Choose an available destination workspace ID or an unambiguous owner/repository: %s", selector);
        return matches.getFirst().id();
    }

    private Route route(String workspaceId)
    {
        checkState(workspaces.isWatched(workspaceId), "A route workspace is unavailable");
        return Route.of(WorkspaceException.requireFeature(workspaces, integrations, workspaceId, HostingCapabilities::forkWorkflows));
    }

    private BackportChain owned(String workspaceId, String id)
    {
        var chain = require(id);
        checkArgument(chain.workspaceId().equals(workspaceId), "Another workspace owns this chain");
        return chain;
    }

    private BackportChain require(String id)
    {
        return chains.find(id).orElseThrow(() -> new IllegalArgumentException("Backport chain is unavailable"));
    }
}
