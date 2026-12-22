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
import com.google.common.collect.Iterators;
import com.google.common.net.HostAndPort;
import io.github.shiftinglabs.shifting.remote.server.Devices.Code;
import io.github.shiftinglabs.shifting.remote.server.Devices.NoCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.util.Objects.requireNonNull;

/**
 * Signing in on the server's own page, while sign-up is open. Shifting opens {@code /sign-in} with its key's hash; the person picks
 * their Google account; Google's answer comes back to {@code /sign-in/google}, and the page hands Shifting a code for that key in
 * a {@code shifting://join} link, as an invite's. With it, Shifting makes the person's account, or asks to join it.
 */
@Controller
public class SignInController
{
    private static final Pattern KEY_HASH = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final ImmutableSet<String> LOOPBACK = ImmutableSet.of("localhost", "127.0.0.1", "::1");
    private static final MediaType HTML = MediaType.parseMediaType("text/html;charset=UTF-8");

    private final RemoteServerProperties properties;
    private final Devices devices;
    private final GoogleSignIn google;
    private final Limits limits;
    private final SecureRandom random = new SecureRandom();
    /** Sign-ins while the person picks their Google account, by their state: each comes back once, within 10 minutes. */
    private final Cache<String, Started> started = CacheBuilder.newBuilder().expireAfterWrite(Duration.ofMinutes(10)).maximumSize(10_000).build();

    public SignInController(RemoteServerProperties properties, Devices devices, GoogleSignIn google, Limits limits)
    {
        this.properties = requireNonNull(properties, "properties is null");
        this.devices = requireNonNull(devices, "devices is null");
        this.google = requireNonNull(google, "google is null");
        this.limits = requireNonNull(limits, "limits is null");
    }

    /** A sign-in under way: the hash of the key it's for, and its PKCE verifier. */
    private record Started(String keyHash, String verifier) {}

    @GetMapping("/sign-in")
    public ResponseEntity<String> start(@RequestParam(name = "key", defaultValue = "") String keyHash, HttpServletRequest request)
    {
        if (!properties.anyoneMaySignUp()) {
            return ResponseEntity.notFound().build();
        }
        if (!KEY_HASH.matcher(keyHash).matches()) {
            return page(HttpStatus.BAD_REQUEST, SignInPage.ended());
        }
        if (!limits.maySignIn(address(request))) {
            return page(HttpStatus.TOO_MANY_REQUESTS, SignInPage.tooMany());
        }
        String state = randomText();
        String verifier = randomText();
        started.put(state, new Started(keyHash, verifier));
        return ResponseEntity.status(HttpStatus.FOUND).location(google.page(state, sha256(verifier), returnAddress())).build();
    }

    @GetMapping("/sign-in/google")
    public ResponseEntity<String> google(@RequestParam("state") Optional<String> state, @RequestParam("code") Optional<String> code)
    {
        if (!properties.anyoneMaySignUp()) {
            return ResponseEntity.notFound().build();
        }
        Optional<Started> signIn = state.map(started::getIfPresent);
        state.ifPresent(started::invalidate);
        if (signIn.isEmpty()) {
            return page(HttpStatus.BAD_REQUEST, SignInPage.ended());
        }
        String again = "/sign-in?key=" + signIn.get().keyHash();
        // Google comes back without a code when the person cancels.
        if (code.isEmpty()) {
            return page(HttpStatus.OK, SignInPage.cancelled(again));
        }
        Optional<String> email = google.email(code.get(), signIn.get().verifier(), returnAddress());
        if (email.isEmpty()) {
            return page(HttpStatus.BAD_GATEWAY, SignInPage.unconfirmed(again));
        }
        return switch (devices.signIn(email.get(), signIn.get().keyHash())) {
            case Code(String made) -> page(HttpStatus.OK, SignInPage.signedIn(email.get(), "shifting://join?server=" + properties.host() + "&invite=" + made));
            case NoCode.SIGN_UP_FULL -> page(HttpStatus.OK, SignInPage.full());
            case NoCode.SUSPENDED -> page(HttpStatus.OK, SignInPage.blocked(email.get()));
        };
    }

    /** Where the request comes from; behind the proxy, the address it forwards. */
    private Optional<String> address(HttpServletRequest request)
    {
        if (!properties.behindProxy()) {
            return Optional.of(request.getRemoteAddr());
        }
        return Limits.forwarded(ImmutableList.copyOf(Iterators.forEnumeration(request.getHeaders("X-Forwarded-For"))));
    }

    /** Where Google sends the person back: this server's own address, over HTTPS unless it's this computer's. */
    private String returnAddress()
    {
        boolean loopback = LOOPBACK.contains(HostAndPort.fromString(properties.host()).getHost());
        return (loopback ? "http://" : "https://") + properties.host() + "/sign-in/google";
    }

    private static ResponseEntity<String> page(HttpStatus status, SignInPage page)
    {
        return ResponseEntity.status(status).contentType(HTML).cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer").body(page.html());
    }

    /** 32 random bytes in base64url: a state, or a PKCE verifier. */
    private String randomText()
    {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** A PKCE challenge: the verifier's SHA-256 in base64url. */
    private static String sha256(String verifier)
    {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(US_ASCII)));
        }
        catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
