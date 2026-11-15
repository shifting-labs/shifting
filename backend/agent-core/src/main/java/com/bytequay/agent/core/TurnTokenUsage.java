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
package com.bytequay.agent.core;

import java.time.Instant;

import static com.bytequay.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** One turn's token counts, with the lane that ran it. Cached input tokens are part of the input tokens. */
public record TurnTokenUsage(Instant createdAt, String laneId, long inputTokens, long cachedInputTokens, long outputTokens)
{
    public TurnTokenUsage
    {
        requireNonNull(createdAt, "createdAt is null");
        checkText(laneId, "laneId");
    }
}
