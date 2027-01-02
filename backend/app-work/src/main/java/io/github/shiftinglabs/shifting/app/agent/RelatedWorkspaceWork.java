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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Striped;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.QueueAgentInputCommand;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentUnitOfWork;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.access.RepositoryDisclosure;
import io.github.shiftinglabs.shifting.app.agent.runtime.ReviewFixTurns;
import io.github.shiftinglabs.shifting.app.discussion.TaskArchiveHold;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.items.HeldSources;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.JsonSettings;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceOperationLocks;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRelationships;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.UserWords;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.Lock;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.SentWords.untyped;
import static io.github.shiftinglabs.shifting.app.utils.Locks.withLock;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.isSha;
import static java.util.Objects.requireNonNull;

/** Saves request links; task, turn, worktree and delivery services remain the execution authority. */
@Service
public class RelatedWorkspaceWork
        implements TaskArchiveHold
{
    private static final String PREFIX = "workspace.linked-work.";
    private static final String SOURCE = "linked-work.source.";
    private static final String READ_FIRST = "This conversation read something that the other repository may not use. Read the request before you start it.";

    /** How the user asks for work of its own, as with the composer's @split-work. */
    private static final Pattern OWN_TASK = UserWords.asking("@split-work\\b|(?:split|spin)\\b|(?:create|start|open|make)\\b[^.!?;]*\\b(?:tasks?|prs?|pull requests?)\\b"
            + "|(?:drive|land|take over)\\b");

    private final AppSettingsStore settings;
    private final AgentUnitOfWork unitOfWork;
    private final ObjectMapper mapper;
    private final WorkspaceRelationships relationships;
    private final WorkspaceRepositoryService repositories;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final AgentApprovalStore approvals;
    private final TaskLogStore logs;
    private final AgentReviewStore reviews;
    private final InteractiveAgentTaskCreator creator;
    private final AgentTurnService turnService;
    private final AgentTaskService taskService;
    private final ModelSettingsService models;
    private final AppSettingsService appSettings;
    private final GitCommandRunner git;
    private final InteractiveTaskNaming naming;
    private final TaskPullRequestOwnership ownership;
    private final PullRequestService pullRequests;
    private final PullRequestTaskService pullRequestTasks;
    private final ObjectProvider<HeldSources> held;
    private final RepositoryDisclosure disclosure;
    private final TaskTurnWords words;
    private final Striped<Lock> requests = Striped.lock(64);

    public RelatedWorkspaceWork(AppSettingsStore settings, AgentUnitOfWork unitOfWork, ObjectMapper mapper, WorkspaceRelationships relationships,
            WorkspaceRepositoryService repositories, AgentTaskStore tasks, AgentTurnStore turns, AgentApprovalStore approvals,
            TaskLogStore logs, AgentReviewStore reviews, InteractiveAgentTaskCreator creator, AgentTurnService turnService,
            AgentTaskService taskService, ModelSettingsService models, AppSettingsService appSettings, GitCommandRunner git, InteractiveTaskNaming naming,
            TaskPullRequestOwnership ownership, PullRequestService pullRequests, PullRequestTaskService pullRequestTasks, ObjectProvider<HeldSources> held,
            RepositoryDisclosure disclosure, TaskTurnWords words)
    {
        this.settings = requireNonNull(settings, "settings is null");
        this.unitOfWork = requireNonNull(unitOfWork, "unitOfWork is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.relationships = requireNonNull(relationships, "relationships is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.logs = requireNonNull(logs, "logs is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.creator = requireNonNull(creator, "creator is null");
        this.turnService = requireNonNull(turnService, "turnService is null");
        this.taskService = requireNonNull(taskService, "taskService is null");
        this.models = requireNonNull(models, "models is null");
        this.appSettings = requireNonNull(appSettings, "appSettings is null");
        this.git = requireNonNull(git, "git is null");
        this.naming = requireNonNull(naming, "naming is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.pullRequestTasks = requireNonNull(pullRequestTasks, "pullRequestTasks is null");
        // What a task came from is told by its links, some of which are kept here.
        this.held = requireNonNull(held, "held is null");
        this.disclosure = requireNonNull(disclosure, "disclosure is null");
        this.words = requireNonNull(words, "words is null");
    }

    public enum Purpose { INVESTIGATE, FIX }

    /** Why a task stopped waiting for its split's merge: MERGED and CONTINUED ran it again, CLOSED and STOPPED did not. */
    public enum WaitEnd { MERGED, CONTINUED, CLOSED, STOPPED }

    public record Ended(WaitEnd reason, Instant at) {}

    /** What a suggestion's card lets the user change before Start task: the agent, whether this task waits, and the request itself. */
    public record Choice(AgentLaneId laneId, String model, Optional<String> effort, boolean waits, String question)
    {
        public Choice
        {
            requireNonNull(laneId, "laneId is null");
            checkText(model, "model");
            requireNonNull(effort, "effort is null");
            checkText(question, "question");
        }
    }

    /** {@code pullRequest}: one of the user's open pull requests in this repository, which a fix split takes over instead of opening its own. */
    public record Request(String operationKey, String workspaceId, Purpose purpose, String question, Optional<String> commit, Optional<String> revision,
            Optional<Integer> pullRequest)
    {
        public Request
        {
            checkText(operationKey, "operationKey", 100);
            checkText(workspaceId, "workspaceId", 100);
            checkText(question, "question", 16_000);
            requireNonNull(purpose, "purpose is null");
            requireNonNull(commit, "commit is null");
            requireNonNull(revision, "revision is null");
            checkArgument((purpose == Purpose.INVESTIGATE) == commit.isPresent(), "Investigation requires an exact commit; fixes use the normal development branch");
            commit.ifPresent(value -> checkArgument(isSha(value), "Commit must be a full SHA"));
            revision.ifPresent(value -> checkArgument(!value.isBlank() && value.length() <= 200, "Revision label must contain 1 to 200 characters"));
            requireNonNull(pullRequest, "pullRequest is null");
            pullRequest.ifPresent(number -> checkArgument(purpose == Purpose.FIX && number > 0, "Only a fix takes over a pull request, named by its number"));
        }
    }

    /**
     * {@code kind} is empty for work split into its own task in the source's workspace, which is related to nothing. A suggested link
     * starts nothing until the user's click; {@code declinedAt} is their Not now, which a later click overrides. A split that
     * {@code waits} holds its source task until the split's pull request merges, then runs it again.
     */
    public record Link(String sourceTaskId, String sourceTurnId, String targetTaskId, Request request, String repository,
            Optional<WorkspaceRelationships.Kind> kind, AgentLaneId laneId, AgentTaskDefaults defaults, Instant createdAt, Optional<String> failure,
            Optional<Instant> suggestedAt, Optional<Instant> declinedAt, boolean waits, Optional<Ended> waitEnded)
    {
        Link withFailure(Optional<String> failure)
        {
            return new Link(sourceTaskId, sourceTurnId, targetTaskId, request, repository, kind, laneId, defaults, createdAt, failure, suggestedAt, declinedAt,
                    waits, waitEnded);
        }

        Link withDeclinedAt(Optional<Instant> declinedAt)
        {
            return new Link(sourceTaskId, sourceTurnId, targetTaskId, request, repository, kind, laneId, defaults, createdAt, failure, suggestedAt, declinedAt,
                    waits, waitEnded);
        }

        /** The user's choices on a suggestion's card before they start it. */
        Link chosen(Choice choice)
        {
            AgentTaskDefaults chosen = new AgentTaskDefaults(Optional.of(choice.model()), choice.effort(), AgentPermissionPolicy.AUTO);
            Request edited = new Request(request.operationKey(), request.workspaceId(), request.purpose(), choice.question(), request.commit(), request.revision(),
                    request.pullRequest());
            return new Link(sourceTaskId, sourceTurnId, targetTaskId, edited, repository, kind, choice.laneId(),
                    defaults.developmentAutomation().map(chosen::withDevelopmentAutomation).orElse(chosen), createdAt, failure, suggestedAt, Optional.empty(),
                    choice.waits(), waitEnded);
        }

        Link withTarget(String targetTaskId)
        {
            return new Link(sourceTaskId, sourceTurnId, targetTaskId, request, repository, kind, laneId, defaults, createdAt, failure, suggestedAt, declinedAt,
                    waits, waitEnded);
        }

        Link withRepository(String repository)
        {
            return new Link(sourceTaskId, sourceTurnId, targetTaskId, request, repository, kind, laneId, defaults, createdAt, failure, suggestedAt, declinedAt,
                    waits, waitEnded);
        }

        Link withWaitEnded(Ended ended)
        {
            return new Link(sourceTaskId, sourceTurnId, targetTaskId, request, repository, kind, laneId, defaults, createdAt, failure, suggestedAt, declinedAt,
                    waits, Optional.of(ended));
        }
    }

    public record View(String sourceWorkspaceId, String sourceRepository, String sourceTaskId, String sourceTitle, String sourceTurnId, String targetTaskId,
            String targetWorkspaceId, String targetTitle, String repository, String kind, String purpose, String question,
            String revision, Optional<String> commit, String state, Optional<String> turnId, Optional<String> result, Optional<String> limitation,
            Instant createdAt, boolean archived, Optional<String> direction, Optional<LinkedPullRequest> sourcePullRequest, Optional<LinkedPullRequest> pullRequest,
            String linkId, boolean waits, boolean waiting, Optional<WaitEnd> waitEnd) {}

    /** A task's pull request as stored; checks and description come from the stored detail, absent until it was read once. */
    public record LinkedPullRequest(int number, String title, String state, boolean draft, Optional<Checks> checks, Optional<String> body) {}

    /** Skipped also counts cancelled and neutral runs: neither passes nor blocks. */
    public record Checks(int passed, int failed, int pending, int skipped) {}

    private record Destination(String repository, Path checkout, Optional<WorkspaceRelationships.Kind> kind) {}

    /**
     * The agent asks for this work, not the user, so it can reach no further than the scope the user accepted for the task
     * it came from: the saved settings, held to that task's level. A fix still opens its own draft PR when the saved settings do,
     * even from a task that only commits, such as one on someone else's pull request.
     */
    private DevelopmentAutomation withinSource(DevelopmentAutomation saved, String sourceTaskId)
    {
        AutomationLevel source = tasks.find(TaskId.valueOf(sourceTaskId)).flatMap(task -> task.defaults().developmentAutomation())
                .map(DevelopmentAutomation::level).filter(level -> level.includes(AutomationLevel.DRAFT_PR)).orElse(AutomationLevel.DRAFT_PR);
        return saved.level().includes(source) ? new DevelopmentAutomation(saved.autoCommit(), source, saved.ciLaneId()) : saved;
    }

    public Optional<AgentTask> eligible(String taskId)
    {
        return tasks.find(TaskId.valueOf(taskId)).filter(task -> task.interactive() && task.state() == TaskState.OPEN
                && task.workspaceId().isPresent() && task.worktreeRemovedAt().isEmpty())
                .filter(task -> reviews.findReviewByTask(taskId).isEmpty());
    }

    public View start(String sourceTaskId, TurnId acceptedTurn, Request request)
    {
        return start(sourceTaskId, acceptedTurn, request, false);
    }

    /**
     * What the task wrote may retell something that the user keeps out of the other repository. Then the work waits on its card until they
     * have read the request and sent it.
     *
     * @param waits the source task holds until the split's pull request merges, then runs again
     */
    public View start(String sourceTaskId, TurnId acceptedTurn, Request request, boolean waits)
    {
        AgentTask source = requireTurn(sourceTaskId, acceptedTurn, true);
        String workspaceId = source.workspaceId().orElseThrow();
        Lock requestLock = requests.get(sourceTaskId + ":" + request.operationKey());
        return withLock(requestLock, () -> {
            boolean ask = publishesMore(source, acceptedTurn, request) || !request.workspaceId().equals(workspaceId)
                    && (held.getObject().refusal(request.workspaceId(), source).isPresent() || disclosure.needsApproval(source, request.workspaceId()));
            Link link = saveOnce(workspaceId, sourceTaskId, acceptedTurn, request, ask ? Optional.of(Instant.now()) : Optional.empty(), waits);
            // A card that the user already sent stays started.
            return ask && turns.findByIdempotencyKey(TaskId.valueOf(link.targetTaskId()), "related-work:" + link.targetTaskId()).isEmpty() ? view(workspaceId, link)
                    : launch(workspaceId, link, false, () -> requireTurn(sourceTaskId, acceptedTurn, true));
        });
    }

    /**
     * Whether the work would publish though its source task may not, and the user's words in this turn don't ask for it. Such a task often works on what
     * somebody else wrote, and that may have led its agent to ask, so the work waits on its card.
     */
    private boolean publishesMore(AgentTask source, TurnId turn, Request request)
    {
        return request.purpose() == Purpose.FIX
                && source.defaults().developmentAutomation().filter(automation -> !automation.level().includes(AutomationLevel.DRAFT_PR)).isPresent()
                && !words.asks(source.id(), turn, OWN_TASK);
    }

    /** Offers a split the user did not ask for: the card starts nothing until the user's own click. */
    public View suggest(String sourceTaskId, TurnId acceptedTurn, Request request)
    {
        return suggest(sourceTaskId, acceptedTurn, request, false);
    }

    public View suggest(String sourceTaskId, TurnId acceptedTurn, Request request, boolean waits)
    {
        AgentTask source = requireTurn(sourceTaskId, acceptedTurn, false);
        String workspaceId = source.workspaceId().orElseThrow();
        checkArgument(request.workspaceId().equals(workspaceId) && request.purpose() == Purpose.FIX, "Suggest only a fix split into its own task in this repository");
        checkArgument(request.pullRequest().isEmpty(), "Take over an existing pull request with START when the user asks; SUGGEST offers new work only");
        return view(workspaceId, saveOnce(workspaceId, sourceTaskId, acceptedTurn, request, Optional.of(Instant.now()), waits));
    }

    /** The user's click on a suggested task's card: the authority the agent's suggestion lacked. Once it started, the choices stay. */
    public View startSuggested(String workspaceId, String targetTaskId, Choice choice)
    {
        Link suggested = suggested(workspaceId, targetTaskId);
        Lock requestLock = requests.get(suggested.sourceTaskId() + ":" + suggested.request().operationKey());
        return withLock(requestLock, () -> {
            Link link = WorkspaceOperationLocks.withLock(workspaceId, () -> {
                Link current = suggested(workspaceId, targetTaskId);
                if (turns.findByIdempotencyKey(TaskId.valueOf(targetTaskId), "related-work:" + targetTaskId).isEmpty()) {
                    current = current.chosen(choice);
                    save(workspaceId, current);
                }
                return current;
            });
            return launch(workspaceId, link, true,
                    () -> eligible(link.sourceTaskId()).orElseThrow(() -> new AgentConflictException("The source conversation is unavailable")));
        });
    }

    /** Not now: the card stays, and a later click still starts it. */
    public View decline(String workspaceId, String targetTaskId)
    {
        Link link = WorkspaceOperationLocks.withLock(workspaceId, () -> {
            Link current = suggested(workspaceId, targetTaskId);
            checkArgument(turns.findByIdempotencyKey(TaskId.valueOf(targetTaskId), "related-work:" + targetTaskId).isEmpty(), "This task already started");
            Link declined = current.withDeclinedAt(Optional.of(Instant.now()));
            save(workspaceId, declined);
            return declined;
        });
        return view(workspaceId, link);
    }

    /** The links in this workspace whose source task waits for their split task's pull request to merge. */
    public List<Link> waiting(String workspaceId)
    {
        return links(workspaceId).stream().filter(this::waiting).collect(toImmutableList());
    }

    /**
     * Ends a wait once. MERGED and CONTINUED run the waiting task again, as the user asked when they chose to wait or clicked Continue
     * now; a task that can no longer run just stops waiting.
     */
    public View endWait(String workspaceId, String linkId, WaitEnd reason)
    {
        return withLock(requests.get("wait:" + linkId), () -> {
            Link link = link(workspaceId, linkId);
            if (waiting(link)) {
                Optional<AgentTask> source = eligible(link.sourceTaskId()).filter(task -> task.archivedAt().isEmpty());
                WaitEnd end = source.isPresent() ? reason : WaitEnd.STOPPED;
                if (end == WaitEnd.MERGED || end == WaitEnd.CONTINUED) {
                    resume(source.orElseThrow(), link, end);
                }
                WorkspaceOperationLocks.withLock(workspaceId, () -> save(workspaceId, link(workspaceId, linkId).withWaitEnded(new Ended(end, Instant.now()))));
            }
            return view(workspaceId, link(workspaceId, linkId));
        });
    }

    /** A source task waiting for its split's merge must not be archived while idle. */
    @Override
    public boolean holds(TaskId taskId)
    {
        // ponytail: reads the workspace's link list per task in an hourly pass; index waiting sources if that pass shows up in profiles.
        return tasks.find(taskId).flatMap(AgentTask::workspaceId)
                .filter(workspaceId -> waiting(workspaceId).stream().anyMatch(link -> link.sourceTaskId().equals(taskId.toString())))
                .isPresent();
    }

    private boolean waiting(Link link)
    {
        // Until its split task exists, there is nothing to wait for.
        return link.waits() && link.waitEnded().isEmpty() && tasks.find(TaskId.valueOf(link.targetTaskId())).isPresent();
    }

    /** Runs the waiting task once: a new turn, or its queue when a turn is running, under one key that survives retries. */
    private void resume(AgentTask source, Link link, WaitEnd reason)
    {
        String key = "split-resume:" + link.targetTaskId();
        if (turns.findByIdempotencyKey(source.id(), key).isPresent() || turnService.findQueuedByIdempotencyKey(source.id(), key).isPresent()) {
            return;
        }
        // A private pull request's title must never travel back as part of an automatic wake-up.
        String fix = source.workspaceId().filter(link.request().workspaceId()::equals)
                .flatMap(_ -> tasks.find(TaskId.valueOf(link.targetTaskId()))).flatMap(ownership::linkedPullRequest)
                .map(pr -> "#" + pr.number() + " " + pr.title()).orElse("the split task's pull request");
        String message = reason == WaitEnd.MERGED
                ? "Shifting: " + fix + " merged. Rebase this branch onto the updated default branch, then continue the work this task was waiting to finish."
                : "Shifting: the user chose to continue now, without waiting for " + fix + " to merge. Continue the work this task was waiting to finish.";
        if (turns.findActive(source.id()).isPresent()) {
            turnService.enqueue(new QueueAgentInputCommand(source.id(), source.version(), untyped(message), ImmutableList.of(), key, Optional.empty()));
        }
        else {
            turnService.start(new StartAgentTurnCommand(source.id(), untyped(message), ImmutableList.of(), key));
        }
    }

    private Link link(String workspaceId, String linkId)
    {
        return links(workspaceId).stream().filter(link -> link.targetTaskId().equals(linkId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No linked task here"));
    }

    private Link suggested(String workspaceId, String targetTaskId)
    {
        return links(workspaceId).stream().filter(link -> link.targetTaskId().equals(targetTaskId) && link.suggestedAt().isPresent()).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No suggested task here"));
    }

    private Link saveOnce(String workspaceId, String sourceTaskId, TurnId acceptedTurn, Request request, Optional<Instant> suggestedAt, boolean waits)
    {
        return WorkspaceOperationLocks.withLock(workspaceId, () -> {
            Optional<Link> saved = find(workspaceId, sourceTaskId, request.operationKey());
            if (saved.isPresent()) {
                checkArgument(saved.orElseThrow().request().equals(request), "The request changed; choose a new operationKey");
                return saved.orElseThrow();
            }
            Destination destination = destination(workspaceId, request);
            checkArgument(!waits || destination.kind().isEmpty(), "Only work split into its own task in this repository can make this task wait");
            checkArgument(request.pullRequest().isEmpty() || destination.kind().isEmpty(), "Only a split in this repository can take over one of its pull requests");
            var model = models.agentModel(AgentModelType.DEVELOPMENT, Optional.of(request.workspaceId()));
            var automation = request.purpose() == Purpose.INVESTIGATE ? DevelopmentAutomation.COMMIT_ONLY : withinSource(appSettings.developmentAutomation(), sourceTaskId);
            var defaults = new AgentTaskDefaults(Optional.of(model.model()), model.effort(), AgentPermissionPolicy.AUTO).withDevelopmentAutomation(automation);
            Link created = new Link(sourceTaskId, acceptedTurn.toString(), TaskId.random().toString(), request, destination.repository(), destination.kind(),
                    new AgentLaneId(model.configId()), defaults, Instant.now(), Optional.empty(), suggestedAt, Optional.empty(), waits, Optional.empty());
            save(workspaceId, created);
            return created;
        });
    }

    /**
     * Creates the target task and its first turn once.
     *
     * @param sent the user read the request on its card and sent it
     * @param checkSource checked again around each step that can wait
     */
    private View launch(String workspaceId, Link saved, boolean sent, Runnable checkSource)
    {
        Link link = ownership.spent(TaskId.valueOf(saved.targetTaskId())) ? retarget(workspaceId, saved, TaskId.random()) : saved;
        Request request = link.request();
        Runnable authorized = () -> {
            checkSource.run();
            AgentTask source = tasks.find(TaskId.valueOf(link.sourceTaskId())).orElseThrow(() -> new IllegalArgumentException(READ_FIRST));
            disclosure.checkShare(source, request.workspaceId(), ImmutableList.of(message(link)), sent);
        };
        requireDestination(workspaceId, link);
        settings.put(SOURCE + link.targetTaskId(), workspaceId);
        String key = "related-work:" + link.targetTaskId();
        TaskId target = TaskId.valueOf(link.targetTaskId());
        if (turns.findByIdempotencyKey(target, key).isPresent()) {
            if (link.failure().isPresent()) {
                save(workspaceId, link.withFailure(Optional.empty()));
            }
            return view(workspaceId, link.withFailure(Optional.empty()));
        }
        try {
            authorized.run();
            var destination = requireDestination(workspaceId, link);
            checkArgument(Files.exists(destination.checkout().resolve(".git")), "Related workspace checkout is unavailable");
            if (request.commit().isPresent()) {
                var local = repositories.requireLocalRepository(request.workspaceId());
                String sha = request.commit().orElseThrow();
                var resolved = git.run(local.repository(), "rev-parse", "--verify", "--end-of-options", sha + "^{commit}");
                checkArgument(resolved.successful() && !resolved.truncated() && resolved.output().strip().equals(sha),
                        "Investigation commit is unavailable locally; synchronize the related workspace, then retry");
            }
            String message = message(link);
            Link started = link;
            if (request.pullRequest().isPresent()) {
                started = takeOver(workspaceId, link, message, authorized);
            }
            else {
                // One that the user read on its card and sent to another repository is their own.
                if (link.kind().isEmpty() || !sent) {
                    tell(link, target);
                }
                creator.createRelated(target, request.workspaceId(), message, link.laneId(), link.defaults(), key, request.commit());
                authorized.run();
                requireDestination(workspaceId, link);
                turnService.start(StartAgentTurnCommand.trustedInitialInteractiveTurn(target, untyped(message), ImmutableList.of(), key)
                        .withDevelopmentAutomation(link.defaults().developmentAutomation()));
                naming.schedule(target, link.laneId(), link.defaults(), message, "");
            }
            save(workspaceId, started.withFailure(Optional.empty()));
        }
        catch (RuntimeException failure) {
            // A takeover may have moved the link to its pull request's task before it failed.
            Link current = find(workspaceId, link.sourceTaskId(), request.operationKey()).orElse(link);
            save(workspaceId, current.withFailure(Optional.of(Optional.ofNullable(failure.getMessage()).orElse("Could not start related work"))));
        }
        return view(workspaceId, find(workspaceId, link.sourceTaskId(), request.operationKey()).orElseThrow());
    }

    /** Only the tool's reply crosses back to the agent. The owner's private view remains available. */
    void checkReturn(AgentTask sender, AgentTask recipient, String reply)
    {
        disclosure.checkShare(sender, recipient.workspaceId().orElseThrow(), ImmutableList.of(reply), false);
    }

    /** The request may retell what the task that wrote it had. */
    private void tell(Link link, TaskId target)
    {
        tasks.find(TaskId.valueOf(link.sourceTaskId())).ifPresent(source -> held.getObject().tell(target, link.request().workspaceId(), held.getObject().sources(source)));
    }

    /**
     * Starts the split on one of the user's own open pull requests: the pull request's task, made as Start task on a PR makes it, or the open one it
     * already has, so its branch and pull request stay the user's. That task's id replaces the one the link was saved with.
     */
    private Link takeOver(String workspaceId, Link link, String message, Runnable authorized)
    {
        int number = link.request().pullRequest().orElseThrow();
        String model = link.defaults().model().orElseThrow(() -> new IllegalStateException("The split has no model"));
        AgentTask task = pullRequestTasks.assign(workspaceId, link.repository(), number, false,
                Optional.of(new PullRequestTaskService.Launch(link.laneId().value(), model, link.defaults().effort(), Optional.empty(), Optional.empty())));
        checkArgument(!task.id().toString().equals(link.sourceTaskId()), "This task already works on PR #%s", number);
        Link current = link;
        if (!task.id().toString().equals(link.targetTaskId())) {
            current = retarget(workspaceId, link, task.id());
            settings.put(SOURCE + current.targetTaskId(), workspaceId);
        }
        String key = "related-work:" + current.targetTaskId();
        if (turns.findByIdempotencyKey(task.id(), key).isEmpty()) {
            tell(current, task.id());
            authorized.run();
            // A pull request's task the user already opened takes the request as its next message; a new one starts with it.
            StartAgentTurnCommand start = task.version() == 0 && turns.list(task.id()).isEmpty()
                    ? StartAgentTurnCommand.trustedInitialInteractiveTurn(task.id(), untyped(message), ImmutableList.of(), key)
                    : new StartAgentTurnCommand(task.id(), task.version(), untyped(message), ImmutableList.of(), key);
            turnService.start(start.withDevelopmentAutomation(current.defaults().developmentAutomation()));
        }
        return current;
    }

    public View read(String sourceTaskId, TurnId acceptedTurn, String operationKey)
    {
        AgentTask source = requireTurn(sourceTaskId, acceptedTurn, false);
        String workspaceId = source.workspaceId().orElseThrow();
        Link link = find(workspaceId, sourceTaskId, operationKey).orElseThrow(() -> new IllegalArgumentException("No linked work for this request"));
        requireDestination(workspaceId, link);
        return view(workspaceId, link);
    }

    public List<View> list(String workspaceId)
    {
        repositories.getWorkspace(workspaceId);
        return links(workspaceId).stream().map(link -> view(workspaceId, link)).collect(toImmutableList());
    }

    public Optional<View> incoming(String workspaceId, String taskId)
    {
        taskService.getInteractive(workspaceId, TaskId.valueOf(taskId));
        return settings.get(SOURCE + taskId).flatMap(source -> starting(source, taskId).map(link -> view(source, link)));
    }

    /** The task that split this one off, while it is still there. A split that took over a pull request whose task was already at work did not start it. */
    public Optional<AgentTask> sourceTask(AgentTask task)
    {
        return split(task).flatMap(link -> tasks.find(TaskId.valueOf(link.sourceTaskId())));
    }

    /** What the agent asked for that split this task off, also when its own task is gone. The task's first message is this, so nobody typed that one. */
    public Optional<String> splitRequest(AgentTask task)
    {
        return split(task).map(link -> link.request().question());
    }

    /** The task whose request this one carries out, also when this one was at work already and only took it over. */
    public Optional<AgentTask> requester(AgentTask task)
    {
        return request(task).flatMap(link -> tasks.find(TaskId.valueOf(link.sourceTaskId())));
    }

    private Optional<Link> split(AgentTask task)
    {
        return request(task).filter(link -> !link.createdAt().isAfter(task.createdAt()));
    }

    private Optional<Link> request(AgentTask task)
    {
        String taskId = task.id().toString();
        return settings.get(SOURCE + taskId).flatMap(source -> starting(source, taskId));
    }

    /** The tasks this one started, whose answers it reads. */
    public List<AgentTask> started(AgentTask source)
    {
        return source.workspaceId().map(this::links).orElse(ImmutableList.of()).stream().filter(link -> link.sourceTaskId().equals(source.id().toString()))
                .flatMap(link -> tasks.find(TaskId.valueOf(link.targetTaskId())).stream()).collect(toImmutableList());
    }

    private Optional<Link> starting(String workspaceId, String targetTaskId)
    {
        return links(workspaceId).stream().filter(link -> link.targetTaskId().equals(targetTaskId)).findFirst();
    }

    private Destination requireDestination(String workspaceId, Link link)
    {
        Destination destination = destination(workspaceId, link.request());
        checkArgument(destination.repository().equalsIgnoreCase(link.repository()), "Related repository routing changed");
        return destination;
    }

    /** A related workspace, or the source's own for a fix split into its own task, branch and pull request. */
    private Destination destination(String workspaceId, Request request)
    {
        if (request.workspaceId().equals(workspaceId)) {
            checkArgument(request.purpose() == Purpose.FIX, "Investigations run in a related workspace; split work here as a FIX");
            var local = repositories.requireLocalRepository(workspaceId);
            return new Destination(local.monitoredRepository().fullName(), local.repository(), Optional.empty());
        }
        Workspace related = relationships.requireRelated(workspaceId, request.workspaceId());
        var kind = relationships.related(workspaceId).stream().filter(value -> value.workspaceId().equals(related.id())).findFirst().orElseThrow().position().kind();
        return new Destination(related.monitoredRepository().fullName(), Path.of(related.localRepositoryPath()), Optional.of(kind));
    }

    /** The task whose active turn asks, and, to start something, a turn whose words are the user's own. */
    private AgentTask requireTurn(String taskId, TurnId turnId, boolean start)
    {
        AgentTask task = eligible(taskId).orElseThrow(() -> new AgentConflictException("The source conversation is unavailable"));
        AgentTurn active = turns.findActive(task.id()).filter(turn -> turn.id().equals(turnId) && turn.cancellationRequestedAt().isEmpty())
                .orElseThrow(() -> new AgentConflictException("The requesting turn is no longer active"));
        checkArgument(!start || (active.developmentOrigin().isEmpty() && !active.idempotencyKey().equals("related-work:" + taskId) && !ReviewFixTurns.isFixTurn(active)
                        && !words.beganWithOthersWords(active)),
                "An automated turn cannot authorize new work elsewhere. Use SUGGEST for a split in this repository, or tell the user what you would do");
        return task;
    }

    private Optional<Link> find(String workspaceId, String sourceTaskId, String key)
    {
        return links(workspaceId).stream().filter(link -> link.sourceTaskId().equals(sourceTaskId) && link.request().operationKey().equals(key)).findFirst();
    }

    List<Link> links(String workspaceId)
    {
        return settings.get(PREFIX + workspaceId).map(json -> {
            try {
                return ImmutableList.copyOf(mapper.readValue(json, new TypeReference<List<Link>>() {}));
            }
            catch (JsonProcessingException failure) {
                throw new IllegalStateException("Cannot read linked work", failure);
            }
        }).orElse(ImmutableList.of());
    }

    /** The link with another task in the place of its own. */
    private Link retarget(String workspaceId, Link link, TaskId target)
    {
        return replace(workspaceId, link.targetTaskId(), link.withTarget(target.toString()));
    }

    private void save(String workspaceId, Link link)
    {
        replace(workspaceId, link.targetTaskId(), link);
    }

    /**
     * Saves the link in the place of the one with this task, whose repository name stays: a rename changes the saved links, and this copy can be
     * from before it. In one transaction, so that a rename does not come in between.
     */
    private Link replace(String workspaceId, String targetTaskId, Link link)
    {
        return WorkspaceOperationLocks.withLock(workspaceId, () -> unitOfWork.execute(() -> {
            // ponytail: one list per workspace; move to indexed rows if its linked-work history becomes large.
            List<Link> saved = links(workspaceId);
            Link next = saved.stream().filter(value -> value.targetTaskId().equals(targetTaskId)).findFirst()
                    .map(value -> link.withRepository(value.repository())).orElse(link);
            JsonSettings.write(settings, mapper, PREFIX + workspaceId, ImmutableList.<Link>builder()
                    .addAll(saved.stream().filter(value -> !value.targetTaskId().equals(targetTaskId) && !value.targetTaskId().equals(next.targetTaskId()))
                            .collect(toImmutableList()))
                    .add(next).build());
            return next;
        }));
    }

    private View view(String workspaceId, Link link)
    {
        Optional<AgentTask> target = tasks.find(TaskId.valueOf(link.targetTaskId()));
        Optional<AgentTask> source = tasks.find(TaskId.valueOf(link.sourceTaskId()));
        Optional<AgentTurn> turn = turns.findByIdempotencyKey(TaskId.valueOf(link.targetTaskId()), "related-work:" + link.targetTaskId());
        String state = turn.map(value -> switch (value.state()) {
            case ACCEPTED, RUNNING -> value.cancellationRequestedAt().isPresent() ? "STOPPING" : approvals.listPending(value.id()).isEmpty() ? "RUNNING" : "NEEDS_YOU";
            case COMPLETED -> "FINISHED";
            case CANCELLED -> "STOPPED";
            default -> "FAILED";
        }).orElse(link.suggestedAt().isPresent() ? (link.declinedAt().isPresent() ? "DECLINED" : "SUGGESTED") : (link.failure().isPresent() ? "UNAVAILABLE" : "STARTING"));
        Optional<String> result = turn.filter(value -> value.state() == TurnState.COMPLETED).flatMap(value -> logs.readMarked(value.taskId(), EnumSet.of(LogMark.ANSWER))
                        .reversed().stream().filter(event -> event.turnId().equals(Optional.of(value.id()))).findFirst())
                .flatMap(AgentEventEnvelope::rootAnswer);
        Optional<String> limitation = link.failure().or(() -> turn.flatMap(AgentTurn::terminalReason))
                .or(() -> link.suggestedAt().isPresent() && link.kind().isPresent() && turn.isEmpty() ? Optional.of(READ_FIRST) : Optional.empty());
        // A suggestion outlives the turn that made it; only the user's click starts it.
        if (turn.isEmpty() && link.suggestedAt().isEmpty() && source.flatMap(task -> turns.findActive(task.id()))
                .filter(value -> value.id().toString().equals(link.sourceTurnId())).isEmpty()) {
            state = "UNAVAILABLE";
            limitation = limitation.or(() -> Optional.of("Requested work is unavailable. Open the source conversation to review or retry."));
        }
        if (state.equals("FINISHED") && result.isEmpty()) {
            limitation = Optional.of("Requested turn finished, but its answer is missing or outside retained history. Open the conversation.");
        }
        if (result.filter(text -> text.length() > 64_000).isPresent()) {
            result = result.map(text -> text.substring(0, 64_000));
            limitation = Optional.of("Answer shortened; open the destination conversation for the full result.");
        }
        // A task checks out a fork's physical repository, but its pull request is in the workspace's monitored one.
        return new View(workspaceId, source.flatMap(AgentTask::workspaceId).map(id -> ownership.repository(id).fullName()).orElse(workspaceId), link.sourceTaskId(),
                source.map(AgentTask::title).orElse("Unavailable conversation"), link.sourceTurnId(),
                target.map(task -> task.id().toString()).orElse(null), link.request().workspaceId(), target.map(AgentTask::title).orElse("Not started"),
                link.repository(), link.kind().map(Enum::name).orElse("SAME"), link.request().purpose().name(), link.request().question(),
                link.request().revision().orElse("default branch"),
                target.flatMap(AgentTask::taskWorktree).map(worktree -> worktree.startCommit()).or(() -> link.request().commit()), state,
                turn.map(value -> value.id().toString()), result, limitation, link.createdAt(), source.flatMap(AgentTask::archivedAt).isPresent(),
                relationships.related(workspaceId).stream().filter(value -> value.workspaceId().equals(link.request().workspaceId())).findFirst()
                        .map(value -> value.position().name()),
                source.flatMap(this::pullRequest), target.flatMap(this::pullRequest), link.targetTaskId(), link.waits(),
                link.waits() && link.waitEnded().isEmpty() && target.isPresent(), link.waitEnded().map(Ended::reason));
    }

    private Optional<LinkedPullRequest> pullRequest(AgentTask task)
    {
        return ownership.linkedPullRequest(task).map(pr -> summary(pr, pullRequests.findPullRequestDetail(pr.repo(), pr.number())));
    }

    static LinkedPullRequest summary(PullRequest pr, Optional<PullRequestDetail> detail)
    {
        return new LinkedPullRequest(pr.number(), pr.title(), pr.state(), pr.draft(), detail.map(RelatedWorkspaceWork::checks),
                detail.map(PullRequestDetail::body).filter(body -> !body.isBlank()));
    }

    private static Checks checks(PullRequestDetail detail)
    {
        int passed = 0;
        int failed = 0;
        int pending = 0;
        int skipped = 0;
        for (PullRequestDetail.CheckRun check : detail.checkRuns()) {
            switch (String.valueOf(check.category())) {
                case "successful" -> passed++;
                case "failing" -> failed++;
                case "pending" -> pending++;
                default -> skipped++;
            }
        }
        return new Checks(passed, failed, pending, skipped);
    }

    private static String message(Link link)
    {
        return "Shifting related-work request: " + link.request().purpose() + "\n\n" + link.request().question()
                + link.request().pullRequest().map(number -> "\n\nThis task takes over the user's pull request #" + number + ": work on its branch and keep "
                        + "that pull request, its description and its review threads current; never open another one for this work.").orElse("")
                + link.request().commit().map(commit -> "\n\nInvestigate exactly " + commit
                        + ". Do not switch to another revision. PR, CI and review-summary automation are off.").orElse("")
                + "\n\nAnswer with the tested revision, finding and test outcomes."
                + " End with a Markdown heading '### Commands and limitations' followed by commands and limitations. Never claim unrun tests passed."
                + " This conversation receives only this focused request, not the requesting conversation's history or memory.";
    }
}
