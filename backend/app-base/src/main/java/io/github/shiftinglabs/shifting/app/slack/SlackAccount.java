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
package io.github.shiftinglabs.shifting.app.slack;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.mcp.McpLanes;
import io.github.shiftinglabs.shifting.app.mcp.McpSignedIn;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.JsonSettings;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.SlackMessageStore;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * The user's Slack workspaces in Shifting: which agent account signs in to them, who the user is in each, and the groups whose mentions
 * mean them there. Each sign-in itself is the agent's, made and kept through that workspace's Slack MCP server.
 */
@Service
public class SlackAccount
{
    private static final Logger log = LoggerFactory.getLogger(SlackAccount.class);
    private static final String PROFILE_KEY = "slack.profile.";
    private static final String GROUPS_KEY = "slack.groups.";
    private static final String HIDDEN_KEY = "slack.hidden";
    private static final ObjectMapper JSON = JsonContracts.mapper();
    private static final Duration PROFILE_LIMIT = Duration.ofMinutes(2);
    private static final int MAX_GROUPS = 20;

    private final SlackServer server;
    private final SlackTurns turns;
    private final McpLanes mcpLanes;
    private final ModelSettingsService models;
    private final AppSettingsStore settings;
    private final SlackMessageStore messages;
    private final SlackAgents agents;
    private final SlackChannels channels;

