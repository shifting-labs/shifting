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
package io.github.shiftinglabs.shifting.app.resources;

import com.google.common.collect.ImmutableMap;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.Map;
import java.util.Optional;

/**
 * Reads each process's memory footprint with macOS {@code proc_pid_rusage}, as Activity Monitor counts memory. Resident
 * size counts pages that processes share once per process, so a simulator's thousand processes would claim more memory
 * than the Mac has. One system call per process, about 12 ms for 2,000; other users' processes are refused and left out.
 */
final class MemoryFootprints
{
    private static final int RUSAGE_INFO_V2 = 2;
    // struct rusage_info_v2 is 160 bytes; ri_phys_footprint follows a 16-byte uuid and seven 8-byte counters.
    private static final int USAGE_SIZE = 160;
    private static final int FOOTPRINT_OFFSET = 72;
    // Room for processes started between counting them and listing them.
    private static final int SPARE_PIDS = 256;
    private static final Optional<MethodHandle> LIST_PIDS = function("proc_listallpids", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
    private static final Optional<MethodHandle> USAGE = function("proc_pid_rusage",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));

    private MemoryFootprints() {}

    /** Footprint bytes by process id, for every process this user may read. */
    static Map<Long, Long> all()
    {
        if (LIST_PIDS.isEmpty() || USAGE.isEmpty()) {
            return ImmutableMap.of();
        }
        try (Arena arena = Arena.ofConfined()) {
            int count = (int) LIST_PIDS.orElseThrow().invokeExact(MemorySegment.NULL, 0);
            if (count <= 0) {
                return ImmutableMap.of();
            }
            int capacity = count + SPARE_PIDS;
            MemorySegment pids = arena.allocate(ValueLayout.JAVA_INT, capacity);
            int listed = Math.min(capacity, (int) LIST_PIDS.orElseThrow().invokeExact(pids, (int) pids.byteSize()));
            MemorySegment usage = arena.allocate(USAGE_SIZE);
            ImmutableMap.Builder<Long, Long> footprints = ImmutableMap.builderWithExpectedSize(listed);
            for (int index = 0; index < listed; index++) {
                int pid = pids.getAtIndex(ValueLayout.JAVA_INT, index);
                if (pid > 0 && (int) USAGE.orElseThrow().invokeExact(pid, RUSAGE_INFO_V2, usage) == 0) {
                    footprints.put((long) pid, usage.get(ValueLayout.JAVA_LONG, FOOTPRINT_OFFSET));
                }
            }
            return footprints.buildKeepingLast();
        }
        catch (Throwable failure) {
            return ImmutableMap.of();
        }
    }

    private static Optional<MethodHandle> function(String name, FunctionDescriptor descriptor)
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
