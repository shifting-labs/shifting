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

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonValue;
import com.google.common.collect.ImmutableList;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** The bounded public values exchanged with Electron; private keys and invitation secrets never enter this contract. */
public final class CompanionHttpContract
{
    static final long INVITATION_LIFETIME = 300_000;
    static final long GRANT_LIFETIME = 30L * 24 * 60 * 60 * 1000;
    static final int MAX_GRANTS = 32;

    private CompanionHttpContract() {}

    public record Identity(@JsonProperty("macID") String macId, String accountScope, String macName, String macPublicKey)
    {
        public Identity
        {
            macId = uuid(macId);
            account(accountScope);
            name(macName);
            base64(macPublicKey, 256);
        }
    }

    public record Invitation(@JsonProperty("invitationID") String invitationId, long issuedAt, long expiresAt)
    {
        public Invitation
        {
            invitationId = uuid(invitationId);
            lifetime(issuedAt, expiresAt, INVITATION_LIFETIME);
        }
    }

    public record ClaimEnvelope(String payload, String signature, String authenticationCode)
    {
        public ClaimEnvelope
        {
            base64(payload, 8192);
            base64(signature, 128);
            checkArgument(base64(authenticationCode, 32).length == 32, "Invalid pairing authentication code");
        }
    }

    public record Claim(int version, @JsonProperty("invitationID") String invitationId, @JsonProperty("claimID") String claimId,
            @JsonProperty("macID") String macId, String accountScope, @JsonProperty("phoneID") String phoneId, String phoneName, String phonePublicKey,
            long issuedAt, long expiresAt)
    {
        public Claim
        {
            checkArgument(version == 1, "Unsupported pairing claim version");
            invitationId = uuid(invitationId);
            claimId = uuid(claimId);
            macId = uuid(macId);
            account(accountScope);
            phoneId = uuid(phoneId);
            name(phoneName);
            base64(phonePublicKey, 256);
            lifetime(issuedAt, expiresAt, INVITATION_LIFETIME);
        }
    }

    public record Grant(int version, @JsonProperty("grantID") String grantId, @JsonProperty("claimID") String claimId,
            @JsonProperty("macID") String macId, String accountScope, String macName, String macPublicKey,
            @JsonProperty("phoneID") String phoneId, String phoneName, String phonePublicKey, long issuedAt, long expiresAt, long revision, Status status)
    {
        /** Whether the grant still lets the phone act; the Mac helper and the phone read these exact words. */
        public enum Status
        {
            ACTIVE("active"),
            REVOKED("revoked");

            private final String value;

            Status(String value)
            {
                this.value = value;
            }

            @JsonValue
            public String value()
            {
                return value;
            }
        }

        public Grant
        {
            checkArgument(version == 1, "Unsupported pairing grant version");
            grantId = uuid(grantId);
            claimId = uuid(claimId);
            macId = uuid(macId);
            account(accountScope);
            name(macName);
            base64(macPublicKey, 256);
            phoneId = uuid(phoneId);
            name(phoneName);
            base64(phonePublicKey, 256);
            lifetime(issuedAt, expiresAt, GRANT_LIFETIME);
            checkArgument(revision > 0, "Invalid pairing grant revision");
            requireNonNull(status, "status is null");
        }

        Grant lease(long issued, long expires)
        {
            return new Grant(version, grantId, claimId, macId, accountScope, macName, macPublicKey, phoneId, phoneName, phonePublicKey,
                    issued, expires, revision, status);
        }

        Grant rename(String name, long nextRevision)
        {
            return new Grant(version, grantId, claimId, macId, accountScope, name, macPublicKey, phoneId, phoneName, phonePublicKey,
                    issuedAt, expiresAt, nextRevision, status);
        }

        Grant revoke(long now, long nextRevision)
        {
            return new Grant(version, grantId, claimId, macId, accountScope, macName, macPublicKey, phoneId, phoneName, phonePublicKey,
                    now, Math.addExact(now, GRANT_LIFETIME), nextRevision, Status.REVOKED);
        }
    }

