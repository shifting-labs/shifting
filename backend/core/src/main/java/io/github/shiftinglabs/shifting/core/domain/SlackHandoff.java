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
package io.github.shiftinglabs.shifting.core.domain;

import com.google.common.collect.ImmutableList;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * A Slack card's question handed to an agent: the one task the Assistant started for it from the user's words. What the task is doing is
 * read from the task; this keeps only what the task does not know.
 *
 * @param card the Slack card's key
 * @param branch the branch the brief told the agent to check out, when the message named one
 * @param questions the questions as the Assistant listed them; the answer follows them one a line
 * @param plan the Assistant's one line on what the agent does
 * @param letThemKnow a short reply the user may post while the agent works
 * @param ticket the Jira ticket the user created from the answer
 */
public record SlackHandoff(String card, String taskId, Optional<String> branch, List<String> questions, String plan, Optional<String> letThemKnow, Instant at,
        Optional<Ticket> ticket)
{
    public static final int QUESTIONS = 10;

    public SlackHandoff
    {
        checkText(card, "card", 512);
        checkText(taskId, "taskId", 64);
        checkOptionalText(branch, "branch", 255);
        questions = ImmutableList.copyOf(questions);
        checkArgument(!questions.isEmpty() && questions.size() <= QUESTIONS, "a hand-off asks 1 to %s questions", QUESTIONS);
        // Stored one a line.
        questions.forEach(question -> checkArgument(!checkText(question, "question", 500).contains("\n"), "a question is one line"));
        checkText(plan, "plan", 500);
        checkOptionalText(letThemKnow, "letThemKnow", 1000);
        requireNonNull(at, "at is null");
        requireNonNull(ticket, "ticket is null");
    }

    public SlackHandoff withTicket(Ticket created)
    {
        return new SlackHandoff(card, taskId, branch, questions, plan, letThemKnow, at, Optional.of(created));
    }

    public record Ticket(String connectionId, String cloudId, String issueId, String key, String title)
    {
        public Ticket
        {
            checkText(connectionId, "connectionId", 128);
            checkText(cloudId, "cloudId", 128);
            checkText(issueId, "issueId", 64);
            checkText(key, "key", 64);
            checkText(title, "title", 500);
        }
    }
}
