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
package com.bytequay.agent.cli.process;

import com.bytequay.agent.spi.AgentPermissionScope;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** The host's temporary folders, which Claude's own scratch allowance does not cover. */
public final class TemporaryRoots
{
    private TemporaryRoots() {}

    public static List<Path> temporary(AgentPermissionScope scope, Map<String, String> environment)
    {
        return scope.access().restricted() ? ImmutableList.of() : temporary(environment);
    }

    public static List<Path> temporary(Map<String, String> environment)
    {
        ImmutableSet.Builder<Path> roots = ImmutableSet.builder();
        for (String candidate : ImmutableList.of("/tmp", "/var/tmp", System.getProperty("java.io.tmpdir", ""), environment.getOrDefault("TMPDIR", ""))) {
            try {
                Path path = Path.of(candidate);
                if (path.isAbsolute() && Files.isDirectory(path)) {
                    roots.add(path.toRealPath());
                }
            }
            catch (IOException | InvalidPathException ignored) {
                // A missing or malformed temporary root must not grant a different location.
            }
        }
        return roots.build().asList();
    }
}
