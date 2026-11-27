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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.spi.AgentAttachment;

import java.util.List;

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** Input for the turn running now. The turn named is the one the user was looking at; any other is refused. */
public record SteerAgentTurnCommand(TurnId turnId, String message, List<AgentAttachment> attachments, String idempotencyKey)
{
    public SteerAgentTurnCommand
    {
        requireNonNull(turnId, "turnId is null");
        checkText(message, "message");
        attachments = ImmutableList.copyOf(attachments);
        checkText(idempotencyKey, "idempotencyKey");
    }
}
