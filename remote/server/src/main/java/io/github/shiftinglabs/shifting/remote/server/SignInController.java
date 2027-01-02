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

import com.google.common.base.Splitter;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.net.HostAndPort;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.server.Devices.Code;
import io.github.shiftinglabs.shifting.remote.server.Devices.NoCode;
import io.github.shiftinglabs.shifting.remote.server.Devices.Registered;
import io.github.shiftinglabs.shifting.remote.server.RemoteServerProperties.Signup;
import io.github.shiftinglabs.shifting.remote.server.SignInPages.Page;
import io.github.shiftinglabs.shifting.remote.server.SignInPages.Refusal;
import io.github.shiftinglabs.shifting.remote.server.SignInProvider.SignedIn;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * Registering and signing in, on the server's own pages. Someone new makes their account at {@code /register}, with an invite code while a
 * new one takes it, before any device of theirs is here. Shifting opens {@code /sign-in} with its key's hash and a value of this one
 * sign-in's; the person picks Google or GitHub, and their account there; the answer comes back to {@code /sign-in/google} or
 * {@code /sign-in/github}, and the page hands Shifting a code for that key in a {@code shifting://join} link, as an invite's, with the value
 * back, which no link of anyone else's has. With the code, Shifting is the account's first device, or asks to join it. Where people chat by
 * their names on GitHub, someone new registers with GitHub alone. An account that Google opens has GitHub say who its person is by
 * {@code /sign-in/name}, which hands their Mac a code of its own.
 */
@Controller
public class SignInController
{
    private static final Pattern HASH = Pattern.compile("[A-Za-z0-9_-]{43}");
    /** What a Shifting opens these pages with: the hash of its key, and what the link to it has to bring back. */
    private static final Pattern ASKER = Pattern.compile(HASH + "\\." + HASH);
    /** An invite code as people type it: in either case, with or without its hyphens. */
    private static final Pattern INVITE_CODE = Pattern.compile("([A-Z2-9]{4})[\\s-]*([A-Z2-9]{4})[\\s-]*([A-Z2-9]{4})[\\s-]*([A-Z2-9]{4})");
    private static final Duration AT_MOST = Duration.ofMinutes(10);
    private static final ImmutableSet<String> LOOPBACK = ImmutableSet.of("localhost", "127.0.0.1", "::1");
    /** What a browser says of a request another site's page made. */
    private static final ImmutableSet<String> ELSEWHERE = ImmutableSet.of("cross-site", "same-site");
    private static final MediaType HTML = MediaType.parseMediaType("text/html;charset=UTF-8");

    private final RemoteServerProperties properties;
    private final Devices devices;
    private final ServerSocket socket;
    private final GitHubSignIn github;
    /** Those this server is registered with, by their name in addresses. */
    private final ImmutableMap<String, SignInProvider> providers;
    /** Those someone new registers with: GitHub alone where it names people in chat, so nobody uses up a code for an account that can't chat. */
    private final ImmutableMap<String, SignInProvider> registersWith;
    private final SignInPages pages;
    private final Limits limits;
    /** Tells the browser someone signs in or registers in from every other. Its name keeps any other site, one under this one's name too, from writing it. */
    private final String cookie;
    private final SecureRandom random = new SecureRandom();
    /** Sign-ins while the person picks their account, by their state: each comes back once, within {@link #AT_MOST}. */
    private final Cache<String, Started> started = CacheBuilder.newBuilder().expireAfterWrite(AT_MOST).maximumSize(10_000).build();
    /** Who just registered, by the browser they did in, for as long. */
    private final Cache<String, Registering> registering = CacheBuilder.newBuilder().expireAfterWrite(AT_MOST).maximumSize(10_000).build();

    public SignInController(RemoteServerProperties properties, Devices devices, ServerSocket socket, GoogleSignIn google, GitHubSignIn github, Limits limits)
    {
        this.properties = requireNonNull(properties, "properties is null");
        this.devices = requireNonNull(devices, "devices is null");
        this.socket = requireNonNull(socket, "socket is null");
        this.github = requireNonNull(github, "github is null");
        providers = Stream.of(github, google).filter(SignInProvider::isSetUp)
                .collect(toImmutableMap(provider -> provider.name().toLowerCase(Locale.ROOT), provider -> provider));
        registersWith = namesByGitHub() ? ImmutableMap.of("github", github) : providers;
        pages = new SignInPages(properties, providers, registersWith);
        this.limits = requireNonNull(limits, "limits is null");
        cookie = (isLoopback() ? "" : "__Host-") + "register";
    }

    /** A sign-in under way: whom it's with, its PKCE verifier, the only browser it may come back in, and what for. */
    private record Started(String with, String verifier, String browser, Purpose purpose) {}

    private sealed interface Purpose
            permits SignIn, Register, NameForMac
    {
        /** Where it starts anew. */
        String again();

        /** What came of it when the person cancels. */
        String cancelled();
    }

    /** For the {@link #ASKER Shifting} that asked; empty on the website, which only leads whoever has an account on to the app. */
    private record SignIn(String asker)
            implements Purpose
    {
        @Override
        public String again()
        {
            return asker.isEmpty() ? "/sign-in" : "/sign-in?key=" + asker;
        }

        @Override
        public String cancelled()
        {
            return "You’re not signed in";
        }
    }

    /** To make an account with this invite code; and then for the Shifting that led here, if one did. */
    private record Register(Optional<String> inviteCode, String asker)
            implements Purpose
    {
        @Override
        public String again()
        {
            return asker.isEmpty() ? "/register" : "/register?key=" + asker;
        }

        @Override
        public String cancelled()
        {
            return "No account was made";
        }
    }

    /** So that the person of a Mac that's in already is somebody on GitHub: the hash is of that Mac's secret. */
    private record NameForMac(String secretHash)
            implements Purpose
    {
        @Override
        public String again()
        {
            return "/sign-in/name?for=" + secretHash;
        }

        @Override
        public String cancelled()
        {
            return "GitHub isn’t connected";
        }
    }

    /** Whose account is ready, whether it was made just now, and what goes on from here: an invite code left, and the Shifting that led here. */
    private record Registering(SignedIn person, Registered account, boolean codeLeft, String asker) {}

    /** Where someone new makes an account: from the website, or from the sign-in page a Shifting opened. */
    @GetMapping("/register")
    public ResponseEntity<String> register(@RequestParam(name = "key", defaultValue = "") String asker, HttpServletRequest request)
    {
        if (!properties.peopleSignIn()) {
            return ResponseEntity.notFound().build();
        }
        return isAsker(asker) ? registerPage(HttpStatus.OK, asker, "", Optional.empty(), request) : page(HttpStatus.BAD_REQUEST, pages.ended());
    }

    /**
     * The way to Google or GitHub for someone who makes an account, once their invite code is one that works. Only this server's own page may send them.
     * The form itself is read last: until all of it has come it keeps a thread, so a page that isn't here or someone who sends too many gets no further.
     */
    @PostMapping("/register")
    public ResponseEntity<String> register(HttpServletRequest request)
    {
        if (!properties.peopleSignIn()) {
            return ResponseEntity.notFound().build();
        }
        // What another site filled in shows nowhere: with a code of its own, the first friend of whoever goes on would be a stranger.
        if (!isOurs(request)) {
            return registerPage(HttpStatus.FORBIDDEN, "", "", Optional.of(Refusal.NOT_OURS), request);
        }
        if (!limits.maySignIn(limits.address(request))) {
            return registerPage(HttpStatus.TOO_MANY_REQUESTS, "", "", Optional.of(Refusal.TOO_MANY), request);
        }
        String with = filled(request, "with");
        String typed = filled(request, "code");
        String asker = filled(request, "key");
        if (!registersWith.containsKey(with) || !isAsker(asker)) {
            return registerPage(HttpStatus.FORBIDDEN, "", "", Optional.of(Refusal.NOT_OURS), request);
        }
        Optional<String> code = inviteCode(typed);
        Optional<Refusal> refusal = typed.isBlank() && takesCodes() ? Optional.of(Refusal.NO_CODE) : devices.mayRegister(code).map(SignInController::refusal);
        if (refusal.isPresent()) {
            return registerPage(HttpStatus.OK, asker, typed, refusal, request);
        }
        // Another cookie each time: of two people who register in one browser, neither goes on in the other's account.
        return toProvider(with, new Register(code, asker), randomText());
    }

    /** On to Google or GitHub, where the person picks their account, to come back by the state that goes along, and with the cookie of this browser. */
    private ResponseEntity<String> toProvider(String with, Purpose purpose, String browser)
    {
        String state = randomText();
        String verifier = randomText();
        started.put(state, new Started(with, verifier, browser, purpose));
        URI there = purpose instanceof NameForMac ? github.userPage(state, sha256(verifier), returnAddress(with))
                : providers.get(with).page(state, sha256(verifier), returnAddress(with));
        ResponseCookie kept = ResponseCookie.from(cookie, browser).path("/").maxAge(AT_MOST).httpOnly(true).secure(!isLoopback()).sameSite("Lax").build();
        return ResponseEntity.status(HttpStatus.SEE_OTHER).location(there).cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer").header(HttpHeaders.SET_COOKIE, kept.toString()).build();
    }

    /** Where registering ends: back in the Shifting that led here, or on the way to getting it. */
    @GetMapping("/register/done")
    public ResponseEntity<String> registered(HttpServletRequest request)
    {
        if (!properties.peopleSignIn()) {
            return ResponseEntity.notFound().build();
        }
        Optional<Registering> who = registering(request);
        if (who.filter(found -> !found.asker().isEmpty()).isPresent()) {
            // Each time it makes another code, so it counts as signing in does.
            return limits.maySignIn(limits.address(request)) ? signedIn(who.get().person(), who.get().asker(), who.map(Registering::account), request)
                    : page(HttpStatus.TOO_MANY_REQUESTS, pages.tooMany());
        }
        return page(HttpStatus.OK, pages.ready(who.flatMap(found -> devices.goesBy(found.account())),
                who.filter(found -> found.account().made()).isPresent(), who.filter(Registering::codeLeft).isPresent(), isOnMac(request)));
    }

    /** Where a person picks whom to sign in with, and, once they have, the way there. */
    @GetMapping("/sign-in")
    public ResponseEntity<String> start(@RequestParam(name = "key", defaultValue = "") String asker, @RequestParam(name = "with", defaultValue = "") String with,
            HttpServletRequest request)
    {
        if (!properties.peopleSignIn()) {
            return ResponseEntity.notFound().build();
        }
        if (!isAsker(asker)) {
            return page(HttpStatus.BAD_REQUEST, pages.ended());
        }
        return providers.containsKey(with) ? limited(request, with, new SignIn(asker)) : page(HttpStatus.OK, pages.choose(asker));
    }

    /** The way to GitHub for someone who's in with Google and says who they are there, for the Mac whose secret has this hash. */
    @GetMapping("/sign-in/name")
    public ResponseEntity<String> name(@RequestParam(name = "for", defaultValue = "") String secretHash, HttpServletRequest request)
    {
        if (!namesByGitHub()) {
            return ResponseEntity.notFound().build();
        }
        if (!HASH.matcher(secretHash).matches()) {
            return page(HttpStatus.BAD_REQUEST, pages.ended());
        }
        return limited(request, "github", new NameForMac(secretHash));
    }

    /**
     * The way there, unless this network took too many. Another site's page doesn't lead there at all: it could start one after the other in
     * the background of someone's browser, until none is left for them.
     */
    private ResponseEntity<String> limited(HttpServletRequest request, String with, Purpose purpose)
    {
        if (ELSEWHERE.contains(Optional.ofNullable(request.getHeader("Sec-Fetch-Site")).orElse(""))) {
            return page(HttpStatus.BAD_REQUEST, pages.ended());
        }
        return limits.maySignIn(limits.address(request)) ? toProvider(with, purpose, browser(request).orElseGet(this::randomText))
                : page(HttpStatus.TOO_MANY_REQUESTS, pages.tooMany());
    }

    /** Where Google or GitHub sends the person back. */
    @GetMapping("/sign-in/{with}")
    public ResponseEntity<String> back(@PathVariable("with") String with, @RequestParam("state") Optional<String> state, @RequestParam("code") Optional<String> code,
            HttpServletRequest request)
    {
        SignInProvider provider = providers.get(with);
        if (!properties.peopleSignIn() || provider == null) {
            return ResponseEntity.notFound().build();
        }
        // A state comes back once, only from where it was sent, so one provider's answer never passes for the other's, and only in the browser it began
        // in: a stranger's would put someone into the stranger's account, or use up what their network may have turned down.
        Optional<Started> signIn = state.map(started.asMap()::remove).filter(found -> found.with().equals(with) && browser(request).filter(found.browser()::equals).isPresent());
        if (signIn.isEmpty()) {
            return page(HttpStatus.BAD_REQUEST, pages.ended());
        }
        Purpose purpose = signIn.get().purpose();
        // It comes back without a code when the person cancels.
        if (code.isEmpty()) {
            return page(HttpStatus.OK, pages.cancelled(purpose.cancelled(), purpose.again()));
        }
        if (!limits.mayAskAbout(limits.address(request))) {
            return page(HttpStatus.TOO_MANY_REQUESTS, pages.tooMany());
        }
        if (purpose instanceof NameForMac(String secretHash)) {
            Optional<GitHubUser> user = github.user(code.get(), signIn.get().verifier(), returnAddress(with));
            user.ifPresent(_ -> limits.vouchedFor(limits.address(request)));
            return user.map(found -> named(found, secretHash)).orElseGet(() -> page(HttpStatus.BAD_GATEWAY, pages.unnamed(purpose.again())));
        }
        Optional<SignedIn> person = provider.signedIn(code.get(), signIn.get().verifier(), returnAddress(with));
        if (person.isEmpty()) {
            return page(HttpStatus.BAD_GATEWAY, pages.unconfirmed(provider, purpose.again()));
        }
        limits.vouchedFor(limits.address(request));
        return purpose instanceof Register registers ? register(person.get(), registers, request) : signedIn(person.get(), ((SignIn) purpose).asker(), Optional.empty(), request);
    }

    /** Someone who came back from registering has an account from now on, or had one: on they go. */
    private ResponseEntity<String> register(SignedIn person, Register registers, HttpServletRequest request)
    {
        return switch (devices.register(person, registers.inviteCode())) {
            case Registered account -> {
                if (account.made()) {
                    socket.registered(account.accountId());
                }
                registering.put(browser(request).orElseThrow(), new Registering(person, account, !account.made() && registers.inviteCode().isPresent(), registers.asker()));
                yield to("/register/done");
            }
            case NoCode.SUSPENDED -> page(HttpStatus.OK, pages.blocked(person.email()));
            case NoCode.OTHER_SIGN_IN -> page(HttpStatus.OK, pages.otherSignIn(person, registers.asker()));
            case NoCode why -> registerPage(HttpStatus.OK, registers.asker(), registers.inviteCode().orElse(""), Optional.of(refusal(why)), request);
        };
    }

    /** What someone sees once GitHub said who they are, with the link that tells the Mac that asked: only its account says whether they can be. */
    private ResponseEntity<String> named(GitHubUser user, String secretHash)
    {
        return page(HttpStatus.OK, pages.named(user.login(), devices.isHere(user), "shifting://github?server=" + properties.host() + "&code=" + devices.named(user, secretHash)));
    }

    /** What someone who signed in sees: that they did, with the link that tells the Shifting that asked, or without one the way to it, or why not. */
    private ResponseEntity<String> signedIn(SignedIn person, String asker, Optional<Registered> registered, HttpServletRequest request)
    {
        List<String> asked = Splitter.on('.').splitToList(asker);
        return switch (devices.signIn(person, asked.getFirst(), registered)) {
            case Code found when asker.isEmpty() -> page(HttpStatus.OK, pages.ready(Optional.of(found.who()), false, false, isOnMac(request)));
            case Code found -> page(HttpStatus.OK, pages.signedIn(found.who(), found.nextDevice(),
                    "shifting://join?server=" + properties.host() + "&invite=" + found.code() + "&state=" + asked.getLast()));
            case NoCode.SIGN_UP_FULL -> page(HttpStatus.OK, pages.full());
            case NoCode.ENDED -> page(HttpStatus.OK, pages.ended());
            case NoCode.SUSPENDED -> page(HttpStatus.OK, pages.blocked(person.email()));
            case NoCode.OTHER_SIGN_IN -> page(HttpStatus.OK, pages.otherSignIn(person, asker));
            case NoCode _ -> page(HttpStatus.OK, pages.newHere(person.email(), asker));
        };
    }

    /** The page to register on, as someone finds it first, or saying why they're still there. */
    private ResponseEntity<String> registerPage(HttpStatus status, String asker, String typed, Optional<Refusal> refusal, HttpServletRequest request)
    {
        return page(status, pages.register(asker, typed, refusal, isOnMac(request)), registersWith.values());
    }

    private static Refusal refusal(NoCode why)
    {
        return switch (why) {
            case SIGN_UP_FULL -> Refusal.FULL;
            case CODE_USED -> Refusal.USED_CODE;
            case NO_INVITE_CODE, OTHER_SIGN_IN, SUSPENDED, ENDED -> Refusal.UNKNOWN_CODE;
        };
    }

    private static String filled(HttpServletRequest request, String field)
    {
        return Optional.ofNullable(request.getParameter(field)).orElse("");
    }

    /** The invite code in what a person says, as it's kept. */
    private static Optional<String> inviteCode(String typed)
    {
        return Optional.of(INVITE_CODE.matcher(typed.strip().toUpperCase(Locale.ROOT))).filter(Matcher::matches).map(code -> code.replaceAll("$1-$2-$3-$4"));
    }

    private boolean takesCodes()
    {
        return properties.signup() == Signup.CODE;
    }

    /** Whether people chat here by the names GitHub itself says they have. */
    private boolean namesByGitHub()
    {
        return takesCodes() && github.isSetUp();
    }

    /** What a Shifting asks with, or nothing where none led here. */
    private static boolean isAsker(String asker)
    {
        return asker.isEmpty() || ASKER.matcher(asker).matches();
    }

    /** Whether this server's own page sent the form. A browser says so itself, whatever another site's page does; an old one names the site it's from. */
    private boolean isOurs(HttpServletRequest request)
    {
        String from = request.getHeader("Sec-Fetch-Site");
        return from == null ? address().equals(request.getHeader(HttpHeaders.ORIGIN)) : from.equals("same-origin");
    }

    /** ponytail: an iPad says it's a Mac, so it gets a Mac's page. */
    private static boolean isOnMac(HttpServletRequest request)
    {
        return Optional.ofNullable(request.getHeader(HttpHeaders.USER_AGENT)).orElse("").contains("Macintosh");
    }

    /** What the browser a request comes from is known by, once someone goes on to Google or GitHub in it. */
    private Optional<String> browser(HttpServletRequest request)
    {
        return Stream.of(Optional.ofNullable(request.getCookies()).orElse(new Cookie[0])).filter(kept -> kept.getName().equals(cookie)).map(Cookie::getValue)
                .filter(value -> HASH.matcher(value).matches()).findFirst();
    }

    private Optional<Registering> registering(HttpServletRequest request)
    {
        return browser(request).map(registering::getIfPresent);
    }

    /** This server's own address, over HTTPS unless it's this computer's. */
    private String address()
    {
        return (isLoopback() ? "http://" : "https://") + properties.host();
    }

    /** Where a provider sends the person back. */
    private String returnAddress(String with)
    {
        return address() + "/sign-in/" + with;
    }

    private boolean isLoopback()
    {
        return LOOPBACK.contains(HostAndPort.fromString(properties.host()).getHost());
    }

    /** On to another page of this server's. */
    private static ResponseEntity<String> to(String page)
    {
        return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create(page)).cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer").build();
    }

    private static ResponseEntity<String> page(HttpStatus status, Page page)
    {
        return page(status, page, ImmutableList.of());
    }

    /**
     * Passed on as it is: a proxy such as Cloudflare's would otherwise hide the email in it, and add a script of its own. No other site can
     * show the page inside its own; it runs its own script alone, loads nothing from elsewhere, and its form leads nowhere but here and to
     * these providers, as a browser follows it there too.
     */
    private static ResponseEntity<String> page(HttpStatus status, Page page, Collection<SignInProvider> leadsTo)
    {
        String form = leadsTo.stream().map(provider -> " " + provider.site()).collect(joining());
        String policy = "default-src 'none'; style-src 'unsafe-inline'; font-src 'self'; img-src data:; form-action 'self'" + form + "; base-uri 'none'; frame-ancestors 'none'"
                + page.script().map(script -> "; script-src 'sha256-" + Base64.getEncoder().encodeToString(hashed(script.getBytes(UTF_8))) + "'").orElse("");
        return ResponseEntity.status(status).contentType(HTML).cacheControl(CacheControl.noStore().noTransform()).header("Referrer-Policy", "same-origin")
                .header("Content-Security-Policy", policy).header("X-Content-Type-Options", "nosniff").body(page.html());
    }

    /** 32 random bytes in base64url: a state, a PKCE verifier, or a browser's own. */
    private String randomText()
    {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** A PKCE challenge: the verifier's SHA-256 in base64url. */
    private static String sha256(String verifier)
    {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hashed(verifier.getBytes(UTF_8)));
    }

    private static byte[] hashed(byte[] bytes)
    {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        }
        catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
