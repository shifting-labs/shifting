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

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** A named Claude, Codex or Antigravity login, or a gateway; each provider's record checks its own values. */
public sealed interface CliAccount
        permits AntigravityAccount, ClaudeAccount, CodexAccount
{
    String id();

    String label();

    Optional<String> email();

    Optional<String> gatewayUrl();

    Optional<String> workspaceId();

    AgentLaneId laneId();

    default boolean availableIn(Optional<String> workspace)
    {
        return workspaceId().isEmpty() || workspaceId().equals(workspace);
    }

    static void checkId(String provider, String id)
    {
        checkArgument(UUID.fromString(requireNonNull(id, "id is null")).toString().equals(id), "invalid %s account ID", provider);
    }

    static String checkedLabel(String provider, String label)
    {
        String value = requireNonNull(label, "label is null").trim();
        checkArgument(!value.isEmpty() && value.length() <= 80 && value.chars().noneMatch(Character::isISOControl),
                "%s account names must contain 1 to 80 characters without control characters", provider);
        return value;
    }

    static Optional<String> checkedEmail(String provider, Optional<String> email)
    {
        Optional<String> trimmed = requireNonNull(email, "email is null").map(String::trim);
        trimmed.ifPresent(value -> checkArgument(value.length() <= 254 && value.matches("[^\\s@]+@[^\\s@]+") && value.chars().noneMatch(Character::isISOControl),
                "Enter a valid %s account email", provider));
        return trimmed;
    }

    static Optional<String> checkedGateway(Optional<String> gatewayUrl, Predicate<URI> accepted, String message)
    {
        return requireNonNull(gatewayUrl, "gatewayUrl is null").map(String::trim).map(value -> {
            try {
                URI uri = new URI(value);
                boolean web = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
                checkArgument(value.length() <= 2048 && web && uri.getHost() != null && uri.getUserInfo() == null && accepted.test(uri), message);
                return value;
            }
            catch (URISyntaxException invalid) {
                throw new IllegalArgumentException(message);
            }
        });
    }
}
