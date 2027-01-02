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
package io.github.shiftinglabs.shifting.app.answers;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.util.concurrent.Striped;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ReviewDecision;
import io.github.shiftinglabs.shifting.agent.spi.ReviewReplyForm;
import io.github.shiftinglabs.shifting.agent.spi.ReviewThreadReply;
import io.github.shiftinglabs.shifting.agent.spi.TestRun;
import io.github.shiftinglabs.shifting.app.access.RepositoryAccess;
import io.github.shiftinglabs.shifting.app.agent.DevelopmentGitInspector;
import io.github.shiftinglabs.shifting.app.agent.DevelopmentPublicationRoute;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import io.github.shiftinglabs.shifting.app.agent.TaskTurnWords;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGate;
import io.github.shiftinglabs.shifting.app.answers.AnswersView.Answer;
import io.github.shiftinglabs.shifting.app.answers.AnswersView.Moved;
import io.github.shiftinglabs.shifting.app.answers.AnswersView.State;
import io.github.shiftinglabs.shifting.app.discussion.HeldAnswers;
import io.github.shiftinglabs.shifting.app.discussion.ReviewThreadItem;
import io.github.shiftinglabs.shifting.app.git.GitBrowseService;
import io.github.shiftinglabs.shifting.app.git.command.GitText;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import io.github.shiftinglabs.shifting.app.utils.BackgroundWorker;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.discussion.ReviewFixReply;
import io.github.shiftinglabs.shifting.core.discussion.ReviewFixReply.Chore;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.utils.Locks.withLock;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;
import static java.util.function.Predicate.not;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.joining;

/**
 * What an agent prepares on this Mac for the user's own pull request, from the rule's start to the user's click: answers to its reviewers
 * and fixes of what keeps it from merging, all on one card. It leaves this Mac through {@link #send}, or without a click where the user let it:
 * once a change they picked is made, once their own words to the task brought its commit to the pull request, or from a rule they handed the push.
 * What nobody read goes out only while there is nothing in it for the user to read, as {@link #toRead} and {@link #staysHere} tell.
 */
@Service
public class ReviewAnswers
{
    private static final Logger log = LoggerFactory.getLogger(ReviewAnswers.class);
    /** How long reviewers are quiet before the agent starts, since a review's comments often come one by one. */
    private static final Duration QUIET = Duration.ofMinutes(5);
    private static final Duration DETAIL_FRESHNESS = Duration.ofMinutes(5);
    private static final int SAID = 4000;
    // Prose, which no test covers.
    private static final Pattern PROSE = Pattern.compile("(?i).*\\.(?:md|markdown|adoc|asciidoc|rst)");

    private final AgentTaskStore tasks;
    private final AgentTurnStore turnStore;
    private final AgentTurnService turns;
    private final AgentServingGate gate;
    private final HeldAnswers answers;
    private final TaskPullRequestOwnership ownership;
    private final PullRequestTaskService pullRequestTasks;
    private final RepositoryAccess access;
    private final PullRequestService pullRequests;
    private final PullRequestRefreshService refresh;
    private final PrDetailStore details;
    private final DevelopmentGitInspector git;
    private final GitBrowseService browse;
    private final AgentRuleService rules;
    private final WorkspaceHostingService hosting;
    private final Clock clock;
    private final Striped<Lock> operations = Striped.lock(16);
    private final Cache<String, Sending> sendings = CacheBuilder.newBuilder().maximumSize(20).build();
    // By task, what someone pushed that its answers do not stand on. A restart finds it again.
    private final Map<TaskId, Pushed> pushed = new ConcurrentHashMap<>();
    private final BackgroundWorker worker = new BackgroundWorker("review-answers", log);

