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
package io.github.shiftinglabs.shifting.app.activity;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.base.CharMatcher;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.app.agenda.PickSettingsService;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.agent.runtime.WorkflowAgentTasks;
import io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AreaNaming;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.AgendaStore;
import io.github.shiftinglabs.shifting.core.store.AreaNamingStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper.BACKGROUND_RUNTIME;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.unfence;
import static java.util.Comparator.comparingInt;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * Once a day, asks the development model for plain names of the user's areas, a summary of at most 20 words, and at most two areas to
 * explore among those where others have open changes, told which areas offered to explore lately the user came back to and which they
 * left. Code keeps only what passes its checks; the areas and every count still come from the ledger, so a failed or skipped naming
 * leaves folder names, no summary and no proposals.
 */
@Component
public class AreaNamer
{
    static final int SUMMARY_WORDS = 20;
    static final int NAME_WORDS = 4;
    static final int WHY_WORDS = 12;
    static final int PROPOSALS = 2;

    private static final Logger log = LoggerFactory.getLogger(AreaNamer.class);
    private static final int NAME_CHARACTERS = 40;
    private static final int SUMMARY_CHARACTERS = 300;
    private static final int KEPT_DAYS = 90;
    private static final int WHY_CHARACTERS = 100;
    private static final int OTHER_AREAS = 10;
    private static final int OTHER_TITLES = 2;
    private static final Duration RETRY = Duration.ofHours(1);
    private static final Duration EXPLORED = Duration.ofDays(30);
    private static final Duration CAME_BACK = Duration.ofDays(14);
    // Looking, being asked and opening a pick are no work of the user's in an area.
    private static final Set<Activity.Verb> WEAK = ImmutableSet.of(Activity.Verb.READ, Activity.Verb.ASKED, Activity.Verb.PICK_OPENED);
    private static final String INSTRUCTIONS = """
            You name a developer's areas of recent work, sum up their focus and suggest where to explore, from facts Shifting counted. Reply \
            with one JSON object and nothing else: {"summary": "...", "names": [{"area": "<area key>", "name": "..."}], \
            "explore": [{"area": "<area key>", "why": "..."}]}
            - summary: at most 20 words on what the user has been working on, plain and factual, with no praise and no advice.
            - names: for each of the user's area keys, a plain name of at most 4 words, such as "Storage plugins" for owner/repo:plugin/storage.
            - explore: at most 2 of the other areas, only ones whose open changes are close to the user's own work, each with why: at most 12 \
            words naming the link, such as "Caching, like your storage work". Leave it empty when none is close. Prefer areas close to ones the \
            user came back to after exploring, and propose none like those where they did nothing or asked for less.
            Use only the area keys given, and no number that is not in the facts.""";

    private final AreaProfiles profiles;
    private final AreaNamingStore namings;
    private final AgendaStore agendas;
    private final PickSettingsService picks;
    private final ActivityStore activities;
    private final PullRequestStore pullRequests;
    private final CredentialService credentials;
    private final ModelSettingsService models;
    private final LaneAgents agents;
    private final TextOnlyHelper textOnly;
    private final ObjectMapper mapper;
    private final Clock clock;
    private volatile Instant tried = Instant.MIN;

