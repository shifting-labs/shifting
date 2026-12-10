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
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.JsonSettings;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.springframework.stereotype.Service;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * How each Slack workspace is set up in Shifting: the agent that signs in to it and runs its turns, the Messages model unless the user
 * chose another, and whether Shifting checks it for messages.
 */
@Service
public class SlackAgents
{
    private static final String AGENT_KEY = "slack.agent.";
    private static final String OFF_KEY = "slack.off.";
    private static final ObjectMapper JSON = JsonContracts.mapper();

    private final ModelSettingsService models;
    private final AppSettingsStore settings;

    public SlackAgents(ModelSettingsService models, AppSettingsStore settings)
    {
        this.models = requireNonNull(models, "models is null");
        this.settings = requireNonNull(settings, "settings is null");
    }

    /**
     * An agent account and one of its models.
     *
     * @param configId the account, as Settings → Models names it
     */
    public record Choice(String configId, String model)
    {
        public Choice
        {
            requireNonNull(configId, "configId is null");
            requireNonNull(model, "model is null");
        }
    }

    /** The agent one Slack workspace uses: the one the user chose for it, else the Messages model. Explicit only when chosen. */
    public AgentModelSetting model(String serverId)
    {
        return Optional.ofNullable(JsonSettings.read(settings, JSON, AGENT_KEY + serverId, Choice.class, null))
                .map(choice -> models.described(AgentModelType.MESSAGES, choice.configId(), choice.model()))
                .orElseGet(this::messages);
    }

    /** The Messages model, which every Slack workspace uses until the user chooses another agent for it. */
    public AgentModelSetting messages()
    {
        AgentModelSetting messages = models.agentModel(AgentModelType.MESSAGES, Optional.empty());
        return new AgentModelSetting(AgentModelType.MESSAGES, false, messages.configId(), messages.label(), messages.model(), messages.modelLabel(), messages.effort());
    }

    /** Gives one Slack workspace its own agent, or, with none, the Messages model again. Only a Claude account signs in to Slack for now. */
    public void choose(String serverId, Optional<Choice> choice)
    {
        requireNonNull(choice, "choice is null");
        if (choice.isEmpty()) {
            settings.delete(AGENT_KEY + serverId);
            return;
        }
        Choice chosen = choice.orElseThrow();
        checkArgument(new AgentLaneId(chosen.configId()).usesClaude(), "Slack works with Claude accounts");
        models.validateSelection(chosen.configId(), chosen.model(), Optional.empty(), Optional.empty());
        JsonSettings.write(settings, JSON, AGENT_KEY + serverId, chosen);
    }

    /** Whether Shifting checks one Slack workspace for messages; a workspace that is off keeps its sign-in. */
    public boolean on(String serverId)
    {
        return settings.get(OFF_KEY + serverId).isEmpty();
    }

    public void turn(String serverId, boolean on)
    {
        if (on) {
            settings.delete(OFF_KEY + serverId);
        }
        else {
            settings.put(OFF_KEY + serverId, "true");
        }
    }

    /** Drops what was set for a Slack workspace that is removed. */
    public void forget(String serverId)
    {
        settings.delete(AGENT_KEY + serverId);
        settings.delete(OFF_KEY + serverId);
    }
}
