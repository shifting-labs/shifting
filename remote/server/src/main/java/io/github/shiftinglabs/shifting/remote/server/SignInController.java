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
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Iterators;
import com.google.common.net.HostAndPort;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.server.Devices.Code;
import io.github.shiftinglabs.shifting.remote.server.Devices.NoCode;
import io.github.shiftinglabs.shifting.remote.server.RemoteServerProperties.Signup;
import io.github.shiftinglabs.shifting.remote.server.SignInProvider.SignedIn;
import io.github.shiftinglabs.shifting.remote.server.entity.InviteCodeEntity;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;

import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.util.Objects.requireNonNull;

/**
 * Signing in on the server's own page, where people sign up with an invite code or openly. Shifting opens {@code /sign-in} with its
 * key's hash; the person picks Google or GitHub, and their account there; the answer comes back to {@code /sign-in/google} or
 * {@code /sign-in/github}, and the page hands Shifting a code for that key in a {@code shifting://join} link, as an invite's. With it,
 * Shifting makes the person's account, or asks to join it. An invite code's link, {@code /invite/<code>}, leaves the code in the
 * browser for when that happens; someone new who comes without one types it at {@code /sign-in/code}. Whoever came in with Google says
 * who they are on GitHub by {@code /sign-in/name}, which hands their Mac a code of its own.
 */
@Controller
public class SignInController
{
    private static final Pattern HASH = Pattern.compile("[A-Za-z0-9_-]{43}");
    /** An invite code as people type it: in either case, with or without its hyphens. */
    private static final Pattern INVITE_CODE = Pattern.compile("([A-Z2-9]{4})[\\s-]*([A-Z2-9]{4})[\\s-]*([A-Z2-9]{4})[\\s-]*([A-Z2-9]{4})");
    /** Holds an invite code from its link until its person signs in, in the same browser. */
    private static final String INVITE_COOKIE = "invite";
    private static final ImmutableSet<String> LOOPBACK = ImmutableSet.of("localhost", "127.0.0.1", "::1");
    private static final MediaType HTML = MediaType.parseMediaType("text/html;charset=UTF-8");
    /** What a page may load: its own style and script, which are in it, and nothing from anywhere. */
    private static final String ONLY_ITSELF = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; form-action 'self'; "
            + "base-uri 'none'; frame-ancestors 'none'";

    private final RemoteServerProperties properties;
    private final Devices devices;
    private final GitHubSignIn github;
    /** Those this server is registered with, by their name in addresses. */
    private final ImmutableMap<String, SignInProvider> providers;
    private final Limits limits;
    private final SecureRandom random = new SecureRandom();
    /** Sign-ins while the person picks their account, by their state: each comes back once, within 10 minutes. */
    private final Cache<String, Started> started = CacheBuilder.newBuilder().expireAfterWrite(Duration.ofMinutes(10)).maximumSize(10_000).build();
    /** People who signed in and still need an invite code, by the state their page sends with it, for as long. */
    private final Cache<String, Newcomer> newcomers = CacheBuilder.newBuilder().expireAfterWrite(Duration.ofMinutes(10)).maximumSize(10_000).build();

    public SignInController(RemoteServerProperties properties, Devices devices, GoogleSignIn google, GitHubSignIn github, Limits limits)
    {
        this.properties = requireNonNull(properties, "properties is null");
        this.devices = requireNonNull(devices, "devices is null");
        this.github = requireNonNull(github, "github is null");
        providers = Stream.of(google, github).filter(SignInProvider::isSetUp)
                .collect(toImmutableMap(provider -> provider.name().toLowerCase(Locale.ROOT), provider -> provider));
        this.limits = requireNonNull(limits, "limits is null");
    }

    /**
     * A sign-in under way: whom it's with, the hash of the key it's for, and its PKCE verifier. {@code names} when a Mac that's in
     * already only asks who its person is on GitHub: then the hash is of that Mac's secret.
     */
    private record Started(String with, String hash, String verifier, boolean names)
    {
        /** Where it starts anew. */
        String again()
        {
            return (names ? "/sign-in/name?for=" : "/sign-in?key=") + hash;
        }
    }

    /** Someone without an account here who signed in, for the key with this hash. */
    private record Newcomer(SignedIn person, String keyHash) {}

    /**
     * Where an invite code's link leads, which leaves the code in the browser while it makes an account.
     * ponytail: an iPad says it's a Mac, so it gets a Mac's page.
     */
    @GetMapping("/invite/{code}")
    public ResponseEntity<String> invited(@PathVariable("code") String typed, @RequestHeader(name = HttpHeaders.USER_AGENT, defaultValue = "") String browser)
    {
        if (!takesCodes()) {
            return ResponseEntity.notFound().build();
        }
        Optional<InviteCodeEntity> invite = inviteCode(typed).flatMap(devices::inviteCode);
        if (invite.isEmpty()) {
            return page(HttpStatus.NOT_FOUND, SignInPage.inviteUnknown());
        }
        if (invite.get().getUsedAt().isPresent()) {
            return page(HttpStatus.OK, SignInPage.inviteUsed(properties.host()));
        }
        String code = invite.get().getCode();
        Optional<GitHubUser> from = devices.inviter(invite.get());
        return keeping(code, browser.contains("Macintosh") ? SignInPage.invited(properties.host(), from, code, properties.download())
                : SignInPage.invitedElsewhere(properties.host(), from, code));
    }

