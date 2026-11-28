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

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;

@Service
public class AntigravityAccounts
        extends CliAccounts<AntigravityAccount>
{
    public AntigravityAccounts(AppSettingsStore settings, ObjectMapper mapper)
    {
        super(settings, mapper, "Antigravity", "model.antigravityAccounts", AgentLaneId.ANTIGRAVITY_ACCOUNT_PREFIX, AntigravityAccount[].class,
                (id, label, email, gatewayUrl, workspaceId) -> {
                    checkArgument(email.isEmpty() && gatewayUrl.isEmpty(), "An Antigravity account signs in to its own profile; it takes no email or gateway");
                    return new AntigravityAccount(id, label, workspaceId);
                });
    }

    public AntigravityAccount add(String label, Optional<String> workspaceId)
    {
        return add(new AntigravityAccount(UUID.randomUUID().toString(), label, workspaceId));
    }
}
