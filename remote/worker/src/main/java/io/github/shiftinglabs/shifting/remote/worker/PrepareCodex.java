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

import com.google.common.io.MoreFiles;
import com.google.common.io.RecursiveDeleteOption;
import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.codej.AgentStatus;
import io.github.shiftinglabs.codej.Codex;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** Downloads and checks the agent SDK's pinned Codex into this user's cache, so the host's image carries it. */
public final class PrepareCodex
{
    private PrepareCodex() {}

    public static void main(String[] args)
            throws IOException
    {
        Path state = Files.createTempDirectory("codex-state");
        try (Agent codex = Codex.builder().stateDirectory(state).build()) {
            AgentStatus status = codex.status();
            System.out.println("Codex " + status.version().orElse("missing") + ": " + status.readiness());
            if (!status.version().equals(Optional.of(Codex.VERSION))) {
                System.err.println(status.detail());
                System.exit(1);
            }
        }
        finally {
            MoreFiles.deleteRecursively(state, RecursiveDeleteOption.ALLOW_INSECURE);
        }
    }
}
