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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.agenda.AgendaView;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Act;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.AnswerStep;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Card;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.CloseWork;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Confirm;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Fact;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Fix;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.GotIt;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Hold;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Later;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Mark;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Option;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Part;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Pull;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.ReplyInThread;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Review;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Start;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Subject;
import io.github.shiftinglabs.shifting.app.home.PullDecisions;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.pr.AttentionPullRequest;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.steps.WaitingSteps;
import io.github.shiftinglabs.shifting.app.steps.WaitingSteps.Asked;
import io.github.shiftinglabs.shifting.app.steps.WaitingSteps.Waiting;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemState;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemView;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemCloser;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemClosing;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.PrActivitySummary;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.PullRequestStep;
import io.github.shiftinglabs.shifting.core.domain.PullRequestStep.State;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.companion.CompanionHomeSubjects.isLogin;
import static io.github.shiftinglabs.shifting.app.companion.CompanionHomeTaskCards.plural;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;

/**
 * The cards of the phone's Home that no agent raised: the Mac's waiting queue, the user's own pull requests whose branch can't merge, work that
 * is ready to close, and planned steps that wait for a click.
 */
@Component
class CompanionHomeQueueCards
{
    private static final int PARTS = 12;
    private static final int PEOPLE = 6;
    private static final int COMMITS = 5;
    private static final int CHECKS = 6;
    private static final Set<String> SIZES = ImmutableSet.of("S", "M", "L", "XL");

    private final CompanionHomeSubjects subjects;
    private final PullRequestService pullService;
    private final IssueDevelopmentStore issueTasks;
    private final WorkItemCloser closer;
    private final WaitingSteps steps;
    private final CredentialService credentials;

    CompanionHomeQueueCards(CompanionHomeSubjects subjects, PullRequestService pullService, IssueDevelopmentStore issueTasks, WorkItemCloser closer, WaitingSteps steps,
            CredentialService credentials)
    {
        this.subjects = requireNonNull(subjects, "subjects is null");
        this.pullService = requireNonNull(pullService, "pullService is null");
        this.issueTasks = requireNonNull(issueTasks, "issueTasks is null");
        this.closer = requireNonNull(closer, "closer is null");
        this.steps = requireNonNull(steps, "steps is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
    }

    /**
     * The Mac's waiting queue as its own Decide holds it: people before the user's own work, news last, each the longest waiting first. An
     * item whose offer an agent is already at work on stays out until that work is done.
     *
     * @param behind the keys of what another card of the same pull request already asks
     */
    List<Card> waiting(AgendaView view, Set<String> behind, List<RunningTask> working, Instant now)
    {
        Map<String, AttentionPullRequest> attention = view.waiting().isEmpty() ? ImmutableMap.of() : attention();
        List<AgendaView.Waiting> ordered = view.waiting().stream()
                .sorted(Comparator.comparingInt((AgendaView.Waiting entry) -> entry.item().status().equals("fyi") ? 2 : entry.group().equals("people") ? 0 : 1)
                        .thenComparing(entry -> entry.item().at().orElse(Instant.MAX)))
                .collect(toImmutableList());
        ImmutableList.Builder<Card> cards = ImmutableList.builder();
        for (AgendaView.Waiting waiting : ordered) {
            AgendaView.Item item = waiting.item();
            Optional<EventRead> read = Optional.ofNullable(view.reads().get(item.ref()));
            if (!item.status().equals("open") && !item.status().equals("fyi") || behind.contains(PullDecisions.WAIT + item.ref())
                    || read.filter(found -> underWay(item, found, working)).isPresent()) {
                continue;
            }
            cards.add(queued(waiting, read, pullKey(item.target()).map(attention::get), view.calendar(), now));
        }
        return cards.build();
    }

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
        AgendaTarget target = item.target();
        boolean pull = target.kind() == AgendaTarget.Kind.PULL && target.workspaceId().isPresent();
        boolean people = waiting.group().equals("people");
        // A person's question comes with the reply the read drafted, to edit before it posts.
        Optional<EventRead.Action> reply = read.flatMap(found -> found.actions().stream().filter(action -> action.kind() == EventRead.Action.Kind.REPLY).findFirst())
                .filter(action -> people && pull && action.text().isPresent());
        String kind = item.status().equals("fyi") ? "fyi" : queueKind(waiting, reply.isPresent());
        List<Option> options = new ArrayList<>();
        options.add(reply.map(action -> Option.of("reply", "Post reply", "Reply posted", action.thread()
                .<Act>map(root -> new ReplyInThread(target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow(), root, action.text()))
                .orElseGet(() -> write("comment", target, action.text())))).orElseGet(() -> step(item, false)));
        // Failing checks keep Rerun first while another run may pass; anything else that has a fix makes it the step.
        if (waiting.fixable()) {
            options.add(item.action().equals("rerun") && !waiting.failsAgain() ? options.size() : 0, Option.of("startTask", "Fix it", "Fix started", new Fix(item.ref())));
        }
        Optional<String> verdict = read.map(EventRead::why).filter(why -> !why.isBlank()).or(() -> Optional.of(item.why())).filter(why -> !why.isBlank());
        Subject subject = subjects.item(item);
        Optional<PullRequest> stored = target.repo().flatMap(repo -> target.number().flatMap(number -> subjects.stored(repo, number)));
        Optional<String> by = named(verdict.orElse(""), Stream.of(row.flatMap(found -> Optional.ofNullable(found.latestActivity())).flatMap(PrActivitySummary::actor),
                subject.author()).flatMap(Optional::stream).toList());
        return Card.saying("pick:" + item.ref(), kind, subject, verdict.orElse(item.title())).since(item.at().map(Instant::toEpochMilli))
                .facts(queueFacts(kind, row, waiting.checks())).options(options)
                // Got it keeps an ask quiet until something newer happens on it, as the Mac's own.
                .dismiss(Optional.of(Option.of("dismiss", "Got it", "Got it", new GotIt(item.ref(), true))).filter(_ -> item.reason().equals("asked")))
                .draft(reply.flatMap(EventRead.Action::text)).group(Optional.of(people ? "people" : "work")).size(item.size().filter(SIZES::contains)).by(by)
                .later(later(item, waiting.checks(), calendar, now)).parts(queueParts(kind, people, by, read, row, stored, waiting.checks())).build();
    }

