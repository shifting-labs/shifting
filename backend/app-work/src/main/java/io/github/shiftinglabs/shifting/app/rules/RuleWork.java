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
package io.github.shiftinglabs.shifting.app.rules;

import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agenda.QueueFixes;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskInput;
import io.github.shiftinglabs.shifting.app.brief.BriefService;
import io.github.shiftinglabs.shifting.app.merge.AutoMergeService;
import io.github.shiftinglabs.shifting.app.review.AgentReviewService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleView;
import io.github.shiftinglabs.shifting.app.service.rules.RuleDefinition;
import io.github.shiftinglabs.shifting.app.utils.ContextText;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.ArtifactBrief;
import io.github.shiftinglabs.shifting.core.domain.AssistantFollow;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RuleRun;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.merge.AutoMerge;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.store.AssistantFollowStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RuleRunStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.config.AsyncConfig.IO_EXECUTOR;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Outcome.CANCELLED;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Outcome.FAILED;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Outcome.QUEUED;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Outcome.STARTED;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Outcome.STARTING;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Outcome.UNKNOWN;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Outcome.WAITING;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Verdict.AGREED;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Verdict.DISAGREED;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Verdict.EDITED;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * Starts suggested work and explicitly authorized actions through their existing services. Reviews draft findings, tasks commit locally,
 * activated merge rules carry the user's reviewed scope to the merge boundary, activated fix rules send a chore to the pull request's
 * task as the queue's Fix does, and activated check rules send a task back with the user's rules its work breaks. Suggestion verdicts
 * remain separate from action receipts.
 */
@Component
public class RuleWork
{
    private static final Logger log = LoggerFactory.getLogger(RuleWork.class);
    static final String REVIEW = "review:";
    static final String TASK = "task:";
    // The pull request's own task, which also carries the user's turns, so its results are not the rule's to claim.
    static final String FIX = "fix:";
    // The task a check sent back, whose next turns are its own and the user's.
    static final String CHECK = "check:";
    // Times one rule sends a task back before what still fails is left to the user, so a rule the work cannot meet does not loop.
    static final int CHECK_ROUNDS = 2;

    private final AgentReviewService reviewer;
    private final AgentReviewStore reviews;
    private final PullRequestService reads;
    private final PullRequestStore pullRequests;
    private final WorkspaceStore workspaces;
    private final ItemTaskStarter starter;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final TaskPullRequestOwnership ownership;
    private final RuleRunStore runs;
    private final ExecutorService executor;
    private final AgentRuleService rules;
    private final AutoMergeService merges;
    private final RuleLineOwnership lineOwnership;
    private final AssistantFollowStore follows;
    private final PullRequestTaskService pullRequestTasks;
    private final AgentTurnService turnService;
    private final BriefService briefs;
    // Prevents duplicate dispatch in this process; the durable STARTING receipt prevents replay after an uncertain review start.
    private final Set<String> starting = ConcurrentHashMap.newKeySet();

