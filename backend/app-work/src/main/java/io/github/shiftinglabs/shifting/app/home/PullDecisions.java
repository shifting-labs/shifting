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
package io.github.shiftinglabs.shifting.app.home;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.agenda.AgendaService;
import io.github.shiftinglabs.shifting.app.agenda.AgendaView;
import io.github.shiftinglabs.shifting.app.agenda.QueueFixes;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.agent.RunningTaskReader;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.HomeNotices;
import io.github.shiftinglabs.shifting.app.notices.ResultDigest;
import io.github.shiftinglabs.shifting.app.notices.ResultDigestService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewRunOverview;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/**
 * One decision per pull request. People, the host and several agents can each ask something about the same pull request; this settles
 * which request reaches the user, which older ones it stands for, and which wait behind it, the same for the Mac, its phones and alerts.
 */
@Service
public class PullDecisions
{
    /** How a Decide card names an item of the agenda's queue; an agent's request is named by its notice. */
    public static final String WAIT = "wait:";
    private static final String QUESTION = "question:";

    private final AgendaService agenda;
    private final HomeNotices notices;
    private final RunningTaskReader running;
    private final ResultDigestService digests;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final TaskPullRequestOwnership ownership;
    private final AgentReviewStore reviews;

    public PullDecisions(AgendaService agenda, HomeNotices notices, RunningTaskReader running, ResultDigestService digests, AgentTaskStore tasks, AgentTurnStore turns,
            TaskPullRequestOwnership ownership, AgentReviewStore reviews)
    {
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.notices = requireNonNull(notices, "notices is null");
        this.running = requireNonNull(running, "running is null");
        this.digests = requireNonNull(digests, "digests is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
    }

    /**
     * What one pull request asks of the user.
     *
     * @param pull the pull request, as {@code owner/name#12} in lower case
     * @param lead the request that reaches them; empty while an agent works on the pull request or the user set it aside
     * @param covered the requests the lead stands for, which its answer settles
     * @param held the requests that wait their turn: their answer is not the lead's
     * @param covers what the lead settles besides itself, as its card says it, such as "failed checks"
     * @param fixing what the task that leads was already working on, such as "riley’s review"
     * @param also words for the task that leads about what it was not asked yet, which go with the user's answer
     * @param question a question of the pull request's own task that the lead's fix carries along
     */
    public record PullDecision(String pull, Optional<String> lead, List<String> covered, List<String> held, List<String> covers, Optional<String> fixing,
            Optional<String> also, Optional<Question> question)
    {
        public PullDecision
        {
            requireNonNull(pull, "pull is null");
            requireNonNull(lead, "lead is null");
            covered = ImmutableList.copyOf(covered);
            held = ImmutableList.copyOf(held);
            covers = ImmutableList.copyOf(covers);
            requireNonNull(fixing, "fixing is null");
            requireNonNull(also, "also is null");
            requireNonNull(question, "question is null");
        }
    }

    public record Question(String text, List<String> options)
    {
        public Question
        {
            requireNonNull(text, "text is null");
            options = ImmutableList.copyOf(options);
        }
    }

    /** The order in which a request may lead: the first kinds before the later ones, and the newest within a kind's group. */
    enum Kind
    {
        /** An agent cannot go on, often with a deadline: an approval, a live question, replies about to post, a stuck or blocked task. */
        BLOCKED,
        /** The question a task's turn ended on. */
        QUESTION,
        /** A person's words to the user, which no agent answers for them. */
        PERSON,
        /** A step only the user starts: changes asked for, a review asked for, a stopped task, a finished review of someone's change. */
        ASK,
        /** Findings of the user's private review of their own change, which wait behind what people said. */
        FINDINGS,
        /** Where the pull request itself stands: failing checks, a conflict, ready to merge. It never takes the place of someone's request. */
        STATE,
        /** Nothing is asked. */
        NEWS,
    }

    /** One live request on a pull request. {@code agenda} tells a person's or the host's request from an agent's. */
    record Request(String key, Kind kind, Instant at, Optional<Instant> deadline, boolean agenda) {}

    record Merged(Optional<Request> lead, List<Request> covered, List<Request> held) {}

    /**
     * The rules. What an agent cannot go on without always leads. While an agent works on the pull request only a question to the user
     * shows. Otherwise the newest request leads and stands for the older ones its answer settles.
     */
    static Merged merge(List<Request> requests, boolean working)
    {
        Comparator<Request> newest = Comparator.comparing(Request::at);
        Optional<Request> blocked = requests.stream().filter(request -> request.kind() == Kind.BLOCKED)
                .min(Comparator.comparing((Request request) -> request.deadline().orElse(Instant.MAX)).thenComparing(Request::at));
        if (blocked.isPresent() || working) {
            Optional<Request> lead = blocked.or(() -> requests.stream().filter(request -> request.kind() == Kind.QUESTION || request.kind() == Kind.PERSON).max(newest));
            return new Merged(lead, ImmutableList.of(), requests.stream().filter(request -> lead.filter(request::equals).isEmpty()).collect(toImmutableList()));
        }
        Optional<Request> lead = requests.stream().filter(request -> request.kind().compareTo(Kind.ASK) <= 0).max(newest)
                .or(() -> requests.stream().min(Comparator.comparing(Request::kind).thenComparing(newest.reversed())));
        if (lead.isEmpty()) {
            return new Merged(lead, ImmutableList.of(), ImmutableList.of());
        }
        Request first = lead.orElseThrow();
        List<Request> covered = requests.stream().filter(request -> !request.equals(first) && settles(first, request)).collect(toImmutableList());
        return new Merged(lead, covered, requests.stream().filter(request -> !request.equals(first) && !covered.contains(request)).collect(toImmutableList()));
    }

    /** Whether answering {@code lead} leaves nothing to answer in {@code other}. */
    private static boolean settles(Request lead, Request other)
    {
        return switch (other.kind()) {
            case BLOCKED, FINDINGS -> false;
            // The fix of what people asked goes to the task that has the question, which it carries along.
            case QUESTION -> lead.kind() == Kind.ASK && lead.agenda();
            // Submitting a review answers the words that asked for it.
            case PERSON -> lead.kind() == Kind.ASK;
            // A person's request and the agent's work on it are one matter; two agents' requests are two.
            case ASK -> lead.kind() != Kind.PERSON && lead.agenda() != other.agenda();
            case STATE, NEWS -> true;
        };
    }

    /** Every pull request that asks something now, or would if an agent were not at work on it. */
    public List<PullDecision> current()
    {
        return decide(agenda.today(Optional.empty()), notices.listed(), running.current());
    }

    /** {@link #current} from what the caller already read. */
    public List<PullDecision> decide(AgendaView view, List<AppNotice> listed, List<RunningTask> work)
    {
        Map<Pull, Asks> pulls = new LinkedHashMap<>();
        Set<String> heldNotices = view.heldNotices().stream().collect(toImmutableSet());
        for (AgendaView.Waiting waiting : view.waiting()) {
            Pull.of(waiting.item().target()).ifPresent(pull -> pulls.computeIfAbsent(pull, _ -> new Asks()).agenda = Optional.of(waiting));
        }
        for (AppNotice notice : listed) {
            if (!heldNotices.contains(notice.id())) {
                pull(notice).ifPresent(pull -> pulls.computeIfAbsent(pull, _ -> new Asks()).notices.add(notice));
            }
        }
        List<AgendaService.AsidePull> aside = agenda.setAsidePulls();
        Set<Pull> worked = working(work);
        return pulls.entrySet().stream()
                .map(entry -> decide(entry.getKey(), entry.getValue(), worked.contains(entry.getKey()),
                        aside.stream().filter(entry.getKey()::is).map(AgendaService.AsidePull::at).max(Comparator.naturalOrder())))
                .collect(toImmutableList());
    }

    /** What the agents and the agenda ask of one pull request. */
    private static final class Asks
    {
        private Optional<AgendaView.Waiting> agenda = Optional.empty();
        private final List<AppNotice> notices = new ArrayList<>();
    }

    private PullDecision decide(Pull pull, Asks asks, boolean working, Optional<Instant> aside)
    {
        List<Request> requests = new ArrayList<>();
        asks.agenda.ifPresent(waiting -> requests.add(request(waiting)));
        // One request has nothing to merge with, so its facts need no reading.
        boolean alone = !working && aside.isEmpty() && requests.size() + asks.notices.size() == 1;
        asks.notices.forEach(notice -> requests.add(new Request(notice.id(), alone ? Kind.ASK : kind(notice), notice.occurredAt(), notice.expiresAt(), false)));
        // Set aside, a pull request comes back with what is newer, or with what an agent cannot go on without. A review that was already
        // being read then is not newer, however late it ends.
        Set<String> before = aside.stream().flatMap(at -> asks.notices.stream().filter(notice -> began(notice).filter(start -> !start.isAfter(at)).isPresent()))
                .map(AppNotice::id).collect(toImmutableSet());
        List<Request> live = requests.stream().filter(request -> request.kind() == Kind.BLOCKED
                        || !before.contains(request.key()) && aside.filter(at -> !request.at().isAfter(at)).isEmpty())
                .collect(toImmutableList());
        Merged merged = merge(live, working);
        List<String> held = requests.stream().filter(request -> !live.contains(request) || merged.held().contains(request)).map(Request::key).collect(toImmutableList());
        List<String> covered = merged.covered().stream().map(Request::key).collect(toImmutableList());
        Optional<AppNotice> leading = merged.lead().flatMap(lead -> asks.notices.stream().filter(notice -> notice.id().equals(lead.key())).findFirst());
        Optional<AgendaView.Waiting> own = asks.agenda
                .filter(waiting -> covered.contains(key(waiting)) || merged.lead().filter(lead -> lead.key().equals(key(waiting))).isPresent());
        Optional<Instant> asked = leading.filter(notice -> notice.reviewId().isEmpty()).flatMap(this::asked);
        // The task that leads was already asked for what people said before its last message.
        Optional<String> fixing = own.filter(PullDecisions::changes).filter(_ -> asked.isPresent())
                .filter(waiting -> waiting.item().at().filter(asked.orElseThrow()::isBefore).isEmpty()).map(PullDecisions::label);
        List<String> labels = new ArrayList<>();
        if (fixing.isEmpty()) {
            own.filter(waiting -> covered.contains(key(waiting))).map(PullDecisions::label).ifPresent(labels::add);
        }
        own.ifPresent(waiting -> waiting.also().forEach(action -> labels.add(label(action, waiting))));
        asks.notices.stream().filter(notice -> covered.contains(notice.id())).flatMap(notice -> label(notice).stream()).forEach(labels::add);
        Optional<String> also = own.filter(waiting -> waiting.group().equals("work") && asked.isPresent()).flatMap(waiting -> notAsked(waiting, fixing.isPresent()));
        Optional<Question> question = asks.notices.stream().filter(notice -> covered.contains(notice.id()) && notice.id().startsWith(QUESTION)).findFirst().map(this::question);
        return new PullDecision(pull.repo() + "#" + pull.number(), merged.lead().map(Request::key), covered, held,
                labels.stream().filter(label -> !label.isEmpty()).distinct().collect(toImmutableList()), fixing, also, question);
    }

    /**
     * Settles what {@code lead} stands for as the user dismisses it, so one Dismiss clears the pull request; called before the lead itself
     * is cleared. Restoring {@code card}, the name its Undo uses, brings the cleared notices back too.
     */
    public void dismissRest(String lead, String card)
    {
        current().stream().filter(decision -> decision.lead().filter(lead::equals).isPresent()).flatMap(decision -> decision.covered().stream()).forEach(key -> {
            if (key.startsWith(WAIT)) {
                agenda.gotIt(key.substring(WAIT.length()));
            }
            else {
                notices.clear(key, Optional.of(card));
            }
        });
    }

    /**
     * Clears the card Decide shows about an item the user said needs nothing from them, with what it stands for, as its own Got it or Dismiss
     * does. An approval or a question stays, since only an answer lets its agent go on.
     */
    public void clear(String ref)
    {
        AgendaView view = agenda.today(Optional.empty());
        List<AppNotice> listed = notices.listed();
        // A pull request shows one card, its decision's lead, which may be an agent's.
        Set<String> leads = decide(view, listed, running.current()).stream().filter(decision -> ("pr:" + decision.pull()).equalsIgnoreCase(ref))
                .flatMap(decision -> decision.lead().stream()).collect(toImmutableSet());
        if (view.waiting().stream().anyMatch(waiting -> waiting.item().ref().equals(ref))) {
            dismissRest(WAIT + ref, WAIT + ref);
            agenda.gotIt(ref);
        }
        listed.stream().filter(notice -> notice.kind() != AppNotice.Kind.APPROVAL && notice.kind() != AppNotice.Kind.QUESTION)
                .filter(notice -> leads.contains(notice.id()) || AgendaRefs.task(notice.taskId()).equals(ref)).forEach(notice -> {
                    dismissRest(notice.id(), notice.id());
                    notices.clear(notice.id(), Optional.empty());
                });
    }

    /** The words a fix of the user's own pull request carries about its task's open question, with the user's answer when they gave one. */
    public Optional<String> questionNote(String ref, Optional<String> answer)
    {
        return current().stream().filter(decision -> decision.lead().filter((WAIT + ref)::equals).isPresent()).findFirst().flatMap(PullDecision::question)
                .map(question -> answer.map(text -> "You asked: “" + question.text() + "” The user answers: " + text.strip())
                        .orElse("Your question “" + question.text() + "” is still open. Ask it again if it still matters after this."));
    }

    /** The notices as alerts give them: a result waits quietly while another agent works on its pull request, and tells the user once that is done. */
    public List<AppNotice> quiet(List<AppNotice> listed)
    {
        if (listed.stream().noneMatch(PullDecisions::waits)) {
            return listed;
        }
        Set<Pull> worked = working(running.current());
        return listed.stream()
                .map(notice -> waits(notice) && pull(notice).filter(worked::contains).isPresent()
                        ? notice.delivered(AssistantReport.Delivery.PASSIVE, "It waits until the agent at work on the pull request is done.") : notice)
                .collect(toImmutableList());
    }

    private static boolean waits(AppNotice notice)
    {
        return notice.delivery() != AssistantReport.Delivery.PASSIVE
                && (notice.kind() == AppNotice.Kind.TURN_FINISHED || notice.kind() == AppNotice.Kind.FAILURE || notice.kind() == AppNotice.Kind.CI_ATTENTION);
    }

    private static Set<Pull> working(List<RunningTask> work)
    {
        return work.stream().filter(task -> task.status() == RunningTask.Status.RUNNING || task.status() == RunningTask.Status.WAITING)
                .flatMap(task -> task.pullRequestNumber().stream().mapToObj(number -> new Pull(Optional.of(task.workspaceId()), task.repository(), number)))
                .collect(toImmutableSet());
    }

    private record Pull(Optional<String> workspaceId, String repo, int number)
    {
        Pull
        {
            repo = repo.toLowerCase(Locale.ROOT);
        }

        /** The queue's own refs name no workspace. */
        boolean is(AgendaService.AsidePull aside)
        {
            return number == aside.number() && repo.equalsIgnoreCase(aside.repo()) && (aside.workspaceId().isEmpty() || aside.workspaceId().equals(workspaceId));
        }

        static Optional<Pull> of(AgendaTarget target)
        {
            return target.kind() != AgendaTarget.Kind.PULL ? Optional.empty()
                    : target.repo().flatMap(repo -> target.number().map(number -> new Pull(target.workspaceId(), repo, number)));
        }
    }

    /** The pull request a notice is about; a development task's result does not name its own, so its link does. */
    private Optional<Pull> pull(AppNotice notice)
    {
        if (notice.kind() == AppNotice.Kind.NEXT_WORK) {
            return Optional.empty();
        }
        Optional<String> workspaceId = Optional.of(notice.workspaceId());
        return notice.pullRequest().flatMap(PullRequestRef::parse).map(ref -> new Pull(workspaceId, ref.repoFullName(), ref.number()))
                .or(() -> taskId(notice).flatMap(tasks::find).flatMap(ownership::linkedPullRequest).map(pull -> new Pull(workspaceId, pull.repo(), pull.number())));
    }

    /** A rule's or an artifact's notice names no task. */
    private static Optional<TaskId> taskId(AppNotice notice)
    {
        try {
            return Optional.of(TaskId.valueOf(notice.taskId()));
        }
        catch (IllegalArgumentException other) {
            return Optional.empty();
        }
    }

    private static String key(AgendaView.Waiting waiting)
    {
        return WAIT + waiting.item().ref();
    }

    private static Request request(AgendaView.Waiting waiting)
    {
        AgendaView.Item item = waiting.item();
        boolean mine = waiting.group().equals("work");
        Kind kind = item.status().equals("fyi") ? Kind.NEWS : mine ? changes(waiting) ? Kind.ASK : Kind.STATE
                : item.action().equals("reply") ? Kind.PERSON : Kind.ASK;
        return new Request(key(waiting), kind, item.at().orElse(Instant.EPOCH), Optional.empty(), true);
    }

    /** People asked for changes of the user's own pull request. */
    private static boolean changes(AgendaView.Waiting waiting)
    {
        return waiting.group().equals("work") && waiting.item().action().equals("reply") && !waiting.item().status().equals("fyi");
    }

    private Kind kind(AppNotice notice)
    {
        return switch (notice.kind()) {
            case APPROVAL, STUCK, RECOVERY, QUEUE_PAUSED -> Kind.BLOCKED;
            case QUESTION -> notice.expiresAt().isPresent() ? Kind.BLOCKED : notice.id().startsWith(QUESTION) ? Kind.QUESTION : Kind.ASK;
            case FAILURE -> Kind.ASK;
            case CI_ATTENTION -> Kind.STATE;
            case NEXT_WORK -> Kind.NEWS;
            case TURN_FINISHED -> result(notice);
        };
    }

    /** What a finished turn leaves the user, as its card's recommended step reads it. */
    private Kind result(AppNotice notice)
    {
        ResultDigest digest = digest(notice);
        Optional<ResultDigest.Pull> pull = digest.pull();
        boolean open = pull.filter(found -> !found.state().equals("open")).isEmpty();
        if (notice.reviewId().isPresent()) {
            Optional<ResultDigest.Review> review = digest.review().filter(found -> open && found.submittedAt().isEmpty());
            boolean mine = pull.filter(ResultDigest.Pull::mine).isPresent();
            if (review.isEmpty()) {
                return Kind.NEWS;
            }
            ResultDigest.Review read = review.orElseThrow();
            if (read.currentHead().filter(head -> !head.equals(read.reviewedHead())).isPresent()) {
                // Whether to review someone's new commits is the agenda's ask.
                return mine || read.fixTask().isPresent() ? Kind.STATE : Kind.NEWS;
            }
            if (read.findings().stream().anyMatch(finding -> !finding.outdated())) {
                return mine ? Kind.FINDINGS : Kind.ASK;
            }
            return mine ? Kind.STATE : pull.filter(found -> !found.youApproved()).isPresent() ? Kind.ASK : Kind.NEWS;
        }
        if (notice.report().flatMap(AssistantReport::offer).isPresent()) {
            return Kind.ASK;
        }
        return open && pull.isPresent() ? Kind.STATE : Kind.NEWS;
    }

    private ResultDigest digest(AppNotice notice)
    {
        return digests.digest(new ResultDigestService.Request(notice.id(), notice.workspaceId(), notice.reviewId(), notice.pullRequest(), notice.turnId()));
    }

    private Question question(AppNotice notice)
    {
        List<String> options = digest(notice).options();
        return new Question(notice.message(), options.isEmpty() ? notice.report().map(AssistantReport::options).orElse(ImmutableList.of()) : options);
    }

    /** When the review behind a notice started to read; empty for any other notice. */
    private Optional<Instant> began(AppNotice notice)
    {
        return notice.reviewId().flatMap(id -> Optional.ofNullable(reviews.summarizeRuns(ImmutableSet.of(id)).get(id))).map(ReviewRunOverview::createdAt);
    }

    /** When the user last asked the notice's task for something; a step Shifting ran itself belongs to the message before it. */
    private Optional<Instant> asked(AppNotice notice)
    {
        return taskId(notice).flatMap(id -> Optional.ofNullable(turns.findLatest(ImmutableSet.of(id)).get(id)))
                .map(turn -> turn.developmentOrigin().map(DevelopmentTurnOrigin::parentUserTurnId).flatMap(turns::find).orElse(turn))
                .map(AgentTurn::createdAt);
    }

    /** What the pull request needs that the task's last message did not ask for. */
    private static Optional<String> notAsked(AgendaView.Waiting waiting, boolean fixing)
    {
        List<AgendaItem.Action> needs = new ArrayList<>();
        if (!fixing) {
            needs.add(action(waiting.item().action()));
        }
        waiting.also().forEach(action -> needs.add(action(action)));
        return needs.isEmpty() ? Optional.empty() : QueueFixes.words(needs.getFirst(), needs.subList(1, needs.size()));
    }

    private static AgendaItem.Action action(String name)
    {
        return AgendaItem.Action.valueOf(name.toUpperCase(Locale.ROOT));
    }

    private static String label(AgendaView.Waiting waiting)
    {
        return label(waiting.item().action(), waiting);
    }

    private static String label(String action, AgendaView.Waiting waiting)
    {
        return switch (action) {
            case "reply" -> waiting.group().equals("people") ? "the mention" : waiting.item().author().map(author -> author + "’s review").orElse("the review");
            case "rerun" -> "failed checks";
            case "open" -> "the conflict with its base branch";
            case "review" -> "the review request";
            case "re_review" -> "the new commits";
            default -> "";
        };
    }

    private static Optional<String> label(AppNotice notice)
    {
        return switch (notice.kind()) {
            case FAILURE -> Optional.of(notice.reviewId().isPresent() ? "the review that stopped" : "the task that stopped");
            case CI_ATTENTION -> Optional.of("CI Autofix");
            // A question the fix carries along shows in full.
            default -> Optional.empty();
        };
    }
}
