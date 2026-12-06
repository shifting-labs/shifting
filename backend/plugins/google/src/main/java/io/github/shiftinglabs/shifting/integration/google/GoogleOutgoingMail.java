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

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * Mail the user reviewed and chose to send.
 *
 * @param inReplyTo the message this answers; the mail joins its thread
 * @param forwarding the message whose attachments travel with this one
 */
public record GoogleOutgoingMail(List<String> to, List<String> cc, String subject, String body, Optional<String> inReplyTo, Optional<String> forwarding)
{
    public GoogleOutgoingMail
    {
        to = ImmutableList.copyOf(to);
        cc = ImmutableList.copyOf(cc);
        requireNonNull(subject, "subject is null");
        requireNonNull(body, "body is null");
        requireNonNull(inReplyTo, "inReplyTo is null");
        requireNonNull(forwarding, "forwarding is null");
        checkArgument(inReplyTo.isEmpty() || forwarding.isEmpty(), "A message is a reply or a forward, not both.");
    }
}
