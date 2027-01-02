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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentQuestion;
import io.github.shiftinglabs.shifting.app.agent.runtime.ReviewFixTurns;
import io.github.shiftinglabs.shifting.app.slack.SlackAddress;
import io.github.shiftinglabs.shifting.core.domain.UserWords;
import io.github.shiftinglabs.shifting.core.store.AssistantFollowStore;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Comparator.naturalOrder;
import static java.util.Objects.requireNonNull;

/**
 * Whether words an agent quotes are the user's own request in a development task's current turn, so the action they ask for needs no
 * card: they name the action, are part of what the user typed in that turn, and are not something it says not to do. A turn Shifting
 * started itself never authorizes, nor does what the user pasted, or what a page, an item or the Assistant put beside the words.
 */
@Component
public class TaskTurnWords
{
    /** The key of the turn that a planned step starts begins with this. */
    public static final String STEP_PREFIX = "step:";
    /** The key of the turn that an action of the Assistant sends begins with this. */
    public static final String ASSISTANT_PREFIX = "assistant:";
    /** The key of a task that starts from the Assistant's draft begins with this. */
    public static final String DRAFT_PREFIX = "assistant-draft:";
    /** The key of a task that answers somebody's question in Slack begins with this. */
    public static final String HANDOFF_PREFIX = "slack-handoff:";
    private static final String RULE_PREFIX = "rule:";
    /** The turns that a rule, another task, a merge and a step start. Some of their messages hold words that the user typed elsewhere. */
    private static final List<String> STARTED_FOR_THE_USER = ImmutableList.of(RULE_PREFIX, "related-work:", "split-resume:", STEP_PREFIX);

    private final AgentTurnStore turns;
    private final QueuedInputStore queue;
    private final TaskLogStore logs;
    private final IssueDevelopmentStore issueTasks;
    private final JiraIssueTaskStore jiraTasks;
    private final PullRequestTaskStore pullRequestTasks;
    private final AssistantFollowStore follows;

    public TaskTurnWords(AgentTurnStore turns, QueuedInputStore queue, TaskLogStore logs, IssueDevelopmentStore issueTasks, JiraIssueTaskStore jiraTasks,
            PullRequestTaskStore pullRequestTasks, AssistantFollowStore follows)
    {
        this.turns = requireNonNull(turns, "turns is null");
        this.queue = requireNonNull(queue, "queue is null");
        this.logs = requireNonNull(logs, "logs is null");
        this.issueTasks = requireNonNull(issueTasks, "issueTasks is null");
        this.jiraTasks = requireNonNull(jiraTasks, "jiraTasks is null");
        this.pullRequestTasks = requireNonNull(pullRequestTasks, "pullRequestTasks is null");
        this.follows = requireNonNull(follows, "follows is null");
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
        if (turns.findActive(taskId).filter(active -> active.id().equals(turnId) && attended(active)).isEmpty()) {
            return Optional.empty();
        }
        return words.filter(said -> messages(taskId, turnId)
                .filter(message -> message.typed().isPresent() || !wrapsItem(taskId, turnId))
                .anyMatch(message -> request.test(message.words()) && UserWords.unsaid(message.words(), said).isEmpty()));
    }

    /** Whether the user started this turn, not Shifting for them, and has not stopped it. */
    public static boolean attended(AgentTurn turn)
    {
        return turn.developmentOrigin().isEmpty() && turn.cancellationRequestedAt().isEmpty() && !ReviewFixTurns.isFixTurn(turn)
                && !turn.idempotencyKey().startsWith(AgentTurn.ASSISTANT_CONTINUATION_PREFIX);
    }

    /**
     * Whether it was the user who started the task's active turn. {@link #attended} is also true for a turn that a rule, another task, a merge or
     * a planned step started, and at those nobody asks for anything.
     */
    public boolean startedByUser(TaskId taskId, TurnId turnId)
    {
        return turns.findActive(taskId).filter(active -> active.id().equals(turnId) && startedByUser(active)).isPresent();
    }

    /** The same of a turn that may have ended. */
    public boolean startedByUser(AgentTurn turn)
    {
        String key = key(turn);
        return attended(turn) && STARTED_FOR_THE_USER.stream().noneMatch(key::startsWith);
    }

    /**
     * Whether the turn began with what somebody else wrote: an issue or a review that a rule answers, or a question in Slack. What that says may lead the
     * agent, so such a turn starts no other work, and nobody but the user answers its cards.
     */
    public boolean beganWithOthersWords(AgentTurn turn)
    {
        String key = key(turn);
        return key.startsWith(RULE_PREFIX) || key.startsWith(HANDOFF_PREFIX);
    }

