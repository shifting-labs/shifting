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

import com.google.common.base.Utf8;

import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** A web page's text a person attached to a task, kept as a file in its worktree under a plain name. */
public record PageText(String name, String text)
{
    /** The most a page's text may hold, in UTF-8 bytes. */
    public static final int MAX_BYTES = 20 * 1024 * 1024;
    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,62}\\.txt");

    public PageText
    {
        requireNonNull(name, "name is null");
        requireNonNull(text, "text is null");
        checkArgument(NAME.matcher(name).matches(), "A page's file name is lower-case letters, digits and dashes, ending in .txt");
        checkArgument(Utf8.encodedLength(text) <= MAX_BYTES, "A page's text must be under 20 MB");
    }
}
