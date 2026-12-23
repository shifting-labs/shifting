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
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.server.TestOpenSignUp.StandInGoogle;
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
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/** Signing up with an invite code: whoever has one that still works gets in, and people there chat. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "shifting.server.host=" + TestServerSocket.HOST,
        "shifting.server.admin=" + TestServerSocket.ADMIN,
        "shifting.server.behind-proxy=true",
        "shifting.server.signup=code",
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
    private static final Pattern LINK = Pattern.compile("shifting://join\\?server=test\\.example&amp;invite=([A-Z2-9-]{19})");
    private static final Path DATA = folder();

    @LocalServerPort
    private int port;
    @Autowired
    private Devices devices;
    @Autowired
    private Commands commands;
    @Autowired
    private StandInGoogle google;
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
    }

    @Test
    void aCodeMakesOneAccount()
            throws Exception
    {
        List<String> links = links(2);
        Optional<String> invited = Optional.of(open(links.getFirst()));

        // Someone new gets no further without a code, or with one nobody made.
        assertThat(signIn(new TestDevice(), "google", JANE, Optional.empty())).isEmpty();
        assertThat(signIn(new TestDevice(), "google", JANE, Optional.of("invite=ABCD-EFGH-JKLM-NPQR"))).isEmpty();
        assertThat(signIn(new TestDevice(), "google", JANE, Optional.of("invite=nonsense"))).isEmpty();

        // Two sign in with the same code: it's whoever finishes first who has the account.
        TestDevice jane = new TestDevice();
        TestDevice sam = new TestDevice();
        String janes = signIn(jane, "google", JANE, invited).orElseThrow();
        String sams = signIn(sam, "google", SAM, invited).orElseThrow();
        assertThat(jane.speaksChat().connect(port).join(janes, TestServerSocket.HOST).features()).containsExactly(ChatFrame.FEATURE);
        sam.connect(port).joins(sams, TestServerSocket.HOST);
        assertThat(sam.closeCode()).isEqualTo(4403);
        assertThat(signIn(new TestDevice(), "google", SAM, invited)).isEmpty();
        assertThat(run("codes")).contains(links.getFirst() + "  used by jane@example.com ").contains(links.getLast() + "  open");

        // Whoever has an account needs no code, for their next Mac either.
        assertThat(signIn(new TestDevice(), "github", JANE, Optional.empty())).isPresent();

        // The code says who used it, so it goes with their account.
        assertThat(run("remove", JANE)).startsWith("Removed");
        assertThat(run("codes").lines()).containsExactly(links.getLast() + "  open");
    }

    @Test
    void whoSignsInWithGitHubChatsByTheirNameThere()
            throws Exception
    {
        List<String> links = links(3);
        GitHubUser user = new GitHubUser(1002, "jane-example");
        google.onGitHub.set(user);
        TestDevice jane = joined("github", JANE, links.get(0));
        assertThat(accounts.findByEmail(JANE).orElseThrow().getGitHub()).hasValue(user);
        assertThat(jane.chat(state -> true).friends()).isEmpty();

        // One person has each GitHub user, so signing in there again with another email brings none.
        joined("github", "jane@work.example", links.get(1));
        assertThat(accounts.findByEmail("jane@work.example").orElseThrow().getGitHub()).isEmpty();
        assertThat(jane.pollChat(300)).isNull();

        // Google doesn't say who someone is on GitHub; an admin may.
        TestDevice sam = joined("google", SAM, links.get(2));
        assertThat(sam.pollChat(300)).isNull();
        assertThat(devices.setGitHub(SAM, new GitHubUser(1003, "sam-example"))).isTrue();
    }

    @Test
    void aLinkLeavesItsCodeInTheBrowser()
            throws Exception
    {
        HttpResponse<String> link = get("/invite/ABCD-EFGH-JKLM-NPQR", Optional.empty());
        assertThat(link.statusCode()).isEqualTo(200);
        assertThat(link.headers().firstValue("Set-Cookie").orElseThrow().split("; "))
                .contains("invite=ABCD-EFGH-JKLM-NPQR", "Path=/sign-in", "Secure", "HttpOnly", "SameSite=Lax");
        assertThat(link.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(get("/invite/ABCD", Optional.empty()).statusCode()).isEqualTo(404);
        assertThat(get("/invite/ABCD-EFGH-JKLM-NPQR%0d%0aX:y", Optional.empty()).statusCode()).isGreaterThanOrEqualTo(400);
    }

    @Test
    void theCommandMakesFiftyCodesAtMost()
    {
        assertThat(links(50)).doesNotHaveDuplicates().hasSize(50);
        for (String count : ImmutableList.of("0", "51", "some")) {
            assertThat(run(2, "codes", count)).startsWith("Usage: shifting-server codes");
        }
    }

    /** New invite codes' links, as the command prints them. */
    private List<String> links(int count)
    {
        return run("codes", "" + count).lines().filter(line -> line.startsWith("https://test.example/invite/")).collect(toImmutableList());
    }

    /** What the browser keeps once it opened an invite code's link. */
    private String open(String link)
            throws Exception
    {
        return get(URI.create(link).getPath(), Optional.empty()).headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    }

    /** Someone new on a Mac with chat, signed in with a code's link and joined. */
    private TestDevice joined(String with, String email, String link)
            throws Exception
    {
        TestDevice mac = new TestDevice().speaksChat();
        mac.connect(port).join(signIn(mac, with, email, Optional.of(open(link))).orElseThrow(), TestServerSocket.HOST);
        return mac;
    }

    /** Signs in as this person in a browser that keeps this cookie: the code the page hands Shifting, when they get that far. */
    private Optional<String> signIn(TestDevice device, String with, String email, Optional<String> cookie)
            throws Exception
    {
        google.picked.set(email);
        String key = Devices.keyHash(device.keys.getPublic().getEncoded());
        URI there = URI.create(get("/sign-in?key=" + key + "&with=" + with, cookie).headers().firstValue("Location").orElseThrow());
        Matcher state = Pattern.compile("state=([A-Za-z0-9_-]+)").matcher(there.getQuery());
        assertThat(state.find()).isTrue();
        HttpResponse<String> back = get("/sign-in/" + with + "?state=" + state.group(1) + "&code=4/0Ab", cookie);
        assertThat(back.statusCode()).isEqualTo(200);
        Matcher link = LINK.matcher(back.body());
        return link.find() ? Optional.of(link.group(1)) : Optional.empty();
    }

    private HttpResponse<String> get(String path, Optional<String> cookie)
            throws Exception
    {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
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
