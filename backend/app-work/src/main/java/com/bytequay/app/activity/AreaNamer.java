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
package com.bytequay.app.activity;

import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.app.agent.runtime.LaneAgents;
import com.bytequay.app.agent.runtime.WorkflowAgentTasks;
import com.bytequay.app.service.ai.TextOnlyHelper;
import com.bytequay.app.service.settings.AgentModelSetting;
import com.bytequay.app.service.settings.AgentModelType;
import com.bytequay.app.service.settings.ModelSettingsService;
import com.bytequay.core.domain.AreaNaming;
import com.bytequay.core.store.AreaNamingStore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.base.CharMatcher;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.bytequay.app.utils.ContextText.unfence;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * Once a day, asks the development model for plain names of the user's areas and a summary of at most 20 words. Code keeps only what
 * passes its checks; the areas and every count still come from the ledger, so a failed or skipped naming leaves folder names and no
 * summary.
 */
@Component
public class AreaNamer
{
    static final int SUMMARY_WORDS = 20;
    static final int NAME_WORDS = 4;

    private static final Logger log = LoggerFactory.getLogger(AreaNamer.class);
    private static final int NAME_CHARACTERS = 40;
    private static final int SUMMARY_CHARACTERS = 300;
    private static final int KEPT_DAYS = 90;
    private static final Duration RETRY = Duration.ofHours(1);
    private static final Duration MAXIMUM_RUNTIME = Duration.ofMinutes(2);
    private static final String INSTRUCTIONS = """
            You name a developer's areas of recent work and sum up their focus, from facts ByteQuay counted. Reply with one JSON object and \
            nothing else: {"summary": "...", "names": [{"area": "<area key>", "name": "..."}]}
            - summary: at most 20 words on what the user has been working on, plain and factual, with no praise and no advice.
            - names: for each area key given, a plain name of at most 4 words, such as "Storage plugins" for owner/repo:plugin/storage.
            Use only the area keys given, and no number that is not in the facts.""";

    private final AreaProfiles profiles;
    private final AreaNamingStore namings;
    private final ModelSettingsService models;
    private final LaneAgents agents;
    private final TextOnlyHelper textOnly;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("area-namer-", 0).factory());
    private final AtomicBoolean naming = new AtomicBoolean();
    private volatile Instant tried = Instant.MIN;

    public AreaNamer(AreaProfiles profiles, AreaNamingStore namings, ModelSettingsService models, LaneAgents agents, TextOnlyHelper textOnly, ObjectMapper mapper,
            Clock clock)
    {
        this.profiles = requireNonNull(profiles, "profiles is null");
        this.namings = requireNonNull(namings, "namings is null");
        this.models = requireNonNull(models, "models is null");
        this.agents = requireNonNull(agents, "agents is null");
        this.textOnly = requireNonNull(textOnly, "textOnly is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Reply(String summary, List<Name> names) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Name(String area, String name) {}

    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT1M", scheduler = "workflowScheduler")
    public void check()
    {
        if (!naming.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                nameIfDue();
            }
            catch (RuntimeException failure) {
                log.info("The areas could not be named: {}", failure.getMessage());
            }
            finally {
                naming.set(false);
            }
        });
    }

    @PreDestroy
    public void close()
    {
        executor.shutdownNow();
    }

    void nameIfDue()
    {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, ZoneId.systemDefault());
        if (namings.latest().filter(latest -> latest.day().equals(today)).isPresent() || now.isBefore(tried.plus(RETRY))) {
            return;
        }
        AreaProfile profile = profiles.current();
        if (profile.areas().isEmpty()) {
            return;
        }
        tried = now;
        AgentModelSetting model = models.agentModel(AgentModelType.DEVELOPMENT, Optional.empty());
        AgentLaneId lane = new AgentLaneId(model.configId());
        agents.checkWorkspaceAccess(lane, Optional.empty());
        WorkflowAgentTasks.requireReady(agents, lane, Optional.of(model.model()));
        String answer = textOnly.answer(model, facts(profile), INSTRUCTIONS, "The areas could not be named", MAXIMUM_RUNTIME, "area-naming");
        namings.save(named(answer, profile, today, now));
        namings.deleteBefore(today.minusDays(KEPT_DAYS));
    }

    /** The facts the model may name and sum up: each area's key, share, trend, counts and latest titles. */
    static String facts(AreaProfile profile)
    {
        return "Areas, the largest share of recent work first:\n" + profile.areas().stream()
                .map(area -> "- %s | %d%% | %s | %s | %s".formatted(area.key(), Math.round(area.share() * 100), area.trend().name().toLowerCase(Locale.ROOT),
                        area.counts().entrySet().stream().map(count -> count.getKey().name().toLowerCase(Locale.ROOT) + " " + count.getValue()).collect(joining(", ")),
                        area.titles().stream().map(title -> "\"" + title + "\"").collect(joining("; "))))
                .collect(joining("\n"));
    }

    /** What passes the checks: a summary within its word limit, and short names for area keys it was given. */
    AreaNaming named(String answer, AreaProfile profile, LocalDate day, Instant at)
    {
        Reply reply;
        try {
            // Claude wraps its JSON in a Markdown code fence, as every other model answer read here allows.
            reply = mapper.readValue(unfence(answer), Reply.class);
        }
        catch (JsonProcessingException invalid) {
            log.info("The areas' naming was not JSON");
            return new AreaNaming(day, at, Optional.empty(), ImmutableMap.of());
        }
        Set<String> keys = profile.areas().stream().map(AreaProfile.Area::key).collect(toImmutableSet());
        Optional<String> summary = Optional.ofNullable(reply.summary()).map(String::strip)
                .filter(text -> !text.isEmpty() && text.length() <= SUMMARY_CHARACTERS && words(text) <= SUMMARY_WORDS);
        Map<String, String> names = Optional.ofNullable(reply.names()).orElse(ImmutableList.of()).stream()
                .filter(name -> name != null && name.area() != null && keys.contains(name.area()) && name.name() != null)
                .filter(name -> !name.name().isBlank() && name.name().strip().length() <= NAME_CHARACTERS && words(name.name()) <= NAME_WORDS)
                .collect(toImmutableMap(Name::area, name -> name.name().strip(), (first, ignored) -> first));
        return new AreaNaming(day, at, summary, names);
    }

    private static int words(String text)
    {
        return Splitter.on(CharMatcher.whitespace()).omitEmptyStrings().splitToList(text).size();
    }
}
