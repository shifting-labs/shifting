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
package io.github.shiftinglabs.shifting.app.memory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.context.ContextBuildRequest;
import io.github.shiftinglabs.shifting.app.context.ContextBuildService;
import io.github.shiftinglabs.shifting.app.context.ContextBuildView;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.utils.ContextText;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.context.ContextLimits;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * Keeps a workspace's memory learning without a click. Each day it learns from the pull requests closed since it last learned, one day a
 * run, while the day's runs stay under the token cap; and, with no model, it reads the user's own decisions on this install's review
 * findings: a finding under one of the user's line threads makes that comment a source of each memory it cited, and findings the user
 * resolved without posting, again and again in one area, become a rule not to raise them there.
 */
@Service
public class MemoryLearning
{
    static final String STATE = "workspace.memoryLearning.";
    static final String CAP = "memory.dailyLearning.tokens";
    static final long DEFAULT_CAP = 1_000_000;
    static final long MAX_CAP = 1_000_000_000;
    static final int MAX_DAYS_PER_CHECK = 7;
    static final int MAX_KEPT = 30;
    static final int DISMISSALS = 3;
    static final int NEAR_LINES = 3;
    /** The origin of a rule made from the user's dismissed findings. */
    public static final String DONT_RAISE = "From your dismissed findings";
    private static final Logger log = LoggerFactory.getLogger(MemoryLearning.class);

    private final WorkspaceStore workspaces;
    private final MemoryService memories;
    private final MemoryHarvestService harvests;
    private final ContextBuildService builds;
    private final AgentReviewStore reviews;
    private final PullRequestService pullRequests;
    private final WorkspaceHostingService hosting;
    private final AgentTaskStore tasks;
    private final AppSettingsStore settings;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Object lock = new Object();

