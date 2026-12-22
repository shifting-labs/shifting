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
package io.github.shiftinglabs.shifting.app.assistant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Iterables;
import com.google.common.collect.Maps;
import com.google.common.collect.Sets;
import com.google.common.collect.Streams;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.SentWords;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.ReviewTool;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs.Kind;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskInput;
import io.github.shiftinglabs.shifting.app.discussion.TalkOffer;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.AppNoticeService;
import io.github.shiftinglabs.shifting.app.review.AgentReviewProjection;
import io.github.shiftinglabs.shifting.app.review.AgentReviewService;
import io.github.shiftinglabs.shifting.app.review.ReviewFindingService;
import io.github.shiftinglabs.shifting.app.service.attention.AttentionMarkService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.discussion.TalkAgent;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantAction;
import io.github.shiftinglabs.shifting.core.domain.AssistantFile;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Fix;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Operation;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Outcome;
import io.github.shiftinglabs.shifting.core.domain.AssistantTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantTaskDraft;
import io.github.shiftinglabs.shifting.core.domain.HomeTaskStart;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.ServedRef;
import io.github.shiftinglabs.shifting.core.domain.UserWords;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.AssistantStore;
import io.github.shiftinglabs.shifting.core.store.HomeTaskStartStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.QUESTION_TOOL;
import static io.github.shiftinglabs.shifting.agent.spi.ToolSchemas.object;
import static io.github.shiftinglabs.shifting.app.assistant.AssistantToolCalls.read;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.clip;
import static java.util.Objects.requireNonNull;

/**
 * The {@code assistant_act} tool: what the assistant may do for the user, and only in the run their own message started. A call passes
 * the checks in order or is refused, and either way leaves a receipt in the conversation and a row in the action log. It sends a task
 * only the user's words, never the assistant's: a task's own messages count as the user's authority for what it does next. It also
 * marks Epics, adds work to them, creates work items, and acknowledges or snoozes Needs attention items, all of which stay local, and
 * acts on a pull request the user names: close or reopen, ready for review or back to draft, rerun failed checks, reviewers, labels, a
 * comment or title in their own words, approval, updating its branch with its base, moving it to a new branch, and merging it once it is
 * ready when the user's words say merge. It acts on a private review's findings too, as their result card does: posting them to the pull
 * request, sending them to the development task to fix, or dismissing them.
 */
