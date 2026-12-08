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
package io.github.shiftinglabs.shifting.app.power;

import java.util.OptionalInt;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * What the Lid closed setting shows.
 *
 * @param holding sleep is off right now
 * @param batteryPercent the reading that stopped the hold, while battery stops it
 */
public record LidClosedStatus(LidClosed mode, boolean permitted, boolean holding, Stop stoppedBy, OptionalInt batteryPercent, int runningTasks)
{
    /** Why a hold the mode asks for is not in force. */
    public enum Stop
    {
        NONE,
        BATTERY,
        HEAT,
    }

    public LidClosedStatus
    {
        requireNonNull(mode, "mode is null");
        requireNonNull(stoppedBy, "stoppedBy is null");
        requireNonNull(batteryPercent, "batteryPercent is null");
        checkArgument(runningTasks >= 0, "runningTasks is negative");
    }
}
