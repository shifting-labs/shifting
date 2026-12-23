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
package io.github.shiftinglabs.shifting.app.agenda;

import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.agent.runtime.WorkflowAgentTasks;
import io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** Asks the user's development model for words, with no tools and no folder to read. */
@Component
class HelperModel
{
    private final ModelSettingsService models;
    private final LaneAgents agents;
    private final TextOnlyHelper textOnly;

    HelperModel(ModelSettingsService models, LaneAgents agents, TextOnlyHelper textOnly)
    {
        this.models = requireNonNull(models, "models is null");
        this.agents = requireNonNull(agents, "agents is null");
        this.textOnly = requireNonNull(textOnly, "textOnly is null");
    }

    /**
     * Returns the model's answer.
     *
     * @param failure what the user is told when it cannot answer
     * @param key names this answer; another under the same key is refused while it runs
     */
    String answer(String facts, String instructions, String failure, Duration limit, String key)
    {
        AgentModelSetting model = models.agentModel(AgentModelType.DEVELOPMENT, Optional.empty());
        AgentLaneId lane = new AgentLaneId(model.configId());
        agents.checkWorkspaceAccess(lane, Optional.empty());
        WorkflowAgentTasks.requireReady(agents, lane, Optional.of(model.model()));
        return textOnly.answer(model, facts, instructions, failure, limit, key);
    }
}
