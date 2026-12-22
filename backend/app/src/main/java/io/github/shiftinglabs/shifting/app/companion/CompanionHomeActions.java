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
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ResolveApprovalCommand;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.agenda.AgendaService;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agenda.QueueFixes;
import io.github.shiftinglabs.shifting.app.assistant.AssistantFindings;
import io.github.shiftinglabs.shifting.app.assistant.AssistantService;
import io.github.shiftinglabs.shifting.app.calendar.ReminderService;
import io.github.shiftinglabs.shifting.app.companion.CompanionCommandExecutor.Outcome;
import io.github.shiftinglabs.shifting.app.companion.CompanionCommandExecutor.Refused;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Act;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Ask;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.AskFinding;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.CloseWork;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Decide;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Findings;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Fix;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.GotIt;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Held;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Hide;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Hold;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Mark;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Option;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Pull;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Rate;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.ReplyInThread;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.RequestReview;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.ResolveFinding;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.ResolveThread;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Restart;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.ResumeReview;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Review;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Start;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.StopTurn;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Words;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ContinueTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.HomeAction;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.home.CardThreads;
import io.github.shiftinglabs.shifting.app.home.HomeDecisions;
import io.github.shiftinglabs.shifting.app.review.AgentReviewProjection;
import io.github.shiftinglabs.shifting.app.review.AgentReviewService;
import io.github.shiftinglabs.shifting.app.review.ReviewFindingService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemCloser;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.core.domain.HomeDecision;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.Reminder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * Takes the option a phone user tapped on a Home card, through the services the Mac's own controls use. The card is read again first, so
 * an option it no longer offers is refused; the tap is the user's authority for that one step and nothing more.
 */
@Component
public class CompanionHomeActions
{
    private static final Logger log = LoggerFactory.getLogger(CompanionHomeActions.class);
    // A cancelled provider normally exits within seconds; one that hangs past this leaves the task for the user.
    private static final Duration RESTART_WAIT = Duration.ofMinutes(10);
    private static final Duration RESTART_POLL = Duration.ofSeconds(1);
    // Options that set something aside rather than act, which the log draws in grey.
    private static final Set<String> QUIET = ImmutableSet.of("dismiss", "tomorrow", "less", "keep", "stop");
    private static final String PICK = "pick:";
    // A reminder's alert names `reminder:<id>:<the time it is for>`, and offers Done and Snooze.
    private static final String REMINDER = "reminder:";
    // What a pick's own buttons send; the other options on its id are its Decide card's.
    private static final Set<String> PICK_OPTIONS = ImmutableSet.of("tomorrow", "later:tomorrow", "less", "start", "review", "rerun");

    private final WorkItemCloser closer;
    private final CompanionHomeReader home;
    private final AgentApprovalStore approvals;
    private final AgentApprovalService decisions;
    private final AgentTaskStore tasks;
    private final AgentTurnService turns;
    private final AgendaService agenda;
    private final ItemTaskStarter starts;
    private final AgentReviewService reviews;
    private final ReviewFindingService reviewFindings;
    private final ReviewFixService reviewFixes;
    private final AssistantFindings findings;
    private final PullRequestService pulls;
    private final HomeDecisions decided;
    private final CardThreads threads;
    private final AssistantService assistant;
    private final QueueFixes fixes;
    private final ReminderService reminders;
    private final Clock clock;

