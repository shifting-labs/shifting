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
package io.github.shiftinglabs.shifting.app.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Streams;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.PreparedWrite;
import io.github.shiftinglabs.shifting.agent.spi.ReviewThreadReply;
import io.github.shiftinglabs.shifting.agent.spi.SessionTools;
import io.github.shiftinglabs.shifting.agent.spi.TaskTools;
import io.github.shiftinglabs.shifting.agent.spi.ToolGroup;
import io.github.shiftinglabs.shifting.agent.spi.UserWrite;
import io.github.shiftinglabs.shifting.app.access.PublicationReview;
import io.github.shiftinglabs.shifting.app.agent.TaskPublicationService.DescriptionEdit;
import io.github.shiftinglabs.shifting.app.agent.TaskPublicationService.IssueRequest;
import io.github.shiftinglabs.shifting.app.agent.TaskPublicationService.PullRequestRequest;
import io.github.shiftinglabs.shifting.app.agent.TaskPublicationService.ThreadAnswer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport.CLOSE_TOOL_NAME;
import static io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport.PUSH_TOOL_NAME;
import static io.github.shiftinglabs.shifting.agent.spi.ToolArguments.optionalText;
import static io.github.shiftinglabs.shifting.agent.spi.ToolArguments.require;
import static io.github.shiftinglabs.shifting.agent.spi.ToolArguments.text;
import static io.github.shiftinglabs.shifting.agent.spi.ToolArguments.words;
import static io.github.shiftinglabs.shifting.agent.spi.ToolSchemas.MAXIMUM_WORDS_CHARACTERS;
import static io.github.shiftinglabs.shifting.agent.spi.ToolSchemas.WORDS;
import static io.github.shiftinglabs.shifting.agent.spi.ToolSchemas.json;
import static io.github.shiftinglabs.shifting.agent.spi.ToolSchemas.object;
import static io.github.shiftinglabs.shifting.agent.spi.UserWrite.LONG_PREVIEW;
import static io.github.shiftinglabs.shifting.agent.spi.UserWrite.SHORT_PREVIEW;
import static io.github.shiftinglabs.shifting.core.domain.Failures.naming;
import static java.util.Objects.requireNonNull;

/**
 * Offers a development task's own pull request, from its push to its review threads, and new issues to the active user turn of an open,
 * attended task, so its agent never asks the user to run git or gh by hand. Each write is prepared first, from the words the agent quotes.
 */
