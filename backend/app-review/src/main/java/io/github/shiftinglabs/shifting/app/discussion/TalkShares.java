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
package io.github.shiftinglabs.shifting.app.discussion;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Lists;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.utils.ContextText;
import io.github.shiftinglabs.shifting.core.discussion.DiscussionMessage;
import io.github.shiftinglabs.shifting.core.discussion.TalkAgent;
import io.github.shiftinglabs.shifting.core.discussion.TalkExchange;
import io.github.shiftinglabs.shifting.core.discussion.TalkShare;
import io.github.shiftinglabs.shifting.core.discussion.TalkShareStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/**
 * Gives the reviewer and the development agent what the user said to the other one in the same talk. Only whole questions with their
 * finished answers are shared, and a copy of them is saved before the question they go with is sent.
 *
 * <p>What an agent was given is worked out from its saved copies, so there is no second record to disagree with them. A copy whose
 * question was not accepted was not given.
 */
@Component
public class TalkShares
{
    /** One page of the tools that read a copy. */
    static final int LIMIT = ContextText.PAGE_CHARACTERS;
    private static final String CHANGED = "The messages to share changed. Check them, then send again";

    private final TalkShareStore store;
    private final LaneAgents agents;
    private final ModelSettingsService models;
    private final Clock clock;

    public TalkShares(TalkShareStore store, LaneAgents agents, ModelSettingsService models, Clock clock)
    {
        this.models = requireNonNull(models, "models is null");
        this.store = requireNonNull(store, "store is null");
        this.agents = requireNonNull(agents, "agents is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * What an agent was not given of the other one's side.
     *
     * @param taskId the agent's task, unless it has none yet and so was given nothing
     * @param accepted whether a saved copy's question reached the agent
     */
    public TalkSide unseen(TalkSide side, Optional<String> taskId, Predicate<TalkShare> accepted)
    {
        Set<String> given = taskId.map(store::listByTask).orElse(ImmutableList.of()).stream()
                .filter(copy -> copy.talk().equals(side.talk()) && accepted.test(copy))
                .flatMap(copy -> copy.messages().stream())
                .map(DiscussionMessage::id)
                .collect(toImmutableSet());
        return new TalkSide(side.talk(), side.from(), side.lanes(), side.exchanges().stream()
                .filter(exchange -> exchange.messages().map(DiscussionMessage::id).noneMatch(given::contains))
                .collect(toImmutableList()));
    }

    /**
     * What the next question would share.
     *
     * @param receiver the task the question would go to, unless it would be the workspace's next one
     */
    public TalkOffer offer(TalkSide unseen, Optional<AgentTask> receiver, String workspaceId)
    {
        String lane = receiver.map(task -> task.laneId().value()).orElseGet(() -> models.agentModel(
                unseen.from() == TalkAgent.DEVELOPER ? AgentModelType.REVIEW : AgentModelType.DEVELOPMENT, Optional.of(workspaceId)).configId());
        List<TalkExchange> fitting = new ArrayList<>();
        for (TalkExchange exchange : Lists.reverse(unseen.exchanges())) {
            fitting.addFirst(exchange);
            if (!fits(unseen.from(), fitting)) {
                fitting.removeFirst();
                break;
            }
        }
        return new TalkOffer(unseen.from().other(), fitting.stream().flatMap(TalkExchange::messages).collect(toImmutableList()), unseen.exchanges().size() * 2,
                unseen.exchanges().isEmpty() || unseen.lanes().equals(ImmutableSet.of(lane)) ? Optional.empty() : label(lane));
    }

    private Optional<String> label(String lane)
    {
        try {
            return Optional.of(agents.label(new AgentLaneId(lane)));
        }
        catch (AgentUnavailableException removed) {
            return Optional.empty();
        }
    }

    /**
     * Refuses before anything is made for the question. A question that already has its copy passes: it is being sent again.
     *
     * @param messageIds the messages the user saw and shares
     * @throws AgentConflictException when one is not for this agent to be given now, half of an exchange is named, or they do not fit
     */
    public void check(String id, TalkSide unseen, List<String> messageIds)
    {
        if (store.find(id).isEmpty()) {
            choose(unseen, messageIds);
        }
    }

    private static List<TalkExchange> choose(TalkSide unseen, List<String> messageIds)
    {
        Set<String> wanted = ImmutableSet.copyOf(messageIds);
        List<TalkExchange> chosen = unseen.exchanges().stream()
                .filter(exchange -> exchange.messages().map(DiscussionMessage::id).anyMatch(wanted::contains))
                .collect(toImmutableList());
        Set<String> whole = chosen.stream().flatMap(TalkExchange::messages).map(DiscussionMessage::id).collect(toImmutableSet());
        if (chosen.isEmpty() || !whole.equals(wanted) || !fits(unseen.from(), chosen)) {
            throw new AgentConflictException(CHANGED);
        }
        return chosen;
    }

    /**
     * Saves what a question shares, before it is sent. A question sent again keeps the copy it has.
     *
     * @param id the question's own identity
     * @throws AgentConflictException as {@link #check} does
     * @throws io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException when the agent's account may not be used for its repository
     */
    public TalkShare save(String id, AgentTask receiver, TalkSide unseen, List<String> messageIds)
    {
        agents.checkWorkspaceAccess(receiver.laneId(), receiver.workspaceId());
        TalkShare saved = store.find(id).orElseGet(() -> store.insertOrGet(
                new TalkShare(id, unseen.talk(), receiver.id().toString(), unseen.from(), choose(unseen, messageIds), clock.instant())));
        if (!saved.taskId().equals(receiver.id().toString())) {
            throw new AgentConflictException("This question was already sent to another agent");
        }
        return saved;
    }

    /** A copy of one task's own agent; no other agent can read it. */
    public Optional<TalkShare> find(String taskId, String id)
    {
        return store.find(id).filter(copy -> copy.taskId().equals(taskId));
    }

    /** Every copy saved for a task's agent, oldest first, also those whose question was not accepted. */
    public List<TalkShare> saved(String taskId)
    {
        return store.listByTask(taskId);
    }

    /**
     * A copy as its own agent reads it.
     *
     * @throws IllegalArgumentException when the agent of {@code taskId} has no such copy
     */
    public static ArrayNode read(TalkShareStore store, String taskId, String id)
    {
        return nodes(store.find(id).filter(copy -> copy.taskId().equals(taskId)).map(ImmutableList::of)
                .orElseThrow(() -> new IllegalArgumentException("No shared talk with this id is available here")));
    }

    /** The copies as an agent reads them. */
    static ArrayNode nodes(List<TalkShare> copies)
    {
        ArrayNode nodes = JsonNodeFactory.instance.arrayNode();
        copies.forEach(copy -> nodes.add(node(copy.from(), copy.exchanges())));
        return nodes;
    }

    private static boolean fits(TalkAgent from, List<TalkExchange> exchanges)
    {
        return JsonNodeFactory.instance.arrayNode().add(node(from, exchanges)).toString().length() <= LIMIT;
    }

    private static ObjectNode node(TalkAgent from, List<TalkExchange> exchanges)
    {
        String agent = from.words();
        ObjectNode node = JsonNodeFactory.instance.objectNode().put("talkWith", agent).put("checked", false);
        ArrayNode messages = node.putArray("messages");
        exchanges.stream().flatMap(TalkExchange::messages).forEach(message -> messages.addObject()
                .put("from", message.author() == DiscussionMessage.Author.USER ? "user" : agent)
                .put("at", message.createdAt().toString())
                .put("text", message.body()));
        return node;
    }
}
