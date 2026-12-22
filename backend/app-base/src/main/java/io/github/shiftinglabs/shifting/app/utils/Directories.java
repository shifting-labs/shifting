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
import java.util.List;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

public final class Directories
{
    private Directories() {}

    /** What a folder holds; nothing when it is missing, unreadable or a link. */
    public static List<Path> children(Path directory)
    {
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) {
            return ImmutableList.of();
        }
        try (Stream<Path> children = Files.list(directory)) {
            return children.collect(toImmutableList());
        }
        catch (IOException unreadable) {
            return ImmutableList.of();
        }
    }
}
