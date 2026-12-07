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
package io.github.shiftinglabs.shifting.app.utils;

import com.google.common.collect.ImmutableList;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * The disk space folders and files take, as {@code du} counts it. It runs at macOS utility priority, below the work
 * the user waits on, so measuring never holds that up. Background priority would stall it for minutes on a busy Mac.
 */
public final class DirectorySize
{
    private static final Duration TIMEOUT = Duration.ofMinutes(5);
    private static final Pattern TOTAL = Pattern.compile("(\\d+)\\s+total");

    private DirectorySize() {}

    /** Bytes the paths take together; paths that do not exist count nothing. Empty when {@code du} fails or runs out of time. */
    public static OptionalLong bytes(Collection<Path> paths)
    {
        List<String> existing = paths.stream().filter(path -> Files.exists(path, NOFOLLOW_LINKS)).map(Path::toString).distinct().collect(toImmutableList());
        if (existing.isEmpty()) {
            return OptionalLong.of(0);
        }
        Path output = null;
        Process process = null;
        try {
            // du prints a line per path, so the output goes to a file rather than a pipe that could fill and stall it.
            output = Files.createTempFile("shifting-du", ".txt");
            process = new ProcessBuilder(ImmutableList.<String>builder().add("/usr/sbin/taskpolicy", "-c", "utility", "/usr/bin/du", "-skc").addAll(existing).build())
                    .redirectInput(ProcessBuilder.Redirect.from(Path.of("/dev/null").toFile()))
                    .redirectOutput(output.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            if (!process.waitFor(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                return OptionalLong.empty();
            }
            // du exits 1 when it could not read some files; its total still counts everything it could.
            List<String> lines = Files.readAllLines(output);
            Matcher total = TOTAL.matcher(lines.isEmpty() ? "" : lines.getLast());
            return total.matches() ? OptionalLong.of(Long.parseLong(total.group(1)) * 1024) : OptionalLong.empty();
        }
        catch (IOException failure) {
            return OptionalLong.empty();
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return OptionalLong.empty();
        }
        finally {
            if (process != null) {
                process.destroyForcibly();
            }
            if (output != null) {
                try {
                    Files.deleteIfExists(output);
                }
                catch (IOException ignored) {
                    // A leftover temporary file is harmless.
                }
            }
        }
    }
}
