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
package io.github.shiftinglabs.shifting.agent.core.impl;

import io.github.shiftinglabs.shifting.agent.spi.AgentTurnFailureKind;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static java.util.Objects.requireNonNull;

/**
 * @param transientFailure whether the provider failed for a reason that passes on its own, such as a busy model, a rate
 *     limit or a lost connection, so the same work may succeed when tried again later
 */
public record AgentTurnResult(
        State state,
        Optional<String> terminalReason,
        boolean providerQuiescent,
        Optional<AgentTurnFailureKind> failureKind,
        boolean transientFailure)
{
    public AgentTurnResult(State state, Optional<String> terminalReason, boolean providerQuiescent)
    {
        this(state, terminalReason, providerQuiescent, Optional.empty());
    }

    public AgentTurnResult(State state, Optional<String> terminalReason, boolean providerQuiescent, Optional<AgentTurnFailureKind> failureKind)
    {
        this(state, terminalReason, providerQuiescent, failureKind, false);
    }

    public AgentTurnResult
    {
        requireNonNull(state, "state is null");
        checkOptionalText(terminalReason, "terminalReason");
        requireNonNull(failureKind, "failureKind is null");
        checkArgument(state != State.COMPLETED || terminalReason.isEmpty(), "a completed turn cannot have a terminal reason");
        checkArgument(state == State.COMPLETED || terminalReason.isPresent(), "a non-completed turn requires a terminal reason");
        checkArgument(failureKind.isEmpty() || state == State.FAILED, "a typed failure requires a failed turn");
        checkArgument(!transientFailure || state == State.FAILED, "a transient failure requires a failed turn");
    }

    public enum State
    {
        COMPLETED,
        FAILED,
        CANCELLED,
        INTERRUPTED
    }
}