    /** The item's own step, as the Mac's card or pick takes it; anything else opens the item on the phone. */
    static Option step(AgendaView.Item item, boolean pick)
    {
        AgendaTarget target = item.target();
        boolean pull = target.kind() == AgendaTarget.Kind.PULL && target.workspaceId().isPresent();
        return switch (item.action()) {
            case "start" -> !ItemTaskStarter.SOURCES.contains(AgendaRefs.kind(item.ref())) ? opens("Open")
                    : pick ? Option.of("start", "Start", "Task started", new Start(item.ref(), true))
                    : Option.of("startTask", "Start a task", "Task started", new Start(item.ref(), false));
            case "review" -> pull ? Option.of("review", "Start review", "Review started", review(target)) : opens("Open");
            case "re_review" -> pull ? Option.of("review", "Re-review", "Re-review started", review(target)) : opens("Open");
            case "rerun" -> pull ? Option.of("rerun", "Rerun checks", "Rerunning checks", write("rerun", target, Optional.empty())) : opens("Open");
            case "mark_ready" -> pull && !pick ? Option.of("markReady", "Mark ready", "Marked ready", write("markReady", target, Optional.empty())) : opens("Open");
            // The phone merges with its own sign-in, as its pull request page does, and opens the change when it has none.
            case "merge" -> pull ? Option.onPhone("merge", "Merge", "Merged") : opens("Open");
            case "reply" -> opens("Reply");
            case "answer" -> opens(pick ? "Open" : "Reply");
            default -> opens("Open");
        };
    }

    private static Option opens(String label)
    {
        return Option.onPhone("open", label, "Opened");
    }

    private static Review review(AgendaTarget target)
    {
        return new Review(target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow());
    }