    /**
     * Where a person picks whom to sign in with, and, once they have, the way there. Shifting names the invite code of a link someone
     * pasted into it; otherwise it's the one their browser kept.
     */
    @GetMapping("/sign-in")
    public ResponseEntity<String> start(@RequestParam(name = "key", defaultValue = "") String keyHash, @RequestParam(name = "with", defaultValue = "") String with,
            @RequestParam(name = "invite", defaultValue = "") String pasted, @CookieValue(INVITE_COOKIE) Optional<String> kept, HttpServletRequest request)
    {
        if (!properties.peopleSignIn()) {
            return ResponseEntity.notFound().build();
        }
        if (!HASH.matcher(keyHash).matches()) {
            return page(HttpStatus.BAD_REQUEST, SignInPage.ended());
        }
        Optional<SignInProvider> provider = Optional.ofNullable(providers.get(with));
        if (provider.isEmpty()) {
            Optional<String> ready = inviteCode(pasted).or(() -> kept).filter(code -> takesCodes()).flatMap(devices::inviteCode)
                    .filter(code -> code.getUsedAt().isEmpty()).map(InviteCodeEntity::getCode);
            SignInPage choose = SignInPage.choose(properties.host(), keyHash, providers, takesCodes(), ready, properties.privacy());
            return ready.map(code -> keeping(code, choose)).orElseGet(() -> page(HttpStatus.OK, choose));
        }
        return away(request, with, keyHash, false);
    }

    /** The way to GitHub for someone who's in with Google and says who they are there, for the Mac whose secret has this hash. */
    @GetMapping("/sign-in/name")
    public ResponseEntity<String> name(@RequestParam(name = "for", defaultValue = "") String secretHash, HttpServletRequest request)
    {
        if (!takesCodes() || !github.isSetUp()) {
            return ResponseEntity.notFound().build();
        }
        if (!HASH.matcher(secretHash).matches()) {
            return page(HttpStatus.BAD_REQUEST, SignInPage.ended());
        }
        return away(request, "github", secretHash, true);
    }

    /** Sends the browser to where its person picks their account, to come back by the state it takes along. */
    private ResponseEntity<String> away(HttpServletRequest request, String with, String hash, boolean names)
    {
        if (!limits.maySignIn(address(request))) {
            return page(HttpStatus.TOO_MANY_REQUESTS, SignInPage.tooMany());
        }
        String state = randomText();
        String verifier = randomText();
        started.put(state, new Started(with, hash, verifier, names));
        URI there = names ? github.userPage(state, sha256(verifier), returnAddress(with)) : providers.get(with).page(state, sha256(verifier), returnAddress(with));
        return ResponseEntity.status(HttpStatus.FOUND).location(there).build();
    }

