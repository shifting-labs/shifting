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
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Grant;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Authorization;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Request;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.SignedRequest;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.core.store.CompanionRequestStore;
import org.mockito.ArgumentMatchers;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPrivateKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class CompanionRequestsFixture
{
    static final long NOW = 2_000_000_000_000L;
    static final String INVITE = "aaaaaaaa-0000-0000-0000-000000000001";
    static final String MAC = "aaaaaaaa-0000-0000-0000-000000000003";
    static final String PHONE = "aaaaaaaa-0000-0000-0000-000000000004";
    static final String ID = "aaaaaaaa-0000-0000-0000-000000000005";
    static final String ACCOUNT = "a".repeat(64);
    static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    final Clock clock = Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC);
    final Map<String, CompanionRequest> rows = new LinkedHashMap<>();
    final CompanionRequestStore store = mock(CompanionRequestStore.class);
    final CompanionPairingService pairing = mock(CompanionPairingService.class);
    final CompanionCommandExecutor commands = mock(CompanionCommandExecutor.class);
    final ExecutorService executor = mock(ExecutorService.class);
    final CompanionChanges changes = new CompanionChanges();
    final CompanionRequestLedger ledger = new CompanionRequestLedger(store, MAPPER, clock, changes);
    final CompanionRequestService service = new CompanionRequestService(pairing, store, ledger, commands, MAPPER, clock, executor);
    final Grant grant;

    CompanionRequestsFixture()
            throws Exception
    {
        CompanionHttpContract.ClaimEnvelope envelope = MAPPER.readValue(fixture("pairing-claim.json"), CompanionHttpContract.ClaimEnvelope.class);
        CompanionHttpContract.Claim claim = MAPPER.readValue(Base64.getDecoder().decode(envelope.payload()), CompanionHttpContract.Claim.class);
        grant = new Grant(1, INVITE, claim.claimId(), MAC, ACCOUNT, "Fixture Mac", claim.phonePublicKey(), PHONE, "Fixture phone", claim.phonePublicKey(),
                NOW, NOW + CompanionHttpContract.GRANT_LIFETIME, 1, Grant.Status.ACTIVE);
        when(pairing.authorized(anyString(), ArgumentMatchers.<Function<Grant, Object>>any())).thenAnswer(call -> {
            if (!call.<String>getArgument(0).equals(INVITE)) {
                throw new IllegalStateException("Revoked pairing");
            }
            return call.<Function<Grant, Object>>getArgument(1).apply(grant);
        });
        when(pairing.state()).thenReturn(new CompanionHttpContract.State(1, true, Optional.of(MAC), Optional.of(ACCOUNT), Optional.of("Fixture Mac"),
                Optional.of(claim.phonePublicKey()), 1, Optional.empty(), Optional.empty(), ImmutableList.of(grant), Optional.empty()));
        when(store.find(anyString())).thenAnswer(call -> Optional.ofNullable(rows.get(call.<String>getArgument(0))));
        doAnswer(call -> {
            CompanionRequest value = call.getArgument(0);
            rows.put(value.id(), value);
            return null;
        }).when(store).insert(any());
        when(store.replace(any(), anyLong())).thenAnswer(call -> {
            CompanionRequest value = call.getArgument(0);
            if (rows.get(value.id()).revision() != call.<Long>getArgument(1)) {
                return false;
            }
            rows.put(value.id(), value);
            return true;
        });
        when(store.pending(anyInt())).thenAnswer(call -> rows.values().stream().filter(value -> value.state() == CompanionRequest.State.ACCEPTED
                || value.state() == CompanionRequest.State.EXECUTING).limit(call.<Integer>getArgument(0)).toList());
        when(store.awaitingPublication(any(), anyLong(), anyInt())).thenAnswer(call -> rows.values().stream()
                .filter(value -> value.revision() > value.cloudRevision() || value.protectedOutcome() && value.cloudLeaseExpiresAt() < call.<Long>getArgument(1))
                .limit(call.<Integer>getArgument(2)).toList());
        when(store.countActive()).thenAnswer(_ -> rows.values().stream().filter(value -> value.state() == CompanionRequest.State.ACCEPTED
                || value.state() == CompanionRequest.State.EXECUTING).count());
        doAnswer(call -> {
            call.<Runnable>getArgument(0).run();
            return null;
        }).when(executor).execute(any());
    }

    static byte[] fixture(String name)
            throws Exception
    {
        return Files.readAllBytes(Path.of(System.getProperty("basedir"), "../../apple/Packages/ShiftingSync/Tests/ShiftingSyncTests/Fixtures", name));
    }

    static SignedRequest golden()
            throws Exception
    {
        return MAPPER.readValue(fixture("remote-request.json"), SignedRequest.class);
    }

    static SignedRequest signed(Request request)
            throws Exception
    {
        byte[] payload = MAPPER.writeValueAsBytes(new Authorization(1, INVITE, Base64.getEncoder().encodeToString(MAPPER.writeValueAsBytes(request))));
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        Signature signer = Signature.getInstance("SHA256withECDSA");
        ECPrivateKeySpec key = new ECPrivateKeySpec(new BigInteger("11".repeat(32), 16), parameters.getParameterSpec(ECParameterSpec.class));
        signer.initSign(KeyFactory.getInstance("EC").generatePrivate(key));
        signer.update("Shifting.remoteRequest.v1\n".getBytes(StandardCharsets.UTF_8));
        signer.update(payload);
        return new SignedRequest(Base64.getEncoder().encodeToString(payload), Base64.getEncoder().encodeToString(signer.sign()));
    }
}
