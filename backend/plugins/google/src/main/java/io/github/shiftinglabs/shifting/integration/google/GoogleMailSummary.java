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

import java.time.Instant;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** A message as a list row shows it. */
public record GoogleMailSummary(String id, String threadId, GoogleMailAddress from, String subject, String snippet, Optional<Instant> date,
        boolean unread, boolean starred, boolean attachments)
{
    public GoogleMailSummary
    {
        requireNonNull(id, "id is null");
        requireNonNull(threadId, "threadId is null");
        requireNonNull(from, "from is null");
        requireNonNull(subject, "subject is null");
        requireNonNull(snippet, "snippet is null");
        requireNonNull(date, "date is null");
    }
}
