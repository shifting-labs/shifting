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
package io.github.shiftinglabs.shifting.app.assistant;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Lists;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.QuestionToolInput;
import io.github.shiftinglabs.shifting.app.activity.AreaGrowth;
import io.github.shiftinglabs.shifting.app.activity.AreaProfile;
import io.github.shiftinglabs.shifting.app.activity.AreaProfiles;
import io.github.shiftinglabs.shifting.app.activity.Gains;
import io.github.shiftinglabs.shifting.app.activity.Growth;
import io.github.shiftinglabs.shifting.app.agenda.AgendaPages;
import io.github.shiftinglabs.shifting.app.agenda.AgendaReader;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs.Kind;
import io.github.shiftinglabs.shifting.app.agenda.AgendaService;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot;
import io.github.shiftinglabs.shifting.app.agenda.AgendaView;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.agent.RunningTaskReader;
import io.github.shiftinglabs.shifting.app.agent.TaskActivity;
import io.github.shiftinglabs.shifting.app.agent.TaskActivityReader;
import io.github.shiftinglabs.shifting.app.agent.TaskMessage;
import io.github.shiftinglabs.shifting.app.composer.ComposerItems;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.AppNoticeService;
import io.github.shiftinglabs.shifting.app.notices.ResultDigest;
import io.github.shiftinglabs.shifting.app.notices.ResultDigestService;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.AgendaStore;
import io.github.shiftinglabs.shifting.core.store.EventReadStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.QUESTION_TOOL;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.clip;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * Reads what the assistant's {@code assistant_context} answers, fresh on every call: the agenda's pages over the stores as they are
 * now, the tasks at work, the cards a message lists as visible, the page it was sent from, any item named by its ref or found by its
 * title, number or key, what a task said last, what was said on a pull request, and what a new task can start with. Like the agenda's
 * reader, it reads only what Shifting stores: no hosting, Jira, calendar or provider request is waited for here.
 */
@Component
class AssistantReader
{
    private static final int TITLE = 80;
    private static final int LINE = 160;
    private static final int DETAIL = 400;
    private static final Set<Kind> LOOKUP_REFS = ImmutableSet.of(Kind.PR, Kind.TASK, Kind.REVIEW, Kind.WORK);
    private static final Set<Kind> RESULT_REFS = ImmutableSet.of(Kind.TASK, Kind.REVIEW);
    private static final int RECENT_AREAS = 3;
    private static final Duration GAINS_WINDOW = Duration.ofDays(7);
    private static final int GROWTH_AREAS = 10;
    private static final Duration ACTIVITY_WINDOW = Duration.ofDays(90);

    private final AgendaReader agenda;
    private final AgendaStore agendas;
    private final AgendaService agendaService;
    private final RunningTaskReader running;
    private final AppNoticeService notices;
    private final AgentApprovalStore approvals;
    private final AgentTaskStore tasks;
    private final TaskActivityReader activities;
    private final AgentReviewStore reviews;
    private final ResultDigestService digests;
    private final AssistantDiscussion discussions;
    private final PullRequestStore pullRequests;
    private final WorkItemStore workItems;
    private final WorkspaceStore workspaces;
    private final AssistantRows rows;
    private final CredentialService credentials;
    private final ModelSettingsService models;
    private final AppSettingsService settings;
    private final AreaProfiles areas;
    private final Gains gains;
    private final Growth growth;
    private final ActivityStore ledger;
    private final EventReadStore reads;
    private final Clock clock;