    public record State(int version, boolean enabled, @JsonProperty("macID") Optional<String> macId, Optional<String> accountScope,
            Optional<String> macName, Optional<String> macPublicKey, long revision, Optional<Invitation> invitation,
            Optional<ClaimEnvelope> pendingClaim, List<Grant> grants, Optional<Flow> flow)
    {
        public State
        {
            requireNonNull(flow, "flow is null");
            checkArgument(version == 1, "Unsupported companion state version");
            macId = requireNonNull(macId, "macId is null").map(CompanionHttpContract::uuid);
            requireNonNull(accountScope, "accountScope is null");
            requireNonNull(macName, "macName is null");
            requireNonNull(macPublicKey, "macPublicKey is null");
            requireNonNull(invitation, "invitation is null");
            requireNonNull(pendingClaim, "pendingClaim is null");
            grants = ImmutableList.copyOf(grants);
            checkArgument(revision >= 0 && grants.size() <= MAX_GRANTS, "Invalid companion authority bounds");
            checkArgument(macId.isPresent() == accountScope.isPresent() && macId.isPresent() == macName.isPresent()
                    && macId.isPresent() == macPublicKey.isPresent(), "Incomplete companion identity");
            checkArgument(!enabled || macId.isPresent(), "Enabled companion has no identity");
            checkArgument(pendingClaim.isEmpty() || invitation.isPresent(), "Pairing claim has no invitation");
            checkArgument(enabled || invitation.isEmpty() && pendingClaim.isEmpty() && grants.stream().noneMatch(grant -> grant.status() == Grant.Status.ACTIVE),
                    "Disabled companion retains authority");
            macId.ifPresent(value -> new Identity(value, accountScope.orElseThrow(), macName.orElseThrow(), macPublicKey.orElseThrow()));
            Optional<String> identityId = macId;
            checkArgument(grants.stream().allMatch(grant -> identityId.filter(grant.macId()::equals).isPresent()
                    && accountScope.filter(grant.accountScope()::equals).isPresent() && macPublicKey.filter(grant.macPublicKey()::equals).isPresent()),
                    "Pairing grant belongs to another identity");
            checkArgument(grants.stream().map(Grant::grantId).distinct().count() == grants.size(), "Duplicate pairing grant");
        }

        static State empty()
        {
            return new State(1, false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), 0, Optional.empty(), Optional.empty(), ImmutableList.of(),
                    Optional.empty());
        }
    }

    /**
     * How the account's phones read and write, as a phone last chose: through the account's Cloud host on the server, or each phone itself.
     * This Mac keeps the newest choice and tells its other phones in its server note.
     *
     * @param chosenAt when the phone chose it, in milliseconds
     */
    public record Flow(boolean server, long chosenAt)
    {
        public Flow
        {
            checkArgument(chosenAt > 0, "Invalid flow choice time");
        }
    }

    public record Approval(@JsonProperty("invitationID") String invitationId, @JsonProperty("claimID") String claimId)
    {
        public Approval
        {
            invitationId = uuid(invitationId);
            claimId = uuid(claimId);
        }
    }

    public record Rename(String macName)
    {
        public Rename
        {
            name(macName);
        }
    }

    public record Revocation(@JsonProperty("grantID") String grantId)
    {
        public Revocation
        {
            grantId = uuid(grantId);
        }
    }

    /** A task host's phones: the phones of its owner's account, as its link helper checked that account's list. */
    public record AccountPhones(List<AccountPhone> phones)
    {
        public AccountPhones
        {
            phones = ImmutableList.copyOf(phones);
            checkArgument(phones.size() <= MAX_GRANTS, "Too many phones");
        }
    }

    public record AccountPhone(@JsonProperty("phoneID") String phoneId, String phoneName, String phonePublicKey)
    {
        public AccountPhone
        {
            phoneId = uuid(phoneId);
            name(phoneName);
            base64(phonePublicKey, 256);
        }
    }

    /**
     * When this Mac paired a phone and last heard from it, by iCloud or the link, and the name the user gave it here; none of these
     * is part of the signed grant. iOS reports most phones as "iPhone", so the grant's own name rarely tells them apart.
     */
    public record Phone(@JsonProperty("grantID") String grantId, Optional<Long> pairedAt, Optional<Long> reachedAt, Optional<String> name)
    {
        public Phone
        {
            grantId = uuid(grantId);
            requireNonNull(pairedAt, "pairedAt is null");
            requireNonNull(reachedAt, "reachedAt is null");
            requireNonNull(name, "name is null");
            name.ifPresent(CompanionHttpContract::name);
        }

        Phone(String grantId)
        {
            this(grantId, Optional.empty(), Optional.empty(), Optional.empty());
        }
    }

    public record PhoneName(@JsonProperty("grantID") String grantId, String name)
    {
        public PhoneName
        {
            grantId = uuid(grantId);
            CompanionHttpContract.name(name);
        }
    }

    public record Reached(@JsonProperty("grantID") String grantId, long reachedAt)
    {
        public Reached
        {
            grantId = uuid(grantId);
            checkArgument(reachedAt > 0, "Invalid reach time");
        }
    }

    /**
     * What a phone shows of this Mac's work.
     *
     * @param reminders the reminders ringing on the phones now; each alerts once, and leaves once done or snoozed
     */
    public record Snapshot(int version, List<Task> tasks, boolean truncated, List<CompanionAttentionContract.Entry> attention, boolean attentionTruncated,
            List<Ringing> reminders)
    {
        public Snapshot
        {
            tasks = ImmutableList.copyOf(tasks);
            attention = ImmutableList.copyOf(attention);
            reminders = ImmutableList.copyOf(reminders);
        }
    }

    /**
     * A reminder whose alarm is going off. Its title is the user's own words, shown on the phone's notification.
     *
     * @param at the time it is for, which a phone's Done names so a late tap never marks a repeating reminder's next time
     * @param ringsAt when its alarm went off, which names its alert, so a snooze rings again as a new one
     */
    public record Ringing(String id, String title, long at, long ringsAt) {}

    public record Task(String id, @JsonProperty("workspaceID") String workspaceId, String title, String repository, String kind,
            @JsonProperty("targetID") String targetId, String status, long startedAt, Optional<Long> expiresAt, Optional<Integer> pullRequestNumber, String agent) {}

    private static String uuid(String value)
    {
        checkArgument(value != null && value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"), "Invalid companion identifier");
        return UUID.fromString(value).toString();
    }

    private static void account(String value)
    {
        checkArgument(value != null && value.matches("[0-9a-f]{64}"), "Invalid companion account scope");
    }

    private static void name(String value)
    {
        checkText(value, "Device name", 120);
        // Format characters too, such as an emoji's zero-width joiner: Swift's control set, which the helper and phone check, holds them.
        checkArgument(value.equals(value.strip()) && StandardCharsets.UTF_8.newEncoder().canEncode(value) && value.getBytes(StandardCharsets.UTF_8).length <= 120
                && value.codePoints().noneMatch(point -> Character.isISOControl(point) || Character.getType(point) == Character.FORMAT), "Invalid device name");
    }

    static byte[] base64(String value, int maximumBytes)
    {
        checkText(value, "Encoded pairing value", ((maximumBytes + 2) / 3) * 4);
        byte[] decoded = Base64.getDecoder().decode(value);
        checkArgument(decoded.length > 0 && decoded.length <= maximumBytes && Base64.getEncoder().encodeToString(decoded).equals(value), "Invalid pairing encoding");
        return decoded;
    }

    private static void lifetime(long issuedAt, long expiresAt, long maximum)
    {
        checkArgument(issuedAt >= 0 && expiresAt > issuedAt && expiresAt - issuedAt <= maximum, "Invalid pairing lifetime");
    }
}
