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
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.remote.protocol.AccountEntry;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.protocol.SealingKey;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Change;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Changes;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ConnectGitHub;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.GitHubConnected;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Invitation;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.InviteCodes;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Invited;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.People;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import io.github.shiftinglabs.shifting.remote.protocol.ServerMember;
import io.github.shiftinglabs.shifting.remote.protocol.SignedPayload;
import io.github.shiftinglabs.shifting.remote.server.RemoteServerProperties.Signup;
import io.github.shiftinglabs.shifting.remote.server.SignInProvider.SignedIn;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntryEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.ActivityTokenEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.BookChangeEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.InviteCodeEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.InviteEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.JoinRequestEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.KnownDeviceEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MacEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MemberEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.ProviderAccountEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.PushTokenEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.RemovalEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.SealingKeyEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.SetupCodeEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountEntryRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.ActivityTokenRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.BookChangeRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.InviteCodeRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.InviteRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.JoinRequestRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.KnownDeviceRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MacRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MemberRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.ProviderAccountRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.PushTokenRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.RemovalRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.SealingKeyRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.SetupCodeRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.WaitingEnvelopeRepository;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity.normalized;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static java.lang.Math.toIntExact;
import static java.util.Objects.requireNonNull;

/**
 * Who may use this server. Each person has an account: the first admin's comes from the setup line, anyone else's from an
 * admin's invite or from signing in on the server's page, with an invite code or openly, each with the device that joins with it as its
 * first. A person's next devices ask to join their account and wait until one of its devices approves them with an entry it
 * signs; phones come in on a Mac's note. Devices pass notes and envelopes only within their account.
 */
@Service
public class Devices
{
    public static final long REQUEST_LIFETIME = 24 * 3_600_000L;
    public static final long INVITE_LIFETIME = 7 * 24 * 3_600_000L;
    /** Answered and expired requests stay this long past their expiry, so a device that was away still hears how. */
    static final long ANSWERS_KEPT = 7 * 24 * 3_600_000L;
    /** A used or ended invite stays this long past its expiry, so admins see who used it. */
    static final long INVITES_KEPT = 30 * 24 * 3_600_000L;
    /** For one account, of which one network gets all but the last: a stranger can't keep its person's own device out alone. */
    static final int MOST_WAITING = 5;
    /** Where admins invite the people, a request ends so long after its device was last here. */
    static final long ASKING_KEPT = 3_600_000L;
    /** Removed devices kept for one account, the newest: each of its devices hears them all. */
    static final int MOST_REMOVED = 64;
    /** Changes kept of an account's book, for a device that was away: a person's devices make a few a month. */
    static final int MOST_CHANGES = 5_000;
    /** How long after a device was taken off the book may say so. */
    private static final long BOOK_FOLLOWS = 60_000L;
    /** The last ones that stay once the account starts anew, with another book. */
    static final int KEPT_CHANGES = 256;
    /** How long an ID stays the key's that came with it, after its device was last here. */
    static final long KNOWN_KEPT = 90 * 24 * 3_600_000L;
    /** For so many devices of one account, and phones of one Mac with itself: far more than any person has, and whoever has one Mac can't use up the rest's. */
    static final int MOST_KNOWN = 256;
    static final int MOST_KNOWN_BY_ONE = 16;
    /** Phones one Mac may have noted at once, their notes run out or not. */
    static final int MOST_NOTED = 64;
    /** Phones forgotten at once: everyone waits meanwhile. The rest go with the next minutes. */
    private static final int MOST_TIDIED = 200;
    /** A phone's push token lasts this long after it last sent it, so a phone that's gone stops getting pushes. */
    static final long PUSH_TOKEN_KEPT = 7 * 24 * 3_600_000L;
    /** A Live Activity's token lasts at most this long from its first, as long as iOS keeps an activity. */
    static final long ACTIVITY_TOKEN_KEPT = 12 * 3_600_000L;
    /** A phone's activities with a token kept at once; iOS runs far fewer. */
    static final int MOST_ACTIVITIES = 16;
    /** How long a sign-in's code works: long enough to come back from the browser. */
    static final long SIGN_IN_LIFETIME = 5 * 60_000L;
    private static final long SETUP_LIFETIME = 15 * 60_000L;
    /** Devices one account may have where people sign in; Settings says so on a Mac whose account has them all. */
    static final int MOST_DEVICES = 10;
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    /** Sign-ins whose code is still unused, by the code's hash. ponytail: in memory, so a restart means signing in again. */
    private final Cache<String, SignIn> signIns = CacheBuilder.newBuilder().expireAfterWrite(Duration.ofMillis(2 * SIGN_IN_LIFETIME)).maximumSize(10_000).build();

    /** People GitHub named, whose code is still unused, by the code's hash. A sign-in's code is never among them, nor one of these there. */
    private final Cache<String, Named> named = CacheBuilder.newBuilder().expireAfterWrite(Duration.ofMillis(2 * SIGN_IN_LIFETIME)).maximumSize(10_000).build();

