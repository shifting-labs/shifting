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
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.primitives.Bytes;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Catalog;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnectionService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.core.store.JiraConnectionStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraConnections;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

/**
 * Hands this Mac's sign-ins on one host to one paired phone: for GitHub or GitLab, the accounts its watched repositories and Circles use;
 * for Jira, every connected account, so the phone reads tickets itself.
 * The tokens are sealed to the phone's one-time P-256 key: ECDH with a one-time Mac key, HKDF-SHA256 salted with the Mac key and
 * bound to the request, then AES-256-GCM. The result is base64 of the Mac key (X.509 DER), the 12-byte nonce, and the ciphertext with its tag.
 */
@Service
public class CompanionSignIns
{
    static final int MAX_SEALED = 8192;
    private static final int MAX_ACCOUNTS = 16;
    private static final String INFO = "Shifting.signIn.v1\n";
    private static final SecureRandom RANDOM = new SecureRandom();

    record SignIn(String provider, String serverHost, String login, String token) {}

    /**
     * One Jira account, under this Mac's connection ID, which a new ticket the phone asks for names.
     *
     * @param email an API token's account email; empty for a browser-made connection
     * @param broker the Jira sign-in service a browser-made connection asks for access tokens, with {@code token} as its key
     */
    record JiraSignIn(@JsonProperty("connectionID") String connectionId, String name, Optional<String> email, Optional<String> broker, String token,
            List<JiraSite> sites) {}

    record JiraSite(@JsonProperty("cloudID") String cloudId, String name, String url) {}

    private final CompanionCatalogService catalog;
    private final HostingConnectionService connections;
    private final JiraConnections jira;
    private final JiraConnectionStore jiraCredentials;
    private final ObjectMapper mapper;

    public CompanionSignIns(CompanionCatalogService catalog, HostingConnectionService connections, JiraConnections jira, JiraConnectionStore jiraCredentials,
            ObjectMapper mapper)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.connections = requireNonNull(connections, "connections is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.jiraCredentials = requireNonNull(jiraCredentials, "jiraCredentials is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
    }

    String seal(String phoneKey, String provider, String requestId)
    {
        return seal(phoneKey, requestId, "JIRA".equals(provider) ? jira() : hosting(provider));
    }

    private List<SignIn> hosting(String provider)
    {
        Catalog current = catalog.catalog();
        Set<Long> ids = new LinkedHashSet<>();
        // Accounts on other hosts are skipped before any token is read.
        current.workspaces().stream().filter(workspace -> workspace.provider().equals(provider)).forEach(workspace -> workspace.hostingAccountId().ifPresent(ids::add));
        current.circles().stream().filter(circle -> circle.provider().equals(provider)).forEach(circle -> ids.add(circle.hostingAccountId()));
        List<SignIn> signIns = new ArrayList<>();
        for (long id : ids) {
            if (signIns.size() == MAX_ACCOUNTS) {
                break;
            }
            try {
                HostingReadSession session = connections.readSession(id);
                if (!session.access().server().provider().name().equals(provider)) {
                    continue;
                }
                signIns.add(new SignIn(session.access().server().provider().name(), session.access().server().host(), connections.account(session).login(),
                        session.access().token()));
            }
            catch (RuntimeException signedOut) {
                // An account that is signed out, or whose CLI sign-in moved to another user, has nothing to hand over.
            }
        }
        if (signIns.isEmpty()) {
            throw new CompanionCommandExecutor.Refused("This Mac has no " + ("GITLAB".equals(provider) ? "GitLab" : "GitHub") + " sign-in for its watched repositories");
        }
        return signIns;
    }

    private List<JiraSignIn> jira()
    {
        List<JiraSignIn> signIns = new ArrayList<>();
        for (JiraDtos.Connection connection : jira.list()) {
            // A duplicate reaches the same sites as the one it copies.
            if (signIns.size() == MAX_ACCOUNTS || !connection.state().equals("connected") || connection.duplicateOf().isPresent()) {
                continue;
            }
            jiraCredentials.find(connection.id()).ifPresent(saved -> {
                boolean token = connection.authType().equals("api_token");
                List<JiraSite> sites = connection.sites().stream().limit(30).map(site -> new JiraSite(site.id(), site.name(), site.url()))
                        .collect(ImmutableList.toImmutableList());
                signIns.add(new JiraSignIn(connection.id(), connection.account().map(JiraDtos.Account::displayName).orElse("Jira"),
                        token ? connection.tokenEmail() : Optional.empty(), token ? Optional.empty() : Optional.of(saved.authUrl()), saved.credential(), sites));
            });
        }
        if (signIns.isEmpty()) {
            throw new CompanionCommandExecutor.Refused("This Mac isn't signed in to Jira");
        }
        return signIns;
    }

    private String seal(String phoneKey, String requestId, List<?> signIns)
    {
        String sealed;
        try {
            // The phone may spell the request ID in either case; both sides bind the lowercase form.
            sealed = seal(CompanionPairingService.publicKey(phoneKey), UUID.fromString(requestId).toString(), mapper.writeValueAsBytes(signIns));
        }
        catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Sign-ins could not be written", impossible);
        }
        if (sealed.length() > MAX_SEALED) {
            throw new CompanionCommandExecutor.Refused("This Mac has too many sign-ins to send at once");
        }
        return sealed;
    }

    static String seal(ECPublicKey phone, String requestId, byte[] plaintext)
    {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair once = generator.generateKeyPair();
            KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
            agreement.init(once.getPrivate());
            agreement.doPhase(phone, true);
            byte[] macKey = once.getPublic().getEncoded();
            byte[] nonce = new byte[12];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(hkdf(agreement.generateSecret(), macKey, (INFO + requestId).getBytes(UTF_8)), "AES"),
                    new GCMParameterSpec(128, nonce));
            return Base64.getEncoder().encodeToString(Bytes.concat(macKey, nonce, cipher.doFinal(plaintext)));
        }
        catch (GeneralSecurityException failed) {
            throw new IllegalStateException("Sign-ins could not be sealed", failed);
        }
    }

    /** RFC 5869 with SHA-256, one 32-byte block. */
    static byte[] hkdf(byte[] secret, byte[] salt, byte[] info)
            throws GeneralSecurityException
    {
        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(salt, "HmacSHA256"));
        hmac.init(new SecretKeySpec(hmac.doFinal(secret), "HmacSHA256"));
        hmac.update(info);
        hmac.update((byte) 1);
        return hmac.doFinal();
    }
}
