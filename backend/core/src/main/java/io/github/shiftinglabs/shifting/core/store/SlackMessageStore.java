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
package io.github.shiftinglabs.shifting.core.store;

import io.github.shiftinglabs.shifting.core.domain.SlackMessage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface SlackMessageStore
{
    /** Keeps the messages not kept yet; one already kept keeps its first-seen time and kind. */
    void saveNew(List<SlackMessage> messages);

    /** Every kept message first seen at or after {@code since}, oldest first. */
    List<SlackMessage> since(Instant since);

    void deleteBefore(Instant firstSeen);

    /** Drops every message one Slack workspace's server found, when that workspace is removed. */
    void deleteServer(String serverId);

    /** A kept message as Slack says it was edited; one never kept stays unkept. */
    void edit(String channelId, String ts, String text, Optional<String> blocks);

    /** Forgets a message deleted in Slack. */
    void delete(String channelId, String ts);

    /** The Slack workspace's server that first found a message kept from the channel, which its replies go through. */
    Optional<String> serverId(String channelId);
}
