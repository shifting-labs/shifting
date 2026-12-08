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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.process.HostTools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

public final class LinuxHostTools
        implements HostTools
{
    private final Path bootId;

    public LinuxHostTools()
    {
        this(Path.of("/proc/sys/kernel/random/boot_id"));
    }

    LinuxHostTools(Path bootId)
    {
        this.bootId = requireNonNull(bootId, "bootId is null");
    }

    @Override
    public Optional<String> bootSessionId()
    {
        try {
            return Optional.of(Files.readString(bootId).strip());
        }
        catch (IOException failure) {
            return Optional.empty();
        }
    }

    @Override
    public List<String> lowPriority()
    {
        return ImmutableList.of("/usr/bin/nice", "-n", "10");
    }
}