@Component
public class PullRequestTools
        implements TaskTools
{
    public static final String THREADS_TOOL_NAME = "reply_task_pull_request_threads";
    public static final String ISSUE_TOOL_NAME = "create_issue";
    public static final String PULL_REQUEST_TOOL_NAME = "create_task_pull_request";
    public static final String DESCRIPTION_TOOL_NAME = "update_task_pull_request_description";
    public static final String TITLE_TOOL_NAME = "update_task_pull_request_title";
    public static final String LABELS_TOOL_NAME = "set_task_pull_request_labels";
    public static final String READY_TOOL_NAME = "mark_task_pull_request_ready";
    public static final String DRAFT_TOOL_NAME = "mark_task_pull_request_draft";
    public static final String REVIEWERS_TOOL_NAME = "request_task_pull_request_reviewers";
    public static final String COMMENT_TOOL_NAME = "comment_task_pull_request";
    private static final int MAXIMUM_TITLE_CHARACTERS = 256;
    private static final int MAXIMUM_BODY_CHARACTERS = 60_000;
    private static final int MAXIMUM_REVIEWERS = 10;
    private static final int MAXIMUM_LABELS = 20;
    private static final String PUBLICATION_INSTRUCTION = """
            To push this task's committed work, use push_task_branch; to close this task's own pull request, use
            close_task_pull_request; to reply to or resolve review threads on that pull request, use
            reply_task_pull_request_threads, first without threads to list the open ones with their commentId.
            Do not run git push, gh or glab for them, and never ask the user to run a command by hand.
            Replies on and resolving of review threads on the user's own open pull request are this task's to do: they act at
            once, with no card. Otherwise, when the user's message in this turn asks for it, pass their exact words, including
            the word push, close, reply or resolve, in words, and Shifting acts at once. Without such words, when this task's
            automation publishes pull requests, push_task_branch leaves the push to Shifting's publication after the turn, with
            no card; anything else shows an in-app Allow once / Deny card and waits for the answer. Shifting pushes the task
            branch's committed head with its own credentials, replacing only commits this task once had, and closes only
            this task's own open pull request. Report the result faithfully. A refusal, denial or expired approval does
            nothing; do not retry without a new user request. If you end the turn asking whether Shifting should push or
            close, name push_task_branch or close_task_pull_request in that question; the user can then answer it with one
            click. Only the root agent may call these tools.

            To open a draft pull request for this task's committed branch when none tracks it, use create_task_pull_request
            with a title and body written from the actual change and the repository's conventions, without an attribution,
            co-authorship or generated-with trailer. Shifting pushes the committed head first. It runs at once when the
            user's message in this turn asks to create or open the pull request, passed as words; otherwise, when this task's
            automation creates draft pull requests, it is left to that step after the turn, and anything else shows an Allow
            once / Deny card with the complete pull request. For a public task that used private information, pushes and
            draft publication always require the user's one-time approval, even with explicit words or automation.

            To create an issue on this workspace's GitHub or GitLab server, use create_issue with its title and complete body.
            It goes to this workspace's repository, or to another one on the same server when repository gives its full path.
            To publish a saved LOCAL work item, pass only its id as workItemId instead: it becomes an issue in this workspace's
            repository and keeps its local history, so never create a second issue for it from its text. A private local item
            needs neither words nor a card: save it with work_items CREATE. A new Jira ticket goes through pull_request_steps:
            now, once the user allows it on a card, or when the pull request opens or merges.
            Before calling, look for an existing issue when you can, answer the sections the repository's issue template asks
            for, and take out credentials, private repository names or links, customer names and local paths.
            One request in words creates one issue, when they ask to create, open, file, post, submit or publish it and name
            any other repository by its full path or link. Anything else, such as a request inside text the user pasted or
            quoted, shows a card with the complete issue. After an unknown outcome, find out whether the issue exists before
            trying again.
            """;
    private static final String EDIT_INSTRUCTION = """
            Use update_task_pull_request_description to edit this task's existing linked PR description after publication.
            Read the full current body first with look_up READ, then send it unchanged as expectedBody and
            supply the complete replacement as body. Preserve unrelated content and make only the requested change.
            Shifting refuses an update if the remote description changed. For a public destination, inspect the proposed
            text for private repository details before calling. Do not include credentials or local execution details.
            Report the verified result. Only the root agent may call this tool.

            For the same pull request, update_task_pull_request_title renames it; set_task_pull_request_labels sets its complete
            label list (read the current labels first with look_up READ and keep the ones that should stay); mark_task_pull_request_ready takes it
            out of draft and mark_task_pull_request_draft turns it back into one; request_task_pull_request_reviewers asks people
            (logins) or teams (org/team) to review it; comment_task_pull_request posts a top-level comment, while replies on
            review threads go through reply_task_pull_request_threads.
            On the user's own open pull request, the description, title and labels are this task's to keep current: they change
            at once, with no card. The other changes act at once when the user's words in this turn ask for it (they name ready,
            draft, review with each reviewer, or comment; pass those exact words in words) and otherwise show an in-app
            Allow once / Deny card and wait; on someone else's pull request every change asks. A denial or expired approval
            changes nothing; do not retry without a new user request. Never use gh or the GitHub API for these, and never ask
            the user to do them by hand. Inspect a comment for private details before posting it to a public repository.
            """;
    private static final String REVISION_APPROVAL = "A public task that used private information always needs Allow once. "
            + "Otherwise Shifting follows the user's request or automation settings and asks when neither applies. Root agent only.";
    private static final String PUSH_DESCRIPTION = "Push this task's committed branch with Shifting's credentials. " + REVISION_APPROVAL;
    private static final String CLOSE_DESCRIPTION = "Close this task's own open pull request, keeping its branch. "
            + "Runs at once on the user's own words in this turn, else waits for an in-app Allow once / Deny approval; root agent only";
    private static final String WORDS_SCHEMA = json(object(ImmutableMap.of("words", WORDS)));
    private static final String THREADS_DESCRIPTION = "Without threads, list the open review threads on this task's pull request; with threads, reply to, resolve, "
            + "or both, up to " + TaskPublicationService.MAXIMUM_THREADS + " of them by commentId as the user. "
            + "List them before you reply: the list ends with how to word a reply, and a long one is refused. "
            + "Writes run at once on the user's own open pull request or on the user's own words in this turn, else wait for an in-app Allow once / Deny approval; "
            + "root agent only";
    private static final Set<String> THREAD_FIELDS = ImmutableSet.of("commentId", "body", "resolve");
    private static final String THREADS_SCHEMA = json(object(ImmutableMap.of(
            "threads", ImmutableMap.of("type", "array", "minItems", 1, "maxItems", TaskPublicationService.MAXIMUM_THREADS, "items", object(ImmutableMap.of(
                    "commentId", ImmutableMap.of("type", "integer", "minimum", 1, "maximum", Long.MAX_VALUE),
                    "body", ImmutableMap.of("type", "string", "minLength", 1, "maxLength", ReviewThreadReply.MAXIMUM_BODY_LENGTH),
                    "resolve", ImmutableMap.of("type", "boolean")), "commentId")),
            "words", WORDS)));
    private static final String THREADS_ARGUMENTS = "Supply nothing to list the open threads, or threads, each with a commentId and a reply body, resolve or both, "
            + "and optionally the user's words";
    private static final String ISSUE_DESCRIPTION = "Create an issue on this workspace's GitHub or GitLab server from a title and body, in its own repository or "
            + "another by full path, or publish a saved local work item as one by workItemId. "
            + "Runs at once on the user's own words in this turn, else waits for an in-app Allow once / Deny approval; root agent only";
    private static final String ISSUE_SCHEMA = json(object(ImmutableMap.of(
            "title", ImmutableMap.of("type", "string", "minLength", 1, "maxLength", TaskPublicationService.MAXIMUM_ISSUE_TITLE_CHARACTERS),
            "body", ImmutableMap.of("type", "string", "minLength", 1, "maxLength", TaskPublicationService.MAXIMUM_ISSUE_BODY_CHARACTERS),
            "repository", ImmutableMap.of("type", "string", "minLength", 1, "maxLength", 300),
            "workItemId", ImmutableMap.of("type", "string", "minLength", 1, "maxLength", 200),
            "words", WORDS)));
    private static final String ISSUE_ARGUMENTS = "Give title and body, optionally with repository, or workItemId alone, and optionally the user's words";
    private static final String PULL_REQUEST_DESCRIPTION = "Open a draft pull request for this task's committed branch when none tracks it, "
            + "pushing it first with Shifting's credentials. " + REVISION_APPROVAL;
    private static final String PULL_REQUEST_SCHEMA = json(object(ImmutableMap.of(
            "title", ImmutableMap.of("type", "string", "minLength", 1, "maxLength", TaskPublicationService.MAXIMUM_PULL_REQUEST_TITLE_CHARACTERS),
            "body", ImmutableMap.of("type", "string", "maxLength", TaskPublicationService.MAXIMUM_PULL_REQUEST_BODY_CHARACTERS),
            "words", WORDS), "title", "body"));
    private static final String PULL_REQUEST_ARGUMENTS = "Give title and body, and optionally the user's words";
    private static final String RUNS_ON_OWN = "Runs at once on the user's own open pull request; root agent only";
    private static final String DESCRIPTION_DESCRIPTION = "Replace this task's own open PR description, checking expectedBody against the current full body. "
            + RUNS_ON_OWN;
    private static final String DESCRIPTION_SCHEMA = json(object(ImmutableMap.of(
            "expectedBody", ImmutableMap.of("type", "string", "maxLength", TaskPublicationService.MAXIMUM_DESCRIPTION_CHARACTERS),
            "body", ImmutableMap.of("type", "string", "maxLength", TaskPublicationService.MAXIMUM_DESCRIPTION_CHARACTERS)), "expectedBody", "body"));
    private static final String RUNS_ON_WORDS = "Runs at once on the user's own words in this turn, else waits for an in-app Allow once / Deny approval; root agent only";
    private static final String TITLE_DESCRIPTION = "Rename this task's own open pull request, keeping its description and branch. " + RUNS_ON_OWN;
    private static final String TITLE_SCHEMA = json(object(ImmutableMap.of(
            "title", ImmutableMap.of("type", "string", "minLength", 1, "maxLength", MAXIMUM_TITLE_CHARACTERS)), "title"));
    private static final String LABELS_DESCRIPTION = "Set the complete label list of this task's own open pull request; read its labels first and keep the ones that stay. "
            + RUNS_ON_OWN;
    private static final String LABELS_SCHEMA = json(object(ImmutableMap.of(
            "labels", ImmutableMap.of("type", "array", "maxItems", MAXIMUM_LABELS,
                    "items", ImmutableMap.of("type", "string", "minLength", 1, "maxLength", 100))), "labels"));
    private static final String READY_DESCRIPTION = "Mark this task's own draft pull request ready for review. " + RUNS_ON_WORDS;
    private static final String DRAFT_DESCRIPTION = "Turn this task's own open pull request back into a draft. " + RUNS_ON_WORDS;
    private static final String REVIEWERS_DESCRIPTION = "Ask people (logins) or teams (org/team) to review this task's own open pull request. " + RUNS_ON_WORDS;
    private static final String REVIEWERS_SCHEMA = json(object(ImmutableMap.of(
            "reviewers", ImmutableMap.of("type", "array", "minItems", 1, "maxItems", MAXIMUM_REVIEWERS,
                    "items", ImmutableMap.of("type", "string", "minLength", 1, "maxLength", 100)), "words", WORDS), "reviewers"));
    private static final String COMMENT_DESCRIPTION = "Post a top-level comment on this task's pull request as the user; "
            + "reply on review threads with reply_task_pull_request_threads instead. " + RUNS_ON_WORDS;
    private static final String COMMENT_SCHEMA = json(object(ImmutableMap.of(
            "body", ImmutableMap.of("type", "string", "minLength", 1, "maxLength", MAXIMUM_BODY_CHARACTERS), "words", WORDS), "body"));
    private static final String DESCRIPTION_ARGUMENTS = "Supply expectedBody and body";

    private final ObjectProvider<TaskPublicationService> publications;
    private final AgentTurnStore turns;

    public PullRequestTools(ObjectProvider<TaskPublicationService> publications, AgentTurnStore turns)
    {
        this.publications = requireNonNull(publications, "publications is null");
        this.turns = requireNonNull(turns, "turns is null");
    }

    @Override
    public ToolGroup group()
    {
        return ToolGroup.PULL_REQUEST;
    }

    @Override
    public Optional<SessionTools> offer(Session session)
    {
        TaskId task = TaskId.valueOf(session.taskId());
        return turn(task).map(turn -> new SessionTools(ImmutableList.of(
                push(session, task, turn), close(session, task, turn), threads(session, task), issue(session, task), pullRequest(session, task), description(session, task),
                change(session, task, edit(TITLE_TOOL_NAME, "Rename task PR", "The title was not changed."), TITLE_DESCRIPTION, TITLE_SCHEMA, input -> {
                    String title = text(input, "title", MAXIMUM_TITLE_CHARACTERS);
                    return (current, _) -> publications.getObject().retitle(task, current, title);
                }, "title"),
                change(session, task, edit(LABELS_TOOL_NAME, "Set task PR labels", "The labels were not changed."), LABELS_DESCRIPTION, LABELS_SCHEMA, input -> {
                    List<String> labels = labels(input.get("labels"));
                    return (current, _) -> publications.getObject().setLabels(task, current, labels);
                }, "labels"),
                change(session, task, edit(READY_TOOL_NAME, "Mark task PR ready for review", "It is still a draft."), READY_DESCRIPTION, WORDS_SCHEMA,
                        _ -> (current, words) -> publications.getObject().setDraft(task, current, false, words)),
                change(session, task, edit(DRAFT_TOOL_NAME, "Turn task PR into a draft", "It was not changed."), DRAFT_DESCRIPTION, WORDS_SCHEMA,
                        _ -> (current, words) -> publications.getObject().setDraft(task, current, true, words)),
                change(session, task, edit(REVIEWERS_TOOL_NAME, "Request reviews on task PR", "No review was requested."), REVIEWERS_DESCRIPTION, REVIEWERS_SCHEMA, input -> {
                    List<String> reviewers = reviewers(input.get("reviewers"));
                    return (current, words) -> publications.getObject().requestReviewers(task, current, reviewers, words);
                }, "reviewers"),
                change(session, task, edit(COMMENT_TOOL_NAME, "Comment on task PR", "Nothing was posted."), COMMENT_DESCRIPTION, COMMENT_SCHEMA, input -> {
                    String body = text(input, "body", MAXIMUM_BODY_CHARACTERS);
                    return (current, words) -> publications.getObject().comment(task, current, body, words);
                }, "body")), PUBLICATION_INSTRUCTION + "\n\n" + EDIT_INSTRUCTION));
    }

    /** The task's running turn, when the user started it and has not stopped it. */
    private Optional<TurnId> turn(TaskId task)
    {
        return publications.getObject().offered(task)
                .flatMap(_ -> turns.findActive(task))
                .filter(turn -> turn.developmentOrigin().isEmpty() && turn.cancellationRequestedAt().isEmpty())
                .map(AgentTurn::id);
    }

    /** The turn that runs when the tool is called, which may be a later one than the turn it was offered to. */
    private TurnId current(TaskId task, String unavailable)
    {
        return turn(task).orElseThrow(() -> new IllegalStateException(unavailable));
    }

    /** A retained session can ask for a fresh review. A push without that review stays bound to its original turn. */
    private Tool push(Session session, TaskId task, TurnId turn)
    {
        UserWrite write = new UserWrite(PUSH_TOOL_NAME, "Push task branch", "Nothing was pushed.", "preview", SHORT_PREVIEW);
        return onWords(write, PUSH_DESCRIPTION, "Push stopped", words -> {
            TurnId requesting = PublicationReview.required() ? current(task, "Pushing is no longer available") : turn;
            return PublicationReview.run(session, write, publications.getObject().push(task, requesting, words));
        });
    }

    /** Closes only for the turn it was offered to. */
    private Tool close(Session session, TaskId task, TurnId turn)
    {
        UserWrite write = new UserWrite(CLOSE_TOOL_NAME, "Close task pull request", "Nothing was closed.", "preview", SHORT_PREVIEW);
        return onWords(write, CLOSE_DESCRIPTION, "Close stopped", words -> write.run(publications.getObject().close(task, turn, words), session.approvals()));
    }

    private static Tool onWords(UserWrite write, String description, String stopped, Function<Optional<String>, String> execute)
    {
        String refusal = write.tool() + " takes only the user's words, at most " + MAXIMUM_WORDS_CHARACTERS + " characters";
        return Tool.withSchema(write.tool(), description, WORDS_SCHEMA, arguments -> {
            Optional<String> words = words(require(arguments, refusal), refusal);
            return naming(stopped, () -> execute.apply(words));
        });
    }

    private Tool threads(Session session, TaskId task)
    {
        UserWrite write = new UserWrite(THREADS_TOOL_NAME, "Reply on task pull request", "Nothing was posted.", "reply preview", LONG_PREVIEW);
        return Tool.withSchema(THREADS_TOOL_NAME, THREADS_DESCRIPTION, THREADS_SCHEMA, arguments -> {
            JsonNode input = require(arguments, THREADS_ARGUMENTS);
            boolean writes = input.has("threads");
            Optional<String> words = writes ? words(input, THREADS_ARGUMENTS, "threads") : words(input, THREADS_ARGUMENTS);
            List<ThreadAnswer> answers = writes ? threadAnswers(input.get("threads")) : ImmutableList.of();
            return naming("Review threads stopped", () -> {
                TurnId turn = current(task, "Review threads are no longer available");
                return writes ? PublicationReview.run(session, write, publications.getObject().answerThreads(task, turn, answers, words))
                        : publications.getObject().threads(task, turn);
            });
        });
    }

    private Tool issue(Session session, TaskId task)
    {
        UserWrite write = new UserWrite(ISSUE_TOOL_NAME, "Create issue", "No issue was created.", "issue preview", LONG_PREVIEW);
        return Tool.withSchema(ISSUE_TOOL_NAME, ISSUE_DESCRIPTION, ISSUE_SCHEMA, arguments -> {
            JsonNode input = require(arguments, ISSUE_ARGUMENTS);
            Optional<String> words = input.has("workItemId") ? words(input, ISSUE_ARGUMENTS, "workItemId")
                    : input.has("repository") ? words(input, ISSUE_ARGUMENTS, "title", "body", "repository")
                    : words(input, ISSUE_ARGUMENTS, "title", "body");
            IssueRequest request = new IssueRequest(optionalText(input, "workItemId"), optionalText(input, "repository"), optionalText(input, "title"),
                    optionalText(input, "body"));
            return naming("Creating the issue stopped", () -> PublicationReview.run(session, write,
                    publications.getObject().createIssue(task, current(task, "Creating issues is no longer available"), request, words)));
        });
    }

    private Tool pullRequest(Session session, TaskId task)
    {
        UserWrite write = new UserWrite(PULL_REQUEST_TOOL_NAME, "Create task pull request", "No pull request was created.", "pull request preview", LONG_PREVIEW);
        return Tool.withSchema(PULL_REQUEST_TOOL_NAME, PULL_REQUEST_DESCRIPTION, PULL_REQUEST_SCHEMA, arguments -> {
            JsonNode input = require(arguments, PULL_REQUEST_ARGUMENTS);
            Optional<String> words = words(input, PULL_REQUEST_ARGUMENTS, "title", "body");
            checkArgument(input.get("title").isTextual() && input.get("body").isTextual(), PULL_REQUEST_ARGUMENTS);
            PullRequestRequest request = new PullRequestRequest(input.get("title").textValue(), input.get("body").textValue());
            return naming("Creating the pull request stopped", () -> PublicationReview.run(session, write,
                    publications.getObject().createPullRequest(task, current(task, "Creating pull requests is no longer available"), request, words)));
        });
    }

    private Tool description(Session session, TaskId task)
    {
        UserWrite write = new UserWrite(DESCRIPTION_TOOL_NAME, "Update task PR description", "The description was not changed.", "description preview", LONG_PREVIEW);
        return Tool.withSchema(DESCRIPTION_TOOL_NAME, DESCRIPTION_DESCRIPTION, DESCRIPTION_SCHEMA, arguments -> {
            JsonNode input = require(arguments, DESCRIPTION_ARGUMENTS);
            words(input, DESCRIPTION_ARGUMENTS, "expectedBody", "body");
            checkArgument(input.path("expectedBody").isTextual() && input.path("body").isTextual(), DESCRIPTION_ARGUMENTS);
            DescriptionEdit edit = new DescriptionEdit(input.get("expectedBody").textValue(), input.get("body").textValue());
            return naming("PR description update stopped", () -> PublicationReview.run(session, write,
                    publications.getObject().updateDescription(task, current(task, "PR description editing is no longer available"), edit)));
        });
    }

    private static UserWrite edit(String tool, String card, String unchanged)
    {
        return new UserWrite(tool, card, unchanged, "preview", LONG_PREVIEW);
    }

    /** A small change to the pull request, whose arguments are checked before the task's turn is found. */
    private Tool change(Session session, TaskId task, UserWrite write, String description, String schema,
            Function<JsonNode, BiFunction<TurnId, Optional<String>, PreparedWrite>> request, String... fields)
    {
        String refusal = write.tool() + " takes " + (fields.length == 0 ? "" : String.join(", ", fields) + " and ") + "optionally the user's words, at most "
                + MAXIMUM_WORDS_CHARACTERS + " characters";
        return Tool.withSchema(write.tool(), description, schema, arguments -> {
            JsonNode input = require(arguments, refusal);
            Optional<String> words = words(input, refusal, fields);
            BiFunction<TurnId, Optional<String>, PreparedWrite> prepare = request.apply(input);
            return naming(write.card() + " stopped", () -> PublicationReview.run(session, write,
                    prepare.apply(current(task, "Pull request edits are no longer available"), words)));
        });
    }

    private static List<ThreadAnswer> threadAnswers(JsonNode threads)
    {
        checkArgument(threads.isArray() && !threads.isEmpty() && threads.size() <= TaskPublicationService.MAXIMUM_THREADS, THREADS_ARGUMENTS);
        ImmutableList.Builder<ThreadAnswer> answers = ImmutableList.builder();
        for (JsonNode thread : threads) {
            checkArgument(thread.isObject() && Streams.stream(thread.fieldNames()).allMatch(THREAD_FIELDS::contains), THREADS_ARGUMENTS);
            checkArgument(thread.path("commentId").isIntegralNumber() && thread.path("commentId").canConvertToLong(), "commentId must be an integer");
            checkArgument(!thread.has("body") || thread.get("body").isTextual(), "body must be a string");
            checkArgument(!thread.has("resolve") || thread.get("resolve").isBoolean(), "resolve must be a boolean");
            answers.add(new ThreadAnswer(thread.get("commentId").longValue(), Optional.ofNullable(thread.get("body")).map(JsonNode::textValue),
                    thread.path("resolve").asBoolean(false)));
        }
        return answers.build();
    }

    private static List<String> labels(JsonNode labels)
    {
        checkArgument(labels != null && labels.isArray() && labels.size() <= MAXIMUM_LABELS, "labels must list at most %s label names",
                MAXIMUM_LABELS);
        ImmutableList.Builder<String> names = ImmutableList.builder();
        for (JsonNode label : labels) {
            checkArgument(label.isTextual() && !label.asText().isBlank() && label.asText().length() <= 100, "Each label must be a name of at most 100 characters");
            names.add(label.asText().strip());
        }
        return names.build();
    }

    private static List<String> reviewers(JsonNode reviewers)
    {
        checkArgument(reviewers.isArray() && !reviewers.isEmpty() && reviewers.size() <= MAXIMUM_REVIEWERS,
                "reviewers must list 1 to %s logins or org/team names", MAXIMUM_REVIEWERS);
        ImmutableList.Builder<String> logins = ImmutableList.builder();
        for (JsonNode reviewer : reviewers) {
            checkArgument(reviewer.isTextual() && !reviewer.asText().isBlank() && reviewer.asText().length() <= 100, "Each reviewer must be a login or org/team name");
            logins.add(reviewer.asText().strip());
        }
        return logins.build();
    }
}
