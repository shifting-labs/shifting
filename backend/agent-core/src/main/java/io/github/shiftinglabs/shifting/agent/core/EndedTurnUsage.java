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

import java.time.Instant;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * What a finished turn used.
 *
 * @param model the model the provider said it ran on, else the one the turn asked for; empty when neither is known
 * @param tokens its input and output tokens; cached input is already part of input
 */
public record EndedTurnUsage(Instant endedAt, Optional<String> model, long tokens)
{
    public EndedTurnUsage
    {
        requireNonNull(endedAt, "endedAt is null");
        requireNonNull(model, "model is null");
        checkArgument(tokens >= 0, "tokens is negative: %s", tokens);
    }
}
