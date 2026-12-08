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

import java.util.Optional;

/** What the lid hold asks of the Mac, so its decisions can be tested without sudo, pmset or the Mac's sensors. */
public interface LidHost
{
    /** The sudoers rule the small Shifting app installs on the user's password exists. */
    boolean permitted();

    /** Runs {@code pmset -a disablesleep} through that rule; false when it did not run. */
    boolean disableSleep(boolean disabled);

    Optional<Battery> battery();

    /** The system's thermal pressure: 0 nominal, 1 moderate, 2 heavy, 3 trapping, 4 sleeping; 0 when unknown. */
    int thermalPressure();

    /** Whether Shifting's own record says it turned sleep off, which survives a crash or restart. */
    boolean held();

    void held(boolean held);

    /** Starts, if it isn't running, a watcher that turns sleep back on once this backend exits for any reason. */
    void watch();

    void unwatch();
}
