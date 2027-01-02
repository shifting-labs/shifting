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
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentInputDelivery;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.InvalidAgentRequestException;
import io.github.shiftinglabs.shifting.agent.core.QueueAgentInputCommand;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputId;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.ResolveApprovalCommand;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.SteerAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.QuestionToolInput;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ApprovalAnswer;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ContinueTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.OpenTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.QuestionAnswer;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.QueueTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.RemoveQueued;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ReplyToDecision;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.SendQueuedNow;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.TaskTarget;
import io.github.shiftinglabs.shifting.app.review.ReviewFindingService;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.github.shiftinglabs.shifting.agent.core.SentWords.typed;
import static io.github.shiftinglabs.shifting.app.companion.CompanionOutcome.done;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRefused.checked;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRefused.require;
import static java.util.Objects.requireNonNull;

/** What a phone does with a task that exists: goes on with it, queues for it, stops or steers its turn, answers what it asks, and opens it. */
@Component
class CompanionTaskCommands
{
    private final AgentTaskStore tasks;
    private final AgentTurnService turns;
    private final AgentTurnStore turnStore;
    private final QueuedInputStore queues;
    private final CompanionCatalogService catalog;
    private final AgentReviewStore reviews;
    private final ReviewFindingService reviewFindings;
    private final AgentApprovalStore approvals;
    private final AgentApprovalService decisions;
    private final Clock clock;