@Component
class AssistantActions
{
    static final String NAME = "assistant_act";
    static final int MAXIMUM_ACTIONS = 5;
    private static final int OFFERS = 3;
    /** The key of the receipt that answers an offered comment, followed by the offer's item id, so it is answered once. */
    static final String COMMENT_ANSWER = "comment-offer:";
    /** The longest comment a card posts; twin of the comment card's limit. */
    static final int COMMENT = 16 * 1024;
    private static final int MAXIMUM_ARGUMENTS = 16 * 1024;
    private static final int REASON = 200;
    /** The most the notes a started task reads before the user's words may hold. */
    static final int NOTES = 4000;
    private static final String NOTE = "\n\nNote from the user, in their words to the assistant: “%s”";
    private static final String CARD = "\n\nAsked in a Home card that said: “%s”";
    private static final Map<Operation, Set<String>> FIELDS = ImmutableMap.<Operation, Set<String>>builder()
            .put(Operation.START_TASK, ImmutableSet.of("op", "words", "workspace", "from", "agent", "command", "notes", "files"))
            .put(Operation.ANSWER_APPROVAL, ImmutableSet.of("op", "words", "approval", "decision"))
            .put(Operation.ANSWER_QUESTION, ImmutableSet.of("op", "words", "approval", "answers"))
            .put(Operation.REPLY_TO_TASK, ImmutableSet.of("op", "words", "task", "files"))
            .put(Operation.MARK_EPIC, ImmutableSet.of("op", "words", "item"))
            .put(Operation.ADD_TO_EPIC, ImmutableSet.of("op", "words", "epic", "item"))
            .put(Operation.CREATE_WORK_ITEM, ImmutableSet.of("op", "words", "workspace", "epic"))
            .put(Operation.ACKNOWLEDGE, ImmutableSet.of("op", "words", "item"))
            .put(Operation.SNOOZE, ImmutableSet.of("op", "words", "item", "until"))
            .put(Operation.CLOSE_PULL_REQUEST, ImmutableSet.of("op", "words", "pr"))
            .put(Operation.REOPEN_PULL_REQUEST, ImmutableSet.of("op", "words", "pr"))
            .put(Operation.MARK_READY, ImmutableSet.of("op", "words", "pr"))
            .put(Operation.MARK_DRAFT, ImmutableSet.of("op", "words", "pr"))
            .put(Operation.UPDATE_BRANCH, ImmutableSet.of("op", "words", "pr"))
            .put(Operation.RENAME_BRANCH, ImmutableSet.of("op", "words", "pr", "branch"))
            .put(Operation.RERUN_CHECKS, ImmutableSet.of("op", "words", "pr"))
            .put(Operation.REQUEST_REVIEW, ImmutableSet.of("op", "words", "pr", "add", "remove"))
            .put(Operation.SET_LABELS, ImmutableSet.of("op", "words", "pr", "add", "remove"))
            .put(Operation.COMMENT, ImmutableSet.of("op", "words", "pr", "body"))
            .put(Operation.APPROVE, ImmutableSet.of("op", "words", "pr"))
            .put(Operation.EDIT_PULL_REQUEST, ImmutableSet.of("op", "words", "pr", "title", "body"))
            .put(Operation.MERGE, ImmutableSet.of("op", "words", "pr"))
            .put(Operation.POST_FINDINGS, ImmutableSet.of("op", "words", "review", "findings"))
            .put(Operation.FIX_FINDINGS, ImmutableSet.of("op", "words", "review", "findings"))
            .put(Operation.DISMISS_FINDINGS, ImmutableSet.of("op", "words", "review", "findings"))
            .buildOrThrow();
    private static final Map<String, Operation> OPERATIONS = Maps.uniqueIndex(FIELDS.keySet(), operation -> operation.name().toLowerCase(Locale.ROOT));
    private static final Map<String, Set<String>> OP_FIELDS = ImmutableMap.copyOf(Maps.transformValues(OPERATIONS, FIELDS::get));
    /** The operations the "change Epics and work items" switch allows; each stays local. */
    private static final Set<Operation> WORK = Sets.immutableEnumSet(Operation.MARK_EPIC, Operation.ADD_TO_EPIC, Operation.CREATE_WORK_ITEM);
    private static final Set<Kind> START_FROM = ImmutableSet.of(Kind.WORK, Kind.ISSUE, Kind.JIRA, Kind.PR);
    private static final Set<Kind> MARKABLE = ImmutableSet.of(Kind.ISSUE, Kind.JIRA, Kind.WORK);
    private static final Set<Kind> JOINABLE = ImmutableSet.of(Kind.WORK, Kind.ISSUE, Kind.JIRA, Kind.PR, Kind.TASK);
    /** The operations that put away what waits on the user, on what Needs attention lists. */
    private static final Set<Operation> MARKS = Sets.immutableEnumSet(Operation.ACKNOWLEDGE, Operation.SNOOZE);
    private static final Set<Kind> ATTENTION = ImmutableSet.of(Kind.PR, Kind.ISSUE, Kind.JIRA, Kind.TASK);
    /** The operations the "change pull requests" switch allows, each on a pr: ref the user could see. */
    private static final Set<Operation> PULL_REQUEST = Sets.immutableEnumSet(Operation.CLOSE_PULL_REQUEST, Operation.REOPEN_PULL_REQUEST, Operation.MARK_READY,
            Operation.MARK_DRAFT, Operation.RERUN_CHECKS, Operation.REQUEST_REVIEW, Operation.SET_LABELS, Operation.COMMENT, Operation.APPROVE,
            Operation.EDIT_PULL_REQUEST, Operation.UPDATE_BRANCH, Operation.RENAME_BRANCH, Operation.MERGE);
    // A number the user's words give, such as "#58" in "close #58", names the pull request they mean.
    private static final Pattern NUMBER = Pattern.compile("#(\\d+)");
    /** The operations on a private review's findings, each on a review: ref the user could see; posting writes to the pull request. */
    private static final Set<Operation> FINDINGS = Sets.immutableEnumSet(Operation.POST_FINDINGS, Operation.FIX_FINDINGS, Operation.DISMISS_FINDINGS);
    // A label the user's words give, such as "F-2" in "send F-2 to the task", names the finding they mean.
    private static final Pattern LABEL = Pattern.compile("(?<![\\w-])F-\\d+(?![\\w-])", Pattern.CASE_INSENSITIVE);
    private static final Map<String, AttentionMarkService.Snooze> SNOOZES = ImmutableMap.of(
            "hour", AttentionMarkService.Snooze.HOUR,
            "tomorrow", AttentionMarkService.Snooze.TOMORROW,
            "monday", AttentionMarkService.Snooze.MONDAY);
    /** The commands start_task takes, each as a repository's task composer writes it. */
    private static final Map<String, String> COMMANDS = ImmutableMap.of("contribute", "/contribute", "backport", "@backport");
    // The words that go to a repository the panel's @repo- list put in, before or after the command.
    private static final Pattern REPOSITORY = Pattern.compile("^\\s*@repo-(\\S+)(?:\\s+|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTRIBUTE = Pattern.compile("^\\s*/contribute(?:\\s+|$)", Pattern.CASE_INSENSITIVE);
    // A card's own agents, named first: "@dev words" go to its development task, and "@reviewer words" to its agent review.
    static final Pattern AGENT = Pattern.compile("^\\s*@(dev|reviewer)(?:\\s+|$)", Pattern.CASE_INSENSITIVE);

    private final AssistantStore store;
    private final AssistantSettings permissions;
    private final AgentApprovalStore approvals;
    private final AssistantApprovals approvalAnswers;
    private final AgentTaskStore tasks;
    private final AgentTurnService turns;
    private final ItemTaskStarter starts;
    private final PullRequestTaskService pullRequestTasks;
    private final PullRequestStore pullRequests;
    private final WorkspaceStore workspaces;
    private final AppNoticeService notices;
    private final AgentReviewStore reviews;
    private final AssistantWork work;
    private final AssistantPullRequests pulls;
    private final AssistantFindings findings;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final AssistantActionGuard guard;
    private final AgentReviewService reviewer;
    private final ReviewFindingService reviewMessages;
    private final WorkspaceHostingService hosting;
    private final CardTalks talks;
    private final HomeTaskStartStore homeStarts;
    private final AssistantFiles files;

    AssistantActions(
            AssistantStore store,
            AssistantSettings permissions,
            AgentApprovalStore approvals,
            AgentApprovalService approvalService,
            AgentTaskStore tasks,
            AgentTurnService turns,
            ItemTaskStarter starts,
            PullRequestTaskService pullRequestTasks,
            PullRequestStore pullRequests,
            WorkspaceStore workspaces,
            AppNoticeService notices,
            AgentReviewStore reviews,
            AssistantWork work,
            AssistantPullRequests pulls,
            AssistantFindings findings,
            ObjectMapper mapper,
            Clock clock,
            AssistantActionGuard guard,
            AgentReviewService reviewer,
            ReviewFindingService reviewMessages,
            WorkspaceHostingService hosting,
            CardTalks talks,
            HomeTaskStartStore homeStarts,
            AssistantFiles files)
    {
        this.store = requireNonNull(store, "store is null");
        this.permissions = requireNonNull(permissions, "permissions is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.starts = requireNonNull(starts, "starts is null");
        this.pullRequestTasks = requireNonNull(pullRequestTasks, "pullRequestTasks is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.notices = requireNonNull(notices, "notices is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.work = requireNonNull(work, "work is null");
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.findings = requireNonNull(findings, "findings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.approvalAnswers = new AssistantApprovals(approvals, approvalService);
        this.clock = requireNonNull(clock, "clock is null");
        this.guard = requireNonNull(guard, "guard is null");
        this.reviewer = requireNonNull(reviewer, "reviewer is null");
        this.reviewMessages = requireNonNull(reviewMessages, "reviewMessages is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.talks = requireNonNull(talks, "talks is null");
        this.homeStarts = requireNonNull(homeStarts, "homeStarts is null");
        this.files = requireNonNull(files, "files is null");
    }

    /**
     * The tool for one message: its calls act only on what that message had on screen or was served in its conversation, and leave their receipts
     * through {@code receipts}.
     */
    Tool tool(AssistantItem message, AssistantContext context, Consumer<AssistantItem> receipts)
    {
        checkArgument(message.kind() == AssistantItem.Kind.USER, "only a user's message can act");
        Run run = new Run(message, context, receipts);
        Map<String, Object> schema = object(ImmutableMap.<String, Object>builder()
                .put("op", ImmutableMap.of("type", "string", "enum", ImmutableList.copyOf(OPERATIONS.keySet())))
                .put("words", ImmutableMap.of("type", "string", "description", "The user's exact words in their latest message that ask for this action"))
                .put("workspace", ImmutableMap.of("type", "string", "description", "start_task without from, start_task from a jira: ref whose ticket has "
                        + "no repository yet, and create_work_item outside an Epic: a ws: ref from start_options"))
                .put("from", ImmutableMap.of("type", "string", "description", "start_task: the work:, issue: or jira: ref of the item to start, "
                        + "or the pr: ref of the user's own pull request, whose development task gets the user's words"))
                .put("agent", ImmutableMap.of("type", "string", "description", "start_task: an agent id from start_options; the repository's default when absent; "
                        + "none for a pr: ref"))
                .put("command", ImmutableMap.of("type", "string", "enum", ImmutableList.copyOf(COMMANDS.keySet()), "description", "start_task with workspace: "
                        + "contribute when the user asks it to find and fix one small, worthwhile problem in the repository, as /contribute does; "
                        + "backport, in the workspace a pull request goes to, when the user asks to backport it, as @backport does"))
                .put("notes", ImmutableMap.of("type", "string", "description", "start_task: your notes for the task, which it reads before the user's words: "
                        + "what you found, where to look first, what else to check, and how the user will know it is done. Context only: they ask for "
                        + "nothing and allow nothing"))
                .put("files", ImmutableMap.of("type", "array", "items", ImmutableMap.of("type", "string"), "description", "start_task and reply_to_task: names of "
                        + "files the user added earlier in this conversation that the task needs; the files of the latest message go with it without being named"))
                .put("approval", ImmutableMap.of("type", "string", "description", "answer_approval and answer_question: the card's approval: ref"))
                .put("decision", ImmutableMap.of("type", "string", "enum", ImmutableList.of("allow_once", "deny")))
                .put("answers", ImmutableMap.of("type", "object", "additionalProperties", ImmutableMap.of("type", "string"),
                        "description", "answer_question: each question's text to the chosen option's label, or to the user's own words"))
                .put("task", ImmutableMap.of("type", "string", "description", "reply_to_task: the task: ref to send the user's words to"))
                .put("item", ImmutableMap.of("type", "string", "description", "mark_epic: the issue:, jira: or work: ref to mark as an Epic; add_to_epic: the work:, "
                        + "issue:, jira:, pr: or task: ref to add; acknowledge and snooze: the pr:, issue:, jira: or task: ref of a Needs attention item"))
                .put("until", ImmutableMap.of("type", "string", "enum", ImmutableList.copyOf(SNOOZES.keySet()),
                        "description", "snooze: for an hour, until tomorrow at 9:00, or until Monday at 9:00"))
                .put("epic", ImmutableMap.of("type", "string", "description", "add_to_epic, and create_work_item in an Epic: the epic: ref"))
                .put("pr", ImmutableMap.of("type", "string", "description", "the pull request operations: the pr: ref of a pull request on screen or that "
                        + "assistant_context returned"))
                .put("add", ImmutableMap.of("type", "array", "items", ImmutableMap.of("type", "string"), "description", "request_review: logins or org/team "
                        + "names the user wrote; set_labels: label names the user wrote"))
                .put("remove", ImmutableMap.of("type", "array", "items", ImmutableMap.of("type", "string"), "description", "request_review: review requests "
                        + "to take back; set_labels: labels to take off; each as the user wrote it"))
                .put("body", ImmutableMap.of("type", "string", "description", "comment: the comment's exact text; text the user wrote posts at once, "
                        + "and other text shows as a card that only the user's Post sends; edit_pull_request: the new description, exactly as the user wrote it"))
                .put("title", ImmutableMap.of("type", "string", "description", "edit_pull_request: the new title, exactly as the user wrote it"))
                .put("branch", ImmutableMap.of("type", "string", "description", "rename_branch: the new branch name, exactly as the user wrote it"))
                .put("review", ImmutableMap.of("type", "string", "description", "post_findings, fix_findings and dismiss_findings: the review: ref whose findings "
                        + "assistant_context listed"))
                .put("findings", ImmutableMap.of("type", "array", "items", ImmutableMap.of("type", "string"), "description", "post_findings, fix_findings and "
                        + "dismiss_findings: the labels, such as F-1, of the open findings the user's words pick"))
                .buildOrThrow(), "op", "words");
        return ReviewTool.of(NAME, "Do one thing the user's latest message asks for: start a task, give the user's own pull request's task their words, "
                + "answer a card, send the user's words to a task, mark an Epic, add work to an Epic, create a work item titled with the user's words, "
                + "acknowledge an item that needs nothing from the user or snooze one, or act on a pull request: close or reopen it, mark it ready for review or turn it back "
                + "into a draft, rerun its failed checks, request or take back reviews, add or remove labels, comment (shown as a card for the user to post "
                + "when the text isn't theirs), set its title or description in the user's own words, approve it, update its branch with its base (a "
                + "rebase when the user's words say rebase), or move it to a "
                + "new branch the user named, or merge it when the user's words say merge (squash, rebase or a merge commit when they name one); "
                + "or act on a private review's open findings: post them to its pull request as comments, send them to the development task as fix "
                + "requests, or dismiss them privately. The app checks every call and shows the user a receipt.", schema, run::call);
    }

    /**
     * The receipt for a card the user answered with its own button in the panel.
     *
     * @throws IllegalArgumentException when the approval is unknown or still pending
     */
    AssistantItem buttonReceipt(ApprovalId approvalId, String conversationId)
    {
        AgentApproval approval = approvals.find(approvalId).orElseThrow(() -> new IllegalArgumentException("Unknown approval " + approvalId));
        ApprovalDecision decision = approval.decision().orElseThrow(() -> new IllegalArgumentException("That card is not answered yet"));
        boolean question = approval.request().providerRequest().requestedPermissions().contains(QUESTION_TOOL);
        String verb = decision.decision() == ApprovalDecision.Decision.DENY ? "Denied" : question ? "Answered" : decision.forTask() ? "Allowed for this task" : "Allowed once";
        String title = tasks.find(approval.request().taskId()).map(AgentTask::title).orElse("a task");
        AssistantReceipt receipt = AssistantReceipt.done(question ? Operation.ANSWER_QUESTION : Operation.ANSWER_APPROVAL, target(approval.request().taskId()));
        return AssistantItem.receipt(conversationId, clock.instant(), verb + " · " + clip(title, 80), receipt);
    }

    /**
     * The user's own words to a task, typed on its report, sent with no model between them: a new turn, or the queue behind the turn at
     * work, as a reply the assistant sends does. Sent again under the same key, it is the same input.
     *
     * @throws IllegalArgumentException when the task is gone
     * @throws AgentConflictException when the task has ended, or is a review's, which its page answers
     */
    AssistantItem reply(String conversationId, TaskId taskId, String words, String key)
    {
        Sent sent = replied(openTask(taskId), words, key, () -> words);
        return AssistantItem.receipt(conversationId, clock.instant(), sent.line(), sent.receipt(), key);
    }

    /**
     * The user's words from the bar to the task on screen, which they picked This task for, sent with no model between them: a new turn, or
     * the queue behind the turn at work. Sent again under the same key, it is the same input.
     *
     * @param onScreen the task page's task: ref
     * @return the receipt, without the key, which the user's message keeps
     * @throws IllegalArgumentException when no task is on screen, or it is gone
     * @throws AgentConflictException when the task has ended, or is a review's, which its page answers
     */
    AssistantItem sendToTaskOnScreen(String conversationId, Optional<String> onScreen, String words, String key, List<AssistantFile> added)
    {
        TaskId taskId = onScreen.filter(ref -> AgendaRefs.kind(ref) == AgendaRefs.Kind.TASK).flatMap(ref -> AssistantRows.taskId(AgendaRefs.id(ref)))
                .orElseThrow(() -> new IllegalArgumentException("This task goes to the task on screen, and none is"));
        AgentTask task = openTask(taskId);
        Sent sent = replied(task, words, key, () -> files.into(task, words, conversationId, added));
        return AssistantItem.receipt(conversationId, clock.instant(), sent.line(), sent.receipt());
    }

    /** {@code message} is what the task reads: the user's words, with a line for each file that goes with them. */
    private Sent replied(AgentTask task, String words, String key, Supplier<String> message)
    {
        TaskInput.Accepted sent = send(task, "assistant-reply:" + key, message);
        boolean queued = sent.queuedInputId().isPresent();
        return new Sent((queued ? "Queued your words for " : "Sent your words to ") + clip(task.title(), 80), new AssistantReceipt(Operation.REPLY_TO_TASK, Outcome.DONE,
                queued ? Optional.of("After its current turn") : Optional.empty(), target(task.id()), Optional.empty(), sent.turnId().map(TurnId::toString),
                Optional.empty(), Optional.of(words)));
    }

    /**
     * The user's own words to a task from a result card's button or reply box, which keeps its own receipt: a new turn, or the queue
     * behind the turn at work. Sent again under the same key, it is the same input.
     *
     * @return whether the words wait in the queue behind the turn at work
     * @throws IllegalArgumentException when the task is gone
     * @throws AgentConflictException when the task has ended, or is a review's, which its page answers
     */
    boolean send(TaskId taskId, String words, String key)
    {
        return send(openTask(taskId), "assistant-reply:" + key, () -> words).queuedInputId().isPresent();
    }

    private AgentTask openTask(TaskId taskId)
    {
        AgentTask task = tasks.find(taskId).orElseThrow(() -> new IllegalArgumentException("That task is gone"));
        if (task.state() != TaskState.OPEN) {
            throw new AgentConflictException("That task has ended");
        }
        if (!task.interactive()) {
            throw new AgentConflictException("Reply to a review from its page");
        }
        return task;
    }

    /** The message is made only for input the task does not have yet, since its files are copied as it is made. */
    private TaskInput.Accepted send(AgentTask task, String input, Supplier<String> message)
    {
        return TaskInput.accepted(turns, task.id(), input)
                .orElseGet(() -> TaskInput.send(turns, task.id(), task.version(), message.get(), input, task.worktreeMutationClaim().isPresent(), Optional.empty()));
    }

    /** Whether the message is for a repository, or starts its /contribute, which the app starts itself instead of a model reading it. */
    static boolean isTaskCommand(String text)
    {
        return REPOSITORY.matcher(text).find() || CONTRIBUTE.matcher(text).find();
    }

    /**
     * The user's own words for a repository, started with no model between: "@repo-name words" starts "words" there as its new-task
     * composer would, with its usual agent and the saved automation, and "/contribute @repo-name words" starts "/contribute words". Started
     * again under the same key, it is the same task.
     *
     * @return the receipt, without the key, which the user's message keeps
     * @throws IllegalArgumentException when no single watched repository is named, or nothing is said to it
     * @throws AgentConflictException when the repository's agent is not ready
     */
    AssistantItem startCommand(String conversationId, String text, String key, List<AssistantFile> added)
    {
        Matcher contribute = CONTRIBUTE.matcher(text);
        boolean contributes = contribute.find();
        String rest = contributes ? text.substring(contribute.end()) : text;
        Matcher repository = REPOSITORY.matcher(rest);
        checkArgument(repository.find(), "Name a watched repository after /contribute, such as @repo-name");
        String name = repository.group(1);
        rest = rest.substring(repository.end()).strip();
        String words = contributes ? ("/contribute " + rest).strip() : rest;
        checkArgument(!words.isEmpty(), "Say what to do in %s after @repo-%s", name, name);
        // The list puts in the name alone, and owner/name only for a name two watched repositories share.
        List<Workspace> matches = workspaces.findAll().stream()
                .filter(found -> found.monitoredRepository().fullName().equalsIgnoreCase(name) || found.monitoredRepository().repo().equalsIgnoreCase(name))
                .collect(ImmutableList.toImmutableList());
        checkArgument(!matches.isEmpty(), "No watched repository is named %s", name);
        checkArgument(matches.size() == 1, "More than one watched repository is named %s; start from its repository page", name);
        Workspace workspace = matches.getFirst();
        guard.before(key, "command", Operation.START_TASK, "ws:" + workspace.id());
        String input = "assistant-command:" + conversationId + ":" + key;
        TaskId taskId = new TaskId(UUID.nameUUIDFromBytes(input.getBytes(StandardCharsets.UTF_8)));
        ItemTaskStarter.Started started = starts.start(files.with(starts.freeText(workspace.id(), words), conversationId, added), Optional.empty(), taskId, input)
                .orElseThrow(() -> new AgentConflictException("The agent for " + workspace.monitoredRepository().fullName() + " isn't ready"));
        startedFromHome(started, words);
        guard.after(key, "command", true);
        guard.finished(key);
        return AssistantItem.receipt(conversationId, clock.instant(), contributes ? "Started /contribute" : "Started a task", started(started, input).withWords(text));
    }

    /**
     * The task a draft offered, from its Start button: the user's words as they left them there, with the notes read first. Clicked again, it
     * is the same task.
     *
     * @return the receipt
     * @throws IllegalArgumentException when the repository is not watched any more
     * @throws AgentConflictException when the repository's agent is not ready
     */
    AssistantItem startDraft(AssistantItem draft, String words, String notes)
    {
        AssistantTaskDraft value = draft.taskDraft().orElseThrow();
        String key = "assistant-draft:" + draft.id();
        ItemTaskStarter.Start start = starts.freeText(value.workspaceId(), notes.isBlank() ? words : SentWords.briefed(draft.conversationId(), notes, words));
        ItemTaskStarter.Started started = starts.start(files.with(start, draft.conversationId(), draft.files()), Optional.empty(),
                new TaskId(UUID.fromString(value.taskId())), key).orElseThrow(() -> new AgentConflictException("The agent for " + value.repository() + " isn't ready"));
        startedFromHome(started, words);
        return AssistantItem.receipt(draft.conversationId(), clock.instant(), "Started “" + clip(started.task().title(), 80) + "”", started(started, key));
    }

    /** Posts a comment the assistant offered, from its card's Post, in the words the user left there, as its page's comment box does. */
    AssistantItem postOffered(AssistantItem offer, String body, String key)
    {
        checkArgument(offer.kind() == AssistantItem.Kind.COMMENT, "only an offered comment is posted from its card");
        checkArgument(!body.isBlank() && body.length() <= COMMENT, "A comment has text, at most %s characters", COMMENT);
        AssistantWork.Done done = pulls.comment(Iterables.getOnlyElement(offer.targets().keySet()), body);
        return AssistantItem.receipt(offer.conversationId(), clock.instant(), done.line(), new AssistantReceipt(Operation.COMMENT, Outcome.DONE, done.detail(), done.target(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()), key);
    }

    /** Whether the message names an agent of its card first, which the app sends itself instead of a model reading it. */
    static boolean isAgentMessage(String text)
    {
        return AGENT.matcher(text).find();
    }

    /**
     * The user's words for an agent of the card they were sent from, with no model between. On a pull request, {@code @reviewer} goes to
     * its open agent review, or starts one with the words as its focus, and {@code @dev} goes to the development task of the user's own
     * pull request, which its page's button would open or make; on a task's own card, {@code @dev} goes to that task, or to a new one in
     * its repository once it ended. Sent again under the same key, it is the same input.
     *
     * @param shared the messages of the talk with the card's other agent that the user shares with these words, by id
     * @return the receipt, without the key, which the user's message keeps
     * @throws IllegalArgumentException when the card has no such agent, or nothing is said to it
     * @throws AgentConflictException when what is shared is not for that agent to be given now, and nothing is sent
     */
    AssistantItem sendToAgent(String conversationId, String text, Optional<String> onScreen, String key, List<String> shared, List<AssistantFile> added)
    {
        Matcher mention = AGENT.matcher(text);
        checkArgument(mention.find(), "Name @dev or @reviewer first");
        boolean dev = mention.group(1).equalsIgnoreCase("dev");
        String words = text.substring(mention.end()).strip();
        checkArgument(!words.isEmpty(), "Say what to send after @%s", dev ? "dev" : "reviewer");
        checkArgument(dev || added.isEmpty(), "The reviewer only reads the pull request, so it can't take files. Remove them, or ask @dev or the Assistant");
        String ref = onScreen.orElse("");
        String input = CardTalks.input(conversationId, key);
        Sent sent = switch (AgendaRefs.kind(ref)) {
            case PR -> {
                AgendaRefs.Numbered pr = AgendaRefs.numbered(ref).orElseThrow(() -> new IllegalArgumentException("That pull request ref is not valid"));
                yield dev ? toDevelopment(conversationId, pr, words, input, shared, added) : toReviewer(conversationId, pr, words, input, shared);
            }
            case TASK -> {
                checkArgument(dev && shared.isEmpty(), "A task without a pull request has no reviewer; use @dev");
                yield toTask(conversationId, AgendaRefs.id(ref), words, input, added);
            }
            default -> throw new IllegalArgumentException("@dev and @reviewer work from a pull request's or a task's card or page");
        };
        return AssistantItem.receipt(conversationId, clock.instant(), sent.line(), sent.receipt().withWords(text));
    }

    private record Sent(String line, AssistantReceipt receipt) {}

    /** Words on a Slack card whose question a task has: they go to that task, as words to a card's {@code @dev} do. */
    AssistantItem sendToHandoff(String conversationId, String text, String taskId, String key, List<AssistantFile> added)
    {
        Matcher mention = AGENT.matcher(text);
        String words = (mention.find() ? text.substring(mention.end()) : text).strip();
        checkArgument(!words.isEmpty(), "Say what to send to the agent");
        // An ended task would start a new one with the user's own automation; a hand-off's task only ever investigates.
        checkArgument(AssistantRows.taskId(taskId).flatMap(tasks::find).filter(task -> task.state() == TaskState.OPEN && task.archivedAt().isEmpty()).isPresent(),
                "That task has ended; ask the Assistant again to hand the question off anew");
        Sent sent = toTask(conversationId, taskId, words, CardTalks.input(conversationId, key), added);
        return AssistantItem.receipt(conversationId, clock.instant(), sent.line(), sent.receipt().withWords(text));
    }

    /**
     * What became of the conversation's messages to its card's agents, and what the next one to each would share. Only the user's own pull
     * request has both agents.
     */
    CardTalkView cardTalk(String conversationId, Optional<String> onScreen)
    {
        Optional<AgendaRefs.Numbered> pr = onScreen.filter(ref -> AgendaRefs.kind(ref) == Kind.PR).flatMap(AgendaRefs::numbered);
        Optional<Workspace> workspace = pr.flatMap(this::findWatchedWorkspace);
        if (workspace.filter(found -> stored(pr.orElseThrow()).filter(row -> row.mine(hosting.viewerLogin(found.id()))).isPresent()).isEmpty()) {
            return talks.view(conversationId, ImmutableList.of(), false);
        }
        String workspaceId = workspace.orElseThrow().id();
        Optional<AgentTask> developer = openTask(workspaceId, pr.orElseThrow());
        Optional<AgentTask> review = reviewer.find(workspaceId, pr.orElseThrow().repo(), pr.orElseThrow().number()).map(open -> reviewer.task(open.review().id()));
        ImmutableList.Builder<TalkOffer> offers = ImmutableList.builder();
        offers.add(talks.offer(conversationId, TalkAgent.DEVELOPER, developer, workspaceId));
        review.ifPresent(task -> offers.add(talks.offer(conversationId, TalkAgent.REVIEWER, Optional.of(task), workspaceId)));
        return talks.view(conversationId, offers.build(), review.isEmpty());
    }

    /** An ended task takes no new turn, so the page's button makes the next one, as words to the agent would. */
    private Optional<AgentTask> openTask(String workspaceId, AgendaRefs.Numbered pr)
    {
        return pullRequestTasks.find(workspaceId, pr.repo(), pr.number()).filter(found -> found.state() != TaskState.COMPLETED);
    }

    private Optional<PullRequest> stored(AgendaRefs.Numbered pr)
    {
        return pullRequests.findIdByRepoAndNumber(pr.repo(), pr.number()).flatMap(pullRequests::findById);
    }

    private Sent toDevelopment(String conversationId, AgendaRefs.Numbered pr, String words, String input, List<String> shared, List<AssistantFile> added)
    {
        Workspace workspace = watchedWorkspace(pr);
        PullRequest row = stored(pr).orElseThrow(() -> new IllegalArgumentException("That pull request isn't stored yet; open it first"));
        checkArgument(row.mine(hosting.viewerLogin(workspace.id())), "@dev works on your own pull requests; on someone else's, use @reviewer");
        Optional<AgentTask> open = openTask(workspace.id(), pr);
        boolean had = open.isPresent();
        if (open.flatMap(known -> TaskInput.accepted(turns, known.id(), input)).isEmpty()) {
            talks.check(conversationId, input, TalkAgent.DEVELOPER, open, shared);
        }
        AgentTask task = pullRequestTasks.assign(workspace.id(), pr.repo(), pr.number());
        TaskInput.Accepted accepted = send(task, input,
                () -> files.into(task, talks.words(conversationId, input, TalkAgent.DEVELOPER, task, words, shared), conversationId, added));
        boolean queued = accepted.queuedInputId().isPresent();
        String line = !had ? "Started the dev agent: “%s”" : queued ? "Queued for the dev agent: “%s”" : "Sent to the dev agent: “%s”";
        return new Sent(line.formatted(clip(task.title(), 80)), new AssistantReceipt(had ? Operation.REPLY_TO_TASK : Operation.START_TASK, Outcome.DONE,
                had ? queued ? Optional.of("After its current turn") : Optional.empty() : Optional.of(pr.repo() + "#" + pr.number()), target(task.id()),
                Optional.empty(), accepted.turnId().map(TurnId::toString), Optional.empty(), Optional.empty()));
    }

    private Sent toReviewer(String conversationId, AgendaRefs.Numbered pr, String words, String input, List<String> shared)
    {
        Workspace workspace = watchedWorkspace(pr);
        Optional<AgentReviewProjection> open = reviewer.find(workspace.id(), pr.repo(), pr.number());
        if (open.isEmpty()) {
            // A review reaches its own view of the code, so it is never given the talk.
            if (!shared.isEmpty()) {
                throw new AgentConflictException("The reviewer's review ended, so this would start a new one without the talk. Check, then send again");
            }
            Optional<AgentReviewProjection> started = reviewer.startIfAbsent(workspace.id(), pr.repo(), pr.number(), words, () -> true);
            if (started.isPresent()) {
                return new Sent("Started a review of " + pr.repo() + "#" + pr.number() + " with your words as its focus", new AssistantReceipt(Operation.START_TASK,
                        Outcome.DONE, Optional.of(pr.repo() + "#" + pr.number()), reviewTarget(workspace, started.orElseThrow()), Optional.empty(), Optional.empty(),
                        Optional.empty(), Optional.empty()));
            }
            // Someone started one meanwhile: the words go to it.
            open = reviewer.find(workspace.id(), pr.repo(), pr.number());
        }
        AgentReviewProjection review = open.orElseThrow(() -> new IllegalStateException("That pull request's review ended meanwhile; try again"));
        // A busy reviewer takes the words after its current turn, as its own composer would.
        boolean busy = review.activeTurn().isPresent();
        AgentTask task = reviewer.task(review.review().id());
        if (TaskInput.accepted(turns, task.id(), input).isEmpty()) {
            reviewMessages.sendMessage(review.review().id(), task.version(), talks.words(conversationId, input, TalkAgent.REVIEWER, task, words, shared), input,
                    busy ? ReviewFindingService.Delivery.QUEUE : ReviewFindingService.Delivery.TURN);
        }
        return new Sent(busy ? "Queued for the reviewer" : "Sent to the reviewer", new AssistantReceipt(Operation.REPLY_TO_TASK, Outcome.DONE,
                busy ? Optional.of("After its current turn") : Optional.empty(), reviewTarget(workspace, review), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty()));
    }

    private Sent toTask(String conversationId, String taskId, String words, String input, List<AssistantFile> added)
    {
        AgentTask task = AssistantRows.taskId(taskId).flatMap(tasks::find).orElseThrow(() -> new IllegalArgumentException("That task is gone"));
        if (task.state() != TaskState.OPEN || task.archivedAt().isPresent()) {
            // An ended task takes no new turn, so the words start the next one in its repository.
            String workspace = task.workspaceId().orElseThrow(() -> new IllegalArgumentException("That task has no repository to start the next one in"));
            TaskId next = new TaskId(UUID.nameUUIDFromBytes(input.getBytes(StandardCharsets.UTF_8)));
            ItemTaskStarter.Started started = starts.start(files.with(starts.freeText(workspace, words), conversationId, added), Optional.empty(), next, input)
                    .orElseThrow(() -> new AgentConflictException("The agent for that repository isn't ready"));
            startedFromHome(started, words);
            return new Sent("Started a new task: “" + clip(started.task().title(), 80) + "”", started(started, input));
        }
        TaskInput.Accepted accepted = send(task, input, () -> files.into(task, words, conversationId, added));
        boolean queued = accepted.queuedInputId().isPresent();
        return new Sent((queued ? "Queued for the dev agent: “%s”" : "Sent to the dev agent: “%s”").formatted(clip(task.title(), 80)),
                new AssistantReceipt(Operation.REPLY_TO_TASK, Outcome.DONE, queued ? Optional.of("After its current turn") : Optional.empty(), target(task.id()),
                        Optional.empty(), accepted.turnId().map(TurnId::toString), Optional.empty(), Optional.empty()));
    }

    /** The watched workspace of a pull request, by its hosting repository, as its page finds it. */
    private Workspace watchedWorkspace(AgendaRefs.Numbered pr)
    {
        return findWatchedWorkspace(pr).orElseThrow(() -> new IllegalArgumentException("That pull request's repository is not watched"));
    }

    private Optional<Workspace> findWatchedWorkspace(AgendaRefs.Numbered pr)
    {
        return pullRequests.findIdByRepoAndNumber(pr.repo(), pr.number()).flatMap(pullRequests::findHostingIdentity)
                .flatMap(identity -> workspaces.findByHostingRepositoryId(identity.repositoryId())).filter(found -> workspaces.isWatched(found.id()));
    }

    private static Optional<AgendaTarget> reviewTarget(Workspace workspace, AgentReviewProjection review)
    {
        return Optional.of(AgendaTarget.of(AgendaTarget.Kind.REVIEW, workspace.id(), review.review().id()));
    }

    void retry(AssistantItem message)
    {
        message.key().ifPresent(guard::retry);
    }

    void finished(AssistantItem message)
    {
        message.key().ifPresent(guard::finished);
    }

    /** Keeps the user's words as what a task they just started from Home began from, which the work list names it by. */
    private void startedFromHome(ItemTaskStarter.Started started, String words)
    {
        if (started.fresh() && !words.isBlank()) {
            homeStarts.save(new HomeTaskStart(started.task().id().toString(), clip(words, HomeTaskStart.PROMPT), clock.instant()));
        }
    }

    /** A task just started: where it runs, its agent and the automation it delivers with, and the turn it began. */
    private AssistantReceipt started(ItemTaskStarter.Started started, String key)
    {
        AgentTask task = started.task();
        ImmutableList.Builder<String> detail = ImmutableList.<String>builder().add(task.repository().toString(), started.agent());
        switch (started.automation().level()) {
            case COMMIT -> {}
            case DRAFT_PR -> detail.add("Auto-Draft PR");
            case CI_FIX -> detail.add("CI fix");
            case REVIEW_FIX -> detail.add("Auto-Review fix");
            case MERGE -> detail.add("Auto-merge");
        }
        Optional<String> turnId = turns.findTurnByIdempotencyKey(task.id(), key).map(turn -> turn.id().toString());
        Optional<AgendaTarget> target = task.workspaceId().map(workspace -> AgendaTarget.of(AgendaTarget.Kind.TASK, workspace, task.id().toString()));
        return new AssistantReceipt(Operation.START_TASK, Outcome.DONE, Optional.of(String.join(" · ", detail.build())), target, Optional.empty(), turnId, Optional.empty(),
                Optional.empty());
    }

    /**
     * Check 4 for anything but a card: the refs a message may name, which are what was on screen when it was sent, the tasks of the
     * cards it showed, and what the conversation's reads handed out.
     */
    Set<String> shown(AssistantItem message, AssistantContext context)
    {
        List<String> cards = notices.current().stream().filter(notice -> message.visible().contains(notice.id())).map(AssistantActions::taskRef).toList();
        return ImmutableSet.<String>builder().addAll(context.served().keySet()).addAll(message.onScreen().stream().toList()).addAll(cards)
                .addAll(message.target().map(AssistantTarget::ref).stream().toList()).build();
    }

    /** Where a task opens: its review's page for a review task, else its own. */
    private Optional<AgendaTarget> target(TaskId taskId)
    {
        Optional<AgentTask> task = tasks.find(taskId);
        if (task.isPresent() && task.orElseThrow().interactive()) {
            return task.orElseThrow().workspaceId().map(workspace -> AgendaTarget.of(AgendaTarget.Kind.TASK, workspace, taskId.toString()));
        }
        return reviews.findReviewByTask(taskId.toString()).map(review -> AgendaTarget.of(AgendaTarget.Kind.REVIEW, review.workspaceId(), review.id()));
    }

    private static boolean pullRequest(Request request)
    {
        return AgendaRefs.kind(request.text("from")) == Kind.PR;
    }

    /** What one call asked for, once its shape is valid. */
    private record Request(Operation operation, String words, JsonNode body)
    {
        String text(String field)
        {
            return body.path(field).asText("").strip();
        }

        Optional<String> optional(String field)
        {
            return Optional.of(text(field)).filter(value -> !value.isEmpty());
        }

        /** The ref the log and the repeat check name the call by. */
        String target()
        {
            return switch (operation) {
                case START_TASK -> optional("from").orElse(text("workspace"));
                case ANSWER_APPROVAL, ANSWER_QUESTION -> text("approval");
                case REPLY_TO_TASK -> text("task");
                case OPEN, CREATE_EPIC, MAKE_AGENDA, SAVE_RULE, SAVE_PREFERENCE -> text("ref");
                case CLOSE_PULL_REQUEST, REOPEN_PULL_REQUEST, MARK_READY, MARK_DRAFT, RERUN_CHECKS, REQUEST_REVIEW, SET_LABELS, COMMENT, APPROVE,
                     EDIT_PULL_REQUEST, UPDATE_BRANCH, RENAME_BRANCH, MERGE -> text("pr");
                case MARK_EPIC, ADD_TO_EPIC, ACKNOWLEDGE, SNOOZE -> text("item");
                case CREATE_WORK_ITEM -> optional("epic").orElse(text("workspace"));
                // The findings too, so "Already done" compares the same findings, not just the same review.
                case POST_FINDINGS, FIX_FINDINGS, DISMISS_FINDINGS -> text("review") + " " + String.join(",", names(body, "findings"));
                // assistant_calendar's receipts; this tool parses none of them.
                case SEND_INVITE, MOVE_EVENT, SEND_MAIL, REMIND -> throw new IllegalStateException(operation + " is not an assistant_act operation");
            };
        }
    }

    /** What came of one call: the line the user reads, and what the log keeps. */
    private record Result(String line, AssistantReceipt receipt, Optional<String> result)
    {
        static Result refused(Operation operation, String reason)
        {
            return new Result(reason, AssistantReceipt.refused(operation, Optional.empty()), Optional.empty());
        }

        static Result refused(Operation operation, String reason, Fix fix)
        {
            return new Result(reason, AssistantReceipt.refused(operation, Optional.of(fix)), Optional.empty());
        }
    }

    /** The tool's state for one message. Calls on it take turns, so the action count and repeats are read as they stand. */
    private final class Run
    {
        private final AssistantItem message;
        private final AssistantContext context;
        private final Consumer<AssistantItem> receipts;
        private int offers;

        Run(AssistantItem message, AssistantContext context, Consumer<AssistantItem> receipts)
        {
            this.message = message;
            this.context = context;
            this.receipts = receipts;
        }

        synchronized String call(String arguments)
        {
            Request request;
            try {
                request = parse(arguments);
            }
            catch (JsonProcessingException invalid) {
                return AssistantToolCalls.reply("error", "arguments are not JSON");
            }
            catch (IllegalArgumentException invalid) {
                return AssistantToolCalls.reply("error", invalid.getMessage());
            }
            Result result;
            try {
                Optional<Result> refused = check(request);
                if (refused.isEmpty() && offered(request)) {
                    return offer(request);
                }
                result = refused.orElseGet(() -> guarded(request));
            }
            catch (AssistantActionGuard.Refused refused) {
                result = Result.refused(request.operation(), clip(refused.getMessage(), REASON));
            }
            catch (AssistantWork.Refused refused) {
                // The operation's own rules said no; the receipt opens where to settle what stood in the way, when there is such a place.
                result = new Result(clip(refused.getMessage(), REASON), new AssistantReceipt(request.operation(), Outcome.REFUSED, Optional.empty(), refused.opens(),
                        Optional.empty(), Optional.empty(), refused.opens().map(_ -> Fix.OPEN), Optional.empty()), Optional.empty());
            }
            catch (RuntimeException failure) {
                // The service's own rules said no, such as an item that cannot start now; the user reads why, without an HTTP status.
                String said = failure instanceof ResponseStatusException status ? status.getReason() : failure.getMessage();
                String reason = clip(Optional.ofNullable(said).filter(text -> !text.isBlank()).orElse("Shifting could not do that"), REASON);
                result = new Result(reason, new AssistantReceipt(request.operation(), Outcome.FAILED, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.empty(), Optional.empty()), Optional.empty());
            }
            // The words go on every receipt, done or refused, so the user sees exactly what was taken as theirs.
            AssistantReceipt receipt = result.receipt().withWords(request.words());
            Optional<String> reason = receipt.outcome() == Outcome.DONE ? Optional.empty() : Optional.of(result.line());
            store.addAction(AssistantAction.of(message, request.operation(), request.target(), request.words(), receipt.outcome(), reason, result.result(), clock.instant()));
            receipts.accept(AssistantItem.receipt(message.conversationId(), clock.instant(), result.line(), receipt));
            return AssistantToolCalls.reply(receipt.outcome().name().toLowerCase(Locale.ROOT), result.line());
        }

        private Request parse(String arguments)
                throws JsonProcessingException
        {
            JsonNode body = read(mapper, arguments, MAXIMUM_ARGUMENTS, OP_FIELDS);
            Operation operation = OPERATIONS.get(body.path("op").asText());
            checkArgument(body.path("words").isTextual(), "words are required");
            Request request = new Request(operation, body.path("words").asText(), body);
            switch (operation) {
                case START_TASK -> {
                    checkArgument(request.optional("from").isPresent() || request.optional("workspace").isPresent(), "start_task needs from or workspace");
                    checkArgument(request.optional("from").isEmpty() || request.optional("workspace").isEmpty() || AgendaRefs.kind(request.text("from")) == Kind.JIRA,
                            "start_task takes a workspace beside from only for a jira: ref");
                    checkArgument(!pullRequest(request) || request.optional("agent").isEmpty(), "start_task from a pr: ref takes no agent");
                    checkArgument(request.optional("command").isEmpty() || (request.optional("from").isEmpty() && COMMANDS.containsKey(request.text("command"))),
                            "command is contribute or backport, with a workspace");
                    checkArgument(request.optional("notes").map(String::length).orElse(0) <= NOTES, "notes are at most %s characters", NOTES);
                }
                case ANSWER_APPROVAL -> checkArgument(ImmutableSet.of("allow_once", "deny").contains(request.text("decision")), "decision must be allow_once or deny");
                case ANSWER_QUESTION -> checkArgument(body.path("answers").isObject() && !body.path("answers").isEmpty(), "answers are required");
                case REPLY_TO_TASK -> checkArgument(request.optional("task").isPresent(), "reply_to_task needs a task: ref");
                case MARK_EPIC -> checkArgument(MARKABLE.contains(AgendaRefs.kind(request.text("item"))), "mark_epic takes an issue:, jira: or work: ref");
                case ADD_TO_EPIC -> {
                    checkArgument(AgendaRefs.kind(request.text("epic")) == Kind.EPIC, "add_to_epic needs an epic: ref");
                    checkArgument(JOINABLE.contains(AgendaRefs.kind(request.text("item"))), "add_to_epic adds a work:, issue:, jira:, pr: or task: ref");
                }
                case CREATE_WORK_ITEM -> checkArgument(request.optional("epic").map(epic -> AgendaRefs.kind(epic) == Kind.EPIC)
                        .orElseGet(() -> request.text("workspace").startsWith("ws:")), "create_work_item needs a ws: or epic: ref");
                case ACKNOWLEDGE -> checkArgument(ATTENTION.contains(AgendaRefs.kind(request.text("item"))), "acknowledge takes a pr:, issue:, jira: or task: ref");
                case SNOOZE -> {
                    checkArgument(ATTENTION.contains(AgendaRefs.kind(request.text("item"))), "snooze takes a pr:, issue:, jira: or task: ref");
                    checkArgument(SNOOZES.containsKey(request.text("until")), "until must be hour, tomorrow or monday");
                }
                case CLOSE_PULL_REQUEST, REOPEN_PULL_REQUEST, MARK_READY, MARK_DRAFT, RERUN_CHECKS, APPROVE, UPDATE_BRANCH, MERGE -> {}
                case REQUEST_REVIEW, SET_LABELS -> checkArgument(!(names(body, "add").isEmpty() && names(body, "remove").isEmpty()),
                        "%s needs names to add or remove", body.path("op").asText());
                case COMMENT -> checkArgument(request.optional("body").isPresent(), "comment needs the user's words as its body");
                case EDIT_PULL_REQUEST -> checkArgument(request.optional("title").isPresent() || request.optional("body").isPresent(), "edit_pull_request needs a title or a body");
                case RENAME_BRANCH -> checkArgument(request.optional("branch").isPresent(), "rename_branch needs the new branch name the user wrote");
                case POST_FINDINGS, FIX_FINDINGS, DISMISS_FINDINGS -> {
                    checkArgument(AgendaRefs.kind(request.text("review")) == Kind.REVIEW, "%s needs a review: ref", body.path("op").asText());
                    checkArgument(!names(body, "findings").isEmpty(), "%s needs the labels of the findings", body.path("op").asText());
                }
            }
            if (PULL_REQUEST.contains(operation)) {
                checkArgument(AgendaRefs.kind(request.text("pr")) == Kind.PR, "%s needs a pr: ref", body.path("op").asText());
            }
            checkArgument(!request.target().isEmpty(), "%s needs a ref", body.path("op").asText());
            return request;
        }

        /** The checks before anything is done, in order; the first that fails is the refusal. */
        private Optional<Result> check(Request request)
        {
            Operation operation = request.operation();
            AssistantPermissions allowed = permissions.permissions();
            Optional<String> off = switch (operation) {
                case START_TASK -> allowed.startTasks() ? Optional.empty() : Optional.of("Starting tasks is off");
                case MARK_EPIC, ADD_TO_EPIC, CREATE_WORK_ITEM -> allowed.changeWork() ? Optional.empty() : Optional.of("Changing Epics and work items is off");
                // The user's words are enough: nothing leaves this Mac, and it comes back with the next thing that happens.
                case ACKNOWLEDGE, SNOOZE -> Optional.empty();
                case CLOSE_PULL_REQUEST, REOPEN_PULL_REQUEST, MARK_READY, MARK_DRAFT, RERUN_CHECKS, REQUEST_REVIEW, SET_LABELS, COMMENT, APPROVE,
                     EDIT_PULL_REQUEST, UPDATE_BRANCH, RENAME_BRANCH, MERGE, POST_FINDINGS, FIX_FINDINGS, DISMISS_FINDINGS ->
                        allowed.changePullRequests() ? Optional.empty() : Optional.of("Changing pull requests is off");
                case ANSWER_APPROVAL, ANSWER_QUESTION, REPLY_TO_TASK, OPEN, CREATE_EPIC, MAKE_AGENDA, SAVE_RULE, SAVE_PREFERENCE ->
                        allowed.answerTasks() ? Optional.empty() : Optional.of("Answering tasks is off");
                case SEND_INVITE, MOVE_EVENT, SEND_MAIL, REMIND -> throw new IllegalStateException(operation + " is not an assistant_act operation");
            };
            if (off.isPresent()) {
                return Optional.of(Result.refused(operation, off.orElseThrow(), Fix.SETTINGS));
            }
            // Every action must rest on words the user actually wrote.
            Optional<String> unsaid = UserWords.unsaid(message.text(), request.words());
            if (unsaid.isPresent()) {
                return Optional.of(Result.refused(operation, unsaid.orElseThrow()));
            }
            if (!onScreen(request)) {
                return Optional.of(Result.refused(operation, "That isn't on screen"));
            }
            // An item's own rules, such as a ticket that already has a task, are its service's, and a refusal there reads as a failure.
            Optional<Result> state = switch (operation) {
                case START_TASK, OPEN, MARK_EPIC, ADD_TO_EPIC, CREATE_WORK_ITEM, CREATE_EPIC, ACKNOWLEDGE, SNOOZE, MAKE_AGENDA, SAVE_RULE, SAVE_PREFERENCE -> Optional.empty();
                case CLOSE_PULL_REQUEST, REOPEN_PULL_REQUEST, MARK_READY, MARK_DRAFT, RERUN_CHECKS, REQUEST_REVIEW, SET_LABELS, COMMENT, APPROVE,
                     EDIT_PULL_REQUEST, UPDATE_BRANCH, RENAME_BRANCH, MERGE -> named(request);
                case POST_FINDINGS, FIX_FINDINGS, DISMISS_FINDINGS -> namedFindings(request);
                case ANSWER_APPROVAL, ANSWER_QUESTION -> approvalState(request);
                case REPLY_TO_TASK -> taskState(request);
                case SEND_INVITE, MOVE_EVENT, SEND_MAIL, REMIND -> throw new IllegalStateException(operation + " is not an assistant_act operation");
            };
            if (state.isPresent()) {
                return state;
            }
            List<AssistantAction> earlier = store.actions(message.id());
            if (earlier.size() >= MAXIMUM_ACTIONS) {
                return Optional.of(Result.refused(operation, "That's as many actions as one message can ask for"));
            }
            if (earlier.stream().anyMatch(action -> action.outcome() == Outcome.DONE && action.operation() == operation && action.target().equals(request.target())
                    && action.words().equals(request.words()))) {
                return Optional.of(Result.refused(operation, "Already done"));
            }
            return Optional.empty();
        }

        /**
         * Whether the call names only what the user could see: a card on screen when they sent the message, or a task, item or repository
         * that was on screen or that the conversation's reads handed out.
         */
        private boolean onScreen(Request request)
        {
            if (request.operation() == Operation.ANSWER_APPROVAL || request.operation() == Operation.ANSWER_QUESTION) {
                return message.visible().contains(request.target());
            }
            Set<String> shown = shown(message, context);
            if (request.operation() == Operation.ADD_TO_EPIC) {
                return shown.contains(request.text("epic")) && shown.contains(request.text("item"));
            }
            if (WORK.contains(request.operation()) || MARKS.contains(request.operation()) || PULL_REQUEST.contains(request.operation())) {
                return shown.contains(request.target());
            }
            if (FINDINGS.contains(request.operation())) {
                return shown.contains(request.text("review"));
            }
            if (request.operation() == Operation.START_TASK && request.optional("from").isPresent()) {
                return START_FROM.contains(AgendaRefs.kind(request.text("from"))) && shown.contains(request.text("from"))
                        && request.optional("workspace").map(workspace -> AgendaRefs.kind(workspace) == Kind.WORKSPACE && shown.contains(workspace)).orElse(true);
            }
            String ref = request.target();
            Kind kind = AgendaRefs.kind(ref);
            return (request.operation() == Operation.START_TASK ? kind == Kind.WORKSPACE : kind == Kind.TASK || kind == Kind.REVIEW) && shown.contains(ref);
        }

        private Optional<Result> approvalState(Request request)
        {
            return approvalAnswers.check(message, request.operation(), request.target(), request.text("decision"), request.body().path("answers"))
                    .map(refusal -> new Result(refusal.reason(), AssistantReceipt.refused(request.operation(), refusal.fix()), Optional.empty()));
        }

        /**
         * A pull request operation acts only on what the user wrote: the pull request their words number, if they give one, and the reviewers,
         * labels, comment, title or description in their own words, each not something the message says not to do.
         */
        private Optional<Result> named(Request request)
        {
            Operation operation = request.operation();
            Matcher numbers = NUMBER.matcher(request.words());
            List<String> named = numbers.results().map(found -> found.group(1)).toList();
            String number = AgendaRefs.numbered(request.target()).map(pr -> Integer.toString(pr.number())).orElse("");
            if (!named.isEmpty() && !named.contains(number)) {
                return Optional.of(Result.refused(operation, "Your words name another pull request"));
            }
            List<String> words = switch (operation) {
                case REQUEST_REVIEW -> Stream.concat(names(request.body(), "add").stream(), names(request.body(), "remove").stream())
                        .map(login -> login.startsWith("@") ? login.substring(1) : login).toList();
                case SET_LABELS -> Stream.concat(names(request.body(), "add").stream(), names(request.body(), "remove").stream()).toList();
                case COMMENT -> offered(request) ? ImmutableList.of() : ImmutableList.of(request.text("body"));
                case EDIT_PULL_REQUEST -> Stream.of(request.optional("title"), request.optional("body")).flatMap(Optional::stream).toList();
                case RENAME_BRANCH -> ImmutableList.of(request.text("branch"));
                default -> ImmutableList.of();
            };
            for (String said : words) {
                Optional<String> unsaid = UserWords.unsaid(message.text(), said);
                if (unsaid.isPresent()) {
                    return Optional.of(Result.refused(operation, unsaid.orElseThrow().equals("Those words aren't in your message")
                            ? "“" + clip(said, 60) + "” isn't in your message" : unsaid.orElseThrow()));
                }
            }
            // A branch must be one the user wrote whole: "fix-cache" is not in "move it to fix-cache-2".
            if (operation == Operation.RENAME_BRANCH && !UserWords.names(message.text(), request.text("branch"))) {
                return Optional.of(Result.refused(operation, "“" + clip(request.text("branch"), 60) + "” isn't in your message"));
            }
            // Only the user's own word merges: "merge" whole and not negated, so "looks ready" or "don't merge yet" never does.
            if (operation == Operation.MERGE && !UserWords.names(request.words(), "merge")) {
                return Optional.of(Result.refused(operation, "Your words don't say merge"));
            }
            return Optional.empty();
        }

        /** A comment in text the user did not write, such as one the assistant suggested, is shown for the user to post, never posted on its word. */
        private boolean offered(Request request)
        {
            return request.operation() == Operation.COMMENT && !UserWords.inMessage(message.text(), request.text("body"));
        }

        private String offer(Request request)
        {
            if (++offers > OFFERS) {
                return AssistantToolCalls.reply("refused", "Offer at most " + OFFERS + " comments in one reply");
            }
            receipts.accept(AssistantItem.comment(message.conversationId(), clock.instant(), request.text("body"), request.target(), pulls.target(request.target())));
            return AssistantToolCalls.reply("offered", "Showed the comment as a card; nothing is posted until the user chooses Post");
        }

        /**
         * A finding operation acts only on what the user picked: when the words name findings by label, such as F-2 in "send F-2 to the task",
         * only those, and never one the message says not to touch, such as F-3 in "post all except F-3". Words that name none, such as "post
         * them all" or "drop the nit", leave the choice to the assistant, and the receipt names what it chose.
         */
        private Optional<Result> namedFindings(Request request)
        {
            List<String> named = LABEL.matcher(request.words()).results().map(MatchResult::group).filter(label -> UserWords.names(request.words(), label))
                    .map(label -> label.toUpperCase(Locale.ROOT)).distinct().toList();
            for (String label : names(request.body(), "findings")) {
                if (!named.isEmpty() && !named.contains(label.toUpperCase(Locale.ROOT))) {
                    return Optional.of(Result.refused(request.operation(), "Your words name " + String.join(", ", named) + ", not " + clip(label, 20)));
                }
                if (UserWords.saysNot(message.text(), label)) {
                    return Optional.of(Result.refused(request.operation(), "Your message says not to touch " + clip(label, 20)));
                }
            }
            return Optional.empty();
        }

        /** A reply goes to an open development task; one at work takes it after its current turn, as its own page's send does. */
        private Optional<Result> taskState(Request request)
        {
            if (AgendaRefs.kind(request.target()) == Kind.REVIEW) {
                return Optional.of(Result.refused(request.operation(), "Reply to a review from its page"));
            }
            Optional<AgentTask> found = AssistantRows.taskId(AgendaRefs.id(request.target())).flatMap(tasks::find);
            if (found.isEmpty()) {
                return Optional.of(Result.refused(request.operation(), "That isn't on screen"));
            }
            AgentTask task = found.orElseThrow();
            if (task.state() != TaskState.OPEN) {
                return Optional.of(Result.refused(request.operation(), "That task has ended"));
            }
            if (!task.interactive()) {
                return Optional.of(Result.refused(request.operation(), "Reply to a review from its page"));
            }
            return Optional.empty();
        }

        private Result guarded(Request request)
        {
            String sender = message.key().orElse("");
            String actionKey = key(request);
            guard.before(sender, actionKey, request.operation(), request.target());
            boolean completed = false;
            boolean refused = false;
            try {
                Result result = act(request);
                completed = result.receipt().outcome() == Outcome.DONE;
                return result;
            }
            catch (AssistantActionGuard.Refused rejected) {
                guard.refused(sender, actionKey);
                refused = true;
                throw rejected;
            }
            finally {
                if (!refused) {
                    guard.after(sender, actionKey, completed);
                }
            }
        }

        private Result act(Request request)
        {
            return switch (request.operation()) {
                case START_TASK -> start(request);
                case ANSWER_APPROVAL -> decided(request.operation(), approvalAnswers.allowOrDeny(request.target(), request.text("decision")));
                case ANSWER_QUESTION -> decided(request.operation(), approvalAnswers.answerQuestion(request.target(), request.body().path("answers")));
                case REPLY_TO_TASK -> send(request);
                case MARK_EPIC -> done(request, work.markEpic(request.text("item")));
                case ADD_TO_EPIC -> done(request, work.addToEpic(request.text("epic"), request.text("item")));
                case CREATE_WORK_ITEM -> done(request, work.createWorkItem(request.optional("epic"), request.optional("workspace"), request.words(),
                        UUID.nameUUIDFromBytes(identity(request).getBytes(StandardCharsets.UTF_8)).toString()));
                case ACKNOWLEDGE -> done(request, work.acknowledge(request.text("item")));
                case SNOOZE -> done(request, work.snooze(request.text("item"), SNOOZES.get(request.text("until"))));
                case CLOSE_PULL_REQUEST -> done(request, pulls.close(request.target(), (workspace, account, number, head) ->
                        guard.pullRequest(message.key().orElse(""), request.operation(), workspace, account, number, head)));
                case REOPEN_PULL_REQUEST -> done(request, pulls.reopen(request.target()));
                case MARK_READY -> done(request, pulls.markReady(request.target()));
                case MARK_DRAFT -> done(request, pulls.markDraft(request.target()));
                case UPDATE_BRANCH -> done(request, pulls.updateBranch(request.target(), request.words()));
                case RENAME_BRANCH -> done(request, pulls.renameBranch(request.target(), request.text("branch")));
                case RERUN_CHECKS -> done(request, pulls.rerunChecks(request.target()));
                case REQUEST_REVIEW -> done(request, pulls.requestReview(request.target(), names(request.body(), "add"), names(request.body(), "remove")));
                case SET_LABELS -> done(request, pulls.setLabels(request.target(), names(request.body(), "add"), names(request.body(), "remove")));
                case COMMENT -> done(request, pulls.comment(request.target(), request.text("body")));
                case APPROVE -> done(request, pulls.approve(request.target(), (workspace, account, number, head) ->
                        guard.pullRequest(message.key().orElse(""), request.operation(), workspace, account, number, head)));
                case EDIT_PULL_REQUEST -> done(request, pulls.edit(request.target(), request.optional("title"), request.optional("body")));
                case MERGE -> done(request, pulls.merge(request.target(), request.words(), (workspace, account, number, head) ->
                        guard.pullRequest(message.key().orElse(""), request.operation(), workspace, account, number, head)));
                case POST_FINDINGS -> done(request, findings.post(request.text("review"), names(request.body(), "findings")));
                case FIX_FINDINGS -> done(request, findings.fix(request.text("review"), names(request.body(), "findings"), identity(request)));
                case DISMISS_FINDINGS -> done(request, findings.dismiss(request.text("review"), names(request.body(), "findings")));
                // assistant_show opens and makes the agenda, only the user's click creates a draft's issue or saves an offered rule, and
                // assistant_calendar keeps its own receipts; this tool parses none of them.
                case OPEN, CREATE_EPIC, MAKE_AGENDA, SAVE_RULE, SAVE_PREFERENCE, SEND_INVITE, MOVE_EVENT, SEND_MAIL, REMIND ->
                        throw new IllegalStateException("assistant_act does not " + request.operation());
            };
        }

        /** A work operation's receipt; the same call on the same message names the same new work, so a retried reply creates it once. */
        private Result done(Request request, AssistantWork.Done done)
        {
            return new Result(done.line(), new AssistantReceipt(request.operation(), Outcome.DONE, done.detail(), done.target(), Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty()), Optional.of(done.result()));
        }

        private Result decided(Operation operation, AssistantApprovals.Resolution resolved)
        {
            String title = tasks.find(resolved.taskId()).map(AgentTask::title).orElse("a task");
            AssistantReceipt receipt = new AssistantReceipt(operation, Outcome.DONE, resolved.detail(), target(resolved.taskId()), Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty());
            return new Result(resolved.verb() + clip(title, 80), receipt, Optional.of(resolved.decision().decision().name()));
        }

        private Result send(Request request)
        {
            AgentTask task = AssistantRows.taskId(AgendaRefs.id(request.target())).flatMap(tasks::find).orElseThrow();
            // Steering the words into the running turn stays a button on the task's page; the turn service refuses a queue behind anything but that turn.
            boolean working = task.worktreeMutationClaim().isPresent();
            TaskInput.send(turns, task.id(), task.version(), files.into(task, request.words(), message.conversationId(), filesFor(request)), key(request), working,
                    Optional.empty());
            if (working) {
                return new Result("Queued your words for " + clip(task.title(), 80), new AssistantReceipt(Operation.REPLY_TO_TASK, Outcome.DONE,
                        Optional.of("After its current turn"), target(task.id()), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()),
                        Optional.of(task.id().toString()));
            }
            return new Result("Sent your words to " + clip(task.title(), 80), AssistantReceipt.done(Operation.REPLY_TO_TASK, target(task.id())), Optional.of(task.id().toString()));
        }

        private Result start(Request request)
        {
            if (pullRequest(request)) {
                return startOnPullRequest(request);
            }
            Optional<String> named = request.optional("workspace").map(ref -> ref.substring("ws:".length()));
            Optional<String> from = request.optional("from");
            String words = request.optional("command").map(command -> COMMANDS.get(command) + " " + request.words()).orElse(request.words());
            ItemTaskStarter.Start start = briefed(request, from.map(ref -> starts.item(ref, named).followedBy(NOTE.formatted(request.words())))
                    .orElseGet(() -> starts.freeText(named.orElseThrow(), words)));
            TaskId taskId = new TaskId(UUID.nameUUIDFromBytes(identity(request).getBytes(StandardCharsets.UTF_8)));
            String key = key(request);
            Optional<ItemTaskStarter.Started> started = starts.start(files.with(start, message.conversationId(), filesFor(request)), request.optional("agent"), taskId, key);
            if (started.isEmpty()) {
                return Result.refused(Operation.START_TASK, "That agent isn't ready");
            }
            if (from.isEmpty()) {
                startedFromHome(started.get(), words);
            }
            AgentTask task = started.get().task();
            Optional<AgendaTarget> target = task.workspaceId().map(workspace -> AgendaTarget.of(AgendaTarget.Kind.TASK, workspace, task.id().toString()));
            target.ifPresent(opens -> context.serve(AgendaRefs.task(task.id().toString()), new ServedRef("act", Optional.of(opens))));
            if (!started.get().fresh()) {
                // An issue that has a task already opens that task instead of starting another.
                return new Result("Already started: “" + clip(task.title(), 80) + "”", AssistantReceipt.done(Operation.START_TASK, target), Optional.of(task.id().toString()));
            }
            return new Result("Started “" + clip(task.title(), 80) + "”", started(started.get(), key), Optional.of(task.id().toString()));
        }

        /**
         * The pull request's own development task, as its page's Development task button opens or makes it, with the user's words as its next
         * message: the first one when the button just made it.
         */
        private Result startOnPullRequest(Request request)
        {
            AgendaRefs.Numbered pr = AgendaRefs.numbered(request.text("from")).orElseThrow(() -> new IllegalArgumentException("That pull request ref is not valid"));
            Workspace workspace = watchedWorkspace(pr);
            boolean had = pullRequestTasks.find(workspace.id(), pr.repo(), pr.number()).filter(found -> found.state() != TaskState.COMPLETED).isPresent();
            AgentTask task = pullRequestTasks.assign(workspace.id(), pr.repo(), pr.number());
            String key = key(request);
            // Words said inside a card, such as "fix it", mean what the card asks, so the task reads the card beside them.
            String said = request.words() + context.card(AgendaRefs.pull(pr.repo(), pr.number())).map(CARD::formatted).orElse("");
            String words = request.optional("notes").map(notes -> SentWords.briefed(message.conversationId(), notes, said)).orElse(said);
            List<AssistantFile> added = filesFor(request);
            TaskInput.Accepted accepted = AssistantActions.this.send(task, key, () -> files.into(task, words, message.conversationId(), added));
            Optional<AgendaTarget> target = target(task.id());
            target.ifPresent(opens -> context.serve(AgendaRefs.task(task.id().toString()), new ServedRef("act", Optional.of(opens))));
            String line = !had ? "Started “%s”" : accepted.queuedInputId().isPresent() ? "Queued your words for “%s”" : "Sent your words to “%s”";
            return new Result(line.formatted(clip(task.title(), 80)), new AssistantReceipt(Operation.START_TASK, Outcome.DONE, Optional.of(pr.repo() + "#" + pr.number()),
                    target, Optional.empty(), accepted.turnId().map(TurnId::toString), Optional.empty(), Optional.empty()), Optional.of(task.id().toString()));
        }

        private List<AssistantFile> filesFor(Request request)
        {
            return AssistantActions.this.filesFor(message, request.body());
        }

        /** The start with the Assistant's notes read before its first message, when it wrote any. */
        private ItemTaskStarter.Start briefed(Request request, ItemTaskStarter.Start start)
        {
            return request.optional("notes").map(notes -> start.saying(SentWords.briefed(message.conversationId(), notes, start.message()))).orElse(start);
        }

        /** The same call on the same message is the same input: a retried reply starts or sends nothing twice. */
        private String identity(Request request)
        {
            return "assistant\n" + message.id() + "\n" + request.operation() + "\n" + request.target() + "\n" + request.words();
        }

        private String key(Request request)
        {
            return "assistant:" + UUID.nameUUIDFromBytes(identity(request).getBytes(StandardCharsets.UTF_8));
        }

        /** What the tool tells the assistant; the user reads the same line in the receipt. */    }

    /** The files a call's task gets: the message's own, and the earlier ones its {@code files} names. */
    List<AssistantFile> filesFor(AssistantItem message, JsonNode body)
    {
        return AssistantFiles.named(message, store.items(message.conversationId()), names(body, "files"));
    }

    /** The strings of an array field, each trimmed and not blank. */
    private static List<String> names(JsonNode body, String field)
    {
        checkArgument(body.path(field).isMissingNode() || body.path(field).isArray(), "%s is a list", field);
        return Streams.stream(body.path(field)).map(value -> value.asText("").strip()).filter(value -> !value.isEmpty()).distinct().toList();
    }

    private static String taskRef(AppNotice notice)
    {
        return notice.reviewId().map(AgendaRefs::review).orElseGet(() -> AgendaRefs.task(notice.taskId()));
    }
}
