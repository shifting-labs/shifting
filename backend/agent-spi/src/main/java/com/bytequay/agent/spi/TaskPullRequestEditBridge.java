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
package com.bytequay.agent.spi;

import java.util.Optional;
import java.util.function.Function;

import static com.bytequay.core.domain.Checks.checkOptionalText;
import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** Prepares an authorized description update for the current task's linked pull request. */
public record TaskPullRequestEditBridge(Function<Edit, TaskPublicationBridge.Prepared> prepare)
{
    public static final String TOOL_NAME = "update_task_pull_request_description";
    public static final int MAXIMUM_BODY_CHARACTERS = 60_000;
    public static final String INSTRUCTION = """
            Use update_task_pull_request_description to edit this task's existing linked PR description after publication.
            Read the full current body first with lookup_pull_requests READ, then send it unchanged as expectedBody and
            supply the complete replacement as body. Preserve unrelated content and make only the requested change.
            ByteQuay refuses an update if the remote description changed. For a public destination, inspect the proposed
            text for private repository details before calling. Do not include credentials or local execution details.
            Pass the user's exact words from this turn in words when they asked for the edit; otherwise ByteQuay shows
            an in-app Allow once / Deny preview and waits. A denial or expired approval changes nothing; do not retry
            without a new user request. Report the verified result. Only the root agent may call this tool.
            """;

    public TaskPullRequestEditBridge
    {
        requireNonNull(prepare, "prepare is null");
    }

    public record Edit(String expectedBody, String body, Optional<String> words)
    {
        public Edit
        {
            requireNonNull(expectedBody, "expectedBody is null");
            requireNonNull(body, "body is null");
            checkArgument(expectedBody.length() <= MAXIMUM_BODY_CHARACTERS, "expectedBody exceeds 60000 characters");
            checkArgument(body.length() <= MAXIMUM_BODY_CHARACTERS, "body exceeds 60000 characters");
            checkOptionalText(words, "words", 2000);
        }
    }
}
