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
package io.github.shiftinglabs.shifting.app.calendar;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccount;
import io.github.shiftinglabs.shifting.integration.google.GoogleCalendar;
import io.github.shiftinglabs.shifting.integration.google.GoogleCalendars;
import io.github.shiftinglabs.shifting.integration.google.GoogleEvent;
import io.github.shiftinglabs.shifting.integration.google.GoogleReply;
import io.github.shiftinglabs.shifting.integration.google.GoogleWorkspace;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.config.AsyncConfig.IO_EXECUTOR;
import static java.util.Objects.requireNonNull;

/**
 * The calendars of every signed-in Google account, which of them the user keeps shown, and their meetings for a span of the Calendar
 * page. Google is read on request and its answers are kept in memory for two minutes; only the hidden calendars are stored.
 */
@Service
public class CalendarMeetings
{
    public static final String WORK = "work";
    public static final String REMINDERS = "reminders";
    static final String HIDDEN = "calendar.hidden";
    // Amber marks reminders and grey the user's own work, so Google's calendars take the other label colours, in list order.
    private static final List<String> COLORS = ImmutableList.of("blue", "teal", "purple", "pink", "green", "red");
    private static final Duration FRESH = Duration.ofMinutes(2);

    private final GoogleWorkspace google;
    private final GoogleCalendars calendars;
    private final AppSettingsStore settings;
    private final ObjectMapper mapper;
    private final ExecutorService executor;
    private final Clock clock;
    // ponytail: one entry per account and per calendar and span read, never evicted; spans are the weeks and months a person pages through.
    private final Map<String, Read<List<GoogleCalendar>>> lists = new ConcurrentHashMap<>();
    private final Map<String, Read<List<GoogleEvent>>> reads = new ConcurrentHashMap<>();

