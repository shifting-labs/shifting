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
package io.github.shiftinglabs.shifting.app.service.ai;

import com.google.common.collect.ImmutableSet;

import java.util.List;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * Whether new words for a comment keep what can be compared: its code blocks, suggestions included, the code it names, and its links,
 * mentions and references, with none added. Whether they still ask for the same thing is for the user to read.
 */
final class RewordedComment
{
    private static final Pattern BLOCK = Pattern.compile("^[ \\t]*(`{3,}|~{3,})[^\\n]*\\n.*?^[ \\t]*\\1[`~]*[ \\t]*$", Pattern.MULTILINE | Pattern.DOTALL);
    private static final Pattern CODE = Pattern.compile("`([^`\\n]+)`");
    private static final Pattern NAMED = Pattern.compile("https?://[^\\s<>\\[\\]()`]+|(?<![\\w`./@])@\\w[\\w./-]*|(?<![\\w&])#\\d+");
    // Names read as code without backticks too: a call, snake case, or a capital inside a word.
    private static final Pattern IDENTIFIER = Pattern.compile("\\w+(?:[.#]\\w+)*\\(\\)|\\w*[a-z0-9][A-Z]\\w*|\\w+_\\w+");

    private RewordedComment() {}

    static boolean keeps(String comment, String reworded)
    {
        String before = BLOCK.matcher(comment).replaceAll(" ");
        String after = BLOCK.matcher(reworded).replaceAll(" ");
        return blocks(comment).equals(blocks(reworded))
                && named(before).equals(named(after))
                && code(before).stream().allMatch(after::contains)
                && code(after).stream().allMatch(comment::contains)
                && IDENTIFIER.matcher(after).results().map(MatchResult::group).allMatch(comment::contains);
    }

    private static List<String> blocks(String text)
    {
        return BLOCK.matcher(text).results().map(block -> block.group().strip()).toList();
    }

    private static Set<String> code(String text)
    {
        return CODE.matcher(text).results().map(span -> span.group(1).strip()).collect(ImmutableSet.toImmutableSet());
    }

    // A full stop after a link or a name ends the sentence, not the link.
    private static Set<String> named(String text)
    {
        return NAMED.matcher(text).results().map(match -> match.group().replaceAll("[.,;:!?/-]+$", "")).collect(ImmutableSet.toImmutableSet());
    }
}
