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
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.QuestionToolInput;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.assistant.AssistantService;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.AddRepository;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.AnswerWorkItemClose;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ApprovalAnswer;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.AssistantMessage;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ChangeIssue;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ChangePullRequest;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ChooseFlow;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ContinueTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.CreateWork;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.DraftWork;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ExecutionTarget;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.FindingAction;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.HomeAction;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.LinkWorkItem;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.OpenTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.PullRequestTarget;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.QuestionAnswer;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.QueueTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.RemoveQueued;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.RemoveRepository;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ReplyTarget;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ReplyToDecision;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Request;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.SendQueuedNow;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.SetWorkItemCloseRule;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ShareSignIn;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.StartReview;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.StartTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.StartWorkItem;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Steer;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Stop;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.SubmitReview;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.TaskTarget;
import io.github.shiftinglabs.shifting.app.review.AgentReviewService;
import io.github.shiftinglabs.shifting.app.review.ReviewFindingService;
import io.github.shiftinglabs.shifting.app.review.ReviewPublicationService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.pr.UnsavedPullRequests;
import io.github.shiftinglabs.shifting.app.service.settings.SetupSettingsService;
import io.github.shiftinglabs.shifting.app.workitem.UnifiedWorkItem;
import io.github.shiftinglabs.shifting.app.workitem.WorkDrafts;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemCloser;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemClosing;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemPublicationService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workspace.WatchRepositoryCommand;
import io.github.shiftinglabs.shifting.app.workspace.WatchRepositoryPreview;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceDeletionService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceException;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingRead;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.CloseRule;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.core.domain.CompanionSourceDeletion;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import io.github.shiftinglabs.shifting.core.review.ReviewDraft;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftItem;
import io.github.shiftinglabs.shifting.core.store.CompanionSourceStore;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.MESSAGE_PREFIX;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.SHORT_LIFETIME;
import static java.util.Objects.requireNonNull;

/** Invokes the desktop's real services after durable admission; it never calls a provider from cloud input directly. */
@Component
public class CompanionCommandExecutor
{
    private final AssistantService assistant;
    private final CompanionHomeActions home;
    private final SetupSettingsService setup;
    private final ItemTaskStarter starts;
    private final AgentReviewService reviews;
    private final ReviewFindingService reviewFindings;
    private final AgentReviewStore reviewStore;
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
    private final CompanionPairingService pairing;
    private final Clock clock;
    private final CompanionSourceStore sources;
    private final CompanionSignIns signIns;
    private final ReviewPublicationService publications;
    private final WorkspaceRepositoryService repositories;
    private final WorkItemService work;
    private final WorkItemCloser closer;
    private final CompanionWorkDrafts drafts;
    private final CompanionHostingChanges changes;
    private final UnsavedPullRequests unsaved;
    private final WorkspaceDeletionService deletion;

