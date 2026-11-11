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
import com.bytequay.agent.core.AgentConflictException;
import com.bytequay.agent.core.AgentInputDelivery;
import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTurn;
import com.bytequay.agent.core.AgentTurnService;
import com.bytequay.agent.core.ApprovalDecision;
import com.bytequay.agent.core.ApprovalId;
import com.bytequay.agent.core.ResolveApprovalCommand;
import com.bytequay.agent.core.StartAgentTurnCommand;
import com.bytequay.agent.core.SteerAgentTurnCommand;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TurnId;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.core.store.AgentTurnStore;
import com.bytequay.agent.core.store.QueuedInputStore;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.bytequay.app.agenda.ItemTaskStarter;
import com.bytequay.app.assistant.AssistantService;
import com.bytequay.app.companion.CompanionRequestContract.ApprovalAnswer;
import com.bytequay.app.companion.CompanionRequestContract.AssistantMessage;
import com.bytequay.app.companion.CompanionRequestContract.ContinueTask;
import com.bytequay.app.companion.CompanionRequestContract.ExecutionTarget;
import com.bytequay.app.companion.CompanionRequestContract.PullRequestTarget;
import com.bytequay.app.companion.CompanionRequestContract.QuestionAnswer;
import com.bytequay.app.companion.CompanionRequestContract.ReplyTarget;
import com.bytequay.app.companion.CompanionRequestContract.ReplyToDecision;
import com.bytequay.app.companion.CompanionRequestContract.Request;
import com.bytequay.app.companion.CompanionRequestContract.StartReview;
import com.bytequay.app.companion.CompanionRequestContract.StartTask;
import com.bytequay.app.companion.CompanionRequestContract.StartWorkItem;
import com.bytequay.app.companion.CompanionRequestContract.Steer;
import com.bytequay.app.companion.CompanionRequestContract.Stop;
import com.bytequay.app.companion.CompanionRequestContract.TaskTarget;
import com.bytequay.app.companion.CompanionRequestContract.WritePullRequest;
import com.bytequay.app.review.AgentReviewService;
import com.bytequay.app.review.ReviewPublicationService;
import com.bytequay.app.service.pr.PullRequestRead;
import com.bytequay.app.service.pr.PullRequestService;
import com.bytequay.app.service.settings.SetupSettingsService;
import com.bytequay.app.workspace.WorkspaceHostingRead;
import com.bytequay.app.workspace.WorkspaceHostingService;
import com.bytequay.core.domain.CompanionRequest;
import com.bytequay.core.domain.CompanionSourceDeletion;
import com.bytequay.core.domain.MergeResult;
import com.bytequay.core.domain.PullRequestDetail;
import com.bytequay.core.hosting.WriteAuthorization;
import com.bytequay.core.review.ReviewDraft;
import com.bytequay.core.store.CompanionSourceStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static com.bytequay.app.companion.CompanionRequestContract.MESSAGE_PREFIX;
import static com.bytequay.app.companion.CompanionRequestContract.SHORT_LIFETIME;
import static java.util.Objects.requireNonNull;

/** Invokes the desktop's real services after durable admission; it never calls a provider from cloud input directly. */
@Component
public class CompanionCommandExecutor
{
    private final AssistantService assistant;
    private final SetupSettingsService setup;
    private final ItemTaskStarter starts;
    private final AgentReviewService reviews;
    private final AgentTurnService turns;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turnStore;
    private final QueuedInputStore queues;
    private final CompanionCatalogService catalog;
    private final CompanionWorkItemReader workItems;
    private final AgentApprovalStore approvals;
    private final AgentApprovalService decisions;
    private final WorkspaceHostingService hosting;
    private final PullRequestService pulls;
    private final ReviewPublicationService publications;
    private final CompanionPairingService pairing;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final CompanionSourceStore sources;

