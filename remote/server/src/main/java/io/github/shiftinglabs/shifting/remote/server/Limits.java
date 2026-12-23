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
package io.github.shiftinglabs.shifting.remote.server;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.net.InetAddresses;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.server.Devices.Admitted;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static java.util.Objects.requireNonNull;

/**
 * What one device, account or network address may do, so none of them slows the rest. Counted in memory, by the minute, hour or day,
 * so a restart starts again. A server that only invites has fewer of them, as its admins know who's on it: those on chat, on changes and
 * on how often a person rings another.
 */
@Component
public class Limits
{
    /** Sixteen hours of following a busy task from an iPhone. */
    static final long ACCOUNT_BYTES_A_DAY = 500L * 1024 * 1024;
    /** What an account's devices may send a minute together, in as many times what one of them may. */
    private static final int ACCOUNT_SHARE = 3;
    static final int PUSHES_AN_HOUR = 2_000;
    /** A device that comes back more often than this is in a loop. */
    static final int RETURNS_A_MINUTE = 60;
    static final Duration PAUSE = Duration.ofMinutes(10);
    /** Connections from one address that no device's hello, join or ask has made good yet: an office's Macs come back together. */
    static final int STRANGERS_A_MINUTE = 100;
    static final int SIGN_INS_AN_HOUR = 60;
    /** Approvals, removals, keys, tokens and the like from one device. */
    static final int CHANGES_A_MINUTE = 300;
    /** What a person's devices together may do in chat, each far past what a person does. */
    static final int CHAT_WRITES_A_MINUTE = 120;
    static final int CHAT_LOOKUPS_A_MINUTE = 300;
    static final int CHAT_SEARCHES_A_MINUTE = 60;
    static final int CATCH_UPS_A_MINUTE = 30;
    static final long CHAT_BYTES_A_DAY = 5L * 1024 * 1024;
    /** What the server may send because of it, to them and to everyone in their chats: one long message goes to a whole group. */
    static final long CHAT_TOLD_A_MINUTE = 50L * 1024 * 1024;
    static final long CHAT_TOLD_A_DAY = 1024L * 1024 * 1024;
    /** How often one person's messages may ring another's phones. */
    static final int RINGS_AN_HOUR = 100;
    private static final Logger log = LoggerFactory.getLogger(Limits.class);

    private final RemoteServerProperties properties;
    private final DailyCounts counts;
    private final Clock clock;
    private final Tally messages = new Tally(Duration.ofMinutes(1));
    private final Tally bytes = new Tally(Duration.ofMinutes(1));
    private final Tally accountBytes = new Tally(Duration.ofDays(1));
    private final Tally got = new Tally(Duration.ofMinutes(1));
    private final Tally pushes = new Tally(Duration.ofHours(1));
    private final Tally returns = new Tally(Duration.ofMinutes(1));
    private final Tally strangers = new Tally(Duration.ofMinutes(1));
    private final Tally signIns = new Tally(Duration.ofHours(1));
    private final Tally changes = new Tally(Duration.ofMinutes(1));
    private final Tally chatWrites = new Tally(Duration.ofMinutes(1));
    private final Tally chatLookups = new Tally(Duration.ofMinutes(1));
    private final Tally chatSearches = new Tally(Duration.ofMinutes(1));
    private final Tally catchUps = new Tally(Duration.ofMinutes(1));
    private final Tally chatBytes = new Tally(Duration.ofDays(1));
    private final Tally told = new Tally(Duration.ofMinutes(1));
    private final Tally toldToday = new Tally(Duration.ofDays(1));
    private final Tally rings = new Tally(Duration.ofHours(1));
    /** Until when each paused device stays out. */
    private final Cache<UUID, Long> paused = CacheBuilder.newBuilder().expireAfterWrite(PAUSE.multipliedBy(2)).build();

