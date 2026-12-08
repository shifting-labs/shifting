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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.remote.protocol.SealingKey;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Roster;
import io.github.shiftinglabs.shifting.remote.protocol.ServerMember;
import io.github.shiftinglabs.shifting.remote.protocol.SignedPayload;
import io.github.shiftinglabs.shifting.remote.server.entity.ActivityTokenEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.JoinRequestEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MacEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MemberEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.PushTokenEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.SealingKeyEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.SetupCodeEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.ActivityTokenRepository;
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
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static java.util.Comparator.comparingLong;
import static java.util.Objects.requireNonNull;

/**
 * Who may use this server: the admin's own Mac, set up once with the setup line's code; Macs the admin approved; and phones a
 * Mac's note lets in. Any other Mac may ask to join, and waits for the admin's answer.
 */
@Service
public class Devices
{
    public static final long REQUEST_LIFETIME = 24 * 3_600_000L;
    /** Answered and expired requests stay this long past their expiry, so a Mac that was away still hears how. */
    static final long ANSWERS_KEPT = 7 * 24 * 3_600_000L;
    static final int MOST_WAITING = 20;
    static final int ASKS_PER_ADDRESS_HOUR = 5;
    /** A phone's push token lasts this long after it last sent it, so a phone that's gone stops getting pushes. */
    static final long PUSH_TOKEN_KEPT = 7 * 24 * 3_600_000L;
    /** A Live Activity's token lasts at most this long from its first, as long as iOS keeps an activity. */
    static final long ACTIVITY_TOKEN_KEPT = 12 * 3_600_000L;
    /** A phone's activities with a token kept at once; iOS runs far fewer. */
    static final int MOST_ACTIVITIES = 16;
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final MacRepository macs;
    private final SetupCodeRepository setupCodes;
    private final JoinRequestRepository joins;
    private final MemberRepository members;
    private final SealingKeyRepository sealingKeys;
    private final PushTokenRepository pushTokens;
    private final ActivityTokenRepository activityTokens;
    private final RemoteServerProperties properties;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public Devices(MacRepository macs, SetupCodeRepository setupCodes, JoinRequestRepository joins, MemberRepository members, SealingKeyRepository sealingKeys,
            PushTokenRepository pushTokens, ActivityTokenRepository activityTokens, RemoteServerProperties properties, Clock clock)
    {
        this.macs = requireNonNull(macs, "macs is null");
        this.setupCodes = requireNonNull(setupCodes, "setupCodes is null");
        this.joins = requireNonNull(joins, "joins is null");
        this.members = requireNonNull(members, "members is null");
        this.sealingKeys = requireNonNull(sealingKeys, "sealingKeys is null");
        this.pushTokens = requireNonNull(pushTokens, "pushTokens is null");
        this.activityTokens = requireNonNull(activityTokens, "activityTokens is null");
        this.properties = requireNonNull(properties, "properties is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public enum Role
    {
        MAC, PHONE
    }

    /** A device the server lets in now, the pairing key its hellos and notes must be signed with, and whether it's the admin's Mac. */
    public record Admitted(UUID id, Role role, ECPublicKey key, boolean admin)
    {
        public Admitted
        {
            requireNonNull(id, "id is null");
            requireNonNull(role, "role is null");
            requireNonNull(key, "key is null");
        }
    }

    /** A Mac's request to join as it stands, and the key it asked with. */
    public record Joining(ECPublicKey key, Request request)
    {
        public Joining
        {
            requireNonNull(key, "key is null");
            requireNonNull(request, "request is null");
        }
    }

    /** A new code for the setup line; it replaces the one before, and only its hash is kept. */
    @Transactional
    public String setupCode()
    {
        StringBuilder code = new StringBuilder();
        for (int index = 0; index < 16; index++) {
            if (index > 0 && index % 4 == 0) {
                code.append('-');
            }
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        setupCodes.deleteAllInBatch();
        setupCodes.save(new SetupCodeEntity(hash(code.toString())));
        return code.toString();
    }

    @Transactional(readOnly = true)
    public boolean hasAdmin()
    {
        return macs.existsByAdminTrue();
    }

    /**
     * Makes a Mac the admin's with the setup line's code and the admin's email from the server's settings, using the code up.
     * An admin's Mac that already set up gets in again with its own key; anything else is empty.
     */
    @Transactional
    public Optional<Admitted> setUp(UUID macId, byte[] publicKey, String code, String email, String name)
    {
        Optional<MacEntity> known = macs.findById(macId.toString());
        if (known.isPresent() && !Arrays.equals(known.get().getPublicKey(), publicKey)) {
            return Optional.empty();
        }
        if (known.isPresent() && known.get().isAdmin()) {
            return admitted(macId);
        }
        if (!setupCodes.existsById(hash(code)) || !email.equalsIgnoreCase(properties.admin())) {
            return Optional.empty();
        }
        pairingKey(publicKey);
        setupCodes.deleteAllInBatch();
        joins.deleteById(macId.toString());
        macs.save(new MacEntity(macId, publicKey, properties.admin(), name, true, clock.millis()));
        return admitted(macId);
    }

    /**
     * A Mac asking to join: its waiting request, the one it has or a new one, or how its last one was answered unless it asks
     * again. Empty when it asks with another key than its request's, or too often: 20 waiting at most, 5 an hour from one address.
     */
    @Transactional
    public Optional<Request> ask(UUID macId, byte[] publicKey, String email, String name, boolean again, Optional<String> address)
    {
        long now = clock.millis();
        Optional<JoinRequestEntity> last = joins.findById(macId.toString());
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
                address.map(value -> joins.countByAddressAndAskedAtGreaterThan(value, now - 3_600_000) >= ASKS_PER_ADDRESS_HOUR).orElse(false)) {
            return Optional.empty();
        }
        pairingKey(publicKey);
        String code;
        do {
            code = "%06d".formatted(random.nextInt(1_000_000));
        }
        while (joins.existsByCodeAndStateAndExpiresAtGreaterThan(code, Request.State.WAITING, now));
        return Optional.of(request(joins.save(JoinRequestEntity.waiting(macId, publicKey, email, name, code, now, now + REQUEST_LIFETIME, address)), now));
    }

    /** How a Mac's request stands, with the key it asked with; empty when it has none. */
    @Transactional(readOnly = true)
    public Optional<Joining> joining(UUID macId)
    {
        long now = clock.millis();
        return joins.findById(macId.toString()).map(join -> new Joining(pairingKey(join.getPublicKey()), request(join, now)));
    }

    /** Lets a waiting Mac in; false when it isn't waiting. */
    @Transactional
    public boolean approve(UUID macId)
    {
        Optional<JoinRequestEntity> waiting = waiting(macId);
        waiting.ifPresent(join -> {
            macs.save(new MacEntity(macId, join.getPublicKey(), join.getEmail(), join.getName(), false, clock.millis()));
            joins.delete(join);
        });
        return waiting.isPresent();
    }

    /** False when the Mac isn't waiting. */
    @Transactional
    public boolean decline(UUID macId)
    {
        Optional<JoinRequestEntity> waiting = waiting(macId);
        waiting.ifPresent(JoinRequestEntity::decline);
        return waiting.isPresent();
    }

    /** The waiting request with this code, for the command line. */
    @Transactional(readOnly = true)
    public Optional<Roster.Pending> waitingWithCode(String code)
    {
        return joins.findByCodeAndStateAndExpiresAtGreaterThan(code, Request.State.WAITING, clock.millis()).map(Devices::pending);
    }

    /** The waiting requests, oldest first, and the Macs in, by when they joined. */
    @Transactional(readOnly = true)
    public Roster roster()
    {
        return new Roster(
                joins.findByStateAndExpiresAtGreaterThanOrderByAskedAt(Request.State.WAITING, clock.millis()).stream().map(Devices::pending).collect(toImmutableList()),
                macs.findAll().stream()
                        .sorted(comparingLong(MacEntity::getJoinedAt))
                        .map(mac -> new Roster.Joined(UUID.fromString(mac.getId()), mac.getName(), mac.getEmail(), mac.getJoinedAt(), mac.isAdmin()))
                        .collect(toImmutableList()));
    }

    /** Forgets requests a week past their expiry, push tokens no phone renewed, and activities past their time. */
    @Transactional
    public void tidy()
    {
        joins.deleteExpiredBefore(clock.millis() - ANSWERS_KEPT);
        pushTokens.deleteExpired(clock.millis());
        activityTokens.deleteExpired(clock.millis());
    }

    /** An approved or admin's Mac first, else a phone with a current note from any Mac. */
    @Transactional(readOnly = true)
    public Optional<Admitted> admitted(UUID deviceId)
    {
        Optional<MacEntity> mac = macs.findById(deviceId.toString());
        if (mac.isPresent()) {
            return Optional.of(new Admitted(deviceId, Role.MAC, pairingKey(mac.get().getPublicKey()), mac.get().isAdmin()));
        }
        return members.findByPhoneIdAndExpiresAtGreaterThan(deviceId.toString(), clock.millis()).stream()
                .max(Comparator.comparingLong(MemberEntity::getExpiresAt))
                .map(member -> new Admitted(deviceId, Role.PHONE, pairingKey(member.getPhonePublicKey()), false));
    }

    /** The devices one may pass notes and envelopes to: a Mac's phones, or the Macs whose current notes let a phone in. */
    @Transactional(readOnly = true)
    public Set<UUID> peers(UUID deviceId)
    {
        long now = clock.millis();
        String id = deviceId.toString();
        return Stream.concat(
                        members.findByMacIdAndExpiresAtGreaterThan(id, now).stream().map(MemberEntity::getPhoneId),
                        members.findByPhoneIdAndExpiresAtGreaterThan(id, now).stream().map(MemberEntity::getMacId))
                .map(UUID::fromString)
                .collect(toImmutableSet());
    }

    @Transactional
    public void saveMember(ServerMember note)
    {
        members.save(new MemberEntity(note.macId(), note.phoneId(), note.phonePublicKey(), note.expiresAt()));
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

    /** One line per Mac and per phone a current note lets in. */
    @Transactional(readOnly = true)
    public List<String> describe()
    {
        ImmutableList.Builder<String> lines = ImmutableList.builder();
        for (Roster.Joined mac : roster().members()) {
            lines.add("mac   " + mac.macId() + "  " + mac.name() + "  " + mac.email() + (mac.admin() ? "  admin" : "") + "  joined " + Instant.ofEpochMilli(mac.joinedAt()));
        }
        long now = clock.millis();
        for (MemberEntity member : members.findAll()) {
            if (member.getExpiresAt() > now) {
                lines.add("phone " + member.getPhoneId() + "  let in by " + member.getMacId() + " until " + Instant.ofEpochMilli(member.getExpiresAt()));
            }
        }
        return lines.build();
    }

    /**
     * The admin takes a Mac or phone off the server, with every note naming it; a removed Mac hears so when it comes back. False
     * when there was none.
     */
    @Transactional
    public boolean remove(UUID deviceId)
    {
        Optional<MacEntity> mac = macs.findById(deviceId.toString());
        mac.ifPresent(found -> joins.save(JoinRequestEntity.removed(found, clock.millis())));
        return forget(deviceId);
    }

    /** A Mac stops asking, or leaves the server by itself, leaving nothing behind. */
    @Transactional
    public void leave(UUID macId)
    {
        joins.deleteById(macId.toString());
        forget(macId);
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

    private Optional<JoinRequestEntity> waiting(UUID macId)
    {
        long now = clock.millis();
        return joins.findById(macId.toString()).filter(join -> join.getState() == Request.State.WAITING && join.getExpiresAt() > now);
    }

    private static Request request(JoinRequestEntity join, long now)
    {
        return switch (join.getState()) {
            case WAITING -> join.getExpiresAt() > now ? Request.waiting(join.getCode().orElseThrow(), join.getExpiresAt()) : Request.answered(Request.State.EXPIRED);
            case DECLINED, EXPIRED, REMOVED -> Request.answered(join.getState());
        };
    }

    private static Roster.Pending pending(JoinRequestEntity join)
    {
        return new Roster.Pending(UUID.fromString(join.getMacId()), join.getName(), join.getEmail(), join.getCode().orElseThrow(), join.getAskedAt(), join.getExpiresAt());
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
