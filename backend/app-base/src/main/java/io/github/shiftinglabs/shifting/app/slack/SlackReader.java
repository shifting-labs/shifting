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
import com.google.common.collect.Maps;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.JsonSettings;
import io.github.shiftinglabs.shifting.core.domain.SlackMessage;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.SlackMessageStore;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * Finds the Slack messages that need the user: mentions of them and of their groups, and DMs, plus their own messages, which answer
 * what came before them. One turn makes every search; Shifting takes Slack's results from the turn's tool events, so a message is kept
 * in its sender's exact words.
 */
@Service
public class SlackReader
{
    private static final Logger log = LoggerFactory.getLogger(SlackReader.class);
    private static final ObjectMapper JSON = JsonContracts.mapper();
    private static final String CURSORS_KEY = "slack.reader.cursors.";
    static final String CHECKED_KEY = "slack.reader.checked";
    // The user's threads that are watched for others' replies: where they wrote in the last week, in at most this many channels each check.
    private static final Duration WATCH = Duration.ofDays(7);
    private static final int WATCHED_CHANNELS = 5;
    private static final String SEARCH = "slack_search_public_and_private";
    // Slack's search finds a message about a minute after it is sent, so each search starts a little before the newest it found.
    private static final Duration SEARCH_DELAY = Duration.ofMinutes(2);
    private static final Duration FIRST_LOOK = Duration.ofDays(1);
    private static final Duration KEEP = Duration.ofDays(30);
    private static final Duration LIMIT = Duration.ofMinutes(3);
    private static final int PAGE = 20;

    private final SlackAccount account;
    private final SlackTurns turns;
    private final SlackMessageStore messages;
    private final AppSettingsStore settings;
    private final AppSettingsService appSettings;
    private final Clock clock;

