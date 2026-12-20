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
package io.github.shiftinglabs.shifting.app.agent;

import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** A file attached to a task, such as a web page's text or one the user picked, under the name it gets in the task's folder. */
public record TaskFile(String name, byte[] bytes)
{
    public static final int MAX_BYTES = 20 * 1024 * 1024;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9._-]{0,98}[A-Za-z0-9_-])?");

    public TaskFile
    {
        requireNonNull(name, "name is null");
        requireNonNull(bytes, "bytes is null");
        checkArgument(NAME.matcher(name).matches(), "A file name is letters, digits, dots, dashes and underscores, starting with a letter or digit");
        checkArgument(bytes.length <= MAX_BYTES, "%s must be 20 MB or less", name);
    }
}
