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

import com.google.common.base.Suppliers;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.app.activity.AreaProfile;
import io.github.shiftinglabs.shifting.app.activity.AreaProfiles;
import io.github.shiftinglabs.shifting.app.agent.runtime.ReviewFixTurns;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.memory.GrowthNotes;
import io.github.shiftinglabs.shifting.app.merge.AutoMergeService;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestDetailRefreshed;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestsRefreshed;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRule;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleView;
import io.github.shiftinglabs.shifting.app.service.rules.RuleDefinition;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.backport.BackportChainStore;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.HandledAction;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RuleRun;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PrDiffStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.RuleRunStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Outcome.STARTING;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Outcome.WAITING;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Verdict.AGREED;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Verdict.DISAGREED;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Verdict.PENDING;
import static java.util.Objects.requireNonNull;

/**
 * Keeps the records of rules, with no model: every minute it reads the events rules start from out of what Shifting already synced and
 * adds a run for each event a rule matches. In Observe the run is agreed once the user does what the rule agrees with; in Suggest the rule
 * does the work itself, through {@link RuleWork}, and the run takes what the user then did with it. Either is disagreed when the rule's
 * time passes first. A rule that would start a review or a task only observes where the user is growing, whatever its level, and its run
 * says so.
 */
@Component
public class RuleObserver
{
    private static final Logger log = LoggerFactory.getLogger(RuleObserver.class);
    static final Duration KEPT = Duration.ofDays(30);
    // Suggestions start real work, each with its own model turns, so a day allows this many for one rule and for all of them.
    static final int DAILY_PER_RULE = 3;
    static final int DAILY = 10;
    // GitHub's merge states for a branch behind its base and for one with conflicts; GitLab only reports the second.
    private static final Set<String> BEHIND = ImmutableSet.of("behind", "dirty");
    // ponytail: a path rule reads a pull request's stored files once per head, so the misses are kept in memory and dropped all at once
    // at this size; each is then read once more.
    private static final int MISSES = 10_000;

