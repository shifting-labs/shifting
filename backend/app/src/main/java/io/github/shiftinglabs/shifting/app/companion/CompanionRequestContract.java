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

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.base64;
import static java.util.Objects.requireNonNull;

/** The exact, versioned remote command wire; opaque names never select credentials or filesystem paths. */
public final class CompanionRequestContract
{
    public static final String MESSAGE_PREFIX = "companion:";
    static final long DAY = 86_400_000;
    static final long SHORT_LIFETIME = 300_000;
    static final long RECEIPT_LIFETIME = 30 * DAY;
    /** iCloud keeps a settled receipt this long, or renews a protected one by it; the phone keeps its own copy for RECEIPT_LIFETIME. */
    static final long CLOUD_RECEIPT_LIFETIME = 3 * DAY;
    /** A sign-in hand-over opens only with the one-time key its phone holds while it waits. */
    static final long SIGN_IN_RECEIPT_LIFETIME = 3_600_000;
    /** Even an outcome that stays unknown leaves once untouched this long, and its receipt with its last lease. */
    static final long HARD_LIFETIME = 90 * DAY;

    private CompanionRequestContract() {}

    public record SignedRequest(String payload, String signature)
    {
        public SignedRequest
        {
            base64(payload, 96 * 1024);
            base64(signature, 128);
        }
    }

    public record Authorization(int version, @JsonProperty("grantID") String grantId, String request)
    {
        public Authorization
        {
            checkArgument(version == 1, "Unsupported request authorization");
            grantId = uuid(grantId);
            base64(request, 64 * 1024);
        }
    }

