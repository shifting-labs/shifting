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
package io.github.shiftinglabs.shifting.agent.core;

import java.util.regex.Pattern;

/**
 * The user's own words in a message Shifting sends for them. A private note, a question about a finding and a message that shares a talk
 * begin with what their agent reads first, whose rules say things the user did not. Only the words after it may show as the user's, or
 * count as their request.
 */
public final class SentWords
{
    private static final Pattern READ_FIRST = Pattern.compile(
            "^Private (?:local review comment|learning discussion|review finding|shared talk) \\S+\\.\\n.*?\\n\\nUser comment:\\n", Pattern.DOTALL);

    private SentWords() {}

    public static String of(String text)
    {
        return READ_FIRST.matcher(text).replaceFirst("");
    }
}