    public CompanionCommandExecutor(AssistantService assistant, CompanionHomeActions home, SetupSettingsService setup, ItemTaskStarter starts, AgentReviewService reviews,
            ReviewFindingService reviewFindings, AgentReviewStore reviewStore, AgentTurnService turns, AgentTaskStore tasks, AgentTurnStore turnStore, QueuedInputStore queues,
            CompanionCatalogService catalog, CompanionWorkItemReader workItems, AgentApprovalStore approvals, AgentApprovalService decisions, WorkspaceHostingService hosting,
            PullRequestService pulls, CompanionPairingService pairing, Clock clock, CompanionSourceStore sources, CompanionSignIns signIns,
            ReviewPublicationService publications, WorkspaceRepositoryService repositories, WorkspaceDeletionService deletion, WorkItemService work,
            WorkItemCloser closer, CompanionWorkDrafts drafts, CompanionHostingChanges changes, UnsavedPullRequests unsaved)
    {
        this.changes = requireNonNull(changes, "changes is null");
        this.unsaved = requireNonNull(unsaved, "unsaved is null");
        this.drafts = requireNonNull(drafts, "drafts is null");
        this.work = requireNonNull(work, "work is null");
        this.closer = requireNonNull(closer, "closer is null");
        this.assistant = requireNonNull(assistant, "assistant is null");
        this.home = requireNonNull(home, "home is null");
        this.setup = requireNonNull(setup, "setup is null");
        this.starts = requireNonNull(starts, "starts is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.reviewFindings = requireNonNull(reviewFindings, "reviewFindings is null");
        this.reviewStore = requireNonNull(reviewStore, "reviewStore is null");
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
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.sources = requireNonNull(sources, "sources is null");
        this.signIns = requireNonNull(signIns, "signIns is null");
        this.publications = requireNonNull(publications, "publications is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.deletion = requireNonNull(deletion, "deletion is null");
    }

    public record Outcome(String message, CompanionRequest.Result result, boolean uncertain) {}

    static class Refused
            extends RuntimeException
    {
        // A refusal gets two lines on the phone; longer words, or words on several lines, were not written to be read there.
        private static final int SENTENCE = 100;

        Refused(String message)
        {
            super(message);
        }

        Refused(String message, Throwable cause)
        {
            super(message, cause);
        }

        /**
         * What {@code failure} refuses. A service whose own rules said no says why in its own words, as the Mac's window shows them; any
         * other failure, and words that do not fit the phone, read as {@code otherwise}.
         */
        static Refused of(RuntimeException failure, String otherwise)
        {
            if (failure instanceof Refused refused) {
                return refused;
            }
            Optional<String> said = switch (failure) {
                case ResponseStatusException status -> Optional.ofNullable(status.getReason());
                // Its own words are the provider's diagnostic, written for the Mac's settings.
                case AgentProviderUnavailableException _ -> Optional.of("The model on the Mac isn't ready; check Settings → Models there");
                case IllegalArgumentException _, AgentConflictException _, WorkspaceException _ -> Optional.ofNullable(failure.getMessage());
                default -> Optional.empty();
            };
            return new Refused(said.filter(text -> !text.isBlank() && text.length() <= SENTENCE && text.lines().count() == 1).orElse(otherwise), failure);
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
                        review.commits(), () -> authorize(request, accepted)).review().id();
                yield done("Review accepted by the Mac", "review", id, Optional.of(review.target().workspaceId()));
            }
            case StartWorkItem work -> startWorkItem(request, accepted, work, key);
            case ContinueTask task -> continueTask(request, accepted, task, key);
            case Stop stop -> stop(request, accepted, stop.target());
            case Steer steer -> steer(request, accepted, steer.target(), steer.text(), key);
            case ReplyToDecision answer -> answer(request, accepted, answer);
            case HomeAction action -> {
                authorizePairing(request, accepted);
                yield home.run(action, key, () -> authorize(request, accepted), words -> continueTask(request, accepted, words, key));
            }
            case OpenTask open -> {
                owned(open.workspaceId(), open.taskId());
                authorize(request, accepted);
                yield done("Opened on the Mac", "openTask", open.taskId(), Optional.of(open.workspaceId()));
            }
            case QueueTask queue -> {
                AgentTask task = owned(queue.workspaceId(), queue.taskId());
                require(task.version() == queue.expectedTaskVersion(), "The task changed; refresh it before sending");
                authorize(request, accepted);
                QueuedAgentInput queued;
                try {
                    queued = turns.enqueue(new QueueAgentInputCommand(task.id(), queue.expectedTaskVersion(), queue.text(), ImmutableList.of(), key, Optional.empty(),
                            Optional.empty()));
                }
                // Refused before anything was queued.
                catch (AgentConflictException | InvalidAgentRequestException stale) {
                    throw new Refused("The task cannot queue a message now; refresh its status");
                }
                yield done("Queued after this turn", "queued", queued.id().toString(), Optional.of(queue.workspaceId()));
            }
            case SendQueuedNow now -> {
                AgentTask task = owned(now.workspaceId(), now.taskId());
                AgentTurn turn = checked(() -> turns.get(TurnId.valueOf(now.turnId())), "That turn is no longer available");
                require(turn.taskId().equals(task.id()), "That turn belongs to another task");
                authorize(request, accepted);
                try {
                    turns.steerQueued(task.id(), turn.id(), QueuedInputId.valueOf(now.queuedInputId()));
                }
                catch (AgentConflictException | QueuedInputNotFoundException | AgentUnavailableException stale) {
                    throw new Refused("That message already ran, or the turn ended");
                }
                yield done("Sent into the running turn", "turn", now.turnId(), Optional.of(now.workspaceId()));
            }
            case RemoveQueued remove -> {
                AgentTask task = owned(remove.workspaceId(), remove.taskId());
                authorize(request, accepted);
                try {
                    turns.removeQueued(task.id(), QueuedInputId.valueOf(remove.queuedInputId()));
                }
                catch (AgentConflictException | QueuedInputNotFoundException stale) {
                    throw new Refused("That message already ran");
                }
                yield done("Removed from the queue", "queued", remove.queuedInputId(), Optional.of(remove.workspaceId()));
            }
            case FindingAction action -> finding(request, accepted, action, key);
            case SubmitReview submit -> {
                AgentReview review = reviewOf(submit.target(), submit.reviewId());
                PullRequestRead route = route(submit.target());
                current(request, accepted, submit.target(), route);
                ReviewDraft draft = publications.draft(route);
                require(draft.items().stream().anyMatch(item -> item.included() && !item.published()),
                        "Your review has no comments to send; post the review from the pull request");
                // The sheet's words go first; text the Mac's draft already holds stays under them.
                String words = submit.body().orElse("");
                String body = draft.body().isBlank() ? words : words.isBlank() ? draft.body() : words.strip() + "\n\n" + draft.body().strip();
                ReviewDraft saved = local(() -> publications.saveReview(route, draft.version(), body, submit.event()));
                ReviewPublicationService.Publication sent = publications.submit(route, saved.version(), saved.body().strip(), submit.event(), submit.target().expectedHead());
                yield done(sent.uncertainReason().orElse("Review sent on GitHub"), "review", review.id(), Optional.of(submit.target().workspaceId()));
            }
            case AddRepository add -> addRepository(request, accepted, add);
            case LinkWorkItem link -> {
                checked(() -> catalog.watchedWorkspace(link.workspaceId()), "This repository is no longer here");
                authorize(request, accepted);
                GoalItemKind kind = GoalItemKind.valueOf(link.link());
                answered(() -> link.linked() ? work.link(link.workspaceId(), link.workItemId(), link.expectedRevision(), kind, link.key())
                        : work.unlink(link.workspaceId(), link.workItemId(), link.expectedRevision(), kind, link.key()), "This work item changed; refresh it and try again");
                yield done((link.linked() ? "Linked " : "Unlinked ") + link.key(), "workItem", link.workItemId(), Optional.of(link.workspaceId()));
            }
            case SetWorkItemCloseRule rule -> {
                checked(() -> catalog.watchedWorkspace(rule.workspaceId()), "This repository is no longer here");
                authorize(request, accepted);
                Optional<CloseRule> value = rule.mode().map(mode -> new CloseRule(CloseRule.Mode.valueOf(mode), rule.status(), rule.comment()));
                answered(() -> work.setCloseRule(rule.workspaceId(), rule.workItemId(), rule.expectedRevision(), value), "This work item changed; refresh it and try again");
                yield done(value.isEmpty() ? "Close rule off" : "Close rule saved", "workItem", rule.workItemId(), Optional.of(rule.workspaceId()));
            }
            case DraftWork draft -> {
                authorize(request, accepted);
                answered(() -> {
                    drafts.ask(draft.conversationId(), WorkDrafts.Destination.valueOf(draft.destination()), draft.text());
                    return draft;
                }, "The Mac couldn't start the draft");
                yield done("Drafting on the Mac", "workItem", draft.conversationId(), Optional.empty());
            }
            case CreateWork create -> {
                checked(() -> catalog.watchedWorkspace(create.workspaceId()), "This repository is no longer here");
                authorize(request, accepted);
                Optional<WorkItemPublicationService.Publication> jira = create.project().map(project -> new WorkItemPublicationService.Publication(
                        UnifiedWorkItem.Source.JIRA, 0, create.connectionId(), create.cloudId(), Optional.of(project), create.issueTypeId()));
                String id = answered(() -> drafts.create(create.conversationId(), create.workspaceId(), jira), "The work couldn't be created; see New work on the Mac").id();
                yield done("Created on the Mac", "workItem", id, Optional.of(create.workspaceId()));
            }
            case AnswerWorkItemClose answer -> {
                checked(() -> catalog.watchedWorkspace(answer.workspaceId()), "This repository is no longer here");
                authorize(request, accepted);
                if (!answer.close()) {
                    answered(() -> closer.dismiss(answer.workspaceId(), answer.workItemId()), "This work item changed; refresh it and try again");
                    yield done("Not now", "workItem", answer.workItemId(), Optional.of(answer.workspaceId()));
                }
                // The closer records a failure on the item, and a second close skips the comment it already posted, so Try again is safe.
                String said = answered(() -> closer.close(answer.workspaceId(), answer.workItemId()), "The issue or ticket couldn't be closed; see the work item on the Mac")
                        .closing().map(WorkItemClosing::detail).orElse("Closed");
                yield done(said, "workItem", answer.workItemId(), Optional.of(answer.workspaceId()));
            }
            case ChangePullRequest change when UnsavedPullRequests.named(change.target().workspaceId()).isPresent() -> {
                // A repository the phone names, which this host watches nowhere: GitHub is read now and changed with this host's sign-in.
                PullRequestTarget target = change.target();
                String name = UnsavedPullRequests.named(target.workspaceId()).orElseThrow();
                UnsavedPullRequests.Repository repository = checked(() -> unsaved.repository(name), "The Cloud host's GitHub sign-in can't see " + name);
                require(Long.toString(repository.accountId()).equals(target.hostingAccountId()), "The Cloud host's GitHub account changed");
                String baseRef = null;
                if (CompanionHostingChanges.atHead(change.change())) {
                    PrRawDetail now = checked(() -> unsaved.current(repository, target.number()), "The pull request could not be refreshed");
                    authorize(request, accepted);
                    require(target.expectedHead().equalsIgnoreCase(now.headSha()), "The pull request changed; view its current head before acting");
                    require(now.mergedAt() == null && "open".equalsIgnoreCase(now.state()), "This pull request is no longer open");
                    baseRef = now.baseRef();
                }
                else {
                    authorize(request, accepted);
                }
                String base = baseRef;
                String outcome = answered(() -> changes.named(repository, target.number(), target.expectedHead(), base, change.change()),
                        "GitHub didn't take the change; refresh and try again");
                yield done("Done on GitHub", "change", outcome, Optional.of(target.workspaceId()));
            }
            case ChangePullRequest change -> {
                PullRequestTarget target = change.target();
                PullRequestRead route = route(target);
                String baseRef = null;
                if (CompanionHostingChanges.atHead(change.change())) {
                    baseRef = current(request, accepted, target, route).baseRef();
                }
                else {
                    authorize(request, accepted);
                }
                String base = baseRef;
                String outcome = answered(() -> changes.pullRequest(route, target.expectedHead(), base, change.change()), "GitHub didn't take the change; refresh and try again");
                yield done("Done on GitHub", "change", outcome, Optional.of(target.workspaceId()));
            }
            case ChangeIssue change -> {
                Optional<String> name = UnsavedPullRequests.named(change.workspaceId());
                HostingTarget issues = name.isPresent()
                        ? checked(() -> unsaved.repository(name.orElseThrow()).target(), "The Cloud host's GitHub sign-in can't see " + name.orElseThrow())
                        : checked(() -> hosting.captureRead(change.workspaceId()), "The workspace or hosting account is no longer available").target();
                authorize(request, accepted);
                String outcome = answered(() -> changes.issue(issues, change.number(), change.change()), "GitHub didn't take the change; refresh and try again");
                yield done("Done on GitHub", "change", outcome, Optional.of(change.workspaceId()));
            }
            case RemoveRepository remove -> {
                checked(() -> catalog.watchedWorkspace(remove.workspaceId()), "This repository is no longer here");
                authorize(request, accepted);
                // Refused while a task runs there or cleans up: the phone offers Remove again once it ends.
                try {
                    deletion.delete(remove.workspaceId(), true, remove.repository());
                }
                catch (WorkspaceException | AgentConflictException busy) {
                    throw Refused.of(busy, "This repository can't be removed now; try again when its tasks end");
                }
                yield done("Removed " + remove.repository(), "repository", remove.workspaceId(), Optional.empty());
            }
            case ChooseFlow choose -> {
                // Waits out the Mac's sleep, as a server that is down leaves only iCloud; the newest choice wins whenever it comes.
                authorizePairing(request, accepted);
                require(clock.millis() < request.expiresAt(), "This choice expired; choose again");
                pairing.chooseFlow(choose.flow());
                yield done(choose.flow().server() ? "Phones use the server" : "Phones read for themselves", "flow", choose.flow().server() ? "server" : "phone",
                        Optional.empty());
            }
            case ShareSignIn share -> {
                authorize(request, accepted);
                yield new Outcome("Sent this Mac's sign-in", new CompanionRequest.Result("signIn", "accounts", Optional.empty(),
                        Optional.of(signIns.seal(share.publicKey(), share.provider(), request.requestId()))), false);
            }
        };
    }

