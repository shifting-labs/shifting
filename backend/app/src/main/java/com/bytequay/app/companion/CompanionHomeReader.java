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
package com.bytequay.app.companion;

import com.bytequay.agent.core.AgentApproval;
import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTurn;
import com.bytequay.agent.core.ApprovalId;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.core.store.AgentTurnStore;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.bytequay.agent.spi.QuestionToolInput;
import com.bytequay.app.activity.AreaProfiles;
import com.bytequay.app.agenda.AgendaRecaps;
import com.bytequay.app.agenda.AgendaRefs;
import com.bytequay.app.agenda.AgendaService;
import com.bytequay.app.agenda.AgendaView;
import com.bytequay.app.agenda.ItemTaskStarter;
import com.bytequay.app.agent.RunningTask;
import com.bytequay.app.agent.RunningTaskReader;
import com.bytequay.app.companion.CompanionHomeContract.Act;
import com.bytequay.app.companion.CompanionHomeContract.Card;
import com.bytequay.app.companion.CompanionHomeContract.Carry;
import com.bytequay.app.companion.CompanionHomeContract.Confirm;
import com.bytequay.app.companion.CompanionHomeContract.Decide;
import com.bytequay.app.companion.CompanionHomeContract.Fact;
import com.bytequay.app.companion.CompanionHomeContract.Findings;
import com.bytequay.app.companion.CompanionHomeContract.Focus;
import com.bytequay.app.companion.CompanionHomeContract.GotIt;
import com.bytequay.app.companion.CompanionHomeContract.Held;
import com.bytequay.app.companion.CompanionHomeContract.Hide;
import com.bytequay.app.companion.CompanionHomeContract.Home;
import com.bytequay.app.companion.CompanionHomeContract.Line;
import com.bytequay.app.companion.CompanionHomeContract.Mark;
import com.bytequay.app.companion.CompanionHomeContract.Option;
import com.bytequay.app.companion.CompanionHomeContract.Pick;
import com.bytequay.app.companion.CompanionHomeContract.Pull;
import com.bytequay.app.companion.CompanionHomeContract.Recap;
import com.bytequay.app.companion.CompanionHomeContract.RecapLine;
import com.bytequay.app.companion.CompanionHomeContract.RequestReview;
import com.bytequay.app.companion.CompanionHomeContract.ResolveThread;
import com.bytequay.app.companion.CompanionHomeContract.Restart;
import com.bytequay.app.companion.CompanionHomeContract.ResumeReview;
import com.bytequay.app.companion.CompanionHomeContract.Review;
import com.bytequay.app.companion.CompanionHomeContract.Row;
import com.bytequay.app.companion.CompanionHomeContract.Start;
import com.bytequay.app.companion.CompanionHomeContract.StopTurn;
import com.bytequay.app.companion.CompanionHomeContract.Stuck;
import com.bytequay.app.companion.CompanionHomeContract.Subject;
import com.bytequay.app.companion.CompanionHomeContract.Words;
import com.bytequay.app.discussion.HeldReply;
import com.bytequay.app.discussion.ReviewFixService;
import com.bytequay.app.notices.AppNotice;
import com.bytequay.app.notices.AppNoticeService;
import com.bytequay.app.notices.ResultDigest;
import com.bytequay.app.notices.ResultDigestService;
import com.bytequay.app.notices.TaskWatchdog;
import com.bytequay.app.service.credentials.CredentialService;
import com.bytequay.app.service.pr.PullRequestService;
import com.bytequay.core.domain.AgendaDay;
import com.bytequay.core.domain.AgendaTarget;
import com.bytequay.core.domain.AssistantReport;
import com.bytequay.core.domain.DelegatedPick;
import com.bytequay.core.domain.EventRead;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.domain.PullRequestDetail;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.hosting.HostingProvider;
import com.bytequay.core.store.AppSettingsStore;
import com.bytequay.core.store.DelegatedPickStore;
import com.bytequay.core.store.IssueDevelopmentStore;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.PullRequestStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.bytequay.app.companion.CompanionReadBounds.fits;
import static com.bytequay.app.companion.CompanionReadBounds.text;
import static com.bytequay.app.companion.CompanionTaskReader.firstSentence;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.joining;

/**
 * The phone's Assistant Home, composed from what the Mac's own surfaces read: today's picks and their event reads, the task notices, the
 * waiting cards, the running tasks and the day's finished work. A pure projection of stored data: it calls no model and no host.
 */
