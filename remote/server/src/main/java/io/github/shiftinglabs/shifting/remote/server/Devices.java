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
import io.github.shiftinglabs.shifting.remote.protocol.ServerMember;
import io.github.shiftinglabs.shifting.remote.protocol.SignedPayload;
import io.github.shiftinglabs.shifting.remote.server.entity.InviteEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MacEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MemberEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.SealingKeyEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.InviteRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MacRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MemberRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.SealingKeyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static java.util.Objects.requireNonNull;

/** Who may use this server: Macs registered with an invite code, and phones a Mac's note lets in. */
@Service
public class Devices
{
    public static final long INVITE_LIFETIME = 15 * 60_000;
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final MacRepository macs;
    private final InviteRepository invites;
    private final MemberRepository members;
    private final SealingKeyRepository sealingKeys;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public Devices(MacRepository macs, InviteRepository invites, MemberRepository members, SealingKeyRepository sealingKeys, Clock clock)
    {
        this.macs = requireNonNull(macs, "macs is null");
        this.invites = requireNonNull(invites, "invites is null");
        this.members = requireNonNull(members, "members is null");
        this.sealingKeys = requireNonNull(sealingKeys, "sealingKeys is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public enum Role
    {
        MAC, PHONE
    }

    /** A device the server lets in now, and the pairing key its hellos and notes must be signed with. */
    public record Admitted(UUID id, Role role, ECPublicKey key)
    {
        public Admitted
        {
            requireNonNull(id, "id is null");
            requireNonNull(role, "role is null");
            requireNonNull(key, "key is null");
        }
    }

    /** A new one-time code, good for 15 minutes; only its hash is kept. */
    @Transactional
    public String invite()
    {
        long now = clock.millis();
        invites.deleteExpired(now);
        StringBuilder code = new StringBuilder();
        for (int index = 0; index < 16; index++) {
            if (index > 0 && index % 4 == 0) {
                code.append('-');
            }
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        invites.save(new InviteEntity(hash(code.toString()), now + INVITE_LIFETIME));
        return code.toString();
    }

    /** Uses up an invite code; false when it is unknown, used or expired. */
    @Transactional
    public boolean takeInvite(String code)
    {
        long now = clock.millis();
        invites.deleteExpired(now);
        Optional<InviteEntity> invite = invites.findById(hash(code));
        invite.ifPresent(invites::delete);
        return invite.isPresent();
    }

    @Transactional
    public void register(UUID macId, byte[] publicKey)
    {
        pairingKey(publicKey);
        macs.save(new MacEntity(macId, publicKey, clock.millis()));
    }

    /** A registered Mac first, else a phone with a current note from any Mac. */
    @Transactional(readOnly = true)
    public Optional<Admitted> admitted(UUID deviceId)
    {
        Optional<MacEntity> mac = macs.findById(deviceId.toString());
        if (mac.isPresent()) {
            return Optional.of(new Admitted(deviceId, Role.MAC, pairingKey(mac.get().getPublicKey())));
        }
        return members.findByPhoneIdAndExpiresAtGreaterThan(deviceId.toString(), clock.millis()).stream()
                .max(Comparator.comparingLong(MemberEntity::getExpiresAt))
                .map(member -> new Admitted(deviceId, Role.PHONE, pairingKey(member.getPhonePublicKey())));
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

    /** The current sealing-key notes of every device but one, as they were signed. */
    @Transactional(readOnly = true)
    public List<SignedPayload> sealingKeys(UUID except)
    {
        return sealingKeys.findByExpiresAtGreaterThan(clock.millis()).stream()
                .filter(note -> !note.getDeviceId().equals(except.toString()))
                .map(note -> new SignedPayload(note.getPayload(), note.getSignature()))
                .collect(toImmutableList());
    }

    /** One line per Mac and per phone a current note lets in. */
    @Transactional(readOnly = true)
    public List<String> describe()
    {
        ImmutableList.Builder<String> lines = ImmutableList.builder();
        for (MacEntity mac : macs.findAll()) {
            lines.add("mac   " + mac.getId() + "  registered " + Instant.ofEpochMilli(mac.getRegisteredAt()));
        }
        long now = clock.millis();
        for (MemberEntity member : members.findAll()) {
            if (member.getExpiresAt() > now) {
                lines.add("phone " + member.getPhoneId() + "  let in by " + member.getMacId() + " until " + Instant.ofEpochMilli(member.getExpiresAt()));
            }
        }
        return lines.build();
    }

    /** Removes a Mac or phone and every note naming it; false when there was none. */
    @Transactional
    public boolean remove(UUID deviceId)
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
        return mac || notes > 0 || sealing;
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
