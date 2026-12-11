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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.AccountPhone;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.AccountPhones;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Approval;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Claim;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.ClaimEnvelope;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Flow;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Grant;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Identity;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Invitation;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Phone;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.PhoneName;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Reached;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Rename;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Revocation;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Snapshot;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.State;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.GRANT_LIFETIME;
import static io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.MAX_GRANTS;
import static io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.base64;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.verifies;
import static java.util.Objects.requireNonNull;

/**
 * The Mac's public pairing authority. One synchronized read/construct/write and the backend process lock keep invitation consumption
 * and grant creation in one SQLite setting write. A failed write never leaves cached authority behind.
 *
 * <p>Active pairing authority lasts until revoked. Its cloud receipt has a rolling daily 30-day lease, so an offline Mac does not leave
 * a permanent cloud record; refreshing that receipt changes neither the grant identity nor its authority revision.
 */
@Service
public class CompanionPairingService
{
    static final String SETTINGS_KEY = "companion.state";
    static final String PHONES_KEY = "companion.phones";
    private static final int MAX_STATE_BYTES = 128 * 1024;
    private static final long CLOCK_SKEW = 30_000;
    private static final long DAY = 24 * 60 * 60 * 1000L;
    private static final byte[] CLAIM_DOMAIN = "Shifting.pairingClaim.v1\n".getBytes(StandardCharsets.UTF_8);

    private final AppSettingsStore settings;
    private final ObjectMapper mapper;
    private final CompanionSnapshotService snapshots;
    private final Clock clock;

