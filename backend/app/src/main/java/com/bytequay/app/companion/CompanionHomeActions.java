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
import com.bytequay.agent.core.AgentApprovalService;
import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTurn;
import com.bytequay.agent.core.AgentTurnService;
import com.bytequay.agent.core.ApprovalDecision;
import com.bytequay.agent.core.ApprovalId;
import com.bytequay.agent.core.ResolveApprovalCommand;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TurnId;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.bytequay.app.agenda.AgendaRefs;
import com.bytequay.app.agenda.AgendaService;
import com.bytequay.app.agenda.ItemTaskStarter;
import com.bytequay.app.assistant.AssistantFindings;
import com.bytequay.app.companion.CompanionCommandExecutor.Outcome;
import com.bytequay.app.companion.CompanionCommandExecutor.Refused;
import com.bytequay.app.companion.CompanionHomeContract.Act;
import com.bytequay.app.companion.CompanionHomeContract.Decide;
import com.bytequay.app.companion.CompanionHomeContract.Findings;
import com.bytequay.app.companion.CompanionHomeContract.GotIt;
import com.bytequay.app.companion.CompanionHomeContract.Held;
import com.bytequay.app.companion.CompanionHomeContract.Hide;
import com.bytequay.app.companion.CompanionHomeContract.Mark;
import com.bytequay.app.companion.CompanionHomeContract.Option;
import com.bytequay.app.companion.CompanionHomeContract.Pull;
import com.bytequay.app.companion.CompanionHomeContract.ResumeReview;
import com.bytequay.app.companion.CompanionHomeContract.Review;
import com.bytequay.app.companion.CompanionHomeContract.Start;
import com.bytequay.app.companion.CompanionHomeContract.StopTurn;
import com.bytequay.app.companion.CompanionHomeContract.Words;
import com.bytequay.app.companion.CompanionRequestContract.ContinueTask;
import com.bytequay.app.companion.CompanionRequestContract.HomeAction;
import com.bytequay.app.discussion.ReviewFixService;
import com.bytequay.app.review.AgentReviewProjection;
import com.bytequay.app.review.AgentReviewService;
import com.bytequay.app.service.pr.PullRequestRead;
import com.bytequay.app.service.pr.PullRequestService;
import com.bytequay.core.domain.CompanionRequest;
import com.bytequay.core.domain.PullRequestDetail;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * Takes the option a phone user tapped on a Home card, through the services the Mac's own controls use. The card is read again first, so
 * an option it no longer offers is refused; the tap is the user's authority for that one step and nothing more.
 */
@Component
public class CompanionHomeActions
{
    private final CompanionHomeReader home;
    private final AgentApprovalStore approvals;
    private final AgentApprovalService decisions;
    private final AgentTaskStore tasks;
    private final AgentTurnService turns;
    private final AgendaService agenda;
    private final ItemTaskStarter starts;
    private final AgentReviewService reviews;
    private final ReviewFixService reviewFixes;
    private final AssistantFindings findings;
    private final PullRequestService pulls;
    private final Clock clock;

