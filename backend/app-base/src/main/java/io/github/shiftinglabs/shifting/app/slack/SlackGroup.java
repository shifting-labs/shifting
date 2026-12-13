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
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.JsonSettings;
import io.github.shiftinglabs.shifting.core.domain.SlackMessage;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.SlackMessageStore;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/**
 * Slack as a browser group reads it. The desktop reads the group's Slack pages and sends what changed; this keeps the
 * messages that need the user by the group's rules, says what to read next, and keeps the group's settings: how often each
 * workspace without a live page is checked, and what each channel and kind of DM brings to Home.
 */
@Service
public class SlackGroup
{
    /** When Slack was last read, for the Slack page. */
    static final String CHECKED_KEY = "slack.reader.checked";
    private static final String WORKSPACES_KEY = "slack.group.workspaces";
    private static final String SETTINGS_KEY = "slack.group.settings.";
    private static final String CHECKED_TEAM_KEY = "slack.group.checked.";
    private static final ObjectMapper JSON = JsonContracts.mapper();
    private static final Set<Integer> EVERY = ImmutableSet.of(0, 2, 15, 60);
    // The user's threads that are watched for others' replies: where they wrote in the last week.
    private static final Duration WATCH = Duration.ofDays(7);
    private static final Duration KEEP = Duration.ofDays(30);
    private static final LocalTime CATCH_UP_AT = LocalTime.of(8, 0);

    private final SlackMessageStore messages;
    private final AppSettingsStore settings;
    private final AppSettingsService appSettings;
    private final Clock clock;