    public CompanionPairingService(AppSettingsStore settings, ObjectMapper mapper, CompanionSnapshotService snapshots, Clock clock)
    {
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null").copy()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        this.snapshots = requireNonNull(snapshots, "snapshots is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    synchronized <T> T authorized(String grantId, Function<Grant, T> action)
    {
        State current = enabled();
        Grant grant = current.grants().stream().filter(value -> value.grantId().equals(grantId) && value.status() == Grant.Status.ACTIVE)
                .findFirst().orElseThrow(() -> conflict("This phone is no longer paired"));
        return action.apply(grant);
    }

    synchronized <T> T publishing(Function<State, T> action)
    {
        return action.apply(paired("Pair a phone before publishing companion data"));
    }

    /** Refuses a companion read unless iPhone access is on and a phone is paired. */
    public synchronized void requirePaired()
    {
        State current = read();
        if (!current.enabled() || current.grants().stream().noneMatch(grant -> grant.status() == Grant.Status.ACTIVE)) {
            throw conflict("Enable remote access and pair an iPhone before reading companion data");
        }
    }

    public synchronized State state()
    {
        return leased(read());
    }

    public synchronized State enable(Identity identity)
    {
        requireNonNull(identity, "identity is null");
        publicKey(identity.macPublicKey());
        State old = read();
        boolean same = old.macId().filter(identity.macId()::equals).isPresent() && old.accountScope().filter(identity.accountScope()::equals).isPresent()
                && old.macPublicKey().filter(identity.macPublicKey()::equals).isPresent();
        if (old.enabled() && same && old.macName().filter(identity.macName()::equals).isPresent()) {
            return leased(old);
        }
        return save(new State(1, true, Optional.of(identity.macId()), Optional.of(identity.accountScope()), Optional.of(identity.macName()),
                Optional.of(identity.macPublicKey()), next(old), Optional.empty(), Optional.empty(), same ? retained(old) : ImmutableList.of(),
                same ? old.flow() : Optional.empty()));
    }

    /**
     * Renames this Mac while access is on. Each active grant carries the name, so it is re-issued under the new one at the next
     * revision: paired phones take the newer receipt on their next refresh, with no new pairing.
     */
    public synchronized State rename(Rename rename)
    {
        requireNonNull(rename, "rename is null");
        State old = enabled();
        if (old.macName().filter(rename.macName()::equals).isPresent()) {
            return leased(old);
        }
        long revision = next(old);
        List<Grant> grants = retained(old).stream().map(grant -> grant.status() == Grant.Status.ACTIVE ? grant.rename(rename.macName(), revision) : grant)
                .collect(toImmutableList());
        return save(new State(1, true, old.macId(), old.accountScope(), Optional.of(rename.macName()), old.macPublicKey(), revision, old.invitation(),
                old.pendingClaim(), grants, old.flow()));
    }

    public synchronized State disable()
    {
        State old = read();
        if (!old.enabled()) {
            return leased(old);
        }
        long revision = next(old);
        List<Grant> grants = retained(old).stream().map(grant -> grant.status() == Grant.Status.ACTIVE ? grant.revoke(clock.millis(), revision) : grant).collect(toImmutableList());
        return save(copy(old, false, revision, Optional.empty(), Optional.empty(), grants));
    }

    public synchronized State invite(Invitation invitation)
    {
        requireNonNull(invitation, "invitation is null");
        State old = enabled();
        long now = clock.millis();
        checkArgument(invitation.issuedAt() <= now + CLOCK_SKEW && invitation.expiresAt() > now, "Pairing invitation is expired or not yet valid");
        if (old.invitation().filter(invitation::equals).isPresent()) {
            return leased(old);
        }
        checkArgument(old.invitation().map(current -> !current.invitationId().equals(invitation.invitationId())).orElse(true)
                && old.grants().stream().noneMatch(grant -> grant.grantId().equals(invitation.invitationId())), "Pairing invitation identifier was already used");
        checkArgument(retained(old).size() < MAX_GRANTS, "Remove expired pairings before adding another phone; pairing capacity is full");
        return save(copy(old, true, next(old), Optional.of(invitation), Optional.empty(), retained(old)));
    }

    /** The native helper must verify the invitation HMAC before this authenticated desktop call. */
    public synchronized State claim(ClaimEnvelope envelope)
    {
        State old = enabled();
        Claim claim = verified(envelope);
        validateCurrent(old, claim);
        rejectKeyReplacement(old, claim);
        if (old.pendingClaim().isPresent()) {
            checkArgument(old.pendingClaim().orElseThrow().equals(envelope), "Another phone is already waiting for approval");
            return leased(old);
        }
        return save(copy(old, true, next(old), old.invitation(), Optional.of(envelope), retained(old)));
    }

    public synchronized State approve(Approval approval)
    {
        requireNonNull(approval, "approval is null");
        State old = enabled();
        Optional<Grant> accepted = old.grants().stream()
                .filter(grant -> grant.grantId().equals(approval.invitationId()) && grant.claimId().equals(approval.claimId())).findFirst();
        if (accepted.isPresent()) {
            checkArgument(accepted.orElseThrow().status() == Grant.Status.ACTIVE, "This pairing was revoked");
            return leased(old);
        }
        Claim claim = verified(old.pendingClaim().orElseThrow(() -> conflict("No phone is waiting for approval")));
        checkArgument(claim.invitationId().equals(approval.invitationId()) && claim.claimId().equals(approval.claimId()), "Pairing approval no longer matches the phone");
        validateCurrent(old, claim);
        rejectKeyReplacement(old, claim);
        List<Grant> kept = retained(old);
        checkArgument(kept.size() < MAX_GRANTS, "Pairing capacity is full");
        long now = clock.millis();
        long revision = next(old);
        ImmutableList.Builder<Grant> grants = ImmutableList.builder();
        kept.forEach(grant -> grants.add(grant.phoneId().equals(claim.phoneId()) && grant.status() == Grant.Status.ACTIVE ? grant.revoke(now, revision) : grant));
        grants.add(new Grant(1, claim.invitationId(), claim.claimId(), old.macId().orElseThrow(), old.accountScope().orElseThrow(),
                old.macName().orElseThrow(), old.macPublicKey().orElseThrow(), claim.phoneId(), claim.phoneName(), claim.phonePublicKey(),
                now, Math.addExact(now, GRANT_LIFETIME), revision, Grant.Status.ACTIVE));
        State saved = save(copy(old, true, revision, Optional.empty(), Optional.empty(), grants.build()));
        updatePhone(claim.invitationId(), phone -> new Phone(phone.grantId(), Optional.of(now), phone.reachedAt(), phone.name()));
        return saved;
    }

    /**
     * A task host's phones: the phones of its owner's account, as its link helper checked that account's list. Each gets a grant of its
     * own, as a phone a Mac paired with has, and a grant for a phone no longer listed, or listed with another key, is revoked. A Mac
     * pairs its phones instead.
     */
    public synchronized State accountPhones(AccountPhones listed)
    {
        requireNonNull(listed, "listed is null");
        State old = enabled();
        Map<String, AccountPhone> phones = listed.phones().stream().collect(ImmutableMap.toImmutableMap(AccountPhone::phoneId, phone -> phone, (first, second) -> first));
        long now = clock.millis();
        long revision = next(old);
        ImmutableList.Builder<Grant> grants = ImmutableList.builder();
        Map<String, Grant> active = new HashMap<>();
        boolean changed = false;
        for (Grant grant : retained(old)) {
            AccountPhone phone = phones.get(grant.phoneId());
            if (grant.status() == Grant.Status.ACTIVE && (phone == null || !phone.phonePublicKey().equals(grant.phonePublicKey()))) {
                grants.add(grant.revoke(now, revision));
                changed = true;
                continue;
            }
            grants.add(grant);
            if (grant.status() == Grant.Status.ACTIVE) {
                active.put(grant.phoneId(), grant);
            }
        }
        for (AccountPhone phone : phones.values()) {
            if (!active.containsKey(phone.phoneId())) {
                grants.add(new Grant(1, UUID.randomUUID().toString(), UUID.randomUUID().toString(), old.macId().orElseThrow(), old.accountScope().orElseThrow(),
                        old.macName().orElseThrow(), old.macPublicKey().orElseThrow(), phone.phoneId(), phone.phoneName(), phone.phonePublicKey(),
                        now, Math.addExact(now, GRANT_LIFETIME), revision, Grant.Status.ACTIVE));
                changed = true;
            }
        }
        if (!changed) {
            return leased(old);
        }
        List<Grant> built = grants.build();
        checkArgument(built.size() <= MAX_GRANTS, "Pairing capacity is full");
        return save(copy(old, true, revision, old.invitation(), old.pendingClaim(), built));
    }

    /** Each active phone with when it was paired and last reached this Mac, where known. */
    public synchronized List<Phone> phones()
    {
        Map<String, Phone> saved = savedPhones();
        return read().grants().stream().filter(grant -> grant.status() == Grant.Status.ACTIVE)
                .map(grant -> saved.getOrDefault(grant.grantId(), new Phone(grant.grantId())))
                .collect(toImmutableList());
    }

    /** A phone's request, read or link reached this Mac; an earlier time than the saved one changes nothing. */
    public synchronized List<Phone> reached(Reached reached)
    {
        requireNonNull(reached, "reached is null");
        checkArgument(reached.reachedAt() <= clock.millis() + CLOCK_SKEW, "Reach time is in the future");
        updatePhone(reached.grantId(), phone -> phone.reachedAt().filter(at -> at >= reached.reachedAt()).isPresent() ? phone
                : new Phone(phone.grantId(), phone.pairedAt(), Optional.of(reached.reachedAt()), phone.name()));
        return phones();
    }

    /** The name this Mac shows for a paired phone, in place of the one in its grant. */
    public synchronized List<Phone> name(PhoneName name)
    {
        requireNonNull(name, "name is null");
        updatePhone(name.grantId(), phone -> new Phone(phone.grantId(), phone.pairedAt(), phone.reachedAt(), Optional.of(name.name())));
        return phones();
    }

    /** Only active grants keep a record, so the list stays as bounded as the grants. */
    private void updatePhone(String grantId, UnaryOperator<Phone> change)
    {
        List<String> active = read().grants().stream().filter(grant -> grant.status() == Grant.Status.ACTIVE).map(Grant::grantId).collect(toImmutableList());
        if (!active.contains(grantId)) {
            return;
        }
        Map<String, Phone> saved = savedPhones();
        List<Phone> phones = active.stream()
                .flatMap(id -> id.equals(grantId) ? Stream.of(change.apply(saved.getOrDefault(id, new Phone(id))))
                        : Optional.ofNullable(saved.get(id)).stream())
                .collect(toImmutableList());
        try {
            settings.put(PHONES_KEY, mapper.writeValueAsString(phones));
        }
        catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Could not encode paired phones", impossible);
        }
    }