    CompanionTaskCommands(AgentTaskStore tasks, AgentTurnService turns, AgentTurnStore turnStore, QueuedInputStore queues, CompanionCatalogService catalog,
            AgentReviewStore reviews, ReviewFindingService reviewFindings, AgentApprovalStore approvals, AgentApprovalService decisions, Clock clock)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.turnStore = requireNonNull(turnStore, "turnStore is null");
        this.queues = requireNonNull(queues, "queues is null");
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.reviewFindings = requireNonNull(reviewFindings, "reviewFindings is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.decisions = requireNonNull(decisions, "decisions is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** Brings the task up on this Mac's screen, which the desktop does once the receipt says the Mac accepted it. */
    CompanionOutcome open(CompanionCall call, OpenTask open)
    {
        owned(open.workspaceId(), open.taskId());
        call.authorize();
        return done("Opened on the Mac", "openTask", open.taskId(), Optional.of(open.workspaceId()));
    }

    CompanionOutcome followUp(CompanionCall call, ContinueTask input)
    {
        AgentTask task = owned(input.workspaceId(), input.taskId());
        require(task.version() == input.expectedTaskVersion(), "The task changed; refresh it before sending a follow-up");
        Optional<AgentReview> review = CompanionTaskInput.openReview(reviews, task);
        require(CompanionTaskInput.availability(task, review.isPresent(), turnStore.findActive(task.id()).isPresent(), !queues.pending(task.id(), 1).isEmpty())
                .equals("available"), "This task cannot accept a follow-up now; refresh its current status");
        call.authorize();
        return review.map(open -> askReviewer(call, input, task.id(), open.id())).orElseGet(() -> startTurn(call, input, task.id()));
    }

    private CompanionOutcome askReviewer(CompanionCall call, ContinueTask input, TaskId task, String review)
    {
        try {
            // As the Reviewer composer sends it: under the review lock, only while the review is open.
            reviewFindings.sendMessage(review, input.expectedTaskVersion(), typed(input.text()), call.key(), ReviewFindingService.Delivery.TURN);
        }
        catch (RuntimeException failure) {
            // sendMessage has no admission callback; a turn under this request's key is what proves the review accepted it.
            if (turnStore.findByIdempotencyKey(task, call.key()).isEmpty()) {
                throw new CompanionRefused("The review is not ready for a follow-up; refresh its status on the Mac");
            }
            throw failure;
        }
        return done("Follow-up accepted by the review", "review", review, Optional.of(input.workspaceId()));
    }

    private CompanionOutcome startTurn(CompanionCall call, ContinueTask input, TaskId task)
    {
        AtomicBoolean admissionStarted = new AtomicBoolean();
        try {
            AgentTurn turn = turns.start(new StartAgentTurnCommand(task, input.expectedTaskVersion(), typed(input.text()), ImmutableList.of(), call.key()), () -> {
                call.authorize();
                admissionStarted.set(true);
            });
            return done("Follow-up accepted by the task", "turn", turn.id().toString(), Optional.of(input.workspaceId()));
        }
        catch (CompanionRefused refused) {
            throw refused;
        }
        catch (RuntimeException failure) {
            // The callback is before durable acceptance; failures after it may already have started provider work.
            if (!admissionStarted.get()) {
                throw new CompanionRefused("The task is not ready for a follow-up; refresh its status on the Mac");
            }
            throw failure;
        }
    }

    CompanionOutcome queue(CompanionCall call, QueueTask queue)
    {
        AgentTask task = owned(queue.workspaceId(), queue.taskId());
        require(task.version() == queue.expectedTaskVersion(), "The task changed; refresh it before sending");
        call.authorize();
        QueuedAgentInput queued;
        try {
            queued = turns.enqueue(new QueueAgentInputCommand(task.id(), queue.expectedTaskVersion(), typed(queue.text()), ImmutableList.of(), call.key(), Optional.empty(),
                    Optional.empty()));
        }
        // Refused before anything was queued.
        catch (AgentConflictException | InvalidAgentRequestException stale) {
            throw new CompanionRefused("The task cannot queue a message now; refresh its status");
        }
        return done("Queued after this turn", "queued", queued.id().toString(), Optional.of(queue.workspaceId()));
    }

    CompanionOutcome sendQueuedNow(CompanionCall call, SendQueuedNow now)
    {
        AgentTask task = owned(now.workspaceId(), now.taskId());
        AgentTurn turn = turn(now.taskId(), now.turnId());
        call.authorize();
        try {
            turns.steerQueued(task.id(), turn.id(), QueuedInputId.valueOf(now.queuedInputId()));
        }
        catch (AgentConflictException | QueuedInputNotFoundException | AgentUnavailableException stale) {
            throw new CompanionRefused("That message already ran, or the turn ended");
        }
        // What stands beside its words may not go into this turn; it still waits in line.
        catch (IllegalArgumentException kept) {
            throw CompanionRefused.of(kept, "That message cannot go into the running turn");
        }
        return done("Sent into the running turn", "turn", now.turnId(), Optional.of(now.workspaceId()));
    }

    CompanionOutcome removeQueued(CompanionCall call, RemoveQueued remove)
    {
        AgentTask task = owned(remove.workspaceId(), remove.taskId());
        call.authorize();
        try {
            turns.removeQueued(task.id(), QueuedInputId.valueOf(remove.queuedInputId()));
        }
        catch (AgentConflictException | QueuedInputNotFoundException stale) {
            throw new CompanionRefused("That message already ran");
        }
        return done("Removed from the queue", "queued", remove.queuedInputId(), Optional.of(remove.workspaceId()));
    }

    CompanionOutcome stop(CompanionCall call, TaskTarget task)
    {
        AgentTurn turn = turn(task.taskId(), task.turnId());
        call.authorize();
        // It may have ended on the way here, and its task gone on to a turn the phone had not seen.
        require(turns.cancelActive(turn.id()).isPresent(), "That turn is no longer running");
        return done("Stop requested for the observed turn", "turn", task.turnId(), Optional.empty());
    }

    CompanionOutcome steer(CompanionCall call, TaskTarget task, String text)
    {
        AgentTurn turn = turn(task.taskId(), task.turnId());
        call.authorize();
        AgentInputDelivery sent;
        try {
            sent = turns.steer(new SteerAgentTurnCommand(turn.id(), typed(text), ImmutableList.of(), call.key()));
        }
        // Both are thrown before anything reaches the provider, so nothing needs checking.
        catch (AgentConflictException stale) {
            throw new CompanionRefused("That turn is no longer running or ready for guidance");
        }
        catch (AgentUnavailableException unsupported) {
            throw new CompanionRefused("This task's agent cannot take guidance while it runs");
        }
        boolean uncertain = sent.state() == AgentInputDelivery.State.UNKNOWN || sent.state() == AgentInputDelivery.State.SENDING;
        require(sent.state() != AgentInputDelivery.State.FAILED, "The task did not accept the steering message");
        return new CompanionOutcome(uncertain ? "Steering delivery needs checking; it will not be repeated" : "Steering accepted by the task",
                new CompanionRequest.Result("turn", task.turnId(), Optional.empty()), uncertain);
    }

    CompanionOutcome answer(CompanionCall call, ReplyToDecision reply)
    {
        AgentApproval approval = checked(() -> approvals.find(ApprovalId.valueOf(reply.decisionId())).orElseThrow(), "That decision is no longer available");
        require(approval.request().taskId().toString().equals(reply.taskId()) && approval.request().turnId().toString().equals(reply.turnId()),
                "The decision belongs to another task or turn");
        require(approval.pending() && approval.request().expiresAt().toEpochMilli() == reply.sourceDeadline() && clock.millis() < reply.sourceDeadline(),
                "That decision expired or was already answered");
        ProviderApprovalRequest card = approval.request().providerRequest();
        boolean question = card.requestedPermissions().contains(ProviderApprovalRequest.QUESTION_TOOL);
        Map<String, String> answers = ImmutableMap.of();
        boolean allow;
        if (reply.answer() instanceof ApprovalAnswer answer) {
            allow = answer.decision().equals("allowOnce");
            require(!question || !allow, "Answer the questions shown on the decision card");
            // A phone that answers this way showed only what the Mac's status carries.
            require(!allow || CompanionAttentionReader.shows(card), "Your phone didn't show all of this; allow it on your computer");
        }
        else {
            require(question, "This decision does not ask a question");
            allow = true;
            answers = questionAnswers(card.detail(), ((QuestionAnswer) reply.answer()).answers());
        }
        require(card.availableDecisions().contains(allow ? ProviderApprovalRequest.Decision.ALLOW_ONCE : ProviderApprovalRequest.Decision.DENY),
                "That answer is not offered by this decision");
        call.authorize();
        require(clock.millis() < reply.sourceDeadline(), "This decision expired before its answer was accepted");
        decisions.resolve(new ResolveApprovalCommand(approval.request().id(), allow ? ApprovalDecision.Decision.ALLOW : ApprovalDecision.Decision.DENY, false, answers));
        return done("Decision answered", "decision", reply.decisionId(), Optional.empty());
    }

    private static Map<String, String> questionAnswers(String detail, Map<String, String> provided)
    {
        List<QuestionToolInput.Question> questions = QuestionToolInput.parse(detail).questions();
        require(!questions.isEmpty() && questions.size() <= 16, "This question card cannot be answered from the phone");
        Map<String, String> answers = new LinkedHashMap<>();
        for (QuestionToolInput.Question question : questions) {
            String text = question.question();
            String value = provided.get(question.id());
            // The desktop card offers typed Other answers for every question; each question still requires a nonblank answer.
            require(!text.isBlank() && value != null && !value.isBlank(), "Answer every question on the current card");
            require(answers.put(text, value) == null, "This question card has duplicate questions");
        }
        require(answers.size() == provided.size(), "An answer names a question that is not on the card");
        return ImmutableMap.copyOf(answers);
    }

    /** A task of the workspace the phone named, which this Mac still watches. */
    private AgentTask owned(String workspaceId, String taskId)
    {
        checked(() -> catalog.watchedWorkspace(workspaceId), "This workspace is no longer available");
        AgentTask task = checked(() -> tasks.find(TaskId.valueOf(taskId)).orElseThrow(), "That task is no longer available");
        require(task.workspaceId().filter(workspaceId::equals).isPresent(), "That task belongs to another workspace");
        return task;
    }

    /** The turn the phone saw, of the task it named. */
    private AgentTurn turn(String taskId, String turnId)
    {
        AgentTurn turn = checked(() -> turns.get(TurnId.valueOf(turnId)), "That turn is no longer available");
        require(turn.taskId().toString().equals(taskId), "That turn belongs to another task");
        return turn;
    }
}
