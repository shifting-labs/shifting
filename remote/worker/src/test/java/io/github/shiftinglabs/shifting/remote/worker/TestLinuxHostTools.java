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
package io.github.shiftinglabs.shifting.remote.worker;

import io.github.shiftinglabs.shifting.app.process.HostTools;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

final class TestLinuxHostTools
{
    @Test
    void theBackendFindsTheLinuxToolsOnItsClassPath()
    {
        assertThat(HostTools.CURRENT).isInstanceOf(LinuxHostTools.class);
    }

    @Test
    void readsTheBootId(@TempDir Path directory)
            throws IOException
    {
        Path bootId = Files.writeString(directory.resolve("boot_id"), "0f4c1e9a-5b7d-4c2e-9a3f-6d8e1b2c3a4f\n");

        assertThat(new LinuxHostTools(bootId).bootSessionId()).contains("0f4c1e9a-5b7d-4c2e-9a3f-6d8e1b2c3a4f");
        assertThat(new LinuxHostTools(directory.resolve("missing")).bootSessionId()).isEmpty();
    }
}
