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

import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

final class TestMacLidHost
{
    @Test
    void readsTheBatteryAsPmsetPrintsIt()
    {
        assertThat(Battery.parse("""
                Now drawing from 'Battery Power'
                 -InternalBattery-0 (id=23003235)\t18%; discharging; 2:10 remaining present: true
                """)).contains(new Battery(true, 18));
        assertThat(Battery.parse("""
                Now drawing from 'AC Power'
                 -InternalBattery-0 (id=23003235)\t100%; charged; 0:00 remaining present: true
                """)).contains(new Battery(false, 100));
        assertThat(Battery.parse("Now drawing from 'AC Power'\n")).isEmpty();
        assertThat(Battery.parse(" -InternalBattery-0 (id=1)\t140%; charged;")).isEmpty();
    }

    @Test
    void readsThisMacsThermalPressureAndKeepsItsRecord(@TempDir Path folder)
    {
        assumeTrue(Files.exists(Path.of("/usr/bin/pmset")));
        MacLidHost host = new MacLidHost(new AgentProperties(folder, Duration.ZERO, "token", "codex", folder, "claude", folder));

        assertThat(host.thermalPressure()).isBetween(0, 4);
        assertThat(host.held()).isFalse();
        host.held(true);
        assertThat(folder.resolve("lid-closed.hold")).exists();
        assertThat(host.held()).isTrue();
        host.held(false);
        assertThat(host.held()).isFalse();
    }
}
