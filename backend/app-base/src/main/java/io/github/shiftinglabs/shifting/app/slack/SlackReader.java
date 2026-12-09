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

import com.fasterxml.jackson.core.JsonProcessingException;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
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
    static final String CURSORS_KEY = "slack.reader.cursors";
    static final String LAST_READ_KEY = "slack.reader.lastRead";
    static final String SEARCH = "slack_search_public_and_private";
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
        if (appSettings.inQuietHours() || account.profile().isEmpty()) {
            return;
        }
        try {
            read();
        }
        catch (RuntimeException failure) {
            // Settings shows an ended sign-in; the next check tries again.
            log.info("Slack was not read: {}", failure.getMessage());
        }
    }

    /** When Slack was last read, for Settings to say how fresh Home's Slack cards are. */
    public Optional<Instant> lastRead()
    {
        return settings.get(LAST_READ_KEY).map(Instant::parse);
    }

    /**
     * Reads Slack once now and keeps what is new.
     *
     * @return how many messages the searches found, new or kept before
     */
    public synchronized int read()
    {
        SlackProfile me = account.profile().orElseThrow(() -> new AgentUnavailableException("Sign in to Slack in Settings → Slack"));
        List<Search> searches = searches(me, account.groups());
        Map<String, Long> cursors = cursors();
        Instant now = clock.instant();
        List<String> results = turns.run(ImmutableSet.of(SEARCH), request(searches, cursors, now), LIMIT);
        Map<String, Long> next = Maps.newHashMap(cursors);
        ImmutableList.Builder<SlackMessage> found = ImmutableList.builder();
        for (String result : results) {
            Optional<SlackSearchPage> page = SlackSearchPage.parse(result);
            Optional<Search> search = page.flatMap(value -> searches.stream().filter(candidate -> candidate.query().equals(value.query())).findFirst());
            if (search.isEmpty()) {
                continue;
            }
            for (SlackSearchPage.Hit hit : page.orElseThrow().hits()) {
                // Only the user's own search keeps their messages, and it keeps nothing else.
                if (hit.bot() || hit.authorId().equals(me.userId()) != (search.orElseThrow().kind() == SlackMessage.Kind.OWN)) {
                    continue;
                }
                found.add(new SlackMessage(hit.channelId(), hit.channelName(), hit.ts(), hit.threadTs(), hit.authorId(), hit.authorName(), hit.text(), hit.permalink(),
                        search.orElseThrow().kind(), search.orElseThrow().group(), now));
                next.merge(search.orElseThrow().key(), seconds(hit.ts()), Math::max);
            }
        }
        List<SlackMessage> kept = found.build();
        messages.saveNew(kept);
        messages.deleteBefore(now.minus(KEEP));
        JsonSettings.write(settings, JSON, CURSORS_KEY, new Cursors(next));
        settings.put(LAST_READ_KEY, now.toString());
        return kept.size();
    }

    /**
     * One search: its Slack query, the channel kinds it covers, and the cursor it keeps.
     *
     * @param channelTypes Slack's channel types, or empty for all of them
     */
    record Search(String key, String query, Optional<String> channelTypes, SlackMessage.Kind kind, Optional<String> group) {}

    static List<Search> searches(SlackProfile me, List<String> groups)
    {
        String mention = "<@" + me.userId() + ">";
        return Stream.of(
                Stream.of(new Search("mention", mention, Optional.empty(), SlackMessage.Kind.MENTION, Optional.empty())),
                groups.stream().map(group -> new Search("group:" + group, group, Optional.empty(), SlackMessage.Kind.GROUP, Optional.of(group))),
                Stream.of(new Search("dm", "to:me", Optional.of("im,mpim"), SlackMessage.Kind.DM, Optional.empty()),
                        new Search("own", "from:" + mention, Optional.empty(), SlackMessage.Kind.OWN, Optional.empty())))
                .flatMap(stream -> stream)
                .collect(toImmutableList());
    }

    /**
     * The calls the turn makes, one JSON argument object per line. Each search reads oldest first from its own cursor, so a page that
     * fills up leaves the rest for the next check instead of skipping it.
     */
    static String request(List<Search> searches, Map<String, Long> cursors, Instant now)
    {
        StringBuilder request = new StringBuilder("Call " + SEARCH + " once for each line below, with exactly the arguments on that line:\n");
        for (Search search : searches) {
            long after = Optional.ofNullable(cursors.get(search.key())).map(cursor -> cursor - SEARCH_DELAY.toSeconds())
                    .orElse(now.minus(FIRST_LOOK).getEpochSecond());
            ImmutableMap.Builder<String, Object> arguments = ImmutableMap.<String, Object>builder()
                    .put("query", search.query())
                    .put("after", Long.toString(after))
                    .put("sort", "timestamp")
                    .put("sort_dir", "asc")
                    .put("limit", PAGE)
                    .put("include_context", false);
            search.channelTypes().ifPresent(types -> arguments.put("channel_types", types));
            try {
                request.append(JSON.writeValueAsString(arguments.buildOrThrow())).append('\n');
            }
            catch (JsonProcessingException impossible) {
                throw new IllegalStateException(impossible);
            }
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

    private Map<String, Long> cursors()
    {
        return JsonSettings.read(settings, JSON, CURSORS_KEY, Cursors.class, new Cursors(ImmutableMap.of())).searches();
    }

    private static long seconds(String ts)
    {
        return new BigDecimal(ts).longValue();
    }
}