    public Limits(RemoteServerProperties properties, DailyCounts counts, Clock clock)
    {
        this.properties = requireNonNull(properties, "properties is null");
        this.counts = requireNonNull(counts, "counts is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public enum Verdict
    {
        FINE,
        /** Its messages go by iCloud, as when a mailbox is full, until the minute, or its account's minute or day, is over. */
        OVER,
        /** It's out of control: it's cut off, and stays out for {@link #PAUSE}. */
        PAUSED
    }

    /** Adds up what each key does, starting again with each new stretch of time. */
    private final class Tally
    {
        private final long stretch;
        private final LoadingCache<String, AtomicLong> totals;

        Tally(Duration stretch)
        {
            this.stretch = stretch.toMillis();
            totals = CacheBuilder.newBuilder().expireAfterWrite(stretch.multipliedBy(2)).maximumSize(100_000).build(CacheLoader.from(() -> new AtomicLong()));
        }

        long add(String key, long amount)
        {
            return totals.getUnchecked(clock.millis() / stretch + " " + key).addAndGet(amount);
        }
    }

    /** Counts a frame from a device. One twice past what it may send a minute is paused, since nothing well behaved gets there. */
    public Verdict sent(Admitted device, int size)
    {
        if (!properties.peopleSignIn()) {
            return Verdict.FINE;
        }
        long frames = messages.add(device.id().toString(), 1);
        long sent = bytes.add(device.id().toString(), size);
        counts.minute(frames, sent);
        long mostFrames = properties.messagesPerMinute();
        if (frames > 2 * mostFrames || sent > 2 * mostBytes()) {
            pause(device.id(), "sent " + frames + " messages and " + (sent >> 20) + " MB in a minute");
            return Verdict.PAUSED;
        }
        if (frames > mostFrames || sent > mostBytes() || messages.add(device.accountId(), 1) > ACCOUNT_SHARE * mostFrames) {
            return Verdict.OVER;
        }
        return accountBytes.add(device.accountId(), size) > ACCOUNT_BYTES_A_DAY ? Verdict.OVER : Verdict.FINE;
    }

    /** Counts what a device gets from its mailbox; false, pausing it, past twice what it may send a minute: it gets the same again and again. */
    public boolean mayGet(Admitted device, int size)
    {
        if (!properties.peopleSignIn() || got.add(device.id().toString(), size) <= 2 * mostBytes()) {
            return true;
        }
        pause(device.id(), "got more than " + (2 * mostBytes() >> 20) + " MB from its mailbox in a minute");
        return false;
    }

    private long mostBytes()
    {
        return properties.megabytesPerMinute() * 1024L * 1024;
    }

    private void pause(UUID deviceId, String why)
    {
        paused.put(deviceId, clock.millis() + PAUSE.toMillis());
        log.warn("{} {}; it stays out for {} minutes", deviceId, why, PAUSE.toMinutes());
    }

    /** Counts a push a device wants sent through Apple; false when it wants too many. */
    public boolean mayPush(Admitted device)
    {
        return !properties.peopleSignIn() || pushes.add(device.id().toString(), 1) <= PUSHES_AN_HOUR;
    }

    /** Counts a change to who and what the server knows; false when a device makes too many. */
    public boolean mayChange(Admitted device)
    {
        return changes.add(device.id().toString(), 1) <= CHANGES_A_MINUTE;
    }

    /** Counts what a person does in chat, in a frame of this size; false when it's too much. Marking messages read isn't counted: how many there are is up to others. */
    public boolean mayChat(String accountId, ChatFrame frame, int size)
    {
        return switch (frame) {
            case ChatFrame.Read ignored -> true;
            case ChatFrame.CatchUp ignored -> within(catchUps, accountId, 1, CATCH_UPS_A_MINUTE, "catches up on chat too often");
            case ChatFrame.Search ignored -> mayBeTold(accountId) && within(chatSearches, accountId, 1, CHAT_SEARCHES_A_MINUTE, "searches chat too often");
            case ChatFrame.Older ignored -> mayLookUp(accountId);
            case ChatFrame.Find ignored -> mayLookUp(accountId);
            case ChatFrame.Look ignored -> mayLookUp(accountId);
            default -> mayBeTold(accountId) && within(chatWrites, accountId, 1, CHAT_WRITES_A_MINUTE, "writes in chat too often") &&
                    within(chatBytes, accountId, size, CHAT_BYTES_A_DAY, "wrote too much in chat today");
        };
    }

    private boolean mayLookUp(String accountId)
    {
        return mayBeTold(accountId) && within(chatLookups, accountId, 1, CHAT_LOOKUPS_A_MINUTE, "looks up too much in chat");
    }

    private boolean mayBeTold(String accountId)
    {
        return told.add(accountId, 0) < CHAT_TOLD_A_MINUTE && toldToday.add(accountId, 0) < CHAT_TOLD_A_DAY;
    }

    /** Counts the characters that went out because of what a person did in chat. */
    public void toldInChat(String accountId, long characters)
    {
        within(told, accountId, characters, CHAT_TOLD_A_MINUTE, "had too much sent in chat");
        within(toldToday, accountId, characters, CHAT_TOLD_A_DAY, "had too much sent in chat today");
    }

    /** Adds to a tally; false past the most, which the log says once each time, so a limit that's too low for someone shows there. */
    private static boolean within(Tally tally, String accountId, long amount, long most, String what)
    {
        long total = tally.add(accountId, amount);
        if (total > most && total - amount <= most) {
            log.warn("{} {}; the rest is dropped for now", accountId, what);
        }
        return total <= most;
    }

    /** Counts one person's message ringing another's phones; false when it's too often. */
    public boolean mayRing(String fromAccountId, String toAccountId)
    {
        return rings.add(fromAccountId + " " + toAccountId, 1) <= RINGS_AN_HOUR;
    }

    /** Counts a new connection; false when its address has too many that no device made good. */
    public boolean mayConnect(Optional<String> address)
    {
        return !properties.peopleSignIn() || address.map(from -> strangers.add(network(from), 1) <= STRANGERS_A_MINUTE).orElse(true);
    }

    /**
     * A connection proved to be a device this server knows, or one signed in to ask, so it counts against that device rather than its
     * address. False while the device is paused, which it is from coming back in a loop too.
     */
    public boolean known(UUID deviceId, Optional<String> address)
    {
        if (!properties.peopleSignIn()) {
            return true;
        }
        if (Optional.ofNullable(paused.getIfPresent(deviceId)).filter(until -> until > clock.millis()).isPresent()) {
            return false;
        }
        address.ifPresent(from -> strangers.add(network(from), -1));
        if (returns.add(deviceId.toString(), 1) > RETURNS_A_MINUTE) {
            pause(deviceId, "came back more than " + RETURNS_A_MINUTE + " times in a minute");
            return false;
        }
        return true;
    }

    /** Counts someone opening the sign-in page; false when their address opens it too often. */
    public boolean maySignIn(Optional<String> address)
    {
        return address.map(from -> signIns.add(network(from), 1) <= SIGN_INS_AN_HOUR).orElse(true);
    }

    /** The address a request comes from, behind the proxy: the last one it forwarded, which the proxy itself wrote. */
    static Optional<String> forwarded(List<String> headers)
    {
        return headers.isEmpty() ? Optional.empty() : Optional.of(headers.getLast().substring(headers.getLast().lastIndexOf(',') + 1).strip());
    }

    /** What counts as one address: an IPv6 customer gets a whole /64 of them. */
    private static String network(String address)
    {
        if (!InetAddresses.isInetAddress(address)) {
            return address;
        }
        InetAddress parsed = InetAddresses.forString(address);
        return parsed instanceof Inet6Address ? HexFormat.of().formatHex(parsed.getAddress(), 0, 8) : address;
    }
}