    public SlackGroup(SlackMessageStore messages, AppSettingsStore settings, AppSettingsService appSettings, Clock clock)
    {
        this.messages = requireNonNull(messages, "messages is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.appSettings = requireNonNull(appSettings, "appSettings is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** What a channel, or a kind of DM, brings to Home. */
    public enum Reach
    {
        EVERY_MESSAGE, MENTIONS, CATCH_UP, OFF
    }

    /** One channel's rule; a catch-up names the days it comes on. */
    public record ChannelRule(Reach reach, List<DayOfWeek> days)
    {
        public ChannelRule
        {
            requireNonNull(reach, "reach is null");
            days = ImmutableList.copyOf(days);
            checkArgument(reach != Reach.CATCH_UP || !days.isEmpty(), "Pick the days to catch up");
        }
    }

    /**
     * One workspace's settings.
     *
     * @param everyMinutes how often it is checked while it has no live page; 0 never
     * @param channels the channels whose rule isn't the default, mentions only
     */
    public record Settings(int everyMinutes, Reach dms, Reach mpims, Map<String, ChannelRule> channels)
    {
        static final Settings DEFAULT = new Settings(15, Reach.EVERY_MESSAGE, Reach.MENTIONS, ImmutableMap.of());

        public Settings
        {
            checkArgument(EVERY.contains(everyMinutes), "Check every 2, 15 or 60 minutes, or never");
            requireNonNull(dms, "dms is null");
            requireNonNull(mpims, "mpims is null");
            checkArgument(dms != Reach.CATCH_UP && mpims != Reach.CATCH_UP, "DMs come every message, on mentions, or not at all");
            channels = ImmutableMap.copyOf(channels);
        }

        ChannelRule channel(String channel)
        {
            return channels.getOrDefault(channel, new ChannelRule(Reach.MENTIONS, ImmutableList.of()));
        }
    }

    /** A handle of one of the user's Slack user groups, such as @oncall, whose mentions mean the user. */
    public record Mention(String id, String handle)
    {
        public Mention
        {
            requireNonNull(id, "id is null");
            requireNonNull(handle, "handle is null");
        }
    }

    /**
     * A workspace the group's Slack is signed in to.
     *
     * @param live whether a page of the group shows it, so its messages arrive as they are sent
     */
    public record Workspace(String team, String name, String url, String userId, boolean live, List<Mention> mentions)
    {
        public Workspace
        {
            requireNonNull(team, "team is null");
            requireNonNull(name, "name is null");
            requireNonNull(url, "url is null");
            requireNonNull(userId, "userId is null");
            mentions = ImmutableList.copyOf(mentions);
        }
    }

    public enum Change
    {
        MESSAGE, EDIT, DELETE
    }

    /**
     * One message as the desktop read it from Slack, named: a new one, an edit of one, or a deletion.
     *
     * @param channelType im, mpim or channel
     * @param parentUser who started the thread a reply is in, as Slack says
     * @param structure Slack's own structure of the message as JSON: its blocks, files and attachments
     */
    public record Event(Change change, String channel, Optional<String> channelName, Optional<String> channelType, String ts, Optional<String> threadTs,
            Optional<String> parentUser, Optional<String> user, Optional<String> userName, Optional<String> text, Optional<String> structure, boolean bot)
    {
        public Event
        {
            requireNonNull(change, "change is null");
            requireNonNull(channel, "channel is null");
            requireNonNull(ts, "ts is null");
        }
    }

    /** What the desktop reads next: each workspace's schedule, the channels read whole, and the user's threads. */
    public record ReadingPlan(boolean quiet, List<Schedule> workspaces, List<Conversation> channels, List<Thread> threads)
    {
        public ReadingPlan
        {
            workspaces = ImmutableList.copyOf(workspaces);
            channels = ImmutableList.copyOf(channels);
            threads = ImmutableList.copyOf(threads);
        }
    }

    public record Schedule(String team, int everyMinutes) {}

    public record Conversation(String team, String channel) {}

    public record Thread(String team, String channel, String ts) {}

    /** A workspace with its settings and when it was last checked, for the group's Settings. */
    public record WorkspaceView(Workspace workspace, Settings settings, Optional<Instant> checkedAt) {}

    public List<Workspace> workspaces()
    {
        return ImmutableList.copyOf(JsonSettings.read(settings, JSON, WORKSPACES_KEY, Workspace[].class, new Workspace[0]));
    }

    /** The workspaces the group's Slack is signed in to now, as the desktop found them. */
    public void report(List<Workspace> found)
    {
        JsonSettings.write(settings, JSON, WORKSPACES_KEY, ImmutableList.copyOf(found));
    }

    public void checked(String team)
    {
        String now = clock.instant().toString();
        settings.put(CHECKED_TEAM_KEY + team, now);
        settings.put(CHECKED_KEY, now);
    }

    public Settings settings(String team)
    {
        return JsonSettings.read(settings, JSON, SETTINGS_KEY + team, Settings.class, Settings.DEFAULT);
    }

    /** Changes what is given of one workspace's settings; a channel set to mentions only goes back to the default. */
    public Settings update(String team, Optional<Integer> everyMinutes, Optional<Reach> dms, Optional<Reach> mpims, Map<String, ChannelRule> channels)
    {
        Settings current = settings(team);
        Map<String, ChannelRule> rules = new HashMap<>(current.channels());
        channels.forEach((channel, rule) -> {
            checkArgument(channel.matches("[A-Z0-9]{1,32}"), "Unknown Slack channel");
            if (rule.reach() == Reach.MENTIONS) {
                rules.remove(channel);
            }
            else {
                rules.put(channel, rule);
            }
        });
        Settings next = new Settings(everyMinutes.orElse(current.everyMinutes()), dms.orElse(current.dms()), mpims.orElse(current.mpims()), rules);
        JsonSettings.write(settings, JSON, SETTINGS_KEY + team, next);
        return next;
    }

    public List<WorkspaceView> view()
    {
        return workspaces().stream()
                .map(workspace -> new WorkspaceView(workspace, settings(workspace.team()), settings.get(CHECKED_TEAM_KEY + workspace.team()).map(Instant::parse)))
                .collect(toImmutableList());
    }

    public ReadingPlan plan()
    {
        List<Workspace> workspaces = workspaces();
        List<Schedule> schedules = workspaces.stream().map(workspace -> new Schedule(workspace.team(), settings(workspace.team()).everyMinutes())).collect(toImmutableList());
        List<Conversation> whole = workspaces.stream()
                .flatMap(workspace -> settings(workspace.team()).channels().entrySet().stream()
                        .filter(entry -> entry.getValue().reach() == Reach.EVERY_MESSAGE || entry.getValue().reach() == Reach.CATCH_UP)
                        .map(entry -> new Conversation(workspace.team(), entry.getKey())))
                .collect(toImmutableList());
        Set<String> teams = workspaces.stream().map(Workspace::team).collect(toImmutableSet());
        List<Thread> threads = messages.since(clock.instant().minus(WATCH)).stream()
                .filter(message -> message.kind() == SlackMessage.Kind.OWN && teams.contains(message.serverId()) && !message.channelId().startsWith("D"))
                .map(message -> new Thread(message.serverId(), message.channelId(), message.threadRoot()))
                .distinct()
                .collect(toImmutableList());
        return new ReadingPlan(appSettings.inQuietHours(), schedules, whole, threads);
    }

    /**
     * Keeps what of one workspace's read messages needs the user, by the workspace's rules, and the user's own messages, which
     * answer what came before them; applies Slack's edits and deletions to what was kept.
     *
     * @param userId who the user is in that workspace
     */
    public void receive(String team, String userId, List<Event> events)
    {
        Instant now = clock.instant();
        Settings rules = settings(team);
        Optional<Workspace> workspace = workspaces().stream().filter(found -> found.team().equals(team)).findFirst();
        List<Mention> mentions = workspace.map(Workspace::mentions).orElse(ImmutableList.of());
        Set<String> ownThreads = messages.since(now.minus(WATCH)).stream()
                .filter(message -> message.kind() == SlackMessage.Kind.OWN && message.serverId().equals(team))
                .map(message -> message.channelId() + ":" + message.threadRoot())
                .collect(toImmutableSet());
        ImmutableList.Builder<SlackMessage> kept = ImmutableList.builder();
        for (Event event : events) {
            switch (event.change()) {
                case DELETE -> messages.delete(event.channel(), event.ts());
                case EDIT -> messages.edit(event.channel(), event.ts(), event.text().orElse(""), event.structure());
                case MESSAGE -> kind(event, userId, rules, mentions, ownThreads).ifPresent(found -> kept.add(new SlackMessage(team, event.channel(),
                        event.channelName().orElse(defaultName(event)), event.ts(), event.threadTs().filter(thread -> !thread.equals(event.ts())), event.user().orElseThrow(),
                        event.userName().orElse(event.user().orElseThrow()), event.text().orElse(""), permalink(workspace, team, event), found.kind(), found.group(), now,
                        event.structure())));
            }
        }
        messages.saveNew(kept.build());
        messages.deleteBefore(now.minus(KEEP));
    }

    private record Found(SlackMessage.Kind kind, Optional<String> group) {}

    /**
     * Why a message needs the user, if it does: the user's own words always count; otherwise a mention of them, then of one of
     * their user groups, outranks a DM, which outranks a reply in their thread, which outranks a channel's own rule.
     */
    private static Optional<Found> kind(Event event, String userId, Settings rules, List<Mention> mentions, Set<String> ownThreads)
    {
        if (event.bot() || event.user().isEmpty()) {
            return Optional.empty();
        }
        if (event.user().orElseThrow().equals(userId)) {
            return Optional.of(new Found(SlackMessage.Kind.OWN, Optional.empty()));
        }
        String text = event.text().orElse("");
        String type = event.channelType().orElse(event.channel().startsWith("D") ? "im" : "channel");
        Reach reach = switch (type) {
            case "im" -> rules.dms();
            case "mpim" -> rules.mpims();
            default -> rules.channel(event.channel()).reach();
        };
        if (reach == Reach.OFF) {
            return Optional.empty();
        }
        if (text.contains("<@" + userId + ">")) {
            return Optional.of(new Found(SlackMessage.Kind.MENTION, Optional.empty()));
        }
        Optional<Mention> group = mentions.stream().filter(mention -> text.contains("<!subteam^" + mention.id())).findFirst();
        if (group.isPresent()) {
            return Optional.of(new Found(SlackMessage.Kind.GROUP, group.map(mention -> "@" + mention.handle())));
        }
        if (!type.equals("channel")) {
            return reach == Reach.EVERY_MESSAGE ? Optional.of(new Found(SlackMessage.Kind.DM, Optional.empty())) : Optional.empty();
        }
        // A thread the user started is theirs from Slack's word; one they only wrote in, from what Shifting kept of their words.
        if (event.threadTs().filter(thread -> !thread.equals(event.ts())
                && (event.parentUser().filter(userId::equals).isPresent() || ownThreads.contains(event.channel() + ":" + thread))).isPresent()) {
            return Optional.of(new Found(SlackMessage.Kind.THREAD, Optional.empty()));
        }
        return switch (reach) {
            case EVERY_MESSAGE -> Optional.of(new Found(SlackMessage.Kind.CHANNEL, Optional.empty()));
            case CATCH_UP -> Optional.of(new Found(SlackMessage.Kind.CATCHUP, Optional.empty()));
            case MENTIONS, OFF -> Optional.empty();
        };
    }

    /** Whether a channel's catch-up shows now: on one of its days, from 8:00 in the Mac's time. */
    public boolean catchUpDue(String team, String channel)
    {
        ChannelRule rule = settings(team).channel(channel);
        ZonedDateTime now = clock.instant().atZone(ZoneId.systemDefault());
        return rule.reach() == Reach.CATCH_UP && rule.days().contains(now.getDayOfWeek()) && !now.toLocalTime().isBefore(CATCH_UP_AT);
    }

    private static String defaultName(Event event)
    {
        return switch (event.channelType().orElse("")) {
            case "im" -> "DM";
            case "mpim" -> "Multi-person DM";
            default -> event.channel().startsWith("D") ? "DM" : "#" + event.channel();
        };
    }

    /** Slack's link to the message, a reply's in its thread, at the workspace's own address. */
    private static String permalink(Optional<Workspace> workspace, String team, Event event)
    {
        String base = workspace.map(Workspace::url).filter(url -> url.startsWith("https://")).orElse("https://app.slack.com/client/" + team + "/");
        String link = (base.endsWith("/") ? base : base + "/") + "archives/" + event.channel() + "/p" + event.ts().replace(".", "");
        return event.threadTs().filter(thread -> !thread.equals(event.ts())).map(thread -> link + "?thread_ts=" + thread + "&cid=" + event.channel()).orElse(link);
    }
}
