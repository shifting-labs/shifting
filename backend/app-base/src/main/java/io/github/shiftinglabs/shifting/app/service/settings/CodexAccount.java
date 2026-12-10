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

/** A named Codex browser login or gateway; Codex owns browser credentials, while gateway tokens are encrypted by Shifting. */
public record CodexAccount(String id, String label, Optional<String> email, Optional<String> gatewayUrl, Optional<String> workspaceId)
        implements CliAccount
{
    public CodexAccount
    {
        CliAccount.checkId("Codex", id);
        label = CliAccount.checkedLabel("Codex", label);
        email = CliAccount.checkedEmail("Codex", email);
        gatewayUrl = CliAccount.checkedGateway(gatewayUrl, uri -> uri.getRawQuery() == null && uri.getRawFragment() == null,
                "Enter the gateway's http or https base URL without credentials, query, or fragment");
        checkArgument(email.isPresent() != gatewayUrl.isPresent(), "A Codex account needs either an email or a gateway URL");
        requireNonNull(workspaceId, "workspaceId is null").ifPresent(value -> checkArgument(!value.isBlank(), "workspaceId is blank"));
    }

    public AgentLaneId laneId()
    {
        return new AgentLaneId(AgentLaneId.CODEX_ACCOUNT_PREFIX + id);
    }
}
