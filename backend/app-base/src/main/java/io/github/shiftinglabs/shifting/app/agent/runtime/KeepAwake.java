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
package io.github.shiftinglabs.shifting.app.agent.runtime;

import io.github.shiftinglabs.shifting.agent.core.impl.AgentRuntimeRegistry;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static java.lang.ProcessBuilder.Redirect.DISCARD;
import static java.util.Objects.requireNonNull;

/**
 * Holds off the Mac's idle sleep while any agent turn runs, as the Claude and Codex CLIs do. macOS still sleeps on a
 * closed lid unless the Mac is on power with an external display; no app-level hold prevents that.
 */
@Component
public final class KeepAwake
{
    private static final Logger log = LoggerFactory.getLogger(KeepAwake.class);
    private static final Path CAFFEINATE = Path.of("/usr/bin/caffeinate");

    private final AgentRuntimeRegistry runtimes;
    private Optional<Process> hold = Optional.empty();

    public KeepAwake(AgentRuntimeRegistry runtimes)
    {
        this.runtimes = requireNonNull(runtimes, "runtimes is null");
    }

    // ponytail: a 5 s check of an in-memory map; macOS idle sleep is at least a minute, so a turn never waits that long unheld
    @Scheduled(initialDelayString = "PT5S", fixedDelayString = "PT5S", scheduler = "workflowScheduler")
    public synchronized void follow()
    {
        if (runtimes.tasksWithRunningTurns().isEmpty()) {
            release();
        }
        else if (hold.filter(Process::isAlive).isEmpty() && Files.isExecutable(CAFFEINATE)) {
            hold = start();
        }
    }

    synchronized boolean holding()
    {
        return hold.filter(Process::isAlive).isPresent();
    }

    @PreDestroy
    public synchronized void release()
    {
        hold.ifPresent(Process::destroy);
        hold = Optional.empty();
    }

    private static Optional<Process> start()
    {
        try {
            // -w ends the hold with this backend even when it is killed outright.
            return Optional.of(new ProcessBuilder(CAFFEINATE.toString(), "-i", "-w", Long.toString(ProcessHandle.current().pid()))
                    .redirectOutput(DISCARD)
                    .redirectError(DISCARD)
                    .start());
        }
        catch (IOException e) {
            log.warn("Could not keep the Mac awake for running tasks: {}", e.toString());
            return Optional.empty();
        }
    }
}
