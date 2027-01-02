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
package io.github.shiftinglabs.shifting.app.merge;

import com.google.common.base.Suppliers;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.app.access.RepositoryAccess;
import io.github.shiftinglabs.shifting.app.agent.TaskTurnWords;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGate;
import io.github.shiftinglabs.shifting.app.discussion.HeldAnswers;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.rules.CheckReruns;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.utils.BackgroundWorker;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.backport.EarlyBackportStore;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.discussion.ReviewFixReply;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PrMergeQueueRemoval;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.UserWords;
import io.github.shiftinglabs.shifting.core.merge.AutoMerge;
import io.github.shiftinglabs.shifting.core.merge.AutoMergeStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestReplacementStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Comparator.comparing;
import static java.util.Comparator.naturalOrder;
import static java.util.Objects.requireNonNull;

/**
 * Auto-merge: once a task's pull request can merge at one head, waits for the delay set in Settings, then uses the
 * provider's default merge strategy or joins the base branch's merge queue. The provider's merge state decides required checks, approvals, conflicts and
 * whether the branch is behind; the task's own CI fix and review fix must also have nothing left. With a commit that Shifting
 * sent without the user's look at it, it waits for an approval of that one or of the head, unless they said to merge. The merge names the head it
 * checked, so nothing newer can be merged, and a merge that was started is never sent again, but for one that its queue dropped over checks that may pass.
 */
@Service
public class AutoMergeService
{
    private static final Logger log = LoggerFactory.getLogger(AutoMergeService.class);
    private static final Set<String> MERGEABLE = ImmutableSet.of("clean", "has_hooks");
    private static final Set<AutoMerge.Outcome> FINAL = ImmutableSet.of(AutoMerge.Outcome.MERGED, AutoMerge.Outcome.CANCELLED, AutoMerge.Outcome.UNKNOWN);
    private static final Set<String> QUEUE_EVENTS = ImmutableSet.of("added_to_merge_queue", "removed_from_merge_queue", "auto_merge_disabled");
    /** GitHub's reason for a removal after the queue's own checks. */
    private static final String CHECKS_FAILED = "failed_checks";
    // How often one commit goes back into the queue after a drop by chance. One that is dropped more often may well cause it, which the user should see.
    private static final int TRIES_AGAIN = 3;
    // GitHub stamps queue events with its own clock; the slack keeps a local clock running ahead from hiding them.
    private static final Duration CLOCK_SLACK = Duration.ofMinutes(1);
    private static final Duration DETAIL_FRESHNESS = Duration.ofMinutes(1);
    // As often as the lists' own pass; new activity is read at once either way.
    private static final Duration NO_ACCESS_FRESHNESS = Duration.ofMinutes(10);

    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final QueuedInputStore queue;
    private final AgentServingGate gate;
    private final TaskPullRequestOwnership ownership;
    private final PullRequestService pullRequests;
    private final CiAutofixStore ciRuns;
    private final ReviewFixService reviewFixes;
    private final AutoMergeStore store;
    private final PullRequestReplacementStore replacements;
    private final AppSettingsService settings;
    private final HeldAnswers held;
    private final TaskTurnWords words;
    private final CheckReruns reruns;
    private final EarlyBackportStore early;
    private final RepositoryAccess access;
    private final Clock clock;
    private final BackgroundWorker worker = new BackgroundWorker("auto-merge", log);

