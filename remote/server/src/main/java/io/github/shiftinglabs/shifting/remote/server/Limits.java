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
import com.google.common.collect.ConcurrentHashMultiset;
import com.google.common.net.InetAddresses;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.server.Devices.Admitted;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static java.util.Objects.requireNonNull;

/**
 * What one device, account or network address may do, so none of them slows the rest. Counted in memory, by the minute, hour or day,
 * so a restart starts again. A server that only invites has fewer of them, as its admins know who's on it: those on chat, on changes, on
 * how often a person rings another, and on connections of nobody it knows.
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
    /** Those of them Google or GitHub may turn down: GitHub answers for so many of a server's an hour, right or wrong, and then for nobody's. */
    static final int TURNED_DOWN_AN_HOUR = 10;
    /** New requests to join from one network where admins invite the people, as anyone who knows an email may ask there. */
    static final int ASKS_AN_HOUR = 5;
    /** Documents that devices waiting to be let in pass on from one network: three for each comparison, and one takes part in 30 a day. */
    static final int WAITING_EXCHANGES_AN_HOUR = 100;
    /** Approvals, removals, keys, tokens and the like from one device. */
    static final int CHANGES_A_MINUTE = 300;
    /** How often a Mac hears its account anew because some phone says that it was paired with it: once is enough for each of its own. */
    static final int PAIRED_A_MINUTE = 12;
    /** Changes of its account's book from one device: with those it says again to a server that was set back, more than a person ever makes. */
    static final int BOOK_CHANGES_AN_HOUR = 100;
    /** What a device may read of its account's book: a dozen times all that the server keeps of a person's, or twice of one that's full of the largest changes. */
    static final long BOOK_BYTES_A_DAY = 50L * 1024 * 1024;
    /** What a person's devices together may do in chat, each far past what a person does. */
    static final int CHAT_WRITES_A_MINUTE = 120;
    static final int CHAT_WRITES_A_DAY = 5_000;
    static final int CHAT_LOOKUPS_A_MINUTE = 300;
    static final int CHAT_SEARCHES_A_MINUTE = 60;
    static final int CATCH_UPS_A_MINUTE = 30;
    /** The chats that come to devices because of a person: with ten of their own back at once, three hundred on each. The rest wait. */
    static final int CHATS_CAUGHT_UP_A_MINUTE = 3_000;
    /** What a person's chat may take of a processor a minute, and their files again, a tenth of one: on a small machine two dozen of the slowest searches. */
    static final Duration CHAT_WORK_A_MINUTE = Duration.ofSeconds(6);
    static final long CHAT_BYTES_A_DAY = 5L * 1024 * 1024;
    /** What the database keeps for each person that a message reaches. */
    static final int REACHED_BYTES = 400;
    /** What a person's devices may say of how far their work is: an app says it every half a minute at most, but for what matters. */
    static final int WORK_A_MINUTE = 60;
    static final int WORK_A_DAY = 4_000;
    static final long WORK_BYTES_A_DAY = 4L * 1024 * 1024;
    /** What the server may send because of it, to them and to everyone in their chats: one long message goes to a whole group. */
    static final long CHAT_TOLD_A_MINUTE = 50L * 1024 * 1024;
    static final long CHAT_TOLD_A_DAY = 1024L * 1024 * 1024;
    /** How often one person's messages may ring another's phones. */
    static final int RINGS_AN_HOUR = 100;
    /** What a person's devices may send in files a day, and get: far past what fits in their room, and in a day of chat. */
    static final long FILES_SENT_A_DAY = 1024L * 1024 * 1024;
    static final long FILES_GOT_A_DAY = 5L * 1024 * 1024 * 1024;
    /** What asking for a piece of a file costs, however little is in it. */
    private static final int LEAST_PIECE = 4 * 1024;
    /**
     * Pieces of files on their way at once, of one person and of everyone: a slow one keeps one of the web server's threads, of which it has
     * 200. Past what everyone may, whoever has none on its way still gets one, so a few people keep nobody from theirs.
     */
    static final int PIECES_AT_ONCE = 12;
    static final int EVERYONES_PIECES_AT_ONCE = 60;
    static final int MOST_PIECES_AT_ONCE = 120;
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
    private final Tally turnedDown = new Tally(Duration.ofHours(1));
    private final Tally asks = new Tally(Duration.ofHours(1));
    private final Tally waitingExchanges = new Tally(Duration.ofHours(1));
    private final Tally changes = new Tally(Duration.ofMinutes(1));
    private final Tally paired = new Tally(Duration.ofMinutes(1));
    private final Tally bookChanges = new Tally(Duration.ofHours(1));
    private final Tally bookBytes = new Tally(Duration.ofDays(1));
    private final Tally chatWrites = new Tally(Duration.ofMinutes(1));
    private final Tally chatWritesToday = new Tally(Duration.ofDays(1));
    private final Tally chatLookups = new Tally(Duration.ofMinutes(1));
    private final Tally chatSearches = new Tally(Duration.ofMinutes(1));
    private final Tally catchUps = new Tally(Duration.ofMinutes(1));
    private final Tally chatsCaughtUp = new Tally(Duration.ofMinutes(1));
    private final Tally worked = new Tally(Duration.ofMinutes(1));
    private final Tally chatBytes = new Tally(Duration.ofDays(1));
    private final Tally told = new Tally(Duration.ofMinutes(1));
    private final Tally toldToday = new Tally(Duration.ofDays(1));
    private final Tally rings = new Tally(Duration.ofHours(1));
    private final Tally filesSent = new Tally(Duration.ofDays(1));
    private final Tally filesGot = new Tally(Duration.ofDays(1));
    private final ConcurrentHashMultiset<String> pieces = ConcurrentHashMultiset.create();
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
        log.warn("A device {} and stays out for {} minutes", why, PAUSE.toMinutes());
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

    /** Counts a phone that says it was paired with this Mac, as any may who knows its ID; false when there are too many. */
    public boolean mayTellPaired(UUID macId)
    {
        return paired.add(macId.toString(), 1) <= PAIRED_A_MINUTE;
    }

    /** Counts a change of an account's book; false when a device makes too many, which it says again later. */
    public boolean mayChangeBook(Admitted device)
    {
        return within(bookChanges, device.id().toString(), 1, BOOK_CHANGES_AN_HOUR, "changes its account's book too often");
    }

    /** Counts what a device reads of its account's book; false when it's too much for a day. */
    public boolean mayReadBook(UUID deviceId, int size)
    {
        return within(bookBytes, deviceId.toString(), size, BOOK_BYTES_A_DAY, "reads its account's book too often");
    }

    /**
     * What something a person does in chat counts against. Their files have a share of their own beside the rest: apps ask what files there
     * are because of what others send, who could use up with that what the person may write. So has how far their work is, which nobody types,
     * and what they catch up on, which others wrote: with long pages those could keep the person from writing, and from leaving or blocking them.
     */
    static String share(String accountId, ChatFrame frame)
    {
        return switch (frame) {
            case ChatFrame.ListFiles ignored -> files(accountId);
            case ChatFrame.Share ignored -> accountId + " work";
            case ChatFrame.CatchUp ignored -> accountId + " catching up";
            default -> accountId;
        };
    }

    private static String files(String accountId)
    {
        return accountId + " files";
    }

    /** Counts what a person does in chat, in a frame of this size; false when it's too much. How often they mark messages read isn't: how many there are is up to others. */
    public boolean mayChat(String accountId, ChatFrame frame, int size)
    {
        return switch (frame) {
            case ChatFrame.Read ignored -> mayWork(accountId);
            case ChatFrame.CatchUp ignored -> within(catchUps, accountId, 1, CATCH_UPS_A_MINUTE, "catches up on chat too often");
            case ChatFrame.Search ignored -> mayBeTold(accountId) && within(chatSearches, accountId, 1, CHAT_SEARCHES_A_MINUTE, "searches chat too often");
            case ChatFrame.Older ignored -> mayLookUp(accountId);
            case ChatFrame.Find ignored -> mayLookUp(accountId);
            case ChatFrame.Look ignored -> mayLookUp(accountId);
            case ChatFrame.ListFiles ignored -> mayLookUp(share(accountId, frame));
            case ChatFrame.ListSuspensions ignored -> mayLookUp(accountId);
            case ChatFrame.Pass ignored -> mayLookUp(accountId);
            case ChatFrame.Share ignored -> {
                String share = share(accountId, frame);
                yield mayBeTold(share) && within(chatWrites, share, 1, WORK_A_MINUTE, "says how far work is too often") &&
                        within(chatWritesToday, share, 1, WORK_A_DAY, "said how far work is too often today") &&
                        within(chatBytes, share, size, WORK_BYTES_A_DAY, "said too much of how far work is today");
            }
            default -> mayBeTold(accountId) && within(chatWrites, accountId, 1, CHAT_WRITES_A_MINUTE, "writes in chat too often") &&
                    within(chatWritesToday, accountId, 1, CHAT_WRITES_A_DAY, "wrote too often in chat today") &&
                    within(chatBytes, accountId, size, CHAT_BYTES_A_DAY, "wrote too much in chat today");
        };
    }

    private boolean mayLookUp(String share)
    {
        return mayBeTold(share) && within(chatLookups, share, 1, CHAT_LOOKUPS_A_MINUTE, "looks up too much in chat");
    }

    private boolean mayBeTold(String share)
    {
        return mayWork(share) && told.add(share, 0) < CHAT_TOLD_A_MINUTE && toldToday.add(share, 0) < CHAT_TOLD_A_DAY;
    }

    private boolean mayWork(String share)
    {
        return worked.add(share, 0) < CHAT_WORK_A_MINUTE.toNanos();
    }

    /** Counts the processor time that what a person did in chat took, against their {@link #share}. */
    public void workedInChat(String share, Duration time)
    {
        within(worked, share, time.toNanos(), CHAT_WORK_A_MINUTE.toNanos(), "kept the server busy in chat");
    }

    /** Counts a chat that comes to a device, against a {@link #share}; false when it has to wait for the next minute, as so many came, or so much with them. */
    public boolean mayCatchUp(String share)
    {
        return mayBeTold(share) && chatsCaughtUp.add(share, 1) <= CHATS_CAUGHT_UP_A_MINUTE;
    }

    /** Counts whom a person's message reached as what they wrote: a short one that names fifty people keeps a line for each. */
    public void reachedInChat(String accountId, int people)
    {
        within(chatBytes, accountId, (long) people * REACHED_BYTES, CHAT_BYTES_A_DAY, "wrote too much in chat today");
    }

    /** Counts the characters that went out because of what a person did in chat, against their {@link #share}. */
    public void toldInChat(String share, long characters)
    {
        within(told, share, characters, CHAT_TOLD_A_MINUTE, "had too much sent in chat");
        within(toldToday, share, characters, CHAT_TOLD_A_DAY, "had too much sent in chat today");
    }

    /** Adds to a tally; false past the most, which the log says once each time, so a limit that's too low for someone shows there. */
    private static boolean within(Tally tally, String accountId, long amount, long most, String what)
    {
        long total = tally.add(accountId, amount);
        if (total > most && total - amount <= most) {
            log.warn("An account {}. Dropping the rest for now", what);
        }
        return total <= most;
    }

    /** Counts one person's message ringing another's phones; false when it's too often. */
    public boolean mayRing(String fromAccountId, String toAccountId)
    {
        return rings.add(fromAccountId + " " + toAccountId, 1) <= RINGS_AN_HOUR;
    }

    /**
     * A person's device starts sending or getting a piece of a file; false when too many are on their way, or theirs kept the server busy
     * for long enough this minute. Each that starts {@link #pieceDone ends}.
     */
    public boolean mayStartPiece(String accountId)
    {
        int theirs = pieces.add(accountId, 1);
        if (mayWork(files(accountId)) && theirs < PIECES_AT_ONCE && pieces.size() <= (theirs == 0 ? MOST_PIECES_AT_ONCE : EVERYONES_PIECES_AT_ONCE)) {
            return true;
        }
        pieces.remove(accountId);
        return false;
    }

    /** One that started is over, however it went, and took so much of the processor. */
    public void pieceDone(String accountId, Duration time)
    {
        pieces.remove(accountId);
        workedInChat(files(accountId), time);
    }

    /** Counts a piece of a file a person sent; false when it's too much for a day. */
    public boolean maySendPiece(String accountId, int size)
    {
        return within(filesSent, accountId, Math.max(size, LEAST_PIECE), FILES_SENT_A_DAY, "sent too much in files today");
    }

    /** Counts a piece of a file a person gets; false when it's too much for a day. */
    public boolean mayGetPiece(String accountId, int size)
    {
        return within(filesGot, accountId, Math.max(size, LEAST_PIECE), FILES_GOT_A_DAY, "got too much in files today");
    }

    /** Counts a new connection; false when its address has too many that no device made good. */
    public boolean mayConnect(Optional<String> address)
    {
        return address.map(from -> strangers.add(network(from), 1) <= STRANGERS_A_MINUTE).orElse(true);
    }

    /**
     * A connection proved to be a device this server knows, or one signed in to ask, so it counts against that device rather than its
     * address. False while the device is paused, which it is from coming back in a loop too.
     */
    public boolean known(UUID deviceId, Optional<String> address)
    {
        if (!properties.peopleSignIn()) {
            address.ifPresent(from -> strangers.add(network(from), -1));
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

    /**
     * Counts a device that asks to join where admins invite the people; false when too many did from its network. Not by what waits: whoever
     * takes a request back could ask again without end.
     */
    public boolean mayAsk(Optional<String> address)
    {
        return address.map(Limits::network).map(network -> {
            boolean may = asks.add(network, 0) < ASKS_AN_HOUR;
            asks.add(network, may ? 1 : 0);
            return may;
        }).orElse(true);
    }

    /** One of those was let in, so it was somebody's own. */
    public void letIn(Optional<String> address)
    {
        address.ifPresent(from -> asks.add(network(from), -1));
    }

    /** Counts a document that a device waiting to be let in passes on; false when there were too many from its network. */
    public boolean mayExchange(UUID deviceId, Optional<String> address)
    {
        return waitingExchanges.add(address.map(Limits::network).orElseGet(deviceId::toString), 1) <= WAITING_EXCHANGES_AN_HOUR;
    }

    /** Counts someone opening the sign-in page; false when their address opens it too often. */
    public boolean maySignIn(Optional<String> address)
    {
        return address.map(from -> signIns.add(network(from), 1) <= SIGN_INS_AN_HOUR).orElse(true);
    }

    /** Counts asking Google or GitHub about someone who came back, as turned down until they {@link #vouchedFor vouch} for them; false when that's too many. */
    public boolean mayAskAbout(Optional<String> address)
    {
        return address.map(from -> turnedDown.add(network(from), 1) <= TURNED_DOWN_AN_HOUR).orElse(true);
    }

    public void vouchedFor(Optional<String> address)
    {
        address.ifPresent(from -> turnedDown.add(network(from), -1));
    }

    /**
     * The address a request comes from: behind the proxy the last one it forwarded, which the proxy itself wrote, and never the connection's own,
     * as that's the proxy's for everyone.
     */
    public Optional<String> address(HttpServletRequest request)
    {
        if (!properties.behindProxy()) {
            return Optional.of(request.getRemoteAddr());
        }
        Optional<String> last = Optional.empty();
        for (Enumeration<String> forwarded = request.getHeaders("X-Forwarded-For"); forwarded.hasMoreElements(); ) {
            last = Optional.of(forwarded.nextElement());
        }
        return last.map(from -> from.substring(from.lastIndexOf(',') + 1).strip());
    }

    static boolean isSameNetwork(Optional<String> one, Optional<String> other)
    {
        return one.map(Limits::network).equals(other.map(Limits::network));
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