    private static Pull write(String write, AgendaTarget target, Optional<String> text)
    {
        return new Pull(write, target.workspaceId().orElseThrow(), target.repo().orElseThrow(), target.number().orElseThrow(), text);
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
            case "checkFailed" -> row.map(AttentionPullRequest::failingChecks).orElse(ImmutableList.of()).stream()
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
        Predicate<String> other = login -> isLogin(login) && viewer.filter(login::equalsIgnoreCase).isEmpty();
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
        return logins.stream().filter(CompanionHomeSubjects::isLogin)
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

    static boolean busy(RunningTask task)
    {
        return switch (task.status()) {
            case RUNNING, WAITING, BLOCKED -> true;
            case COMPLETED, FAILED, STOPPED -> false;
        };
    }

    /** The user's own open pull requests whose branch is behind its base or conflicts with it, as their stored rows say. */
    List<Card> needs(Instant now)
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
                    options.add(Option.of("mergeBase", text("Merge " + base + " into the branch", 200), text("Merging " + base, 200),
                            new Pull("mergeBase", workspaceId, pr.repo(), pr.number(), Optional.empty())));
                }
                options.add(Option.of("rebase", "Rebase and force-push", "Rebasing", new Pull("rebase", workspaceId, pr.repo(), pr.number(), Optional.empty()))
                        .withConfirm(Optional.of(new Confirm(text("Rebasing rewrites the pushed commits" + Optional.ofNullable(pr.headRef()).map(head -> " on " + head).orElse("")
                                + "; anyone with them checked out must reset.", 600), "Rebase"))));
            }
            Optional<Instant> since = Optional.of(Optional.ofNullable(pr.activityAt()).orElse(pr.updatedAt())).map(at -> at.isAfter(now) ? now : at);
            cards.add(Card.saying(id, "outdated", subjects.pull(pr.repo(), pr.number(), Optional.of(workspaceId)), verdict).since(since.map(Instant::toEpochMilli))
                    .facts(ImmutableList.of(fact)).options(options).dismiss(Optional.of(Option.dismiss(id))).build());
        }
        return cards;
    }

    private static boolean open(PullRequest pr)
    {
        return pr.mergedAt() == null && "open".equalsIgnoreCase(pr.state());
    }

    /** Work whose linked pull requests and tasks are done, and whose close rule asks first, as on the Mac's Decide. */
    List<Card> closing()
    {
        return closer.waiting().stream().flatMap(item -> closeCard(item).stream()).collect(toImmutableList());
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
        Optional<Integer> number = jira ? Optional.empty() : number(ticket);
        Subject subject = new Subject(jira ? "jira" : "issue", "open", key, Optional.of(text(item.title(), 2000)), Optional.empty(), Optional.of(item.workspaceId()),
                number, Optional.empty(), Optional.of(item.id()), Optional.empty());
        List<Subject> pulls = item.links().stream().filter(link -> link.kind() == GoalItemKind.PULL_REQUEST).limit(3)
                .map(link -> new Subject("pullRequest", link.state() == GoalItemState.MERGED ? "merged" : link.state() == GoalItemState.ENDED ? "closed" : "open",
                        text(link.key(), 512), Optional.of(text(link.title(), 2000)), Optional.empty(), Optional.empty(), number(link), Optional.empty(), Optional.empty(),
                        Optional.empty()))
                .collect(toImmutableList());
        String status = closing.rule().status().orElse("Done");
        boolean failed = closing.stage() == WorkItemClosing.Stage.FAILED;
        String verdict = failed ? text(closing.detail(), 400) : jira ? "Move " + closing.source() + " to " + status + "? Its linked work is done."
                : "Close " + closing.source() + "? Its linked work is done.";
        String label = failed ? "Try again" : jira ? "Move to " + status : "Close " + closing.source();
        return Optional.of(Card.saying("close:" + item.id(), "close", subject, verdict).links(pulls).options(ImmutableList.of(
                Option.of("close", text(label, 200), jira ? "Moved to " + status : "Closed", new CloseWork(item.workspaceId(), item.id(), true)),
                Option.of("later", "Not now", "Not now", new CloseWork(item.workspaceId(), item.id(), false)))).build());
    }

    /**
     * The planned steps that wait for the user's click. A card here has room for three buttons, so each step has its own, not each pull request as
     * on the Mac. What may be there already has to be looked for first, and the phone shows no such place as it is now, not even a ticket, so that
     * waits on the Mac.
     */
    List<Card> steps()
    {
        return steps.list().stream().flatMap(waiting -> waiting.steps().stream().filter(asked -> asked.step().state() != State.UNSURE).map(asked -> stepCard(waiting, asked)))
                .collect(toImmutableList());
    }

    private Card stepCard(Waiting waiting, Asked asked)
    {
        PullRequestStep step = asked.step();
        Optional<String> workspace = Optional.of(step.workspaceId());
        Subject work = waiting.number().map(number -> subjects.pull(waiting.repository().orElseThrow(), number, workspace))
                .orElseGet(() -> CompanionHomeSubjects.task("waiting", waiting.title(), workspace, waiting.taskId()));
        // The phone takes the cards of two Macs about one pull request for the same when their names begin alike, up to the colon, so that part
        // names the step. It keeps a card that it answered away for the day. The revision brings back a step that failed again, and has a tap on
        // what the card said before refused.
        String id = "step-" + step.id() + ":" + step.revision();
        List<String> words = CompanionHomeTaskCards.sentWords(asked.words());
        // Nobody sends words that the card has no room to show.
        Option send = CompanionHomeTaskCards.fits(words) ? Option.of("send", asked.button(), asked.done(), new AnswerStep(step.workspaceId(), step.id(), step.revision(), true))
                : opens("Open");
        return Card.saying(id, "question", work, asked.question())
                .since((step.state() == State.ASKS ? asked.since() : Optional.of(step.updatedAt())).map(Instant::toEpochMilli))
                .facts(step.detail().stream().map(why -> new Fact("triangle-alert", text(why, 300), "warn", false)).collect(toImmutableList()))
                .context(words).options(ImmutableList.of(send,
                        Option.of("leave", "Leave out", "Left out", new AnswerStep(step.workspaceId(), step.id(), step.revision(), false)))).build();
    }

    private static Optional<Integer> number(GoalItemView link)
    {
        return PullRequestRef.parse(link.key()).map(PullRequestRef::number);
    }
}