@Service
public class CompanionHomeReader
{
    static final String HIDDEN = "companion.home.hidden:";
    static final String CARRIED = "companion.home.carried:";
    // A card's source is retained for at most a week, so a Dismiss need not outlive it.
    private static final Duration HIDDEN_KEPT = Duration.ofDays(8);
    private static final int CARDS = 24;
    private static final int ROWS = 20;
    private static final int LINES = 20;
    private static final int PICKS = 12;
    private static final int FACTS = 3;
    private static final int OPTIONS = 3;
    private static final int CONTEXT = 6;
    private static final int SUMMARY_WORDS = 20;
    // Claude's request is its tool's input, after this sentence when it would leave the sandbox.
    private static final String OUTSIDE = "Runs outside Claude's filesystem sandbox with host file access.\n";
    private static final Pattern DELETES = Pattern.compile("(?:^|[\\s;&|(])(?:rm|rmdir|unlink|shred)\\s|\\bgit\\s+clean\\b|\\s-delete\\b");
    private static final Pattern QUIET = Pattern.compile("^Quiet (\\d+ min)(?: · last: (.+))?$");
    private static final Pattern LONG_RUN = Pattern.compile(" has run (\\d+ min)");
    private static final Set<String> SEVERE = ImmutableSet.of("critical", "high");
    private static final int USUAL_REVIEWS = 20;
    private static final Pattern LOGIN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,49}");
    private static final Set<String> REVIEWED = ImmutableSet.of("APPROVED", "CHANGES_REQUESTED", "COMMENTED", "DISMISSED");

    private final AgendaService agenda;
    private final AgendaRecaps recaps;
    private final AreaProfiles areas;
    private final AppNoticeService notices;
    private final ResultDigestService digests;
    private final ReviewFixService reviewFixes;
    private final AgentApprovalStore approvals;
    private final DelegatedPickStore delegated;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final RunningTaskReader running;
    private final IssueDevelopmentStore issueTasks;
    private final TaskWatchdog watchdog;
    private final CompanionTaskReader taskReader;
    private final PullRequestService pullService;
    private final PullRequestStore pullRequests;
    private final PrDetailStore details;
    private final CredentialService credentials;
    private final AppSettingsStore settings;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionHomeReader(AgendaService agenda, AgendaRecaps recaps, AreaProfiles areas, AppNoticeService notices, ResultDigestService digests,
            ReviewFixService reviewFixes, AgentApprovalStore approvals, DelegatedPickStore delegated, AgentTaskStore tasks, AgentTurnStore turns, RunningTaskReader running,
            IssueDevelopmentStore issueTasks, TaskWatchdog watchdog, CompanionTaskReader taskReader, PullRequestService pullService, PullRequestStore pullRequests,
            PrDetailStore details, CredentialService credentials, AppSettingsStore settings, ObjectMapper mapper, Clock clock)
    {
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.recaps = requireNonNull(recaps, "recaps is null");
        this.areas = requireNonNull(areas, "areas is null");
        this.notices = requireNonNull(notices, "notices is null");
        this.digests = requireNonNull(digests, "digests is null");
        this.reviewFixes = requireNonNull(reviewFixes, "reviewFixes is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.delegated = requireNonNull(delegated, "delegated is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.running = requireNonNull(running, "running is null");
        this.issueTasks = requireNonNull(issueTasks, "issueTasks is null");
        this.watchdog = requireNonNull(watchdog, "watchdog is null");
        this.taskReader = requireNonNull(taskReader, "taskReader is null");
        this.pullService = requireNonNull(pullService, "pullService is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.details = requireNonNull(details, "details is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Home home()
    {
        Derived derived = derive();
        List<Card> cards = new ArrayList<>(derived.cards().stream().limit(CARDS).toList());
        List<Row> rows = new ArrayList<>(derived.rows().stream().limit(ROWS).toList());
        List<Line> lines = new ArrayList<>(derived.lines().stream().limit(LINES).toList());
        List<Pick> picks = new ArrayList<>(derived.picks().stream().limit(PICKS).toList());
        while (true) {
            Home home = new Home(1, derived.now().toEpochMilli(), derived.view().day(), summary(), derived.picksDone(), derived.picksTotal(), derived.doneToday(), cards,
                    rows, derived.recap(), lines, derived.focus(), picks);
            if (fits(mapper, home)) {
                return home;
            }
            if (!picks.isEmpty()) {
                picks.removeLast();
            }
            else if (!lines.isEmpty()) {
                lines.removeLast();
            }
            else if (!rows.isEmpty()) {
                rows.removeLast();
            }
            else if (!cards.isEmpty()) {
                cards.removeLast();
            }
            else {
                throw new IllegalStateException("Assistant Home exceeded its display budget");
            }
        }
    }

    /** What the card, row, focus or recap with this id offers now, its Dismiss included; empty once it is gone. */
    Optional<List<Option>> offered(String id)
    {
        if (id.startsWith("decision:")) {
            // The phone may answer a decision it knows only from its snapshot, which lists every waiting card, so it is found by itself.
            return decision(id.substring("decision:".length()), Optional.empty()).filter(card -> !hidden().contains(card.id())).map(CompanionHomeReader::offered);
        }
        return Optional.ofNullable(derive().offered().get(id));
    }

    /** How to take back an earlier option on this card, where the Mac can. */
    Optional<Act> undo(String id, String option)
    {
        Optional<AgendaView.Item> pick = id.startsWith("pick:") ? agenda.today(Optional.empty()).items().stream()
                .filter(item -> item.ref().equals(id.substring("pick:".length()))).findFirst() : Optional.empty();
        return switch (option) {
            case "dismiss" -> hidden().contains(id) ? Optional.of(new Hide(id, false))
                    : pick.filter(item -> item.status().equals("seen")).map(item -> new GotIt(item.ref(), false));
            case "tomorrow" -> pick.filter(item -> item.status().equals("tomorrow")).map(item -> new Mark(ImmutableList.of(item.ref()), Optional.empty()));
            // Only the picks this carry set aside that are still set aside go back.
            case "carry" -> remembered(CARRIED + id).map(refs -> {
                Set<String> aside = agenda.today(Optional.empty()).items().stream().filter(item -> item.status().equals("tomorrow")).map(AgendaView.Item::ref)
                        .collect(toImmutableSet());
                return new Carry(id, refs.stream().filter(aside::contains).collect(toImmutableList()), false);
            });
            case "done" -> pick.filter(item -> item.status().equals("done") && item.byYou()).map(item -> new Mark(ImmutableList.of(item.ref()), Optional.empty()));
            case "markReady" -> notices.taskAlerts().stream().filter(notice -> resultId(notice).equals(id)).findFirst()
                    .flatMap(notice -> notice.pullRequest().flatMap(CompanionHomeReader::numbered).flatMap(ref -> stored(ref.repo(), ref.number())
                            .filter(pr -> !pr.draft() && open(pr)).map(pr -> new Pull("markDraft", notice.workspaceId(), ref.repo(), ref.number(), Optional.empty()))));
            // The option names the thread or the reviewer, so either is taken back even once the card has moved on.
            default -> {
                if (option.matches("resolve:\\d{1,18}")) {
                    yield pick.map(AgendaView.Item::target).filter(target -> target.kind() == AgendaTarget.Kind.PULL && target.workspaceId().isPresent())
                            .map(target -> new ResolveThread(target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow(),
                                    Long.parseLong(option.substring("resolve:".length())), false));
                }
                if (option.startsWith("requestReview:") && id.startsWith("result:")) {
                    String login = option.substring("requestReview:".length());
                    yield notices.taskAlerts().stream().filter(notice -> resultId(notice).equals(id)).findFirst().flatMap(notice -> notice.pullRequest()
                            .flatMap(CompanionHomeReader::numbered).map(ref -> new RequestReview(notice.workspaceId(), ref.repo(), ref.number(), login, false)));
                }
                yield Optional.empty();
            }
        };
    }

    /** Keeps a card off the phone's Home, or brings it back; marks older than any card's source go on the way. */
    void setHidden(String id, boolean hidden)
    {
        if (hidden) {
            remember(HIDDEN + id, ImmutableList.of());
        }
        else {
            settings.delete(HIDDEN + id);
        }
    }

    /** Keeps which picks a recap's carry set aside, so its Undo puts back exactly those; empty forgets them. */
    void setCarried(String recapId, List<String> refs)
    {
        if (refs.isEmpty()) {
            settings.delete(CARRIED + recapId);
        }
        else {
            remember(CARRIED + recapId, refs);
        }
    }

    /** Stores a Home mark as its time and lines; marks older than any card's source go on the way. */
    private void remember(String key, List<String> lines)
    {
        long now = clock.millis();
        for (String prefix : ImmutableList.of(HIDDEN, CARRIED)) {
            settings.keys(prefix).forEach(each -> {
                Optional<Long> at = settings.get(each).map(value -> millis(value.lines().findFirst().orElse("")));
                if (at.filter(time -> time >= now - HIDDEN_KEPT.toMillis()).isEmpty()) {
                    settings.delete(each);
                }
            });
        }
        settings.put(key, Stream.concat(Stream.of(Long.toString(now)), lines.stream()).collect(joining("\n")));
    }

    private Optional<List<String>> remembered(String key)
    {
        return settings.get(key).map(value -> value.lines().skip(1).collect(toImmutableList()));
    }

    private Set<String> hidden()
    {
        return settings.keys(HIDDEN).stream().map(key -> key.substring(HIDDEN.length())).collect(toImmutableSet());
    }

    private record Derived(Instant now, AgendaView view, List<Card> cards, List<Row> rows, Optional<Recap> recap, List<Line> lines, Optional<Focus> focus,
            List<Pick> picks, int picksDone, int picksTotal, int doneToday, Map<String, List<Option>> offered) {}

    private Derived derive()
    {
        Instant now = clock.instant();
        AgendaView view = agenda.today(Optional.empty());
        Set<String> hidden = hidden();
        List<AppNotice> current = notices.taskAlerts().stream().filter(notice -> notice.expiresAt().filter(at -> !at.isAfter(now)).isEmpty()).collect(toImmutableList());
        List<Card> cards = new ArrayList<>();
        Set<String> carded = new HashSet<>();
        Set<String> stuckShown = new HashSet<>();
        for (AppNotice notice : current) {
            card(notice).filter(card -> !hidden.contains(card.id())).ifPresent(card -> {
                cards.add(card);
                if (card.kind().equals("stuck")) {
                    stuckShown.add(notice.taskId());
                }
            });
        }
        List<RunningTask> working = running.current();
        // An ask whose newest activity was read and needs the user is a card, and leaves the picks; one whose offer is already under way
        // leaves both, as its running row or its result card says so.
        for (AgendaView.Item item : view.items()) {
            EventRead read = view.reads().get(item.ref());
            if (item.status().equals("open") && read != null) {
                carded.add(item.ref());
                if (underWay(item, read, working)) {
                    continue;
                }
                Card card = ask(item, read);
                if (!hidden.contains(card.id())) {
                    cards.add(card);
                }
            }
        }
        for (Card card : needs(now)) {
            numbered(card.id().substring("needs:".length())).ifPresent(ref -> carded.add(AgendaRefs.pull(ref.repo(), ref.number())));
            if (!hidden.contains(card.id())) {
                cards.add(card);
            }
        }
        // An id the phone could not echo back has no card there.
        cards.removeIf(card -> !displayable(card.id()));
        // Needs you first, then Done, as the phone draws them; it orders Needs you itself.
        cards.sort(Comparator.comparing((Card card) -> card.kind().equals("delivered")));
        Map<String, List<Option>> offered = new LinkedHashMap<>();
        cards.forEach(card -> offered.put(card.id(), offered(card)));

        List<Row> rows = rows(working, stuckShown);
        rows.forEach(row -> row.stuck().flatMap(Stuck::action).ifPresent(action -> offered.put(row.id(), ImmutableList.of(action))));

        List<AgendaView.Item> listed = view.items().stream().filter(item -> !item.status().equals("fyi")).collect(toImmutableList());
        List<AgendaView.Item> open = listed.stream().filter(item -> item.status().equals("open") && !carded.contains(item.ref()) && displayable("pick:" + item.ref()))
                .collect(toImmutableList());
        Optional<Focus> focus = open.stream().findFirst().map(item -> focus(item, view));
        focus.ifPresent(found -> offered.put(found.id(), ImmutableList.of(found.button(), done(found.id()), gotIt(found.id()))));
        List<Pick> picks = open.stream().skip(1).map(this::pick).collect(toImmutableList());
        picks.forEach(pick -> offered.put(pick.id(), ImmutableList.of(done(pick.id()), gotIt(pick.id()))));

        Optional<Recap> recap = recap(view, now).filter(found -> !hidden.contains(found.id()));
        recap.ifPresent(found -> offered.put(found.id(), found.button().id().equals("dismiss") ? ImmutableList.of(found.button())
                : ImmutableList.of(found.button(), hide(found.id(), "Got it"))));

        List<Line> lines = Stream.concat(recaps.finished(view).stream().map(this::line), view.items().stream().filter(item -> item.status().equals("fyi"))
                .map(item -> new Line("fyi", text(item.doneText().orElse(item.title()), 600), Optional.empty(), Optional.of(subject(item)))))
                .collect(toImmutableList());

        LocalDate day = LocalDate.parse(view.day());
        long delivered = current.stream().filter(notice -> notice.kind() == AppNotice.Kind.TURN_FINISHED && notice.delivery() == AssistantReport.Delivery.ANNOUNCE
                && LocalDate.ofInstant(notice.occurredAt(), ZoneId.systemDefault()).equals(day)).count();
        long done = listed.stream().filter(item -> item.status().equals("done")).count();
        int handled = (int) listed.stream().filter(item -> !item.status().equals("open")).count();
        return new Derived(now, view, cards, rows, recap, lines, focus, picks, handled, listed.size(), (int) (done + delivered), offered);
    }

    private static List<Option> offered(Card card)
    {
        return Stream.concat(Stream.concat(card.options().stream(), Stream.of(card.dismiss())), card.answer().stream()).collect(toImmutableList());
    }

    // ---- Cards from the task notices -------------------------------------------------------------------------------------------------

    private Optional<Card> card(AppNotice notice)
    {
        if (notice.id().startsWith("approval:")) {
            return decision(notice.id().substring("approval:".length()), Optional.of(notice));
        }
        if (notice.id().startsWith("replies:")) {
            return held(notice);
        }
        return switch (notice.kind()) {
            case QUESTION -> notice.id().startsWith("question:") ? Optional.of(asked(notice)) : Optional.empty();
            case STUCK -> notice.turnId().map(turn -> stuck(notice, turn));
            case FAILURE, RECOVERY, CI_ATTENTION -> Optional.of(failed(notice));
            case QUEUE_PAUSED -> Optional.of(card("notice:" + notice.id(), "needs", noticeSubject(notice, "waiting"), notice.taskId(), Optional.empty(), notice.occurredAt(),
                    "Queued messages are paused.", Optional.empty(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(notice.message()), Optional.empty()));
            case TURN_FINISHED -> AppNoticeService.reaches(notice) ? result(notice) : Optional.empty();
            case APPROVAL, NEXT_WORK -> Optional.empty();
        };
    }

    /** A card the task's agent waits on, while it waits; its notice, when listed, names the pull request it is about. */
    private Optional<Card> decision(String approvalId, Optional<AppNotice> notice)
    {
        Optional<AgentApproval> found;
        try {
            found = approvals.find(ApprovalId.valueOf(approvalId));
        }
        catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        Optional<AgentApproval> waiting = found.filter(approval -> approval.pending() && approval.request().expiresAt().isAfter(now)
                && turns.find(approval.request().turnId()).filter(turn -> turn.state().active()).isPresent());
        if (waiting.isEmpty()) {
            return Optional.empty();
        }
        AgentApproval approval = waiting.orElseThrow();
        // A CI repair's card belongs to its development task's page, which the notice names.
        String taskId = notice.map(AppNotice::taskId).orElse(approval.request().taskId().toString());
        Optional<AgentTask> task = tasks.find(TaskId.valueOf(taskId)).filter(owner -> owner.workspaceId().isPresent());
        if (task.isEmpty()) {
            return Optional.empty();
        }
        String agent = RunningTask.agent(task.orElseThrow().laneId());
        ProviderApprovalRequest card = approval.request().providerRequest();
        String id = "decision:" + approval.request().id().toString().toLowerCase(Locale.ROOT);
        Subject subject = notice.flatMap(AppNotice::pullRequest).flatMap(CompanionHomeReader::numbered)
                .map(ref -> pull(ref.repo(), ref.number(), task.orElseThrow().workspaceId()))
                .orElseGet(() -> taskSubject(task.orElseThrow(), "waiting"));
        Optional<DelegatedPick> pick = delegated.find(approval.request().id().toString());
        try {
            return Optional.of(card.requestedPermissions().contains(ProviderApprovalRequest.QUESTION_TOOL)
                    ? question(id, approval, card, agent, subject, taskId, pick)
                    : approval(id, approval, card, agent, subject, taskId, pick));
        }
        catch (IllegalArgumentException unreadable) {
            return Optional.empty();
        }
    }

    /** An approval as the Mac's card reads it: what runs, what it needs, the risky facts first; then Allow once, for the task, or Deny. */
    private Card approval(String id, AgentApproval approval, ProviderApprovalRequest card, String agent, Subject subject, String taskId, Optional<DelegatedPick> pick)
    {
        String detail = card.detail();
        boolean wrapped = detail.startsWith(OUTSIDE);
        Optional<JsonNode> input = json(wrapped ? detail.substring(OUTSIDE.length()) : detail);
        List<String> lines = detail.lines().toList();
        Optional<String> command = card.command().or(() -> input.flatMap(fields -> said(fields, "command").or(() -> said(fields, "url"))))
                .or(() -> card.kind() == ProviderApprovalRequest.Kind.COMMAND && input.isEmpty()
                        ? lines.stream().findFirst().map(String::strip).filter(line -> !line.isEmpty()) : Optional.empty());
        Optional<String> why = input.flatMap(fields -> said(fields, "description")).or(() -> tagged(lines, "Reason:"));
        Optional<String> path = input.flatMap(fields -> said(fields, "file_path").or(() -> said(fields, "notebook_path"))).or(() -> tagged(lines, "Requested write root:"));
        boolean outside = wrapped || !card.sandboxed() && card.kind() == ProviderApprovalRequest.Kind.COMMAND;
        boolean deletes = command.filter(line -> DELETES.matcher(line).find()).isPresent();
        List<String> hosts = card.scope().map(scope -> scope.hosts()).orElse(ImmutableList.of());

        List<Fact> facts = new ArrayList<>();
        if (outside) {
            facts.add(new Fact("shield-off", "outside the sandbox", "risk", false));
        }
        tagged(lines, "Additional permissions:").filter(_ -> !outside).ifPresent(permissions -> facts.add(new Fact("shield-off", text(permissions, 300), "risk", false)));
        if (deletes) {
            facts.add(new Fact("trash-2", "deletes files", "risk", false));
        }
        if (!hosts.isEmpty() || tagged(lines, "Network approval:").isPresent()) {
            facts.add(new Fact("globe", text(hosts.isEmpty() ? "network access" : "network: " + String.join(", ", hosts), 300), "warn", false));
        }
        path.ifPresent(value -> facts.add(new Fact("folder", text(value, 300), "neutral", true)));

        String verdict;
        if (card.kind() == ProviderApprovalRequest.Kind.COMMAND) {
            verdict = why.map(value -> agent + " wants to " + lowerFirst(stripped(value)) + ".")
                    .orElse(agent + " wants to run a command" + (outside ? " outside the sandbox." : "."));
        }
        else if (card.kind() == ProviderApprovalRequest.Kind.FILE_CHANGE || path.isPresent()) {
            verdict = agent + " wants to write outside the project folder.";
        }
        else {
            verdict = card.title().endsWith(".") ? card.title() : card.title() + ".";
        }
        Optional<Confirm> confirm = command.filter(_ -> deletes)
                .map(line -> new Confirm(text("This command deletes files" + (outside ? " outside the sandbox" : "") + ": " + line, 600), "Allow the delete"));
        String approvalId = approval.request().id().toString();
        List<Option> options = new ArrayList<>();
        for (ProviderApprovalRequest.Decision offered : card.availableDecisions()) {
            options.add(switch (offered) {
                case ALLOW_ONCE -> new Option("allowOnce", "Allow once", "Allowed once", confirm, false, false,
                        Optional.of(new Decide(approvalId, true, false, ImmutableMap.of())));
                case ALLOW_FOR_TASK -> new Option("allowForTask", "Allow for this task", "Allowed for this task", confirm, false, false,
                        Optional.of(new Decide(approvalId, true, true, ImmutableMap.of())));
                case DENY -> new Option("deny", "Deny", "Denied", Optional.empty(), false, false, Optional.of(new Decide(approvalId, false, false, ImmutableMap.of())));
            });
        }
        // The Assistant's own pick for this card goes first.
        pick.filter(found -> found.pick() == DelegatedPick.Pick.ALLOW).ifPresent(_ -> recommend(options, "allowOnce"));
        List<String> context = Stream.of(why.filter(value -> !verdict.contains(lowerFirst(stripped(value)))), Optional.of(card.title()).filter(title -> !title.equals(verdict)))
                .flatMap(Optional::stream).toList();
        return card(id, "approval", subject, taskId, Optional.of(approval.request().expiresAt().toEpochMilli()), approval.request().requestedAt(), verdict, command, facts,
                options, context, Optional.empty());
    }

    /** A question a task asks mid-turn: one question's offered answers, one tap each, or the user's own words. */
    private Card question(String id, AgentApproval approval, ProviderApprovalRequest card, String agent, Subject subject, String taskId, Optional<DelegatedPick> pick)
    {
        List<QuestionToolInput.Question> questions = QuestionToolInput.parse(card.detail()).questions();
        if (questions.isEmpty()) {
            throw new IllegalArgumentException("A question card without questions");
        }
        String approvalId = approval.request().id().toString();
        Optional<Long> deadline = Optional.of(approval.request().expiresAt().toEpochMilli());
        if (questions.size() > 1) {
            return card(id, "question", subject, taskId, deadline, approval.request().requestedAt(), agent + " has " + questions.size() + " questions before it goes on.",
                    Optional.empty(), ImmutableList.of(), ImmutableList.of(), questions.stream().map(QuestionToolInput.Question::question).toList(), Optional.empty());
        }
        QuestionToolInput.Question only = questions.getFirst();
        List<Option> options = new ArrayList<>();
        if (!only.multiSelect()) {
            List<QuestionToolInput.Option> offered = only.options();
            for (int index = 0; index < offered.size(); index++) {
                String label = offered.get(index).label();
                options.add(new Option("choice." + index, text(label, 200), text("Answered: " + label, 200), Optional.empty(), false, false,
                        Optional.of(new Decide(approvalId, true, false, ImmutableMap.of(only.question(), label)))));
            }
            pick.filter(found -> found.pick() == DelegatedPick.Pick.ANSWER).ifPresent(found -> Optional.ofNullable(found.answers().get(only.question()))
                    .flatMap(answer -> IntStream.range(0, offered.size()).filter(index -> offered.get(index).label().equals(answer)).boxed().findFirst())
                    .ifPresent(index -> recommend(options, "choice." + index)));
        }
        List<String> context = options.size() > OPTIONS ? ImmutableList.of((options.size() - OPTIONS) + " more answers on the Mac") : ImmutableList.of();
        Option words = new Option("answer", "Answer", "Answered", Optional.empty(), false, false,
                Optional.of(new Decide(approvalId, true, false, ImmutableMap.of(only.question(), ""))));
        return card(id, "question", subject, taskId, deadline, approval.request().requestedAt(), only.question(), Optional.empty(), ImmutableList.of(), options, context,
                Optional.of(words));
    }

    /** A question a turn ended with: its offered answers go to the task as the next message, as the Mac's card sends them. */
    private Card asked(AppNotice notice)
    {
        String id = "notice:" + notice.id();
        List<String> source = digest(notice).map(ResultDigest::options).filter(options -> !options.isEmpty())
                .or(() -> notice.report().map(AssistantReport::options)).orElse(ImmutableList.of());
        List<Option> options = new ArrayList<>();
        for (int index = 0; index < source.size(); index++) {
            String label = source.get(index);
            options.add(new Option("choice." + index, text(label, 200), text("Answered: " + label, 200), Optional.empty(), false, false,
                    Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.of(label)))));
        }
        delegated.find(notice.id()).filter(found -> found.pick() == DelegatedPick.Pick.ANSWER).ifPresent(found -> IntStream.range(0, source.size())
                .filter(index -> found.answers().containsValue(source.get(index))).boxed().findFirst()
                .ifPresent(index -> recommend(options, "choice." + index)));
        Option words = new Option("answer", "Answer", "Answered", Optional.empty(), false, false,
                Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.empty())));
        return card(id, "question", noticeSubject(notice, "waiting"), notice.taskId(), Optional.empty(), notice.occurredAt(), notice.message(), Optional.empty(),
                ImmutableList.of(), options, notice.report().flatMap(AssistantReport::assessment).filter(read -> !read.equals(notice.message())).stream().toList(),
                Optional.of(words));
    }

    /** A turn the watchdog finds stuck, in its own words, with Restart first and Stop; a review's turn takes Stop only, as its follow-ups go through the review. */
    private Card stuck(AppNotice notice, String turnId)
    {
        Matcher quiet = QUIET.matcher(notice.message());
        String verdict;
        Fact fact;
        if (quiet.matches()) {
            verdict = "No output for " + quiet.group(1) + Optional.ofNullable(quiet.group(2)).map(last -> "; the last step was " + stripped(last)).orElse("") + ".";
            fact = new Fact("clock", "no output " + quiet.group(1), "warn", false);
        }
        else {
            verdict = stripped(notice.message()) + ".";
            Matcher run = LONG_RUN.matcher(notice.message());
            fact = new Fact("clock", run.find() ? "running " + run.group(1) : "looks stuck", "warn", false);
        }
        List<Option> options = notice.reviewId().isPresent() ? ImmutableList.of(stop(notice.taskId(), turnId))
                : ImmutableList.of(restart(notice.taskId(), turnId, notice.message()), stop(notice.taskId(), turnId));
        return card("notice:" + notice.id(), "stuck", noticeSubject(notice, "running"), notice.taskId(), Optional.empty(), notice.occurredAt(), verdict, Optional.empty(),
                ImmutableList.of(fact), options, ImmutableList.of(), Optional.empty());
    }

    /** Stops the stuck turn and, once it has stopped, sends the task ByteQuay's own short follow-up saying why. */
    private static Option restart(String taskId, String turnId, String why)
    {
        return new Option("restart", "Restart from the last step", "Restarting", Optional.empty(), false, false, Optional.of(restarted(taskId, turnId, why)));
    }

    /** The same restart as a stuck row's one action, which sits beside the row's title and so says only Restart. */
    private static Option restartRow(String taskId, String turnId, String why)
    {
        return new Option("restart", "Restart", "Restarting", Optional.empty(), false, false, Optional.of(restarted(taskId, turnId, why)));
    }

    private static Restart restarted(String taskId, String turnId, String why)
    {
        Matcher quiet = QUIET.matcher(why);
        String words = "Continue where you left off; " + (quiet.matches() ? "the last step had no output for " + quiet.group(1) : "it looked stuck: " + stripped(why)) + ".";
        return new Restart(taskId, turnId, text(words, 1000));
    }

    private static Option stop(String taskId, String turnId)
    {
        return new Option("stop", "Stop this turn", "Stopped", Optional.empty(), false, false, Optional.of(new StopTurn(taskId, turnId)));
    }

    /** Failed work, and the way forward the Mac's own card offers: retry a turn, re-review, or fix or rerun failing checks. */
    private Card failed(AppNotice notice)
    {
        Optional<ResultDigest.Pull> pull = digest(notice).flatMap(ResultDigest::pull);
        List<Option> options = new ArrayList<>();
        List<String> context = new ArrayList<>();
        String verdict;
        if (notice.kind() == AppNotice.Kind.CI_ATTENTION) {
            verdict = "CI Autofix needs you: " + notice.message();
            pull.ifPresent(found -> options.addAll(checkOptions(notice, found)));
        }
        else if (notice.kind() == AppNotice.Kind.RECOVERY) {
            verdict = notice.message();
        }
        else if (notice.reviewId().isPresent()) {
            verdict = "The review of " + notice.pullRequest().orElse(notice.title()) + " didn’t finish.";
            context.add(notice.message());
            options.add(new Option("rereview", "Re-review", "Re-review started", Optional.empty(), false, false, Optional.of(new ResumeReview(notice.reviewId().orElseThrow()))));
        }
        else if (taskEnded(notice)) {
            verdict = "The task failed and has ended.";
            context.add(notice.message());
        }
        else {
            verdict = "The last turn failed: " + notice.message();
            options.add(new Option("retry", "Retry", "Retried", Optional.empty(), false, false,
                    Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.of("Try again.")))));
        }
        return card("notice:" + notice.id(), "failed", noticeSubject(notice, "failed"), notice.taskId(), Optional.empty(), notice.occurredAt(), verdict, Optional.empty(),
                pull.map(CompanionHomeReader::pullFacts).orElse(ImmutableList.of()), options, context, Optional.empty());
    }

    /** Fix the failing checks through the task, in the words the Mac's Let ByteQuay fix CI sends, or run them again. */
    private List<Option> checkOptions(AppNotice notice, ResultDigest.Pull pull)
    {
        List<ResultDigest.Check> failing = failing(pull);
        Optional<Numbered> ref = notice.pullRequest().flatMap(CompanionHomeReader::numbered);
        if (failing.isEmpty() || ref.isEmpty()) {
            return ImmutableList.of();
        }
        String words = "Checks are failing on PR #" + pull.number() + ": " + failing.stream().map(check -> check.url().map(url -> check.name() + " (" + url + ")")
                .orElse(check.name())).collect(joining(", ")) + ". Read their logs and fix them.";
        String agent = tasks.find(TaskId.valueOf(notice.taskId())).map(task -> RunningTask.agent(task.laneId())).orElse("the agent");
        return ImmutableList.of(
                new Option("fixChecks", "Ask " + agent + " to fix it", "Fix requested", Optional.empty(), false, false,
                        Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.of(words)))),
                new Option("rerunChecks", "Rerun failed checks", "Rerunning " + plural(failing.size(), "check"), Optional.empty(), false, false,
                        Optional.of(new Pull("rerun", notice.workspaceId(), ref.orElseThrow().repo(), pull.number(), Optional.empty()))));
    }

    /** Replies Auto-Review fix holds before they post on their own: post them now, or keep them back. */
    private Optional<Card> held(AppNotice notice)
    {
        List<HeldReply> replies = tasks.find(TaskId.valueOf(notice.taskId())).map(reviewFixes::held).orElse(ImmutableList.of());
        if (replies.isEmpty()) {
            return Optional.empty();
        }
        Instant postAt = replies.stream().map(HeldReply::postAt).min(Comparator.naturalOrder()).orElseThrow();
        List<String> context = replies.stream().map(reply -> reply.author().map(author -> author + ": ").orElse("") + reply.comment().map(comment -> comment + " → ").orElse("")
                + reply.reply()).toList();
        List<Option> options = ImmutableList.of(
                new Option("post", "Post now", "Replies posted", Optional.empty(), false, false, Optional.of(new Held(notice.workspaceId(), notice.taskId(), true))),
                new Option("keep", "Don’t post", "Kept back", Optional.empty(), false, false, Optional.of(new Held(notice.workspaceId(), notice.taskId(), false))));
        return Optional.of(card("notice:" + notice.id(), "reply", noticeSubject(notice, "waiting"), notice.taskId(), Optional.of(postAt.toEpochMilli()), notice.occurredAt(),
                notice.message(), Optional.empty(), ImmutableList.of(), options, context, Optional.empty()));
    }

    /** Delivered work with a next step one tap away: failing checks make it a failed card; a ready draft or findings a delivered one. */
    private Optional<Card> result(AppNotice notice)
    {
        String id = resultId(notice);
        Optional<ResultDigest> digest = digest(notice);
        Optional<ResultDigest.Pull> pull = digest.flatMap(ResultDigest::pull).filter(found -> found.state().equals("open"));
        Optional<ResultDigest.Review> review = digest.flatMap(ResultDigest::review);
        Subject subject = noticeSubject(notice, "done");
        String verdict = firstSentence(reported(notice, digest));
        List<Option> options = new ArrayList<>();
        List<Fact> facts = new ArrayList<>();
        pull.ifPresent(found -> facts.addAll(pullFacts(found)));
        if (notice.reviewId().isPresent()) {
            String reviewId = notice.reviewId().orElseThrow();
            List<ResultDigest.Finding> open = review.map(found -> found.findings().stream().filter(finding -> !finding.outdated()).toList()).orElse(ImmutableList.of());
            if (review.flatMap(ResultDigest.Review::currentHead).filter(head -> !head.equals(review.orElseThrow().reviewedHead())).isPresent()) {
                options.add(new Option("rereview", "Re-review the new commits", "Re-review started", Optional.empty(), false, false, Optional.of(new ResumeReview(reviewId))));
            }
            else if (!open.isEmpty()) {
                List<String> labels = open.stream().map(ResultDigest.Finding::label).collect(toImmutableList());
                if (pull.filter(found -> !found.mine()).isPresent()) {
                    options.add(new Option("postFindings", "Post as review comments", "Review posted", Optional.empty(), false, false,
                            Optional.of(new Findings(reviewId, labels, false))));
                }
                if (review.flatMap(ResultDigest.Review::fixTask).isPresent() || pull.filter(ResultDigest.Pull::mine).isPresent()) {
                    options.add(new Option("fixFindings", open.size() == 1 ? "Fix the finding" : "Fix the " + open.size() + " findings", "Fix requested", Optional.empty(),
                            false, false, Optional.of(new Findings(reviewId, labels, true))));
                }
            }
            facts.addAll(0, severities(open));
        }
        else if (!taskEnded(notice)) {
            if (pull.filter(found -> !failing(found).isEmpty()).isPresent()) {
                return Optional.of(card(id, "failed", subject, notice.taskId(), Optional.empty(), notice.occurredAt(), resultVerdict(notice, digest), Optional.empty(), facts,
                        checkOptions(notice, pull.orElseThrow()), ImmutableList.of(verdict), Optional.empty()));
            }
            notice.report().flatMap(AssistantReport::offer).ifPresent(offer -> options.add(offer == AssistantReport.Offer.PUSH
                    ? new Option("push", "Push the branch", "Asked to push", Optional.empty(), false, false,
                            Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.of("Push this task's committed branch with push_task_branch."))))
                    : new Option("close", "Close the pull request", "Asked to close", Optional.of(new Confirm("This closes the task's pull request.", "Close it")), false, false,
                            Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.of("Close this task's pull request with close_task_pull_request."))))));
            pull.filter(found -> found.draft() && found.checks().stream().noneMatch(check -> check.state().equals("pending")))
                    .flatMap(found -> notice.pullRequest().flatMap(CompanionHomeReader::numbered))
                    .ifPresent(ref -> options.add(new Option("markReady", "Mark ready for review", "Marked ready", Optional.empty(), true, false,
                            Optional.of(new Pull("markReady", notice.workspaceId(), ref.repo(), ref.number(), Optional.empty())))));
            pull.filter(found -> !found.draft() && found.approvers().isEmpty()).flatMap(found -> notice.pullRequest().flatMap(CompanionHomeReader::numbered))
                    .flatMap(ref -> reviewer(ref).map(reviewer -> new Option("requestReview:" + reviewer, text("Ask " + reviewer + " to review", 200),
                            text("Asked " + reviewer, 200), Optional.empty(), true, false,
                            Optional.of(new RequestReview(notice.workspaceId(), ref.repo(), ref.number(), reviewer, true)))))
                    .ifPresent(options::add);
            List<String> next = notice.report().map(AssistantReport::options).orElse(ImmutableList.of());
            for (int index = 0; index < next.size(); index++) {
                options.add(new Option("next." + index, text(next.get(index), 200), "Sent", Optional.empty(), false, false,
                        Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.of(next.get(index))))));
            }
        }
        if (options.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(card(id, "delivered", subject, notice.taskId(), Optional.empty(), notice.occurredAt(), verdict, Optional.empty(), facts, options,
                Optional.of(notice.message()).filter(message -> !message.equals(verdict)).stream().toList(), Optional.empty()));
    }

    /** The sentence a pending decision's card shows, for the phone's unlocked notification. */
    Optional<String> decisionVerdict(String approvalId)
    {
        return decision(approvalId, Optional.empty()).map(Card::verdict);
    }

    /** The sentence a result's card shows, for the phone's unlocked notification, whether or not it has a next step. */
    String resultVerdict(AppNotice notice)
    {
        return resultVerdict(notice, digest(notice));
    }

    /** Failing checks by name, as a card that asks to fix them; else the first sentence of the Assistant's read or the agent's report. */
    private static String resultVerdict(AppNotice notice, Optional<ResultDigest> digest)
    {
        Optional<ResultDigest.Pull> failing = notice.reviewId().isPresent() || taskEnded(notice) ? Optional.empty()
                : digest.flatMap(ResultDigest::pull).filter(found -> found.state().equals("open") && !failing(found).isEmpty());
        return text(failing.map(found -> "Checks failed on #" + found.number() + ": " + failing(found).stream().map(ResultDigest.Check::name).limit(3)
                .collect(joining(", ")) + ".").orElseGet(() -> firstSentence(reported(notice, digest))), 400);
    }

    private static String reported(AppNotice notice, Optional<ResultDigest> digest)
    {
        return notice.report().flatMap(AssistantReport::assessment).or(() -> digest.flatMap(ResultDigest::report)).orElse(notice.message());
    }

    /**
     * Whom to ask to review the user's own pull request, from stored data only: someone who reviewed it before, else whoever reviewed most
     * of the user's recently merged changes in its repository. Nobody while someone is already asked.
     */
    // ponytail: reads up to USUAL_REVIEWS stored details per card that asks; keep a per-repository tally if Home reads slowly.
    private Optional<String> reviewer(Numbered ref)
    {
        Optional<PullRequest> row = stored(ref.repo(), ref.number()).filter(found -> found.requestedReviewers().isEmpty());
        if (row.isEmpty()) {
            return Optional.empty();
        }
        Optional<String> viewer = credentials.cachedLogin();
        String author = row.orElseThrow().author();
        Predicate<PullRequestDetail.Reviewer> reviewed = reviewer -> reviewer.login() != null && LOGIN.matcher(reviewer.login()).matches()
                && REVIEWED.contains(String.valueOf(reviewer.state()).toUpperCase(Locale.ROOT)) && !reviewer.login().equalsIgnoreCase(author)
                && viewer.filter(reviewer.login()::equalsIgnoreCase).isEmpty();
        Optional<String> before = pullService.findPullRequestDetail(ref.repo(), ref.number()).stream().flatMap(detail -> detail.reviewers().stream())
                .filter(reviewed).map(PullRequestDetail.Reviewer::login).findFirst();
        if (before.isPresent()) {
            return before;
        }
        Map<String, Long> usual = pullRequests.findHostingIdentity(row.orElseThrow().id()).stream()
                .flatMap(identity -> pullRequests.findMergedRepositoryPullRequests(identity.repositoryId(), "", USUAL_REVIEWS).stream())
                .filter(merged -> merged.mine(viewer))
                .flatMap(merged -> pullService.findPullRequestDetail(merged.repo(), merged.number()).stream())
                .flatMap(detail -> detail.reviewers().stream().filter(reviewed).map(PullRequestDetail.Reviewer::login).distinct())
                .collect(groupingBy(login -> login, counting()));
        return usual.entrySet().stream().max(Map.Entry.<String, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey())).map(Map.Entry::getKey);
    }

    /** As the phone's snapshot names a result: by the task's latest development result, a review's turn, or the task when it has none. */
    private String resultId(AppNotice notice)
    {
        Optional<String> developed = notice.reviewId().isPresent() ? Optional.empty() : taskId(notice.taskId())
                .flatMap(task -> Optional.ofNullable(turns.findLatestDevelopmentResults(ImmutableSet.of(task)).get(task))).map(turn -> turn.id().toString());
        return "result:" + developed.or(notice::turnId).orElse(notice.taskId()).toLowerCase(Locale.ROOT);
    }

    private static boolean taskEnded(AppNotice notice)
    {
        return notice.id().equals("failed:" + notice.taskId()) || notice.report().filter(report -> report.state() == AssistantReport.State.COMPLETED).isPresent();
    }

    private static List<ResultDigest.Check> failing(ResultDigest.Pull pull)
    {
        return pull.checks().stream().filter(check -> failing(check.state())).collect(toImmutableList());
    }

    private static boolean failing(String state)
    {
        return state.equals("failing") || state.equals("cancelled");
    }

    /** The checks and the size of the change, as the Mac's result chips show them. */
    private static List<Fact> pullFacts(ResultDigest.Pull pull)
    {
        List<Fact> facts = new ArrayList<>();
        checks(pull.checks().stream().map(ResultDigest.Check::state).toList(), true).ifPresent(facts::add);
        if (pull.additions() + pull.deletions() > 0) {
            facts.add(new Fact("file-diff", size(pull.additions(), pull.deletions(), pull.files()), "neutral", false));
        }
        return facts;
    }

    /** The checks as one chip: how many fail, else how many still run when that is to show, else that all passed. */
    private static Optional<Fact> checks(List<String> states, boolean running)
    {
        long failed = states.stream().filter(CompanionHomeReader::failing).count();
        long pending = states.stream().filter("pending"::equals).count();
        if (failed > 0) {
            return Optional.of(new Fact("circle-x", plural(failed, "check") + " failing", "risk", false));
        }
        if (pending > 0) {
            return running ? Optional.of(new Fact("loader-circle", pending + " of " + states.size() + " checks running", "neutral", false)) : Optional.empty();
        }
        return states.isEmpty() ? Optional.empty() : Optional.of(new Fact("circle-check", states.size() + "/" + states.size(), "ok", false));
    }

    /** A change's size, such as "+4,210 −3,980 · 41 files"; the file count only when it is stored. */
    private static String size(int additions, int deletions, int files)
    {
        return String.format(Locale.ROOT, "+%,d −%,d", additions, deletions) + (files > 0 ? String.format(Locale.ROOT, " · %,d file%s", files, files == 1 ? "" : "s") : "");
    }

    /** Open findings by severity, the most severe first. */
    private static List<Fact> severities(List<ResultDigest.Finding> findings)
    {
        List<Fact> facts = new ArrayList<>();
        for (String severity : ImmutableList.of("critical", "high", "medium", "low")) {
            long count = findings.stream().filter(finding -> finding.severity().filter(severity::equals).isPresent()).count();
            boolean severe = SEVERE.contains(severity);
            boolean medium = severity.equals("medium");
            if (count > 0) {
                facts.add(new Fact(severe ? "octagon-alert" : medium ? "triangle-alert" : "info", count + " " + severity, severe ? "risk" : medium ? "warn" : "neutral", false));
            }
        }
        return facts;
    }

    private Optional<ResultDigest> digest(AppNotice notice)
    {
        try {
            return Optional.of(digests.digest(new ResultDigestService.Request(notice.id(), notice.workspaceId(), notice.reviewId(), notice.pullRequest(), notice.turnId())));
        }
        catch (RuntimeException unreadable) {
            // The digest is evidence; a stored row that cannot be read leaves it out rather than the card.
            return Optional.empty();
        }
    }

    // ---- Cards from today's picks and stored pull requests ----------------------------------------------------------------------------

    /** An ask whose newest activity says it needs the user: what it says, the steps it suggests, then Keep for tomorrow. */
    private Card ask(AgendaView.Item item, EventRead read)
    {
        String id = "pick:" + item.ref();
        AgendaTarget target = item.target();
        boolean pull = target.kind() == AgendaTarget.Kind.PULL && target.workspaceId().isPresent();
        Optional<EventRead.Action> reply = read.actions().stream().filter(action -> action.kind() == EventRead.Action.Kind.REPLY).findFirst();
        String kind = item.action().equals("re_review") ? "rereview" : item.action().equals("review") ? "review" : reply.isPresent() ? "reply" : "mention";
        List<Option> options = new ArrayList<>();
        for (EventRead.Action action : read.actions()) {
            Optional<Option> option = switch (action.kind()) {
                // A reply posts as a comment on the pull request, as its page's comment box does; elsewhere the phone opens the subject.
                case REPLY -> pull ? Optional.of(new Option("reply", "Post reply", "Reply posted", Optional.empty(), false, false, Optional.of(new Pull("comment",
                        target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow(), action.text())))) : Optional.empty();
                case REVIEW -> pull ? Optional.of(new Option("review", "Start review", "Review started", Optional.empty(), false, false,
                        Optional.of(new Review(target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow())))) : Optional.empty();
                case START_TASK -> ItemTaskStarter.SOURCES.contains(AgendaRefs.kind(item.ref())) ? Optional.of(new Option("startTask", "Start a task", "Task started",
                        Optional.empty(), false, false, Optional.of(new Start(item.ref(), item.action().equals("start"))))) : Optional.empty();
                // The phone opens the subject from its ref and title.
                case OPEN -> Optional.empty();
            };
            option.filter(found -> options.stream().noneMatch(each -> each.id().equals(found.id()))).ifPresent(options::add);
        }
        // A reply in a review thread can instead close the thread, when the stored timeline shows which open thread the newest comment is in.
        if (pull && reply.isPresent()) {
            thread(target, read.newest()).ifPresent(root -> options.add(options.isEmpty() ? 0 : 1, new Option("resolve:" + root, "Resolve the thread", "Thread resolved",
                    Optional.empty(), true, false, Optional.of(new ResolveThread(target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow(),
                    root, true)))));
        }
        List<Option> shown = new ArrayList<>(options.stream().limit(OPTIONS - 1).toList());
        shown.add(new Option("tomorrow", "Keep for tomorrow", "Kept for tomorrow", Optional.empty(), true, false,
                Optional.of(new Mark(ImmutableList.of(item.ref()), Optional.of(AgendaDay.Mark.TOMORROW)))));
        // How long it has waited shows once, on line 1; the facts are what could change the answer.
        // Only a review's chips change the answer; a reply or a mention has none, as the design draws them.
        List<Fact> facts = target.kind() == AgendaTarget.Kind.PULL && (kind.equals("review") || kind.equals("rereview")) ? reviewFacts(item) : ImmutableList.of();
        Subject subject = subject(item);
        // When the ask became the user's; with no such moment known, the card shows no wait.
        return card(id, kind, subject, subject.taskId(), Optional.empty(), item.at(), read.happening(), Optional.empty(), facts, shown,
                ImmutableList.of(read.why()), reply.flatMap(EventRead.Action::text).filter(_ -> pull), gotIt(id), Optional.empty());
    }

    /**
     * Whether what the ask offers already happens: Start review while the pull request's agent review runs, waits or is blocked, or once one
     * that started after the ask's newest activity completed; Start a task while a task started from the issue runs. A finished review stays
     * in the running list for 8 hours.
     */
    private boolean underWay(AgendaView.Item item, EventRead read, List<RunningTask> working)
    {
        AgendaTarget target = item.target();
        Set<EventRead.Action.Kind> offers = read.actions().stream().map(EventRead.Action::kind).collect(toImmutableSet());
        if (target.kind() == AgendaTarget.Kind.PULL && offers.contains(EventRead.Action.Kind.REVIEW)) {
            return working.stream().anyMatch(task -> task.kind() == RunningTask.Kind.REVIEW && about(task, target)
                    && (busy(task) || task.status() == RunningTask.Status.COMPLETED && task.startedAt().isAfter(read.newest())));
        }
        if (target.kind() == AgendaTarget.Kind.ISSUE && offers.contains(EventRead.Action.Kind.START_TASK)) {
            return working.stream().filter(task -> task.kind() == RunningTask.Kind.TASK && busy(task))
                    .anyMatch(task -> issueTasks.findByTaskId(task.id()).filter(link -> link.workspaceId().equals(target.workspaceId().orElse(""))
                            && link.source().repo().equalsIgnoreCase(target.repo().orElse("")) && target.number().equals(Optional.of(link.source().number()))).isPresent());
        }
        return false;
    }

    private static boolean about(RunningTask task, AgendaTarget target)
    {
        return task.repository().equalsIgnoreCase(target.repo().orElse("")) && target.number().equals(task.pullRequestNumber().stream().boxed().findFirst());
    }

    private static boolean busy(RunningTask task)
    {
        return switch (task.status()) {
            case RUNNING, WAITING, BLOCKED -> true;
            case COMPLETED, FAILED, STOPPED -> false;
        };
    }

    /**
     * A review ask's chips, from stored data: for a re-review the commits since the user's review, then the checks, the other reviewers'
     * verdicts and the change's size.
     */
    private List<Fact> reviewFacts(AgendaView.Item item)
    {
        Optional<PullRequest> row = stored(item.target().repo().orElseThrow(), item.target().number().orElseThrow());
        if (row.isEmpty()) {
            return ImmutableList.of();
        }
        PullRequest pr = row.orElseThrow();
        Optional<PullRequestDetail> detail = pullService.findPullRequestDetail(pr.repo(), pr.number());
        List<Fact> facts = new ArrayList<>();
        if (item.action().equals("re_review")) {
            // The same count the agenda's re-review ask reads.
            int commits = pullService.findCachedCommitsSinceReview(ImmutableList.of(pr)).getOrDefault(pr.id(), ImmutableList.of()).size();
            if (commits > 0) {
                facts.add(new Fact("git-commit-horizontal", plural(commits, "commit") + " since your review", "neutral", false));
            }
        }
        detail.flatMap(found -> checks(found.checkRuns().stream().filter(check -> check.name() != null)
                .map(check -> Optional.ofNullable(check.category()).orElse("pending")).toList(), false)).ifPresent(facts::add);
        detail.flatMap(this::verdicts).ifPresent(facts::add);
        if (pr.additions() + pr.deletions() > 0) {
            facts.add(new Fact("file-diff", size(pr.additions(), pr.deletions(), detail.map(PullRequestDetail::changedFiles).orElse(0)), "neutral", false));
        }
        return facts;
    }

    /** What the other reviewers' latest reviews say: changes requested by anyone, else how many approve. */
    private Optional<Fact> verdicts(PullRequestDetail detail)
    {
        Optional<String> viewer = credentials.cachedLogin();
        List<String> states = detail.reviewers().stream().filter(reviewer -> viewer.filter(login -> login.equalsIgnoreCase(reviewer.login())).isEmpty())
                .map(reviewer -> String.valueOf(reviewer.state()).toUpperCase(Locale.ROOT)).toList();
        if (states.contains("CHANGES_REQUESTED")) {
            return Optional.of(new Fact("git-pull-request-closed", "changes requested", "warn", false));
        }
        long approved = states.stream().filter("APPROVED"::equals).count();
        return approved > 0 ? Optional.of(new Fact("user-check", approved + " approved", "neutral", false)) : Optional.empty();
    }

    /** The open review thread whose comment the read's newest activity is, by the id of the thread's first comment. */
    private Optional<Long> thread(AgendaTarget target, Instant newest)
    {
        return target.id().filter(id -> id.matches("\\d{1,18}")).map(Long::parseLong).flatMap(details::find).flatMap(detail -> detail.timeline().stream()
                .filter(event -> event.event().equals("review_thread") && !event.payload().resolved()
                        && event.payload().comments().stream().anyMatch(comment -> newest.equals(comment.timestamp())))
                .findFirst())
                .flatMap(event -> event.payload().comments().stream().filter(comment -> comment.inReplyToId() == null).findFirst()
                        .or(() -> event.payload().comments().stream().findFirst()))
                .flatMap(root -> Optional.ofNullable(root.remoteId()));
    }

    /** The user's own open pull requests whose branch is behind its base or conflicts with it, as their stored rows say. */
    private List<Card> needs(Instant now)
    {
        Optional<String> viewer = credentials.cachedLogin();
        List<Card> cards = new ArrayList<>();
        for (PullRequest pr : pullService.listAttentionCandidates()) {
            boolean behind = "behind".equalsIgnoreCase(pr.mergeableState());
            boolean conflicts = "dirty".equalsIgnoreCase(pr.mergeableState()) || Boolean.FALSE.equals(pr.mergeable());
            Optional<Workspace> workspace = pr.mine(viewer) && open(pr) && (behind || conflicts) ? pullService.findWorkspace(pr.id()) : Optional.empty();
            if (workspace.isEmpty()) {
                continue;
            }
            String base = pullService.findPullRequestDetail(pr.repo(), pr.number()).map(PullRequestDetail::baseRef).filter(ref -> !ref.isBlank()).orElse("its base");
            String id = "needs:" + pr.repo() + "#" + pr.number();
            String workspaceId = workspace.orElseThrow().id();
            List<Option> options = new ArrayList<>();
            String verdict;
            Fact fact;
            // A conflict offers nothing here: the phone opens the pull request from its subject.
            if (conflicts) {
                verdict = "The branch conflicts with " + base + " and can’t merge until the conflicts are resolved.";
                fact = new Fact("git-compare", "conflicts with " + base, "risk", false);
            }
            else {
                verdict = "The branch is behind " + base + " and can’t merge until it’s updated.";
                fact = new Fact("git-compare", "behind " + base, "neutral", false);
                // GitLab only rebases, which rewrites the branch's commits.
                if (workspace.orElseThrow().provider() != HostingProvider.GITLAB) {
                    options.add(new Option("mergeBase", text("Merge " + base + " into the branch", 200), text("Merging " + base, 200), Optional.empty(), false, false,
                            Optional.of(new Pull("mergeBase", workspaceId, pr.repo(), pr.number(), Optional.empty()))));
                }
                options.add(new Option("rebase", "Rebase and force-push", "Rebasing", Optional.of(new Confirm(
                        text("Rebasing rewrites the pushed commits" + Optional.ofNullable(pr.headRef()).map(head -> " on " + head).orElse("")
                                + "; anyone with them checked out must reset.", 600), "Rebase")), false, false,
                        Optional.of(new Pull("rebase", workspaceId, pr.repo(), pr.number(), Optional.empty()))));
            }
            Optional<Instant> since = Optional.of(Optional.ofNullable(pr.activityAt()).orElse(pr.updatedAt())).map(at -> at.isAfter(now) ? now : at);
            cards.add(card(id, "needs", pull(pr.repo(), pr.number(), Optional.of(workspaceId)), Optional.empty(), Optional.empty(), since, verdict,
                    Optional.empty(), ImmutableList.of(fact), options, ImmutableList.of(), Optional.empty(), dismiss(id), Optional.empty()));
        }
        return cards;
    }

    // ---- Going on ----------------------------------------------------------------------------------------------------------------------

    /** Tasks at work, the longest running first, each with what it does now. */
    private List<Row> rows(List<RunningTask> working, Set<String> stuckShown)
    {
        List<Row> rows = new ArrayList<>();
        for (RunningTask task : working) {
            Optional<TaskId> id = task.status() == RunningTask.Status.RUNNING ? taskId(task.id()) : Optional.empty();
            if (id.isEmpty()) {
                continue;
            }
            Optional<AgentTurn> turn = turns.findActive(id.orElseThrow()).filter(found -> found.state().active());
            // A turn that looks stuck with no card saying so keeps its one action on the row: Restart, or Stop for a review's turn.
            Optional<Stuck> stuck = turn.filter(_ -> !stuckShown.contains(task.id())).flatMap(found -> watchdog.stuck(found.id()).map(why -> new Stuck(why.since().toEpochMilli(),
                    Optional.of(task.kind() == RunningTask.Kind.REVIEW ? stop(task.id(), found.id().toString()) : restartRow(task.id(), found.id().toString(), why.reason())))));
            rows.add(new Row("row:" + task.id(), task.id(), text(task.title(), 2000), turn.flatMap(taskReader::step), task.startedAt().toEpochMilli(), stuck));
        }
        rows.sort(Comparator.comparingLong(Row::startedAt));
        return rows;
    }

    // ---- Done --------------------------------------------------------------------------------------------------------------------------

    private Optional<Recap> recap(AgendaView view, Instant now)
    {
        AgendaRecaps.Recap due = recaps.recap(view);
        List<String> open = view.items().stream().filter(item -> item.status().equals("open")).map(AgendaView.Item::ref).collect(toImmutableList());
        if (due.day().isPresent()) {
            AgendaRecaps.Day day = due.day().orElseThrow();
            List<RecapLine> lines = Stream.of("shipped", "unblocked", "learned", "closed").flatMap(kind -> {
                List<AgendaRecaps.Line> of = day.finished().stream().filter(line -> line.kind().equals(kind)).toList();
                return of.isEmpty() ? Stream.empty() : Stream.of(new RecapLine(kind, text(kind.equals("learned") ? of.getFirst().title() : capital(kind) + " " + keys(of), 300)));
            }).collect(toImmutableList());
            String id = "recap:" + day.day();
            return Optional.of(new Recap(id, "Today", now.toEpochMilli(), lines, carry(id, open, view)));
        }
        return due.week().map(week -> {
            List<RecapLine> lines = Stream.of(new RecapLine("shipped", "Shipped " + week.shipped()), new RecapLine("unblocked", "Unblocked " + week.unblocked()),
                    new RecapLine("closed", "Closed " + week.closed())).filter(line -> !line.text().endsWith(" 0")).collect(toImmutableList());
            String id = "recap:week:" + week.from();
            return new Recap(id, "This week", now.toEpochMilli(), lines, carry(id, open, view));
        });
    }

    /**
     * The recap's one button: carry today's open picks to tomorrow, as the Mac's recap does, or Got it when nothing is open. The carry
     * keeps which picks it set aside, so Undo puts back exactly those.
     */
    private static Option carry(String id, List<String> open, AgendaView view)
    {
        if (open.isEmpty()) {
            return hide(id, "Got it");
        }
        String named = open.size() == 1 ? view.items().stream().filter(item -> item.ref().equals(open.getFirst())).findFirst()
                .flatMap(item -> item.target().number().map(number -> "#" + number)).orElse("1 pick") : open.size() + " picks";
        return new Option("carry", text("Carry " + named + " to tomorrow", 200), "Carried to tomorrow", Optional.empty(), true, false, Optional.of(new Carry(id, open, true)));
    }

    private static String keys(List<AgendaRecaps.Line> lines)
    {
        List<String> named = lines.stream().map(line -> numbered(line.subject()).map(ref -> "#" + ref.number()).orElse(line.title())).limit(3).toList();
        String joined = named.size() == 1 ? named.getFirst() : String.join(", ", named.subList(0, named.size() - 1)) + " and " + named.getLast();
        return lines.size() > named.size() ? joined + " and " + (lines.size() - named.size()) + " more" : joined;
    }

    /** A finished item as one line, with the effort facts the Mac's tooltip names. */
    private Line line(AgendaRecaps.Line line)
    {
        String what = switch (line.kind()) {
            case "shipped" -> "Merged " + line.subject() + " · " + line.title();
            case "unblocked" -> "Unblocked " + line.subject() + " · " + line.title();
            case "closed" -> "Closed " + line.title();
            default -> line.title();
        };
        Optional<String> fact = line.facts().filter(_ -> line.kind().equals("shipped") || line.kind().equals("unblocked")).map(facts -> line.kind().equals("shipped")
                ? plural(facts.daysOpen(), "day") + ", " + plural(facts.rounds(), "review round") + (facts.repairs() > 0 ? ", " + plural(facts.repairs(), "check") + " fixed" : "")
                : plural(facts.daysOpen(), "day") + " open, " + plural(facts.rounds(), "commit") + " you reviewed");
        Optional<Subject> subject = numbered(line.subject()).filter(ref -> stored(ref.repo(), ref.number()).isPresent())
                .map(ref -> pull(ref.repo(), ref.number(), Optional.empty()));
        return new Line(line.kind(), text(what, 600), fact.map(value -> text(value, 200)), subject);
    }

    // ---- Start now ---------------------------------------------------------------------------------------------------------------------

    /** Today's current open pick, with the step its button takes as the Mac's pick card takes it. */
    private Focus focus(AgendaView.Item item, AgendaView view)
    {
        AgendaTarget target = item.target();
        boolean pull = target.kind() == AgendaTarget.Kind.PULL && target.workspaceId().isPresent();
        Option opens = new Option("open", "Open", "Opened", Optional.empty(), false, true, Optional.empty());
        Option button = opens;
        String icon = "arrow-up-right";
        switch (item.action()) {
            case "start" -> {
                if (ItemTaskStarter.SOURCES.contains(AgendaRefs.kind(item.ref()))) {
                    button = new Option("start", "Start", "Task started", Optional.empty(), false, false, Optional.of(new Start(item.ref(), true)));
                    icon = "play";
                }
            }
            case "review", "re_review" -> {
                if (pull) {
                    String label = item.action().equals("review") ? "Review" : "Re-review";
                    button = new Option("review", label, label + " started", Optional.empty(), false, false,
                            Optional.of(new Review(target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow())));
                    icon = "eye";
                }
            }
            case "rerun" -> {
                if (pull) {
                    button = new Option("rerun", "Rerun checks", "Rerunning checks", Optional.empty(), false, false,
                            Optional.of(new Pull("rerun", target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow(), Optional.empty())));
                    icon = "refresh-cw";
                }
            }
            case "reply" -> {
                button = new Option("open", "Reply", "Opened", Optional.empty(), false, true, Optional.empty());
                icon = "message-square-reply";
            }
            // As on the Mac's card, a change to merge or a draft to mark ready opens.
            default -> {}
        }
        String why = Optional.ofNullable(view.reads().get(item.ref())).map(EventRead::why).orElse(item.why());
        return new Focus("pick:" + item.ref(), kindOf(item), subject(item), item.at().orElse(view.generatedAt()).toEpochMilli(), text(item.title(), 2000), text(why, 600),
                button, icon);
    }

    private Pick pick(AgendaView.Item item)
    {
        String kind = switch (item.target().kind()) {
            case PULL -> "PR";
            case ISSUE -> "Issue";
            case JIRA -> "Jira";
            case WORK -> "Work item";
            case TASK, REVIEW -> "Task";
        };
        return new Pick("pick:" + item.ref(), kind, Optional.of(subject(item)), text(item.title(), 2000), text(item.why(), 600), item.upNextOf().isPresent());
    }

    /** What the Mac's pick badge says: what an ask wants of the user, or else why it was picked. */
    private static String kindOf(AgendaView.Item item)
    {
        return switch (item.reason()) {
            case "asked" -> item.action().equals("re_review") ? "Re-review" : item.action().equals("review") ? "Review requested" : "Asked";
            case "unfinished" -> "Unfinished";
            case "focus" -> "Focus";
            default -> "Explore";
        };
    }

    private static Option done(String id)
    {
        return new Option("done", "Done", "Done", Optional.empty(), true, false,
                Optional.of(new Mark(ImmutableList.of(id.substring("pick:".length())), Optional.of(AgendaDay.Mark.DONE))));
    }

    /** Got it on a pick, as the Mac's own: quiet until something newer happens on it. */
    private static Option gotIt(String id)
    {
        return new Option("dismiss", "Got it", "Got it", Optional.empty(), true, false, Optional.of(new GotIt(id.substring("pick:".length()), true)));
    }

    private static Option dismiss(String id)
    {
        return hide(id, "Dismiss");
    }

    private static Option hide(String id, String label)
    {
        return new Option("dismiss", label, label.equals("Dismiss") ? "Dismissed" : label, Optional.empty(), true, false, Optional.of(new Hide(id, true)));
    }

    // ---- Subjects ----------------------------------------------------------------------------------------------------------------------

    private Subject subject(AgendaView.Item item)
    {
        AgendaTarget target = item.target();
        return switch (target.kind()) {
            case PULL -> pull(target.repo().orElseThrow(), target.number().orElseThrow(), target.workspaceId());
            case ISSUE -> new Subject("issue", item.status().equals("done") ? "closed" : "open", text(target.repo().orElseThrow() + "#" + target.number().orElseThrow(), 512),
                    title(item.title()), target.workspaceId(), target.number(), Optional.empty(), Optional.empty());
            // A ticket without its key, and a work item, are named by their title already.
            case JIRA -> new Subject("issue", "open", text(item.where().orElse(item.title()), 512), item.where().flatMap(_ -> title(item.title())), target.workspaceId(),
                    Optional.empty(), Optional.empty(), Optional.empty());
            case WORK -> new Subject("issue", "open", text(item.title(), 512), Optional.empty(), target.workspaceId(), Optional.empty(), Optional.empty(), target.id());
            case TASK -> target.id().flatMap(CompanionHomeReader::taskId).flatMap(tasks::find)
                    .map(task -> taskSubject(task, switch (task.state().name()) {
                        case "OPEN" -> "waiting";
                        case "FAILED" -> "failed";
                        default -> "done";
                    }))
                    .orElse(new Subject("task", "done", text(item.title(), 512), Optional.empty(), target.workspaceId(), Optional.empty(), Optional.empty(), Optional.empty()));
            case REVIEW -> new Subject("task", "waiting", text(item.title(), 512), Optional.empty(), target.workspaceId(), Optional.empty(), Optional.empty(), Optional.empty());
        };
    }

    private Subject noticeSubject(AppNotice notice, String state)
    {
        return notice.pullRequest().flatMap(CompanionHomeReader::numbered).map(ref -> pull(ref.repo(), ref.number(), Optional.of(notice.workspaceId())))
                .orElseGet(() -> new Subject("task", state, text(notice.title(), 512), Optional.empty(), Optional.of(notice.workspaceId()), Optional.empty(),
                        Optional.of(notice.taskId()), Optional.empty()));
    }

    private static Subject taskSubject(AgentTask task, String state)
    {
        return new Subject("task", state, text(task.title(), 512), Optional.empty(), task.workspaceId(), Optional.empty(), Optional.of(task.id().toString()), Optional.empty());
    }

    private Subject pull(String repo, int number, Optional<String> workspaceId)
    {
        Optional<PullRequest> row = stored(repo, number);
        String state = row.map(pr -> pr.mergedAt() != null || "merged".equalsIgnoreCase(pr.state()) ? "merged" : "closed".equalsIgnoreCase(pr.state()) ? "closed"
                : pr.draft() ? "draft" : "open").orElse("open");
        return new Subject("pullRequest", state, text(repo + "#" + number, 512), row.flatMap(pr -> title(pr.title())), workspaceId, Optional.of(number), Optional.empty(),
                Optional.empty());
    }

    private static Optional<String> title(String value)
    {
        return Optional.of(value).filter(found -> !found.isBlank()).map(found -> text(found, 400));
    }

    private Optional<PullRequest> stored(String repo, int number)
    {
        return pullRequests.findIdByRepoAndNumber(repo, number).flatMap(pullRequests::findById);
    }

    private record Numbered(String repo, int number) {}

    private static Optional<Numbered> numbered(String ref)
    {
        int at = ref.lastIndexOf('#');
        return at > 0 && ref.substring(at + 1).matches("\\d{1,9}") ? Optional.of(new Numbered(ref.substring(0, at), Integer.parseInt(ref.substring(at + 1)))) : Optional.empty();
    }

    private static boolean open(PullRequest pr)
    {
        return pr.mergedAt() == null && "open".equalsIgnoreCase(pr.state());
    }

    private static boolean displayable(String id)
    {
        return CompanionReadBounds.identity(id) && id.codePoints().noneMatch(Character::isWhitespace);
    }

    private static Optional<TaskId> taskId(String id)
    {
        try {
            return Optional.of(TaskId.valueOf(CompanionRequestContract.uuid(id)));
        }
        catch (IllegalArgumentException notATask) {
            return Optional.empty();
        }
    }

    // ---- Helpers -----------------------------------------------------------------------------------------------------------------------

    /** Puts the Assistant's pick first. */
    private static void recommend(List<Option> options, String id)
    {
        IntStream.range(0, options.size()).filter(index -> options.get(index).id().equals(id)).findFirst().ifPresent(at -> options.addFirst(options.remove(at)));
    }

    /** A card from a task notice or a waiting card, which Dismiss keeps off the phone's Home. */
    private static Card card(String id, String kind, Subject subject, String taskId, Optional<Long> deadline, Instant since, String verdict, Optional<String> command,
            List<Fact> facts, List<Option> options, List<String> context, Optional<Option> answer)
    {
        return card(id, kind, subject, Optional.of(taskId), deadline, Optional.of(since), verdict, command, facts, options, context, Optional.empty(), dismiss(id), answer);
    }

    private static Card card(String id, String kind, Subject subject, Optional<String> taskId, Optional<Long> deadline, Optional<Instant> since, String verdict,
            Optional<String> command, List<Fact> facts, List<Option> options, List<String> context, Optional<String> draft, Option dismiss, Optional<Option> answer)
    {
        return new Card(id, kind, subject, taskId.flatMap(CompanionHomeReader::taskId).map(TaskId::toString), deadline, since.map(Instant::toEpochMilli), text(verdict, 400),
                command.map(value -> text(value, 4096)), facts.stream().limit(FACTS).collect(toImmutableList()), options.stream().limit(OPTIONS).collect(toImmutableList()),
                dismiss, context.stream().filter(line -> !line.isBlank()).limit(CONTEXT).map(line -> text(line, 1000)).collect(toImmutableList()),
                draft.map(value -> text(value, 4000)), answer);
    }

    private Optional<String> summary()
    {
        return areas.current().summary().map(String::strip).filter(value -> !value.isEmpty())
                .map(value -> text(Arrays.stream(value.split("\\s+")).limit(SUMMARY_WORDS).collect(joining(" ")), 400));
    }

    private Optional<JsonNode> json(String value)
    {
        try {
            JsonNode node = mapper.readTree(value);
            return node != null && node.isObject() ? Optional.of(node) : Optional.empty();
        }
        catch (IOException | RuntimeException notJson) {
            return Optional.empty();
        }
    }

    private static Optional<String> said(JsonNode fields, String name)
    {
        JsonNode value = fields.get(name);
        return value != null && value.isTextual() && !value.asText().isBlank() ? Optional.of(value.asText()) : Optional.empty();
    }

    private static Optional<String> tagged(List<String> lines, String tag)
    {
        return lines.stream().filter(line -> line.startsWith(tag)).findFirst().map(line -> line.substring(tag.length()).strip()).filter(value -> !value.isEmpty());
    }

    private static long millis(String value)
    {
        try {
            return Long.parseLong(value);
        }
        catch (NumberFormatException unreadable) {
            return 0;
        }
    }

    private static String stripped(String value)
    {
        String flat = value.strip();
        return flat.endsWith(".") ? flat.substring(0, flat.length() - 1) : flat;
    }

    private static String lowerFirst(String value)
    {
        return value.isEmpty() ? value : value.substring(0, 1).toLowerCase(Locale.ROOT) + value.substring(1);
    }

    private static String capital(String value)
    {
        return value.substring(0, 1).toUpperCase(Locale.ROOT) + value.substring(1);
    }

    private static String plural(long count, String noun)
    {
        return count + " " + noun + (count == 1 ? "" : "s");
    }
}