    public AutoMergeService(AgentTaskStore tasks, AgentTurnStore turns, QueuedInputStore queue, AgentServingGate gate, TaskPullRequestOwnership ownership,
            PullRequestService pullRequests, CiAutofixStore ciRuns, ReviewFixService reviewFixes, AutoMergeStore store,
            PullRequestReplacementStore replacements, AppSettingsService settings, HeldAnswers held, TaskTurnWords words, CheckReruns reruns, EarlyBackportStore early, Clock clock,
            RepositoryAccess access)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.queue = requireNonNull(queue, "queue is null");
        this.gate = requireNonNull(gate, "gate is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.ciRuns = requireNonNull(ciRuns, "ciRuns is null");
        this.reviewFixes = requireNonNull(reviewFixes, "reviewFixes is null");
        this.store = requireNonNull(store, "store is null");
        this.replacements = requireNonNull(replacements, "replacements is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.held = requireNonNull(held, "held is null");
        this.words = requireNonNull(words, "words is null");
        this.reruns = requireNonNull(reruns, "reruns is null");
        this.early = requireNonNull(early, "early is null");
        this.access = requireNonNull(access, "access is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** The scheduler thread also times out approvals, so the provider calls run on this service's own thread. */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M")
    public void monitor()
    {
        if (!gate.isReady()) {
            return;
        }
        worker.run("Auto-merge could not check its tasks", () -> tasks.listLive().stream()
                .filter(task -> task.interactive() && task.state() == TaskState.OPEN)
                .filter(task -> task.defaults().developmentAutomation().filter(DevelopmentAutomation::autoMerge).isPresent())
                .forEach(task -> worker.attempt("Auto-merge on task " + task.id() + " was deferred", () -> advance(task))));
    }

    synchronized void advance(AgentTask task)
    {
        if (replacements.find(task.id().toString()).filter(operation -> !operation.completed()).isPresent()) {
            return;
        }
        Optional<PullRequest> linked = ownership.linkedPullRequest(task).filter(TaskPullRequestOwnership::isOpen);
        if (linked.isEmpty()) {
            return;
        }
        PullRequest pr = linked.orElseThrow();
        String taskId = task.id().toString();
        Optional<AutoMerge> saved = store.find(taskId);
        if (saved.flatMap(AutoMerge::outcome).filter(FINAL::contains).isPresent()) {
            return;
        }
        if (saved.filter(merge -> merge.startedAt().isPresent() && merge.outcome().isEmpty()).isPresent()) {
            store.save(saved.orElseThrow().ended(AutoMerge.Outcome.UNKNOWN, "The merge's outcome is unknown; check the pull request before merging it"));
            return;
        }
        PullRequestRead route = pullRequests.prepareRead(task.workspaceId().orElseThrow(), pr.repo(), pr.number());
        if (pullRequests.findStoredId(route).filter(id -> id == pr.id()).isEmpty()) {
            return;
        }
        // Only a merge that can happen needs the newest state.
        boolean canMerge = pullRequests.findStoredDetail(route).map(StoredPrDetail::viewerCanWrite).orElse(true);
        pullRequests.warmDetail(route, canMerge ? DETAIL_FRESHNESS : NO_ACCESS_FRESHNESS);
        Optional<StoredPrDetail> detail = pullRequests.findStoredDetail(route);
        if (detail.isEmpty() || detail.orElseThrow().raw().headSha() == null) {
            return;
        }
        PrRawDetail raw = detail.orElseThrow().raw();
        String head = raw.headSha();
        // Joining the queue is not merging: until GitHub merges or closes the pull request, the queue can still drop it.
        Optional<AutoMerge> queued = saved.filter(merge -> merge.outcome().filter(AutoMerge.Outcome.QUEUED::equals).isPresent() && merge.headSha().equals(head));
        if (queued.isPresent()) {
            List<PrTimelineEvent> timeline = detail.orElseThrow().timeline();
            leftQueue(timeline, queued.orElseThrow().startedAt().orElseThrow()).ifPresent(reason -> store.save(dropped(pr, queued.orElseThrow(), timeline, reason)));
            return;
        }
        // A failed merge waits for a new head rather than trying the same one again; without the right to merge it says that instead.
        if (saved.flatMap(AutoMerge::outcome).isPresent() && saved.orElseThrow().headSha().equals(head) && detail.orElseThrow().viewerCanWrite()) {
            return;
        }
        AutoMerge current = saved.filter(merge -> merge.headSha().equals(head) && merge.outcome().isEmpty())
                .orElseGet(() -> AutoMerge.waiting(taskId, head, "Checking whether the pull request can merge"));
        Optional<String> waitingFor = waitingFor(task, pr, detail.orElseThrow());
        if (waitingFor.isPresent()) {
            AutoMerge waiting = AutoMerge.waiting(taskId, head, waitingFor.orElseThrow());
            if (!waiting.equals(current) || saved.isEmpty()) {
                store.save(waiting);
            }
            return;
        }
        Instant now = clock.instant();
        if (current.readySince().isEmpty()) {
            current = current.ready(now);
            store.save(current);
        }
        if (now.isBefore(current.readySince().orElseThrow().plus(delay()))) {
            return;
        }
        AutoMerge ready = current;
        RepositoryAccess.as(access.actor(task)).run(() -> merge(ready, pr, raw, route, () -> true));
    }

    /** Stops a waiting merge for this task; it stays stopped, like a stopped automation. */
    public synchronized void cancel(String taskId)
    {
        AutoMerge current = store.find(taskId).orElseThrow(() -> new IllegalStateException("This task has no merge waiting"));
        checkState(current.outcome().isEmpty() && current.startedAt().isEmpty(), "This task's merge has already started or ended");
        store.save(current.ended(AutoMerge.Outcome.CANCELLED, "Auto-merge was stopped"));
    }

    /** Called while the replacement's user turn owns the task, before any remote mutation. */
    public synchronized void preparePullRequestReplacement(String taskId)
    {
        store.find(taskId).ifPresent(current -> {
            checkState(current.startedAt().isEmpty(), "The original pull request's merge has started; reconcile its outcome before replacing it");
            if (current.outcome().filter(AutoMerge.Outcome.CANCELLED::equals).isEmpty()) {
                store.save(AutoMerge.waiting(taskId, current.headSha(), "Waiting for pull request replacement to finish"));
            }
        });
    }

    /** A replacement at the same commit still needs its own checks and full merge delay; an explicit stop stays stopped. */
    public synchronized void pullRequestReplaced(String taskId, String headSha)
    {
        store.find(taskId).ifPresent(current -> {
            checkState(current.startedAt().isEmpty(), "The original pull request's merge has started; its outcome must not be discarded");
            if (current.outcome().filter(AutoMerge.Outcome.CANCELLED::equals).isEmpty()) {
                store.save(AutoMerge.waiting(taskId, headSha, "Checking the replacement pull request before starting a new merge delay"));
            }
        });
    }

    /**
     * Where the task's merge stands, for its automation status; empty before the pull request is first checked. A queued merge
     * ends with its linked pull request, which is the merged one or none once it is merged or closed, and a task whose
     * pull request ended is no longer checked.
     */
    public Optional<AutoMergeSummary> summary(String taskId, Optional<PullRequest> linked)
    {
        return store.find(taskId).map(merge -> summary(merge, linked, this::delay));
    }

    public Map<String, AutoMergeSummary> summaries(Map<String, AutoMerge> merges, Map<String, PullRequest> linked)
    {
        Supplier<Duration> delay = Suppliers.memoize(this::delay);
        return merges.values().stream().collect(toImmutableMap(AutoMerge::taskId, merge -> summary(merge, Optional.ofNullable(linked.get(merge.taskId())), delay)));
    }

    private static AutoMergeSummary summary(AutoMerge merge, Optional<PullRequest> linked, Supplier<Duration> delay)
    {
        String queued = linked.map(pr -> TaskPullRequestOwnership.isOpen(pr) ? AutoMerge.Outcome.QUEUED : AutoMerge.Outcome.MERGED).orElse(AutoMerge.Outcome.CANCELLED).name();
        String state = merge.outcome().map(outcome -> outcome == AutoMerge.Outcome.QUEUED ? queued : outcome.name())
                .orElse(merge.startedAt().isPresent() ? "MERGING" : merge.readySince().isPresent() ? "READY" : "WAITING");
        return new AutoMergeSummary(state, merge.readySince().filter(ignored -> merge.outcome().isEmpty()).map(since -> since.plus(delay.get())), merge.message());
    }

    /**
     * Why the pull request is no longer on its way into the merge queue it was sent to: its latest queue event since then is
     * a removal, or auto-merge was turned off before it joined. A removal counts once it is older than the slack, so that the next entry never takes
     * it for its own.
     */
    private Optional<String> leftQueue(List<PrTimelineEvent> timeline, Instant sentAt)
    {
        Instant since = sentAt.minus(CLOCK_SLACK);
        List<PrTimelineEvent> events = timeline.stream()
                .filter(event -> QUEUE_EVENTS.contains(event.event()) && event.timestamp() != null && !event.timestamp().isBefore(since))
                .sorted(comparing(PrTimelineEvent::timestamp))
                .toList();
        Optional<PrTimelineEvent> latest = events.stream().filter(event -> !event.event().equals("auto_merge_disabled")).reduce((previous, next) -> next);
        if (latest.filter(event -> event.event().equals("removed_from_merge_queue")).isPresent()) {
            if (!clock.instant().isAfter(latest.orElseThrow().timestamp().plus(CLOCK_SLACK))) {
                return Optional.empty();
            }
            String reason = Optional.ofNullable(latest.orElseThrow().payload().mergeQueueRemoval()).flatMap(PrMergeQueueRemoval::reason)
                    .map(text -> " (" + text.replace('_', ' ') + ")").orElse("");
            return Optional.of("The merge queue removed the pull request" + reason + "; a new push starts the wait again");
        }
        if (latest.isEmpty() && events.stream().anyMatch(event -> event.event().equals("auto_merge_disabled"))) {
            return Optional.of("Auto-merge was turned off before the pull request joined the merge queue; a new push starts the wait again");
        }
        return Optional.empty();
    }

    /**
     * What comes of a merge that its queue dropped. The pull request goes in again, up to {@link #TRIES_AGAIN} times with this commit, when checks
     * failed there now and their logs say that they may pass; else the merge ends, with what those logs say, which tells the user whether to try it
     * themselves.
     */
    private AutoMerge dropped(PullRequest pr, AutoMerge queued, List<PrTimelineEvent> timeline, String reason)
    {
        Instant pushed = Optional.ofNullable(pr.headPushedAt()).orElse(Instant.EPOCH);
        List<PrTimelineEvent> removals = timeline.stream()
                .filter(event -> event.event().equals("removed_from_merge_queue") && event.timestamp() != null && event.timestamp().isAfter(pushed))
                .sorted(comparing(PrTimelineEvent::timestamp))
                .toList();
        // Only the latest removal counts, so one that somebody took out after an earlier drop stays out.
        Optional<CheckReruns.Reading> read = removals.stream().reduce((_, later) -> later).flatMap(AutoMergeService::failedChecks)
                .flatMap(failed -> reruns.readQueue(pr, failed));
        long drops = removals.stream().filter(removal -> failedChecks(removal).isPresent()).count();
        if (drops <= TRIES_AGAIN && read.filter(CheckReruns.Reading::mayPass).isPresent()) {
            return queueAgain(pr, queued);
        }
        return queued.ended(AutoMerge.Outcome.FAILED, read.map(found -> (found.mayPass() ? "The merge queue dropped it " + drops + " times, the last time by chance: "
                : "The merge queue dropped it because ") + found.why()).orElse(reason));
    }

    /** The checks that failed in the queue; empty when the removal was for something else. */
    private static Optional<List<PrMergeQueueRemoval.FailedCheck>> failedChecks(PrTimelineEvent removal)
    {
        return Optional.ofNullable(removal.payload().mergeQueueRemoval()).filter(found -> found.reason().filter(CHECKS_FAILED::equals).isPresent())
                .map(PrMergeQueueRemoval::failedChecks);
    }

    /** The merge starts over with the wait it has behind it. All that it takes is checked anew before it is sent. */
    private AutoMerge queueAgain(PullRequest pr, AutoMerge dropped)
    {
        String why = "The merge queue dropped it for a check that may pass the next time, so it goes in again";
        store.save(AutoMerge.waiting("pr:" + pr.id(), dropped.headSha(), why));
        return new AutoMerge(dropped.taskId(), dropped.headSha(), dropped.readySince(), Optional.empty(), Optional.empty(), Optional.of(why), dropped.actionKey());
    }

    private Optional<String> waitingFor(AgentTask task, PullRequest pr, StoredPrDetail detail)
    {
        // The merge ends delivering the task's own work: not while it is still working, and not before its latest request
        // delivered, so opening a task on an existing pull request merges nothing by itself.
        if (task.developmentContinuationUnfinished() || task.worktreeMutationClaim().isPresent()
                || turns.findActive(task.id()).isPresent() || queue.listQueued(task.id()).stream().anyMatch(input -> input.state().live())) {
            return Optional.of("Waiting for the task to finish its current work");
        }
        if (early.holdsDraft(task.id().toString())) {
            return Optional.of("Waiting for the pull request it copies to merge");
        }
        Optional<AgentTurn> latest = turns.list(task.id()).stream().filter(turn -> turn.developmentOrigin().isEmpty()).reduce((previous, next) -> next);
        // A delivery that an error or a restart cut off left the latest request's work unpublished, though its turn completed.
        if (task.developmentDeliveryPending() || latest.filter(turn -> turn.state() == TurnState.COMPLETED && turn.cancellationRequestedAt().isEmpty()
                && turn.developmentResult().filter(DevelopmentResultReport::readyForDelivery).isPresent()).isEmpty()) {
            return Optional.of("Waiting for the task to deliver its latest request");
        }
        if (!detail.viewerCanWrite()) {
            return Optional.of("Your account can't merge into " + pr.repo() + ", so someone with write access has to");
        }
        if (detail.unavailableSections().contains(StoredPrDetail.REVIEW_THREADS)) {
            return Optional.of("Waiting for review threads to refresh");
        }
        PrRawDetail raw = detail.raw();
        if (raw.draft()) {
            return Optional.of("Waiting for the pull request to leave draft");
        }
        String state = Optional.ofNullable(raw.mergeableState()).orElse("unknown").toLowerCase(Locale.ROOT);
        if (!MERGEABLE.contains(state)) {
            return Optional.of("Waiting until the pull request can merge (" + state + ")");
        }
        Optional<CiAutofixRun> ci = ciRuns.listByParentTaskId(task.id().toString()).stream().max(comparing(CiAutofixRun::createdAt));
        if (ci.isPresent() && !(ci.get().status() == CiAutofixRun.Status.FINISHED && ci.get().finishReason().filter(reason -> reason == CiAutofixRun.FinishReason.GREEN).isPresent()
                && ci.get().expectedRemoteHead().equals(raw.headSha()))) {
            return Optional.of("Waiting for CI fix to pass at the pull request's head");
        }
        if (!reviewFixes.settled(task, pr)) {
            return Optional.of("Waiting for open review threads");
        }
        // An approval of an older commit may still count for the host, and a later commit does not make this one read.
        Optional<Instant> unread = approvedHead(detail, raw.headSha()) ? Optional.empty() : held.unread(task.id(), pr).stream()
                .filter(sent -> !approvedHead(detail, sent.head().orElseThrow())).map(ReviewFixReply::requestedAt).max(naturalOrder());
        if (unread.filter(since -> !saidToMerge(task.id(), since)).isPresent()) {
            return Optional.of("Waiting for an approval of commits that nobody has read yet");
        }
        return Optional.empty();
    }

    /** Whether the user's last words on it since then ask to merge it. */
    private boolean saidToMerge(TaskId task, Instant since)
    {
        return words.said(task, since).stream().flatMap(said -> UserWords.asksToMerge(said).stream()).reduce((_, later) -> later).orElse(false);
    }

    /** A rule grants the same checked merge, immediately, for an owned PR and one explicitly approved head. */
    public synchronized AutoMerge mergeAuthorized(PullRequestRead route, PullRequest pr, String expectedHead, String actionKey,
            Predicate<PullRequestDetail> matches, BooleanSupplier authorized)
    {
        String key = "pr:" + pr.id();
        AutoMerge pending = AutoMerge.waiting(key, expectedHead, "Checking the rule's merge conditions").authorizedBy(actionKey);
        Optional<AutoMerge> prior = store.find(key).filter(value -> value.startedAt().isPresent());
        if (prior.isEmpty() && !authorized.getAsBoolean()) {
            return pending.ended(AutoMerge.Outcome.CANCELLED, "The rule changed or was turned off");
        }
        PullRequestDetail fresh = pullRequests.refreshForAction(route);
        Optional<StoredPrDetail> detail = pullRequests.findStoredDetail(route);
        checkState(fresh.id() == pr.id() && fresh.number() == pr.number() && fresh.repo().equalsIgnoreCase(pr.repo()), "The refreshed pull request changed identity");
        if (prior.isPresent() && !prior.orElseThrow().actionKey().filter(actionKey::equals).isPresent()
                && (prior.orElseThrow().headSha().equals(expectedHead) || prior.orElseThrow().outcome().isEmpty()
                        || prior.orElseThrow().outcome().filter(AutoMerge.Outcome.UNKNOWN::equals).isPresent())) {
            return pending.ended(AutoMerge.Outcome.CANCELLED, "Another rule or its task already sent this merge");
        }
        if (fresh.mergedAt() != null) {
            if (prior.isEmpty()) {
                return pending.ended(AutoMerge.Outcome.CANCELLED, "The pull request was already merged; this rule did not send a merge");
            }
            AutoMerge merged = prior.orElse(pending).ended(AutoMerge.Outcome.MERGED, "Merged");
            store.save(merged);
            return merged;
        }
        if (!"open".equalsIgnoreCase(fresh.state())) {
            return pending.ended(AutoMerge.Outcome.CANCELLED, "The pull request was closed without merging");
        }
        if (prior.filter(value -> value.outcome().isEmpty() || value.outcome().filter(AutoMerge.Outcome.UNKNOWN::equals).isPresent()).isPresent()) {
            AutoMerge unknown = prior.orElseThrow().ended(AutoMerge.Outcome.UNKNOWN, "The merge outcome is unknown; check the pull request before merging it");
            store.save(unknown);
            return unknown;
        }
        if (!expectedHead.equals(fresh.headSha())) {
            return pending.ended(AutoMerge.Outcome.CANCELLED, "A new push came before the merge");
        }
        if (detail.isEmpty() || !expectedHead.equals(detail.orElseThrow().raw().headSha())) {
            return pending;
        }
        List<PrTimelineEvent> timeline = detail.orElseThrow().timeline();
        Optional<AutoMerge> underway = prior.filter(value -> value.headSha().equals(expectedHead)).flatMap(value -> underway(value, timeline));
        if (underway.isPresent()) {
            AutoMerge queued = underway.orElseThrow();
            AutoMerge observed = leftQueue(timeline, queued.startedAt().orElseThrow())
                    .map(reason -> authorized.getAsBoolean() ? dropped(pr, queued, timeline, reason) : queued.ended(AutoMerge.Outcome.FAILED, reason)).orElse(queued);
            store.save(observed);
            return observed;
        }
        if (!fresh.author().equalsIgnoreCase(route.login())) {
            return pending.ended(AutoMerge.Outcome.CANCELLED, "The pull request is somebody else's");
        }
        if (!"open".equalsIgnoreCase(fresh.state()) || fresh.draft()
                || fresh.ciStatus() != PullRequestDetail.CiStatus.PASSING || !fresh.viewerCanWrite() || !approvedHead(detail.orElseThrow(), expectedHead)) {
            return pending;
        }
        if (!matches.test(fresh)) {
            return pending.ended(AutoMerge.Outcome.CANCELLED, "The pull request no longer matches the rule's scope");
        }
        if (!Boolean.TRUE.equals(fresh.mergeable()) || !MERGEABLE.contains(Optional.ofNullable(fresh.mergeableState()).orElse("").toLowerCase(Locale.ROOT))) {
            return pending;
        }
        for (AgentTask task : tasks.listLive()) {
            if (!task.interactive() || ownership.linkedPullRequest(task).filter(linked -> linked.id() == pr.id()).isEmpty()) {
                continue;
            }
            Optional<AutoMerge> taskMerge = store.find(task.id().toString());
            if (taskMerge.flatMap(AutoMerge::outcome).filter(AutoMerge.Outcome.CANCELLED::equals).isPresent()) {
                return pending.ended(AutoMerge.Outcome.CANCELLED, "Auto-merge was stopped for this work");
            }
            if (replacements.find(task.id().toString()).filter(operation -> !operation.completed()).isPresent()
                    || waitingFor(task, pr, detail.orElseThrow()).isPresent()) {
                return pending;
            }
        }
        if (!authorized.getAsBoolean()) {
            return pending.ended(AutoMerge.Outcome.CANCELLED, "The rule changed or was turned off");
        }
        return merge(pending.ready(clock.instant()), pr, detail.orElseThrow().raw(), route, authorized);
    }

    /** Whether this action has sent a merge of the pull request, whose result it still owes. */
    public boolean sent(long pullRequestId, String actionKey)
    {
        return sentBy(pullRequestId, actionKey).isPresent();
    }

    /** Whether somebody sent the commit again that this action could not merge, and what came of that is still to be told. */
    public boolean sentAgain(long pullRequestId, String actionKey, StoredPrDetail detail)
    {
        return sentBy(pullRequestId, actionKey).filter(merge -> merge.headSha().equals(detail.raw().headSha()))
                .flatMap(merge -> underway(merge, detail.timeline())).isPresent();
    }

    private Optional<AutoMerge> sentBy(long pullRequestId, String actionKey)
    {
        return store.find("pr:" + pullRequestId).filter(merge -> merge.startedAt().isPresent() && merge.actionKey().filter(actionKey::equals).isPresent());
    }

    /**
     * The try in the queue that a merge still has to tell about: its own or a later one of the same commit, whoever made that. Empty once the
     * latest one failed and that is told.
     */
    private static Optional<AutoMerge> underway(AutoMerge merge, List<PrTimelineEvent> timeline)
    {
        Instant sent = merge.startedAt().orElseThrow();
        // Its own entry comes at once.
        Optional<Instant> later = timeline.stream().filter(event -> event.event().equals("added_to_merge_queue") && event.timestamp() != null)
                .map(PrTimelineEvent::timestamp).filter(sent.plus(CLOCK_SLACK)::isBefore).max(naturalOrder());
        return merge.outcome().filter(outcome -> outcome == AutoMerge.Outcome.QUEUED || outcome == AutoMerge.Outcome.FAILED && later.isPresent())
                .map(_ -> merge.started(later.orElse(sent)).ended(AutoMerge.Outcome.QUEUED, "In the merge queue"));
    }

    /**
     * Approved on {@code head} by somebody who can push, with no change asked for, from a complete stored detail; a rule's ready event reads
     * it the same way. Anyone with an account may approve in a public repository, which GitHub doesn't count either, so who can push has to be known:
     * that's read apart from the reviews, and may fail. GitLab's approvals have no ID and name only who may give them.
     */
    public static boolean approvedHead(StoredPrDetail detail, String head)
    {
        if (!detail.reviewsComplete() || !detail.checkRunsComplete() || !detail.unavailableSections().isEmpty()) {
            return false;
        }
        var verdicts = PrReviewState.countedVerdicts(detail.reviews(), detail.timeline());
        Set<Long> byWriters = detail.timeline().stream()
                .filter(event -> "reviewed".equals(event.event()) && event.remoteId() != null && Boolean.TRUE.equals(event.payload().authorCanPush()))
                .map(PrTimelineEvent::remoteId)
                .collect(toImmutableSet());
        return verdicts.stream().noneMatch(review -> "CHANGES_REQUESTED".equals(review.state()))
                && verdicts.stream().anyMatch(review -> "APPROVED".equals(review.state()) && head.equals(review.commitId())
                        && (review.remoteId() == null || byWriters.contains(review.remoteId())));
    }

    private AutoMerge merge(AutoMerge ready, PullRequest pr, PrRawDetail raw, PullRequestRead route, BooleanSupplier authorized)
    {
        String operation = "pr:" + pr.id();
        Optional<AutoMerge> earlier = store.find(operation).filter(value -> value.startedAt().isPresent()
                && (value.headSha().equals(ready.headSha()) || value.outcome().isEmpty() || value.outcome().filter(AutoMerge.Outcome.UNKNOWN::equals).isPresent()));
        if (earlier.isPresent()) {
            AutoMerge observed = earlier.orElseThrow();
            AutoMerge result = observed.outcome().isPresent() ? observed
                    : observed.ended(AutoMerge.Outcome.UNKNOWN, "The merge outcome is unknown; refresh the pull request before retrying");
            store.save(new AutoMerge(ready.taskId(), result.headSha(), result.readySince(), result.startedAt(), result.outcome(), result.message(), result.actionKey()));
            return result;
        }
        String strategy = pullRequests.automaticMergeStrategy(route, raw.baseRef());
        if (!authorized.getAsBoolean()) {
            return ready.ended(AutoMerge.Outcome.CANCELLED, "The rule changed or was turned off");
        }
        AutoMerge started = ready.started(clock.instant());
        // Both task automation and rules reserve the PR operation before sending it, so overlapping rules cannot merge twice.
        store.save(new AutoMerge(operation, started.headSha(), started.readySince(), started.startedAt(), started.outcome(), started.message(), started.actionKey()));
        store.save(started);
        AutoMerge finished;
        try {
            MergeResult result = pullRequests.mergePullRequest(route, pr.id(), strategy, started.headSha());
            if (result.merged()) {
                finished = started.ended(AutoMerge.Outcome.MERGED, "Merged");
            }
            // A branch that gained a queue since it was checked turns the merge into a queue entry too.
            else if (result.queued()) {
                finished = started.ended(AutoMerge.Outcome.QUEUED, Optional.ofNullable(result.message()).orElse("In the merge queue"));
            }
            else {
                finished = started.ended(AutoMerge.Outcome.FAILED, Optional.ofNullable(result.message()).orElse("The pull request was not merged"));
            }
        }
        catch (RuntimeException failure) {
            log.warn("Auto-merge of {}#{} failed", pr.repo(), pr.number(), failure);
            // A 4xx answer, such as a head that moved or a base that blocks it, is the provider refusing: nothing merged, so it waits for a new head.
            if (failure instanceof ResponseStatusException refused && refused.getStatusCode().is4xxClientError()) {
                finished = started.ended(AutoMerge.Outcome.FAILED, Optional.ofNullable(refused.getReason()).orElse("The pull request was not merged"));
            }
            else {
                finished = started.ended(AutoMerge.Outcome.UNKNOWN, "The merge outcome is unknown; check the pull request before merging it: "
                        + Optional.ofNullable(failure.getMessage()).orElse(failure.getClass().getSimpleName()));
            }
        }
        store.save(finished);
        store.save(new AutoMerge(operation, finished.headSha(), finished.readySince(), finished.startedAt(), finished.outcome(), finished.message(), finished.actionKey()));
        return finished;
    }

    private Duration delay()
    {
        return Duration.ofMinutes(settings.preferences().autoMergeDelayMinutes());
    }

    @PreDestroy
    public void close()
    {
        worker.close();
    }

    /**
     * @param state WAITING, READY, MERGING, MERGED, QUEUED, FAILED, UNKNOWN or CANCELLED
     * @param mergeAt when a ready pull request merges
     */
    public record AutoMergeSummary(String state, Optional<Instant> mergeAt, Optional<String> message) {}
}