    public record Request(int version, @JsonProperty("requestID") String requestId, @JsonProperty("phoneID") String phoneId,
            @JsonProperty("destinationMacID") String destinationMacId, String accountScope, long createdAt, long expiresAt, Operation operation)
    {
        public Request
        {
            checkArgument(version == 1, "Unsupported request version");
            requestId = uuid(requestId);
            phoneId = uuid(phoneId);
            destinationMacId = uuid(destinationMacId);
            checkArgument(accountScope != null && accountScope.matches("[0-9a-f]{64}"), "Invalid account scope");
            requireNonNull(operation, "operation is null");
            // A Home answer waits on the phone while its Mac sleeps; the Mac re-derives its card before acting on it.
            long maximum = operation instanceof AssistantMessage || operation instanceof StartTask || operation instanceof HomeAction || operation instanceof ChooseFlow
                    ? DAY : SHORT_LIFETIME;
            checkArgument(createdAt >= 0 && expiresAt <= 253_402_300_799_999L && expiresAt > createdAt && expiresAt - createdAt <= maximum, "Invalid request lifetime");
            if (operation instanceof ReplyToDecision reply) {
                checkArgument(expiresAt <= reply.sourceDeadline(), "Request outlives its decision");
            }
        }

        void current(long now)
        {
            checkArgument(createdAt <= now + 30_000 && now < expiresAt, "Remote request expired or is not yet valid");
        }
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = AssistantMessage.class, name = "assistantMessage"),
            @JsonSubTypes.Type(value = StartTask.class, name = "startTask"),
            @JsonSubTypes.Type(value = StartWorkItem.class, name = "startWorkItem"),
            @JsonSubTypes.Type(value = ContinueTask.class, name = "continueTask"),
            @JsonSubTypes.Type(value = StartReview.class, name = "startReview"),
            @JsonSubTypes.Type(value = Stop.class, name = "stop"),
            @JsonSubTypes.Type(value = Steer.class, name = "steer"),
            @JsonSubTypes.Type(value = ReplyToDecision.class, name = "replyToDecision"),
            @JsonSubTypes.Type(value = HomeAction.class, name = "homeAction"),
            @JsonSubTypes.Type(value = ShareSignIn.class, name = "shareSignIn"),
            @JsonSubTypes.Type(value = OpenTask.class, name = "openTask"),
            @JsonSubTypes.Type(value = QueueTask.class, name = "queueTask"),
            @JsonSubTypes.Type(value = SendQueuedNow.class, name = "sendQueuedNow"),
            @JsonSubTypes.Type(value = RemoveQueued.class, name = "removeQueued"),
            @JsonSubTypes.Type(value = FindingAction.class, name = "findingAction"),
            @JsonSubTypes.Type(value = SubmitReview.class, name = "submitReview"),
            @JsonSubTypes.Type(value = AddRepository.class, name = "addRepository"),
            @JsonSubTypes.Type(value = RemoveRepository.class, name = "removeRepository"),
            @JsonSubTypes.Type(value = LinkWorkItem.class, name = "linkWorkItem"),
            @JsonSubTypes.Type(value = SetWorkItemCloseRule.class, name = "setWorkItemCloseRule"),
            @JsonSubTypes.Type(value = AnswerWorkItemClose.class, name = "answerWorkItemClose"),
            @JsonSubTypes.Type(value = DraftWork.class, name = "draftWork"),
            @JsonSubTypes.Type(value = CreateWork.class, name = "createWork"),
            @JsonSubTypes.Type(value = ChangePullRequest.class, name = "changePullRequest"),
            @JsonSubTypes.Type(value = ChangeIssue.class, name = "changeIssue"),
            @JsonSubTypes.Type(value = ChooseFlow.class, name = "chooseFlow")})
    public sealed interface Operation
            permits AssistantMessage, StartTask, StartWorkItem, ContinueTask, StartReview, Stop, Steer, ReplyToDecision, HomeAction, ShareSignIn, OpenTask, QueueTask,
            SendQueuedNow, RemoveQueued, FindingAction, SubmitReview, AddRepository, RemoveRepository, LinkWorkItem, SetWorkItemCloseRule, AnswerWorkItemClose,
            DraftWork, CreateWork, ChangePullRequest, ChangeIssue, ChooseFlow {}

    public record AssistantMessage(@JsonProperty("conversationID") String conversationId, String text, AssistantContext context)
            implements Operation
    {
        public AssistantMessage
        {
            identifier(conversationId);
            CompanionRequestContract.text(text, 32 * 1024);
            requireNonNull(context, "context is null");
        }
    }

    public record AssistantContext(@JsonProperty("visible") List<String> visibleReferences, @JsonProperty("onScreen") Optional<String> onScreenReference,
            List<PullRequestTarget> observedPullRequests)
    {
        public AssistantContext
        {
            visibleReferences = ImmutableList.copyOf(visibleReferences);
            requireNonNull(onScreenReference, "onScreenReference is null");
            observedPullRequests = ImmutableList.copyOf(observedPullRequests);
            checkArgument(visibleReferences.size() <= 32 && observedPullRequests.size() <= 16, "Too much Assistant context");
            visibleReferences.forEach(CompanionRequestContract::identifier);
            onScreenReference.ifPresent(CompanionRequestContract::identifier);
            checkArgument(observedPullRequests.stream().map(target -> target.workspaceId() + ":" + target.hostingAccountId() + ":" + target.number())
                    .distinct().count() == observedPullRequests.size(), "Duplicate observed pull request");
        }
    }

    public record StartTask(@JsonProperty("workspaceID") String workspaceId, String prompt)
            implements Operation
    {
        public StartTask
        {
            identifier(workspaceId);
            text(prompt, 32 * 1024);
        }
    }

    public record PullRequestTarget(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("hostingAccountID") String hostingAccountId,
            int number, String expectedHead)
    {
        public PullRequestTarget
        {
            identifier(workspaceId);
            identifier(hostingAccountId);
            checkArgument(number > 0 && expectedHead != null && expectedHead.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"), "Invalid pull request target");
        }
    }

    public record ContinueTask(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("taskID") String taskId, long expectedTaskVersion, String text)
            implements Operation
    {
        public ContinueTask
        {
            identifier(workspaceId);
            taskId = uuid(taskId);
            checkArgument(expectedTaskVersion >= 0, "Invalid task version");
            CompanionRequestContract.text(text, 32 * 1024);
        }
    }

    /** Queues words to run after the task's current turn, as the Mac's Run next does. */
    public record QueueTask(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("taskID") String taskId, long expectedTaskVersion, String text)
            implements Operation
    {
        public QueueTask
        {
            identifier(workspaceId);
            taskId = uuid(taskId);
            checkArgument(expectedTaskVersion >= 0, "Invalid task version");
            CompanionRequestContract.text(text, 32 * 1024);
        }
    }

    /** Sends a queued input into the running turn now, as the Mac's Send now does. */
    public record SendQueuedNow(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("taskID") String taskId,
            @JsonProperty("queuedInputID") String queuedInputId, @JsonProperty("turnID") String turnId)
            implements Operation
    {
        public SendQueuedNow
        {
            identifier(workspaceId);
            taskId = uuid(taskId);
            queuedInputId = uuid(queuedInputId);
            turnId = uuid(turnId);
        }
    }

    /** Takes a queued input out of the task's queue before it runs. */
    public record RemoveQueued(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("taskID") String taskId,
            @JsonProperty("queuedInputID") String queuedInputId)
            implements Operation
    {
        public RemoveQueued
        {
            identifier(workspaceId);
            taskId = uuid(taskId);
            queuedInputId = uuid(queuedInputId);
        }
    }

    /**
     * Starts the work item's task at the revision and source the phone showed.
     *
     * @param prompt the user's own first message; empty sends the item's usual one
     */
    /**
     * Links a pull request or task to a work item, or unlinks it, at the revision the phone showed.
     *
     * @param link PULL_REQUEST or TASK
     * @param key a pull request's owner/repo#number, or a task's ID
     */
    public record LinkWorkItem(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("workItemID") String workItemId,
            @JsonProperty(value = "expectedRevision", required = true) long expectedRevision, String link, String key,
            @JsonProperty(value = "linked", required = true) boolean linked)
            implements Operation
    {
        public LinkWorkItem
        {
            identifier(workspaceId);
            identifier(workItemId);
            checkArgument(expectedRevision >= 0, "Invalid work item revision");
            checkArgument("PULL_REQUEST".equals(link) || "TASK".equals(link), "Invalid link");
            requireNonNull(key, "key is null");
            checkArgument(!key.isBlank() && key.length() <= 512 && key.chars().noneMatch(Character::isISOControl), "Invalid link");
        }
    }

    /**
     * Sets when a work item's issue or ticket closes, at the revision the phone showed.
     *
     * @param mode ASK or AUTO; none turns the rule off
     * @param status the Jira status to move a ticket to; none moves it to the first done status
     */
    public record SetWorkItemCloseRule(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("workItemID") String workItemId,
            @JsonProperty(value = "expectedRevision", required = true) long expectedRevision, Optional<String> mode, Optional<String> status,
            @JsonProperty(value = "comment", required = true) boolean comment)
            implements Operation
    {
        public SetWorkItemCloseRule
        {
            identifier(workspaceId);
            identifier(workItemId);
            checkArgument(expectedRevision >= 0, "Invalid work item revision");
            requireNonNull(mode, "mode is null");
            requireNonNull(status, "status is null");
            checkArgument(mode.isEmpty() || "ASK".equals(mode.orElseThrow()) || "AUTO".equals(mode.orElseThrow()), "Invalid close rule");
            status.ifPresent(value -> text(value, 256));
        }
    }

    /**
     * The person's words for new work, which this Mac's model drafts in the conversation the phone named.
     *
     * @param destination LOCAL, ISSUE or JIRA, which the draft keeps unless the words ask for another
     */
    public record DraftWork(@JsonProperty("conversationID") String conversationId, String destination, String text)
            implements Operation
    {
        public DraftWork
        {
            conversationId = uuid(conversationId);
            checkArgument("LOCAL".equals(destination) || "ISSUE".equals(destination) || "JIRA".equals(destination), "Invalid destination");
            CompanionRequestContract.text(text, 8_000);
        }
    }

    /**
     * Creates the conversation's drafted work in a repository; a Jira ticket names the site, project and work type the phone chose.
     */
    public record CreateWork(@JsonProperty("conversationID") String conversationId, @JsonProperty("workspaceID") String workspaceId,
            @JsonProperty("connectionID") Optional<String> connectionId, @JsonProperty("cloudID") Optional<String> cloudId, Optional<String> project,
            @JsonProperty("issueTypeID") Optional<String> issueTypeId)
            implements Operation
    {
        public CreateWork
        {
            conversationId = uuid(conversationId);
            identifier(workspaceId);
            requireNonNull(connectionId, "connectionId is null");
            requireNonNull(cloudId, "cloudId is null");
            requireNonNull(project, "project is null");
            requireNonNull(issueTypeId, "issueTypeId is null");
            checkArgument(connectionId.isPresent() == cloudId.isPresent() && cloudId.isPresent() == project.isPresent() && project.isPresent() == issueTypeId.isPresent(),
                    "A Jira ticket needs its site, project and work type");
            connectionId.ifPresent(CompanionRequestContract::identifier);
            cloudId.ifPresent(CompanionRequestContract::identifier);
            issueTypeId.ifPresent(CompanionRequestContract::identifier);
            project.ifPresent(value -> checkArgument(value.matches("[A-Z][A-Z0-9_]{0,31}"), "Invalid Jira project"));
        }
    }

    /** Makes a change on a pull request with this computer's own sign-in, as the phone would make it on GitHub itself. */
    public record ChangePullRequest(PullRequestTarget target, PullRequestChange change)
            implements Operation
    {
        public ChangePullRequest
        {
            requireNonNull(target, "target is null");
            requireNonNull(change, "change is null");
        }
    }

    /** Makes a change on an issue of the workspace's repository with this computer's own sign-in. */
    /** A phone's choice of how the account's phones read and write; this Mac keeps the newest. */
    public record ChooseFlow(CompanionHttpContract.Flow flow)
            implements Operation
    {
        public ChooseFlow
        {
            requireNonNull(flow, "flow is null");
        }
    }

    public record ChangeIssue(@JsonProperty("workspaceID") String workspaceId, int number, IssueChange change)
            implements Operation
    {
        public ChangeIssue
        {
            identifier(workspaceId);
            checkArgument(number > 0, "Invalid issue number");
            requireNonNull(change, "change is null");
        }
    }

    /** What a pull request change does; threads and comments are named by GitHub's own node IDs, as the phone read them. */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = ReviewChange.class, name = "review"),
            @JsonSubTypes.Type(value = MergeChange.class, name = "merge"),
            @JsonSubTypes.Type(value = CloseChange.class, name = "close"),
            @JsonSubTypes.Type(value = DeleteBranchChange.class, name = "deleteBranch"),
            @JsonSubTypes.Type(value = RerunChange.class, name = "rerun"),
            @JsonSubTypes.Type(value = UpdateBranchChange.class, name = "updateBranch"),
            @JsonSubTypes.Type(value = ResolveChange.class, name = "resolve"),
            @JsonSubTypes.Type(value = CommentChange.class, name = "comment"),
            @JsonSubTypes.Type(value = ReplyChange.class, name = "reply"),
            @JsonSubTypes.Type(value = ViewedChange.class, name = "viewed"),
            @JsonSubTypes.Type(value = ReactChange.class, name = "react")})
    public sealed interface PullRequestChange
            permits ReviewChange, MergeChange, CloseChange, DeleteBranchChange, RerunChange, UpdateBranchChange, ResolveChange, CommentChange, ReplyChange, ViewedChange,
            ReactChange {}

    /** Approve may go without words; Comment and Request changes need them. */
    public record ReviewChange(String event, String body)
            implements PullRequestChange
    {
        public ReviewChange
        {
            checkArgument(event != null && ImmutableSet.of("COMMENT", "APPROVE", "REQUEST_CHANGES").contains(event), "Invalid review event");
            if (event.equals("APPROVE")) {
                checkArgument(body != null && body.getBytes(StandardCharsets.UTF_8).length <= 32 * 1024, "Review words are too large");
            }
            else {
                CompanionRequestContract.text(body, 32 * 1024);
            }
        }
    }

    public record MergeChange()
            implements PullRequestChange {}

    public record CloseChange()
            implements PullRequestChange {}

    public record DeleteBranchChange()
            implements PullRequestChange {}

    public record RerunChange(long job)
            implements PullRequestChange
    {
        public RerunChange
        {
            checkArgument(job > 0, "Invalid job");
        }
    }

    public record UpdateBranchChange(boolean rebase)
            implements PullRequestChange {}

    public record ResolveChange(String thread, boolean resolved)
            implements PullRequestChange
    {
        public ResolveChange
        {
            identifier(thread);
        }
    }

    public record CommentChange(String body)
            implements PullRequestChange
    {
        public CommentChange
        {
            CompanionRequestContract.text(body, 32 * 1024);
        }
    }

    public record ReplyChange(String thread, String body)
            implements PullRequestChange
    {
        public ReplyChange
        {
            identifier(thread);
            CompanionRequestContract.text(body, 32 * 1024);
        }
    }

    public record ViewedChange(String path, boolean viewed)
            implements PullRequestChange
    {
        public ViewedChange
        {
            checkArgument(path != null && !path.isEmpty() && path.getBytes(StandardCharsets.UTF_8).length <= 4096 && path.chars().noneMatch(Character::isISOControl),
                    "Invalid file path");
        }
    }

    public record ReactChange(String subject, String content, boolean add)
            implements PullRequestChange
    {
        public ReactChange
        {
            identifier(subject);
            checkArgument(content != null && ImmutableSet.of("THUMBS_UP", "THUMBS_DOWN", "LAUGH", "HOORAY", "CONFUSED", "HEART", "ROCKET", "EYES").contains(content),
                    "Invalid reaction");
        }
    }

    /** What an issue change does. */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({@JsonSubTypes.Type(value = IssueComment.class, name = "comment"), @JsonSubTypes.Type(value = IssueState.class, name = "state")})
    public sealed interface IssueChange
            permits IssueComment, IssueState {}

    public record IssueComment(String body)
            implements IssueChange
    {
        public IssueComment
        {
            CompanionRequestContract.text(body, 32 * 1024);
        }
    }

    /** Closes the issue for a reason, {@code completed} or {@code not_planned}, or reopens it when there is none. */
    public record IssueState(Optional<String> close)
            implements IssueChange
    {
        public IssueState
        {
            requireNonNull(close, "close is null");
            close.ifPresent(value -> checkArgument(value.equals("completed") || value.equals("not_planned"), "Invalid close reason"));
        }
    }

    /** Closes a work item's issue or ticket now ({@code close}), or answers Not now. */
    public record AnswerWorkItemClose(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("workItemID") String workItemId,
            @JsonProperty(value = "close", required = true) boolean close)
            implements Operation
    {
        public AnswerWorkItemClose
        {
            identifier(workspaceId);
            identifier(workItemId);
        }
    }

    public record StartWorkItem(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("workItemID") String workItemId,
            @JsonProperty(value = "expectedRevision", required = true) long expectedRevision, CompanionWorkItemContract.Source source, Optional<String> prompt)
            implements Operation
    {
        public StartWorkItem
        {
            identifier(workspaceId);
            identifier(workItemId);
            checkArgument(expectedRevision >= 0, "Invalid work item revision");
            requireNonNull(source, "source is null");
            requireNonNull(prompt, "prompt is null");
            prompt.ifPresent(value -> text(value, 32 * 1024));
        }
    }

    /**
     * A private review the phone starts at the head it showed.
     *
     * @param commits consecutive pull request commits, oldest first, to review instead of the whole change; empty for all of it
     */
    public record StartReview(PullRequestTarget target, List<String> commits)
            implements Operation
    {
        public StartReview
        {
            requireNonNull(target, "target is null");
            commits = ImmutableList.copyOf(commits);
            checkArgument(commits.size() <= 250 && commits.stream().allMatch(sha -> sha.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"))
                    && commits.stream().distinct().count() == commits.size(), "Invalid review commits");
        }
    }

    /**
     * Acts on one finding of the pull request's private review from its page: {@code add} puts it in the user's review draft and {@code remove}
     * takes it out, {@code post} sends it now as one comment on its line, {@code ask} asks the reviewer about it, and {@code dismiss} resolves it
     * on the Mac.
     *
     * @param revision the finding's revision the phone showed, which an ask answers
     * @param version the finding's version the phone showed, which a dismissal guards
     * @param text the question, for {@code ask} only
     */
    public record FindingAction(PullRequestTarget target, @JsonProperty("reviewID") String reviewId, @JsonProperty("findingID") String findingId, String action,
            int revision, long version, Optional<String> text)
            implements Operation
    {
        public static final Set<String> ACTIONS = ImmutableSet.of("add", "remove", "post", "ask", "dismiss");

        public FindingAction
        {
            requireNonNull(target, "target is null");
            identifier(reviewId);
            identifier(findingId);
            checkArgument(action != null && ACTIONS.contains(action), "Invalid finding action");
            checkArgument(revision >= 0 && version >= 0, "Invalid finding revision");
            requireNonNull(text, "text is null");
            checkArgument(text.isPresent() == action.equals("ask"), "Only a question carries text");
            text.ifPresent(value -> CompanionRequestContract.text(value, 32 * 1024));
        }
    }

    /**
     * Sends the user's review draft as one review on the pull request: the comments in it, with the verdict and words the phone's Review
     * sheet chose.
     *
     * @param reviewId the private review whose findings the draft holds
     * @param event {@code COMMENT}, {@code APPROVE} or {@code REQUEST_CHANGES}
     */
    public record SubmitReview(PullRequestTarget target, @JsonProperty("reviewID") String reviewId, String event, Optional<String> body)
            implements Operation
    {
        public SubmitReview
        {
            requireNonNull(target, "target is null");
            identifier(reviewId);
            checkArgument(event != null && ImmutableSet.of("COMMENT", "APPROVE", "REQUEST_CHANGES").contains(event), "Invalid review event");
            requireNonNull(body, "body is null");
            body.ifPresent(value -> CompanionRequestContract.text(value, 64 * 1024));
        }
    }

    /**
     * Takes one option of a card the phone's Home showed, once its hold on the phone ended. The Mac reads the card again and refuses an
     * option it no longer offers.
     *
     * @param card the card, pick, row or day id the Home read issued
     * @param text the phone user's own words: an answer, or a question about the card or one of its findings
     * @param findings the findings a review card's Post sends, by their labels
     */
    public record HomeAction(String card, String option, Optional<String> text, List<String> findings)
            implements Operation
    {
        public HomeAction
        {
            identifier(card);
            checkArgument(option != null && option.matches("[a-zA-Z0-9_.:-]{1,64}"), "Invalid card option");
            requireNonNull(text, "text is null");
            text.ifPresent(value -> CompanionRequestContract.text(value, 32 * 1024));
            findings = ImmutableList.copyOf(findings);
            checkArgument(findings.size() <= 10 && findings.stream().allMatch(label -> label.matches("[a-zA-Z0-9_.:-]{1,64}")), "Invalid findings");
        }
    }

    /**
     * Asks for this Mac's sign-ins on one host, sealed so only the asking phone can open them; other hosts' tokens stay here.
     *
     * @param publicKey the phone's one-time P-256 key-agreement key, as base64 X.509 DER
     * @param provider {@code GITHUB}, {@code GITLAB} or {@code JIRA}
     */
    public record ShareSignIn(String publicKey, String provider)
            implements Operation
    {
        public ShareSignIn
        {
            CompanionPairingService.publicKey(publicKey);
            checkArgument("GITHUB".equals(provider) || "GITLAB".equals(provider) || "JIRA".equals(provider), "Invalid hosting provider");
        }
    }

    /** Brings a task up on this Mac's screen; the desktop opens it once the receipt says the Mac accepted the request. */
    public record OpenTask(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("taskID") String taskId)
            implements Operation
    {
        public OpenTask
        {
            identifier(workspaceId);
            uuid(taskId);
        }
    }

    /**
     * Adds a GitHub repository to this computer, as the desktop's Add repository does with its recommended routing.
     *
     * @param confirm the repository's full name, typed back by the person: a repository that isn't public is added only with it
     * @param createFork the person's consent to create their fork on GitHub, for a public repository they don't own
     */
    public record AddRepository(@JsonProperty("repositoryID") long repositoryId, String fullName, Optional<String> confirm, boolean createFork)
            implements Operation
    {
        public AddRepository
        {
            checkArgument(repositoryId > 0, "Invalid repository");
            identifier(fullName);
            checkArgument(fullName.indexOf('/') > 0 && fullName.indexOf('/') == fullName.lastIndexOf('/') && !fullName.endsWith("/"), "Invalid repository");
            requireNonNull(confirm, "confirm is null");
            confirm.ifPresent(CompanionRequestContract::identifier);
        }
    }

    /** Removes a repository from this computer: its copy, worktrees and tasks. The repository itself stays where it's hosted. */
    public record RemoveRepository(@JsonProperty("workspaceID") String workspaceId, String repository)
            implements Operation
    {
        public RemoveRepository
        {
            identifier(workspaceId);
            identifier(repository);
        }
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({@JsonSubTypes.Type(value = TaskTarget.class, name = "task"), @JsonSubTypes.Type(value = ReplyTarget.class, name = "assistantReply")})
    public sealed interface ExecutionTarget
            permits TaskTarget, ReplyTarget {}

    public record TaskTarget(@JsonProperty("taskID") String taskId, @JsonProperty("turnID") String turnId)
            implements ExecutionTarget
    {
        public TaskTarget
        {
            identifier(taskId);
            identifier(turnId);
        }
    }

    public record ReplyTarget(@JsonProperty("conversationID") String conversationId, @JsonProperty("replyID") String replyId)
            implements ExecutionTarget
    {
        public ReplyTarget
        {
            identifier(conversationId);
            identifier(replyId);
        }
    }

    public record Stop(ExecutionTarget target)
            implements Operation
    {
        public Stop
        {
            requireNonNull(target, "target is null");
        }
    }

    public record Steer(ExecutionTarget target, String text)
            implements Operation
    {
        public Steer
        {
            requireNonNull(target, "target is null");
            CompanionRequestContract.text(text, 32 * 1024);
        }
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({@JsonSubTypes.Type(value = ApprovalAnswer.class, name = "approval"), @JsonSubTypes.Type(value = QuestionAnswer.class, name = "question")})
    public sealed interface DecisionAnswer
            permits ApprovalAnswer, QuestionAnswer {}

    public record ApprovalAnswer(String decision)
            implements DecisionAnswer
    {
        public ApprovalAnswer
        {
            checkArgument(ImmutableList.of("allowOnce", "deny").contains(decision), "Unsupported decision");
        }
    }

    public record QuestionAnswer(Map<String, String> answers)
            implements DecisionAnswer
    {
        public QuestionAnswer
        {
            answers = ImmutableMap.copyOf(answers);
            checkArgument(!answers.isEmpty() && answers.size() <= 16, "Invalid question count");
            answers.keySet().forEach(CompanionRequestContract::identifier);
            checkArgument(answers.values().stream().mapToLong(value -> value.getBytes(StandardCharsets.UTF_8).length).sum() <= 32 * 1024, "Answers are too large");
        }
    }

    public record ReplyToDecision(@JsonProperty("decisionID") String decisionId, @JsonProperty("taskID") String taskId, @JsonProperty("turnID") String turnId,
            long sourceDeadline, DecisionAnswer answer)
            implements Operation
    {
        public ReplyToDecision
        {
            identifier(decisionId);
            identifier(taskId);
            identifier(turnId);
            checkArgument(sourceDeadline > 0, "Invalid decision deadline");
            requireNonNull(answer, "answer is null");
        }
    }

    /**
     * What a request produced, as the phone sees it.
     *
     * @param sealed this Mac's sign-ins, sealed to the phone's one-time key; only a sign-in hand-over has it
     */
    public record Result(String kind, String id, @JsonProperty("workspaceID") Optional<String> workspaceId,
            @JsonInclude(JsonInclude.Include.NON_ABSENT) Optional<String> sealed)
    {
        static Result of(CompanionRequest.Result result)
        {
            return new Result(result.kind(), result.id(), result.workspaceId(), result.sealed());
        }
    }

    public record Receipt(int version, @JsonProperty("requestID") String requestId, @JsonProperty("grantID") String grantId,
            @JsonProperty("phoneID") String phoneId, @JsonProperty("macID") String macId, String accountScope, String wireHash, long requestExpiresAt,
            long revision, String status, boolean protectedOutcome, String message, long acceptedAt, long updatedAt, long expiresAt, Optional<Result> result) {}

    public record Acknowledgement(@JsonProperty("requestID") String requestId, long revision, long expiresAt, String wireHash)
    {
        public Acknowledgement
        {
            requestId = uuid(requestId);
            checkArgument(revision > 0 && expiresAt > 0 && wireHash != null && wireHash.matches("[0-9a-f]{64}"), "Invalid receipt acknowledgement");
        }
    }

    public record Acknowledgements(List<Acknowledgement> acknowledgements)
    {
        public Acknowledgements
        {
            acknowledgements = ImmutableList.copyOf(acknowledgements);
            checkArgument(acknowledgements.size() <= 32, "Too many receipt acknowledgements");
        }
    }

    public record Acknowledged(int acknowledged) {}

    public record Receipts(int version, List<Receipt> receipts, boolean truncated)
    {
        public Receipts
        {
            receipts = ImmutableList.copyOf(receipts);
        }
    }

    static String uuid(String value)
    {
        checkArgument(value != null && value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"), "Invalid request identifier");
        return UUID.fromString(value).toString();
    }

    static void identifier(String value)
    {
        checkArgument(value != null && !value.isBlank() && value.codePoints().noneMatch(point -> Character.isISOControl(point) || Character.isWhitespace(point)),
                "Invalid remote identifier");
        text(value, 256);
    }

    static void text(String value, int maximum)
    {
        checkArgument(value != null && !value.isBlank() && StandardCharsets.UTF_8.newEncoder().canEncode(value)
                && value.getBytes(StandardCharsets.UTF_8).length <= maximum, "Remote text is empty or too large");
    }
}
