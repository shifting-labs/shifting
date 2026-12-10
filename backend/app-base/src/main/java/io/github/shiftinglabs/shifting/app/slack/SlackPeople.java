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
import io.github.shiftinglabs.shifting.app.service.settings.JsonSettings;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * The pictures of the people whose Slack messages Shifting shows. Slack's results put each person's email beside their ID, and its user
 * search gives the picture; each new person is looked up once, a miss included, so no one is looked up twice.
 */
@Service
public class SlackPeople
{
    static final String KEY = "slack.pictures.";

    private static final Logger log = LoggerFactory.getLogger(SlackPeople.class);
    private static final ObjectMapper JSON = JsonContracts.mapper();
    private static final Pattern SEEN = Pattern.compile("<([^<>\\s\"\\\\]+@[^<>\\s\"\\\\]+)> \\((?:ID: )?([UW][A-Z0-9]+)\\)");
    private static final Pattern RESULT = Pattern.compile("(?m)^### Result \\d+ of \\d+\\s*$");
    private static final Pattern LINK = Pattern.compile("\\((https://[^)\\s]+)\\)");
    private static final int MOST = 10;
    private static final Duration LIMIT = Duration.ofMinutes(2);
    // A failed look-up waits this long, so a workspace whose sign-in ended does not run a turn after every check.
    private static final Duration PAUSE = Duration.ofHours(1);

    private final SlackTurns turns;
    private final AppSettingsStore settings;
    private final Clock clock;
    private final Set<String> asking = ConcurrentHashMap.newKeySet();
    private final Map<String, Instant> failed = new ConcurrentHashMap<>();

    public SlackPeople(SlackTurns turns, AppSettingsStore settings, Clock clock)
    {
        this.turns = requireNonNull(turns, "turns is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** Each person's picture in one Slack workspace, by Slack user ID; people Slack has no picture for are left out. */
    public Map<String, String> pictures(String serverId)
    {
        return stored(serverId).entrySet().stream().filter(entry -> !entry.getValue().isEmpty()).collect(toImmutableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** Looks up, on its own thread, the people a Slack turn read whose pictures are not known yet. */
    @EventListener
    public void read(SlackTurns.Read read)
    {
        read.results().forEach(result -> seen(result.serverId(), result.text()));
    }

    void seen(String serverId, String result)
    {
        Instant pausedAt = failed.get(serverId);
        if (pausedAt != null && pausedAt.plus(PAUSE).isAfter(clock.instant())) {
            return;
        }
        Map<String, String> known = stored(serverId);
        Map<String, String> idsByEmail = new LinkedHashMap<>();
        SEEN.matcher(result).results()
                .filter(match -> !known.containsKey(match.group(2)))
                .forEach(match -> idsByEmail.putIfAbsent(match.group(1), match.group(2)));
        // The stream stops at the limit, so people past it are not marked and the next read asks for them.
        Map<String, String> asked = idsByEmail.entrySet().stream()
                .filter(entry -> asking.add(serverId + ":" + entry.getValue()))
                .limit(MOST)
                .collect(toImmutableMap(Map.Entry::getKey, Map.Entry::getValue));
        if (!asked.isEmpty()) {
            Thread.ofVirtual().name("slack-pictures").start(() -> lookUp(serverId, asked));
        }
    }

    void lookUp(String serverId, Map<String, String> idsByEmail)
    {
        try {
            String request = "Call slack_search_users once for each of these emails, with the email alone as the query: " + String.join(", ", idsByEmail.keySet());
            Map<String, String> found = new LinkedHashMap<>();
            turns.run(ImmutableList.of(serverId), ImmutableSet.of("slack_search_users"), request, LIMIT).forEach(result -> found.putAll(parse(result.text())));
            synchronized (this) {
                Map<String, String> next = new LinkedHashMap<>(stored(serverId));
                // ponytail: a person Slack did not find is kept as a miss and never looked up again; forget the key to retry.
                idsByEmail.values().forEach(id -> next.put(id, found.getOrDefault(id, "")));
                JsonSettings.write(settings, JSON, KEY + serverId, new Book(next));
            }
            failed.remove(serverId);
        }
        catch (RuntimeException failure) {
            failed.put(serverId, clock.instant());
            log.info("Slack pictures were not looked up: {}", failure.getMessage());
        }
        finally {
            idsByEmail.values().forEach(id -> asking.remove(serverId + ":" + id));
        }
    }

    /** Each user's picture in a {@code slack_search_users} result, by user ID; only Slack's and Gravatar's image hosts are kept. */
    static Map<String, String> parse(String result)
    {
        Map<String, String> pictures = new LinkedHashMap<>();
        for (String block : RESULT.split(SlackResults.body(result, "results"))) {
            Map<String, String> fields = SlackResults.fields(block);
            Optional.ofNullable(fields.get("User ID"))
                    .flatMap(id -> Optional.ofNullable(fields.get("Profile Pic")).flatMap(SlackPeople::link).map(link -> Map.entry(id, link)))
                    .ifPresent(entry -> pictures.putIfAbsent(entry.getKey(), entry.getValue()));
        }
        return ImmutableMap.copyOf(pictures);
    }

    private static Optional<String> link(String field)
    {
        return LINK.matcher(field).results().findFirst().map(match -> match.group(1)).filter(SlackPeople::imageHost);
    }

    private static boolean imageHost(String link)
    {
        try {
            String host = Optional.ofNullable(URI.create(link).getHost()).orElse("");
            return host.equals("secure.gravatar.com") || host.endsWith(".slack-edge.com");
        }
        catch (IllegalArgumentException _) {
            return false;
        }
    }

    private Map<String, String> stored(String serverId)
    {
        return JsonSettings.read(settings, JSON, KEY + serverId, Book.class, new Book(ImmutableMap.of())).pictures();
    }

    /** What is kept for one workspace: each looked-up person's picture, or an empty one for a miss. */
    record Book(Map<String, String> pictures)
    {
        Book
        {
            pictures = ImmutableMap.copyOf(requireNonNull(pictures, "pictures is null"));
        }
    }
}