    private final AccountRepository accounts;
    private final ProviderAccountRepository providerAccounts;
    private final MacRepository macs;
    private final SetupCodeRepository setupCodes;
    private final InviteRepository invites;
    private final InviteCodeRepository inviteCodes;
    private final AccountEntryRepository entries;
    private final JoinRequestRepository joins;
    private final RemovalRepository removals;
    private final KnownDeviceRepository knownDevices;
    private final BookChangeRepository changes;
    private final MemberRepository members;
    private final SealingKeyRepository sealingKeys;
    private final PushTokenRepository pushTokens;
    private final ActivityTokenRepository activityTokens;
    private final WaitingEnvelopeRepository envelopes;
    private final Chats chats;
    private final Limits limits;
    private final RemoteServerProperties properties;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public Devices(AccountRepository accounts, ProviderAccountRepository providerAccounts, MacRepository macs, SetupCodeRepository setupCodes,
            InviteRepository invites, InviteCodeRepository inviteCodes, AccountEntryRepository entries, JoinRequestRepository joins, RemovalRepository removals,
            KnownDeviceRepository knownDevices, BookChangeRepository changes, MemberRepository members, SealingKeyRepository sealingKeys, PushTokenRepository pushTokens,
            ActivityTokenRepository activityTokens, WaitingEnvelopeRepository envelopes, Chats chats, Limits limits, RemoteServerProperties properties, Clock clock)
    {
        this.accounts = requireNonNull(accounts, "accounts is null");
        this.providerAccounts = requireNonNull(providerAccounts, "providerAccounts is null");
        this.macs = requireNonNull(macs, "macs is null");
        this.setupCodes = requireNonNull(setupCodes, "setupCodes is null");
        this.invites = requireNonNull(invites, "invites is null");
        this.inviteCodes = requireNonNull(inviteCodes, "inviteCodes is null");
        this.entries = requireNonNull(entries, "entries is null");
        this.joins = requireNonNull(joins, "joins is null");
        this.removals = requireNonNull(removals, "removals is null");
        this.knownDevices = requireNonNull(knownDevices, "knownDevices is null");
        this.changes = requireNonNull(changes, "changes is null");
        this.members = requireNonNull(members, "members is null");
        this.sealingKeys = requireNonNull(sealingKeys, "sealingKeys is null");
        this.pushTokens = requireNonNull(pushTokens, "pushTokens is null");
        this.activityTokens = requireNonNull(activityTokens, "activityTokens is null");
        this.envelopes = requireNonNull(envelopes, "envelopes is null");
        this.chats = requireNonNull(chats, "chats is null");
        this.limits = requireNonNull(limits, "limits is null");
        this.properties = requireNonNull(properties, "properties is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public enum Role
    {
        MAC, PHONE
    }

    /**
     * A device the server lets in now, the pairing key its hellos and notes must be signed with, its account, and whether that's an admin's. A
     * task host, which others may run, has no say about its person's account or the server.
     */
    public record Admitted(UUID id, Role role, ECPublicKey key, String accountId, boolean admin, boolean isHost, String enrollment)
    {
        public Admitted
        {
            requireNonNull(id, "id is null");
            requireNonNull(role, "role is null");
            requireNonNull(key, "key is null");
            requireNonNull(accountId, "accountId is null");
            requireNonNull(enrollment, "enrollment is null");
        }

        /** Whose sending and waiting its own counts with: its account's other devices, but a task host's only with the account's other hosts. */
        public String share()
        {
            return isHost ? accountId + " hosts" : accountId;
        }

        /** Still the same device of the same account, let in the same time, whether its person is an admin by now or not. */
        public boolean isSame(Admitted other)
        {
            return id.equals(other.id) && role == other.role && key.equals(other.key) && accountId.equals(other.accountId) && isHost == other.isHost &&
                    enrollment.equals(other.enrollment);
        }
    }

    /** A phone says that its person paired it with this Mac just now, which was in this account then: they want the phone in there too. */
    public record Wish(ECPublicKey phoneKey, UUID macId, String accountId)
    {
        public Wish
        {
            requireNonNull(phoneKey, "phoneKey is null");
            requireNonNull(macId, "macId is null");
            requireNonNull(accountId, "accountId is null");
        }
    }

    /** Who signed in, for the device whose key has this hash, until when. */
    private record SignIn(SignedIn person, String keyHash, Optional<Registered> account, long expiresAt)
    {
        boolean isFor(byte[] publicKey)
        {
            return keyHash.equals(Devices.keyHash(publicKey));
        }
    }

    /** Who GitHub said someone is, for the Mac whose secret has this hash, until when. */
    private record Named(GitHubUser github, String secretHash, long expiresAt) {}

    /** What signing in leads to: a code for the device that opened the page, or why there's none. */
    public sealed interface SignInAnswer
            permits Code, NoCode {}

    /** {@code who} is what its person goes by here; {@code nextDevice} when they have devices already, so one of those lets this one in. */
    public record Code(String code, String who, boolean nextDevice)
            implements SignInAnswer
    {
        public Code
        {
            requireNonNull(code, "code is null");
            requireNonNull(who, "who is null");
        }
    }

    /** What registering leads to: an account, or why there's none. */
    public sealed interface Registration
            permits Registered, NoCode {}

    /** A browser or sign-in code mustn't open a replacement account or one that started over. */
    public record Registered(String accountId, String rootId, boolean made)
            implements Registration
    {
        public Registered
        {
            requireNonNull(accountId, "accountId is null");
            requireNonNull(rootId, "rootId is null");
        }

        private Registered(AccountEntity account, boolean made)
        {
            this(account.getId(), account.getRootId(), made);
        }

        private boolean matches(AccountEntity account)
        {
            return accountId.equals(account.getId()) && rootId.equals(account.getRootId());
        }
    }

    public enum NoCode
            implements SignInAnswer, Registration
    {
        /** There's no room for another account. */
        SIGN_UP_FULL,
        /** A new account takes an invite code here, and this is none. */
        NO_INVITE_CODE,
        /** The invite code made someone else's account. */
        CODE_USED,
        /** There's an account with this email, which opens only with what its person signed in with before. */
        OTHER_SIGN_IN,
        SUSPENDED,
        ENDED
    }

    /** A device's request to join as it stands, and the key it asked with. */
    public record Joining(ECPublicKey key, Request request)
    {
        public Joining
        {
            requireNonNull(key, "key is null");
            requireNonNull(request, "request is null");
        }
    }

    /** A new setup line's code for the admin's email from the server's settings. */
    @Transactional
    public String setupCode()
    {
        return setupCode(properties.admin());
    }

    /**
     * A new setup line's code for this email: it makes an admin's account, or starts that admin's account again with the device
     * that joins with it. It replaces the code before, and only its hash is kept. Empty for someone with an account who isn't an admin.
     */
    @Transactional
    public Optional<String> setupCodeFor(String email)
    {
        if (accounts.findByEmail(normalized(email)).filter(account -> !account.isAdmin()).isPresent()) {
            return Optional.empty();
        }
        return Optional.of(setupCode(email));
    }

    private String setupCode(String email)
    {
        String code = code();
        setupCodes.deleteAllInBatch();
        setupCodes.save(new SetupCodeEntity(hash(code), email, clock.millis() + SETUP_LIFETIME));
        return code;
    }

    @Transactional(readOnly = true)
    public boolean hasAdmin()
    {
        return accounts.existsByAdminTrue();
    }

    /**
     * Makes the account of someone who just signed in on this server's page to register, before any device of theirs is here, and uses up the
     * invite code in the same step, so two people never share one. Whoever has an account keeps it, and their code, and hears when another sign-in
     * opens it. Nobody new when sign-up is full, or, where it takes one, without an invite code that's left.
     */
    @Transactional
    public Registration register(SignedIn person, Optional<String> inviteCode)
    {
        Optional<AccountEntity> known = findAccount(person);
        if (known.isPresent()) {
            return known.get().isSuspended() ? NoCode.SUSPENDED : isClosedTo(person, known.get()) ? NoCode.OTHER_SIGN_IN
                    : new Registered(known.get(), false);
        }
        Optional<NoCode> refused = mayRegister(inviteCode);
        if (refused.isPresent()) {
            return refused.get();
        }
        long now = clock.millis();
        String email = normalized(person.email());
        // Its first device takes the place of the one named here, as when an account starts again.
        AccountEntity account = new AccountEntity(UUID.randomUUID(), email, false, UUID.randomUUID(), now);
        person.github().filter(user -> !taken(user, email)).ifPresent(account::github);
        accounts.save(account);
        open(person.id(), account);
        if (properties.signup() == Signup.CODE) {
            inviteCode.flatMap(this::unused).orElseThrow().use(email, now);
        }
        return new Registered(account, true);
    }

    /** Why someone new may not make an account now, with this invite code or none; empty when they may. */
    @Transactional(readOnly = true)
    public Optional<NoCode> mayRegister(Optional<String> inviteCode)
    {
        if (accounts.count() >= properties.maxAccounts()) {
            return Optional.of(NoCode.SIGN_UP_FULL);
        }
        if (properties.signup() != Signup.CODE) {
            return Optional.empty();
        }
        Optional<InviteCodeEntity> code = inviteCode.flatMap(inviteCodes::findById);
        return code.isEmpty() ? Optional.of(NoCode.NO_INVITE_CODE) : code.filter(found -> found.getUsedAt().isPresent()).map(used -> NoCode.CODE_USED);
    }

    /** What someone goes by here: their name on GitHub, or else their email. */
    @Transactional(readOnly = true)
    public Optional<String> goesBy(Registered registered)
    {
        return accounts.findById(registered.accountId()).filter(registered::matches).map(Devices::goesBy);
    }

    private static String goesBy(AccountEntity account)
    {
        return account.getGitHub().map(GitHubUser::login).orElse(account.getEmail());
    }

    /**
     * A code for someone who just signed in on this server's page, for the device whose key hash opened it: it works once, within
     * {@link #SIGN_IN_LIFETIME}, and only with that key, so another app that catches it can't use it. With it the device is the first of the
     * person's account, or asks to join it once it has some. No code for a suspended account, for one that's {@link #isClosedTo closed} to them,
     * or without an account; where anyone may sign up, the device makes it, unless sign-up is full. When their email changed at Google or
     * GitHub, or their name on GitHub, their account's does here.
     */
    @Transactional
    public SignInAnswer signIn(SignedIn person, String keyHash)
    {
        return signIn(person, keyHash, Optional.empty());
    }

    @Transactional
    public SignInAnswer signIn(SignedIn person, String keyHash, Optional<Registered> registered)
    {
        Optional<AccountEntity> account = findAccount(person);
        if (registered.isPresent() && account.filter(registered.get()::matches).isEmpty()) {
            return NoCode.ENDED;
        }
        if (account.isEmpty()) {
            // On the website there's no device to make it.
            Optional<NoCode> refused = keyHash.isEmpty() ? Optional.of(NoCode.NO_INVITE_CODE) : mayRegister(Optional.empty());
            if (refused.isPresent()) {
                return refused.get();
            }
        }
        if (account.filter(AccountEntity::isSuspended).isPresent()) {
            return NoCode.SUSPENDED;
        }
        if (account.filter(found -> isClosedTo(person, found)).isPresent()) {
            return NoCode.OTHER_SIGN_IN;
        }
        account.ifPresent(found -> {
            // First, as the account is saved and let go with its email.
            person.github().filter(user -> found.getGitHub().filter(known -> known.id() == user.id()).isPresent()).ifPresent(found::github);
            changeEmail(found, normalized(person.email()));
        });
        String code = code();
        signIns.put(hash(code), new SignIn(person, keyHash, account.map(found -> new Registered(found, false)), clock.millis() + SIGN_IN_LIFETIME));
        return new Code(code, account.map(Devices::goesBy).orElseGet(() -> normalized(person.email())), account.filter(this::hasDevices).isPresent());
    }

    /**
     * A code for someone GitHub just named on this server's page: it works once, within {@link #SIGN_IN_LIFETIME}, and only for the
     * Mac whose secret has this hash, so neither another app that catches it nor another person's Mac can use it.
     */
    public String named(GitHubUser github, String secretHash)
    {
        String code = code();
        named.put(hash(code), new Named(github, secretHash, clock.millis() + SIGN_IN_LIFETIME));
        return code;
    }

    /**
     * A Mac's person is whom GitHub named from now on, and that account there opens theirs here, unless someone here has it already:
     * then nothing changes. Nobody when the code isn't this Mac's or is over, or its person needs none.
     */
    @Transactional
    public GitHubConnected connect(Admitted mac, ConnectGitHub connect)
    {
        if (mac.role() != Role.MAC || !isCurrentMember(mac)) {
            return new GitHubConnected(Optional.empty(), false);
        }
        String hash = hash(connect.code());
        Optional<Named> code = Optional.ofNullable(named.getIfPresent(hash))
                .filter(found -> found.expiresAt() > clock.millis() && found.secretHash().equals(keyHash(connect.secret().getBytes(StandardCharsets.UTF_8))));
        Optional<AccountEntity> account = accounts.findById(mac.accountId()).filter(this::connectsGitHub);
        if (code.isEmpty() || account.isEmpty()) {
            return new GitHubConnected(Optional.empty(), false);
        }
        named.invalidate(hash);
        return new GitHubConnected(Optional.of(code.get().github()), !connect(account.get(), code.get().github()));
    }

    private boolean connect(AccountEntity account, GitHubUser github)
    {
        String providerAccount = "github:" + github.id();
        if (taken(github, account.getEmail()) || providerAccounts.findById(providerAccount).filter(known -> !known.getAccountId().equals(account.getId())).isPresent()) {
            return false;
        }
        account.github(github);
        open(providerAccount, account);
        return true;
    }

    /** Whether someone here has this GitHub user already. */
    @Transactional(readOnly = true)
    public boolean isHere(GitHubUser github)
    {
        return taken(github, "") || providerAccounts.existsById("github:" + github.id());
    }

    /** Whether someone may say who they are on GitHub through GitHub itself: they came with Google, and people chat by those names here. */
    private boolean connectsGitHub(AccountEntity account)
    {
        return account.getGitHub().isEmpty() && properties.signup() == Signup.CODE && !properties.githubClientId().isBlank() &&
                providerAccounts.existsByAccountIdAndIdStartingWith(account.getId(), "google:");
    }

    /** The account of someone who signed in: the one a device came in to with their account at Google or GitHub, else the one with their email. */
    private Optional<AccountEntity> findAccount(SignedIn person)
    {
        return accounts.findByProviderAccount(person.id()).or(() -> accounts.findByEmail(normalized(person.email())));
    }

    /**
     * Whether an account stays shut to someone who has its email alone, which can be another person's by now: it has no device to ask, and it's an
     * admin's, or its person signs in some other way.
     */
    private boolean isClosedTo(SignedIn person, AccountEntity account)
    {
        return !hasDevices(account) && accounts.findByProviderAccount(person.id()).filter(known -> known.getId().equals(account.getId())).isEmpty() && needsSignIn(account);
    }

    private boolean needsSignIn(AccountEntity account)
    {
        return account.isAdmin() || providerAccounts.existsByAccountId(account.getId());
    }

    /** The email of the account someone who signed in has here, or will have. */
    private String accountEmail(SignedIn person)
    {
        return findAccount(person).map(AccountEntity::getEmail).orElseGet(() -> normalized(person.email()));
    }

    /**
     * Gives an account the email its person has now, with what's kept by the one before. An admin's stays, as the server's settings
     * and a setup line name them by it, and so does one whose new email is another account's.
     */
    private void changeEmail(AccountEntity account, String email)
    {
        String before = account.getEmail();
        if (before.equals(email) || account.isAdmin() || accounts.findByEmail(email).isPresent()) {
            return;
        }
        account.email(email);
        joins.changeEmail(before, email);
        invites.changeEmail(before, email);
        inviteCodes.changeEmail(before, email);
    }

    /**
     * From now on this account at Google or GitHub opens the account here, whatever its email is. Only for one that made it, or a device
     * just came in with: signing in alone proves no more than the email.
     */
    private void open(String providerAccount, AccountEntity account)
    {
        providerAccounts.save(new ProviderAccountEntity(providerAccount, account.getId()));
    }

    private Optional<InviteCodeEntity> unused(String inviteCode)
    {
        return inviteCodes.findById(inviteCode).filter(code -> code.getUsedAt().isEmpty());
    }

    /** New invite codes, each for one new account, made by the admin with this account, or on the server's command line. */
    @Transactional
    public List<String> makeInviteCodes(int count, Optional<String> madeBy)
    {
        InviteCodes.checkCount(count);
        List<String> made = Stream.generate(this::code).limit(count).collect(toImmutableList());
        long now = clock.millis();
        inviteCodes.saveAll(made.stream().map(code -> new InviteCodeEntity(code, madeBy, now)).collect(toImmutableList()));
        return made;
    }

    /** An admin copied this code to give it to someone. One that's used or gone stays as it is. */
    @Transactional
    public void inviteCodeCopied(String code)
    {
        unused(code).ifPresent(found -> found.copied(clock.millis()));
    }

    /** Deletes a code nobody has used, so it lets nobody in any more. */
    @Transactional
    public void deleteInviteCode(String code)
    {
        unused(code).ifPresent(inviteCodes::delete);
    }

    /** Whom someone chats with once they come with this code: the admin who made it, unless they don't chat themselves. */
    private Optional<GitHubUser> inviter(InviteCodeEntity code)
    {
        return code.getMadeBy().flatMap(accounts::findById).filter(chats::isOn).flatMap(AccountEntity::getGitHub);
    }

    /** The invite codes there are, oldest first, with who used them. */
    @Transactional(readOnly = true)
    public List<InviteCodeEntity> inviteCodes()
    {
        return inviteCodes.findAllByOrderByMadeAt();
    }

    /** What a setup line's, an open invite's or a sign-in's code is for, without using it up. */
    @Transactional(readOnly = true)
    public Optional<Invitation> invitation(String code)
    {
        String hash = hash(code);
        long now = clock.millis();
        Optional<SetupCodeEntity> setup = setupCodes.findByHashAndExpiresAtGreaterThan(hash, now);
        if (setup.isPresent()) {
            return Optional.of(new Invitation(setup.get().getEmail(), true, Optional.empty(), OptionalLong.of(setup.get().getExpiresAt()), Optional.empty(), false));
        }
        Optional<SignIn> signIn = signIn(hash, now);
        if (signIn.isPresent()) {
            String email = accountEmail(signIn.get().person());
            boolean nextDevice = accounts.findByEmail(email).filter(this::hasDevices).isPresent();
            return Optional.of(new Invitation(email, false, Optional.empty(), OptionalLong.of(signIn.get().expiresAt()),
                    signIn.get().person().github().filter(user -> !taken(user, email)), nextDevice));
        }
        return invites.findById(hash)
                .filter(invite -> invite.open(now))
                .map(invite -> new Invitation(invite.getEmail(), false, invite.getMadeBy(), OptionalLong.of(invite.getExpiresAt()), invite.getGitHub(), false));
    }

    /**
     * Lets a device in with a code, which it uses up, as its account's first device, a Mac or a client. The setup line's makes the
     * admin's account, or starts it again; an invite's makes the invited person's, as the GitHub user it names. A sign-in's works only for
     * the key it was made for and never for an admin: with it the account its person registered begins, or where anyone may sign up it's
     * made. An account with no devices left starts again. A device already in gets in again with its own key. Empty otherwise.
     */
    @Transactional
    public Optional<Admitted> join(UUID deviceId, byte[] publicKey, String code, String name, Account.Device.Kind kind)
    {
        Optional<MacEntity> known = macs.findById(deviceId.toString());
        if (known.isPresent()) {
            return Arrays.equals(known.get().getPublicKey(), publicKey) ? admitted(deviceId) : Optional.empty();
        }
        if (isTaken(deviceId, publicKey)) {
            return Optional.empty();
        }
        long now = clock.millis();
        String hash = hash(code);
        Optional<SetupCodeEntity> setup = setupCodes.findByHashAndExpiresAtGreaterThan(hash, now);
        Optional<InviteEntity> invite = setup.isPresent() ? Optional.empty() : invites.findById(hash).filter(found -> found.open(now));
        Optional<SignIn> signIn = setup.isPresent() || invite.isPresent() ? Optional.empty()
                : signIn(hash, now).filter(found -> found.isFor(publicKey));
        if (setup.isEmpty() && invite.isEmpty() && signIn.isEmpty()) {
            return Optional.empty();
        }
        String email = setup.map(SetupCodeEntity::getEmail).or(() -> invite.map(InviteEntity::getEmail)).orElseGet(() -> accountEmail(signIn.orElseThrow().person()));
        Optional<AccountEntity> account = accounts.findByEmail(email);
        // The person may have registered or become an admin since the invite was issued.
        if ((setup.isEmpty() && account.filter(this::hasDevices).isPresent()) || (invite.isPresent() && account.filter(this::needsSignIn).isPresent())) {
            return Optional.empty();
        }
        if (account.filter(AccountEntity::isSuspended).isPresent()) {
            return Optional.empty();
        }
        // The account may be gone, or sign-up have filled up, since the code was made, or the device left that would have been asked.
        if (signIn.isPresent() && account.map(found -> isClosedTo(signIn.get().person(), found)).orElseGet(() -> mayRegister(Optional.empty()).isPresent())) {
            return Optional.empty();
        }
        signIn.ifPresent(used -> signIns.invalidate(hash));
        AccountEntity joined = account.orElseGet(() -> new AccountEntity(UUID.randomUUID(), email, false, deviceId, now));
        if (account.isPresent()) {
            clear(joined);
            // Whoever registered with one sign-in and said who they are by the other still comes in by both; a setup line or an invite starts anew.
            if (signIn.isEmpty()) {
                providerAccounts.deleteByAccount(joined.getId());
            }
            joined.restart(deviceId);
        }
        if (setup.isPresent()) {
            joined.admin(true);
            setupCodes.deleteAllInBatch();
        }
        else if (signIn.isPresent()) {
            // Whoever has an admin's email would be an admin here.
            joined.admin(false);
            signIn.get().person().github().filter(user -> !taken(user, email)).ifPresent(joined::github);
        }
        invite.ifPresent(used -> used.use(now));
        invite.flatMap(InviteEntity::getGitHub).ifPresent(joined::github);
        accounts.save(joined);
        signIn.ifPresent(used -> open(used.person().id(), joined));
        joins.deleteById(deviceId.toString());
        comeIn(new MacEntity(deviceId, publicKey, name, kind, joined.getId(), now));
        return admitted(deviceId);
    }

    /** A computer comes in to an account. From then on it's a phone of nobody's, whatever some Mac noted of its ID before, and not one that was taken off. */
    private void comeIn(MacEntity computer)
    {
        members.deleteNaming(computer.getId());
        removals.deleteById(RemovalEntity.id(computer.getAccountId(), computer.getId()));
        macs.save(computer);
        remember(UUID.fromString(computer.getId()), pairingKey(computer.getPublicKey()), computer.getAccountId(), computer.getId());
    }

    /**
     * A person's next device asking to join the account with this email: its waiting request, the one it has or a new one, or how
     * its last one was answered unless it asks again. It waits whether or not that account exists, so asking reveals nothing, and takes
     * no place from those who ask for another one. Empty when it asks with another key than its request's, when too many wait for the
     * account, or when its network asks too often. Where people sign in, a new request instead of the last uses up the code of a
     * sign-in with that email, so no stranger's device shows on a person's screens; it's empty without one.
     */
    @Transactional
    public Optional<Request> ask(UUID deviceId, byte[] publicKey, String email, String name, Account.Device.Kind kind, boolean again, Optional<String> address,
            Optional<String> code)
    {
        // One that's in and still asks is a suspended person's, or says so.
        if (isTaken(deviceId, publicKey)) {
            return Optional.empty();
        }
        long now = clock.millis();
        Optional<JoinRequestEntity> last = joins.findById(deviceId.toString());
        if (last.isPresent()) {
            if (!Arrays.equals(last.get().getPublicKey(), publicKey)) {
                return Optional.empty();
            }
            Request request = request(last.get(), now);
            if (request.state() == Request.State.WAITING || !again) {
                last.get().seen(now);
                return Optional.of(request);
            }
        }
        Optional<SignIn> signIn = code.flatMap(given -> signIn(hash(given), now))
                .filter(found -> found.isFor(publicKey) && accountEmail(found.person()).equals(normalized(email)));
        List<JoinRequestEntity> others = joins.findByEmailAndStateAndExpiresAtGreaterThanOrderByAskedAt(normalized(email), Request.State.WAITING, now);
        if (others.size() >= MOST_WAITING) {
            return Optional.empty();
        }
        if (properties.peopleSignIn()) {
            if (signIn.isEmpty()) {
                return Optional.empty();
            }
            signIns.invalidate(hash(code.orElseThrow()));
        }
        else if (others.stream().filter(other -> Limits.isSameNetwork(other.getAddress(), address)).count() >= MOST_WAITING - 1 || !limits.mayAsk(address)) {
            return Optional.empty();
        }
        return Optional.of(request(joins.save(JoinRequestEntity.waiting(deviceId, publicKey, email, name, kind, now, now + REQUEST_LIFETIME, address,
                signIn.map(found -> found.person().id()))), now));
    }

    /** How a device's request stands, with the key it asked with; empty when it has none. */
    @Transactional(readOnly = true)
    public Optional<Joining> joining(UUID deviceId)
    {
        long now = clock.millis();
        return joins.findById(deviceId.toString()).map(join -> new Joining(pairingKey(join.getPublicKey()), request(join, now)));
    }

    /** The account a waiting device asks to join, when it exists; empty when the device isn't waiting. */
    @Transactional(readOnly = true)
    public Optional<String> askingFor(UUID deviceId)
    {
        return waiting(deviceId).flatMap(join -> accounts.findByEmail(join.getEmail())).map(AccountEntity::getId);
    }

    /**
     * A device of an account lets in a device waiting to join it, with the entry it signed: for that device, its name and key, by
     * the approver, under the account's first device. False when it isn't waiting for this account, the account has all the devices
     * it may, or the entry doesn't check out.
     */
    @Transactional
    public boolean approve(Admitted approver, UUID deviceId, SignedPayload signed)
    {
        if (!isCurrentMember(approver)) {
            return false;
        }
        Optional<AccountEntity> account = accounts.findById(approver.accountId());
        Optional<JoinRequestEntity> waiting = waiting(deviceId).filter(join -> account.map(found -> found.getEmail().equals(join.getEmail())).orElse(false));
        if (waiting.isEmpty() || isTaken(deviceId, waiting.get().getPublicKey()) || isFull(account.get(), clock.millis())) {
            return false;
        }
        AccountEntry entry;
        try {
            entry = AccountEntry.open(signed, approver.key());
        }
        catch (IllegalArgumentException invalid) {
            return false;
        }
        JoinRequestEntity join = waiting.get();
        // A sign-in can have joined another account since this request was made. Approval must never move it.
        if (join.getProviderAccount().flatMap(providerAccounts::findById).filter(known -> !known.getAccountId().equals(approver.accountId())).isPresent()) {
            return false;
        }
        if (!entry.deviceId().equals(deviceId) || !Arrays.equals(entry.publicKey(), join.getPublicKey()) || !entry.name().equals(join.getName())
                || !entry.approvedBy().equals(approver.id()) || !entry.rootId().toString().equals(account.get().getRootId())
                || entry.kind().isPresent() != (join.getKind() == Account.Device.Kind.HOST)) {
            return false;
        }
        comeIn(new MacEntity(deviceId, join.getPublicKey(), join.getName(), join.getKind(), account.get().getId(), clock.millis()));
        entries.save(new AccountEntryEntity(deviceId, account.get().getId(), signed));
        join.getProviderAccount().ifPresent(providerAccount -> open(providerAccount, account.get()));
        limits.letIn(join.getAddress());
        joins.delete(join);
        return true;
    }

    /** A device of the account turns down a device waiting to join it; false when it isn't waiting for this account. */
    @Transactional
    public boolean decline(Admitted decider, UUID deviceId)
    {
        if (!isCurrentMember(decider)) {
            return false;
        }
        Optional<AccountEntity> account = accounts.findById(decider.accountId());
        Optional<JoinRequestEntity> waiting = waiting(deviceId).filter(join -> account.map(found -> found.getEmail().equals(join.getEmail())).orElse(false));
        waiting.ifPresent(join -> join.decline(name(decider.id())));
        return waiting.isPresent();
    }

    /**
     * Starts the account a waiting device asks to join again with that device alone, for a person who lost every other: the others
     * leave it, their Macs hearing so when they come back, and only what this person signed in with opens it. Its account, or empty
     * when it may not; then nothing changes.
     */
    @Transactional
    public Optional<String> startOver(UUID deviceId, byte[] publicKey)
    {
        Optional<JoinRequestEntity> waiting = waiting(deviceId).filter(join -> Arrays.equals(join.getPublicKey(), publicKey));
        Optional<AccountEntity> account = waiting.flatMap(this::signedInto);
        if (account.isEmpty() || isTaken(deviceId, waiting.get().getPublicKey())) {
            return Optional.empty();
        }
        JoinRequestEntity join = waiting.get();
        clear(account.get());
        providerAccounts.deleteByAccount(account.get().getId());
        account.get().restart(deviceId);
        accounts.save(account.get());
        open(join.getProviderAccount().orElseThrow(), account.get());
        comeIn(new MacEntity(deviceId, join.getPublicKey(), join.getName(), join.getKind(), account.get().getId(), clock.millis()));
        return Optional.of(account.get().getId());
    }

    /**
     * The account a request asks to join, once its person asked with a sign-in that opened it before: the email alone would hand it to whoever has
     * the address by now. Never a suspended one, or an admin's: whoever has an admin's email would be an admin here. A task host has no say
     * about its person's account.
     */
    private Optional<AccountEntity> signedInto(JoinRequestEntity join)
    {
        return join.getProviderAccount()
                .filter(ignored -> join.getKind() != Account.Device.Kind.HOST)
                .flatMap(accounts::findByProviderAccount)
                .filter(account -> account.getEmail().equals(join.getEmail()) && !account.isAdmin() && !account.isSuspended());
    }

    /**
     * Takes a device off its account and the server: one of the remover's own account's, or anyone's for an admin, never the
     * remover itself. False when there was none it may remove.
     */
    @Transactional
    public boolean remove(Admitted remover, UUID deviceId)
    {
        if (deviceId.equals(remover.id()) || !isCurrentMember(remover)) {
            return false;
        }
        if (accountOf(deviceId).filter(remover.accountId()::equals).isPresent()) {
            return remove(deviceId, Optional.of(remover.id()));
        }
        return remover.admin() && remove(deviceId);
    }

    /**
     * Takes a device off the server with every note naming it. A removed Mac hears so when it comes back, and a removed phone's
     * Macs hear it too, so they end their pairings with it. Its ID is free then, as somebody else may have taken it, whether they still have it here or
     * not. False when there was none.
     */
    @Transactional
    public boolean remove(UUID deviceId)
    {
        boolean isKept = knownDevices.deleteByDevice(deviceId.toString()) > 0;
        return remove(deviceId, Optional.empty()) || isKept;
    }

    private boolean remove(UUID deviceId, Optional<UUID> by)
    {
        long now = clock.millis();
        accountOf(deviceId).ifPresent(accountId -> {
            removals.save(new RemovalEntity(accountId, deviceId, now, by));
            List<RemovalEntity> kept = removals.findByAccountIdOrderByRemovedAt(accountId);
            removals.deleteAll(kept.subList(0, Math.max(0, kept.size() - MOST_REMOVED)));
        });
        macs.findById(deviceId.toString()).ifPresent(mac -> email(mac.getAccountId()).ifPresent(email -> joins.save(JoinRequestEntity.removed(mac, email, now))));
        entries.deleteById(deviceId.toString());
        return forget(deviceId);
    }

    /** A device leaves its account by itself, leaving nothing behind. */
    @Transactional
    public void leave(UUID deviceId)
    {
        joins.deleteById(deviceId.toString());
        entries.deleteById(deviceId.toString());
        forget(deviceId);
    }

    /** A device stops asking. By its key, as another one may have come in by the same ID meanwhile. */
    @Transactional
    public void stopAsking(UUID deviceId, byte[] publicKey)
    {
        joins.findById(deviceId.toString()).filter(asked -> Arrays.equals(asked.getPublicKey(), publicKey)).ifPresent(joins::delete);
    }

    /** Keeps a change of an account's book when it's the next one; false for any other. A book this server knows nothing of goes on from wherever a device has it. */
    @Transactional
    public boolean change(String accountId, Change change)
    {
        Optional<Long> last = changes.last(accountId, change.book().toString());
        if (last.isPresent() && change.number() != last.get() + 1) {
            return false;
        }
        changes.save(new BookChangeEntity(accountId, change, clock.millis()));
        // Of the book that was begun last, so that made-up ones take no room from the account's own.
        if (changes.countByAccountId(accountId) > MOST_CHANGES) {
            changes.newest(accountId, Limit.of(1)).forEach(book ->
                    changes.deleteAll(changes.findByAccountIdAndBookAndNumberGreaterThanOrderByNumber(accountId, book, 0, Limit.of(1))));
        }
        return true;
    }

    /** What an account's book has after that many changes: they count by their place, so none when the next one is no longer kept. */
    @Transactional(readOnly = true)
    public Changes changes(String accountId, UUID book, long after)
    {
        List<BookChangeEntity> next = changes.findByAccountIdAndBookAndNumberGreaterThanOrderByNumber(accountId, book.toString(), after, Limit.of(Changes.MOST));
        return new Changes(book, after, changes.last(accountId, book.toString()).orElse(0L),
                next.stream().filter(ignored -> next.getFirst().getNumber() == after + 1).map(BookChangeEntity::signed).collect(toImmutableList()));
    }

    /** What the server tells each device of an account. */
    @Transactional(readOnly = true)
    public Optional<Account> account(String accountId)
    {
        Optional<AccountEntity> account = accounts.findById(accountId);
        if (account.isEmpty()) {
            return Optional.empty();
        }
        long now = clock.millis();
        List<MemberEntity> notes = notes(account.get(), now);
        List<RemovalEntity> removed = removals.findByAccountIdOrderByRemovedAt(accountId);
        return Optional.of(new Account(
                UUID.fromString(accountId),
                account.get().getEmail(),
                account.get().getGitHub(),
                account.get().isAdmin(),
                UUID.fromString(account.get().getRootId()),
                joins.findByEmailAndStateAndExpiresAtGreaterThanOrderByAskedAt(account.get().getEmail(), Request.State.WAITING, now).stream()
                        .map(join -> new Account.Waiting(
                                UUID.fromString(join.getDeviceId()), join.getName(), join.getKind(), join.getPublicKey(), join.getAskedAt(), join.getExpiresAt(),
                                join.getAddress()))
                        .collect(toImmutableList()),
                devices(account.get(), notes),
                Stream.concat(
                                entries.findByAccountId(accountId).stream().map(AccountEntryEntity::signed),
                                notes.stream().map(MemberEntity::signed))
                        .collect(toImmutableList()),
                removed.stream().map(RemovalEntity::getDeviceId).map(UUID::fromString).collect(toImmutableList()),
                removed.stream().map(RemovalEntity::getRemovedAt).collect(toImmutableList()),
                removed.stream().map(RemovalEntity::getRemovedBy).collect(toImmutableList()),
                properties.peopleSignIn() ? OptionalInt.of(MOST_DEVICES) : OptionalInt.empty(),
                inviteCodes.findFirstByUsedByOrderByUsedAtDesc(account.get().getEmail()).filter(code -> !code.isMet()).flatMap(this::inviter),
                connectsGitHub(account.get()),
                properties.keptDays()));
    }

    /**
     * Those with an account here and their devices, and the invites, for the admins: of each the newest {@link People#MOST}, oldest first.
     * With them, how many people there are in all, and the invite codes where a new account takes one.
     */
    @Transactional(readOnly = true)
    public People people()
    {
        long now = clock.millis();
        return new People(
                accounts.findAllByOrderByJoinedAtDesc(Limit.of(People.MOST)).reversed().stream()
                        .map(account -> new People.Person(account.getEmail(), account.getGitHub(), account.isAdmin(), account.getJoinedAt(),
                                devices(account, notes(account, now))))
                        .collect(toImmutableList()),
                invites.findAllByOrderByMadeAtDesc(Limit.of(People.MOST)).reversed().stream()
                        .map(invite -> new People.Invite(invite.getEmail(), invite.getGitHub(), invite.getMadeAt(), invite.getExpiresAt(), invite.getUsedAt()))
                        .collect(toImmutableList()),
                toIntExact(accounts.count()),
                properties.signup() == Signup.CODE ? Optional.of(codes()) : Optional.empty());
    }

    private People.Codes codes()
    {
        Limit most = Limit.of(People.MOST);
        List<InviteCodeEntity> newest = Stream.concat(inviteCodes.findByUsedAtIsNullOrderByMadeAtDescCodeAsc(most).stream(),
                inviteCodes.findByUsedAtIsNotNullOrderByUsedAtDesc(most).stream()).collect(toImmutableList());
        Map<String, String> makers = accounts.findAllById(newest.stream().flatMap(code -> code.getMadeBy().stream()).collect(toImmutableSet())).stream()
                .collect(toImmutableMap(AccountEntity::getId, AccountEntity::getEmail));
        Set<String> met = newest.stream().filter(InviteCodeEntity::isMet).flatMap(code -> code.getUsedBy().stream()).collect(toImmutableSet());
        Map<String, GitHubUser> friends = accounts.findByEmailIn(met).stream()
                .filter(account -> account.getGitHub().isPresent())
                .collect(toImmutableMap(AccountEntity::getEmail, account -> account.getGitHub().orElseThrow()));
        return new People.Codes(inviteCodes.countByUsedAtIsNull(), inviteCodes.countByUsedAtIsNotNull(), newest.stream()
                .map(code -> new People.Code(code.getCode(), code.getMadeBy().map(makers::get), code.getCopiedAt(), code.getUsedBy(), code.getUsedAt(),
                        code.getUsedBy().map(friends::get)))
                .collect(toImmutableList()));
    }

    /**
     * An invite for this email, and for the GitHub user an admin names, made by an admin or the server's command line, replacing an
     * open one: its code, which only this answer holds. An invite can't replace an admin, a provider sign-in or a device,
     * or take someone else's GitHub name.
     */
    @Transactional
    public Optional<Invited> invite(Optional<String> madeBy, String email, Optional<GitHubUser> github)
    {
        String person = normalized(email);
        Optional<AccountEntity> account = accounts.findByEmail(person);
        if (account.filter(found -> hasDevices(found) || needsSignIn(found)).isPresent() || github.map(user -> taken(user, person)).orElse(false)) {
            return Optional.empty();
        }
        uninvite(person);
        long now = clock.millis();
        String code = code();
        invites.save(new InviteEntity(hash(code), person, github, madeBy, now, now + INVITE_LIFETIME));
        return Optional.of(new Invited(person, code, now + INVITE_LIFETIME));
    }

    /** An admin says who someone with an account is on GitHub; false when they have none, or someone else here has that GitHub user. */
    @Transactional
    public boolean setGitHub(String email, GitHubUser github)
    {
        String person = normalized(email);
        Optional<AccountEntity> account = accounts.findByEmail(person);
        if (account.isEmpty() || taken(github, person)) {
            return false;
        }
        account.get().github(github);
        return true;
    }

    /** Whether another person's account here, or an open invite for another email, has this GitHub user: one person each. */
    private boolean taken(GitHubUser github, String person)
    {
        long now = clock.millis();
        return accounts.findByGithubId(github.id()).filter(account -> !account.getEmail().equals(person)).isPresent() ||
                invites.findByGithubId(github.id()).stream().anyMatch(invite -> invite.open(now) && !invite.getEmail().equals(person));
    }

    /** Cancels the open invites for this email; false when there was none. */
    @Transactional
    public boolean uninvite(String email)
    {
        long now = clock.millis();
        List<InviteEntity> open = invites.findByEmail(normalized(email)).stream().filter(invite -> invite.open(now)).collect(toImmutableList());
        invites.deleteAll(open);
        return !open.isEmpty();
    }

    /** Makes someone with an account an admin or a member; the last admin stays one. */
    @Transactional
    public boolean setAdmin(String email, boolean admin)
    {
        Optional<AccountEntity> account = accounts.findByEmail(normalized(email));
        if (account.isEmpty() || (admin && account.get().isSuspended()) || (!admin && account.get().isAdmin() && accounts.countByAdminTrue() <= 1)) {
            return false;
        }
        account.get().admin(admin);
        if (!admin) {
            setupCodes.deleteByEmail(account.get().getEmail());
        }
        return true;
    }

    /** A person's own device, still enrolled as it was when the socket read the frame. Check in the same transaction as the change. */
    @Transactional(readOnly = true)
    public boolean isCurrentMember(Admitted sender)
    {
        return !sender.isHost() && admitted(sender.id()).filter(sender::equals).isPresent();
    }

    /** Only an admin names someone to remove. A Mac deleting its own account follows its account ID even if its email just changed. */
    @Transactional
    public Optional<Chats.Handled> removePerson(Admitted sender, Optional<String> target)
    {
        if (!isCurrentMember(sender) || (target.isPresent() ? !sender.admin() : sender.role() != Role.MAC)) {
            return Optional.empty();
        }
        return target.or(() -> email(sender.accountId())).flatMap(this::removePerson);
    }

    /**
     * Takes a person off the server with everything it keeps about them: their account, their devices with their keys, push tokens and
     * waiting messages, their requests and invites, and their chat. Their devices aren't let in any more, and nothing here says why.
     * The last admin stays. What the others' chats hear of it, or empty when there was nothing to take.
     */
    @Transactional
    public Optional<Chats.Handled> removePerson(String email)
    {
        String person = normalized(email);
        boolean invited = uninvite(person);
        Optional<AccountEntity> account = accounts.findByEmail(person);
        if (account.isEmpty()) {
            return invited ? Optional.of(Chats.Handled.nothing()) : Optional.empty();
        }
        if (account.get().isAdmin() && accounts.countByAdminTrue() <= 1) {
            return Optional.empty();
        }
        String accountId = account.get().getId();
        setupCodes.deleteByEmail(person);
        List<String> phones = phones(accountId);
        macs.findByAccountIdOrderByJoinedAt(accountId).forEach(mac -> forget(UUID.fromString(mac.getId())));
        phones.forEach(this::forgetPhone);
        removals.deleteByAccount(accountId);
        changes.deleteByAccount(accountId);
        knownDevices.deleteByAccount(accountId);
        entries.deleteByAccount(accountId);
        providerAccounts.deleteByAccount(accountId);
        joins.deleteByEmail(person);
        invites.deleteByEmail(person);
        invites.forgetMaker(person);
        inviteCodes.deleteByUsedBy(person);
        inviteCodes.forgetMaker(accountId);
        Chats.Handled heard = chats.forget(accountId);
        accounts.delete(account.get());
        return Optional.of(heard);
    }

    /** Lets none of a person's devices in, and turns their sign-ins away, until {@link #unsuspend}; false when there's no such person, or they're an admin. */
    @Transactional
    public boolean suspend(String email)
    {
        Optional<AccountEntity> account = accounts.findByEmail(normalized(email)).filter(found -> !found.isAdmin());
        account.filter(found -> !found.isSuspended()).ifPresent(found -> found.suspend(clock.millis()));
        return account.isPresent();
    }

    /** Lets a suspended person's devices in again; false when there's no such person. */
    @Transactional
    public boolean unsuspend(String email)
    {
        Optional<AccountEntity> account = accounts.findByEmail(normalized(email));
        account.ifPresent(AccountEntity::unsuspend);
        return account.isPresent();
    }

    /**
     * Forgets requests and removed computers after a week, invites after a month, phones whose Macs noted them no more, whose the ID of a device was
     * that hasn't been here for three months, push tokens no phone renewed, activities past their time, and the keys and tokens of devices that left.
     */
    @Transactional
    public void tidy()
    {
        long now = clock.millis();
        joins.deleteExpiredBefore(now - ANSWERS_KEPT);
        invites.deleteExpiredBefore(now - INVITES_KEPT);
        members.ended(now, Limit.of(MOST_TIDIED)).forEach(this::forgetPhone);
        knownDevices.deleteSeenBefore(now - KNOWN_KEPT);
        pushTokens.deleteExpired(now);
        activityTokens.deleteExpired(now);
        sealingKeys.deleteLeft();
        pushTokens.deleteLeft();
        activityTokens.deleteLeft();
    }

    /**
     * Where admins invite the people, ends the requests whose devices weren't {@code here} for an hour, and says which accounts they were for. Anyone may
     * ask there, also for somebody who isn't on this server, and then nobody sees it to turn it down. Whether it was for nobody mustn't show, so they all
     * end so. A device that comes back later asks anew by itself. Where people sign in it couldn't, and there strangers don't ask.
     */
    @Transactional
    public Set<String> endLeftRequests(Set<UUID> here)
    {
        if (properties.peopleSignIn()) {
            return ImmutableSet.of();
        }
        long now = clock.millis();
        ImmutableSet.Builder<String> concerned = ImmutableSet.builder();
        for (JoinRequestEntity join : joins.findByStateAndExpiresAtGreaterThan(Request.State.WAITING, now)) {
            if (here.contains(UUID.fromString(join.getDeviceId()))) {
                join.seen(now);
            }
            else if (now - join.getSeenAt() > ASKING_KEPT) {
                accounts.findByEmail(join.getEmail()).map(AccountEntity::getId).ifPresent(concerned::add);
                joins.delete(join);
            }
        }
        return concerned.build();
    }

    /** Every computer that's in an account, and every phone one of them noted. */
    @Transactional(readOnly = true)
    public Set<UUID> ids()
    {
        return Stream.concat(macs.ids().stream(), members.phoneIds().stream()).map(UUID::fromString).collect(toImmutableSet());
    }

    /** Makes what was deleted unreadable on the disk too: until the log beside the database is emptied, it still holds it. */
    public void emptyLog()
    {
        accounts.emptyLog();
    }

    /** A Mac or host first, else a phone with a current note from a Mac; with its account, unless that's suspended. */
    @Transactional(readOnly = true)
    public Optional<Admitted> admitted(UUID deviceId)
    {
        return find(deviceId, false);
    }

    /** A device that isn't let in only because its account is suspended. */
    @Transactional(readOnly = true)
    public Optional<Admitted> suspended(UUID deviceId)
    {
        return find(deviceId, true);
    }

    private Optional<Admitted> find(UUID deviceId, boolean suspended)
    {
        Optional<MacEntity> mac = macs.findById(deviceId.toString());
        if (mac.isPresent()) {
            return accounts.findById(mac.get().getAccountId()).filter(account -> account.isSuspended() == suspended)
                    .map(account -> {
                        boolean isHost = mac.get().getKind() == Account.Device.Kind.HOST;
                        return new Admitted(deviceId, Role.MAC, pairingKey(mac.get().getPublicKey()), account.getId(),
                                account.isAdmin() && !isHost, isHost, mac.get().getEnrollment());
                    });
        }
        return latestNote(deviceId).flatMap(note -> macs.findById(note.getMacId())
                .flatMap(noting -> accounts.findById(noting.getAccountId())).filter(account -> account.isSuspended() == suspended)
                .map(account -> new Admitted(deviceId, Role.PHONE, pairingKey(note.getPhonePublicKey()), account.getId(), account.isAdmin(), false, note.getEnrollment())));
    }

    /**
     * Whether a device here has this ID already. Nobody else gets in by it, or takes the device into an account of theirs: IDs are no
     * secret, as whoever had a device of someone's once knows their others'.
     */
    private boolean isKnown(UUID deviceId)
    {
        return accountOf(deviceId).isPresent();
    }

    /**
     * Whether a computer with this key can't come by this ID: one is here by it, or a device with another key is or was. Somebody may have noted this
     * very one as a phone of theirs, which is over once it comes itself.
     */
    private boolean isTaken(UUID deviceId, byte[] publicKey)
    {
        ECPublicKey key = pairingKey(publicKey);
        return macs.existsById(deviceId.toString()) || latestNote(deviceId).filter(note -> !pairingKey(note.getPhonePublicKey()).equals(key)).isPresent() ||
                knownDevices.findByDeviceId(deviceId.toString()).stream().anyMatch(known -> !known.getId().equals(KnownDeviceEntity.id(deviceId, key)));
    }

    /** From now on this ID is this key's, and it's of this account; unless that has had too many. */
    private void remember(UUID deviceId, ECPublicKey key, String accountId, String macId)
    {
        boolean isOwn = knownDevices.findById(KnownDeviceEntity.id(deviceId, key)).filter(known -> known.getAccountId().equals(accountId)).isPresent();
        if (isOwn || knownDevices.countByAccountId(accountId) < MOST_KNOWN && knownDevices.countByMacId(macId) < MOST_KNOWN_BY_ONE) {
            knownDevices.save(new KnownDeviceEntity(deviceId, key, accountId, macId, clock.millis()));
        }
    }

    /** Whether the Mac by whose note a phone is known is still in that account. */
    private boolean isHeld(KnownDeviceEntity phone)
    {
        return macs.findById(phone.getMacId()).filter(mac -> mac.getAccountId().equals(phone.getAccountId())).isPresent();
    }

    /** The account a Mac, host or phone belongs to. */
    private Optional<String> accountOf(UUID deviceId)
    {
        Optional<MacEntity> mac = macs.findById(deviceId.toString());
        if (mac.isPresent()) {
            return Optional.of(mac.get().getAccountId());
        }
        return latestNote(deviceId).flatMap(note -> macs.findById(note.getMacId())).map(MacEntity::getAccountId);
    }

    /** What a Mac, host or phone calls itself. */
    private Optional<String> name(UUID deviceId)
    {
        return macs.findById(deviceId.toString()).map(MacEntity::getName).or(() -> latestNote(deviceId).map(MemberEntity::getPhoneName));
    }

    /** The devices one may pass notes and envelopes to: the rest of its account's. */
    @Transactional(readOnly = true)
    public Set<UUID> peers(UUID deviceId)
    {
        Optional<AccountEntity> account = accountOf(deviceId).flatMap(accounts::findById);
        if (account.isEmpty()) {
            return ImmutableSet.of();
        }
        return devices(account.get(), notes(account.get(), clock.millis())).stream()
                .map(Account.Device::deviceId)
                .filter(id -> !id.equals(deviceId))
                .collect(toImmutableSet());
    }

    /**
     * A Mac's note for a phone, unless that ID is or was a computer's, one that asks to come in too, or came by another key, the phone is in an account
     * that isn't less its own than this one, it was removed from the Mac's account and not paired again since, or it's new to an account with all the
     * devices it may have, or to a Mac that noted all it may. A phone's {@code wish} counts for more: it goes along with that Mac alone, and its own account
     * doesn't take it back from there. Which is its own it says itself, once it goes by it. The accounts it changed, none when it's refused.
     */
    @Transactional
    public Set<String> saveMember(ServerMember note, SignedPayload signed, boolean pairedAgain, Optional<Wish> wish)
    {
        Optional<AccountEntity> account = macs.findById(note.macId().toString()).flatMap(mac -> accounts.findById(mac.getAccountId()));
        if (account.isEmpty()) {
            return ImmutableSet.of();
        }
        String accountId = account.get().getId();
        String phoneId = note.phoneId().toString();
        Optional<String> in = accountOf(note.phoneId());
        Optional<String> other = in.filter(id -> !id.equals(accountId));
        ECPublicKey key = pairingKey(note.phonePublicKey());
        String id = KnownDeviceEntity.id(note.phoneId(), key);
        List<KnownDeviceEntity> known = knownDevices.findByDeviceId(phoneId);
        Optional<KnownDeviceEntity> own = known.stream().filter(phone -> phone.getId().equals(id) && phone.getAccountId().equals(accountId)).findAny();
        // Of two keys in one account the first one holds, as whoever has one of its Macs could name another; until that Mac is out.
        boolean isAnothers = known.stream()
                .anyMatch(phone -> !phone.isPhone() || !phone.getId().equals(id) && (!phone.getAccountId().equals(accountId) || isHeld(phone)));
        boolean isWished = wish.filter(one -> one.macId().equals(note.macId()) && one.accountId().equals(accountId)).isPresent();
        boolean isWhereWished = wish.isPresent() && wish.map(Wish::accountId).equals(other);
        boolean mayTake = isWished || own.isPresent() && !isWhereWished;
        if (macs.existsById(phoneId) || joins.existsById(phoneId) || isAnothers || other.isPresent() && !mayTake) {
            return ImmutableSet.of();
        }
        String removal = RemovalEntity.id(accountId, phoneId);
        if (!pairedAgain && removals.existsById(removal) || (in.isEmpty() || other.isPresent()) && isFull(account.get(), clock.millis()) ||
                members.countByMacId(note.macId().toString()) >= MOST_NOTED && !members.existsById(MemberEntity.id(note.macId(), note.phoneId()))) {
            return ImmutableSet.of();
        }
        if (in.isEmpty() || other.isPresent()) {
            // With whatever is left of one that somebody else had noted by this ID.
            forget(note.phoneId());
        }
        removals.deleteById(removal);
        String enrollment = latestNote(note.phoneId()).map(MemberEntity::getEnrollment).orElseGet(() -> UUID.randomUUID().toString());
        members.save(new MemberEntity(note, signed, enrollment));
        if (own.isPresent() || known.stream().noneMatch(phone -> phone.getId().equals(id))) {
            remember(note.phoneId(), key, accountId, own.filter(this::isHeld).map(KnownDeviceEntity::getMacId).orElse(note.macId().toString()));
        }
        return Stream.concat(Stream.of(accountId), other.stream()).collect(toImmutableSet());
    }

    /** A device came in. A phone may say which account is its own: when it's this one, only its Macs may take the phone back from another's from then on. */
    @Transactional
    public void seen(Admitted device, Optional<UUID> own)
    {
        Optional<KnownDeviceEntity> known = knownDevices.findById(KnownDeviceEntity.id(device.id(), device.key()));
        if (known.filter(found -> found.getAccountId().equals(device.accountId())).isPresent()) {
            known.get().seen(clock.millis());
        }
        else if (device.role() == Role.MAC || own.filter(accountId -> accountId.toString().equals(device.accountId())).isPresent()) {
            remember(device.id(), device.key(), device.accountId(), device.role() == Role.MAC ? device.id().toString() : latestNote(device.id()).orElseThrow().getMacId());
        }
    }

    /** The phones that came by this ID, each by its key and with the account that's its own. */
    @Transactional(readOnly = true)
    public Map<ECPublicKey, String> phones(UUID phoneId)
    {
        return knownDevices.findByDeviceId(phoneId.toString()).stream()
                .filter(KnownDeviceEntity::isPhone)
                .collect(toImmutableMap(phone -> pairingKey(phone.getPublicKey()), KnownDeviceEntity::getAccountId));
    }

    /**
     * What a phone still hears of its own account's book while it isn't in: all until somebody was taken off last, such as its only Mac. Not who came in
     * since, and once it was taken off itself, nothing after that. Nothing, though there was something, when the next change is no longer kept.
     */
    @Transactional(readOnly = true)
    public Changes changesOutside(UUID phoneId, String accountId, UUID book, long after)
    {
        long last = changes.lastGoing(accountId, book.toString(), takenOffAt(accountId, phoneId)).orElse(0L);
        List<SignedPayload> next = changes(accountId, book, after).changes();
        List<SignedPayload> heard = next.subList(0, Math.clamp(last - after, 0, next.size()));
        return new Changes(book, after, next.isEmpty() ? Math.max(after, last) : after + heard.size(), heard);
    }

    /** Whether somebody went by this change of a book. */
    @Transactional(readOnly = true)
    public boolean isGoing(String accountId, UUID book, long number)
    {
        return changes.lastGoing(accountId, book.toString(), Long.MAX_VALUE).filter(last -> last == number).isPresent();
    }

    /**
     * Until when a phone that was taken off hears of the account. A thief's Mac could put it out to keep the news from it, so once whoever did that was
     * taken off too, it's until then. The book has a removal first, or within moments when another change came in between.
     */
    private long takenOffAt(String accountId, UUID phoneId)
    {
        Optional<RemovalEntity> last = removals.findById(RemovalEntity.id(accountId, phoneId.toString()));
        if (last.isEmpty()) {
            return Long.MAX_VALUE;
        }
        for (Optional<RemovalEntity> next = last; next.isPresent(); ) {
            RemovalEntity found = next.get();
            last = next;
            next = found.getRemovedBy().flatMap(by -> removals.findById(RemovalEntity.id(accountId, by.toString()))).filter(by -> by.getRemovedAt() > found.getRemovedAt());
        }
        return last.get().getRemovedAt() + BOOK_FOLLOWS;
    }

    @Transactional
    public void revoke(UUID macId, UUID phoneId)
    {
        members.deleteById(MemberEntity.id(macId, phoneId));
    }

    @Transactional
    public void saveSealingKey(SealingKey note, SignedPayload signed)
    {
        sealingKeys.save(new SealingKeyEntity(note.deviceId(), signed.payload(), signed.signature(), note.expiresAt()));
    }

    /** A phone's newest push token, kept {@link #PUSH_TOKEN_KEPT} from now, and whether chat is on on the phone. */
    @Transactional
    public void savePushToken(UUID phoneId, PushToken token, boolean chat)
    {
        pushTokens.save(new PushTokenEntity(phoneId, token, clock.millis() + PUSH_TOKEN_KEPT, chat));
    }

    /** Apple said this token is gone or wrong: it's dropped, unless the phone has sent another since. */
    @Transactional
    public void dropPushToken(UUID phoneId, PushToken token)
    {
        pushTokens.findById(phoneId.toString())
                .filter(kept -> Arrays.equals(kept.getToken(), token.token()))
                .ifPresent(pushTokens::delete);
    }

    /** How Apple reaches this phone's app, while its token lasts. */
    @Transactional(readOnly = true)
    public Optional<PushToken> pushToken(UUID phoneId)
    {
        long now = clock.millis();
        return pushTokens.findById(phoneId.toString()).filter(token -> token.getExpiresAt() > now).map(PushTokenEntity::pushToken);
    }

    /** The same, for a chat message to someone who isn't suspended: each phone of theirs that had chat on when it last connected. */
    @Transactional(readOnly = true)
    public Map<UUID, PushToken> chatPushTokens(String accountId)
    {
        if (accounts.findById(accountId).filter(account -> !account.isSuspended()).isEmpty()) {
            return ImmutableMap.of();
        }
        return pushTokens.forChat(accountId, clock.millis()).stream().collect(toImmutableMap(token -> UUID.fromString(token.getPhoneId()), PushTokenEntity::pushToken));
    }

    /**
     * One Live Activity's newest token, kept {@link #ACTIVITY_TOKEN_KEPT} from its first. Another phone's activity ID changes nothing,
     * and a phone past {@link #MOST_ACTIVITIES} gets no more.
     */
    @Transactional
    public void saveActivityToken(UUID phoneId, ActivityToken token)
    {
        long now = clock.millis();
        Optional<ActivityTokenEntity> kept = activityTokens.findById(token.activityId().toString()).filter(activity -> activity.getExpiresAt() > now);
        if (kept.isPresent() ? !kept.get().getPhoneId().equals(phoneId.toString())
                : activityTokens.countByPhoneIdAndExpiresAtGreaterThan(phoneId.toString(), now) >= MOST_ACTIVITIES) {
            return;
        }
        activityTokens.save(new ActivityTokenEntity(phoneId, token, kept.map(ActivityTokenEntity::getExpiresAt).orElse(now + ACTIVITY_TOKEN_KEPT)));
    }

    /** The phone's Live Activity ended, so its token goes. */
    @Transactional
    public void endActivity(UUID phoneId, UUID activityId)
    {
        activityTokens.findById(activityId.toString())
                .filter(activity -> activity.getPhoneId().equals(phoneId.toString()))
                .ifPresent(activityTokens::delete);
    }

    /** Apple said this activity's token is gone or wrong: it's dropped, unless the phone has sent another since. */
    @Transactional
    public void dropActivityToken(UUID activityId, PushToken token)
    {
        activityTokens.findById(activityId.toString())
                .filter(kept -> Arrays.equals(kept.getToken(), token.token()))
                .ifPresent(activityTokens::delete);
    }

    /** The phone a Live Activity is on and how Apple reaches it, until it ends or its time runs out. */
    @Transactional(readOnly = true)
    public Optional<ActivityPush> activityToken(UUID activityId)
    {
        long now = clock.millis();
        return activityTokens.findById(activityId.toString())
                .filter(activity -> activity.getExpiresAt() > now)
                .map(activity -> new ActivityPush(UUID.fromString(activity.getPhoneId()), activity.pushToken()));
    }

    public record ActivityPush(UUID phoneId, PushToken token)
    {
        public ActivityPush
        {
            requireNonNull(phoneId, "phoneId is null");
            requireNonNull(token, "token is null");
        }
    }

    /** The current sealing-key notes of these devices, as they were signed. */
    @Transactional(readOnly = true)
    public List<SignedPayload> sealingKeys(Set<UUID> deviceIds)
    {
        return sealingKeys.findByDeviceIdInAndExpiresAtGreaterThan(deviceIds.stream().map(UUID::toString).collect(toImmutableList()), clock.millis()).stream()
                .map(note -> new SignedPayload(note.getPayload(), note.getSignature()))
                .collect(toImmutableList());
    }

    /** Changes when a command, run beside this server, has changed what's kept; what this server changes itself leaves it. */
    @Transactional(readOnly = true)
    public long version()
    {
        return accounts.dataVersion();
    }

    /** One line per person, then one per device of theirs, with the IDs the command line removes by. */
    @Transactional(readOnly = true)
    public List<String> describe()
    {
        long now = clock.millis();
        ImmutableList.Builder<String> lines = ImmutableList.builder();
        for (AccountEntity person : accounts.findAll(Sort.by("joinedAt"))) {
            lines.add(person.getEmail() + person.getGitHub().map(user -> "  github " + user.login()).orElse("") + (person.isAdmin() ? "  admin" : "")
                    + (person.isSuspended() ? "  suspended" : "") + "  joined " + Instant.ofEpochMilli(person.getJoinedAt()));
            for (Account.Device device : devices(person, notes(person, now))) {
                lines.add("  " + "%-6s".formatted(device.kind().name().toLowerCase(Locale.ROOT)) + device.deviceId() + "  " + device.name());
            }
        }
        return lines.build();
    }

    /** The account's Macs and hosts, then the phones their notes let in, each once. */
    private List<Account.Device> devices(AccountEntity account, List<MemberEntity> notes)
    {
        Map<UUID, Account.Device> devices = new LinkedHashMap<>();
        for (MacEntity mac : macs.findByAccountIdOrderByJoinedAt(account.getId())) {
            devices.put(UUID.fromString(mac.getId()), new Account.Device(UUID.fromString(mac.getId()), mac.getName(), mac.getKind(), mac.getJoinedAt()));
        }
        for (MemberEntity note : notes) {
            UUID phoneId = UUID.fromString(note.getPhoneId());
            devices.putIfAbsent(phoneId, new Account.Device(phoneId, note.getPhoneName(), Account.Device.Kind.PHONE, note.getIssuedAt()));
        }
        return ImmutableList.copyOf(devices.values());
    }

    /** Whether an account has all the devices it may, where people sign in. */
    private boolean isFull(AccountEntity account, long now)
    {
        return properties.peopleSignIn() && devices(account, notes(account, now)).size() >= MOST_DEVICES;
    }

    private List<MemberEntity> notes(AccountEntity account, long now)
    {
        List<String> ids = macs.findByAccountIdOrderByJoinedAt(account.getId()).stream().map(MacEntity::getId).collect(toImmutableList());
        return ids.isEmpty() ? ImmutableList.of() : members.findByMacIdInAndExpiresAtGreaterThan(ids, now);
    }

    private Optional<MemberEntity> latestNote(UUID phoneId)
    {
        return members.findByPhoneIdAndExpiresAtGreaterThan(phoneId.toString(), clock.millis()).stream()
                .max(Comparator.comparingLong(MemberEntity::getExpiresAt));
    }

    /** The email of an account. */
    @Transactional(readOnly = true)
    public Optional<String> email(String accountId)
    {
        return accounts.findById(accountId).map(AccountEntity::getEmail);
    }

    /** Every phone a Mac of this account noted, its note run out or not: what the server keeps for it may outlast the note. */
    private List<String> phones(String accountId)
    {
        List<String> computers = macs.findByAccountIdOrderByJoinedAt(accountId).stream().map(MacEntity::getId).collect(toImmutableList());
        return computers.isEmpty() ? ImmutableList.of() : members.phonesOf(computers);
    }

    /**
     * Takes every device off an account, each Mac hearing it was removed, and with them the account's entries. A phone may come back with
     * another Mac's note.
     */
    private void clear(AccountEntity account)
    {
        // Requests to join the old set of devices cannot restart the account again after recovery.
        joins.deleteByEmailAndState(account.getEmail(), Request.State.WAITING);
        List<String> phones = phones(account.getId());
        for (MacEntity mac : macs.findByAccountIdOrderByJoinedAt(account.getId())) {
            remove(UUID.fromString(mac.getId()), Optional.empty());
        }
        phones.forEach(this::forgetPhone);
        // A phone that was away hears from its account's old book who was taken off there or left, and by that which of its Macs it goes along with.
        changes.times(account.getId(), PageRequest.of(KEPT_CHANGES, 1)).forEach(time -> changes.deleteUntil(account.getId(), time));
        entries.deleteByAccount(account.getId());
    }

    private boolean hasDevices(AccountEntity account)
    {
        return !macs.findByAccountIdOrderByJoinedAt(account.getId()).isEmpty();
    }

    /**
     * Forgets a phone, once the notes that let it in are gone. The Mac that noted it need not have known more of it than its ID, so one that's
     * a computer here by now, or somebody else's phone, stays.
     */
    private void forgetPhone(String phoneId)
    {
        UUID phone = UUID.fromString(phoneId);
        if (!isKnown(phone)) {
            forget(phone);
        }
    }

    private boolean forget(UUID deviceId)
    {
        boolean mac = macs.existsById(deviceId.toString());
        if (mac) {
            macs.deleteById(deviceId.toString());
        }
        int notes = members.deleteNaming(deviceId.toString());
        boolean sealing = sealingKeys.existsById(deviceId.toString());
        if (sealing) {
            sealingKeys.deleteById(deviceId.toString());
        }
        pushTokens.deleteById(deviceId.toString());
        activityTokens.deleteByPhone(deviceId.toString());
        envelopes.deleteNaming(deviceId.toString());
        return mac || notes > 0 || sealing;
    }

    private Optional<JoinRequestEntity> waiting(UUID deviceId)
    {
        long now = clock.millis();
        return joins.findById(deviceId.toString()).filter(join -> join.getState() == Request.State.WAITING && join.getExpiresAt() > now);
    }

    private Request request(JoinRequestEntity join, long now)
    {
        return switch (join.getState()) {
            case WAITING -> join.getExpiresAt() <= now ? Request.answered(Request.State.EXPIRED) : Request.waiting(join.getExpiresAt(),
                    signedInto(join).map(account -> devices(account, notes(account, now)).stream().map(Account.Device::name).collect(toImmutableList())));
            case DECLINED -> Request.declined(join.getDeclinedBy());
            case EXPIRED, REMOVED -> Request.answered(join.getState());
        };
    }

    /** A setup line's, an invite's or a sign-in's code, or an invite code: 16 letters and digits that can't be mixed up, in groups of four. */
    private String code()
    {
        StringBuilder code = new StringBuilder();
        for (int index = 0; index < 16; index++) {
            if (index > 0 && index % 4 == 0) {
                code.append('-');
            }
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }

    private Optional<SignIn> signIn(String hash, long now)
    {
        return Optional.ofNullable(signIns.getIfPresent(hash)).filter(signIn -> signIn.expiresAt() > now).filter(signIn -> {
            Optional<AccountEntity> account = findAccount(signIn.person());
            return signIn.account().map(known -> account.filter(known::matches).filter(found -> !found.isSuspended()).isPresent()).orElse(account.isEmpty());
        });
    }

    /** How a device names its key when it opens the sign-in page: the SHA-256 of the key as it joins with it, in base64url. */
    public static String keyHash(byte[] publicKey)
    {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(publicKey));
        }
        catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String hash(String code)
    {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        }
        catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