    /**
     * One finding's action from the pull request's page. Changes to the review draft and the finding stay on this Mac; only Post now reaches
     * the host, through the draft, so one finding is never sent twice.
     */
    private Outcome finding(Request request, CompanionRequest accepted, FindingAction input, String key)
    {
        AgentReview review = reviewOf(input.target(), input.reviewId());
        Optional<String> workspace = Optional.of(input.target().workspaceId());
        return switch (input.action()) {
            case "ask" -> {
                authorize(request, accepted);
                local(() -> reviewFindings.ask(review.id(), Optional.of(input.findingId()), input.revision(), input.text().orElseThrow(), key));
                yield done("Asked the reviewer", "review", review.id(), workspace);
            }
            case "dismiss" -> {
                authorize(request, accepted);
                local(() -> reviewFindings.resolveFinding(review.id(), input.findingId(), input.version(), "Dismissed on iPhone"));
                yield done("Dismissed", "review", review.id(), workspace);
            }
            case "add" -> {
                PullRequestRead route = route(input.target());
                authorize(request, accepted);
                local(() -> publications.addFinding(route, publications.draft(route).version(), review.id(), input.findingId()));
                yield done("Added to your review", "review", review.id(), workspace);
            }
            case "remove" -> {
                PullRequestRead route = route(input.target());
                authorize(request, accepted);
                ReviewDraft draft = publications.draft(route);
                ReviewDraftItem item = unsent(draft, input.findingId()).orElseThrow(() -> new Refused("That finding is not in your review"));
                local(() -> publications.removeItem(route, draft.version(), item.id()));
                yield done("Removed from your review", "review", review.id(), workspace);
            }
            case "post" -> {
                PullRequestRead route = route(input.target());
                current(request, accepted, input.target(), route);
                ReviewDraft draft = publications.draft(route);
                ReviewDraft ready = unsent(draft, input.findingId()).isPresent() ? draft
                        : local(() -> publications.addFinding(route, draft.version(), review.id(), input.findingId()));
                ReviewDraftItem item = unsent(ready, input.findingId()).orElseThrow(() -> new Refused("This finding has no line to comment on"));
                ReviewPublicationService.Publication sent = publications.publishItem(route, ready.version(), item.id());
                yield done(sent.uncertainReason().orElse("Posted on GitHub"), "review", review.id(), workspace);
            }
            default -> throw new Refused("Unknown finding action");
        };
    }