    private final AgentRuleService rules;
    private final RuleRunStore runs;
    private final RuleWork work;
    private final PullRequestStore pullRequests;
    private final PrDiffStore diffs;
    private final WorkspaceStore workspaces;
    private final RepositoryIssueStore issues;
    private final IssueDevelopmentStore issueTasks;
    private final JiraService jira;
    private final JiraIssueTaskStore jiraTasks;
    private final BackportChainStore backports;
    private final CredentialService credentials;
    private final Clock clock;
    private final PrDetailStore details;
    private final PullRequestService reads;
    private final RuleLineOwnership lineOwnership;
    private final WorkspaceHostingService hosting;
    private final GrowthNotes growthNotes;
    private final AreaProfiles areas;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("rule-observer-", 0).factory());
    private final AtomicBoolean checking = new AtomicBoolean();
    private final Set<String> misses = ConcurrentHashMap.newKeySet();
    // ponytail: nothing stores when a pull request fell behind or an issue was assigned, so those count only when seen starting: each
    // check keeps what was so, and the first check after a start only learns it. One that starts while Shifting is closed is missed.
    private final Map<RuleDefinition.Event, Set<String>> before = new EnumMap<>(RuleDefinition.Event.class);

    public RuleObserver(AgentRuleService rules, RuleRunStore runs, RuleWork work, PullRequestStore pullRequests, PrDiffStore diffs, WorkspaceStore workspaces,
            RepositoryIssueStore issues, IssueDevelopmentStore issueTasks, JiraService jira, JiraIssueTaskStore jiraTasks, BackportChainStore backports,
            CredentialService credentials, Clock clock, PrDetailStore details, PullRequestService reads, RuleLineOwnership lineOwnership, WorkspaceHostingService hosting,
            GrowthNotes growthNotes, AreaProfiles areas, AgentTaskStore tasks, AgentTurnStore turns)
    {
        this.rules = requireNonNull(rules, "rules is null");
        this.runs = requireNonNull(runs, "runs is null");
        this.work = requireNonNull(work, "work is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.diffs = requireNonNull(diffs, "diffs is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.issueTasks = requireNonNull(issueTasks, "issueTasks is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.jiraTasks = requireNonNull(jiraTasks, "jiraTasks is null");
        this.backports = requireNonNull(backports, "backports is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.details = requireNonNull(details, "details is null");
        this.reads = requireNonNull(reads, "reads is null");
        this.lineOwnership = requireNonNull(lineOwnership, "lineOwnership is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.growthNotes = requireNonNull(growthNotes, "growthNotes is null");
        this.areas = requireNonNull(areas, "areas is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
    }

    /**
     * Something a rule can start from. The key begins with what it is about, "pr:" and the pull request's row, "issue:" and the issue's id
     * and host, "jira:" and the ticket's site and id, or "task:" and the task's id and turn, so a run's agreement can find it again.
     */
    private record Happened(String key, String subject, String title, Instant at, Optional<String> repository, List<String> labels,
            Optional<String> author, OptionalLong pullRequestId) {}

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M", scheduler = "workflowScheduler")
    public void check()
    {
        if (!checking.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                observe();
            }
            catch (RuntimeException failure) {
                log.warn("Rules could not be checked", failure);
            }
            finally {
                checking.set(false);
            }
        });
    }

    @EventListener({PullRequestDetailRefreshed.class, PullRequestsRefreshed.class})
    public void refreshed()
    {
        check();
    }

    @PreDestroy
    public void close()
    {
        executor.shutdownNow();
    }

    void observe()
    {
        Instant now = clock.instant();
        runs.deleteBefore(now.minus(KEPT));
        List<AgentRuleView> saved = rules.list();
        reconcilePending(saved);
        Supplier<List<PullRequest>> candidates = Suppliers.memoize(pullRequests::findAttentionCandidates);
        Function<PullRequest, Optional<String>> viewers = viewers();
        Map<RuleDefinition.Event, List<Happened>> happened = new EnumMap<>(RuleDefinition.Event.class);
        Map<String, List<RuleRun>> records = saved.stream().collect(toImmutableMap(AgentRuleView::id, rule -> rules.record(rule.id())));
        // The work suggestions started today, the local day the user lives in, for the daily limits.
        LocalDate today = LocalDate.ofInstant(now, ZoneId.systemDefault());
        Map<String, Integer> started = new HashMap<>();
        records.forEach((id, record) -> started.put(id, (int) record.stream()
                .filter(run -> run.suggestion() && run.skipped().isEmpty() && !run.key().contains(":ready:")
                        && LocalDate.ofInstant(run.occurredAt(), ZoneId.systemDefault()).equals(today)).count()));
        for (AgentRuleView rule : saved) {
            // Read for a paused rule too, so what a state was at the last check stays current while the rule waits.
            List<Happened> events = happened.computeIfAbsent(rule.rule().event(), type -> happened(type, candidates, viewers, now));
            List<RuleRun> record = records.get(rule.id());
            if (rule.paused()) {
                continue;
            }
            Duration within = Duration.ofDays(rule.rule().withinDays());
            Set<String> known = record.stream().map(RuleRun::key).collect(toImmutableSet());
            boolean automatic = rule.mode() == AgentRule.Mode.AUTO;
            boolean suggests = rule.mode() == AgentRule.Mode.SUGGEST && rule.rule().suggests();
            for (Happened event : events) {
                String key = automatic ? automaticKey(event.key(), rule.version()) : event.key();
                // An event first read after its time passed, as after a week away, would judge the rule by what nobody saw in time.
                if (known.contains(key) || event.at().isBefore(rule.recordSince()) || !event.at().isAfter(now.minus(within)) || !matches(rule, event, viewers)) {
                    continue;
                }
                if (!suggests && !automatic) {
                    runs.save(RuleRun.observed(rule.id(), event.key(), event.subject(), event.title(), event.at()));
                    continue;
                }
                // Work where the user is growing stays theirs to learn from; decided once per event, before it takes one of the day's starts.
                Optional<String> growing = startsWork(rule.rule()) ? growingArea(event) : Optional.empty();
                if (growing.isPresent()) {
                    runs.save(RuleRun.observed(rule.id(), key, event.subject(), event.title(), event.at())
                            .skip("You’re growing in " + growing.orElseThrow() + ", so it only watched"));
                    continue;
                }
                RuleRun run;
                if (automatic) {
                    var authorization = rules.authorization(rule.id(), rule.version());
                    if (authorization.isEmpty()) {
                        continue;
                    }
                    run = RuleRun.automatic(authorization.orElseThrow(), key, event.subject(), event.title(), event.at());
                }
                else {
                    run = RuleRun.suggested(rule.id(), event.key(), event.subject(), event.title(), event.at());
                }
                Optional<String> cannot = work.cannotStart(rule, run);
                boolean limited = rule.rule().action() != RuleDefinition.Action.MERGE
                        && (started.get(rule.id()) >= DAILY_PER_RULE || started.values().stream().mapToInt(Integer::intValue).sum() >= DAILY);
                if (cannot.isPresent() || limited) {
                    runs.save(run.skip(cannot.orElse("Daily limit")));
                    continue;
                }
                runs.save(run);
                if (rule.rule().action() != RuleDefinition.Action.MERGE) {
                    started.merge(rule.id(), 1, Integer::sum);
                }
                work.start(rule, run);
            }
            for (RuleRun run : record) {
                if (run.authorization().isPresent()) {
                    if (!run.key().contains(":ready:") && !run.needsReconciliation() && run.starting() && !work.starting(run)) {
                        work.start(rule, run);
                    }
                    continue;
                }
                if (run.verdict() != PENDING || run.suggestion() && run.skipped().isPresent()) {
                    continue;
                }
                if (run.starting()) {
                    if (!work.starting(run)) {
                        runs.save(run.skip("Shifting stopped before the work started"));
                    }
                    continue;
                }
                RuleRun judged = run.suggestion() ? work.judge(run) : agreed(rule.rule().agreement(), run) ? run.decide(AGREED) : run;
                if (!judged.equals(run)) {
                    runs.save(judged);
                }
                else if (now.isAfter(run.occurredAt().plus(within))) {
                    runs.save(run.decide(DISAGREED));
                }
            }
        }
    }

    private void reconcilePending(List<AgentRuleView> saved)
    {
        for (RuleRun run : runs.pendingAutomatic()) {
            if (work.starting(run)) {
                continue;
            }
            if (!run.key().contains(":ready:")) {
                if (run.outcome().filter(STARTING::equals).isPresent()) {
                    work.reconcileInterruptedReview(run);
                }
                continue;
            }
            Optional<AgentRuleView> current = run.outcome().filter(WAITING::equals).flatMap(ignored -> saved.stream()
                    .filter(rule -> rule.id().equals(run.ruleId()) && rule.rule().action() == RuleDefinition.Action.MERGE)
                    .filter(rule -> rules.authorization(rule.id(), run.authorization().orElseThrow().ruleVersion()).isPresent()).findFirst());
            if (current.isPresent()) {
                work.start(current.orElseThrow(), run);
            }
            else {
                work.reconcileMerge(run);
            }
        }
    }

    private static String automaticKey(String event, long version)
    {
        String[] parts = event.split(":", 3);
        return parts[0] + ":" + parts[1] + ":rule:" + version + ":" + parts[2];
    }

    private List<Happened> happened(RuleDefinition.Event event, Supplier<List<PullRequest>> candidates, Function<PullRequest, Optional<String>> viewers, Instant now)
    {
        Optional<String> viewer = credentials.cachedLogin();
        Supplier<Stream<PullRequest>> open = () -> candidates.get().stream().filter(RuleObserver::open);
        return switch (event) {
            // Once per round of review, known by your last review: a request is stamped again whenever a sync finds it again.
            case REVIEW_REQUESTED -> open.get().filter(pr -> pr.reviewRequestedAt() != null && awaitsReview(pr, viewers.apply(pr).or(() -> viewer)))
                    .map(pr -> pullRequest(pr, "requested:" + Optional.ofNullable(pr.reviewedAt()).map(Instant::getEpochSecond).orElse(0L),
                            pr.reviewRequestedAt()))
                    .collect(toImmutableList());
            case PULL_REQUEST_UPDATED -> {
                Set<String> watched = workspaces.findAll().stream().map(workspace -> lower(workspace.monitoredRepository().fullName())).collect(toImmutableSet());
                yield open.get().filter(pr -> pr.headPushedAt() != null && !pr.draft() && !pr.mine(viewer) && watched.contains(lower(pr.repo())))
                        .map(pr -> pullRequest(pr, "head:" + pr.headPushedAt().getEpochSecond(), pr.headPushedAt())).collect(toImmutableList());
            }
            // Known by the head it fell behind at, so falling behind again after an update is another event.
            case PULL_REQUEST_BEHIND -> started(event, viewer, () -> open.get()
                    .filter(pr -> pr.mine(viewer) && pr.mergeableState() != null && BEHIND.contains(lower(pr.mergeableState())))
                    .map(pr -> pullRequest(pr, "behind:" + Optional.ofNullable(pr.headPushedAt()).map(Instant::getEpochSecond).orElse(0L), now)));
            case PULL_REQUEST_MERGED -> candidates.get().stream().filter(pr -> pr.mergedAt() != null && pr.mine(viewer))
                    .map(pr -> pullRequest(pr, "merged", pr.mergedAt())).collect(toImmutableList());
            case ISSUE_ASSIGNED -> started(event, viewer, () -> Stream.concat(assignedIssues(viewer.orElseThrow(), now), assignedTickets(now)));
            // Ready as the merge reads it: green, and approved on its current head with no change asked for.
            case PULL_REQUEST_READY -> open.get().filter(pr -> !pr.draft() && pr.ciStatus() == PullRequestDetail.CiStatus.PASSING && pr.mine(viewers.apply(pr)))
                    .flatMap(pr -> details.find(pr.id()).stream().filter(detail -> detail.raw().headSha() != null)
                            .filter(detail -> AutoMergeService.approvedHead(detail, detail.raw().headSha()))
                            .map(detail -> pullRequest(pr, "ready:" + detail.raw().headSha(), now))).collect(toImmutableList());
            // Yours in a watched repository, whose task can take the fix; known by the head and the chore, so a push that fails again is another.
            case CHORE_WAITING -> started(event, viewer, () -> open.get()
                    .flatMap(pr -> RuleWork.chore(pr).filter(chore -> viewers.apply(pr).filter(login -> pr.mine(Optional.of(login))).isPresent()).stream()
                            .map(chore -> pullRequest(pr, "chore:" + (chore == AgendaItem.Action.RERUN ? "failing" : "conflict") + ":"
                                    + Optional.ofNullable(pr.headPushedAt()).map(Instant::getEpochSecond).orElse(0L), now))));
            case TASK_READY -> readyTasks();
            // Provider approvals enter through the same rule registry at their request boundary, rather than polling here.
            case PERMISSION_REQUESTED -> ImmutableList.of();
        };
    }

    /** What is so now and was not at the last check; nothing until the viewer is known, which would make everything look new. */
    private List<Happened> started(RuleDefinition.Event event, Optional<String> viewer, Supplier<Stream<Happened>> current)
    {
        if (viewer.isEmpty()) {
            return ImmutableList.of();
        }
        List<Happened> now = current.get().collect(toImmutableList());
        Set<String> was = before.put(event, now.stream().map(Happened::key).collect(toImmutableSet()));
        return was == null ? ImmutableList.of() : now.stream().filter(happened -> !was.contains(happened.key())).collect(toImmutableList());
    }

    /** As Home reads it: your review is asked for by name, not only your team's, and you have not answered since. */
    private static boolean awaitsReview(PullRequest pr, Optional<String> viewer)
    {
        // GitHub's search for the viewer's requests finds their team's too, which lists the team. GitLab's finds only theirs and lists nobody.
        boolean requested = viewer.filter(login -> pr.requestedReviewers().stream().anyMatch(login::equalsIgnoreCase)).isPresent()
                || pr.origin() == PullRequest.Origin.REVIEW_REQUESTED && pr.requestedReviewers().isEmpty();
        return requested && !pr.draft() && !pr.mine(viewer) && pr.handledAction() != HandledAction.APPROVED
                && (pr.reviewedAt() == null || pr.handledAction() == null || pr.reviewRequestedAt() != null && pr.reviewRequestedAt().isAfter(pr.reviewedAt()));
    }

    private static Happened pullRequest(PullRequest pr, String event, Instant at)
    {
        return new Happened("pr:" + pr.id() + ":" + event, pr.repo() + "#" + pr.number(), pr.title(), at, Optional.of(pr.repo()), pr.labels(),
                Optional.ofNullable(pr.author()), OptionalLong.of(pr.id()));
    }

    // A rule that starts work has nothing to do for an issue a task already works on. ponytail: each minute this reads every stored
    // issue of each watched repository; query by assignee if that shows in a profile.
    private Stream<Happened> assignedIssues(String viewer, Instant now)
    {
        return workspaces.findAll().stream().flatMap(workspace -> issues.findPage(workspaces, workspace, 0, Integer.MAX_VALUE).issues().stream()
                .filter(issue -> issue.assignees().stream().anyMatch(viewer::equalsIgnoreCase))
                .filter(issue -> issueTasks.findTask(workspace.issueHost(), issue.id()).isEmpty())
                .map(issue -> new Happened("issue:" + issue.id() + ":" + workspace.issueHost(), repository(workspace) + "#" + issue.number(), issue.title(),
                        now, Optional.of(repository(workspace)), issue.labels(), Optional.ofNullable(issue.author()), OptionalLong.empty())));
    }

    private Stream<Happened> assignedTickets(Instant now)
    {
        return jira.attention().stream().filter(ticket -> ticket.task().isEmpty())
                .map(ticket -> new Happened("jira:" + ticket.cloudId() + ":" + ticket.id(), ticket.key(), ticket.title(), now, Optional.empty(),
                        ticket.labels(), Optional.empty(), OptionalLong.empty()));
    }

    /** The user's development tasks whose latest result says their agent called the work ready, once for each turn that did. */
    private List<Happened> readyTasks()
    {
        List<AgentTask> open = tasks.listLive().stream().filter(task -> task.interactive() && task.archivedAt().isEmpty() && task.workspaceId().isPresent())
                .collect(toImmutableList());
        Map<TaskId, AgentTurn> results = open.isEmpty() ? ImmutableMap.of() : turns.findLatestDevelopmentResults(open.stream().map(AgentTask::id).collect(toImmutableSet()));
        return open.stream().flatMap(task -> Optional.ofNullable(results.get(task.id()))
                        .filter(turn -> turn.endedAt().isPresent() && turn.developmentResult().filter(DevelopmentResultReport::readyForDelivery).isPresent())
                        .map(turn -> new Happened("task:" + task.id() + ":" + turn.id(), task.repository().toString(), task.title(), turn.endedAt().orElseThrow(),
                                Optional.of(task.repository().toString()), ImmutableList.of(), Optional.empty(), OptionalLong.empty()))
                        .stream())
                .collect(toImmutableList());
    }

    private static boolean startsWork(RuleDefinition rule)
    {
        return rule.action() == RuleDefinition.Action.REVIEW || rule.action() == RuleDefinition.Action.TASK;
    }

    /**
     * The area the event's work falls in, with how the user grows there, when it is one of their growing areas: its main area, as Today
     * places work, by a pull request's changed paths, else by its labels or title. An area whose growth note the user called wrong is not one.
     */
    private Optional<String> growingArea(Happened event)
    {
        Optional<String> repository = event.repository();
        Optional<Workspace> workspace = repository.flatMap(name -> workspaces.findAll().stream()
                .filter(each -> each.monitoredRepository().fullName().equalsIgnoreCase(name)).findFirst());
        if (workspace.isEmpty()) {
            return Optional.empty();
        }
        Map<String, String> growing = growthNotes.notes(workspace.orElseThrow().id()).stream().filter(note -> !note.hidden())
                .collect(toImmutableMap(GrowthNotes.Note::area, GrowthNotes.Note::how, (first, ignored) -> first));
        if (growing.isEmpty()) {
            return Optional.empty();
        }
        String prefix = repository.orElseThrow() + ":";
        AreaProfile profile = areas.current();
        String area = event.pullRequestId().isPresent()
                ? areas.areaOf(repository.orElseThrow(), event.pullRequestId().getAsLong(), event.title(), profile)
                : areas.areaOf(repository.orElseThrow(), event.labels(), event.title(), profile);
        return Optional.of(area).filter(key -> key.startsWith(prefix)).map(key -> key.substring(prefix.length())).filter(growing::containsKey)
                .map(folder -> folder + " (" + growing.get(folder) + ")");
    }

    private boolean matches(AgentRuleView rule, Happened event, Function<PullRequest, Optional<String>> viewers)
    {
        RuleDefinition definition = rule.rule();
        return anyOf(definition.repositories(), event.repository())
                && (definition.labels().isEmpty() || event.labels().stream().anyMatch(label -> anyOf(definition.labels(), Optional.of(label))))
                && (definition.authors().contains("@me") && event.author().filter(author -> viewer(event, viewers).filter(author::equalsIgnoreCase).isPresent()).isPresent()
                        || anyOf(definition.authors(), event.author()))
                && (definition.paths().isEmpty() && !definition.ownedLines() || touches(rule, event));
    }

    private Optional<String> viewer(Happened event, Function<PullRequest, Optional<String>> viewers)
    {
        return event.pullRequestId().isPresent()
                ? pullRequests.findById(event.pullRequestId().getAsLong()).flatMap(viewers)
                : credentials.cachedLogin();
    }

    /** Who the user is on a pull request, by the workspace that watches it. One check asks for every open one, so it reads each workspace once. */
    private Function<PullRequest, Optional<String>> viewers()
    {
        Supplier<List<Workspace>> watched = Suppliers.memoize(workspaces::findAll);
        Map<String, Optional<String>> logins = new HashMap<>();
        return pr -> watched.get().stream().filter(workspace -> RuleWork.watchedWorkspace(pr, workspace)).findFirst()
                .flatMap(workspace -> logins.computeIfAbsent(workspace.id(), hosting::viewerLogin));
    }

    private static boolean anyOf(List<String> wanted, Optional<String> value)
    {
        return wanted.isEmpty() || value.filter(found -> wanted.stream().anyMatch(found::equalsIgnoreCase)).isPresent();
    }

    // ponytail: the files Shifting stored when the pull request was last opened or warmed, which can be a head behind; one whose files
    // were never read waits for them.
    private boolean touches(AgentRuleView rule, Happened event)
    {
        String miss = rule.id() + " " + rule.recordSince() + " " + event.key();
        if (misses.contains(miss)) {
            return false;
        }
        if (rule.mode() == AgentRule.Mode.AUTO || rule.rule().ownedLines()) {
            return touchesCurrent(rule, event, miss);
        }
        Optional<List<String>> files = diffs.find(event.pullRequestId().orElseThrow(), null, null)
                .map(diff -> diff.files().stream().map(DiffFile::filename).collect(toImmutableList()));
        if (files.isEmpty()) {
            return false;
        }
        List<PathMatcher> globs = rule.rule().paths().stream().map(glob -> FileSystems.getDefault().getPathMatcher("glob:" + glob)).collect(toImmutableList());
        boolean touched = files.get().stream().anyMatch(file -> globs.stream().anyMatch(glob -> glob.matches(Path.of(file))));
        if (!touched) {
            if (misses.size() >= MISSES) {
                misses.clear();
            }
            misses.add(miss);
        }
        return touched;
    }

    private boolean touchesCurrent(AgentRuleView rule, Happened event, String miss)
    {
        try {
            PullRequest pr = pullRequests.findById(event.pullRequestId().orElseThrow()).orElseThrow();
            Optional<Workspace> workspace = workspaces.findAll().stream().filter(each -> RuleWork.watchedWorkspace(pr, each)).findFirst();
            if (workspace.isEmpty()) {
                return false;
            }
            var route = reads.prepareRead(workspace.orElseThrow().id(), pr.repo(), pr.number());
            PullRequestDetail detail = reads.refreshForAction(route);
            List<DiffFile> files = reads.getValidatedPullRequestDiffFiles(route, detail.headSha());
            List<PathMatcher> globs = rule.rule().paths().stream().map(glob -> FileSystems.getDefault().getPathMatcher("glob:" + glob)).collect(toImmutableList());
            List<DiffFile> matching = files.stream().filter(file -> globs.isEmpty() || globs.stream().anyMatch(glob -> glob.matches(Path.of(file.filename()))))
                    .collect(toImmutableList());
            boolean touched = !matching.isEmpty() && (!rule.rule().ownedLines()
                    || lineOwnership.touches(workspace.orElseThrow(), route, detail.headSha(), detail.baseRef(), matching));
            if (!touched) {
                if (misses.size() >= MISSES) {
                    misses.clear();
                }
                misses.add(miss);
            }
            return touched;
        }
        catch (RuntimeException unavailable) {
            log.debug("Rule {} could not establish matching changed lines: {}", rule.id(), unavailable.toString());
            return false;
        }
    }

    private boolean agreed(RuleDefinition.Agreement agreement, RuleRun run)
    {
        String[] key = run.key().split(":", 3);
        return switch (agreement) {
            case REVIEWED -> pullRequest(key).filter(pr -> after(pr.reviewedAt(), run)).isPresent();
            case UPDATED_BRANCH -> pullRequest(key).filter(pr -> after(pr.headPushedAt(), run)).isPresent();
            case OPENED_BACKPORT -> pullRequest(key).filter(pr -> backports.list().stream().flatMap(chain -> chain.sourcePullRequest().stream())
                    .anyMatch(source -> lower(source.owner() + "/" + source.repo()).equals(lower(pr.repo())) && source.number() == pr.number())).isPresent();
            case STARTED_TASK -> key[0].equals("jira")
                    ? jiraTasks.findBySource(key[1], key[2]).isPresent()
                    : issueTasks.findTask(key[2], Long.parseLong(key[1])).isPresent();
            case MERGED -> pullRequest(key).filter(pr -> after(pr.mergedAt(), run)).isPresent();
            case ALLOWED -> false;
            // The user's own words to the task after its agent called the work ready; a rule's, an automation's or Decide for me's are not.
            case ASKED_FOR_CHANGES -> turns.list(TaskId.valueOf(key[1])).stream().anyMatch(turn -> turn.createdAt().isAfter(run.occurredAt())
                    && turn.developmentOrigin().isEmpty() && !ReviewFixTurns.isFixTurn(turn) && !turn.idempotencyKey().startsWith("rule:")
                    && !turn.idempotencyKey().startsWith(AgentTurn.ASSISTANT_CONTINUATION_PREFIX));
        };
    }

    private Optional<PullRequest> pullRequest(String[] key)
    {
        return pullRequests.findById(Long.parseLong(key[1]));
    }

    private static boolean after(Instant action, RuleRun run)
    {
        return action != null && action.isAfter(run.occurredAt());
    }

    private static boolean open(PullRequest pr)
    {
        return pr.mergedAt() == null && pr.closedAt() == null && (pr.state() == null || pr.state().equalsIgnoreCase("open"));
    }

    private static String repository(Workspace workspace)
    {
        return workspace.monitoredRepository().fullName();
    }

    private static String lower(String value)
    {
        return value.toLowerCase(Locale.ROOT);
    }
}
