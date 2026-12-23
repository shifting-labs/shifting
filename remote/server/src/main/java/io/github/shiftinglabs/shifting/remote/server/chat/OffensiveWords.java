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
package io.github.shiftinglabs.shifting.remote.server.chat;

import com.google.common.base.Splitter;
import com.google.common.io.Resources;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Slurs and sexual words, for apps to cover what someone who isn't a friend wrote. ponytail: English, whole words as they're spelled in the
 * list, with or without an s; insults made of plain words are for reports.
 */
final class OffensiveWords
{
    private static final Pattern WORDS = read();

    private OffensiveWords() {}

    static boolean in(String text)
    {
        return WORDS.matcher(text).find();
    }

    private static Pattern read()
    {
        try {
            String list = Resources.toString(Resources.getResource("offensive-words.txt"), StandardCharsets.UTF_8);
            return Pattern.compile("\\b(?:" + String.join("|", Splitter.on('\n').omitEmptyStrings().split(list)) + ")s?\\b", Pattern.CASE_INSENSITIVE);
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }
}
