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
package io.github.shiftinglabs.shifting.integration.google.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccount;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccountsListener;
import io.github.shiftinglabs.shifting.integration.google.GoogleAttachment;
import io.github.shiftinglabs.shifting.integration.google.GoogleFailure;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailPage;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailThread;
import io.github.shiftinglabs.shifting.integration.google.GoogleMessage;
import io.github.shiftinglabs.shifting.integration.google.GoogleOutgoingMail;
import io.github.shiftinglabs.shifting.integration.google.GoogleStatus;
import io.github.shiftinglabs.shifting.integration.google.UnconfirmedMailException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestDefaultGoogleMailbox
{
    private static final GoogleOutgoingMail HELLO =
            new GoogleOutgoingMail(ImmutableList.of("riley@example.com"), ImmutableList.of(), "Hello", "Hi.", Optional.empty(), Optional.empty());
    private static final String UNCONFIRMED = "Sending could not be confirmed. Check Sent mail and Drafts in Gmail before trying again.";

    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkspaceConnector connector = mock(WorkspaceConnector.class);
    private final WorkspaceConnector.Session session = mock(WorkspaceConnector.Session.class);
    private final AppSettingsStore settings = mock(AppSettingsStore.class);
    private final DefaultGoogleWorkspace accounts = new DefaultGoogleWorkspace(connector, settings, mapper, GoogleAccountsListener.NONE);
    @TempDir
    private Path temporary;
    private DefaultGoogleMailbox mailbox;
    private String profile;

    @BeforeEach
    void setup()
            throws Exception
    {
        when(settings.get(anyString())).thenReturn(Optional.empty());
        when(connector.installed()).thenReturn(true);
        when(connector.open(anyString(), any(Boolean.class), any(Runnable.class))).thenReturn(session);
        when(session.alive()).thenReturn(true);
        when(session.calls(anyList())).thenAnswer(invocation -> invocation.<List<WorkspaceConnector.Session.Call>>getArgument(0).stream()
                .map(call -> session.call(call.tool(), call.arguments()))
                .toList());
        when(session.call(eq("people_getMe"), anyMap())).thenReturn(json("{\"resourceName\":\"people/one\",\"emailAddresses\":[{\"value\":\"jamie@example.com\"}]}"));
        accounts.addAccount();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (accounts.status().signIn().isPresent() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        GoogleStatus status = accounts.status();
        profile = status.accounts().getFirst().profile();
        mailbox = new DefaultGoogleMailbox(accounts, temporary.resolve("attachments"));
    }

    @AfterEach
    void cleanup()
    {
        mailbox.close();
        accounts.close();
    }

    @Test
    void listsAPageWithItsFlagsFromMetadataReads()
            throws Exception
    {
        when(session.call(eq("gmail_search"), argThat(args -> "in:inbox".equals(args.get("query")))))
                .thenReturn(json("{\"messages\":[{\"id\":\"m1\"},{\"id\":\"m2\"}],\"nextPageToken\":\"next\"}"));
        when(session.call(eq("gmail_search"), argThat(args -> "(in:inbox) has:attachment".equals(args.get("query")))))
                .thenReturn(json("{\"messages\":[{\"id\":\"m2\"}]}"));
        when(session.call(eq("gmail_get"), argThat(args -> "m1".equals(args.get("messageId"))))).thenReturn(json("""
                {"id":"m1","threadId":"t1","labelIds":["INBOX","UNREAD","STARRED"],"from":"Riley Park <riley@example.com>","subject":"Release sync",
                 "snippet":"It&#39;s on","date":"Sun, 6 Dec 2026 10:42:00 +0800"}"""));
        when(session.call(eq("gmail_get"), argThat(args -> "m2".equals(args.get("messageId"))))).thenReturn(json("""
                {"id":"m2","threadId":"t2","labelIds":["INBOX"],"from":"CI for owner/repo","subject":"Run failed","snippet":"","date":""}"""));

        GoogleMailPage page = mailbox.search(profile, "in:inbox", "");

        assertThat(page.nextPageToken()).contains("next");
        assertThat(page.mail()).extracting(row -> row.id() + " " + row.unread() + " " + row.starred() + " " + row.attachments())
                .containsExactly("m1 true true false", "m2 false false true");
        assertThat(page.mail().getFirst().snippet()).isEqualTo("It's on");
        assertThat(page.mail().getFirst().from().email()).isEqualTo("riley@example.com");
        verify(session, never()).call(eq("gmail_get"), argThat(args -> "full".equals(args.get("format"))));
        // The attachment search and both rows' reads go out together.
        verify(session).calls(argThat(calls -> calls.size() == 3));
    }

    @Test
    void opensAMessageFromItsRawFormAndMarksItRead()
            throws Exception
    {
        when(session.call(eq("gmail_get"), argThat(args -> "full".equals(args.get("format"))))).thenReturn(json("""
                {"id":"m1","threadId":"t1","labelIds":["UNREAD"],"attachments":[{"filename":"notes.pdf","mimeType":"application/pdf","attachmentId":"a1","size":9}]}"""));
        when(session.call(eq("gmail_get"), argThat(args -> "raw".equals(args.get("format")))))
                .thenReturn(json("{\"id\":\"m1\",\"raw\":\"" + TestGoogleMime.raw(TestGoogleMime.MESSAGE) + "\"}"));

        GoogleMessage message = mailbox.open(profile, "m1");

        assertThat(message.html()).isPresent();
        assertThat(message.text()).isEqualTo("Café at ten.");
        assertThat(message.quoted()).startsWith("On Fri, Dec 5");
        assertThat(message.cc()).hasSize(1);
        assertThat(message.attachments()).extracting(file -> file.name() + " " + file.size()).containsExactly("notes.pdf 9");
        verify(session).call(eq("gmail_modify"), argThat(args -> List.of("UNREAD").equals(args.get("removeLabelIds"))));
    }

    @Test
    void opensMailWhoseRawFormIsOverOneMebibyte()
            throws Exception
    {
        String body = "x".repeat(1024 * 1024);
        when(session.call(eq("gmail_get"), argThat(args -> "full".equals(args.get("format"))))).thenReturn(json("{\"id\":\"m1\",\"labelIds\":[]}"));
        when(session.call(eq("gmail_get"), argThat(args -> "raw".equals(args.get("format")))))
                .thenReturn(json("{\"id\":\"m1\",\"raw\":\"" + TestGoogleMime.raw("Subject: Photos\r\nContent-Type: text/plain\r\n\r\n" + body) + "\"}"));

        assertThat(mailbox.open(profile, "m1").text()).isEqualTo(body);
    }

    @Test
    void readsLargeMailWithoutItsRawForm()
            throws Exception
    {
        when(session.call(eq("gmail_get"), argThat(args -> "full".equals(args.get("format"))))).thenReturn(json("""
                {"id":"m1","threadId":"t1","labelIds":[],"from":"riley@example.com","to":"jamie@example.com","subject":"Video","body":"See attached.",
                 "attachments":[{"filename":"demo.mov","mimeType":"video/quicktime","attachmentId":"a1","size":20000000}]}"""));
        GoogleMessage message = mailbox.open(profile, "m1");
        assertThat(message.text()).isEqualTo("See attached.");
        assertThat(message.html()).isEmpty();
        verify(session, never()).call(eq("gmail_get"), argThat(args -> "raw".equals(args.get("format"))));
        verify(session, never()).call(eq("gmail_modify"), anyMap());
    }

    @Test
    void readsAMailWithItsAnswersAndLeavesThemUnread()
            throws Exception
    {
        when(session.call(eq("gmail_search"), anyMap())).thenReturn(json("""
                {"messages":[{"id":"m3","threadId":"t1"},{"id":"x1","threadId":"t9"},{"id":"d1","threadId":"t1"},{"id":"m2","threadId":"t1"},{"id":"t1","threadId":"t1"}]}"""));
        full("t1", "", "\"UNREAD\"", "[{\"filename\":\"notes.pdf\",\"mimeType\":\"application/pdf\",\"attachmentId\":\"a1\",\"size\":9}]");
        full("m2", "", "\"UNREAD\"", "[]");
        full("d1", "", "\"DRAFT\"", "[]");
        full("m3", "", "\"SENT\"", "[]");
        raw("t1", TestGoogleMime.MESSAGE);
        raw("m2", "From: ben@demo.example\r\nTo: jamie@example.com\r\nSubject: Re: Release sync\r\nContent-Type: text/html\r\n\r\n<p>At <b>eleven</b>.</p>");
        raw("m3", "From: jamie@example.com\r\nTo: ben@demo.example\r\nSubject: Re: Release sync\r\n\r\nFine.\r\n");

        GoogleMailThread thread = mailbox.thread(profile, "t1", "AW: Re[2]: Release \"sync\" — notes");

        // What stands before the subject differs from answer to answer.
        verify(session).call(eq("gmail_search"), argThat(args -> "subject:\"Release  sync  — notes\"".equals(args.get("query"))));
        assertThat(thread.leftOut()).isZero();
        assertThat(thread.more()).isFalse();
        assertThat(thread.messages()).extracting(message -> message.from().email() + ": " + message.text())
                .containsExactly("riley@example.com: Café at ten.", "ben@demo.example: At eleven.", "jamie@example.com: Fine.");
        assertThat(thread.messages().getFirst()).satisfies(first -> {
            assertThat(first.to()).hasSize(2);
            assertThat(first.cc()).hasSize(1);
            assertThat(first.subject()).isEqualTo("Release sync — notes");
            assertThat(first.date()).isPresent();
            assertThat(first.attachments()).extracting(GoogleAttachment::name).containsExactly("notes.pdf");
        });
        assertThat(thread.messages()).allSatisfy(message -> assertThat(message.html()).isEmpty());
        verify(session, never()).call(eq("gmail_modify"), anyMap());
    }

    @Test
    void readsTheFirstMailAndTheNewestAnswersOfALongThread()
            throws Exception
    {
        AtomicReference<String> trash = new AtomicReference<>("");
        List<String> listed = IntStream.rangeClosed(1, 40).mapToObj(number -> listed(number == 40 ? "t1" : "m" + (41 - number), "t1")).toList();
        when(session.call(eq("gmail_search"), anyMap())).thenReturn(json("{\"messages\":" + listed + "}"), json("{\"messages\":" + listed.subList(0, 39) + "}"));
        when(session.call(eq("gmail_get"), anyMap())).thenAnswer(call -> {
            String id = (String) call.<Map<String, Object>>getArgument(1).get("messageId");
            // All of them together are more than the connector can carry.
            return json("{\"id\":\"" + id + "\",\"labelIds\":[" + (id.equals("t1") ? trash.get() : "") + "],\"body\":\"" + id + "\",\"raw\":\""
                    + TestGoogleMime.raw("Subject: a\r\n\r\nraw " + id) + "\",\"attachments\":[{\"filename\":\"a.png\",\"mimeType\":\"image/png\",\"attachmentId\":\"a1\","
                    + "\"size\":2000000}]}");
        });

        GoogleMailThread thread = mailbox.thread(profile, "t1", "Uploads");
        trash.set("\"TRASH\"");
        GoogleMailThread without = mailbox.thread(profile, "t1", "Uploads");

        assertThat(thread.leftOut()).isEqualTo(15);
        assertThat(thread.messages()).hasSize(25).extracting(GoogleMessage::text).startsWith("t1", "m17", "m18").endsWith("m38", "raw m39", "raw m40");
        // Without its first mail, a thread begins with the oldest one that is left.
        assertThat(without.leftOut()).isEqualTo(14);
        assertThat(without.messages()).hasSize(25).extracting(GoogleMessage::text).startsWith("m2", "m17");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Uploads fail over 10 MB", "Antwort: Uploads fail over 10 MB", "RE: [EXTERNAL] Uploads fail over 10 MB", "Automatic reply: Uploads fail over 10 MB"})
    void theWholeThreadIsFoundWhicheverOfItsMailsTheUserAskedAbout(String asked)
            throws Exception
    {
        gmail(500, "m4 Automatic reply: Uploads fail over 10 MB", "m3 RE: [EXTERNAL] Uploads fail over 10 MB", "x1 Uploads fail over 10 MB", "m2 Antwort: Uploads fail over 10 MB",
                "t1 Uploads fail over 10 MB");

        GoogleMailThread thread = mailbox.thread(profile, "t1", asked);

        assertThat(thread.messages()).extracting(GoogleMessage::text).containsExactly("Text of t1", "Text of m2", "Text of m3", "Text of m4");
        assertThat(thread.more()).isFalse();
    }

    @Test
    void asksGmailOnlyOnceForAThreadThatIsAllThere()
            throws Exception
    {
        gmail(500, "m2 Re: Uploads fail", "t1 Uploads fail");

        assertThat(mailbox.thread(profile, "t1", "Re: Uploads fail").messages()).hasSize(2);
        // The search, both mails, and their raw forms. A new task waits for these.
        verify(session, times(5)).call(startsWith("gmail_"), anyMap());
    }

    @Test
    void theOthersAreFoundWithoutWhatStandsBeforeTheSubjectWhenTheFirstMailIsGone()
            throws Exception
    {
        gmail(500, "m4 [EXTERNAL] Antwort: Re[2]: Uploads fail", "m3 Weitergeleitet： Uploads fail", "x1 Uploads", "m2 Re: Uploads fail");

        assertThat(mailbox.thread(profile, "t1", "[EXTERNAL] Antwort: Re[2]: Uploads fail").messages()).extracting(GoogleMessage::text)
                .containsExactly("Text of m2", "Text of m3", "Text of m4");
    }

    @ParameterizedTest
    @CsvSource({"2,t1,true", "3,t1 m2,true", "4,t1 m2,false"})
    void aCommonSubjectNeverMakesAnAnswerTheEmailAndSaysThatSomeMayBeMissing(int listed, String ids, boolean more)
            throws Exception
    {
        gmail(listed, "x1 Question", "x2 Question", "m2 Re: Question", "t1 Question", "x3 Question");

        GoogleMailThread thread = mailbox.thread(profile, "t1", "Re: Question");

        assertThat(thread.messages()).extracting(GoogleMessage::text).containsExactlyElementsOf(Splitter.on(' ').splitToStream(ids).map(id -> "Text of " + id).toList());
        assertThat(thread.more()).isEqualTo(more);
    }

    /** Mail as "id subject", the newest first. Of each search Gmail lists at most so many. An id with an "x" is another thread's. */
    private void gmail(int most, String... mail)
            throws Exception
    {
        when(session.call(eq("gmail_get"), anyMap())).thenThrow(new GoogleCallException("gmail_get", "Requested entity was not found."));
        for (String each : mail) {
            String id = each.substring(0, 2);
            full(id, each.substring(3), "", "[]");
            raw(id, "Subject: a\r\n\r\nText of " + id);
        }
        when(session.call(eq("gmail_search"), anyMap())).thenAnswer(call -> {
            String words = ((String) call.<Map<String, Object>>getArgument(1).get("query")).replaceFirst("^subject:\"(.*)\"$", "$1");
            List<String> found = Stream.of(mail).filter(each -> each.contains(words)).map(each -> each.substring(0, 2)).toList();
            return json("{\"messages\":" + found.stream().limit(most).map(id -> listed(id, id.startsWith("x") ? id : "t1")).toList()
                    + (found.size() > most ? ",\"nextPageToken\":\"next\"" : "") + "}");
        });
    }

    private static String listed(String id, String threadId)
    {
        return "{\"id\":\"" + id + "\",\"threadId\":\"" + threadId + "\"}";
    }

    @Test
    void anHtmlMailWithoutItsRawFormReadsAsHtmlOnThePageAndAsItsWordsInAThread()
            throws Exception
    {
        when(session.call(eq("gmail_search"), anyMap())).thenReturn(json("{\"messages\":[{\"id\":\"t1\",\"threadId\":\"t1\"}]}"));
        String html = "<html><head><style>p { color: red }</style></head><body><p>Uploads fail</p></body></html>";
        when(session.call(eq("gmail_get"), anyMap())).thenReturn(mapper.createObjectNode().put("id", "t1").put("threadId", "t1").put("body", html + " ".repeat(1024 * 1024))
                .set("attachments", json("[{\"filename\":\"a.png\",\"mimeType\":\"image/png\",\"attachmentId\":\"a1\",\"size\":5000000}]")));

        assertThat(mailbox.thread(profile, "t1", "Uploads").messages()).extracting(GoogleMessage::text).containsExactly("Uploads fail");
        assertThat(mailbox.open(profile, "t1")).satisfies(message -> {
            assertThat(message.html().orElseThrow()).startsWith(html);
            assertThat(message.text()).isEmpty();
        });
    }

    @Test
    void aSubjectGmailCannotSearchForStillFindsARecentMail()
            throws Exception
    {
        when(session.call(eq("gmail_search"), anyMap())).thenReturn(json("{}"));
        doReturn(json("{\"messages\":[{\"id\":\"m2\",\"threadId\":\"t1\"},{\"id\":\"x1\",\"threadId\":\"t9\"},{\"id\":\"t1\",\"threadId\":\"t1\"}]}"))
                .when(session).call(eq("gmail_search"), argThat(args -> args != null && "".equals(args.get("query"))));
        full("t1", "!!!", "", "[]");
        full("m2", "Re: !!!", "", "[]");
        raw("t1", "Subject: !!!\r\n\r\nHello");
        raw("m2", "Subject: Re: !!!\r\n\r\nYes?");

        assertThat(mailbox.thread(profile, "t1", "!!!").messages()).extracting(GoogleMessage::text).containsExactly("Hello", "Yes?");
    }

    @Test
    void aMailNoSearchFindsIsReadByTheIdOfItsThread()
            throws Exception
    {
        when(session.call(eq("gmail_search"), anyMap())).thenReturn(json("{}"));
        full("t1", "", "\"INBOX\"", "[]");
        raw("t1", "From: ben@demo.example\r\n\r\nHello");
        assertThat(mailbox.thread(profile, "t1", "Re: ").messages()).extracting(GoogleMessage::text).containsExactly("Hello");
        verify(session).call(eq("gmail_search"), argThat(args -> "".equals(args.get("query"))));

        // In the trash, or gone for good.
        full("t1", "", "\"TRASH\"", "[]");
        assertThat(mailbox.thread(profile, "t1", "").messages()).isEmpty();
        when(session.call(eq("gmail_get"), anyMap())).thenThrow(new GoogleCallException("gmail_get", "Requested entity was not found."));
        assertThat(mailbox.thread(profile, "t1", "").messages()).isEmpty();
        doThrow(new GoogleCallException("gmail_get", "Quota exceeded")).when(session).call(eq("gmail_get"), anyMap());
        assertThatThrownBy(() -> mailbox.thread(profile, "t1", "")).hasMessage("Google: Quota exceeded");
    }

    @Test
    void aMailThatCannotBeParsedDoesNotHideTheOthers()
            throws Exception
    {
        when(session.call(eq("gmail_search"), anyMap())).thenReturn(json("{\"messages\":[{\"id\":\"m2\",\"threadId\":\"t1\"},{\"id\":\"t1\",\"threadId\":\"t1\"}]}"));
        full("t1", "a", "", "[]");
        when(session.call(eq("gmail_get"), argThat(args -> args != null && "m2".equals(args.get("messageId"))))).thenReturn(json("{\"id\":\"m2\",\"body\":\"<p>Yes?</p>\"}"));
        raw("t1", "Subject: a\r\n\r\nHello");
        raw("m2", "From: ben@@demo.example\r\n\r\nNever read");

        assertThat(mailbox.thread(profile, "t1", "a").messages()).extracting(message -> message.text() + message.html().orElse("")).containsExactly("Hello", "Yes?");
        assertThatThrownBy(() -> mailbox.open(profile, "m2")).hasMessage("Gmail returned a message Shifting could not read. Open it in Gmail.");
    }

    @Test
    void searchesALongSubjectUpToAWholeWord()
            throws Exception
    {
        when(session.call(eq("gmail_search"), anyMap())).thenReturn(json("{}"));
        when(session.call(eq("gmail_get"), anyMap())).thenThrow(new GoogleCallException("gmail_get", "Requested entity was not found."));

        mailbox.thread(profile, "t1", "Uploads over ten megabytes ".repeat(20));

        verify(session).call(eq("gmail_search"), argThat(args -> ("subject:\"" + "Uploads over ten megabytes ".repeat(3) + "Uploads over ten\"").equals(args.get("query"))));
        assertThatThrownBy(() -> mailbox.thread(profile, "t1 OR from:ben", "a")).hasMessage("Unknown message.");
    }

    private void full(String id, String subject, String labels, String attachments)
            throws Exception
    {
        doReturn(json("{\"id\":\"" + id + "\",\"threadId\":\"t1\",\"labelIds\":[" + labels + "],\"from\":\"ben@demo.example\",\"subject\":\"" + subject
                + "\",\"body\":\"Body of " + id + "\",\"attachments\":" + attachments + "}")).when(session).call(eq("gmail_get"),
                argThat(args -> args != null && id.equals(args.get("messageId")) && !"raw".equals(args.get("format"))));
    }

    private void raw(String id, String message)
            throws Exception
    {
        doReturn(json("{\"id\":\"" + id + "\",\"raw\":\"" + TestGoogleMime.raw(message) + "\"}")).when(session).call(eq("gmail_get"), argThat(args -> args != null
                && id.equals(args.get("messageId")) && "raw".equals(args.get("format"))));
    }

    @Test
    void sendsARepliesInItsThreadAndNewMailDirectly()
            throws Exception
    {
        when(session.call(eq("gmail_get"), argThat(args -> "metadata".equals(args.get("format"))))).thenReturn(json("{\"id\":\"m1\",\"threadId\":\"t1\"}"));
        when(session.call(eq("gmail_createDraft"), anyMap())).thenReturn(json("{\"id\":\"d1\"}"));
        when(session.call(eq("gmail_sendDraft"), anyMap())).thenReturn(json("{\"id\":\"s1\",\"threadId\":\"t1\",\"status\":\"sent\"}"));
        when(session.call(eq("gmail_send"), anyMap())).thenReturn(json("{\"id\":\"s2\"}"));

        assertThat(mailbox.send(profile, new GoogleOutgoingMail(ImmutableList.of("riley@example.com"), ImmutableList.of("sam@example.com"), "Re: Release sync", "Thanks.",
                Optional.of("m1"), Optional.empty()))).isEqualTo("t1");
        verify(session).call(eq("gmail_createDraft"), argThat(args -> "t1".equals(args.get("threadId")) && List.of("sam@example.com").equals(args.get("cc"))));
        verify(session).call(eq("gmail_sendDraft"), argThat(args -> "d1".equals(args.get("draftId"))));

        // A sent message is sent, also when Google does not name its thread.
        assertThat(mailbox.send(profile, new GoogleOutgoingMail(ImmutableList.of("riley@example.com"), ImmutableList.of(), "Hello", "Hi.", Optional.empty(), Optional.empty())))
                .isEqualTo("s2");
        verify(session).call(eq("gmail_send"), argThat(args -> !args.containsKey("cc") && !args.containsKey("threadId")));
    }

    @Test
    void forwardsTheOriginalsAttachments()
            throws Exception
    {
        when(session.call(eq("gmail_get"), argThat(args -> "full".equals(args.get("format"))))).thenReturn(json("""
                {"id":"m1","threadId":"t1","attachments":[{"filename":"notes.pdf","mimeType":"application/pdf","attachmentId":"a1","size":9}]}"""));
        when(session.call(eq("gmail_downloadAttachment"), anyMap())).thenAnswer(call -> {
            Map<String, Object> args = call.getArgument(1);
            Files.writeString(Path.of((String) args.get("localPath")), "%PDF");
            return json("{\"message\":\"saved\"}");
        });
        when(session.call(eq("gmail_createDraft"), anyMap())).thenReturn(json("{\"id\":\"d1\"}"));
        when(session.call(eq("gmail_sendDraft"), anyMap())).thenReturn(json("{\"id\":\"s1\"}"));

        mailbox.send(profile, new GoogleOutgoingMail(ImmutableList.of("alex@example.com"), ImmutableList.of(), "Fwd: Notes", "FYI", Optional.empty(), Optional.of("m1")));

        verify(session).call(eq("gmail_createDraft"), argThat(args -> args.get("attachments") instanceof List<?> files && files.size() == 1
                && ((Map<?, ?>) files.getFirst()).get("filename").equals("notes.pdf")
                && ((String) ((Map<?, ?>) files.getFirst()).get("filePath")).startsWith(temporary.resolve("attachments").toString())));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Daily user sending limit exceeded.", "User-rate limit exceeded.  Retry after 2026-12-22T09:00:00.000Z", "Quota exceeded for quota metric 'Queries'",
            "Invalid To header", "Invalid email address format", "Recipient address required", "Request had invalid authentication credentials.", "Invalid Credentials",
            "Request had insufficient authentication scopes.", "admin_policy_enforced",
            "request to https://gmail.demo.example/send failed, reason: getaddrinfo ENOTFOUND gmail.demo.example",
            "request to https://gmail.demo.example/send failed, reason: connect ETIMEDOUT 192.0.2.1:443"})
    void aRefusedMailWasSurelyNotSent(String words)
    {
        when(session.call(eq("gmail_send"), anyMap())).thenThrow(new GoogleCallException("gmail_send", words));

        assertNotSent(HELLO, "Google: " + words.replace("  ", " "));
    }

    @Test
    void aMailIsNotSentWhenItsSignInEnded()
    {
        when(session.call(eq("gmail_send"), anyMap())).thenThrow(new GoogleCallException("gmail_send", "No refresh token available"));

        assertNotSent(HELLO, "The Google sign-in for jamie@example.com ended. Reconnect it in Settings.");
        assertThat(accounts.status().accounts().getFirst().state()).isEqualTo(GoogleAccount.State.EXPIRED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"The operation was aborted.", "request to https://gmail.demo.example/send failed, reason: socket hang up", "read ECONNRESET", "network timeout",
            "Request failed with status code 502", "Internal error encountered.", "The service is currently unavailable.", "Request time limit exceeded", "Something new"})
    void aMailWhoseAnswerGotLostMayBeSent(String words)
    {
        when(session.call(eq("gmail_send"), anyMap())).thenThrow(new GoogleCallException("gmail_send", words));

        assertMaybeSent(HELLO, UNCONFIRMED + " Google: " + words);
    }

    @Test
    void aMailMayBeSentWhenTheConnectorSaysNothingOfUse()
            throws Exception
    {
        when(session.call(eq("gmail_send"), anyMap())).thenThrow(new IllegalStateException("Google did not respond in time.")).thenReturn(json("{\"status\":\"sent\"}"));

        assertMaybeSent(HELLO, UNCONFIRMED);
        assertMaybeSent(HELLO, UNCONFIRMED);
    }

    @Test
    void anAnswerMayBeSentOnlyOnceItsDraftWentOut()
            throws Exception
    {
        GoogleOutgoingMail answer = new GoogleOutgoingMail(ImmutableList.of("riley@example.com"), ImmutableList.of(), "Re: Hello", "Hi.", Optional.of("m1"), Optional.empty());
        doThrow(new IllegalStateException("Google did not respond in time.")).doReturn(json("{\"id\":\"m1\",\"threadId\":\"t1\"}")).when(session).call(eq("gmail_get"), anyMap());
        doThrow(new GoogleCallException("gmail_createDraft", "The operation was aborted.")).doReturn(json("{\"id\":\"d1\"}")).when(session).call(eq("gmail_createDraft"), anyMap());
        doThrow(new GoogleCallException("gmail_sendDraft", "The operation was aborted.")).when(session).call(eq("gmail_sendDraft"), anyMap());

        assertNotSent(answer, "Google did not respond in time.");
        assertNotSent(answer, "Google: The operation was aborted.");
        assertMaybeSent(answer, UNCONFIRMED + " Google: The operation was aborted.");
    }

    private void assertNotSent(GoogleOutgoingMail mail, String words)
    {
        assertThatThrownBy(() -> mailbox.send(profile, mail)).isInstanceOf(GoogleFailure.class).isNotInstanceOf(UnconfirmedMailException.class).hasMessage(words);
    }

    private void assertMaybeSent(GoogleOutgoingMail mail, String words)
    {
        assertThatThrownBy(() -> mailbox.send(profile, mail)).isInstanceOf(UnconfirmedMailException.class).hasMessage(words);
    }

    @Test
    void aThreadOpensInTheAccountThatHasIt()
    {
        GoogleAccount account = new GoogleAccount("p1", "people/one", "ana+work@demo.example", "Ana", GoogleAccount.State.READY, Optional.empty());
        assertThat(account.threadPage("t1")).isEqualTo("https://mail.google.com/mail/?authuser=ana%2Bwork%40demo.example#all/t1");
    }

    @Test
    void refusesMailThatIsNotReadyToSend()
    {
        assertThatThrownBy(() -> mailbox.send(profile, new GoogleOutgoingMail(ImmutableList.of(), ImmutableList.of(), "Hi", "Hi.", Optional.empty(), Optional.empty())))
                .hasMessage("Add at least one recipient.");
        assertThatThrownBy(() -> mailbox.send(profile, new GoogleOutgoingMail(ImmutableList.of("riley@example.com>, x"), ImmutableList.of(), "Hi", "Hi.", Optional.empty(),
                Optional.empty()))).hasMessage("riley@example.com>, x is not an email address.");
        for (String unseen : ImmutableList.of("riley@example.com\u202E", "ri\u200Bley@example.com", "riley@example.com\u0085Bcc:x@example.com")) {
            assertThatThrownBy(() -> new GoogleOutgoingMail(ImmutableList.of(unseen), ImmutableList.of(), "Hi", "Hi.", Optional.empty(), Optional.empty()).check())
                    .hasMessageEndingWith("is not an email address.");
        }
        assertThatThrownBy(() -> mailbox.send(profile, new GoogleOutgoingMail(ImmutableList.of("riley@example.com"), ImmutableList.of(), "Hi\nBcc: x", "Hi.",
                Optional.empty(), Optional.empty()))).hasMessage("Enter a subject on one line.");
    }

    @Test
    void savesAnAttachmentUnderItsOwnNameInThePrivateFolder()
            throws Exception
    {
        when(session.call(eq("gmail_get"), argThat(args -> "full".equals(args.get("format"))))).thenReturn(json("""
                {"id":"m1","threadId":"t1","attachments":[{"filename":"../notes.pdf","mimeType":"application/pdf","attachmentId":"a1","size":9}]}"""));
        when(session.call(eq("gmail_downloadAttachment"), anyMap())).thenAnswer(call -> {
            Map<String, Object> args = call.getArgument(1);
            Files.writeString(Path.of((String) args.get("localPath")), "%PDF");
            return json("{}");
        });

        Path saved = mailbox.attachment(profile, "m1", "a1");
        assertThat(saved.getFileName().toString()).isEqualTo("_notes.pdf");
        assertThat(saved.getParent().getParent()).isEqualTo(temporary.resolve("attachments"));
        assertThatThrownBy(() -> mailbox.attachment(profile, "m1", "a2")).hasMessage("That attachment is no longer in this message.");
    }

    @Test
    void writesLabelsForArchiveStarAndUnread()
            throws Exception
    {
        when(session.call(eq("gmail_modify"), anyMap())).thenReturn(json("{}"));
        mailbox.archive(profile, "m1");
        mailbox.star(profile, "m1", true);
        mailbox.markUnread(profile, "m1");
        verify(session).call(eq("gmail_modify"), argThat(args -> List.of("INBOX").equals(args.get("removeLabelIds"))));
        verify(session).call(eq("gmail_modify"), argThat(args -> List.of("STARRED").equals(args.get("addLabelIds"))));
        verify(session).call(eq("gmail_modify"), argThat(args -> List.of("UNREAD").equals(args.get("addLabelIds"))));
    }

    private JsonNode json(String value)
            throws Exception
    {
        return mapper.readTree(value);
    }
}
