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

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Catalog;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Circle;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Workspace;
import io.github.shiftinglabs.shifting.app.companion.CompanionSignIns.JiraSignIn;
import io.github.shiftinglabs.shifting.app.companion.CompanionSignIns.JiraSite;
import io.github.shiftinglabs.shifting.app.companion.CompanionSignIns.SignIn;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnectionService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccount;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.store.JiraConnectionStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraConnections;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import org.junit.jupiter.api.Test;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestCompanionSignIns
{
    private static final String REQUEST = "6f0c43c4-8d0f-4a51-9d64-0b6f3a2f1c11";

    private final CompanionCatalogService catalog = mock(CompanionCatalogService.class);
    private final HostingConnectionService connections = mock(HostingConnectionService.class);
    private final JiraConnections jira = mock(JiraConnections.class);
    private final JiraConnectionStore jiraCredentials = mock(JiraConnectionStore.class);

    @Test
    void derivesKeysWithRfc5869()
            throws Exception
    {
        byte[] key = CompanionSignIns.hkdf(HexFormat.of().parseHex("0b".repeat(22)), HexFormat.of().parseHex("000102030405060708090a0b0c"),
                HexFormat.of().parseHex("f0f1f2f3f4f5f6f7f8f9"));
        assertThat(HexFormat.of().formatHex(key)).isEqualTo("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf");
    }

    @Test
    void onlyTheAskingPhoneOpensItForThatRequest()
            throws Exception
    {
        KeyPair phone = phoneKey();
        String sealed = CompanionSignIns.seal((ECPublicKey) phone.getPublic(), REQUEST, "secret".getBytes(UTF_8));
        assertThat(new String(open(phone.getPrivate(), REQUEST, sealed), UTF_8)).isEqualTo("secret");
        assertThatThrownBy(() -> open(phone.getPrivate(), "another-request", sealed)).isInstanceOf(AEADBadTagException.class);
        assertThatThrownBy(() -> open(phoneKey().getPrivate(), REQUEST, sealed)).isInstanceOf(AEADBadTagException.class);
    }

    /** The phone opens the same fixture in Swift, so both sides agree on the format. */
    @Test
    void opensTheSharedFixture()
            throws Exception
    {
        JsonNode fixture = CompanionRequestsFixture.MAPPER.readTree(CompanionRequestsFixture.fixture("sign-in-seal.json"));
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        PrivateKey phone = KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(
                new BigInteger(1, Base64.getDecoder().decode(fixture.get("phoneKey").asText())), parameters.getParameterSpec(ECParameterSpec.class)));
        byte[] opened = open(phone, fixture.get("requestID").asText(), fixture.get("sealed").asText());
        assertThat(CompanionRequestsFixture.MAPPER.readTree(opened)).isEqualTo(fixture.get("signIns"));
    }

    @Test
    void handsOverEachWatchedAccountOnceAndSkipsSignedOutOnes()
            throws Exception
    {
        when(catalog.catalog()).thenReturn(new Catalog(1, 0, ImmutableList.of(workspace(Optional.of(7L)), workspace(Optional.of(7L)), workspace(Optional.empty())),
                ImmutableList.of(new Circle("circle", 9, "GITHUB", "github.com", "Team", ImmutableList.of(), ImmutableList.of(), Optional.empty())), false));
        HostingReadSession session = new HostingReadSession(7, "connected", new HostingAccess(HostingServer.GITHUB_COM, "gho_sample"));
        when(connections.readSession(7)).thenReturn(session);
        when(connections.account(session)).thenReturn(new HostingAccount(7, 1, "1", "sample-user"));
        when(connections.readSession(9)).thenThrow(new IllegalStateException("signed out"));
        KeyPair phone = phoneKey();
        CompanionSignIns signIns = new CompanionSignIns(catalog, connections, jira, jiraCredentials, CompanionRequestsFixture.MAPPER);

        String key = Base64.getEncoder().encodeToString(phone.getPublic().getEncoded());
        String sealed = signIns.seal(key, "GITHUB", REQUEST);

        assertThat(CompanionRequestsFixture.MAPPER.readValue(open(phone.getPrivate(), REQUEST, sealed), new TypeReference<List<SignIn>>() {}))
                .containsExactly(new SignIn("GITHUB", "github.com", "sample-user", "gho_sample"));
        // Another host's token is never read, let alone sent.
        clearInvocations(connections);
        assertThatThrownBy(() -> signIns.seal(key, "GITLAB", REQUEST))
                .isInstanceOf(CompanionCommandExecutor.Refused.class).hasMessageContaining("no GitLab sign-in");
        verifyNoInteractions(connections);
        when(connections.readSession(7)).thenThrow(new IllegalStateException("signed out"));
        assertThatThrownBy(() -> signIns.seal(key, "GITHUB", REQUEST))
                .isInstanceOf(CompanionCommandExecutor.Refused.class).hasMessageContaining("no GitHub sign-in");
    }

    @Test
    void handsOverEachConnectedJiraAccountWithWhatItSignsInWith()
            throws Exception
    {
        JiraDtos.Site site = new JiraDtos.Site("11111111-2222-3333-4444-555555555555", "Example", "https://example.atlassian.net");
        when(jira.list()).thenReturn(ImmutableList.of(jira("token", "connected", "api_token", Optional.of("dev@example.com"), Optional.empty(), site),
                jira("browser", "connected", "oauth", Optional.empty(), Optional.empty(), site),
                jira("copy", "connected", "oauth", Optional.empty(), Optional.of("browser"), site),
                jira("waiting", "pending", "oauth", Optional.empty(), Optional.empty(), site)));
        when(jiraCredentials.find("token")).thenReturn(Optional.of(new JiraConnectionStore.Connection("token", "https://example.atlassian.net", "api-token", "{}")));
        when(jiraCredentials.find("browser")).thenReturn(Optional.of(new JiraConnectionStore.Connection("browser", "https://jira-auth.example.com", "pairing-key", "{}")));
        KeyPair phone = phoneKey();
        CompanionSignIns signIns = new CompanionSignIns(catalog, connections, jira, jiraCredentials, CompanionRequestsFixture.MAPPER);
        String key = Base64.getEncoder().encodeToString(phone.getPublic().getEncoded());

        byte[] opened = open(phone.getPrivate(), REQUEST, signIns.seal(key, "JIRA", REQUEST));

        JiraSite sent = new JiraSite(site.id(), "Example", "https://example.atlassian.net");
        assertThat(CompanionRequestsFixture.MAPPER.readValue(opened, new TypeReference<List<JiraSignIn>>() {})).containsExactly(
                new JiraSignIn("token", "Sample User", Optional.of("dev@example.com"), Optional.empty(), "api-token", ImmutableList.of(sent)),
                new JiraSignIn("browser", "Sample User", Optional.empty(), Optional.of("https://jira-auth.example.com"), "pairing-key", ImmutableList.of(sent)));
        // The phone decodes these names.
        assertThat(CompanionRequestsFixture.MAPPER.readTree(opened).get(0).get("sites").get(0).has("cloudID")).isTrue();
        assertThat(CompanionRequestsFixture.MAPPER.readTree(opened).get(0).has("connectionID")).isTrue();
        verify(jiraCredentials, never()).find("copy");
        verify(jiraCredentials, never()).find("waiting");
        verifyNoInteractions(catalog, connections);

        clearInvocations(jiraCredentials);
        when(jira.list()).thenReturn(ImmutableList.of());
        assertThatThrownBy(() -> signIns.seal(key, "JIRA", REQUEST)).isInstanceOf(CompanionCommandExecutor.Refused.class).hasMessage("This Mac isn't signed in to Jira");
        verify(jiraCredentials, never()).find(anyString());
    }

    private static JiraDtos.Connection jira(String id, String state, String authType, Optional<String> email, Optional<String> duplicateOf, JiraDtos.Site site)
    {
        return new JiraDtos.Connection(id, state, ImmutableList.of(site), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of(new JiraDtos.Account("account-1", "Sample User", Optional.empty())), duplicateOf, authType, email);
    }

    private static Workspace workspace(Optional<Long> account)
    {
        return new Workspace("workspace", "App", "sample/app", true, account, Optional.empty(), "GITHUB", "github.com", Optional.empty(), Optional.empty());
    }

    private static KeyPair phoneKey()
            throws Exception
    {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    /** What the phone does: the first 91 bytes are the Mac's one-time key, then the nonce, then the ciphertext and tag. */
    private static byte[] open(PrivateKey phone, String requestId, String sealed)
            throws Exception
    {
        byte[] data = Base64.getDecoder().decode(sealed);
        byte[] macKey = Arrays.copyOf(data, 91);
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(phone);
        agreement.doPhase(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(macKey)), true);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(CompanionSignIns.hkdf(agreement.generateSecret(), macKey, ("Shifting.signIn.v1\n" + requestId).getBytes(UTF_8)), "AES"),
                new GCMParameterSpec(128, data, 91, 12));
        return cipher.doFinal(data, 103, data.length - 103);
    }
}
