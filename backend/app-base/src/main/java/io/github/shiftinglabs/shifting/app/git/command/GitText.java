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
package io.github.shiftinglabs.shifting.app.git.command;

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Lists;
import com.google.common.primitives.Longs;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;

/**
 * Reads what Git prints of commits and files. Anybody can write a commit, with any character, name or date in it, and one commit must
 * neither take a whole list down nor add a made-up entry to it.
 */
public final class GitText
{
    /** The end of the year 9999, the last one that every reader of a date takes. */
    private static final long LAST_SECOND = 253_402_300_799L;

    private GitText() {}

    /** The format of a {@code git log} for {@link #commits}: a NUL, the one character no commit can hold, stands before each field. */
    public static String format(String... fields)
    {
        return "--format=%x00" + String.join("%x00", fields);
    }

    /** The fields of each commit. The last one also has what Git prints after the format, such as a line break or the names of files. */
    public static List<List<String>> commits(String output, int fields)
    {
        List<String> values = Splitter.on('\0').splitToList(output);
        // What stands before the first commit is a warning, or, with no commit after it, something that is no list at all.
        checkState((values.size() - 1) % fields == 0 && (values.size() > 1 || output.isBlank()), "Git returned incomplete commits");
        return Lists.partition(values.subList(1, values.size()), fields);
    }

    /** A time that Git gives in seconds, as {@code %at} and {@code %ct} do: an ISO date can name a time zone that Java does not know. */
    public static Instant time(String seconds)
    {
        Long value = Longs.tryParse(seconds.strip());
        return value == null || value < 0 || value > LAST_SECOND ? Instant.EPOCH : Instant.ofEpochSecond(value);
    }

    /** Lines as Git counts them, without their line breaks. {@link String#lines} also ends one at a CR, so a line could bring others along. */
    public static List<String> lines(String output)
    {
        ImmutableList<String> lines = Stream.of(output.split("\n", -1)).map(line -> line.endsWith("\r") ? line.substring(0, line.length() - 1) : line)
                .collect(toImmutableList());
        return lines.getLast().isEmpty() ? lines.subList(0, lines.size() - 1) : lines;
    }
}