    public CompanionHomeActions(CompanionHomeReader home, AgentApprovalStore approvals, AgentApprovalService decisions, AgentTaskStore tasks, AgentTurnService turns,
            AgendaService agenda, ItemTaskStarter starts, AgentReviewService reviews, ReviewFixService reviewFixes, AssistantFindings findings, PullRequestService pulls,
            Clock clock)
    {
        this.home = requireNonNull(home, "home is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.decisions = requireNonNull(decisions, "decisions is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.starts = requireNonNull(starts, "starts is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.reviewFixes = requireNonNull(reviewFixes, "reviewFixes is null");
        this.findings = requireNonNull(findings, "findings is null");
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * @param authorize checks the request is still current and its pairing still holds; it runs before anything changes
     * @param words sends words to a task as the phone's own follow-up does
     */
    Outcome run(HomeAction action, String key, Runnable authorize, Function<ContinueTask, Outcome> words)
    {
        Act act;
        String done;
        if (action.undo()) {
            act = home.undo(action.card(), action.option()).orElseThrow(() -> new Refused("That can no longer be taken back"));
            done = "Taken back";
        }
        else {
            Option option = home.offered(action.card()).flatMap(offered -> offered.stream().filter(each -> each.id().equals(action.option())).findFirst())
                    .orElseThrow(() -> new Refused("This card has changed"));
            require(option.act().isPresent(), "That opens on the phone");
            boolean answers = option.id().equals("answer");
            require(action.text().isPresent() == answers || option.id().equals("reply"), answers ? "Write an answer first" : "That option takes no words");
            act = action.text().map(text -> worded(option.act().orElseThrow(), text)).orElse(option.act().orElseThrow());
            done = option.done();
        }
        Optional<String> workspace = switch (act) {
            case Words value -> Optional.of(value.workspaceId());
            case Held value -> Optional.of(value.workspaceId());
            case Review value -> Optional.of(value.workspaceId());
            case Pull value -> Optional.of(value.workspaceId());
            default -> Optional.empty();
        };
        Outcome outcome = switch (act) {
            case Decide value -> {
                decide(value, authorize);
                yield null;
            }
            case Words value -> words.apply(new ContinueTask(value.workspaceId(), value.taskId(),
                    checked(() -> tasks.find(TaskId.valueOf(value.taskId())).orElseThrow(), "That task is no longer available").version(), value.text().orElseThrow()));
            case StopTurn value -> {
                AgentTurn turn = checked(() -> turns.get(TurnId.valueOf(value.turnId())), "That turn is no longer available");
                require(turn.taskId().toString().equals(value.taskId()) && turn.state().active(), "That turn is no longer running");
                authorize.run();
                turns.cancel(turn.id());
                yield null;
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
                yield null;
            }
            case Mark value -> {
                authorize.run();
                value.refs().forEach(ref -> checked(() -> agenda.mark(ref, value.mark()), "That pick is no longer on today's list"));
                yield null;
            }
            case GotIt value -> {
                authorize.run();
                checked(() -> value.seen() ? agenda.gotIt(value.ref()) : agenda.undoGotIt(value.ref()), "That pick is no longer on today's list");
                yield null;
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
                    throw new Refused("The task could not start; check the pick and the development model on the Mac", refused);
                }
                yield null;
            }
            case Review value -> {
                authorize.run();
                AgentReviewProjection review = checked(() -> reviews.start(value.workspaceId(), value.repo(), value.number(), ImmutableList.of(), Optional.empty()),
                        "The review could not start; check the review model on the Mac");
                // An open review that is idle runs again on what was pushed since, as the Mac's own Review does.
                if (review.activeTurn().isEmpty() && review.runs().stream().noneMatch(run -> run.active())) {
                    reviews.update(review.review().id());
                }
                yield null;
            }
            case Pull value -> {
                pull(value, authorize);
                yield null;
            }
            case Findings value -> {
                authorize.run();
                if (value.fix()) {
                    findings.fix(AgendaRefs.review(value.reviewId()), value.labels(), key);
                }
                else {
                    findings.post(AgendaRefs.review(value.reviewId()), value.labels());
                }
                yield null;
            }
            case ResumeReview value -> {
                authorize.run();
                checked(() -> reviews.resume(value.reviewId()), "The review is no longer open");
                yield null;
            }
            case Hide value -> {
                authorize.run();
                home.setHidden(value.cardId(), value.hidden());
                yield null;
            }
        };
        CompanionRequest.Result result = new CompanionRequest.Result("homeAction", action.card(), workspace);
        return outcome == null ? new Outcome(done, result, false) : new Outcome(done, result, outcome.uncertain());
    }

    /** The phone user's own words in place of the option's: an answer, or an edited reply. */
    private static Act worded(Act act, String text)
    {
        return switch (act) {
            case Decide decide -> new Decide(decide.approvalId(), decide.allow(), decide.forTask(),
                    decide.answers().keySet().stream().collect(toImmutableMap(question -> question, _ -> text)));
            case Words value -> new Words(value.workspaceId(), value.taskId(), Optional.of(text));
            case Pull value -> new Pull(value.write(), value.workspaceId(), value.repo(), value.number(), Optional.of(text));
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
                Optional.empty(), decide.forTask(), answers));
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

    private static <T> T checked(Supplier<T> operation, String reason)
    {
        try {
            return operation.get();
        }
        catch (Refused refused) {
            throw refused;
        }
        catch (RuntimeException unavailable) {
            throw new Refused(reason, unavailable);
        }
    }
}
