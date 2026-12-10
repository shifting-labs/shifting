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

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.shiftinglabs.shifting.core.context.ContextLimits;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Text cut to a budget without splitting a code point: UTF-8 excerpts for context metadata and source previews, and
 * {@link String#length()} cuts for labels, stored messages and prompt lines, whose validators count the same units.
 * Complete note bodies are deferred instead.
 */
public final class ContextText
{
    public static final int PAGE_CHARACTERS = 12_000;

    private ContextText() {}

    /** Writes a page with UTF-16 offsets that can be passed directly to the next request. */
    public static void putPage(ObjectNode page, String text, int start)
    {
        checkArgument(start >= 0 && start <= text.length(), "offset exceeds this section's length");
        checkArgument(start == 0 || start == text.length() || !Character.isLowSurrogate(text.charAt(start)), "offset splits a character");
        int end = (int) Math.min(text.length(), (long) start + PAGE_CHARACTERS);
        if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        page.put("offset", start).put("totalCharacters", text.length()).put("text", text.substring(start, end));
        if (end < text.length()) {
            page.put("nextOffset", end);
        }
        else {
            page.putNull("nextOffset");
        }
    }

    public static String excerpt(String text, int maximumBytes)
    {
        checkArgument(maximumBytes >= 3, "Excerpt budget must include its truncation marker");
        if (ContextLimits.bytes(text) <= maximumBytes) {
            return text;
        }
        return prefix(text, maximumBytes - 3) + "…";
    }

    /** {@link #excerpt} of the text as one line, its whitespace runs collapsed to single spaces. */
    public static String lineExcerpt(String text, int maximumBytes)
    {
        return excerpt(oneLine(text), maximumBytes);
    }

    /** {@link #ellipsize} of the text as one line, its whitespace runs collapsed to single spaces. */
    public static String clip(String text, int maximumLength)
    {
        return ellipsize(oneLine(text), maximumLength);
    }

    /** The text, or its cut ending in an ellipsis that counts toward the length; whitespace before the ellipsis is dropped. */
    public static String ellipsize(String text, int maximumLength)
    {
        return text.length() <= maximumLength ? text : cut(text, maximumLength - 1).stripTrailing() + "…";
    }

    /** The text, or its first {@code maximumLength} chars, one fewer where the cut would split a surrogate pair. */
    public static String cut(String text, int maximumLength)
    {
        if (text.length() <= maximumLength) {
            return text;
        }
        boolean splitsPair = maximumLength > 0 && Character.isSurrogatePair(text.charAt(maximumLength - 1), text.charAt(maximumLength));
        return text.substring(0, splitsPair ? maximumLength - 1 : maximumLength);
    }

    /** Models may wrap an otherwise complete JSON response in a Markdown code fence. */
    public static String unfence(String answer)
    {
        String text = answer.strip();
        int newline = text.indexOf('\n');
        return text.startsWith("```") && text.endsWith("```") && newline > 0 && newline < text.length() - 3
                ? text.substring(newline + 1, text.length() - 3).strip() : text;
    }

    /** Returns only source characters, without adding an excerpt marker to retained evidence. */
    public static String prefix(String text, int maximumBytes)
    {
        checkArgument(maximumBytes >= 0, "Prefix budget must not be negative");
        // Measuring first keeps the fast path and rejects an unpaired surrogate instead of cutting before it.
        if (ContextLimits.bytes(text) <= maximumBytes) {
            return text;
        }
        return ContextLimits.utf8Prefix(text, maximumBytes);
    }

    public static String oneLine(String text)
    {
        return text.strip().replaceAll("\\s+", " ");
    }
}