    /** Not authority: a record that can't be read starts over empty. */
    private Map<String, Phone> savedPhones()
    {
        return settings.get(PHONES_KEY).flatMap(value -> {
            try {
                List<Phone> phones = mapper.readValue(value, new TypeReference<List<Phone>>() {});
                return Optional.of(phones.stream().collect(ImmutableMap.toImmutableMap(Phone::grantId, phone -> phone, (first, second) -> first)));
            }
            catch (JsonProcessingException | IllegalArgumentException unreadable) {
                return Optional.empty();
            }
        }).orElseGet(ImmutableMap::of);
    }

    /** Keeps a phone's choice of flow when it is newer than the one held; an older one, arriving late, changes nothing. */
    public synchronized State chooseFlow(Flow flow)
    {
        requireNonNull(flow, "flow is null");
        State old = read();
        if (!old.enabled() || old.flow().filter(held -> held.chosenAt() >= flow.chosenAt()).isPresent()) {
            return leased(old);
        }
        return save(new State(1, true, old.macId(), old.accountScope(), old.macName(), old.macPublicKey(), old.revision(), old.invitation(), old.pendingClaim(),
                old.grants(), Optional.of(flow)));
    }

    public synchronized State revoke(Revocation revocation)
    {
        requireNonNull(revocation, "revocation is null");
        State old = read();
        Optional<Grant> found = old.grants().stream().filter(grant -> grant.grantId().equals(revocation.grantId())).findFirst();
        checkArgument(found.isPresent(), "Pairing was not found");
        if (found.orElseThrow().status() == Grant.Status.REVOKED) {
            return leased(old);
        }
        long revision = next(old);
        List<Grant> grants = retained(old).stream()
                .map(grant -> grant.grantId().equals(revocation.grantId()) ? grant.revoke(clock.millis(), revision) : grant).collect(toImmutableList());
        return save(copy(old, old.enabled(), revision, old.invitation(), old.pendingClaim(), grants));
    }