    public SlackReader(SlackAccount account, SlackTurns turns, SlackMessageStore messages, AppSettingsStore settings, AppSettingsService appSettings, Clock clock)
    {
        this.account = requireNonNull(account, "account is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.messages = requireNonNull(messages, "messages is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.appSettings = requireNonNull(appSettings, "appSettings is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** Every few minutes while the app is open, once Slack was ever signed in; each check is one agent turn on the user's subscription. */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT5M", scheduler = "backgroundJobScheduler")
    public void tick()
    {
        if (appSettings.inQuietHours()) {
            return;
        }
        try {
            if (!account.checked().isEmpty()) {
                read();
            }
        }
        catch (RuntimeException failure) {
            // Settings shows an ended sign-in; the next check tries again.
            log.info("Slack was not read: {}", failure.getMessage());
        }
    }

    /**
     * Reads every Slack workspace that is on and where Shifting knows who the user is, one turn per agent, and keeps what is new. A
     * workspace whose sign-in ended is left out of its turn and keeps its cursors for the next check; one agent failing leaves the others.
     *
     * @return how many messages the searches found, new or kept before
     */
    public synchronized int read()
    {
        Map<String, SlackProfile> profiles = account.checked();
        if (profiles.isEmpty()) {
            throw new AgentUnavailableException("Sign in to Slack in Settings → Slack");
        }
        List<String> serverIds = ImmutableList.copyOf(profiles.keySet());
        Instant now = clock.instant();
        Map<String, Map<String, Set<String>>> watched = watched(now);
        List<Search> searches = serverIds.stream()
                .flatMap(serverId -> searches(serverId, profiles.get(serverId), account.groups(serverId),
                        ImmutableList.copyOf(watched.getOrDefault(serverId, ImmutableMap.of()).keySet())).stream())
                .collect(toImmutableList());
        Map<String, Map<String, Long>> next = new HashMap<>();
        serverIds.forEach(serverId -> next.put(serverId, Maps.newHashMap(cursors(serverId))));
        Map<String, String> tools = serverIds.stream().collect(toImmutableMap(serverId -> serverId, serverId -> turns.tool(serverId, SEARCH)));
        List<SlackTurns.Result> results = new ArrayList<>();
        List<AgentUnavailableException> failures = new ArrayList<>();
        List<List<String>> groups = turns.byAgent(serverIds);
        for (List<String> group : groups) {
            List<Search> asked = searches.stream().filter(search -> group.contains(search.serverId())).collect(toImmutableList());
            try {
                results.addAll(turns.run(group, ImmutableSet.of(SEARCH), request(asked, tools, ImmutableMap.copyOf(next), now), LIMIT));
            }
            catch (AgentUnavailableException failure) {
                failures.add(failure);
            }
        }
        if (failures.size() == groups.size()) {
            throw failures.getFirst();
        }
        ImmutableList.Builder<SlackMessage> found = ImmutableList.builder();
        for (SlackTurns.Result result : results) {
            Optional<SlackSearchPage> page = SlackSearchPage.parse(result.text());
            Optional<Search> search = page.flatMap(value -> searches.stream()
                    .filter(candidate -> candidate.serverId().equals(result.serverId()) && candidate.query().equals(value.query()))
                    .findFirst());
            if (search.isEmpty()) {
                continue;
            }
            SlackProfile me = profiles.get(result.serverId());
            for (SlackSearchPage.Hit hit : page.orElseThrow().hits()) {
                // Only the user's own search keeps their messages, and it keeps nothing else.
                if (hit.bot() || hit.authorId().equals(me.userId()) != (search.orElseThrow().kind() == SlackMessage.Kind.OWN)) {
                    continue;
                }
                // A channel's thread search finds every thread there; only replies in the user's own threads are kept.
                if (search.orElseThrow().kind() == SlackMessage.Kind.THREAD && !watched.getOrDefault(result.serverId(), ImmutableMap.of())
                        .getOrDefault(hit.channelId(), ImmutableSet.of()).contains(hit.threadTs().orElse(hit.ts()))) {
                    continue;
                }
                found.add(new SlackMessage(result.serverId(), hit.channelId(), hit.channelName(), hit.ts(), hit.threadTs(), hit.authorId(), hit.authorName(), hit.text(),
                        hit.permalink(), search.orElseThrow().kind(), search.orElseThrow().group(), now));
                next.get(result.serverId()).merge(search.orElseThrow().key(), seconds(hit.ts()), Math::max);
            }
        }
        // A message in a channel two of the user's workspaces share is kept once, with the workspace that found it first.
        List<SlackMessage> kept = found.build();
        messages.saveNew(kept);
        messages.deleteBefore(now.minus(KEEP));
        next.forEach((serverId, cursors) -> JsonSettings.write(settings, JSON, cursorsKey(serverId), new Cursors(cursors)));
        settings.put(CHECKED_KEY, now.toString());
        return kept.size();
    }

    /**
     * One search in one Slack workspace: its Slack query, the channel kinds it covers, and the cursor it keeps.
     *
     * @param channelTypes Slack's channel types, or empty for all of them
     */
    record Search(String serverId, String key, String query, Optional<String> channelTypes, SlackMessage.Kind kind, Optional<String> group) {}

    /**
     * The searches one Slack workspace gets: mentions of the user and their groups, DMs, the user's own messages, and in each channel where
     * the user wrote lately, its threads, whose replies are kept only in the threads the user wrote in.
     */
    static List<Search> searches(String serverId, SlackProfile me, List<String> groups, List<String> threadChannels)
    {
        String mention = "<@" + me.userId() + ">";
        return Stream.of(
                Stream.of(new Search(serverId, "mention", mention, Optional.empty(), SlackMessage.Kind.MENTION, Optional.empty())),
                groups.stream().map(group -> new Search(serverId, "group:" + group, group, Optional.empty(), SlackMessage.Kind.GROUP, Optional.of(group))),
                Stream.of(new Search(serverId, "dm", "to:me", Optional.of("im,mpim"), SlackMessage.Kind.DM, Optional.empty()),
                        new Search(serverId, "own", "from:" + mention, Optional.empty(), SlackMessage.Kind.OWN, Optional.empty())),
                threadChannels.stream().map(channel ->
                        new Search(serverId, "thread:" + channel, "in:<#" + channel + "> is:thread", Optional.empty(), SlackMessage.Kind.THREAD, Optional.empty())))
                .flatMap(stream -> stream)
                .collect(toImmutableList());
    }

    /**
     * The threads the user wrote in during the last week, by workspace and channel, newest channels first and at most a few channels per
     * workspace. DMs are left out: the DM search covers them.
     */
    private Map<String, Map<String, Set<String>>> watched(Instant now)
    {
        Map<String, Map<String, Set<String>>> watched = new HashMap<>();
        messages.since(now.minus(WATCH)).stream()
                .filter(message -> message.kind() == SlackMessage.Kind.OWN && !message.channelName().equals("DM") && !message.channelId().startsWith("D"))
                .sorted(Comparator.comparing(SlackMessage::firstSeen).reversed())
                .forEach(message -> {
                    Map<String, Set<String>> channels = watched.computeIfAbsent(message.serverId(), _ -> new LinkedHashMap<>());
                    if (channels.containsKey(message.channelId()) || channels.size() < WATCHED_CHANNELS) {
                        channels.computeIfAbsent(message.channelId(), _ -> new HashSet<>()).add(message.threadRoot());
                    }
                });
        return watched;
    }

    /**
     * The calls the turn makes, one per line: the agent's name for the workspace's search tool, then its JSON arguments. Each search reads
     * oldest first from its own cursor, so a page that fills up leaves the rest for the next check instead of skipping it.
     *
     * @param tools the agent's name for each workspace's search tool, by server
     * @param cursors each workspace's cursors, by server
     */
    static String request(List<Search> searches, Map<String, String> tools, Map<String, Map<String, Long>> cursors, Instant now)
    {
        StringBuilder request = new StringBuilder("Make each call below once: the tool named at the start of the line, with exactly the arguments after it.\n");
        for (Search search : searches) {
            long after = Optional.ofNullable(cursors.get(search.serverId()).get(search.key()))
                    .map(cursor -> cursor - SEARCH_DELAY.toSeconds())
                    .orElse(now.minus(FIRST_LOOK).getEpochSecond());
            ImmutableMap.Builder<String, Object> arguments = ImmutableMap.<String, Object>builder()
                    .put("query", search.query())
                    .put("after", Long.toString(after))
                    .put("sort", "timestamp")
                    .put("sort_dir", "asc")
                    .put("limit", PAGE)
                    .put("include_context", false);
            search.channelTypes().ifPresent(types -> arguments.put("channel_types", types));
            request.append(tools.get(search.serverId())).append(' ').append(SlackResults.json(arguments.buildOrThrow())).append('\n');
        }
        return request.toString();
    }

    /** The newest message each search found, in Slack seconds, by search key. */
    record Cursors(Map<String, Long> searches)
    {
        Cursors
        {
            searches = ImmutableMap.copyOf(searches);
        }
    }

    /** Where the reader keeps how far it read one Slack workspace. */
    static String cursorsKey(String serverId)
    {
        return CURSORS_KEY + serverId;
    }

    private Map<String, Long> cursors(String serverId)
    {
        return JsonSettings.read(settings, JSON, cursorsKey(serverId), Cursors.class, new Cursors(ImmutableMap.of())).searches();
    }

    private static long seconds(String ts)
    {
        return new BigDecimal(ts).longValue();
    }
}
