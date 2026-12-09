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
package io.github.shiftinglabs.shifting.app.process.impl;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.process.HostTools;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

public final class MacHostTools
        implements HostTools
{
    private static final Path TASKPOLICY = Path.of("/usr/sbin/taskpolicy");

    @Override
    public Optional<String> bootSessionId()
    {
        return ShortCommand.run(ImmutableList.of("/usr/sbin/sysctl", "-n", "kern.bootsessionuuid"), Duration.ofSeconds(2)).map(String::strip);
    }

    /**
     * Utility priority: background priority would stall a command for minutes on a busy Mac. Without taskpolicy,
     * as on a Linux build machine, the command runs at normal priority rather than failing to start.
     */
    @Override
    public List<String> lowPriority()
    {
        return Files.isExecutable(TASKPOLICY) ? ImmutableList.of(TASKPOLICY.toString(), "-c", "utility") : ImmutableList.of();
    }
}
