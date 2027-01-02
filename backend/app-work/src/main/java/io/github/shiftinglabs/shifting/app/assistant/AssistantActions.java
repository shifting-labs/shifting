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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Maps;
import com.google.common.collect.Streams;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.SentWords;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.ReviewTool;
import io.github.shiftinglabs.shifting.app.access.RepositoryAccess;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs.Kind;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskInput;
import io.github.shiftinglabs.shifting.app.assistant.AssistantApprovals.Refusal;
import io.github.shiftinglabs.shifting.app.items.HeldSources;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.AppNoticeService;
import io.github.shiftinglabs.shifting.app.service.attention.AttentionMarkService;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantAction;
import io.github.shiftinglabs.shifting.core.domain.AssistantFile;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Fix;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Operation;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Outcome;
import io.github.shiftinglabs.shifting.core.domain.AssistantTarget;
import io.github.shiftinglabs.shifting.core.domain.ServedRef;
import io.github.shiftinglabs.shifting.core.domain.UserWords;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.AssistantStore;
import lombok.AccessLevel;
import lombok.With;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.agent.core.SentWords.typed;
import static io.github.shiftinglabs.shifting.agent.spi.ToolSchemas.object;
import static io.github.shiftinglabs.shifting.app.access.RepositoryAccess.ASSISTANT_ACTOR;
import static io.github.shiftinglabs.shifting.app.agent.TaskTurnWords.ASSISTANT_PREFIX;
import static io.github.shiftinglabs.shifting.app.assistant.AssistantApprovals.refused;
import static io.github.shiftinglabs.shifting.app.assistant.AssistantToolCalls.read;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.clip;
import static io.github.shiftinglabs.shifting.core.domain.StableIds.stableId;
import static java.util.Objects.requireNonNull;

/**
 * The {@code assistant_act} tool: what the assistant may do for the user, and only in the run their own message started. A call passes
 * the checks in order or is refused, and either way leaves a receipt in the conversation and a row in the action log. It sends a task
 * only the user's words, never the assistant's: a task's own messages count as the user's authority for what it does next. It also
 * marks Epics, adds work to them, creates work items, and acknowledges or snoozes Needs attention items, all of which stay local, and
 * acts on a pull request the user names: close or reopen, ready for review or back to draft, rerun failed checks, reviewers, labels, a
 * comment or title in their own words, approval, updating its branch with its base, moving it to a new branch, and merging it once it is
 * ready when the user's words say merge. It also sends what an agent prepared for the user's own pull request on this Mac. It acts on a
 * private review's findings too, as their result card does: posting them to the pull request, sending them to the development task to fix,
 * or dismissing them.
 */
@Component
class AssistantActions
{
    static final String NAME = "assistant_act";
    static final int MAXIMUM_ACTIONS = 5;
    private static final int OFFERS = 3;
    private static final int MAXIMUM_ARGUMENTS = 16 * 1024;
    private static final int REASON = 200;
    /** Ends what a tool says of the user's exact words. */
    static final String PASTES = ". What stands in “quotation marks” there goes whole and with its marks, or stays out";
    /** The most the notes a started task reads before the user's words may hold. */
    static final int NOTES = 4000;
    /** How a ref is served whose card the prompt told. */
    private static final String ON_CARD = "card";
    private static final String NOTE = "\n\nNote from the user, in their words to the assistant: “";
    private static final String CARD = "\n\nAsked in a Home card that said: “%s”";
    /** What sends the user's words on to somebody who reads the marks of a paste in them, so that a paste alone is enough. */
    private static final Set<Operation> PASS_WORDS_ON = ImmutableSet.of(Operation.START_TASK, Operation.REPLY_TO_TASK, Operation.CREATE_WORK_ITEM, Operation.ANSWER_QUESTION);
    private static final Set<Kind> START_FROM = ImmutableSet.of(Kind.WORK, Kind.ISSUE, Kind.JIRA, Kind.PR, Kind.TASK);
    /** What the user's words can be about, which a new task then reads. */
    private static final Set<Kind> ABOUT = ImmutableSet.of(Kind.WORK, Kind.ISSUE, Kind.JIRA, Kind.PR, Kind.TASK, Kind.REVIEW);
    private static final Set<Kind> MARKABLE = ImmutableSet.of(Kind.ISSUE, Kind.JIRA, Kind.WORK);
    private static final Set<Kind> JOINABLE = ImmutableSet.of(Kind.WORK, Kind.ISSUE, Kind.JIRA, Kind.PR, Kind.TASK);
    /** What Needs attention lists. */
    private static final Set<Kind> ATTENTION = ImmutableSet.of(Kind.PR, Kind.ISSUE, Kind.JIRA, Kind.TASK);
    // A number the user's words give, such as "#58" in "close #58", names the pull request they mean.
    private static final Pattern NUMBER = Pattern.compile("#(\\d+)");
    private static final String TURN_INTO = "(?:mark|make|set|flip|switch|turn|move|convert|change|take|put)\\b[^.!?;]*\\b";
    /**
     * How the user asks for what others on GitHub see, or what can't be taken back unseen. The Assistant also reads what other people wrote, and that can
     * lead it to act on a message that asked for something else. Merging has its own check.
     */
    private static final Map<Operation, Pattern> ASKED = ImmutableMap.<Operation, String>builder()
            .put(Operation.APPROVE, "approve\\b|lgtm\\b|give (?:\\S+ )?(?:an? |my |your |the )?(?:approval|lgtm|thumbs up)\\b")
            .put(Operation.CLOSE_PULL_REQUEST, "close\\b(?! to\\b)|abandon\\b")
            .put(Operation.REOPEN_PULL_REQUEST, "(?:re-?)?open\\b")
            .put(Operation.MARK_READY, TURN_INTO + "(?:ready|draft|review)\\b|undraft\\b|ready for review\\b|open\\b[^.!?;]*\\breview\\b|publish\\b")
            .put(Operation.MARK_DRAFT, TURN_INTO + "draft\\b|back to (?:a )?draft\\b|draft\\b")
            .put(Operation.UPDATE_BRANCH, "(?:update|rebase|sync|refresh|merge|bring|pull|catch|get)\\b")
            .put(Operation.RERUN_CHECKS, "(?:re-?run|re-?try|re-?start|re-?trigger|kick|run|try|start)\\b")
            .put(Operation.SEND_ANSWERS, "(?:send|post|push|submit|publish|reply|answer|fix|address|handle|finish|merge)\\b")
            .put(Operation.POST_FINDINGS, "(?:post|send|comment|submit|publish|share|leave|add|report)\\b")
            .put(Operation.FIX_FINDINGS, "(?:fix|repair|address|resolve|apply|handle|solve|take care|have|get|send)\\b")
            .put(Operation.DISMISS_FINDINGS, "(?:dismiss|ignore|drop|skip|discard|remove|delete|close|hide|forget)\\b")
            .buildOrThrow().entrySet().stream().collect(toImmutableMap(Map.Entry::getKey, entry -> UserWords.asking(entry.getValue())));
    /** What a plain "yes" is not enough for: it may have answered something else that the Assistant asked. */
    private static final Set<Operation> IN_THEIR_OWN_WORDS = ImmutableSet.of(Operation.APPROVE, Operation.CLOSE_PULL_REQUEST);
    // A label the user's words give, such as "F-2" in "send F-2 to the task", names the finding they mean.
    private static final Pattern LABEL = Pattern.compile("(?<![\\w-])F-\\d+(?![\\w-])", Pattern.CASE_INSENSITIVE);
    private static final Map<String, AttentionMarkService.Snooze> SNOOZES = ImmutableMap.of(
            "hour", AttentionMarkService.Snooze.HOUR,
            "tomorrow", AttentionMarkService.Snooze.TOMORROW,
            "monday", AttentionMarkService.Snooze.MONDAY);
    /** The commands start_task takes, each as a repository's task composer writes it. */
    private static final Map<String, String> COMMANDS = ImmutableMap.of(
            "contribute", "/contribute", "contribute_series", "/contribute series", "backport", "@backport");

