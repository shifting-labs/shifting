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
package io.github.shiftinglabs.shifting.agent.core;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static java.util.Objects.requireNonNull;

/** Defaults copied into each newly accepted turn. */
public record AgentTaskDefaults(
        Optional<String> model,
        Optional<String> effort,
        AgentPermissionPolicy permissionPolicy,
        Optional<String> serviceTier,
        Optional<DevelopmentAutomation> developmentAutomation,
        Optional<AgentLaneId> laneId,
        // Defaults saved before MCP servers could be chosen have no list, and app settings read them without a rule for missing lists.
        @JsonSetter(nulls = Nulls.AS_EMPTY) List<String> mcpServerIds)
{
    public AgentTaskDefaults(Optional<String> model, Optional<String> effort, AgentPermissionPolicy permissionPolicy, Optional<String> serviceTier,
            Optional<DevelopmentAutomation> developmentAutomation, Optional<AgentLaneId> laneId)
    {
        this(model, effort, permissionPolicy, serviceTier, developmentAutomation, laneId, ImmutableList.of());
    }

    public AgentTaskDefaults withMcpServerIds(List<String> ids)
    {
        return new AgentTaskDefaults(model, effort, permissionPolicy, serviceTier, developmentAutomation, laneId, ids);
    }

    public AgentTaskDefaults(Optional<String> model, Optional<String> effort, AgentPermissionPolicy permissionPolicy, Optional<String> serviceTier,
            Optional<DevelopmentAutomation> developmentAutomation)
    {
        this(model, effort, permissionPolicy, serviceTier, developmentAutomation, Optional.empty());
    }

    public AgentTaskDefaults withLaneId(AgentLaneId lane)
    {
        return new AgentTaskDefaults(model, effort, permissionPolicy, serviceTier, developmentAutomation, Optional.of(lane), mcpServerIds);
    }

    public AgentTaskDefaults(Optional<String> model, Optional<String> effort, AgentPermissionPolicy permissionPolicy)
    {
        this(model, effort, permissionPolicy, Optional.empty(), Optional.empty());
    }

    public AgentTaskDefaults(Optional<String> model, Optional<String> effort, AgentPermissionPolicy permissionPolicy, Optional<String> serviceTier)
    {
        this(model, effort, permissionPolicy, serviceTier, Optional.empty());
    }

    public AgentTaskDefaults withDevelopmentAutomation(DevelopmentAutomation automation)
    {
        return new AgentTaskDefaults(model, effort, permissionPolicy, serviceTier, Optional.of(automation), laneId, mcpServerIds);
    }

    public AgentTaskDefaults
    {
        mcpServerIds = ImmutableList.sortedCopyOf(mcpServerIds);
        checkArgument(mcpServerIds.size() <= 100 && mcpServerIds.stream().allMatch(id -> !id.isBlank() && id.length() <= 128), "Invalid MCP server selection");
        checkArgument(mcpServerIds.stream().distinct().count() == mcpServerIds.size(), "Duplicate MCP server selection");
        requireNonNull(developmentAutomation, "developmentAutomation is null");
        requireNonNull(laneId, "laneId is null");
        checkOptionalText(model, "model");
        checkOptionalText(effort, "effort");
        checkOptionalText(serviceTier, "serviceTier");
        checkArgument(serviceTier.isEmpty() || model.isPresent(), "service tier requires a model");
        requireNonNull(permissionPolicy, "permissionPolicy is null");
        checkArgument(effort.isEmpty() || model.isPresent(), "effort requires a model");
    }

    public static AgentTaskDefaults forPermission(AgentPermissionPolicy permissionPolicy)
    {
        return new AgentTaskDefaults(Optional.empty(), Optional.empty(), permissionPolicy);
    }
}