    public AreaNamer(AreaProfiles profiles, AreaNamingStore namings, AgendaStore agendas, PickSettingsService picks, ActivityStore activities, PullRequestStore pullRequests,
            CredentialService credentials, ModelSettingsService models, LaneAgents agents, TextOnlyHelper textOnly, ObjectMapper mapper, Clock clock)
    {
        this.profiles = requireNonNull(profiles, "profiles is null");
        this.namings = requireNonNull(namings, "namings is null");
        this.agendas = requireNonNull(agendas, "agendas is null");
        this.picks = requireNonNull(picks, "picks is null");
        this.activities = requireNonNull(activities, "activities is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.models = requireNonNull(models, "models is null");
        this.agents = requireNonNull(agents, "agents is null");
        this.textOnly = requireNonNull(textOnly, "textOnly is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Reply(String summary, List<Name> names, List<Proposal> explore) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Name(String area, String name) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Proposal(String area, String why) {}

    /** An area outside the user's own where others have open changes: how many, and the newest titles. */
    record OtherArea(String key, int open, List<String> titles) {}

    /** An area offered to explore in the last 30 days, and what followed in the next 14: the user came back, did nothing, or asked for less. */
    record Explored(String area, Followed followed, int actions) {}

    enum Followed
    {
        CAME_BACK,
        NOTHING,
        LESS
    }

    private record Offer(Instant at, boolean less) {}

    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT1M", scheduler = "backgroundJobScheduler")
    public void check()
    {
        try {
            nameIfDue();
        }
        catch (RuntimeException failure) {
            log.info("The areas could not be named: {}", failure.getMessage());
        }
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
        List<OtherArea> others = others(profile);
        String answer = textOnly.answer(model, facts(profile, others, explored(now)), INSTRUCTIONS, "The areas could not be named", BACKGROUND_RUNTIME, "area-naming");
        // A reply with nothing usable is not saved, so yesterday's names stay until the retry an hour later.
        named(answer, profile, others, today, now).ifPresent(namings::save);
        namings.deleteBefore(today.minusDays(KEPT_DAYS));
    }

    /** The areas of open changes by others that are not the user's, the most open first, read from stored rows only. */
    private List<OtherArea> others(AreaProfile profile)
    {
        Optional<String> viewer = credentials.cachedLogin();
        Set<String> own = profile.areas().stream().map(AreaProfile.Area::key).collect(toImmutableSet());
        Map<String, List<String>> titles = new LinkedHashMap<>();
        pullRequests.findAttentionCandidates().stream()
                .filter(pr -> pr.mergedAt() == null && pr.closedAt() == null && (pr.state() == null || "open".equalsIgnoreCase(pr.state())))
                .filter(pr -> !pr.draft() && !pr.mine(viewer))
                .forEach(pr -> titles.computeIfAbsent(profiles.areaOf(pr.repo(), pr.id(), pr.title(), profile), ignored -> new ArrayList<>()).add(pr.title()));
        return titles.entrySet().stream()
                .filter(entry -> !own.contains(entry.getKey()))
                .sorted(comparingInt((Map.Entry<String, List<String>> entry) -> entry.getValue().size()).reversed())
                .limit(OTHER_AREAS)
                .map(entry -> new OtherArea(entry.getKey(), entry.getValue().size(), entry.getValue().stream().limit(OTHER_TITLES).collect(toImmutableList())))
                .collect(toImmutableList());
    }

    /**
     * The areas offered to explore in the last 30 days, the latest offer of each first: asked for less on that pick, came back with work of
     * the user's own there within 14 days, or nothing once the 14 days passed. One still within its 14 days without work is not judged yet.
     * A reset of the picks forgets the offers before it here too.
     */
    List<Explored> explored(Instant now)
    {
        Instant since = picks.get().forgetBefore().filter(reset -> reset.isAfter(now.minus(EXPLORED))).orElse(now.minus(EXPLORED));
        Map<String, Offer> offers = new LinkedHashMap<>();
        for (AgendaDay day : agendas.recent((int) EXPLORED.toDays() + 1)) {
            if (!day.generatedAt().isBefore(since)) {
                day.items().stream().filter(item -> item.reason() == AgendaItem.Reason.EXPLORE && item.area().isPresent())
                        .forEach(item -> offers.putIfAbsent(item.area().orElseThrow(), new Offer(day.generatedAt(), day.marks().get(item.ref()) == AgendaDay.Mark.LESS)));
            }
        }
        if (offers.isEmpty()) {
            return ImmutableList.of();
        }
        List<Activity> own = activities.since(since).stream().filter(activity -> !WEAK.contains(activity.verb())).collect(toImmutableList());
        Map<String, String> areas = profiles.mainAreas(own);
        ImmutableList.Builder<Explored> explored = ImmutableList.builder();
        offers.forEach((area, offer) -> {
            Instant until = offer.at().plus(CAME_BACK);
            int actions = (int) own.stream()
                    .filter(activity -> activity.at().isAfter(offer.at()) && !activity.at().isAfter(until) && area.equals(areas.get(activity.subject())))
                    .count();
            if (offer.less()) {
                explored.add(new Explored(area, Followed.LESS, actions));
            }
            else if (actions > 0) {
                explored.add(new Explored(area, Followed.CAME_BACK, actions));
            }
            else if (until.isBefore(now)) {
                explored.add(new Explored(area, Followed.NOTHING, 0));
            }
        });
        return explored.build();
    }

    /**
     * The facts the model may name, sum up and propose from: each area's key, share, trend, counts and latest titles, then the others' open
     * work, then what followed the areas offered to explore lately.
     */
    static String facts(AreaProfile profile, List<OtherArea> others, List<Explored> explored)
    {
        String own = "Areas, the largest share of recent work first:\n" + profile.areas().stream()
                .map(area -> "- %s | %d%% | %s | %s | %s".formatted(area.key(), Math.round(area.share() * 100), area.trend().name().toLowerCase(Locale.ROOT),
                        area.counts().entrySet().stream().map(count -> count.getKey().name().toLowerCase(Locale.ROOT) + " " + count.getValue()).collect(joining(", ")),
                        area.titles().stream().map(title -> "\"" + title + "\"").collect(joining("; "))))
                .collect(joining("\n"));
        String open = others.isEmpty() ? "" : "\n\nOther areas where others have open changes, the most first:\n" + others.stream()
                .map(other -> "- %s | %d open | %s".formatted(other.key(), other.open(), other.titles().stream().map(title -> "\"" + title + "\"").collect(joining("; "))))
                .collect(joining("\n"));
        String followed = explored.isEmpty() ? "" : "\n\nAreas offered to explore in the last 30 days, and what the user did there in the next 14 days:\n"
                + explored.stream().map(each -> "- " + each.area() + " | " + switch (each.followed()) {
                    case CAME_BACK -> "came back | " + each.actions() + (each.actions() == 1 ? " action" : " actions");
                    case NOTHING -> "nothing";
                    case LESS -> "asked for less";
                }).collect(joining("\n"));
        return own + open + followed;
    }

    /**
     * What passes the checks: a summary within its word limit, short names for the user's area keys, and at most two other areas with why;
     * empty when the reply is not JSON or nothing in it passes.
     */
    Optional<AreaNaming> named(String answer, AreaProfile profile, List<OtherArea> others, LocalDate day, Instant at)
    {
        Reply reply;
        try {
            // Claude wraps its JSON in a Markdown code fence, as every other model answer read here allows.
            reply = mapper.readValue(unfence(answer), Reply.class);
        }
        catch (JsonProcessingException invalid) {
            log.info("The areas' naming was not JSON");
            return Optional.empty();
        }
        Set<String> keys = profile.areas().stream().map(AreaProfile.Area::key).collect(toImmutableSet());
        Optional<String> summary = Optional.ofNullable(reply.summary()).map(String::strip)
                .filter(text -> !text.isEmpty() && text.length() <= SUMMARY_CHARACTERS && words(text) <= SUMMARY_WORDS);
        Map<String, String> names = Optional.ofNullable(reply.names()).orElse(ImmutableList.of()).stream()
                .filter(name -> name != null && name.area() != null && keys.contains(name.area()) && name.name() != null)
                .filter(name -> !name.name().isBlank() && name.name().strip().length() <= NAME_CHARACTERS && words(name.name()) <= NAME_WORDS)
                .collect(toImmutableMap(Name::area, name -> name.name().strip(), (first, ignored) -> first));
        Set<String> proposable = others.stream().map(OtherArea::key).collect(toImmutableSet());
        Set<String> proposed = new HashSet<>();
        List<AreaNaming.Explore> explore = Optional.ofNullable(reply.explore()).orElse(ImmutableList.of()).stream()
                .filter(proposal -> proposal != null && proposal.area() != null && proposable.contains(proposal.area()) && proposal.why() != null)
                .filter(proposal -> !proposal.why().isBlank() && proposal.why().strip().length() <= WHY_CHARACTERS && words(proposal.why()) <= WHY_WORDS)
                .filter(proposal -> proposed.add(proposal.area()))
                .map(proposal -> new AreaNaming.Explore(proposal.area(), proposal.why().strip()))
                .limit(PROPOSALS)
                .collect(toImmutableList());
        if (summary.isEmpty() && names.isEmpty() && explore.isEmpty()) {
            log.info("Nothing in the areas' naming passed its checks");
            return Optional.empty();
        }
        return Optional.of(new AreaNaming(day, at, summary, names, explore));
    }

    private static int words(String text)
    {
        return Splitter.on(CharMatcher.whitespace()).omitEmptyStrings().splitToList(text).size();
    }
}