    public RuleWork(AgentReviewService reviewer, AgentReviewStore reviews, PullRequestService reads, PullRequestStore pullRequests, WorkspaceStore workspaces,
            ItemTaskStarter starter, AgentTaskStore tasks, AgentTurnStore turns, TaskPullRequestOwnership ownership, RuleRunStore runs,
            @Qualifier(IO_EXECUTOR) ExecutorService executor, AgentRuleService rules, AutoMergeService merges, RuleLineOwnership lineOwnership, AssistantFollowStore follows,
            PullRequestTaskService pullRequestTasks, AgentTurnService turnService, BriefService briefs)
    {
        this.reviewer = requireNonNull(reviewer, "reviewer is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.reads = requireNonNull(reads, "reads is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.starter = requireNonNull(starter, "starter is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.runs = requireNonNull(runs, "runs is null");
        this.executor = requireNonNull(executor, "executor is null");
        this.rules = requireNonNull(rules, "rules is null");
        this.merges = requireNonNull(merges, "merges is null");
        this.lineOwnership = requireNonNull(lineOwnership, "lineOwnership is null");
        this.follows = requireNonNull(follows, "follows is null");
        this.pullRequestTasks = requireNonNull(pullRequestTasks, "pullRequestTasks is null");
        this.turnService = requireNonNull(turnService, "turnService is null");
        this.briefs = requireNonNull(briefs, "briefs is null");
    }

    /** Starts the run's work away from the scheduler, since it fetches and checks out; the run then names it, or says why it has none. */
    public void start(AgentRuleView rule, RuleRun run)
    {
        if (run.outcome().filter(STARTING::equals).isPresent()) {
            reconcileInterruptedReview(run);
            return;
        }
        if (acceptedMerge(run)) {
            reconcileMerge(run);
            return;
        }
        dispatch(run, () -> execute(rule, run));
    }

    /** Startup uncertainty belongs to the accepted attempt, independent of later rule edits or deletion. */
    public void reconcileInterruptedReview(RuleRun run)
    {
        dispatch(run, () -> {
            RuleRun current = saved(run);
            return current.outcome().filter(STARTING::equals).isPresent() ? reviewStartResult(current) : current;
        });
    }

    /** An accepted external operation is observed even after its original rule is changed or removed. */
    public void reconcileMerge(RuleRun run)
    {
        dispatch(run, () -> {
            try {
                return merge(run, Optional.empty(), () -> false);
            }
            catch (RuntimeException failure) {
                log.warn("Rule {} could not read its accepted merge for {}", run.ruleId(), run.subject(), failure);
                return run;
            }
        });
    }

    static boolean acceptedMerge(RuleRun run)
    {
        return run.authorization().isPresent() && run.key().contains(":ready:")
                && run.outcome().filter(value -> value == QUEUED || value == UNKNOWN).isPresent();
    }

    private void dispatch(RuleRun run, Supplier<RuleRun> action)
    {
        String id = run.ruleId() + ":" + run.key();
        if (!starting.add(id)) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    runs.save(action.get());
                }
                finally {
                    starting.remove(id);
                }
            });
        }
        catch (RuntimeException failure) {
            starting.remove(id);
            throw failure;
        }
    }

    private RuleRun execute(AgentRuleView rule, RuleRun run)
    {
        if (rule.rule().action() == RuleDefinition.Action.REVIEW) {
            RuleRun saved = saved(run);
            if (saved.outcome().filter(STARTING::equals).isPresent()) {
                return reviewStartResult(saved);
            }
            if (saved.work().isPresent() || saved.outcome().filter(UNKNOWN::equals).isPresent()) {
                return saved;
            }
        }
        try {
            if (!authorized(run)) {
                return run.skip("The rule changed or was paused").finished(CANCELLED);
            }
            return switch (rule.rule().action()) {
                case REVIEW -> review(rule, run);
                case TASK -> task(rule, run);
                case MERGE -> merge(run, Optional.of(rule.rule()), () -> authorized(run));
                case FIX -> fix(rule, run);
                case CHECK -> check(rule, run);
                case ALLOW, REBASE, BACKPORT -> run.skip("This action does not run from a rule event");
            };
        }
        catch (RuntimeException failure) {
            log.warn("Rule {} could not start its work for {}", rule.id(), run.subject(), failure);
            if (rule.rule().action() == RuleDefinition.Action.MERGE && run.authorization().isPresent()) {
                return run.started("pr:" + pullRequestId(run)).finished(UNKNOWN);
            }
            RuleRun saved = saved(run);
            if (rule.rule().action() == RuleDefinition.Action.REVIEW && saved.outcome().filter(STARTING::equals).isPresent()) {
                return reviewStartResult(saved);
            }
            String reason = Optional.ofNullable(failure.getMessage()).orElse(failure.getClass().getSimpleName());
            return run.skip(ContextText.lineExcerpt("Could not start: " + reason, 200)).finished(FAILED);
        }
    }

    private RuleRun saved(RuleRun run)
    {
        return runs.findByRule(run.ruleId()).stream().filter(each -> each.key().equals(run.key())).findFirst().orElse(run);
    }

    private boolean authorized(RuleRun run)
    {
        return run.authorization().isEmpty() || run.authorization()
                .filter(authorization -> rules.authorization(authorization.ruleId(), authorization.ruleVersion()).isPresent()).isPresent();
    }

    private static RuleRun uncertainReview(RuleRun run)
    {
        return (run.work().isPresent() ? run : run.skip("The review may have started before Shifting stopped; inspect the pull request before retrying"))
                .finished(UNKNOWN);
    }

    private RuleRun reviewStartResult(RuleRun run)
    {
        return follows.follows().stream().flatMap(follow -> follow.ruleRun().stream())
                .filter(origin -> origin.ruleId().equals(run.ruleId()) && origin.key().equals(run.key()))
                .filter(origin -> origin.outcome().filter(STARTED::equals).isPresent())
                .findFirst().orElseGet(() -> uncertainReview(run));
    }

    /**
     * Why the run's work cannot start, as far as stored data tells before trying, so a run that cannot start never takes one of the day's
     * suggestions: a review needs a pull request in a watched repository that has no review open yet.
     */
    public Optional<String> cannotStart(AgentRuleView rule, RuleRun run)
    {
        if (rule.rule().action() != RuleDefinition.Action.REVIEW) {
            return Optional.empty();
        }
        Optional<PullRequest> pr = pullRequests.findById(pullRequestId(run));
        if (pr.isEmpty()) {
            return Optional.of("The pull request is gone");
        }
        return reviewBlocked(rule, run, reviewTarget(pr.orElseThrow()));
    }

    private Optional<String> reviewBlocked(AgentRuleView rule, RuleRun run, Optional<ReviewTarget> target)
    {
        if (target.isEmpty()) {
            return Optional.of("Not in a watched repository");
        }
        return target.orElseThrow().review().filter(existing -> !canUpdate(rule, run, existing)).map(existing -> "Already has a review");
    }

    /** Whether the run's work is still being started. */
    public boolean starting(RuleRun run)
    {
        return starting.contains(run.ruleId() + ":" + run.key());
    }

    /** The task whose finished turn is the work's result, for the card that asks the user about it. */
    public Optional<String> resultTask(RuleRun run)
    {
        return run.work().flatMap(work -> work.startsWith(REVIEW) ? reviews.findReview(work.substring(REVIEW.length())).map(AgentReview::taskId)
                : work.startsWith(TASK) ? Optional.of(work.substring(TASK.length())) : Optional.empty());
    }

    private RuleRun merge(RuleRun run, Optional<RuleDefinition> definition, BooleanSupplier authorized)
    {
        PullRequest pr = pullRequests.findById(pullRequestId(run)).orElseThrow();
        Workspace workspace = watched(pr).orElseThrow(() -> new IllegalStateException("Not in a watched repository"));
        checkState(run.authorization().isPresent(), "Activate the merge rule first");
        var route = reads.prepareRead(workspace.id(), pr.repo(), pr.number());
        String head = run.key().substring(run.key().lastIndexOf(':') + 1);
        AutoMerge result = merges.mergeAuthorized(route, pr, head, run.ruleId() + ":" + run.key(),
                fresh -> definition.filter(rule -> matches(rule, fresh, route.login()) && touches(rule, workspace, route, fresh)).isPresent(), authorized);
        return run.started("pr:" + pr.id()).finished(result.outcome().map(merge -> RuleRun.Outcome.valueOf(merge.name())).orElse(WAITING));
    }

    private static boolean matches(RuleDefinition rule, PullRequestDetail fresh, String viewer)
    {
        return (rule.repositories().isEmpty() || rule.repositories().stream().anyMatch(fresh.repo()::equalsIgnoreCase))
                && (rule.labels().isEmpty() || fresh.labels().stream().anyMatch(label -> rule.labels().stream().anyMatch(label.name()::equalsIgnoreCase)))
                && (rule.authors().isEmpty() || rule.authors().stream()
                        .anyMatch(author -> fresh.author() != null && fresh.author().equalsIgnoreCase(author.equals("@me") ? viewer : author)));
    }

    private boolean touches(RuleDefinition rule, Workspace workspace, PullRequestRead route, PullRequestDetail fresh)
    {
        if (rule.paths().isEmpty() && !rule.ownedLines()) {
            return true;
        }
        List<PathMatcher> globs = rule.paths().stream().map(glob -> FileSystems.getDefault().getPathMatcher("glob:" + glob)).collect(toImmutableList());
        List<DiffFile> matching = reads.getValidatedPullRequestDiffFiles(route, fresh.headSha()).stream()
                .filter(file -> globs.isEmpty() || globs.stream().anyMatch(glob -> glob.matches(Path.of(file.filename())))).collect(toImmutableList());
        return !matching.isEmpty() && (!rule.ownedLines() || lineOwnership.touches(workspace, route, fresh.headSha(), fresh.baseRef(), matching));
    }

    /** The run as the user's handling of its work leaves it: decided, set aside with a reason, or unchanged while it waits. */
    public RuleRun judge(RuleRun run)
    {
        String work = run.work().orElseThrow();
        return work.startsWith(REVIEW) ? judgeReview(run, work.substring(REVIEW.length())) : judgeTask(run, TaskId.valueOf(work.substring(TASK.length())));
    }

    private RuleRun review(AgentRuleView rule, RuleRun run)
    {
        // Checked again here, since the review was asked for a moment ago and the user may have started one since.
        Optional<PullRequest> request = pullRequests.findById(pullRequestId(run));
        if (request.isEmpty()) {
            return run.skip("The pull request is gone");
        }
        PullRequest pr = request.orElseThrow();
        Optional<ReviewTarget> target = reviewTarget(pr);
        Optional<String> cannot = reviewBlocked(rule, run, target);
        if (cannot.isPresent()) {
            return run.skip(cannot.orElseThrow());
        }
        ReviewTarget selected = target.orElseThrow();
        reads.prepareRead(selected.workspaceId(), pr.repo(), pr.number());
        if (!authorized(run)) {
            return run.skip("The rule changed or was paused").finished(CANCELLED);
        }
        if (selected.review().isPresent()) {
            AgentReview review = selected.review().orElseThrow();
            RuleRun linked = run.started(REVIEW + review.id());
            runs.save(linked.finished(STARTING));
            return reviewer.updateIfUnpaused(review.id(), () -> authorized(run))
                    .map(updated -> followReview(rule, linked, updated.review()))
                    .orElseGet(() -> run.skip("The review or rule was paused or changed").finished(CANCELLED));
        }
        runs.save(run.finished(STARTING));
        return reviewer.startIfAbsent(selected.workspaceId(), pr.repo(), pr.number(), rule.rule().body(), () -> authorized(run))
                .map(started -> followReview(rule, run, started.review()))
                .orElseGet(() -> run.skip("A review already exists or the rule changed").finished(CANCELLED));
    }

    private RuleRun followReview(AgentRuleView rule, RuleRun run, AgentReview review)
    {
        RuleRun started = run.started(REVIEW + review.id()).finished(STARTED);
        if (started.authorization().isPresent()) {
            // Enroll before the final receipt: a restart can recover the accepted start without invoking the reviewer again.
            follows.save(AssistantFollow.ruleReview(review.taskId(), run.occurredAt(), ContextText.excerpt(rule.rule().body(), 4000), started));
        }
        return started;
    }

    private boolean canUpdate(AgentRuleView rule, RuleRun run, AgentReview review)
    {
        return run.authorization().isPresent() && rule.rule().event() == RuleDefinition.Event.PULL_REQUEST_UPDATED
                && review.state() == AgentReview.State.OPEN && !review.followUpPaused()
                && runs.findByRule(rule.id()).stream().anyMatch(previous -> previous.work().equals(Optional.of(REVIEW + review.id())));
    }

    private Optional<ReviewTarget> reviewTarget(PullRequest pr)
    {
        return pullRequests.findHostingIdentity(pr.id()).flatMap(identity -> {
            List<Workspace> eligible = workspaces.findAll().stream().filter(workspace -> watchedWorkspace(pr, workspace))
                    .filter(workspace -> workspaces.findHostingRepositoryId(workspace.id()).filter(id -> id == identity.repositoryId()).isPresent())
                    .collect(toImmutableList());
            for (Workspace workspace : eligible) {
                Optional<AgentReview> existing = reviews.findOpenReview(workspace.id(), pr.repo(), pr.number());
                if (existing.isPresent()) {
                    return Optional.of(new ReviewTarget(workspace.id(), existing));
                }
            }
            return eligible.stream().findFirst().map(workspace -> new ReviewTarget(workspace.id(), Optional.empty()));
        });
    }

    private record ReviewTarget(String workspaceId, Optional<AgentReview> review) {}

    private Optional<Workspace> watched(PullRequest pr)
    {
        return workspaces.findAll().stream().filter(each -> watchedWorkspace(pr, each)).findFirst();
    }

    public static boolean watchedWorkspace(PullRequest pr, Workspace workspace)
    {
        if (!workspace.monitoredRepository().fullName().equalsIgnoreCase(pr.repo()) || pr.htmlUrl() == null) {
            return false;
        }
        try {
            URI url = URI.create(pr.htmlUrl());
            URI server = workspace.server().webBaseUrl();
            return server.getHost().equalsIgnoreCase(url.getHost()) && server.getPort() == url.getPort();
        }
        catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static long pullRequestId(RuleRun run)
    {
        return Long.parseLong(run.key().split(":", 3)[1]);
    }

    /**
     * The chore waiting on the user's own pull request, as the queue reads its step: red checks first, then a conflict with its base. None
     * while a review asks for changes, which the user answers themselves.
     */
    static Optional<AgendaItem.Action> chore(PullRequest pr)
    {
        if ("changes_requested".equalsIgnoreCase(pr.reviewDecision())) {
            return Optional.empty();
        }
        if (pr.ciStatus() == PullRequestDetail.CiStatus.FAILING) {
            return Optional.of(AgendaItem.Action.RERUN);
        }
        return !pr.draft() && Boolean.FALSE.equals(pr.mergeable()) ? Optional.of(AgendaItem.Action.OPEN) : Optional.empty();
    }

    private RuleRun fix(AgentRuleView rule, RuleRun run)
    {
        // Checked again here, since the user may have pushed the fix themselves since the chore was seen.
        Optional<PullRequest> request = pullRequests.findById(pullRequestId(run));
        if (request.isEmpty()) {
            return run.skip("The pull request is gone");
        }
        PullRequest pr = request.orElseThrow();
        Optional<String> words = chore(pr).flatMap(QueueFixes::words);
        if (words.isEmpty()) {
            return run.skip("Nothing to fix any more");
        }
        Workspace workspace = watched(pr).orElseThrow(() -> new IllegalStateException("Not in a watched repository"));
        AgentTask task = QueueFixes.send(pullRequestTasks, turnService, workspace.id(), pr.repo(), pr.number(), words.orElseThrow() + "\n\n" + rule.rule().body(),
                "rule:" + rule.id() + ":" + run.key());
        return run.started(FIX + task.id()).finished(STARTED);
    }

    /**
     * Writes the brief of the work a task's agent called ready, and sends the task back with the rules it breaks. Checked again first,
     * since the task may be closed or at work again by now, and stopped after {@link #CHECK_ROUNDS} sends for the same task.
     */
    private RuleRun check(AgentRuleView rule, RuleRun run)
    {
        // A task's run is known by "task:<task id>:", the rule's version when activated, and the turn whose result called the work ready.
        TaskId taskId = TaskId.valueOf(run.key().split(":", 3)[1]);
        String turnId = run.key().substring(run.key().lastIndexOf(':') + 1);
        Optional<AgentTask> open = tasks.find(taskId).filter(task -> task.state() == TaskState.OPEN && task.archivedAt().isEmpty() && task.workspaceId().isPresent());
        if (open.isEmpty()) {
            return run.skip("The task is closed");
        }
        boolean current = turns.findLatestDevelopmentResults(ImmutableSet.of(taskId)).values().stream().anyMatch(turn -> turn.id().toString().equals(turnId));
        if (turns.findActive(taskId).isPresent() || !current) {
            return run.skip("The task moved on");
        }
        String task = TASK + taskId + ":";
        if (runs.findByRule(rule.id()).stream().filter(each -> each.key().startsWith(task) && each.work().isPresent()).count() >= CHECK_ROUNDS) {
            return run.skip("Sent back twice already; what still fails is yours");
        }
        AgentTask found = open.orElseThrow();
        Optional<BriefService.Check> checked = briefs.check(found.workspaceId().orElseThrow(), taskId.toString());
        if (checked.isEmpty()) {
            return run.skip("No rules to check it by");
        }
        if (checked.orElseThrow().verdict() == ArtifactBrief.Verdict.GOOD) {
            return run.skip("Good by your rules");
        }
        List<String> failing = checked.orElseThrow().failing();
        String words = "Shifting checked this work against your rules for a good pull request, and it is not good yet."
                + (failing.isEmpty() ? "" : failing.stream().map(line -> "\n- " + line).collect(joining("", " These rules fail:", ""))) + "\n\n" + rule.rule().body();
        String sent = "rule:" + rule.id() + ":" + run.key();
        TaskInput.accepted(turnService, taskId, sent)
                .orElseGet(() -> TaskInput.send(turnService, taskId, found.version(), words, sent, found.worktreeMutationClaim().isPresent(), Optional.empty()));
        return run.started(CHECK + taskId).finished(STARTED);
    }

    private RuleRun task(AgentRuleView rule, RuleRun run)
    {
        // An issue's run is known by "issue:<id>:<host>" and is about "owner/repo#number"; a ticket's run key is its own ref.
        String ref = run.key().startsWith("jira:") ? run.key() : "issue:" + run.subject();
        String key = "rule:" + rule.id() + ":" + run.key();
        TaskId taskId = new TaskId(UUID.nameUUIDFromBytes(key.getBytes(UTF_8)));
        return starter.start(starter.item(ref).followedBy("\n\n" + rule.rule().body()), Optional.empty(), taskId, key, DevelopmentAutomation.COMMIT_ONLY)
                .map(started -> started.fresh() ? run.started(TASK + started.task().id()) : run.skip("Already has a task"))
                .orElseGet(() -> run.skip("The agent is not ready"));
    }

    /**
     * What a review shows of the user's handling of it.
     *
     * @param posted whether one of its findings was posted as written
     * @param findings the findings it has, withdrawn ones left out
     * @param finished when its first run ended
     * @param accepted whether that run's report was accepted
     * @param reviewed when the user last submitted a review of the pull request themselves
     */
    record ReviewSeen(boolean open, boolean posted, int findings, Optional<Instant> finished, boolean accepted, Optional<Instant> reviewed) {}

    /**
     * Agreed once one of its findings is posted as written; edited when the user reviews the pull request themselves after it, posting
     * none of them as written; disagreed when the review ends with neither. A review that found nothing, or did not finish, has nothing
     * to judge.
     */
    static RuleRun judge(RuleRun run, ReviewSeen review)
    {
        if (review.posted()) {
            return run.decide(AGREED);
        }
        if (review.finished().isPresent() && review.findings() == 0) {
            return run.skip(review.accepted() ? "Found nothing" : "The review did not finish");
        }
        if (review.finished().isPresent() && review.reviewed().filter(at -> at.isAfter(review.finished().orElseThrow())).isPresent()) {
            return run.decide(EDITED);
        }
        return review.open() ? run : run.decide(DISAGREED);
    }

    /**
     * What a task shows of the user's handling of it.
     *
     * @param dropped deleted, archived or failed
     * @param steered sent anything more than the rule's own first message
     * @param kept completed, or its pull request opened
     */
    record TaskSeen(boolean dropped, boolean steered, boolean kept) {}

    /** Agreed when the user keeps the work as it is; edited once they steer it; disagreed when they drop it. */
    static RuleRun judge(RuleRun run, TaskSeen task)
    {
        if (task.dropped()) {
            return run.decide(DISAGREED);
        }
        if (task.steered()) {
            return run.decide(EDITED);
        }
        return task.kept() ? run.decide(AGREED) : run;
    }

    private RuleRun judgeReview(RuleRun run, String reviewId)
    {
        Optional<AgentReview> review = reviews.findReview(reviewId);
        if (review.isEmpty()) {
            return run.decide(DISAGREED);
        }
        List<ReviewFinding> findings = reviews.listFindings(reviewId).stream().filter(finding -> finding.state() != ReviewFinding.State.WITHDRAWN).toList();
        Optional<ReviewRun> first = reviews.listRuns(reviewId).stream().filter(each -> each.endedAt().isPresent()).findFirst();
        Optional<Instant> reviewed = pullRequests.findById(pullRequestId(run)).map(PullRequest::reviewedAt);
        return judge(run, new ReviewSeen(review.orElseThrow().state() == AgentReview.State.OPEN,
                findings.stream().anyMatch(finding -> finding.stateReason().filter(ReviewFinding.POSTED::equals).isPresent()), findings.size(),
                first.flatMap(ReviewRun::endedAt), first.filter(each -> each.state() == ReviewRun.State.ACCEPTED).isPresent(), reviewed));
    }

    private RuleRun judgeTask(RuleRun run, TaskId taskId)
    {
        Optional<AgentTask> task = tasks.find(taskId);
        if (task.isEmpty() || task.orElseThrow().archivedAt().isPresent() || task.orElseThrow().state() == TaskState.FAILED) {
            return judge(run, new TaskSeen(true, false, false));
        }
        String first = "rule:" + run.ruleId() + ":" + run.key();
        boolean steered = turns.list(taskId).stream().anyMatch(turn -> turn.developmentOrigin().isEmpty() && !turn.idempotencyKey().equals(first));
        return judge(run, new TaskSeen(false, steered, task.orElseThrow().state() == TaskState.COMPLETED || ownership.linkedPullRequest(task.orElseThrow()).isPresent()));
    }
}