    public CompanionHomeActions(CompanionHomeReader home, AgentApprovalStore approvals, AgentApprovalService decisions, AgentTaskStore tasks, AgentTurnService turns,
            AgendaService agenda, ItemTaskStarter starts, AgentReviewService reviews, ReviewFindingService reviewFindings, ReviewFixService reviewFixes,
            AssistantFindings findings, PullRequestService pulls, HomeDecisions decided, CardThreads threads, AssistantService assistant, QueueFixes fixes,
            ReminderService reminders, WorkItemCloser closer, Clock clock)
    {
        this.closer = requireNonNull(closer, "closer is null");
        this.home = requireNonNull(home, "home is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.decisions = requireNonNull(decisions, "decisions is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.starts = requireNonNull(starts, "starts is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.reviewFindings = requireNonNull(reviewFindings, "reviewFindings is null");
        this.reviewFixes = requireNonNull(reviewFixes, "reviewFixes is null");
        this.findings = requireNonNull(findings, "findings is null");
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.decided = requireNonNull(decided, "decided is null");
        this.threads = requireNonNull(threads, "threads is null");
        this.assistant = requireNonNull(assistant, "assistant is null");
        this.fixes = requireNonNull(fixes, "fixes is null");
        this.reminders = requireNonNull(reminders, "reminders is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * @param authorize checks the request is still current and its pairing still holds; it runs before anything changes
     * @param words sends words to a task as the phone's own follow-up does
     */
    Outcome run(HomeAction action, String key, Runnable authorize, Function<ContinueTask, Outcome> words)
    {
        if (action.card().startsWith(REMINDER)) {
            return remind(action, authorize);
        }
        // What the card was, read before the step runs, as the step may take the card away.
        Optional<CompanionHomeReader.Logged> logged = home.logged(action.card());
        Optional<List<Option>> offered = home.offered(action.card());
        if (offered.isEmpty()) {
            return gone(action, authorize);
        }
        Option option = offered.orElseThrow().stream().filter(each -> each.id().equals(action.option())).findFirst()
                .orElseThrow(() -> new Refused("This card has changed"));
        require(option.act().isPresent(), "That opens on the phone");
        boolean asks = option.act().orElseThrow() instanceof Ask || option.act().orElseThrow() instanceof AskFinding;
        boolean worded = asks || option.id().equals("answer");
        require(action.text().isPresent() == worded || option.id().equals("reply"), worded ? "Write it first" : "That option takes no words");
        Act act = asks ? option.act().orElseThrow() : action.text().map(text -> worded(option.act().orElseThrow(), text)).orElse(option.act().orElseThrow());
        // A review's Post sends the findings the user left in their review.
        if (act instanceof Findings findings && !findings.fix() && !action.findings().isEmpty()) {
            List<String> chosen = findings.labels().stream().filter(action.findings()::contains).collect(toImmutableList());
            require(!chosen.isEmpty(), "Those findings are no longer open");
            act = new Findings(findings.reviewId(), chosen, false);
        }
        String done = option.done();
        String label = option.label();
        Optional<String> workspace = switch (act) {
            case Words value -> Optional.of(value.workspaceId());
            case Held value -> Optional.of(value.workspaceId());
            case Review value -> Optional.of(value.workspaceId());
            case Pull value -> Optional.of(value.workspaceId());
            case ResolveThread value -> Optional.of(value.workspaceId());
            case ReplyInThread value -> Optional.of(value.workspaceId());
            case RequestReview value -> Optional.of(value.workspaceId());
            case CloseWork value -> Optional.of(value.workspaceId());
            default -> Optional.empty();
        };
        Optional<Outcome> outcome = switch (act) {
            case Decide value -> {
                decide(value, authorize);
                yield Optional.empty();
            }
            case Words value -> {
                // The phone cannot show what moved, so its answer waits for the check that will say whether the question still stands.
                require(!home.checking(action.card()), "Shifting is checking what changed. Try again in a moment");
                yield Optional.of(words.apply(new ContinueTask(value.workspaceId(), value.taskId(),
                        checked(() -> tasks.find(TaskId.valueOf(value.taskId())).orElseThrow(), "That task is no longer available").version(), value.text().orElseThrow())));
            }
            case StopTurn value -> {
                stop(value.taskId(), value.turnId(), authorize);
                yield Optional.empty();
            }
            case Restart value -> {
                goOn(stop(value.taskId(), value.turnId(), authorize), value.words());
                yield Optional.empty();
            }
            case Held value -> {
                AgentTask task = checked(() -> tasks.find(TaskId.valueOf(value.taskId())).filter(found -> found.workspaceId().filter(value.workspaceId()::equals).isPresent())
                        .orElseThrow(), "That task is no longer available");
                require(!reviewFixes.held(task).isEmpty(), "Those replies are no longer held");
                authorize.run();
                if (value.post()) {
                    reviewFixes.postNow(task);
                }
                else {
                    reviewFixes.keepBack(task);
                }
                yield Optional.empty();
            }
            case Mark value -> {
                authorize.run();
                value.refs().forEach(ref -> checked(() -> agenda.mark(ref, value.mark()), "That pick is no longer on today's list"));
                yield Optional.empty();
            }
            case Rate value -> {
                authorize.run();
                agenda.rate(value.worth());
                yield Optional.empty();
            }
            case GotIt value -> {
                authorize.run();
                checked(() -> home.seen(value.ref(), value.seen()), "That pick is no longer on today's list");
                yield Optional.empty();
            }
            case Hold value -> {
                authorize.run();
                checked(() -> agenda.hold(value.ref(), value.until(), value.time(), Optional.empty()), "That item can no longer be set aside");
                yield Optional.empty();
            }
            case Start value -> {
                authorize.run();
                // Both refuse before starting anything when the pick is gone or no model is ready; a failure after that needs checking.
                try {
                    if (value.pick()) {
                        agenda.start(value.ref());
                    }
                    else {
                        TaskId id = new TaskId(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
                        starts.start(starts.item(value.ref()), Optional.empty(), id, key).orElseThrow(() -> new Refused("The development model on the Mac isn't ready"));
                    }
                }
                catch (IllegalArgumentException | ResponseStatusException refused) {
                    throw Refused.of(refused, "The task could not start; check the pick and the development model on the Mac");
                }
                yield Optional.empty();
            }
            case Fix value -> {
                authorize.run();
                checked(() -> fixes.fix(value.ref(), Optional.empty(), home.questionNote(value.ref())),
                        "The fix could not start; check the pull request and the development model on the Mac");
                yield Optional.empty();
            }
            case Review value -> {
                authorize.run();
                AgentReviewProjection review = checked(() -> reviews.start(value.workspaceId(), value.repo(), value.number(), ImmutableList.of(), Optional.empty()),
                        "The review could not start; check the review model on the Mac");
                // An open review that is idle runs again on what was pushed since, as the Mac's own Review does.
                if (review.activeTurn().isEmpty() && review.runs().stream().noneMatch(run -> run.active())) {
                    reviews.update(review.review().id());
                }
                yield Optional.empty();
            }
            case Pull value -> {
                pull(value, authorize);
                yield Optional.empty();
            }
            case ResolveThread value -> {
                PullRequestRead route = checked(() -> pulls.prepareRead(value.workspaceId(), value.repo(), value.number()), "The pull request is no longer available");
                authorize.run();
                pulls.setReviewThreadResolved(route, value.rootCommentId(), value.resolved());
                yield Optional.empty();
            }
            case ReplyInThread value -> {
                String reply = value.text().filter(text -> !text.isBlank()).orElseThrow(() -> new Refused("Write a reply first"));
                PullRequestRead route = checked(() -> pulls.prepareRead(value.workspaceId(), value.repo(), value.number()), "The pull request is no longer available");
                authorize.run();
                pulls.replyToReviewComment(route, value.rootCommentId(), reply);
                yield Optional.empty();
            }
            case RequestReview value -> {
                PullRequestRead route = checked(() -> pulls.prepareRead(value.workspaceId(), value.repo(), value.number()), "The pull request is no longer available");
                authorize.run();
                pulls.updateReviewerRequest(route, value.login(), value.requested());
                yield Optional.empty();
            }
            case Findings value -> {
                authorize.run();
                if (value.fix()) {
                    findings.fix(AgendaRefs.review(value.reviewId()), value.labels(), key);
                }
                else {
                    findings.post(AgendaRefs.review(value.reviewId()), value.labels());
                }
                yield Optional.empty();
            }
            case ResumeReview value -> {
                authorize.run();
                checked(() -> reviews.resume(value.reviewId()), "The review is no longer open");
                yield Optional.empty();
            }
            case Hide value -> {
                authorize.run();
                home.setHidden(value.cardId(), value.hidden());
                yield Optional.empty();
            }
            case Ask value -> {
                authorize.run();
                String conversation = threads.open(value.thread());
                assistant.send(conversation, action.text().orElseThrow(), value.visible(), value.onScreen(), key, authorize);
                yield Optional.of(new Outcome("Asked the Assistant", new CompanionRequest.Result("assistantMessage", conversation, Optional.empty()), false));
            }
            case AskFinding value -> {
                authorize.run();
                checked(() -> reviewFindings.ask(value.reviewId(), Optional.of(value.findingId()), value.revision(), action.text().orElseThrow(), key),
                        "The review can no longer be asked");
                yield Optional.empty();
            }
            case CloseWork value -> {
                authorize.run();
                checked(() -> value.close() ? closer.close(value.workspaceId(), value.workItemId()) : closer.dismiss(value.workspaceId(), value.workItemId()),
                        value.close() ? "It couldn't be closed; see the work item" : "That work item changed; read it again");
                yield Optional.empty();
            }
            case ResolveFinding value -> {
                authorize.run();
                checked(() -> value.resolved() ? reviewFindings.resolveFinding(value.reviewId(), value.findingId(), value.version(), "")
                        : reviewFindings.reopenFinding(value.reviewId(), value.findingId(), value.version()), "That finding changed; read it again");
                yield Optional.empty();
            }
        };
        if (outcome.isPresent() && act instanceof Ask) {
            return outcome.orElseThrow();
        }
        // Rating the day, and asking or resolving a finding, decide nothing the log keeps.
        if (!(act instanceof Rate || act instanceof AskFinding || act instanceof ResolveFinding)) {
            logged.ifPresent(card -> record(action, done, card, label));
        }
        CompanionRequest.Result result = new CompanionRequest.Result("homeAction", action.card(), workspace);
        return new Outcome(done, result, outcome.map(Outcome::uncertain).orElse(false));
    }

    /**
     * A tap on a card or pick that is gone. Tomorrow or Less like this on a pick that very option already set aside, on the Mac or by an
     * earlier tap, is done: it answers as that tap did, with nothing done, logged or learned again, and so is a card's Clear. Anything
     * else is refused, so a pick that became a card, needs the user in a new way or is finished is never set aside by a tap made before.
     */
    private Outcome gone(HomeAction action, Runnable authorize)
    {
        boolean pick = action.card().startsWith(PICK) && PICK_OPTIONS.contains(action.option());
        Optional<AgendaDay.Mark> mark = switch (action.option()) {
            case "tomorrow", "later:tomorrow" -> Optional.of(AgendaDay.Mark.TOMORROW);
            case "less" -> Optional.of(AgendaDay.Mark.LESS);
            default -> Optional.empty();
        };
        String ref = pick ? action.card().substring(PICK.length()) : "";
        // The user's own pull request that is also behind its base or conflicting asks for them in Decide.
        if (pick && action.text().isEmpty() && mark.filter(value -> agenda.setAside(ref, value)).isPresent()
                && home.home().cards().stream().noneMatch(card -> card.id().equalsIgnoreCase("needs:" + AgendaRefs.id(ref)))) {
            authorize.run();
            return new Outcome(action.option().equals("less") ? "Fewer picks like this" : "Tomorrow",
                    new CompanionRequest.Result("homeAction", action.card(), Optional.empty()), false);
        }
        // A Clear on a card that is gone, cleared or answered on the Mac meanwhile, leaves it gone as the user wanted; nothing more is done.
        if (!pick && action.option().equals("dismiss") && action.text().isEmpty()) {
            authorize.run();
            return new Outcome("Dismissed", new CompanionRequest.Result("homeAction", action.card(), Optional.empty()), false);
        }
        throw new Refused(pick ? "That pick is no longer on today's list" : "This card has changed");
    }

    /**
     * Done or Snooze from a reminder's alert. One already done, moved on, edited to another time or deleted, here or on the Mac, is left as
     * it is: the tap answers as done, so a late Done never marks a repeating reminder's next time.
     */
    private Outcome remind(HomeAction action, Runnable authorize)
    {
        require(action.text().isEmpty() && (action.option().equals("done") || action.option().equals("snooze")), "This card has changed");
        String[] parts = action.card().substring(REMINDER.length()).split(":", -1);
        require(parts.length == 2 && parts[1].matches("[0-9]{1,15}"), "This card has changed");
        Instant at = Instant.ofEpochMilli(Long.parseLong(parts[1]));
        CompanionRequest.Result result = new CompanionRequest.Result("homeAction", action.card(), Optional.empty());
        Optional<Reminder> current = reminders.find(parts[0]).filter(reminder -> reminder.doneAt().isEmpty() && reminder.at().equals(at));
        authorize.run();
        if (current.isEmpty()) {
            return new Outcome("Already done", result, false);
        }
        if (action.option().equals("done")) {
            reminders.done(parts[0]);
            return new Outcome("Done", result, false);
        }
        reminders.snooze(parts[0], Optional.empty());
        return new Outcome("Snoozed for 10 minutes", result, false);
    }

    /** Keeps the decision for both Finished tabs; the step already ran, so a log that fails only loses its row. */
    private void record(HomeAction action, String done, CompanionHomeReader.Logged card, String label)
    {
        String option = action.option();
        int chosen = card.options().indexOf(label);
        String tone = option.equals("deny") ? "danger" : QUIET.contains(option) || option.startsWith("later:") ? "neutral" : "success";
        String outcome = option.startsWith("choice.") || option.equals("answer") ? "Sent: " + action.text().orElse(done.replaceFirst("^Answered: ", "")) : done;
        try {
            decided.record(new HomeDecision(UUID.randomUUID().toString(), action.card(), outcome.length() > 400 ? outcome.substring(0, 400) : outcome, Optional.of(option), tone,
                    card.verdict(), card.key(), card.options(), chosen < 0 ? Optional.empty() : Optional.of(chosen), HomeDecision.Source.PHONE, Optional.empty(), Optional.empty(),
                    clock.instant()));
        }
        catch (RuntimeException failure) {
            log.warn("Could not log the Home decision on {}", action.card(), failure);
        }
    }

    /**
     * Stops the turn a stuck card names, while it still runs, under the request's authority. It may end on the way to the stop, and its
     * task go on to a turn the phone had not seen; then nothing is stopped, and nothing goes on from it.
     */
    private AgentTurn stop(String taskId, String turnId, Runnable authorize)
    {
        AgentTurn turn = checked(() -> turns.get(TurnId.valueOf(turnId)), "That turn is no longer available");
        require(turn.taskId().toString().equals(taskId) && turn.state().active(), "That turn is no longer running");
        authorize.run();
        require(turns.cancelActive(turn.id()).isPresent(), "That turn is no longer running");
        return turn;
    }

    /**
     * Once the stopped turn has ended, sends the task Shifting's own follow-up, as one of its continuations, so its words never count as
     * the user's. A cancelled provider ends on its own time, so this waits off the request.
     */
    // ponytail: the wait lives in memory; a Mac restart while the turn stops drops the follow-up, and the stopped task waits for the user.
    private void goOn(AgentTurn stopped, String words)
    {
        Thread.ofVirtual().name("companion-restart-" + stopped.id()).start(() -> {
            Instant deadline = clock.instant().plus(RESTART_WAIT);
            try {
                while (!turns.get(stopped.id()).state().terminal()) {
                    if (!clock.instant().isBefore(deadline)) {
                        log.warn("Turn {} did not stop in time to restart it", stopped.id());
                        return;
                    }
                    Thread.sleep(RESTART_POLL);
                }
                long version = tasks.find(stopped.taskId()).orElseThrow().version();
                turns.start(new StartAgentTurnCommand(stopped.taskId(), version, words, ImmutableList.of(), AgentTurn.ASSISTANT_CONTINUATION_PREFIX + stopped.id()));
            }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            catch (RuntimeException failure) {
                log.warn("Could not restart the task of turn {}", stopped.id(), failure);
            }
        });
    }

    /** The phone user's own words in place of the option's: an answer, or an edited reply. */
    private static Act worded(Act act, String text)
    {
        return switch (act) {
            case Decide decide -> new Decide(decide.approvalId(), decide.allow(), decide.forTask(),
                    decide.answers().keySet().stream().collect(toImmutableMap(question -> question, _ -> text)));
            case Words value -> new Words(value.workspaceId(), value.taskId(), Optional.of(text));
            case Pull value -> new Pull(value.write(), value.workspaceId(), value.repo(), value.number(), Optional.of(text));
            case ReplyInThread value -> new ReplyInThread(value.workspaceId(), value.repo(), value.number(), value.rootCommentId(), Optional.of(text));
            default -> throw new Refused("That option takes no words");
        };
    }

    /** Answers the card while it still waits, with an answer it offers, as its own buttons do on the Mac. */
    private void decide(Decide decide, Runnable authorize)
    {
        AgentApproval approval = checked(() -> approvals.find(ApprovalId.valueOf(decide.approvalId())).orElseThrow(), "That decision is no longer available");
        require(approval.pending() && clock.millis() < approval.request().expiresAt().toEpochMilli(), "That decision expired or was already answered");
        ProviderApprovalRequest card = approval.request().providerRequest();
        ProviderApprovalRequest.Decision offered = !decide.allow() ? ProviderApprovalRequest.Decision.DENY
                : decide.forTask() ? ProviderApprovalRequest.Decision.ALLOW_FOR_TASK : ProviderApprovalRequest.Decision.ALLOW_ONCE;
        require(card.availableDecisions().contains(offered), "That answer is not offered by this decision");
        Map<String, String> answers = ImmutableMap.copyOf(decide.answers());
        require(answers.values().stream().noneMatch(String::isBlank), "Write an answer first");
        authorize.run();
        require(clock.millis() < approval.request().expiresAt().toEpochMilli(), "This decision expired before its answer was accepted");
        decisions.resolve(new ResolveApprovalCommand(approval.request().id(), decide.allow() ? ApprovalDecision.Decision.ALLOW : ApprovalDecision.Decision.DENY,
                decide.forTask(), answers));
    }

    /** Writes on the pull request as its page's own control does, from its head as read again now. */
    private void pull(Pull pull, Runnable authorize)
    {
        PullRequestRead route = checked(() -> pulls.prepareRead(pull.workspaceId(), pull.repo(), pull.number()), "The pull request is no longer available");
        PullRequestDetail detail = checked(() -> pulls.refreshForAction(route), "The pull request could not be refreshed");
        require(detail.mergedAt() == null && "open".equalsIgnoreCase(detail.state()), "This pull request is no longer open");
        authorize.run();
        switch (pull.write()) {
            case "markReady" -> {
                require(detail.draft(), "It's already ready for review");
                pulls.markReadyForReview(route);
            }
            case "markDraft" -> {
                require(!detail.draft(), "It's already a draft");
                pulls.markDraft(route);
            }
            case "rerun" -> pulls.rerunFailedChecks(route);
            case "mergeBase", "rebase" -> pulls.updateBranch(route, detail.headSha(), pull.write().equals("rebase"));
            case "comment" -> pulls.commentOnPullRequest(route, pull.text().filter(text -> !text.isBlank()).orElseThrow(() -> new Refused("Write a reply first")));
            default -> throw new IllegalStateException("Unknown pull request write " + pull.write());
        }
    }

    private static void require(boolean condition, String message)
    {
        if (!condition) {
            throw new Refused(message);
        }
    }

    /** A refusal says why in its own words; {@code reason} stands in for any other failure. */
    private static <T> T checked(Supplier<T> operation, String reason)
    {
        try {
            return operation.get();
        }
        catch (RuntimeException unavailable) {
            throw Refused.of(unavailable, reason);
        }
    }
}
