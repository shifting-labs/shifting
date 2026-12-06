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
package io.github.shiftinglabs.shifting.integration.google;

import com.google.common.collect.ImmutableList;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * A message as the reader shows it.
 *
 * @param html the HTML part as the sender wrote it; the app renders it in a sandbox with remote images off
 * @param text the plain-text part, or text Shifting took from the HTML; {@code quoted} is the history it cites, folded on screen
 */
public record GoogleMessage(String id, String threadId, GoogleMailAddress from, List<GoogleMailAddress> to, List<GoogleMailAddress> cc,
        List<GoogleMailAddress> replyTo, String subject, Optional<Instant> date, Optional<String> html, String text, String quoted,
        List<GoogleAttachment> attachments, boolean starred)
{
    public GoogleMessage
    {
        requireNonNull(id, "id is null");
        requireNonNull(threadId, "threadId is null");
        requireNonNull(from, "from is null");
        to = ImmutableList.copyOf(to);
        cc = ImmutableList.copyOf(cc);
        replyTo = ImmutableList.copyOf(replyTo);
        requireNonNull(subject, "subject is null");
        requireNonNull(date, "date is null");
        requireNonNull(html, "html is null");
        requireNonNull(text, "text is null");
        requireNonNull(quoted, "quoted is null");
        attachments = ImmutableList.copyOf(attachments);
    }
}
