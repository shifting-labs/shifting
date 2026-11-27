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
package io.github.shiftinglabs.shifting.core.domain;

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

public final class Checks
{
    private static final Pattern SHA = Pattern.compile("(?:[0-9a-f]{40}|[0-9a-f]{64})");

    private Checks() {}

    public static String checkText(String value, String name)
    {
        checkArgument(value != null && !value.isBlank(), name + " is blank");
        return value;
    }

    public static String checkText(String value, String name, int maximumLength)
    {
        checkText(value, name);
        checkArgument(value.length() <= maximumLength, name + " exceeds " + maximumLength + " characters");
        return value;
    }

    public static Optional<String> checkOptionalText(Optional<String> value, String name)
    {
        requireNonNull(value, name + " is null");
        value.ifPresent(text -> checkText(text, name));
        return value;
    }

    public static List<String> normalizeNames(List<String> values, String name)
    {
        requireNonNull(values, name + " is null");
        return values.stream().map(value -> checkText(value, name).trim()).distinct().collect(ImmutableList.toImmutableList());
    }

    public static Optional<String> checkOptionalText(Optional<String> value, String name, int maximumLength)
    {
        requireNonNull(value, name + " is null");
        value.ifPresent(text -> checkText(text, name, maximumLength));
        return value;
    }

    /**
     * A path inside the repository, also safe as a Git argument: not absolute or option-like, without backslashes or control
     * characters, and without empty, {@code .} or {@code ..} segments. A trailing {@code /} marks a directory.
     */
    public static String checkRelativePath(String path, String name, int maximumLength)
    {
        checkText(path, name, maximumLength);
        checkArgument(!path.startsWith("/") && !path.startsWith("-") && !path.contains("\\") && path.chars().noneMatch(Character::isISOControl),
                "%s %s must be relative to the repository root", name, path);
        List<String> segments = Splitter.on('/').splitToList(path.endsWith("/") ? path.substring(0, path.length() - 1) : path);
        checkArgument(segments.stream().noneMatch(segment -> segment.equals(".") || segment.equals("..")), "%s %s must not contain . or ..", name, path);
        checkArgument(segments.stream().noneMatch(String::isEmpty), "%s %s must not contain empty segments", name, path);
        return path;
    }

    /** Whether the value is a full SHA-1 or SHA-256 Git object ID in lowercase hex. */
    public static boolean isSha(String value)
    {
        return SHA.matcher(value).matches();
    }

    public static String checkSha(String value, String name)
    {
        requireNonNull(value, name + " is null");
        checkArgument(isSha(value), name + " is not a full Git SHA");
        return value;
    }

    /** Git's default seven-character short form, for messages and prompts that name a commit. */
    public static String abbreviate(String sha)
    {
        return sha.substring(0, Math.min(7, sha.length()));
    }

    public static Optional<String> checkOptionalSha(Optional<String> value, String name)
    {
        requireNonNull(value, name + " is null");
        value.ifPresent(sha -> checkSha(sha, name));
        return value;
    }
}