    public CalendarMeetings(GoogleWorkspace google, GoogleCalendars calendars, AppSettingsStore settings, ObjectMapper mapper,
            @Qualifier(IO_EXECUTOR) ExecutorService executor, Clock clock)
    {
        this.google = requireNonNull(google, "google is null");
        this.calendars = requireNonNull(calendars, "calendars is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.executor = requireNonNull(executor, "executor is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * @param work whether the user's own work shows
     * @param reminders whether the user's reminders show
     */
    public record Sources(boolean work, boolean reminders, List<Account> accounts)
    {
        public Sources
        {
            accounts = ImmutableList.copyOf(accounts);
        }
    }

    /**
     * @param problem why the account's calendars could not be read: Google's words, or what its sign-in needs
     */
    public record Account(String accountId, String email, GoogleAccount.State state, Optional<String> problem, List<Calendar> calendars)
    {
        public Account
        {
            requireNonNull(accountId, "accountId is null");
            requireNonNull(email, "email is null");
            requireNonNull(state, "state is null");
            requireNonNull(problem, "problem is null");
            calendars = ImmutableList.copyOf(calendars);
        }
    }

    /**
     * @param key what showing or hiding it names: the account's id and the calendar's id
     * @param color the Slate label colour it is drawn in, such as blue
     */
    public record Calendar(String key, String id, String name, boolean primary, String color, boolean shown)
    {
        public Calendar
        {
            requireNonNull(key, "key is null");
            requireNonNull(id, "id is null");
            requireNonNull(name, "name is null");
            requireNonNull(color, "color is null");
        }
    }

    /**
     * @param profile the account's sign-in, which reading the event's details or changing it takes
     * @param start an RFC 3339 time, or an ISO date for an all-day event
     * @param declined whether the user said no, so the event takes no time
     * @param invited whether the user has not answered the invitation yet
     * @param mine whether the user organizes it or it has no guests, so the user may change it
     */
    public record Meeting(String calendarKey, String color, String profile, String calendarId, String id, String title, String start, String end, boolean allDay,
            boolean declined, boolean invited, boolean mine)
    {
        public Meeting
        {
            requireNonNull(calendarKey, "calendarKey is null");
            requireNonNull(color, "color is null");
            requireNonNull(profile, "profile is null");
            requireNonNull(calendarId, "calendarId is null");
            requireNonNull(id, "id is null");
            requireNonNull(title, "title is null");
            requireNonNull(start, "start is null");
            requireNonNull(end, "end is null");
        }
    }

    /**
     * @param calendar the calendar that could not be read, or none when the whole account could not
     * @param message Google's words, or what the account's sign-in needs
     */
    public record Problem(String email, Optional<String> calendar, String message)
    {
        public Problem
        {
            requireNonNull(email, "email is null");
            requireNonNull(calendar, "calendar is null");
            requireNonNull(message, "message is null");
        }
    }

    public record Meetings(List<Meeting> meetings, List<Problem> problems)
    {
        public Meetings
        {
            meetings = ImmutableList.copyOf(meetings);
            problems = ImmutableList.copyOf(problems);
        }
    }

    public Sources sources()
    {
        Set<String> hidden = hidden();
        List<Account> accounts = listed(false).stream()
                .map(listed -> new Account(listed.account().accountId(), listed.account().email(), listed.account().state(), listed.problem(), listed.calendars().stream()
                        .map(calendar -> new Calendar(calendar.key(), calendar.calendar().id(), calendar.calendar().name(), calendar.calendar().primary(), calendar.color(),
                                !hidden.contains(calendar.key())))
                        .collect(toImmutableList())))
                .collect(toImmutableList());
        return new Sources(!hidden.contains(WORK), !hidden.contains(REMINDERS), accounts);
    }

    /** A signed-in account the Assistant can offer events and emails from: its sign-in, its address, and its calendars. */
    public record Place(String profile, String email, List<GoogleCalendar> calendars)
    {
        public Place
        {
            requireNonNull(profile, "profile is null");
            requireNonNull(email, "email is null");
            calendars = ImmutableList.copyOf(calendars);
        }
    }

    /** The accounts whose calendars could be read, shown or hidden, as the Calendar lists them. */
    public List<Place> places()
    {
        return listed(false).stream().filter(found -> found.problem().isEmpty())
                .map(found -> new Place(found.account().profile(), found.account().email(), found.calendars().stream().map(Colored::calendar).collect(toImmutableList())))
                .collect(toImmutableList());
    }

    /** Shows or hides one source: {@link #WORK}, {@link #REMINDERS}, or a calendar by its key. */
    public synchronized void show(String key, boolean shown)
    {
        checkArgument(!key.isBlank() && key.length() <= 2000, "Name a calendar to show or hide");
        Set<String> hidden = new TreeSet<>(hidden());
        if (shown) {
            hidden.remove(key);
        }
        else {
            hidden.add(key);
        }
        try {
            settings.put(HIDDEN, mapper.writeValueAsString(hidden));
        }
        catch (JsonProcessingException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /**
     * The shown calendars' meetings from {@code first} to {@code last} inclusive, on the user's wall clock. A calendar or account that
     * could not be read is named with Google's words while the rest still show. {@code fresh} reads Google again, as Refresh does.
     */
    public Meetings meetings(LocalDate first, LocalDate last, boolean fresh)
    {
        checkArgument(!last.isBefore(first) && first.plusDays(CalendarService.MAXIMUM_DAYS).isAfter(last), "Choose up to %s days, from before to",
                CalendarService.MAXIMUM_DAYS);
        ZoneId zone = ZoneId.systemDefault();
        Instant from = first.atStartOfDay(zone).toInstant();
        Instant to = last.plusDays(1).atStartOfDay(zone).toInstant();
        Set<String> hidden = hidden();
        List<Listed> listed = listed(fresh);
        List<Meeting> meetings = new ArrayList<>();
        List<Problem> problems = new ArrayList<>();
        listed.stream().filter(found -> found.problem().isPresent())
                .forEach(found -> problems.add(new Problem(found.account().email(), Optional.empty(), found.problem().orElseThrow())));
        // Accounts are read side by side; each account's calendars go one after another through that account's own connector.
        perAccount(listed.stream().filter(found -> found.problem().isEmpty()).collect(toImmutableList()), found -> {
            List<Meeting> read = new ArrayList<>();
            List<Problem> failed = new ArrayList<>();
            for (Colored calendar : found.calendars()) {
                if (hidden.contains(calendar.key())) {
                    continue;
                }
                String profile = found.account().profile();
                try {
                    cached(reads, profile + "|" + calendar.calendar().id() + "|" + first + "|" + last, fresh,
                            () -> calendars.events(profile, calendar.calendar().id(), from, to))
                            .forEach(event -> read.add(new Meeting(calendar.key(), calendar.color(), profile, event.calendarId(), event.id(), event.title(), event.start(),
                                    event.end(), event.allDay(), event.myReply().filter(reply -> reply == GoogleReply.DECLINED).isPresent(),
                                    event.myReply().filter(reply -> reply == GoogleReply.NEEDS_ACTION).isPresent() && !event.mine(), event.mine())));
                }
                catch (RuntimeException failure) {
                    failed.add(new Problem(found.account().email(), Optional.of(calendar.calendar().name()), message(failure)));
                }
            }
            return new Meetings(read, failed);
        }).forEach(read -> {
            meetings.addAll(read.meetings());
            problems.addAll(read.problems());
        });
        return new Meetings(meetings, problems);
    }

    /** Every account with its calendars coloured in list order, the colours running on across accounts as the page draws them. */
    private List<Listed> listed(boolean fresh)
    {
        List<GoogleAccount> accounts = google.status().accounts();
        List<Listed> read = perAccount(accounts, account -> {
            if (account.state() != GoogleAccount.State.READY) {
                return new Listed(account, ImmutableList.of(), Optional.of(account.problem().orElse(account.state() == GoogleAccount.State.EXPIRED
                        ? "Google ended the sign-in. Reconnect it in Settings." : "Google refused this account's calendars.")));
            }
            try {
                List<GoogleCalendar> list = cached(lists, account.profile(), fresh, () -> calendars.calendars(account.profile()));
                return new Listed(account, list.stream().map(calendar -> new Colored(account.accountId() + "|" + calendar.id(), calendar, "")).collect(toImmutableList()),
                        Optional.empty());
            }
            catch (RuntimeException failure) {
                return new Listed(account, ImmutableList.of(), Optional.of(message(failure)));
            }
        });
        ImmutableList.Builder<Listed> colored = ImmutableList.builder();
        int index = 0;
        for (Listed found : read) {
            ImmutableList.Builder<Colored> list = ImmutableList.builder();
            for (Colored calendar : found.calendars()) {
                list.add(new Colored(calendar.key(), calendar.calendar(), COLORS.get(index++ % COLORS.size())));
            }
            colored.add(new Listed(found.account(), list.build(), found.problem()));
        }
        return colored.build();
    }

    private <A, T> List<T> perAccount(List<A> accounts, Function<A, T> read)
    {
        List<CompletableFuture<T>> started = accounts.stream().map(account -> CompletableFuture.supplyAsync(() -> read.apply(account), executor)).collect(toImmutableList());
        return started.stream().map(CompletableFuture::join).collect(toImmutableList());
    }

    private <T> T cached(Map<String, Read<T>> cache, String key, boolean fresh, Supplier<T> read)
    {
        Instant now = clock.instant();
        Read<T> kept = cache.get(key);
        if (!fresh && kept != null && now.isBefore(kept.at().plus(FRESH))) {
            return kept.value();
        }
        T value = read.get();
        cache.put(key, new Read<>(now, value));
        return value;
    }

    private Set<String> hidden()
    {
        return settings.get(HIDDEN).map(raw -> {
            try {
                return ImmutableSet.copyOf(mapper.readValue(raw, new TypeReference<List<String>>() {}));
            }
            catch (JsonProcessingException failure) {
                return ImmutableSet.<String>of();
            }
        }).orElse(ImmutableSet.of());
    }

    private static String message(RuntimeException failure)
    {
        return Optional.ofNullable(failure.getMessage()).filter(text -> !text.isBlank()).orElse("Google Calendar could not be read.");
    }

    private record Listed(GoogleAccount account, List<Colored> calendars, Optional<String> problem) {}

    private record Colored(String key, GoogleCalendar calendar, String color) {}

    private record Read<T>(Instant at, T value) {}
}
