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

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.Optional;

/** Reads another process's working directory with macOS {@code proc_pidinfo}, one system call and no child process. */
final class WorkingDirectories
{
    private static final int PROC_PIDVNODEPATHINFO = 9;
    // struct proc_vnodepathinfo holds the working and root directories, each a 152-byte vnode_info and a 1024-byte path.
    private static final int INFO_SIZE = 2 * (152 + 1024);
    private static final int PATH_OFFSET = 152;
    private static final Optional<MethodHandle> PID_INFO = reader();

    private WorkingDirectories() {}

    static Optional<Path> of(long pid)
    {
        if (PID_INFO.isEmpty() || pid <= 0 || pid > Integer.MAX_VALUE) {
            return Optional.empty();
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment info = arena.allocate(INFO_SIZE);
            int written = (int) PID_INFO.orElseThrow().invokeExact((int) pid, PROC_PIDVNODEPATHINFO, 0L, info, INFO_SIZE);
            if (written != INFO_SIZE) {
                return Optional.empty();
            }
            String path = info.getString(PATH_OFFSET);
            return path.isEmpty() ? Optional.empty() : Optional.of(Path.of(path));
        }
        catch (Throwable failure) {
            return Optional.empty();
        }
    }

    private static Optional<MethodHandle> reader()
    {
        try {
            Linker linker = Linker.nativeLinker();
            return linker.defaultLookup().find("proc_pidinfo").map(symbol -> linker.downcallHandle(symbol, FunctionDescriptor.of(ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)));
        }
        catch (RuntimeException | LinkageError failure) {
            return Optional.empty();
        }
    }
}
