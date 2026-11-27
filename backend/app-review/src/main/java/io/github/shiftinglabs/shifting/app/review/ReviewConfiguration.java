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
package io.github.shiftinglabs.shifting.app.review;

import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;

import java.util.Optional;

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** Provider settings selected for one review, independent of saved model defaults. */
public record ReviewConfiguration(AgentLaneId laneId, String model, Optional<String> effort, Optional<String> serviceTier)
{
    public ReviewConfiguration
    {
        requireNonNull(laneId, "laneId is null");
        checkText(model, "model");
        checkOptionalText(effort, "effort");
        checkOptionalText(serviceTier, "serviceTier");
    }
}
