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
package io.github.shiftinglabs.shifting.app.web;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.slack.SlackAccount;
import io.github.shiftinglabs.shifting.app.slack.SlackAgents;
import io.github.shiftinglabs.shifting.app.slack.SlackCards;
import io.github.shiftinglabs.shifting.app.slack.SlackChannelRead;
import io.github.shiftinglabs.shifting.app.slack.SlackChannels;
import io.github.shiftinglabs.shifting.app.slack.SlackPeople;
import io.github.shiftinglabs.shifting.app.slack.SlackReplies;
import io.github.shiftinglabs.shifting.app.slack.SlackThread;
import io.github.shiftinglabs.shifting.app.slack.SlackThreads;
import io.github.shiftinglabs.shifting.app.slack.SlackTickets;
import io.github.shiftinglabs.shifting.app.slack.SlackView;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** Settings → Slack and Home's Slack cards. Signing in and checking the sign-in go through the Slack MCP server's own routes. */
@RestController
@RequestMapping("/api/slack")
public class SlackController
{
    private final SlackAccount account;
    private final SlackCards cards;
    private final SlackThreads threads;
    private final SlackReplies replies;
    private final SlackTickets tickets;
    private final JiraService jira;
    private final SlackChannels channels;
    private final SlackPeople people;

    public SlackController(SlackAccount account, SlackCards cards, SlackThreads threads, SlackReplies replies, SlackTickets tickets, JiraService jira, SlackChannels channels,
            SlackPeople people)
    {
        this.account = requireNonNull(account, "account is null");
        this.cards = requireNonNull(cards, "cards is null");
        this.threads = requireNonNull(threads, "threads is null");
        this.replies = requireNonNull(replies, "replies is null");
        this.tickets = requireNonNull(tickets, "tickets is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.channels = requireNonNull(channels, "channels is null");
        this.people = requireNonNull(people, "people is null");
    }

    /** Better words for the user's draft; nothing is posted. */
    @PostMapping("/polish")
    public Polished polish(@RequestBody ReplyRequest request)
    {
        return new Polished(replies.polish(place(request), request.conversationTs(), request.text()));
    }

    /** A catch-up card's messages in a few lines; nothing is posted. */
    @PostMapping("/summary")
    public Polished summary(@RequestBody CardRequest request)
    {
        return new Polished(replies.summary(cards.cards().stream().filter(card -> card.key().equals(request.card())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("This catch-up is not on Home"))));
    }

    /** A reply drafted from the agent's answer to the card's handed-off question; nothing is posted. */
    @PostMapping("/answer-reply")
    public Polished answerReply(@RequestBody CardRequest request)
    {
        return new Polished(replies.fromAnswer(request.card()));
    }

    /** A Jira ticket drafted from the agent's answer; nothing is created. */
    @PostMapping("/ticket-draft")
    public SlackTickets.Draft ticketDraft(@RequestBody CardRequest request)
    {
        return tickets.draft(request.card());
    }

    /** Creates the ticket as the user, on their click, with exactly the words they approved. */
    @PostMapping("/ticket")
    public SlackTickets.Created createTicket(@RequestBody TicketRequest request)
    {
        return tickets.create(request.card(), request.ticket());
    }

    /** The work types a Jira project takes, for the ticket's Type. */
    @GetMapping("/jira-types")
    public List<JiraDtos.Choice> jiraTypes(@RequestParam String connectionId, @RequestParam String cloudId, @RequestParam String project)
    {
        checkArgument(project.matches("[A-Z][A-Z0-9_]{0,31}"), "A project key is capital letters and digits, such as ENG");
        return jira.publicationTypes(connectionId, cloudId, project);
    }

    /** Posts the user's approved words to Slack as them, on their click. */
    @PostMapping("/send")
    public SlackReplies.Sent send(@RequestBody ReplyRequest request)
    {
        return replies.send(place(request), request.text());
    }

    @PostMapping("/draft")
    public void saveDraft(@RequestBody ReplyRequest request)
    {
        replies.saveDraft(place(request), request.text());
    }

    @GetMapping("/cards")
    public List<SlackCards.Card> cards()
    {
        return account.shown() ? cards.cards() : ImmutableList.of();
    }

    /** The cards the user marked done in the last week, to reopen one. */
    @GetMapping("/cards/done")
    public List<SlackCards.Card> doneCards()
    {
        return account.shown() ? cards.done() : ImmutableList.of();
    }

    /** Reads a card's thread through the agent's Slack sign-in; Home asks when the card comes up. */
    /** A thread, read through the Slack workspace named, or else through the one that found its card. */
    @GetMapping("/thread")
    public SlackThread thread(@RequestParam String channel, @RequestParam String ts, @RequestParam Optional<String> server)
    {
        return server.map(id -> threads.read(id, channel, ts)).orElseGet(() -> threads.read(channel, ts));
    }

    /** The channels the user added, by Slack workspace. */
    @GetMapping("/channels")
    public List<WorkspaceChannels> channels()
    {
        return account.view().workspaces().stream()
                .map(workspace -> new WorkspaceChannels(workspace.serverId(), channels.added(workspace.serverId())))
                .collect(toImmutableList());
    }

    /** The pictures of the people Shifting showed Slack messages from, by Slack workspace. */
    @GetMapping("/pictures")
    public List<WorkspacePictures> pictures()
    {
        return account.view().workspaces().stream()
                .map(workspace -> new WorkspacePictures(workspace.serverId(), people.pictures(workspace.serverId())))
                .collect(toImmutableList());
    }

    @PutMapping("/workspaces/{serverId}/channels")
    public List<SlackChannels.Channel> saveChannels(@PathVariable String serverId, @RequestBody ChannelsRequest request)
    {
        return channels.saveAdded(serverId, request.channels());
    }

    /** The channels the user is in, for the picker. */
    @GetMapping("/workspaces/{serverId}/channels/mine")
    public List<SlackChannels.Channel> myChannels(@PathVariable String serverId, @RequestParam(defaultValue = "false") boolean fresh)
    {
        return channels.mine(serverId, fresh);
    }

    @GetMapping("/workspaces/{serverId}/channel")
    public SlackChannelRead channel(@PathVariable String serverId, @RequestParam String channel, @RequestParam Optional<String> cursor,
            @RequestParam(defaultValue = "false") boolean fresh)
    {
        return channels.read(serverId, channel, cursor, fresh);
    }

    @GetMapping
    public SlackView view()
    {
        return account.view();
    }

    /** Adds a Slack workspace for the user to sign in to. */
    @PostMapping("/workspaces")
    public SlackView addWorkspace()
    {
        return account.add();
    }

    /** Adds the Slack workspace a Codex account reaches through the Slack app connected in the Codex app. */
    @PostMapping("/workspaces/codex")
    public SlackView addCodexWorkspace(@RequestBody SlackAgents.Choice agent)
    {
        return account.addCodex(agent);
    }

    @PostMapping("/workspaces/{serverId}/profile")
    public SlackView readProfile(@PathVariable String serverId)
    {
        return account.readProfile(serverId);
    }

    @PostMapping("/workspaces/{serverId}/sign-out")
    public SlackView signOut(@PathVariable String serverId)
    {
        return account.signOut(serverId);
    }

    @PostMapping("/workspaces/{serverId}/remove")
    public SlackView remove(@PathVariable String serverId)
    {
        return account.remove(serverId);
    }

    @PostMapping("/remove-all")
    public SlackView removeAll()
    {
        return account.removeAll();
    }

    @PutMapping("/workspaces/{serverId}/agent")
    public SlackView chooseAgent(@PathVariable String serverId, @RequestBody AgentRequest request)
    {
        return account.chooseAgent(serverId, request.agent());
    }

    @PutMapping("/shown")
    public SlackView show(@RequestBody ShownRequest request)
    {
        return account.show(request.shown());
    }

    @PutMapping("/workspaces/{serverId}/on")
    public SlackView turn(@PathVariable String serverId, @RequestBody OnRequest request)
    {
        return account.turn(serverId, request.on());
    }

    @PutMapping("/workspaces/{serverId}/groups")
    public SlackView saveGroups(@PathVariable String serverId, @RequestBody GroupsRequest request)
    {
        return account.saveGroups(serverId, request.groups());
    }

    /**
     * A reply to a card's conversation.
     *
     * @param threadTs the thread to reply in; none for a DM outside any thread
     * @param conversationTs the card's first message, whose thread Polish reads
     */
    public record ReplyRequest(Optional<String> serverId, String channelId, Optional<String> threadTs, String conversationTs, String text)
    {
        public ReplyRequest
        {
            requireNonNull(serverId, "serverId is null");
            requireNonNull(channelId, "channelId is null");
            requireNonNull(threadTs, "threadTs is null");
            requireNonNull(conversationTs, "conversationTs is null");
            requireNonNull(text, "text is null");
        }
    }

    private SlackReplies.Place place(ReplyRequest request)
    {
        return replies.place(request.serverId(), request.channelId(), request.threadTs());
    }

    public record Polished(String text) {}

    public record TicketRequest(String card, SlackTickets.Request ticket)
    {
        public TicketRequest
        {
            checkCard(card);
            requireNonNull(ticket, "ticket is null");
        }
    }

    public record CardRequest(String card)
    {
        public CardRequest
        {
            checkCard(card);
        }
    }

    private static void checkCard(String card)
    {
        // A card is a thread's, keyed by its first message, or a channel's catch-up.
        checkArgument(card != null && card.matches("slack:[A-Z0-9]{1,32}:(\\d{1,16}\\.\\d{1,8}|catchup)"), "card is a Slack card's key");
    }

    /**
     * The agent one Slack workspace uses.
     *
     * @param agent the workspace's own agent, or none for the Messages model
     */
    public record AgentRequest(Optional<SlackAgents.Choice> agent)
    {
        public AgentRequest
        {
            requireNonNull(agent, "agent is null");
        }
    }

    public record OnRequest(boolean on) {}

    public record ShownRequest(boolean shown) {}

    public record WorkspaceChannels(String serverId, List<SlackChannels.Channel> channels) {}

    public record WorkspacePictures(String serverId, Map<String, String> pictures) {}

    public record ChannelsRequest(List<SlackChannels.Channel> channels) {}

    public record GroupsRequest(List<String> groups)
    {
        public GroupsRequest
        {
            requireNonNull(groups, "groups is null");
        }
    }
}
