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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.primitives.Longs;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.QuestionToolInput;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRecaps;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.agenda.AgendaService;
import io.github.shiftinglabs.shifting.app.agenda.AgendaView;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.agent.RunningTaskReader;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Act;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Anchor;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Ask;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.AskFinding;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Card;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Confirm;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.DayLine;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Decide;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Decided;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Fact;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Finding;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Findings;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Fix;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.GotIt;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Handled;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Held;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Hide;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Hold;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Home;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Later;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Mark;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Message;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Option;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Part;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Pick;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Pull;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.PullFacts;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Rate;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.ReplyInThread;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.RequestReview;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.ResolveFinding;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Restart;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.ResumeReview;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Review;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Row;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Start;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.StopTurn;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Stuck;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Subject;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Ticket;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Words;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.YourDay;
import io.github.shiftinglabs.shifting.app.discussion.HeldReply;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.home.CardThreads;
import io.github.shiftinglabs.shifting.app.home.HomeDecisions;
import io.github.shiftinglabs.shifting.app.home.PullDecisions;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.AppNoticeService;
import io.github.shiftinglabs.shifting.app.notices.HomeNotices;
import io.github.shiftinglabs.shifting.app.notices.ResultDigest;
import io.github.shiftinglabs.shifting.app.notices.ResultDigestService;
import io.github.shiftinglabs.shifting.app.notices.TaskWatchdog;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.pr.AttentionPullRequest;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemState;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemView;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemCloser;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemClosing;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import io.github.shiftinglabs.shifting.core.domain.CachedPrMetadata;
import io.github.shiftinglabs.shifting.core.domain.DelegatedPick;
import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.HomeDecision;
import io.github.shiftinglabs.shifting.core.domain.PrActivitySummary;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequest;
import io.github.shiftinglabs.shifting.core.hosting.HostingUrls;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import io.github.shiftinglabs.shifting.core.store.DelegatedPickStore;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.complete;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.fits;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.path;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static io.github.shiftinglabs.shifting.app.companion.CompanionTaskReader.firstSentence;
import static java.nio.charset.StandardCharsets.UTF_8;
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
    /** The option that asks the Assistant about a card in the phone user's words. */
    static final String ASK = "ask";
    // Every item of the waiting queue comes; the byte budget trims the tail first.
    private static final int CARDS = 100;
    private static final int ROWS = 20;
    private static final int PICKS = 12;
    private static final int WORK = 20;
    private static final int DECISIONS = 40;
    private static final int DAY_LINES = 6;
    private static final int LINKS = 6;
    private static final int FINDINGS = 10;
    private static final int MESSAGES = 6;
    private static final int FACTS = 3;
    private static final int OPTIONS = 3;
    private static final int CONTEXT = 6;
    private static final int PARTS = 12;
    private static final int PEOPLE = 6;
    private static final int COMMITS = 5;
    private static final int CHECKS = 6;
    private static final Set<String> SIZES = ImmutableSet.of("S", "M", "L", "XL");
    // A question the reviewer has not answered in this long is no longer shown as being answered.
    private static final Duration REPLY_WAIT = Duration.ofMinutes(10);
    private static final Pattern FENCED = Pattern.compile("```[^\\n]*\\n(.*?)\\n?```", Pattern.DOTALL);
    private static final Map<String, String> LEADS = ImmutableMap.of("shipped", "Merged", "unblocked", "Review merged", "learned", "Learned", "closed", "Closed");
    // Claude's request is its tool's input, after this sentence when it would leave the sandbox.
    private static final String OUTSIDE = "Runs outside Claude's filesystem sandbox with host file access.\n";
    private static final Pattern DELETES = Pattern.compile("(?:^|[\\s;&|(])(?:rm|rmdir|unlink|shred)\\s|\\bgit\\s+clean\\b|\\s-delete\\b");
    private static final Pattern QUIET = Pattern.compile("^Quiet (\\d+ min)(?: · last: (.+))?$");
    private static final Pattern LONG_RUN = Pattern.compile(" has run (\\d+ min)");
    private static final int USUAL_REVIEWS = 20;
    private static final int PAGE = 1024;
    private static final Pattern LOGIN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,49}");
    private static final Set<String> REVIEWED = ImmutableSet.of("APPROVED", "CHANGES_REQUESTED", "COMMENTED", "DISMISSED");

    private final AgendaService agenda;
    private final AgendaRecaps recaps;
    private final HomeDecisions log;
    private final CardThreads threads;
    private final HomeNotices notices;
    private final ResultDigestService digests;
    private final ReviewFixService reviewFixes;
    private final AgentApprovalStore approvals;
    private final DelegatedPickStore delegated;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final RunningTaskReader running;
    private final IssueDevelopmentStore issueTasks;
    private final JiraIssueTaskStore jiraTasks;
    private final AgentReviewStore reviewStore;
    private final WorkItemStore workItems;
    private final TaskWatchdog watchdog;
    private final CompanionTaskReader taskReader;
    private final PullRequestService pullService;
    private final PullRequestStore pullRequests;
    private final PrDetailStore details;
    private final WorkspaceStore workspaces;
    private final HostingIdentityStore identities;
    private final CredentialService credentials;
    private final WorkItemCloser closer;
    private final PullDecisions pullDecisions;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionHomeReader(AgendaService agenda, AgendaRecaps recaps, HomeDecisions log, CardThreads threads, HomeNotices notices, ResultDigestService digests,
            ReviewFixService reviewFixes, AgentApprovalStore approvals, DelegatedPickStore delegated, AgentTaskStore tasks, AgentTurnStore turns, RunningTaskReader running,
            IssueDevelopmentStore issueTasks, JiraIssueTaskStore jiraTasks, AgentReviewStore reviewStore, WorkItemStore workItems, TaskWatchdog watchdog,
            CompanionTaskReader taskReader, PullRequestService pullService, PullRequestStore pullRequests, PrDetailStore details, WorkspaceStore workspaces,
            HostingIdentityStore identities, CredentialService credentials, WorkItemCloser closer, PullDecisions pullDecisions, ObjectMapper mapper,
            Clock clock)
    {
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.recaps = requireNonNull(recaps, "recaps is null");
        this.log = requireNonNull(log, "log is null");
        this.threads = requireNonNull(threads, "threads is null");
        this.notices = requireNonNull(notices, "notices is null");
        this.digests = requireNonNull(digests, "digests is null");
        this.reviewFixes = requireNonNull(reviewFixes, "reviewFixes is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.delegated = requireNonNull(delegated, "delegated is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.running = requireNonNull(running, "running is null");
        this.issueTasks = requireNonNull(issueTasks, "issueTasks is null");
        this.jiraTasks = requireNonNull(jiraTasks, "jiraTasks is null");
        this.reviewStore = requireNonNull(reviewStore, "reviewStore is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.watchdog = requireNonNull(watchdog, "watchdog is null");
        this.taskReader = requireNonNull(taskReader, "taskReader is null");
        this.pullService = requireNonNull(pullService, "pullService is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.details = requireNonNull(details, "details is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.identities = requireNonNull(identities, "identities is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.closer = requireNonNull(closer, "closer is null");
        this.pullDecisions = requireNonNull(pullDecisions, "pullDecisions is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Home home()
    {
        Derived derived = derive();
        List<Card> cards = new ArrayList<>(derived.cards().stream().limit(CARDS).toList());
        List<Pick> picks = new ArrayList<>(derived.picks().stream().limit(PICKS).toList());
        List<Row> rows = new ArrayList<>(derived.rows().stream().limit(ROWS).toList());
        List<Handled> work = new ArrayList<>(derived.work().stream().limit(WORK).toList());
        List<Decided> decisions = new ArrayList<>(derived.decisions().stream().limit(DECISIONS).toList());
        while (true) {
            Home home = new Home(2, derived.now().toEpochMilli(), derived.view().day(), cards, picks, derived.done(), derived.tomorrow(), derived.yourDay(), rows, work,
                    decisions);
            if (fits(mapper, home)) {
                return home;
            }
            // Finished history goes first, then the queues' tails, and the Decide queue's last.
            if (!decisions.isEmpty()) {
                decisions.removeLast();
            }
            else if (!work.isEmpty()) {
                work.removeLast();
            }
            else if (!picks.isEmpty()) {
                picks.removeLast();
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

    /** What the card, pick, row or day with this id offers now, its Dismiss included; empty once it is gone. */
    Optional<List<Option>> offered(String id)
    {
        Optional<List<Option>> shown = Optional.ofNullable(derive().offered().get(id));
        if (shown.isEmpty() && id.startsWith("decision:")) {
            // The phone may answer a decision it knows only from its snapshot, which lists every waiting card, so it is found by itself.
            return decision(id.substring("decision:".length()), Optional.empty()).filter(card -> !clearedApproval(card.id())).map(CompanionHomeReader::offered);
        }
        return shown;
    }

    /** Whether this card's question is being read again, since its pull request moved after it was asked. */
    boolean checking(String id)
    {
        return notices.listed().stream().anyMatch(notice -> id.equals("notice:" + notice.id()) && notice.check().filter(AppNotice.Check::running).isPresent());
    }

    /** Keeps a card off Home, or brings it back; a notice's card is cleared as its notice, so the Mac's window drops it too. */
    void setHidden(String id, boolean hidden)
    {
        if (hidden) {
            String key = derive().keys().getOrDefault(id, id);
            pullDecisions.dismissRest(key, id);
            notices.clear(key, Optional.of(id).filter(card -> !card.equals(key)));
        }
        else {
            notices.restore(id);
        }
    }

    /** Got it on a pick or a queue item, or its Undo, with what it stood for on its pull request. */
    AgendaView seen(String ref, boolean seen)
    {
        String key = PullDecisions.WAIT + ref;
        if (seen) {
            pullDecisions.dismissRest(key, key);
            return agenda.gotIt(ref);
        }
        notices.restore(key);
        return agenda.undoGotIt(ref);
    }

    /** What a fix says of the open question its task had. */
    Optional<String> questionNote(String ref)
    {
        return pullDecisions.questionNote(ref, Optional.empty());
    }

    /** Whether the approval this decision card asks about was cleared, here or on the Mac. */
    private boolean clearedApproval(String cardId)
    {
        String notice = "approval:" + cardId.substring("decision:".length());
        return notices.cleared().stream().anyMatch(key -> key.equalsIgnoreCase(notice) || key.equalsIgnoreCase("passive:" + notice));
    }

    /**
     * @param keys each card's key as the Mac's own Home names it, which its asks name as the card the user saw
     * @param logged what each card, pick and day is, as the decision log keeps it
     */
    private record Derived(Instant now, AgendaView view, List<Card> cards, List<Pick> picks, int done, int tomorrow, Optional<YourDay> yourDay, List<Row> rows,
            List<Handled> work, List<Decided> decisions, Map<String, List<Option>> offered, Map<String, String> keys, Map<String, Logged> logged) {}

    /** What a decision on a card was about, for the log: the question or verdict, the item's key, and the options in order. */
    record Logged(String verdict, String key, List<String> options) {}

    private Derived derive()
    {
        Instant now = clock.instant();
        AgendaView view = agenda.today(Optional.empty());
        Set<String> hidden = notices.cleared();
        Set<String> held = ImmutableSet.copyOf(view.heldNotices());
        List<AppNotice> current = notices.listed().stream()
                .filter(notice -> notice.expiresAt().filter(at -> !at.isAfter(now)).isEmpty() && !held.contains(notice.id()))
                .collect(toImmutableList());
        List<Card> cards = new ArrayList<>();
        Map<String, String> keys = new LinkedHashMap<>();
        Set<String> carded = new HashSet<>();
        Set<String> stuckShown = new HashSet<>();
        List<RunningTask> working = running.current();
        List<PullDecisions.PullDecision> pulls = pullDecisions.decide(view, current, working);
        for (AppNotice notice : current) {
            Optional<PullDecisions.PullDecision> leads = pulls.stream().filter(decision -> decision.lead().filter(notice.id()::equals).isPresent()).findFirst();
            card(notice, leads.flatMap(PullDecisions.PullDecision::also)).filter(card -> !hidden.contains(card.id())).ifPresent(card -> {
                keys.put(card.id(), notice.id());
                cards.add(linked(card, links(Optional.of(notice.taskId()), notice.pullRequest(), notice.workItemId(), Optional.of(notice.workspaceId()), card.subject())));
                if (card.kind().equals("stuck")) {
                    stuckShown.add(notice.taskId());
                }
            });
        }
        // One card per pull request, as on the Mac. A request that shows no card here speaks for none of the others.
        Set<String> behind = pulls.stream()
                .filter(decision -> decision.lead().filter(lead -> !lead.startsWith(PullDecisions.WAIT) && !keys.containsValue(lead)).isEmpty())
                .flatMap(decision -> Stream.concat(decision.covered().stream(), decision.held().stream())).collect(toImmutableSet());
        cards.removeIf(card -> behind.contains(keys.get(card.id())));
        // Decide holds the Mac's waiting queue as its own Decide does. An item whose offer an agent is already at work on stays out until that
        // work is done.
        Map<String, AttentionPullRequest> attention = view.waiting().isEmpty() ? ImmutableMap.of() : attention();
        List<Card> queue = new ArrayList<>();
        for (AgendaView.Waiting waiting : queueOrder(view.waiting())) {
            AgendaView.Item item = waiting.item();
            Optional<EventRead> read = Optional.ofNullable(view.reads().get(item.ref()));
            Optional<String> pull = pullKey(item.target());
            if (!item.status().equals("open") && !item.status().equals("fyi") || behind.contains(PullDecisions.WAIT + item.ref())
                    || read.filter(found -> underWay(item, found, working)).isPresent()) {
                continue;
            }
            carded.add(item.ref());
            Card card = queued(waiting, read, pull.map(attention::get), view.calendar(), now);
            if (!hidden.contains(card.id())) {
                keys.put(card.id(), card.id());
                queue.add(card);
            }
        }
        // Where the branch stands waits behind what anyone asks of the pull request, and behind an agent at work on it.
        Set<String> asked = Stream.concat(
                pulls.stream().filter(decision -> decision.lead().filter(lead -> Stream.concat(cards.stream(), queue.stream())
                        .anyMatch(card -> keys.getOrDefault(card.id(), "").equals(lead) && card.kind().equals("fyi"))).isEmpty()).map(PullDecisions.PullDecision::pull),
                working.stream().filter(CompanionHomeReader::busy).flatMap(task -> task.pullRequestNumber().stream()
                        .mapToObj(number -> task.repository().toLowerCase(Locale.ROOT) + "#" + number))).collect(toImmutableSet());
        for (Card card : needs(now)) {
            Optional<String> pull = numbered(card.id().substring("needs:".length())).map(ref -> AgendaRefs.pull(ref.repo(), ref.number()));
            if (asked.contains(card.id().substring("needs:".length()).toLowerCase(Locale.ROOT))) {
                continue;
            }
            // A conflict's card offers only the pull request; its queue card already leads with Fix, so a second card would only repeat it.
            if (card.options().isEmpty() && pull.filter(carded::contains).isPresent()) {
                continue;
            }
            if (!hidden.contains(card.id())) {
                keys.put(card.id(), card.id());
                cards.add(card);
            }
        }
        // Work whose linked pull requests and tasks are done, and whose close rule asks first, asks here as on the Mac's Decide.
        for (WorkItemView item : closer.waiting()) {
            closeCard(item).filter(card -> !hidden.contains(card.id())).ifPresent(card -> {
                keys.put(card.id(), card.id());
                cards.add(card);
            });
        }
        // The phone orders Decide itself. Here the agents' cards come first, then people, the user's own work and news, so the byte budget
        // trims news, then the user's work, before anything an agent waits on.
        Predicate<Card> news = card -> card.kind().equals("fyi");
        List<Card> ordered = Stream.of(cards.stream().filter(news.negate()), queue.stream().filter(news.negate()), cards.stream().filter(news), queue.stream().filter(news))
                .flatMap(each -> each).filter(card -> displayable(card.id())).collect(toImmutableList());
        Map<String, List<Option>> offered = new LinkedHashMap<>();
        Map<String, Logged> logged = new LinkedHashMap<>();
        List<Card> threaded = new ArrayList<>();
        for (Card card : ordered) {
            String key = keys.get(card.id());
            offered.put(card.id(), Stream.concat(offered(card).stream(), Stream.concat(Stream.of(ask(card, key)), findingOptions(card).stream())).collect(toImmutableList()));
            logged.put(card.id(), new Logged(card.verdict(), card.subject().ref(), card.options().stream().map(Option::label).collect(toImmutableList())));
            threaded.add(shown(card, threads.find(about(card, key).orElse(key))));
        }

        List<Row> rows = rows(working, stuckShown);
        rows.forEach(row -> row.stuck().flatMap(Stuck::action).ifPresent(action -> offered.put(row.id(), ImmutableList.of(action))));

        // Today is the Mac's Today: its picks, an open one the queue holds answered there.
        Set<String> waiting = view.waiting().stream().map(entry -> entry.item().ref()).collect(toImmutableSet());
        List<AgendaView.Item> listed = view.items().stream()
                .filter(item -> !item.status().equals("fyi") && !item.status().equals("seen") && !(item.status().equals("open") && waiting.contains(item.ref())))
                .collect(toImmutableList());
        List<Pick> picks = listed.stream().filter(item -> item.status().equals("open") && displayable("pick:" + item.ref()))
                .map(item -> pick(item, view)).collect(toImmutableList());
        for (Pick pick : picks) {
            offered.put(pick.id(), Stream.of(Optional.of(pick.primary()).filter(primary -> primary.act().isPresent()), Optional.of(mark(pick.id(), "tomorrow")),
                    Optional.of(mark(pick.id(), "less")), Optional.of(ask(pick)))
                    .flatMap(Optional::stream).collect(toImmutableList()));
            logged.put(pick.id(), new Logged(pick.title(), pick.subject().ref(), ImmutableList.of(pick.primary().label(), "Tomorrow", "Less like this")));
            keys.put(pick.id(), pick.id());
        }

        int done = (int) listed.stream().filter(item -> item.status().equals("done")).count();
        int tomorrow = (int) listed.stream().filter(item -> item.status().equals("tomorrow") || item.status().equals("less")).count();
        Optional<YourDay> yourDay = picks.isEmpty() && done + tomorrow > 0 ? Optional.of(yourDay(view, listed)) : Optional.empty();
        yourDay.ifPresent(day -> offered.put(day.id(), ImmutableList.of(rate("worth.up", Optional.of(true)), rate("worth.down", Optional.of(false)),
                rate("worth.clear", Optional.empty()))));

        List<HomeDecision> recent = log.recent();
        List<Handled> work = listed.stream().filter(item -> !item.status().equals("open"))
                .sorted(Comparator.comparing((AgendaView.Item item) -> item.doneAt().orElse(Instant.EPOCH)).reversed())
                .map(item -> handled(item, recent)).collect(toImmutableList());
        List<Decided> decisions = recent.stream().filter(decision -> !decision.card().startsWith("pick:") && !decision.card().startsWith("day:"))
                .map(CompanionHomeReader::decided).collect(toImmutableList());
        return new Derived(now, view, threaded, picks.stream().map(pick -> withThread(pick, threads.find(about(pick)))).collect(toImmutableList()), done, tomorrow,
                yourDay, rows, work, decisions, offered, keys, logged);
    }

    /**
     * Asks to close a work item's issue or ticket: what it closes, the pull requests that finished it, and Close or Not now; Try again after
     * a failed close.
     */
    private static Optional<Card> closeCard(WorkItemView item)
    {
        Optional<WorkItemClosing> found = item.closing();
        Optional<GoalItemView> source = item.links().stream().filter(link -> link.kind() == GoalItemKind.ISSUE || link.kind() == GoalItemKind.JIRA).findFirst();
        if (found.isEmpty() || source.isEmpty()) {
            return Optional.empty();
        }
        WorkItemClosing closing = found.orElseThrow();
        GoalItemView ticket = source.orElseThrow();
        boolean jira = ticket.kind() == GoalItemKind.JIRA;
        String key = text(ticket.key(), 512);
        Optional<Integer> number = jira ? Optional.empty() : number(ticket.key());
        Subject subject = new Subject(jira ? "jira" : "issue", "open", key, Optional.of(text(item.title(), 2000)), Optional.empty(), Optional.of(item.workspaceId()),
                number, Optional.empty(), Optional.of(item.id()), Optional.empty());
        List<Subject> pulls = item.links().stream().filter(link -> link.kind() == GoalItemKind.PULL_REQUEST).limit(3)
                .map(link -> new Subject("pullRequest", link.state() == GoalItemState.MERGED ? "merged" : link.state() == GoalItemState.ENDED ? "closed" : "open",
                        text(link.key(), 512), Optional.of(text(link.title(), 2000)), Optional.empty(), Optional.empty(), number(link.key()), Optional.empty(), Optional.empty(),
                        Optional.empty()))
                .collect(toImmutableList());
        String status = closing.rule().status().orElse("Done");
        boolean failed = closing.stage() == WorkItemClosing.Stage.FAILED;
        String verdict = failed ? text(closing.detail(), 400) : jira ? "Move " + closing.source() + " to " + status + "? Its linked work is done."
                : "Close " + closing.source() + "? Its linked work is done.";
        String label = failed ? "Try again" : jira ? "Move to " + status : "Close " + closing.source();
        Option close = new Option("close", text(label, 200), jira ? "Moved to " + status : "Closed", Optional.empty(), false,
                Optional.of(new CompanionHomeContract.CloseWork(item.workspaceId(), item.id(), true)));
        Option later = new Option("later", "Not now", "Not now", Optional.empty(), false, Optional.of(new CompanionHomeContract.CloseWork(item.workspaceId(), item.id(), false)));
        return Optional.of(new Card("close:" + item.id(), "close", subject, pulls, Optional.empty(), Optional.empty(), Optional.empty(), verdict, Optional.empty(),
                ImmutableList.of(), ImmutableList.of(close, later), Optional.empty(), ImmutableList.of(), Optional.empty(), Optional.empty(), Optional.empty(),
                ImmutableList.of(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(),
                Optional.empty()));
    }

    private static Optional<Integer> number(String key)
    {
        int hash = key.lastIndexOf('#');
        try {
            return hash < 0 ? Optional.empty() : Optional.of(Integer.parseInt(key.substring(hash + 1))).filter(value -> value > 0);
        }
        catch (NumberFormatException notNumbered) {
            return Optional.empty();
        }
    }

    /** What the card, pick or day with this id is about, for the decision log; empty once it is gone. */
    Optional<Logged> logged(String id)
    {
        return Optional.ofNullable(derive().logged().get(id));
    }

    /**
     * Asking about a card: its words go to the Assistant conversation about the card's item, with that item as what is on screen and the
     * card itself among the cards, as the Mac's own card asks, so a short "fix it" means what the card asks. Every card about the same pull
     * request or task shares that conversation, so words sent from one are still there on the card the answer raises.
     */
    private static Option ask(Card card, String key)
    {
        Optional<String> onScreen = about(card, key);
        return new Option(ASK, "Ask", "Asked", Optional.empty(), false, Optional.of(new Ask(onScreen.orElse(key), ImmutableList.of(key), onScreen)));
    }

    private static Option ask(Pick pick)
    {
        return new Option(ASK, "Ask", "Asked", Optional.empty(), false, Optional.of(new Ask(about(pick), ImmutableList.of(pick.id()), Optional.of(about(pick)))));
    }

    /** The ref a card is about, as the Mac's card names it: the pick's item, the pull request, or else the task. */
    private static Optional<String> about(Card card, String key)
    {
        Subject subject = card.subject();
        return key.startsWith("pick:") ? Optional.of(key.substring("pick:".length()))
                : subject.kind().equals("pullRequest") ? Optional.of("pr:" + subject.ref().toLowerCase(Locale.ROOT)) : card.taskId().map(task -> "task:" + task);
    }

    private static String about(Pick pick)
    {
        return pick.id().substring("pick:".length());
    }

    /** A review card's findings: ask the reviewer about one, resolve it, or open it again, each named by the finding's label. */
    private static List<Option> findingOptions(Card card)
    {
        if (card.review().isEmpty()) {
            return ImmutableList.of();
        }
        String review = card.review().orElseThrow();
        return card.findings().stream().flatMap(finding -> Stream.of(
                new Option("finding.ask:" + finding.label(), "Ask the reviewer", "Asked the reviewer", Optional.empty(), false,
                        Optional.of(new AskFinding(review, finding.id(), finding.revision()))),
                new Option("finding.resolve:" + finding.label(), "Resolve", "Resolved", Optional.empty(), false,
                        Optional.of(new ResolveFinding(review, finding.id(), finding.version(), true))),
                new Option("finding.reopen:" + finding.label(), "Reopen", "Reopened", Optional.empty(), false,
                        Optional.of(new ResolveFinding(review, finding.id(), finding.version(), false)))))
                .collect(toImmutableList());
    }

    private static List<Option> offered(Card card)
    {
        return Stream.of(card.options().stream(), card.dismiss().stream(), card.answer().stream(), card.later().stream().map(Later::option))
                .flatMap(each -> each).collect(toImmutableList());
    }

    // ---- Cards from the task notices -------------------------------------------------------------------------------------------------

    /**
     * The card of a notice, when it shows one.
     *
     * @param also what the notice's pull request needs that its task was not asked yet, which goes with a Retry
     */
    private Optional<Card> card(AppNotice notice, Optional<String> also)
    {
        if (taskId(notice.taskId()).isEmpty()) {
            return Optional.of(untasked(notice));
        }
        if (notice.id().startsWith("approval:")) {
            return decision(notice.id().substring("approval:".length()), Optional.of(notice));
        }
        if (notice.id().startsWith("replies:")) {
            return held(notice);
        }
        return switch (notice.kind()) {
            case QUESTION -> notice.id().startsWith("question:") ? Optional.of(asked(notice)) : Optional.empty();
            case STUCK -> notice.turnId().map(turn -> stuck(notice, turn));
            case FAILURE, RECOVERY, CI_ATTENTION -> Optional.of(failed(notice, also));
            case QUEUE_PAUSED -> Optional.of(card("notice:" + notice.id(), "failed", noticeSubject(notice, "waiting"), notice.taskId(), Optional.empty(), notice.occurredAt(),
                    "Queued messages are paused.", Optional.empty(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(notice.message()), Optional.empty()));
            case TURN_FINISHED -> AppNoticeService.reaches(notice) || notice.reviewId().isPresent() ? result(notice) : Optional.empty();
            case APPROVAL, NEXT_WORK -> Optional.empty();
        };
    }

    /**
     * A notice that names no task: a rule ready to move up, an offer to decide more for the user, a question an artifact missed, or what a
     * rule did. Its words show, with Dismiss, as the Mac's own card answers it. Its id is a name derived from the notice's, whose shape the
     * phone may not take.
     */
    private static Card untasked(AppNotice notice)
    {
        String id = "notice:" + UUID.nameUUIDFromBytes(notice.id().getBytes(UTF_8));
        Subject subject = new Subject("task", "waiting", text(notice.title(), 512), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());
        List<String> context = notice.kind() == AppNotice.Kind.QUESTION ? ImmutableList.of("Answer it in Shifting on the Mac.") : ImmutableList.of();
        return card(id, "fyi", subject, Optional.empty(), Optional.empty(), Optional.of(notice.occurredAt()), notice.message(), Optional.empty(), ImmutableList.of(),
                ImmutableList.of(), context, Optional.empty(), dismiss(id), Optional.empty());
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
            return Optional.of(asking(card.requestedPermissions().contains(ProviderApprovalRequest.QUESTION_TOOL)
                    ? question(id, approval, card, agent, subject, taskId, pick)
                    : approval(id, approval, card, agent, subject, taskId, pick), agent, task.orElseThrow().title()));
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
        // Shifting's own tools: the words are what gets sent, so the card shows them, and no line in them is read as a fact.
        boolean sends = card.kind() == ProviderApprovalRequest.Kind.TOOL && input.isEmpty();
        List<String> lines = sends ? ImmutableList.of() : detail.lines().toList();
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
                case ALLOW_ONCE -> new Option("allowOnce", "Allow once", "Allowed once", confirm, false,
                        Optional.of(new Decide(approvalId, true, false, ImmutableMap.of())));
                case ALLOW_FOR_TASK -> new Option("allowForTask", "Allow for this task", "Allowed for this task", confirm, false,
                        Optional.of(new Decide(approvalId, true, true, ImmutableMap.of())));
                case DENY -> new Option("deny", "Deny", "Denied", Optional.of(new Confirm(agent + " stops before this step and asks how to go on.", "Deny")), false,
                        Optional.of(new Decide(approvalId, false, false, ImmutableMap.of())));
            });
        }
        // The Assistant's own pick for this card goes first.
        pick.filter(found -> found.pick() == DelegatedPick.Pick.ALLOW).ifPresent(_ -> recommend(options, "allowOnce"));
        List<String> context = sends ? sentWords(detail)
                : Stream.of(why.filter(value -> !verdict.contains(lowerFirst(stripped(value)))), Optional.of(card.title()).filter(title -> !title.equals(verdict)))
                .flatMap(Optional::stream).toList();
        return card(id, "approval", subject, taskId, Optional.of(approval.request().expiresAt().toEpochMilli()), approval.request().requestedAt(), verdict, command,
                facts, options, context, Optional.empty());
    }

    /** What a card would send, in as many context lines as it takes; words past the last one are named as left out, never dropped silently. */
    private static List<String> sentWords(String detail)
    {
        ImmutableList.Builder<String> lines = ImmutableList.builder();
        String rest = detail.strip();
        for (int line = 1; line < CONTEXT && !rest.isEmpty(); line++) {
            String piece = text(rest, 1000);
            int paragraph = piece.lastIndexOf('\n');
            if (piece.length() < rest.length() && paragraph > 0) {
                piece = piece.substring(0, paragraph);
            }
            lines.add(piece);
            rest = rest.substring(piece.length()).strip();
        }
        return rest.isEmpty() ? lines.build() : lines.add("There is more. Read all of it in the conversation before you allow it.").build();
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
                options.add(new Option("choice." + index, text(label, 200), text("Answered: " + label, 200), Optional.empty(), false,
                        Optional.of(new Decide(approvalId, true, false, ImmutableMap.of(only.question(), label)))));
            }
            pick.filter(found -> found.pick() == DelegatedPick.Pick.ANSWER).ifPresent(found -> Optional.ofNullable(found.answers().get(only.question()))
                    .flatMap(answer -> IntStream.range(0, offered.size()).filter(index -> offered.get(index).label().equals(answer)).boxed().findFirst())
                    .ifPresent(index -> recommend(options, "choice." + index)));
        }
        List<String> context = options.size() > OPTIONS ? ImmutableList.of((options.size() - OPTIONS) + " more answers on the Mac") : ImmutableList.of();
        Option words = new Option("answer", "Answer", "Answered", Optional.empty(), false,
                Optional.of(new Decide(approvalId, true, false, ImmutableMap.of(only.question(), ""))));
        return card(id, "question", subject, taskId, deadline, approval.request().requestedAt(), only.question(), Optional.empty(), ImmutableList.of(), options,
                context, Optional.of(words));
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
            options.add(new Option("choice." + index, text(label, 200), text("Answered: " + label, 200), Optional.empty(), false,
                    Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.of(label)))));
        }
        delegated.find(notice.id()).filter(found -> found.pick() == DelegatedPick.Pick.ANSWER).ifPresent(found -> IntStream.range(0, source.size())
                .filter(index -> found.answers().containsValue(source.get(index))).boxed().findFirst()
                .ifPresent(index -> recommend(options, "choice." + index)));
        Option words = new Option("answer", "Answer", "Answered", Optional.empty(), false,
                Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.empty())));
        Card card = card(id, "question", noticeSubject(notice, "waiting"), notice.taskId(), Optional.empty(), notice.occurredAt(), notice.message(), Optional.empty(),
                ImmutableList.of(), options, notice.report().flatMap(AssistantReport::assessment).filter(read -> !read.equals(notice.message())).stream().toList(),
                Optional.of(words));
        return tasks.find(TaskId.valueOf(notice.taskId())).map(task -> asking(card, RunningTask.agent(task.laneId()), task.title())).orElse(card);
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

    /** Stops the stuck turn and, once it has stopped, sends the task Shifting's own short follow-up saying why. */
    private static Option restart(String taskId, String turnId, String why)
    {
        return new Option("restart", "Restart from the last step", "Restarting", Optional.empty(), false, Optional.of(restarted(taskId, turnId, why)));
    }

    /** The same restart as a stuck row's one action, which sits beside the row's title and so says only Restart. */
    private static Option restartRow(String taskId, String turnId, String why)
    {
        return new Option("restart", "Restart", "Restarting", Optional.empty(), false, Optional.of(restarted(taskId, turnId, why)));
    }

    private static Restart restarted(String taskId, String turnId, String why)
    {
        Matcher quiet = QUIET.matcher(why);
        String words = "Continue where you left off; " + (quiet.matches() ? "the last step had no output for " + quiet.group(1) : "it looked stuck: " + stripped(why)) + ".";
        return new Restart(taskId, turnId, text(words, 1000));
    }

    private static Option stop(String taskId, String turnId)
    {
        return new Option("stop", "Stop this turn", "Stopped", Optional.of(new Confirm("Stops the task after the current command. Changes so far stay on the branch.", "Stop")),
                false, Optional.of(new StopTurn(taskId, turnId)));
    }

    /** Failed work, and the way forward the Mac's own card offers: retry a turn, re-review, or fix or rerun failing checks. */
    private Card failed(AppNotice notice, Optional<String> also)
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
            options.add(new Option("rereview", "Re-review", "Re-review started", Optional.empty(), false, Optional.of(new ResumeReview(notice.reviewId().orElseThrow()))));
        }
        else if (taskEnded(notice)) {
            verdict = "The task failed and has ended.";
            context.add(notice.message());
        }
        else {
            verdict = "The last turn failed: " + notice.message();
            options.add(new Option("retry", "Retry", "Retried", Optional.empty(), false,
                    Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.of("Try again." + also.map(words -> "\n\n" + words).orElse(""))))));
        }
        return card("notice:" + notice.id(), "failed", noticeSubject(notice, "failed"), notice.taskId(), Optional.empty(), notice.occurredAt(), verdict, Optional.empty(),
                pull.map(CompanionHomeReader::pullFacts).orElse(ImmutableList.of()), options, context, Optional.empty());
    }

    /** Fix the failing checks through the task, in the words the Mac's Let Shifting fix CI sends, or run them again. */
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
                new Option("fixChecks", "Ask " + agent + " to fix it", "Fix requested", Optional.empty(), false,
                        Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.of(words)))),
                new Option("rerunChecks", "Rerun failed checks", "Rerunning " + plural(failing.size(), "check"), Optional.empty(), false,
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
                new Option("post", "Post now", "Replies posted", Optional.empty(), false, Optional.of(new Held(notice.workspaceId(), notice.taskId(), true))),
                new Option("keep", "Don’t post", "Kept back", Optional.empty(), false, Optional.of(new Held(notice.workspaceId(), notice.taskId(), false))));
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
        Optional<Instant> submitted = submittedReview(digest);
        Subject subject = noticeSubject(notice, "done");
        String verdict = firstSentence(reported(notice, digest));
        List<Option> options = new ArrayList<>();
        List<Fact> facts = new ArrayList<>();
        pull.ifPresent(found -> facts.addAll(pullFacts(found)));
        String kind = pull.filter(ResultDigest.Pull::draft).isPresent() ? "draft" : "delivered";
        List<Finding> listed = ImmutableList.of();
        boolean findingsWait = false;
        if (notice.reviewId().isPresent() && submitted.isEmpty()) {
            String reviewId = notice.reviewId().orElseThrow();
            List<ResultDigest.Finding> open = review.map(read -> read.findings().stream().filter(finding -> !finding.outdated()).toList()).orElse(ImmutableList.of());
            kind = "review";
            listed = findings(reviewId);
            if (review.flatMap(ResultDigest.Review::currentHead).filter(head -> !head.equals(review.orElseThrow().reviewedHead())).isPresent()) {
                // On someone else's pull request, whether to review it again is the agenda's ask, which knows when its author answered, as on the Mac.
                if (review.flatMap(ResultDigest.Review::fixTask).isEmpty() && digest.flatMap(ResultDigest::pull).filter(ResultDigest.Pull::mine).isEmpty()) {
                    return Optional.empty();
                }
                kind = "outdated";
                options.add(new Option("rereview", "Re-review the new commits", "Re-review started", Optional.empty(), false, Optional.of(new ResumeReview(reviewId))));
            }
            else if (!open.isEmpty()) {
                findingsWait = true;
                List<String> labels = open.stream().map(ResultDigest.Finding::label).collect(toImmutableList());
                if (pull.filter(read -> !read.mine()).isPresent()) {
                    options.add(new Option("postFindings", "Post as review comments", "Posted", Optional.empty(), false,
                            Optional.of(new Findings(reviewId, labels, false))));
                }
                if (review.flatMap(ResultDigest.Review::fixTask).isPresent() || pull.filter(ResultDigest.Pull::mine).isPresent()) {
                    options.add(new Option("fixFindings", open.size() == 1 ? "Fix the finding" : "Fix the " + open.size() + " findings", "Fix requested", Optional.empty(),
                            false, Optional.of(new Findings(reviewId, labels, true))));
                }
            }
        }
        // A quiet turn, such as an answered question, needs nothing from the user, but its review's open findings still do, as Decide on the Mac shows.
        if (!AppNoticeService.reaches(notice) && !findingsWait) {
            return Optional.empty();
        }
        if (notice.reviewId().isEmpty() && !taskEnded(notice)) {
            if (pull.filter(found -> !failing(found).isEmpty()).isPresent()) {
                return Optional.of(card(id, "failed", subject, notice.taskId(), Optional.empty(), notice.occurredAt(), resultVerdict(notice, digest), Optional.empty(), facts,
                        checkOptions(notice, pull.orElseThrow()), ImmutableList.of(verdict), Optional.empty()));
            }
            notice.report().flatMap(AssistantReport::offer).ifPresent(offer -> options.add(offer == AssistantReport.Offer.PUSH
                    ? new Option("push", "Push the branch", "Asked to push", Optional.empty(), false,
                            Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.of("Push this task's committed branch with push_task_branch."))))
                    : new Option("close", "Close the pull request", "Asked to close", Optional.of(new Confirm("This closes the task's pull request.", "Close it")), false,
                            Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.of("Close this task's pull request with close_task_pull_request."))))));
            pull.filter(found -> found.draft() && found.checks().stream().noneMatch(check -> check.state().equals("pending")))
                    .flatMap(found -> notice.pullRequest().flatMap(CompanionHomeReader::numbered))
                    .ifPresent(ref -> options.add(new Option("markReady", "Mark ready for review", "Marked ready", Optional.empty(), false,
                            Optional.of(new Pull("markReady", notice.workspaceId(), ref.repo(), ref.number(), Optional.empty())))));
            pull.filter(found -> !found.draft() && found.approvers().isEmpty()).flatMap(found -> notice.pullRequest().flatMap(CompanionHomeReader::numbered))
                    .flatMap(ref -> reviewer(ref).map(reviewer -> new Option("requestReview:" + reviewer, text("Ask " + reviewer + " to review", 200),
                            text("Asked " + reviewer, 200), Optional.empty(), false,
                            Optional.of(new RequestReview(notice.workspaceId(), ref.repo(), ref.number(), reviewer, true)))))
                    .ifPresent(options::add);
            List<String> next = notice.report().map(AssistantReport::options).orElse(ImmutableList.of());
            for (int index = 0; index < next.size(); index++) {
                options.add(new Option("next." + index, text(next.get(index), 200), "Sent", Optional.empty(), false,
                        Optional.of(new Words(notice.workspaceId(), notice.taskId(), Optional.of(next.get(index))))));
            }
        }
        // Work with nothing to decide is news, which Mark read clears.
        boolean news = options.isEmpty() && listed.isEmpty();
        List<String> context = submitted.isPresent() || notice.message().equals(verdict) ? ImmutableList.of() : ImmutableList.of(notice.message());
        Card card = card(id, news ? "fyi" : kind, subject, Optional.of(notice.taskId()), Optional.empty(), submitted.or(() -> Optional.of(notice.occurredAt())), verdict,
                Optional.empty(), facts, options, context, Optional.empty(),
                news ? hide(id, "Mark read") : dismiss(id), Optional.empty());
        return Optional.of(notice.reviewId().isPresent() && !listed.isEmpty() ? reviewing(card, notice.reviewId().orElseThrow(), listed) : card);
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
        if (submittedReview(digest).isPresent()) {
            return "Review submitted";
        }
        return notice.report().flatMap(AssistantReport::assessment).or(() -> digest.flatMap(ResultDigest::report)).orElse(notice.message());
    }

    private static Optional<Instant> submittedReview(Optional<ResultDigest> digest)
    {
        return digest.flatMap(ResultDigest::review).filter(review -> review.currentHead().filter(head -> !head.equals(review.reviewedHead())).isEmpty())
                .flatMap(ResultDigest.Review::submittedAt);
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

    /**
     * A review's findings as its card lists them, the most severe first, each with the user's questions about it and the reviewer's
     * answers. A finding the agent withdrew, or one the change moved past, is left out.
     */
    private List<Finding> findings(String reviewId)
    {
        Map<String, List<ReviewMessage>> messages = reviewStore.listMessages(reviewId).stream().filter(message -> message.findingId().isPresent())
                .collect(groupingBy(message -> message.findingId().orElseThrow()));
        Instant answered = clock.instant().minus(REPLY_WAIT);
        return reviewStore.listFindings(reviewId).stream()
                .filter(finding -> finding.state() != ReviewFinding.State.WITHDRAWN && !finding.outdated())
                .sorted(Comparator.comparingInt((ReviewFinding finding) -> rank(finding.severity())).thenComparingInt(ReviewFinding::ordinal))
                .limit(FINDINGS)
                .map(finding -> {
                    List<ReviewMessage> thread = messages.getOrDefault(finding.id(), ImmutableList.of()).stream().sorted(Comparator.comparing(ReviewMessage::createdAt))
                            .toList();
                    Matcher code = FENCED.matcher(finding.body());
                    Optional<String> suggestion = code.find() ? Optional.of(text(code.group(1), 4000)) : Optional.empty();
                    String body = suggestion.isPresent() ? code.replaceFirst("").strip() : finding.body().strip();
                    boolean replying = !thread.isEmpty() && thread.getLast().author() == ReviewMessage.Author.USER && thread.getLast().createdAt().isAfter(answered);
                    return new Finding(finding.id(), finding.label(), finding.severity().map(value -> value.toLowerCase(Locale.ROOT)), text(finding.title(), 600),
                            text(body, 4000), finding.anchor().map(anchor -> text(anchor.path().substring(anchor.path().lastIndexOf('/') + 1) + ":" + anchor.startLine(), 300)),
                            anchor(finding), suggestion, finding.revision(), finding.version(), finding.state() == ReviewFinding.State.RESOLVED,
                            finding.state() == ReviewFinding.State.OPEN && finding.anchor().isPresent(),
                            thread.stream().skip(Math.max(0, thread.size() - MESSAGES))
                                    .map(message -> new Message(message.author() == ReviewMessage.Author.USER, text(message.body(), 4000), message.createdAt().toEpochMilli()))
                                    .collect(toImmutableList()),
                            replying);
                })
                .collect(toImmutableList());
    }

    private static Optional<Anchor> anchor(ReviewFinding finding)
    {
        return finding.anchor().filter(anchor -> path(anchor.path()) && finding.validatedHeadSha().matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"))
                .map(anchor -> new Anchor(anchor.path(), anchor.side(), anchor.startLine(), finding.validatedHeadSha()));
    }

    private static int rank(Optional<String> severity)
    {
        int at = severity.map(value -> ReviewFinding.SEVERITIES.indexOf(value.toLowerCase(Locale.ROOT))).orElse(-1);
        return at < 0 ? ReviewFinding.SEVERITIES.size() : at;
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

    // ---- Cards from the waiting queue and stored pull requests -------------------------------------------------------------------------

    /**
     * An item of the Mac's waiting queue as its Decide card shows it: a person's ask, the user's own pull request whose next step is theirs,
     * or what was assigned to them. Its one step, Fix it where the pull request's task can make the fix, Later's choices, and Got it on an
     * ask, which comes back once someone writes again. Its Context holds what the Mac has stored about it.
     *
     * @param row the pull request as Needs attention stores it: its newest words, commits since the user's review and failing checks
     */
    private Card queued(AgendaView.Waiting waiting, Optional<EventRead> read, Optional<AttentionPullRequest> row, Optional<AgendaCalendar> calendar, Instant now)
    {
        AgendaView.Item item = waiting.item();
        String id = "pick:" + item.ref();
        AgendaTarget target = item.target();
        boolean pull = target.kind() == AgendaTarget.Kind.PULL && target.workspaceId().isPresent();
        boolean people = waiting.group().equals("people");
        // A person's question comes with the reply the read drafted, to edit before it posts.
        Optional<EventRead.Action> reply = read.flatMap(found -> found.actions().stream().filter(action -> action.kind() == EventRead.Action.Kind.REPLY).findFirst())
                .filter(action -> people && pull && action.text().isPresent());
        String kind = item.status().equals("fyi") ? "fyi" : queueKind(waiting, reply.isPresent());
        List<Option> options = new ArrayList<>();
        reply.map(action -> new Option("reply", "Post reply", "Reply posted", Optional.empty(), false, Optional.of(action.thread()
                .<Act>map(root -> new ReplyInThread(target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow(), root, action.text()))
                .orElseGet(() -> new Pull("comment", target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow(), action.text())))))
                .or(() -> queueStep(item, pull))
                .ifPresent(options::add);
        // Failing checks keep Rerun first; changes asked for and a conflict make the fix the step.
        if (waiting.fixable()) {
            options.add(item.action().equals("rerun") ? options.size() : 0, new Option("startTask", "Fix it", "Fix started", Optional.empty(), false,
                    Optional.of(new Fix(item.ref()))));
        }
        Optional<String> verdict = read.map(EventRead::why).filter(why -> !why.isBlank()).or(() -> Optional.of(item.why())).filter(why -> !why.isBlank());
        Subject subject = subject(item);
        Optional<PullRequest> stored = target.repo().flatMap(repo -> target.number().flatMap(number -> stored(repo, number)));
        Optional<String> by = named(verdict.orElse(""), Stream.of(row.flatMap(found -> Optional.ofNullable(found.latestActivity())).flatMap(PrActivitySummary::actor),
                subject.author()).flatMap(Optional::stream).toList());
        return new Card(id, kind, subject, ImmutableList.of(), Optional.empty(), Optional.empty(), item.at().map(Instant::toEpochMilli), text(verdict.orElse(item.title()), 400),
                Optional.empty(), queueFacts(kind, row, waiting.checks()), options.stream().limit(OPTIONS).collect(toImmutableList()),
                item.reason().equals("asked") ? Optional.of(gotIt(id)) : Optional.empty(), ImmutableList.of(), Optional.empty(),
                reply.flatMap(EventRead.Action::text).map(value -> text(value, 4000)), Optional.empty(), ImmutableList.of(), Optional.empty(), Optional.empty(),
                Optional.of(people ? "people" : "work"), item.size().filter(SIZES::contains), by, later(item, waiting.checks(), calendar, now),
                queueParts(kind, people, by, read, row, stored, waiting.checks()), Optional.empty());
    }

    /** The queue's order on the Mac: people before the user's own work, news last, each the longest waiting first. */
    private static List<AgendaView.Waiting> queueOrder(List<AgendaView.Waiting> waiting)
    {
        return waiting.stream()
                .sorted(Comparator.comparingInt((AgendaView.Waiting entry) -> entry.item().status().equals("fyi") ? 2 : entry.group().equals("people") ? 0 : 1)
                        .thenComparing(entry -> entry.item().at().orElse(Instant.MAX)))
                .collect(toImmutableList());
    }

    /** What the item is, as the Mac's Decide card names it. */
    private static String queueKind(AgendaView.Waiting waiting, boolean drafted)
    {
        AgendaView.Item item = waiting.item();
        if (item.action().equals("start")) {
            return "assigned";
        }
        if (waiting.group().equals("people")) {
            return switch (item.action()) {
                case "review" -> "reviewRequest";
                case "re_review" -> "reviewAgain";
                default -> drafted ? "reply" : "mention";
            };
        }
        return switch (item.action()) {
            case "rerun" -> "checkFailed";
            case "merge" -> "readyToMerge";
            case "mark_ready" -> "markReady";
            default -> item.reason().equals("asked") ? "changesRequested" : "yourPull";
        };
    }

    /** The item's own step, as the Mac's card takes it; anything else opens the item on the phone. */
    private static Optional<Option> queueStep(AgendaView.Item item, boolean pull)
    {
        AgendaTarget target = item.target();
        Optional<Pull> write = switch (item.action()) {
            case "rerun", "mark_ready" -> pull ? Optional.of(new Pull(item.action().equals("rerun") ? "rerun" : "markReady", target.workspaceId().orElseThrow(),
                    target.repo().orElseThrow(), target.number().orElseThrow(), Optional.empty())) : Optional.empty();
            default -> Optional.empty();
        };
        if (write.isPresent()) {
            boolean rerun = item.action().equals("rerun");
            return Optional.of(new Option(rerun ? "rerun" : "markReady", rerun ? "Rerun checks" : "Mark ready", rerun ? "Rerunning checks" : "Marked ready", Optional.empty(),
                    false, write.map(Act.class::cast)));
        }
        return Optional.of(switch (item.action()) {
            case "review", "re_review" -> pull ? new Option("review", item.action().equals("review") ? "Start review" : "Re-review",
                    item.action().equals("review") ? "Review started" : "Re-review started", Optional.empty(), false,
                    Optional.of(new Review(target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow()))) : opens("Open");
            case "start" -> ItemTaskStarter.SOURCES.contains(AgendaRefs.kind(item.ref()))
                    ? new Option("startTask", "Start a task", "Task started", Optional.empty(), false, Optional.of(new Start(item.ref(), false))) : opens("Open");
            // The phone merges with its own sign-in, as its pull request page does.
            case "merge" -> pull ? new Option("merge", "Merge", "Merged", Optional.empty(), true, Optional.empty()) : opens("Open");
            case "reply", "answer" -> opens("Reply");
            default -> opens("Open");
        });
    }

    /**
     * When the item can come back, as the Mac's Later offers it: tomorrow; a pull request after its next push, or once its failing or running
     * checks pass; after the calendar event under way now. Then Not interested, which keeps it out for a year.
     */
    private static List<Later> later(AgendaView.Item item, Optional<String> checks, Optional<AgendaCalendar> calendar, Instant now)
    {
        String ref = item.ref();
        boolean pull = item.target().kind() == AgendaTarget.Kind.PULL;
        List<Later> choices = new ArrayList<>();
        choices.add(new Later("later:tomorrow", "Tomorrow", "next morning", "Set aside until tomorrow", new Hold(ref, "tomorrow", Optional.empty())));
        if (pull) {
            choices.add(new Later("later:push", "Next push", "when new commits are pushed", "Set aside until the next push", new Hold(ref, "push", Optional.empty())));
        }
        checks.filter(state -> pull && !state.equals("passing")).ifPresent(state -> choices.add(new Later("later:checks", "Checks pass",
                state.equals("failing") ? "failing now" : "running now", "Set aside until checks pass", new Hold(ref, "checks", Optional.empty()))));
        ZoneId zone = ZoneId.systemDefault();
        LocalTime local = LocalTime.ofInstant(now, zone);
        calendar.filter(AgendaCalendar::used).stream().flatMap(found -> found.busy().stream())
                .filter(block -> !local.isBefore(LocalTime.parse(block.from())) && local.isBefore(LocalTime.parse(block.to())))
                .findFirst()
                .ifPresent(block -> choices.add(new Later("later:time", "After " + block.to(), "this event ends", "Set aside until " + block.to(),
                        new Hold(ref, "time", Optional.of(LocalTime.parse(block.to()).atDate(now.atZone(zone).toLocalDate()).atZone(zone).toInstant())))));
        choices.add(new Later("less", "Not interested", "out for a year", "Not interested", new Mark(ImmutableList.of(ref), Optional.of(AgendaDay.Mark.LESS))));
        return choices;
    }

    /** The facts beside the item's words: commits since the user's review, the failing checks, or that every check passes. */
    private static List<Fact> queueFacts(String kind, Optional<AttentionPullRequest> row, Optional<String> checks)
    {
        return switch (kind) {
            case "reviewAgain" -> row.map(AttentionPullRequest::commitsSinceReview).filter(commits -> !commits.isEmpty())
                    .map(commits -> ImmutableList.of(new Fact("git-commit-horizontal", plural(commits.size(), "new commit"), "neutral", false))).orElse(ImmutableList.of());
            case "checkFailed" -> row.map(AttentionPullRequest::failingChecks).orElse(ImmutableList.of()).stream().limit(FACTS)
                    .map(name -> new Fact("circle-x", text(name, 300), "risk", true)).collect(toImmutableList());
            case "markReady", "readyToMerge" -> checks.filter("passing"::equals).map(_ -> ImmutableList.of(new Fact("circle-check", "checks pass", "ok", false)))
                    .orElse(ImmutableList.of());
            default -> ImmutableList.of();
        };
    }

    /**
     * What the item's Context opens to, all stored: what the read made of it, who asked, the newest words, the commits since the user's
     * review, the failing checks, who reviewed and who is still asked, and the checks.
     */
    private List<Part> queueParts(String kind, boolean people, Optional<String> by, Optional<EventRead> read, Optional<AttentionPullRequest> row,
            Optional<PullRequest> stored, Optional<String> checks)
    {
        Optional<String> viewer = credentials.cachedLogin();
        Predicate<String> other = login -> LOGIN.matcher(login).matches() && viewer.filter(login::equalsIgnoreCase).isEmpty();
        List<Part> parts = new ArrayList<>();
        read.map(found -> found.intent().filter(intent -> !intent.isBlank()).orElse(found.happening())).filter(summary -> !summary.isBlank())
                .ifPresent(summary -> parts.add(new Part("summary", Optional.empty(), text(summary, 1000), ImmutableList.of(), Optional.empty())));
        by.filter(_ -> people).ifPresent(login -> parts.add(new Part("row", Optional.of("Asked by"), "", ImmutableList.of(login), Optional.empty())));
        if (ImmutableSet.of("mention", "reply", "reviewAgain", "changesRequested").contains(kind)) {
            row.flatMap(found -> Optional.ofNullable(found.latestActivity()))
                    .filter(activity -> activity.excerpt().filter(words -> !words.isBlank()).isPresent() && activity.actor().filter(other).isPresent())
                    .ifPresent(activity -> parts.add(new Part("quote", Optional.empty(), text(activity.excerpt().orElseThrow(), 1000),
                            ImmutableList.of(activity.actor().orElseThrow()), activity.path().map(path -> text(path.substring(path.lastIndexOf('/') + 1)
                                    + (activity.line().isPresent() ? ":" + activity.line().getAsInt() : ""), 300)))));
        }
        if (kind.equals("reviewAgain")) {
            row.map(AttentionPullRequest::commitsSinceReview).orElse(ImmutableList.of()).stream().limit(COMMITS)
                    .forEach(commit -> parts.add(new Part("commit", Optional.of(commit.sha().substring(0, Math.min(7, commit.sha().length()))),
                            text(commit.message().lines().findFirst().orElse(""), 300), ImmutableList.of(), Optional.empty())));
        }
        if (kind.equals("checkFailed")) {
            row.map(AttentionPullRequest::failingChecks).orElse(ImmutableList.of()).stream().limit(CHECKS)
                    .forEach(name -> parts.add(new Part("check", Optional.empty(), text(name, 300), ImmutableList.of(), Optional.empty())));
        }
        stored.ifPresent(pr -> {
            List<PullRequestDetail.Reviewer> reviewers = pullService.findPullRequestDetail(pr.repo(), pr.number()).map(PullRequestDetail::reviewers).orElse(ImmutableList.of());
            reviewed(parts, "Approved by", reviewers, "APPROVED", other);
            reviewed(parts, "Changes asked by", reviewers, "CHANGES_REQUESTED", other);
            List<String> asked = pr.requestedReviewers().stream().filter(other).limit(PEOPLE).collect(toImmutableList());
            if (!asked.isEmpty()) {
                parts.add(new Part("row", Optional.of("Waiting on"), "", asked, Optional.empty()));
            }
        });
        checks.map(state -> switch (state) {
            case "passing" -> "Pass";
            case "failing" -> "Failing";
            default -> "Running";
        }).ifPresent(state -> parts.add(new Part("row", Optional.of("Checks"), state, ImmutableList.of(), Optional.empty())));
        return parts.stream().limit(PARTS).collect(toImmutableList());
    }

    private static void reviewed(List<Part> parts, String label, List<PullRequestDetail.Reviewer> reviewers, String state, Predicate<String> other)
    {
        List<String> logins = reviewers.stream().filter(reviewer -> reviewer.login() != null && other.test(reviewer.login())
                && state.equalsIgnoreCase(String.valueOf(reviewer.state()))).map(PullRequestDetail.Reviewer::login).distinct().limit(PEOPLE).collect(toImmutableList());
        if (!logins.isEmpty()) {
            parts.add(new Part("row", Optional.of(label), "", logins, Optional.empty()));
        }
    }

    /** The first of these logins the words name, as a whole word, whose face the phone puts before it. */
    private static Optional<String> named(String words, List<String> logins)
    {
        return logins.stream().filter(login -> LOGIN.matcher(login).matches())
                .filter(login -> Pattern.compile("(?<![\\w-])" + Pattern.quote(login) + "(?![\\w-])", Pattern.CASE_INSENSITIVE).matcher(words).find())
                .findFirst();
    }

    /** The stored Needs attention rows, by "owner/repo#41" in lower case. */
    private Map<String, AttentionPullRequest> attention()
    {
        return pullService.attention(Optional.empty()).stream()
                .collect(ImmutableMap.toImmutableMap(row -> (row.pullRequest().repo() + "#" + row.pullRequest().number()).toLowerCase(Locale.ROOT), row -> row,
                        (first, _) -> first));
    }

    /** A pull request's "owner/repo#41" in lower case, as notices and Needs attention name it. */
    private static Optional<String> pullKey(AgendaTarget target)
    {
        return target.kind() == AgendaTarget.Kind.PULL ? target.repo().flatMap(repo -> target.number().map(number -> (repo + "#" + number).toLowerCase(Locale.ROOT)))
                : Optional.empty();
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
                    options.add(new Option("mergeBase", text("Merge " + base + " into the branch", 200), text("Merging " + base, 200), Optional.empty(), false,
                            Optional.of(new Pull("mergeBase", workspaceId, pr.repo(), pr.number(), Optional.empty()))));
                }
                options.add(new Option("rebase", "Rebase and force-push", "Rebasing", Optional.of(new Confirm(
                        text("Rebasing rewrites the pushed commits" + Optional.ofNullable(pr.headRef()).map(head -> " on " + head).orElse("")
                                + "; anyone with them checked out must reset.", 600), "Rebase")), false,
                        Optional.of(new Pull("rebase", workspaceId, pr.repo(), pr.number(), Optional.empty()))));
            }
            Optional<Instant> since = Optional.of(Optional.ofNullable(pr.activityAt()).orElse(pr.updatedAt())).map(at -> at.isAfter(now) ? now : at);
            cards.add(card(id, "outdated", pull(pr.repo(), pr.number(), Optional.of(workspaceId)), Optional.empty(), Optional.empty(), since, verdict,
                    Optional.empty(), ImmutableList.of(fact), options, ImmutableList.of(), Optional.empty(), dismiss(id), Optional.empty()));
        }
        return cards;
    }

    // ---- Tasks ----------------------------------------------------------------------------------------------------------------------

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
            Optional<String> pullRequest = task.pullRequestNumber().stream().mapToObj(number -> task.repository() + "#" + number).findFirst();
            rows.add(new Row("row:" + task.id(), task.id(), task.workspaceId(), text(task.title(), 2000), turn.flatMap(taskReader::step), task.startedAt().toEpochMilli(),
                    stuck, links(Optional.of(task.id()), pullRequest, Optional.empty(), Optional.of(task.workspaceId()), running(task))));
        }
        rows.sort(Comparator.comparingLong(Row::startedAt));
        return rows;
    }

    // ---- Today -------------------------------------------------------------------------------------------------------------------------

    /** One of today's open picks, with the step its button takes as the Mac's pick card takes it. */
    /** A pick for one of today's items; Less like this is offered on every one, and on a queued pull request it means Not interested. */
    private Pick pick(AgendaView.Item item, AgendaView view)
    {
        String why = Optional.ofNullable(view.reads().get(item.ref())).map(EventRead::why).orElse(item.why());
        return new Pick("pick:" + item.ref(), item.reason(), item.upNextOf().isPresent(), subject(item), ImmutableList.of(), item.size(), item.at().map(Instant::toEpochMilli),
                text(item.title(), 2000), text(why, 600), primary(item), true, Optional.empty());
    }

    /** The step a pick's button takes: start, review, rerun or merge where it can; anything else opens the item on the phone. */
    private static Option primary(AgendaView.Item item)
    {
        AgendaTarget target = item.target();
        boolean pull = target.kind() == AgendaTarget.Kind.PULL && target.workspaceId().isPresent();
        return switch (item.action()) {
            case "start" -> ItemTaskStarter.SOURCES.contains(AgendaRefs.kind(item.ref()))
                    ? new Option("start", "Start", "Task started", Optional.empty(), false, Optional.of(new Start(item.ref(), true))) : opens("Open");
            case "review", "re_review" -> pull ? new Option("review", item.action().equals("review") ? "Start review" : "Re-review",
                    item.action().equals("review") ? "Review started" : "Re-review started", Optional.empty(), false,
                    Optional.of(new Review(target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow()))) : opens("Open");
            case "rerun" -> pull ? new Option("rerun", "Rerun checks", "Rerunning checks", Optional.empty(), false,
                    Optional.of(new Pull("rerun", target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow(), Optional.empty())))
                    : opens("Open");
            // The phone merges with its own sign-in, as its pull request page does, and opens the change when it has none.
            case "merge" -> pull ? new Option("merge", "Merge", "Merged", Optional.empty(), true, Optional.empty()) : opens("Open");
            case "reply" -> opens("Reply");
            default -> opens("Open");
        };
    }

    private static Option opens(String label)
    {
        return new Option("open", label, "Opened", Optional.empty(), true, Optional.empty());
    }

    /** Tomorrow or Less like this on a pick: both set it aside for today, the second also asks for fewer like it. */
    private static Option mark(String id, String which)
    {
        boolean less = which.equals("less");
        return new Option(which, less ? "Less like this" : "Tomorrow", less ? "Fewer picks like this" : "Tomorrow", Optional.empty(), false,
                Optional.of(new Mark(ImmutableList.of(id.substring("pick:".length())), Optional.of(less ? AgendaDay.Mark.LESS : AgendaDay.Mark.TOMORROW))));
    }

    private static Option rate(String id, Optional<Boolean> worth)
    {
        return new Option(id, worth.map(value -> value ? "Worth it" : "Not worth it").orElse("Clear"), "Rated", Optional.empty(), false, Optional.of(new Rate(worth)));
    }

    /**
     * The day once nothing is left open: what finished, the hardest first, from the day's recap, or else today's done picks; what was set
     * aside; and the user's "Worth it?".
     */
    private YourDay yourDay(AgendaView view, List<AgendaView.Item> listed)
    {
        Optional<AgendaRecaps.Day> recap = recaps.recap(view).day();
        List<DayLine> finished = recap.map(day -> day.finished().stream().map(line -> new DayLine(line.kind(), text(LEADS.getOrDefault(line.kind(), "Finished") + " "
                + line.title(), 300), Optional.of(line.subject()).filter(subject -> !subject.isBlank()).map(subject -> text(subject, 512)))).toList())
                .orElseGet(() -> listed.stream().filter(item -> item.status().equals("done"))
                        .map(item -> new DayLine("closed", text(item.doneText().orElse("Done") + " " + item.title(), 300), Optional.of(subject(item).ref()))).toList());
        List<DayLine> open = listed.stream().filter(item -> item.status().equals("tomorrow") || item.status().equals("less"))
                .map(item -> new DayLine("tomorrow", text(item.title(), 300), Optional.of(subject(item).ref()))).limit(DAY_LINES).collect(toImmutableList());
        long learned = finished.stream().filter(line -> line.kind().equals("learned")).count();
        String verdict = finished.isEmpty() ? plural(open.size(), "pick") + " set aside for tomorrow."
                : finished.size() + " finished" + (finished.size() > 1 ? ", hardest first" : "") + "." + (learned > 0 ? " " + plural(learned, "lesson") + " kept." : "");
        return new YourDay("day:" + view.day(), view.day(), verdict, finished.stream().limit(DAY_LINES).collect(toImmutableList()), open,
                recap.flatMap(AgendaRecaps.Day::worth));
    }

    /** A pick handled today: what closed it, and where on Home the user did it, when the log says so. */
    private Handled handled(AgendaView.Item item, List<HomeDecision> recent)
    {
        String kind = item.status().equals("done") ? "done" : item.status().equals("less") ? "less" : "tomorrow";
        String outcome = switch (kind) {
            case "done" -> item.doneText().orElse("Done");
            case "less" -> "Fewer picks like this";
            default -> "Tomorrow";
        };
        Optional<HomeDecision> decided = recent.stream().filter(decision -> decision.card().equals("pick:" + item.ref())).findFirst();
        return new Handled("pick:" + item.ref(), kind, text(outcome, 200), subject(item), text(item.title(), 2000),
                item.doneAt().or(() -> decided.map(HomeDecision::at)).map(Instant::toEpochMilli), decided.map(decision -> where(decision.source())));
    }

    private static Decided decided(HomeDecision decision)
    {
        return new Decided(decision.id(), text(decision.card(), 512), text(decision.outcome(), 400), decision.option(), decision.tone(), text(decision.verdict(), 600),
                text(decision.key(), 512), decision.options().stream().limit(OPTIONS + 1).map(label -> text(label, 200)).collect(toImmutableList()),
                decision.chosen().filter(index -> index <= OPTIONS), where(decision.source()), decision.at().toEpochMilli(), decision.failed().map(why -> text(why, 600)));
    }

    private static String where(HomeDecision.Source source)
    {
        return source == HomeDecision.Source.PHONE ? "phone" : "mac";
    }

    /** Got it on a pick, as the Mac's own: quiet until something newer happens on it. */
    private static Option gotIt(String id)
    {
        return new Option("dismiss", "Got it", "Got it", Optional.empty(), false, Optional.of(new GotIt(id.substring("pick:".length()), true)));
    }

    private static Option dismiss(String id)
    {
        return hide(id, "Dismiss");
    }

    private static Option hide(String id, String label)
    {
        return new Option("dismiss", label, label.equals("Dismiss") ? "Dismissed" : label, Optional.empty(), false, Optional.of(new Hide(id, true)));
    }

    // ---- Subjects and links ----------------------------------------------------------------------------------------------------------

    private Subject subject(AgendaView.Item item)
    {
        AgendaTarget target = item.target();
        return switch (target.kind()) {
            case PULL -> pull(target.repo().orElseThrow(), target.number().orElseThrow(), target.workspaceId(), target.id().flatMap(CompanionHomeReader::rowId));
            case ISSUE -> issue(item.status().equals("done") ? "closed" : "open", target.repo().orElseThrow(), target.number().orElseThrow(), title(item.title()),
                    item.author().map(login -> text(login, 200)), target.workspaceId());
            // A ticket without its key is named by its title already.
            case JIRA -> new Subject("jira", "open", text(item.where().orElse(item.title()), 512), item.where().flatMap(_ -> title(item.title())), Optional.empty(),
                    target.workspaceId(), Optional.empty(), Optional.empty(), Optional.empty(),
                    target.cloudId().flatMap(cloud -> target.id().map(id -> new Ticket(cloud, id))));
            case WORK -> new Subject("note", "open", text(item.title(), 512), Optional.empty(), Optional.empty(), target.workspaceId(), Optional.empty(), Optional.empty(),
                    target.id(), Optional.empty());
            case TASK -> target.id().flatMap(CompanionHomeReader::taskId).flatMap(tasks::find)
                    .map(task -> taskSubject(task, switch (task.state().name()) {
                        case "OPEN" -> "waiting";
                        case "FAILED" -> "failed";
                        default -> "done";
                    }))
                    .orElse(new Subject("task", "done", text(item.title(), 512), Optional.empty(), Optional.empty(), target.workspaceId(), Optional.empty(), Optional.empty(),
                            Optional.empty(), Optional.empty()));
            case REVIEW -> new Subject("task", "waiting", text(item.title(), 512), Optional.empty(), Optional.empty(), target.workspaceId(), Optional.empty(),
                    target.id().flatMap(reviewStore::findReview).filter(review -> target.workspaceId().filter(review.workspaceId()::equals).isPresent())
                            .map(AgentReview::taskId),
                    Optional.empty(), Optional.empty());
        };
    }

    private Subject noticeSubject(AppNotice notice, String state)
    {
        return notice.pullRequest().flatMap(CompanionHomeReader::numbered).map(ref -> pull(ref.repo(), ref.number(), Optional.of(notice.workspaceId())))
                .orElseGet(() -> new Subject("task", state, text(notice.title(), 512), Optional.empty(), Optional.empty(), Optional.of(notice.workspaceId()), Optional.empty(),
                        Optional.of(notice.taskId()), Optional.empty(), Optional.empty()));
    }

    private static Subject taskSubject(AgentTask task, String state)
    {
        return new Subject("task", state, text(task.title(), 512), Optional.empty(), Optional.empty(), task.workspaceId(), Optional.empty(), Optional.of(task.id().toString()),
                Optional.empty(), Optional.empty());
    }

    private static Subject running(RunningTask task)
    {
        return new Subject("task", "running", text(task.title(), 512), Optional.empty(), Optional.empty(), Optional.of(task.workspaceId()), Optional.empty(),
                Optional.of(task.id()), Optional.empty(), Optional.empty());
    }

    private Subject pull(String repo, int number, Optional<String> workspaceId)
    {
        return pull(repo, number, workspaceId, Optional.empty());
    }

    /** {@code rowId} names its stored row, which outside a workspace says which host it is on. */
    private Subject pull(String repo, int number, Optional<String> workspaceId, Optional<Long> rowId)
    {
        Optional<PullRequest> row = stored(repo, number);
        String state = row.map(pr -> pr.mergedAt() != null || "merged".equalsIgnoreCase(pr.state()) ? "merged" : "closed".equalsIgnoreCase(pr.state()) ? "closed"
                : pr.draft() ? "draft" : "open").orElse("open");
        return new Subject("pullRequest", state, text(repo + "#" + number, 512), row.flatMap(pr -> title(pr.title())),
                row.map(PullRequest::author).filter(login -> login != null && LOGIN.matcher(login).matches()), workspaceId, Optional.of(number), Optional.empty(),
                Optional.empty(), Optional.empty(), page(workspaceId, rowId.flatMap(pullRequests::findHostingIdentity).filter(found -> found.number() == number), repo,
                        (provider, web, path) -> provider.pullRequestUrl(web, path, number)));
    }

    private Subject issue(String state, String repo, int number, Optional<String> title, Optional<String> author, Optional<String> workspaceId)
    {
        return new Subject("issue", state, text(repo + "#" + number, 512), title, author, workspaceId, Optional.of(number), Optional.empty(), Optional.empty(), Optional.empty(),
                page(workspaceId, Optional.empty(), repo, (provider, web, path) -> provider.issueUrl(web, path, number)));
    }

    /**
     * The page of what no watched repository here has, which the phone can't open in its app. Its host and path are the ones stored with
     * its workspace or its row, never read from {@code repo}, which two hosts can share; {@code repo} only has to agree with them.
     */
    private Optional<String> page(Optional<String> workspaceId, Optional<HostingPullRequest> row, String repo, PageAddress address)
    {
        if (workspaceId.isPresent()) {
            return workspaceId.filter(id -> !workspaces.isWatched(id)).flatMap(workspaces::findById)
                    .filter(workspace -> workspace.monitoredRepository().fullName().equalsIgnoreCase(repo))
                    .flatMap(workspace -> page(address, workspace.server().provider(), workspace.server().webBaseUrl(), workspace.monitoredRepository().fullName()));
        }
        return row.flatMap(identity -> identities.findRepository(identity.repositoryId()))
                .filter(repository -> repository.fullPath().equalsIgnoreCase(repo))
                .flatMap(repository -> identities.findInstance(repository.instanceId())
                        .flatMap(host -> page(address, host.provider(), host.webBaseUrl(), repository.fullPath())));
    }

    /** Only an https page; one that can't be an address is left out, as it must never cost the phone its Home. */
    private static Optional<String> page(PageAddress address, HostingProvider provider, URI web, String path)
    {
        try {
            return Optional.of(HostingUrls.canonicalHttpUrl(address.of(provider, web, path)).toASCIIString())
                    .filter(page -> page.startsWith("https://") && complete(page, PAGE));
        }
        catch (IllegalArgumentException notAnAddress) {
            return Optional.empty();
        }
    }

    private interface PageAddress
    {
        URI of(HostingProvider provider, URI web, String path);
    }

    private static Optional<Long> rowId(String id)
    {
        return Optional.ofNullable(Longs.tryParse(id));
    }

    /**
     * What a card's task and pull request are linked to: the task itself, its pull request, the issue or Jira ticket it was started from, and
     * its work item; the card's own subject left out, so nothing shows twice. All from stored data.
     */
    private List<Subject> links(Optional<String> taskId, Optional<String> pullRequest, Optional<String> workItemId, Optional<String> workspaceId, Subject own)
    {
        List<Subject> links = new ArrayList<>();
        Optional<String> task = taskId.flatMap(CompanionHomeReader::taskId).map(TaskId::toString);
        task.flatMap(id -> tasks.find(TaskId.valueOf(id))).ifPresent(found -> links.add(taskSubject(found, found.state().name().equals("FAILED") ? "failed" : "running")));
        pullRequest.flatMap(CompanionHomeReader::numbered).ifPresent(ref -> links.add(pull(ref.repo(), ref.number(), workspaceId)));
        task.flatMap(issueTasks::findByTaskId).ifPresent(link -> links.add(issue("open", link.source().repo(), link.source().number(), title(link.source().title()),
                Optional.empty(), Optional.of(link.workspaceId()))));
        task.flatMap(jiraTasks::findByTaskId).ifPresent(link -> links.add(new Subject("jira", "open", text(link.source().key(), 512), title(link.source().title()),
                Optional.empty(), Optional.of(link.workspaceId()), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of(new Ticket(link.source().cloudId(), link.source().issueId())))));
        workItemId.flatMap(workItems::find).ifPresent(item -> links.add(note(item)));
        return links.stream().filter(link -> !(link.kind().equals(own.kind()) && link.ref().equals(own.ref()) || link.taskId().isPresent() && link.taskId().equals(own.taskId())))
                .limit(LINKS).collect(toImmutableList());
    }

    private static Subject note(WorkItem item)
    {
        return new Subject("note", item.state().name().toLowerCase(Locale.ROOT), text(item.title(), 512), Optional.empty(), Optional.empty(), Optional.of(item.workspaceId()),
                Optional.empty(), Optional.empty(), Optional.of(item.id()), Optional.empty());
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
        return new Card(id, kind, subject, ImmutableList.of(), taskId.flatMap(CompanionHomeReader::taskId).map(TaskId::toString), deadline, since.map(Instant::toEpochMilli),
                text(verdict, 400), command.map(value -> text(value, 4096)), facts.stream().limit(FACTS).collect(toImmutableList()),
                options.stream().limit(OPTIONS).collect(toImmutableList()), Optional.of(dismiss),
                context.stream().filter(line -> !line.isBlank()).limit(CONTEXT).map(line -> text(line, 1000)).collect(toImmutableList()), Optional.empty(),
                draft.map(value -> text(value, 4000)), Optional.empty(), ImmutableList.of(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), ImmutableList.of(), ImmutableList.of(), answer);
    }

    private static Card linked(Card card, List<Subject> links)
    {
        return new Card(card.id(), card.kind(), card.subject(), links, card.taskId(), card.deadline(), card.since(), card.verdict(), card.command(), card.facts(),
                card.options(), card.dismiss(), card.context(), card.asked(), card.draft(), card.review(), card.findings(), card.thread(), card.pull(), card.group(),
                card.size(), card.by(), card.later(), card.parts(), card.answer());
    }

    /** The card's Asked by row: the agent, and the user's own task it asks from. */
    private static Card asking(Card card, String agent, String task)
    {
        return new Card(card.id(), card.kind(), card.subject(), card.links(), card.taskId(), card.deadline(), card.since(), card.verdict(), card.command(), card.facts(),
                card.options(), card.dismiss(), card.context(), Optional.of(text(agent + " · " + task, 200)), card.draft(), card.review(), card.findings(), card.thread(),
                card.pull(), card.group(), card.size(), card.by(), card.later(), card.parts(), card.answer());
    }

    private static Card reviewing(Card card, String reviewId, List<Finding> findings)
    {
        return new Card(card.id(), card.kind(), card.subject(), card.links(), card.taskId(), card.deadline(), card.since(), card.verdict(), card.command(), card.facts(),
                card.options(), card.dismiss(), card.context(), card.asked(), card.draft(), Optional.of(reviewId), findings, card.thread(), card.pull(), card.group(),
                card.size(), card.by(), card.later(), card.parts(), card.answer());
    }

    /** The card as Home sends it: with its Assistant conversation, and the size of the pull request it is about. */
    private Card shown(Card card, Optional<String> thread)
    {
        return new Card(card.id(), card.kind(), card.subject(), card.links(), card.taskId(), card.deadline(), card.since(), card.verdict(), card.command(), card.facts(),
                card.options(), card.dismiss(), card.context(), card.asked(), card.draft(), card.review(), card.findings(), thread, pullSize(card.subject()), card.group(),
                card.size(), card.by(), card.later(), card.parts(), card.answer());
    }

    /** A pull request's size from its stored metadata, with no remote read; a host that gave no line counts leaves none to show. */
    private Optional<PullFacts> pullSize(Subject subject)
    {
        if (!subject.kind().equals("pullRequest")) {
            return Optional.empty();
        }
        return numbered(subject.ref()).flatMap(ref -> pullRequests.findIdByRepoAndNumber(ref.repo(), ref.number())).flatMap(details::findMetadata).map(CachedPrMetadata::raw)
                .filter(raw -> raw.additions() >= 0 && raw.deletions() >= 0)
                .map(raw -> new PullFacts(raw.commits(), Optional.of(raw.changedFiles()).filter(files -> files >= 0), raw.additions(), raw.deletions()));
    }

    private static Pick withThread(Pick pick, Optional<String> thread)
    {
        return new Pick(pick.id(), pick.reason(), pick.upNext(), pick.subject(), pick.links(), pick.size(), pick.since(), pick.title(), pick.why(), pick.primary(), pick.less(),
                thread);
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

    private static String stripped(String value)
    {
        String flat = value.strip();
        return flat.endsWith(".") ? flat.substring(0, flat.length() - 1) : flat;
    }

    private static String lowerFirst(String value)
    {
        return value.isEmpty() ? value : value.substring(0, 1).toLowerCase(Locale.ROOT) + value.substring(1);
    }

    private static String plural(long count, String noun)
    {
        return count + " " + noun + (count == 1 ? "" : "s");
    }
}