    /** Whether the user's own words in that turn ask for the deed, as {@link UserWords#asksFor} reads them. */
    public boolean asks(TaskId taskId, TurnId turnId, Pattern deed)
    {
        return typed(taskId, turnId).stream().anyMatch(message -> UserWords.asksFor(message, deed));
    }

    /**
     * When the user wrote the words that an agent passes on in the task's active turn: the first part of them, when they are from several messages, and
     * the last time, when they wrote the same again. For any others it is when they wrote what the turn began with. A message may have waited in the queue
     * before the turn had it.
     */
    public Instant wroteAt(TaskId taskId, TurnId turnId, Optional<String> words)
    {
        AgentTurn turn = turns.findActive(taskId).filter(active -> active.id().equals(turnId)).orElseThrow(() -> new IllegalStateException("This turn has ended"));
        List<QueuedAgentInput> inputs = queue.listQueued(taskId);
        List<AgentEventEnvelope> messages = events(taskId, event -> event.turnId().filter(turnId::equals).isPresent()).collect(toImmutableList());
        Predicate<String> isTheirs = said -> messages.stream().anyMatch(message -> holds(message, said));
        List<String> parts = words.map(SlackAddress::toThreads).map(said -> isTheirs.test(said) ? ImmutableList.of(said) : UserWords.split(said)).orElse(ImmutableList.of());
        return parts.stream().flatMap(said -> last(messages, said).stream())
                .map(message -> inputs.stream().filter(input -> input.messageEventId().equals(Optional.of(message.eventId()))).map(QueuedAgentInput::createdAt).findFirst()
                        .orElseGet(() -> message.equals(messages.getFirst()) ? turn.createdAt() : message.occurredAt()))
                .min(naturalOrder()).orElseGet(() -> queued(turn).map(QueuedAgentInput::createdAt).orElse(turn.createdAt()));
    }

    /** The last message with the words. One that quotes them or says not to do it is only meant when there is no other. */
    private static Optional<AgentEventEnvelope> last(List<AgentEventEnvelope> messages, String words)
    {
        List<AgentEventEnvelope> with = messages.stream().filter(message -> holds(message, words)).collect(toImmutableList()).reversed();
        return with.stream().filter(message -> !UserWords.sentences(typed(message), words).isEmpty()).findFirst().or(() -> with.stream().findFirst());
    }

    private static boolean holds(AgentEventEnvelope message, String words)
    {
        return UserWords.inMessage(typed(message), words);
    }

    /** What the user typed in a message; empty in one from before messages said that. A link to any message of a thread in Slack is the one to the thread. */
    private static String typed(AgentEventEnvelope message)
    {
        return message.payload() instanceof AgentEventPayload.UserMessage sent && sent.typed().isPresent() ? SlackAddress.toThreads(sent.words()) : "";
    }

    /** The key that the turn's message was sent under, which the queue replaces with its own. */
    private String key(AgentTurn turn)
    {
        return queued(turn).map(QueuedAgentInput::idempotencyKey).orElse(turn.idempotencyKey());
    }

    private Optional<QueuedAgentInput> queued(AgentTurn turn)
    {
        return queue.listQueued(turn.taskId()).stream().filter(input -> turn.idempotencyKey().startsWith("queue:" + input.id() + ":")).findFirst();
    }

    /**
     * Whether an action of the Assistant sent the task's active turn, or its draft of a task started it. The words are the user's, but only a part of what
     * they said, which may have stood in a question or in quotation marks. ponytail: also when they changed the draft, whose words only the Assistant has.
     */
    public boolean passedOn(TaskId taskId, TurnId turnId)
    {
        return turns.findActive(taskId).filter(active -> active.id().equals(turnId)).map(this::key)
                .filter(key -> key.startsWith(ASSISTANT_PREFIX) || key.startsWith(DRAFT_PREFIX)).isPresent();
    }

    /**
     * Whether one of these sentences is an answer that the task's agent offered with a question, or a next step that the Assistant suggested. The user's
     * click agrees to what they read there. They saw nothing of what an agent makes of it.
     */
    public boolean offered(TaskId taskId, List<String> sentences)
    {
        return Stream.concat(
                        turns.list(taskId).stream().flatMap(turn -> turn.developmentResult().stream()).flatMap(result -> result.question().stream())
                                .map(DevelopmentQuestion::options),
                        follows.assessments(taskId.toString()).stream().map(assessment -> assessment.report().options()))
                .flatMap(List::stream).flatMap(answer -> UserWords.split(answer).stream()).anyMatch(sentences::contains);
    }

