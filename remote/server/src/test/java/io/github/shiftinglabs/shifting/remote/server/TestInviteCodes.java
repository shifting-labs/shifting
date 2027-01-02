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
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.AccountDeleted;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Change;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Chat;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ConnectGitHub;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Decide;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.DeleteAccount;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.GitHubConnected;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Hello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Invitation;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.InviteCodes;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Leave;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.People;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Presence;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.StartOver;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import io.github.shiftinglabs.shifting.remote.server.Devices.Admitted;
import io.github.shiftinglabs.shifting.remote.server.Devices.Code;
import io.github.shiftinglabs.shifting.remote.server.Devices.NoCode;
import io.github.shiftinglabs.shifting.remote.server.Devices.Registered;
import io.github.shiftinglabs.shifting.remote.server.Devices.SignInAnswer;
import io.github.shiftinglabs.shifting.remote.server.SignInProvider.SignedIn;
import io.github.shiftinglabs.shifting.remote.server.TestOpenSignUp.StandInGoogle;
import io.github.shiftinglabs.shifting.remote.server.TestServerSocket.TestClock;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.remote.server.TestServerSocket.await;
import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/** Registering with an invite code: whoever has one that still works gets an account, and people there chat. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "shifting.server.host=" + TestServerSocket.HOST,
        "shifting.server.name=Shifting Harbor",
        "shifting.server.admin=" + TestServerSocket.ADMIN,
        "shifting.server.behind-proxy=true",
        "shifting.server.signup=code",
        "shifting.server.download=https://example.com/Shifting.dmg",
        "shifting.server.privacy=https://example.com/privacy.html",
        "shifting.server.chat-days=90",
        "shifting.server.body-timeout=2s",
        "shifting.server.google-client-id=google-client",
        "shifting.server.google-client-secret=secret",
        "shifting.server.github-client-id=github-client",
        "shifting.server.github-client-secret=secret",
        "shifting.server.tick=100"})
@Import(TestOpenSignUp.StandIns.class)
class TestInviteCodes
{
    private static final String JANE = "jane@example.com";
    private static final String SAM = "sam@example.com";
    /** What a Mac makes up when it asks who its person is on GitHub. */
    private static final String SECRET = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    private static final GitHubUser ADMIN_GITHUB = new GitHubUser(1001, "admin-example");
    private static final GitHubUser JANE_GITHUB = new GitHubUser(1002, "jane-example");
    private static final GitHubUser SAM_GITHUB = new GitHubUser(1003, "sam-example");
    private static final Pattern LINK = Pattern.compile("shifting://join\\?server=test\\.example&amp;invite=([A-Z2-9-]{19})&amp;state=" + TestDevice.STATE + "\"");
    /** What a browser says of a form one of this server's own pages sends. */
    private static final ImmutableList<String> OURS = ImmutableList.of("Sec-Fetch-Site", "same-origin");
    private static final String MAC = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7)";
    private static final Path DATA = folder();

    @LocalServerPort
    private int port;
    @Autowired
    private Devices devices;
    @Autowired
    private Presences presences;
    @Autowired
    private Commands commands;
    @Autowired
    private FilePasses passes;
    @Autowired
    private Chats chats;
    @Autowired
    private StandInGoogle google;
    @Autowired
    private TestClock clock;
    @Autowired
    private AccountRepository accounts;
    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry)
    {
        registry.add("SHIFTING_SERVER_DATA", DATA::toString);
    }

    @BeforeEach
    void empty()
    {
        jdbc.queryForList("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'", String.class)
                .forEach(table -> jdbc.update("DELETE FROM " + table));
        google.onGitHub.set(null);
        clock.ahead.set(0);
    }

    @Test
    void aCodeMakesOneAccount()
            throws Exception
    {
        List<String> codes = codes(2);
        // Two go off to sign in with the same code: it's whoever comes back first who has the account.
        Browser jane = new Browser(JANE);
        Browser sam = new Browser(SAM);
        String janes = jane.leaves("github", codes.getFirst());
        String sams = sam.leaves("github", codes.getFirst());
        HttpResponse<String> done = jane.back("github", janes);
        assertThat(done.headers().firstValue("Location")).hasValue("/register/done");
        assertThat(done.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(done.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
        assertThat(sam.back("github", sams).body()).contains("This code was used already. Each code makes one account.", "Was it you? <a href=\"/sign-in\">Sign in</a>")
                .doesNotContain(JANE);
        assertThat(accounts.findAll()).extracting(AccountEntity::getEmail).containsExactly(JANE);
        assertThat(run("codes")).contains(codes.getFirst() + "  used by jane@example.com ").contains(codes.getLast() + "  open");

        // It's there before any device of hers, and then needs no code: the first one gets in, the next one asks it.
        assertThat(devices.people().people()).singleElement().satisfies(person -> assertThat(person.devices()).isEmpty());
        TestDevice first = new TestDevice().speaksChat();
        Code signedIn = (Code) answer(first, "github:" + JANE, JANE);
        assertThat(signedIn.nextDevice()).isFalse();
        assertThat(first.connect(port).join(signedIn.code(), TestServerSocket.HOST).features()).containsExactly(ChatFrame.FEATURE, Change.FEATURE);
        assertThat(((Code) answer("google:9", JANE)).nextDevice()).isTrue();
        assertThat(accounts.findByEmail(JANE).orElseThrow().getRootId()).isEqualTo(first.id.toString());

        // Whoever has no account gets no device in, by signing in alone.
        assertThat(answer("google:" + SAM, SAM)).isEqualTo(NoCode.NO_INVITE_CODE);
        HttpResponse<String> unknown = signedIn(new TestDevice(), "google", SAM);
        assertThat(unknown.body()).contains("<title>No account yet</title>", "There’s none for sam@example.com. Did you register with the other one?")
                .doesNotContain("shifting://");

        // The code says who used it, so it goes with their account.
        assertThat(run("remove", JANE)).startsWith("Removed");
        assertThat(run("codes").lines()).containsExactly(codes.getLast() + "  open");
        // A Mac that signed in just before that is too late.
        Code late = (Code) registers(SAM, codes.getLast());
        assertThat(run("remove", SAM)).startsWith("Removed");
        TestDevice mac = new TestDevice().connect(port);
        mac.joins(late.code(), TestServerSocket.HOST);
        assertThat(mac.closeCode()).isEqualTo(4403);
        assertThat(accounts.findAll()).isEmpty();
    }

    /** Someone registers and signs in at once on a Mac that never joins. */
    private SignInAnswer registers(String email, String code)
            throws Exception
    {
        Browser browser = new Browser(email);
        browser.back("github", browser.leaves("github", code));
        return answer("github:" + email, email);
    }

    @Test
    void thePageToRegisterOnSaysWhatsWrongAtTheCode()
            throws Exception
    {
        HttpResponse<String> page = get("/register");
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains("<title>Create your Shifting Harbor account</title>", "</svg>Shifting Harbor</a>", "<a href=\"/docs.html\">Docs</a>",
                "<form class=\"form\" method=\"post\" action=\"/register\">", "From someone who’s here. Each code works once.", "href=\"https://example.com/Shifting.dmg\"",
                "<a href=\"https://example.com/privacy.html\" target=\"_blank\">What we keep about you</a>", "Have an account?",
                "We keep your messages for 3 months, and open a chat only when someone in it asks us to.");
        // It wears the service's own color and mark, and none of Shifting's.
        assertThat(page.body()).contains("--accent: #facc15;", "fill=\"#facc15\"").doesNotContain("oklch(0.56 0.21 277)", "#9A2EBE");
        // It has no script, and its form leads here and to GitHub, nowhere else.
        assertThat(page.headers().map()).containsEntry("content-security-policy", ImmutableList.of("default-src 'none'; style-src 'unsafe-inline'; font-src 'self'; img-src data:; "
                        + "form-action 'self' https://github.com; base-uri 'none'; frame-ancestors 'none'"))
                .containsEntry("cache-control", ImmutableList.of("no-store, no-transform")).doesNotContainKey("set-cookie");
        // A code in the address shows nowhere: no link brings one.
        assertThat(get("/register?code=ABCD-EFGH-JKLM-NPQR").body()).doesNotContain("ABCD-EFGH");

        List<String> codes = codes(2);
        Browser jane = new Browser(JANE);
        assertThat(jane.sends("github", " ").body()).contains("No code yet?", "Ask someone who’s here already.", "Continue with GitHub").doesNotContain("aria-invalid=");
        for (String wrong : ImmutableList.of("ABCD-EFGH-JKLM-NPQR", "ABCD", "\"><b>ABCD-EFGH-JKLM-NPQR")) {
            HttpResponse<String> unknown = jane.sends("github", wrong);
            assertThat(unknown.statusCode()).isEqualTo(200);
            // What was typed stays to correct, as text whatever it holds.
            assertThat(unknown.body()).contains("This code doesn’t work. Check it for typos, or ask for a new one.", "aria-invalid=\"true\"",
                    "value=\"" + wrong.replace("\"", "&quot;").replace(">", "&gt;").replace("<", "&lt;") + "\"").doesNotContain("<b>ABCD");
            assertThat(unknown.headers().firstValue("Set-Cookie")).isEmpty();
        }

        // People type it as they like.
        jane.back("github", jane.leaves("github", " " + codes.getFirst().toLowerCase(Locale.ROOT).replace("-", " ") + " "));
        assertThat(run("codes")).contains(codes.getFirst() + "  used by jane@example.com ");
        // A used one is said before anyone signs in, and nobody learns whose account it made.
        assertThat(new Browser(SAM).sends("github", codes.getFirst()).body()).contains("This code was used already.").doesNotContain(JANE, "doesn’t work");
        assertThat(get("/invite/" + codes.getLast()).statusCode()).isEqualTo(404);
    }

    @Test
    void onlyTheServersOwnPageRegistersSomeone()
            throws Exception
    {
        String code = codes(1).getFirst();
        // Another site fills in a code of its own, so the first friend of whoever goes on would be a stranger. Nothing of it shows, and nobody leaves for GitHub.
        for (List<String> from : ImmutableList.of(ImmutableList.of("Sec-Fetch-Site", "cross-site"), ImmutableList.of("Sec-Fetch-Site", "same-site"),
                ImmutableList.of("Sec-Fetch-Site", "none"), ImmutableList.of("Origin", "https://elsewhere.example"), ImmutableList.of("Origin", "null"),
                ImmutableList.of("Referer", "https://test.example/register"))) {
            HttpResponse<String> refused = post("/register", "with=github&code=" + code, from, Optional.empty());
            assertThat(refused.statusCode()).isEqualTo(403);
            assertThat(refused.body()).contains("That didn’t come from this page. Type your code here.").doesNotContain(code);
            assertThat(refused.headers().map()).doesNotContainKeys("set-cookie", "location");
        }
        // A browser that doesn't say so names the site the form is from.
        assertThat(post("/register", "with=github&code=" + code, ImmutableList.of("Origin", "https://test.example"), Optional.empty()).statusCode()).isEqualTo(303);
        assertThat(post("/register", "with=elsewhere&code=" + code, OURS, Optional.empty()).statusCode()).isEqualTo(403);
        // Nor does another site start a sign-in in the background of someone's browser, which would use up their network's.
        for (String path : ImmutableList.of("/sign-in?with=google", "/sign-in/name?for=" + "k".repeat(43))) {
            HttpRequest started = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Sec-Fetch-Site", "cross-site").build();
            assertThat(TestDevice.CLIENT.send(started, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
        }
        assertThat(post("/register", "with=github&key=short&code=" + code, OURS, Optional.empty()).statusCode()).isEqualTo(403);
        assertThat(get("/register?key=short").statusCode()).isEqualTo(400);
    }

    /** Each keeps a thread of the web server until all of it has come, and a byte now and then would do for hours. */
    @Test
    void aFormThatNeverEndsIsGivenUp()
            throws Exception
    {
        try (Socket socket = new Socket("localhost", port)) {
            socket.getOutputStream().write("""
                    POST /register HTTP/1.1\r
                    Host: localhost\r
                    Sec-Fetch-Site: same-origin\r
                    Content-Type: application/x-www-form-urlencoded\r
                    Content-Length: 4000\r
                    \r
                    code=""".getBytes(ISO_8859_1));
            socket.setSoTimeout(250);
            boolean isOver = false;
            for (int index = 0; !isOver; index++) {
                assertThat(index).isLessThan(60);
                try {
                    socket.getOutputStream().write('A');
                    // Whatever it says, or that it's closed.
                    socket.getInputStream().read();
                    isOver = true;
                }
                catch (SocketTimeoutException ignored) {
                    // It still waits for the rest.
                }
                catch (SocketException ended) {
                    isOver = true;
                }
            }
        }
        // Nor does the start of one pass for the whole, which would do.
        String form = "with=github&code=" + codes(1).getFirst();
        assertThat(stops("POST /register HTTP/1.1\r\nSec-Fetch-Site: same-origin\r\nContent-Type: application/x-www-form-urlencoded", form)).doesNotStartWith("HTTP/1.1 303");
        assertThat(post("/register", form, OURS, Optional.empty()).statusCode()).isEqualTo(303);
    }

    /** What did come is kept, and a file goes on from there. */
    @Test
    void aFileGetsThroughAVerySlowLine()
            throws Exception
    {
        TestDevice admin = admin();
        String pass = passes.give(devices.admitted(admin.id).orElseThrow());
        String file = "/v1/files/" + UUID.randomUUID();
        assertThat(stops("PUT " + file + "?size=9 HTTP/1.1\r\nAuthorization: Bearer " + pass, "123"))
                .startsWith("HTTP/1.1 200").containsIgnoringCase("connection: close").endsWith("\r\n\r\n3");
        // Whoever didn't hear that sends all of it again, which adds nothing, and goes on from what's here.
        assertThat(file("PUT", file + "?size=9", pass, "123456789")).isEqualTo("3");
        assertThat(file("PUT", file + "?size=9&at=3", pass, "456789")).isEqualTo("9");
        assertThat(file("GET", file, pass, "")).isEqualTo("123456789");
        // Half a picture is none, and its app sends it again.
        assertThat(stops("PUT " + file + "/small HTTP/1.1\r\nAuthorization: Bearer " + pass, "\u0089PNG")).startsWith("HTTP/1.1 503");
    }

    private String file(String method, String path, String pass, String body)
            throws Exception
    {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Authorization", "Bearer " + pass)
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    /** What the server answers someone who says they send a hundred bytes, and stops after these. */
    private String stops(String request, String sent)
            throws IOException
    {
        try (Socket socket = new Socket("localhost", port)) {
            socket.getOutputStream().write((request + "\r\nHost: localhost\r\nContent-Length: 100\r\n\r\n" + sent).getBytes(ISO_8859_1));
            return new String(socket.getInputStream().readAllBytes(), ISO_8859_1);
        }
    }

    @Test
    void whoeverBeganToRegisterFinishesInTheirBrowser()
            throws Exception
    {
        String code = codes(1).getFirst();
        Browser stranger = new Browser(SAM);
        HttpResponse<String> away = stranger.sends("github", code);
        assertThat(away.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(away.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
        assertThat(away.headers().firstValue("Set-Cookie").orElseThrow().split("; ")).contains("Path=/", "Max-Age=600", "Secure", "HttpOnly", "SameSite=Lax")
                .anySatisfy(part -> assertThat(part).matches("__Host-register=[A-Za-z0-9_-]{43}"));
        assertThat(away.headers().firstValue("Location").orElseThrow()).startsWith("https://github.com/login/oauth/authorize?").doesNotContain(code);

        // They send someone the way back, who would sit in their account then: neither without the cookie, nor with one of their own.
        google.picked.set(SAM);
        assertThat(get("/sign-in/github?code=4/0Ab&state=" + state(away)).body()).contains("This sign-in has ended");
        String again = stranger.leaves("github", code);
        Browser other = new Browser(JANE);
        other.leaves("github", code);
        assertThat(other.back("github", again).statusCode()).isEqualTo(400);
        assertThat(accounts.findAll()).isEmpty();
        // Each way back works once, and it's over after a try in the wrong browser.
        assertThat(stranger.back("github", again).statusCode()).isEqualTo(400);

        String mine = stranger.leaves("github", code);
        assertThat(stranger.cancels("github", mine).body()).contains("<title>No account was made</title>", "href=\"/register\">Try again</a>");
        assertThat(stranger.back("github", stranger.leaves("github", code)).headers().firstValue("Location")).hasValue("/register/done");
        assertThat(stranger.page("/register/done").body()).contains("<title>Your account is ready, sam@example.com</title>");
        // Elsewhere the page says nothing about whose account it was.
        assertThat(get("/register/done").body()).contains("<title>Get Shifting, the app for your Mac</title>").doesNotContain("sam@example.com");
    }

    @Test
    void theWayGoesOnToTheAppAndToAMac()
            throws Exception
    {
        List<String> codes = codes(3);
        google.onGitHub.set(JANE_GITHUB);
        Browser jane = new Browser(JANE);
        assertThat(jane.back("github", jane.leaves("github", codes.get(0))).headers().firstValue("Location")).hasValue("/register/done");
        assertThat(jane.page("/register/done").body()).contains("<title>Your account is ready, jane-example</title>", "Now get Shifting, the app for your Mac.",
                "href=\"https://example.com/Shifting.dmg\"", "<strong>Turn on Shifting Harbor?</strong>", "href=\"shifting://sign-in?server=test.example\"",
                "You’re jane-example.");
        // An iPhone can't run Shifting for Mac, so there it's about getting to one.
        HttpResponse<String> phone = open("/register/done", "Mozilla/5.0 (iPhone; CPU iPhone OS 19_0 like Mac OS X)", Optional.of(jane.cookie));
        assertThat(phone.body()).contains("Your account is ready, jane-example", "Shifting runs on a Mac. Open this address there", "value=\"test.example\"", "Send it to your Mac")
                .doesNotContain("Shifting.dmg", "shifting://");
        assertThat(phone.headers().firstValue("Content-Security-Policy").orElseThrow()).contains("; script-src 'sha256-").doesNotContain("script-src 'unsafe-inline'");

        // Whoever has an account keeps it, and their code.
        assertThat(jane.back("github", jane.leaves("github", codes.get(1))).headers().firstValue("Location")).hasValue("/register/done");
        assertThat(jane.page("/register/done").body()).contains("<title>You have an account already, jane-example</title>",
                "Your code wasn’t used. Get Shifting and turn on Shifting Harbor.");
        assertThat(run("codes")).contains(codes.get(1) + "  open");
        // So does whoever only signs in on the website.
        assertThat(jane.page("/sign-in").body()).contains("<title>Sign in to Shifting Harbor</title>", "href=\"/sign-in?with=github\"", "href=\"/register\">Create account</a>");
        assertThat(jane.back("github", jane.opens("/sign-in?with=github")).body())
                .contains("You have an account already, jane-example", "Get Shifting and turn on Shifting Harbor.").doesNotContain("Your code", "shifting://join");
        assertThat(run("suspend", JANE)).isNotBlank();
        assertThat(jane.back("github", jane.leaves("github", codes.get(1))).body()).contains("This account is blocked");
    }

    @Test
    void whoCameFromShiftingIsBackInIt()
            throws Exception
    {
        String code = codes(1).getFirst();
        google.onGitHub.set(JANE_GITHUB);
        TestDevice mac = new TestDevice().speaksChat();
        String key = mac.asker();
        assertThat(get("/sign-in?key=" + key).body()).contains("href=\"/register?key=" + key + "\">Create account</a>");
        assertThat(get("/register?key=" + key).body()).contains("<input type=\"hidden\" name=\"key\" value=\"" + key + "\">", "You have it already.")
                .doesNotContain("Shifting.dmg");

        Browser jane = new Browser(JANE);
        jane.back("github", state(jane.sends("github", code, key)));
        HttpResponse<String> done = jane.page("/register/done");
        assertThat(done.body()).contains("<title>Shifting Harbor is on, jane-example</title>", "Shifting opens by itself.", "Then you can close this tab.")
                // Its link is for this Mac alone, so there's nothing to copy and hand on.
                .doesNotContain("href=\"shifting:");
        Matcher link = LINK.matcher(done.body());
        assertThat(link.find()).isTrue();
        TestDevice thief = new TestDevice().connect(port);
        thief.joins(link.group(1), TestServerSocket.HOST);
        assertThat(thief.closeCode()).isEqualTo(4403);
        mac.connect(port).join(link.group(1), TestServerSocket.HOST);
        // The first device has taken over. The browser cannot issue another code against the new root.
        assertThat(jane.page("/register/done").body()).contains("This sign-in has ended").doesNotContain("shifting://join");
        // Each visit still counts against the sign-in limit.
        HttpRequest again = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/register/done")).header("Cookie", jane.cookie)
                .header("X-Forwarded-For", "203.0.113.9").build();
        for (int index = 0; index < Limits.SIGN_INS_AN_HOUR; index++) {
            assertThat(TestDevice.CLIENT.send(again, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
        }
        assertThat(TestDevice.CLIENT.send(again, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(429);
        // The next one has to be let in by this one.
        assertThat(signedIn(new TestDevice(), "github", JANE).body()).contains("<title>You’re signed in, jane-example</title>", "Shifting opens by itself to finish.");
    }

    @Test
    void aRegistrationDoesNotFollowAnEmailToAReplacementAccount()
            throws Exception
    {
        google.onGitHub.set(JANE_GITHUB);
        Browser jane = new Browser(JANE);
        TestDevice mac = new TestDevice();
        jane.back("github", state(jane.sends("github", codes(1).getFirst(), mac.asker())));
        Matcher link = LINK.matcher(jane.page("/register/done").body());
        assertThat(link.find()).isTrue();
        assertThat(devices.removePerson(JANE)).isPresent();
        Browser replacement = new Browser(JANE);
        replacement.back("github", replacement.leaves("github", codes(1).getFirst()));
        assertThat(accounts.findByEmail(JANE)).isPresent();
        assertThat(jane.page("/register/done").body()).contains("This sign-in has ended").doesNotContain("shifting://join");
        assertThat(devices.invitation(link.group(1))).isEmpty();
        assertThat(devices.join(mac.id, mac.keys.getPublic().getEncoded(), link.group(1), "Studio Mac", Account.Device.Kind.MAC)).isEmpty();
    }

    @Test
    void whoRegistersMeetsWhoeverGaveThemTheCodeAtOnce()
            throws Exception
    {
        TestDevice admin = admin();
        turnsChatOn(admin);
        String code = made(admin, 1).getFirst();
        google.onGitHub.set(JANE_GITHUB);
        Browser jane = new Browser(JANE);
        jane.back("github", jane.leaves("github", code));

        // No Mac of hers has been here yet, and they're friends.
        ChatFrame.Conversation told = admin.talk(ChatFrame.Conversation.class, heard -> heard.unread() == 1);
        assertThat(told.status()).isEqualTo(ChatFrame.Conversation.Status.OPEN);
        assertThat(admin.talk(ChatFrame.Messages.class, heard -> heard.conversation().equals(told.id())).messages()).singleElement().satisfies(message -> {
            assertThat(message.event()).hasValue(ChatFrame.Message.Event.JOINED);
            assertThat(message.from()).isEqualTo(JANE_GITHUB);
            assertThat(message.text()).isEqualTo("admin-example");
        });
        People people = admin.people(heard -> heard.codes().orElseThrow().used() == 1);
        assertThat(people.codes().orElseThrow().newest()).singleElement().satisfies(used -> {
            assertThat(used.usedBy()).hasValue(JANE);
            assertThat(used.friend()).hasValue(JANE_GITHUB);
        });
        assertThat(people.people()).filteredOn(person -> person.email().equals(JANE)).singleElement().satisfies(person -> {
            assertThat(person.github()).hasValue(JANE_GITHUB);
            assertThat(person.devices()).isEmpty();
        });

        // Her first Mac finds the chat there.
        TestDevice mac = new TestDevice().speaksChat();
        mac.connect(port).join(((Code) answer(mac, "github:1002", JANE)).code(), TestServerSocket.HOST);
        assertThat(mac.chat(heard -> true).friends()).singleElement().satisfies(friend -> assertThat(friend.github()).isEqualTo(ADMIN_GITHUB));
        // It's once: whoever ends it isn't brought back by turning chat on again.
        mac.send(new Chat(new ChatFrame.Unfriend(ADMIN_GITHUB.id())));
        mac.chat(state -> state.friends().isEmpty());
        turnsChatOn(mac);
        turnsChatOn(admin);
        assertThat(chats.state(accountId(JANE)).orElseThrow().friends()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_message", Integer.class)).isEqualTo(1);
    }

    @Test
    void nobodyNewRegistersWithGoogle()
            throws Exception
    {
        String code = codes(1).getFirst();
        // People chat by their names on GitHub, so an account without one would have used up a code for nothing.
        assertThat(get("/register").body()).contains("Continue with GitHub", "With GitHub, and an invite code for now.").doesNotContain("Google");
        Browser sam = new Browser(SAM);
        HttpResponse<String> refused = sam.sends("google", code);
        assertThat(refused.statusCode()).isEqualTo(403);
        assertThat(refused.headers().map()).doesNotContainKeys("set-cookie", "location");
        assertThat(run("codes").lines()).containsExactly(code + "  open");

        // Signing in goes on with both, as some have an account by Google; it makes none.
        String choice = sam.page("/sign-in").body();
        assertThat(choice.indexOf("Continue with GitHub")).isPositive().isLessThan(choice.indexOf("Continue with Google"));
        assertThat(signedIn(new TestDevice(), "google", SAM).body()).contains("<title>No account yet</title>", ">Create account</a>");
        assertThat(accounts.findAll()).isEmpty();
    }

    @Test
    void ofTwoWhoRegisterInOneBrowserNeitherGoesOnAsTheOther()
            throws Exception
    {
        List<String> codes = codes(2);
        google.onGitHub.set(JANE_GITHUB);
        Browser jane = new Browser(JANE);
        jane.back("github", jane.leaves("github", codes.getFirst()));
        assertThat(jane.page("/register/done").body()).contains("Your account is ready, jane-example");
        // Sam registers after her, before she closed the browser.
        Browser sam = new Browser(SAM);
        sam.cookie = jane.cookie;
        String state = sam.leaves("github", codes.getLast());
        assertThat(sam.cookie).isNotEqualTo(jane.cookie);
        assertThat(sam.page("/register/done").body()).contains("Get Shifting, the app for your Mac").doesNotContain("jane-example");
        google.onGitHub.set(SAM_GITHUB);
        sam.back("github", state);
        assertThat(sam.page("/register/done").body()).contains("Your account is ready, sam-example");
    }

    @Test
    void anInviteCantReplaceARegisteredSignInBeforeTheFirstDeviceJoins()
            throws Exception
    {
        String early = devices.invite(Optional.empty(), JANE, Optional.empty()).orElseThrow().code();
        Browser jane = new Browser(JANE);
        jane.back("github", jane.leaves("github", codes(1).getFirst()));
        assertThat(devices.invite(Optional.empty(), JANE, Optional.empty())).isEmpty();
        TestDevice other = new TestDevice().connect(port);
        other.joins(early, TestServerSocket.HOST);
        assertThat(other.closeCode()).isEqualTo(4403);
        assertThat(answer("github:" + JANE, JANE)).isInstanceOf(Code.class);
    }

    @Test
    void anEmailAloneOpensNoAccountThatSomeoneSignsInTo()
            throws Exception
    {
        google.onGitHub.set(JANE_GITHUB);
        Browser jane = new Browser(JANE);
        String unused = codes(1).getFirst();
        jane.back("github", jane.leaves("github", codes(1).getFirst()));
        TestDevice mac = new TestDevice();
        String code = ((Code) answer(mac, "github:1002", JANE)).code();

        // Whoever has her address by now, or only says so at Google, is somebody else: no device of hers is here yet to ask.
        assertThat(answer("google:7", JANE)).isEqualTo(NoCode.OTHER_SIGN_IN);
        assertThat(signedIn(new TestDevice(), "google", JANE).body()).doesNotContain("shifting:").contains("Sign in the way you registered",
                "jane@example.com has an account, but your Google sign-in doesn’t open it.", "&amp;with=github\">Continue with GitHub</a>");
        google.onGitHub.set(SAM_GITHUB);
        Browser other = new Browser(JANE);
        assertThat(other.back("github", other.leaves("github", unused)).body())
                .contains("Sign in the way you registered", "but your GitHub sign-in doesn’t open it.", "href=\"/sign-in?with=google\">Continue with Google</a>");
        assertThat(run("codes")).contains(unused + "  open");

        mac.connect(port).join(code, TestServerSocket.HOST);
        // Nor once her only Mac left, with a code from while it was here.
        TestDevice stranger = new TestDevice();
        String early = ((Code) answer(stranger, "google:7", JANE)).code();
        mac.send(new Leave());
        assertThat(mac.closeCode()).isEqualTo(1000);
        stranger.connect(port).joins(early, TestServerSocket.HOST);
        assertThat(stranger.closeCode()).isEqualTo(4403);
        assertThat(answer("google:7", JANE)).isEqualTo(NoCode.OTHER_SIGN_IN);
        assertThat(answer("github:1002", JANE)).isInstanceOf(Code.class);

        // An admin's never opens so, as they came with the setup line.
        TestDevice admin = new TestDevice();
        admin.connect(port).join(devices.setupCode(), TestServerSocket.HOST);
        admin.send(new Leave());
        assertThat(admin.closeCode()).isEqualTo(1000);
        assertThat(answer("google:9", TestServerSocket.ADMIN)).isEqualTo(NoCode.OTHER_SIGN_IN);
    }

    @Test
    void codesArentGuessed()
            throws Exception
    {
        ImmutableList<String> from = ImmutableList.<String>builder().addAll(OURS).add("X-Forwarded-For", "10.0.0.1, 203.0.113.7").build();
        for (int index = 0; index < Limits.SIGN_INS_AN_HOUR; index++) {
            assertThat(post("/register", "with=github&code=ABCD-EFGH-JKLM-NPQR", from, Optional.empty()).statusCode()).isEqualTo(200);
        }
        // Not even one that works gets anyone in then.
        HttpResponse<String> refused = post("/register", "with=github&code=" + codes(1).getFirst(), from, Optional.empty());
        assertThat(refused.statusCode()).isEqualTo(429);
        assertThat(refused.body()).contains("Too many tries from your network", "Try again in an hour.").doesNotContain("name=\"code\"");
        clock.advance(Duration.ofHours(1));
        assertThat(post("/register", "with=github&code=" + codes(1).getFirst(), from, Optional.empty()).statusCode()).isEqualTo(303);
    }

    @Test
    void whoSignsInWithGitHubChatsByTheirNameThere()
            throws Exception
    {
        List<String> codes = codes(3);
        GitHubUser user = new GitHubUser(1002, "jane-example");
        google.onGitHub.set(user);
        TestDevice jane = joined("github", JANE, codes.get(0));
        assertThat(accounts.findByEmail(JANE).orElseThrow().getGitHub()).hasValue(user);
        assertThat(jane.chat(state -> true).friends()).isEmpty();
        // Before anything connects, Shifting shows who the person will be.
        TestDevice next = new TestDevice();
        Invitation invitation = (Invitation) next.connect(port).check(signIn(next, "github", JANE));
        assertThat(invitation.github()).hasValue(user);

        // Google doesn't say who someone is on GitHub; an admin may.
        TestDevice sam = joined("google", SAM, codes.get(1));
        assertThat(sam.pollChat(300)).isNull();
        GitHubUser named = new GitHubUser(1003, "sam-example");
        assertThat(devices.setGitHub(SAM, named)).isTrue();

        // An admin may be wrong, so that doesn't let the GitHub user into the account: they're new here, and nameless, as one person has each.
        google.onGitHub.set(named);
        joined("github", "other@example.com", codes.get(2));
        assertThat(accounts.findByEmail("other@example.com").orElseThrow().getGitHub()).isEmpty();
        assertThat(jane.pollChat(300)).isNull();
    }

    @Test
    void removingADeviceAndDeletingAnAccountEndDifferentGitHubSessions()
            throws Exception
    {
        google.onGitHub.set(JANE_GITHUB);
        TestDevice first = joined("github", JANE, codes(1).getFirst());
        TestDevice second = new TestDevice();
        second.connect(port).asks(JANE, signIn(second, "github", JANE), TestServerSocket.HOST);
        assertThat(((Request) second.next()).state()).isEqualTo(Request.State.WAITING);
        first.account(account -> !account.waiting().isEmpty());
        first.send(first.approve(second, TestDevice.name(JANE), first.id, clock.millis()));
        assertThat(second.next()).isInstanceOf(Welcome.class);
        first.account(account -> account.devices().size() == 2);

        first.send(new Decide(second.id, Decide.Choice.REMOVE, Optional.empty()));
        assertThat(second.next()).isEqualTo(Request.answered(Request.State.REMOVED));
        assertThat(second.closeCode()).isEqualTo(4403);
        assertThat(first.account(account -> account.removed().contains(second.id)).devices()).hasSize(1);
        TestDevice returning = second.twin().connect(port);
        returning.send(new Hello(returning.hello(TestServerSocket.HOST)));
        assertThat(returning.next()).isEqualTo(Request.answered(Request.State.REMOVED));
        assertThat(returning.closeCode()).isEqualTo(4403);

        TestDevice pending = new TestDevice();
        String beforeDeletion = signIn(pending, "github", JANE);
        first.send(new DeleteAccount());
        assertThat(first.closeCode()).isEqualTo(1000);
        assertThat(first.log.getLast()).isEqualTo(new AccountDeleted());
        assertThat(accounts.findByEmail(JANE)).isEmpty();
        assertThat(devices.invitation(beforeDeletion)).isEmpty();
        assertThat(run("codes").lines()).isEmpty();
        assertThat(signedIn(pending, "github", JANE).body()).contains("No account yet").doesNotContain("shifting://join");
    }

    @Test
    void aRemovedDeviceCannotFinishAnAccountChange()
            throws Exception
    {
        TestDevice first = joined("github", JANE, codes(1).getFirst());
        Admitted owner = devices.admitted(first.id).orElseThrow();
        TestDevice second = asking("google:7", JANE);
        Decide letIn = first.approve(second, TestDevice.name(JANE), first.id, clock.millis());
        assertThat(devices.approve(owner, second.id, letIn.entry().orElseThrow())).isTrue();
        Admitted beforeRemoval = devices.admitted(second.id).orElseThrow();
        TestDevice waiting = asking("google:8", JANE);
        Decide approval = second.approve(waiting, TestDevice.name(JANE), first.id, clock.millis());

        assertThat(devices.remove(owner, second.id)).isTrue();
        assertThat(devices.approve(beforeRemoval, waiting.id, approval.entry().orElseThrow())).isFalse();
        assertThat(devices.decline(beforeRemoval, waiting.id)).isFalse();
        assertThat(devices.remove(beforeRemoval, first.id)).isFalse();
        assertThat(devices.removePerson(beforeRemoval, Optional.empty())).isEmpty();
        assertThat(devices.askingFor(waiting.id)).hasValue(owner.accountId());
        assertThat(devices.admitted(first.id)).hasValue(owner);
    }

    @Test
    void accountDeletionRequiresCurrentAuthorityOverTheTarget()
            throws Exception
    {
        admin();
        TestDevice jane = joined("github", JANE, codes(1).getFirst());
        joined("google", SAM, codes(1).getFirst());
        assertThat(devices.setAdmin(JANE, true)).isTrue();
        Admitted beforeDemotion = devices.admitted(jane.id).orElseThrow();
        assertThat(devices.setAdmin(JANE, false)).isTrue();
        assertThat(devices.removePerson(beforeDemotion, Optional.of(SAM))).isEmpty();
        Admitted member = devices.admitted(jane.id).orElseThrow();
        assertThat(devices.removePerson(member, Optional.of(SAM))).isEmpty();
        assertThat(accounts.findByEmail(SAM)).isPresent();
        assertThat(devices.removePerson(member, Optional.empty())).isPresent();
        assertThat(accounts.findByEmail(JANE)).isEmpty();
    }

    @Test
    void someoneWhoseEmailOrNameChangesIsStillWhoTheyWere()
            throws Exception
    {
        google.onGitHub.set(new GitHubUser(1002, "jane-example"));
        TestDevice jane = joined("github", JANE, codes(1).getFirst());
        String accountId = accounts.findByEmail(JANE).orElseThrow().getId();

        // Their next Mac asks the first one. Their old name on GitHub may be someone else's by now.
        GitHubUser renamed = new GitHubUser(1002, "jane-renamed");
        google.onGitHub.set(renamed);
        TestDevice next = new TestDevice();
        String code = signIn(next, "github", "Jane@New.example");
        Invitation invitation = (Invitation) new TestDevice().connect(port).check(code);
        assertThat(invitation.email()).isEqualTo("jane@new.example");
        assertThat(invitation.nextDevice()).isTrue();
        next.connect(port).asks(invitation.email(), code, TestServerSocket.HOST);
        assertThat(((Request) next.next()).devices()).hasValueSatisfying(devices -> assertThat(devices).hasSize(1));
        assertThat(jane.account(account -> !account.waiting().isEmpty()).email()).isEqualTo("jane@new.example");
        assertThat(accounts.findByEmail("jane@new.example").orElseThrow().getId()).isEqualTo(accountId);
        assertThat(accounts.findById(accountId).orElseThrow().getGitHub()).hasValue(renamed);

        // A Mac that still waits goes along when the email changes once more, and so does the invite code they used.
        assertThat(answer("github:1002", "jane@newer.example")).isInstanceOf(Code.class);
        assertThat(run("codes")).contains("  used by jane@newer.example ");
        jane.send(jane.approve(next, TestDevice.name("jane@new.example"), jane.id, System.currentTimeMillis()));
        assertThat(next.next()).isInstanceOf(Welcome.class);

        // Blocked or removed, they're so by any email.
        run("suspend", "jane@newer.example");
        assertThat(answer("github:1002", "jane@newest.example")).isEqualTo(NoCode.SUSPENDED);
        assertThat(run("remove", "jane@newer.example")).startsWith("Removed");
        assertThat(run("codes").lines()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_account", Integer.class)).isZero();
    }

    @Test
    void aPendingApprovalCantMoveASignInFromAnotherAccount()
            throws Exception
    {
        TestDevice jane = joined("github", JANE, codes(1).getFirst());
        TestDevice waiting = asking("google:7", JANE);
        assertThat(devices.register(new SignedIn("google:7", SAM, Optional.empty()), Optional.of(codes(1).getFirst()))).isInstanceOf(Registered.class);
        Decide approval = jane.approve(waiting, TestDevice.name(JANE), jane.id, clock.millis());
        assertThat(devices.approve(devices.admitted(jane.id).orElseThrow(), waiting.id, approval.entry().orElseThrow())).isFalse();
        assertThat(devices.admitted(waiting.id)).isEmpty();
        assertThat(accounts.findByProviderAccount("google:7").orElseThrow().getEmail()).isEqualTo(SAM);
    }

    @Test
    void anAccountThereOpensOneHereOnlyOnceADeviceCameInWithIt()
            throws Exception
    {
        google.onGitHub.set(new GitHubUser(1002, "jane-example"));
        TestDevice jane = joined("github", JANE, codes(1).getFirst());

        // Whoever signs in with the email alone is no one yet, once theirs is another.
        TestDevice other = asking("google:7", JANE);
        jane.send(new Decide(other.id, Decide.Choice.DECLINE, Optional.empty()));
        assertThat(other.next()).isEqualTo(Request.declined(Optional.of("Studio Mac")));
        assertThat(answer("google:7", SAM)).isEqualTo(NoCode.NO_INVITE_CODE);
        // Approved, it's one more way in.
        TestDevice second = asking("google:7", JANE);
        jane.send(jane.approve(second, TestDevice.name(JANE), jane.id, System.currentTimeMillis()));
        assertThat(second.next()).isInstanceOf(Welcome.class);
        assertThat(answer("google:7", "jane@new.example")).isInstanceOf(Code.class);
        assertThat(answer("github:1002", JANE)).isInstanceOf(Code.class);

        // Nobody starts it over who has only the email: they'd get all that's in it, and her devices would be out.
        TestDevice stranger = asking("google:8", JANE);
        assertThat(((Request) stranger.log.getLast()).devices()).isEmpty();
        TestDevice last = asking("google:7", JANE);
        jane.close();
        second.close();
        await(() -> Stream.of(jane, second).allMatch(gone -> presences.find(gone.id).orElseThrow().state() == Presence.State.AWAY));
        stranger.send(new StartOver());
        assertThat(stranger.poll(300)).isNull();

        // Started over, the account opens only with what that was done with.
        last.send(new StartOver());
        assertThat(last.next()).isInstanceOf(Welcome.class);
        assertThat(answer("github:1002", SAM)).isEqualTo(NoCode.NO_INVITE_CODE);
        assertThat(answer("google:8", SAM)).isEqualTo(NoCode.NO_INVITE_CODE);
        assertThat(answer("google:7", SAM)).isInstanceOf(Code.class);
        assertThat(accounts.findByEmail(SAM)).isPresent();
    }

    @Test
    void anAdminsEmailStaysAndSoDoesOneThatWouldBeAnothers()
            throws Exception
    {
        // The server's settings and a setup line name an admin by email.
        TestDevice admin = new TestDevice();
        admin.connect(port).join(devices.setupCode(), TestServerSocket.HOST);
        TestDevice second = asking("github:1", TestServerSocket.ADMIN);
        admin.send(admin.approve(second, TestDevice.name(TestServerSocket.ADMIN), admin.id, System.currentTimeMillis()));
        assertThat(second.next()).isInstanceOf(Welcome.class);
        TestDevice third = new TestDevice();
        String code = ((Code) answer(third, "github:1", "admin@new.example")).code();
        assertThat(((Invitation) third.connect(port).check(code)).email()).isEqualTo(TestServerSocket.ADMIN);
        TestDevice asks = third.twin().connect(port);
        asks.asks(TestServerSocket.ADMIN, code, TestServerSocket.HOST);
        assertThat(((Request) asks.next()).state()).isEqualTo(Request.State.WAITING);

        List<String> codes = codes(2);
        google.onGitHub.set(new GitHubUser(1002, "jane-example"));
        joined("github", JANE, codes.getFirst());
        joined("google", SAM, codes.getLast());
        assertThat(answer("github:1002", SAM)).isInstanceOf(Code.class);
        assertThat(accounts.findAll()).extracting(AccountEntity::getEmail).containsExactlyInAnyOrder(TestServerSocket.ADMIN, JANE, SAM);
    }

    @Test
    void anAdminsMacMakesGivesOutAndDeletesCodes()
            throws Exception
    {
        TestDevice admin = new TestDevice();
        admin.connect(port).join(devices.setupCode(), TestServerSocket.HOST);
        assertThat(admin.people(heard -> true).codes()).hasValue(new People.Codes(0, 0, ImmutableList.of()));

        admin.send(new InviteCodes(InviteCodes.Action.MAKE, OptionalInt.of(3), Optional.empty()));
        List<People.Code> made = codes(admin, codes -> codes.left() == 3).newest();
        assertThat(made).hasSize(3).allSatisfy(code -> assertThat(code.copiedAt()).isEmpty());
        admin.send(new InviteCodes(InviteCodes.Action.COPIED, OptionalInt.empty(), Optional.of(made.get(1).code())));
        People.Codes copied = codes(admin, codes -> codes.newest().get(1).copiedAt().isPresent());
        assertThat(copied.newest()).extracting(People.Code::code).containsExactlyElementsOf(made.stream().map(People.Code::code).collect(toImmutableList()));
        admin.send(new InviteCodes(InviteCodes.Action.DELETE, OptionalInt.empty(), Optional.of(made.getFirst().code())));
        codes(admin, codes -> codes.left() == 2);
        assertThat(new Browser(JANE).sends("github", made.getFirst().code()).body()).contains("This code doesn’t work.");

        // Who used one shows after those left, and it can't be deleted any more.
        TestDevice jane = joined("github", JANE, made.get(1).code());
        People.Codes used = codes(admin, codes -> codes.used() == 1);
        assertThat(used.newest()).extracting(People.Code::code).containsExactly(made.get(2).code(), made.get(1).code());
        assertThat(used.newest().getLast()).satisfies(code -> {
            assertThat(code.usedBy()).hasValue(JANE);
            assertThat(code.usedAt()).isPresent();
        });
        admin.send(new InviteCodes(InviteCodes.Action.DELETE, OptionalInt.empty(), Optional.of(made.get(1).code())));
        admin.send(new InviteCodes(InviteCodes.Action.MAKE, OptionalInt.of(1), Optional.empty()));
        assertThat(codes(admin, codes -> codes.left() == 2).used()).isEqualTo(1);

        // Only an admin's device does any of it.
        jane.send(new InviteCodes(InviteCodes.Action.MAKE, OptionalInt.of(1), Optional.empty()));
        assertThat(jane.closeCode()).isEqualTo(4400);
    }

    @Test
    void theyMeetWhoeverTurnsChatOnLast()
            throws Exception
    {
        TestDevice admin = admin();
        List<String> made = made(admin, 3);
        google.onGitHub.set(JANE_GITHUB);
        joined("github", JANE, made.get(0));
        google.onGitHub.set(null);
        joined("google", SAM, made.get(1));
        String adminId = accountId(TestServerSocket.ADMIN);
        String janeId = accountId(JANE);
        assertThat(chats.state(janeId).orElseThrow().friends()).isEmpty();
        assertThat(devices.account(janeId).orElseThrow().invitedBy()).isEmpty();
        // Nobody is on GitHub here before an admin or GitHub says who they are.
        assertThat(chats.meet(accountId(SAM))).isEqualTo(Chats.Handled.nothing());

        Chats.Handled met = chats.meet(adminId);
        assertThat(met.changed()).containsExactlyInAnyOrder(adminId, janeId);
        assertThat(met.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.accountId()).isEqualTo(adminId);
            assertThat(alert.from()).isEqualTo("jane-example");
            assertThat(alert.text()).hasValue("Joined with your code");
        });
        assertThat(chats.meet(adminId)).isEqualTo(Chats.Handled.nothing());

        // Once an admin says who someone is on GitHub, they meet as well. Phones stay quiet for whoever wants no word of direct messages.
        chats.handle(adminId, new ChatFrame.Settings(chats.state(adminId).orElseThrow().privacy(), new ChatFrame.Notifications(false, true, true, true)));
        assertThat(devices.setGitHub(SAM, SAM_GITHUB)).isTrue();
        assertThat(devices.account(accountId(SAM)).orElseThrow().invitedBy()).hasValue(ADMIN_GITHUB);
        assertThat(chats.meet(accountId(SAM))).satisfies(last -> {
            assertThat(last.changed()).hasSize(2);
            assertThat(last.alerts()).isEmpty();
        });
    }

    @Test
    void nobodyMeetsWhoTheyBlockedNorWhoIsSuspended()
            throws Exception
    {
        List<String> made = made(admin(), 2);
        String adminId = accountId(TestServerSocket.ADMIN);
        google.onGitHub.set(JANE_GITHUB);
        joined("github", JANE, made.get(0));
        google.onGitHub.set(SAM_GITHUB);
        joined("github", SAM, made.get(1));

        // An admin who has no chat yet finds someone, and blocks them.
        chats.handle(adminId, new ChatFrame.Find("jane-example"));
        chats.handle(adminId, new ChatFrame.Block(JANE_GITHUB.id()));
        assertThat(chats.state(adminId).orElseThrow().blocked()).hasSize(1);
        assertThat(devices.suspend(SAM)).isTrue();
        assertThat(chats.meet(adminId)).isEqualTo(onlyTheirMemo(adminId));
        assertThat(chats.state(accountId(JANE)).orElseThrow().friends()).isEmpty();
        // Taken off the blocked, they're still two people who never met.
        chats.handle(adminId, new ChatFrame.Unblock(JANE_GITHUB.id()));
        assertThat(chats.meet(accountId(JANE))).isEqualTo(Chats.Handled.nothing());
        assertThat(devices.unsuspend(SAM)).isTrue();
        assertThat(chats.meet(accountId(SAM)).changed()).hasSize(2);
    }

    /** What turning chat on leads to with nobody to meet. */
    private static Chats.Handled onlyTheirMemo(String accountId)
    {
        return new Chats.Handled(ImmutableList.of(), ImmutableList.of(), ImmutableListMultimap.of(), ImmutableList.of(), ImmutableSet.of(accountId), 0);
    }

    @Test
    void whoCameWithGoogleHasGitHubSayWhoTheyAre()
            throws Exception
    {
        TestDevice admin = admin();
        turnsChatOn(admin);
        TestDevice sam = joined("google", SAM, made(admin, 1).getFirst());
        assertThat(sam.account(heard -> true)).satisfies(account -> {
            assertThat(account.connectsGitHub()).isTrue();
            assertThat(account.invitedBy()).hasValue(ADMIN_GITHUB);
        });

        // GitHub is asked for nothing but what anyone can see there.
        HttpResponse<String> away = get("/sign-in/name?for=" + Devices.keyHash(SECRET.getBytes(UTF_8)));
        assertThat(away.statusCode()).isEqualTo(303);
        assertThat(away.headers().firstValue("Location").orElseThrow()).startsWith("https://github.com/login/oauth/authorize?client_id=github-client&")
                .contains("scope=&", "code_challenge=", "redirect_uri=https://test.example/sign-in/github&");
        google.onGitHub.set(SAM_GITHUB);
        HttpResponse<String> named = named(SECRET);
        assertThat(named.body()).contains("<title>GitHub is connected</title>", "You’re sam-example in Chats. Shifting opens by itself.")
                // Its link is for this Mac alone, so there's nothing to copy and hand on.
                .doesNotContain("href=\"shifting:");

        assertThat(connects(sam, code(named), SECRET)).isEqualTo(new GitHubConnected(Optional.of(SAM_GITHUB), false));
        // Its account says so before the answer does.
        assertThat(sam.account(heard -> heard.github().isPresent()).connectsGitHub()).isFalse();
        assertThat(sam.chat(heard -> true).friends()).isEmpty();
        turnsChatOn(sam);
        sam.chat(heard -> heard.friends().size() == 1);
        // It's one more way into the account, whatever its email there is.
        assertThat(answer("github:1003", "sam@new.example")).isInstanceOf(Code.class);
        assertThat(accounts.findAll()).hasSize(2);

        // Once is enough.
        assertThat(connects(sam, code(named), SECRET)).isEqualTo(new GitHubConnected(Optional.empty(), false));
        assertThat(connects(sam, code(named(SECRET)), SECRET)).isEqualTo(new GitHubConnected(Optional.empty(), false));
    }

    @Test
    void nobodyGetsAGitHubNameThatIsntTheirs()
            throws Exception
    {
        List<String> codes = codes(3);
        google.onGitHub.set(JANE_GITHUB);
        TestDevice jane = joined("github", JANE, codes.get(0));
        TestDevice sam = joined("google", SAM, codes.get(1));
        TestDevice other = joined("google", "other@example.com", codes.get(2));

        // Jane has a name here already, so it can't be Sam's.
        HttpResponse<String> hers = named(SECRET);
        assertThat(hers.body()).contains("<title>jane-example already has an account here</title>").doesNotContain("GitHub is connected");
        assertThat(connects(sam, code(hers), SECRET)).isEqualTo(new GitHubConnected(Optional.of(JANE_GITHUB), true));
        assertThat(accounts.findByEmail(SAM).orElseThrow().getGitHub()).isEmpty();

        // What Sam's browser hands over is of use only to the Mac that asked: neither to someone else's, nor with a secret made up.
        google.onGitHub.set(SAM_GITHUB);
        String code = code(named(SECRET));
        String made = "A".repeat(43);
        for (TestDevice stranger : ImmutableList.of(other, jane)) {
            assertThat(connects(stranger, code, made)).isEqualTo(new GitHubConnected(Optional.empty(), false));
        }
        // Nor does it sign anyone in, and a sign-in's code names nobody.
        assertThat(new TestDevice().connect(port).check(code)).isNull();
        assertThat(connects(sam, signIn(new TestDevice(), "google", SAM), SECRET)).isEqualTo(new GitHubConnected(Optional.empty(), false));
        // It still works for Sam, and then for nobody.
        assertThat(connects(sam, code, SECRET)).isEqualTo(new GitHubConnected(Optional.of(SAM_GITHUB), false));
        assertThat(connects(other, code, SECRET)).isEqualTo(new GitHubConnected(Optional.empty(), false));
        // An account at GitHub that opens someone's account here is theirs, even when an admin named them otherwise since.
        assertThat(devices.setGitHub(SAM, new GitHubUser(1009, "sam-other"))).isTrue();
        String again = code(named(SECRET));
        assertThat(connects(other, again, SECRET)).isEqualTo(new GitHubConnected(Optional.of(SAM_GITHUB), true));

        // A code is over after five minutes, and a page that isn't whole leads nowhere.
        google.onGitHub.set(new GitHubUser(1010, "other-example"));
        String late = code(named(SECRET));
        clock.advance(Duration.ofMinutes(5));
        assertThat(devices.connect(devices.admitted(other.id).orElseThrow(), new ConnectGitHub(late, SECRET))).isEqualTo(new GitHubConnected(Optional.empty(), false));
        assertThat(get("/sign-in/name").statusCode()).isEqualTo(400);
        assertThat(get("/sign-in/name?for=short").statusCode()).isEqualTo(400);
    }

    @Test
    void whoCancelsAtGitHubMayTryAgain()
            throws Exception
    {
        String address = "/sign-in/name?for=" + Devices.keyHash(SECRET.getBytes(UTF_8));
        Browser sam = new Browser(SAM);
        assertThat(sam.cancels("github", sam.opens(address)).body())
                .contains("<title>GitHub isn’t connected</title>", "href=\"" + address + "\"");
        // Nor does GitHub name everyone: some names chat can't show.
        google.onGitHub.set(null);
        HttpResponse<String> unnamed = sam.back("github", sam.opens(address));
        assertThat(unnamed.statusCode()).isEqualTo(502);
        assertThat(unnamed.body()).contains("<title>GitHub didn’t confirm your username</title>", "href=\"" + address + "\"");
        // Google's answer never passes for GitHub's, and each comes back once.
        String state = sam.opens(address);
        assertThat(sam.back("google", state).body()).contains("This sign-in has ended");
        assertThat(sam.back("github", state).body()).contains("This sign-in has ended");
    }

    @Test
    void theCommandMakesFiftyCodesAtMost()
    {
        assertThat(run("codes", "50").lines()).filteredOn(line -> line.matches("[A-Z2-9]{4}(-[A-Z2-9]{4}){3}")).doesNotHaveDuplicates().hasSize(50);
        for (String count : ImmutableList.of("0", "51", "some")) {
            assertThat(run(2, "codes", count)).startsWith("Usage: shifting-server codes");
        }
    }

    /** The page someone sees once GitHub said who they are, for the Mac with this secret. */
    private HttpResponse<String> named(String secret)
            throws Exception
    {
        Browser sam = new Browser(SAM);
        HttpResponse<String> back = sam.back("github", sam.opens("/sign-in/name?for=" + Devices.keyHash(secret.getBytes(UTF_8))));
        assertThat(back.statusCode()).isEqualTo(200);
        return back;
    }

    /** The state a browser takes along from this answer to Google or GitHub. */
    private static String state(HttpResponse<String> away)
    {
        Matcher state = Pattern.compile("state=([A-Za-z0-9_-]{43})").matcher(away.headers().firstValue("Location").orElseThrow());
        assertThat(state.find()).isTrue();
        return state.group(1);
    }

    /** What this Mac hears once it says its person is whom GitHub named for this code. */
    private static GitHubConnected connects(TestDevice mac, String code, String secret)
            throws Exception
    {
        mac.send(new ConnectGitHub(code, secret));
        while (true) {
            if (mac.next() instanceof GitHubConnected answer) {
                return answer;
            }
        }
    }

    private static String code(HttpResponse<String> named)
    {
        Matcher link = Pattern.compile("shifting://github\\?server=test\\.example&amp;code=([A-Z2-9-]{19})").matcher(named.body());
        assertThat(link.find()).isTrue();
        return link.group(1);
    }

    /** The admin's Mac, whose person an admin said is on GitHub. */
    private TestDevice admin()
            throws Exception
    {
        TestDevice admin = new TestDevice().speaksChat();
        admin.connect(port).join(devices.setupCode(), TestServerSocket.HOST);
        assertThat(devices.setGitHub(TestServerSocket.ADMIN, ADMIN_GITHUB)).isTrue();
        return admin;
    }

    /** Codes this admin's Mac makes. */
    private static List<String> made(TestDevice admin, int count)
            throws Exception
    {
        admin.send(new InviteCodes(InviteCodes.Action.MAKE, OptionalInt.of(count), Optional.empty()));
        return codes(admin, codes -> codes.left() == count).newest().stream().map(People.Code::code).collect(toImmutableList());
    }

    /** What a Mac says once its person turned chat on, each time it connects. */
    private static void turnsChatOn(TestDevice mac)
            throws Exception
    {
        mac.send(new Chat(new ChatFrame.Repositories(ImmutableList.of("example/harbor"))));
        mac.send(new Chat(new ChatFrame.CatchUp(ImmutableList.of())));
        mac.talk(ChatFrame.CaughtUp.class, heard -> true);
    }

    private String accountId(String email)
    {
        return accounts.findByEmail(email).orElseThrow().getId();
    }

    /** New invite codes of the server's own, which nobody gave out. */
    private List<String> codes(int count)
    {
        return devices.makeInviteCodes(count, Optional.empty());
    }

    private static People.Codes codes(TestDevice admin, Predicate<People.Codes> matches)
            throws Exception
    {
        return admin.people(heard -> matches.test(heard.codes().orElseThrow())).codes().orElseThrow();
    }

    /** What signing in leads to with this account at Google or GitHub, as its email is now. */
    private SignInAnswer answer(String id, String email)
            throws Exception
    {
        return answer(new TestDevice(), id, email);
    }

    private SignInAnswer answer(TestDevice device, String id, String email)
    {
        return devices.signIn(new SignedIn(id, email, Optional.empty()), Devices.keyHash(device.keys.getPublic().getEncoded()));
    }

    /** A Mac whose person signed in with this account there, waiting for a device of the account with this email. */
    private TestDevice asking(String id, String email)
            throws Exception
    {
        TestDevice mac = new TestDevice();
        mac.connect(port).asks(email, ((Code) answer(mac, id, email)).code(), TestServerSocket.HOST);
        assertThat(((Request) mac.next()).state()).isEqualTo(Request.State.WAITING);
        return mac;
    }

    /** Someone who has an account by a code, on their first Mac, which has chat. The page makes none for whoever comes with Google, so theirs is made here. */
    private TestDevice joined(String with, String email, String code)
            throws Exception
    {
        if (with.equals("google")) {
            assertThat(devices.register(new SignedIn("google:" + email, email, Optional.empty()), Optional.of(code))).isInstanceOf(Registered.class);
        }
        else {
            Browser browser = new Browser(email);
            assertThat(browser.back(with, browser.leaves(with, code)).statusCode()).isEqualTo(303);
        }
        TestDevice mac = new TestDevice().speaksChat();
        mac.connect(port).join(signIn(mac, with, email), TestServerSocket.HOST);
        return mac;
    }

    /** Signs in as this person for this device: the code the page hands Shifting. */
    private String signIn(TestDevice device, String with, String email)
            throws Exception
    {
        Matcher link = LINK.matcher(signedIn(device, with, email).body());
        assertThat(link.find()).isTrue();
        return link.group(1);
    }

    /** The page this person sees once they come back from Google or GitHub. */
    private HttpResponse<String> signedIn(TestDevice device, String with, String email)
            throws Exception
    {
        Browser browser = new Browser(email);
        HttpResponse<String> back = browser.back(with, browser.opens("/sign-in?key=" + device.asker() + "&with=" + with));
        assertThat(back.statusCode()).isEqualTo(200);
        return back;
    }

    /** Someone's browser, where they pick the account with this email at Google and GitHub, and the cookie it keeps. */
    private final class Browser
    {
        private final String email;
        private String cookie = "other=1";

        private Browser(String email)
        {
            this.email = email;
        }

        /** Types a code and continues with GitHub, for the Shifting with this key, if one led here. */
        private HttpResponse<String> sends(String with, String code, String... key)
                throws Exception
        {
            return kept(post("/register", "with=" + with + "&code=" + URLEncoder.encode(code, UTF_8) + (key.length == 0 ? "" : "&key=" + key[0]), OURS, Optional.of(cookie)));
        }

        /** Follows a link that leads to Google or GitHub: the state it takes along. */
        private String opens(String path)
                throws Exception
        {
            return state(kept(page(path)));
        }

        /** Goes off to GitHub with a code that works: the state it takes along. */
        private String leaves(String with, String code)
                throws Exception
        {
            HttpResponse<String> away = sends(with, code);
            assertThat(away.statusCode()).isEqualTo(303);
            return state(away);
        }

        private HttpResponse<String> back(String with, String state)
                throws Exception
        {
            google.picked.set(email);
            return page("/sign-in/" + with + "?state=" + state + "&code=4/0Ab");
        }

        private HttpResponse<String> cancels(String with, String state)
                throws Exception
        {
            return page("/sign-in/" + with + "?state=" + state + "&error=access_denied");
        }

        private HttpResponse<String> page(String path)
                throws Exception
        {
            return open(path, MAC, Optional.of(cookie));
        }

        private HttpResponse<String> kept(HttpResponse<String> answer)
        {
            answer.headers().firstValue("Set-Cookie").ifPresent(kept -> cookie = kept.split(";")[0]);
            return answer;
        }
    }

    private HttpResponse<String> post(String path, String form, List<String> headers, Optional<String> cookie)
            throws Exception
    {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("User-Agent", MAC)
                .headers(headers.toArray(String[]::new)).header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form));
        cookie.ifPresent(kept -> request.header("Cookie", kept));
        return TestDevice.CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path)
            throws Exception
    {
        return open(path, MAC, Optional.empty());
    }

    private HttpResponse<String> open(String path, String browser, Optional<String> cookie)
            throws Exception
    {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("User-Agent", browser);
        cookie.ifPresent(kept -> request.header("Cookie", kept));
        return TestDevice.CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String run(String... arguments)
    {
        return run(0, arguments);
    }

    private String run(int status, String... arguments)
    {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThat(commands.run(arguments, new PrintStream(out, true, UTF_8))).isEqualTo(status);
        return out.toString(UTF_8);
    }

    private static Path folder()
    {
        try {
            return Files.createTempDirectory("shifting-invite-codes-test");
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }
}
