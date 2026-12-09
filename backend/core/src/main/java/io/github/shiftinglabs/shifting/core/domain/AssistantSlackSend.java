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
import static java.util.Objects.requireNonNull;

/**
 * Where a Slack message the Assistant offered would go, which only the user's Send posts.
 *
 * @param serverId the Slack workspace's server it would be posted through
 * @param channelId a channel, DM, or a person's user id for a new DM
 * @param threadTs the thread it would answer, if any
 * @param to who it goes to, as the card names them, such as {@code #release} or {@code Priya}
 */
public record AssistantSlackSend(String serverId, String channelId, Optional<String> threadTs, String to)
{
    public AssistantSlackSend
    {
        requireNonNull(serverId, "serverId is null");
        checkArgument(requireNonNull(channelId, "channelId is null").matches("[A-Z0-9]{1,32}"), "Unknown Slack channel or person: %s", channelId);
        requireNonNull(threadTs, "threadTs is null").ifPresent(ts -> checkArgument(ts.matches("\\d{1,16}\\.\\d{1,8}"), "Unknown Slack thread: %s", ts));
        requireNonNull(to, "to is null");
        checkArgument(!to.isBlank() && to.length() <= 200, "Name who the message goes to");
    }
}
