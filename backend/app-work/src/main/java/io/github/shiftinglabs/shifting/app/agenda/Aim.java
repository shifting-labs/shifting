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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;

/**
 * An area the user wants to get better at, in their own words. It holds no work of its own: Today favors changes in the area and shows how
 * much of it the user knows.
 *
 * @param area the area's key, such as "owner/repo:plugin/storage", or the repository for all of it
 * @param parts what there is to know, each a few of the area's files; none when the user keeps only the words
 */
public record Aim(String area, String sentence, List<Part> parts)
{
    public static final int AIMS = 3;
    static final int PARTS = 12;
    static final int NAME_CHARACTERS = 40;
    private static final int SENTENCE_CHARACTERS = 120;
    private static final Pattern PUNCTUATION = Pattern.compile("[^\\p{L}\\p{N}/]");

    public Aim
    {
        checkText(area, "area");
        checkText(sentence, "sentence");
        sentence = sentence.strip();
        checkArgument(sentence.length() <= SENTENCE_CHARACTERS, "An aim is at most %s characters", SENTENCE_CHARACTERS);
        parts = parts == null ? ImmutableList.of() : ImmutableList.copyOf(parts);
        checkArgument(parts.size() <= PARTS, "An aim has at most %s parts", PARTS);
    }

    String repository()
    {
        return area.contains(":") ? area.substring(0, area.indexOf(':')) : area;
    }

    /** Whether a changed file of the aim's repository lies in its area. */
    boolean holds(String path)
    {
        return folder(area).map(folder -> ("/" + path).contains("/" + folder + "/")).orElse(true);
    }

    /** Whether a pick is about the area. */
    boolean holds(Optional<String> pickArea)
    {
        return pickArea.filter(key -> key.equals(area) || key.startsWith(area + ":")).isPresent();
    }

    private static Optional<String> folder(String area)
    {
        return area.contains(":") ? Optional.of(area.substring(area.indexOf(':') + 1)) : Optional.empty();
    }

    /**
     * One thing to know.
     *
     * @param paths what a file's path says when it belongs here: a folder, or a piece of a file's name, whatever its case and separators
     */
    public record Part(String name, List<String> paths)
    {
        public Part
        {
            checkText(name, "name");
            name = name.strip();
            checkArgument(name.length() <= NAME_CHARACTERS, "A part's name is at most %s characters", NAME_CHARACTERS);
            // A part the user names covers the files named like it.
            paths = paths == null || paths.isEmpty() ? ImmutableList.of(name) : ImmutableList.copyOf(paths);
        }

        boolean covers(List<String> files)
        {
            return coversPlain(files.stream().map(Aim::plain).collect(toImmutableList()));
        }

        /** The same for files already made {@link Aim#plain}, for a caller that asks many parts about them. */
        boolean coversPlain(List<String> files)
        {
            return paths.stream().map(Aim::plain).filter(text -> !text.isEmpty()).anyMatch(text -> files.stream().anyMatch(file -> file.contains(text)));
        }

        /** Whether a title says the part's name in full words. */
        boolean namedIn(String title)
        {
            return words(title).contains(words(name));
        }

        private static String words(String text)
        {
            return " " + text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip() + " ";
        }
    }

    /** A path or a name as parts compare it, so "Sort order" finds SortOrder.java and sort-order/. */
    static String plain(String text)
    {
        return PUNCTUATION.matcher(text.toLowerCase(Locale.ROOT)).replaceAll("");
    }
}
