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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.process.impl.ShortCommand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.OptionalInt;

import static java.lang.ProcessBuilder.Redirect.DISCARD;

/** The real Mac: the sleep permission's sudoers rule, {@code pmset}, the notify(3) thermal pressure, and a marker file. */
@Component
public final class MacLidHost
        implements LidHost
{
    /** Installed and removed only by the small Shifting app in the package, on the user's password; it allows exactly {@code disablesleep 0|1}. */
    static final Path RULE = Path.of("/private/etc/sudoers.d/shifting-lid-closed");
    private static final Logger log = LoggerFactory.getLogger(MacLidHost.class);
    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(5);
    private static final String THERMAL_PRESSURE = "com.apple.system.thermalpressurelevel";
    private static final Optional<MethodHandle> REGISTER_CHECK =
            downcall("notify_register_check", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
    private static final Optional<MethodHandle> GET_STATE = downcall("notify_get_state", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
    // Polls this backend's pid, so a crash or kill -9 still turns sleep back on within five seconds.
    private static final String WATCHER = "while /bin/kill -0 \"$1\" 2>/dev/null; do /bin/sleep 5; done; /usr/bin/sudo -n /usr/bin/pmset -a disablesleep 0";

    private final Path marker;
    private final OptionalInt thermalToken = registerThermalPressure();
    private Optional<Process> watcher = Optional.empty();

    public MacLidHost(AgentProperties properties)
    {
        this.marker = properties.runtimeRoot().resolve("lid-closed.hold");
    }

    @Override
    public boolean permitted()
    {
        return Files.exists(RULE);
    }

    @Override
    public boolean disableSleep(boolean disabled)
    {
        return ShortCommand.run(ImmutableList.of("/usr/bin/sudo", "-n", "/usr/bin/pmset", "-a", "disablesleep", disabled ? "1" : "0"), COMMAND_TIMEOUT).isPresent();
    }

    @Override
    public Optional<Battery> battery()
    {
        return ShortCommand.run(ImmutableList.of("/usr/bin/pmset", "-g", "batt"), COMMAND_TIMEOUT).flatMap(Battery::parse);
    }

    @Override
    public int thermalPressure()
    {
        if (thermalToken.isEmpty() || GET_STATE.isEmpty()) {
            return 0;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment state = arena.allocate(ValueLayout.JAVA_LONG);
            int status = (int) GET_STATE.get().invokeExact(thermalToken.getAsInt(), state);
            return status == 0 ? Math.clamp(state.get(ValueLayout.JAVA_LONG, 0), 0, 4) : 0;
        }
        catch (Throwable failure) {
            return 0;
        }
    }

    @Override
    public boolean held()
    {
        return Files.exists(marker);
    }

    @Override
    public void held(boolean held)
    {
        try {
            if (held) {
                Files.writeString(marker, "");
            }
            else {
                Files.deleteIfExists(marker);
            }
        }
        catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    @Override
    public synchronized void watch()
    {
        if (watcher.filter(Process::isAlive).isPresent()) {
            return;
        }
        try {
            watcher = Optional.of(new ProcessBuilder("/bin/sh", "-c", WATCHER, "sh", Long.toString(ProcessHandle.current().pid()))
                    .redirectInput(ProcessBuilder.Redirect.from(Path.of("/dev/null").toFile()))
                    .redirectOutput(DISCARD)
                    .redirectError(DISCARD)
                    .start());
        }
        catch (IOException failure) {
            log.warn("Could not start the lid-closed watcher: {}", failure.toString());
        }
    }

    @Override
    public synchronized void unwatch()
    {
        watcher.ifPresent(Process::destroy);
        watcher = Optional.empty();
    }

    private static OptionalInt registerThermalPressure()
    {
        if (REGISTER_CHECK.isEmpty()) {
            return OptionalInt.empty();
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment token = arena.allocate(ValueLayout.JAVA_INT);
            int status = (int) REGISTER_CHECK.get().invokeExact(arena.allocateFrom(THERMAL_PRESSURE), token);
            return status == 0 ? OptionalInt.of(token.get(ValueLayout.JAVA_INT, 0)) : OptionalInt.empty();
        }
        catch (Throwable failure) {
            return OptionalInt.empty();
        }
    }

    private static Optional<MethodHandle> downcall(String name, FunctionDescriptor descriptor)
    {
        try {
            Linker linker = Linker.nativeLinker();
            return linker.defaultLookup().find(name).map(symbol -> linker.downcallHandle(symbol, descriptor));
        }
        catch (RuntimeException | LinkageError failure) {
            return Optional.empty();
        }
    }
}