    /**
     * The whole sentences that hold the words, in what the user typed in that turn and does not quote there, as {@link UserWords#sentences} makes them.
     * A link to any message of a thread in Slack stands there as the one to the thread.
     */
    public List<String> sentences(TaskId taskId, TurnId turnId, String words)
    {
        String said = SlackAddress.toThreads(words);
        List<String> messages = typed(taskId, turnId);
        List<String> together = sentences(messages, said);
        if (!together.isEmpty()) {
            return together;
        }
        // They may stand in several messages, or with something else between them.
        List<List<String>> each = UserWords.split(said).stream().map(sentence -> sentences(messages, sentence)).collect(toImmutableList());
        return each.stream().anyMatch(List::isEmpty) ? ImmutableList.of() : each.stream().flatMap(List::stream).distinct().collect(toImmutableList());
    }

    /** Every sentence that the user typed in that turn and does not quote there. */
    public List<String> sentences(TaskId taskId, TurnId turnId)
    {
        return typed(taskId, turnId).stream().flatMap(message -> UserWords.split(UserWords.own(message)).stream()).collect(toImmutableList());
    }

    private static List<String> sentences(List<String> messages, String words)
    {
        return messages.stream().flatMap(message -> UserWords.sentences(message, words).stream()).distinct().collect(toImmutableList());
    }

    /** What the user typed in that turn, message by message. A link to any message of a thread in Slack stands there as the one to the thread. */
    private List<String> typed(TaskId taskId, TurnId turnId)
    {
        return messages(taskId, turnId).filter(message -> message.typed().isPresent()).map(message -> SlackAddress.toThreads(message.words())).collect(toImmutableList());
    }

    /** Whether the user typed the words in that turn at all, in one piece or sentence by sentence, also where they look pasted. */
    public boolean wrote(TaskId taskId, TurnId turnId, String words)
    {
        String said = SlackAddress.toThreads(words);
        List<String> messages = typed(taskId, turnId);
        List<String> sentences = UserWords.split(said);
        return messages.stream().anyMatch(message -> UserWords.inMessage(message, said))
                || !sentences.isEmpty() && sentences.stream().allMatch(sentence -> messages.stream().anyMatch(message -> UserWords.inMessage(message, sentence)));
    }

    /** What the user typed in the task so far, message by message, without what they quote there or may have pasted. */
    public List<String> said(TaskId taskId)
    {
        return said(taskId, Instant.MIN);
    }

    /** The same of what they typed since then. */
    public List<String> said(TaskId taskId, Instant since)
    {
        return messages(taskId, event -> !event.occurredAt().isBefore(since)).filter(message -> message.typed().isPresent())
                .map(message -> UserWords.own(message.words())).collect(toImmutableList());
    }

    /** All that the task's messages hold, message by message, whoever wrote it. */
    public List<String> sent(TaskId taskId)
    {
        return messages(taskId, _ -> true).map(AgentEventPayload.UserMessage::text).collect(toImmutableList());
    }

    /** Whether the text is part of a message the user sent in that turn, as a reply they dictated is. */
    public boolean typed(TaskId taskId, TurnId turnId, String text)
    {
        return messages(taskId, turnId).anyMatch(message -> UserWords.inMessage(message.words(), text));
    }

    private Stream<AgentEventPayload.UserMessage> messages(TaskId taskId, TurnId turnId)
    {
        return messages(taskId, event -> event.turnId().filter(turnId::equals).isPresent());
    }

    private Stream<AgentEventPayload.UserMessage> messages(TaskId taskId, Predicate<AgentEventEnvelope> wanted)
    {
        return events(taskId, wanted).flatMap(event -> event.payload() instanceof AgentEventPayload.UserMessage message ? Stream.of(message) : Stream.empty());
    }

    private Stream<AgentEventEnvelope> events(TaskId taskId, Predicate<AgentEventEnvelope> wanted)
    {
        return logs.readMarked(taskId, EnumSet.of(LogMark.USER)).stream()
                .filter(event -> event.source().equals(AgentEventSource.root()) && event.payload() instanceof AgentEventPayload.UserMessage && wanted.test(event));
    }

    // Before messages said what the user typed, the first one of a task started from an issue, a ticket or a pull request carried their
    // titles and bodies beside any words of the user's, with nothing to tell them apart.
    private boolean wrapsItem(TaskId taskId, TurnId turnId)
    {
        String id = taskId.toString();
        boolean first = turns.list(taskId).stream().findFirst().filter(earliest -> earliest.id().equals(turnId)).isPresent();
        return first && (issueTasks.findByTaskId(id).isPresent() || jiraTasks.findByTaskId(id).isPresent() || pullRequestTasks.findByTaskId(id).isPresent());
    }
}
