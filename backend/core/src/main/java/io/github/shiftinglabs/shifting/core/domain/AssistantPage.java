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

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * A web page a question in the browser was about, as much of it as Shifting read. The page wrote its title and text, so both are data.
 *
 * @param url its address, without the one-time codes and tokens history leaves out
 * @param title its title, empty when it set none
 * @param read how much of it was read, or why only its address went
 * @param text the visible text read, which the conversation's view and history leave out
 * @param stopsAt the last heading of the part read, when a long page was cut
 */
public record AssistantPage(String url, String title, Read read, Optional<String> text, Optional<String> stopsAt)
{
    public static final int MAXIMUM_TEXT = 32_000;

    public enum Read
    {
        WHOLE, PART, LEFT_OUT, SIGN_IN, PDF, NOT_LOADED;

        /** Whether text was read; every other way sends the address alone. */
        public boolean read()
        {
            return this == WHOLE || this == PART;
        }
    }

    public AssistantPage
    {
        checkText(url, "url", 2048);
        checkArgument(url.startsWith("https://") || url.startsWith("http://"), "url is not a web address");
        requireNonNull(title, "title is null");
        checkArgument(title.length() <= 500, "title is too long");
        requireNonNull(read, "read is null");
        checkOptionalText(text, "text", MAXIMUM_TEXT);
        checkArgument(text.isEmpty() || read.read(), "only a page that was read carries text");
        checkOptionalText(stopsAt, "stopsAt", 300);
        checkArgument(stopsAt.isEmpty() || read == Read.PART, "only a cut page stops at a heading");
    }

    public AssistantPage withoutText()
    {
        return new AssistantPage(url, title, read, Optional.empty(), stopsAt);
    }
}
