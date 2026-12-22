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

import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.app.agent.runtime.ReviewFixTurns;
import io.github.shiftinglabs.shifting.core.domain.UserWords;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static java.util.Objects.requireNonNull;

/**
 * Whether words an agent quotes are the user's own request in a development task's current turn, so the action they ask for needs no
 * card: they name the action, are part of a message the user sent in that turn, and are not something it says not to do. A turn
 * Shifting started itself, or one whose message wraps an issue's, a ticket's or a pull request's own text, never authorizes.
 */
@Component
public class TaskTurnWords
{
    private final AgentTurnStore turns;
    private final TaskLogStore logs;
    private final IssueDevelopmentStore issueTasks;
    private final JiraIssueTaskStore jiraTasks;
    private final PullRequestTaskStore pullRequestTasks;

    public TaskTurnWords(AgentTurnStore turns, TaskLogStore logs, IssueDevelopmentStore issueTasks, JiraIssueTaskStore jiraTasks, PullRequestTaskStore pullRequestTasks)
    {
        this.turns = requireNonNull(turns, "turns is null");
        this.logs = requireNonNull(logs, "logs is null");
        this.issueTasks = requireNonNull(issueTasks, "issueTasks is null");
        this.jiraTasks = requireNonNull(jiraTasks, "jiraTasks is null");
        this.pullRequestTasks = requireNonNull(pullRequestTasks, "pullRequestTasks is null");
    }

    /**
     * The words, when they are the user's own request for the action in the task's active turn; empty when the user must allow it instead.
     *
     * @param action what the words must name as a whole word, such as "push" or a branch name
     */
    public Optional<String> authorize(TaskId taskId, TurnId turnId, Optional<String> words, String action)
    {
        return authorize(taskId, turnId, words, action, _ -> true);
    }

    /** Also checks the complete user message, when a quoted fragment could hide a question or an unrelated action. */
    public Optional<String> authorize(TaskId taskId, TurnId turnId, Optional<String> words, String action, Predicate<String> request)
    {
        if (words.filter(said -> UserWords.names(said, action)).isEmpty()) {
            return Optional.empty();
        }
        if (turns.findActive(taskId).filter(active -> active.id().equals(turnId) && attended(active)).isEmpty() || wrapsItem(taskId, turnId)) {
            return Optional.empty();
        }
        return words.filter(said -> messages(taskId, turnId).anyMatch(message -> request.test(message) && UserWords.unsaid(message, said).isEmpty()));
    }

    /** Whether the user started this turn, not Shifting for them, and has not stopped it. */
    static boolean attended(AgentTurn turn)
    {
        return turn.developmentOrigin().isEmpty() && turn.cancellationRequestedAt().isEmpty() && !ReviewFixTurns.isFixTurn(turn)
                && !turn.idempotencyKey().startsWith(AgentTurn.ASSISTANT_CONTINUATION_PREFIX);
    }

    /** Whether the text is part of a message the user sent in that turn, as a reply they dictated is. */
    public boolean typed(TaskId taskId, TurnId turnId, String text)
    {
        return messages(taskId, turnId).anyMatch(message -> UserWords.inMessage(message, text));
    }

    private Stream<String> messages(TaskId taskId, TurnId turnId)
    {
        return logs.readMarked(taskId, EnumSet.of(LogMark.USER)).stream()
                .filter(event -> event.turnId().filter(turnId::equals).isPresent() && event.source().equals(AgentEventSource.root()))
                .flatMap(event -> event.payload() instanceof AgentEventPayload.UserMessage message ? Stream.of(message.words()) : Stream.empty());
    }

    // The first message of a task started from an issue, a ticket or a pull request carries their titles and bodies beside any words of the user's.
    private boolean wrapsItem(TaskId taskId, TurnId turnId)
    {
        String id = taskId.toString();
        boolean first = turns.list(taskId).stream().findFirst().filter(earliest -> earliest.id().equals(turnId)).isPresent();
        return first && (issueTasks.findByTaskId(id).isPresent() || jiraTasks.findByTaskId(id).isPresent() || pullRequestTasks.findByTaskId(id).isPresent());
    }
}