    /** The open private review the phone named, of the pull request it named. */
    private AgentReview reviewOf(PullRequestTarget target, String reviewId)
    {
        AgentReview review = checked(() -> reviewStore.findReview(reviewId).orElseThrow(), "That review is no longer available");
        require(review.workspaceId().equals(target.workspaceId()) && review.number().equals(OptionalInt.of(target.number())),
                "That review belongs to another pull request");
        return review;
    }

    /** The finding's comment in the draft, not sent yet. */
    private static Optional<ReviewDraftItem> unsent(ReviewDraft draft, String findingId)
    {
        return draft.items().stream().filter(item -> item.findingId().equals(Optional.of(findingId)) && !item.published()).findFirst();
    }

    /** A change on this Mac only: a refusal leaves nothing half done, so it reads as refused, never uncertain. */
    private static <T> T local(Supplier<T> change)
    {
        try {
            return change.get();
        }
        catch (ReviewConflictException | IllegalArgumentException | IllegalStateException refused) {
            throw new Refused(Optional.ofNullable(refused.getMessage()).orElse("The review changed; read it again"), refused);
        }
    }

    /**
     * Adds a repository with the routing the desktop recommends, read again from GitHub here: a repository that isn't public, as GitHub says now,
     * needs its full name typed back, so no stale search result or altered request copies private code. One that needs a new fork gets it
     * only with the person's consent, which the request carries.
     */
    private Outcome addRepository(Request request, CompanionRequest accepted, AddRepository add)
    {
        WatchRepositoryPreview preview = checked(() -> repositories.previewWatch(add.repositoryId(), Optional.empty()), "That repository can't be read on GitHub now");
        String name = preview.selectedRepository().fullName();
        require(name.equals(add.fullName()), "That repository changed on GitHub; search for it again");
        require("public".equals(preview.visibility()) || add.confirm().filter(name::equals).isPresent(), "Confirm copying " + name + " before adding it");
        authorize(request, accepted);
        // The same repository again returns the workspace it already has.
        String added;
        try {
            added = repositories.watch(new WatchRepositoryCommand(add.repositoryId(), preview.recommendedTopology(), preview.fingerprint(), Optional.empty(),
                    add.createFork())).id();
        }
        catch (WorkspaceException | IllegalArgumentException | IllegalStateException refused) {
            throw Refused.of(refused, "That repository can't be added now");
        }
        return done("Added " + name, "repository", added, Optional.of(added));
    }