    AssistantReader(
            AgendaReader agenda,
            AgendaStore agendas,
            AgendaService agendaService,
            RunningTaskReader running,
            AppNoticeService notices,
            AgentApprovalStore approvals,
            AgentTaskStore tasks,
            TaskActivityReader activities,
            AgentReviewStore reviews,
            ResultDigestService digests,
            AssistantDiscussion discussions,
            PullRequestStore pullRequests,
            WorkItemStore workItems,
            WorkspaceStore workspaces,
            AssistantRows rows,
            CredentialService credentials,
            ModelSettingsService models,
            AppSettingsService settings,
            AreaProfiles areas,
            Gains gains,
            Growth growth,
            ActivityStore ledger,
            EventReadStore reads,
            Clock clock)
    {
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.agendas = requireNonNull(agendas, "agendas is null");
        this.agendaService = requireNonNull(agendaService, "agendaService is null");
        this.running = requireNonNull(running, "running is null");
        this.notices = requireNonNull(notices, "notices is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.activities = requireNonNull(activities, "activities is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.digests = requireNonNull(digests, "digests is null");
        this.discussions = requireNonNull(discussions, "discussions is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.rows = requireNonNull(rows, "rows is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.models = requireNonNull(models, "models is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.areas = requireNonNull(areas, "areas is null");
        this.gains = requireNonNull(gains, "gains is null");
        this.growth = requireNonNull(growth, "growth is null");
        this.ledger = requireNonNull(ledger, "ledger is null");
        this.reads = requireNonNull(reads, "reads is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * One kind's page and the refs it names.
     *
     * @param refs each ref with where it opens; empty for a repository
     */
    record Page(Object body, Map<String, Optional<AgendaTarget>> refs)
    {
        Page
        {
            requireNonNull(body, "body is null");
            refs = ImmutableMap.copyOf(refs);
        }
    }

    /** The day's pages as the stores stand now: new since the previous day's first look, and the calendar today's list read. */
    AgendaSnapshot agenda(LocalDate today)
    {
        List<AgendaDay> recent = agendas.recent(AgendaService.EARLIER_DAYS + 1);
        List<AgendaDay> earlier = recent.stream().filter(day -> day.day().isBefore(today)).collect(toImmutableList());
        Instant since = earlier.stream().map(AgendaDay::generatedAt).findFirst().orElse(clock.instant().minus(AgendaService.FIRST_LOOK));
        // Reading the calendar again would ask Google; the busy times today's list read are enough to talk about the day.
        AgendaCalendar calendar = recent.stream().filter(day -> day.day().equals(today)).findFirst().flatMap(AgendaDay::calendar).orElse(AgendaCalendar.of("off"));
        return agenda.read(today, since, earlier, calendar);
    }

    /** Today's picks as the Assistant shows them: each with its reason, why line and whether it is done or set aside. */
    Page today()
    {
        AgendaView view = agendaService.today(Optional.empty());
        Map<String, Optional<AgendaTarget>> refs = new LinkedHashMap<>();
        view.items().forEach(item -> refs.put(item.ref(), Optional.of(item.target())));
        List<Planned> items = view.items().stream().map(item -> new Planned(item.ref(), item.reason(), item.title(), item.why(), item.status()))
                .collect(toImmutableList());
        return new Page(new Today("today", items), refs);
    }

    /** Tasks at work, waiting on the user, or recently settled, as the sidebar lists them. */
    Page running()
    {
        Map<String, String> agents = models.get().providers().stream().collect(toImmutableMap(ModelSettingsService.Provider::id, ModelSettingsService.Provider::label));
        ImmutableList.Builder<Running> entries = ImmutableList.builder();
        Map<String, Optional<AgendaTarget>> refs = new LinkedHashMap<>();
        for (RunningTask task : running.current()) {
            // A cherry-pick or CI repair opens from its pull request, not from a page of its own.
            Optional<AgendaTarget> target = switch (task.kind()) {
                case TASK -> Optional.of(AgendaTarget.of(AgendaTarget.Kind.TASK, task.workspaceId(), task.id()));
                case REVIEW -> Optional.of(AgendaTarget.of(AgendaTarget.Kind.REVIEW, task.workspaceId(), task.targetId()));
                case CHERRY_PICK, CI_FIX -> Optional.empty();
            };
            Optional<String> ref = target.map(AssistantReader::ref);
            ref.ifPresent(value -> refs.put(value, target));
            String agent = tasks.find(TaskId.valueOf(task.id())).map(found -> found.laneId().value()).map(lane -> agents.getOrDefault(lane, lane)).orElse("");
            entries.add(new Running(ref, clip(task.title(), TITLE), task.repository(), agent, lower(task.status()), task.startedAt()));
        }
        return new Page(new Entries("running", entries.build()), refs);
    }

    /**
     * The cards a message lists as visible that still wait: approvals with what may answer them, the questions turns left, and review results
     * with their open findings.
     */
    Page waiting(List<String> visible)
    {
        Map<String, AppNotice> shown = notices.current().stream().filter(notice -> visible.contains(notice.id())).collect(toImmutableMap(AppNotice::id, notice -> notice));
        Map<String, ProviderApprovalRequest> pending = approvals.listPending().stream().map(AgentApproval::request)
                .collect(toImmutableMap(request -> "approval:" + request.id(), ApprovalRequest::providerRequest));
        ImmutableList.Builder<Object> entries = ImmutableList.builder();
        Map<String, Optional<AgendaTarget>> refs = new LinkedHashMap<>();
        for (String ref : visible.stream().distinct().toList()) {
            AppNotice notice = shown.get(ref);
            if (notice == null) {
                // Answered or gone since the message was sent.
                continue;
            }
            if (!(pending.containsKey(ref) || ref.startsWith("question:"))) {
                // A review's result waits on what the user decides about its open findings; any other card has nothing to answer.
                Optional<String> review = notice.reviewId();
                List<Finding> findings = review.map(this::findings).orElse(ImmutableList.of());
                if (!findings.isEmpty()) {
                    String reviewRef = AgendaRefs.review(review.orElseThrow());
                    refs.put(reviewRef, Optional.of(AgendaTarget.of(AgendaTarget.Kind.REVIEW, notice.workspaceId(), review.orElseThrow())));
                    entries.add(new ReviewResult(ref, reviewRef, clip(notice.pullRequestTitle().orElse(notice.title()), TITLE), findings));
                }
                continue;
            }
            AgendaTarget target = notice.reviewId().map(review -> AgendaTarget.of(AgendaTarget.Kind.REVIEW, notice.workspaceId(), review))
                    .orElseGet(() -> AgendaTarget.of(AgendaTarget.Kind.TASK, notice.workspaceId(), notice.taskId()));
            String task = ref(target);
            refs.put(task, Optional.of(target));
            entries.add(pending.containsKey(ref) ? approval(ref, task, pending.get(ref)) : new Asked(ref, task, clip(notice.message(), LINE)));
        }
        return new Page(new Entries("waiting", entries.build()), refs);
    }

    /**
     * A line for each card a message lists as visible that still shows: a task's notice with its title and what it says, and a Home card about
     * an item with what the item's newest activity asks, each clipped.
     */
    List<String> cards(List<String> visible)
    {
        return Stream.concat(notices.current().stream().filter(notice -> visible.contains(notice.id()))
                        .map(notice -> notice.id() + ": " + clip(notice.title(), TITLE) + " · " + clip(notice.message(), TITLE)),
                visible.stream().flatMap(key -> card(key).map(said -> key + ": " + said).stream()))
                .collect(toImmutableList());
    }

    /** What a Home card about an item says it needs, as the card shows it from the item's newest activity; empty for any other card. */
    Optional<String> card(String key)
    {
        return subject(key).flatMap(subject -> Optional.ofNullable(reads.find(ImmutableList.of(subject)).get(subject)))
                .map(read -> clip(read.happening(), LINE) + " " + clip(read.why(), LINE));
    }

    /** The item a Home card is about: "pick:" on Today and the phone, "wait:" in the Mac's queue. */
    static Optional<String> subject(String key)
    {
        return Stream.of("pick:", "wait:").filter(key::startsWith).findFirst().map(prefix -> key.substring(prefix.length()));
    }

    /** Facts about the page a message was sent from. */
    Page screen(Optional<String> onScreen)
    {
        return onScreen.flatMap(ref -> facts("screen", ref)).orElseGet(() -> nothing("screen"));
    }

    /** Facts about one item the user names, wherever it is: a pull request, a task or review, or a work item. */
    Page lookup(String ref)
    {
        checkArgument(LOOKUP_REFS.contains(AgendaRefs.kind(ref)), "lookup reads pr, task, review and work refs");
        return facts("lookup", ref).orElseGet(() -> nothing("lookup"));
    }

    /** What was said on a pull request, newest first, from the copy Shifting stored; a stale copy says so and is read again in the background. */
    Page discussion(String ref, int page)
    {
        return discussions.read(ref, page);
    }

    /** Canonical execution task for a task or private-review reference, without exposing a second action target. */
    Optional<String> taskRef(String ref)
    {
        return named(ref).map(named -> "task:" + named.task().id());
    }

    /** What a task or review said last, by its agent or by the user, and how its latest turn ended. */
    Page result(String ref)
    {
        checkArgument(RESULT_REFS.contains(AgendaRefs.kind(ref)), "result reads task and review refs");
        return named(ref).map(named -> {
            TaskActivity activity = activities.read(ImmutableList.of(named.task())).get(named.task().id());
            Optional<AgentTurn> latest = activity.latestTurn();
            Optional<Said> said = activity.lastMessage()
                    .map(message -> new Said(message.author() == TaskMessage.Author.AGENT ? "agent" : "user", clip(message.text(), DETAIL), message.at()));
            Result entry = new Result(named.ref(), clip(named.task().title(), TITLE), lower(named.task().state()), latest.map(turn -> lower(turn.state())),
                    latest.flatMap(AgentTurn::terminalReason).map(reason -> clip(reason, LINE)), said);
            return new Page(new Entries("result", ImmutableList.of(entry)), ImmutableMap.of(named.ref(), named.target()));
        }).orElseGet(() -> nothing("result"));
    }

    /** Each item the user's message picked from a composer list that still resolves, with where it opens. */
    Map<String, AgendaTarget> picked(String text)
    {
        return rows.rows(ComposerItems.picked(text)).entrySet().stream().collect(toImmutableMap(Map.Entry::getKey, entry -> entry.getValue().target()));
    }

    /** One page of the stored items whose title, number or key matches the query, exact numbers and keys first, then the newest. */
    Page search(String query, int page)
    {
        checkArgument(query.strip().length() >= 2, "search needs a query of at least 2 characters");
        List<AssistantRows.Found> found = rows.search(query);
        int from = Math.min(found.size(), page * AgendaPages.PAGE);
        int to = Math.min(found.size(), from + AgendaPages.PAGE);
        Map<String, Optional<AgendaTarget>> refs = new LinkedHashMap<>();
        ImmutableList.Builder<Match> entries = ImmutableList.builder();
        for (AssistantRows.Found item : found.subList(from, to)) {
            refs.put(item.ref(), Optional.of(item.target()));
            entries.add(new Match(item.ref(), clip(item.title(), TITLE), item.state(), item.at()));
        }
        return new Page(new Searched("search", query.strip(), page, entries.build(), to < found.size() ? Optional.of(page + 1) : Optional.empty()), refs);
    }

    /** Where a new task can start: each watched repository with its Development default, the agents ready now, and the saved automation. */
    Page startOptions()
    {
        ImmutableList.Builder<Repository> repositories = ImmutableList.builder();
        Map<String, Optional<AgendaTarget>> refs = new LinkedHashMap<>();
        for (Workspace workspace : workspaces.findAll()) {
            String ref = "ws:" + workspace.id();
            AgentModelSetting development = models.agentModel(AgentModelType.DEVELOPMENT, Optional.of(workspace.id()));
            repositories.add(new Repository(ref, workspace.monitoredRepository().fullName(), development.configId(), development.modelLabel()));
            refs.put(ref, Optional.empty());
        }
        List<Agent> agents = models.get().providers().stream().filter(provider -> provider.readiness() == AgentProviderStatus.Readiness.READY)
                .map(provider -> new Agent(provider.id(), provider.label())).collect(toImmutableList());
        return new Page(new StartOptions("start_options", repositories.build(), agents, settings.developmentAutomation().level()), refs);
    }

    private Optional<Page> facts(String kind, String ref)
    {
        return switch (AgendaRefs.kind(ref)) {
            case PR -> pullRequest(kind, ref);
            case TASK, REVIEW -> named(ref).map(named -> task(kind, named));
            case WORK -> workItems.find(AgendaRefs.id(ref)).map(item -> work(kind, item));
            default -> Optional.empty();
        };
    }

    /** The task a task or review ref names, with the ref in its usual form and where it opens. */
    private Optional<Named> named(String ref)
    {
        return switch (AgendaRefs.kind(ref)) {
            case TASK -> AssistantRows.taskId(AgendaRefs.id(ref)).flatMap(tasks::find).map(task -> new Named(AgendaRefs.task(task.id().toString()), task,
                    task.workspaceId().map(workspace -> AgendaTarget.of(AgendaTarget.Kind.TASK, workspace, task.id().toString()))));
            case REVIEW -> reviews.findReview(AgendaRefs.id(ref)).flatMap(review -> AssistantRows.taskId(review.taskId()).flatMap(tasks::find)
                    .map(task -> new Named(AgendaRefs.review(review.id()), task, Optional.of(AgendaTarget.of(AgendaTarget.Kind.REVIEW, review.workspaceId(), review.id())))));
            default -> Optional.empty();
        };
    }

    private Optional<Page> pullRequest(String kind, String ref)
    {
        return AgendaRefs.numbered(ref).flatMap(number -> pullRequests.findIdByRepoAndNumber(number.repo(), number.number())).flatMap(pullRequests::findById).map(pr -> {
            String canonical = AgendaRefs.pull(pr.repo(), pr.number());
            Optional<String> workspace = pullRequests.findHostingIdentity(pr.id())
                    .flatMap(identity -> workspaces.findByHostingRepositoryId(identity.repositoryId())).map(Workspace::id);
            Optional<String> merge = merge(pr);
            // The host works mergeability out lazily; one it has not worked out yet is read again for a later look, and says unknown now.
            if (merge.filter("unknown"::equals).isPresent()) {
                discussions.refresh(pr);
            }
            PullRequestFacts facts = new PullRequestFacts(canonical, clip(pr.title(), TITLE), pr.author(), pr.mine(credentials.cachedLogin()),
                    AssistantRows.state(pr), Optional.ofNullable(pr.ciStatus()).map(AssistantReader::lower),
                    Optional.ofNullable(pr.reviewDecision()).map(decision -> decision.toLowerCase(Locale.ROOT)), merge, pr.requestedReviewers(),
                    Optional.ofNullable(pr.activityAt()).or(() -> Optional.ofNullable(pr.updatedAt())));
            return new Page(new Entries(kind, ImmutableList.of(facts)), ImmutableMap.of(canonical, Optional.of(AgendaTarget.pull(pr.id(), pr.repo(), pr.number(), workspace))));
        });
    }

    /**
     * Whether an open pull request can merge now, as its stored row last read it: conflicts, or the host's own state such as behind, blocked or
     * clean; unknown while the host has not worked it out, which never reads as clean.
     */
    private static Optional<String> merge(PullRequest pr)
    {
        if (!"open".equals(pr.state())) {
            return Optional.empty();
        }
        String state = Optional.ofNullable(pr.mergeableState()).map(value -> value.toLowerCase(Locale.ROOT)).orElse("unknown");
        if (Boolean.FALSE.equals(pr.mergeable()) || state.equals("dirty")) {
            return Optional.of("conflicts");
        }
        return Optional.of(pr.mergeable() == null ? "unknown" : state);
    }

    private Page task(String kind, Named named)
    {
        String id = named.task().id().toString();
        Optional<String> waitingFor = notices.current().stream().filter(notice -> notice.taskId().equals(id)).findFirst().flatMap(AgendaReader::waitingFor);
        List<Finding> findings = AgendaRefs.kind(named.ref()) == Kind.REVIEW ? findings(AgendaRefs.id(named.ref())) : ImmutableList.of();
        TaskFacts facts = new TaskFacts(named.ref(), clip(named.task().title(), TITLE), lower(named.task().state()), waitingFor, findings);
        return new Page(new Entries(kind, ImmutableList.of(facts)), ImmutableMap.of(named.ref(), named.target()));
    }

    /** A review's open findings as its result card lists them, by label; none before it has an accepted result. */
    private List<Finding> findings(String reviewId)
    {
        return digests.review(reviewId).flatMap(ResultDigest::review).stream().flatMap(review -> review.findings().stream())
                .filter(finding -> !finding.outdated())
                .map(finding -> new Finding(finding.label(), finding.severity(), clip(finding.title(), TITLE),
                        finding.path().map(path -> path + finding.line().map(line -> ":" + line).orElse("")).orElse("whole change")))
                .collect(toImmutableList());
    }

    private static Page work(String kind, WorkItem item)
    {
        String ref = AgendaRefs.work(item.id());
        WorkFacts facts = new WorkFacts(ref, clip(item.title(), TITLE), lower(item.state()), lower(item.priority()), !item.blockedBy().isEmpty());
        return new Page(new Entries(kind, ImmutableList.of(facts)), ImmutableMap.of(ref, Optional.of(AgendaTarget.of(AgendaTarget.Kind.WORK, item.workspaceId(), item.id()))));
    }

    private static Page nothing(String kind)
    {
        return new Page(new Entries(kind, ImmutableList.of()), ImmutableMap.of());
    }

    private Approval approval(String ref, String task, ProviderApprovalRequest request)
    {
        boolean question = request.requestedPermissions().contains(QUESTION_TOOL);
        // What the user may answer in words: Allow once or Deny on a shell command that stays in the sandbox, or a question's choice.
        boolean byWords = question || request.kind() == ProviderApprovalRequest.Kind.COMMAND && request.sandboxed();
        return new Approval(ref, task, question ? "question" : lower(request.kind()), clip(request.title(), TITLE),
                question ? Optional.empty() : Optional.of(clip(request.detail(), DETAIL)), question ? questions(request.detail()) : ImmutableList.of(),
                request.sandboxed(), request.availableDecisions().stream().map(AssistantReader::lower).collect(toImmutableList()), byWords);
    }

    /** The questions and option labels the card's input holds; none when that input was cut short or has another shape. */
    private static List<Question> questions(String detail)
    {
        return QuestionToolInput.parse(detail).questions().stream()
                .map(question -> new Question(clip(question.question(), DETAIL), question.options().stream().map(option -> clip(option.label(), TITLE)).collect(toImmutableList()),
                        question.multiSelect()))
                .collect(toImmutableList());
    }

    private static String ref(AgendaTarget target)
    {
        String id = target.id().orElseThrow();
        return target.kind() == AgendaTarget.Kind.REVIEW ? AgendaRefs.review(id) : AgendaRefs.task(id);
    }

    private static String lower(Enum<?> value)
    {
        return value.name().toLowerCase(Locale.ROOT);
    }

    record Entries(String kind, List<?> entries) {}

    /**
     * The parts of repositories the user worked in over the last 14 days, the largest share first, with the day's summary when it was
     * written; an empty area is the repository as a whole.
     */
    Page areas()
    {
        AreaProfile profile = areas.current();
        List<AreaEntry> entries = profile.areas().stream()
                .map(area -> new AreaEntry(area.folder().orElse(""), area.name(), area.repository(), (int) Math.round(area.share() * 100), lower(area.trend()),
                        area.counts().entrySet().stream().collect(toImmutableMap(entry -> lower(entry.getKey()), Map.Entry::getValue)), area.titles()))
                .collect(toImmutableList());
        return new Page(new Areas("areas", profile.summary(), entries), ImmutableMap.of());
    }

    record Areas(String kind, Optional<String> summary, List<AreaEntry> entries) {}

    /** What the user's finished work gave over the last seven days, the newest first, each sized by the effort behind it. */
    Page gains()
    {
        List<GainEntry> entries = gains.recent(GAINS_WINDOW).stream()
                .map(gain -> new GainEntry(lower(gain.kind()), gain.subject(), gain.title(), gain.effort(), gain.facts(), gain.at()))
                .collect(toImmutableList());
        return new Page(new Entries("gains", entries), ImmutableMap.of());
    }

    record GainEntry(String kind, String item, String title, int effort, Optional<Gain.Facts> facts, Instant at) {}

    /** Each area's long history, the most mastered first: its level, its mastery, when it began and last grew, and its dated milestones. */
    Page growth()
    {
        List<GrowthEntry> entries = growth.areas().stream().limit(GROWTH_AREAS)
                .map(area -> new GrowthEntry(area.area(), lower(area.level()), area.mastery(), area.first(), area.last(), area.milestones()))
                .collect(toImmutableList());
        return new Page(new Entries("growth", entries), ImmutableMap.of());
    }

    record GrowthEntry(String area, String level, int mastery, Instant first, Instant last, List<AreaGrowth.Milestone> milestones) {}

    /**
     * What the user did over the last 90 days, the newest first, a page at a time: each action with its item, title, repository and main
     * area. A non-empty {@code ref} narrows it to one area key, such as owner/repo:plugin/storage, or to a repository.
     */
    Page activity(String ref, int page)
    {
        List<Activity> window = ledger.since(clock.instant().minus(ACTIVITY_WINDOW));
        Map<String, String> placed = areas.mainAreas(window);
        List<Activity> matching = Lists.reverse(window).stream()
                .filter(activity -> ref.isEmpty() || activity.repository().filter(ref::equals).isPresent() || ref.equals(placed.get(activity.subject())))
                .collect(toImmutableList());
        int from = Math.min(matching.size(), page * AgendaPages.PAGE);
        int to = Math.min(matching.size(), from + AgendaPages.PAGE);
        List<ActivityEntry> entries = matching.subList(from, to).stream()
                .map(activity -> new ActivityEntry(lower(activity.verb()), activity.subject(), activity.title(), activity.repository(),
                        Optional.ofNullable(placed.get(activity.subject())), activity.at()))
                .collect(toImmutableList());
        return new Page(new Activities("activity", ref, page, entries, to < matching.size() ? Optional.of(page + 1) : Optional.empty()), ImmutableMap.of());
    }

    record Activities(String kind, String ref, int page, List<ActivityEntry> entries, Optional<Integer> nextPage) {}

    record ActivityEntry(String action, String item, String title, Optional<String> repository, Optional<String> area, Instant at) {}

    /** A line on the user's recent work for every message, so a conversation starts knowing it: the day's summary and the largest areas. */
    Optional<String> recentWork()
    {
        AreaProfile profile = areas.current();
        if (profile.areas().isEmpty()) {
            return Optional.empty();
        }
        String largest = profile.areas().stream().limit(RECENT_AREAS)
                .map(area -> "%s %d%% %s".formatted(area.name().orElse(area.key()), Math.round(area.share() * 100), lower(area.trend())))
                .collect(joining("; "));
        return Optional.of(profile.summary().map(summary -> summary + " ").orElse("") + "Largest areas: " + largest + ".");
    }

    record AreaEntry(String area, Optional<String> name, String repository, int percent, String trend, Map<String, Integer> counts, List<String> titles) {}

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Running(Optional<String> ref, String title, String repo, String agent, String phase, Instant since) {}

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Approval(String ref, String task, String kind, String title, Optional<String> detail, List<Question> questions, boolean sandboxed, List<String> decisions,
            boolean byWords) {}

    record Question(String question, List<String> options, boolean multiSelect) {}

    record Asked(String ref, String task, String question) {}

    /** A review result card: the review it reports, by its ref, and the open findings the user can post, send to fix, or dismiss. */
    record ReviewResult(String ref, String review, String title, List<Finding> findings) {}

    /**
     * One open finding, as its card shows it.
     *
     * @param where the file and line it is about, or the whole change
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Finding(String label, Optional<String> severity, String title, String where) {}

    private record Named(String ref, AgentTask task, Optional<AgendaTarget> target) {}

    /**
     * @param mine whether the signed-in user opened it, as the pull request list decides
     * @param merge whether an open pull request can merge now: conflicts, the host's state such as behind, blocked or clean, or unknown
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record PullRequestFacts(String ref, String title, String author, boolean mine, String state, Optional<String> ci, Optional<String> review, Optional<String> merge,
            List<String> pendingReviewers, Optional<Instant> lastActivity) {}

    /**
     * @param findings a review's open findings, which its result card lists
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record TaskFacts(String ref, String title, String state, Optional<String> waitingFor, List<Finding> findings) {}

    record WorkFacts(String ref, String title, String state, String priority, boolean blocked) {}

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Result(String ref, String title, String state, Optional<String> turn, Optional<String> reason, Optional<Said> said) {}

    /** The newest message in the conversation, by the task's own agent or by the user, clipped. */
    record Said(String by, String text, Instant at) {}

    record Searched(String kind, String query, int page, List<Match> entries, Optional<Integer> nextPage) {}

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Match(String ref, String title, Optional<String> state, Optional<Instant> at) {}

    /**
     * Today's picks as the assistant reads them.
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Today(String kind, List<Planned> items) {}

    /**
     * One of today's picks.
     *
     * @param reason asked, unfinished, focus or explore
     * @param status open, done, tomorrow or less
     */
    record Planned(String ref, String reason, String title, String why, String status) {}

    record StartOptions(String kind, List<Repository> repositories, List<Agent> agents, AutomationLevel automation) {}

    record Repository(String ref, String name, String agent, String model) {}

    record Agent(String id, String label) {}
}
