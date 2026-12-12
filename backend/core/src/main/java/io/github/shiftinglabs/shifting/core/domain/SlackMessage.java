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

import java.time.Instant;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * One Slack message the reader found, in the sender's exact words. Authors' emails are never kept.
 *
 * @param serverId the Slack workspace it is in: its team id for a message read from a Slack group, or the Slack MCP server that found it
 * @param channelName the channel as Slack names it, such as {@code #release}, or {@code DM}
 * @param ts Slack's id for the message within its channel
 * @param threadTs the thread's first message, for a reply in a thread
 * @param kind why the reader kept it
 * @param group the group handle a {@link Kind#GROUP} message mentions
 * @param firstSeen when the reader first found it
 * @param blocks Slack's own structure of the message as JSON (its blocks, files and attachments), for a message read from a Slack group's page
 */
public record SlackMessage(String serverId, String channelId, String channelName, String ts, Optional<String> threadTs, String authorId, String authorName, String text,
        String permalink, Kind kind, Optional<String> group, Instant firstSeen, Optional<String> blocks)
{
    public enum Kind
    {
        /** It mentions the user. */
        MENTION,
        /** It mentions a group handle the user said means them. */
        GROUP,
        /** A direct or group DM to the user. */
        DM,
        /** Someone else's reply in a thread the user started or replied in. */
        THREAD,
        /** A message in a channel the user reads whole. */
        CHANNEL,
        /** A message in a channel the user catches up on, on the days they chose. */
        CATCHUP,
        /** The user's own message, which answers what came before it in the same thread or DM. */
        OWN
    }

    public SlackMessage
    {
        requireNonNull(serverId, "serverId is null");
        requireNonNull(channelId, "channelId is null");
        requireNonNull(channelName, "channelName is null");
        requireNonNull(ts, "ts is null");
        requireNonNull(threadTs, "threadTs is null");
        requireNonNull(authorId, "authorId is null");
        requireNonNull(authorName, "authorName is null");
        requireNonNull(text, "text is null");
        requireNonNull(permalink, "permalink is null");
        requireNonNull(kind, "kind is null");
        requireNonNull(group, "group is null");
        requireNonNull(firstSeen, "firstSeen is null");
        requireNonNull(blocks, "blocks is null");
    }

    /** The thread it belongs to: its thread's first message, or itself. */
    public String threadRoot()
    {
        return threadTs.orElse(ts);
    }
}