    /** A task of the workspace the phone named, which this Mac still watches. */
    private AgentTask owned(String workspaceId, String taskId)
    {
        checked(() -> catalog.watchedWorkspace(workspaceId), "This workspace is no longer available");
        AgentTask task = checked(() -> tasks.find(TaskId.valueOf(taskId)).orElseThrow(), "That task is no longer available");
        require(task.workspaceId().filter(workspaceId::equals).isPresent(), "That task belongs to another workspace");
        return task;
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
                    .orElseThrow(() -> new Refused("The development model on the Mac isn't ready"));
            return done("Task accepted by the Mac", "task", started.task().id().toString(), Optional.of(input.workspaceId()));
        }
        catch (RuntimeException failure) {
            if (!effectStarted.get()) {
                throw Refused.of(failure, "The task could not start; check pairing and model readiness on the Mac");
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
            ItemTaskStarter.Started started = starts.startWorkItem(start, input.prompt(), input.workItemId(), input.expectedRevision(), id, key,
                    persist -> pairing.authorized(accepted.grantId(), grant -> {
                        // Keep pairing -> SQLite lock order. Preparation and provider calls never run under this monitor.
                        authorize(request, accepted);
                        persist.run();
                        return true;
                    }), () -> {
                        authorize(request, accepted);
                        effectStarted.set(true);
                    }).orElseThrow(() -> new Refused("The development model on the Mac isn't ready"));
            return done("Work item task accepted by the Mac", "task", started.task().id().toString(), Optional.of(input.workspaceId()));
        }
        catch (RuntimeException failure) {
            if (!effectStarted.get()) {
                throw Refused.of(failure, "The work item could not start; refresh its source and model readiness on the Mac");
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
        Optional<AgentReview> review = CompanionTaskInput.openReview(reviewStore, task);
        require(CompanionTaskInput.availability(task, review.isPresent(), turnStore.findActive(id).isPresent(), !queues.pending(id, 1).isEmpty()).equals("available"),
                "This task cannot accept a follow-up now; refresh its current status");
        authorize(request, accepted);
        if (review.isPresent()) {
            String reviewId = review.orElseThrow().id();
            try {
                // As the Reviewer composer sends it: under the review lock, only while the review is open.
                reviewFindings.sendMessage(reviewId, input.expectedTaskVersion(), input.text(), key, ReviewFindingService.Delivery.TURN);
            }
            catch (RuntimeException failure) {
                // sendMessage has no admission callback; a turn under this request's key is what proves the review accepted it.
                if (turnStore.findByIdempotencyKey(id, key).isEmpty()) {
                    throw new Refused("The review is not ready for a follow-up; refresh its status on the Mac");
                }
                throw failure;
            }
            return done("Follow-up accepted by the review", "review", reviewId, Optional.of(input.workspaceId()));
        }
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
                // It may have ended on the way here, and its task gone on to a turn the phone had not seen.
                require(turns.cancelActive(turn.id()).isPresent(), "That turn is no longer running");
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
                AgentInputDelivery sent;
                try {
                    sent = turns.steer(new SteerAgentTurnCommand(turn.id(), text, ImmutableList.of(), key));
                }
                // Both are thrown before anything reaches the provider, so nothing needs checking.
                catch (AgentConflictException stale) {
                    throw new Refused("That turn is no longer running or ready for guidance");
                }
                catch (AgentUnavailableException unsupported) {
                    throw new Refused("This task's agent cannot take guidance while it runs");
                }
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

    private PullRequestRead route(PullRequestTarget target)
    {
        return checked(() -> {
            WorkspaceHostingRead workspace = hosting.captureRead(target.workspaceId());
            require(Long.toString(workspace.session().accountId()).equals(target.hostingAccountId()), "The workspace's hosting account changed");
            return pulls.prepareRead(target.workspaceId(), workspace.repository().fullPath(), target.number());
        }, "The workspace or hosting account is no longer available");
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
        // A Home answer that waited out the Mac's sleep stays good until its own expiry: its card, re-derived, says whether it still applies.
        long until = request.operation() instanceof HomeAction ? request.expiresAt() : Math.min(request.expiresAt(), request.createdAt() + SHORT_LIFETIME);
        require(clock.millis() < until, "This action expired; refresh and send it again");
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
            case FindingAction value -> requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.target().workspaceId(), observedAt);
            case SubmitReview value -> requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.target().workspaceId(), observedAt);
            case ContinueTask value -> {
                requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.workspaceId(), observedAt);
                requireSource(CompanionSourceDeletion.Kind.TASK, value.taskId(), observedAt);
            }
            case Stop value -> requireSource(value.target(), observedAt);
            case Steer value -> requireSource(value.target(), observedAt);
            case ReplyToDecision value -> requireSource(CompanionSourceDeletion.Kind.TASK, value.taskId(), observedAt);
            // A Home card is read again from the Mac's current data, so a deleted source has no card to act on.
            case HomeAction ignored -> {}
            case OpenTask value -> requireTask(value.workspaceId(), value.taskId(), observedAt);
            case QueueTask value -> requireTask(value.workspaceId(), value.taskId(), observedAt);
            case SendQueuedNow value -> requireTask(value.workspaceId(), value.taskId(), observedAt);
            case RemoveQueued value -> requireTask(value.workspaceId(), value.taskId(), observedAt);
            case ShareSignIn ignored -> {}
            case ChooseFlow ignored -> {}
            case AddRepository ignored -> {}
            case RemoveRepository value -> requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.workspaceId(), observedAt);
            case LinkWorkItem value -> requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.workspaceId(), observedAt);
            case SetWorkItemCloseRule value -> requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.workspaceId(), observedAt);
            case AnswerWorkItemClose value -> requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.workspaceId(), observedAt);
            case DraftWork ignored -> {}
            case CreateWork value -> requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.workspaceId(), observedAt);
            case ChangePullRequest value -> requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.target().workspaceId(), observedAt);
            case ChangeIssue value -> requireSource(CompanionSourceDeletion.Kind.WORKSPACE, value.workspaceId(), observedAt);
        }
    }

    private void requireTask(String workspaceId, String taskId, long observedAt)
    {
        requireSource(CompanionSourceDeletion.Kind.WORKSPACE, workspaceId, observedAt);
        requireSource(CompanionSourceDeletion.Kind.TASK, taskId, observedAt);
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

    /** Runs a work item change; a refusal says why in the service's own words, as the Mac's window does. */
    private static <T> T answered(Supplier<T> operation, String otherwise)
    {
        try {
            return operation.get();
        }
        catch (RuntimeException failure) {
            throw Refused.of(failure, otherwise);
        }
    }

    private static <T> T checked(Supplier<T> operation, String reason)
    {
        try {
            return operation.get();
        }
        catch (RuntimeException unavailable) {
            throw new Refused(reason, unavailable);
        }
    }
}