    public SlackAccount(SlackServer server, SlackTurns turns, McpLanes mcpLanes, ModelSettingsService models, AppSettingsStore settings, SlackMessageStore messages,
            SlackAgents agents, SlackChannels channels)
    {
        this.server = requireNonNull(server, "server is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.mcpLanes = requireNonNull(mcpLanes, "mcpLanes is null");
        this.models = requireNonNull(models, "models is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.messages = requireNonNull(messages, "messages is null");
        this.agents = requireNonNull(agents, "agents is null");
        this.channels = requireNonNull(channels, "channels is null");
    }

    public SlackView view()
    {
        AgentModelSetting model = models.agentModel(AgentModelType.MESSAGES, Optional.empty());
        List<SlackView.Workspace> workspaces = server.ids().stream()
                .map(id -> new SlackView.Workspace(id, profile(id), groups(id), agent(agents.model(id)), agents.on(id), server.codex(id)))
                .collect(toImmutableList());
        return new SlackView(model.configId(), model.label(), new AgentLaneId(model.configId()).usesClaude(), shown(), workspaces,
                settings.get(SlackReader.CHECKED_KEY).map(Instant::parse));
    }

    /** Adds a Slack workspace for the user to sign in to. */
    public SlackView add()
    {
        server.add();
        return view();
    }

    /**
     * Adds the Slack workspace a Codex account reaches through the Slack app connected to its ChatGPT account. Shifting signs in to
     * nothing: reading the profile then says whether that app is connected, and who the user is there.
     */
    public SlackView addCodex(SlackAgents.Choice choice)
    {
        checkCodexAgent(Optional.empty(), choice);
        String serverId = server.addCodex();
        agents.choose(serverId, Optional.of(choice));
        return view();
    }

    /** Who the user is in one Slack workspace, saved once read; mentions of them there carry its user ID. */
    public Optional<SlackProfile> profile(String serverId)
    {
        return Optional.ofNullable(JsonSettings.read(settings, JSON, PROFILE_KEY + serverId, SlackProfile.class, null));
    }

    /** Each Slack workspace where Shifting knows who the user is, by its server, in the order they are named. */
    public Map<String, SlackProfile> profiles()
    {
        return server.ids().stream()
                .flatMap(id -> profile(id).map(profile -> Map.entry(id, profile)).stream())
                .collect(toImmutableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** Reads the signed-in user's own profile through the agent's sign-in to one Slack workspace, and keeps it. */
    public SlackView readProfile(String serverId)
    {
        checkWorkspace(serverId);
        String result = turns.run(ImmutableList.of(serverId), ImmutableSet.of("slack_read_user_profile"), "Call slack_read_user_profile once, with no arguments.",
                PROFILE_LIMIT).getFirst().text();
        SlackProfile profile = SlackProfile.parse(result).orElseThrow(() -> new AgentUnavailableException("Slack did not say who you are. Try again."));
        JsonSettings.write(settings, JSON, PROFILE_KEY + serverId, profile);
        return view();
    }

    /**
     * Reads who the user is as soon as a Slack sign-in finishes, so the reader can start whether or not Settings still shows Slack.
     * It reads on its own thread: the sign-in's completion must not wait for an agent turn.
     */
    @EventListener
    public void signedIn(McpSignedIn event)
    {
        if (!server.ids().contains(event.serverId())) {
            return;
        }
        Thread.ofVirtual().name("slack-profile").start(() -> {
            try {
                readProfile(event.serverId());
            }
            catch (RuntimeException failure) {
                // Settings → Slack reads it again when it opens.
                log.info("Slack's profile was not read after the sign-in: {}", failure.getMessage());
            }
        });
    }

    /**
     * Signs the agent out of one Slack workspace and forgets who the user was there, so Settings shows it signed out rather than expired.
     * The workspace stays with its groups, to sign in to again; the reader starts over there.
     */
    public SlackView signOut(String serverId)
    {
        checkWorkspace(serverId);
        checkArgument(!server.codex(serverId), "A Slack workspace reached through Codex signs out in the Codex app");
        mcpLanes.signOut(serverId, turns.lane(serverId));
        settings.delete(PROFILE_KEY + serverId);
        settings.delete(SlackReader.cursorsKey(serverId));
        return view();
    }

    /** Signs out of one Slack workspace and drops it with everything kept for it: who the user is there, its groups, and its messages. */
    public SlackView remove(String serverId)
    {
        checkWorkspace(serverId);
        if (!server.codex(serverId)) {
            mcpLanes.signOutEverywhere(serverId);
        }
        server.remove(serverId);
        settings.delete(PROFILE_KEY + serverId);
        settings.delete(GROUPS_KEY + serverId);
        settings.delete(SlackReader.cursorsKey(serverId));
        messages.deleteServer(serverId);
        agents.forget(serverId);
        channels.forget(serverId);
        settings.delete(SlackPeople.KEY + serverId);
        return view();
    }

    /** Removes every Slack workspace, which takes Slack out of Shifting until the user adds it again. */
    public SlackView removeAll()
    {
        server.ids().forEach(this::remove);
        settings.delete(HIDDEN_KEY);
        return view();
    }

    public boolean shown()
    {
        return settings.get(HIDDEN_KEY).isEmpty();
    }

    /** Shows Slack in Shifting or hides it. Hidden, no check runs and only Settings shows Slack; every sign-in and what was found stay. */
    public SlackView show(boolean shown)
    {
        if (shown) {
            settings.delete(HIDDEN_KEY);
        }
        else {
            settings.put(HIDDEN_KEY, "true");
        }
        return view();
    }

    /**
     * Gives one Slack workspace its own agent, or the Messages model again with none. The new account signs in on its own: a sign-in
     * belongs to the account that made it.
     */
    public SlackView chooseAgent(String serverId, Optional<SlackAgents.Choice> choice)
    {
        checkWorkspace(serverId);
        if (server.codex(serverId)) {
            checkCodexAgent(Optional.of(serverId), choice.orElseThrow(() -> new IllegalArgumentException("A Slack workspace reached through Codex needs a Codex account")));
            // Another account's Slack app may be signed in to another workspace, so who the user is gets read again.
            settings.delete(PROFILE_KEY + serverId);
            settings.delete(SlackReader.cursorsKey(serverId));
        }
        else {
            choice.ifPresent(chosen -> checkArgument(new AgentLaneId(chosen.configId()).usesClaude(), "Slack works with Claude accounts"));
        }
        agents.choose(serverId, choice);
        return view();
    }

    /** A Codex account, not already reaching another Slack workspace: its ChatGPT account holds one Slack app sign-in. */
    private void checkCodexAgent(Optional<String> serverId, SlackAgents.Choice choice)
    {
        checkArgument(SlackTurns.codexLane(new AgentLaneId(choice.configId())), "Slack through Codex needs a Codex account");
        checkArgument(server.ids().stream()
                        .filter(id -> server.codex(id) && !serverId.equals(Optional.of(id)))
                        .noneMatch(id -> agents.model(id).configId().equals(choice.configId())),
                "That Codex account already reaches a Slack workspace");
    }

    /** Turns checks for one Slack workspace on or off; off keeps its sign-in and what was found. */
    public SlackView turn(String serverId, boolean on)
    {
        checkWorkspace(serverId);
        agents.turn(serverId, on);
        return view();
    }

    /** Each Slack workspace that is on and where Shifting knows who the user is, by its server: the ones a check reads. */
    public Map<String, SlackProfile> checked()
    {
        if (!shown()) {
            return ImmutableMap.of();
        }
        return profiles().entrySet().stream()
                .filter(entry -> agents.on(entry.getKey()))
                .collect(toImmutableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static SlackView.Agent agent(AgentModelSetting model)
    {
        return new SlackView.Agent(model.configId(), model.label(), model.model(), model.modelLabel(), model.explicit(), new AgentLaneId(model.configId()).usesClaude());
    }

    /** Group handles the user typed for one Slack workspace; Slack lists no one's groups, so this is the only way Shifting knows them. */
    public List<String> groups(String serverId)
    {
        return ImmutableList.copyOf(JsonSettings.read(settings, JSON, GROUPS_KEY + serverId, String[].class, new String[0]));
    }

    public SlackView saveGroups(String serverId, List<String> handles)
    {
        checkWorkspace(serverId);
        List<String> groups = handles.stream()
                .map(handle -> handle.strip().toLowerCase(Locale.ROOT))
                .map(handle -> handle.startsWith("@") ? handle : "@" + handle)
                .distinct()
                .collect(toImmutableList());
        groups.forEach(group -> checkArgument(group.matches("@[a-z0-9][a-z0-9._-]{0,79}"), "A group handle has letters, digits, dots, dashes and underscores: %s", group));
        checkArgument(groups.size() <= MAX_GROUPS, "Add at most %s groups", MAX_GROUPS);
        JsonSettings.write(settings, JSON, GROUPS_KEY + serverId, groups);
        return view();
    }

    private void checkWorkspace(String serverId)
    {
        checkArgument(server.ids().contains(serverId), "Unknown Slack workspace");
    }
}