    public ReviewAnswers(AgentTaskStore tasks, AgentTurnStore turnStore, AgentTurnService turns, AgentServingGate gate, HeldAnswers answers,
            TaskPullRequestOwnership ownership, PullRequestTaskService pullRequestTasks, PullRequestService pullRequests, PullRequestRefreshService refresh,
            PrDetailStore details, DevelopmentGitInspector git, GitBrowseService browse, AgentRuleService rules,
            WorkspaceHostingService hosting, Clock clock, RepositoryAccess access)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turnStore = requireNonNull(turnStore, "turnStore is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.gate = requireNonNull(gate, "gate is null");
        this.answers = requireNonNull(answers, "answers is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.pullRequestTasks = requireNonNull(pullRequestTasks, "pullRequestTasks is null");
        this.access = requireNonNull(access, "access is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.refresh = requireNonNull(refresh, "refresh is null");
        this.details = requireNonNull(details, "details is null");
        this.git = requireNonNull(git, "git is null");
        this.browse = requireNonNull(browse, "browse is null");
        this.rules = requireNonNull(rules, "rules is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    private record Pushed(String head, Moved moved) {}

    /** The newest comment nobody answers yet, by its id, and when it was written. */
    public record Unanswered(long commentId, Instant at) {}

    /**
     * What waits for an answer on the user's own pull request: the newest comment a person left on its code, once they have been quiet for
     * {@link #QUIET} and the pull request's task has nothing to do.
     */
    public Optional<Unanswered> unanswered(String workspaceId, PullRequest pr)
    {
        Optional<TaskId> task = pullRequestTasks.find(workspaceId, pr.repo(), pr.number()).map(AgentTask::id);
        return answers.unasked(pr, task).stream().flatMap(thread -> thread.latest().createdAt().map(at -> new Unanswered(thread.latestCommentId(), at)).stream())
                .max(Comparator.comparing(Unanswered::at)).filter(newest -> !newest.at().isAfter(clock.instant().minus(QUIET)))
                .filter(_ -> task.flatMap(turnStore::findActive).isEmpty());
    }

    /** Why the agent is not to answer the comments, as far as stored data tells. */
    public Optional<String> cannotStart(String workspaceId, PullRequest pr, Instant commented)
    {
        Optional<AgentTask> known = pullRequestTasks.find(workspaceId, pr.repo(), pr.number()).filter(task -> task.state() == TaskState.OPEN);
        boolean changed = pr.headPushedAt() != null && pr.headPushedAt().isAfter(commented)
                // What the user sent with earlier answers says nothing about a comment written meanwhile.
                && known.filter(task -> pullRequestHead(pr).filter(head -> answers.stoodOn(task.id(), head)).isPresent()).isEmpty();
        if (changed) {
            return Optional.of("The branch changed after the comments");
        }
        return known.flatMap(task -> {
            return task.defaults().developmentAutomation().filter(DevelopmentAutomation::reviewFix).isPresent()
                    ? Optional.of("Its task answers reviewers itself") : takenUp(task, commented);
        });
    }

    /** Why the agent is not to mend the pull request, as far as stored data tells. */
    public Optional<String> cannotMend(String workspaceId, PullRequest pr, Instant seen)
    {
        if (pr.headPushedAt() != null && pr.headPushedAt().isAfter(seen)) {
            return Optional.of("The branch changed since");
        }
        return pullRequestTasks.find(workspaceId, pr.repo(), pr.number()).filter(task -> task.state() == TaskState.OPEN).flatMap(task -> {
            // Held work cannot wait in the task's queue, and what is at work there most likely ends in a push, which runs the checks anew.
            if (turnStore.findActive(task.id()).isPresent()) {
                return Optional.of("Its task is at work");
            }
            return answers.waiting(task.id()).stream().anyMatch(row -> row.chore().isPresent()) ? Optional.of("Its fix waits for you") : takenUp(task, seen);
        });
    }

    /** Whether the user deals with the task themself since then, or has to first. */
    private Optional<String> takenUp(AgentTask task, Instant since)
    {
        List<AgentTurn> all = turnStore.list(task.id());
        if (all.stream().anyMatch(turn -> turn.createdAt().isAfter(since) && TaskTurnWords.attended(turn) && !turn.idempotencyKey().startsWith("rule:"))) {
            return Optional.of("You took it up in its task");
        }
        return all.stream().max(Comparator.comparing(AgentTurn::createdAt)).flatMap(AgentTurn::developmentResult).filter(DevelopmentResultReport::asks)
                .map(_ -> "Its task waits for your answer");
    }

    /**
     * What an agent was given to do.
     *
     * @param commentId the newest comment, or what stands for the chore, by which it is known what the user made of the work
     * @param what it in words, such as "3 comments by kenji-mori" or "its failing checks"
     * @param turnKey the idempotency key of the message that asked for it
     */
    public record Given(TaskId task, long commentId, String what, String turnKey)
    {
        public Given
        {
            requireNonNull(task, "task is null");
            checkText(what, "what");
            checkText(turnKey, "turnKey");
        }
    }

    /** What the rule's start came to: what it gave the agent, or why it gave nothing. */
    public record Start(Optional<Given> given, Optional<String> skipped)
    {
        public Start
        {
            requireNonNull(given, "given is null");
            requireNonNull(skipped, "skipped is null");
        }

        private static Start not(String reason)
        {
            return new Start(Optional.empty(), Optional.of(reason));
        }
    }

    /**
     * Has the pull request's own task answer the comments its reviewers left, in the words of the rule that starts it. The task's checkout
     * first moves on to the pull request's newest commit; one with work of its own is left alone.
     *
     * @param sends the rule, where the user handed it the push and the replies too; answers that leave nothing for them to read then go out by themselves
     */
    public Start start(String workspaceId, PullRequest pr, String rule, Optional<RuleAuthorization> sends)
    {
        List<ReviewThreadItem> threads = answers.fromPushers(pr, answers.unasked(pr, pullRequestTasks.find(workspaceId, pr.repo(), pr.number()).map(AgentTask::id)));
        if (threads.isEmpty()) {
            return Start.not("Nobody who can push to the repository asked for it");
        }
        return begin(workspaceId, pr, task -> {
            List<ReviewThreadItem> asked = withUnfinished(task, pr, threads);
            String sent = answers.prepare(task, pr, asked, rule, sends.map(ReviewAnswers::sender), !hosting.publishesPrivately(workspaceId));
            return new Given(task.id(), threads.getFirst().latestCommentId(), comments(asked), sent);
        });
    }

    /**
     * Has the pull request's own task mend what keeps it from merging, in the words of the rule that starts it. What it makes joins the
     * answers that wait, so that one click sends both.
     *
     * @param seen when the chore was seen
     * @param sends the rule, where the user handed it the push too; it then goes out by itself once its tests pass and, where everyone may read it, the agent found
     *     nothing private in it
     */
    public Start mend(String workspaceId, PullRequest pr, Chore chore, Instant seen, String rule, Optional<RuleAuthorization> sends)
    {
        return begin(workspaceId, pr, task -> {
            DevelopmentPublicationRoute route = git.route(task.taskWorktree().orElseThrow());
            String base = route.sourceRemote() + "/" + route.baseBranch();
            String conflict = "it onto " + base + ", which is fetched already, and solve the conflicts so that what both sides changed stays";
            String what = switch (chore) {
                case FAILING_CHECKS -> "The checks failed on its last push. Find out why with read_pull_request_ci and fix the cause. Where a test fails, decide which of the "
                        + "two is wrong, the code or the test, and fix that one. Run the tests that cover it."
                        + (Boolean.FALSE.equals(pr.mergeable()) ? " It also conflicts with its base branch, so first rebase " + conflict + "." : "");
                case CONFLICT -> "It conflicts with its base branch. Rebase " + conflict + ". Then run the tests that cover the files in conflict.";
            };
            String sent = answers.mend(task, pr, chore, seen, what, rule, sends.map(ReviewAnswers::sender), !hosting.publishesPrivately(workspaceId));
            return new Given(task.id(), seen.getEpochSecond(), chore == Chore.CONFLICT ? "its conflict with " + route.baseBranch() : "its failing checks", sent);
        });
    }

    private static HeldAnswers.Sender sender(RuleAuthorization rule)
    {
        return new HeldAnswers.Sender(rule.ruleId(), rule.ruleVersion());
    }

    /** Gives the pull request's own task work, once its checkout stands on the pull request's newest commit or on what already waits. */
    private Start begin(String workspaceId, PullRequest pr, Function<AgentTask, Given> ask)
    {
        AgentTask task = pullRequestTasks.assign(workspaceId, pr.repo(), pr.number());
        return withLock(operations.get(task.id()), () -> {
            if (waiting(task.id())) {
                // What the last round finished is saved, or sent as the user approved, before the new work joins it.
                checkOne(task.id());
            }
            String head = pullRequestTasks.fetchHead(workspaceId, pr.repo(), pr.number());
            AtomicReference<Optional<String>> kept = new AtomicReference<>(Optional.empty());
            turns.synchronizeWorktree(task.id(), tasks.require(task.id()).version(), found -> kept.set(takeOn(found, head)));
            return kept.get().map(Start::not).orElseGet(() -> new Start(Optional.of(ask.apply(tasks.require(task.id()))), Optional.empty()));
        });
    }

    /** The comments, oldest first, with those of a round that failed, which the agent takes up again. What the user stopped makes way for the new ones. */
    private List<ReviewThreadItem> withUnfinished(AgentTask task, PullRequest pr, List<ReviewThreadItem> threads)
    {
        List<ReviewFixReply> rows = answers.waiting(task.id());
        boolean failed = !rows.isEmpty() && standing(task, rows).state() == State.FAILED;
        return Stream.concat(threads.stream(), failed ? answers.comments(pr, rows).values().stream() : Stream.empty())
                .limit(DevelopmentResultReport.MAXIMUM_REVIEW_REPLIES)
                .sorted(Comparator.comparing(thread -> thread.latest().createdAt().orElse(Instant.EPOCH)))
                .collect(toImmutableList());
    }

    private static String comments(List<ReviewThreadItem> threads)
    {
        List<String> authors = threads.stream().map(thread -> thread.latest().author()).distinct().collect(toImmutableList());
        String more = switch (authors.size()) {
            case 0, 1 -> "";
            case 2 -> " and " + authors.getLast();
            default -> " and " + (authors.size() - 1) + " others";
        };
        return threads.size() + (threads.size() == 1 ? " comment by " : " comments by ") + (authors.isEmpty() ? "a reviewer" : authors.getFirst()) + more;
    }

    /** Moves the task on to the pull request's newest commit, or says what keeps it from it. */
    private Optional<String> takeOn(AgentTask task, String head)
    {
        TaskWorktree worktree = task.taskWorktree().orElseThrow();
        // Commits the user has not pushed stay theirs to push; those of held work go out with the next click.
        return git.catchUp(worktree, head).or(() -> git.committedHead(worktree).filter(commit -> commit.equals(head) || answers.goesOn(task.id(), commit)).isPresent()
                ? Optional.empty() : Optional.of("Its task has commits you have not pushed"));
    }

    /** What the user made of the round that answered a comment, which one click sends, or what settled it without them; empty while any of it waits. */
    public Optional<Outcome> outcome(TaskId taskId, long commentId)
    {
        List<ReviewFixReply> round = answers.round(taskId, commentId);
        if (round.isEmpty() || round.stream().anyMatch(ReviewFixReply::waiting)) {
            return Optional.empty();
        }
        List<ReviewFixReply> sent = round.stream().filter(row -> row.postedAt().isPresent()).collect(toImmutableList());
        return Optional.of(new Outcome(!sent.isEmpty(), sent.stream().anyMatch(row -> changed(taskId, row)), sent.stream().anyMatch(row -> row.postAt().isPresent()),
                sent.isEmpty() ? answers.find(taskId, commentId).flatMap(ReviewFixReply::failure) : Optional.empty()));
    }

    private boolean changed(TaskId taskId, ReviewFixReply row)
    {
        return HeldAnswers.changed(row) || row.chore().isEmpty() && row.reply().filter(written(taskId, row.commentId())::contains).isEmpty();
    }

    /**
     * @param changed whether the user changed any of the agent's words, or had it change them, before they sent them
     * @param itself whether it went out without their look
     * @param reason why nothing was sent
     */
    public record Outcome(boolean sent, boolean changed, boolean itself, Optional<String> reason)
    {
        public Outcome
        {
            requireNonNull(reason, "reason is null");
        }

        /** Whether the user read it and chose not to send it. */
        public boolean declined()
        {
            return reason.filter(HeldAnswers.NOT_SENT::equals).isPresent();
        }
    }

    /** Every reply the agent wrote for a comment, those of the answers it left the user to pick from included. */
    private Set<String> written(TaskId taskId, long commentId)
    {
        return reports(taskId).flatMap(report -> report.reviewReplies().stream()).filter(reply -> reply.commentId() == commentId)
                .flatMap(reply -> Stream.concat(Stream.of(reply.body()),
                        reply.decision().stream().flatMap(decision -> decision.choices().stream().map(ReviewDecision.Choice::reply))))
                .collect(toImmutableSet());
    }

    /** Whether answers of the task wait for the user or are being prepared, so nothing else may start work in it by itself. */
    public boolean waiting(TaskId taskId)
    {
        return !answers.waiting(taskId).isEmpty();
    }

    /** The same by pull request, whose merge would leave out what the user is about to send. */
    public boolean waiting(PullRequest pr)
    {
        return answers.waiting().stream().anyMatch(row -> belongs(row, pr));
    }

    private static boolean belongs(ReviewFixReply row, PullRequest pr)
    {
        return row.repo().equalsIgnoreCase(pr.repo()) && row.number() == pr.number();
    }

    /** Whether the user pushed a change or answered on the pull request themselves after the comment was written. */
    public boolean answeredByUser(PullRequest pr, long commentId, Instant commented)
    {
        return pr.headPushedAt() != null && pr.headPushedAt().isAfter(commented) || answers.settled(pr, commentId);
    }

    /**
     * What waits for the user in a task.
     *
     * @param chore what was mended beside the answers
     */
    public record Asking(State state, int answers, int decisions, Optional<Chore> chore, Instant since)
    {
        public Asking
        {
            requireNonNull(state, "state is null");
            requireNonNull(chore, "chore is null");
            requireNonNull(since, "since is null");
        }
    }

    /** By task, what waits for the user; nothing while the agent works on all of it, or once the user stopped it. */
    public Map<String, Asking> asking()
    {
        return rounds().filter(round -> !round.standing().quiet()).collect(toImmutableMap(round -> round.task().id().toString(), round -> {
            Standing standing = round.standing();
            List<ReviewFixReply> shown = standing.state() == State.READY ? ready(round.rows()) : round.rows();
            long decisions = replies(round.task().id(), shown).values().stream().filter(reply -> reply.decision().isPresent()).count();
            return new Asking(standing.state(), (int) shown.stream().filter(row -> row.chore().isEmpty()).count(), (int) decisions, chore(shown), standing.since());
        }));
    }

    /**
     * What an agent did for a pull request that is not on it yet, for who talks with the user about it.
     *
     * @param replies each reply after the name of the one it answers
     * @param fix what it mends beside the answers
     * @param look why the user has to look at it before it is sent; empty when their words are enough
     */
    public record Prepared(State state, Instant since, List<String> replies, Optional<Chore> fix, Optional<String> look)
    {
        public Prepared
        {
            requireNonNull(state, "state is null");
            requireNonNull(since, "since is null");
            replies = ImmutableList.copyOf(replies);
            requireNonNull(fix, "fix is null");
            requireNonNull(look, "look is null");
        }
    }

    public Optional<Prepared> prepared(PullRequest pr)
    {
        return rounds().filter(round -> belongs(round.rows().getFirst(), pr)).findFirst().map(round -> {
            List<ReviewFixReply> ready = ready(round.rows());
            Map<Long, ReviewThreadItem> comments = answers.comments(pr, ready);
            return new Prepared(round.standing().state(), round.standing().since(), ready.stream().filter(row -> row.chore().isEmpty())
                    .map(row -> author(Optional.ofNullable(comments.get(row.commentId()))) + ": " + row.reply().orElseThrow()).collect(toImmutableList()), chore(round.rows()),
                    ready.isEmpty() ? Optional.empty() : toRead(round.task().id(), ready).or(() -> untested(new Open(round.task(), pr), ready)));
        });
    }

    private static Optional<Chore> chore(List<ReviewFixReply> rows)
    {
        return rows.stream().flatMap(row -> row.chore().stream()).findFirst();
    }

    /**
     * An agent at work for a pull request, or that the user stopped, before there is anything to ask them.
     *
     * @param comments how many comments it answers and by whom, such as "3 comments by kenji-mori"
     * @param chore what it mends
     * @param sending whether everything goes out once it is done, as the user approved
     */
    public record Working(AgentTask task, PullRequest pr, Optional<String> comments, Optional<Chore> chore, boolean stopped, boolean sending, Instant since)
    {
        public Working
        {
            requireNonNull(task, "task is null");
            requireNonNull(pr, "pr is null");
            requireNonNull(comments, "comments is null");
            requireNonNull(chore, "chore is null");
            requireNonNull(since, "since is null");
        }
    }

    public List<Working> working()
    {
        return rounds().filter(round -> round.standing().quiet()).flatMap(round -> pullRequest(round.task()).map(pr -> new Working(round.task(), pr,
                        Optional.of(round.rows()).filter(rows -> rows.stream().anyMatch(row -> row.chore().isEmpty()))
                                .map(rows -> comments(ImmutableList.copyOf(answers.comments(pr, rows).values()))),
                        chore(round.rows()), round.standing().state() == State.STOPPED,
                        round.rows().stream().anyMatch(row -> row.postAt().isPresent()), round.standing().since())).stream())
                .sorted(Comparator.comparing(Working::since)).collect(toImmutableList());
    }

    private record Round(AgentTask task, List<ReviewFixReply> rows, Standing standing) {}

    private Stream<Round> rounds()
    {
        return answers.waiting().stream().collect(groupingBy(ReviewFixReply::taskId)).entrySet().stream()
                .flatMap(entry -> tasks.find(TaskId.valueOf(entry.getKey())).map(task -> new Round(task, entry.getValue(), standing(task, entry.getValue()))).stream());
    }

    /** The answers the task holds, as the card draws them; empty when none wait, or its pull request is not open any more. */
    public Optional<AnswersView> view(AgentTask task)
    {
        List<ReviewFixReply> rows = answers.waiting(task.id());
        return rows.isEmpty() ? Optional.empty() : pullRequest(task).map(pr -> view(task, pr, rows));
    }

    private AnswersView view(AgentTask task, PullRequest pr, List<ReviewFixReply> rows)
    {
        Standing standing = standing(task, rows);
        Map<Long, ReviewThreadItem> comments = answers.comments(pr, rows);
        Map<Long, ReviewThreadReply> written = replies(task.id(), rows);
        Optional<String> head = standing.state() == State.READY ? ready(rows).getFirst().head() : Optional.empty();
        TaskWorktree worktree = task.taskWorktree().orElseThrow();
        // What the pull request already has is not sent again.
        Sending sending = head.flatMap(commit -> pullRequestHead(pr).map(on -> sending(worktree, on, commit))).orElse(Sending.NOTHING);
        List<GitBrowseService.DiffFile> files = sending.files();
        Optional<DevelopmentResultReport> tested = tested(task.id(), rows, standing.state());
        AnswerChanges changes = AnswerChanges.of(files, ready(rows).stream().filter(ReviewFixReply::fixed)
                .flatMap(row -> Optional.ofNullable(comments.get(row.commentId())).stream())
                .flatMap(comment -> comment.path().map(path -> new AnswerChanges.Place(comment.latestCommentId(), path, comment.line())).stream())
                .collect(toImmutableList()));
        return new AnswersView(task.id().toString(), task.workspaceId().orElseThrow(), pr.repo(), pr.number(), pr.htmlUrl(), standing.state(), standing.since(),
                rows.stream().anyMatch(row -> row.postAt().isPresent()), head,
                sending.commits(), sending.onto(),
                files.stream().mapToInt(GitBrowseService.DiffFile::additions).sum(), files.stream().mapToInt(GitBrowseService.DiffFile::deletions).sum(),
                tested.flatMap(DevelopmentResultReport::tests),
                standing.problem().or(() -> tested.filter(report -> !passed(report)).flatMap(DevelopmentResultReport::message)),
                Optional.ofNullable(pushed.get(task.id())).map(Pushed::moved),
                rows.stream().flatMap(row -> row.chore().map(chore -> new AnswersView.Fix(row.commentId(), chore, row.head().isPresent(), row.reply())).stream()).findFirst(),
                rows.stream().filter(row -> row.chore().isEmpty()).map(row -> answer(row, Optional.ofNullable(comments.get(row.commentId())),
                        Optional.ofNullable(written.get(row.commentId())), Optional.ofNullable(changes.byComment().get(row.commentId())))).collect(toImmutableList()),
                changes.others());
    }

    /**
     * What a click pushes, which two commits settle for good.
     *
     * @param onto the base branch the commits were moved onto, so that they take the place of those on the pull request
     */
    private record Sending(int commits, Optional<String> onto, List<GitBrowseService.DiffFile> files)
    {
        private static final Sending NOTHING = new Sending(0, Optional.empty(), ImmutableList.of());
    }

    private Sending sending(TaskWorktree worktree, String on, String commit)
    {
        // What the pull request already has is not sent again, and a commit someone just pushed is not here before the next look.
        if (on.equals(commit) || !git.branchHeld(worktree, on) || git.isAncestor(worktree, commit, on)) {
            return Sending.NOTHING;
        }
        String range = on + ".." + commit;
        return Optional.ofNullable(sendings.getIfPresent(range)).orElseGet(() -> {
            Sending read = git.isAncestor(worktree, on, commit)
                    ? new Sending(git.commitsBetween(worktree, on, commit), Optional.empty(), browse.diff(worktree.canonicalWorktree(), on, commit)) : moved(worktree, on, commit);
            sendings.put(range, read);
            return read;
        });
    }

    /**
     * What a branch that was moved onto a newer base sends: all its commits, and the files the pull request changes in another way than
     * before, which are the ones where a conflict was solved. What the base branch brought is not the pull request's.
     */
    private Sending moved(TaskWorktree worktree, String on, String commit)
    {
        DevelopmentPublicationRoute route = git.route(worktree);
        String base = git.forkPoint(worktree, route, commit);
        Map<String, String> before = browse.diff(worktree.canonicalWorktree(), git.forkPoint(worktree, route, on), on).stream()
                .collect(toImmutableMap(GitBrowseService.DiffFile::path, ReviewAnswers::changedLines, (first, _) -> first));
        List<GitBrowseService.DiffFile> after = browse.diff(worktree.canonicalWorktree(), base, commit);
        Set<String> left = after.stream().map(GitBrowseService.DiffFile::path).collect(toImmutableSet());
        return new Sending(git.commitsBetween(worktree, base, commit), Optional.of(route.baseBranch()), Stream.concat(
                after.stream().filter(file -> !changedLines(file).equals(before.get(file.path()))),
                // One the pull request no longer changes shows without lines.
                before.keySet().stream().filter(not(left::contains)).map(path -> new GitBrowseService.DiffFile(path, "modified", 0, 0, Optional.empty())))
                .collect(toImmutableList()));
    }

    /** What a file's patch adds and takes away, without where; the counts stand in for the lines of one too large to have a patch. */
    private static String changedLines(GitBrowseService.DiffFile file)
    {
        return file.additions() + " " + file.deletions() + GitText.lines(file.patch().orElse("")).stream().filter(line -> line.startsWith("+") || line.startsWith("-"))
                .collect(joining("\n", "\n", ""));
    }

    private static Answer answer(ReviewFixReply row, Optional<ReviewThreadItem> comment, Optional<ReviewThreadReply> written, Optional<AnswersView.Change> change)
    {
        boolean ready = row.head().isPresent();
        return new Answer(row.commentId(), row.rootCommentId(), author(comment),
                comment.map(ReviewThreadItem::body).orElse(""), comment.flatMap(found -> found.latest().createdAt()), comment.flatMap(ReviewThreadItem::url),
                comment.flatMap(ReviewThreadItem::path), comment.flatMap(ReviewThreadItem::line), comment.flatMap(ReviewThreadItem::code),
                ready, row.reply(), row.fixed(), written.flatMap(ReviewThreadReply::test).filter(_ -> ready), change,
                // Once the user picked an answer, the question is settled.
                written.flatMap(ReviewThreadReply::decision).filter(_ -> ready && row.postAt().isEmpty()));
    }

    private static String author(Optional<ReviewThreadItem> comment)
    {
        return comment.map(found -> found.latest().author()).filter(not(String::isEmpty)).orElse("A reviewer");
    }

    private static List<ReviewFixReply> ready(List<ReviewFixReply> rows)
    {
        return rows.stream().filter(row -> row.head().isPresent()).collect(toImmutableList());
    }

    /**
     * How a task's answers stand.
     *
     * @param problem why the agent ended without them
     */
    private record Standing(State state, Instant since, Optional<String> problem)
    {
        /** Whether there is nothing to ask the user yet. */
        boolean quiet()
        {
            return state == State.WORKING || state == State.STOPPED;
        }
    }

    private Standing standing(AgentTask task, List<ReviewFixReply> rows)
    {
        Optional<ReviewFixReply> open = rows.stream().filter(row -> row.head().isEmpty()).findFirst();
        ReviewFixReply asked = open.orElse(rows.getFirst());
        Optional<AgentTurn> round = turnStore.findByIdempotencyKey(task.id(), asked.requestKey());
        Instant ended = round.flatMap(AgentTurn::endedAt).orElse(asked.requestedAt());
        if (rows.stream().anyMatch(row -> row.head().isPresent() && row.postAt().isEmpty())) {
            // The newest of the ready ones says since when; a comment that joined them is still being answered.
            Instant since = ready(rows).stream().map(row -> turnStore.findByIdempotencyKey(task.id(), row.requestKey()).flatMap(AgentTurn::endedAt).orElse(row.requestedAt()))
                    .max(Comparator.naturalOrder()).orElseThrow();
            return new Standing(pushed.containsKey(task.id()) ? State.MOVED : State.READY, since, Optional.empty());
        }
        // Approved and all ready goes out with the next pass.
        if (open.isEmpty() || round.filter(turn -> turn.state().active() || task.developmentContinuationUnfinished()).isPresent()) {
            return new Standing(State.WORKING, asked.requestedAt(), Optional.empty());
        }
        if (round.filter(turn -> turn.state() == TurnState.CANCELLED).isPresent()) {
            return new Standing(State.STOPPED, ended, Optional.empty());
        }
        Optional<DevelopmentResultReport> report = round.flatMap(AgentTurn::developmentResult);
        boolean finished = round.filter(turn -> turn.state() == TurnState.COMPLETED).isPresent() && report.filter(DevelopmentResultReport::readyForDelivery).isPresent();
        if (finished && git.committedHead(task.taskWorktree().orElseThrow()).isPresent()) {
            // The next pass saves them.
            return new Standing(State.WORKING, asked.requestedAt(), Optional.empty());
        }
        return new Standing(State.FAILED, ended, finished ? Optional.of("It left changes that are not committed.")
                : report.flatMap(DevelopmentResultReport::message).or(() -> round.flatMap(AgentTurn::terminalReason)));
    }

    /** The reports of the task's held turns, newest first. */
    private Stream<DevelopmentResultReport> reports(TaskId taskId)
    {
        return turnStore.list(taskId).stream().filter(AgentTurn::publicationHeld).sorted(Comparator.comparing(AgentTurn::createdAt).reversed())
                .flatMap(turn -> turn.developmentResult().stream());
    }

    /** What the agent last wrote for each of these comments. */
    private Map<Long, ReviewThreadReply> replies(TaskId taskId, List<ReviewFixReply> rows)
    {
        Set<Long> ids = rows.stream().map(ReviewFixReply::commentId).collect(toImmutableSet());
        return reports(taskId).flatMap(report -> report.reviewReplies().stream()).filter(reply -> ids.contains(reply.commentId()))
                .collect(toImmutableMap(ReviewThreadReply::commentId, reply -> reply, (newest, _) -> newest));
    }

    /** The report that says how the tests of the change ended: that of the round that failed, else of the newest round with a change, since others ran none. */
    private Optional<DevelopmentResultReport> tested(TaskId taskId, List<ReviewFixReply> rows, State state)
    {
        if (state == State.FAILED) {
            return reports(taskId).findFirst();
        }
        return rows.stream().map(ReviewFixReply::requestKey).distinct().flatMap(key -> turnStore.findByIdempotencyKey(taskId, key).stream())
                .sorted(Comparator.comparing(AgentTurn::createdAt).reversed()).flatMap(turn -> turn.developmentResult().stream())
                .filter(report -> report.readyForDelivery() && report.tests().isPresent()).findFirst();
    }

    private static boolean passed(DevelopmentResultReport report)
    {
        return report.tests().filter(run -> run.result() == TestRun.Result.PASSED).isPresent();
    }

    /**
     * What the user clicked.
     *
     * @param head the commit the card showed
     * @param replies each reply as it stands on the card, by its comment
     * @param picked which of its two answers they picked for a comment that asks for their decision, by its comment
     */
    public record Click(String head, Map<Long, String> replies, Map<Long, Integer> picked)
    {
        public Click
        {
            checkText(head, "head");
            replies = ImmutableMap.copyOf(replies);
            picked = ImmutableMap.copyOf(picked);
            replies.values().forEach(reply -> checkText(reply, "reply", ReviewThreadReply.MAXIMUM_BODY_LENGTH));
            checkArgument(picked.values().stream().allMatch(choice -> choice >= 0 && choice < ReviewDecision.CHOICES), "Unknown answer");
        }
    }

    /**
     * What a click sent.
     *
     * @param failed replies that may not have been posted; none of them is sent again
     * @param changing whether the agent first makes the change the user picked, and everything goes out after that
     */
    public record Sent(int commits, int replies, int failed, boolean changing) {}

    /** Pushes the commit the user saw and posts their replies, or first has the agent make the change they picked. */
    public Sent send(AgentTask task, Click click)
    {
        return withLock(operations.get(task.id()), () -> {
            PullRequest pr = requirePullRequest(task);
            refresh.refreshDetail(read(task, pr));
            List<ReviewFixReply> ready = ready(answers.settled(task.id(), pr));
            if (ready.isEmpty()) {
                throw new AgentConflictException("Nothing waits to be sent any more");
            }
            if (ready.stream().anyMatch(row -> !row.head().orElseThrow().equals(click.head()))) {
                throw new AgentConflictException("The answers changed since you opened them; look at them again");
            }
            Map<Long, ReviewThreadReply> written = replies(task.id(), ready);
            ImmutableList.Builder<HeldAnswers.Picked> changes = ImmutableList.builder();
            Map<Long, String> replies = new HashMap<>(click.replies());
            for (ReviewFixReply row : ready) {
                Optional.ofNullable(written.get(row.commentId())).flatMap(ReviewThreadReply::decision).ifPresent(decision -> {
                    ReviewDecision.Choice choice = decision.choices().get(click.picked().getOrDefault(row.commentId(), 0));
                    replies.putIfAbsent(row.commentId(), choice.reply());
                    if (choice.change()) {
                        changes.add(new HeldAnswers.Picked(row.commentId(), decision.question(), choice.label()));
                    }
                });
            }
            List<HeldAnswers.Picked> picked = changes.build();
            if (!picked.isEmpty()) {
                requireFree(task);
                requireFits(task, pr);
                answers.changeAndSend(tasks.require(task.id()), picked, replies, !hosting.publishesPrivately(task.workspaceId().orElseThrow()));
                return new Sent(0, 0, 0, true);
            }
            return delivered(() -> deliver(task, pr, click.head(), replies, false));
        });
    }

    /**
     * Sends what waits, on the user's words to the Assistant. Words that mean the card before them count as its click. Any others, such as to fix
     * the comments, let out only what leaves nothing for them to read.
     *
     * @param seen whether the words mean what the user has before them, or say themselves that it is to be sent
     * @param merges whether they also say to merge the pull request, which then waits for nobody to read the change
     * @throws AgentConflictException when it waits for their click after all, with the reason
     */
    public Sent sendOnWords(AgentTask task, boolean seen, boolean merges)
    {
        return withLock(operations.get(task.id()), () -> {
            checkOne(task.id());
            List<ReviewFixReply> rows = answers.waiting(task.id());
            if (rows.isEmpty()) {
                throw new AgentConflictException("Nothing waits to be sent any more");
            }
            requireReady(standing(task, rows).state());
            List<ReviewFixReply> ready = ready(rows);
            String head = ready.getFirst().head().orElseThrow();
            toDecide(task.id(), ready).ifPresent(ReviewAnswers::keep);
            if (seen) {
                return send(task, new Click(head, ImmutableMap.of(), ImmutableMap.of()));
            }
            requireFree(task);
            Open open = settle(task.id(), refresh::refreshDetail).orElseThrow(() -> new AgentConflictException("Nothing waits to be sent any more"));
            toRead(task.id(), ready).or(() -> staysHere(open, ready, ready, merges)).ifPresent(ReviewAnswers::keep);
            return delivered(() -> deliver(open.task(), open.pr(), head, ImmutableMap.of(), !merges));
        });
    }

    private static void requireReady(State state)
    {
        switch (state) {
            case READY -> {}
            case WORKING -> throw new AgentConflictException("The agent is still at it");
            case STOPPED -> throw new AgentConflictException("You stopped the agent before it was done");
            case FAILED -> throw new AgentConflictException("The agent did not finish it");
            case MOVED -> throw new AgentConflictException("The branch has new commits it does not stand on");
        }
    }

    private static void keep(String reason)
    {
        throw new AgentConflictException(reason + ", so look at it first");
    }

    /** What went out; a refusal of the delivery is one the user reads. */
    private static Sent delivered(Supplier<Sent> delivery)
    {
        try {
            return delivery.get();
        }
        catch (IllegalStateException refused) {
            throw new AgentConflictException(refused.getMessage());
        }
    }

    /** The two writes: exactly {@code head}, on nothing but what the task knows of the branch, and then the replies. */
    private Sent deliver(AgentTask task, PullRequest pr, String head, Map<Long, String> replies, boolean unread)
    {
        return RepositoryAccess.as(access.actor(task)).call(() -> sendAnswers(task, pr, head, replies, unread));
    }

    private Sent sendAnswers(AgentTask task, PullRequest pr, String head, Map<Long, String> replies, boolean unread)
    {
        TaskWorktree worktree = task.taskWorktree().orElseThrow();
        if (git.unfinished(worktree).isPresent()) {
            throw new AgentConflictException("The agent is just moving the branch. Nothing was sent; try again once it is done");
        }
        DevelopmentPublicationRoute route = git.route(worktree);
        Optional<String> remote = git.inspectPublication(worktree, route).remoteHeadSha();
        int commits = 0;
        if (remote.filter(head::equals).isEmpty()) {
            requireFits(task, pr);
            String on = remote.filter(found -> git.branchHeld(worktree, found))
                    .orElseThrow(() -> new AgentConflictException("Someone pushed to this branch a moment ago. Nothing was sent; look at it again in a minute"));
            if (!git.isAncestor(worktree, head, on)) {
                commits = sending(worktree, on, head).commits();
                git.pushDevelopmentHead(worktree, route, head, remote);
                checkState(git.inspectPublication(worktree, route).remoteHeadSha().filter(head::equals).isPresent(),
                        "GitHub did not confirm the push, so no reply was posted; look at the pull request");
            }
        }
        HeldAnswers.Sent sent = answers.post(task.id(), pr, replies, unread);
        worker.attempt("The pull request could not be read after its answers were sent", () -> refresh.refreshDetail(read(task, pr)));
        return new Sent(commits, sent.posted(), sent.failed(), false);
    }

    /** Refuses when the answers no longer fit the branch, which the card then shows. */
    private void requireFits(AgentTask task, PullRequest pr)
    {
        look(task, pr);
        if (pushed.containsKey(task.id())) {
            throw new AgentConflictException("The branch has new commits the answers do not stand on. Nothing was sent");
        }
    }

    /** Refuses to ask the agent for more while something runs in its task, since held work cannot wait in the queue. */
    private void requireFree(AgentTask task)
    {
        if (busy(tasks.require(task.id()))) {
            throw new AgentConflictException("The agent is still busy in this task. Try again once it is done");
        }
    }

    private boolean busy(AgentTask task)
    {
        return turnStore.findActive(task.id()).isPresent() || task.developmentContinuationUnfinished() || task.worktreeMutationClaim().isPresent();
    }

    /** Tells the agent what the user wants changed about one answer; the card comes back once it is ready. */
    public void change(AgentTask task, long commentId, String said)
    {
        checkText(said, "said", SAID);
        withLock(operations.get(task.id()), () -> {
            requireFree(task);
            answers.change(tasks.require(task.id()), commentId, said.strip());
        });
    }

    /** Sends nothing; the commits stay in the task. */
    public void keep(AgentTask task)
    {
        withLock(operations.get(task.id()), () -> leave(task.id(), HeldAnswers.NOT_SENT));
    }

    /** Stops the agent and keeps its comments, so the user can start it again. */
    public void stop(AgentTask task)
    {
        withLock(operations.get(task.id()), () -> stopAgent(task.id()));
    }

    /** Has the agent go on after it stopped, a test failed, or someone pushed to the branch. */
    public void again(AgentTask task)
    {
        withLock(operations.get(task.id()), () -> {
            requireFree(task);
            PullRequest pr = requirePullRequest(task);
            List<ReviewFixReply> rows = answers.waiting(task.id());
            String why = pushed.containsKey(task.id()) ? moveOn(task, pr) : switch (rows.isEmpty() ? State.READY : standing(task, rows).state()) {
                case STOPPED -> "The user stopped you and now wants you to go on.";
                case FAILED -> tested(task.id(), rows, State.FAILED).flatMap(DevelopmentResultReport::tests).flatMap(TestRun::failing)
                        .map(test -> "The test " + test + " fails after your change. Find out which of the two is wrong and fix that one.")
                        .orElse("You did not finish. Go on where you stopped.");
                case WORKING, READY, MOVED -> throw new AgentConflictException("There is nothing to start again");
            };
            answers.again(tasks.require(task.id()), pr, why);
            pushed.remove(task.id());
        });
    }

    private String moveOn(AgentTask task, PullRequest pr)
    {
        pullRequestTasks.fetchHead(task.workspaceId().orElseThrow(), pr.repo(), pr.number());
        return "The pull request has new commits that your work does not stand on. Rebase your commits that are not on it yet onto " + PullRequestTaskService.headRef(pr.number())
                + ", keep what both sides changed, and run the tests that cover your change.";
    }

    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "PT15S", scheduler = "workflowScheduler")
    public void check()
    {
        if (gate.isReady()) {
            worker.runUnlessBusy("Answers to reviewers could not be checked", this::checkAll);
        }
    }

    void checkAll()
    {
        Set<TaskId> waiting = answers.waiting().stream().map(row -> TaskId.valueOf(row.taskId())).collect(toImmutableSet());
        pushed.keySet().retainAll(waiting);
        waiting.forEach(id -> worker.attempt("The answers of task " + id + " could not be checked", () -> withLock(operations.get(id), () -> checkOne(id))));
    }

    /** What waits in a task for its open pull request. */
    private record Open(AgentTask task, PullRequest pr) {}

    /** Lets go of what the user settled themself on the pull request, as {@code refreshing} it shows; empty when nothing waits any more. */
    private Optional<Open> settle(TaskId id, Consumer<PullRequestRead> refreshing)
    {
        Optional<AgentTask> found = tasks.find(id).filter(task -> task.state() == TaskState.OPEN && task.archivedAt().isEmpty());
        found.flatMap(this::pullRequest).ifPresent(pr -> refreshing.accept(read(found.orElseThrow(), pr)));
        Optional<PullRequest> open = found.flatMap(this::pullRequest);
        if (open.isEmpty()) {
            leave(id, "The pull request or its task was closed");
            return Optional.empty();
        }
        AgentTask task = found.orElseThrow();
        PullRequest pr = open.orElseThrow();
        if (answers.settled(id, pr).isEmpty()) {
            stopAgent(id);
            return Optional.empty();
        }
        if (look(task, pr)) {
            leave(id, "You pushed your own change");
            return Optional.empty();
        }
        return Optional.of(new Open(task, pr));
    }

    /** Lets go of what the user settled themself, saves the answers of a round that ended, and sends the ones they let go out by themselves. */
    private void checkOne(TaskId id)
    {
        Optional<Open> open = settle(id, read -> pullRequests.warmDetail(read, DETAIL_FRESHNESS)).filter(each -> !busy(each.task()));
        if (open.isEmpty()) {
            return;
        }
        AgentTask task = open.orElseThrow().task();
        answers.waiting(id).stream().filter(row -> row.head().isEmpty()).map(ReviewFixReply::requestKey).distinct()
                .flatMap(key -> turnStore.findByIdempotencyKey(id, key).stream()).filter(turn -> turn.state().terminal())
                .forEach(turn -> answers.ended(turn, git.committedHead(task.taskWorktree().orElseThrow()), pullRequestHead(open.orElseThrow().pr())));
        if (ready(answers.waiting(id)).stream().anyMatch(row -> row.postAt().isPresent())) {
            // Nobody looks at the pull request before this goes out, so what happened there a moment ago counts as well.
            settle(id, refresh::refreshDetail).ifPresent(this::sendByItself);
        }
    }

    private void sendByItself(Open open)
    {
        TaskId id = open.task().id();
        List<ReviewFixReply> ready = ready(answers.waiting(id));
        // They read the replies that go with what they picked, and said to push it. With anything else in it to read, they look first.
        List<ReviewFixReply> unread = ready.stream().filter(not(HeldAnswers::picked)).collect(toImmutableList());
        if (!ready.stream().allMatch(this::approved) || toRead(id, unread).or(() -> staysHere(open, ready, unread, false)).isPresent()) {
            answers.askUser(id);
            return;
        }
        try {
            deliver(open.task(), open.pr(), ready.getFirst().head().orElseThrow(), ImmutableMap.of(), true);
        }
        catch (RuntimeException failure) {
            log.warn("What the user let go out of task {} could not be sent, so they are asked again", id, failure);
            answers.askUser(id);
        }
    }

    /** Whether it may go out by itself: the user let it, or handed that to the rule that asked for it, which still stands as they left it. */
    private boolean approved(ReviewFixReply row)
    {
        return row.postAt().isPresent() && HeldAnswers.sender(row).map(rule -> rules.authorization(rule.ruleId(), rule.version()).isPresent()).orElse(true);
    }

    /** What there is for the user to read before an answer goes out under their name: a choice that is theirs, or words that say more than that it is done. */
    private Optional<String> toRead(TaskId taskId, List<ReviewFixReply> answered)
    {
        return toDecide(taskId, answered).or(() -> answered.stream()
                .anyMatch(row -> row.chore().isEmpty() && !(row.fixed() && ReviewReplyForm.onlyDone(row.reply().orElseThrow())))
                ? Optional.of("A reply says more than “done”") : Optional.empty());
    }

    private Optional<String> toDecide(TaskId taskId, List<ReviewFixReply> answered)
    {
        return replies(taskId, answered).values().stream().anyMatch(reply -> reply.decision().isPresent())
                ? Optional.of("A reviewer asks something that only you can decide") : Optional.empty();
    }

    /**
     * What keeps a change that nobody read on this Mac: a reviewer wrote again, its tests did not show that it works, nobody looked for private
     * text in it, or the host would merge it by itself. All but the first are past once its commit is on the pull request. A repository can
     * become public meanwhile.
     *
     * @param unread those of {@code ready} the user said nothing about
     * @param merges whether they said to merge the pull request
     */
    private Optional<String> staysHere(Open open, List<ReviewFixReply> ready, List<ReviewFixReply> unread, boolean merges)
    {
        AgentTask task = open.task();
        PullRequest pr = open.pr();
        if (answers.wentOn(pr, unread)) {
            return Optional.of("A reviewer wrote again");
        }
        TaskWorktree worktree = task.taskWorktree().orElseThrow();
        String commit = ready.getFirst().head().orElseThrow();
        if (pullRequestHead(pr).filter(on -> on.equals(commit) || git.branchHeld(worktree, on) && git.isAncestor(worktree, commit, on)).isPresent()) {
            return Optional.empty();
        }
        Optional<String> untested = untested(open, ready);
        if (untested.isPresent()) {
            return untested;
        }
        if (!ready.stream().allMatch(HeldAnswers::looked) && !hosting.publishesPrivately(task.workspaceId().orElseThrow())) {
            return Optional.of("Everyone may read it, and nobody looked for private text in it yet");
        }
        return merges || unread.isEmpty() ? Optional.empty() : details.find(pr.id()).filter(StoredPrDetail::mayMergeByItself).map(_ -> "The pull request may merge by itself");
    }

    private Optional<String> untested(Open open, List<ReviewFixReply> ready)
    {
        if (tested(open.task().id(), ready, State.READY).filter(ReviewAnswers::passed).isPresent()) {
            return Optional.empty();
        }
        List<GitBrowseService.DiffFile> files = pullRequestHead(open.pr())
                .map(on -> sending(open.task().taskWorktree().orElseThrow(), on, ready.getFirst().head().orElseThrow()).files()).orElse(ImmutableList.of());
        return !files.isEmpty() && files.stream().allMatch(file -> PROSE.matcher(file.path()).matches()) ? Optional.empty() : Optional.of("The tests of the change did not run");
    }

    /**
     * Notes whether the pull request has commits the task's branch never had.
     *
     * @return whether the user pushed a change of their own, which takes the answers' place
     */
    private boolean look(AgentTask task, PullRequest pr)
    {
        TaskWorktree worktree = task.taskWorktree().orElseThrow();
        Optional<String> head = pullRequestHead(pr);
        if (head.filter(found -> !git.branchHeld(worktree, found)).isPresent()) {
            String now = head.orElseThrow();
            if (Optional.ofNullable(pushed.get(task.id())).filter(known -> known.head().equals(now)).isPresent()) {
                return false;
            }
            pullRequestTasks.fetchHead(task.workspaceId().orElseThrow(), pr.repo(), pr.number());
            DevelopmentGitInspector.Newer newer = git.newer(worktree, git.route(worktree), now);
            if (newer.own() && !newer.onlyBase()) {
                return true;
            }
            pushed.put(task.id(), new Pushed(now, new Moved(newer.own() || newer.onlyBase() ? Optional.empty() : Optional.of(newer.author()), newer.commits())));
            return false;
        }
        // The user's own later work in the task may have replaced the commit the answers stand on. So may a round that is not saved yet, whose
        // new commit takes its place.
        List<ReviewFixReply> rows = answers.waiting(task.id());
        if (rows.stream().allMatch(row -> row.head().isPresent()) && rows.stream().findFirst().flatMap(ReviewFixReply::head).filter(on -> !git.holds(worktree, on)).isPresent()) {
            pushed.put(task.id(), new Pushed("", new Moved(Optional.empty(), 0)));
        }
        else {
            pushed.remove(task.id());
        }
        return false;
    }

    private void leave(TaskId id, String reason)
    {
        answers.drop(id, reason);
        pushed.remove(id);
        stopAgent(id);
    }

    private void stopAgent(TaskId id)
    {
        turnStore.findActive(id).filter(AgentTurn::publicationHeld).ifPresent(turn -> turns.cancelActive(turn.id()));
    }

    /** Changes with what no write to the database tells: the pushes the answers do not stand on. */
    public int unsaved()
    {
        return pushed.hashCode();
    }

    private Optional<PullRequest> pullRequest(AgentTask task)
    {
        return ownership.linkedPullRequest(task).filter(TaskPullRequestOwnership::isOpen);
    }

    private PullRequest requirePullRequest(AgentTask task)
    {
        return pullRequest(task).orElseThrow(() -> new AgentConflictException("The pull request is not open any more"));
    }

    private Optional<String> pullRequestHead(PullRequest pr)
    {
        return Optional.ofNullable(details.findHeadShas(ImmutableSet.of(pr.id())).get(pr.id()));
    }

    private PullRequestRead read(AgentTask task, PullRequest pr)
    {
        return pullRequests.prepareRead(task.workspaceId().orElseThrow(), pr.repo(), pr.number());
    }

    @PreDestroy
    public void close()
    {
        worker.close();
    }
}
