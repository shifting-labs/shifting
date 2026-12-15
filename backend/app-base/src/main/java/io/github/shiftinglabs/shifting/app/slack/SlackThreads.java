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
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * The Slack thread a card stands for. The desktop reads it in the Slack group's page when the card comes up and hands a copy here for
 * Polish, Draft a reply and the rest; the copy lasts while the user works on the card.
 */
@Service
public class SlackThreads
{
    private static final Duration KEPT = Duration.ofHours(1);
    private static final Pattern GROUP_TEAM = Pattern.compile("[TE][A-Z0-9]{1,31}");

    private final SlackMessageStore messages;
    private final SlackCards cards;
    private final Clock clock;
    private final Map<String, Read> given = new ConcurrentHashMap<>();

    private record Read(Instant at, SlackThread thread) {}

    public SlackThreads(SlackMessageStore messages, SlackCards cards, Clock clock)
    {
        this.messages = requireNonNull(messages, "messages is null");
        this.cards = requireNonNull(cards, "cards is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** The thread whose first message is {@code threadTs}, in the Slack workspace that found its card. */
    public SlackThread read(String channelId, String threadTs)
    {
        return read(messages.serverId(channelId).orElseThrow(() -> new IllegalArgumentException("This Slack conversation is not on Home")), channelId, threadTs);
    }

    /** The conversation a card's key names: its thread, or a channel's catch-up, which has no thread and is its card's messages on Home. */
    public SlackThread ofCard(String card)
    {
        checkArgument(SlackCards.isKey(card), "That is not a Slack card");
        String[] key = card.split(":");
        if (!key[2].equals("catchup")) {
            return read(key[1], key[2]);
        }
        return cards.cards().stream().filter(found -> found.key().equals(card)).findFirst()
                .map(found -> new SlackThread(found.channelId(), found.posts().stream()
                        .map(post -> new SlackThread.Post(post.ts(), post.authorId(), post.authorName(), post.text())).collect(toImmutableList())))
                .orElseThrow(() -> new IllegalArgumentException("This catch-up is not on Home"));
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

    /** The thread in one Slack group's workspace, as the desktop last handed it over. */
    public SlackThread read(String team, String channelId, String threadTs)
    {
        checkArgument(GROUP_TEAM.matcher(team).matches(), "Unknown Slack workspace");
        checkArgument(channelId.matches("[A-Z0-9]{1,32}") && threadTs.matches("\\d{1,16}\\.\\d{1,8}"), "Unknown Slack thread");
        Read read = given.get(team + ":" + channelId + ":" + threadTs);
        if (read == null || read.at().isBefore(clock.instant().minus(KEPT))) {
            throw new AgentUnavailableException("Open the card again so Shifting reads its thread from its Slack page");
        }
        return read.thread();
    }
}
