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
package io.github.shiftinglabs.shifting.app.notices;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Multimaps;
import com.google.common.collect.Sets;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentQuestion;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.QuestionToolInput;
import io.github.shiftinglabs.shifting.app.assistant.AssistantDecisions;
import io.github.shiftinglabs.shifting.app.assistant.AssistantSettings;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.rules.RuleWork;
import io.github.shiftinglabs.shifting.app.service.epic.EpicNextWork;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRule;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleView;
import io.github.shiftinglabs.shifting.app.utils.ContextText;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.Artifact;
import io.github.shiftinglabs.shifting.core.domain.AssistantAssessment;
import io.github.shiftinglabs.shifting.core.domain.AssistantFollow;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import io.github.shiftinglabs.shifting.core.domain.DelegatedPick;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RuleRun;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewRunOverview;
import io.github.shiftinglabs.shifting.core.store.ArtifactStore;
import io.github.shiftinglabs.shifting.core.store.AssistantFollowStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin.Kind.CREATE_DRAFT_PR;
import static io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin.Kind.REFINE_SUMMARY;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.QUESTION_TOOL;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.lineExcerpt;
import static io.github.shiftinglabs.shifting.core.review.ReviewFinding.SEVERITIES;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/** Reads local facts without opening transcripts, contacting providers, or changing execution. */
@Service
public class AppNoticeService
{
    // Marks a notice that opens an Artifacts conversation, whose id the notice's task id holds; the app reads the same prefix.
    private static final String ARTIFACT_NOTICE = "artifact:";
    // A rule whose record lets it move up, and a rule's finished work asking what the user makes of it; the app reads the same prefixes.
    // The move-up card belongs to no task or repository, so it names the rules in their place, and its task names the step and the rule's
    // job, which the app words its question by: rule:<id>:suggest:REVIEW.
    private static final String RULE_NOTICE = "rule:";
    private static final String SUGGEST = ":suggest";
    private static final String ACTIVATE = ":activate";
    private static final String ACT = ":act";
    private static final String RULE_RESULT_NOTICE = "rule-result:";
    private static final String RULES = "rules";
    private static final String DECIDE_NOTICE = "decide:";
    // Replies Auto-Review fix holds for the user to check; the app reads the same prefix and answers the card in place.
    private static final String REPLIES_NOTICE = "replies:";
    // A task's finished turn, as against a rule-created review's result.
    private static final String FINISHED_NOTICE = "finished:";
    private static final String QUIET_FINISHES_OFF = "Quiet finishes is off, so every finished turn tells you.";
    /** How much of an agent's own outcome report a finished card carries; the task holds all of it. */
    private static final int REPORTED = 400;
    /** What a review's verdict is read from; its runs carry their whole evidence, so parsing them was most of a rebuild. */
    private static final List<String> VERDICT_TABLES = ImmutableList.of("agent_review_run", "agent_review_finding");

    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final AgentApprovalStore approvals;
    // Cards the Assistant is reading for the user: one it then answers never alerts, and one it leaves appears once the read ends.
    private final Set<ApprovalId> reading = ConcurrentHashMap.newKeySet();
    private final Set<TurnId> questionsReading = ConcurrentHashMap.newKeySet();
    private final QueuedInputStore queues;
    private final AgentReviewStore reviews;
    private final PullRequestStore pullRequests;
    private final TaskPullRequestOwnership ownership;
    private final CiAutofixStore ciRuns;
    private final EpicNextWork next;
    private final ArtifactStore artifacts;
    private final WorkspaceStore workspaces;
    private final TaskWatchdog watchdog;
    private final AgentRuleService rules;
    private final RuleWork ruleWork;
    private final AssistantFollowStore follows;
    private final ReviewFixService reviewFixes;
    // The Assistant's decisions hold notices here too, so they are looked up when the alerts are read, not when this service is built.
    private final ObjectProvider<AssistantDecisions> decisions;
    private final WriteVersion writes;
    private final AssistantSettings assistant;
    private final ToldTasks toldTasks;
    // Each review's is kept until that review's own runs or findings are written.
    private final Map<String, HeldVerdict> verdicts = new ConcurrentHashMap<>();

