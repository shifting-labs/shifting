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
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * The user's Slack account in Shifting: which agent account signs in to it, who they are there, and the groups whose mentions mean
 * them. The sign-in itself is the agent's, made and kept through the Slack MCP server.
 */
@Service
public class SlackAccount
{
    private static final Logger log = LoggerFactory.getLogger(SlackAccount.class);
    private static final String PROFILE_KEY = "slack.profile";
    private static final String GROUPS_KEY = "slack.groups";
    private static final ObjectMapper JSON = JsonContracts.mapper();
    private static final Duration PROFILE_LIMIT = Duration.ofMinutes(2);
    private static final int MAX_GROUPS = 20;

    private final SlackServer server;
    private final SlackTurns turns;
    private final McpLanes mcpLanes;
    private final ModelSettingsService models;
    private final AppSettingsStore settings;

    public SlackAccount(SlackServer server, SlackTurns turns, McpLanes mcpLanes, ModelSettingsService models, AppSettingsStore settings)
    {
        this.server = requireNonNull(server, "server is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.mcpLanes = requireNonNull(mcpLanes, "mcpLanes is null");
        this.models = requireNonNull(models, "models is null");
        this.settings = requireNonNull(settings, "settings is null");
    }

    public SlackView view()
    {
        AgentModelSetting model = models.agentModel(AgentModelType.MESSAGES, Optional.empty());
        return new SlackView(server.id(), model.configId(), model.label(), new AgentLaneId(model.configId()).usesClaude(), profile(), groups());
    }

    /** Who the user is in Slack, saved once read; mentions of them carry its user ID. */
    public Optional<SlackProfile> profile()
    {
        return Optional.ofNullable(JsonSettings.read(settings, JSON, PROFILE_KEY, SlackProfile.class, null));
    }

    /** Reads the signed-in user's own profile through the agent's Slack sign-in, and keeps it. */
    public SlackView readProfile()
    {
        List<String> results = turns.run(ImmutableSet.of("slack_read_user_profile"), "Call slack_read_user_profile once, with no arguments.", PROFILE_LIMIT);
        SlackProfile profile = SlackProfile.parse(results.getFirst()).orElseThrow(() -> new AgentUnavailableException("Slack did not say who you are. Try again."));
        JsonSettings.write(settings, JSON, PROFILE_KEY, profile);
        return view();
    }

    /**
     * Reads who the user is as soon as a Slack sign-in finishes, so the reader can start whether or not Settings still shows Slack.
     * It reads on its own thread: the sign-in's completion must not wait for an agent turn.
     */
    @EventListener
    public void signedIn(McpSignedIn event)
    {
        if (server.id().filter(event.serverId()::equals).isEmpty()) {
            return;
        }
        Thread.ofVirtual().name("slack-profile").start(() -> {
            try {
                readProfile();
            }
            catch (RuntimeException failure) {
                // Settings → Slack reads it again when it opens.
                log.info("Slack's profile was not read after the sign-in: {}", failure.getMessage());
            }
        });
    }

    /** Signs the agent out of Slack and forgets who the user was, so Settings shows Slack signed out rather than expired. */
    public SlackView signOut()
    {
        String serverId = server.id().orElseThrow(() -> new AgentUnavailableException("Slack is missing from Settings → MCP servers"));
        mcpLanes.signOut(serverId, turns.lane());
        settings.delete(PROFILE_KEY);
        return view();
    }

    /** Group handles the user typed; Slack lists no one's groups, so this is the only way Shifting knows them. */
    public List<String> groups()
    {
        return ImmutableList.copyOf(JsonSettings.read(settings, JSON, GROUPS_KEY, String[].class, new String[0]));
    }

    public SlackView saveGroups(List<String> handles)
    {
        List<String> groups = handles.stream()
                .map(handle -> handle.strip().toLowerCase(Locale.ROOT))
                .map(handle -> handle.startsWith("@") ? handle : "@" + handle)
                .distinct()
                .collect(toImmutableList());
        groups.forEach(group -> checkArgument(group.matches("@[a-z0-9][a-z0-9._-]{0,79}"), "A group handle has letters, digits, dots, dashes and underscores: %s", group));
        checkArgument(groups.size() <= MAX_GROUPS, "Add at most %s groups", MAX_GROUPS);
        JsonSettings.write(settings, JSON, GROUPS_KEY, groups);
        return view();
    }
}