    public synchronized Snapshot snapshot()
    {
        paired("Pair a phone before publishing task status");
        return snapshots.current();
    }

    private void validateCurrent(State state, Claim claim)
    {
        Invitation invitation = state.invitation().orElseThrow(() -> conflict("Pairing invitation is no longer available"));
        long now = clock.millis();
        checkArgument(state.macId().filter(claim.macId()::equals).isPresent() && state.accountScope().filter(claim.accountScope()::equals).isPresent(),
                "Pairing claim belongs to another Mac or iCloud account");
        checkArgument(invitation.invitationId().equals(claim.invitationId()), "Pairing invitation was replaced");
        checkArgument(invitation.expiresAt() > now && claim.expiresAt() > now && claim.expiresAt() <= invitation.expiresAt()
                && claim.issuedAt() <= now + CLOCK_SKEW && claim.issuedAt() >= invitation.issuedAt() - CLOCK_SKEW, "Pairing claim is expired or not yet valid");
        checkArgument(state.grants().stream().noneMatch(grant -> grant.claimId().equals(claim.claimId())), "Pairing claim was already consumed");
    }

    private static void rejectKeyReplacement(State state, Claim claim)
    {
        checkArgument(state.grants().stream().filter(grant -> grant.phoneId().equals(claim.phoneId()))
                .allMatch(grant -> grant.phonePublicKey().equals(claim.phonePublicKey())), "Phone identity belongs to another key");
    }

    private Claim verified(ClaimEnvelope envelope)
    {
        requireNonNull(envelope, "envelope is null");
        byte[] payload = base64(envelope.payload(), 8192);
        try {
            Claim claim = mapper.readValue(payload, Claim.class);
            checkArgument(claim != null, "Pairing claim is missing");
            checkArgument(verifies(publicKey(claim.phonePublicKey()), CLAIM_DOMAIN, payload, base64(envelope.signature(), 128)), "Invalid phone signature");
            return claim;
        }
        catch (IOException | GeneralSecurityException invalid) {
            throw new IllegalArgumentException("Invalid signed pairing claim");
        }
    }

    static ECPublicKey publicKey(String encoded)
    {
        return pairingKey(base64(encoded, 256));
    }

    private State enabled()
    {
        State state = read();
        if (!state.enabled()) {
            throw conflict("iPhone access is disabled on this Mac");
        }
        return state;
    }

    private State paired(String unpaired)
    {
        State current = enabled();
        if (current.grants().stream().noneMatch(grant -> grant.status() == Grant.Status.ACTIVE)) {
            throw conflict(unpaired);
        }
        return current;
    }

    private State read()
    {
        return settings.get(SETTINGS_KEY).map(value -> {
            try {
                checkArgument(value.getBytes(StandardCharsets.UTF_8).length <= MAX_STATE_BYTES, "Companion authority exceeds its bound");
                State state = mapper.readValue(value, State.class);
                checkArgument(state != null, "Companion authority is missing");
                return state;
            }
            catch (JsonProcessingException | IllegalArgumentException unreadable) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Saved iPhone access could not be read; no pairing authority is available");
            }
        }).orElseGet(State::empty);
    }

    private State save(State state)
    {
        try {
            byte[] encoded = mapper.writeValueAsBytes(state);
            checkArgument(encoded.length <= MAX_STATE_BYTES, "Companion authority exceeds its bound");
            settings.put(SETTINGS_KEY, new String(encoded, StandardCharsets.UTF_8));
            return leased(state);
        }
        catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Could not encode iPhone access", impossible);
        }
    }

    private List<Grant> retained(State state)
    {
        return state.grants().stream().filter(grant -> grant.status() == Grant.Status.ACTIVE || grant.expiresAt() > clock.millis()).collect(toImmutableList());
    }

    private State leased(State state)
    {
        long issuedAt = Math.floorDiv(clock.millis(), DAY) * DAY;
        List<Grant> grants = state.grants().stream()
                .map(grant -> grant.status() == Grant.Status.ACTIVE ? grant.lease(issuedAt, Math.addExact(issuedAt, GRANT_LIFETIME)) : grant).collect(toImmutableList());
        return copy(state, state.enabled(), state.revision(), state.invitation(), state.pendingClaim(), grants);
    }

    private static State copy(State old, boolean enabled, long revision, Optional<Invitation> invitation, Optional<ClaimEnvelope> pendingClaim, List<Grant> grants)
    {
        return new State(1, enabled, old.macId(), old.accountScope(), old.macName(), old.macPublicKey(), revision, invitation, pendingClaim, grants, old.flow());
    }

    private static long next(State old)
    {
        return Math.addExact(old.revision(), 1);
    }

    private static ResponseStatusException conflict(String message)
    {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