    public AppNoticeService(
            AgentTaskStore tasks,
            AgentTurnStore turns,
            AgentApprovalStore approvals,
            QueuedInputStore queues,
            AgentReviewStore reviews,
            PullRequestStore pullRequests,
            TaskPullRequestOwnership ownership,
            CiAutofixStore ciRuns,
            EpicNextWork next,
            ArtifactStore artifacts,
            WorkspaceStore workspaces,
            TaskWatchdog watchdog,
            AgentRuleService rules,
            RuleWork ruleWork,
            AssistantFollowStore follows,
            ReviewFixService reviewFixes,
            ObjectProvider<AssistantDecisions> decisions,
            WriteVersion writes,
            AssistantSettings assistant,
            ToldTasks toldTasks)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.queues = requireNonNull(queues, "queues is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.ciRuns = requireNonNull(ciRuns, "ciRuns is null");
        this.next = requireNonNull(next, "next is null");
        this.artifacts = requireNonNull(artifacts, "artifacts is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.watchdog = requireNonNull(watchdog, "watchdog is null");
        this.rules = requireNonNull(rules, "rules is null");
        this.ruleWork = requireNonNull(ruleWork, "ruleWork is null");
        this.follows = requireNonNull(follows, "follows is null");
        this.reviewFixes = requireNonNull(reviewFixes, "reviewFixes is null");
        this.decisions = requireNonNull(decisions, "decisions is null");
        this.writes = requireNonNull(writes, "writes is null");
        this.assistant = requireNonNull(assistant, "assistant is null");
        this.toldTasks = requireNonNull(toldTasks, "toldTasks is null");
    }

    /** Keeps a waiting card out of the notices while the Assistant reads it for the user. */
    public void hold(ApprovalId id)
    {
        reading.add(id);
    }

    /** Lets a card the Assistant has read appear again, if it still waits for the user. */
    public void release(ApprovalId id)
    {
        reading.remove(id);
    }

    /** Keeps the question a turn ended with out of the notices while the Assistant reads it for the user. */
    public void holdQuestion(TurnId asked)
    {
        questionsReading.add(asked);
    }

    /** Lets a question the Assistant has read appear again, if the turn still waits for the user's answer. */
    public void releaseQuestion(TurnId asked)
    {
        questionsReading.remove(asked);
    }

    /** Changes with what no write to the database tells: the cards and questions being read for the user, and the turns that look stuck. */
    public int unsaved()
    {
        return Objects.hash(reading, questionsReading, watchdog.stuck());
    }

    /**
     * What the app alerts on: the task notices, each Artifacts conversation whose question timed out unanswered, and the rules that wait on
     * the user: a rule whose record lets it move up, and a rule's finished work, asked about in place of its task's own result.
     */
    public List<AppNotice> alerts()
    {
        Map<String, Suggestion> suggestions = suggestions();
        Map<String, RuleRun> automatic = automaticTasks();
        ImmutableList.Builder<AppNotice> alerts = ImmutableList.builder();
        for (AppNotice notice : current()) {
            Optional<Suggestion> suggestion = Optional.ofNullable(suggestions.get(notice.taskId())).filter(any -> notice.kind() == AppNotice.Kind.TURN_FINISHED);
            AppNotice result = suggestion.map(found -> suggested(notice, found)).orElse(notice);
            resultNotice(automatic.containsKey(notice.taskId()) ? automaticResult(result, automatic.get(notice.taskId())) : result).ifPresent(alerts::add);
        }
        automaticResults().forEach(alerts::add);
        for (AgentRuleView rule : rules.movable()) {
            alerts.add(new AppNotice(RULE_NOTICE + rule.id() + ":" + rule.keptObserving().orElse(rule.recordSince()).toEpochMilli(), AppNotice.Kind.QUESTION,
                    RULE_NOTICE + rule.id() + SUGGEST + ":" + rule.rule().action(), RULES, Optional.empty(), Optional.empty(),
                    lineExcerpt(rule.rule().name(), 160), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                    "Agreed " + rule.agreed() + " of " + rule.answered() + " times. Move it to Suggest?", "Rules", RULES, Optional.empty(),
                    rules.record(rule.id()).stream().findFirst().map(RuleRun::occurredAt).orElse(rule.recordSince()), Optional.empty())
                    .delivered(AssistantReport.Delivery.PASSIVE, "Rule suggestions are optional; work is not blocked."));
        }
        for (AgentRuleService.ActivationOffer offer : rules.activatable()) {
            AgentRuleView rule = offer.rule();
            boolean watching = rule.mode() == AgentRule.Mode.OBSERVE;
            // Like a move up, but it asks to activate: rule:<id>:activate, or :act for one that only watched.
            String step = RULE_NOTICE + rule.id() + (watching ? ACT : ACTIVATE);
            alerts.add(new AppNotice(step + ":" + rule.keptObserving().orElse(rule.recordSince()).toEpochMilli(), AppNotice.Kind.QUESTION,
                    step + ":" + rule.rule().action(), RULES,
                    Optional.empty(), Optional.empty(), lineExcerpt(rule.rule().name(), 160), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                    (watching ? "Agreed " : "Used as written ") + offer.agreed() + " of " + offer.answered() + " times. Activate it?", "Rules", RULES,
                    Optional.empty(), offer.latest(), Optional.empty())
                    .delivered(AssistantReport.Delivery.PASSIVE, "Activating a rule is optional; work is not blocked."));
        }
        for (AssistantDecisions.Offer offer : decisions.getObject().offers()) {
            alerts.add(new AppNotice(DECIDE_NOTICE + offer.kind() + ":" + offer.next() + ":" + offer.since().toEpochMilli(), AppNotice.Kind.QUESTION,
                    DECIDE_NOTICE + offer.kind() + ":" + offer.next(), RULES, Optional.empty(), Optional.empty(), decisionLabel(offer.kind()), Optional.empty(),
                    Optional.empty(), Optional.empty(), Optional.empty(), "Agreed with you " + AssistantDecisions.READY_IN_ROW + " times in a row. "
                    + (offer.next() == AssistantDecisions.Level.ACT ? "Let it decide these for you?" : "Show its pick on these cards?"), "Decide for me", RULES,
                    Optional.empty(), offer.latest(), Optional.empty())
                    .delivered(AssistantReport.Delivery.PASSIVE, "Moving a kind of decision up is optional; work is not blocked."));
        }
        for (Artifact artifact : artifacts.missed()) {
            Artifact.MissedQuestion missed = artifact.missed().orElseThrow();
            workspaces.findById(artifact.workspaceId()).ifPresent(workspace -> alerts.add(new AppNotice(ARTIFACT_NOTICE + missed.approvalId(), AppNotice.Kind.QUESTION,
                    artifact.id(), artifact.workspaceId(), Optional.empty(), Optional.empty(), lineExcerpt(artifact.title(), 160), Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(), lineExcerpt("Timed out: " + question(missed.detail()), 280), workspace.monitoredRepository().fullName(),
                    missed.laneId(), Optional.empty(), missed.at(), Optional.empty())));
        }
        return alerts.build().stream().map(AppNoticeService::reported).map(this::standing).collect(ImmutableList.toImmutableList());
    }

    /** A turn's question names the read it stands on, and says when it is being read again. */
    private AppNotice standing(AppNotice notice)
    {
        if (!notice.id().startsWith(WaitingCards.QUESTION)) {
            return notice;
        }
        List<AssistantAssessment> jobs = follows.assessments(notice.taskId());
        boolean running = jobs.stream().anyMatch(job -> job.state() == AssistantAssessment.State.QUEUED && job.interpret() && !job.requested() && WaitingCards.about(job, notice));
        return WaitingCards.basis(jobs, notice).map(read -> notice.standingOn(new AppNotice.Check(read.id(), running))).orElse(notice);
    }

    /** The task notices as alerts give them, without the rule and Artifacts cards the Mac also lists. */
    public List<AppNotice> taskAlerts()
    {
        return current().stream().flatMap(notice -> resultNotice(notice).stream()).map(AppNoticeService::reported).collect(ImmutableList.toImmutableList());
    }

    /** These tasks' notices as alerts give them. */
    public List<AppNotice> taskAlerts(Collection<TaskId> taskIds)
    {
        return current(taskIds).stream().flatMap(notice -> resultNotice(notice).stream()).map(AppNoticeService::reported).collect(ImmutableList.toImmutableList());
    }

    /** Whether a finished turn reaches the user: delivered work, or a question, the agent's own or one the Assistant found the user must answer. */
    public static boolean reaches(AppNotice notice)
    {
        return notice.delivery() != AssistantReport.Delivery.PASSIVE && (notice.kind() == AppNotice.Kind.TURN_FINISHED || notice.kind() == AppNotice.Kind.QUESTION);
    }

    private static AppNotice reported(AppNotice notice)
    {
        return notice.report().isPresent() || notice.turnId().isEmpty() && notice.reviewId().isEmpty() ? notice : notice.withReport(report(notice));
    }

    private Optional<AppNotice> resultNotice(AppNotice notice)
    {
        if (notice.kind() != AppNotice.Kind.TURN_FINISHED) {
            return Optional.of(notice);
        }
        // The Assistant read the turn while its task was open; an ended development task takes no new turn, so its result says it ended.
        if (notice.reviewId().isEmpty() && tasks.find(TaskId.valueOf(notice.taskId())).filter(task -> task.state() == TaskState.OPEN).isEmpty()) {
            return read(notice, false).map(AppNoticeService::ended);
        }
        return read(notice, true);
    }

    private Optional<AppNotice> read(AppNotice notice, boolean open)
    {
        String sourceLine = notice.summaryLine();
        boolean delivered = notice.delivery() == AssistantReport.Delivery.ANNOUNCE;
        // A finished turn that delivered nothing may still tell the user once; one the Assistant found needs them asks them all the same.
        Optional<String> told = delivered || !notice.id().startsWith(FINISHED_NOTICE) ? Optional.empty() : told(notice);
        Optional<AssistantAssessment> result = follows.result(notice.taskId(), notice.id(), sourceLine);
        if (result.filter(job -> job.state() == AssistantAssessment.State.PUBLISHED || job.state() == AssistantAssessment.State.QUIET).isPresent()) {
            AssistantReport report = result.orElseThrow().report();
            AppNotice assessed = notice.withMessage(ContextText.excerpt(report.assessment().orElse(notice.message()), 1000)).withReport(report);
            // Delivered work tells the user once, whatever the Assistant made of it.
            if (delivered) {
                return Optional.of(assessed.delivered(AssistantReport.Delivery.ANNOUNCE, notice.deliveryReason()));
            }
            // A finish saved to tell the user once is like one they asked about, or could not be read: only that one's alert asks them to check the task.
            if (report.delivery() == AssistantReport.Delivery.ANNOUNCE && report.assessment().isEmpty()) {
                return Optional.of(assessed.withReport(new AssistantReport(AssistantReport.State.ATTENTION, report.noticeId(), report.target(), report.sourceTurnId(),
                        report.assessment(), report.evidence(), report.ruleActions(), report.outcome()).delivered(report.delivery(), report.deliveryReason())));
            }
            // A development turn the Assistant found the user must see asks them, offering its suggestions as the answers.
            if (open && report.delivery() == AssistantReport.Delivery.INTERRUPT && notice.reviewId().isEmpty() && notice.turnId().isPresent()) {
                if (answered(TaskId.valueOf(notice.taskId()), TurnId.valueOf(notice.turnId().orElseThrow()), assessed.message())) {
                    return Optional.of(notice.delivered(AssistantReport.Delivery.PASSIVE, "You already answered this question in the task."));
                }
                return Optional.of(asking(assessed, report));
            }
            return Optional.of(told.map(why -> assessed.delivered(AssistantReport.Delivery.ANNOUNCE, why)).orElse(assessed));
        }
        boolean automaticReview = notice.reviewId().isPresent() && notice.ruleRun().flatMap(RuleRun::authorization).isPresent();
        if (!delivered && told.isEmpty() && (follows.followsTask(notice.taskId()) || automaticReview)) {
            AssistantReport source = report(notice);
            AssistantReport pending = new AssistantReport(AssistantReport.State.PROGRESS, source.noticeId(), source.target(), source.sourceTurnId(), Optional.empty(),
                    source.evidence(), source.ruleActions(), Optional.empty())
                    .delivered(AssistantReport.Delivery.PASSIVE, "The result is saved while the Assistant prepares its summary.");
            return Optional.of(notice.withMessage("Reviewing the result in the background").withReport(pending));
        }
        AppNotice shown = told.map(why -> notice.delivered(AssistantReport.Delivery.ANNOUNCE, why)).orElse(notice);
        return Optional.of(shown.withReport(report(shown)));
    }

    /** Why a finished turn tells the user though nothing calls for it: they asked to hear about this task, or quiet finishes are off. */
    private Optional<String> told(AppNotice notice)
    {
        return toldTasks.tells(notice.taskId(), notice.occurredAt()) ? Optional.of(ToldTasks.ASKED)
                : assistant.permissions().quietFinishes() ? Optional.empty() : Optional.of(QUIET_FINISHES_OFF);
    }

    /** An ended task's result: it waits on no one, and offers nothing to send the task; delivered work still tells the user once. */
    private static AppNotice ended(AppNotice result)
    {
        AssistantReport report = result.report().orElseGet(() -> report(result));
        boolean waits = report.delivery() == AssistantReport.Delivery.INTERRUPT || report.state() == AssistantReport.State.ATTENTION;
        return result.withReport(new AssistantReport(AssistantReport.State.COMPLETED, report.noticeId(), report.target(), report.sourceTurnId(), report.assessment(),
                report.evidence(), report.ruleActions(), report.outcome(), waits ? AssistantReport.Delivery.PASSIVE : report.delivery(),
                waits ? "The task has ended." : report.deliveryReason(), Optional.empty(), ImmutableList.of(), report.checked(), report.notChecked()));
    }

    /** A finished turn the Assistant found the user must see: a question that says why it stopped and offers the next steps it suggests. */
    private static AppNotice asking(AppNotice notice, AssistantReport read)
    {
        String id = "question:" + notice.turnId().orElseThrow();
        AssistantReport asked = new AssistantReport(AssistantReport.State.ANSWER_REQUIRED, id, read.target(), read.sourceTurnId(), read.assessment(), read.evidence(),
                read.ruleActions(), read.outcome(), AssistantReport.Delivery.INTERRUPT, read.deliveryReason(), read.offer(), read.options(), read.checked(), read.notChecked());
        return new AppNotice(id, AppNotice.Kind.QUESTION, notice.taskId(), notice.workspaceId(), notice.turnId(), notice.reviewId(), notice.title(), notice.pullRequest(),
                notice.pullRequestTitle(), notice.branch(), notice.changes(), notice.message(), notice.repository(), notice.laneId(), notice.workItemId(), notice.occurredAt(),
                Optional.empty()).withReport(asked);
    }

    private static AssistantReport report(AppNotice notice)
    {
        AgendaTarget target = notice.reviewId().map(id -> AgendaTarget.of(AgendaTarget.Kind.REVIEW, notice.workspaceId(), id))
                .orElseGet(() -> AgendaTarget.of(AgendaTarget.Kind.TASK, notice.workspaceId(), notice.taskId()));
        return new AssistantReport(AppNotice.state(notice.kind()), notice.id(), target, notice.turnId(), Optional.empty(),
                ImmutableList.of("task:" + notice.taskId()), ImmutableList.of(), Optional.empty())
                .delivered(notice.delivery(), notice.deliveryReason());
    }

    private static AppNotice automaticResult(AppNotice notice, RuleRun run)
    {
        if (notice.kind() == AppNotice.Kind.TURN_FINISHED
                && run.outcome().filter(outcome -> outcome == RuleRun.Outcome.UNKNOWN || outcome == RuleRun.Outcome.STARTING).isPresent()) {
            return new AppNotice("rule-action:" + run.ruleId() + ":" + run.key() + ":" + run.outcome().orElseThrow(), AppNotice.Kind.RECOVERY,
                    notice.taskId(), notice.workspaceId(), notice.turnId(), notice.reviewId(), notice.title(), notice.pullRequest(), notice.pullRequestTitle(), notice.branch(),
                    notice.changes(), run.skipped().orElse("The automatic action has not been confirmed; inspect existing work before retrying"), notice.repository(),
                    notice.laneId(), notice.workItemId(), run.occurredAt(), Optional.empty(), Optional.of(run));
        }
        RuleRun projected = switch (notice.kind()) {
            case TURN_FINISHED -> run.finished(RuleRun.Outcome.RESULT_READY);
            case FAILURE, RECOVERY -> run.finished(RuleRun.Outcome.FAILED);
            default -> run;
        };
        return notice.withRuleRun(projected);
    }

    private Map<String, RuleRun> automaticTasks()
    {
        Map<String, RuleRun> result = new HashMap<>();
        follows.follows().forEach(follow -> follow.ruleRun().ifPresent(run -> result.put(follow.taskId(), run)));
        automaticRuns().stream().filter(run -> run.authorization().isPresent() && run.work().isPresent())
                .forEach(run -> ruleWork.resultTask(run).ifPresent(taskId -> result.merge(taskId, run,
                        (retained, incoming) -> incoming.occurredAt().isAfter(retained.occurredAt()) ? incoming : retained)));
        return result;
    }

    /** Retained accepted starts can enroll reviews created before inbox following was available. New starts enroll durably at admission. */
    public Map<String, RuleRun> ruleReviews()
    {
        return automaticTasks().entrySet().stream().filter(entry -> entry.getValue().work().filter(work -> work.startsWith("review:")).isPresent()
                && entry.getValue().outcome().filter(RuleRun.Outcome.STARTED::equals).isPresent()).collect(toImmutableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private List<RuleRun> automaticRuns()
    {
        Map<String, RuleRun> result = new LinkedHashMap<>();
        rules.pendingRuns().forEach(run -> result.put(run.ruleId() + ":" + run.key(), run));
        rules.recentRuns().forEach(run -> result.put(run.ruleId() + ":" + run.key(), run));
        return ImmutableList.copyOf(result.values());
    }

    private List<AppNotice> automaticResults()
    {
        ImmutableList.Builder<AppNotice> result = ImmutableList.builder();
        for (RuleRun run : automaticRuns()) {
            if (run.authorization().isEmpty() || run.outcome().isEmpty() || !run.key().startsWith("pr:")) {
                continue;
            }
            RuleRun.Outcome outcome = run.outcome().orElseThrow();
            boolean failed = outcome == RuleRun.Outcome.FAILED || outcome == RuleRun.Outcome.UNKNOWN;
            if (!(failed || outcome == RuleRun.Outcome.MERGED || outcome == RuleRun.Outcome.QUEUED) || failed && ruleWork.resultTask(run).isPresent()) {
                continue;
            }
            long prId = Long.parseLong(run.key().split(":", 3)[1]);
            pullRequests.findById(prId).ifPresent(pr -> workspaces.findAll().stream()
                    .filter(workspace -> RuleWork.watchedWorkspace(pr, workspace)).findFirst().ifPresent(workspace -> {
                        result.add(new AppNotice("rule-action:" + run.ruleId() + ":" + run.key() + ":" + outcome,
                                failed ? AppNotice.Kind.FAILURE : AppNotice.Kind.TURN_FINISHED, "rule:" + run.ruleId(), workspace.id(), Optional.empty(), Optional.empty(),
                                pr.title(), Optional.of(run.subject()), Optional.of(pr.title()), Optional.empty(), Optional.empty(),
                                switch (outcome) {
                                    case MERGED -> "Pull request merged";
                                    case QUEUED -> "Waiting in the merge queue";
                                    case UNKNOWN -> run.skipped().orElse("Action outcome unknown; inspect the pull request before retrying");
                                    default -> run.skipped().orElse("The automatic action could not finish");
                                }, pr.repo(), "Rules", Optional.empty(), run.occurredAt(), Optional.empty(), Optional.of(run)));
                    }));
        }
        return result.build();
    }

    /** A rule's suggestion whose work waits on the user. */
    private record Suggestion(AgentRuleView rule, RuleRun run) {}

    /** The suggestions waiting on the user, by the task whose finished turn is their result. */
    private Map<String, Suggestion> suggestions()
    {
        Map<String, Suggestion> waiting = new HashMap<>();
        for (AgentRuleView rule : rules.list()) {
            if (rule.mode() != AgentRule.Mode.SUGGEST) {
                continue;
            }
            rules.record(rule.id()).stream().filter(run -> run.authorization().isEmpty() && run.verdict() == RuleRun.Verdict.PENDING && run.work().isPresent())
                    .forEach(run -> ruleWork.resultTask(run).ifPresent(taskId -> waiting.put(taskId, new Suggestion(rule, run))));
        }
        return waiting;
    }

    private static AppNotice suggested(AppNotice result, Suggestion suggestion)
    {
        String done = result.reviewId().isPresent() ? "drafted its findings; nothing is posted until you publish them"
                : "committed on this Mac; nothing is pushed until you do";
        return new AppNotice(RULE_RESULT_NOTICE + suggestion.rule().id() + ":" + suggestion.run().key(), AppNotice.Kind.QUESTION, result.taskId(), result.workspaceId(),
                result.turnId(), result.reviewId(), result.title(), result.pullRequest(), result.pullRequestTitle(), result.branch(), result.changes(),
                lineExcerpt(suggestion.rule().rule().name() + " · " + done, 280), result.repository(), result.laneId(), Optional.empty(), result.occurredAt(), Optional.empty());
    }

    /** The task notices, which the Assistant and the agenda read as tasks. */
    public List<AppNotice> current()
    {
        Map<TaskId, AgentTask> candidates = new LinkedHashMap<>();
        // Unresolved requests must survive even when newer completed tasks fill the recent page.
        tasks.listRecent(200).forEach(task -> candidates.put(task.id(), task));
        tasks.listLive().forEach(task -> candidates.put(task.id(), task));
        follows.follows().stream().filter(follow -> follow.ruleRun().isPresent()).map(AssistantFollow::taskId)
                .forEach(id -> tasks.find(TaskId.valueOf(id)).ifPresent(task -> candidates.putIfAbsent(task.id(), task)));
        return notices(candidates);
    }

    /** The notices of these tasks only, for following a few tasks without reading all of them. */
    public List<AppNotice> current(Collection<TaskId> taskIds)
    {
        Map<TaskId, AgentTask> candidates = new LinkedHashMap<>();
        taskIds.forEach(id -> tasks.find(id).ifPresent(task -> candidates.put(id, task)));
        Map<String, RuleRun> automatic = automaticTasks();
        return notices(candidates).stream().map(notice -> automatic.containsKey(notice.taskId()) ? automaticResult(notice, automatic.get(notice.taskId())) : notice)
                .collect(ImmutableList.toImmutableList());
    }

    private List<AppNotice> notices(Map<TaskId, AgentTask> candidates)
    {
        Map<String, AgentReview> reviewTasks = reviews.listOpenReviews().stream().collect(toImmutableMap(AgentReview::taskId, review -> review));
        Map<TaskId, AgentReview> scopedReviews = new LinkedHashMap<>();
        candidates.values().forEach(task -> Optional.ofNullable(reviewTasks.get(task.id().toString()))
                .filter(review -> task.workspaceId().filter(review.workspaceId()::equals).isPresent())
                .ifPresent(review -> scopedReviews.put(task.id(), review)));
        candidates.values().removeIf(task -> task.archivedAt().isPresent() || (!task.interactive() && !scopedReviews.containsKey(task.id())));
        List<ApprovalRequest> requests = approvals.listPending().stream().map(AgentApproval::request).filter(request -> !reading.contains(request.id()))
                .collect(ImmutableList.toImmutableList());
        // A CI repair works in its development task's checkout, whose page answers the repair's cards, so they are that task's notices.
        Map<TaskId, TaskId> repairs = requests.stream().map(ApprovalRequest::taskId).filter(id -> !candidates.containsKey(id)).distinct()
                .flatMap(id -> tasks.find(id).stream())
                .filter(task -> task.permissionPolicy() == AgentPermissionPolicy.CI_AUTOFIX && task.taskWorktree().isPresent() && !task.ownsWorktree())
                .collect(toImmutableMap(AgentTask::id, task -> task.taskWorktree().orElseThrow().taskId()));
        Map<TaskId, AgentTurn> latestTurns = turns.findLatest(Sets.union(candidates.keySet(), repairs.keySet()));
        Map<TaskId, AgentTurn> reports = turns.findLatestDevelopmentResults(candidates.keySet());
        Map<String, ReviewRunOverview> runs = reviews.summarizeRuns(candidates.keySet().stream()
                .filter(scopedReviews::containsKey).map(id -> scopedReviews.get(id).id()).collect(toImmutableSet()));
        // A card counts only while the turn that asked is still its own task's latest, running turn.
        var pending = Multimaps.index(requests.stream()
                .filter(request -> Optional.ofNullable(latestTurns.get(request.taskId())).filter(turn -> turn.state().active() && turn.id().equals(request.turnId())).isPresent())
                .iterator(), request -> repairs.getOrDefault(request.taskId(), request.taskId()));
        ImmutableList.Builder<AppNotice> notices = ImmutableList.builder();
        for (AgentTask task : candidates.values()) {
            Optional<AgentReview> review = Optional.ofNullable(scopedReviews.get(task.id()));
            Optional<AgentTurn> latest = Optional.ofNullable(latestTurns.get(task.id()));
            Optional<ReviewRunOverview> overview = review.map(value -> runs.get(value.id()));
            Optional<ApprovalRequest> approval = pending.get(task.id()).stream().min(comparing(ApprovalRequest::requestedAt));
            select(task, latest, Optional.ofNullable(reports.get(task.id())), approval, review, overview).ifPresent(notices::add);
        }
        return notices.build();
    }

    private Optional<AppNotice> select(AgentTask task, Optional<AgentTurn> latest, Optional<AgentTurn> report, Optional<ApprovalRequest> approval,
            Optional<AgentReview> review, Optional<ReviewRunOverview> overview)
    {
        if (task.state() == TaskState.FAILED) {
            return Optional.of(notice(task, review, overview, latest, "failed:" + task.id(), AppNotice.Kind.FAILURE,
                    task.terminalReason().orElse("Task failed"), task.terminalAt().orElseThrow()));
        }
        if (task.state() == TaskState.OPEN && approval.isPresent()) {
            ApprovalRequest request = approval.orElseThrow();
            boolean question = request.providerRequest().requestedPermissions().contains(QUESTION_TOOL);
            String message = question ? question(request.providerRequest().detail()) : request.providerRequest().title();
            // The development task's page shows the repair's card under the same name.
            return Optional.of(notice(task, review, overview, latest, "approval:" + request.id(), question ? AppNotice.Kind.QUESTION : AppNotice.Kind.APPROVAL,
                    request.taskId().equals(task.id()) ? message : "CI Autofix · " + message, request.requestedAt(),
                    Optional.of(request.expiresAt()), Optional.empty()));
        }
        Optional<WorktreeMutationClaim> recovery = task.worktreeMutationClaim().filter(claim -> claim.kind() == WorktreeMutationClaim.Kind.RECOVERY
                || claim.kind() == WorktreeMutationClaim.Kind.TURN && latest.filter(turn -> turn.state().active()).isEmpty());
        if (recovery.isPresent()) {
            WorktreeMutationClaim claim = recovery.orElseThrow();
            return Optional.of(notice(task, review, overview, latest, "recovery:" + task.id() + ":" + claim.ownerId(), AppNotice.Kind.RECOVERY,
                    "Shifting could not verify that the agent stopped. New work is blocked; your files are kept.",
                    latest.flatMap(AgentTurn::endedAt).orElse(claim.acquiredAt())));
        }
        Optional<AgentTurn> active = latest.filter(turn -> turn.state().active());
        Optional<TaskWatchdog.Stuck> stuck = active.flatMap(turn -> watchdog.stuck(turn.id()));
        if (stuck.isPresent()) {
            TaskWatchdog.Stuck why = stuck.orElseThrow();
            // Each time a turn gets stuck is a notice of its own, so each one alerts once.
            return Optional.of(notice(task, review, overview, latest, "stuck:" + active.orElseThrow().id() + ":" + why.since().toEpochMilli(), AppNotice.Kind.STUCK,
                    why.reason(), why.since()));
        }
        // Held replies post on a deadline, so they are asked about even while the task works on something else.
        Optional<ReviewFixService.Hold> hold = reviewFixes.hold(task);
        if (hold.isPresent()) {
            return Optional.of(replies(task, review, overview, latest, hold.orElseThrow()));
        }
        // A question about a finished review is a turn of its task, maybe queued behind another, but the verdict stands while it is answered:
        // the review's card stays, and shows the answer.
        boolean verdictStands = overview.filter(ReviewRunOverview::active).isEmpty() && review.flatMap(this::verdict).isPresent();
        if (!verdictStands && (task.worktreeMutationClaim().isPresent() || task.developmentContinuationUnfinished() || active.isPresent())) {
            return Optional.empty();
        }
        Optional<EpicNextWork.Pick> pick = next.find(task.id().toString());
        if (pick.isPresent()) {
            EpicNextWork.Pick work = pick.orElseThrow();
            return Optional.of(new AppNotice("next:" + task.id() + ":" + work.itemId(), AppNotice.Kind.NEXT_WORK, task.id().toString(), task.workspaceId().orElseThrow(),
                    Optional.empty(), Optional.empty(), lineExcerpt(work.title(), 160), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                    lineExcerpt(work.message(), 280), repository(task), task.laneId().value(), Optional.of(work.itemId()), work.at(), Optional.empty()));
        }
        // A turn that holds delivery asks the user only with a question; otherwise it is a result, such as nothing to deliver.
        // A development reply need not have a report of its own. Reading about an open question keeps it current.
        Optional<AgentTurn> held = task.state() == TaskState.OPEN && latest.filter(turn -> turn.state() == TurnState.COMPLETED).isPresent()
                ? report.filter(turn -> turn.state() == TurnState.COMPLETED && turn.developmentResult().filter(result -> !result.readyForDelivery()).isPresent())
                        .filter(turn -> !latest.orElseThrow().supersedesReportOf(turn))
                : Optional.empty();
        if (held.filter(this::waitingForAnswer).isPresent()) {
            AgentTurn asked = held.orElseThrow();
            if (questionsReading.contains(asked.id())) {
                return Optional.empty();
            }
            DevelopmentResultReport result = asked.developmentResult().orElseThrow();
            // The card asks the decision itself; the agent's whole message stays in the result's facts.
            return Optional.of(notice(task, review, overview, Optional.of(asked), "question:" + asked.id(), AppNotice.Kind.QUESTION,
                    result.question().map(DevelopmentQuestion::text).or(result::message).orElse("The agent is waiting for your answer."),
                    asked.endedAt().orElse(asked.createdAt())));
        }
        List<QueuedAgentInput> queue = task.state() == TaskState.OPEN ? queues.listQueued(task.id()).stream()
                .filter(input -> !input.state().historical()).collect(ImmutableList.toImmutableList()) : ImmutableList.of();
        Optional<QueuedAgentInput> paused = queue.stream().findFirst()
                .filter(input -> input.state() == QueuedAgentInput.State.PAUSED || input.state() == QueuedAgentInput.State.UNCERTAIN);
        if (latest.filter(turn -> turn.state() == TurnState.FAILED || turn.state() == TurnState.INTERRUPTED).isPresent()) {
            AgentTurn failed = latest.orElseThrow();
            String message = failed.terminalReason().orElse("The turn stopped before it finished.");
            if (paused.isPresent()) {
                message += " Queued messages are paused.";
            }
            return Optional.of(notice(task, review, overview, latest, "failed:" + failed.id(), AppNotice.Kind.FAILURE, message, failed.endedAt().orElseThrow()));
        }
        if (paused.isPresent()) {
            QueuedAgentInput input = paused.orElseThrow();
            String message = input.state() == QueuedAgentInput.State.UNCERTAIN ? "Delivery is uncertain. Review the queue before sending anything again."
                    : input.pauseReason().orElse("Queued messages are waiting for you to resume them.");
            return Optional.of(notice(task, review, overview, latest, "queue:" + input.id() + ":" + input.updatedAt(), AppNotice.Kind.QUEUE_PAUSED, message, input.updatedAt()));
        }
        Optional<AppNotice> ci = task.state() == TaskState.OPEN ? ciNotice(task, review, overview, latest) : Optional.empty();
        if (ci.isPresent()) {
            return ci;
        }
        // A completed turn can still hand off to a queued message or another review step.
        if (!verdictStands && (!queue.isEmpty() || overview.filter(ReviewRunOverview::active).isPresent())) {
            return Optional.empty();
        }
        Optional<AssistantFollow> ruleFollow = follows.follow(task.id().toString());
        if (review.isPresent() && ruleFollow.isPresent()) {
            return ruleReviewResult(task, latest, review.orElseThrow(), overview, ruleFollow.orElseThrow().ruleRun().orElseThrow());
        }
        // Shifting's publication turn reports ready only once it verified the pushed branch and its pull request; a summary refinement can follow it.
        Optional<AgentTurn> published = report.filter(turn -> turn.state() == TurnState.COMPLETED && !task.developmentDeliveryPending() && origin(turn, CREATE_DRAFT_PR)
                && turn.developmentResult().filter(DevelopmentResultReport::readyForDelivery).isPresent()
                && latest.filter(last -> last.id().equals(turn.id()) || origin(last, REFINE_SUMMARY)).isPresent());
        // A held report's result keeps the agent's own words, even when a summary refinement ran after it.
        return resultTurn(review, latest).map(turn -> finished(task, review, overview, published.or(() -> held).orElse(turn), published.isPresent()));
    }

    /** The turn a result is about: the latest, or a review's verdict turn, so the questions answered since keep its card the same card. */
    private Optional<AgentTurn> resultTurn(Optional<AgentReview> review, Optional<AgentTurn> latest)
    {
        Optional<String> verdictTurn = review.flatMap(this::verdict).flatMap(found -> found.turnIds().stream().reduce((first, last) -> last));
        if (verdictTurn.isEmpty() || latest.filter(turn -> turn.id().toString().equals(verdictTurn.orElseThrow())).isPresent()) {
            return latest.filter(turn -> turn.state() == TurnState.COMPLETED);
        }
        return turns.find(TurnId.valueOf(verdictTurn.orElseThrow())).filter(turn -> turn.state() == TurnState.COMPLETED);
    }

    private static boolean origin(AgentTurn turn, DevelopmentTurnOrigin.Kind kind)
    {
        return turn.developmentOrigin().filter(origin -> origin.kind() == kind).isPresent();
    }

    private boolean waitingForAnswer(AgentTurn turn)
    {
        DevelopmentResultReport report = turn.developmentResult().orElseThrow();
        return report.asks() && report.question().filter(question -> answered(turn.taskId(), turn.id(), question.text())).isEmpty();
    }

    private boolean answered(TaskId task, TurnId turn, String question)
    {
        return approvals.listResolved(task).stream().anyMatch(card -> card.answers(turn, question));
    }

    /**
     * One alert says the replies are ready to check, and a second counts down the last minutes before they post. Each has its own
     * id, so each alerts once.
     */
    private AppNotice replies(AgentTask task, Optional<AgentReview> review, Optional<ReviewRunOverview> overview, Optional<AgentTurn> latest, ReviewFixService.Hold hold)
    {
        String id = REPLIES_NOTICE + task.id() + ":" + hold.postAt().toEpochMilli();
        boolean one = hold.replies() == 1;
        String count = one ? "1 review reply" : hold.replies() + " review replies";
        if (hold.lastCall()) {
            return notice(task, review, overview, latest, id + ":last", AppNotice.Kind.APPROVAL, count + (one ? " posts" : " post") + " when the timer ends.",
                    hold.postAt().minus(ReviewFixService.LAST_CALL), Optional.of(hold.postAt()), Optional.empty());
        }
        return notice(task, review, overview, latest, id, AppNotice.Kind.APPROVAL, count + (one ? " is" : " are") + " ready to check before " + (one ? "it posts." : "they post."),
                hold.postAt().minus(ReviewFixService.HOLD), Optional.empty(), Optional.empty());
    }

    private Optional<AppNotice> ruleReviewResult(AgentTask task, Optional<AgentTurn> latest, AgentReview review, Optional<ReviewRunOverview> overview, RuleRun origin)
    {
        Optional<ReviewRun> current = reviews.listRuns(review.id()).stream().filter(run -> !run.explanationOnly()).reduce((first, last) -> last);
        if (current.isEmpty() || current.orElseThrow().active()) {
            return Optional.empty();
        }
        ReviewRun run = current.orElseThrow();
        if (run.state() != ReviewRun.State.ACCEPTED) {
            return Optional.of(notice(task, Optional.of(review), overview, latest, "review-stopped:" + run.id(), AppNotice.Kind.FAILURE,
                    run.outcome().orElse("The review did not finish; its saved findings remain provisional."), run.endedAt().orElseThrow()));
        }
        if (review.observedHeadSha().filter(head -> !head.equals(run.headSha())).isPresent()) {
            return Optional.empty();
        }
        // Stable per accepted report, including carried reviews that created no provider turn. Later discussions are not new review results.
        String findings = reviews.listFindings(review.id()).stream()
                .map(finding -> finding.id() + ":" + finding.version() + ":" + finding.state() + ":" + finding.outdated()).sorted().collect(joining(";"));
        String source = findings + ":" + origin.authorization().orElseThrow() + ":" + origin.key();
        String id = "review-result:" + run.id() + ":" + run.version() + ":" + UUID.nameUUIDFromBytes(source.getBytes(UTF_8));
        return Optional.of(notice(task, Optional.of(review), overview, latest, id, AppNotice.Kind.TURN_FINISHED, found(review, run), run.endedAt().orElseThrow()));
    }

    /**
     * A finished turn says what the user decides from: a review what it found, and a development turn where its pull request stands, since
     * a draft or failing checks are not done, and what the agent reported. The Finished card then opens the pull request. A turn that
     * published its work or reached the review's verdict tells the user once; any other turn's result stays quiet unless the Assistant's
     * read finds it needs them.
     */
    private AppNotice finished(AgentTask task, Optional<AgentReview> review, Optional<ReviewRunOverview> overview, AgentTurn turn, boolean published)
    {
        Optional<PullRequest> delivered = review.isPresent() ? Optional.empty() : ownership.linkedPullRequest(task);
        Optional<Verdict> verdict = review.flatMap(this::verdict);
        String message = verdict.map(Verdict::found).or(() -> reported(delivered.map(AppNoticeService::standing), ResultDigestService.workReport(turn, turns)))
                .orElse("The latest response is ready to read.");
        AppNotice notice = notice(task, review, overview, Optional.of(turn), FINISHED_NOTICE + turn.id(), AppNotice.Kind.TURN_FINISHED, message,
                turn.endedAt().orElseThrow(), Optional.empty(), delivered);
        if (published || verdict.filter(found -> found.turnIds().contains(turn.id().toString())).isPresent()) {
            return notice.delivered(AssistantReport.Delivery.ANNOUNCE, "The turn delivered its work: a pushed branch, a pull request or a review's verdict.");
        }
        // read() applies quiet finishes, so a read that finds the user needed can ask them whether it is on or off.
        return notice;
    }

    /** The pull request's standing, then the agent's account of the work from its readiness report. */
    private static Optional<String> reported(Optional<String> standing, Optional<String> report)
    {
        Optional<String> said = report.map(text -> lineExcerpt(text, REPORTED));
        if (standing.isPresent() && said.isPresent()) {
            return Optional.of(standing.orElseThrow() + ". " + said.orElseThrow());
        }
        return standing.or(() -> said);
    }

    /** The review's latest accepted report, when it has one: the turns that made it and what it found. */
    private Optional<Verdict> verdict(AgentReview review)
    {
        // The version and the count are read before the rows, so a write landing in between makes the next rebuild read them again.
        String version = writes.current(VERDICT_TABLES);
        HeldVerdict held = verdicts.get(review.id());
        if (held != null && held.version().equals(version)) {
            return held.verdict();
        }
        // Every tool call of a running review writes these tables, so the count tells whether this review is the one that moved.
        long written = reviews.countWrites(review.id());
        Optional<Verdict> verdict = held != null && held.written() == written ? held.verdict()
                : reviews.listRuns(review.id()).stream().filter(run -> !run.explanationOnly()).reduce((first, last) -> last)
                        .filter(run -> run.state() == ReviewRun.State.ACCEPTED)
                        .map(run -> new Verdict(ImmutableSet.copyOf(run.turnIds()), found(review, run)));
        verdicts.put(review.id(), new HeldVerdict(version, written, verdict));
        return verdict;
    }

    private record Verdict(Set<String> turnIds, String found) {}

    private record HeldVerdict(String version, long written, Optional<Verdict> verdict) {}

    /** The open findings at the reviewed revision, by severity, and the most severe one with where it is; or that none are open. */
    private String found(AgentReview review, ReviewRun run)
    {
        List<ReviewFinding> open = reviews.listFindings(review.id()).stream()
                .filter(finding -> finding.state() == ReviewFinding.State.OPEN && !finding.outdated() && finding.validatedHeadSha().equals(run.sourceRevision()))
                .sorted(comparing(ReviewFinding::severityRank).thenComparingInt(ReviewFinding::ordinal)).toList();
        String partial = run.coverage().filter(coverage -> !coverage.complete()).map(_ -> " Coverage is incomplete.").orElse("");
        if (open.isEmpty()) {
            return "No open findings." + partial;
        }
        String severities = SEVERITIES.stream().map(severity -> open.stream().filter(finding -> finding.severity().filter(severity::equalsIgnoreCase).isPresent()).count()
                + " " + severity).filter(count -> !count.startsWith("0 ")).collect(joining(", "));
        ReviewFinding top = open.getFirst();
        return open.size() + (open.size() == 1 ? " open finding" : " open findings") + (severities.isEmpty() ? "" : " (" + severities + ")") + ". "
                + lineExcerpt(top.title(), 160) + top.anchor().map(anchor -> " · " + anchor.path() + ":" + anchor.startLine()).orElse("") + "." + partial;
    }

    private static String standing(PullRequest pullRequest)
    {
        String name = "PR #" + pullRequest.number();
        if ("merged".equals(pullRequest.state()) || "closed".equals(pullRequest.state())) {
            return name + " " + pullRequest.state();
        }
        // A row the sync has not enriched yet has no checks to report.
        String checks = switch (Optional.ofNullable(pullRequest.ciStatus()).orElse(PullRequestDetail.CiStatus.NONE)) {
            case PASSING -> " · checks passing";
            case FAILING -> " · checks failing";
            case PENDING -> " · checks running";
            case NONE -> "";
        };
        return (pullRequest.draft() ? "Draft " + name : name) + checks;
    }

    /** The latest CI run watching a development task, when it needs the user: a pause, failures the base also has, or no repair left. */
    private Optional<AppNotice> ciNotice(AgentTask task, Optional<AgentReview> review, Optional<ReviewRunOverview> overview, Optional<AgentTurn> latest)
    {
        return ciRuns.listByParentTaskId(task.id().toString()).stream().max(comparing(CiAutofixRun::createdAt)).flatMap(run -> {
            String key = "ci:" + run.id() + ":";
            if (run.status() == CiAutofixRun.Status.PAUSED) {
                return Optional.of(notice(task, review, overview, latest, key + "paused:" + run.version(), AppNotice.Kind.CI_ATTENTION,
                        "CI Autofix paused: " + run.summary().orElseThrow(), run.updatedAt()));
            }
            if (run.finishReason().filter(CiAutofixRun.FinishReason.MAX_ATTEMPTS::equals).isPresent()) {
                return Optional.of(notice(task, review, overview, latest, key + "attempts", AppNotice.Kind.CI_ATTENTION,
                        run.summary().orElseThrow(), run.terminalAt().orElseThrow()));
            }
            return run.baseFailureWarning().filter(warning -> run.status() == CiAutofixRun.Status.ACTIVE)
                    .map(warning -> notice(task, review, overview, latest, key + warning.code(), AppNotice.Kind.CI_ATTENTION, warning.message(), warning.occurredAt()));
        });
    }

    /** The card's first question; provider input can be incomplete, and answering still takes place in the full task view. */
    private static String question(String detail)
    {
        return QuestionToolInput.parse(detail).questions().stream().findFirst().map(QuestionToolInput.Question::question).filter(text -> !text.isBlank())
                .orElse("The agent has a question for you.");
    }

    private AppNotice notice(AgentTask task, Optional<AgentReview> review, Optional<ReviewRunOverview> overview, Optional<AgentTurn> turn,
            String id, AppNotice.Kind kind, String message, Instant occurredAt)
    {
        return notice(task, review, overview, turn, id, kind, message, occurredAt, Optional.empty(), Optional.empty());
    }

    private AppNotice notice(AgentTask task, Optional<AgentReview> review, Optional<ReviewRunOverview> overview, Optional<AgentTurn> turn,
            String id, AppNotice.Kind kind, String message, Instant occurredAt, Optional<Instant> expiresAt, Optional<PullRequest> delivered)
    {
        Optional<AgentReview> numbered = review.filter(value -> value.number().isPresent());
        // A decision names the pull request it is about, a development task's own, so the user knows what they answer for. Results name
        // only delivered work, since the panel shows one result per pull request.
        Optional<PullRequest> about = review.isPresent() || delivered.isPresent() || kind == AppNotice.Kind.TURN_FINISHED || kind == AppNotice.Kind.FAILURE
                ? delivered : ownership.linkedPullRequest(task);
        Optional<String> pullRequest = numbered.map(value -> value.repo() + "#" + value.number().getAsInt())
                .or(() -> about.map(value -> value.repo() + "#" + value.number()));
        Optional<PullRequest> stored = numbered
                .flatMap(value -> pullRequests.findIdByRepoAndNumber(value.repo(), value.number().getAsInt()))
                .flatMap(pullRequests::findById);
        Optional<String> pullRequestTitle = stored.map(PullRequest::title).filter(title -> !title.isBlank()).map(title -> lineExcerpt(title, 240));
        Optional<String> branch = (review.isPresent() ? stored.map(PullRequest::headRef) : task.taskWorktree().map(TaskWorktree::generatedBranch))
                .filter(value -> !value.isBlank());
        Optional<AppNotice.Changes> changes = overview.map(run -> new AppNotice.Changes(
                run.scope() == ReviewRun.Scope.INCREMENTAL, run.commits(), run.files(), run.additions(), run.deletions()));
        return new AppNotice(id, kind, task.id().toString(), task.workspaceId().orElseThrow(), turn.map(value -> value.id().toString()), review.map(AgentReview::id),
                lineExcerpt(task.title(), 160), pullRequest, pullRequestTitle, branch, changes, lineExcerpt(message, 280), repository(task), task.laneId().value(),
                Optional.empty(), occurredAt, expiresAt);
    }

    /** The workspace's monitored repository, which links a report's bare #N, rather than the fork a task checks out. */
    private String repository(AgentTask task)
    {
        return task.workspaceId().flatMap(workspaces::findById).map(workspace -> workspace.monitoredRepository().fullName()).orElse(task.repository().toString());
    }

    private static String decisionLabel(DelegatedPick.Kind kind)
    {
        return switch (kind) {
            case PUSH -> "Pushes";
            case PR_DESCRIPTION -> "PR title and description edits";
            case REVIEW_REPLIES -> "Review replies";
            case CLOSE -> "Closing the task's PR";
            case REPLACE -> "Moving the task's PR";
            case QUESTION -> "Questions";
            case GO_ON -> "Questions to go on";
            case CHOICE -> "Choices";
            case COMMAND -> "Commands";
            case FILE_CHANGE -> "File changes";
            case OTHER -> "Other cards";
        };
    }
}
