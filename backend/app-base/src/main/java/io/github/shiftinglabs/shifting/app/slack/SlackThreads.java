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
package io.github.shiftinglabs.shifting.app.slack;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.core.store.SlackMessageStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * Reads the Slack thread a card stands for when the card comes up, since Slack's search returns no replies. Each read is a short agent
 * turn, so a thread read a moment ago is reused. A Slack group's thread is read by the desktop in the group's page, which hands a copy
 * here for the features that need its words.
 */
@Service
public class SlackThreads
{
    private static final Duration LIMIT = Duration.ofMinutes(2);
    private static final Duration FRESH = Duration.ofMinutes(2);
    // A card's thread is read again each time it comes up; a copy lasts while the user works on the card.
    private static final Duration KEPT = Duration.ofHours(1);
    private static final Pattern GROUP_TEAM = Pattern.compile("[TE][A-Z0-9]{1,31}");

    private final SlackTurns turns;
    private final SlackMessageStore messages;
    private final Clock clock;
    private final Map<String, Read> recent = new ConcurrentHashMap<>();
    private final Map<String, Read> given = new ConcurrentHashMap<>();

    private record Read(Instant at, SlackThread thread) {}

    public SlackThreads(SlackTurns turns, SlackMessageStore messages, Clock clock)
    {
        this.turns = requireNonNull(turns, "turns is null");
        this.messages = requireNonNull(messages, "messages is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** The thread whose first message is {@code threadTs}, with every reply, read through the Slack workspace that found its card. */
    public SlackThread read(String channelId, String threadTs)
    {
        return read(messages.serverId(channelId).orElseThrow(() -> new IllegalArgumentException("This Slack conversation is not on Home")), channelId, threadTs);
    }

    /** Keeps a Slack group's thread as the desktop read it from the group's page. */
    public void given(String team, SlackThread thread, String threadTs)
    {
        checkArgument(GROUP_TEAM.matcher(team).matches(), "Unknown Slack workspace");
        checkArgument(thread.channelId().matches("[A-Z0-9]{1,32}") && threadTs.matches("\\d{1,16}\\.\\d{1,8}"), "Unknown Slack thread");
        Instant now = clock.instant();
        given.values().removeIf(old -> old.at().isBefore(now.minus(KEPT)));
        given.put(team + ":" + thread.channelId() + ":" + threadTs, new Read(now, thread));
    }

    /** The thread, read through one Slack workspace, as for a thread in a channel the user added there. */
    public SlackThread read(String serverId, String channelId, String threadTs)
    {
        checkArgument(channelId.matches("[A-Z0-9]{1,32}") && threadTs.matches("\\d{1,16}\\.\\d{1,8}"), "Unknown Slack thread");
        Instant now = clock.instant();
        if (GROUP_TEAM.matcher(serverId).matches()) {
            Read read = given.get(serverId + ":" + channelId + ":" + threadTs);
            if (read == null || read.at().isBefore(now.minus(KEPT))) {
                throw new AgentUnavailableException("Open the card again so Shifting reads its thread from the Slack group");
            }
            return read.thread();
        }
        String key = channelId + ":" + threadTs;
        Read read = recent.get(key);
        if (read != null && read.at().isAfter(now.minus(FRESH))) {
            return read.thread();
        }
        String arguments = SlackResults.json(ImmutableMap.of("channel_id", channelId, "message_ts", threadTs, "limit", 200));
        String result = turns.run(ImmutableList.of(serverId), ImmutableSet.of("slack_read_thread"), "Call slack_read_thread once with exactly these arguments:\n" + arguments,
                LIMIT).getFirst().text();
        SlackThread thread = SlackThread.parse(channelId, result).orElseThrow(() -> new AgentUnavailableException("Slack did not return the thread. Try again."));
        recent.values().removeIf(old -> old.at().isBefore(now.minus(FRESH)));
        recent.put(key, new Read(now, thread));
        return thread;
    }
}
