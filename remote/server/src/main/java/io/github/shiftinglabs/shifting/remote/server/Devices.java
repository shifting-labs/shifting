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
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.remote.protocol.AccountEntry;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.protocol.SealingKey;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Invitation;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Invited;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.People;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import io.github.shiftinglabs.shifting.remote.protocol.ServerMember;
import io.github.shiftinglabs.shifting.remote.protocol.SignedPayload;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntryEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.ActivityTokenEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.InviteEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.JoinRequestEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MacEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MemberEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.PushTokenEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.SealingKeyEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.SetupCodeEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountEntryRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.ActivityTokenRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.InviteRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.JoinRequestRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MacRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MemberRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.PushTokenRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.SealingKeyRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.SetupCodeRepository;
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
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity.normalized;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static java.util.Objects.requireNonNull;

/**
 * Who may use this server. Each person has an account: the first admin's comes from the setup line, anyone else's from an
 * admin's invite or, with open sign-up, from signing in on the server's page, each with the device that joins with it as its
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
    static final int MOST_WAITING = 20;
    static final int MOST_WAITING_FOR_ONE = 5;
    static final int ASKS_PER_ADDRESS_HOUR = 5;
    /** A phone's push token lasts this long after it last sent it, so a phone that's gone stops getting pushes. */
    static final long PUSH_TOKEN_KEPT = 7 * 24 * 3_600_000L;
    /** A Live Activity's token lasts at most this long from its first, as long as iOS keeps an activity. */
    static final long ACTIVITY_TOKEN_KEPT = 12 * 3_600_000L;
    /** A phone's activities with a token kept at once; iOS runs far fewer. */
    static final int MOST_ACTIVITIES = 16;
    /** How long a sign-in's code works: long enough to come back from the browser. */
    static final long SIGN_IN_LIFETIME = 5 * 60_000L;
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    /** Sign-ins whose code is still unused, by the code's hash. ponytail: in memory, so a restart means signing in again. */
    private final Cache<String, SignIn> signIns = CacheBuilder.newBuilder().expireAfterWrite(Duration.ofMillis(2 * SIGN_IN_LIFETIME)).maximumSize(10_000).build();

    private final AccountRepository accounts;
    private final MacRepository macs;
    private final SetupCodeRepository setupCodes;
    private final InviteRepository invites;
    private final AccountEntryRepository entries;
    private final JoinRequestRepository joins;
    private final MemberRepository members;
    private final SealingKeyRepository sealingKeys;
    private final PushTokenRepository pushTokens;
    private final ActivityTokenRepository activityTokens;
    private final Chats chats;
    private final RemoteServerProperties properties;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public Devices(AccountRepository accounts, MacRepository macs, SetupCodeRepository setupCodes, InviteRepository invites, AccountEntryRepository entries,
            JoinRequestRepository joins, MemberRepository members, SealingKeyRepository sealingKeys, PushTokenRepository pushTokens,
            ActivityTokenRepository activityTokens, Chats chats, RemoteServerProperties properties, Clock clock)
    {
        this.accounts = requireNonNull(accounts, "accounts is null");
        this.macs = requireNonNull(macs, "macs is null");
        this.setupCodes = requireNonNull(setupCodes, "setupCodes is null");
        this.invites = requireNonNull(invites, "invites is null");
        this.entries = requireNonNull(entries, "entries is null");
        this.joins = requireNonNull(joins, "joins is null");
        this.members = requireNonNull(members, "members is null");
        this.sealingKeys = requireNonNull(sealingKeys, "sealingKeys is null");
        this.pushTokens = requireNonNull(pushTokens, "pushTokens is null");
        this.activityTokens = requireNonNull(activityTokens, "activityTokens is null");
        this.chats = requireNonNull(chats, "chats is null");
        this.properties = requireNonNull(properties, "properties is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public enum Role
    {
        MAC, PHONE
    }

    /** A device the server lets in now, the pairing key its hellos and notes must be signed with, its account, and whether that's an admin's. */
    public record Admitted(UUID id, Role role, ECPublicKey key, String accountId, boolean admin)
    {
        public Admitted
        {
            requireNonNull(id, "id is null");
            requireNonNull(role, "role is null");
            requireNonNull(key, "key is null");
            requireNonNull(accountId, "accountId is null");
        }
    }

    /** Who signed in, for the device whose key has this hash, until when. */
    private record SignIn(String email, String keyHash, long expiresAt) {}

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
        setupCodes.save(new SetupCodeEntity(hash(code), email));
        return code;
    }

    @Transactional(readOnly = true)
    public boolean hasAdmin()
    {
        return accounts.existsByAdminTrue();
    }

    /**
     * A code for someone who just signed in on this server's page, for the device whose key hash opened it: it works once, within
     * {@link #SIGN_IN_LIFETIME}, and only with that key, so another app that catches it can't use it. With it the device makes the
     * person's account, or asks to join it once it has devices. Empty when sign-up is full and they have no account.
     */
    @Transactional(readOnly = true)
    public Optional<String> signIn(String email, String keyHash)
    {
        String person = normalized(email);
        if (accounts.findByEmail(person).isEmpty() && accounts.count() >= properties.maxAccounts()) {
            return Optional.empty();
        }
        String code = code();
        signIns.put(hash(code), new SignIn(person, keyHash, clock.millis() + SIGN_IN_LIFETIME));
        return Optional.of(code);
    }

    /** What a setup line's, an open invite's or a sign-in's code is for, without using it up. */
    @Transactional(readOnly = true)
    public Optional<Invitation> invitation(String code)
    {
        String hash = hash(code);
        Optional<SetupCodeEntity> setup = setupCodes.findById(hash);
        if (setup.isPresent()) {
            return Optional.of(new Invitation(setup.get().getEmail(), true, Optional.empty(), OptionalLong.empty(), Optional.empty(), false));
        }
        long now = clock.millis();
        Optional<SignIn> signIn = signIn(hash, now);
        if (signIn.isPresent()) {
            boolean nextDevice = accounts.findByEmail(signIn.get().email()).filter(account -> !macs.findByAccountIdOrderByJoinedAt(account.getId()).isEmpty()).isPresent();
            return Optional.of(new Invitation(signIn.get().email(), false, Optional.empty(), OptionalLong.of(signIn.get().expiresAt()), Optional.empty(), nextDevice));
        }
        return invites.findById(hash)
                .filter(invite -> invite.open(now))
                .map(invite -> new Invitation(invite.getEmail(), false, invite.getMadeBy(), OptionalLong.of(invite.getExpiresAt()), invite.getGitHub(), false));
    }

    /**
     * Lets a device in with a code, which it uses up, as its account's first device, a Mac or a client. The setup line's makes the
     * admin's account, or starts it again; an invite's makes the invited person's, as the GitHub user it names, and a sign-in's the
     * person's who signed in, only for the key it was made for; either starts it again once it has no devices left. A device already
     * in gets in again with its own key. Empty otherwise.
     */
    @Transactional
    public Optional<Admitted> join(UUID deviceId, byte[] publicKey, String code, String name, Account.Device.Kind kind)
    {
        Optional<MacEntity> known = macs.findById(deviceId.toString());
        if (known.isPresent()) {
            return Arrays.equals(known.get().getPublicKey(), publicKey) ? admitted(deviceId) : Optional.empty();
        }
        long now = clock.millis();
        String hash = hash(code);
        Optional<SetupCodeEntity> setup = setupCodes.findById(hash);
        Optional<InviteEntity> invite = setup.isPresent() ? Optional.empty() : invites.findById(hash).filter(found -> found.open(now));
        Optional<SignIn> signIn = setup.isPresent() || invite.isPresent() ? Optional.empty()
                : signIn(hash, now).filter(found -> found.keyHash().equals(keyHash(publicKey)));
        if (setup.isEmpty() && invite.isEmpty() && signIn.isEmpty()) {
            return Optional.empty();
        }
        String email = setup.map(SetupCodeEntity::getEmail).or(() -> invite.map(InviteEntity::getEmail)).orElseGet(() -> signIn.orElseThrow().email());
        Optional<AccountEntity> account = accounts.findByEmail(email);
        if (setup.isEmpty() && account.isPresent() && !macs.findByAccountIdOrderByJoinedAt(account.get().getId()).isEmpty()) {
            return Optional.empty();
        }
        // Sign-up may have filled up since the code was made.
        if (signIn.isPresent() && account.isEmpty() && accounts.count() >= properties.maxAccounts()) {
            return Optional.empty();
        }
        pairingKey(publicKey);
        signIn.ifPresent(used -> signIns.invalidate(hash));
        AccountEntity joined = account.orElseGet(() -> new AccountEntity(UUID.randomUUID(), email, false, deviceId, now));
        if (account.isPresent()) {
            clear(joined);
            joined.restart(deviceId);
        }
        if (setup.isPresent()) {
            joined.admin(true);
            setupCodes.deleteAllInBatch();
        }
        invite.ifPresent(used -> used.use(now));
        invite.flatMap(InviteEntity::getGitHub).ifPresent(joined::github);
        accounts.save(joined);
        joins.deleteById(deviceId.toString());
        macs.save(new MacEntity(deviceId, publicKey, name, kind, joined.getId(), now));
        return admitted(deviceId);
    }

    /**
     * A person's next device asking to join the account with this email: its waiting request, the one it has or a new one, or how
     * its last one was answered unless it asks again. It waits whether or not that account exists, so asking reveals nothing. Empty
     * when it asks with another key than its request's, or too often: 20 waiting at most, 5 for one account, 5 an hour from one address.
     */
    @Transactional
    public Optional<Request> ask(UUID deviceId, byte[] publicKey, String email, String name, Account.Device.Kind kind, boolean again, Optional<String> address)
    {
        long now = clock.millis();
        Optional<JoinRequestEntity> last = joins.findById(deviceId.toString());
        if (last.isPresent()) {
            if (!Arrays.equals(last.get().getPublicKey(), publicKey)) {
                return Optional.empty();
            }
            Request request = request(last.get(), now);
            if (request.state() == Request.State.WAITING || !again) {
                return Optional.of(request);
            }
        }
        if (joins.countByStateAndExpiresAtGreaterThan(Request.State.WAITING, now) >= MOST_WAITING ||
                joins.countByEmailAndStateAndExpiresAtGreaterThan(normalized(email), Request.State.WAITING, now) >= MOST_WAITING_FOR_ONE ||
                address.map(value -> joins.countByAddressAndAskedAtGreaterThan(value, now - 3_600_000) >= ASKS_PER_ADDRESS_HOUR).orElse(false)) {
            return Optional.empty();
        }
        pairingKey(publicKey);
        return Optional.of(request(joins.save(JoinRequestEntity.waiting(deviceId, publicKey, email, name, kind, now, now + REQUEST_LIFETIME, address)), now));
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
     * the approver, under the account's first device. False when it isn't waiting for this account or the entry doesn't check out.
     */
    @Transactional
    public boolean approve(Admitted approver, UUID deviceId, SignedPayload signed)
    {
        Optional<AccountEntity> account = accounts.findById(approver.accountId());
        Optional<JoinRequestEntity> waiting = waiting(deviceId).filter(join -> account.map(found -> found.getEmail().equals(join.getEmail())).orElse(false));
        if (waiting.isEmpty()) {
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
        if (!entry.deviceId().equals(deviceId) || !Arrays.equals(entry.publicKey(), join.getPublicKey()) || !entry.name().equals(join.getName())
                || !entry.approvedBy().equals(approver.id()) || !entry.rootId().toString().equals(account.get().getRootId())) {
            return false;
        }
        macs.save(new MacEntity(deviceId, join.getPublicKey(), join.getName(), join.getKind(), account.get().getId(), clock.millis()));
        entries.save(new AccountEntryEntity(deviceId, account.get().getId(), signed));
        joins.delete(join);
        return true;
    }

    /** A device of the account turns down a device waiting to join it; false when it isn't waiting for this account. */
    @Transactional
    public boolean decline(Admitted decider, UUID deviceId)
    {
        Optional<AccountEntity> account = accounts.findById(decider.accountId());
        Optional<JoinRequestEntity> waiting = waiting(deviceId).filter(join -> account.map(found -> found.getEmail().equals(join.getEmail())).orElse(false));
        waiting.ifPresent(JoinRequestEntity::decline);
        return waiting.isPresent();
    }

    /**
     * Takes a device off its account and the server: one of the remover's own account's, or anyone's for an admin, never the
     * remover itself. False when there was none it may remove.
     */
    @Transactional
    public boolean remove(Admitted remover, UUID deviceId)
    {
        if (deviceId.equals(remover.id())) {
            return false;
        }
        Optional<String> account = accountOf(deviceId);
        if (account.isEmpty() || (!account.get().equals(remover.accountId()) && !remover.admin())) {
            return false;
        }
        return remove(deviceId);
    }

    /**
     * Takes a device off the server with every note naming it. A removed Mac hears so when it comes back, and a removed phone's
     * Macs hear it too, so they stop letting it in. False when there was none.
     */
    @Transactional
    public boolean remove(UUID deviceId)
    {
        long now = clock.millis();
        Optional<MacEntity> mac = macs.findById(deviceId.toString());
        if (mac.isPresent()) {
            email(mac.get().getAccountId()).ifPresent(email -> joins.save(JoinRequestEntity.removed(mac.get(), email, now)));
            entries.deleteById(deviceId.toString());
        }
        else {
            members.findByPhoneIdAndExpiresAtGreaterThan(deviceId.toString(), now).stream()
                    .max(Comparator.comparingLong(MemberEntity::getExpiresAt))
                    .ifPresent(note -> macs.findById(note.getMacId()).flatMap(noting -> email(noting.getAccountId()))
                            .ifPresent(email -> joins.save(JoinRequestEntity.removed(deviceId, note.getPhonePublicKey(), email, note.getPhoneName(),
                                    Account.Device.Kind.PHONE, now))));
        }
        return forget(deviceId);
    }

    /** A device stops asking, or leaves its account by itself, leaving nothing behind. */
    @Transactional
    public void leave(UUID deviceId)
    {
        joins.deleteById(deviceId.toString());
        entries.deleteById(deviceId.toString());
        forget(deviceId);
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
        ImmutableList.Builder<UUID> removed = ImmutableList.builder();
        joins.findByEmailAndStateAndExpiresAtGreaterThanOrderByAskedAt(account.get().getEmail(), Request.State.REMOVED, now - ANSWERS_KEPT)
                .forEach(join -> removed.add(UUID.fromString(join.getDeviceId())));
        return Optional.of(new Account(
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
                removed.build()));
    }

    /** Everyone with an account here and their devices, and the invites, for the admins. */
    @Transactional(readOnly = true)
    public People people()
    {
        long now = clock.millis();
        return new People(
                accounts.findAllByOrderByJoinedAt().stream()
                        .map(account -> new People.Person(account.getEmail(), account.getGitHub(), account.isAdmin(), account.getJoinedAt(),
                                devices(account, notes(account, now))))
                        .collect(toImmutableList()),
                invites.findAllByOrderByMadeAt().stream()
                        .map(invite -> new People.Invite(invite.getEmail(), invite.getGitHub(), invite.getMadeAt(), invite.getExpiresAt(), invite.getUsedAt()))
                        .collect(toImmutableList()));
    }

    /**
     * An invite for this email, and for the GitHub user an admin names, made by an admin or the server's command line, replacing an
     * open one: its code, which only this answer holds. Empty when the email has an account with devices, who adds a device by
     * asking instead, or when someone else here has that GitHub user.
     */
    @Transactional
    public Optional<Invited> invite(Optional<String> madeBy, String email, Optional<GitHubUser> github)
    {
        String person = normalized(email);
        Optional<AccountEntity> account = accounts.findByEmail(person);
        if (account.isPresent() && !macs.findByAccountIdOrderByJoinedAt(account.get().getId()).isEmpty() ||
                github.map(user -> taken(user, person)).orElse(false)) {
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
        if (account.isEmpty() || (!admin && account.get().isAdmin() && accounts.countByAdminTrue() <= 1)) {
            return false;
        }
        account.get().admin(admin);
        return true;
    }

    /** Takes a person, their devices, their invites and their chat off the server; the last admin stays. False when there was nothing to take. */
    @Transactional
    public boolean removePerson(String email)
    {
        String person = normalized(email);
        boolean invited = uninvite(person);
        Optional<AccountEntity> account = accounts.findByEmail(person);
        if (account.isEmpty()) {
            return invited;
        }
        if (account.get().isAdmin() && accounts.countByAdminTrue() <= 1) {
            return false;
        }
        clear(account.get());
        joins.findByEmailAndStateAndExpiresAtGreaterThanOrderByAskedAt(person, Request.State.WAITING, clock.millis()).forEach(joins::delete);
        chats.forget(account.get().getId());
        accounts.delete(account.get());
        return true;
    }

    /** Forgets requests a week past their expiry, invites a month past theirs, push tokens no phone renewed, and activities past their time. */
    @Transactional
    public void tidy()
    {
        long now = clock.millis();
        joins.deleteExpiredBefore(now - ANSWERS_KEPT);
        invites.deleteExpiredBefore(now - INVITES_KEPT);
        pushTokens.deleteExpired(now);
        activityTokens.deleteExpired(now);
    }

    /** A Mac or host first, else a phone with a current note from a Mac; with its account. */
    @Transactional(readOnly = true)
    public Optional<Admitted> admitted(UUID deviceId)
    {
        Optional<MacEntity> mac = macs.findById(deviceId.toString());
        if (mac.isPresent()) {
            return accounts.findById(mac.get().getAccountId())
                    .map(account -> new Admitted(deviceId, Role.MAC, pairingKey(mac.get().getPublicKey()), account.getId(), account.isAdmin()));
        }
        return latestNote(deviceId).flatMap(note -> macs.findById(note.getMacId())
                .flatMap(noting -> accounts.findById(noting.getAccountId()))
                .map(account -> new Admitted(deviceId, Role.PHONE, pairingKey(note.getPhonePublicKey()), account.getId(), account.isAdmin())));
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

    /** A Mac's note for a phone, unless that phone was removed from the Mac's account this past week. False when it's refused. */
    @Transactional
    public boolean saveMember(ServerMember note, SignedPayload signed)
    {
        Optional<String> email = macs.findById(note.macId().toString()).flatMap(mac -> email(mac.getAccountId()));
        boolean removed = email.isPresent() && joins.findById(note.phoneId().toString())
                .filter(join -> join.getState() == Request.State.REMOVED && join.getEmail().equals(email.get()))
                .isPresent();
        if (email.isEmpty() || removed) {
            return false;
        }
        members.save(new MemberEntity(note, signed));
        return true;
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

    /** A phone's newest push token, kept {@link #PUSH_TOKEN_KEPT} from now. */
    @Transactional
    public void savePushToken(UUID phoneId, PushToken token)
    {
        pushTokens.save(new PushTokenEntity(phoneId, token, clock.millis() + PUSH_TOKEN_KEPT));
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
    public List<SignedPayload> sealingKeys(Set<UUID> of)
    {
        return sealingKeys.findByExpiresAtGreaterThan(clock.millis()).stream()
                .filter(note -> of.contains(UUID.fromString(note.getDeviceId())))
                .map(note -> new SignedPayload(note.getPayload(), note.getSignature()))
                .collect(toImmutableList());
    }

    /** One line per person, then one per device of theirs, with the IDs the command line removes by. */
    @Transactional(readOnly = true)
    public List<String> describe()
    {
        ImmutableList.Builder<String> lines = ImmutableList.builder();
        for (People.Person person : people().people()) {
            lines.add(person.email() + person.github().map(user -> "  github " + user.login()).orElse("") + (person.admin() ? "  admin" : "") + "  joined "
                    + Instant.ofEpochMilli(person.joinedAt()));
            for (Account.Device device : person.devices()) {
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

    /** Takes every device off an account, each hearing it was removed, and the account's entries with them. */
    private void clear(AccountEntity account)
    {
        for (MacEntity mac : macs.findByAccountIdOrderByJoinedAt(account.getId())) {
            remove(UUID.fromString(mac.getId()));
        }
        entries.deleteByAccount(account.getId());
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
        return mac || notes > 0 || sealing;
    }

    private Optional<JoinRequestEntity> waiting(UUID deviceId)
    {
        long now = clock.millis();
        return joins.findById(deviceId.toString()).filter(join -> join.getState() == Request.State.WAITING && join.getExpiresAt() > now);
    }

    private static Request request(JoinRequestEntity join, long now)
    {
        return switch (join.getState()) {
            case WAITING -> join.getExpiresAt() > now ? Request.waiting(join.getExpiresAt()) : Request.answered(Request.State.EXPIRED);
            case DECLINED, EXPIRED, REMOVED -> Request.answered(join.getState());
        };
    }

    /** A setup line's or an invite's code: 16 letters and digits that can't be mixed up, in groups of four. */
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
        return Optional.ofNullable(signIns.getIfPresent(hash)).filter(signIn -> signIn.expiresAt() > now);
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
