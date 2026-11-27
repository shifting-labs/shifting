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
 * ByteQuay's own push of a development task's branch, close of its pull request, and replies to and resolving of that pull request's review
 * threads, with ByteQuay's credentials, so an agent never asks the user to run git or gh by hand. Each is prepared first, from the words the
 * agent quotes; it runs at once when they are the user's own request in the current turn, and otherwise waits for an in-app Allow once / Deny card,
 * except a push the task's automation publishes after the turn anyway.
 */
public record TaskPublicationBridge(Function<Optional<String>, Prepared> push, Function<Optional<String>, Prepared> close, Supplier<String> threads,
        BiFunction<List<ThreadAnswer>, Optional<String>, Prepared> answer)
{
    public static final String PUSH_TOOL_NAME = "push_task_branch";
    public static final String CLOSE_TOOL_NAME = "close_task_pull_request";
    public static final String THREADS_TOOL_NAME = "reply_task_pull_request_threads";
    public static final int MAXIMUM_THREADS = 10;
    public static final String INSTRUCTION = """
            To push this task's committed work, use push_task_branch; to close this task's own pull request, use
            close_task_pull_request; to reply to or resolve review threads on that pull request, use
            reply_task_pull_request_threads, first without threads to list the open ones with their commentId.
            Do not run git push, gh or glab for them, and never ask the user to run a command by hand.
            When the user's message in this turn asks for it, pass their exact words, including the word push, close, reply
            or resolve, in words, and ByteQuay acts at once. Otherwise, when this task's automation publishes pull requests,
            push_task_branch leaves the push to ByteQuay's publication after the turn, with no card; anything else shows an
            in-app Allow once / Deny card and waits for the answer. ByteQuay pushes the task
            branch's committed head with its own credentials, replacing only commits this task once had, and closes only
            this task's own open pull request. Report the result faithfully. A refusal, denial or expired approval does
            nothing; do not retry without a new user request. If you end the turn asking whether ByteQuay should push or
            close, name push_task_branch or close_task_pull_request in that question; the user can then answer it with one
            click. Only the root agent may call these tools.
            """;

    public TaskPublicationBridge
    {
        requireNonNull(push, "push is null");
        requireNonNull(close, "close is null");
        requireNonNull(threads, "threads is null");
        requireNonNull(answer, "answer is null");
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
