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
package io.github.shiftinglabs.shifting.core.review;

import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Optional;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/** The part of a review comment or reply that is read as prose: what stands outside its fenced code. */
public final class CommentProse
{
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+(?:['’-][\\p{L}\\p{N}]+)*");

    private CommentProse() {}

    /** The text outside fenced code, or empty while a fence is left open, when what is code cannot be told. */
    public static Optional<String> outsideCode(String body)
    {
        StringBuilder prose = new StringBuilder();
        String fence = "";
        for (String line : body.lines().toList()) {
            String stripped = line.stripLeading();
            if (fence.isEmpty() && (stripped.startsWith("```") || stripped.startsWith("~~~"))) {
                fence = stripped.substring(0, 3);
            }
            else if (!fence.isEmpty() && stripped.startsWith(fence)) {
                fence = "";
            }
            else if (fence.isEmpty()) {
                prose.append(line).append('\n');
            }
        }
        return fence.isEmpty() ? Optional.of(prose.toString()) : Optional.empty();
    }

    public static List<String> words(String prose)
    {
        return WORD.matcher(prose).results().map(MatchResult::group).collect(ImmutableList.toImmutableList());
    }
}