    public MemoryLearning(WorkspaceStore workspaces, MemoryService memories, MemoryHarvestService harvests, ContextBuildService builds, AgentReviewStore reviews,
            PullRequestService pullRequests, WorkspaceHostingService hosting, AgentTaskStore tasks, AppSettingsStore settings, ObjectMapper mapper, Clock clock)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.memories = requireNonNull(memories, "memories is null");
        this.harvests = requireNonNull(harvests, "harvests is null");
        this.builds = requireNonNull(builds, "builds is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public LearningState state(String workspaceId)
    {
        return settings.get(STATE + workspaceId).map(json -> {
            try {
                return mapper.readValue(json, LearningState.class);
            }
            catch (JsonProcessingException failure) {
                log.warn("The daily learning state of workspace {} cannot be read; it starts again from yesterday", workspaceId, failure);
                return LearningState.EMPTY;
            }
        }).orElse(LearningState.EMPTY);
    }

    /** The daily cap in input tokens for every workspace's daily runs together, and what today's runs used. */
    public Daily daily()
    {
        return new Daily(cap(), usedToday());
    }

    public Daily saveCap(long tokens)
    {
        checkArgument(tokens >= 0 && tokens <= MAX_CAP, "The daily cap is 0 to %s input tokens", MAX_CAP);
        settings.put(CAP, Long.toString(tokens));
        return daily();
    }

    private long cap()
    {
        try {
            return settings.get(CAP).map(Long::parseLong).orElse(DEFAULT_CAP);
        }
        catch (NumberFormatException unreadable) {
            return DEFAULT_CAP;
        }
    }

    /** Whether today's runs that memory started on its own used less than the cap; a fold or a new workspace's guides read asks too. */
    public boolean underCap()
    {
        return usedToday() < cap();
    }

    /** Counts a run memory started on its own, a fold or a guides read, against today's cap. */
    public void count(String workspaceId, ContextBuildView view)
    {
        view.build().ifPresent(build -> update(workspaceId, state -> state.counted(new DailyRun(build.taskId(), today(), clock.instant()))));
    }

    /** The input tokens of the runs memory started on its own today, in UTC, read from their tasks; a run under way counts what it used so far. */
    long usedToday()
    {
        LocalDate today = today();
        return workspaces.findAll().stream().flatMap(workspace -> state(workspace.id()).runs().stream())
                .filter(run -> LocalDate.ofInstant(run.startedAt(), ZoneOffset.UTC).equals(today))
                .mapToLong(run -> tasks.find(TaskId.valueOf(run.taskId())).map(AgentTask::metrics).map(AgentMetrics::inputTokens).orElse(0L))
                .sum();
    }

    /**
     * For each workspace whose agents use memory: once a day, learns from the user's decisions on findings; then learns from the pull requests
     * closed on the days since it last learned, one day a run, while today's runs stay under the cap. The first look starts at yesterday.
     */
    @Scheduled(initialDelayString = "PT10M", fixedDelayString = "PT1H", scheduler = "backgroundJobScheduler")
    public void learnDaily()
    {
        LocalDate today = today();
        for (Workspace workspace : workspaces.findAll()) {
            String id = workspace.id();
            MemorySwitches switches = memories.switches(id);
            if (workspace.lastCodeSyncAt().isEmpty() || !(switches.reviews() || switches.development())) {
                continue;
            }
            try {
                if (state(id).decisionsRead().filter(today::equals).isEmpty()) {
                    learnFromDecisions(id);
                    update(id, state -> state.withDecisionsRead(today));
                }
                if (state(id).learnedThrough().isEmpty()) {
                    update(id, state -> state.learned(today.minusDays(1), Optional.empty(), false));
                    continue;
                }
                learnDays(id, today);
            }
            catch (RuntimeException failure) {
                log.debug("Daily learning of workspace {} waits: {}", id, failure.toString());
            }
        }
    }

    private void learnDays(String workspaceId, LocalDate today)
    {
        for (int step = 0; step < MAX_DAYS_PER_CHECK; step++) {
            LocalDate day = state(workspaceId).learnedThrough().orElseThrow().plusDays(1);
            if (!day.isBefore(today) || !underCap()) {
                return;
            }
            ContextBuildView view = builds.get(workspaceId);
            if (!view.canStart()) {
                return;
            }
            MemoryHarvestService.Started started;
            try {
                started = harvests.start(workspaceId, new ContextBuildRequest("daily-" + UUID.randomUUID(), view.buildRequestSequence()), Optional.empty(), Optional.empty(),
                        Optional.of(new MemoryHarvestService.ClosedDays(day, day)));
            }
            catch (IllegalArgumentException refused) {
                // A day with more closed pull requests than one run reads is left for Learn by hand.
                if (!Optional.ofNullable(refused.getMessage()).orElse("").contains("Learn reads at most")) {
                    throw refused;
                }
                update(workspaceId, state -> state.learned(day, Optional.empty(), true));
                continue;
            }
            Optional<DailyRun> run = started.view().build().filter(ignored -> started.started())
                    .map(build -> new DailyRun(build.taskId(), day, clock.instant()));
            update(workspaceId, state -> state.learned(day, run, false));
            if (run.isPresent()) {
                return;
            }
        }
    }

    /**
     * Reads the user's decisions on this install's findings of the last 90 days: one under a line thread of theirs adds the thread's first
     * comment to each memory it cited, and those resolved without posting become "don't raise" rules once there are enough in one area.
     * Only stored pull request activity is read.
     */
    void learnFromDecisions(String workspaceId)
    {
        Optional<String> login = hosting.viewerLogin(workspaceId);
        if (login.isEmpty()) {
            return;
        }
        Instant since = clock.instant().minus(FindingOutcomes.WINDOW);
        Map<Area, List<Dismissal>> dismissed = new LinkedHashMap<>();
        for (AgentReview review : reviews.listReviews(workspaceId)) {
            OptionalInt number = review.number();
            if (review.replay().isPresent() || number.isEmpty() || review.updatedAt().isBefore(since)) {
                continue;
            }
            List<Thread> threads;
            try {
                threads = pullRequests.findWorkspacePullRequestDetail(workspaceId, review.repo(), number.getAsInt()).map(detail -> threads(detail, login.orElseThrow()))
                        .orElse(ImmutableList.of());
            }
            catch (RuntimeException unreadable) {
                continue;
            }
            for (ReviewFinding finding : reviews.listFindings(review.id())) {
                if (finding.createdAt().isBefore(since) || finding.anchor().isEmpty()) {
                    continue;
                }
                Optional<Thread> thread = under(finding.anchor().orElseThrow(), threads);
                if (thread.isPresent()) {
                    finding.memories().forEach(cited -> evidence(workspaceId, cited.id(), number.getAsInt(), login.orElseThrow(), thread.orElseThrow()));
                }
                else if (dismissed(finding)) {
                    area(finding.anchor().orElseThrow().path()).ifPresent(area -> dismissed.computeIfAbsent(new Area(area, FindingOutcomes.group(finding)),
                            ignored -> new ArrayList<>()).add(new Dismissal(review.id(), number.getAsInt(), finding)));
                }
            }
        }
        dismissed.forEach((area, list) -> {
            if (list.size() >= DISMISSALS && list.stream().mapToInt(Dismissal::pull).distinct().count() >= 2) {
                dontRaise(workspaceId, area, list);
            }
        });
    }

    /** The user's comment as one more source of a memory the finding cited; a memory that is the user's, gone or full stays as it is. */
    private void evidence(String workspaceId, String memoryId, int number, String login, Thread thread)
    {
        Optional<Memory> memory = memories.list(workspaceId).stream().filter(found -> found.id().equals(memoryId)).findFirst();
        if (memory.isEmpty() || memory.orElseThrow().origin().user() || memory.orElseThrow().sources().size() >= Memory.MAX_SOURCES
                || memory.orElseThrow().sources().stream().anyMatch(source -> source.key().equals(thread.url()))) {
            return;
        }
        MemorySource source = MemorySource.pullRequest(thread.url(), ContextText.excerpt(thread.body(), MemorySource.MAX_QUOTE_BYTES), thread.at(),
                new MemorySource.PullRequestPart(number, MemorySource.Part.REVIEW_COMMENT, thread.commentId(), login, false, thread.merged(), thread.resolved(),
                        thread.outdated()));
        memories.addSources(workspaceId, memoryId, ImmutableList.of(source));
    }

    /**
     * One rule per area and kind, made once: later dismissals add to it while it lasts, and a rule the user deleted is not made again.
     * Each dismissal is a source quoting the finding's title.
     */
    private void dontRaise(String workspaceId, Area area, List<Dismissal> dismissals)
    {
        String key = area.path() + "|" + area.group();
        List<MemorySource> sources = dismissals.stream().sorted(Comparator.comparing(dismissal -> dismissal.finding().updatedAt()))
                .map(dismissal -> MemorySource.user(ContextText.excerpt("Resolved without posting: " + dismissal.finding().title(), MemorySource.MAX_QUOTE_BYTES),
                        dismissal.finding().updatedAt(), new MemorySource.UserPart(MemorySource.Where.RESOLVE, dismissal.reviewId(), dismissal.finding().id())))
                .collect(toImmutableList());
        Optional<Memory> existing = memories.list(workspaceId).stream()
                .filter(memory -> !memory.origin().user() && memory.origin().description().equals(DONT_RAISE) && memory.scope().equals(ImmutableList.of(area.path()))
                        && memory.title().equals(title(area)))
                .findFirst();
        if (existing.isPresent()) {
            List<MemorySource> added = sources.stream().filter(source -> existing.orElseThrow().sources().stream().noneMatch(kept -> kept.key().equals(source.key())))
                    .collect(toImmutableList());
            if (!added.isEmpty() && existing.orElseThrow().sources().size() < Memory.MAX_SOURCES) {
                memories.addSources(workspaceId, existing.orElseThrow().id(), added);
            }
            return;
        }
        if (state(workspaceId).dontRaise().contains(key)) {
            return;
        }
        try {
            memories.create(workspaceId, Memory.Kind.RULE, title(area), text(area, dismissals), ImmutableList.of(area.path()),
                    sources.subList(Math.max(0, sources.size() - Memory.MAX_SOURCES), sources.size()), new Memory.Origin(false, DONT_RAISE, Optional.empty()));
            update(workspaceId, state -> state.withDontRaise(key));
        }
        catch (RuntimeException full) {
            log.info("A don't-raise rule for {} in workspace {} was not saved: {}", area.path(), workspaceId, full.getMessage());
        }
    }

    static String title(Area area)
    {
        return Memory.titleFrom("Don't raise " + label(area.group()) + " in " + area.path());
    }

    /** What the user did, with as many of the dismissed titles as one paragraph holds, newest first. */
    static String text(Area area, List<Dismissal> dismissals)
    {
        long pulls = dismissals.stream().mapToInt(Dismissal::pull).distinct().count();
        String head = "The user resolved " + dismissals.size() + " " + label(area.group()) + " in " + area.path() + " without posting them, across " + pulls
                + " pull requests, such as: ";
        String tail = ". Raise one here only when it changes what the code does or the user asks for it.";
        StringBuilder titles = new StringBuilder();
        for (Dismissal dismissal : dismissals.reversed()) {
            String title = (titles.isEmpty() ? "" : "; ") + Memory.titleFrom(dismissal.finding().title());
            if (ContextLimits.bytes(head + titles + title + tail) > Memory.MAX_TEXT_BYTES) {
                break;
            }
            titles.append(title);
        }
        return titles.isEmpty() ? ContextText.excerpt(head.replace(", such as: ", "") + tail, Memory.MAX_TEXT_BYTES) : head + titles + tail;
    }

    private static String label(String group)
    {
        return ReviewFinding.SEVERITIES.contains(group) ? group + " findings" : group + "s";
    }

    /** Resolved by the user without posting it or having a task fix it. */
    static boolean dismissed(ReviewFinding finding)
    {
        return finding.state() == ReviewFinding.State.RESOLVED && finding.stateReason().filter(ReviewFinding.POSTED::equals).isEmpty()
                && finding.resolvedByTaskId().isEmpty();
    }

    /** The first two folders of a path, such as {@code plugin/storage/}; a file in the root or one folder has none. */
    static Optional<String> area(String path)
    {
        String[] parts = path.split("/");
        return parts.length > 2 ? Optional.of(parts[0] + "/" + parts[1] + "/") : Optional.empty();
    }

    /** The line threads the user opened on the pull request, from its stored activity. */
    static List<Thread> threads(PullRequestDetail detail, String login)
    {
        boolean merged = "merged".equalsIgnoreCase(detail.state());
        return detail.recentActivity().stream()
                .filter(item -> "review_thread".equals(item.eventType()) && item.payload() != null && item.payload().path() != null
                        && !item.payload().comments().isEmpty())
                .flatMap(item -> {
                    PrTimelineComment first = item.payload().comments().getFirst();
                    Integer line = item.payload().outdated() || item.payload().line() == null ? item.payload().originalLine() : item.payload().line();
                    boolean usable = login.equalsIgnoreCase(first.actor()) && line != null && first.remoteId() != null && first.timestamp() != null
                            && first.htmlUrl() != null && first.htmlUrl().startsWith("https://") && first.body() != null && !first.body().isBlank();
                    return usable ? Stream.of(new Thread(item.payload().path(), line, first.htmlUrl(), first.body(), first.timestamp(), first.remoteId().toString(),
                            merged, item.payload().resolved(), item.payload().outdated())) : Stream.empty();
                })
                .collect(toImmutableList());
    }

    /** The user's thread on the finding's file whose line falls within {@value #NEAR_LINES} lines of the finding's. */
    static Optional<Thread> under(ReviewAnchor anchor, List<Thread> threads)
    {
        return threads.stream().filter(thread -> thread.path().equals(anchor.path()) && thread.line() >= anchor.startLine() - NEAR_LINES
                && thread.line() <= anchor.endLine() + NEAR_LINES).findFirst();
    }

    private LocalDate today()
    {
        return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private void update(String workspaceId, UnaryOperator<LearningState> change)
    {
        synchronized (lock) {
            try {
                settings.put(STATE + workspaceId, mapper.writeValueAsString(change.apply(state(workspaceId))));
            }
            catch (JsonProcessingException failure) {
                throw new IllegalStateException("The daily learning state cannot be saved", failure);
            }
        }
    }

    /** The cap on the input tokens of the runs memory starts on its own in one day, and what today's used. */
    public record Daily(long cap, long usedToday) {}

    /** A user's line thread as a source: its first comment, where it sits, and how it ended. */
    record Thread(String path, int line, String url, String body, Instant at, String commentId, boolean merged, boolean resolved, boolean outdated) {}

    record Area(String path, String group) {}

    record Dismissal(String reviewId, int pull, ReviewFinding finding) {}

    /** A run memory started on its own, by its task, so the day's input tokens can be read from it. */
    public record DailyRun(String taskId, LocalDate day, Instant startedAt)
    {
        public DailyRun
        {
            requireNonNull(taskId, "taskId is null");
            requireNonNull(day, "day is null");
            requireNonNull(startedAt, "startedAt is null");
        }
    }

    /**
     * What a workspace's daily learning has done.
     *
     * @param learnedThrough the last day whose closed pull requests were learned from, or skipped
     * @param skipped the days with more closed pull requests than one run reads, newest last
     * @param decisionsRead the day the user's decisions on findings were last read
     * @param dontRaise the area and kind of each "don't raise" rule made, so one the user deleted is not made again
     */
    public record LearningState(Optional<LocalDate> learnedThrough, List<LocalDate> skipped, Optional<LocalDate> decisionsRead, List<DailyRun> runs, List<String> dontRaise)
    {
        static final LearningState EMPTY = new LearningState(Optional.empty(), ImmutableList.of(), Optional.empty(), ImmutableList.of(), ImmutableList.of());

        public LearningState
        {
            requireNonNull(learnedThrough, "learnedThrough is null");
            skipped = ImmutableList.copyOf(skipped);
            requireNonNull(decisionsRead, "decisionsRead is null");
            runs = ImmutableList.copyOf(runs);
            dontRaise = ImmutableList.copyOf(dontRaise);
        }

        LearningState learned(LocalDate day, Optional<DailyRun> run, boolean skip)
        {
            return new LearningState(Optional.of(day), skip ? last(Stream.concat(skipped.stream(), Stream.of(day))) : skipped, decisionsRead,
                    last(Stream.concat(runs.stream(), run.stream())), dontRaise);
        }

        LearningState counted(DailyRun run)
        {
            return new LearningState(learnedThrough, skipped, decisionsRead, last(Stream.concat(runs.stream(), Stream.of(run))), dontRaise);
        }

        LearningState withDecisionsRead(LocalDate day)
        {
            return new LearningState(learnedThrough, skipped, Optional.of(day), runs, dontRaise);
        }

        LearningState withDontRaise(String key)
        {
            return new LearningState(learnedThrough, skipped, decisionsRead, runs, ImmutableList.<String>builder().addAll(dontRaise).add(key).build());
        }

        private static <T> List<T> last(Stream<T> items)
        {
            List<T> all = items.collect(toImmutableList());
            return all.subList(Math.max(0, all.size() - MAX_KEPT), all.size());
        }
    }
}
