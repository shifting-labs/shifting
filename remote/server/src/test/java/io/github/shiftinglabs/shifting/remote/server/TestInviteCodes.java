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
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Chat;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ConnectGitHub;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Decide;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.GitHubConnected;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Invitation;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.InviteCodes;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.People;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.StartOver;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import io.github.shiftinglabs.shifting.remote.server.Devices.Code;
import io.github.shiftinglabs.shifting.remote.server.Devices.NoCode;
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
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Predicate;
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
        "shifting.server.download=https://example.com/Shifting.dmg",
        "shifting.server.privacy=https://example.com/privacy.html",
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
    private static final Pattern LINK = Pattern.compile("shifting://join\\?server=test\\.example&amp;invite=([A-Z2-9-]{19})");
    private static final Path DATA = folder();

    @LocalServerPort
    private int port;
    @Autowired
    private Devices devices;
    @Autowired
    private Commands commands;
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
        // Before anything connects, Shifting shows who the person will be.
        TestDevice next = new TestDevice();
        Invitation invitation = (Invitation) next.connect(port).check(signIn(next, "github", JANE, Optional.empty()).orElseThrow());
        assertThat(invitation.github()).hasValue(user);

        // Google doesn't say who someone is on GitHub; an admin may.
        TestDevice sam = joined("google", SAM, links.get(1));
        assertThat(sam.pollChat(300)).isNull();
        GitHubUser named = new GitHubUser(1003, "sam-example");
        assertThat(devices.setGitHub(SAM, named)).isTrue();

        // An admin may be wrong, so that doesn't let the GitHub user into the account: they're new here, and nameless, as one person has each.
        google.onGitHub.set(named);
        joined("github", "other@example.com", links.get(2));
        assertThat(accounts.findByEmail("other@example.com").orElseThrow().getGitHub()).isEmpty();
        assertThat(jane.pollChat(300)).isNull();
    }

    @Test
    void someoneWhoseEmailOrNameChangesIsStillWhoTheyWere()
            throws Exception
    {
        google.onGitHub.set(new GitHubUser(1002, "jane-example"));
        TestDevice jane = joined("github", JANE, links(1).getFirst());
        String accountId = accounts.findByEmail(JANE).orElseThrow().getId();

        // Their next Mac takes no invite code, and asks the first one. Their old name on GitHub may be someone else's by now.
        GitHubUser renamed = new GitHubUser(1002, "jane-renamed");
        google.onGitHub.set(renamed);
        TestDevice next = new TestDevice();
        String code = signIn(next, "github", "Jane@New.example", Optional.empty()).orElseThrow();
        Invitation invitation = (Invitation) new TestDevice().connect(port).check(code);
        assertThat(invitation.email()).isEqualTo("jane@new.example");
        assertThat(invitation.nextDevice()).isTrue();
        next.connect(port).asks(invitation.email(), code, TestServerSocket.HOST);
        assertThat(((Request) next.next()).devices()).hasValueSatisfying(devices -> assertThat(devices).hasSize(1));
        assertThat(jane.account(account -> !account.waiting().isEmpty()).email()).isEqualTo("jane@new.example");
        assertThat(accounts.findByEmail("jane@new.example").orElseThrow().getId()).isEqualTo(accountId);
        assertThat(accounts.findById(accountId).orElseThrow().getGitHub()).hasValue(renamed);

        // A Mac that still waits goes along when the email changes once more, and so does the invite code they used.
        assertThat(signIn(new TestDevice(), "github", "jane@newer.example", Optional.empty())).isPresent();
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
    void anAccountThereOpensOneHereOnlyOnceADeviceCameInWithIt()
            throws Exception
    {
        google.onGitHub.set(new GitHubUser(1002, "jane-example"));
        TestDevice jane = joined("github", JANE, links(1).getFirst());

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

        // Started over, the account opens only with what that was done with.
        TestDevice last = asking("google:8", JANE);
        last.send(new StartOver());
        assertThat(last.next()).isInstanceOf(Welcome.class);
        assertThat(answer("github:1002", SAM)).isEqualTo(NoCode.NO_INVITE_CODE);
        assertThat(answer("google:7", SAM)).isEqualTo(NoCode.NO_INVITE_CODE);
        assertThat(answer("google:8", SAM)).isInstanceOf(Code.class);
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

        List<String> links = links(2);
        google.onGitHub.set(new GitHubUser(1002, "jane-example"));
        joined("github", JANE, links.getFirst());
        joined("google", SAM, links.getLast());
        assertThat(answer("github:1002", SAM)).isInstanceOf(Code.class);
        assertThat(accounts.findAll()).extracting(AccountEntity::getEmail).containsExactlyInAnyOrder(TestServerSocket.ADMIN, JANE, SAM);
    }

    @Test
    void aLinkLeavesItsCodeInTheBrowser()
            throws Exception
    {
        String path = URI.create(links(1).getFirst()).getPath();
        String code = path.substring("/invite/".length());
        HttpResponse<String> link = get(path, Optional.empty());
        assertThat(link.statusCode()).isEqualTo(200);
        assertThat(link.headers().firstValue("Set-Cookie").orElseThrow().split("; "))
                .contains("invite=" + code, "Path=/sign-in", "Secure", "HttpOnly", "SameSite=Lax");
        assertThat(link.headers().firstValue("Cache-Control")).hasValue("no-store, no-transform");
        assertThat(link.body()).contains("<title>You’re invited to test.example</title>", "href=\"https://example.com/Shifting.dmg\"",
                "href=\"shifting://sign-in?server=test.example\"", "This browser keeps your code", ">" + code + "<").doesNotContain("Send the link to your Mac");
        // An iPhone can't run Shifting for Mac, so there it's about getting the invite to one.
        HttpResponse<String> phone = open(path, "Mozilla/5.0 (iPhone; CPU iPhone OS 19_0 like Mac OS X) AppleWebKit/605.1.15");
        assertThat(phone.body()).contains("Send the link to your Mac", ">" + code + "<").doesNotContain("Shifting.dmg", "shifting://");

        // The sign-in page then says the code is ready, for as long as it makes an account.
        String choose = "/sign-in?key=" + Devices.keyHash(new TestDevice().keys.getPublic().getEncoded());
        Optional<String> kept = Optional.of("invite=" + code);
        assertThat(get(choose, kept).body()).contains("Your invite code is ready:", ">" + code + "<", "<p>Either one makes your account.</p>", "by your GitHub username in Chat",
                "<a href=\"https://example.com/privacy.html\" target=\"_blank\">What we keep about you</a>");
        assertThat(get(choose, Optional.empty()).body()).contains("New here? Either one makes your account, with an invite code.").doesNotContain("is ready");
        // One pasted into Shifting comes with the page's address, and stays in the browser from there.
        HttpResponse<String> pasted = get(choose + "&invite=" + code, Optional.empty());
        assertThat(pasted.body()).contains("Your invite code is ready:", ">" + code + "<");
        assertThat(pasted.headers().firstValue("Set-Cookie").orElseThrow()).startsWith("invite=" + code + ";");
        joined("google", JANE, "https://test.example" + path);
        assertThat(get(choose, kept).body()).doesNotContain("is ready");
        HttpResponse<String> used = get(path, Optional.empty());
        assertThat(used.body()).contains("This invite was used already", "href=\"shifting://sign-in?server=test.example\"");
        assertThat(used.headers().firstValue("Set-Cookie")).isEmpty();

        // One nobody made, one cut short, and one that would write a header of its own.
        for (String wrong : ImmutableList.of("/invite/ABCD-EFGH-JKLM-NPQR", "/invite/ABCD")) {
            HttpResponse<String> unknown = get(wrong, Optional.empty());
            assertThat(unknown.statusCode()).isEqualTo(404);
            assertThat(unknown.body()).contains("This invite doesn’t work");
            assertThat(unknown.headers().firstValue("Set-Cookie")).isEmpty();
        }
        assertThat(get("/invite/ABCD-EFGH-JKLM-NPQR%0d%0aX:y", Optional.empty()).statusCode()).isGreaterThanOrEqualTo(400);
    }

    @Test
    void whoeverComesWithoutALinkTypesTheCode()
            throws Exception
    {
        String link = links(1).getFirst();
        String code = link.substring(link.lastIndexOf('/') + 1);
        TestDevice jane = new TestDevice();
        google.picked.set(JANE);
        HttpResponse<String> asked = signedIn(jane, "google", Optional.empty());
        assertThat(asked.body()).contains("<title>Enter your invite code</title>", "jane@example.com is new here.").doesNotContain("doesn’t work", "shifting://");
        Matcher state = Pattern.compile("name=\"state\" value=\"([A-Za-z0-9_-]{43})\"").matcher(asked.body());
        assertThat(state.find()).isTrue();

        // What was typed stays to correct, as text whatever it holds, and the person needn't sign in again.
        HttpResponse<String> wrong = type(state.group(1), "\"><b>ABCD-EFGH-JKLM-NPQR");
        assertThat(wrong.body()).contains("This code doesn’t work.", "aria-invalid=\"true\"", "value=\"&quot;&gt;&lt;b&gt;ABCD-EFGH-JKLM-NPQR\"", state.group(1))
                .doesNotContain("<b>ABCD");
        assertThat(type("unknown", code).statusCode()).isEqualTo(400);

        // People type it as they like.
        HttpResponse<String> right = type(state.group(1), " " + code.toLowerCase(Locale.ROOT).replace("-", " ") + " ");
        assertThat(right.body()).contains("As jane@example.com.");
        Matcher made = LINK.matcher(right.body());
        assertThat(made.find()).isTrue();
        assertThat(type(state.group(1), code).body()).contains("This sign-in has ended");
        jane.speaksChat().connect(port).join(made.group(1), TestServerSocket.HOST);
        assertThat(run("codes")).contains(link + "  used by jane@example.com ");
        assertThat(get("/sign-in/code", Optional.empty()).body()).contains("This sign-in has ended");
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
        assertThat(get("/invite/" + made.getFirst().code(), Optional.empty()).statusCode()).isEqualTo(404);

        // Who used one shows after those left, and it can't be deleted any more.
        TestDevice jane = joined("google", JANE, "https://test.example/invite/" + made.get(1).code());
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
    void aLinkNamesItsAdminWhileItsCodeWorks()
            throws Exception
    {
        TestDevice admin = admin();
        List<String> made = made(admin, 3);
        String link = "/invite/" + made.getFirst();
        // They have no chat yet, so there's nobody to meet.
        assertThat(get(link, Optional.empty()).body()).contains("<title>You’re invited to test.example</title>").doesNotContain("admin-example");
        turnsChatOn(admin);
        assertThat(get(link, Optional.empty()).body())
                .contains("<title>admin-example invited you to chat</title>", "<span class=\"face\">AE</span>", "Shifting is a Mac app", "This browser keeps your code")
                .doesNotContain("You’re invited to", "href=\"http://", "src=");
        assertThat(open(link, "Mozilla/5.0 (iPhone; CPU iPhone OS 19_0 like Mac OS X)").body())
                .contains("<title>admin-example invited you to chat</title>", "Send the link to your Mac", ">" + made.getFirst() + "<");

        // Nobody learns who runs this from a code that makes no account, nor from one nobody in chat made.
        joined("google", JANE, "https://test.example" + link);
        admin.send(new InviteCodes(InviteCodes.Action.DELETE, OptionalInt.empty(), Optional.of(made.getLast())));
        codes(admin, codes -> codes.left() == 1);
        for (String nobodys : ImmutableList.of(link, "/invite/" + made.getLast(), "/invite/ABCD-EFGH-JKLM-NPQR", "/invite/ABCD", URI.create(links(1).getFirst()).getPath())) {
            assertThat(get(nobodys, Optional.empty()).body()).doesNotContain("admin-example", "invited you to chat");
        }

        // Gone, their codes still work, without a name.
        assertThat(devices.setAdmin(JANE, true)).isTrue();
        assertThat(run("remove", TestServerSocket.ADMIN)).startsWith("Removed");
        assertThat(get("/invite/" + made.get(1), Optional.empty()).body()).contains("<title>You’re invited to test.example</title>", ">" + made.get(1) + "<");
    }

    @Test
    void whoeverComesWithACodeMeetsItsAdminInChat()
            throws Exception
    {
        TestDevice admin = admin();
        turnsChatOn(admin);
        String code = made(admin, 1).getFirst();
        google.onGitHub.set(JANE_GITHUB);
        TestDevice jane = joined("github", JANE, "https://test.example/invite/" + code);
        assertThat(jane.account(heard -> true).invitedBy()).hasValue(ADMIN_GITHUB);
        assertThat(codes(admin, codes -> codes.used() == 1).newest()).singleElement().satisfies(used -> {
            assertThat(used.madeBy()).hasValue(TestServerSocket.ADMIN);
            assertThat(used.friend()).isEmpty();
        });

        jane.send(new Chat(new ChatFrame.CatchUp(ImmutableList.of())));
        ChatFrame.Conversation told = admin.talk(ChatFrame.Conversation.class, heard -> heard.unread() == 1);
        assertThat(told.status()).isEqualTo(ChatFrame.Conversation.Status.OPEN);
        ChatFrame.Messages line = admin.talk(ChatFrame.Messages.class, heard -> heard.conversation().equals(told.id()));
        assertThat(line.messages()).singleElement().satisfies(message -> {
            assertThat(message.event()).hasValue(ChatFrame.Message.Event.JOINED);
            assertThat(message.from()).isEqualTo(JANE_GITHUB);
            assertThat(message.text()).isEqualTo("admin-example");
        });
        assertThat(jane.talk(ChatFrame.Conversation.class, heard -> heard.id().equals(told.id())).unread()).isZero();
        admin.chat(state -> state.friends().stream().anyMatch(friend -> friend.github().equals(JANE_GITHUB)));
        jane.chat(state -> state.friends().stream().anyMatch(friend -> friend.github().equals(ADMIN_GITHUB)));
        assertThat(codes(admin, codes -> codes.newest().getFirst().friend().isPresent()).newest().getFirst().friend()).hasValue(JANE_GITHUB);
        assertThat(jane.account(heard -> heard.invitedBy().isEmpty()).email()).isEqualTo(JANE);

        // It's once: whoever ends it isn't brought back by turning chat on again.
        jane.send(new Chat(new ChatFrame.Unfriend(ADMIN_GITHUB.id())));
        jane.chat(state -> state.friends().isEmpty());
        turnsChatOn(jane);
        turnsChatOn(admin);
        assertThat(chats.state(accountId(JANE)).orElseThrow().friends()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_message", Integer.class)).isEqualTo(1);
    }

    @Test
    void theyMeetWhoeverTurnsChatOnLast()
            throws Exception
    {
        TestDevice admin = admin();
        List<String> made = made(admin, 3);
        google.onGitHub.set(JANE_GITHUB);
        joined("github", JANE, "https://test.example/invite/" + made.get(0));
        google.onGitHub.set(null);
        joined("google", SAM, "https://test.example/invite/" + made.get(1));
        String adminId = accountId(TestServerSocket.ADMIN);
        String janeId = accountId(JANE);
        assertThat(chats.meet(janeId)).isEqualTo(Chats.Handled.nothing());
        assertThat(devices.account(janeId).orElseThrow().invitedBy()).isEmpty();
        // Nobody is on GitHub here before an admin or GitHub says who they are.
        assertThat(chats.meet(accountId(SAM))).isEqualTo(Chats.Handled.nothing());

        Chats.Handled met = chats.meet(adminId);
        assertThat(met.changed()).containsExactlyInAnyOrder(adminId, janeId);
        assertThat(met.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.accountId()).isEqualTo(adminId);
            assertThat(alert.from()).isEqualTo("jane-example");
            assertThat(alert.text()).hasValue("Joined with your invite");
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
        TestDevice admin = admin();
        turnsChatOn(admin);
        List<String> made = made(admin, 2);
        String adminId = accountId(TestServerSocket.ADMIN);
        google.onGitHub.set(JANE_GITHUB);
        joined("github", JANE, "https://test.example/invite/" + made.get(0));
        google.onGitHub.set(SAM_GITHUB);
        joined("github", SAM, "https://test.example/invite/" + made.get(1));

        // Someone found before they turned chat on, and blocked.
        chats.handle(accountId(JANE), new ChatFrame.Settings(chats.state(accountId(JANE)).orElseThrow().privacy(), chats.state(accountId(JANE)).orElseThrow().notifications()));
        chats.handle(adminId, new ChatFrame.Find("jane-example"));
        chats.handle(adminId, new ChatFrame.Block(JANE_GITHUB.id()));
        assertThat(chats.state(adminId).orElseThrow().blocked()).hasSize(1);
        assertThat(chats.meet(accountId(JANE)).tells()).isEmpty();
        assertThat(chats.state(accountId(JANE)).orElseThrow().friends()).isEmpty();
        // Taken off the blocked, they're still two people who never met.
        chats.handle(adminId, new ChatFrame.Unblock(JANE_GITHUB.id()));
        assertThat(chats.meet(accountId(JANE))).isEqualTo(Chats.Handled.nothing());

        assertThat(devices.suspend(SAM)).isTrue();
        assertThat(chats.meet(accountId(SAM))).isEqualTo(Chats.Handled.nothing());
        assertThat(devices.unsuspend(SAM)).isTrue();
        assertThat(chats.meet(accountId(SAM)).changed()).hasSize(2);
    }

    @Test
    void whoCameWithGoogleHasGitHubSayWhoTheyAre()
            throws Exception
    {
        TestDevice admin = admin();
        turnsChatOn(admin);
        TestDevice sam = joined("google", SAM, "https://test.example/invite/" + made(admin, 1).getFirst());
        assertThat(sam.account(heard -> true)).satisfies(account -> {
            assertThat(account.connectsGitHub()).isTrue();
            assertThat(account.invitedBy()).hasValue(ADMIN_GITHUB);
        });

        // GitHub is asked for nothing but what anyone can see there.
        HttpResponse<String> away = get("/sign-in/name?for=" + Devices.keyHash(SECRET.getBytes(UTF_8)), Optional.empty());
        assertThat(away.statusCode()).isEqualTo(302);
        assertThat(away.headers().firstValue("Location").orElseThrow()).startsWith("https://github.com/login/oauth/authorize?client_id=github-client&")
                .contains("scope=&", "code_challenge=", "redirect_uri=https://test.example/sign-in/github&");
        google.onGitHub.set(SAM_GITHUB);
        HttpResponse<String> named = named(SECRET);
        assertThat(named.body()).contains("<title>GitHub is connected</title>", "You’re sam-example in Chat. Shifting opens by itself and turns it on.")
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
        List<String> links = links(3);
        google.onGitHub.set(JANE_GITHUB);
        TestDevice jane = joined("github", JANE, links.get(0));
        TestDevice sam = joined("google", SAM, links.get(1));
        TestDevice other = joined("google", "other@example.com", links.get(2));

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
        assertThat(connects(sam, signIn(new TestDevice(), "google", SAM, Optional.empty()).orElseThrow(), SECRET)).isEqualTo(new GitHubConnected(Optional.empty(), false));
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
        assertThat(get("/sign-in/name", Optional.empty()).statusCode()).isEqualTo(400);
        assertThat(get("/sign-in/name?for=short", Optional.empty()).statusCode()).isEqualTo(400);
    }

    @Test
    void whoCancelsAtGitHubMayTryAgain()
            throws Exception
    {
        String address = "/sign-in/name?for=" + Devices.keyHash(SECRET.getBytes(UTF_8));
        assertThat(get("/sign-in/github?error=access_denied&state=" + state(address), Optional.empty()).body())
                .contains("<title>GitHub isn’t connected</title>", "href=\"" + address + "\"");
        // Nor does GitHub name everyone: some names chat can't show.
        google.onGitHub.set(null);
        HttpResponse<String> unnamed = get("/sign-in/github?code=4/0Ab&state=" + state(address), Optional.empty());
        assertThat(unnamed.statusCode()).isEqualTo(502);
        assertThat(unnamed.body()).contains("<title>GitHub didn’t confirm your username</title>", "href=\"" + address + "\"");
        // Google's answer never passes for GitHub's, and each comes back once.
        String state = state(address);
        assertThat(get("/sign-in/google?code=4/0Ab&state=" + state, Optional.empty()).body()).contains("This sign-in has ended");
        assertThat(get("/sign-in/github?code=4/0Ab&state=" + state, Optional.empty()).body()).contains("This sign-in has ended");
    }

    @Test
    void theCommandMakesFiftyCodesAtMost()
    {
        assertThat(links(50)).doesNotHaveDuplicates().hasSize(50);
        for (String count : ImmutableList.of("0", "51", "some")) {
            assertThat(run(2, "codes", count)).startsWith("Usage: shifting-server codes");
        }
    }

    /** The page someone sees once GitHub said who they are, for the Mac with this secret. */
    private HttpResponse<String> named(String secret)
            throws Exception
    {
        HttpResponse<String> back = get("/sign-in/github?code=4/0Ab&state=" + state("/sign-in/name?for=" + Devices.keyHash(secret.getBytes(UTF_8))), Optional.empty());
        assertThat(back.statusCode()).isEqualTo(200);
        return back;
    }

    /** The state a browser takes along from this page to Google or GitHub. */
    private String state(String page)
            throws Exception
    {
        Matcher state = Pattern.compile("state=([A-Za-z0-9_-]{43})").matcher(get(page, Optional.empty()).headers().firstValue("Location").orElseThrow());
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

    /** New invite codes' links, as the command prints them. */
    private List<String> links(int count)
    {
        return run("codes", "" + count).lines().filter(line -> line.startsWith("https://test.example/invite/")).collect(toImmutableList());
    }

    private static People.Codes codes(TestDevice admin, Predicate<People.Codes> matches)
            throws Exception
    {
        return admin.people(heard -> matches.test(heard.codes().orElseThrow())).codes().orElseThrow();
    }

    /** What the browser keeps once it opened an invite code's link. */
    private String open(String link)
            throws Exception
    {
        return get(URI.create(link).getPath(), Optional.empty()).headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    }

    /** What signing in leads to with this account at Google or GitHub, as its email is now, without an invite code. */
    private SignInAnswer answer(String id, String email)
            throws Exception
    {
        return answer(new TestDevice(), id, email);
    }

    private SignInAnswer answer(TestDevice device, String id, String email)
    {
        return devices.signIn(new SignedIn(id, email, Optional.empty()), Devices.keyHash(device.keys.getPublic().getEncoded()), Optional.empty());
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
        Matcher link = LINK.matcher(signedIn(device, with, cookie).body());
        return link.find() ? Optional.of(link.group(1)) : Optional.empty();
    }

    /** The page someone sees once they come back from Google or GitHub. */
    private HttpResponse<String> signedIn(TestDevice device, String with, Optional<String> cookie)
            throws Exception
    {
        String key = Devices.keyHash(device.keys.getPublic().getEncoded());
        URI there = URI.create(get("/sign-in?key=" + key + "&with=" + with, cookie).headers().firstValue("Location").orElseThrow());
        Matcher state = Pattern.compile("state=([A-Za-z0-9_-]+)").matcher(there.getQuery());
        assertThat(state.find()).isTrue();
        HttpResponse<String> back = get("/sign-in/" + with + "?state=" + state.group(1) + "&code=4/0Ab", cookie);
        assertThat(back.statusCode()).isEqualTo(200);
        return back;
    }

    private HttpResponse<String> type(String state, String code)
            throws Exception
    {
        return TestDevice.CLIENT.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/sign-in/code"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("state=" + state + "&code=" + URLEncoder.encode(code, UTF_8))).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, Optional<String> cookie)
            throws Exception
    {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("User-Agent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7)");
        cookie.ifPresent(kept -> request.header("Cookie", kept));
        return TestDevice.CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> open(String path, String browser)
            throws Exception
    {
        return TestDevice.CLIENT.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("User-Agent", browser).build(),
                HttpResponse.BodyHandlers.ofString());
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
