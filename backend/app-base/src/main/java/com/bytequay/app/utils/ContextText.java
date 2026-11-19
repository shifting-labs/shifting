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
package com.bytequay.app.utils;

import com.bytequay.core.context.ContextLimits;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Text cut to a budget without splitting a code point: UTF-8 excerpts for context metadata and source previews, and
 * {@link String#length()} cuts for labels, stored messages and prompt lines, whose validators count the same units.
 * Complete note bodies are deferred instead.
 */
public final class ContextText
{
    private ContextText() {}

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
        if (ContextLimits.bytes(text) <= maximumBytes) {
            return text;
        }
        int end = 0;
        int bytes = 0;
        while (end < text.length()) {
            int codePoint = text.codePointAt(end);
            int width = codePoint <= 0x7F ? 1 : codePoint <= 0x7FF ? 2 : codePoint <= 0xFFFF ? 3 : 4;
            if (bytes + width > maximumBytes) {
                break;
            }
            bytes += width;
            end += Character.charCount(codePoint);
        }
        return text.substring(0, end);
    }

    private static String oneLine(String text)
    {
        return text.strip().replaceAll("\\s+", " ");
    }
}