    private final AssistantStore store;
    private final AssistantSettings permissions;
    private final AssistantApprovals approvalAnswers;
    private final AgentTaskStore tasks;
    private final AgentTurnService turns;
    private final ItemTaskStarter starts;
    private final PullRequestTaskService pullRequestTasks;
    private final AppNoticeService notices;
    private final AssistantWork items;
    private final AssistantPullRequests pulls;
    private final AssistantFindings findings;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final AssistantActionGuard guard;
    private final AssistantFiles files;
    private final AssistantCommands commands;
    private final HeldSources held;
    private final Map<Operation, Action> actions;
    private final Map<String, Operation> operations;
    private final Map<String, Set<String>> fields;

    AssistantActions(
            AssistantStore store,
            AssistantSettings permissions,
            AgentApprovalStore approvals,
            AgentApprovalService approvalService,
            AgentTaskStore tasks,
            AgentTurnService turns,
            ItemTaskStarter starts,
            PullRequestTaskService pullRequestTasks,
            AppNoticeService notices,
            AssistantWork items,
            AssistantPullRequests pulls,
            AssistantFindings findings,
            ObjectMapper mapper,
            Clock clock,
            AssistantActionGuard guard,
            AssistantFiles files,
            AssistantCommands commands,
            HeldSources held)
    {
        this.store = requireNonNull(store, "store is null");
        this.permissions = requireNonNull(permissions, "permissions is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.starts = requireNonNull(starts, "starts is null");
        this.pullRequestTasks = requireNonNull(pullRequestTasks, "pullRequestTasks is null");
        this.notices = requireNonNull(notices, "notices is null");
        this.items = requireNonNull(items, "items is null");
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.findings = requireNonNull(findings, "findings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.approvalAnswers = new AssistantApprovals(approvals, approvalService);
        this.clock = requireNonNull(clock, "clock is null");
        this.guard = requireNonNull(guard, "guard is null");
        this.files = requireNonNull(files, "files is null");
        this.commands = requireNonNull(commands, "commands is null");
        this.held = requireNonNull(held, "held is null");
        this.actions = table();
        this.operations = Maps.uniqueIndex(actions.keySet(), operation -> operation.name().toLowerCase(Locale.ROOT));
        this.fields = ImmutableMap.copyOf(Maps.transformValues(operations,
                operation -> ImmutableSet.<String>builder().add("op", "words").addAll(actions.get(operation).terms().fields()).build()));
    }

    /** Every action of the tool, in the order its schema lists them. The other kinds of receipt are a card's, a click's or another tool's. */
    private Map<Operation, Action> table()
    {
        Terms card = Terms.on(Switch.ANSWER_TASKS, "approval").withShown((run, call) -> run.message.visible().contains(call.target()))
                .allowedBy((run, call) -> approvalAnswers.check(run.message, call.operation(), call.target(), call.text("decision"), call.body().path("answers")));
        Terms work = Terms.on(Switch.CHANGE_WORK, "item");
        Terms attention = Terms.on(Switch.NONE, "item");
        Terms pull = Terms.on(Switch.CHANGE_PULL_REQUESTS, "pr").needs(call -> checkArgument(call.kind("pr") == Kind.PR, "%s needs a pr: ref", call.op()))
                .allowedBy((_, call) -> named(call)).allowedBy(Run::asked);
        // Its findings are part of what a call names, so "Already done" compares the same findings, not just the same review.
        Terms review = Terms.on(Switch.CHANGE_PULL_REQUESTS, "review").takes("findings").needs(AssistantActions::namesFindings)
                .withTarget(call -> call.text("review") + " " + String.join(",", call.names("findings"))).allowedBy(Run::namedFindings).allowedBy(Run::asked);
        return ImmutableMap.<Operation, Action>builder()
                .put(Operation.START_TASK, Terms.on(Switch.START_TASKS, "from", "workspace").takes("agent", "command", "notes", "files")
                        .needs(AssistantActions::namesStart).withShown(Run::seesStart).runs(Run::start))
                .put(Operation.ANSWER_APPROVAL, card.takes("decision")
                        .needs(call -> checkArgument(ImmutableSet.of("allow_once", "deny").contains(call.text("decision")), "decision must be allow_once or deny"))
                        .runs((_, call) -> decided(call, approvalAnswers.allowOrDeny(call.target(), call.text("decision")))))
                .put(Operation.ANSWER_QUESTION, card.takes("answers")
                        .needs(call -> checkArgument(call.body().path("answers").isObject() && !call.body().path("answers").isEmpty(), "answers are required"))
                        .runs((_, call) -> decided(call, approvalAnswers.answerQuestion(call.target(), call.body().path("answers")))))
                .put(Operation.REPLY_TO_TASK, Terms.on(Switch.ANSWER_TASKS, "task").takes("files").needs(present("reply_to_task needs a task: ref", "task"))
                        .withShown(Run::seesTask).allowedBy((_, call) -> takesReply(call)).runs(Run::send))
                .put(Operation.MARK_EPIC, work.needs(kind("item", MARKABLE, "mark_epic takes an issue:, jira: or work: ref"))
                        .does((_, call) -> items.markEpic(call.target())))
                .put(Operation.ADD_TO_EPIC, work.takes("epic")
                        .needs(kind("epic", ImmutableSet.of(Kind.EPIC), "add_to_epic needs an epic: ref")
                                .andThen(kind("item", JOINABLE, "add_to_epic adds a work:, issue:, jira:, pr: or task: ref")))
                        .withShown((run, call) -> run.sees(call.text("epic"), call.target()))
                        .does((_, call) -> items.addToEpic(call.text("epic"), call.target())))
                .put(Operation.CREATE_WORK_ITEM, Terms.on(Switch.CHANGE_WORK, "epic", "workspace")
                        .needs(call -> checkArgument(call.optional("epic").isPresent() ? call.kind("epic") == Kind.EPIC : call.text("workspace").startsWith("ws:"),
                                "create_work_item needs a ws: or epic: ref"))
                        .does((run, call) -> items.createWorkItem(call.optional("epic"), call.optional("workspace"), call.words(), stableId(run.identity(call)).toString())))
                .put(Operation.ACKNOWLEDGE, attention.needs(kind("item", ATTENTION, "acknowledge takes a pr:, issue:, jira: or task: ref"))
                        .does((_, call) -> items.acknowledge(call.target())))
                .put(Operation.SNOOZE, attention.takes("until")
                        .needs(kind("item", ATTENTION, "snooze takes a pr:, issue:, jira: or task: ref")
                                .andThen(call -> checkArgument(SNOOZES.containsKey(call.text("until")), "until must be hour, tomorrow or monday")))
                        .does((_, call) -> items.snooze(call.target(), SNOOZES.get(call.text("until")))))
                .put(Operation.CLOSE_PULL_REQUEST, pull.does((run, call) -> pulls.close(call.target(), run.guarding(call))))
                .put(Operation.REOPEN_PULL_REQUEST, pull.does((_, call) -> pulls.reopen(call.target())))
                .put(Operation.MARK_READY, pull.does((_, call) -> pulls.markReady(call.target())))
                .put(Operation.MARK_DRAFT, pull.does((_, call) -> pulls.markDraft(call.target())))
                .put(Operation.UPDATE_BRANCH, pull.does((_, call) -> pulls.updateBranch(call.target(), call.words())))
                .put(Operation.RENAME_BRANCH, pull.takes("branch").needs(present("rename_branch needs the new branch name the user wrote", "branch"))
                        .allowedBy(Run::saysBranch).does((_, call) -> pulls.renameBranch(call.target(), call.text("branch"))))
                .put(Operation.RERUN_CHECKS, pull.does((_, call) -> pulls.rerunChecks(call.target())))
                .put(Operation.REQUEST_REVIEW, pull.takes("add", "remove").needs(AssistantActions::namesChange)
                        .allowedBy((run, call) -> run.wrote(call.changes().map(login -> login.startsWith("@") ? login.substring(1) : login)))
                        .does((_, call) -> pulls.requestReview(call.target(), call.names("add"), call.names("remove"))))
                .put(Operation.SET_LABELS, pull.takes("add", "remove").needs(AssistantActions::namesChange).allowedBy((run, call) -> run.wrote(call.changes()))
                        .does((_, call) -> pulls.setLabels(call.target(), call.names("add"), call.names("remove"))))
                .put(Operation.COMMENT, pull.takes("body").needs(present("comment needs the user's words as its body", "body"))
                        .allowedBy((run, call) -> run.offered(call) ? Optional.empty() : run.wrote(Stream.of(call.text("body"))))
                        .does((_, call) -> pulls.comment(call.target(), call.text("body"))))
                .put(Operation.APPROVE, pull.does((run, call) -> pulls.approve(call.target(), run.guarding(call))))
                .put(Operation.EDIT_PULL_REQUEST, pull.takes("title", "body").needs(present("edit_pull_request needs a title or a body", "title", "body"))
                        .allowedBy((run, call) -> run.wrote(Stream.of("title", "body").flatMap(field -> call.optional(field).stream())))
                        .does((_, call) -> pulls.edit(call.target(), call.optional("title"), call.optional("body"))))
                .put(Operation.MERGE, pull.allowedBy((_, call) -> saysMerge(call)).does((run, call) -> pulls.merge(call.target(), call.words(), run.guarding(call))))
                .put(Operation.SEND_ANSWERS, pull.does((run, call) -> pulls.sendAnswers(call.target(), call.words(), run.message.visible())))
                .put(Operation.POST_FINDINGS, review.does((_, call) -> findings.post(call.text("review"), call.names("findings"))))
                .put(Operation.FIX_FINDINGS, review.does((run, call) -> findings.fix(call.text("review"), call.names("findings"), run.identity(call))))
                .put(Operation.DISMISS_FINDINGS, review.does((_, call) -> findings.dismiss(call.text("review"), call.names("findings"))))
                .buildOrThrow();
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
                .put("op", ImmutableMap.of("type", "string", "enum", ImmutableList.copyOf(operations.keySet())))
                .put("words", ImmutableMap.of("type", "string", "description", "The user's exact words in their latest message that ask for this action" + PASTES))
                .put("workspace", ImmutableMap.of("type", "string", "description", "start_task without from, start_task from a jira: ref whose ticket has "
                        + "no repository yet, and create_work_item outside an Epic: a ws: ref from start_options"))
                .put("from", ImmutableMap.of("type", "string", "description", "start_task: the work:, issue: or jira: ref of the item to start, "
                        + "the pr: ref of the user's own pull request, whose development task gets the user's words, or the task: ref on screen or pointed at that "
                        + "a new task in the same repository is about"))
                .put("agent", ImmutableMap.of("type", "string", "description", "start_task: an agent id from start_options; the repository's default when absent; "
                        + "none for a pr: ref"))
                .put("command", ImmutableMap.of("type", "string", "enum", ImmutableList.copyOf(COMMANDS.keySet()), "description", "start_task with workspace: "
                        + "contribute when the user asks it to find and fix one small, worthwhile problem in the repository, as /contribute does; "
                        + "contribute_series when they ask for a series of contributions or several changes toward one goal, as /contribute series does; "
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
                + "new branch the user named, merge it when the user's words say merge (squash, rebase or a merge commit when they name one), or send what an agent "
                + "prepared for the user's own one, its commits and its replies to reviewers; "
                + "or act on a private review's open findings: post them to its pull request as comments, send them to the development task as fix "
                + "requests, or dismiss them privately. The app checks every call and shows the user a receipt.", schema, run::call);
    }

    void retry(AssistantItem message)
    {
        message.key().ifPresent(guard::retry);
    }

    void finished(AssistantItem message)
    {
        message.key().ifPresent(guard::finished);
    }

    /**
     * The refs a message may name, which a card is not: what was on screen when it was sent, the tasks of the cards it showed, and what the
     * conversation's reads handed out.
     */
    Set<String> shown(AssistantItem message, AssistantContext context)
    {
        return ImmutableSet.<String>builder().addAll(Maps.filterValues(context.served(), served -> !served.kind().equals(ON_CARD)).keySet())
                .addAll(message.onScreen().stream().toList()).addAll(cards(message)).addAll(message.target().map(AssistantTarget::ref).stream().toList()).build();
    }

    /**
     * What the user had on screen or pointed at with any message of this conversation. Only their own messages say that, so no page that the Assistant has
     * read can lead it to anything else.
     */
    Set<String> there(AssistantItem message)
    {
        return Stream.concat(store.items(message.conversationId()).stream(), Stream.of(message))
                .flatMap(item -> Stream.concat(item.onScreen().stream(), item.target().map(AssistantTarget::ref).stream())).collect(toImmutableSet());
    }

    /**
     * What a new task is about, by its ref: what the call names, else what the user pointed at. What was only on screen is never assumed, since they may
     * ask there for something else.
     */
    static Optional<String> about(AssistantItem message, JsonNode body)
    {
        return AssistantHandoff.text(body, "from").or(() -> message.target().map(AssistantTarget::ref)).filter(ref -> ABOUT.contains(AgendaRefs.kind(ref)));
    }

    /** Whether a new task in the repository could read what it is about. */
    boolean opens(TaskId task, String workspaceId, String ref)
    {
        return commands.origin(task, workspaceId, ref).isPresent();
    }

    /** The tasks and reviews of the cards that a message showed and that still show. */
    private List<String> cards(AssistantItem message)
    {
        return notices.current().stream().filter(notice -> message.visible().contains(notice.id())).map(AssistantActions::taskRef).collect(toImmutableList());
    }

    /** Remembers whose cards the prompt tells. A later message may not name them for that, but what the Assistant writes then may still retell them. */
    void tellCards(AssistantItem message, AssistantContext context)
    {
        cards(message).stream().filter(ref -> !context.served().containsKey(ref)).forEach(ref -> context.serve(ref, new ServedRef(ON_CARD, Optional.empty())));
    }

    /**
     * Whether what the Assistant writes in this conversation may go to a task in the repository. It may retell anything that the conversation
     * read, and what the Home cards on screen said, so it stays here when some of that is kept out of there. Else the task has all that, too.
     */
    boolean tells(TaskId task, String workspaceId, AssistantItem message, AssistantContext context)
    {
        List<AssistantItem> said = store.items(message.conversationId());
        Stream<String> seen = said.stream().flatMap(item -> Stream.concat(item.onScreen().stream(),
                item.visible().stream().flatMap(card -> AssistantReader.subject(card).stream())));
        Set<HeldSources.Source> sources = held.sources(Streams.concat(context.served().keySet().stream(), shown(message, context).stream(), seen).collect(toImmutableSet()), said);
        boolean open = held.refusal(workspaceId, sources).isEmpty();
        if (open) {
            held.tell(task, workspaceId, sources);
        }
        return open;
    }

    /** The user's switch an action waits for, and what its refusal says while that is off. */
    private enum Switch
    {
        START_TASKS(AssistantPermissions::startTasks, "Starting tasks is off"),
        ANSWER_TASKS(AssistantPermissions::answerTasks, "Answering tasks is off"),
        CHANGE_WORK(AssistantPermissions::changeWork, "Changing Epics and work items is off"),
        CHANGE_PULL_REQUESTS(AssistantPermissions::changePullRequests, "Changing pull requests is off"),
        /** The user's words are enough: nothing leaves this Mac, and it comes back with the next thing that happens. */
        NONE(_ -> true, "");

        private final Predicate<AssistantPermissions> on;
        private final String off;

        Switch(Predicate<AssistantPermissions> on, String off)
        {
            this.on = on;
            this.off = off;
        }
    }

    /**
     * What a call must bring and pass before the tool acts on it. The actions of a group share theirs, and a row of {@link #table()} adds its own.
     *
     * @param needed the user's switch that must be on
     * @param fields what a call may give besides {@code op} and {@code words}
     * @param complete throws when a call lacks something, which the assistant reads and the user does not
     * @param target the ref the log and the repeat check name a call by
     * @param shown whether the user could see everything a call names
     * @param rule why the user's words, or what a call names, do not allow it now
     */
    @With(AccessLevel.PRIVATE)
    private record Terms(Switch needed, Set<String> fields, Consumer<Call> complete, Function<Call, String> target, BiPredicate<Run, Call> shown,
            BiFunction<Run, Call, Optional<Refusal>> rule)
    {
        /** Acts on the first of {@code refs} a call gives, which the user must have seen. */
        static Terms on(Switch needed, String... refs)
        {
            Function<Call, String> target = call -> Stream.of(refs).map(call::text).filter(ref -> !ref.isEmpty()).findFirst().orElse("");
            return new Terms(needed, ImmutableSet.copyOf(refs), _ -> {}, target, (run, call) -> run.sees(target.apply(call)), (_, _) -> Optional.empty());
        }

        Terms takes(String... more)
        {
            return withFields(ImmutableSet.<String>builder().addAll(fields).add(more).build());
        }

        Terms needs(Consumer<Call> own)
        {
            return withComplete(own.andThen(complete));
        }

        Terms allowedBy(BiFunction<Run, Call, Optional<Refusal>> own)
        {
            return withRule((run, call) -> rule.apply(run, call).or(() -> own.apply(run, call)));
        }

        Action does(BiFunction<Run, Call, AssistantWork.Done> change)
        {
            return runs((run, call) -> {
                AssistantWork.Done done = change.apply(run, call);
                return new Result(done.line(), done.receipt(call.operation()), Optional.of(done.result()));
            });
        }

        Action runs(BiFunction<Run, Call, Result> act)
        {
            return new Action(this, act);
        }
    }

    private record Action(Terms terms, BiFunction<Run, Call, Result> act) {}

    /** What one call asked for, once its shape is valid. */
    private record Call(Operation operation, Action action, String words, JsonNode body)
    {
        String op()
        {
            return operation.name().toLowerCase(Locale.ROOT);
        }

        String text(String field)
        {
            return body.path(field).asText("").strip();
        }

        Optional<String> optional(String field)
        {
            return Optional.of(text(field)).filter(value -> !value.isEmpty());
        }

        Kind kind(String field)
        {
            return AgendaRefs.kind(text(field));
        }

        List<String> names(String field)
        {
            return AssistantActions.names(body, field);
        }

        /** What a call adds and removes. */
        Stream<String> changes()
        {
            return Stream.concat(names("add").stream(), names("remove").stream());
        }

        String target()
        {
            return action.terms().target().apply(this);
        }
    }

    private static Consumer<Call> present(String missing, String... fields)
    {
        return call -> checkArgument(Stream.of(fields).anyMatch(field -> call.optional(field).isPresent()), missing);
    }

    private static Consumer<Call> kind(String field, Set<Kind> kinds, String other)
    {
        return call -> checkArgument(kinds.contains(call.kind(field)), other);
    }

    private static void namesStart(Call call)
    {
        checkArgument(call.optional("from").isPresent() || call.optional("workspace").isPresent(), "start_task needs from or workspace");
        checkArgument(call.optional("from").isEmpty() || call.optional("workspace").isEmpty() || call.kind("from") == Kind.JIRA,
                "start_task takes a workspace beside from only for a jira: ref");
        checkArgument(call.kind("from") != Kind.PR || call.optional("agent").isEmpty(), "start_task from a pr: ref takes no agent");
        checkArgument(call.optional("command").isEmpty() || (call.optional("from").isEmpty() && COMMANDS.containsKey(call.text("command"))),
                "command is contribute, contribute_series or backport, with a workspace");
        checkArgument(call.optional("notes").map(String::length).orElse(0) <= NOTES, "notes are at most %s characters", NOTES);
    }

    private static void namesChange(Call call)
    {
        checkArgument(!call.names("add").isEmpty() || !call.names("remove").isEmpty(), "%s needs names to add or remove", call.op());
    }

    private static void namesFindings(Call call)
    {
        checkArgument(call.kind("review") == Kind.REVIEW, "%s needs a review: ref", call.op());
        checkArgument(!call.names("findings").isEmpty(), "%s needs the labels of the findings", call.op());
    }

    /** A number in the user's words, such as #58, must be the pull request's own. */
    private static Optional<Refusal> named(Call call)
    {
        List<String> named = NUMBER.matcher(call.words()).results().map(found -> found.group(1)).toList();
        String number = AgendaRefs.numbered(call.target()).map(pr -> Integer.toString(pr.number())).orElse("");
        return named.isEmpty() || named.contains(number) ? Optional.empty() : refused("Your words name another pull request");
    }

    /** Only the user's own word merges: "merge" whole and not negated, so "looks ready" or "don't merge yet" never does. */
    private static Optional<Refusal> saysMerge(Call call)
    {
        return UserWords.names(call.words(), "merge") ? Optional.empty() : refused("Your words don't say merge");
    }

    /** A reply goes to an open development task; one at work takes it after its current turn, as its own page's send does. */
    private Optional<Refusal> takesReply(Call call)
    {
        if (AgendaRefs.kind(call.target()) == Kind.REVIEW) {
            return refused("Reply to a review from its page");
        }
        Optional<AgentTask> found = AssistantRows.taskId(AgendaRefs.id(call.target())).flatMap(tasks::find);
        if (found.isEmpty()) {
            return refused("That isn't on screen");
        }
        if (found.orElseThrow().state() != TaskState.OPEN) {
            return refused("That task has ended");
        }
        return found.orElseThrow().interactive() ? Optional.empty() : refused("Reply to a review from its page");
    }

    private Result decided(Call call, AssistantApprovals.Resolution resolved)
    {
        String title = tasks.find(resolved.taskId()).map(AgentTask::title).orElse("a task");
        AssistantReceipt receipt = AssistantReceipt.done(call.operation(), commands.target(resolved.taskId())).withDetail(resolved.detail());
        return new Result(resolved.verb() + clip(title, 80), receipt, Optional.of(resolved.decision().decision().name()));
    }

    /** What came of one call: the line the user reads, and what the log keeps. */
    private record Result(String line, AssistantReceipt receipt, Optional<String> result)
    {
        static Result refused(Operation operation, Refusal refusal)
        {
            return new Result(refusal.reason(), AssistantReceipt.refused(operation, refusal.fix()), Optional.empty());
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
            Call call;
            try {
                call = parse(arguments);
            }
            catch (IllegalArgumentException invalid) {
                return AssistantToolCalls.reply("error", invalid.getMessage());
            }
            Result result;
            try {
                Optional<Refusal> refused = check(call);
                if (refused.isEmpty() && offered(call)) {
                    return offer(call);
                }
                result = refused.map(refusal -> Result.refused(call.operation(), refusal)).orElseGet(() -> RepositoryAccess.as(ASSISTANT_ACTOR).call(() -> guarded(call)));
            }
            catch (AssistantActionGuard.Refused refused) {
                result = Result.refused(call.operation(), new Refusal(clip(refused.getMessage(), REASON), Optional.empty()));
            }
            catch (AssistantWork.Refused refused) {
                // The operation's own rules said no; the receipt opens where to settle what stood in the way, when there is such a place.
                result = new Result(clip(refused.getMessage(), REASON),
                        AssistantReceipt.refused(call.operation(), refused.opens().map(_ -> Fix.OPEN)).withTarget(refused.opens()), Optional.empty());
            }
            catch (RuntimeException failure) {
                // The service's own rules said no, such as an item that cannot start now; the user reads why, without an HTTP status.
                String said = failure instanceof ResponseStatusException status ? status.getReason() : failure.getMessage();
                String reason = clip(Optional.ofNullable(said).filter(text -> !text.isBlank()).orElse("Shifting could not do that"), REASON);
                result = new Result(reason, AssistantReceipt.of(call.operation(), Outcome.FAILED), Optional.empty());
            }
            // The words go on every receipt, done or refused, so the user sees exactly what was taken as theirs.
            AssistantReceipt receipt = result.receipt().withWords(call.words());
            Optional<String> reason = receipt.outcome() == Outcome.DONE ? Optional.empty() : Optional.of(result.line());
            store.addAction(AssistantAction.of(message, call.operation(), call.target(), call.words(), receipt.outcome(), reason, result.result(), clock.instant()));
            receipts.accept(AssistantItem.receipt(message.conversationId(), clock.instant(), result.line(), receipt));
            return AssistantToolCalls.reply(receipt.outcome().name().toLowerCase(Locale.ROOT), result.line());
        }

        private Call parse(String arguments)
        {
            JsonNode body = read(mapper, arguments, MAXIMUM_ARGUMENTS, fields);
            Operation operation = operations.get(body.path("op").asText());
            checkArgument(body.path("words").isTextual(), "words are required");
            Call call = new Call(operation, actions.get(operation), body.path("words").asText(), body);
            call.action().terms().complete().accept(call);
            checkArgument(!call.target().isEmpty(), "%s needs a ref", call.op());
            return call;
        }

        /** The checks before anything is done, in order; the first that fails is the refusal. */
        private Optional<Refusal> check(Call call)
        {
            Terms terms = call.action().terms();
            if (!terms.needed().on.test(permissions.permissions())) {
                return refused(terms.needed().off, Fix.SETTINGS);
            }
            // Every action must rest on words the user actually wrote.
            Optional<String> unsaid = PASS_WORDS_ON.contains(call.operation()) ? UserWords.unsaid(message.said(), call.words()) : UserWords.unasked(message.said(), call.words());
            if (unsaid.isPresent()) {
                return refused(unsaid.orElseThrow());
            }
            if (!terms.shown().test(this, call)) {
                return refused("That isn't on screen");
            }
            // An item's own rules, such as a ticket that already has a task, are its service's, and a refusal there reads as a failure.
            Optional<Refusal> ruled = terms.rule().apply(this, call);
            if (ruled.isPresent()) {
                return ruled;
            }
            List<AssistantAction> earlier = store.actions(message.id());
            if (earlier.size() >= MAXIMUM_ACTIONS) {
                return refused("That's as many actions as one message can ask for");
            }
            if (earlier.stream().anyMatch(action -> action.outcome() == Outcome.DONE && action.operation() == call.operation() && action.target().equals(call.target())
                    && action.words().equals(call.words()))) {
                return refused("Already done");
            }
            return Optional.empty();
        }

        /** Whether each ref was on screen when the user sent the message, or the conversation's reads handed it out. */
        private boolean sees(String... refs)
        {
            return shown(message, context).containsAll(ImmutableList.copyOf(refs));
        }

        /** A task starts from an item the user could see, in a repository they could see when one is named beside it, or in such a repository alone. */
        private boolean seesStart(Call call)
        {
            return call.optional("from").map(from -> START_FROM.contains(AgendaRefs.kind(from))
                    // A new task is told what another was asked and answered, so only the user says which one.
                    && (AgendaRefs.kind(from) == Kind.TASK ? there(message).contains(from) : sees(from))).orElse(true)
                    && call.optional("workspace").map(workspace -> AgendaRefs.kind(workspace) == Kind.WORKSPACE && sees(workspace)).orElse(true);
        }

        private boolean seesTask(Call call)
        {
            Kind kind = AgendaRefs.kind(call.target());
            return (kind == Kind.TASK || kind == Kind.REVIEW) && sees(call.target());
        }

        /** What a call puts on a pull request must be in the user's message, where they may have pasted it, and nothing that it says not to do. */
        private Optional<Refusal> wrote(Stream<String> texts)
        {
            return texts.flatMap(text -> UserWords.unwritten(message.said(), text)
                    .map(unsaid -> unsaid.equals("Those words aren't in your message") ? notWritten(text) : unsaid).stream()).findFirst().flatMap(AssistantApprovals::refused);
        }

        /** Whether the user's message asks for it, and isn't only about it. */
        private Optional<Refusal> asked(Call call)
        {
            Pattern asking = ASKED.get(call.operation());
            return asking == null || UserWords.asksFor(message.said(), asking) || !IN_THEIR_OWN_WORDS.contains(call.operation()) && UserWords.agrees(message.said())
                    ? Optional.empty() : refused("Your words don't ask for that");
        }

        /** A branch must be one the user wrote whole: "fix-cache" is not in "move it to fix-cache-2". */
        private Optional<Refusal> saysBranch(Call call)
        {
            String branch = call.text("branch");
            return wrote(Stream.of(branch)).or(() -> UserWords.names(message.said(), branch) ? Optional.empty() : refused(notWritten(branch)));
        }

        /** A comment in text the user did not write, such as one the assistant suggested, is shown for the user to post, never posted on its word. */
        private boolean offered(Call call)
        {
            return call.operation() == Operation.COMMENT && !UserWords.inMessage(message.said(), call.text("body"));
        }

        private String offer(Call call)
        {
            if (++offers > OFFERS) {
                return AssistantToolCalls.reply("refused", "Offer at most " + OFFERS + " comments in one reply");
            }
            receipts.accept(AssistantItem.comment(message.conversationId(), clock.instant(), call.text("body"), call.target(), pulls.target(call.target())));
            return AssistantToolCalls.reply("offered", "Showed the comment as a card; nothing is posted until the user chooses Post");
        }

        /**
         * A finding operation acts only on what the user picked: when the words name findings by label, such as F-2 in "send F-2 to the task",
         * only those, and never one the message says not to touch, such as F-3 in "post all except F-3". Words that name none, such as "post
         * them all" or "drop the nit", leave the choice to the assistant, and the receipt names what it chose.
         */
        private Optional<Refusal> namedFindings(Call call)
        {
            List<String> named = LABEL.matcher(call.words()).results().map(MatchResult::group).filter(label -> UserWords.names(call.words(), label))
                    .map(label -> label.toUpperCase(Locale.ROOT)).distinct().toList();
            for (String label : call.names("findings")) {
                if (!named.isEmpty() && !named.contains(label.toUpperCase(Locale.ROOT))) {
                    return refused("Your words name " + String.join(", ", named) + ", not " + clip(label, 20));
                }
                if (UserWords.saysNot(message.said(), label)) {
                    return refused("Your message says not to touch " + clip(label, 20));
                }
            }
            return Optional.empty();
        }

        private Result guarded(Call call)
        {
            String sender = message.key().orElse("");
            String actionKey = key(call);
            guard.before(sender, actionKey, call.operation(), call.target());
            boolean completed = false;
            boolean refused = false;
            try {
                Result result = call.action().act().apply(this, call);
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

        /** The guard's last look at the pull request's own head before a write that goes with what the user saw. */
        private AssistantPullRequests.WriteGuard guarding(Call call)
        {
            return (workspace, account, number, head) -> guard.pullRequest(message.key().orElse(""), call.operation(), workspace, account, number, head);
        }

        private Result send(Call call)
        {
            AgentTask task = AssistantRows.taskId(AgendaRefs.id(call.target())).flatMap(tasks::find).orElseThrow();
            // Steering the words into the running turn stays a button on the task's page; the turn service refuses a queue behind anything but that turn.
            boolean working = task.worktreeMutationClaim().isPresent();
            List<AssistantFile> added = filesFor(call);
            commands.checkHandoff(task.workspaceId().orElseThrow(), task.id(), typed(call.words()), added);
            TaskInput.send(turns, task.id(), task.version(), files.into(task, typed(call.words()), message.conversationId(), added), key(call), working,
                    Optional.empty());
            return new Result((working ? "Queued your words for " : "Sent your words to ") + clip(task.title(), 80),
                    AssistantReceipt.done(Operation.REPLY_TO_TASK, commands.target(task.id())).withDetail(AssistantCommands.waits(working)), Optional.of(task.id().toString()));
        }

        private Result start(Call call)
        {
            if (call.kind("from") == Kind.PR) {
                return startOnPullRequest(call);
            }
            Optional<String> named = call.optional("workspace").map(ref -> ref.substring("ws:".length()));
            Optional<String> item = call.optional("from").filter(ref -> ItemTaskStarter.SOURCES.contains(AgendaRefs.kind(ref)));
            String words = call.optional("command").map(command -> COMMANDS.get(command) + " " + call.words()).orElse(call.words());
            ItemTaskStarter.Start asked = item.map(ref -> starts.item(ref, named)).map(start -> start.saying(start.message().adding(NOTE, call.words(), "”")))
                    .orElseGet(() -> starts.freeText(named.orElseGet(() -> workspaceOf(call.text("from"))), typed(words)));
            TaskId taskId = new TaskId(stableId(identity(call)));
            ItemTaskStarter.Start start = asked.saying(briefed(call, taskId, asked.workspaceId(), asked.message()));
            List<AssistantFile> added = filesFor(call);
            // The task starter verifies the selected Jira source and supplies its key and title locally. Check only
            // what this handoff adds. Only the user's verified words can repeat that key, never the Assistant's notes.
            SentWords shared = start.jira().map(ticket -> {
                String selected = "(?i)(?<![\\w/-])" + Pattern.quote(ticket.key()) + "(?![\\w/-])";
                SentWords request = typed(call.words().replaceAll(selected, "[selected ticket]"));
                return start.message().hasNotes() ? request.briefed(message.conversationId(), call.text("notes")) : request;
            }).orElse(start.message());
            commands.checkHandoff(start.workspaceId(), taskId, shared, added);
            String key = key(call);
            if (item.isEmpty()) {
                about(message, call.body()).ifPresent(ref -> commands.cameFrom(taskId, asked.workspaceId(), ref));
            }
            Optional<ItemTaskStarter.Started> started = starts.start(files.with(start, message.conversationId(), added), call.optional("agent"), taskId, key);
            if (started.isEmpty()) {
                return Result.refused(Operation.START_TASK, new Refusal("That agent isn't ready", Optional.empty()));
            }
            if (item.isEmpty()) {
                commands.startedFromHome(started.get(), words);
            }
            AgentTask task = started.get().task();
            Optional<AgendaTarget> target = task.workspaceId().map(workspace -> AgendaTarget.of(AgendaTarget.Kind.TASK, workspace, task.id().toString()));
            target.ifPresent(opens -> context.serve(AgendaRefs.task(task.id().toString()), new ServedRef("act", Optional.of(opens))));
            if (!started.get().fresh()) {
                // An issue that has a task already opens that task instead of starting another.
                return new Result("Already started: “" + clip(task.title(), 80) + "”", AssistantReceipt.done(Operation.START_TASK, target), Optional.of(task.id().toString()));
            }
            return new Result("Started “" + clip(task.title(), 80) + "”", commands.started(started.get(), key), Optional.of(task.id().toString()));
        }

        /** Where a task works, for a new one about it that names no repository. */
        private String workspaceOf(String ref)
        {
            return AssistantRows.taskId(AgendaRefs.id(ref)).flatMap(tasks::find).flatMap(AgentTask::workspaceId)
                    .orElseThrow(() -> new IllegalArgumentException("That task has no repository to start the next one in"));
        }

        /**
         * The pull request's own development task, as its page's Development task button opens or makes it, with the user's words as its next
         * message: the first one when the button just made it.
         */
        private Result startOnPullRequest(Call call)
        {
            AgendaRefs.Numbered pr = AgendaRefs.numbered(call.text("from")).orElseThrow(() -> new IllegalArgumentException("That pull request ref is not valid"));
            Workspace workspace = commands.watchedWorkspace(pr);
            boolean had = commands.openTask(workspace.id(), pr).isPresent();
            AgentTask task = pullRequestTasks.assign(workspace.id(), pr.repo(), pr.number());
            String key = key(call);
            // Words said inside a card, such as "fix it", mean what the card asks, so the task reads the card beside them.
            SentWords said = typed(call.words()).followedBy(context.card(AgendaRefs.pull(pr.repo(), pr.number())).map(CARD::formatted).orElse(""));
            SentWords words = briefed(call, task.id(), workspace.id(), said);
            List<AssistantFile> added = filesFor(call);
            commands.checkHandoff(workspace.id(), task.id(), words, added);
            TaskInput.Accepted accepted = commands.send(task, key, () -> files.into(task, words, message.conversationId(), added));
            Optional<AgendaTarget> target = commands.target(task.id());
            target.ifPresent(opens -> context.serve(AgendaRefs.task(task.id().toString()), new ServedRef("act", Optional.of(opens))));
            String line = !had ? "Started “%s”" : accepted.queuedInputId().isPresent() ? "Queued your words for “%s”" : "Sent your words to “%s”";
            return new Result(line.formatted(clip(task.title(), 80)), AssistantReceipt.done(Operation.START_TASK, target).withDetail(Optional.of(pr.repo() + "#" + pr.number()))
                    .withTurnId(accepted.turnId().map(TurnId::toString)), Optional.of(task.id().toString()));
        }

        private List<AssistantFile> filesFor(Call call)
        {
            return AssistantActions.this.filesFor(message, call.body());
        }

        /** The message with the Assistant's notes before it, when it wrote any that may go there. */
        private SentWords briefed(Call call, TaskId task, String workspaceId, SentWords said)
        {
            return call.optional("notes").filter(_ -> tells(task, workspaceId, message, context)).map(notes -> said.briefed(message.conversationId(), notes)).orElse(said);
        }

        /** The same call on the same message is the same input: a retried reply starts or sends nothing twice. */
        private String identity(Call call)
        {
            return "assistant\n" + message.id() + "\n" + call.operation() + "\n" + call.target() + "\n" + call.words();
        }

        private String key(Call call)
        {
            return ASSISTANT_PREFIX + stableId(identity(call));
        }
    }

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

    private static String notWritten(String text)
    {
        return "“" + clip(text, 60) + "” isn't in your message";
    }

    private static String taskRef(AppNotice notice)
    {
        return notice.reviewId().map(AgendaRefs::review).orElseGet(() -> AgendaRefs.task(notice.taskId()));
    }
}
