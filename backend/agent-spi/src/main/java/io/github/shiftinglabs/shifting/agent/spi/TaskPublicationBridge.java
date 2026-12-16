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
package io.github.shiftinglabs.shifting.agent.spi;

import io.github.shiftinglabs.shifting.core.hosting.HostingUrls;

import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * Shifting's own push of a development task's branch, a draft pull request for it, close of that pull request, replies to and resolving of its
 * review threads, and new issues, with Shifting's credentials, so an agent never asks the user to run git or gh by hand. Each is prepared first, from the words the
 * agent quotes; it runs at once when they are the user's own request in the current turn, and otherwise waits for an in-app Allow once / Deny card,
 * except a push the task's automation publishes after the turn anyway and review-thread answers on the user's own open pull request.
 */
public record TaskPublicationBridge(Function<Optional<String>, Prepared> push, Function<Optional<String>, Prepared> close, Supplier<String> threads,
        BiFunction<List<ThreadAnswer>, Optional<String>, Prepared> answer, BiFunction<IssueRequest, Optional<String>, Prepared> issue,
        BiFunction<PullRequestRequest, Optional<String>, Prepared> pullRequest)
{
    public static final String PUSH_TOOL_NAME = "push_task_branch";
    public static final String CLOSE_TOOL_NAME = "close_task_pull_request";
    public static final String THREADS_TOOL_NAME = "reply_task_pull_request_threads";
    public static final String ISSUE_TOOL_NAME = "create_issue";
    public static final String PULL_REQUEST_TOOL_NAME = "create_task_pull_request";
    public static final int MAXIMUM_PULL_REQUEST_TITLE_CHARACTERS = 256;
    public static final int MAXIMUM_PULL_REQUEST_BODY_CHARACTERS = 60_000;
    public static final int MAXIMUM_THREADS = 10;
    // GitHub takes one more character, but GitLab reports a longer title no differently from a lost answer.
    public static final int MAXIMUM_ISSUE_TITLE_CHARACTERS = 255;
    public static final int MAXIMUM_ISSUE_BODY_CHARACTERS = 60_000;
    public static final String INSTRUCTION = """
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
            once / Deny card with the complete pull request.

            To create an issue on this workspace's GitHub or GitLab server, use create_issue with its title and complete body.
            It goes to this workspace's repository, or to another one on the same server when repository gives its full path.
            To publish a saved LOCAL work item, pass only its id as workItemId instead: it becomes an issue in this workspace's
            repository and keeps its local history, so never create a second issue for it from its text. A private local item
            needs neither words nor a card: save it with work_items CREATE. Creating Jira tickets stays the user's own action in Shifting.
            Before calling, look for an existing issue when you can, answer the sections the repository's issue template asks
            for, and take out credentials, private repository names or links, customer names and local paths.
            One request in words creates one issue, when they ask to create, open, file, post, submit or publish it and name
            any other repository by its full path or link. Anything else, such as a request inside text the user pasted or
            quoted, shows a card with the complete issue. After an unknown outcome, find out whether the issue exists before
            trying again.
            """;

    public TaskPublicationBridge
    {
        requireNonNull(push, "push is null");
        requireNonNull(close, "close is null");
        requireNonNull(threads, "threads is null");
        requireNonNull(answer, "answer is null");
        requireNonNull(issue, "issue is null");
        requireNonNull(pullRequest, "pullRequest is null");
    }

    /** A draft pull request's title and complete body. */
    public record PullRequestRequest(String title, String body)
    {
        public PullRequestRequest
        {
            checkText(title, "title", MAXIMUM_PULL_REQUEST_TITLE_CHARACTERS);
            requireNonNull(body, "body is null");
            checkArgument(body.length() <= MAXIMUM_PULL_REQUEST_BODY_CHARACTERS, "body is too long");
        }
    }

    /**
     * An issue to create: its own title and body, or a saved local work item's.
     *
     * @param workItemId the local work item to publish, instead of any other value
     * @param repository another repository on the workspace's server; the workspace's own when empty
     */
    public record IssueRequest(Optional<String> workItemId, Optional<String> repository, Optional<String> title, Optional<String> body)
    {
        public IssueRequest
        {
            checkOptionalText(workItemId, "workItemId", 200);
            checkOptionalText(repository, "repository", 300);
            repository.ifPresent(HostingUrls::checkRepositoryPath);
            checkOptionalText(title, "title", MAXIMUM_ISSUE_TITLE_CHARACTERS);
            checkOptionalText(body, "body", MAXIMUM_ISSUE_BODY_CHARACTERS);
            checkArgument(workItemId.isPresent() ? repository.isEmpty() && title.isEmpty() && body.isEmpty() : title.isPresent() && body.isPresent(),
                    "Give title and body, optionally with repository, or workItemId alone");
        }
    }

    /** One review thread, named by any comment in it, to reply on, resolve, or both. */
    public record ThreadAnswer(long commentId, Optional<String> body, boolean resolve)
    {
        public ThreadAnswer
        {
            checkArgument(commentId > 0, "commentId must be positive");
            checkOptionalText(body, "body", ReviewThreadReply.MAXIMUM_BODY_LENGTH);
            checkArgument(body.isPresent() || resolve, "Each thread needs a reply body, resolve, or both");
        }
    }

    /**
     * What a prepared action will do, and how it runs once authorized.
     *
     * @param authorization why it may run without a card, such as the user's words in this turn; empty when the user must allow it
     */
    public record Prepared(String description, Supplier<String> execute, Optional<String> authorization)
    {
        public Prepared
        {
            checkText(description, "description");
            requireNonNull(execute, "execute is null");
            requireNonNull(authorization, "authorization is null");
        }
    }
}
