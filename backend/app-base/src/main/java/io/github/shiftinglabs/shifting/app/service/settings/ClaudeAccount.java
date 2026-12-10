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
package io.github.shiftinglabs.shifting.app.service.settings;

import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * A named CLI login: a Claude sign-in for the email, or a gateway reached with a token.
 * Claude Code owns a sign-in's credentials; a gateway's token is stored encrypted under the account ID.
 */
public record ClaudeAccount(String id, String label, Optional<String> email, Optional<String> gatewayUrl, Optional<String> workspaceId)
        implements CliAccount
{
    public ClaudeAccount
    {
        CliAccount.checkId("Claude", id);
        label = CliAccount.checkedLabel("Claude", label);
        email = CliAccount.checkedEmail("Claude", email);
        gatewayUrl = CliAccount.checkedGateway(gatewayUrl, uri -> true, "Enter the gateway's http or https URL");
        checkArgument(email.isEmpty() || gatewayUrl.isEmpty(), "A Claude account uses an email or a gateway, not both");
        requireNonNull(workspaceId, "workspaceId is null").ifPresent(value -> checkArgument(!value.isBlank(), "workspaceId is blank"));
    }

    public AgentLaneId laneId()
    {
        return new AgentLaneId(AgentLaneId.CLAUDE_ACCOUNT_PREFIX + id);
    }
}