    public CompanionCommandExecutor(AssistantService assistant, SetupSettingsService setup, ItemTaskStarter starts, AgentReviewService reviews, AgentTurnService turns,
            AgentTaskStore tasks, AgentTurnStore turnStore, QueuedInputStore queues, CompanionCatalogService catalog, CompanionWorkItemReader workItems,
            AgentApprovalStore approvals, AgentApprovalService decisions, WorkspaceHostingService hosting, PullRequestService pulls,
            ReviewPublicationService publications, CompanionPairingService pairing, ObjectMapper mapper, Clock clock, CompanionSourceStore sources)
    {
        this.assistant = requireNonNull(assistant, "assistant is null");
        this.setup = requireNonNull(setup, "setup is null");
        this.starts = requireNonNull(starts, "starts is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turnStore = requireNonNull(turnStore, "turnStore is null");
        this.queues = requireNonNull(queues, "queues is null");
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.decisions = requireNonNull(decisions, "decisions is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.publications = requireNonNull(publications, "publications is null");
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.sources = requireNonNull(sources, "sources is null");
    }

    public record Outcome(String message, CompanionRequest.Result result, boolean uncertain) {}

    static class Refused
            extends RuntimeException
    {
        Refused(String message)
        {
            super(message);
        }
    }

    public Outcome execute(Request request, CompanionRequest accepted)
    {
        String key = MESSAGE_PREFIX + request.requestId();
        return switch (request.operation()) {
            case AssistantMessage message -> {
                String conversation = checked(() -> CompanionRequestContract.uuid(message.conversationId()), "Choose a valid Assistant conversation");
                require(message.text().length() <= AssistantService.MAXIMUM_TEXT, "The Assistant message is too long");
                require(setup.preferences().assistantEnabled(), "Enable Assistant on the Mac before sending a message");
                authorizePairing(request, accepted);
                String id = assistant.send(conversation, message.text(), message.context().visibleReferences(), message.context().onScreenReference(), key,
                        () -> authorizePairing(request, accepted));
                yield done("Message accepted by Assistant", "assistantMessage", id, Optional.empty());
            }
            case StartTask task -> startTask(request, accepted, task, key);
            case StartReview review -> {
                PullRequestRead route = route(review.target());
                current(request, accepted, review.target(), route);
                String id = reviews.startAtHead(review.target().workspaceId(), route.repository().fullPath(), review.target().number(), review.target().expectedHead(),
                        () -> authorize(request, accepted)).review().id();
                yield done("Review accepted by the Mac", "review", id, Optional.of(review.target().workspaceId()));
            }
            case StartWorkItem work -> startWorkItem(request, accepted, work, key);
            case ContinueTask task -> continueTask(request, accepted, task, key);
            case WritePullRequest write -> write(request, accepted, write);
            case Stop stop -> stop(request, accepted, stop.target());
            case Steer steer -> steer(request, accepted, steer.target(), steer.text(), key);
            case ReplyToDecision answer -> answer(request, accepted, answer);
        };
    }

    private Outcome startTask(Request request, CompanionRequest accepted, StartTask input, String key)
    {
        ItemTaskStarter.Start start = checked(() -> starts.freeText(input.workspaceId(), input.prompt()), "This workspace is no longer available");
        TaskId id = new TaskId(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
        AtomicBoolean effectStarted = new AtomicBoolean(tasks.find(id).isPresent());
        try {
            authorizePairing(request, accepted);
            ItemTaskStarter.Started started = starts.start(start, Optional.empty(), id, key,
                    persist -> pairing.authorized(accepted.grantId(), grant -> {
                        authorizePairing(request, accepted);
                        persist.run();
                        return true;
                    }), () -> authorizePairing(request, accepted), () -> effectStarted.set(true))
                    .orElseThrow(() -> new Refused("The workspace's development model is not ready"));
            return done("Task accepted by the Mac", "task", started.task().id().toString(), Optional.of(input.workspaceId()));
        }
        catch (RuntimeException failure) {
            if (!effectStarted.get()) {
                throw new Refused("The task could not start; check pairing and model readiness on the Mac");
            }
            throw new IllegalStateException("Task start needs checking on the Mac; it will not be repeated", failure);
        }
    }

    private Outcome startWorkItem(Request request, CompanionRequest accepted, StartWorkItem input, String key)
    {
        ItemTaskStarter.Start start = checked(() -> workItems.start(input.workspaceId(), input.workItemId(), input.expectedRevision(), input.source()),
                "The work item or its source changed; refresh before starting");
        TaskId id = new TaskId(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
        AtomicBoolean effectStarted = new AtomicBoolean();
        try {
            authorize(request, accepted);
            ItemTaskStarter.Started started = starts.startWorkItem(start, input.workItemId(), input.expectedRevision(), id, key,
                    persist -> pairing.authorized(accepted.grantId(), grant -> {
                        // Keep pairing -> SQLite lock order. Preparation and provider calls never run under this monitor.
                        authorize(request, accepted);
                        persist.run();
                        return true;
                    }), () -> {
                        authorize(request, accepted);
                        effectStarted.set(true);
                    }).orElseThrow(() -> new Refused("The workspace's development model is not ready"));
            return done("Work item task accepted by the Mac", "task", started.task().id().toString(), Optional.of(input.workspaceId()));
        }
        catch (RuntimeException failure) {
            if (!effectStarted.get()) {
                throw new Refused("The work item could not start; refresh its source and model readiness on the Mac");
            }
            // Jira may already have transitioned, or task/source admission may have committed. Never classify that as a safe refusal.
            throw new IllegalStateException("Work item start needs checking on the Mac; it will not be repeated", failure);
        }
    }

    private Outcome continueTask(Request request, CompanionRequest accepted, ContinueTask input, String key)
    {
        checked(() -> catalog.watchedWorkspace(input.workspaceId()), "This workspace is no longer available");
        TaskId id = TaskId.valueOf(input.taskId());
        AgentTask task = checked(() -> tasks.find(id).orElseThrow(), "That task is no longer available");
        require(task.workspaceId().filter(input.workspaceId()::equals).isPresent(), "That task belongs to another workspace");
        require(task.version() == input.expectedTaskVersion(), "The task changed; refresh it before sending a follow-up");
        require(CompanionTaskInput.availability(task, turnStore.findActive(id).isPresent(), !queues.pending(id, 1).isEmpty()).equals("available"),
                "This task cannot accept a follow-up now; refresh its current status");
        authorize(request, accepted);
        AtomicBoolean admissionStarted = new AtomicBoolean();
        try {
            AgentTurn turn = turns.start(new StartAgentTurnCommand(id, input.expectedTaskVersion(), input.text(), ImmutableList.of(), key), () -> {
                authorize(request, accepted);
                admissionStarted.set(true);
            });
            return done("Follow-up accepted by the task", "turn", turn.id().toString(), Optional.of(input.workspaceId()));
        }
        catch (Refused refused) {
            throw refused;
        }
        catch (RuntimeException failure) {
            // The callback is before durable acceptance; failures after it may already have started provider work.
            if (!admissionStarted.get()) {
                throw new Refused("The task is not ready for a follow-up; refresh its status on the Mac");
            }
            throw failure;
        }
    }

    private Outcome stop(Request request, CompanionRequest accepted, ExecutionTarget target)
    {
        return switch (target) {
            case TaskTarget task -> {
                AgentTurn turn = checked(() -> turns.get(TurnId.valueOf(task.turnId())), "That turn is no longer available");
                require(turn.taskId().toString().equals(task.taskId()), "That turn belongs to another task");
                authorize(request, accepted);
                turns.cancel(turn.id());
                yield done("Stop requested for the observed turn", "turn", task.turnId(), Optional.empty());
            }
            case ReplyTarget reply -> {
                authorize(request, accepted);
                try {
                    assistant.stopReply(CompanionRequestContract.uuid(reply.conversationId()), reply.replyId());
                }
                catch (AgentConflictException stale) {
                    throw new Refused("That Assistant reply is no longer running");
                }
                yield done("Stopped the observed Assistant reply", "assistantReply", reply.replyId(), Optional.empty());
            }
        };
    }

    private Outcome steer(Request request, CompanionRequest accepted, ExecutionTarget target, String text, String key)
    {
        return switch (target) {
            case TaskTarget task -> {
                AgentTurn turn = checked(() -> turns.get(TurnId.valueOf(task.turnId())), "That turn is no longer available");
                require(turn.taskId().toString().equals(task.taskId()), "That turn belongs to another task");
                authorize(request, accepted);
                AgentInputDelivery sent = turns.steer(new SteerAgentTurnCommand(turn.id(), text, ImmutableList.of(), key));
                boolean uncertain = sent.state() == AgentInputDelivery.State.UNKNOWN || sent.state() == AgentInputDelivery.State.SENDING;
                require(sent.state() != AgentInputDelivery.State.FAILED, "The task did not accept the steering message");
                yield new Outcome(uncertain ? "Steering delivery needs checking; it will not be repeated" : "Steering accepted by the task",
                        new CompanionRequest.Result("turn", task.turnId(), Optional.empty()), uncertain);
            }
            case ReplyTarget reply -> {
                authorize(request, accepted);
                try {
                    assistant.steerReply(CompanionRequestContract.uuid(reply.conversationId()), reply.replyId(), text);
                }
                catch (AgentConflictException stale) {
                    throw new Refused("That Assistant reply is no longer running or ready for guidance");
                }
                yield done("Steering accepted by the observed Assistant reply", "assistantReply", reply.replyId(), Optional.empty());
            }
        };
    }

    private Outcome answer(Request request, CompanionRequest accepted, ReplyToDecision reply)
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
        }
        else {
            require(question, "This decision does not ask a question");
            allow = true;
            answers = questionAnswers(card.detail(), ((QuestionAnswer) reply.answer()).answers());
        }
        require(card.availableDecisions().contains(allow ? ProviderApprovalRequest.Decision.ALLOW_ONCE : ProviderApprovalRequest.Decision.DENY),
                "That answer is not offered by this decision");
        authorize(request, accepted);
        require(clock.millis() < reply.sourceDeadline(), "This decision expired before its answer was accepted");
        decisions.resolve(new ResolveApprovalCommand(approval.request().id(), allow ? ApprovalDecision.Decision.ALLOW : ApprovalDecision.Decision.DENY,
                Optional.empty(), false, answers));
        return done("Decision answered", "decision", reply.decisionId(), Optional.empty());
    }

    private Map<String, String> questionAnswers(String detail, Map<String, String> provided)
    {
        try {
            JsonNode questions = mapper.readTree(detail).path("questions");
            require(questions.isArray() && !questions.isEmpty() && questions.size() <= 16, "This question card cannot be answered from the phone");
            Map<String, String> answers = new LinkedHashMap<>();
            for (JsonNode question : questions) {
                String text = question.path("question").asText("");
                String id = UUID.nameUUIDFromBytes(text.getBytes(StandardCharsets.UTF_8)).toString();
                String value = provided.get(id);
                // The desktop card offers typed Other answers for every question; each question still requires a nonblank answer.
                require(!text.isBlank() && value != null && !value.isBlank(), "Answer every question on the current card");
                require(answers.put(text, value) == null, "This question card has duplicate questions");
            }
            require(answers.size() == provided.size(), "An answer names a question that is not on the card");
            return ImmutableMap.copyOf(answers);
        }
        catch (IOException invalid) {
            throw new Refused("This question card cannot be answered from the phone");
        }
    }

    private Outcome write(Request request, CompanionRequest accepted, WritePullRequest write)
    {
        try {
            return write(request, accepted, write, new WriteAuthorization(() -> authorize(request, accepted)));
        }
        catch (WriteAuthorization.Refused refused) {
            throw new Refused("This action expired or the phone is no longer paired; refresh before sending it again");
        }
    }

    private Outcome write(Request request, CompanionRequest accepted, WritePullRequest write, WriteAuthorization authorization)
    {
        PullRequestRead route = route(write.target());
        PullRequestDetail detail = current(request, accepted, write.target(), route);
        String id = Long.toString(detail.id());
        switch (write.action()) {
            case "close" -> {
                require(detail.viewerCanWrite(), "You cannot close this pull request with the selected account");
                pulls.closePullRequest(route, authorization);
                return pullRequestDone("Pull request closed", id, write.target(), "closed");
            }
            case "approve" -> {
                require(!route.login().equalsIgnoreCase(detail.author()), "You cannot approve your own pull request");
                ReviewDraft draft = checked(() -> publications.draft(route), "The review draft is unavailable");
                require(draft.reviewPublication().isEmpty() && draft.body().isBlank() && draft.items().isEmpty(),
                        "Send or settle the existing review draft on the Mac before approving here");
                ReviewDraft saved = publications.saveReview(route, draft.version(), "", "APPROVE");
                current(request, accepted, write.target(), route);
                ReviewPublicationService.Publication sent = publications.approve(route, saved.version(), write.target().expectedHead(), authorization);
                return new Outcome(sent.uncertainReason().isPresent() ? "Approval outcome needs checking on the Mac" : "Pull request approved",
                        new CompanionRequest.Result("pullRequest", id, Optional.of(write.target().workspaceId()),
                                sent.uncertainReason().isPresent() ? Optional.empty() : Optional.of("approved")), sent.uncertainReason().isPresent());
            }
            case "merge" -> {
                require(detail.viewerCanWrite() && !detail.draft(), "This pull request is not ready to merge");
                require(detail.approvalCount() > 0 && detail.reviewers().stream().noneMatch(reviewer -> "CHANGES_REQUESTED".equalsIgnoreCase(reviewer.state())),
                        "The pull request needs approval before merging");
                require(detail.ciStatus() != PullRequestDetail.CiStatus.FAILING && !Boolean.FALSE.equals(detail.mergeable()), "Checks or conflicts block this merge");
                require(detail.recentActivity().stream().noneMatch(activity -> "review_thread".equals(activity.eventType()) && !activity.payload().resolved()),
                        "Resolve review threads before merging");
                boolean queue = detail.baseRef() != null && pulls.hasMergeQueue(route, detail.baseRef());
                require(queue || detail.ciStatus() != PullRequestDetail.CiStatus.PENDING && !"blocked".equalsIgnoreCase(detail.mergeableState()),
                        "The host is still waiting for checks or merge requirements");
                authorize(request, accepted);
                MergeResult merged = pulls.mergePullRequest(route, detail.id(), queue ? "when-ready" : "default", write.target().expectedHead(), authorization);
                require(merged.merged() || merged.queued() || merged.autoMergeEnabled(), "The host did not accept this merge");
                if (merged.merged()) {
                    return pullRequestDone("Pull request merged", id, write.target(), "merged");
                }
                return pullRequestDone(merged.queued() ? "Pull request entered the merge queue" : "Automatic merge enabled; waiting for hosting requirements",
                        id, write.target(), merged.queued() ? "mergeQueued" : "autoMergeEnabled");
            }
            default -> throw new Refused("This pull request action is unavailable");
        }
    }

    private PullRequestRead route(PullRequestTarget target)
    {
        return checked(() -> {
            WorkspaceHostingRead workspace = hosting.captureRead(target.workspaceId());
            require(Long.toString(workspace.session().accountId()).equals(target.hostingAccountId()), "The workspace's hosting account changed");
            return pulls.prepareRead(target.workspaceId(), workspace.repository().fullPath(), target.number());
        }, "The workspace or hosting account is no longer available");
    }

    private static Outcome pullRequestDone(String message, String id, PullRequestTarget target, String outcome)
    {
        return new Outcome(message, new CompanionRequest.Result("pullRequest", id, Optional.of(target.workspaceId()), Optional.of(outcome)), false);
    }

    private PullRequestDetail current(Request request, CompanionRequest accepted, PullRequestTarget target, PullRequestRead route)
    {
        PullRequestDetail detail = checked(() -> pulls.refreshForAction(route), "The pull request could not be refreshed");
        authorize(request, accepted);
        require(Long.toString(route.session().accountId()).equals(target.hostingAccountId()) && target.expectedHead().equalsIgnoreCase(detail.headSha()),
                "The pull request changed; view its current head before acting");
        require(detail.mergedAt() == null && "open".equalsIgnoreCase(detail.state()), "This pull request is no longer open");
        return detail;
    }

    private void authorize(Request request, CompanionRequest accepted)
    {
        authorizePairing(request, accepted);
        require(clock.millis() < Math.min(request.expiresAt(), request.createdAt() + SHORT_LIFETIME), "This action expired; refresh and send it again");
    }

    private void authorizePairing(Request request, CompanionRequest accepted)
    {
        requireSource(request, accepted);
        checked(() -> pairing.authorized(accepted.grantId(), grant -> {
            require(grant.phoneId().equals(accepted.phoneId()) && grant.accountScope().equals(accepted.accountScope()) && grant.macId().equals(accepted.macId()),
                    "The phone pairing changed");
            return grant;
        }), "This phone is no longer paired");
    }

    private void requireSource(Request request, CompanionRequest accepted)
    {
        // The phone clock may be ahead within the accepted skew; it cannot place an old request after a local deletion.
        long observedAt = Math.min(accepted.acceptedAt(), request.createdAt() - Math.min(request.createdAt(), 30_000));
        switch (request.operation()) {
            case AssistantMessage value -> requireSource(CompanionSourceDeletion.Kind.CONVERSATION, value.conversationId(), observedAt);
            case StartTask value -> requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.workspaceId(), observedAt);
            case StartWorkItem value -> requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.workspaceId(), observedAt);
            case StartReview value -> requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.target().workspaceId(), observedAt);
            case WritePullRequest value -> requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.target().workspaceId(), observedAt);
            case ContinueTask value -> {
                requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.workspaceId(), observedAt);
                requireSource(CompanionSourceDeletion.Kind.TASK, value.taskId(), observedAt);
            }
            case Stop value -> requireSource(value.target(), observedAt);
            case Steer value -> requireSource(value.target(), observedAt);
            case ReplyToDecision value -> requireSource(CompanionSourceDeletion.Kind.TASK, value.taskId(), observedAt);
        }
    }

    private void requireSource(ExecutionTarget target, long createdAt)
    {
        switch (target) {
            case TaskTarget value -> requireSource(CompanionSourceDeletion.Kind.TASK, value.taskId(), createdAt);
            case ReplyTarget value -> requireSource(CompanionSourceDeletion.Kind.CONVERSATION, value.conversationId(), createdAt);
        }
    }

    private void requireSource(CompanionSourceDeletion.Kind kind, String id, long createdAt)
    {
        String sourceId = kind == CompanionSourceDeletion.Kind.WORKSPACE ? id : CompanionRequestContract.uuid(id);
        require(!sources.deletedAfter(kind, sourceId, createdAt), "This source was deleted; refresh the Mac's current work before sending a new request");
    }

    private static Outcome done(String message, String kind, String id, Optional<String> workspace)
    {
        return new Outcome(message, new CompanionRequest.Result(kind, id, workspace), false);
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
        catch (RuntimeException unavailable) {
            throw new Refused(reason);
        }
    }
}
