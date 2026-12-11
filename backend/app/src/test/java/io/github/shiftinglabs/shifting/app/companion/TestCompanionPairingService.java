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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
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
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.GRANT_LIFETIME;
import static io.github.shiftinglabs.shifting.app.companion.CompanionPairingService.PHONES_KEY;
import static io.github.shiftinglabs.shifting.app.companion.CompanionPairingService.SETTINGS_KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestCompanionPairingService
{
    private static final String MAC_ID = "11111111-1111-4111-8111-111111111111";
    private static final String PHONE_ID = "22222222-2222-4222-8222-222222222222";
    private static final String ACCOUNT = "a".repeat(64);
    private static final long NOW = 1_800_000_000_000L;
    private static final KeyPair MAC = keyPair("secp256r1");
    private static final KeyPair PHONE = keyPair("secp256r1");
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    @Test
    void startsDisabledAndRequiresExplicitApprovalBeforeProjection()
            throws Exception
    {
        Harness test = new Harness();
        assertThat(test.service.state()).isEqualTo(State.empty());
        assertThatThrownBy(test.service::snapshot).isInstanceOf(ResponseStatusException.class);
        test.enable();
        Invitation invitation = test.invite();
        Claim claim = test.claim(invitation, PHONE_ID, PHONE);
        test.service.claim(signed(claim, PHONE));
        assertThatThrownBy(test.service::snapshot).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(test.snapshots);
        assertThat(test.service.approve(new Approval(invitation.invitationId(), claim.claimId())).grants()).hasSize(1);
        when(test.snapshots.current()).thenReturn(new Snapshot(1, ImmutableList.of(), false, ImmutableList.of(), false, ImmutableList.of()));
        assertThat(test.service.snapshot().tasks()).isEmpty();
    }

    @Test
    void readsRequireEnabledAccessAndAnActivePhone()
            throws Exception
    {
        Harness test = new Harness();
        assertThatThrownBy(test.service::requirePaired).hasFieldOrPropertyWithValue("statusCode", HttpStatus.CONFLICT);
        test.enable();
        assertThatThrownBy(test.service::requirePaired).hasFieldOrPropertyWithValue("statusCode", HttpStatus.CONFLICT);
        Grant grant = test.pair(PHONE_ID, PHONE);
        test.service.requirePaired();
        test.service.revoke(new Revocation(grant.grantId()));
        assertThatThrownBy(test.service::requirePaired).hasFieldOrPropertyWithValue("statusCode", HttpStatus.CONFLICT);
    }

    @Test
    void keepsEachActivePhonesPairedAndLatestReachedTimes()
            throws Exception
    {
        Harness test = new Harness();
        test.enable();
        Grant grant = test.pair(PHONE_ID, PHONE);
        assertThat(test.service.phones()).containsExactly(new Phone(grant.grantId(), Optional.of(NOW), Optional.empty(), Optional.empty()));
        test.service.reached(new Reached(grant.grantId(), NOW + 5_000));
        assertThat(test.service.reached(new Reached(grant.grantId(), NOW + 1_000)))
                .containsExactly(new Phone(grant.grantId(), Optional.of(NOW), Optional.of(NOW + 5_000), Optional.empty()));
        assertThatThrownBy(() -> test.service.reached(new Reached(grant.grantId(), NOW + 3_600_000))).isInstanceOf(IllegalArgumentException.class);
        test.stored.set(null);
        assertThat(test.service.phones()).isEmpty();
        test.phones.set("not json");
        test.enable();
        Grant again = test.pair(PHONE_ID, PHONE);
        assertThat(test.service.phones()).containsExactly(new Phone(again.grantId(), Optional.of(NOW), Optional.empty(), Optional.empty()));
        test.service.revoke(new Revocation(again.grantId()));
        assertThat(test.service.reached(new Reached(again.grantId(), NOW))).isEmpty();
    }

    @Test
    void namesAPairedPhoneOnThisMacAndKeepsItsGrantAndTimes()
            throws Exception
    {
        Harness test = new Harness();
        test.enable();
        Grant grant = test.pair(PHONE_ID, PHONE);
        // What 0.5.8 saved, before phones had a name here.
        test.phones.set("[{\"grantID\":\"" + grant.grantId() + "\",\"pairedAt\":" + NOW + ",\"reachedAt\":null}]");
        assertThat(test.service.phones()).containsExactly(new Phone(grant.grantId(), Optional.of(NOW), Optional.empty(), Optional.empty()));
        int writes = test.writes.get();
        assertThat(test.service.name(new PhoneName(grant.grantId(), "Work iPhone")))
                .containsExactly(new Phone(grant.grantId(), Optional.of(NOW), Optional.empty(), Optional.of("Work iPhone")));
        assertThat(test.writes.get()).isEqualTo(writes);
        assertThat(test.service.state().grants().getFirst().phoneName()).isEqualTo("My phone");
        assertThat(test.service.reached(new Reached(grant.grantId(), NOW + 1_000)).getFirst().name()).contains("Work iPhone");
        for (String invalid : ImmutableList.of("", " Work iPhone", "Work\u200DiPhone")) {
            assertThatThrownBy(() -> new PhoneName(grant.grantId(), invalid)).isInstanceOf(IllegalArgumentException.class);
        }
        test.service.revoke(new Revocation(grant.grantId()));
        assertThat(test.service.name(new PhoneName(grant.grantId(), "Desk iPhone"))).isEmpty();
    }

    @Test
    void acceptsSharedSwiftGoldenClaimWithoutReserializingItsUppercaseIdentifiers()
            throws Exception
    {
        Harness test = new Harness();
        test.now.set(2_000_000_000_000L);
        String macId = "AAAAAAAA-0000-0000-0000-000000000003";
        test.service.enable(new Identity(macId, ACCOUNT, "Work Mac", encoded(MAC)));
        test.service.invite(new Invitation("AAAAAAAA-0000-0000-0000-000000000001", test.now.get(), test.now.get() + 300_000));
        Path fixture = Path.of(System.getProperty("basedir"), "../../apple/Packages/ShiftingSync/Tests/ShiftingSyncTests/Fixtures/pairing-claim.json");
        ClaimEnvelope envelope = MAPPER.readValue(Files.readAllBytes(fixture), ClaimEnvelope.class);
        assertThat(test.service.claim(envelope).pendingClaim()).contains(envelope);
        State granted = test.service.approve(new Approval("AAAAAAAA-0000-0000-0000-000000000001", "AAAAAAAA-0000-0000-0000-000000000002"));
        assertThat(granted.grants().getFirst().phoneId()).isEqualTo("aaaaaaaa-0000-0000-0000-000000000004");
    }

    @Test
    void rejectsWrongSigningKeyMacAccountAndUnsupportedCurve()
            throws Exception
    {
        Harness test = new Harness();
        assertThatThrownBy(() -> test.service.enable(new Identity(MAC_ID, ACCOUNT, "Work Mac", encoded(keyPair("secp384r1")))))
                .isInstanceOf(IllegalArgumentException.class);
        test.enable();
        Invitation invitation = test.invite();
        Claim claim = test.claim(invitation, PHONE_ID, PHONE);
        assertThatThrownBy(() -> test.service.claim(signed(claim, MAC))).isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid phone signature");
        Claim wrongMac = new Claim(1, claim.invitationId(), claim.claimId(), UUID.randomUUID().toString(), ACCOUNT, PHONE_ID, "My phone", encoded(PHONE),
                claim.issuedAt(), claim.expiresAt());
        Claim wrongAccount = new Claim(1, claim.invitationId(), claim.claimId(), MAC_ID, "b".repeat(64), PHONE_ID, "My phone", encoded(PHONE),
                claim.issuedAt(), claim.expiresAt());
        assertThatThrownBy(() -> test.service.claim(signed(wrongMac, PHONE))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> test.service.claim(signed(wrongAccount, PHONE))).isInstanceOf(IllegalArgumentException.class);
        KeyPair wrongCurve = keyPair("secp384r1");
        assertThatThrownBy(() -> test.service.claim(signed(test.claim(invitation, PHONE_ID, wrongCurve), wrongCurve))).isInstanceOf(IllegalArgumentException.class);
        assertThat(test.service.state().pendingClaim()).isEmpty();
    }

    @Test
    void verifiesOriginalPayloadAndRejectsUnknownDuplicateOrTrailingJson()
            throws Exception
    {
        Harness test = new Harness();
        test.enable();
        Claim claim = test.claim(test.invite(), PHONE_ID, PHONE);
        String json = MAPPER.writeValueAsString(claim);
        assertThatThrownBy(() -> test.service.claim(signed(json.replaceFirst("\\{", "{\"version\":1,"), PHONE))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> test.service.claim(signed(json.replaceFirst("\\{", "{\"extra\":1,"), PHONE))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> test.service.claim(signed(json + " {}", PHONE))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> test.service.claim(signed("null", PHONE))).isInstanceOf(IllegalArgumentException.class);
        ClaimEnvelope original = signed(json, PHONE);
        ClaimEnvelope altered = new ClaimEnvelope(Base64.getEncoder().encodeToString((" " + json).getBytes(StandardCharsets.UTF_8)),
                original.signature(), original.authenticationCode());
        assertThatThrownBy(() -> test.service.claim(altered)).isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid phone signature");
        assertThat(test.service.claim(signed(" \n" + json, PHONE)).pendingClaim()).isPresent();
    }

    @Test
    void allowsOnlyThirtySecondsOfClockSkewAndRechecksExpiryAtApproval()
            throws Exception
    {
        Harness test = new Harness();
        test.enable();
        Invitation invitation = test.invite();
        Claim tooEarly = new Claim(1, invitation.invitationId(), UUID.randomUUID().toString(), MAC_ID, ACCOUNT, PHONE_ID, "My phone", encoded(PHONE),
                NOW + 30_001, invitation.expiresAt());
        assertThatThrownBy(() -> test.service.claim(signed(tooEarly, PHONE))).isInstanceOf(IllegalArgumentException.class);
        Claim allowed = new Claim(1, invitation.invitationId(), UUID.randomUUID().toString(), MAC_ID, ACCOUNT, PHONE_ID, "My phone", encoded(PHONE),
                NOW + 30_000, invitation.expiresAt());
        test.service.claim(signed(allowed, PHONE));
        test.now.set(invitation.expiresAt());
        assertThatThrownBy(() -> test.service.approve(new Approval(invitation.invitationId(), allowed.claimId()))).isInstanceOf(IllegalArgumentException.class);
        assertThat(test.service.state().grants()).isEmpty();
    }

    @Test
    void invitationReplacementInvalidatesOldPhoneAndPendingApproval()
            throws Exception
    {
        Harness test = new Harness();
        test.enable();
        Invitation old = test.invite();
        Claim claim = test.claim(old, PHONE_ID, PHONE);
        test.service.claim(signed(claim, PHONE));
        test.invite();
        assertThat(test.service.state().pendingClaim()).isEmpty();
        assertThatThrownBy(() -> test.service.claim(signed(claim, PHONE))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> test.service.approve(new Approval(old.invitationId(), claim.claimId()))).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void exactRetryDoesNotWriteOrOverwritePendingPhoneAndApprovalIsIdempotent()
            throws Exception
    {
        Harness test = new Harness();
        test.enable();
        Invitation invitation = test.invite();
        Claim claim = test.claim(invitation, PHONE_ID, PHONE);
        ClaimEnvelope envelope = signed(claim, PHONE);
        State pending = test.service.claim(envelope);
        int writes = test.writes.get();
        assertThat(test.service.claim(envelope)).isEqualTo(pending);
        assertThat(test.writes.get()).isEqualTo(writes);
        assertThatThrownBy(() -> test.service.claim(signed(test.claim(invitation, UUID.randomUUID().toString(), MAC), MAC)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Another phone is already waiting for approval");
        Approval approval = new Approval(invitation.invitationId(), claim.claimId());
        State approved = test.service.approve(approval);
        assertThat(approved.invitation()).isEmpty();
        assertThat(approved.pendingClaim()).isEmpty();
        writes = test.writes.get();
        assertThat(test.service.approve(approval)).isEqualTo(approved);
        assertThat(test.writes.get()).isEqualTo(writes);
    }

    @Test
    void failedAtomicGrantWriteLeavesInvitationAndPendingClaimAvailable()
            throws Exception
    {
        Harness test = new Harness();
        test.enable();
        Invitation invitation = test.invite();
        Claim claim = test.claim(invitation, PHONE_ID, PHONE);
        State pending = test.service.claim(signed(claim, PHONE));
        test.failWrite.set(true);
        Approval approval = new Approval(invitation.invitationId(), claim.claimId());
        assertThatThrownBy(() -> test.service.approve(approval)).isInstanceOf(IllegalStateException.class).hasMessage("Synthetic storage failure");
        assertThat(test.service.state()).isEqualTo(pending);
        test.failWrite.set(false);
        assertThat(test.service.approve(approval).grants()).hasSize(1);
    }

    @Test
    void cannotReplaceKnownPhoneKeyAndFreshAccountClearsAuthority()
            throws Exception
    {
        Harness test = new Harness();
        test.enable();
        Grant grant = test.pair(PHONE_ID, PHONE);
        test.service.revoke(new Revocation(grant.grantId()));
        Invitation invitation = test.invite();
        assertThatThrownBy(() -> test.service.claim(signed(test.claim(invitation, PHONE_ID, MAC), MAC)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Phone identity belongs to another key");
        State changed = test.service.enable(new Identity(MAC_ID, "b".repeat(64), "Work Mac", encoded(MAC)));
        assertThat(changed.grants()).isEmpty();
        assertThat(changed.invitation()).isEmpty();
        assertThat(changed.pendingClaim()).isEmpty();
        assertThatThrownBy(test.service::snapshot).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void revocationAndDisableNeverReactivateOnRetryOrEnable()
            throws Exception
    {
        Harness test = new Harness();
        test.enable();
        Grant first = test.pair(PHONE_ID, PHONE);
        Grant second = test.pair(UUID.randomUUID().toString(), PHONE);
        test.service.revoke(new Revocation(first.grantId()));
        assertThatThrownBy(() -> test.service.approve(new Approval(first.grantId(), first.claimId()))).isInstanceOf(IllegalArgumentException.class);
        assertThat(test.service.disable().grants()).allMatch(grant -> grant.status() == Grant.Status.REVOKED);
        assertThatThrownBy(test.service::snapshot).isInstanceOf(ResponseStatusException.class);
        State enabled = test.enable();
        assertThat(enabled.grants()).allMatch(grant -> grant.status() == Grant.Status.REVOKED);
        assertThatThrownBy(() -> test.service.approve(new Approval(second.grantId(), second.claimId()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(test.service::snapshot).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void renameReissuesActiveGrantsUnderTheNewNameAtTheNextRevision()
            throws Exception
    {
        Harness test = new Harness();
        assertThatThrownBy(() -> test.service.rename(new Rename("Studio Mac"))).hasFieldOrPropertyWithValue("statusCode", HttpStatus.CONFLICT);
        test.enable();
        Grant removed = test.pair(UUID.randomUUID().toString(), PHONE);
        test.service.revoke(new Revocation(removed.grantId()));
        Grant active = test.pair(PHONE_ID, PHONE);
        Invitation invitation = test.invite();
        State before = test.service.state();
        State renamed = test.service.rename(new Rename("Studio Mac"));
        assertThat(renamed.macName()).contains("Studio Mac");
        assertThat(renamed.revision()).isEqualTo(before.revision() + 1);
        assertThat(renamed.invitation()).contains(invitation);
        Grant reissued = renamed.grants().getLast();
        assertThat(reissued.macName()).isEqualTo("Studio Mac");
        assertThat(reissued.revision()).isEqualTo(renamed.revision());
        assertThat(reissued.rename(active.macName(), active.revision())).isEqualTo(active);
        assertThat(renamed.grants().getFirst()).isEqualTo(before.grants().getFirst());
        // Requests check the stored grant; responses carry it with today's receipt lease.
        Grant authorized = test.service.authorized(active.grantId(), grant -> grant);
        assertThat(authorized.lease(reissued.issuedAt(), reissued.expiresAt())).isEqualTo(reissued);
        int writes = test.writes.get();
        assertThat(test.service.rename(new Rename("Studio Mac"))).isEqualTo(renamed);
        assertThat(test.writes.get()).isEqualTo(writes);
        for (String invalid : ImmutableList.of("", " Studio Mac", "Studio\nMac", "Studio\u200DMac", "\uD83E\uDDED".repeat(31))) {
            assertThatThrownBy(() -> new Rename(invalid)).isInstanceOf(IllegalArgumentException.class);
        }
        test.service.disable();
        assertThatThrownBy(() -> test.service.rename(new Rename("Desk Mac"))).hasFieldOrPropertyWithValue("statusCode", HttpStatus.CONFLICT);
    }

    @Test
    void keepsThePhonesNewestChoiceOfFlowAndReadsAStateSavedWithoutOne()
            throws Exception
    {
        Harness test = new Harness();
        assertThat(test.service.chooseFlow(new Flow(true, 2_000)).flow()).isEmpty();
        test.enable();
        assertThat(test.service.chooseFlow(new Flow(true, 2_000)).flow()).contains(new Flow(true, 2_000));
        // A choice made earlier that arrives later, as one waiting in iCloud while the server answered, changes nothing.
        int writes = test.writes.get();
        assertThat(test.service.chooseFlow(new Flow(false, 1_000)).flow()).contains(new Flow(true, 2_000));
        assertThat(test.writes.get()).isEqualTo(writes);
        State chosen = test.service.chooseFlow(new Flow(false, 3_000));
        assertThat(chosen.flow()).contains(new Flow(false, 3_000));
        assertThat(test.service.rename(new Rename("Studio Mac")).flow()).contains(new Flow(false, 3_000));
        assertThat(MAPPER.writeValueAsString(chosen)).contains("\"flow\":{\"server\":false,\"chosenAt\":3000}");
        String saved = MAPPER.writeValueAsString(chosen).replace(",\"flow\":{\"server\":false,\"chosenAt\":3000}", "");
        assertThat(MAPPER.readValue(saved, State.class).flow()).isEmpty();
        assertThatThrownBy(() -> new Flow(true, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTaskHostGivesEachPhoneOfItsAccountAGrantAndRevokesOnesNoLongerListed()
            throws Exception
    {
        Harness test = new Harness();
        AccountPhone phone = new AccountPhone(PHONE_ID.toUpperCase(Locale.ROOT), "iPhone", encoded(PHONE));
        assertThatThrownBy(() -> test.service.accountPhones(new AccountPhones(ImmutableList.of(phone)))).hasFieldOrPropertyWithValue("statusCode", HttpStatus.CONFLICT);
        test.enable();
        State granted = test.service.accountPhones(new AccountPhones(ImmutableList.of(phone)));
        Grant grant = granted.grants().getFirst();
        assertThat(granted.grants()).hasSize(1);
        assertThat(grant.phoneId()).isEqualTo(PHONE_ID);
        assertThat(grant.phoneName()).isEqualTo("iPhone");
        assertThat(grant.phonePublicKey()).isEqualTo(encoded(PHONE));
        assertThat(grant.status()).isEqualTo(Grant.Status.ACTIVE);
        // Its requests check out as a paired phone's do, and the same list again writes nothing.
        assertThat(test.service.authorized(grant.grantId(), Grant::phoneId)).isEqualTo(PHONE_ID);
        int writes = test.writes.get();
        assertThat(test.service.accountPhones(new AccountPhones(ImmutableList.of(phone)))).isEqualTo(granted);
        assertThat(test.writes.get()).isEqualTo(writes);
        // Listed with another key, the phone gets a new grant; no longer listed, it has none.
        State rekeyed = test.service.accountPhones(new AccountPhones(ImmutableList.of(new AccountPhone(PHONE_ID, "iPhone", encoded(MAC)))));
        assertThat(rekeyed.grants()).extracting(Grant::status).containsExactly(Grant.Status.REVOKED, Grant.Status.ACTIVE);
        assertThat(rekeyed.grants().getLast().phonePublicKey()).isEqualTo(encoded(MAC));
        assertThat(test.service.accountPhones(new AccountPhones(ImmutableList.of())).grants()).allMatch(each -> each.status() == Grant.Status.REVOKED);
        assertThatThrownBy(test.service::snapshot).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> new AccountPhone("phone", "iPhone", encoded(PHONE))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountPhone(PHONE_ID, "iPhone\n", encoded(PHONE))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void grantStatusKeepsTheWordsTheMacHelperAndPhoneRead()
            throws Exception
    {
        Harness test = new Harness();
        test.enable();
        Grant grant = test.pair(PHONE_ID, PHONE);
        String active = MAPPER.writeValueAsString(grant);
        assertThat(active).contains("\"status\":\"active\"");
        String revoked = active.replace("\"status\":\"active\"", "\"status\":\"revoked\"");
        assertThat(MAPPER.readValue(revoked, Grant.class).status()).isEqualTo(Grant.Status.REVOKED);
        assertThatThrownBy(() -> MAPPER.readValue(active.replace("\"status\":\"active\"", "\"status\":\"ACTIVE\""), Grant.class)).isInstanceOf(Exception.class);
    }

    @Test
    void activeAuthoritySurvivesReceiptExpiryAndDailyLeaseRefreshDoesNotWrite()
            throws Exception
    {
        Harness test = new Harness();
        test.enable();
        Grant original = test.pair(PHONE_ID, PHONE);
        int writes = test.writes.get();
        test.now.addAndGet(GRANT_LIFETIME * 2);
        Grant refreshed = test.service.state().grants().getFirst();
        assertThat(refreshed.grantId()).isEqualTo(original.grantId());
        assertThat(refreshed.revision()).isEqualTo(original.revision());
        assertThat(refreshed.issuedAt()).isLessThanOrEqualTo(test.now.get());
        assertThat(refreshed.expiresAt()).isGreaterThan(test.now.get());
        assertThat(test.writes.get()).isEqualTo(writes);
        when(test.snapshots.current()).thenReturn(new Snapshot(1, ImmutableList.of(), false, ImmutableList.of(), false, ImmutableList.of()));
        assertThat(test.service.snapshot().tasks()).isEmpty();
        Grant revoked = test.service.revoke(new Revocation(original.grantId())).grants().getFirst();
        test.now.addAndGet(86_400_000);
        assertThat(test.service.state().grants().getFirst()).isEqualTo(revoked);
        test.now.set(revoked.expiresAt());
        assertThat(test.service.invite(new Invitation(UUID.randomUUID().toString(), test.now.get(), test.now.get() + 300_000)).grants()).isEmpty();
    }

    @Test
    void boundsRetainedGrantsAndFailsClosedOnUnreadableAuthority()
            throws Exception
    {
        Harness test = new Harness();
        test.enable();
        for (int i = 0; i < 32; i++) {
            test.pair(UUID.randomUUID().toString(), PHONE);
        }
        assertThat(test.service.state().grants()).hasSize(32);
        assertThatThrownBy(test::invite).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("capacity");
        test.stored.set("{\"version\":1,\"enabled\":true}");
        assertThatThrownBy(test.service::state).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(test.service::snapshot).isInstanceOf(ResponseStatusException.class);
        test.stored.set("null");
        assertThatThrownBy(test.service::state).isInstanceOf(ResponseStatusException.class);
    }

    private static ClaimEnvelope signed(Claim claim, KeyPair key)
            throws Exception
    {
        return signed(MAPPER.writeValueAsString(claim), key);
    }

    private static ClaimEnvelope signed(String json, KeyPair key)
            throws Exception
    {
        byte[] payload = json.getBytes(StandardCharsets.UTF_8);
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(key.getPrivate());
        signature.update("Shifting.pairingClaim.v1\n".getBytes(StandardCharsets.UTF_8));
        signature.update(payload);
        return new ClaimEnvelope(Base64.getEncoder().encodeToString(payload), Base64.getEncoder().encodeToString(signature.sign()),
                Base64.getEncoder().encodeToString(new byte[32]));
    }

    private static String encoded(KeyPair key)
    {
        return Base64.getEncoder().encodeToString(key.getPublic().getEncoded());
    }

    private static KeyPair keyPair(String curve)
    {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec(curve));
            return generator.generateKeyPair();
        }
        catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private static class Harness
    {
        private final AppSettingsStore settings = mock(AppSettingsStore.class);
        private final CompanionSnapshotService snapshots = mock(CompanionSnapshotService.class);
        private final AtomicReference<String> stored = new AtomicReference<>();
        private final AtomicReference<String> phones = new AtomicReference<>();
        private final AtomicBoolean failWrite = new AtomicBoolean();
        private final AtomicInteger writes = new AtomicInteger();
        private final AtomicLong now = new AtomicLong(NOW);
        private final CompanionPairingService service;

        Harness()
        {
            when(settings.get(SETTINGS_KEY)).thenAnswer(_ -> Optional.ofNullable(stored.get()));
            doAnswer(invocation -> {
                if (failWrite.get()) {
                    throw new IllegalStateException("Synthetic storage failure");
                }
                stored.set(invocation.getArgument(1));
                writes.incrementAndGet();
                return null;
            }).when(settings).put(eq(SETTINGS_KEY), anyString());
            when(settings.get(PHONES_KEY)).thenAnswer(_ -> Optional.ofNullable(phones.get()));
            doAnswer(invocation -> {
                phones.set(invocation.getArgument(1));
                return null;
            }).when(settings).put(eq(PHONES_KEY), anyString());
            Clock clock = mock(Clock.class);
            when(clock.millis()).thenAnswer(_ -> now.get());
            service = new CompanionPairingService(settings, MAPPER, snapshots, clock);
        }

        State enable()
        {
            return service.enable(new Identity(MAC_ID, ACCOUNT, "Work Mac", encoded(MAC)));
        }

        Invitation invite()
        {
            Invitation invitation = new Invitation(UUID.randomUUID().toString(), now.get(), now.get() + 300_000);
            service.invite(invitation);
            return invitation;
        }

        Claim claim(Invitation invitation, String phoneId, KeyPair key)
        {
            return new Claim(1, invitation.invitationId(), UUID.randomUUID().toString(), MAC_ID, ACCOUNT, phoneId, "My phone", encoded(key), now.get(), invitation.expiresAt());
        }

        Grant pair(String phoneId, KeyPair key)
                throws Exception
        {
            Invitation invitation = invite();
            Claim claim = claim(invitation, phoneId, key);
            service.claim(signed(claim, key));
            return service.approve(new Approval(invitation.invitationId(), claim.claimId())).grants().getLast();
        }
    }
}