    /** Where Google or GitHub sends the person back. */
    @GetMapping("/sign-in/{with}")
    public ResponseEntity<String> back(@PathVariable("with") String with, @RequestParam("state") Optional<String> state, @RequestParam("code") Optional<String> code,
            @CookieValue(INVITE_COOKIE) Optional<String> inviteCode)
    {
        Optional<SignInProvider> provider = Optional.ofNullable(providers.get(with));
        if (!properties.peopleSignIn() || provider.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        // A state comes back once, and only from where it was sent, so one provider's answer never passes for the other's.
        Optional<Started> signIn = state.map(started::getIfPresent).filter(found -> found.with().equals(with));
        state.ifPresent(started::invalidate);
        if (signIn.isEmpty()) {
            return page(HttpStatus.BAD_REQUEST, SignInPage.ended());
        }
        String again = signIn.get().again();
        // It comes back without a code when the person cancels.
        if (code.isEmpty()) {
            return page(HttpStatus.OK, SignInPage.cancelled(signIn.get().names(), again));
        }
        if (signIn.get().names()) {
            return named(code.get(), signIn.get());
        }
        Optional<SignedIn> person = provider.get().signedIn(code.get(), signIn.get().verifier(), returnAddress(with));
        if (person.isEmpty()) {
            return page(HttpStatus.BAD_GATEWAY, SignInPage.unconfirmed(provider.get(), again));
        }
        return signedIn(new Newcomer(person.get(), signIn.get().hash()), inviteCode, randomText(), Optional.empty());
    }

    /** What someone sees once GitHub said who they are, with the link that tells the Mac that asked: only its account says whether they can be. */
    private ResponseEntity<String> named(String code, Started asked)
    {
        Optional<GitHubUser> user = github.user(code, asked.verifier(), returnAddress(asked.with()));
        if (user.isEmpty()) {
            return page(HttpStatus.BAD_GATEWAY, SignInPage.unnamed(asked.again()));
        }
        String link = "shifting://github?server=" + properties.host() + "&code=" + devices.named(user.get(), asked.hash());
        return page(HttpStatus.OK, SignInPage.named(user.get().login(), devices.isHere(user.get()), link));
    }

    /** Someone new who came without an invite code that works types one. Opened by its address alone, the page says to sign in again. */
    @RequestMapping(path = "/sign-in/code", method = {RequestMethod.GET, RequestMethod.POST})
    public ResponseEntity<String> code(@RequestParam(name = "state", defaultValue = "") String state, @RequestParam(name = "code", defaultValue = "") String typed,
            HttpServletRequest request)
    {
        if (!takesCodes()) {
            return ResponseEntity.notFound().build();
        }
        Optional<Newcomer> newcomer = Optional.ofNullable(newcomers.getIfPresent(state));
        if (newcomer.isEmpty()) {
            return page(HttpStatus.BAD_REQUEST, SignInPage.ended());
        }
        if (!limits.maySignIn(address(request))) {
            return page(HttpStatus.TOO_MANY_REQUESTS, SignInPage.tooMany());
        }
        return signedIn(newcomer.get(), inviteCode(typed), state, Optional.of(typed));
    }

    /** What someone who signed in sees: that they did, with the link that tells Shifting, or why not. {@code typed} is the invite code they typed, if they did. */
    private ResponseEntity<String> signedIn(Newcomer newcomer, Optional<String> inviteCode, String state, Optional<String> typed)
    {
        String email = newcomer.person().email();
        newcomers.invalidate(state);
        return switch (devices.signIn(newcomer.person(), newcomer.keyHash(), inviteCode)) {
            case Code(String made) -> page(HttpStatus.OK, SignInPage.signedIn(email, "shifting://join?server=" + properties.host() + "&invite=" + made));
            case NoCode.NO_INVITE_CODE -> {
                newcomers.put(state, newcomer);
                yield page(HttpStatus.OK, SignInPage.askCode(email, state, typed));
            }
            case NoCode.SIGN_UP_FULL -> page(HttpStatus.OK, SignInPage.full());
            case NoCode.SUSPENDED -> page(HttpStatus.OK, SignInPage.blocked(email));
        };
    }

    /** The invite code in what a link or a person says, as it's kept. */
    private static Optional<String> inviteCode(String typed)
    {
        return Optional.of(INVITE_CODE.matcher(typed.strip().toUpperCase(Locale.ROOT))).filter(Matcher::matches).map(code -> code.replaceAll("$1-$2-$3-$4"));
    }

    private boolean takesCodes()
    {
        return properties.signup() == Signup.CODE;
    }

    /** Where the request comes from; behind the proxy, the address it forwards. */
    private Optional<String> address(HttpServletRequest request)
    {
        if (!properties.behindProxy()) {
            return Optional.of(request.getRemoteAddr());
        }
        return Limits.forwarded(ImmutableList.copyOf(Iterators.forEnumeration(request.getHeaders("X-Forwarded-For"))));
    }

    /** Where a provider sends the person back: this server's own address, over HTTPS unless it's this computer's. */
    private String returnAddress(String with)
    {
        return (isLoopback() ? "http://" : "https://") + properties.host() + "/sign-in/" + with;
    }

    private boolean isLoopback()
    {
        return LOOPBACK.contains(HostAndPort.fromString(properties.host()).getHost());
    }

    /** A page that leaves this invite code in the browser, for when the person comes back from signing in. */
    private ResponseEntity<String> keeping(String inviteCode, SignInPage page)
    {
        ResponseCookie kept = ResponseCookie.from(INVITE_COOKIE, inviteCode).path("/sign-in").maxAge(Duration.ofDays(30)).httpOnly(true).secure(!isLoopback())
                .sameSite("Lax").build();
        return answer(HttpStatus.OK).header(HttpHeaders.SET_COOKIE, kept.toString()).body(page.html());
    }

    private static ResponseEntity<String> page(HttpStatus status, SignInPage page)
    {
        return answer(status).body(page.html());
    }

    /**
     * Passed on as it is: a proxy such as Cloudflare's would otherwise hide the email in it, and add a script of its own. No other site
     * can show the page inside its own, and the page loads and sends nothing elsewhere.
     */
    private static ResponseEntity.BodyBuilder answer(HttpStatus status)
    {
        return ResponseEntity.status(status).contentType(HTML).cacheControl(CacheControl.noStore().noTransform()).header("Referrer-Policy", "no-referrer")
                .header("Content-Security-Policy", ONLY_ITSELF).header("X-Content-Type-Options", "nosniff");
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
