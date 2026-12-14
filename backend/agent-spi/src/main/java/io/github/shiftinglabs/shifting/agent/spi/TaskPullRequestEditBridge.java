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

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** Prepares authorized edits of the current task's linked pull request: its description, title, labels, draft state, reviewers, and comments. */
public record TaskPullRequestEditBridge(
        Function<Edit, TaskPublicationBridge.Prepared> prepare,
        BiFunction<String, Optional<String>, TaskPublicationBridge.Prepared> retitle,
        BiFunction<List<String>, Optional<String>, TaskPublicationBridge.Prepared> labels,
        BiFunction<Boolean, Optional<String>, TaskPublicationBridge.Prepared> draft,
        BiFunction<List<String>, Optional<String>, TaskPublicationBridge.Prepared> reviewers,
        BiFunction<String, Optional<String>, TaskPublicationBridge.Prepared> comment)
{
    public static final String TOOL_NAME = "update_task_pull_request_description";
    public static final String TITLE_TOOL_NAME = "update_task_pull_request_title";
    public static final String LABELS_TOOL_NAME = "set_task_pull_request_labels";
    public static final String READY_TOOL_NAME = "mark_task_pull_request_ready";
    public static final String DRAFT_TOOL_NAME = "mark_task_pull_request_draft";
    public static final String REVIEWERS_TOOL_NAME = "request_task_pull_request_reviewers";
    public static final String COMMENT_TOOL_NAME = "comment_task_pull_request";
    public static final int MAXIMUM_BODY_CHARACTERS = 60_000;
    public static final int MAXIMUM_TITLE_CHARACTERS = 256;
    public static final int MAXIMUM_REVIEWERS = 10;
    public static final int MAXIMUM_LABELS = 20;
    public static final String INSTRUCTION = """
            Use update_task_pull_request_description to edit this task's existing linked PR description after publication.
            Read the full current body first with lookup_pull_requests READ, then send it unchanged as expectedBody and
            supply the complete replacement as body. Preserve unrelated content and make only the requested change.
            Shifting refuses an update if the remote description changed. For a public destination, inspect the proposed
            text for private repository details before calling. Do not include credentials or local execution details.
            Report the verified result. Only the root agent may call this tool.

            For the same pull request, update_task_pull_request_title renames it; set_task_pull_request_labels sets its complete
            label list (read the current labels first and keep the ones that should stay); mark_task_pull_request_ready takes it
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

    public TaskPullRequestEditBridge
    {
        requireNonNull(prepare, "prepare is null");
        requireNonNull(retitle, "retitle is null");
        requireNonNull(labels, "labels is null");
        requireNonNull(draft, "draft is null");
        requireNonNull(reviewers, "reviewers is null");
        requireNonNull(comment, "comment is null");
    }

    public record Edit(String expectedBody, String body)
    {
        public Edit
        {
            requireNonNull(expectedBody, "expectedBody is null");
            requireNonNull(body, "body is null");
            checkArgument(expectedBody.length() <= MAXIMUM_BODY_CHARACTERS, "expectedBody exceeds 60000 characters");
            checkArgument(body.length() <= MAXIMUM_BODY_CHARACTERS, "body exceeds 60000 characters");
        }
    }
}
