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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.service.settings.JsonSettings;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * The Slack channels the user added to Shifting, one list per Slack workspace, and what is in one: read through the workspace's agent when
 * the user opens it, and kept for two minutes. Slack lists the user's channels for the picker; Shifting keeps only the ones they add.
 */
@Service
public class SlackChannels
{
    private static final String ADDED_KEY = "slack.channels.";
    private static final String LIST = "slack_list_user_channels";
    private static final String READ = "slack_read_channel";
    private static final ObjectMapper JSON = JsonContracts.mapper();
    private static final Duration LIMIT = Duration.ofMinutes(2);
    private static final Duration FRESH = Duration.ofMinutes(2);
    private static final int PAGE = 30;
    private static final int MAX_ADDED = 30;
    private static final Pattern NAME = Pattern.compile("(?m)^### (.+)$");
    private static final Pattern FIELD = Pattern.compile("(?m)^- \\*\\*(ID|Type|Purpose|Archived):\\*\\* ?(.*)$");
    private static final Pattern CURSOR = Pattern.compile("cursor:? `([^`]+)`");

    private final SlackServer server;
    private final SlackTurns turns;
    private final AppSettingsStore settings;
    private final Clock clock;
    private final Map<String, List<Channel>> mine = new ConcurrentHashMap<>();
    private final Map<String, Read> recent = new ConcurrentHashMap<>();

    private record Read(Instant at, SlackChannelRead channel) {}

    public SlackChannels(SlackServer server, SlackTurns turns, AppSettingsStore settings, Clock clock)
    {
        this.server = requireNonNull(server, "server is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * One Slack channel.
     *
     * @param name as Slack names it, without the {@code #}
     * @param purpose what the channel says it is for; empty when it says nothing
     */
    public record Channel(String id, String name, boolean secret, String purpose)
    {
        public Channel
        {
            checkArgument(id.matches("[A-Z0-9]{1,32}"), "Unknown Slack channel");
            requireNonNull(name, "name is null");
            requireNonNull(purpose, "purpose is null");
        }
    }

    /** The channels the user added from one Slack workspace, in the order they added them. */
    public List<Channel> added(String serverId)
    {
        return ImmutableList.copyOf(JsonSettings.read(settings, JSON, ADDED_KEY + serverId, Channel[].class, new Channel[0]));
    }

    public List<Channel> saveAdded(String serverId, List<Channel> channels)
    {
        checkWorkspace(serverId);
        checkArgument(channels.size() <= MAX_ADDED, "Add at most %s channels", MAX_ADDED);
        checkArgument(channels.stream().map(Channel::id).distinct().count() == channels.size(), "A channel is added once");
        JsonSettings.write(settings, JSON, ADDED_KEY + serverId, ImmutableList.copyOf(channels));
        return added(serverId);
    }

    /** The channels the user is in, as Slack lists them for the picker; read once and kept until asked for fresh. */
    public List<Channel> mine(String serverId, boolean fresh)
    {
        checkWorkspace(serverId);
        if (!fresh && mine.containsKey(serverId)) {
            return mine.get(serverId);
        }
        String arguments = SlackResults.json(ImmutableMap.of("limit", 200, "exclude_archived", true, "types", "public_channel,private_channel"));
        String result = turns.run(ImmutableList.of(serverId), ImmutableSet.of(LIST), "Call " + LIST + " once with exactly these arguments:\n" + arguments, LIMIT)
                .getFirst().text();
        List<Channel> channels = list(result);
        mine.put(serverId, channels);
        return channels;
    }

    /** The newest messages in one channel, oldest first, or the ones before {@code cursor}; the first page is kept two minutes. */
    public SlackChannelRead read(String serverId, String channelId, Optional<String> cursor, boolean fresh)
    {
        checkWorkspace(serverId);
        checkArgument(channelId.matches("[A-Z0-9]{1,32}"), "Unknown Slack channel");
        Instant now = clock.instant();
        String key = serverId + ":" + channelId;
        Read read = recent.get(key);
        if (cursor.isEmpty() && !fresh && read != null && read.at().isAfter(now.minus(FRESH))) {
            return read.channel();
        }
        ImmutableMap.Builder<String, Object> arguments = ImmutableMap.<String, Object>builder().put("channel_id", channelId).put("limit", PAGE);
        cursor.ifPresent(value -> arguments.put("cursor", value));
        String result = turns.run(ImmutableList.of(serverId), ImmutableSet.of(READ), "Call " + READ + " once with exactly these arguments:\n"
                + SlackResults.json(arguments.buildOrThrow()), LIMIT).getFirst().text();
        SlackChannelRead channel = SlackChannelRead.parse(channelId, result, now).orElseThrow(() -> new AgentUnavailableException("Slack did not return the channel. Try again."));
        if (cursor.isEmpty()) {
            recent.values().removeIf(old -> old.at().isBefore(now.minus(FRESH)));
            recent.put(key, new Read(now, channel));
        }
        return channel;
    }

    /** Drops what was kept for a Slack workspace that is removed. */
    public void forget(String serverId)
    {
        settings.delete(ADDED_KEY + serverId);
        mine.remove(serverId);
        recent.keySet().removeIf(key -> key.startsWith(serverId + ":"));
    }

    /** The channels in {@code slack_list_user_channels}'s answer: one {@code ### #name} block each, with its fields as a list. */
    static List<Channel> list(String result)
    {
        String body = SlackResults.body(result, "result");
        Matcher names = NAME.matcher(body);
        ImmutableList.Builder<Channel> channels = ImmutableList.builder();
        List<int[]> starts = names.results().map(match -> new int[] {match.start(), match.end()}).toList();
        for (int index = 0; index < starts.size(); index++) {
            String name = body.substring(starts.get(index)[0] + 4, starts.get(index)[1]).strip();
            String block = body.substring(starts.get(index)[1], index + 1 < starts.size() ? starts.get(index + 1)[0] : body.length());
            Map<String, String> fields = FIELD.matcher(block).results()
                    .collect(ImmutableMap.toImmutableMap(match -> match.group(1), match -> match.group(2).strip(), (first, _) -> first));
            String id = fields.getOrDefault("ID", "");
            if (!id.matches("[A-Z0-9]{1,32}") || fields.getOrDefault("Archived", "No").equals("Yes")) {
                continue;
            }
            channels.add(new Channel(id, name.startsWith("#") ? name.substring(1) : name, fields.getOrDefault("Type", "").startsWith("Private"),
                    fields.getOrDefault("Purpose", "")));
        }
        return channels.build();
    }

    /** The cursor Slack gives for the page after this one, if there is one. */
    static Optional<String> cursor(String result)
    {
        return Arrays.stream(new String[] {SlackResults.body(result, "pagination_info"), result})
                .map(CURSOR::matcher)
                .filter(Matcher::find)
                .map(match -> match.group(1))
                .findFirst();
    }

    private void checkWorkspace(String serverId)
    {
        checkArgument(server.ids().contains(serverId), "Unknown Slack workspace");
    }
}
